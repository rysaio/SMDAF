# SMDAF Agent Bridge

`smdaf_mcp_stdio.py` 是仅使用 Python 标准库的 MCP stdio 适配器。它把逐行 JSON-RPC 转发给 Android 应用的 `POST /mcp`，适合 OpenClaw、DSH 或通用桌面 Agent 以 `command + args + env` 方式配置 MCP。

## 前置条件

1. 应用已打开 Agent Gateway。
2. 电脑已连接 Android 设备。
3. 已执行 `adb forward tcp:8747 tcp:8747`。
4. 已从应用设置复制当前 Token。

## 环境变量

| 变量 | 必填 | 说明 |
| --- | --- | --- |
| `SMDAF_TOKEN` | 是 | 应用设置中的 Agent Bearer Token |
| `SMDAF_URL` | 否 | 默认 `http://127.0.0.1:8747/mcp` |

脚本只在 stderr 输出启动错误，不输出 Token 或请求正文。

## 配置

将 `config.example.json` 中的脚本绝对路径和 Token 替换为实际值。使用不同端口的，同时修改 `SMDAF_URL` 和应用设置。

