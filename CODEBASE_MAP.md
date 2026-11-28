# SMDAF 仓库模块入口地图

> 本文件为代码定位唯一索引。修改功能前先按模块找到对应入口文件，避免全仓通读。  
> 单 Gradle 模块 `:app`（见 [ADR-0005](docs/adr/0005-single-gradle-module-with-package-boundaries.md)），包边界由 `AgentBoundaryTest` 守卫。

## 1. 应用装配与导航

| 模块 | 入口文件 | 职责边界 |
| --- | --- | --- |
| 进程与宿主 | [SmdafApplication.kt](app/src/main/java/com/smdaf/app/SmdafApplication.kt)、[MainActivity.kt](app/src/main/java/com/smdaf/app/MainActivity.kt) | 初始化 `AppContainer`，挂载 `SmdafTheme` 与 `SmdafApp` |
| 路由外壳 | [SmdafApp.kt](app/src/main/java/com/smdaf/app/SmdafApp.kt) | 顶层路由分发、`SaveableStateHolder + Crossfade` 根 Tab、`MiniPlayerBar` 与底部导航栏 |
| 依赖容器 | [AppContainer.kt](app/src/main/java/com/smdaf/app/di/AppContainer.kt)、[ViewModelFactory.kt](app/src/main/java/com/smdaf/app/di/ViewModelFactory.kt) | 统一装配 Room 数据库、OkHttp、CookieManager、API、仓库、聚合分类存储、可复用播放宿主与会话清理 |
| 导航栈 | [AppNavigator.kt](app/src/main/java/com/smdaf/app/navigation/AppNavigator.kt) | `AppRoute`、`VideoTransitionSeed` 定义与返回栈操作（`Following`/`Search`/`Library`/`Settings`/`Login`/`Video`/`Author`） |

## 2. 功能模块入口（`feature/*`）

每个功能包均通过唯一的 `*Entry.kt` 对 `SmdafApp` 暴露 ViewModel 装配与 Screen 入口：

| 功能 | Scope | 入口文件 | 核心实现与归口测试 |
| --- | --- | --- | --- |
| 首页关注 | `home` | [HomeEntry.kt](app/src/main/java/com/smdaf/app/feature/home/HomeEntry.kt) | [HomeViewModel.kt](app/src/main/java/com/smdaf/app/feature/home/HomeViewModel.kt) · [FollowingScreen.kt](app/src/main/java/com/smdaf/app/feature/home/FollowingScreen.kt) · [FollowingTopStrip.kt](app/src/main/java/com/smdaf/app/feature/home/FollowingTopStrip.kt) · [AllSubscriptionsSheet.kt](app/src/main/java/com/smdaf/app/feature/home/AllSubscriptionsSheet.kt) · [SubscriptionCreatorRow.kt](app/src/main/java/com/smdaf/app/feature/home/SubscriptionCreatorRow.kt) · [CreatorGroupSheet.kt](app/src/main/java/com/smdaf/app/feature/home/CreatorGroupSheet.kt) · `HomeViewModelTest` · `FollowingRepositoryTest` · `CreatorGroupStoreTest` |
| UP 主作者页 | `author` | [AuthorEntry.kt](app/src/main/java/com/smdaf/app/feature/author/AuthorEntry.kt) | [AuthorViewModel.kt](app/src/main/java/com/smdaf/app/feature/author/AuthorViewModel.kt) · [AuthorScreen.kt](app/src/main/java/com/smdaf/app/feature/author/AuthorScreen.kt) · `AuthorViewModelTest` |
| 主动搜索 | `search` | [SearchEntry.kt](app/src/main/java/com/smdaf/app/feature/search/SearchEntry.kt) | [SearchViewModel.kt](app/src/main/java/com/smdaf/app/feature/search/SearchViewModel.kt) · [SearchScreen.kt](app/src/main/java/com/smdaf/app/feature/search/SearchScreen.kt) · `SearchViewModelTest` |
| 我的片库 | `library` | [LibraryEntry.kt](app/src/main/java/com/smdaf/app/feature/library/LibraryEntry.kt) | [LibraryViewModel.kt](app/src/main/java/com/smdaf/app/feature/library/LibraryViewModel.kt) · [LibraryScreen.kt](app/src/main/java/com/smdaf/app/feature/library/LibraryScreen.kt) · `LibraryModuleTest` |
| 视频与讨论 | `video` | [VideoEntry.kt](app/src/main/java/com/smdaf/app/feature/video/VideoEntry.kt) | [VideoViewModel.kt](app/src/main/java/com/smdaf/app/feature/video/VideoViewModel.kt) · [VideoScreen.kt](app/src/main/java/com/smdaf/app/feature/video/VideoScreen.kt) · [VideoTransitionHost.kt](app/src/main/java/com/smdaf/app/feature/video/VideoTransitionHost.kt) · [ActivePlaybackHost.kt](app/src/main/java/com/smdaf/app/feature/video/player/ActivePlaybackHost.kt) · [MiniPlayerBar.kt](app/src/main/java/com/smdaf/app/feature/video/player/MiniPlayerBar.kt) · `player/*` · `VideoViewModelTest` · `PlayerLogicTest` |
| 设置 | `settings` | [SettingsEntry.kt](app/src/main/java/com/smdaf/app/feature/settings/SettingsEntry.kt) | [SettingsViewModel.kt](app/src/main/java/com/smdaf/app/feature/settings/SettingsViewModel.kt) · [SettingsScreen.kt](app/src/main/java/com/smdaf/app/feature/settings/SettingsScreen.kt) · `SettingsViewModelTest` |
| WebView 登录 | `login` | [LoginEntry.kt](app/src/main/java/com/smdaf/app/feature/login/LoginEntry.kt) | [LoginScreen.kt](app/src/main/java/com/smdaf/app/feature/login/LoginScreen.kt) · [LoginUrlPolicy.kt](app/src/main/java/com/smdaf/app/feature/login/LoginUrlPolicy.kt) · `LoginUrlPolicyTest` |

