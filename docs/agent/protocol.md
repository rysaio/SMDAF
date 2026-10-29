# Agent HTTP 协议与工具约定

> 状态：suspended。当前应用不启动 Gateway、不提供 Provider、不生成 Agent Token。
> 本文只保留休眠协议设计，不代表可直接接入。

## 通用 REST

基础地址：`http://127.0.0.1:8747`。

除 MCP 协议端点外，响应 envelope：

```json
{
  "ok": true,
  "data": {}
}
```

失败：

```json
{
  "ok": false,
  "error": {
    "code": "login_required",
    "message": "需要先在 SMDAF 登录哔哩哔哩账号"
  }
}
```

## 路由

| 方法 | 路径 | 用途 |
| --- | --- | --- |
| GET | `/health` | 服务状态 |
| GET | `/v1/context` | 应用上下文 |
| GET | `/v1/tools` | 工具发现 |
| POST | `/v1/tools/call` | 通用工具调用 |
| POST | `/v1/search` | 视频搜索 |
| POST | `/v1/following/refresh` | 刷新关注更新 |
| POST | `/v1/video/open` | 打开视频 |
| POST | `/v1/comments/filtered` | 读取筛选评论 |
| POST | `/v1/comments/summarize` | 筛选并调用 AI |
| POST | `/v1/navigate` | 顶层页面导航 |
| POST | `/mcp` | MCP JSON-RPC |

`/v1/search` 等语义路由的请求体就是工具参数对象。`/v1/tools/call` 请求体格式：

```json
{
  "name": "search_videos",
  "arguments": {
    "query": "Kotlin",
    "page": 1
  }
}
```

## MCP

支持方法：

- `initialize`
- `notifications/initialized`（返回 202，无正文）
- `ping`
- `tools/list`
- `tools/call`

支持 MCP `2025-06-18` 与 `2025-03-26`。`initialize.params.protocolVersion`
可指定版本；缺省使用 `2025-06-18`，不支持版本返回 JSON-RPC `-32602`。服务无状态，
不返回 `Mcp-Session-Id`，不提供服务端推送流。

`tools/call` 成功：

```json
{
  "jsonrpc": "2.0",
  "id": 3,
  "result": {
    "content": [
      {
        "type": "text",
        "text": "{\"query\":\"Kotlin\",\"count\":20}"
      }
    ],
    "structuredContent": {
      "query": "Kotlin",
      "count": 20
    },
    "isError": false
  }
}
```

工具执行失败使用 `result.isError=true`；未知方法和解析错误使用 JSON-RPC error。
MCP 工具失败的错误码放在 `structuredContent.code`，文本内容以 `error.code: message` 开头。

所有语义工具和通用调用都拒绝未在输入 schema 声明的字段。未知工具返回
`unknown_tool`，额外或缺失参数返回 `invalid_argument`。已鉴权的 REST 与 MCP
工具调用无论成功、失败都写入最近 50 条内存审计摘要；摘要只包含时间、路径、
工具名和成功状态。

每个工具定义同时包含 `inputSchema` 和 `outputSchema`。`tools/list`、
`GET /v1/tools` 与通用调用共享同一份定义；成功结果的 `structuredContent`
必须符合对应输出 schema。

## 工具数据约定

- 所有跨协议时间字段统一使用 UTC ISO-8601 字符串。
- `bvid` 必须符合 `BV` 编号格式。
- `pages` 限制为 1到3。
- 搜索结果不包含联盟推广。
- 视频详情不包含相关推荐。
- 评论结果只包含筛选后的条目，并返回 `rawCount`、`keptCount` 和丢弃原因计数。
- 播放流 URL 不通过 Agent 工具返回。

## 错误代码

| code | 含义 |
| --- | --- |
| `unauthorized` | Token 缺失或错误 |
| `forbidden_origin` | Origin 不是本机来源 |
| `bad_request` | 请求无法解析或过大 |
| `invalid_argument` | 工具参数无效 |
| `login_required` | B 站账号未登录 |
| `feed_error` | 关注流刷新失败 |
| `unknown_tool` | 工具不在白名单 |
| `internal_error` | 应用内部或上游未分类错误 |

stdio 适配器把 HTTP 400、401、500 分别映射为 JSON-RPC `-32602`、
`-32001`、`-32603`；解析错误使用 `-32700`。错误消息会移除当前 Token。

