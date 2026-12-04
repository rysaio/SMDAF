# SMDAF 仓库模块入口地图

> 本文件为代码定位唯一索引。修改功能前先按模块找到对应入口文件，避免全仓通读。  
> 14 个 Gradle 模块，职责与依赖见 [项目结构](docs/architecture/structure.md) 和 [ADR-0008](docs/adr/0008-multi-module-build-and-state-ownership.md)。

## 1. 应用装配与导航

| 模块 | 入口文件 | 职责边界 |
| --- | --- | --- |
| 进程与宿主 | [SmdafApplication.kt](app/src/main/java/com/smdaf/app/SmdafApplication.kt)、[MainActivity.kt](app/src/main/java/com/smdaf/app/MainActivity.kt) | 初始化 `AppContainer`，挂载 `SmdafTheme` 与 `SmdafApp` |
| 路由外壳 | [SmdafApp.kt](app/src/main/java/com/smdaf/app/SmdafApp.kt) | Navigation 3 路由分发、页面作用域、共享根页面状态、小窗与底部导航栏 |
| 依赖容器 | [AppContainer.kt](app/src/main/java/com/smdaf/app/di/AppContainer.kt)、[PageViewModels.kt](app/src/main/java/com/smdaf/app/di/PageViewModels.kt)、[NavigationViewModel.kt](app/src/main/java/com/smdaf/app/di/NavigationViewModel.kt) | 统一装配 Room 数据库、OkHttp、CookieManager、API、仓库、聚合分类存储、可复用播放宿主与会话清理 |
| 导航栈 | [AppNavigator.kt](core/navigation/src/main/java/com/smdaf/app/navigation/AppNavigator.kt) | `AppRoute`、`VideoTransitionSeed` 定义与返回栈操作（`Following`/`Search`/`Library`/`Settings`/`Login`/`Video`/`Author`） |

## 2. 功能模块入口（`feature/*`）

每个功能包均通过唯一的 `*Entry.kt` 对 `SmdafApp` 暴露 ViewModel 与事件回调驱动的 Screen 入口；装配集中在 `app/di`：

| 功能 | Scope | 入口文件 | 核心实现与归口测试 |
| --- | --- | --- | --- |
| 首页关注 | `home` | [HomeEntry.kt](feature/home/src/main/java/com/smdaf/app/feature/home/HomeEntry.kt) | [HomeViewModel.kt](feature/home/src/main/java/com/smdaf/app/feature/home/HomeViewModel.kt) · [FollowingScreen.kt](feature/home/src/main/java/com/smdaf/app/feature/home/FollowingScreen.kt) · [FollowingTopStrip.kt](feature/home/src/main/java/com/smdaf/app/feature/home/FollowingTopStrip.kt) · [AllSubscriptionsSheet.kt](feature/home/src/main/java/com/smdaf/app/feature/home/AllSubscriptionsSheet.kt) · [SubscriptionCreatorRow.kt](feature/home/src/main/java/com/smdaf/app/feature/home/SubscriptionCreatorRow.kt) · [CreatorGroupSheet.kt](feature/home/src/main/java/com/smdaf/app/feature/home/CreatorGroupSheet.kt) · `HomeViewModelTest` · `FollowingRepositoryTest` · `CreatorGroupStoreTest` |
| UP 主作者页 | `author` | [AuthorEntry.kt](feature/author/src/main/java/com/smdaf/app/feature/author/AuthorEntry.kt) | [AuthorViewModel.kt](feature/author/src/main/java/com/smdaf/app/feature/author/AuthorViewModel.kt) · [AuthorScreen.kt](feature/author/src/main/java/com/smdaf/app/feature/author/AuthorScreen.kt) · `AuthorViewModelTest` |
| 主动搜索 | `search` | [SearchEntry.kt](feature/search/src/main/java/com/smdaf/app/feature/search/SearchEntry.kt) | [SearchViewModel.kt](feature/search/src/main/java/com/smdaf/app/feature/search/SearchViewModel.kt) · [SearchScreen.kt](feature/search/src/main/java/com/smdaf/app/feature/search/SearchScreen.kt) · `SearchViewModelTest` |
| 我的片库 | `library` | [LibraryEntry.kt](feature/library/src/main/java/com/smdaf/app/feature/library/LibraryEntry.kt) | [LibraryViewModel.kt](feature/library/src/main/java/com/smdaf/app/feature/library/LibraryViewModel.kt) · [LibraryScreen.kt](feature/library/src/main/java/com/smdaf/app/feature/library/LibraryScreen.kt) · `LibraryViewModelTest` · `LibraryStoreTest` |
| 视频与讨论 | `video` | [VideoEntry.kt](feature/video/src/main/java/com/smdaf/app/feature/video/VideoEntry.kt) | [VideoViewModel.kt](feature/video/src/main/java/com/smdaf/app/feature/video/VideoViewModel.kt) · [VideoScreen.kt](feature/video/src/main/java/com/smdaf/app/feature/video/VideoScreen.kt) · [VideoTransitionHost.kt](feature/video/src/main/java/com/smdaf/app/feature/video/VideoTransitionHost.kt) · [ActivePlaybackHost.kt](core/playback/src/main/java/com/smdaf/app/feature/video/player/ActivePlaybackHost.kt) · [MiniPlayerBar.kt](core/playback/src/main/java/com/smdaf/app/feature/video/player/MiniPlayerBar.kt) · `player/*` · `VideoViewModelTest` · `PlayerLogicTest` |
| 设置 | `settings` | [SettingsEntry.kt](feature/settings/src/main/java/com/smdaf/app/feature/settings/SettingsEntry.kt) | [SettingsViewModel.kt](feature/settings/src/main/java/com/smdaf/app/feature/settings/SettingsViewModel.kt) · [SettingsScreen.kt](feature/settings/src/main/java/com/smdaf/app/feature/settings/SettingsScreen.kt) · `SettingsViewModelTest` |
| WebView 登录 | `login` | [LoginEntry.kt](feature/login/src/main/java/com/smdaf/app/feature/login/LoginEntry.kt) | [LoginScreen.kt](feature/login/src/main/java/com/smdaf/app/feature/login/LoginScreen.kt) · [LoginUrlPolicy.kt](feature/login/src/main/java/com/smdaf/app/feature/login/LoginUrlPolicy.kt) · `LoginUrlPolicyTest` |

