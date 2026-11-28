# SMDAF 模块化前端设计系统（Design System）

## 1. 设计库来源与选型

SMDAF 前端设计系统优先复用业界成熟的 Jetpack Compose 官方组件库与成熟依赖，不手搓状态机与底层动画/惯性轮子：

| 能力域 | 选用方案 / SDK | 版本与定位 |
| --- | --- | --- |
| 通用组件与排版系统 | `androidx.compose.material3`（Compose BOM `2026.05.00` / Compose `1.11.1`） | 提供标准 Material 3 色彩系统、`ModalBottomSheet`、`PullToRefreshBox` 与统一 `SmdafTypography` 排版体系 |
| 路由与视频覆层转场 | `androidx.navigation3`（`1.0.1` `OverlayScene`）+ Compose GPU `graphicsLayer` | 声明式返回栈与原生 `OverlayScene` 保活底层页面；视频页独立渲染画布（零全站 `SharedTransitionLayout` / `LookaheadScope` 双测），通过 `VideoTransitionHost` 与 `movableContentOf` 完成展开、右下圆角收起与悬浮小窗无缝交接 |
| 竖向惯性渐停 | `com.github.iamjosephmj:flinger`（`2.1.1`） | 独立收口于 `FeedFling.kt`，配置对齐 YouTube / Android `OverScroller` 的 `YouTubeFeedFlingConfig`（`scrollFriction = 0.015f`、`decelerationFriction = 0.84f`、`splineInflection = 0.35f`、`splineStartTension = 0.5f`），避免 `smoothCurve()` 的 5s+ 长拖尾 |
| 上下微透模糊栏 | `dev.chrisbanes.haze:haze`（`1.7.1`） | 独立收口于 `TranslucentBar.kt`，深色模式下以基本纯黑（`#0A0A0C`）叠轻微高斯模糊隐约透出底层视频色彩，`hazeSource` 与 `hazeEffect` 严格兄弟隔离 |
| 骨架屏微光动效 | `com.valentinilk.shimmer:compose-shimmer` | `1.3.3`；标准 Compose Shimmer 渲染管线，承载全宽视频卡片首帧占位 |
| 细线条扁平矢量图标 | `com.composables:icons-lucide-cmp` | `2.2.1`；统一 Lucide 细线条矢量图标入口 |
| 图像加载与缓存承接 | `io.coil-kt:coil-compose` | `2.7.0`；配合 WebP 尺寸后缀实现内存命中 0ms 瞬显与共享转场首帧零黑闪 |

## 2. 模块组织与文件职责

