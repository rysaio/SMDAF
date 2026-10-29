# SMDAF 文档与工程标准

本文件是文档、规格、任务、测试和工程标准的统一入口。产品范围、架构事实、ADR 和协议继续由各目录承载。

## 工作流

```text
constitution
  -> specify
  -> clarify
  -> plan
  -> checklist
  -> tasks
  -> analyze
  -> implement
  -> converge
```

- `product` 定义 what、why、边界和非目标。
- `product/specs` 定义用户场景、异常、验收和证据。
- `architecture` 与 ADR 定义 how、取舍和后果。
- `delivery` 定义执行顺序、任务、门禁和当前状态。
- `agent` 定义协议、参数、错误和安全边界。
- `converge` 对照需求、场景、任务、代码与当前证据。

## 功能规格

v0.1 使用四份用户任务纵切片：

- [账号与关注规格](product/specs/account-and-following.md)，场景 `AC-AF-*`
- [主动搜索规格](product/specs/search.md)，场景 `AC-SE-*`
- [播放与讨论规格](product/specs/playback-and-discussion.md)，场景 `AC-PD-*`
- [Agent 与安全规格](product/specs/agent-and-security.md)，场景 `AC-AS-*`

每份规格包含：

- 状态、版本、需求 ID、来源和非目标。
- 用户结果、前置条件和可观察行为。
- 主流程、异常、边界和数据协议。
- 不变量、未决问题和验证证据。

场景使用 `AC-xx-01` 编号，并记录：

| 字段 | 要求 |
| --- | --- |
| 类型 | 主流程、异常或边界 |
| Given | 用户、账号、网络、配置和设备条件 |
| When | 用户或系统动作 |
| Then | 可观察结果 |
| 证据 | 测试名、报告或设备记录 |

每个 `F/N` 需求至少对应一个场景。产品规格引用需求 ID，不复制需求正文；类名、依赖和状态容器写入架构或任务。

## 任务与追踪

工作包使用稳定 ID，例如 `WP-SEARCH-02`，包含：

- 需求与验收场景。
- 前置依赖。
- 允许写入的文件或目录。
- 单一可审阅步骤。
- 测试名称。
- 命令、报告、设备记录或协议响应。
- `draft`、`ready`、`in_progress`、`blocked`、`verified` 状态。

追踪链固定为：

```text
需求 ID -> 验收场景 -> 工作包 -> 测试/证据 -> 当前状态
```

当前逐项映射见 [需求、场景与证据追踪](delivery/traceability.md)。

`analyze` 在实现前只读检查需求、规格、计划和工作包之间的冲突、缺口和歧义。`converge` 在实现后检查遗漏并补写工作包。

## 测试与证据

- `verified` 仅由当前代码的测试、构建、设备或外部客户端证据支持。
- 历史结果进入历史记录；当前状态引用当前证据。
- JVM 测试覆盖纯逻辑、状态和数据契约。
- 业务功能测试覆盖成功、加载、空、失败、重试和关键时序。
- 设备测试记录设备、Android API、网络、日期和脱敏截图。
- 需求检查清单表示规格质量，功能完成状态由测试和验收证据决定。

## 工程标准

- v0.1 保持关注更新、主动搜索、原生播放、显式评论和可选 AI；Agent 暂停。
- 界面层、领域层和数据层保持单向数据流；状态由 ViewModel 暴露。
- 关注动态、评论显式触发、AI 密钥保护和 Agent 生产隔离属于产品不变量。
- 有长期影响和真实取舍的架构选择进入 ADR。
- 模块拆分由构建时间、测试隔离或复用收益驱动。
- 生产代码不引用 Agent；Agent 包不引用应用模块。
- 新能力先进入需求与规格，再进入任务、实现和验收。

## 文档层级

| 目录 | 回答的问题 | 主要读者 |
| --- | --- | --- |
| `product` | 为什么做、做什么、明确不做什么 | 产品、设计、架构 |
| `design` | 用户如何完成任务、界面如何表达优先级 | UI、Android 开发 |
| `architecture` | 系统如何分层、数据如何流动、安全边界在哪里 | Android 开发、审查者 |
| `delivery` | 如何实施、如何验收、当前状态和风险 | 开发、测试、发布 |
| `agent` | 休眠协议设计，当前不可接入 | 安全审查者 |
| `adr` | 做出的决定和原因 | 架构、设计者 |

## 文档索引

### 产品

- [愿景与产品边界](product/vision.md)
- [需求规格](product/requirements.md)
- [用户旅程](product/journeys.md)
- [账号与关注规格](product/specs/account-and-following.md)
- [主动搜索规格](product/specs/search.md)
- [播放与讨论规格](product/specs/playback-and-discussion.md)
- [Agent 与安全规格](product/specs/agent-and-security.md)

### 设计

- [体验与交互设计](design/experience.md)
- [视觉系统](design/visual-system.md)

### 架构

- [架构总览](architecture/overview.md)
- [模块与包结构](architecture/module-map.md)
- [代码结构承载](architecture/structure.md)
- [系统区域关系](architecture/system-map.md)
- [数据、网络与播放](architecture/data-and-playback.md)
- [评论筛选与 AI](architecture/comments-and-ai.md)
- [Agent 隔离与安全](architecture/agent-gateway.md)

### 调研

- [Android 架构参考与适配](research/architecture-references.md)
- [DeepSeek 刷 B 站与手机独立运行](research/mobile-agent-projects-2026-10.md)
- [接口探测记录](research/api-probes.md)
- [来源与引用](research/sources.md)

### 交付

- [实施计划](delivery/plan.md)
- [Agent 驱动交付路线](delivery/agent-delivery-roadmap.md)
- [行为与数据闭环工作包](delivery/roadmap-details/behavior-and-data.md)
- [工具链、Agent 隔离与发布门禁](delivery/roadmap-details/agent-and-release.md)
- [结构推进路线](delivery/architecture-roadmap.md)
- [当前状态](delivery/status.md)
- [重点问题与风险](delivery/risks.md)
- [测试与验收](delivery/test-and-acceptance.md)
- [版本流程](delivery/version-workflow.md)
- [模拟器到实机验证流程](delivery/device-validation.md)
- [需求、场景与证据追踪](delivery/traceability.md)
- [本次验证记录](delivery/verification.md)

### Agent 休眠设计

- [OpenClaw、DSH 与通用 MCP 接入](agent/integration.md)
- [HTTP 协议与工具约定](agent/protocol.md)
- [OpenAPI 描述](agent/openapi.yaml)

### 架构决策

- [ADR 索引](adr/README.md)

## 文档规则

- 需求变化先更新 `product`，再更新任务、实现和测试。
- 架构选择发生实质变化时新增 ADR，并标记被替代的 ADR。
- 调研结论附来源或探测日期。
- 发布前更新 `delivery/status.md`，并引用当前证据。
- 临时文件放在项目工作目录内的独立临时文件夹。
- 架构取舍进入 `docs/adr`；日常实现细节留在代码或任务文档。
- 实现后核对需求、设计、任务、代码和证据，并记录验收结果。
- 现有 `docs` 作为唯一文档事实来源，不创建平行的 `.specify`。
