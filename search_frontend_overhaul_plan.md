# 搜索结果页前端与状态架构重构任务计划（供后续 Agent 执行）

> [!IMPORTANT]
> **当前边界状态**：后端协议与数据层（`core/model` + `core/data` + `AppContainer` 三级搜索容灾装配）已完成并通过真实抓包帧单测；**`core/ui` 与 `feature/search` 前端代码保持零改动**，可直接由后续 Agent 按下方工作包并行或串行接手。

---

## 一、已就绪的数据层契约（禁止重复造轮子）

后续前端 Agent 直接消费以下已落盘并验证通过的领域模型与仓库接口：

1. **领域模型**：
   - [SearchModels.kt](file:///c:/Users/Aa138/YPROJECT/SMDAF/core/model/src/main/java/com/smdaf/app/domain/SearchModels.kt)
     - `SearchVideoSort`：`DEFAULT("默认排序")` / `PUBDATE("新发布")` / `VIEW("播放多")` / `DANMAKU("弹幕多")`
     - `SearchUserSort`：`DEFAULT("默认排序")` / `FANS_DESC("粉丝数最高")` / `FANS_ASC("粉丝数最低")` / `LEVEL_DESC("等级最高")`
     - `SearchAllPage`：`videos`、`inlineCreators`（仅默认排序第 1 页返回置顶匹配 UP 主）、`totalUserCount`、`nextCursor`、`nextPage`、`hasMore`、`channel`
     - `SearchUsersPage`：`creators`、`totalCount`、`nextCursor`、`nextPage`、`hasMore`、`channel`
   - [Models.kt](file:///c:/Users/Aa138/YPROJECT/SMDAF/core/model/src/main/java/com/smdaf/app/domain/Models.kt#L20-L38)：`SearchVideo` 已扩展 `danmakuCount: Long`、`publishedText: String`（如 `"2天前"` / `"11月11日"`）、`badges: List<String>`（仅纯净技术画质角标如 `"4K"`、`"高帧数"`）、`cid: Long`。
   - [AuthorModels.kt](file:///c:/Users/Aa138/YPROJECT/SMDAF/core/model/src/main/java/com/smdaf/app/domain/AuthorModels.kt#L68-L82)：`SearchCreator` 已扩展 `officialType: Int`（`0`=个人黄标、`1`=机构蓝标、`-1`=无）、`level: Int`（`0..6`）、`isVip: Boolean`、`isFollowed: Boolean`、`roomId: Long`。
   - [BilibiliIdCodec.kt](file:///c:/Users/Aa138/YPROJECT/SMDAF/core/model/src/main/java/com/smdaf/app/domain/BilibiliIdCodec.kt)：`aidToBvid(aid)` / `bvidToAid(bvid)`（支持 51-bit 15 位新 `aid`，可用于搜索框识别 `av170001` 直达播放页）。

2. **三级容灾搜索仓库与关注状态源**：
   - [AppContainer.kt](file:///c:/Users/Aa138/YPROJECT/SMDAF/app/src/main/java/com/smdaf/app/di/AppContainer.kt) 已持有 `container.searchRepository: BilibiliSearchRepository`：
     - `suspend fun searchAll(query: String, page: Int = 1, cursor: String = "", sort: SearchVideoSort = SearchVideoSort.DEFAULT): SearchAllPage`
     - `suspend fun searchUsers(query: String, page: Int = 1, cursor: String = "", sort: SearchUserSort = SearchUserSort.DEFAULT): SearchUsersPage`
   - 关注状态读写直接复用 `container.authors.followStates: StateFlow<Map<Long, Boolean>>` 与 `container.authors::setFollowing`（`searchRepository` 已自动将移动端搜索返回的初始 `isFollowed` 注入 `authors::seedFollowHint`）。

---

## 二、现有搜索前端必须一并修复的 7 项状态与架构问题

```mermaid
flowchart TD
    A["SearchEntry (搜索输入与历史页)"] -->|"提交普通关键词"| B["AppRoute.SearchResults(query)"]
    A -->|"识别 BV / av / uid / 空间链接"| C["直达 Video / Author 页并记入历史"]
    B --> D["SearchResultsScreen"]
    D --> E["Tab 0: 综合 (SearchAllTabState)"]
    D --> F["Tab 1: 用户 (SearchUsersTabState)"]
    E -->|"默认排序首屏含 inlineCreators"| G["置顶匹配 UP 主卡 + 查看全部用户 > 切至 Tab 1"]
    E --> H["B 站官方风左图右文视频流 + 触底游标续载"]
    F --> I["UP 主列表 + 实时关注/已关注胶囊 + 触底游标续载"]
```

1. **第 0 帧「假空态闪烁」Bug**（[SearchResultsScreen.kt](file:///c:/Users/Aa138/YPROJECT/SMDAF/feature/search/src/main/java/com/smdaf/app/feature/search/SearchResultsScreen.kt#L60-L180)）：
   - 现状：`LaunchedEffect(query)` 在首帧组合后才调用 `viewModel.showResults(query)`；第 0 帧 `loading == false && results.isEmpty()`，导致每次进入结果页先闪一下 `"没有找到相关内容"`。
   - 修复：每个 Tab 维护显式 `hasLoaded: Boolean`；当 `!tab.hasLoaded || tab.loading || state.submittedQuery != query.trim()` 时渲染同比例 Shimmer 骨架屏，仅在 `tab.hasLoaded && !tab.loading && tab.error == null && items.isEmpty()` 时渲染 `EmptyCanvas`。
2. **错误态「再试一次」绑定错草稿词 Bug**（[SearchResultsScreen.kt](file:///c:/Users/Aa138/YPROJECT/SMDAF/feature/search/src/main/java/com/smdaf/app/feature/search/SearchResultsScreen.kt#L152-L161)）：
   - 现状：重试按钮读取的是输入框草稿 `state.query` 而非 `state.submittedQuery`；用户清空输入框后重试按钮直接消失，或改了一半词未提交点重试却搜了半截草稿词。
   - 修复：错误面板重试必须重试当前 `state.submittedQuery`（仅在其为空时回退 `query.trim()`）。
3. **结果页顶栏缺失显式「搜索」提交按钮**（[SearchResultsScreen.kt](file:///c:/Users/Aa138/YPROJECT/SMDAF/feature/search/src/main/java/com/smdaf/app/feature/search/SearchResultsScreen.kt#L104-L133)）：
   - 现状：顶栏只有返回键和 `CompactSearchBar`，收起软键盘后屏幕上没有任何按钮可提交修改后的搜索词。
   - 修复：对齐 B 站官方 App，在 `CompactSearchBar` 右侧增设粉色 `"搜索"` 按钮。
4. **无分页续载、无下拉刷新、翻页失败清空已加载数据**：
   - 现状：写死只拉第 1 页（且综合页 `creatorResults.take(3)` 直接丢弃其余用户，无独立用户页）。
   - 修复：两个 Tab 各自维护 `nextCursor` + `nextPage` + `hasMore` + `loadingMore` + `appendError` + `refreshing`；用 `SmdafVerticalFeedList` 接入 `onRefresh` 与 `onLoadMore`。第 2+ 页失败时**保留已展示列表**，仅在列表尾部渲染 `"加载更多失败 · 点击重试"`；跨页追加时严格按 `bvid` / `mid` 去重，防止 `LazyColumn` 重复 `key` 崩溃。
5. **双 `NavEntry` 共享肥胖 `SearchViewModel` 与遗留 `LiveData`**（[SmdafApp.kt](file:///c:/Users/Aa138/YPROJECT/SMDAF/app/src/main/java/com/smdaf/app/SmdafApp.kt#L566-L575)、[SearchViewModel.kt](file:///c:/Users/Aa138/YPROJECT/SMDAF/feature/search/src/main/java/com/smdaf/app/feature/search/SearchViewModel.kt#L46)）：
   - 现状：`AppRoute.Search` 与 `AppRoute.SearchResults` 各自实例化同一个 `SearchViewModel` 类，且 `searchHistory` 是全仓唯一残留的 `asLiveData()`。
   - 修复：将 `searchHistory` 迁移至 `StateFlow<List<String>>`（`collectAsStateWithLifecycle()`）；按职责拆清输入历史态与结果页双 Tab 状态（或拆分为 `SearchInputViewModel` 与 `SearchResultsViewModel`，保持入口职责单一）。
6. **进程重建恢复后输入框草稿为空 Bug**（[SearchViewModel.kt](file:///c:/Users/Aa138/YPROJECT/SMDAF/feature/search/src/main/java/com/smdaf/app/feature/search/SearchViewModel.kt#L59-L64)）：
   - 现状：`restoring` 分支跳过 `onQueryChange(query)`，若此前 `draft` 为空会导致结果页顶栏输入框空白。
   - 修复：`showResults(routeQuery)` 在 `draft.isBlank()` 或路由词变更时始终同步 `query = routeQuery.trim()`。
7. **直达解析补齐 `av` 号与悬浮小窗底部避让**（[SearchScreen.kt](file:///c:/Users/Aa138/YPROJECT/SMDAF/feature/search/src/main/java/com/smdaf/app/feature/search/SearchScreen.kt#L444-L451)）：
   - `videoBvid(input)` 增加识别纯 `av<digits>` / `AV<digits>` 与 `bilibili.com/video/av<digits>`（调用 `BilibiliIdCodec.aidToBvid` 转 `BV1...`），同时保留 `"Kotlin BV1..."` 返回 `null` 作为普通关键词检索的既有契约；
   - 结果页列表底部 `contentPadding` 预留充足安全边距（如 `bottomSafeInset + 76.dp`），防止末项三点菜单或关注按钮被悬浮小窗遮挡。

---

## 三、Agent 工作包拆分（文件归属完全隔离，支持并行）

### WP-1：`core/ui` — B 站官方风格左图右文卡片、用户关注卡片与骨架屏
- **独占文件**：新建 `core/ui/src/main/java/com/smdaf/app/ui/components/BiliSearchCards.kt`（及对应 `core/ui/src/test/...` 关键词高亮纯函数单测）
- **实现要点**：
  1. `highlightSearchKeyword(text, query, highlightColor): AnnotatedString`：按空白符分词、大小写不敏感匹配着色（B 站主题粉 `MaterialTheme.colorScheme.primary`），处理重叠区间。
  2. `BiliSearchVideoCard`（替代原结果页全宽 `YouTubeVideoCard`）：
     - **左侧**：`152.dp × 85.5.dp`（严格 `16:9`）、`RoundedCornerShape(6.dp)` 的 `SharedVideoCover`（`ContentScale.Crop`、`compactBadge = true` 右下角时长角标）；通过 `Modifier.onPlaced` + `VideoLaunchRectHolder` + `rememberVideoCardClick` 上报封面矩形与第 0 帧 `VideoTransitionSeed`（标题/UP/播放量无缝衔接详情页展开动画）。
     - **右侧**（等高 `heightIn(min = 85.5.dp)`，`Arrangement.SpaceBetween`）：
       - 顶部：最多 2 行高亮标题（`14.sp`，`lineHeight = 19.5.sp`）；
       - 中下部：可选画质微标（`4K` / `高帧数`）、描边微标 `UP` + 作者名（可点击跳主页）+ ` · 发布时间`（优先 `video.publishedText`，回退 `relativePublishedTime`）；
       - 底部：B 站风格电视播放框图标 + `formatViewCount(video.viewCount)`、弹幕屏框图标 + `formatViewCount(video.danmakuCount)`，最右侧紧凑 `•••` 按钮弹出 `VideoCardOptionsSheet`（下一个播放 / 收藏分类 / 前往 UP 主页 / 复制 BV 号）。
     - 底部分割细线：`0.5.dp`、`outline.copy(alpha = 0.22f)`。
  3. `BiliSearchCreatorCard`：
     - `48.dp` `AuthorAvatar` + 右下角官方认证闪电圆标（`officialType == 0` 个人黄标 `#FFB11B`、`officialType == 1` 机构蓝标 `#4C9BFF`）；
     - 昵称（关键词高亮 / 大会员粉字）+ `Lv1..Lv6` 等级胶囊；
     - `"xx粉丝 · xx个视频"` + 认证文案或签名单行省略；
     - 右侧 `+ 关注`（主色实心胶囊）/ `已关注`（`surfaceVariant` 胶囊）按钮及加载态。
  4. `BiliSearchVideoCardSkeleton` 与 `BiliSearchCreatorCardSkeleton`：共享单一 `LocalSmdafShimmer` 实例，几何尺寸与真实卡片严格 1:1。

### WP-2：`feature/search` — 双 Tab 独立状态机与排序/翻页逻辑
- **独占文件**：
  - [SearchViewModel.kt](file:///c:/Users/Aa138/YPROJECT/SMDAF/feature/search/src/main/java/com/smdaf/app/feature/search/SearchViewModel.kt)
  - [SearchViewModelTest.kt](file:///c:/Users/Aa138/YPROJECT/SMDAF/feature/search/src/test/java/com/smdaf/app/feature/search/SearchViewModelTest.kt)
- **实现要点**：
  1. 构造函数升级为接收 `searchAll: suspend (query: String, page: Int, cursor: String, sort: SearchVideoSort) -> SearchAllPage`、`searchUsers: suspend (query: String, page: Int, cursor: String, sort: SearchUserSort) -> SearchUsersPage`、可选 `followStates: StateFlow<Map<Long, Boolean>>` 与 `setCreatorFollowing: suspend (Long, Boolean) -> Boolean`。
  2. 状态拆分为顶层输入态 + `selectedTab: SearchResultTab`（`ALL("综合")` / `USERS("用户")`）+ `allTab: SearchAllTabState` + `usersTab: SearchUsersTabState` + `followLoadingMids: Set<Long>` + `followError: String?` + `followRequiresLogin: Boolean`。
  3. **按需加载与代数隔离（Generation Fencing）**：
     - 提交新关键词时递增 `queryGeneration`，取消在途协程，重置两栏分页状态，并立即加载当前激活 Tab；另一 Tab 在首次切过去（`selectTab`）时懒加载，已加载后往返切页零重复请求。
     - 切换单栏排序（`selectVideoSort` / `selectUserSort`）仅重置并刷新该栏，不影响另一栏缓存与滚动位置。
     - `loadMoreAll()` / `loadMoreUsers()` 透传 `nextPage` 与 `nextCursor`，追加时分别按 `bvid` / `mid` 去重；失败写入 `appendError` 且不清空既有列表。
     - 关注切换捕获 `LoginRequiredException` 时标记 `followRequiresLogin = true` 供 UI 引导去登录。

### WP-3：`feature/search` + `app` — 综合/用户双栏结果页 UI 与路由装配
- **归属文件**（待 WP-1 与 WP-2 完成后合龙，或与 WP-1/WP-2 协同）：
  - [SearchResultsScreen.kt](file:///c:/Users/Aa138/YPROJECT/SMDAF/feature/search/src/main/java/com/smdaf/app/feature/search/SearchResultsScreen.kt)
  - [SearchScreen.kt](file:///c:/Users/Aa138/YPROJECT/SMDAF/feature/search/src/main/java/com/smdaf/app/feature/search/SearchScreen.kt)
  - [SearchEntry.kt](file:///c:/Users/Aa138/YPROJECT/SMDAF/feature/search/src/main/java/com/smdaf/app/feature/search/SearchEntry.kt)
  - [PageViewModels.kt](file:///c:/Users/Aa138/YPROJECT/SMDAF/app/src/main/java/com/smdaf/app/di/PageViewModels.kt) 与 [SmdafApp.kt](file:///c:/Users/Aa138/YPROJECT/SMDAF/app/src/main/java/com/smdaf/app/SmdafApp.kt)（透传 `onLogin` 给 `SearchResultsEntry`）
- **实现要点**：
  1. 顶栏：`返回按钮` + `CompactSearchBar` + 右侧粉色 `"搜索"` 按钮。
  2. 一级分类栏：复用 `core/ui` 既有 `CompactTabRow(titles = listOf("综合", "用户"), pagerState = pagerState)` + `SlideTabPager`（粉条平滑跟手，不双向回写打断连点）。
  3. 二级排序条：
     - 「综合」栏顶部紧凑胶囊行：`默认排序 | 新发布 | 播放多 | 弹幕多`（切换后该栏 `listState.scrollToItem(0)`）；
     - 「用户」栏顶部紧凑胶囊行：`默认排序 | 粉丝数最高 | 粉丝数最低 | 等级最高`。
  4. 「综合」列表结构：
     - 当 `sort == DEFAULT` 且 `inlineCreators.isNotEmpty()` 时，顶部展示最多 2 张 `BiliSearchCreatorCard`，若 `totalUserCount > inlineCreators.size` 附带 `"查看全部相关用户 >"` 点击平滑切至「用户」Tab（`pagerState.switchToPage(1)`）；
     - 下方接 `BiliSearchVideoCard` 列表（`transitionScene = "search-results"`），底部展示 `loadingMore` 指示器、`appendError` 点击重试条或 `"没有更多内容了"` 收尾提示。
  5. 「用户」列表结构：全量分页 `BiliSearchCreatorCard` + 关注按钮与未登录 `MessagePanel("去登录")` 提示条。

---

## 四、非主观验收判据（客观证明正确性）

1. **状态机单测不变量（`SearchViewModelTest`）**：
   - 未完成首次加载前（`hasLoaded == false`）绝不落入空结果分支；
   - 切往「用户」Tab 仅触发一次 `searchUsers`，再切回「综合」零额外请求；
   - 修改输入框草稿词但未提交时，点击错误重试仍请求原 `submittedQuery`；
   - 第 2 页续载抛错时第 1 页列表完整保留且 `appendError != null`，重试第 2 页成功后无缝追加并按 `bvid`/`mid` 去重；
   - 快速连发两次搜索词或快速切换排序时，慢返回的旧请求结果绝不覆盖新结果；
   - 未登录点关注触发 `LoginRequiredException` 时暴露 `followRequiresLogin == true`。
2. **自动化编译、单测与 Lint 门禁**：
   ```powershell
   .\scripts\test\scope.ps1 bilibili,ui,search,boundary -Compile -Lint
   ```
   必须 `PASS` 且 `warnings/errors == 0`，`AgentBoundaryTest` 与模块单向依赖零违规。
