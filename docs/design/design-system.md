# SMDAF 模块化前端设计系统（Design System）

## 1. 设计库来源与选型

SMDAF 前端设计系统优先复用业界成熟的 Jetpack Compose 开源生态与官方组件库，不自造底层模糊、骨架屏或动画轮子：

| 能力域 | 选用方案 / SDK | 版本与定位 |
| --- | --- | --- |
| 通用组件与排版系统 | `androidx.compose.material3`（Compose BOM `2025.10.01`） | 提供标准 Material 3 色彩系统、扁平容器、下拉刷新状态与交互规范 |
| 空间与路由过渡 | `androidx.compose.animation`（`AnimatedContent` / `AnimatedVisibility` / `SpringSpec`） | 官方声明式物理弹簧过渡，统一由 `LocalSmdafDesignTokens.current.motion` 提供 |
| 实时毛玻璃与分层模糊 | `dev.chrisbanes.haze:haze` + `haze-materials` | `1.7.1`；Android 12+（API 31+）基于 `RenderEffect` 硬件加速模糊，低版本自动降级柔和半透明材质 |
| 骨架屏微光动效 | `com.valentinilk.shimmer:compose-shimmer` | `1.3.3`；标准 Compose Shimmer 渲染管线，承载异步视频卡片首帧占位 |
| 细线条扁平矢量图标 | `com.composables:icons-lucide-cmp` | `2.2.1`；业界成熟的 Lucide 细线条矢量图标库，统一全应用图标入口 |
| 图像加载与柔和淡入 | `io.coil-kt:coil-compose` | `2.7.0`；配合 WebP 尺寸后缀实现内存命中 0ms 瞬显、冷解码 `140ms` 淡入 |

## 2. 模块组织与文件职责

设计系统统一收敛在 `app/src/main/java/com/smdaf/app/ui/designsystem/`：

- [SmdafTokens.kt](../../app/src/main/java/com/smdaf/app/ui/designsystem/SmdafTokens.kt)：集中定义间距（`SmdafSpacing`）、圆角（`SmdafRadius`）、扁平叠卡微阴影参数（`SmdafFlatShadowTokens`）以及统一动效令牌（`SmdafMotionTokens`，含 `navSpring` / `spatialSpring` / `quickSpatialSpring` 与淡入淡出时长），并通过 `LocalSmdafDesignTokens` 随 [Theme.kt](../../app/src/main/java/com/smdaf/app/ui/theme/Theme.kt) 注入给官方 Compose Animation API。
- [SmdafGlass.kt](../../app/src/main/java/com/smdaf/app/ui/designsystem/SmdafGlass.kt)：封装 `Modifier.smdafGlassSurface`（`Regular` / `Thin` / `TopBar` / `BottomBarFollowing` / `BottomBarDense`，保留渐进毛玻璃与材质质感）、`Modifier.smdafSoftTopShadow` 与基于 Material 3 `Surface` 的 `SmdafFrostedTopBar`。
- [SmdafSurfaces.kt](../../app/src/main/java/com/smdaf/app/ui/designsystem/SmdafSurfaces.kt)：提供无框扁平卡片 `SmdafFlatCard`、微光占位 `SmdafShimmerBox` 与带毛玻璃胶囊及轻触觉的 `SmdafPullToRefreshBox`。
- [SmdafIcons.kt](../../app/src/main/java/com/smdaf/app/ui/designsystem/SmdafIcons.kt)：统一导出 `SmdafIcons` 语义图标映射（基于 Lucide Compose Icons，含播放器与互动语义图标如 `Play` / `Pause` / `ThumbUp` / `Star`），收口外部图标库依赖。

## 3. 核心视觉与抗闪烁准则

1. **扁平无框卡片（YouTube × Apple Pay）**
   - 卡片移除外圈 `BorderStroke` 与厚重 `shadowElevation`，通过浅灰画布（`#F3F4F6` / `#0F1012`）与纯面卡片（`#FFFFFF` / `#181A1E`）的自然色阶建立层次。
   - 仅在需要柔和层次边界时，通过 `smdafSoftTopShadow` 绘制极浅的顶部半透明环境阴影（亮色 `5.5%`、暗色 `22%`）与 `0.5.dp` 微光沿线，保持轻盈扁平感。
2. **滚动连续性与零闪烁规范**
   - 页面路由与列表切换直接交由 Jetpack Compose 官方 `SeekableTransitionState` / `AnimatedContent` / `HorizontalPager` 管线处理，不手搓帧驱动动画与触控锁补丁；`SlideTabPager` 以 `PagerState` 为唯一真相来源，点击切页直接调用 `PagerState.switchToPage`，避免外部 `selectedIndex` 双向回写打断连续点击。
   - 竖向视频流（关注页、关注合集页、视频页相关推荐/评论、搜索结果页）统一复用 `SmdafVerticalFeedList`（原生 `LazyColumn` + 可选单页标准 Material 3 `PullToRefreshBox` + 统一触底分页），顶栏/底栏采用独立 `Column` 布局而非悬浮叠在列表上的 `hazeSource` 离屏层，确保 120Hz 惯性滚动与原生弹性越界回弹不被模糊层与外层位移破坏。
   - **禁止对互相遮挡的卡片设置外部 `alpha < 1f`**：避免滑动重叠时出现透底重影闪烁；使用 `SmdafFlatCard` 内置 `dimOverlayAlpha` 在绘制阶段施加柔和暗化表达景深。
   - 占位卡片必须与目标媒体保持一致的 `16:9` 纵横比与标题高度，配合 `SmdafShimmerBox` 消除回填时的高度跳变。
3. **Haze 毛玻璃分层隔离**
   - 每个独立滚动容器维护专属 `HazeState`，`hazeSource` 与 `smdafGlassSurface` 保持同级互斥。
   - 毛玻璃浮层容器不得再包实心不透明 `Surface`，避免遮挡背景模糊纹理。

## 4. 新页面复用指南

- 新建列表卡片：优先使用 `SmdafFlatCard` + `LocalSmdafDesignTokens.current`（圆角采用 `RoundedCornerShape`）。
- 新建吸顶栏/悬浮条：滚动容器挂 `Modifier.hazeSource(hazeState)`，浮层使用 `SmdafFrostedTopBar` 或 `Modifier.smdafGlassSurface(...)`。
- 新建异步占位：直接使用 `SmdafShimmerBox`，保持与真实内容相同尺寸约束。
- 新增页面过渡或展开动效：统一使用 `LocalSmdafDesignTokens.current.motion` 提供的弹簧与淡入淡出时长，避免独立硬编码动画参数。
- 新增矢量图标：统一通过 `SmdafIcons` 接入，避免业务模块直接依赖第三方图标库。

## 5. 组件库优先开发原则

1. **工具链稳定基线**：保持 `compileSdk = 36` / `AGP 8.13.2` 工具链不变，所有引入的第三方组件库必须原生兼容该基线，不因单库升级破坏离线构建与模拟器验收。
2. **设计系统优先复用**：后续新功能与既有页面（搜索、作者主页、片库、设置）改造一律优先复用 `ui/designsystem/` 既有封装及既定成熟 SDK（Material 3、Compose Animation、Haze、Compose Shimmer、Lucide Icons、Coil），禁止在 `feature/*` 内重造毛玻璃、骨架屏、外框投影或零散动画曲线。
