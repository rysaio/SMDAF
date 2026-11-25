# SMDAF 模块化前端设计系统（Design System）

## 1. 设计库来源与选型

SMDAF 前端设计系统优先复用业界成熟的 Jetpack Compose 开源生态与官方组件库，不自造底层模糊、骨架屏或动画轮子：

| 能力域 | 选用方案 / SDK | 版本与定位 |
| --- | --- | --- |
| 通用组件与排版系统 | `androidx.compose.material3`（Compose BOM `2025.10.01`） | 提供标准 Material 3 色彩系统、扁平容器、下拉刷新状态与交互规范 |
| 共享元素与空间过渡 | `androidx.compose.animation`（`SharedTransitionLayout` / `AnimatedContent`） | 官方声明式物理弹簧过渡，用于作者卡片向全屏双纵列视图的无缝衔接 |
| 实时毛玻璃与渐进模糊 | `dev.chrisbanes.haze:haze` + `haze-materials` | `1.7.1`；Android 12+（API 31+）基于 `RenderEffect` 硬件加速模糊，低版本自动降级柔和半透明材质 |
| 骨架屏微光动效 | `com.valentinilk.shimmer:compose-shimmer` | `1.3.3`；标准 Compose Shimmer 渲染管线，承载异步视频卡片首帧占位 |
| 细线条扁平矢量图标 | `com.composables:icons-lucide-cmp` | `2.2.1`；业界成熟的 Lucide 细线条矢量图标库，贴近 Apple / YouTube 视觉气质 |
| 矢量微动效运行时 | `com.airbnb.android:lottie-compose` | `6.7.1`；业界标准矢量动画引擎，承载空态与状态微动效 |
| 图像加载与柔和淡入 | `io.coil-kt:coil-compose` | `2.7.0`；配合 WebP 尺寸后缀实现内存命中 0ms 瞬显、冷解码 `140ms` 淡入 |

## 2. 模块组织与文件职责

设计系统统一收敛在 `app/src/main/java/com/smdaf/app/ui/designsystem/`：

- [SmdafTokens.kt](../../app/src/main/java/com/smdaf/app/ui/designsystem/SmdafTokens.kt)：集中定义间距（`SmdafSpacing`）、圆角（`SmdafRadius`，含 `walletCard`/`walletMedia`/`walletSheetCard`）、扁平叠卡微阴影参数（`SmdafFlatShadowTokens`），并通过 `LocalSmdafDesignTokens` 随 [Theme.kt](../../app/src/main/java/com/smdaf/app/ui/theme/Theme.kt) 注入。
- [SmdafMotion.kt](../../app/src/main/java/com/smdaf/app/ui/designsystem/SmdafMotion.kt)：封装物理弹簧（`SmdafMotion.spatialSpring` / `quickSpatialSpring` / `walletSnapSpring` / `walletExpandSpring` / `walletDismissReboundSpring`）、`SharedBoundsTransform` / `WalletBoundsTransform`、三次 Hermite `smoothStep` 连续插值与 Apple Wallet 轮播几何变换 `computeWalletCarouselTransform`。
- [SmdafGlass.kt](../../app/src/main/java/com/smdaf/app/ui/designsystem/SmdafGlass.kt)：封装 `Modifier.smdafGlassSurface`（含底栏分层透明度档位 `BottomBarFollowing` 与更不透明的 `BottomBarDense`）、`Modifier.smdafSoftTopShadow` 与 `SmdafFrostedTopBar`。
- [SmdafSurfaces.kt](../../app/src/main/java/com/smdaf/app/ui/designsystem/SmdafSurfaces.kt)：提供贝塞尔连续曲率圆角 `SmdafSquircleShape`、轻拟物卡片容器 `SmdafWalletCardSurface`、无框扁平卡片 `SmdafFlatCard`、微光占位 `SmdafShimmerBox` 与带毛玻璃胶囊及轻触觉的 `SmdafPullToRefreshBox`。
- [SmdafIcons.kt](../../app/src/main/java/com/smdaf/app/ui/designsystem/SmdafIcons.kt)：统一导出 `SmdafIcons` 语义图标映射（基于 Lucide Compose Icons），收口外部图标库依赖。
- [SmdafLottie.kt](../../app/src/main/java/com/smdaf/app/ui/designsystem/SmdafLottie.kt)：封装 `SmdafLottieAnimation`，统一 Lottie 组合加载与柔和淡入展示。

## 3. 核心视觉与抗闪烁准则

1. **扁平无框卡片（YouTube × Apple Pay）**
   - 卡片移除外圈 `BorderStroke` 与厚重 `shadowElevation`，通过浅灰画布（`#F3F4F6` / `#0F1012`）与纯面卡片（`#FFFFFF` / `#181A1E`）的自然色阶建立层次。
   - 仅在书签式叠卡覆盖前卡边缘时，通过 `smdafSoftTopShadow` 绘制极浅的顶部半透明环境阴影（亮色 `5.5%`、暗色 `22%`）与 `0.5.dp` 微光沿线，保持轻盈扁平感。
2. **滚动连续性与零闪烁规范**
   - 叠卡变换必须使用 C1 连续曲线（`SmdafMotion.smoothStep`），禁止分段 `if/else` 阶跃。
   - **禁止对互相遮挡的卡片设置外部 `alpha < 1f`**：避免滑动重叠时出现透底重影闪烁；使用 `SmdafFlatCard` 内置 `dimOverlayAlpha` 在绘制阶段施加至多 `5.5%` 的内部柔和暗化表达景深。
   - 占位卡片必须与目标媒体保持一致的 `16:9` 纵横比与标题高度，配合 `SmdafShimmerBox` 消除回填时的高度跳变。
3. **Haze 毛玻璃分层隔离**
   - 每个独立滚动容器维护专属 `HazeState`（顶层底栏 `rootHazeState`、关注流 `stackHazeState`、作者展开页 `sheetHazeState`），`hazeSource` 与 `smdafGlassSurface` 保持同级互斥，不得跨越 `SharedTransitionLayout` 共享转场包裹。
   - 毛玻璃浮层容器不得再包实心不透明 `Surface`，避免遮挡背景模糊纹理。

## 4. 新页面复用指南

- 新建列表卡片：优先使用 `SmdafFlatCard` + `LocalSmdafDesignTokens.current`。
- 新建吸顶栏/悬浮条：滚动容器挂 `Modifier.hazeSource(hazeState)`，浮层使用 `SmdafFrostedTopBar` 或 `Modifier.smdafGlassSurface(...)`。
- 新建异步占位：直接使用 `SmdafShimmerBox`，保持与真实内容相同尺寸约束。
- 新增页面过渡或展开动效：统一使用 `SmdafMotion` 弹簧与淡入淡出时长，避免独立硬编码动画参数。
- 新增矢量图标与微动效：优先通过 `SmdafIcons` 与 `SmdafLottieAnimation` 接入，避免业务模块直接依赖第三方图标/动画细节。

## 5. 组件库优先开发原则

1. **工具链稳定基线**：保持 `compileSdk = 36` / `AGP 8.13.2` 工具链不变，所有引入的第三方组件库必须原生兼容该基线，不因单库升级破坏离线构建与模拟器验收。
2. **设计系统优先复用**：后续新功能与既有页面（搜索、作者主页、片库、设置）改造一律优先复用 `ui/designsystem/` 既有封装及既定成熟 SDK（Material 3、Compose Animation、Haze、Compose Shimmer、Lucide Icons、Lottie Compose、Coil），禁止在 `feature/*` 内重造毛玻璃、骨架屏、外框投影或零散动画曲线。