## 3. 领域契约与数据层（`domain/*`、`data/*`、`core/*`）

| 层次 | Scope | 入口文件 | 职责与归口测试 |
| --- | --- | --- | --- |
| 通用领域模型 | `ui` | [Models.kt](app/src/main/java/com/smdaf/app/domain/Models.kt) | 关注流、搜索视频、视频详情、评论筛选与 AI 设置纯 Kotlin 模型 |
| 作者领域模型 | `author` | [AuthorModels.kt](app/src/main/java/com/smdaf/app/domain/AuthorModels.kt) | UP 主资料、投稿分页、动态图文/视频/转发、UP 主搜索结果模型 |
| B 站协议与选流 | `bilibili` | [BilibiliApi.kt](app/src/main/java/com/smdaf/app/data/bilibili/BilibiliApi.kt)、[WbiSigner.kt](app/src/main/java/com/smdaf/app/data/bilibili/WbiSigner.kt)、[BilibiliMappers.kt](app/src/main/java/com/smdaf/app/data/bilibili/BilibiliMappers.kt)、[PlaybackResolver.kt](app/src/main/java/com/smdaf/app/data/bilibili/PlaybackResolver.kt)、[PlaybackSelector.kt](app/src/main/java/com/smdaf/app/data/bilibili/PlaybackSelector.kt) | 接口映射、WBI 签名、流选线 · `BilibiliProtocolTest` · `BilibiliMapperTest` · `PlaybackSelectorTest` |
| 业务仓库 | `home`/`author` | [FollowingRepository.kt](app/src/main/java/com/smdaf/app/data/feed/FollowingRepository.kt)、[CreatorGroupStore.kt](app/src/main/java/com/smdaf/app/data/feed/CreatorGroupStore.kt)、[AuthorRepository.kt](app/src/main/java/com/smdaf/app/data/author/AuthorRepository.kt) | 关注动态内存状态/独立动态翻页、聚合 UP 分类持久化、UP 主资料与首屏投稿/合集缓存 |
| 队列与推荐 | `video`/`search` | [PlaybackQueueStore.kt](app/src/main/java/com/smdaf/app/data/playlist/PlaybackQueueStore.kt)、[RecommendationEngine.kt](app/src/main/java/com/smdaf/app/data/recommend/RecommendationEngine.kt)、[RecommendationRepository.kt](app/src/main/java/com/smdaf/app/data/recommend/RecommendationRepository.kt)、[PreferenceProfileStore.kt](app/src/main/java/com/smdaf/app/data/recommend/PreferenceProfileStore.kt) | YouTube 播放列表状态、端侧画像与高质量差异化推荐 |
| 讨论与 AI | `discussion` | [DiscussionService.kt](app/src/main/java/com/smdaf/app/data/comments/DiscussionService.kt)、[AiCommentSummarizer.kt](app/src/main/java/com/smdaf/app/data/ai/AiCommentSummarizer.kt) | 显式评论抓取、过滤与总结 · `CommentQualityFilterTest` · `AiCommentSummarizerTest` |
| 本地 Room 数据层 | `library`/`home` | [SmdafDatabase.kt](app/src/main/java/com/smdaf/app/data/local/SmdafDatabase.kt)、[SmdafEntities.kt](app/src/main/java/com/smdaf/app/data/local/SmdafEntities.kt)、[LibraryDao.kt](app/src/main/java/com/smdaf/app/data/local/LibraryDao.kt)、[CreatorGroupDao.kt](app/src/main/java/com/smdaf/app/data/local/CreatorGroupDao.kt)、[LibraryLocalDataSource.kt](app/src/main/java/com/smdaf/app/data/local/LibraryLocalDataSource.kt)、[LegacyLibraryMigrator.kt](app/src/main/java/com/smdaf/app/data/local/LegacyLibraryMigrator.kt)、[PlaybackProgressDao.kt](app/src/main/java/com/smdaf/app/data/local/PlaybackProgressDao.kt)、[PageStateSnapshotDao.kt](app/src/main/java/com/smdaf/app/data/local/PageStateSnapshotDao.kt) | Room SQLite 数据库（`smdaf.db` v2，`MIGRATION_1_2` 无损升级，schema 导出至 `app/schemas/`）：片库表、聚合 UP 分类表及预留表 |
| 本地偏好/密钥/片库 | `settings`/`library` | [SettingsStore.kt](app/src/main/java/com/smdaf/app/core/settings/SettingsStore.kt)、[SecretVault.kt](app/src/main/java/com/smdaf/app/core/security/SecretVault.kt)、[LibraryStore.kt](app/src/main/java/com/smdaf/app/data/library/LibraryStore.kt) | DataStore 设置（带损坏恢复）、Keystore AI 密钥、Room 驱动的本地历史/无限收藏/点赞/搜索记录 |

