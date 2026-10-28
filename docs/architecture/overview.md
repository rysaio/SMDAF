# 架构总览

## 目标

架构需要同时保证三件事：

1. 内容来源不会在重构中悄悄变成推荐流。
2. 评论、AI 与 Agent 都遵守“显式请求 + 先筛选”的顺序。
3. 敏感凭据和外部控制面有明确边界。

## 分层

```mermaid
flowchart LR
    UI[Compose UI] --> VM[ViewModels]
    VM --> STATE[Repositories / Services]
    AGENT[Agent Gateway] --> TOOLS[Agent Tool Registry]
    TOOLS --> STATE
    STATE --> BILI[Bilibili Web API adapter]
    STATE --> FILTER[Local comment filter]
    STATE --> AI[OpenAI-compatible client]
    STATE --> PLAYBACK[Playback resolver]
    UI --> PLAYER[Media3 ExoPlayer]
    PLAYBACK --> PLAYER
```

UI 只消费状态和发出意图。ViewModels 将用户意图转为用例调用。Repository/Service 负责网络、筛选与 AI。Agent Tool Registry 复用同一数据能力，不绕过业务边界。

## 关键数据流

### 关注更新

`WebView CookieManager -> BilibiliApi -> FollowingRepository -> HomeViewModel -> FollowingScreen`

只有视频动态被映射为 `SubscriptionVideo`。推荐原因、相关卡片和其他动态类型没有进入领域模型。

### 主动搜索

`SearchScreen 提交 -> SearchViewModel -> BilibiliApi.search -> SearchVideo`

输入变化只更新 UI 文本，不触发请求。联盟推广字段在映射时被丢弃。

### 视频播放

`视频详情 -> BilibiliApi.playUrl -> PlaybackResolver -> PlaybackSource -> Media3`

应用不嵌入 B 站网页播放器。播放流 URL 只在内存中使用，不向 Agent 暴露。

### 评论与 AI

`显式操作 -> DiscussionService -> 抓取少量评论 -> CommentQualityFilter -> UI 或 AI`

任何展示或总结路径都必须经过同一个筛选器。视频初始化不调用 `DiscussionService`。

### Agent

`外部客户端 -> AgentGateway 鉴权 -> AgentToolRegistry -> 同一 Repository/Service -> JSON 结果`

Agent 不能直接访问 Cookie、Token 存储或任意 UI。

## 线程与生命周期

- 网络请求在 `Dispatchers.IO` 执行。
- Compose 状态通过 `StateFlow` 暴露。
- ExoPlayer 与视频页组合生命周期绑定，离开页面时释放。
- Agent Gateway 随应用进程存在，由设置开关控制。
- 评论筛选是纯本地同步计算，在 IO 请求返回后执行。

## 当前模块策略

v0.1 使用单 `:app` Gradle 模块，内部按 feature、data、domain、agent 分包。功能还处于快速验证期，过早拆分会增加构建和导航成本。模块边界已经通过包依赖方向表达，达到稳定发布节奏后可并行拆分 `:core:model`、`:data:bilibili`、`:feature:*` 和 `:agent:gateway`。该取舍与拆分条件见 [ADR-0005](../adr/0005-single-gradle-module-with-package-boundaries.md)。

## 质量属性

- **可替换性**：B 站适配器与 AI 客户端是独立类，UI 不依赖原始 JSON。
- **可测试性**：评论筛选和播放源选择可在 JVM 单元测试中验证。
- **最小暴露**：Agent 工具返回语义结果，不返回 Cookie 或播放签名。
- **可解释失败**：不同失败域映射为用户可行动的消息。

