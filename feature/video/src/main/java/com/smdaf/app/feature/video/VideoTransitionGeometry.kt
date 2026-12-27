package com.smdaf.app.feature.video

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Immutable
import androidx.compose.ui.util.lerp
import com.smdaf.app.feature.video.player.ui.computePortraitTheaterVideoTopPx
import com.smdaf.app.navigation.VideoLaunchRect
import io.github.robinpcrd.cupertino.cupertinoTween

internal const val VIDEO_EXPAND_DURATION_MS = 340
internal const val VIDEO_MINI_EXPAND_DURATION_MS = 350
internal const val VIDEO_EXPAND_REVEAL_DELAY_MS = VIDEO_EXPAND_DURATION_MS - 45
internal const val VIDEO_CLOSE_DURATION_MS = 360
internal const val VIDEO_BOTTOM_REVEAL_DURATION_MS = 260
internal const val VIDEO_BOTTOM_REVEAL_DELAY_MS = VIDEO_BOTTOM_REVEAL_DURATION_MS - 35
internal const val VIDEO_BOTTOM_REVEAL_TRAVEL_FRACTION = 0.20f
internal const val CUPERTINO_VIDEO_DURATION_MS = 400
internal const val CUPERTINO_VIDEO_REVEAL_DELAY_MS = 320
internal const val EXPAND_TOUCH_RELEASE_PROGRESS = 0.72f
internal const val CLOSE_TOUCH_RELEASE_PROGRESS = 0.54f
internal const val PORTRAIT_COLLAPSE_SETTLE_DURATION_MS = 280
internal const val PORTRAIT_COLLAPSE_ENTER_THRESHOLD = 0.22f
internal const val PORTRAIT_COLLAPSE_EXIT_THRESHOLD = 0.78f

internal val VideoExpandEasing = CubicBezierEasing(0.28f, 0.52f, 0.42f, 1.0f)
internal val VideoCloseEasing = CubicBezierEasing(0.28f, 0.50f, 0.42f, 1.0f)
internal val VideoBottomRevealEasing = CubicBezierEasing(0.24f, 0.62f, 0.38f, 1.0f)
internal val PortraitCollapseEasing = CubicBezierEasing(0.24f, 0.56f, 0.36f, 1.0f)

internal fun videoBottomRevealExpandSpec(): TweenSpec<Float> = tween(VIDEO_BOTTOM_REVEAL_DURATION_MS, easing = VideoBottomRevealEasing)
internal fun cupertinoVideoExpandSpec(): TweenSpec<Float> = cupertinoTween()
internal fun cupertinoVideoCloseSpec(): TweenSpec<Float> = cupertinoTween()
internal fun portraitCollapseAnimSpec(): TweenSpec<Float> = tween(PORTRAIT_COLLAPSE_SETTLE_DURATION_MS, easing = PortraitCollapseEasing)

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
    val p = progress.coerceIn(0f, 1f)
    val settledTop = statusBarPx + playerHeightPx
    val detailH = (screenHeightPx - settledTop).coerceAtLeast(0f)
    val dst = VideoLaunchRect(0f, statusBarPx, screenWidthPx, playerHeightPx)
    if (isFromMiniPlayer) {
        val src = launchRect.takeIf { it.isValid } ?: VideoLaunchRect(0f, screenHeightPx - playerHeightPx, screenWidthPx, playerHeightPx)
        return frameFromRect(lerpRect(src, dst, p), lerp(screenHeightPx, settledTop, p), detailH, statusBarPx, corner = lerp(12f, 0f, p), detailAlpha = (p / 0.26f).coerceIn(0f, 1f), veil = p * 0.72f)
    }
    if (preferBottomReveal || !launchRect.isValid) {
        val dy = lerp(screenHeightPx * VIDEO_BOTTOM_REVEAL_TRAVEL_FRACTION, 0f, p)
        val a = lerp(0.15f, 1f, (p / 0.30f).coerceIn(0f, 1f))
        return VideoOverlayFrame(0f, statusBarPx + dy, screenWidthPx, playerHeightPx, settledTop + dy, detailH, statusBarPx, videoAlpha = a, detailAlpha = a, topBackdropAlpha = (p / 0.42f).coerceIn(0f, 1f), veilAlpha = (p * 0.72f).coerceIn(0f, 0.72f))
    }
    val r = lerpRect(launchRect, dst, p)
    val bottom = r.topPx + r.heightPx
    val initVis = (playerHeightPx * 0.32f).coerceAtMost((screenHeightPx - bottom).coerceAtLeast(0f))
    return frameFromRect(r, bottom, lerp(initVis, detailH, p).coerceAtLeast(0f), statusBarPx, detailAlpha = (p / 0.22f).coerceIn(0f, 1f), veil = p * 0.72f)
}

internal fun computeVideoCloseFrame(
    progress: Float, screenWidthPx: Float, screenHeightPx: Float, statusBarPx: Float, playerHeightPx: Float,
    targetMiniRect: VideoLaunchRect, keepMiniPlayer: Boolean, startRect: VideoLaunchRect? = null, startCornerRadiusDp: Float = 0f,
): VideoOverlayFrame = computeCloseFrame(progress, screenWidthPx, screenHeightPx, statusBarPx, playerHeightPx, targetMiniRect, keepMiniPlayer, startRect, startCornerRadiusDp, cupertino = false)

