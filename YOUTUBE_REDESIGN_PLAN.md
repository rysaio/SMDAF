# SMDAF YouTube 化改版技术方案与实施指南

> **文档定位**：本方案为已对齐并锁定的实施蓝图（仅方案文档，当前未实施代码修改）。后续执行阶段须严格按本文档定界、依赖基线与分批验证步骤推进，遵守根目录 [AGENTS.md](AGENTS.md) 准则。
> **创建日期**：2026-11-28 · **适用基线分支**：`feat/nav3-shared-transitions`（在现有未提交的 Nav3 共享封面 WIP 之上增量推进，**禁止回滚既有工作区改动**）。

---

## 一、核心原则与硬性约束

1. **组件默认优先**：优先采用 Jetpack Compose、Material 3、Navigation 3 及成熟依赖的**默认行为与内置预设**，不手搓状态机、不堆叠零散物理/动画调参。
2. **纯触发式动画**：卡片展开进入播放页、播放页收起至 MiniPlayer、点击 MiniPlayer 恢复播放页**全部采用声明式触发动画**，**不实现**跟手触控拖动展开/半停状态机。
3. **工具链稳定基线**：保持 `compileSdk = 36`、`AGP 8.13.2`、`Kotlin 2.2.21` 不变；Compose BOM 最高升至 `2026.05.00`（Compose `1.11.1`），**不得**升至要求 AGP `9.1.1+` / `compileSdk 37` 的 `2026.08+`。
4. **范围红线**：
   - 仅移除**关注页**的视频下方合集展示与进入合集页；**作者主页「合集」Tab 与视频播放页合集面板严格不动**。
   - 全宽 YouTube 视频卡片覆盖**关注页、搜索结果页、播放页相关推荐、作者主页视频列表**；**仅片库（历史/收藏/赞过）保持紧凑横卡**。
   - 本轮视频播放详情页**暂时剔除评论区 UI 展示与自动请求**（评论数据层与既有测试接口保留不动）。
5. **阶段分离**：日常编辑与构建/验证分离；仅新增/升级依赖时联机拉取缓存一次，后续构建恢复 `--offline`。

---

## 二、已锁定决策与外部调研结论

### 1. 决策汇总

| 需求域 | 锁定方案 |
| --- | --- |
| 触控点击延迟 & 惯性渐停 | 升级 `composeBom` → `2026.05.00` + 引入 `com.github.iamjosephmj:flinger:2.1.1`（JitPack，单点接入 `SmdafVerticalFeedList`）+ 复用单一 `ExoPlayer` + 拍平根层嵌套 `HorizontalPager` + 轻量化切 UP |
| 关注页去合集 | 移除关注页卡片下挂合集条、`HomeCollectionOverlay` 与后台合集预取；保留作者页与播放页合集 |
| 聚合 UP 主类 | Room `v1 → v2` 新增分类与成员表；顶栏平行放置 `[所有] → [自定义分类...] → [单个 UP...]`；右侧放「管理/+」入口弹 M3 默认 `ModalBottomSheet` |
| 排版与全宽视频卡片 | M3 `SmdafTypography`（系统 `SansSerif` + `includeFontPadding = false` + `LineHeightStyle` 收紧标题行距）；统一 `YouTubeVideoCard`（全宽无圆角横幅封面 + 左下 36dp 头像 + 右缩两行标题/元信息 + 右侧 `•••` + 底部左右双圆角） |
| 一镜到底 & MiniPlayer | **100% 官方零三方 Sheet 库**：Nav3 + `SharedTransitionLayout` 双层 `sharedBounds` 整卡上下展开 + 底栏常驻 `MiniPlayerBar`（`movableContentOf` 保活播放器不断播） |
| 播放详情页（YouTube 风格） | 顶部 16:9 贴边播放器 → 顶部双圆角单流详情页（移除 `简介/评论` 双 Tab 与嵌套 Pager，本轮暂剔除评论展示） |

### 2. 架构选型与调研依据

- **Fling 惯性方案**：
  - `composeBom:2026.05.00`（Compose `1.11.1`）默认启用官方 `PausableComposition` 与改进的 `LazyLayout` 预取，缓解快速滑行中组合掉帧引发的 `VelocityTracker` 末速度截断（Google Issue `#347026213`）；
  - 叠加 `com.github.iamjosephmj:flinger:2.1.1`（JitPack）在 `SmdafVerticalFeedList` 一处统一采用其内置平滑渐停预设，获得类 YouTube 的顺滑惯性渐停，避免接入 `AndroidView(RecyclerView)` 破坏 `SharedTransitionLayout`。