- [Typography.kt](../../app/src/main/java/com/smdaf/app/ui/theme/Typography.kt)、[Color.kt](../../app/src/main/java/com/smdaf/app/ui/theme/Color.kt) & [Theme.kt](../../app/src/main/java/com/smdaf/app/ui/theme/Theme.kt)：基于系统 `FontFamily.SansSerif` 注入 `SmdafTypography`（关闭 `includeFontPadding`、`LineHeightStyle` 收紧行距，视频详情主标题 `titleLarge = 17sp/22sp`、列表视频卡片标题 `titleMedium = 16sp/19sp` + `letterSpacing = 0.35sp`、`bodySmall = 12sp/16sp`）；深色模式字色对齐 YouTube 高明度中性白/浅灰（`NightText = #FFFFFF`、`NightMuted = #AEAEAE`）。
- [TranslucentBar.kt](../../app/src/main/java/com/smdaf/app/ui/designsystem/TranslucentBar.kt)：统一上下栏微透模糊原语（`smdafTranslucentBar`、`LocalFeedHazeState`）。
- [FeedChromeScroll.kt](../../app/src/main/java/com/smdaf/app/ui/components/FeedChromeScroll.kt) & [RootBottomBar.kt](../../app/src/main/java/com/smdaf/app/ui/components/RootBottomBar.kt)：解耦上下栏滚动联动（顶栏通过 `derivedStateOf` + `shouldCollapseTopBar` 触发离散布尔翻转，并严格在 `FollowingTopStrip` 的 GPU `graphicsLayer` 绘制阶段完成上移/缩放/淡出，布局尺寸恒定零重排、零 Haze 缓冲重建；底栏按滚动方向防抖显隐）、零延迟双击回顶刷新检测与 `44.dp` 纯图标微透底栏。
- [SmdafTokens.kt](../../app/src/main/java/com/smdaf/app/ui/designsystem/SmdafTokens.kt)：间距、圆角与统一动效令牌（`LocalSmdafDesignTokens.current.motion`）。
- [SmdafSurfaces.kt](../../app/src/main/java/com/smdaf/app/ui/designsystem/SmdafSurfaces.kt)：提供扁平卡片 `SmdafFlatCard` 与微光占位 `SmdafShimmerBox`。
- [SmdafIcons.kt](../../app/src/main/java/com/smdaf/app/ui/designsystem/SmdafIcons.kt)：统一导出 `SmdafIcons` 语义图标映射（含 `MoreHorizontal`、`MoreVertical`、`Minimize`、`Copy` 等）。
- [YouTubeVideoCard.kt](../../app/src/main/java/com/smdaf/app/ui/components/YouTubeVideoCard.kt)：全宽紧贴两侧的 YouTube 风格视频卡片（标准 `16:9` 封面容器 + `biliFitThumbnailUrl` 不裁切宽缩略图 + `ContentScale.Fit` 纯黑底，与播放页默认适应模式 1:1 匹配；左下 `34.dp` 高清头像点击直达作者页、圆顶略高于标题顶缘 + 两行高明度标题与无圆点播放三角元信息 + 与标题同色居中微移的竖向三点 `⋮` + 底部 `14.dp` 双圆角，卡片间距 `6.dp`）、`YouTubeVideoCardSkeleton` 与 `LocalLibraryStore`。
- [SharedVideoCover.kt](../../app/src/main/java/com/smdaf/app/ui/components/SharedVideoCover.kt)、[NavHost.kt](../../app/src/main/java/com/smdaf/app/ui/components/NavHost.kt) & [VideoTransitionHost.kt](../../app/src/main/java/com/smdaf/app/feature/video/VideoTransitionHost.kt)：外部卡片封面（`SharedVideoCover` + 非响应式 `VideoLaunchRectHolder` 坐标采集）与详情页播放画布完全分离；`SmdafNavHost` 通过 Navigation 3 原生 `OverlayScene` 叠加视频页而不卸载底层页面；`VideoTransitionHost` 负责独立画布展开/关闭 GPU 动效。
- [FeedFling.kt](../../app/src/main/java/com/smdaf/app/ui/components/FeedFling.kt)：独立承载基于 `flinger:2.1.1` 的 YouTube / `OverScroller` 对齐物理配置（`YouTubeFeedFlingConfig`、`rememberYouTubeFeedFlingBehavior()`）。
- [VerticalFeedList.kt](../../app/src/main/java/com/smdaf/app/ui/components/VerticalFeedList.kt)：统一竖向信息流容器（接入 `rememberYouTubeFeedFlingBehavior()`、`rememberFeedListState()` 的 Compose 1.11 `LazyLayoutCacheWindow` 预取窗口、标准 M3 `PullToRefreshBox` 与触底续载）。

## 3. 核心视觉与交互准则

1. **YouTube 风格全宽视频卡片**
   - 关注页、搜索结果页、作者主页视频 Tab、播放页相关推荐统一复用 `YouTubeVideoCard`（列表左右零边距紧贴屏幕两侧、项间距 `6.dp` 露出画布底色，上部采用标准 `16:9` 黑底 `ContentScale.Fit` 不裁切封面，底部左右 `14.dp` 双圆角）。
   - 仅片库（历史/收藏/赞过）维持紧凑横卡。
