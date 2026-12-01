# 架构总览

## 目标

架构需要同时保证三件事：

1. 内容来源不会在重构中悄悄变成推荐流。
2. 评论与 AI 遵守“显式请求 + 先筛选”的顺序。
3. Agent 不进入生产运行时，敏感凭据和主应用模块保持隔离。

## 分层

```mermaid
flowchart LR
    UI[Compose UI] --> VM[ViewModels]
    VM --> STATE[Repositories / Services]
    STATE --> BILI[Bilibili Web API adapter]
    STATE --> FILTER[Local comment filter]
    STATE --> AI[OpenAI-compatible client]
    STATE --> PLAYBACK[Playback resolver]
    UI --> PLAYER[Media3 ExoPlayer]
    PLAYBACK --> PLAYER
```

UI 只消费状态和发出意图。ViewModels 将用户意图转为用例调用。Repository/Service
负责网络、筛选与 AI。Agent 休眠骨架不连接此数据流。

`MainActivity` 提供 Android 入口，`SmdafApplication` 创建 `AppContainer`，
`SmdafApp` 绑定导航、ViewModel 和 Compose 主题。页面依赖由 `app/di` 装配，
功能模块接收状态与回调。目录与模块依赖见 [项目结构](structure.md)。

## 关键数据流

### 关注更新

`WebView CookieManager -> BilibiliApi -> FollowingRepository -> HomeViewModel -> FollowingScreen`

只有视频动态被映射为 `SubscriptionVideo`。推荐原因、相关卡片和其他动态类型没有进入领域模型。

### 主动搜索

`SearchScreen 提交 -> SearchViewModel -> BilibiliApi.search -> SearchVideo`

输入变化只更新 UI 文本，不触发请求。联盟推广字段在映射时被丢弃。

### 视频播放

`视频详情 -> BilibiliApi.playUrl -> PlaybackResolver -> PlaybackSource -> Media3`

应用不嵌入 B 站网页播放器。播放流 URL 只在内存中使用。

### 评论与 AI

`显式操作 -> DiscussionService -> 抓取少量评论 -> CommentQualityFilter -> UI 或 AI`

任何展示或总结路径都必须经过同一个筛选器。视频初始化不调用 `DiscussionService`。

### Agent

Agent Gateway 和工具注册器不进入生产装配。当前没有外部客户端入口、监听端口、
Agent Token 或跨模块调用路径。休眠 Agent 包也不能引用应用数据、导航或功能模块。

## 线程与生命周期

- 网络请求在 `Dispatchers.IO` 执行。
- 详情页 ViewModel 绑定 Navigation 3 条目；首页、片库与设置按宿主范围共享。
- 轻量页面状态通过 SavedStateHandle 恢复，Room 数据经 Flow 与 LiveData 驱动界面。
- ExoPlayer 由应用播放宿主复用，视频详情、小窗与后台服务共享会话。
- Agent 不随应用启动，不占用进程生命周期或网络端口。
- 评论筛选是纯本地同步计算，在 IO 请求返回后执行。

## 当前模块策略

应用壳、五个共享模块、七个业务模块与休眠 Agent 分别构建，共 14 个模块。
功能模块经共享能力协作，应用壳负责装配；生产依赖图不包含 Agent。
该取舍见 [ADR-0008](../adr/0008-multi-module-build-and-state-ownership.md)。

## 质量属性

- **可替换性**：B 站适配器与 AI 客户端是独立类，UI 不依赖原始 JSON。
- **可测试性**：评论筛选和播放源选择可在 JVM 单元测试中验证。
- **Agent 隔离**：生产不引用 Agent，Agent 不引用应用模块。
- **可解释失败**：不同失败域映射为用户可行动的消息。