- **YouTube 卡片排版参考**：
  - 调研 `Flow-Tube/Flow`、`daniatitienei/YouTube-Clone`、`codexskills/YouTubeClone` 等开源 Compose 客户端，成熟实践均在 `androidx.compose.material3` `Typography` 内使用系统 `FontFamily.SansSerif`（中文自动映射 Noto Sans CJK / Roboto）配合 `PlatformTextStyle(includeFontPadding = false)` 与 `LineHeightStyle` 收紧行距，零额外字体包依赖。
- **一镜到底与 MiniPlayer 依赖取舍**：
  - 生态无独立开箱即用的 YouTube 播放页成品库；
  - 排除 Material 3 `BottomSheetScaffold`（无底栏槽位、仅 2 态缺关闭态）；
  - 排除 `compose-unstyled`（无头组件自由度过高、样式全需手写）与 `skydoves/FlexibleBottomSheet`（`0.4.x` 演进期，且本需求明确不需要跟手半拖展开）；
  - 选用 **100% 官方 Nav3 + `SharedTransitionLayout` + `movableContentOf`**，封装克制、零三方 Sheet 风险、天然兼容返回栈与系统预测返回。
- **视频渲染底座**：
  - 结合本仓调研 [docs/research/player-ui-references-2026-10.md](docs/research/player-ui-references-2026-10.md)，`media3-ui-compose` 1.11.1 的公开 API 仍为 `@UnstableApi`；继续保留 XML `TextureView` `PlayerView`（原生兼容 `SharedTransitionLayout` 缩放不黑屏），控制层维持纯 Compose。

---

## 三、现状问题诊断（本仓代码实证）

