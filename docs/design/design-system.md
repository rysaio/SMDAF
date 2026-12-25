# SMDAF 模块化前端设计系统（Design System）

## 1. 设计库来源与选型

SMDAF 前端设计系统优先复用业界成熟的 Jetpack Compose 官方组件库与成熟依赖

| 能力域 | 选用方案 / SDK | 版本与定位 |
| --- | --- | --- |
| 通用组件与排版系统 | `androidx.compose.material3`（Compose BOM `2026.05.00` / Compose `1.11.1`） | 提供标准 Material 3 色彩系统、`ModalBottomSheet`、`PullToRefreshBox` 与统一 `SmdafTypography` 排版体系 |
| 页面转场 | Jetpack Navigation 3（1.2.2）与 Compose | 页面保留列表位置。栏目正文水平推入与回退，普通子页向右退出，视频页过渡动效详见 [视频详情页过渡动效设计](video-transition-motion.md) |
| Cupertino 动效曲线 | `io.github.robinpcrd:cupertino-core`（`3.3.1`） | 为设置内可选的「Cupertino」视频页展开/收起过渡提供标准 `cupertinoTween()` 与 `CupertinoEasing` |
| 竖向惯性渐停 | AndroidX Compose Foundation | 视频列表继承平台样条衰减和高刷帧采样，关注页只通过无状态适配器降低松手速度 15% |
| 上下微透模糊栏 | `dev.chrisbanes.haze:haze`（`1.7.1`） | 独立收口于 `TranslucentBar.kt`，深色模式下以基本纯黑（`#0A0A0C`）叠轻微高斯模糊隐约透出底层视频色彩，`hazeSource` 与 `hazeEffect` 严格兄弟隔离 |
| 骨架屏微光动效 | `com.valentinilk.shimmer:compose-shimmer` | `1.3.3`；标准 Compose Shimmer 渲染管线 |
| 细线条扁平矢量图标 | `com.composables:icons-lucide-cmp` | `2.2.1` |
| 图像加载与缓存承接 | `io.coil-kt:coil-compose` | `2.7.0` |

2. **现代克制审美（对齐 iOS / Liquid Glass / Airbnb / Patreon 质感）**：
   - 拒绝笨重的经典 Material 3 样式（如厚边框输入框、高饱和实色大方块按钮、默认弹窗），拒绝浮夸的 B 站装饰风或 AI 模板味（无霓虹渐变、无多余角标和堆砌图标）。
   - 采用零色偏中性灰阶构建清晰的底色 / 卡片 / 胶囊明度阶梯，辅以极细半透高光/描边（Liquid Glass 轻质感）与紧凑克制的排版字距行距。
3. **连续、非线性的物理动效**：
   - 交互转场优先使用物理弹簧与非线性曲线（如弧线位移、可中断手势衔接），保持既有视觉元素的空间连续性，避免生硬的整页直线切入与生硬叠盖。
