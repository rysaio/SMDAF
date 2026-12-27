package com.smdaf.app.feature.video

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.tween
import androidx.compose.ui.util.lerp
import com.smdaf.app.navigation.VideoLaunchRect

/**
 * 独立实现：默认风格的底部快速带出与悬浮小窗放大底部上带过渡几何。
 */
internal const val VIDEO_BOTTOM_REVEAL_DURATION_MS = 260
internal const val VIDEO_BOTTOM_REVEAL_LEAD_MS = 35
internal const val VIDEO_BOTTOM_REVEAL_DELAY_MS = VIDEO_BOTTOM_REVEAL_DURATION_MS - VIDEO_BOTTOM_REVEAL_LEAD_MS
internal const val VIDEO_BOTTOM_REVEAL_TRAVEL_FRACTION = 0.20f

internal val VideoBottomRevealEasing = CubicBezierEasing(0.24f, 0.62f, 0.38f, 1.0f)

internal fun videoBottomRevealExpandSpec(): TweenSpec<Float> =
    tween(durationMillis = VIDEO_BOTTOM_REVEAL_DURATION_MS, easing = VideoBottomRevealEasing)

/** 整页（播放器 + 详情区）自下方快速带出，无水平拉伸、无下展裁切。 */
internal fun computeVideoBottomRevealExpandFrame(
    progress: Float,
    screenWidthPx: Float,
    screenHeightPx: Float,
    statusBarPx: Float,
    playerHeightPx: Float,
): VideoOverlayFrame {
    val p = progress.coerceIn(0f, 1f)
    val dy = lerp(screenHeightPx * VIDEO_BOTTOM_REVEAL_TRAVEL_FRACTION, 0f, p)
    val settledTop = statusBarPx + playerHeightPx
    val detailH = (screenHeightPx - settledTop).coerceAtLeast(0f)
    val alpha = lerp(0.15f, 1f, (p / 0.30f).coerceIn(0f, 1f))
    return VideoOverlayFrame(
        videoLeftPx = 0f, videoTopPx = statusBarPx + dy, videoWidthPx = screenWidthPx, videoHeightPx = playerHeightPx,
        detailTopPx = settledTop + dy, detailVisibleHeightPx = detailH, topBackdropBottomPx = statusBarPx,
        videoAlpha = alpha, detailAlpha = alpha, topBackdropAlpha = (p / 0.42f).coerceIn(0f, 1f),
        veilAlpha = (p * 0.72f).coerceIn(0f, 0.72f),
    )
}

/** 悬浮小窗放大：视频画布自小窗起势落位顶部，详情页同步自屏幕底部快速上带。 */
internal fun computeMiniPlayerBottomRevealExpandFrame(
    progress: Float,
    launchRect: VideoLaunchRect,
    screenWidthPx: Float,
    screenHeightPx: Float,
    statusBarPx: Float,
    playerHeightPx: Float,
): VideoOverlayFrame {
    val p = progress.coerceIn(0f, 1f)
    val settledTop = statusBarPx + playerHeightPx
    val src = launchRect.takeIf { it.isValid } ?: VideoLaunchRect(0f, screenHeightPx - playerHeightPx, screenWidthPx, playerHeightPx)
    val dst = VideoLaunchRect(0f, statusBarPx, screenWidthPx, playerHeightPx)
    return frameFromRect(
        r = lerpRect(src, dst, p),
        detailTopPx = lerp(screenHeightPx, settledTop, p),
        detailVisibleHeightPx = (screenHeightPx - settledTop).coerceAtLeast(0f),
        statusBarPx = statusBarPx,
        corner = lerp(12f, 0f, p),
        detailAlpha = (p / 0.26f).coerceIn(0f, 1f),
        veil = p * 0.72f,
    )
}