| 痛点 | 源码定位 | 根因 |
| --- | --- | --- |
| 点视频卡进入播放页明显停顿 | [NativeVideoPlayer.kt](app/src/main/java/com/smdaf/app/feature/video/player/NativeVideoPlayer.kt#L86-L88)、[PlaybackSession.kt](app/src/main/java/com/smdaf/app/feature/video/player/PlaybackSession.kt#L28-L47) | 进播放页第 0 帧在 `remember` 中主线程同步构造 `ExoPlayer.Builder(context).build()` 并同步 inflate `PlayerView`，阻塞动画首帧。 |
| 关注页点头像切 UP 偏慢 | [FollowingScreen.kt](app/src/main/java/com/smdaf/app/feature/home/FollowingScreen.kt#L402-L407)、[HomeViewModel.kt](app/src/main/java/com/smdaf/app/feature/home/HomeViewModel.kt#L305-L317) | `selectAuthor` 主线程同步调用 `rebuildSections()` 全量分组/排序并触发后台合集预取。 |
| 多层嵌套滚动拦截 | [SmdafApp.kt](app/src/main/java/com/smdaf/app/SmdafApp.kt#L343-L360)、[FollowingScreen.kt](app/src/main/java/com/smdaf/app/feature/home/FollowingScreen.kt#L477-L485) | `Root HorizontalPager`（已对关注页禁滑）→ `Author HorizontalPager` → `PullToRefreshBox` → `LazyColumn` 四层嵌套。 |
| 一镜到底只飞封面、未上下展开 | [NavHost.kt](app/src/main/java/com/smdaf/app/ui/components/NavHost.kt#L189-L193)、[VideoScreen.kt](app/src/main/java/com/smdaf/app/feature/video/VideoScreen.kt#L224-L243) | `NavEntry` 外硬包全屏不透明背景遮住旧列表；`AppRoute.Video` 未传标题/UP 预填信息，动画期仅显示骨架屏。 |
| 卡片缺头像与播放量 | [BilibiliMappers.kt](app/src/main/java/com/smdaf/app/data/bilibili/BilibiliMappers.kt#L451-L466)、[BilibiliMappers.kt](app/src/main/java/com/smdaf/app/data/bilibili/BilibiliMappers.kt#L505-L535) | `mapSearchItem` 未映射搜索结果 `upic` 头像；`mapDynamicVideo` 未映射播放量；[Theme.kt](app/src/main/java/com/smdaf/app/ui/theme/Theme.kt#L81) 未注入统一 `Typography`。 |

---

## 四、分模块详细设计

### 模块 1：依赖升级、惯性渐停与触控延迟优化

#### 1.1 Gradle 依赖变更
- [settings.gradle.kts](settings.gradle.kts)：在 `dependencyResolutionManagement.repositories` 末尾追加 `maven(url = "https://jitpack.io")`。
- [gradle/libs.versions.toml](gradle/libs.versions.toml)：
  - `composeBom` 由 `"2025.10.01"` 更新为 `"2026.05.00"`；
  - 新增 `flinger = "2.1.1"` 与 `flinger = { module = "com.github.iamjosephmj:flinger", version.ref = "flinger" }`。
- [app/build.gradle.kts](app/build.gradle.kts)：增加 `implementation(libs.flinger)`。

#### 1.2 统一竖向惯性列表
- [VerticalFeedList.kt](app/src/main/java/com/smdaf/app/ui/components/VerticalFeedList.kt)：
  - `SmdafVerticalFeedList` 内部为 `LazyColumn` 默认传入 `flinger` 现成平滑惯性预设（以组件默认/内置预设为准，例如 `flingBehavior()` 或 `FlingPresets.smoothCurve()`，实施时核对 `flinger:2.1.1` 公开 API 签名，不暴露自定义物理参数）。
  - 统一 `AuthorScreen` 视频 Tab 列表改用 `SmdafVerticalFeedList`，确保关注、搜索、作者、播放详情推荐全站惯性手感一致。

#### 1.3 结构性去点击延迟
- **单一可复用播放会话**：将 `PlaybackSession`（及其 `ExoPlayer`）从 `NativeVideoPlayer` 的局部 `remember` 移至顶层 `ActivePlaybackHost`（挂接在 [PlaybackRuntime.kt](app/src/main/java/com/smdaf/app/feature/video/player/PlaybackRuntime.kt) / [AppContainer.kt](app/src/main/java/com/smdaf/app/di/AppContainer.kt)），随应用懒创建一次并持续复用，消除每次点卡进播放页的首帧主线程创建耗时（同时天然支撑 MiniPlayer 不断播）。
- **拍平根层冗余 Pager**：改造 [SmdafApp.kt](app/src/main/java/com/smdaf/app/SmdafApp.kt) 的 `RootContent`，移除外层嵌套的 `SlideTabPager`（`HorizontalPager`），改用 Compose 官方 `rememberSaveableStateHolder()` + `Crossfade` 切换 `Following / Search / Library` 三个根 Tab；横向 `HorizontalPager` 仅留给关注页内部 UP/分类切页。
- **轻量化关注页切签**：[HomeViewModel.kt](app/src/main/java/com/smdaf/app/feature/home/HomeViewModel.kt) 切换标签时仅更新 `selectedTabKey` 并按需触发懒加载，不再同步全量重算 `rebuildSections()`。

---

### 模块 2：关注页取消下方合集展示与进入合集页

- **移除关注页合集 UI 与状态**：
  - [FollowingScreen.kt](app/src/main/java/com/smdaf/app/feature/home/FollowingScreen.kt)：删除 `AttachedCollectionPlaylist`、`AnimatedContent(state.expandedCollection)` 分支、`BackHandler` 展开判断及 `onOpenCollection` / `onCloseCollection` / `onLoadMoreExpandedCollection` / `onOpenExpandedItem` 参数。
  - 删除 [HomeCollectionOverlay.kt](app/src/main/java/com/smdaf/app/feature/home/HomeCollectionOverlay.kt)。
  - [HomeViewModel.kt](app/src/main/java/com/smdaf/app/feature/home/HomeViewModel.kt)：移除 `ExpandedHomeCollection`、`HomeVideoEntry` 合集附带字段（或简化为直接使用 `SubscriptionVideo`）、`openCollection` / `closeCollection` / `loadMoreExpandedCollection` / `buildCollectionPlaylist`、`ensureAuthorCollectionsLoaded`、`prefetchMissingSeasonPreviews` 及相关 `authorCollections` / `collectionVideosByKey` 缓存；减少关注页接口开销与重组。
  - [SmdafApp.kt](app/src/main/java/com/smdaf/app/SmdafApp.kt)：删除 `hasExpandedCollection`、`isHomeExpanded` 与因此隐藏底栏的 `AnimatedVisibility` 分支，底栏在根页常驻。
  - [HomePreviews.kt](app/src/main/java/com/smdaf/app/feature/home/HomePreviews.kt) & [HomeViewModelTest.kt](app/src/test/java/com/smdaf/app/feature/home/HomeViewModelTest.kt)：移除关注页合集展开相关预览与旧测试断言。
- **严格保留不变**：
  - [AuthorScreen.kt](app/src/main/java/com/smdaf/app/feature/author/AuthorScreen.kt)「合集」Tab 与 [AuthorViewModel.kt](app/src/main/java/com/smdaf/app/feature/author/AuthorViewModel.kt) 合集能力；
  - [VideoPlaylistSheet.kt](app/src/main/java/com/smdaf/app/feature/video/VideoPlaylistSheet.kt) 与 [VideoScreen.kt](app/src/main/java/com/smdaf/app/feature/video/VideoScreen.kt) 播放页合集面板。

---

### 模块 3：聚合 UP 主类（“所有” + 手动添加分类）

#### 3.1 Room 数据层（`v1 → v2` 无损迁移）
- [SmdafEntities.kt](app/src/main/java/com/smdaf/app/data/local/SmdafEntities.kt) 新增两张表：
  1. `CreatorGroupEntity`（表名 `creator_groups`）：
     - `id: Long`（`@PrimaryKey(autoGenerate = true)`）
     - `name: String`（唯一名称约束或归一化去重）
     - `sortOrder: Int`（`sort_order`）
     - `createdAtEpochMillis: Long`（`created_at_epoch_millis`）
  2. `CreatorGroupMemberEntity`（表名 `creator_group_members`）：
     - 复合主键 `["group_id", "creator_mid"]`，外键关联 `creator_groups(id)` 且 `onDelete = ForeignKey.CASCADE`，建 `creator_mid` 索引。
- 新增 `app/src/main/java/com/smdaf/app/data/local/CreatorGroupDao.kt` 与接口解耦的 `app/src/main/java/com/smdaf/app/data/feed/CreatorGroupStore.kt`（含 `CreatorGroup` 领域模型、内存实现与 Room 实现，遵循 [LibraryStore.kt](app/src/main/java/com/smdaf/app/data/library/LibraryStore.kt) 解耦范式以支持纯 JVM 单测）。
- [SmdafDatabase.kt](app/src/main/java/com/smdaf/app/data/local/SmdafDatabase.kt)：升级 `version = 2`，注册显式 `MIGRATION_1_2`（仅 `CREATE TABLE` / `CREATE INDEX`，保护用户现有历史、收藏、点赞数据），KSP 导出 `app/schemas/com.smdaf.app.data.local.SmdafDatabase/2.json`。
- [AppContainer.kt](app/src/main/java/com/smdaf/app/di/AppContainer.kt)：新增 `val creatorGroups: CreatorGroupStore`。

#### 3.2 顶栏平行排布与聚合视频流
- 在 `HomeViewModel.kt` 统一构建平行标签集合 `tabs: List<FollowingTabSection>`（复用现有 `AuthorAvatarStrip` 与 `SlideTabPager`）：
  1. **第 0 位：`所有`（`sectionKey = "all"`）**：
     - 头像槽位：同尺寸 `54.dp` 圆形容器（图标 `SmdafIcons.Layers`，选中态同样高亮边框环），下方文字「所有」。
     - 视频流：聚合全部非本人关注动态视频，按 `publishedAtEpochSeconds` 倒序去重；触底分页调用动态流续载。
     - **接口实现关键点**：检查 [FollowingRepository.kt](app/src/main/java/com/smdaf/app/data/feed/FollowingRepository.kt#L113-L115) 当前在拿到关注总表后把 `dynamicHasMore` 置为了 `false`，需单独保留 `dynamicFeedHasMore` 与 `loadMoreDynamicFeed()` 通道，保证「所有」与自定义分类能沿 B 站动态 `offset` 正常向下翻页！
  2. **第 1..K 位：手动添加的自定义分类（`sectionKey = "group:$groupId"`）**：
     - 与单个 UP 头像**同等平行放置**在同一 `AuthorAvatarStrip` 与 `SlideTabPager` 中；
     - 头像槽位：与单 UP 头像等大的圆形图标/首字徽章（或最多 4 位成员头像 2×2 微缩拼贴，无成员时显示分类首字/图标），下方显示分类名称（单行截断）；
     - 视频流：筛选 `video.creatorId in group.memberMids` 的关注动态 + 已缓存投稿视频，按发布时间倒序去重；若分类下动态条数不足且动态流仍有下一页，触底自动续载动态流。
  3. **第 K+1..N 位：现有单个 UP 主（`sectionKey = "mid:$mid"`）**：保持既有排序与按 UP 分页拉取投稿逻辑。
- **分类管理入口与弹窗（新建 `app/src/main/java/com/smdaf/app/feature/home/CreatorGroupSheet.kt`）**：
  - 在 `AuthorAvatarStrip` 右侧固定放置轻量入口按钮（对应参考图 1 右侧「全部」位，显示「分类」或 `+` 图标）；
  - 点击弹出 Material 3 默认 `ModalBottomSheet`：
    - 分类列表态：支持「新建分类」、重命名、删除、点击某分类进入成员编辑；
    - 成员勾选态：列出当前已加载的关注 UP 列表（支持顶部输入框关键词筛选与「加载更多关注 UP」），复选框即时保存归属；
    - 若用户点击**已处于选中态的自定义分类头像**，也可直接唤起该分类的成员编辑 Sheet。

---

### 模块 4：YouTube 风格排版体系与全宽视频卡片大改

#### 4.1 Material 3 Typography 统一配置
- 新增 `app/src/main/java/com/smdaf/app/ui/theme/Typography.kt`，并在 [Theme.kt](app/src/main/java/com/smdaf/app/ui/theme/Theme.kt#L81) 中传给 `MaterialTheme(colorScheme = colors, typography = SmdafTypography)`：
  - 基于系统默认 `FontFamily.SansSerif`，全量配置 `PlatformTextStyle(includeFontPadding = false)` 与 `LineHeightStyle(alignment = LineHeightStyle.Alignment.Center, trim = LineHeightStyle.Trim.Both)`；
  - 关键样式刻度（缩小标题行间距、贴近 YouTube 信息密度）：
    - `titleLarge`（视频详情页主标题）：`18.5.sp` / `lineHeight = 24.sp`、`FontWeight.Bold`、`letterSpacing = (-0.2).sp`；
    - `titleMedium`（视频卡片标题）：`15.sp` / `lineHeight = 19.5.sp`（原 `16.sp / 22.sp`）、`FontWeight.Medium`、`letterSpacing = (-0.1).sp`；
    - `bodySmall`（视频卡片元信息、UP 名、播放量、时间）：`12.sp` / `lineHeight = 16.sp`、`FontWeight.Normal`；
    - `labelSmall`（时长角标、小标签）：`11.sp` / `lineHeight = 13.sp`、`FontWeight.Medium`。
- [SmdafIcons.kt](app/src/main/java/com/smdaf/app/ui/designsystem/SmdafIcons.kt)：补充 `MoreHorizontal`（`Lucide.Ellipsis`）、`Minimize`（`Lucide.ChevronDown`）、`Copy`（`Lucide.Copy`）。

#### 4.2 数据模型与映射补齐
- [Models.kt](app/src/main/java/com/smdaf/app/domain/Models.kt)：
  - `SubscriptionVideo` 新增 `val viewCount: Long = 0L`；
  - `SearchVideo` 新增 `val creatorAvatar: String = ""`。
- [BilibiliApi.kt](app/src/main/java/com/smdaf/app/data/bilibili/BilibiliApi.kt) & [BilibiliMappers.kt](app/src/main/java/com/smdaf/app/data/bilibili/BilibiliMappers.kt)：
  - `SearchItemDto` 补充 `val upic: String = ""`；`mapSearchItem` 映射 `creatorAvatar = normalizeUrl(item.string("upic"))`；`BilibiliApi.search` 透传 `creatorAvatar = dto.upic`；
  - `mapAuthorVideos` 为每条投稿填入 `creatorAvatar = profile.avatarUrl`；
  - `mapDynamicVideo` 解析 `archive?.obj("stat")?.string("play")`（兼容数字与“万”文本）写入 `SubscriptionVideo.viewCount`；`HomeViewModel.mergeAuthorPage` 同步保留 `video.viewCount`。

#### 4.3 统一全宽视频卡片 `YouTubeVideoCard`（对照参考图 1）
- 新增 `app/src/main/java/com/smdaf/app/ui/components/YouTubeVideoCard.kt`（含 `YouTubeVideoCard`、`YouTubeVideoCardSkeleton`、`VideoCardOptionsSheet`）：
  - **外层卡片容器**：
    - `Surface(color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(topStart = 0.dp, topEnd = 0.dp, bottomStart = 14.dp, bottomEnd = 14.dp))`；
    - 宽度 `fillMaxWidth()`（所在列表左右 `contentPadding = 0.dp`，项间距 `10.dp` 露出画布底色 `background`，自然呈现**上部平铺横幅 + 底部左右双圆角约束**）。
  - **上部封面区**：
    - 复用 `SharedVideoCover`，`Modifier.fillMaxWidth().aspectRatio(16f / 9f)`，`shape = RectangleShape`（无圆角方框），右下角 `VideoDurationBadge(compact = false, badgePadding = 8.dp)`。
  - **下部标题栏**：
    - `Row(modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 10.dp, bottom = 12.dp), verticalAlignment = Alignment.Top)`：
      - 左下角：`AuthorAvatar(avatarUrl = creatorAvatar, size = 36.dp)`（可点击跳 UP 主页）；
      - 中间（随头像自然右缩，`Spacer(12.dp)` + `Column(Modifier.weight(1f))`）：
        - 标题：`Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)`；
        - 元信息（`Spacer(3.dp)`）：`Text("$creatorName · ▷${formatViewCount(viewCount)} · ${relativePublishedTime(ts)}", style = MaterialTheme.typography.bodySmall, color = onSurfaceVariant, maxLines = 2)`（无播放量或时间时自动省略对应段）；
      - 右侧三点选项键：`IconButton(modifier = Modifier.size(36.dp))` 渲染 `SmdafIcons.MoreHorizontal`（`•••`），点击打开 Material 3 默认 `ModalBottomSheet`：
        1. **收藏 / 选择收藏分类**（复用 `LibraryStore` 与 `FavoriteCategorySheet`）；
        2. **前往 UP 主主页**（当 `creatorId > 0L` 时展示）；
        3. **复制 BV 号**（写入系统剪贴板）。
- **接入范围**：
  1. [FollowingScreen.kt](app/src/main/java/com/smdaf/app/feature/home/FollowingScreen.kt)（关注页全部标签）
  2. [SearchResultsScreen.kt](app/src/main/java/com/smdaf/app/feature/search/SearchResultsScreen.kt)（搜索结果视频列表；顶部 UP 主搜索行保持左右 `14.dp` 边距）
  3. [VideoRelatedList.kt](app/src/main/java/com/smdaf/app/feature/video/VideoRelatedList.kt)（播放页相关推荐）
  4. [AuthorScreen.kt](app/src/main/java/com/smdaf/app/feature/author/AuthorScreen.kt)（作者主页「视频」Tab；顶部「投稿视频 / 顺序播放全部」工具栏保持 `14.dp` 边距）
  - **不动范围**：[LibraryScreen.kt](app/src/main/java/com/smdaf/app/feature/library/LibraryScreen.kt) 与 [LibrarySubPages.kt](app/src/main/java/com/smdaf/app/feature/library/LibrarySubPages.kt) 保持紧凑横卡。

---

### 模块 5：一镜到底上下延展流转（图 2）+ YouTube 详情页（图 3，无评论）+ 底栏常驻 MiniPlayer 条

#### 5.1 路由预填数据与双层 `sharedBounds` 上下延展（图 2）
- [AppNavigator.kt](app/src/main/java/com/smdaf/app/navigation/AppNavigator.kt) & [SharedVideoCover.kt](app/src/main/java/com/smdaf/app/ui/components/SharedVideoCover.kt)：
  - 定义轻量 `@Serializable data class VideoTransitionSeed`（`title`, `creatorName`, `creatorId`, `creatorAvatar`, `publishedAtEpochSeconds`, `viewCount`, `cardTransitionKey`, `coverTransitionKey`, `coverPlaceholderKey`），挂载到 `PendingVideoTransition` 与 `AppRoute.Video`。
  - 点击卡片时经 `LocalPrepareVideoTransition` 一次性登记 `VideoTransitionSeed`，无需改写所有业务回调长参数表。
- [NavHost.kt](app/src/main/java/com/smdaf/app/ui/components/NavHost.kt)：
  - 新增 `transparentContainer: (T) -> Boolean = { false }`（或通过 `entryMetadata` 标记）：当顶层路由为带共享容器变换的 `AppRoute.Video` 时，`NavEntry` 外盒不再绘制全屏不透明 `backgroundColor`，改为透明底盒承载共享展开容器（背景由 `transitionSpec` 提供轻微淡暗），使底层列表在动画过程中保持可见并被卡片**向上顶至屏顶、向下延展盖住**。
- **双层共享边界（使用 Compose 官方默认弹簧/转场规格）**：
  - **外层整卡容器**：`YouTubeVideoCard` 根容器与 `VideoScreen` 根内容容器共享 `cardTransitionKey`（`Modifier.sharedBounds(..., resizeMode = SharedTransitionScope.ResizeMode.RemeasureToBounds)`），实现“从卡片标题栏处上下延展开”；
  - **内层封面容器**：`SharedVideoCover` 与 `NativeVideoPlayer` 共享 `coverTransitionKey`（`Modifier.sharedBounds(..., resizeMode = SharedTransitionScope.ResizeMode.ScaleToBounds(ContentScale.Crop, Alignment.Center))`）；
  - **标题防重排**：详情页主标题附加 `Modifier.skipToLookaheadSize()`；因第 0 帧即使用 `VideoTransitionSeed` 渲染真实标题、UP 与元信息，彻底消除动画期间骨架屏闪烁。

#### 5.2 YouTube 风格视频播放详情页（对照图 3，暂剔除评论）
- 改造 [VideoScreen.kt](app/src/main/java/com/smdaf/app/feature/video/VideoScreen.kt) 与 [VideoActions.kt](app/src/main/java/com/smdaf/app/feature/video/VideoActions.kt)：
  - **移除评论 UI 与双 Tab 嵌套**：删除 `CompactTabRow("简介", "评论")`、`SlideTabPager` 及 `VideoCommentsPage` 挂载（`VideoViewModel` 评论方法与相关测试保留不动）。
  - **顶部播放器区**：`NativeVideoPlayer` 占满屏宽 `16:9`（状态栏区域纯黑，底部紧贴细进度条）；左上操作按钮为**收起至 MiniPlayer**（`SmdafIcons.Minimize`）。
  - **下方详情区**：以顶部双圆角 `Surface(shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp), color = MaterialTheme.colorScheme.surface)`（或无缝过渡到画布底色）承接单一 `SmdafVerticalFeedList`：
    1. **主标题块**：`Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 2)`，点击整块标题/元信息打开简介 `ModalBottomSheet`；
    2. **单行紧凑元信息**：`@UP名 · N人赞过 · N万次观看 · 相对时间` + 右侧「更多」（点击弹出 Material 3 默认 `ModalBottomSheet` 展示完整标题、完整简介、BV 号与发布时间）；
    3. **单行互动栏（对照图 3）**：
       - 左侧：`AuthorAvatar(34.dp)`（可点击进 UP 主页）+ 关注状态胶囊（`已关注` / `+ 关注`）；
       - 右侧：紧凑操作图标/胶囊组——点赞（`SmdafIcons.ThumbUp`）、收藏与分类（`SmdafIcons.Star`）、播放器设置（`PlayerSettingsIcon` / `SmdafIcons.MoreHorizontal`）；
    4. **合集/播放列表面板**：保留既有 [VideoPlaylistSheet.kt](app/src/main/java/com/smdaf/app/feature/video/VideoPlaylistSheet.kt) 的 `VideoPlaylistCard`；
    5. **相关推荐列表**：直接复用 `YouTubeVideoCard` 全宽流（首屏骨架同步切换为 `YouTubeVideoCardSkeleton`）。

#### 5.3 底栏常驻 MiniPlayer 条（纯动画切换，不断播）
- 新增 `app/src/main/java/com/smdaf/app/feature/video/player/ActivePlaybackHost.kt`（由 `AppContainer` / `SmdafApp` 顶层持有）：
  - 维护单一活跃视频会话快照（`bvid`, `title`, `creatorName`, `coverUrl`, `isPlaying`, `positionMs`, `durationMs`）与复用的唯一 `PlaybackSession`；
  - 使用 Compose 官方 **`movableContentOf`** 托管 `PlayerView` 视频渲染节点，使其在 `VideoScreen` 全屏播放态与底栏 `MiniPlayerBar` 小窗态之间迁移时**不重建 `AndroidView` / 不中断解码、音频零卡顿**。
- 在 [SmdafApp.kt](app/src/main/java/com/smdaf/app/SmdafApp.kt) 的 `RootBottomBar` 正上方挂载 `MiniPlayerBar`（当存在活跃视频会话且当前路由不是 `AppRoute.Video` 时，使用 Compose 默认 `AnimatedVisibility` 显隐）：
  - 高度约 `60.dp`，横向布局：
    - 左侧：`16:9` 实时视频/封面缩略窗（挂接 `sharedVideoCoverBounds`）；
    - 中间：单行标题 + 单行 UP 名；
    - 右侧：播放/暂停图标按钮 + 关闭 `×` 按钮（关闭即停止播放并清空活跃会话）；
    - 底部：2dp 细进度条。
  - **动画流转交互（无跟手拖动）**：
    - `VideoScreen` 点左上收起键 → `navigator.back()`（保留活跃会话不断播），封面/视频经 `sharedBounds` 动画无缝缩入底栏 `MiniPlayerBar`；
    - 点击 `MiniPlayerBar` → 预置 `miniplayer` 共享 key 并 `openVideo`，动画无缝展开回 `VideoScreen`；
    - 点击 `MiniPlayerBar` 的 `×` → 停止播放、重置活跃会话并收起 `MiniPlayerBar`。
  - **返回键约定（执行前可确认微调）**：默认左上收起键缩为 MiniPlayer，系统返回键退回上页并保持后台/MiniPlayer 或停止播放（二选一，建议默认：从根页进视频后点收起缩为 MiniPlayer，系统返回键如正在播放也缩为 MiniPlayer、未起播则直接退出关闭）。

---

## 五、分批实施路线与验收清单

| 批次 | 涉及目录 / 文件 | 验证方式与通过标准 |
| --- | --- | --- |
| **批次 1：底座与依赖** | `settings.gradle.kts`、`gradle/libs.versions.toml`、`app/build.gradle.kts`、`VerticalFeedList.kt`、`PlaybackRuntime.kt`、`PlaybackSession.kt`、`ActivePlaybackHost.kt`、`SmdafApp.kt` | 首次执行联机编译拉取缓存（`.\scripts\test\scope.ps1 ui,video -Compile -SkipTests -Online`）；确认 `composeBom 2026.05.00` 与 `flinger:2.1.1` 编译零报错，后续恢复 `--offline`。 |
| **批次 2：去合集 + 聚合 UP 分类** | `SmdafDatabase.kt`、`SmdafEntities.kt`、`CreatorGroupDao.kt`、`CreatorGroupStore.kt`、`AppContainer.kt`、`FollowingRepository.kt`、`HomeViewModel.kt`、`FollowingScreen.kt`、`CreatorGroupSheet.kt`、删除 `HomeCollectionOverlay.kt` | 导出 Room schema `2.json`；更新并运行 `.\scripts\test\scope.ps1 home,library`（补充 `CreatorGroupStoreTest`、`HomeViewModelTest` 聚合分类/「所有」动态翻页/去合集用例）。 |
| **批次 3：排版与全宽视频卡片** | `Typography.kt`、`Theme.kt`、`SmdafIcons.kt`、`Models.kt`、`BilibiliApi.kt`、`BilibiliMappers.kt`、`YouTubeVideoCard.kt`、`FollowingScreen.kt`、`SearchResultsScreen.kt`、`VideoRelatedList.kt`、`AuthorScreen.kt` | 更新并运行 `.\scripts\test\scope.ps1 ui,bilibili,search,author`（验证搜索 `upic` 头像与关注 `viewCount` 映射单测通过）。 |
| **批次 4：一镜到底 + YouTube 详情页 + MiniPlayer + 文档** | `AppNavigator.kt`、`NavHost.kt`、`SharedVideoCover.kt`、`VideoEntry.kt`、`VideoScreen.kt`、`VideoActions.kt`、`NativeVideoPlayer.kt`、`SmdafApp.kt`、`docs/design/design-system.md`、`CODEBASE_MAP.md` | 更新并运行 `.\scripts\test\scope.ps1 video,home,ui,boundary`；攒批经用户确认后执行 `.\scripts\test\scope.ps1 home,video,ui,author,search,library,bilibili,boundary -Apk` 产出 Debug APK 真机/模拟器验收。 |

---

## 六、同步文档更新清单（执行收尾必做）

- [docs/design/design-system.md](docs/design/design-system.md)：同步 Compose BOM `2026.05.00`、`flinger:2.1.1`、`SmdafTypography`、移除过时的 Haze 描述、补充 `YouTubeVideoCard` 与 Nav3 双层 `sharedBounds` 规范。
- [CODEBASE_MAP.md](CODEBASE_MAP.md)：补充 `CreatorGroupDao`/`CreatorGroupStore`、`Typography.kt`、`YouTubeVideoCard.kt`、`ActivePlaybackHost.kt` 索引，移除已删除的 `HomeCollectionOverlay.kt`。
