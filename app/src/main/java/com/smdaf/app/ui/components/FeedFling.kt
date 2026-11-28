package com.smdaf.app.ui.components

import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.runtime.Composable
import io.iamjosephmj.flinger.configs.FlingConfiguration
import io.iamjosephmj.flinger.flings.flingBehavior

/**
 * 信息流竖向滑动惯性配置：
 * 基于 `flinger:2.1.1` 显式对齐 YouTube Android（`RecyclerView` + `OverScroller`）的标准物理模板：
 * - `scrollViewFriction = 0.015f`（Android `ViewConfiguration.getScrollFriction()`）；
 * - `decelerationFriction = 0.84f`（Android `OverScroller` 物理阻尼系数，修复 `flinger` 默认 `0.09f` 导致的 5–7s 超长拖尾）；
 * - `splineInflection = 0.35f`、`splineStartTension = 0.5f`、`splineEndTension = 1.0f`（标准样条收尾曲线，避免尾段长时蠕行）。
 */
internal val YouTubeFeedFlingConfig: FlingConfiguration = FlingConfiguration.Builder()
    .scrollViewFriction(0.015f)
    .decelerationFriction(0.84f)
    .splineInflection(0.35f)
    .splineStartTension(0.5f)
    .splineEndTension(1.0f)
    .build()

/**
 * 复用 `flinger` 提供的对齐 YouTube 惯性渐停的 `FlingBehavior`。
 * 独立收口在此处，与列表容器、卡片视图解耦，便于后续统一演进或单点校准。
 */
@Composable
fun rememberYouTubeFeedFlingBehavior(): FlingBehavior =
    flingBehavior(scrollConfiguration = YouTubeFeedFlingConfig)
