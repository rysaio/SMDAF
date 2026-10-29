#!/usr/bin/env python3
"""Line-delimited MCP stdio adapter for the loopback SMDAF gateway."""

from __future__ import annotations

import json
import os
import sys
import urllib.error
import urllib.request
from typing import Any


DEFAULT_URL = "http://127.0.0.1:8747/mcp"


class GatewayHttpError(RuntimeError):
    def __init__(self, status: int, detail: str) -> None:
        super().__init__(f"HTTP {status}: {detail[:500]}")
        self.status = status


def rpc_error_code(error: Exception) -> int:
    if not isinstance(error, GatewayHttpError):
        return -32000
    return {
        400: -32602,
        401: -32001,
        500: -32603,
    }.get(error.status, -32000)


def error_response(request_id: Any, code: int, message: str) -> dict[str, Any]:
    return {
        "jsonrpc": "2.0",
        "id": request_id,
        "error": {"code": code, "message": message},
    }


def response_messages(content_type: str, body: str) -> list[dict[str, Any]]:
    if not body.strip():
        return []
    if "text/event-stream" not in content_type:
        parsed = json.loads(body)
        return parsed if isinstance(parsed, list) else [parsed]

    messages: list[dict[str, Any]] = []
    for line in body.splitlines():
        if not line.startswith("data:"):
            continue
        data = line[5:].strip()
        if not data or data == "[DONE]":
            continue
        parsed = json.loads(data)
        if isinstance(parsed, list):
            messages.extend(parsed)
        else:
            messages.append(parsed)
    return messages


def forward(payload: dict[str, Any], url: str, token: str) -> list[dict[str, Any]]:
    data = json.dumps(payload, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
    request = urllib.request.Request(
        url,
        data=data,
        method="POST",
        headers={
            "Authorization": f"Bearer {token}",
            "Content-Type": "application/json",
            "Accept": "application/json, text/event-stream",
            "User-Agent": "smdaf-mcp-stdio/0.1.0",
        },
    )
    try:
        with urllib.request.urlopen(request, timeout=45) as response:
            if response.status == 202:
                return []
            body = response.read().decode("utf-8")
            return response_messages(response.headers.get("Content-Type", ""), body)
    except urllib.error.HTTPError as exc:
        body = exc.read().decode("utf-8", errors="replace")
        detail = body
        try:
            parsed = json.loads(body)
            error = parsed.get("error", {})
            detail = error.get("message") or body
        except (json.JSONDecodeError, AttributeError):
            pass
        raise GatewayHttpError(exc.code, detail) from exc


def main() -> int:
    token = os.environ.get("SMDAF_TOKEN", "").strip()
    url = os.environ.get("SMDAF_URL", DEFAULT_URL).strip() or DEFAULT_URL
    if not token:
        print("SMDAF_TOKEN is required", file=sys.stderr)
        return 2

    for raw_line in sys.stdin:
        line = raw_line.strip()
        if not line:
            continue
        try:
            payload = json.loads(line)
        except json.JSONDecodeError as exc:
            print(
                json.dumps(
                    error_response(None, -32700, f"Parse error: {exc.msg}"),
                    ensure_ascii=False,
                ),
                flush=True,
            )
            continue

        request_id = payload.get("id")
        try:
            messages = forward(payload, url, token)
        except Exception as exc:
            if request_id is not None:
                message = str(exc).replace(token, "[redacted]")
                print(
                    json.dumps(
                        error_response(request_id, rpc_error_code(exc), message),
                        ensure_ascii=False,
                    ),
                    flush=True,
                )
            continue

        for message in messages:
            print(json.dumps(message, ensure_ascii=False, separators=(",", ":")), flush=True)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

