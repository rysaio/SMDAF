package com.smdaf.app.feature.video

import androidx.compose.animation.core.TweenSpec
import androidx.compose.ui.util.lerp
import com.smdaf.app.navigation.VideoLaunchRect
import io.github.robinpcrd.cupertino.cupertinoTween

/**
 * 独立实现：Cupertino 风格视频详情页展开与缩小过渡动画（「设置 → 外观 → 过渡动画 → Cupertino」）。
 * 直接复用 `io.github.robinpcrd:cupertino-core` 标准 [cupertinoTween]。
 */
internal const val CUPERTINO_VIDEO_DURATION_MS = 400
internal const val CUPERTINO_VIDEO_REVEAL_DELAY_MS = 320

internal fun cupertinoVideoExpandSpec(): TweenSpec<Float> = cupertinoTween()
internal fun cupertinoVideoCloseSpec(): TweenSpec<Float> = cupertinoTween()

internal fun computeCupertinoVideoExpandFrame(
    progress: Float,
    launchRect: VideoLaunchRect,
    isFromMiniPlayer: Boolean,
    screenWidthPx: Float,
    screenHeightPx: Float,
    statusBarPx: Float,
    playerHeightPx: Float,
): VideoOverlayFrame {
    val p = progress.coerceIn(0f, 1f)
    val settledTop = statusBarPx + playerHeightPx
    val detailH = (screenHeightPx - settledTop).coerceAtLeast(0f)
    val topA = (p / 0.35f).coerceIn(0f, 1f)
    if (!launchRect.isValid) {
        val dy = lerp(screenHeightPx * 0.42f, 0f, p)
        val a = (p / 0.28f).coerceIn(0f, 1f)
        return VideoOverlayFrame(
            videoLeftPx = 0f, videoTopPx = statusBarPx + dy, videoWidthPx = screenWidthPx, videoHeightPx = playerHeightPx,
            detailTopPx = settledTop + dy, detailVisibleHeightPx = detailH, topBackdropBottomPx = statusBarPx,
            videoCornerRadiusDp = lerp(16f, 0f, p), videoAlpha = a, detailAlpha = a, topBackdropAlpha = topA,
            veilAlpha = (p * 0.45f).coerceIn(0f, 0.45f),
        )
    }
    val r = lerpRect(launchRect, VideoLaunchRect(0f, statusBarPx, screenWidthPx, playerHeightPx), p)
    return frameFromRect(
        r = r,
        detailTopPx = lerp(settledTop + detailH * 0.30f, settledTop, p),
        detailVisibleHeightPx = detailH,
        statusBarPx = statusBarPx,
        corner = lerp(if (isFromMiniPlayer) 12f else 14f, 0f, p),
        detailAlpha = (p / 0.32f).coerceIn(0f, 1f),
        topBackdropAlpha = topA,
        veil = p * 0.50f,
    )
}

internal fun computeCupertinoVideoCloseFrame(
    progress: Float,
    screenWidthPx: Float,
    screenHeightPx: Float,
    statusBarPx: Float,
    playerHeightPx: Float,
    targetMiniRect: VideoLaunchRect,
    keepMiniPlayer: Boolean,
    startRect: VideoLaunchRect? = null,
    startCornerRadiusDp: Float = 0f,
): VideoOverlayFrame {
    val p = progress.coerceIn(0f, 1f)
    val settledTop = statusBarPx + playerHeightPx
    val src = startRect?.takeIf { it.isValid } ?: VideoLaunchRect(0f, statusBarPx, screenWidthPx, playerHeightPx)
    val end = if (keepMiniPlayer) {
        targetMiniRect
    } else {
        VideoLaunchRect(screenWidthPx * 0.07f, statusBarPx + screenHeightPx * 0.32f, screenWidthPx * 0.86f, playerHeightPx * 0.86f)
    }
    val r = lerpRect(src, end, p)
    val detailA = (1f - p / if (keepMiniPlayer) 0.32f else 0.45f).coerceIn(0f, 1f)
    val videoA = if (keepMiniPlayer) 1f else 1f - ((p - 0.45f) / 0.55f).coerceIn(0f, 1f)
    return frameFromRect(
        r = r,
        detailTopPx = if (keepMiniPlayer) settledTop else r.topPx + r.heightPx,
        detailVisibleHeightPx = (screenHeightPx - settledTop).coerceAtLeast(0f),
        statusBarPx = statusBarPx,
        corner = lerp(startCornerRadiusDp.coerceAtLeast(0f), if (keepMiniPlayer) 12f else 18f, p),
        videoAlpha = videoA,
        detailAlpha = detailA,
        topBackdropAlpha = detailA,
        veil = 0.45f * (1f - p),
    )
}
