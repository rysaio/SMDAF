# SMDAF 模块化前端设计系统（Design System）

## 1. 设计库来源与选型

SMDAF 前端设计系统优先复用业界成熟的 Jetpack Compose 官方组件库与成熟依赖，不手搓状态机与底层动画/惯性轮子：

| 能力域 | 选用方案 / SDK | 版本与定位 |
| --- | --- | --- |
| 通用组件与排版系统 | `androidx.compose.material3`（Compose BOM `2026.05.00` / Compose `1.11.1`） | 提供标准 Material 3 色彩系统、`ModalBottomSheet`、`PullToRefreshBox` 与统一 `SmdafTypography` 排版体系 |
| 页面转场 | Jetpack Navigation 3（1.0.1）与 Compose | 页面保留列表位置。栏目正文水平推入与回退，普通子页向右退出，视频由独立画布展开与折叠 |
| 竖向惯性渐停 | `com.github.iamjosephmj:flinger`（`2.1.1`） | 独立收口于 `FeedFling.kt`，配置对齐 YouTube / Android `OverScroller` 的 `YouTubeFeedFlingConfig`（`scrollFriction = 0.015f`、`decelerationFriction = 0.84f`、`splineInflection = 0.35f`、`splineStartTension = 0.5f`），避免 `smoothCurve()` 的 5s+ 长拖尾 |
| 上下微透模糊栏 | `dev.chrisbanes.haze:haze`（`1.7.1`） | 独立收口于 `TranslucentBar.kt`，深色模式下以基本纯黑（`#0A0A0C`）叠轻微高斯模糊隐约透出底层视频色彩，`hazeSource` 与 `hazeEffect` 严格兄弟隔离 |
| 骨架屏微光动效 | `com.valentinilk.shimmer:compose-shimmer` | `1.3.3`；标准 Compose Shimmer 渲染管线，承载全宽视频卡片首帧占位 |
| 细线条扁平矢量图标 | `com.composables:icons-lucide-cmp` | `2.2.1`；统一 Lucide 细线条矢量图标入口 |
| 图像加载与缓存承接 | `io.coil-kt:coil-compose` | `2.7.0`；配合 WebP 尺寸后缀实现内存命中 0ms 瞬显与共享转场首帧零黑闪 |

## 2. 模块组织与文件职责

- [Typography.kt](../../app/src/main/java/com/smdaf/app/ui/theme/Typography.kt)、[Color.kt](../../app/src/main/java/com/smdaf/app/ui/theme/Color.kt) & [Theme.kt](../../app/src/main/java/com/smdaf/app/ui/theme/Theme.kt)：基于系统 `FontFamily.SansSerif` 注入 `SmdafTypography`（关闭 `includeFontPadding`、`LineHeightStyle` 收紧行距，视频详情主标题 `titleLarge = 17sp/22sp`、列表视频卡片标题 `titleMedium = 16sp/19sp` + `letterSpacing = 0.35sp`、`bodySmall = 12sp/16sp`）；深色模式字色对齐 YouTube 高明度中性白/浅灰（`NightText = #FFFFFF`、`NightMuted = #AEAEAE`），并在 `SmdafTheme` 根部向下提供 `LocalContentColor = onBackground`。
- [TranslucentBar.kt](../../app/src/main/java/com/smdaf/app/ui/designsystem/TranslucentBar.kt)：统一上下栏微透模糊原语（`smdafTranslucentBar`、`LocalFeedHazeState`）。
- [FeedChromeScroll.kt](../../app/src/main/java/com/smdaf/app/ui/components/FeedChromeScroll.kt) & [RootBottomBar.kt](../../app/src/main/java/com/smdaf/app/ui/components/RootBottomBar.kt)：解耦上下栏滚动联动（顶栏通过 `derivedStateOf` + `shouldCollapseTopBar` 在首个视频顶部越过屏幕顶部时触发离散布尔翻转，再与底栏共享的回滑显隐信号经 `resolveTopStripMode` 组合为「展开 / 隐藏（仅留状态栏模糊带）/ 紧凑弹出（头像缩小、间距收窄、多展示右侧头像）」三态，回到顶部复原展开态；上移/缩放/淡出在 `FollowingTopStrip` 的 `graphicsLayer` 绘制阶段完成，仅紧凑态槽位收窄于布局阶段读取动画值；选中圈为黑（深色模式为白）细环并渐隐渐显；底栏按滚动方向防抖显隐，从视频页、二级页或应用外回到最外层首页时通过 `revealBottomBarFromReturn` 沿底部均匀滑出且不阻断触控）、主页键重选、当前头像单击和其他头像双击回顶与 `44.dp` 纯图标微透底栏。
- [SmdafBottomSheet.kt](../../app/src/main/java/com/smdaf/app/ui/components/SmdafBottomSheet.kt)：全站统一单态底部弹层（无半展开中间态，与主页面共用窗口由根级 `SmdafSheetHost` 渲染，退场瞬间释放遮罩触控消除关闭后无响应期；面板按 `surfaceContainerLow` 显式提供 `LocalContentColor`（回落 `onSurface`）以确保深浅色模式文本与图标对比度；入场前程近匀速、末段快减速微阻尼回落卡位，退场快加速后匀速滑出；默认随内容定高并支持面板内滚动，视频详情页播放器设置传入 `anchorTopPx` 使其顶部对齐视频信息卡底沿；视频简介取消弹层改为页内原地展开）。
- [SmdafTokens.kt](../../app/src/main/java/com/smdaf/app/ui/designsystem/SmdafTokens.kt)：间距、圆角与统一动效令牌（`LocalSmdafDesignTokens.current.motion`）。
- [SmdafSurfaces.kt](../../app/src/main/java/com/smdaf/app/ui/designsystem/SmdafSurfaces.kt)：提供扁平卡片 `SmdafFlatCard` 与微光占位 `SmdafShimmerBox`。
- [SmdafIcons.kt](../../app/src/main/java/com/smdaf/app/ui/designsystem/SmdafIcons.kt)：统一导出 `SmdafIcons` 语义图标映射（含 `MoreHorizontal`、`MoreVertical`、`Minimize`、`Copy` 等）。
- [YouTubeVideoCard.kt](../../app/src/main/java/com/smdaf/app/ui/components/YouTubeVideoCard.kt)：全宽紧贴两侧的 YouTube 风格视频卡片（标准 `16:9` 封面容器 + `biliFitThumbnailUrl` 不裁切宽缩略图 + `ContentScale.Fit` 纯黑底，与播放页默认适应模式 1:1 匹配；左下 `34.dp` 高清头像点击直达作者页、圆顶略高于标题顶缘 + 两行高明度标题与无圆点播放三角元信息 + 与标题同色居中微移的竖向三点 `⋮` + 底部 `14.dp` 双圆角，卡片间距 `6.dp`）、`YouTubeVideoCardSkeleton` 与 `LocalLibraryStore`。
- [SharedVideoCover.kt](../../app/src/main/java/com/smdaf/app/ui/components/SharedVideoCover.kt)、[NavHost.kt](../../app/src/main/java/com/smdaf/app/ui/components/NavHost.kt) & [VideoTransitionHost.kt](../../app/src/main/java/com/smdaf/app/feature/video/VideoTransitionHost.kt)：卡片提供封面坐标，导航宿主负责页面切换，视频画布负责从卡片位置展开。
- [FeedFling.kt](../../app/src/main/java/com/smdaf/app/ui/components/FeedFling.kt)：独立承载基于 `flinger:2.1.1` 的 YouTube / `OverScroller` 对齐物理配置（`YouTubeFeedFlingConfig`、`rememberYouTubeFeedFlingBehavior()`）。
- [VerticalFeedList.kt](../../app/src/main/java/com/smdaf/app/ui/components/VerticalFeedList.kt)：统一竖向信息流容器（接入 `rememberYouTubeFeedFlingBehavior()`、`rememberFeedListState()` 的 Compose 1.11 `LazyLayoutCacheWindow` 预取窗口、标准 M3 `PullToRefreshBox` 与触底续载）。

