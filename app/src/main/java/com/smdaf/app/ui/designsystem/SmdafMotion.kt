package com.smdaf.app.ui.designsystem

import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Rect

/** 叠卡滚动连续变换结果：不改外部 alpha，消除半透明透底闪烁。 */
@Immutable
data class WalletCardTransform(
    val scale: Float,
    val translationY: Float,
    val dimAlpha: Float,
)

/** SMDAF 统一物理动效曲线与过渡时长规范。 */
object SmdafMotion {
    const val StandardFadeInMillis = 260
    const val StandardFadeOutMillis = 200
    const val QuickFadeMillis = 160

    fun <T> spatialSpring(visibilityThreshold: T? = null): SpringSpec<T> = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = 320f,
        visibilityThreshold = visibilityThreshold,
    )

    fun <T> quickSpatialSpring(visibilityThreshold: T? = null): SpringSpec<T> = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = 400f,
        visibilityThreshold = visibilityThreshold,
    )

    @OptIn(ExperimentalSharedTransitionApi::class)
    val SharedBoundsTransform = BoundsTransform { _, _ ->
        spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = 320f,
            visibilityThreshold = Rect.VisibilityThreshold,
        )
    }

    /** 三次 Hermite 平滑阶跃函数：保证位置、速度端点的 C1 连续性。 */
    fun smoothStep(t: Float): Float {
        val x = t.coerceIn(0f, 1f)
        return x * x * (3f - 2f * x)
    }
}

/**
 * 计算书签式叠卡在当前视口位置下的连续几何变换：
 * 顶部退让卡片温和缩小并用内部遮罩微暗表达景深；底部进入卡片温和轻托，保持边界零跳变。
 */
fun computeWalletCardTransform(
    itemOffset: Int,
    itemSize: Int,
    viewportEnd: Int,
    densityPx: Float,
): WalletCardTransform {
    val safeSize = itemSize.coerceAtLeast(1).toFloat()
    val safeDensity = densityPx.coerceAtLeast(0.5f)
    val topRaw = (-itemOffset.toFloat() / safeSize).coerceIn(0f, 1f)
    val topT = SmdafMotion.smoothStep(topRaw)
    val bottomRaw = (1f - (viewportEnd - itemOffset).toFloat() / (safeSize * 0.45f)).coerceIn(0f, 1f)
    val bottomT = SmdafMotion.smoothStep(bottomRaw)

    val scale = (1f - 0.038f * topT) * (1f - 0.014f * bottomT)
    val topHoldY = if (itemOffset < 0) -itemOffset * 0.16f * (1f - 0.35f * topT) else 0f
    val enterY = bottomT * 6f * safeDensity
    val translationY = topHoldY + enterY
    val dimAlpha = 0.055f * topT
    return WalletCardTransform(
        scale = scale,
        translationY = translationY,
        dimAlpha = dimAlpha,
    )
}
