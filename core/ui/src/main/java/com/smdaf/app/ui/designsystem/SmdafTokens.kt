package com.smdaf.app.ui.designsystem

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** SMDAF 间距设计令牌。 */
@Immutable
data class SmdafSpacing(
    val pageHorizontal: Dp = 12.dp,
    val cardInnerHorizontal: Dp = 10.dp,
    val cardOverlap: Dp = 20.dp,
    val gridGap: Dp = 10.dp,
)

/** SMDAF 圆角设计令牌。 */
@Immutable
data class SmdafRadius(
    val card: Dp = 18.dp,
    val media: Dp = 12.dp,
    val pill: Dp = 999.dp,
    val badge: Dp = 5.dp,
)

/** 扁平书签叠卡顶部柔和阴影令牌：替代硬边框与高海拔投影。 */
@Immutable
data class SmdafFlatShadowTokens(
    val shadowHeight: Dp = 12.dp,
    val lightShadowAlpha: Float = 0.055f,
    val darkShadowAlpha: Float = 0.22f,
    val lightHighlightAlpha: Float = 0.72f,
    val darkHighlightAlpha: Float = 0.08f,
)

/** 应用级统一动效令牌：由顶层 SmdafTheme 向下提供给官方 Compose Animation API。 */
@Immutable
data class SmdafMotionTokens(
    val navStiffness: Float = 420f,
    val spatialStiffness: Float = 420f,
    val quickSpatialStiffness: Float = 460f,
    val sheetExitStiffness: Float = 560f,
    val quickFadeMillis: Int = 160,
    val standardFadeInMillis: Int = 240,
    val standardFadeOutMillis: Int = 180,
) {
    fun <T> navSpring(visibilityThreshold: T? = null): SpringSpec<T> = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = navStiffness,
        visibilityThreshold = visibilityThreshold,
    )

    fun <T> spatialSpring(visibilityThreshold: T? = null): SpringSpec<T> = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = spatialStiffness,
        visibilityThreshold = visibilityThreshold,
    )

    fun <T> quickSpatialSpring(visibilityThreshold: T? = null): SpringSpec<T> = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = quickSpatialStiffness,
        visibilityThreshold = visibilityThreshold,
    )

    /** 弹层与下拉面板统一弹出物理弹簧：临界阻尼（dampingRatio = 1.0），无过冲回弹且可随时被打断衔接。 */
    fun sheetEnterSpring(): SpringSpec<Float> = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = spatialStiffness,
        visibilityThreshold = 0.001f,
    )

    /** 弹层与下拉面板统一收回物理弹簧：高刚度临界阻尼，可自然承接拖动手势初速度且无回弹。 */
    fun sheetExitSpring(): SpringSpec<Float> = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = sheetExitStiffness,
        visibilityThreshold = 0.002f,
    )
}

/** 应用级统一前端设计令牌集合。 */
@Immutable
data class SmdafDesignTokens(
    val spacing: SmdafSpacing = SmdafSpacing(),
    val radius: SmdafRadius = SmdafRadius(),
    val flatShadow: SmdafFlatShadowTokens = SmdafFlatShadowTokens(),
    val motion: SmdafMotionTokens = SmdafMotionTokens(),
)

val LocalSmdafDesignTokens = staticCompositionLocalOf { SmdafDesignTokens() }
