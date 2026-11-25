# 需求、场景与证据追踪

更新时间：2026-10-29

状态含义：`verified` 表示当前仓库有可复核的自动或设备证据；`partial` 表示主要路径已有证据但仍有明确缺口；`blocked` 表示需要设备、账号、外部服务或发布配置；`planned` 表示尚未实现。

## 功能需求

| 需求 | 验收场景 | 工作包 | 当前证据 | 状态 |
| --- | --- | --- | --- | --- |
| F-01 WebView 登录 | `AC-AF-01`、`AC-AF-06` | WP-12 | `LoginUrlPolicyTest` | partial |
| F-02 关注首页 | `AC-AF-02`、`AC-AF-03` | WP-BH-02、WP-DATA-01 | `HomeViewModelTest`、`BilibiliProtocolTest`、`BilibiliMapperTest` | partial |
| F-03 手动刷新 | `AC-AF-03`、`AC-AF-04` | WP-BH-02 | `HomeViewModelTest` 覆盖空、失败保留、重试和单请求 | partial |
| F-04 主动搜索 | `AC-SE-01` 至 `AC-SE-07` | WP-BH-03、WP-DATA-01 | `SearchViewModelTest` 覆盖空、失败重试与竞态 | partial |
| F-05 原生播放 | `AC-PD-02` 至 `AC-PD-04`、`AC-PD-09/10` | WP-PLAY-01、WP-PLAYER-UI、WP-12 | [Android 16 首帧、换线、解码回退与手势](stages/player-ui/verification.md) | verified |
| F-06 评论默认隐藏 | `AC-PD-01` | WP-BH-04 | `VideoViewModelTest.opening video loads detail and playback without comments` | verified |
| F-07 手动筛选评论 | `AC-PD-05`、`AC-PD-06` | WP-BH-04、WP-DISC-01 | `VideoViewModelTest`、`CommentQualityFilterTest` | partial |
| F-08 AI 提炼 | `AC-PD-07`、`AC-PD-08` | WP-AI-01 | `AiCommentSummarizerTest` | partial |
| F-09 AI 服务配置 | `AC-PD-08`、`AC-AS-07` | WP-BH-05 | `SettingsViewModelTest` | partial |
| F-10 Agent 不进入生产 | `AC-AS-01`、`AC-AS-02` | WP-AGENT-ISO | `SettingsViewModelTest`、`AgentBoundaryTest` | verified |
| F-11 Agent 无跨模块操作 | `AC-AS-03`、`AC-AS-05` | WP-AGENT-ISO | `AgentBoundaryTest` 双向依赖检查 | verified |
| F-12 Agent 无生产入口 | `AC-AS-04`、`AC-AS-05` | WP-AGENT-ISO | 生产装配无引用，启动清理历史秘密；模拟器端口扫描待补 | partial |
| F-13 AI 密钥管理 | `AC-AS-07` | WP-BH-05、WP-12 | `SettingsViewModelTest`；Keystore 设备验收待补 | partial |

## 非功能需求

| 需求 | 验收场景 | 工作包 | 当前证据 | 状态 |
| --- | --- | --- | --- | --- |
| N-01 无算法投喂 | `AC-AF-02`、`AC-SE-07`、`AC-PD-01` | WP-DATA-01 | 脱敏 fixture、联盟/非视频过滤与调用隔离测试 | partial |
| N-02 评论最少加载 | `AC-PD-01` | WP-BH-04 | `VideoViewModelTest` 证明打开视频不触发评论；模拟器网络断言待补 | partial |
| N-03 Agent 模块隔离 | `AC-AS-02`、`AC-AS-03` | WP-AGENT-ISO | `AgentBoundaryTest` 双向依赖检查 | verified |
| N-04 禁止明文外网 | `AC-PD-03`、`AC-PD-04` | WP-12 | URL 安全测试；Manifest 合并与设备网络验收待补 | partial |
| N-05 失败可解释 | 各功能异常场景 | WP-04、WP-BH-02 至 WP-BH-05 | ViewModel 与 AI 部分错误测试 | partial |
| N-06 视觉降噪 | `AC-AF-02`、`AC-PD-01`、`AC-PD-05` | WP-12 | 模拟器截图与视觉走查待补 | blocked |
| N-07 可访问性 | `AC-AF-01`、`AC-PD-04` | WP-12 | 大字、触控与 TalkBack 设备验收待补 | blocked |
| N-08 构建可复现 | `AC-AF-02` | WP-00 | alpha.1 源码已归档；本机缓存下干净检出全量构建通过；无缓存环境待补 | partial |
| N-09 内容安全 | `AC-PD-05`、`AC-PD-07` | WP-DISC-01 | `CommentQualityFilterTest` 7 项、`AiCommentSummarizerTest`；真实语料待补 | partial |
| N-10 Agent 秘密隔离 | `AC-AS-07` | WP-AGENT-ISO | 不生成 Token，启动仅保留 AI Key；Agent 无应用依赖 | verified |

## 当前阶段门

阶段状态与推进顺序见 [交付路线](agent-delivery-roadmap.md)。本表只维护需求、验收场景与证据的对应关系。
