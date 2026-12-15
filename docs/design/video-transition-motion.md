# 视频详情页展开与缩小过渡动效设计

> 文档路径：`docs/design/video-transition-motion.md`  
> 适用范围：视频详情页（`feature/video`）展开、悬浮小窗放大、返回关闭/缩回小窗，以及「设置 → 外观 → 过渡动画」中的风格切换。

## 1. 设计目标与总览

视频详情页过渡动画由 `VideoTransitionHost` 统一承载，全程在 GPU `graphicsLayer` 与绘制层完成几何变换，与 `SharedPlayerSurfaceHost` 共享逐帧几何读取器，不重建播放画面树。

当前支持两套用户可在「设置 → 外观 → 过渡动画」自由切换的风格（`VideoTransitionStyle`）：

| 设置项 | 枚举值 | 核心依赖 / 实现文件 | 定位 |
| --- | --- | --- | --- |
| 默认 | `VideoTransitionStyle.DEFAULT` | `VideoTransitionHost.kt` + `VideoBottomRevealTransition.kt` | 非线性快出快落动效，按入口场景区分全宽外卡、小窗放大与底部快速带出 |
| Cupertino | `VideoTransitionStyle.CUPERTINO` | `VideoCupertinoTransition.kt`（依赖 `io.github.robinpcrd:cupertino-core`） | 直接复用 `cupertinoTween()` 标准 iOS 过渡曲线与时长的简洁实现 |

---

## 2. 非线性速度曲线与时长规范（默认风格）

参考 Apple HIG 现代交互动效与主流快出慢停非线性曲线原则：**前段快速起势，临近到位再平滑减速，落位干脆利落，避免长阻尼拖尾与回弹过冲（zero bounce）**。

| 场景 | 时长 | 缓动曲线 (`CubicBezierEasing`) | 提前显现延时 | 体感目标 |
| --- | --- | --- | --- | --- |
| 全宽外卡封面展开 | `340 ms` | `(0.28, 0.52, 0.42, 1.00)` | `295 ms` | 在原 400ms 顺滑展开基础上微缩时长并加入自然非线性节奏：前段明快起势、中后段顺滑减速并干脆落位，避免急促闪跳 |
| 悬浮小窗放大 | `350 ms` | `(0.28, 0.52, 0.42, 1.00)` | 第 0 帧即显现 | 封面非线性顺滑落位顶部，同时详情页同步自屏幕底部顺滑上带 |
| 底部快速带出（其他入口） | `260 ms` | `(0.24, 0.62, 0.38, 1.00)` | `225 ms` | 从下方 20% 处连贯上带到位，兼顾高帧流畅度与轻快体感 |
| 返回收起 / 缩入小窗 | `360 ms` | `(0.28, 0.50, 0.42, 1.00)` | — | 与展开一致的非线性顺滑节奏，清晰停靠至小窗或柔和收起 |

---

## 3. 入口分派矩阵（默认风格）

| 入口来源 | 组件 / 标记 | 展开方式 | 详情区表现 |
| --- | --- | --- | --- |
| 关注页、UP 主投稿、视频详情相关推荐 | `YouTubeVideoCard`（`preferBottomReveal = false`，含有效 `launchRect`） | 全宽外卡封面展开（`computeVideoExpandFrame`） | 提高初始可见高度与建景速度，减少过程体感 |
| 悬浮小窗放大 | `FloatingMiniPlayerOverlay`（`isFromMiniPlayer = true`） | 小窗封面到位 + 详情底部快速带出（`computeMiniPlayerBottomRevealExpandFrame`） | **不再**紧贴上滑封面底部向下展开裁切；随封面到位同时自屏幕底部快速上带 |
| 发现页（单/双列）、历史记录、收藏、点赞、搜索结果、UP 动态转发、推荐实验室、直接 BV 打开 | `DiscoverVideoCard` / `BiliSearchVideoCard`（`preferBottomReveal = true`）或 `rememberVideoCoverClick`（无有效 `launchRect`） | 底部快速带出（`computeVideoBottomRevealExpandFrame`） | 播放器与详情页作为整体自下方快速带出，不做封面横向拉伸 |

---

## 4. 独立模块拆分

为保持新动效解耦并便于后续独立迭代，各动画效果独立成文件：

1. **`feature/video/.../VideoTransitionHost.kt`**
   - 统一托管转场生命周期（`EXPANDING` / `SETTLED` / `CLOSING`）、触控拦截与提前释放、中途打断平滑折返，以及默认模式下的外卡封面展开与收起几何。
2. **`feature/video/.../VideoBottomRevealTransition.kt`**
   - 独立实现图示风格的底部快速带出动画（`computeVideoBottomRevealExpandFrame`）及小窗放大时详情页同步自底部上带几何（`computeMiniPlayerBottomRevealExpandFrame`）。
3. **`feature/video/.../VideoCupertinoTransition.kt`**
   - 独立实现 Cupertino 风格过渡，直接调用 `io.github.robinpcrd.cupertino.cupertinoTween`（`CupertinoEasing = CubicBezierEasing(0.2833f, 0.99f, 0.31833f, 0.99f)`，默认 `400 ms`），提供圆角画布展开、无来源底部 Sheet 上浮与收起缩回小窗/轻缩下滑关闭。
4. **`feature/video/.../VideoLegacyTransition.kt`（保留未启用）**
   - 完整保留调整前的旧版过渡实现，当前运行时不调用，仅作为设计基线与后续复用参考。

---

## 5. 保留的旧版动效代码档案（当前未启用）

旧版动画代码已完整归档在 `feature/video/src/main/java/com/smdaf/app/feature/video/VideoLegacyTransition.kt`，并通过 `VideoTransitionGeometryTest` 保持编译与几何断言覆盖，防止腐化。

| 保留符号 | 原行为说明 | 备注 |
| --- | --- | --- |
| `LEGACY_VIDEO_EXPAND_DURATION_MS` (`400`) / `LEGACY_VIDEO_CLOSE_DURATION_MS` (`420`) | 旧版较长时长的开合节拍 | 已被默认非线性短时长替代 |
| `LegacyVideoExpandEasing` (`0.24, 0.28, 0.34, 0.96`) / `LegacyVideoCloseEasing` (`0.26, 0.30, 0.36, 0.96`) | 接近匀速、仅收尾轻微缓冲的旧曲线 | 已被 Apple 风格快出快落非线性曲线替代 |
| `computeLegacyVideoExpandFrame(...)` | 旧版展开几何：1）外卡展开初始详情可见 `28%` 且按线性 `0.72` 建幕；2）小窗放大时详情区挂在上滑封面底部（`detailTopPx = videoBottom`）向下裁切展开；3）无来源矩形时视频画布自 `statusBarPx + playerHeightPx * 0.22f` 处淡入上移并向下展开 | 当前默认模式已改为小窗详情底部上带 + 其他入口整页底部快速带出 |
| `computeLegacyVideoCloseFrame(...)` | 旧版右下角小窗停靠 / 继续向右下微缩渐隐几何 | 几何复用 `computeVideoCloseFrame`，搭配旧版 `LegacyVideoCloseEasing` 与 `420ms` 即可完整还原旧版收起过程 |
