# Agent HTTP 协议与工具约定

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

协议版本返回 `2025-06-18`。服务无状态，不返回 `Mcp-Session-Id`，不提供服务端推送流。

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

## 工具数据约定

- 时间统一使用 ISO-8601 字符串或 Unix epoch 秒，具体工具定义会标明。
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