## 3. 核心视觉与交互准则

1. **YouTube 风格全宽视频卡片**
   - 关注页、搜索结果页、作者主页视频 Tab、播放页相关推荐统一复用 `YouTubeVideoCard`（列表左右零边距紧贴屏幕两侧、项间距 `6.dp` 露出画布底色，上部采用标准 `16:9` 黑底 `ContentScale.Fit` 不裁切封面，底部左右 `14.dp` 双圆角）。
   - 关注页使用不透明页面底色，顶栏下缘渐隐；列表起点预留 8dp 纯色间隔。关注卡片标题栏的亮度介于页面底色与普通卡片之间。
   - 仅片库（历史/收藏/赞过）维持紧凑横卡。
2. **独立画布视频转场、触控释放与上游加速策略**
   - 视频画布用 460 毫秒从卡片或小窗的实际位置展开，详情贴着画面下沿逐步显现，后半程展开顶部背景。无卡片坐标时从播放位下方淡入。手动播放时封面从黑底淡入，点击后连接视频画面；自动播放直接起播。
   - 视频页通过按钮或系统返回立即退栈，画布用 420 毫秒向右下圆角折叠，详情先淡出。关闭小窗时末帧随画布收缩渐隐；开启小窗且已开始播放时，画布收至小窗并交接原播放器。
   - 每次进入视频建立独立页面记录，续播进度按视频保存。
   - 清晰度与加载速度并重：保留卡片高清 WebP（`1.15×` / `720px` 下限）与头像清晰度（`1.6×` / `200px` 下限）；Coil 使用独立无 Cookie `OkHttpClient`（单域名 `16` 并发、零 WebView `CookieManager` IPC）；B 站视频页优先走 `x/web-interface/view/detail` 单 RTT 聚合（同步预热详情、关联推荐、标签与关注态）、现代 WBI `x/player/wbi/playurl`、两段式秒出推荐与并行化作者页接口。
   - 播放器全屏态隐藏底部常驻细进度条（仅呼出控件层时展示可拖动进度条）。
3. **滚动与触控稳定性**
   - 关注、发现和「我的」共用页面历史。切换栏目时底栏固定，只切换图标选中态；正文水平推入或回退。「全部关注」和片库列表各自保存筛选与滚动位置；底栏切回已访问栏目时回到其最近一层，发现页内左滑与系统返回均回到来源页。
   - 所有竖向视频信息流统一接入 `SmdafVerticalFeedList` + `rememberFeedListState()`（`LazyLayoutCacheWindow` + `PausableComposition` 分帧预组合 + `YouTubeFeedFlingConfig` 利落渐停），确保帧率平稳且惯性渐停手感一致。
4. **工具链稳定基线**
   - 保持 `compileSdk = 36` / `AGP 8.13.2` / `Kotlin 2.2.21` 与 Compose BOM `2026.05.00` 稳定基线不变。
