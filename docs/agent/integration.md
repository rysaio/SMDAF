# OpenClaw、DSH 与通用 MCP 接入

## 能力定位

SMDAF 不要求 Agent 模拟点击屏幕。它提供语义工具，让 Agent 能够：

- 了解当前页面与登录状态。
- 刷新关注视频更新。
- 主动搜索视频。
- 读取干净的视频基础信息。
- 在应用中打开视频。
- 显式读取筛选评论。
- 调用应用内 AI 提炼讨论。
- 在 following、search、settings 三个顶层页面间切换。

工具不能发评论、点赞、收藏、关注、访问弹幕、读取 Cookie 或执行任意网页脚本。

## 准备

1. 手机安装并启动 SMDAF。
2. 在设置中配置 B 站登录与可选 AI 服务。
3. 打开 Agent Gateway，确认状态为“运行中”。
4. 显示并复制 Token。
5. 连接设备并执行：

```powershell
adb forward tcp:8747 tcp:8747
```

端口在应用中修改时，ADB 命令同步修改。

## HTTP 冒烟测试

```powershell
$token = '<从应用设置复制>'
$headers = @{ Authorization = "Bearer $token" }
Invoke-RestMethod -Uri 'http://127.0.0.1:8747/health' -Headers $headers
Invoke-RestMethod -Uri 'http://127.0.0.1:8747/v1/tools' -Headers $headers
```

工具调用：

```powershell
$body = @{
  name = 'search_videos'
  arguments = @{ query = 'Android Compose'; page = 1 }
} | ConvertTo-Json -Depth 5

Invoke-RestMethod `
  -Uri 'http://127.0.0.1:8747/v1/tools/call' `
  -Method Post `
  -Headers $headers `
  -ContentType 'application/json' `
  -Body $body
```

## MCP Streamable HTTP

支持直接配置 HTTP MCP 的客户端使用：

- URL：`http://127.0.0.1:8747/mcp`
- Header：`Authorization: Bearer <Token>`
- Content-Type：`application/json`
- Accept：`application/json, text/event-stream`

通用配置形状：

```json
{
  "mcpServers": {
    "smdaf": {
      "url": "http://127.0.0.1:8747/mcp",
      "headers": {
        "Authorization": "Bearer replace-with-token"
      }
    }
  }
}
```

不同客户端的字段名可能不同。以客户端对“远程 MCP URL + 自定义 Header”的官方配置格式为准。

## MCP stdio

对只接受命令式 MCP 配置的 OpenClaw、DSH 或其他客户端，使用项目内适配器：

```json
{
  "mcpServers": {
    "smdaf": {
      "command": "python",
      "args": [
        "C:\\absolute\\path\\to\\SMDAF\\integrations\\agent-bridge\\smdaf_mcp_stdio.py"
      ],
      "env": {
        "SMDAF_TOKEN": "replace-with-token",
        "SMDAF_URL": "http://127.0.0.1:8747/mcp"
      }
    }
  }
}
```

脚本需要 Python 3.9 或更新版本，仅使用标准库。

## 推荐 Agent 行为

1. 先调用 `get_app_context` 判断登录状态和当前页面。
2. 用户问订阅更新时调用 `refresh_following`。
3. 用户问特定主题时调用 `search_videos`。
4. 只调用 `open_video` 不会读取评论。
5. 用户明确需要讨论信息时再调用 `get_filtered_comments` 或 `summarize_comments`。
6. 不重复轮询评论工具；对同一视频复用结果。
7. AI 未配置时，不要尝试从 Agent 工具读取 AI 密钥。

## 故障排查

| 现象 | 检查 |
| --- | --- |
| 连接被拒绝 | 应用进程是否运行、Agent 开关是否开启、端口是否一致 |
| 401 | Token 是否完整、是否在应用内轮换过 |
| 403 | Origin 是否来自非 localhost 页面；原生客户端通常不发送 Origin |
| 关注流 401/未登录 | 先在应用内完成 B 站登录 |
| MCP 工具调用无响应 | 检查 ADB 转发；用 `/health` 验证 REST 连通性 |
| 应用切后台后失败 | 系统可能已终止进程；重新打开应用并确认网关状态 |

## 安全声明

Token 等同于应用白名单能力的访问凭据。不要提交到仓库、发送到群聊或写入公开日志。接入完成后可轮换 Token。Android 设备锁屏或系统清理进程后服务自然停止，这是预期行为。