## 3. 领域契约与数据层（`domain/*`、`data/*`、`core/*`）

| 层次 | Scope | 入口文件 | 职责与归口测试 |
| --- | --- | --- | --- |
| 通用领域模型 | `ui` | [Models.kt](core/model/src/main/java/com/smdaf/app/domain/Models.kt) | 关注流、搜索视频、视频详情、评论筛选与 AI 设置纯 Kotlin 模型 |
| 作者领域模型 | `author` | [AuthorModels.kt](core/model/src/main/java/com/smdaf/app/domain/AuthorModels.kt) | UP 主资料、投稿分页、动态图文/视频/转发、UP 主搜索结果模型 |
| B 站协议与选流 | `bilibili` | [BilibiliApi.kt](core/data/src/main/java/com/smdaf/app/data/bilibili/BilibiliApi.kt)、[WbiSigner.kt](core/data/src/main/java/com/smdaf/app/data/bilibili/WbiSigner.kt)、[BilibiliMappers.kt](core/data/src/main/java/com/smdaf/app/data/bilibili/BilibiliMappers.kt)、[PlaybackResolver.kt](core/data/src/main/java/com/smdaf/app/data/bilibili/PlaybackResolver.kt)、[PlaybackSelector.kt](core/data/src/main/java/com/smdaf/app/data/bilibili/PlaybackSelector.kt) | 接口映射、WBI 签名、流选线 · `BilibiliProtocolTest` · `BilibiliMapperTest` · `PlaybackSelectorTest` |
| 业务仓库 | `home`/`author` | [FollowingRepository.kt](core/data/src/main/java/com/smdaf/app/data/feed/FollowingRepository.kt)、[CreatorGroupStore.kt](core/data/src/main/java/com/smdaf/app/data/feed/CreatorGroupStore.kt)、[AuthorRepository.kt](core/data/src/main/java/com/smdaf/app/data/author/AuthorRepository.kt) | 关注动态内存状态/独立动态翻页、聚合 UP 分类持久化、UP 主资料与首屏投稿/合集缓存 |
| 队列与推荐 | `video`/`search` | [PlaybackQueueStore.kt](core/data/src/main/java/com/smdaf/app/data/playlist/PlaybackQueueStore.kt)、[RecommendationEngine.kt](core/data/src/main/java/com/smdaf/app/data/recommend/RecommendationEngine.kt)、[RecommendationRepository.kt](core/data/src/main/java/com/smdaf/app/data/recommend/RecommendationRepository.kt)、[PreferenceProfileStore.kt](core/data/src/main/java/com/smdaf/app/data/recommend/PreferenceProfileStore.kt) | YouTube 播放列表状态、端侧画像与高质量差异化推荐 |
| 讨论与 AI | `discussion` | [DiscussionService.kt](core/data/src/main/java/com/smdaf/app/data/comments/DiscussionService.kt)、[AiCommentSummarizer.kt](core/data/src/main/java/com/smdaf/app/data/ai/AiCommentSummarizer.kt) | 显式评论抓取、过滤与总结 · `CommentQualityFilterTest` · `AiCommentSummarizerTest` |
| 本地 Room 数据层 | `library`/`home` | [SmdafDatabase.kt](core/data/src/main/java/com/smdaf/app/data/local/SmdafDatabase.kt)、[SmdafEntities.kt](core/data/src/main/java/com/smdaf/app/data/local/SmdafEntities.kt)、[LibraryDao.kt](core/data/src/main/java/com/smdaf/app/data/local/LibraryDao.kt)、[CreatorGroupDao.kt](core/data/src/main/java/com/smdaf/app/data/local/CreatorGroupDao.kt)、[LibraryLocalDataSource.kt](core/data/src/main/java/com/smdaf/app/data/local/LibraryLocalDataSource.kt)、[LegacyLibraryMigrator.kt](core/data/src/main/java/com/smdaf/app/data/local/LegacyLibraryMigrator.kt)、[PlaybackProgressDao.kt](core/data/src/main/java/com/smdaf/app/data/local/PlaybackProgressDao.kt)、[PageStateSnapshotDao.kt](core/data/src/main/java/com/smdaf/app/data/local/PageStateSnapshotDao.kt) | Room SQLite 数据库（`smdaf.db` v2，`MIGRATION_1_2` 无损升级，schema 导出至 `core/data/schemas/`）：片库表、聚合 UP 分类表及预留表 |
| 本地偏好/密钥/片库 | `settings`/`library` | [SettingsStore.kt](core/data/src/main/java/com/smdaf/app/core/settings/SettingsStore.kt)、[SecretVault.kt](core/data/src/main/java/com/smdaf/app/core/security/SecretVault.kt)、[LibraryStore.kt](core/data/src/main/java/com/smdaf/app/data/library/LibraryStore.kt) | DataStore 设置（带损坏恢复）、Keystore AI 密钥、Room 驱动的本地历史/无限收藏/点赞/搜索记录 |

