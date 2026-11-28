# SMDAF 模块化前端设计系统（Design System）

## 1. 设计库来源与选型

SMDAF 前端设计系统优先复用业界成熟的 Jetpack Compose 官方组件库与成熟依赖，不手搓状态机与底层动画/惯性轮子：

| 能力域 | 选用方案 / SDK | 版本与定位 |
| --- | --- | --- |
| 通用组件与排版系统 | `androidx.compose.material3`（Compose BOM `2026.05.00` / Compose `1.11.1`） | 提供标准 Material 3 色彩系统、`ModalBottomSheet`、`PullToRefreshBox` 与统一 `SmdafTypography` 排版体系 |
| 路由与共享容器转场 | `androidx.navigation3`（`1.0.1`）+ `SharedTransitionLayout` | 声明式返回栈与双层 `sharedBounds`（外层整卡 `RemeasureToBounds` + 内层封面 `scaleToBounds`），零三方 Sheet 库 |
| 竖向惯性渐停 | `com.github.iamjosephmj:flinger`（`2.1.1`） | 单点接入 `SmdafVerticalFeedList`，采用内置 `FlingPresets.smoothCurve()` 平滑惯性预设 |
| 骨架屏微光动效 | `com.valentinilk.shimmer:compose-shimmer` | `1.3.3`；标准 Compose Shimmer 渲染管线，承载全宽视频卡片首帧占位 |
| 细线条扁平矢量图标 | `com.composables:icons-lucide-cmp` | `2.2.1`；统一 Lucide 细线条矢量图标入口 |
| 图像加载与缓存承接 | `io.coil-kt:coil-compose` | `2.7.0`；配合 WebP 尺寸后缀实现内存命中 0ms 瞬显与共享转场首帧零黑闪 |

## 2. 模块组织与文件职责

- [Typography.kt](../../app/src/main/java/com/smdaf/app/ui/theme/Typography.kt) & [Theme.kt](../../app/src/main/java/com/smdaf/app/ui/theme/Theme.kt)：基于系统 `FontFamily.SansSerif` 注入 `SmdafTypography`（关闭 `includeFontPadding`、`LineHeightStyle` 收紧行距，`titleLarge = 18.5sp/24sp`、`titleMedium = 15sp/19.5sp`、`bodySmall = 12sp/16sp`）。
- [SmdafTokens.kt](../../app/src/main/java/com/smdaf/app/ui/designsystem/SmdafTokens.kt)：间距、圆角与统一动效令牌（`LocalSmdafDesignTokens.current.motion`）。
- [SmdafSurfaces.kt](../../app/src/main/java/com/smdaf/app/ui/designsystem/SmdafSurfaces.kt)：提供扁平卡片 `SmdafFlatCard` 与微光占位 `SmdafShimmerBox`。
- [SmdafIcons.kt](../../app/src/main/java/com/smdaf/app/ui/designsystem/SmdafIcons.kt)：统一导出 `SmdafIcons` 语义图标映射（含 `MoreHorizontal`、`Minimize`、`Copy` 等）。
- [YouTubeVideoCard.kt](../../app/src/main/java/com/smdaf/app/ui/components/YouTubeVideoCard.kt)：全宽 YouTube 风格视频卡片（上部全宽无圆角 16:9 封面 + 左下 36dp 头像 + 右缩两行标题/元信息 + 右侧 `•••` M3 `ModalBottomSheet` + 底部 14dp 双圆角）、`YouTubeVideoCardSkeleton` 与 `LocalLibraryStore`。
- [SharedVideoCover.kt](../../app/src/main/java/com/smdaf/app/ui/components/SharedVideoCover.kt) & [NavHost.kt](../../app/src/main/java/com/smdaf/app/ui/components/NavHost.kt)：统一 `SharedVideoCover`、`sharedVideoCardBounds`、`sharedVideoCoverBounds`、`skipToLookaheadIfShared` 与支持透明共享容器的 `SmdafNavHost`。
- [VerticalFeedList.kt](../../app/src/main/java/com/smdaf/app/ui/components/VerticalFeedList.kt)：统一竖向信息流容器（内置 `FlingPresets.smoothCurve()` + 标准 M3 `PullToRefreshBox` + 触底续载）。

## 3. 核心视觉与交互准则

1. **YouTube 风格全宽视频卡片**
   - 关注页、搜索结果页、作者主页视频 Tab、播放页相关推荐统一复用 `YouTubeVideoCard`（列表左右零边距、项间距 `10.dp` 露出画布底色，自然呈现上部横幅与底部左右 `14.dp` 双圆角）。
   - 仅片库（历史/收藏/赞过）维持紧凑横卡。
2. **一镜到底与 MiniPlayer 不断播**
   - 点击视频卡片通过 `LocalPrepareVideoTransitionSeed` 预填标题/UP/播放量与双层共享 key；`NavHost` 为共享路由启用透明外盒，卡片自列表处上下延展至完整 `VideoScreen` 且第 0 帧即显示真实标题与元信息。
   - 播放页收起至底栏 `MiniPlayerBar` 与点击 `MiniPlayerBar` 恢复均采用纯触发式声明式动画；`ActivePlaybackHost` 以 `movableContentOf` 复用单一 `ExoPlayer` 与 `TextureView` `PlayerView`，切换不断播。
3. **滚动与触控稳定性**
   - 根层 Tab 切换采用 `rememberSaveableStateHolder()` + `Crossfade`，不再嵌套外层 `HorizontalPager`；横向 `SlideTabPager` 仅保留在关注页 UP/分类切换与作者页内部 Tab。
   - 所有竖向信息流统一接入 `SmdafVerticalFeedList`，确保惯性渐停手感一致。
4. **工具链稳定基线**
   - 保持 `compileSdk = 36` / `AGP 8.13.2` / `Kotlin 2.2.21` 与 Compose BOM `2026.05.00` 稳定基线不变。
