package com.smdaf.app.feature.video

import androidx.compose.animation.core.TweenSpec
import androidx.compose.ui.util.lerp
import com.smdaf.app.navigation.VideoLaunchRect
import io.github.robinpcrd.cupertino.cupertinoTween

/**
 * 独立实现：Cupertino 风格视频详情页展开与缩小过渡动画。
 *
 * 直接复用 `io.github.robinpcrd:cupertino-core` 提供的标准 [cupertinoTween]
 * （默认 iOS 过渡曲线 `CupertinoEasing` 与 400ms 时长），保持简洁实现不过度魔改。
 */
internal const val CUPERTINO_VIDEO_DURATION_MS = 400
internal const val CUPERTINO_VIDEO_REVEAL_DELAY_MS = 320

internal fun cupertinoVideoExpandSpec(): TweenSpec<Float> = cupertinoTween()

internal fun cupertinoVideoCloseSpec(): TweenSpec<Float> = cupertinoTween()

/** Cupertino 展开逐帧几何：基于标准 iOS `cupertinoTween` 驱动圆角画布展开与详情轻柔上浮。 */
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
    val settledDetailTop = statusBarPx + playerHeightPx
    val fullDetailHeight = (screenHeightPx - settledDetailTop).coerceAtLeast(0f)

    if (!launchRect.isValid) {
        val offsetY = lerp(screenHeightPx * 0.42f, 0f, p)
        val alpha = (p / 0.28f).coerceIn(0f, 1f)
        return VideoOverlayFrame(
            videoLeftPx = 0f,
            videoTopPx = statusBarPx + offsetY,
            videoWidthPx = screenWidthPx,
            videoHeightPx = playerHeightPx,
            videoCornerRadiusDp = lerp(16f, 0f, p),
            videoAlpha = alpha,
            detailTopPx = settledDetailTop + offsetY,
            detailVisibleHeightPx = fullDetailHeight,
            detailAlpha = alpha,
            topBackdropTopPx = 0f,
            topBackdropBottomPx = statusBarPx,
            topBackdropAlpha = (p / 0.35f).coerceIn(0f, 1f),
            veilAlpha = (p * 0.45f).coerceIn(0f, 0.45f),
        )
    }

    val videoLeft = lerp(launchRect.leftPx, 0f, p)
    val videoTop = lerp(launchRect.topPx, statusBarPx, p)
    val videoWidth = lerp(launchRect.widthPx, screenWidthPx, p)
    val videoHeight = lerp(launchRect.heightPx, playerHeightPx, p)
    val startCorner = if (isFromMiniPlayer) 12f else 14f
    val detailTop = lerp(settledDetailTop + fullDetailHeight * 0.30f, settledDetailTop, p)

    return VideoOverlayFrame(
        videoLeftPx = videoLeft,
        videoTopPx = videoTop,
        videoWidthPx = videoWidth,
        videoHeightPx = videoHeight,
        videoCornerRadiusDp = lerp(startCorner, 0f, p),
        videoAlpha = 1f,
        detailTopPx = detailTop,
        detailVisibleHeightPx = fullDetailHeight,
        detailAlpha = (p / 0.32f).coerceIn(0f, 1f),
        topBackdropTopPx = 0f,
        topBackdropBottomPx = statusBarPx,
        topBackdropAlpha = (p / 0.35f).coerceIn(0f, 1f),
        veilAlpha = (p * 0.50f).coerceIn(0f, 0.50f),
    )
}

/** Cupertino 缩小/关闭逐帧几何：保留小窗时平滑缩至小窗；关闭时整页圆角轻缩下滑淡出。 */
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
    val settledDetailTop = statusBarPx + playerHeightPx
    val fullDetailHeight = (screenHeightPx - settledDetailTop).coerceAtLeast(0f)
    val hasCustomStart = startRect != null && startRect.isValid
    val srcLeft = if (hasCustomStart) startRect.leftPx else 0f
    val srcTop = if (hasCustomStart) startRect.topPx else statusBarPx
    val srcWidth = if (hasCustomStart) startRect.widthPx else screenWidthPx
    val srcHeight = if (hasCustomStart) startRect.heightPx else playerHeightPx

    if (keepMiniPlayer) {
        val detailAlpha = (1f - p / 0.32f).coerceIn(0f, 1f)
        return VideoOverlayFrame(
            videoLeftPx = lerp(srcLeft, targetMiniRect.leftPx, p),
            videoTopPx = lerp(srcTop, targetMiniRect.topPx, p),
            videoWidthPx = lerp(srcWidth, targetMiniRect.widthPx, p),
            videoHeightPx = lerp(srcHeight, targetMiniRect.heightPx, p),
            videoCornerRadiusDp = lerp(startCornerRadiusDp.coerceAtLeast(0f), 12f, p),
            videoAlpha = 1f,
            detailTopPx = settledDetailTop,
            detailVisibleHeightPx = fullDetailHeight,
            detailAlpha = detailAlpha,
            topBackdropTopPx = 0f,
            topBackdropBottomPx = statusBarPx,
            topBackdropAlpha = detailAlpha,
            veilAlpha = (0.45f * (1f - p)).coerceIn(0f, 0.45f),
        )
    }

    val endScale = 0.86f
    val endWidth = screenWidthPx * endScale
    val endHeight = playerHeightPx * endScale
    val endLeft = (screenWidthPx - endWidth) * 0.5f
    val endTop = statusBarPx + screenHeightPx * 0.32f
    val videoTop = lerp(srcTop, endTop, p)
    val videoHeight = lerp(srcHeight, endHeight, p)
    val sheetAlpha = 1f - ((p - 0.45f) / 0.55f).coerceIn(0f, 1f)
    val detailAlpha = (1f - p / 0.45f).coerceIn(0f, 1f)

    return VideoOverlayFrame(
        videoLeftPx = lerp(srcLeft, endLeft, p),
        videoTopPx = videoTop,
        videoWidthPx = lerp(srcWidth, endWidth, p),
        videoHeightPx = videoHeight,
        videoCornerRadiusDp = lerp(startCornerRadiusDp.coerceAtLeast(0f), 18f, p),
        videoAlpha = sheetAlpha,
        detailTopPx = videoTop + videoHeight,
        detailVisibleHeightPx = fullDetailHeight,
        detailAlpha = detailAlpha,
        topBackdropTopPx = 0f,
        topBackdropBottomPx = statusBarPx,
        topBackdropAlpha = detailAlpha,
        veilAlpha = (0.45f * (1f - p)).coerceIn(0f, 0.45f),
    )
}
