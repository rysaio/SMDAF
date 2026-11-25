from __future__ import annotations

import contextlib
import json
import os
import subprocess
import sys
import threading
import unittest
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from typing import Any, Callable, Iterator

SOURCE_ROOT = Path(__file__).resolve().parents[1] / "src"
sys.path.insert(0, str(SOURCE_ROOT))

import smdaf_mcp_stdio


Responder = Callable[[dict[str, Any]], tuple[int, str, str]]
SCRIPT = SOURCE_ROOT / "smdaf_mcp_stdio.py"


@contextlib.contextmanager
def gateway_server(
    responder: Responder,
) -> Iterator[tuple[str, list[dict[str, Any]]]]:
    requests: list[dict[str, Any]] = []

    class Handler(BaseHTTPRequestHandler):
        def do_POST(self) -> None:
            length = int(self.headers.get("Content-Length", "0"))
            payload = json.loads(self.rfile.read(length).decode("utf-8"))
            requests.append(
                {
                    "payload": payload,
                    "authorization": self.headers.get("Authorization"),
                }
            )
            status, body, content_type = responder(payload)
            encoded = body.encode("utf-8")
            self.send_response(status)
            self.send_header("Content-Type", content_type)
            self.send_header("Content-Length", str(len(encoded)))
            self.end_headers()
            self.wfile.write(encoded)

        def log_message(self, format: str, *args: object) -> None:
            pass

    server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
    thread = threading.Thread(target=server.serve_forever, daemon=True)
    thread.start()
    try:
        host, port = server.server_address
        yield f"http://{host}:{port}/mcp", requests
    finally:
        server.shutdown()
        server.server_close()
        thread.join(timeout=5)


def echo_response(payload: dict[str, Any]) -> tuple[int, str, str]:
    body = {
        "jsonrpc": "2.0",
        "id": payload.get("id"),
        "result": {"ok": True},
    }
    return 200, json.dumps(body), "application/json"


class StdioAdapterTest(unittest.TestCase):
    def run_adapter(
        self,
        lines: list[str],
        *,
        url: str = "http://127.0.0.1:1/mcp",
        token: str | None = "test-token",
    ) -> subprocess.CompletedProcess[str]:
        env = os.environ.copy()
        env["SMDAF_URL"] = url
        env["NO_PROXY"] = "127.0.0.1,localhost"
        if token is None:
            env.pop("SMDAF_TOKEN", None)
        else:
            env["SMDAF_TOKEN"] = token
        content = "\n".join(lines)
        if content:
            content += "\n"
        return subprocess.run(
            [sys.executable, str(SCRIPT)],
            input=content,
            text=True,
            capture_output=True,
            timeout=10,
            env=env,
            check=False,
        )

    def test_missing_token_exits_without_stdout(self) -> None:
        result = self.run_adapter([], token=None)

        self.assertEqual(2, result.returncode)
        self.assertEqual("", result.stdout)
        self.assertIn("SMDAF_TOKEN is required", result.stderr)

    def test_invalid_json_continues_to_next_request(self) -> None:
        with gateway_server(echo_response) as (url, requests):
            result = self.run_adapter(
                ["not-json", '{"jsonrpc":"2.0","id":1,"method":"ping"}'],
                url=url,
            )

        messages = [json.loads(line) for line in result.stdout.splitlines()]
        self.assertEqual(0, result.returncode)
        self.assertEqual(-32700, messages[0]["error"]["code"])
        self.assertEqual(1, messages[1]["id"])
        self.assertEqual(1, len(requests))

    def test_notification_has_no_response(self) -> None:
        with gateway_server(lambda _: (202, "", "application/json")) as (
            url,
            requests,
        ):
            result = self.run_adapter(
                ['{"jsonrpc":"2.0","method":"notifications/initialized"}'],
                url=url,
            )

        self.assertEqual(0, result.returncode)
        self.assertEqual("", result.stdout)
        self.assertEqual(1, len(requests))

    def test_http_errors_map_codes_and_redact_token(self) -> None:
        expected = {400: -32602, 401: -32001, 500: -32603}
        for status, code in expected.items():
            with self.subTest(status=status):
                token = "secret-token"
                with gateway_server(
                    lambda _, status=status: (
                        status,
                        json.dumps({"error": {"message": f"rejected {token}"}}),
                        "application/json",
                    ),
                ) as (url, _):
                    result = self.run_adapter(
                        ['{"jsonrpc":"2.0","id":1,"method":"ping"}'],
                        url=url,
                        token=token,
                    )

                message = json.loads(result.stdout)
                self.assertEqual(0, result.returncode)
                self.assertEqual(code, message["error"]["code"])
                self.assertNotIn(token, message["error"]["message"])
                self.assertIn("[redacted]", message["error"]["message"])

    def test_multiple_lines_produce_independent_responses(self) -> None:
        with gateway_server(echo_response) as (url, requests):
            result = self.run_adapter(
                [
                    '{"jsonrpc":"2.0","id":1,"method":"ping"}',
                    '{"jsonrpc":"2.0","id":2,"method":"ping"}',
                ],
                url=url,
            )

        messages = [json.loads(line) for line in result.stdout.splitlines()]
        self.assertEqual(0, result.returncode)
        self.assertEqual([1, 2], [message["id"] for message in messages])
        self.assertEqual(2, len(requests))
        self.assertTrue(
            all(request["authorization"] == "Bearer test-token" for request in requests),
        )

    def test_sse_messages_are_parsed(self) -> None:
        messages = smdaf_mcp_stdio.response_messages(
            "text/event-stream",
            'data: {"jsonrpc":"2.0","id":1,"result":{}}\n\ndata: [DONE]\n',
        )

        self.assertEqual(1, len(messages))
        self.assertEqual(1, messages[0]["id"])


if __name__ == "__main__":
    unittest.main()
