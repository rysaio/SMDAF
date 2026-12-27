package com.smdaf.app.feature.video

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Immutable
import androidx.compose.ui.util.lerp
import com.smdaf.app.feature.video.player.ui.computePortraitTheaterVideoTopPx
import com.smdaf.app.navigation.VideoLaunchRect

internal const val VIDEO_EXPAND_DURATION_MS = 340
internal const val VIDEO_MINI_EXPAND_DURATION_MS = 350
internal const val VIDEO_EXPAND_REVEAL_DELAY_MS = VIDEO_EXPAND_DURATION_MS - 45
internal const val VIDEO_CLOSE_DURATION_MS = 360
internal const val EXPAND_TOUCH_RELEASE_PROGRESS = 0.72f
internal const val CLOSE_TOUCH_RELEASE_PROGRESS = 0.54f
internal const val PORTRAIT_COLLAPSE_SETTLE_DURATION_MS = 280
internal const val PORTRAIT_COLLAPSE_ENTER_THRESHOLD = 0.22f
internal const val PORTRAIT_COLLAPSE_EXIT_THRESHOLD = 0.78f

internal val VideoExpandEasing = CubicBezierEasing(0.28f, 0.52f, 0.42f, 1.0f)
internal val VideoCloseEasing = CubicBezierEasing(0.28f, 0.50f, 0.42f, 1.0f)
internal val PortraitCollapseEasing = CubicBezierEasing(0.24f, 0.56f, 0.36f, 1.0f)

internal fun portraitCollapseAnimSpec(): TweenSpec<Float> =
    tween(PORTRAIT_COLLAPSE_SETTLE_DURATION_MS, easing = PortraitCollapseEasing)

internal enum class VideoOverlayPhase { EXPANDING, SETTLED, CLOSING }
internal enum class VideoOverlayTouchMode { BLOCK_ALL, INTERACTIVE, PASS_THROUGH_UNDERLYING }

@Immutable
internal data class VideoOverlayFrame(
    val videoLeftPx: Float,
    val videoTopPx: Float,
    val videoWidthPx: Float,
    val videoHeightPx: Float,
    val detailTopPx: Float,
    val detailVisibleHeightPx: Float,
    val topBackdropBottomPx: Float,
    val videoCornerRadiusDp: Float = 0f,
    val videoAlpha: Float = 1f,
    val detailAlpha: Float = 1f,
    val topBackdropTopPx: Float = 0f,
    val topBackdropAlpha: Float = 1f,
    val veilAlpha: Float = 0f,
)

internal fun resolveVideoRevealReady(phase: VideoOverlayPhase, expandRevealReached: Boolean, isFromMiniPlayer: Boolean): Boolean =
    phase != VideoOverlayPhase.EXPANDING || expandRevealReached || isFromMiniPlayer

internal fun resolveVideoOverlayTouchMode(phase: VideoOverlayPhase, progress: Float): VideoOverlayTouchMode = when (phase) {
    VideoOverlayPhase.EXPANDING -> if (progress < EXPAND_TOUCH_RELEASE_PROGRESS) VideoOverlayTouchMode.BLOCK_ALL else VideoOverlayTouchMode.INTERACTIVE
    VideoOverlayPhase.SETTLED -> VideoOverlayTouchMode.INTERACTIVE
    VideoOverlayPhase.CLOSING -> if (progress < CLOSE_TOUCH_RELEASE_PROGRESS) VideoOverlayTouchMode.BLOCK_ALL else VideoOverlayTouchMode.PASS_THROUGH_UNDERLYING
}

internal fun computePortraitCollapseDetailAlpha(progress: Float): Float {
    val p = progress.coerceIn(0f, 1f)
    if (p >= 0.995f) return 0f
    val edge = if (p > 0.94f) 1f - ((p - 0.94f) / 0.06f).coerceIn(0f, 1f) else 1f
    return (lerp(1f, 0.16f, (p / 0.94f).coerceIn(0f, 1f)) * edge).coerceIn(0f, 1f)
}

internal fun shouldSettlePortraitCollapsed(progress: Float, velocityPxPerSec: Float, flingThresholdPxPerSec: Float, fromCollapsed: Boolean): Boolean = when {
    velocityPxPerSec >= flingThresholdPxPerSec -> true
    velocityPxPerSec <= -flingThresholdPxPerSec -> false
    else -> progress >= if (fromCollapsed) PORTRAIT_COLLAPSE_EXIT_THRESHOLD else PORTRAIT_COLLAPSE_ENTER_THRESHOLD
}

internal fun isPortraitCollapseTransitioning(progress: Float, isPortraitFullscreen: Boolean, isDragging: Boolean): Boolean =
    isDragging || progress.coerceIn(0f, 1f).let { if (isPortraitFullscreen) it < 0.999f else it > 0.001f }