## 4. 共享展示与隔离区

- **共享 UI（`ui`）**：[Components.kt](app/src/main/java/com/smdaf/app/ui/components/Components.kt)、[YouTubeVideoCard.kt](app/src/main/java/com/smdaf/app/ui/components/YouTubeVideoCard.kt)、[NavHost.kt](app/src/main/java/com/smdaf/app/ui/components/NavHost.kt)、[SharedVideoCover.kt](app/src/main/java/com/smdaf/app/ui/components/SharedVideoCover.kt)、[TabPager.kt](app/src/main/java/com/smdaf/app/ui/components/TabPager.kt)、[FeedFling.kt](app/src/main/java/com/smdaf/app/ui/components/FeedFling.kt)、[FeedChromeScroll.kt](app/src/main/java/com/smdaf/app/ui/components/FeedChromeScroll.kt)、[RootBottomBar.kt](app/src/main/java/com/smdaf/app/ui/components/RootBottomBar.kt)、[VerticalFeedList.kt](app/src/main/java/com/smdaf/app/ui/components/VerticalFeedList.kt)、[DisplayRefreshRate.kt](app/src/main/java/com/smdaf/app/ui/DisplayRefreshRate.kt)、[Formatting.kt](app/src/main/java/com/smdaf/app/ui/Formatting.kt)、[Theme.kt](app/src/main/java/com/smdaf/app/ui/theme/Theme.kt)、[Typography.kt](app/src/main/java/com/smdaf/app/ui/theme/Typography.kt) · `UiCoreTest` · `AppNavigatorTest`。
- **设计系统（`ui/designsystem`）**：[SmdafTokens.kt](app/src/main/java/com/smdaf/app/ui/designsystem/SmdafTokens.kt)、[SmdafSurfaces.kt](app/src/main/java/com/smdaf/app/ui/designsystem/SmdafSurfaces.kt)、[TranslucentBar.kt](app/src/main/java/com/smdaf/app/ui/designsystem/TranslucentBar.kt)、[SmdafIcons.kt](app/src/main/java/com/smdaf/app/ui/designsystem/SmdafIcons.kt) · [design-system.md](docs/design/design-system.md)。
- **架构守卫（`boundary`）**：`AgentBoundaryTest`。
- **休眠 Agent（`agent`）**：[AgentGateway.kt](app/src/main/java/com/smdaf/app/agent/gateway/AgentGateway.kt)、[AgentToolProvider.kt](app/src/main/java/com/smdaf/app/agent/tools/AgentToolProvider.kt)、[integrations/agent-bridge](integrations/agent-bridge/README.md) · `AgentGatewayTest`。

## 5. 按需构建与空间流程

> 日常小修与连续 Debug **不自动触发编译/打包/推送**，改动先留本地攒批，待阶段汇总或装机验收时再统一执行对应命令。

```powershell
# 0. 查看全部可选工作空间 Scope（新任务模型只需关注自己所属 Scope）
.\scripts\test\scope.ps1 -List

# 1. 按需轻量单测（默认离线，仅运行本 Scope JVM 单测，不跑 Lint / APK）
.\scripts\test\scope.ps1 video

# 2. 攒批收尾或装机出包（按需组合 -Apk / -Lint / -SkipTests）
.\scripts\test\scope.ps1 home,ui -Apk -SkipTests
.\scripts\test\scope.ps1 video,settings,boundary -Lint -Apk

# 3. 发布 / 全量回归验证（全量 JVM + Lint + Debug/Release + Python 桥接测试）
.\scripts\test\check.ps1 -Offline

# 4. 本机可视化 Android 16 模拟器验收
.\scripts\test\open-gui-emulator.ps1
```

> **空间边界**：临时脚本/日志放入 `.tmp/`；APK 产物归档在 `artifacts/`；模拟器验收结论写入 `docs/delivery/stages/`；不在根目录或源码目录堆放零散测试与临时文件。
