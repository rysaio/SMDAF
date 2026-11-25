# Agent Gateway 与安全

状态：suspended。当前生产应用不创建 Agent Gateway，不显示设置入口，不启动监听端口，
也不提供关注、搜索、导航、评论或 AI 的 Agent 调用路径。

以下内容仅保留休眠协议和安全调研，用于未来独立实现参考，不代表当前可用能力。

## 最终边界

- Agent 包不得依赖应用的数据、导航、功能页、依赖注入或容器。
- 其他生产包不得引用 Agent 包。
- 当前版本不生成 Agent Token，不开放 HTTP/MCP/stdio 接入。
- 启动时清理除 AI Key 外的历史秘密，移除旧版本可能遗留的 Agent Token。
- `app/src/test/.../AgentBoundaryTest` 检查上述依赖方向。

## 历史设计目标

让 OpenClaw、DSH 或其他 Agent 发现并操作 SMDAF 的语义能力，同时避免开放任意页面执行、原始 Cookie 或无边界的设备控制。

## 协议面

- MCP：`POST /mcp`，JSON-RPC 2.0，协议版本 `2025-06-18`。
- REST：`/v1/*`，统一 JSON envelope。
- 工具发现：MCP `tools/list` 或 `GET /v1/tools`。
- 工具调用：MCP `tools/call` 或 `POST /v1/tools/call`。
- 通用 stdio 适配器：`integrations/agent-bridge/src/smdaf_mcp_stdio.py`。

## 网络与鉴权

以下是未来恢复时的候选约束，当前均未启动：

- 默认关闭。
- 绑定 `127.0.0.1`，不监听 `0.0.0.0`。
- 未来若恢复，所有能力请求必须要求 Bearer Token。
- 未来 Token 设计使用 SecureRandom 生成、Keystore 加密保存并可轮换；当前不生成。
- 未来请求头含 Origin 时仅接受 localhost；当前没有可达请求。
- 未来仍需请求体和请求头限制及 Socket 超时。
- 不接受任意 URL、脚本、点击坐标或文件路径参数。

电脑端连接手机时使用 `adb forward`。这把 Android 设备回环端口映射到电脑回环端口，不要求手机监听局域网。

## 工具白名单

下表是休眠语义记录，当前没有生产 Provider 注册这些工具。

| 工具 | 类型 | 说明 |
| --- | --- | --- |
| `get_app_context` | 只读 | 当前页面、登录状态、关注流数量 |
| `refresh_following` | 网络写状态 | 刷新关注动态 |
| `search_videos` | 只读网络 | 主动搜索视频 |
| `get_video` | 只读网络 | 视频基础信息 |
| `open_video` | UI 导航 | 打开视频，不加载评论 |
| `get_filtered_comments` | 只读网络 | 显式读取筛选评论 |
| `summarize_comments` | 只读网络 | 显式筛选并调用 AI |
| `navigate` | UI 导航 | 只允许 following、search、settings |

工具结果不包含：

- Cookie、AI 密钥或 Agent Token。
- 视频播放签名 URL。
- 未筛选评论。
- 任意网页 DOM 或脚本执行结果。

## MCP 约束

服务是无状态 JSON 响应实现，不分配 `Mcp-Session-Id`。`GET /mcp` 返回 405 和 `Allow: POST`，不提供服务端推送流。对于只需请求/响应的客户端，这满足基本工具调用；依赖 SSE 服务端推送的客户端应使用项目内的 stdio 适配器。

通知请求返回 HTTP 202 且无正文。工具执行错误放在 `tools/call` 结果的 `isError` 中，协议级错误使用 JSON-RPC error。

## 威胁模型

| 威胁 | 缓解 |
| --- | --- |
| 局域网其他设备直接连接 | 当前不启动端口；未来仍只绑定回环地址 |
| 恶意网页通过浏览器访问 localhost | 当前无可达端口；未来恢复需 Origin、Bearer Token、无 CORS |
| 电脑上其他本地进程探测 | 当前不监听；未来恢复需默认关闭、随机 Token、可轮换 |
| 日志泄漏密钥 | 不记录 Authorization、Cookie、正文密钥 |
| Agent 越权跨模块操作 | 当前 Agent 完全脱离生产装配；未来禁止直接恢复跨模块写操作 |
| Agent 触发评论自动抓取 | 当前无 Agent 路由；未来也不得自动触发评论 |
| 应用被休眠后端口残留 | 进程终止即关闭 Socket；设置关闭立即 close |

## 审计

内存保留最近 50 条调用摘要，包括时间、路径、工具名和成功状态。审计不持久化，也不记录完整请求体。