## 4. 共享展示与隔离区

- **共享 UI（`ui`）**：[Components.kt](core/ui/src/main/java/com/smdaf/app/ui/components/Components.kt)、[YouTubeVideoCard.kt](core/ui/src/main/java/com/smdaf/app/ui/components/YouTubeVideoCard.kt)、[NavHost.kt](core/ui/src/main/java/com/smdaf/app/ui/components/NavHost.kt)、[SharedVideoCover.kt](core/ui/src/main/java/com/smdaf/app/ui/components/SharedVideoCover.kt)、[TabPager.kt](core/ui/src/main/java/com/smdaf/app/ui/components/TabPager.kt)、[FeedChromeScroll.kt](core/ui/src/main/java/com/smdaf/app/ui/components/FeedChromeScroll.kt)、[RootBottomBar.kt](core/ui/src/main/java/com/smdaf/app/ui/components/RootBottomBar.kt)、[VerticalFeedList.kt](core/ui/src/main/java/com/smdaf/app/ui/components/VerticalFeedList.kt)、[DisplayRefreshRate.kt](core/ui/src/main/java/com/smdaf/app/ui/DisplayRefreshRate.kt)、[Formatting.kt](core/ui/src/main/java/com/smdaf/app/ui/Formatting.kt)、[Theme.kt](core/ui/src/main/java/com/smdaf/app/ui/theme/Theme.kt)、[Typography.kt](core/ui/src/main/java/com/smdaf/app/ui/theme/Typography.kt) · `UiCoreTest` · `AppNavigatorTest`。
- **设计系统（`ui/designsystem`）**：[SmdafTokens.kt](core/ui/src/main/java/com/smdaf/app/ui/designsystem/SmdafTokens.kt)、[SmdafSurfaces.kt](core/ui/src/main/java/com/smdaf/app/ui/designsystem/SmdafSurfaces.kt)、[TranslucentBar.kt](core/ui/src/main/java/com/smdaf/app/ui/designsystem/TranslucentBar.kt)、[SmdafIcons.kt](core/ui/src/main/java/com/smdaf/app/ui/designsystem/SmdafIcons.kt) · [design-system.md](docs/design/design-system.md)。
- **模块测试**：各模块的 `src/test` 验证所属实现；`app/src/test` 保留跨模块 `AgentBoundaryTest`；协程测试工具位于 `core/model/src/testFixtures`。
- **休眠 Agent（`agent`）**：[AgentGateway.kt](agent/src/main/java/com/smdaf/app/agent/gateway/AgentGateway.kt)、[AgentToolProvider.kt](agent/src/main/java/com/smdaf/app/agent/tools/AgentToolProvider.kt)、[integrations/agent-bridge](integrations/agent-bridge/README.md) · `AgentGatewayTest`。

## 5.本地存储与缓存位置：

- 结构化片库与预留持久化表：`core/data/src/main/java/com/smdaf/app/data/local/`（Room 数据库 `SmdafDatabase`，业务层经接口解耦以支持 JVM 单测）
- 标量偏好：`core/settings/SettingsStore.kt` 与 `data/recommend/PreferenceProfileStore.kt`（Preferences DataStore，配置损坏恢复）
- 敏感密钥：`core/security/SecretVault.kt`（Android Keystore AES-GCM）
- 内存与磁盘缓存：`data/bilibili/TtlLruCache.kt`（有界 TTL/LRU）、`SmdafApplication.kt`（Coil 图片缓存）、`feature/video/player/MediaCache.kt`（Media3 音视频缓存）


> **空间边界**：临时脚本/日志放入 `.tmp/`；日常测试包落盘 `artifacts/dev/smdaf-dev.apk`，正式版本产物归档在 `artifacts/releases/v<version>/`；不在根目录或源码目录堆放零散测试与临时文件。
