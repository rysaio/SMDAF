package com.smdaf.app.ui.designsystem

import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Rect
import kotlin.math.abs

/** 叠卡滚动连续变换结果：不改外部 alpha，消除半透明透底闪烁。 */
@Immutable
data class WalletCardTransform(
    val scale: Float,
    val translationY: Float,
    val dimAlpha: Float,
)

/** Apple Wallet 横向轮播单卡变换结果：兼具景深、遮挡度与视差。 */
@Immutable
data class WalletCarouselCardTransform(
    val scale: Float,
    val alpha: Float,
    val translationX: Float,
    val translationY: Float,
    val rotationZ: Float,
    val rotationY: Float,
    val elevationDp: Float,
    val zIndex: Float,
    val innerParallaxX: Float,
)

/** 推入/退出双页视差几何变换结果。 */
@Immutable
data class PushPopParallaxTransform(
    val topOffsetX: Float,
    val underOffsetX: Float,
    val underScrimAlpha: Float,
    val topEdgeShadowAlpha: Float,
)

/** SMDAF 统一物理动效曲线与过渡时长规范。 */
object SmdafMotion {
    const val StandardFadeInMillis = 260
    const val StandardFadeOutMillis = 200
    const val QuickFadeMillis = 160
    const val NAV_PARALLAX_RATIO = 0.28f
    const val NAV_SCRIM_MAX_ALPHA = 0.14f

    fun <T> navPushPopSpring(visibilityThreshold: T? = null): SpringSpec<T> = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = 380f,
        visibilityThreshold = visibilityThreshold,
    )

    fun <T> tabPagerSpring(visibilityThreshold: T? = null): SpringSpec<T> = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = 620f,
        visibilityThreshold = visibilityThreshold,
    )

    fun <T> tabFlingSpring(visibilityThreshold: T? = null): SpringSpec<T> = spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = 700f,
        visibilityThreshold = visibilityThreshold,
    )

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

    fun <T> walletSnapSpring(visibilityThreshold: T? = null): SpringSpec<T> = spring(
        dampingRatio = 0.78f,
        stiffness = 310f,
        visibilityThreshold = visibilityThreshold,
    )

    fun <T> walletExpandSpring(visibilityThreshold: T? = null): SpringSpec<T> = spring(
        dampingRatio = 0.84f,
        stiffness = 340f,
        visibilityThreshold = visibilityThreshold,
    )

    fun <T> walletDismissReboundSpring(visibilityThreshold: T? = null): SpringSpec<T> = spring(
        dampingRatio = 0.72f,
        stiffness = 360f,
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

    @OptIn(ExperimentalSharedTransitionApi::class)
    val WalletBoundsTransform = BoundsTransform { _, _ ->
        spring(
            dampingRatio = 0.84f,
            stiffness = 340f,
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
 * 计算 Apple Wallet 横向轮播中单卡的连续空间变换。
 * signedPageOffset = 0 表示当前居中卡片，正负值分别表示右侧和左侧卡片偏移。
 */
fun computeWalletCarouselTransform(
    signedPageOffset: Float,
    densityPx: Float,
): WalletCarouselCardTransform {
    val safeDensity = densityPx.coerceAtLeast(0.5f)
    val absOffset = abs(signedPageOffset).coerceIn(0f, 2f)
    val tNear = SmdafMotion.smoothStep(absOffset.coerceIn(0f, 1f))
    val tFar = SmdafMotion.smoothStep((absOffset - 1f).coerceIn(0f, 1f))
    val clampedSigned16 = signedPageOffset.coerceIn(-1.6f, 1.6f)
    val clampedSigned15 = signedPageOffset.coerceIn(-1.5f, 1.5f)

    return WalletCarouselCardTransform(
        scale = 1f - 0.13f * tNear - 0.08f * tFar,
        alpha = 1f - 0.28f * tNear - 0.27f * tFar,
        translationX = -clampedSigned16 * 30f * safeDensity,
        translationY = (-8f + 32f * tNear + 12f * tFar) * safeDensity,
        rotationZ = clampedSigned15 * 3.6f,
        rotationY = -clampedSigned15 * 6.5f,
        elevationDp = 22f - 16f * tNear - 4f * tFar,
        zIndex = 10f - absOffset * 3f,
        innerParallaxX = clampedSigned15 * 20f * safeDensity,
    )
}

/**
 * 计算竖直 Apple Wallet 叠卡的纵向遮挡重叠量（适配 212dp 横版卡片）：
 * 靠上的常看/最新 UP 主露出更大面积，越靠下遮挡越多、逐步收拢为顶部卡头。
 */
fun computeWalletStackOverlapDp(index: Int): Float = when {
    index <= 0 -> 14f
    index == 1 -> 58f
    index == 2 -> 106f
    else -> 148f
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

/**
 * 计算页面推入/退出过渡的双层视差几何变换。
 *
 * - 退出（isPop = true）：右侧原页面从 0 -> +W，左侧外面页从 -0.28W -> 0；
 *   两页同向向右移动，且外面页速率恒为原页面的 0.28 倍（显著更慢）并同步落位。
 * - 推入（isPop = false）：右侧新页面从 +W -> 0，左侧外面页从 0 -> -0.28W。
 */
fun computePushPopParallaxTransform(
    progress: Float,
    isPop: Boolean,
    widthPx: Float,
): PushPopParallaxTransform {
    val p = progress.coerceIn(0f, 1f)
    val safeWidth = widthPx.coerceAtLeast(0f)
    val edgeShadowAlpha = SmdafMotion.smoothStep((p / 0.08f).coerceIn(0f, 1f)) *
        SmdafMotion.smoothStep(((1f - p) / 0.12f).coerceIn(0f, 1f))

    return if (isPop) {
        PushPopParallaxTransform(
            topOffsetX = safeWidth * p,
            underOffsetX = -safeWidth * SmdafMotion.NAV_PARALLAX_RATIO * (1f - p),
            underScrimAlpha = SmdafMotion.NAV_SCRIM_MAX_ALPHA * (1f - p),
            topEdgeShadowAlpha = edgeShadowAlpha,
        )
    } else {
        PushPopParallaxTransform(
            topOffsetX = safeWidth * (1f - p),
            underOffsetX = -safeWidth * SmdafMotion.NAV_PARALLAX_RATIO * p,
            underScrimAlpha = SmdafMotion.NAV_SCRIM_MAX_ALPHA * p,
            topEdgeShadowAlpha = edgeShadowAlpha,
        )
    }
}
