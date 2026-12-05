# 文档导航

产品规格说明行为，架构文档说明当前实现，交付记录说明验证结果。
工程操作从根 [README](../README.md) 和 [脚本说明](../scripts/README.md) 开始。

## 常用入口

- [项目结构与包依赖](architecture/structure.md)
- [架构总览与数据流](architecture/overview.md)
- [版本与发布流程](delivery/version-workflow.md)
- [本地开发测试包构建说明（非 Release）](delivery/dev-build.md)
- [开发经验记录](EXPERIENCE.md)
- [设计系统](design/design-system.md) · [体验与交互](design/experience.md)

## 架构与调研

- [数据、网络与播放](architecture/data-and-playback.md)
- [评论筛选与 AI](architecture/comments-and-ai.md)
- [Agent 隔离与安全](architecture/agent-gateway.md)
- [架构决策索引](adr/README.md)
- [参考来源](sources.md)
- [Android 架构参考](research/architecture-references.md)
- [第三方播放实践与 CDN 403 对照](research/third-party-playback-practices-2026-10.md)
- [关注页顶部磨砂与选中态调研](research/following-top-strip-2026-11.md)
- [YouTube 接入可行性与逆向风险分级](research/youtube-integration-2026-11.md)

## Agent 休眠设计

当前产品的 Agent 功能暂停。以下文档保留协议与接入设计：

- [OpenClaw、DSH 与通用 MCP 接入](agent/integration.md)
- [HTTP 协议与工具约定](agent/protocol.md)
- [OpenAPI 描述](agent/openapi.yaml)
- [外部适配器源码与测试](../integrations/agent-bridge/README.md)

## 维护约定

- 需求和边界以 `product` 为准，交互以 `design` 为准，依赖与实现以 `architecture` 为准；长期架构取舍进入 ADR。
- 保留需求 ID、验收场景、工作包、测试或证据的追踪关系，集中维护在追踪表。
- 规格使用可观察的用户行为表达；类名、状态容器和依赖方向留在架构文档。
- 工作包记录范围、依赖、验证方式与状态；同一事实通过链接引用。
- 当前状态引用最近一次验证；历史命令和结果留在所属阶段。
- JVM 测试优先覆盖业务行为、状态与风险边界。
- 发布前更新当前状态、版本记录和已知限制；调研结论附来源与日期。
