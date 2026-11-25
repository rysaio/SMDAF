# 文档导航

产品规格说明行为，架构文档说明当前实现，交付记录说明验证结果。
工程操作从根 [README](../README.md) 和 [脚本说明](../scripts/README.md) 开始。

## 常用入口

- [项目结构与包依赖](architecture/structure.md)
- [架构总览与数据流](architecture/overview.md)
- [当前状态](delivery/status.md)
- [测试与验收标准](delivery/test-and-acceptance.md)
- [Android 16 模拟器验证](delivery/emulator-validation.md)
- [版本流程](delivery/version-workflow.md)

## 产品与设计

- [愿景与边界](product/vision.md)、[需求规格](product/requirements.md)、[用户旅程](product/journeys.md)
- [账号与关注](product/specs/account-and-following.md)
- [主动搜索](product/specs/search.md)
- [播放与讨论](product/specs/playback-and-discussion.md)
- [Agent 与安全](product/specs/agent-and-security.md)
- [体验与交互](design/experience.md)、[视觉系统](design/visual-system.md)

## 架构与调研

- [数据、网络与播放](architecture/data-and-playback.md)
- [评论筛选与 AI](architecture/comments-and-ai.md)
- [Agent 隔离与安全](architecture/agent-gateway.md)
- [架构决策索引](adr/README.md)
- [Android 架构参考](research/architecture-references.md)
- [DeepSeek 刷 B 站与手机独立运行](research/mobile-agent-projects-2026-10.md)
- [接口探测记录](research/api-probes.md)、[来源与引用](research/sources.md)
- [第三方播放实践与 CDN 403 对照](research/third-party-playback-practices-2026-10.md)
- [播放器界面与控制层实现调研](research/player-ui-references-2026-10.md)

## 计划与交付

- [交付路线](delivery/agent-delivery-roadmap.md)
- [风险](delivery/risks.md)、[需求与证据追踪](delivery/traceability.md)
- [alpha.1 版本记录](delivery/releases/0.1.0-alpha.1.md)
- [alpha.1 阶段验证](delivery/stages/alpha1/verification.md)
- [alpha.2 播放修复验证](delivery/stages/playback-fix/verification.md)
- [扁平播放器界面](delivery/stages/player-ui/verification.md)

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
- JVM 测试优先覆盖业务行为、状态与风险边界；设备记录包含版本、日期、设备/API、网络条件和脱敏结论。
- 阶段原始证据放在 `delivery/stages/<stage>/evidence/<run>/` 并保持 Git 忽略；可审阅结论写入阶段 Markdown。
- 发布前更新当前状态、版本记录和已知限制；调研结论附来源与日期。