internal fun computePortraitCollapseFrame(
    progress: Float, screenWidthPx: Float, screenHeightPx: Float, statusBarPx: Float, playerHeightPx: Float, isPortraitVideo: Boolean,
): VideoOverlayFrame {
    val p = progress.coerceIn(0f, 1f)
    val settledTop = statusBarPx + playerHeightPx
    val detailTop = lerp(settledTop, screenHeightPx, p)
    val videoTop = if (isPortraitVideo) lerp(statusBarPx, 0f, p) else lerp(statusBarPx, computePortraitTheaterVideoTopPx(screenHeightPx, statusBarPx, playerHeightPx), p)
    return VideoOverlayFrame(
        0f, videoTop, screenWidthPx, if (isPortraitVideo) (detailTop - videoTop).coerceAtLeast(1f) else playerHeightPx,
        detailTop, (screenHeightPx - settledTop).coerceAtLeast(0f), statusBarPx, detailAlpha = computePortraitCollapseDetailAlpha(p),
    )
}

internal fun computeVideoExpandFrame(
    progress: Float, launchRect: VideoLaunchRect, isFromMiniPlayer: Boolean,
    screenWidthPx: Float, screenHeightPx: Float, statusBarPx: Float, playerHeightPx: Float, preferBottomReveal: Boolean = false,
): VideoOverlayFrame {
    if (isFromMiniPlayer) {
        return computeMiniPlayerBottomRevealExpandFrame(progress, launchRect, screenWidthPx, screenHeightPx, statusBarPx, playerHeightPx)
    }
    if (preferBottomReveal || !launchRect.isValid) {
        return computeVideoBottomRevealExpandFrame(progress, screenWidthPx, screenHeightPx, statusBarPx, playerHeightPx)
    }
    val p = progress.coerceIn(0f, 1f)
    val r = lerpRect(launchRect, VideoLaunchRect(0f, statusBarPx, screenWidthPx, playerHeightPx), p)
    val bottom = r.topPx + r.heightPx
    val detailH = (screenHeightPx - statusBarPx - playerHeightPx).coerceAtLeast(0f)
    val initVis = (playerHeightPx * 0.32f).coerceAtMost((screenHeightPx - bottom).coerceAtLeast(0f))
    return frameFromRect(r, bottom, lerp(initVis, detailH, p).coerceAtLeast(0f), statusBarPx, detailAlpha = (p / 0.22f).coerceIn(0f, 1f), veil = p * 0.72f)
}

internal fun computeVideoCloseFrame(
    progress: Float, screenWidthPx: Float, screenHeightPx: Float, statusBarPx: Float, playerHeightPx: Float,
    targetMiniRect: VideoLaunchRect, keepMiniPlayer: Boolean, startRect: VideoLaunchRect? = null, startCornerRadiusDp: Float = 0f,
): VideoOverlayFrame {
    val p = progress.coerceIn(0f, 1f)
    val src = startRect?.takeIf { it.isValid } ?: VideoLaunchRect(0f, statusBarPx, screenWidthPx, playerHeightPx)
    val end = if (keepMiniPlayer) {
        targetMiniRect
    } else {
        val w = (screenWidthPx * 0.20f).coerceAtLeast(64f)
        val h = w * 9f / 16f
        VideoLaunchRect((targetMiniRect.leftPx + targetMiniRect.widthPx - w).coerceAtLeast(0f), (targetMiniRect.topPx + targetMiniRect.heightPx - h).coerceAtLeast(statusBarPx), w, h)
    }
    val detailA = (1f - p / 0.36f).coerceIn(0f, 1f)
    val veil = if (p <= 0.22f) lerp(0.60f, 0.52f, p / 0.22f) else lerp(0.52f, 0f, ((p - 0.22f) / 0.64f).coerceIn(0f, 1f))
    return frameFromRect(
        r = lerpRect(src, end, p),
        detailTopPx = statusBarPx + playerHeightPx,
        detailVisibleHeightPx = (screenHeightPx - statusBarPx - playerHeightPx).coerceAtLeast(0f),
        statusBarPx = statusBarPx,
        corner = lerp(startCornerRadiusDp.coerceAtLeast(0f), if (keepMiniPlayer) 12f else 18f, p),
        videoAlpha = if (keepMiniPlayer) 1f else 1f - ((p - 0.58f) / 0.42f).coerceIn(0f, 1f),
        detailAlpha = detailA,
        topBackdropAlpha = detailA,
        veil = veil,
    )
}

internal fun frameFromRect(
    r: VideoLaunchRect, detailTopPx: Float, detailVisibleHeightPx: Float, statusBarPx: Float,
    corner: Float = 0f, videoAlpha: Float = 1f, detailAlpha: Float = 1f, topBackdropAlpha: Float = 1f, veil: Float = 0f,
) = VideoOverlayFrame(r.leftPx, r.topPx, r.widthPx, r.heightPx, detailTopPx, detailVisibleHeightPx, statusBarPx, corner, videoAlpha, detailAlpha, 0f, topBackdropAlpha, veil.coerceIn(0f, 1f))

internal fun lerpRect(from: VideoLaunchRect, to: VideoLaunchRect, p: Float) =
    VideoLaunchRect(lerp(from.leftPx, to.leftPx, p), lerp(from.topPx, to.topPx, p), lerp(from.widthPx, to.widthPx, p), lerp(from.heightPx, to.heightPx, p))
