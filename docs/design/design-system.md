# SMDAF 模块化前端设计系统（Design System）

## 1. 设计库来源与选型

SMDAF 前端设计系统优先复用业界成熟的 Jetpack Compose 官方组件库与成熟依赖

| 能力域 | 选用方案 / SDK | 版本与定位 |
| --- | --- | --- |
| 通用组件与排版系统 | `androidx.compose.material3`（Compose BOM `2026.05.00` / Compose `1.11.1`） | 提供标准 Material 3 色彩系统、`ModalBottomSheet`、`PullToRefreshBox` 与统一 `SmdafTypography` 排版体系 |
| 页面转场 | Jetpack Navigation 3（1.0.1）与 Compose | 页面保留列表位置。栏目正文水平推入与回退，普通子页向右退出，视频由独立画布展开与折叠 |
| 竖向惯性渐停 | AndroidX Compose Foundation | 视频列表继承平台样条衰减和高刷帧采样，关注页只通过无状态适配器降低松手速度 15% |
| 上下微透模糊栏 | `dev.chrisbanes.haze:haze`（`1.7.1`） | 独立收口于 `TranslucentBar.kt`，深色模式下以基本纯黑（`#0A0A0C`）叠轻微高斯模糊隐约透出底层视频色彩，`hazeSource` 与 `hazeEffect` 严格兄弟隔离 |
| 骨架屏微光动效 | `com.valentinilk.shimmer:compose-shimmer` | `1.3.3`；标准 Compose Shimmer 渲染管线 |
| 细线条扁平矢量图标 | `com.composables:icons-lucide-cmp` | `2.2.1` |
| 图像加载与缓存承接 | `io.coil-kt:coil-compose` | `2.7.0` |
