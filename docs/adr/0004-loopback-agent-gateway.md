# 本机回环 Agent Gateway 与语义工具白名单

状态：superseded by [ADR-0007](0007-suspend-and-isolate-agent.md)

应用内提供默认关闭的 Agent Gateway，绑定 `127.0.0.1`，以 Bearer Token 鉴权，同时提供 MCP、REST 和 stdio 适配方式。外部 Agent 使用刷新关注、搜索、打开视频、读取筛选评论等语义工具，不获得 Cookie、播放 URL 或任意 UI 执行能力。

## 考虑过的方案

- 局域网开放 HTTP：便于远端接入，但暴露面和发现风险过高。
- USB/ADB 控制 UI 坐标：通用但脆弱，容易越权，无法形成稳定产品接口。
- 本机语义工具 + ADB 端口转发：需要 ADB，但边界明确、协议稳定、测试成本低。

## 后果

Gateway 随应用进程运行，不保证后台常驻。依赖 SSE 服务端推送的 MCP 客户端可能更偏好 stdio 适配器。Token 需要默认隐藏和可轮换。