2. **独立画布视频转场、触控释放与上游加速策略**
   - 外部卡片封面与详情页视频画布分离渲染（不共享容器）；点击横版卡片时采集 `VideoLaunchRect` 与第 0 帧标题/UP 种子，由 `VideoTransitionHost` 以接近均速的缓动曲线（展开 `460ms` / 关闭 `420ms`）将独立视频画布从原封面坐标平滑移至顶部播放位，下方详情区紧贴画布底沿 GPU 裁切向下展开，展开后程上方同步展开顶区背景底。默认不直接播放时独立画布从无内容纯黑底淡入复用高清 WebP 缩略图，并在 `480ms` 短延迟后自动预缓冲视频流（优先保证页面加载且不等点击播放）。
   - 关闭视频页不做回缩折叠：视频画布以外区域在前 `36%` 快速淡出并显现浅色半透柔幕，底层保活的上级页面迅速淡入，若底栏处于弹出态则于 `t = 0` 同步弹出；视频画布以视觉等比圆角向右下收缩——默认关闭 MiniPlayer 时按 macOS 圆角收起渐隐后停播出栈；开启 MiniPlayer 且处于播放态时精准落位右下角并由同一 `ActivePlaybackHost.movablePlayerSurface`（`movableContentOf`）无缝交接至 [MiniPlayerBar.kt](../../app/src/main/java/com/smdaf/app/feature/video/player/MiniPlayerBar.kt) 的 `FloatingMiniPlayerOverlay`（安全区内自由拖动不吸边、无进度条，单击切换播放/暂停、关闭与展开控件）。
   - 展开/关闭中途短暂屏蔽触控防误触，展开尾段（`>= 0.72`）与关闭尾段（`>= 0.54`）提前释放触控；关闭尾段触控直接透传底层页面，配合 `AppNavigator.markTopVideoClosing` / `finishTopVideoClosing` 可在收缩结束前直接滚动或衔接打开新页面而不残留旧路由。
   - 清晰度与加载速度并重：保留卡片高清 WebP（`1.15×` / `720px` 下限）与头像清晰度（`1.6×` / `200px` 下限）；Coil 使用独立无 Cookie `OkHttpClient`（单域名 `16` 并发、零 WebView `CookieManager` IPC）；B 站视频页优先走 `x/web-interface/view/detail` 单 RTT 聚合（同步预热详情、关联推荐、标签与关注态）、现代 WBI `x/player/wbi/playurl`、两段式秒出推荐与并行化作者页接口。
   - 播放器全屏态隐藏底部常驻细进度条（仅呼出控件层时展示可拖动进度条）。
3. **滚动与触控稳定性**
   - 根层 Tab 切换采用 `rememberSaveableStateHolder()` + `Crossfade`，不再嵌套外层 `HorizontalPager`；关注页去除左右翻页 `SlideTabPager`、仅保留纯竖向滚动，点击顶部头像通过 `AnimatedContent` 触发轻快方向微滑（约 1/7 屏宽 + 淡入淡出）并按标签记忆竖向滚动位置；纯竖向列表启用 `blockHorizontalDragClick`（超过 `touchSlop` 的水平拖动在 `Initial` 阶段消费并取消点击，防止左右滑误触）；横向 `SlideTabPager` 仅保留在作者页内部 Tab。
   - 所有竖向视频信息流统一接入 `SmdafVerticalFeedList` + `rememberFeedListState()`（`LazyLayoutCacheWindow` + `PausableComposition` 分帧预组合 + `YouTubeFeedFlingConfig` 利落渐停），确保帧率平稳且惯性渐停手感一致。
4. **工具链稳定基线**
   - 保持 `compileSdk = 36` / `AGP 8.13.2` / `Kotlin 2.2.21` 与 Compose BOM `2026.05.00` 稳定基线不变。