internal fun computeCupertinoVideoExpandFrame(
    progress: Float, launchRect: VideoLaunchRect, isFromMiniPlayer: Boolean,
    screenWidthPx: Float, screenHeightPx: Float, statusBarPx: Float, playerHeightPx: Float,
): VideoOverlayFrame {
    val p = progress.coerceIn(0f, 1f)
    val settledTop = statusBarPx + playerHeightPx
    val detailH = (screenHeightPx - settledTop).coerceAtLeast(0f)
    val topA = (p / 0.35f).coerceIn(0f, 1f)
    if (!launchRect.isValid) {
        val dy = lerp(screenHeightPx * 0.42f, 0f, p)
        val a = (p / 0.28f).coerceIn(0f, 1f)
        return VideoOverlayFrame(0f, statusBarPx + dy, screenWidthPx, playerHeightPx, settledTop + dy, detailH, statusBarPx, lerp(16f, 0f, p), a, a, 0f, topA, (p * 0.45f).coerceIn(0f, 0.45f))
    }
    val r = lerpRect(launchRect, VideoLaunchRect(0f, statusBarPx, screenWidthPx, playerHeightPx), p)
    return frameFromRect(r, lerp(settledTop + detailH * 0.30f, settledTop, p), detailH, statusBarPx, lerp(if (isFromMiniPlayer) 12f else 14f, 0f, p), detailAlpha = (p / 0.32f).coerceIn(0f, 1f), topBackdropAlpha = topA, veil = p * 0.50f)
}

internal fun computeCupertinoVideoCloseFrame(
    progress: Float, screenWidthPx: Float, screenHeightPx: Float, statusBarPx: Float, playerHeightPx: Float,
    targetMiniRect: VideoLaunchRect, keepMiniPlayer: Boolean, startRect: VideoLaunchRect? = null, startCornerRadiusDp: Float = 0f,
): VideoOverlayFrame = computeCloseFrame(progress, screenWidthPx, screenHeightPx, statusBarPx, playerHeightPx, targetMiniRect, keepMiniPlayer, startRect, startCornerRadiusDp, cupertino = true)

private fun computeCloseFrame(
    progress: Float, screenW: Float, screenH: Float, statusBarPx: Float, playerH: Float,
    mini: VideoLaunchRect, keepMini: Boolean, startRect: VideoLaunchRect?, startCorner: Float, cupertino: Boolean,
): VideoOverlayFrame {
    val p = progress.coerceIn(0f, 1f)
    val settledTop = statusBarPx + playerH
    val src = startRect?.takeIf { it.isValid } ?: VideoLaunchRect(0f, statusBarPx, screenW, playerH)
    val end = when {
        keepMini -> mini
        cupertino -> VideoLaunchRect(screenW * 0.07f, statusBarPx + screenH * 0.32f, screenW * 0.86f, playerH * 0.86f)
        else -> {
            val w = (screenW * 0.20f).coerceAtLeast(64f)
            val h = w * 9f / 16f
            VideoLaunchRect((mini.leftPx + mini.widthPx - w).coerceAtLeast(0f), (mini.topPx + mini.heightPx - h).coerceAtLeast(statusBarPx), w, h)
        }
    }
    val r = lerpRect(src, end, p)
    val detailA = (1f - p / if (cupertino) (if (keepMini) 0.32f else 0.45f) else 0.36f).coerceIn(0f, 1f)
    val videoA = if (keepMini) 1f else {
        val fadeStart = if (cupertino) 0.45f else 0.58f
        1f - ((p - fadeStart) / (1f - fadeStart)).coerceIn(0f, 1f)
    }
    val veil = if (cupertino) 0.45f * (1f - p) else if (p <= 0.22f) lerp(0.60f, 0.52f, p / 0.22f) else lerp(0.52f, 0f, ((p - 0.22f) / 0.64f).coerceIn(0f, 1f))
    return frameFromRect(
        r, if (cupertino && !keepMini) r.topPx + r.heightPx else settledTop, (screenH - settledTop).coerceAtLeast(0f), statusBarPx,
        corner = lerp(startCorner.coerceAtLeast(0f), if (keepMini) 12f else 18f, p), videoAlpha = videoA, detailAlpha = detailA, topBackdropAlpha = detailA, veil = veil,
    )
}

private fun frameFromRect(
    r: VideoLaunchRect, detailTopPx: Float, detailVisibleHeightPx: Float, statusBarPx: Float,
    corner: Float = 0f, videoAlpha: Float = 1f, detailAlpha: Float = 1f, topBackdropAlpha: Float = 1f, veil: Float = 0f,
) = VideoOverlayFrame(r.leftPx, r.topPx, r.widthPx, r.heightPx, detailTopPx, detailVisibleHeightPx, statusBarPx, corner, videoAlpha, detailAlpha, 0f, topBackdropAlpha, veil.coerceIn(0f, 1f))

private fun lerpRect(from: VideoLaunchRect, to: VideoLaunchRect, p: Float) =
    VideoLaunchRect(lerp(from.leftPx, to.leftPx, p), lerp(from.topPx, to.topPx, p), lerp(from.widthPx, to.widthPx, p), lerp(from.heightPx, to.heightPx, p))
