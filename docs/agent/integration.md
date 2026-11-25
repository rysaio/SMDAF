# Agent 接入状态

状态：suspended

当前 SMDAF 不提供 Agent 接入：

- 设置页没有 Agent 开关、端口或 Token。
- 应用不启动 HTTP/MCP 服务。
- `integrations/agent-bridge` 没有可连接的应用端口。
- 外部客户端不能刷新关注、搜索、打开视频、读取评论或调用 AI。

不要在 OpenClaw、DSH 或其他客户端中配置 SMDAF。

## 恢复条件

恢复 Agent 前必须：

1. 新增 ADR，明确独立宿主接口和权限模型。
2. 禁止 Agent 直接依赖应用数据、导航、功能页或依赖注入。
3. 通过生产零引用、Agent 零应用依赖和模拟器端口隔离测试。
4. 重新评估是否需要独立 Gradle 模块。

休眠协议设计仅见 [protocol.md](protocol.md) 与 [openapi.yaml](openapi.yaml)。
