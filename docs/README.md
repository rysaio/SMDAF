# SMDAF 文档地图

本文档以 Android 官方架构指南和 `android/nowinandroid` 的组织方式为参考，把产品意图、设计、架构学习路径、模块边界、决策记录和交付验证分开维护。单一事实来源的优先级为：ADR 与需求规格高于实现说明，运行证据高于主观判断。

## 阅读顺序

| 目录 | 回答的问题 | 主要读者 |
| --- | --- | --- |
| `01-product` | 为什么做、做什么、明确不做什么 | 产品、设计、开发 |
| `02-design` | 用户如何完成任务、界面如何表达优先级 | 设计、Android 开发 |
| `03-architecture` | 系统如何分层、数据如何流动、安全边界在哪里 | Android 开发、审查者 |
| `04-research` | 哪些事实经过验证、依据是什么、还有什么未知 | 所有参与者 |
| `05-delivery` | 如何实施、如何验收、当前状态和风险 | 开发、测试、发布 |
| `06-agent` | 外部 Agent 如何连接与调用 | Agent 集成者、安全审查者 |
| `adr` | 哪些难以逆转的决定已经冻结，原因是什么 | 所有参与者 |

## 文档索引

### 产品

- [愿景与产品边界](01-product/vision.md)
- [需求规格](01-product/requirements.md)
- [用户旅程](01-product/journeys.md)

### 设计

- [体验与交互设计](02-design/experience.md)
- [视觉系统](02-design/visual-system.md)

### 架构

- [架构总览](03-architecture/overview.md)
- [模块与包结构](03-architecture/module-map.md)
- [代码结构承载](03-architecture/structure.md)
- [系统区域关系](03-architecture/system-map.md)
- [数据、网络与播放](03-architecture/data-and-playback.md)
- [评论筛选与 AI](03-architecture/comments-and-ai.md)
- [Agent Gateway 与安全](03-architecture/agent-gateway.md)

### 调研

- [调研总结](04-research/summary.md)
- [Agent 编程文档框架调研](04-research/agent-documentation-frameworks-2026-10.md)
- [Android 架构参考与适配](04-research/architecture-references.md)
- [DeepSeek 刷 B 站与手机独立运行](04-research/mobile-agent-projects-2026-10.md)
- [接口探测记录](04-research/api-probes.md)
- [来源与引用](04-research/sources.md)

### 交付

- [实施计划](05-delivery/plan.md)
- [Agent 驱动交付路线](05-delivery/agent-delivery-roadmap.md)
- [行为与数据闭环工作包](05-delivery/roadmap-details/behavior-and-data.md)
- [工具链、Agent 协议与发布门禁](05-delivery/roadmap-details/agent-and-release.md)
- [结构推进路线](05-delivery/architecture-roadmap.md)
- [当前状态](05-delivery/status.md)
- [重点问题与风险](05-delivery/risks.md)
- [测试与验收](05-delivery/test-and-acceptance.md)
- [本次验证记录](05-delivery/verification.md)

### Agent 接入

- [OpenClaw、DSH 与通用 MCP 接入](06-agent/integration.md)
- [HTTP 协议与工具约定](06-agent/protocol.md)
- [OpenAPI 描述](06-agent/openapi.yaml)

### 架构决策

- [ADR 索引](adr/README.md)

## 维护规则

- 需求变化先更新 `01-product`，再更新实现和验收项。
- 架构选择发生实质变化时新增 ADR，并标记被替代的 ADR。
- 调研结论附来源或探测日期；推断必须写成推断。
- 发布前更新 `05-delivery/status.md`，不得用旧构建结果证明新代码。
- 临时验证文件放在项目内独立临时目录，不提交到版本库。

