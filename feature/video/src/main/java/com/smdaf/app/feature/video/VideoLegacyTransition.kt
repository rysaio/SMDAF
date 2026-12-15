package com.smdaf.app.feature.video

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.ui.util.lerp
import com.smdaf.app.navigation.VideoLaunchRect

/**
 * 保留的旧版视频详情页开合动效过程（当前版本默认不启用，供设计回溯与后续复用）。
 *
 * 历史特征（v0.2.6 及以前）：
 * - 接近均速的缓动曲线（展开 400ms / 收起 420ms）；
 * - 悬浮小窗放大时，详情页紧贴上滑封面底部向下展开裁切；
 * - 无外部封面矩形（如历史记录等入口）时，从顶部下方 22% 处淡入上移并向下展开。
 *
 * 详见 `docs/design/video-transition-motion.md`。
 */
@Suppress("unused")
internal const val LEGACY_VIDEO_EXPAND_DURATION_MS = 400

@Suppress("unused")
internal const val LEGACY_VIDEO_EXPAND_REVEAL_LEAD_MS = 50

@Suppress("unused")
internal const val LEGACY_VIDEO_EXPAND_REVEAL_DELAY_MS =
    LEGACY_VIDEO_EXPAND_DURATION_MS - LEGACY_VIDEO_EXPAND_REVEAL_LEAD_MS

@Suppress("unused")
internal const val LEGACY_VIDEO_CLOSE_DURATION_MS = 420

@Suppress("unused")
internal val LegacyVideoExpandEasing = CubicBezierEasing(0.24f, 0.28f, 0.34f, 0.96f)

@Suppress("unused")
internal val LegacyVideoCloseEasing = CubicBezierEasing(0.26f, 0.30f, 0.36f, 0.96f)

/** 旧版展开逐帧几何：封面从起势矩形或顶部偏下处匀速倾向移动，详情区紧贴移动中封面下沿向下展开。 */
@Suppress("unused")
internal fun computeLegacyVideoExpandFrame(
    progress: Float,
    launchRect: VideoLaunchRect,
    isFromMiniPlayer: Boolean,
    screenWidthPx: Float,
    screenHeightPx: Float,
    statusBarPx: Float,
    playerHeightPx: Float,
): VideoOverlayFrame {
    val p = progress.coerceIn(0f, 1f)
    val hasSource = launchRect.isValid
    val srcLeft = if (hasSource) launchRect.leftPx else 0f
    val srcTop = if (hasSource) launchRect.topPx else (statusBarPx + playerHeightPx * 0.22f)
    val srcWidth = if (hasSource) launchRect.widthPx else screenWidthPx
    val srcHeight = if (hasSource) launchRect.heightPx else playerHeightPx

    val videoLeft = lerp(srcLeft, 0f, p)
    val videoTop = lerp(srcTop, statusBarPx, p)
    val videoWidth = lerp(srcWidth, screenWidthPx, p)
    val videoHeight = lerp(srcHeight, playerHeightPx, p)
    val videoBottom = videoTop + videoHeight

    val fullDetailHeight = (screenHeightPx - statusBarPx - playerHeightPx).coerceAtLeast(0f)
    val maxVisibleDetail = (screenHeightPx - videoBottom).coerceAtLeast(0f)
    val initialDetailVisible = if (hasSource && !isFromMiniPlayer) {
        (playerHeightPx * 0.28f).coerceAtMost(maxVisibleDetail)
    } else {
        0f
    }
    val detailVisible = lerp(initialDetailVisible, fullDetailHeight, p).coerceAtLeast(0f)
    val detailAlpha = if (hasSource && !isFromMiniPlayer) {
        (p / 0.22f).coerceIn(0f, 1f)
    } else {
        ((p - 0.15f) / 0.55f).coerceIn(0f, 1f)
    }

    return VideoOverlayFrame(
        videoLeftPx = videoLeft,
        videoTopPx = videoTop,
        videoWidthPx = videoWidth,
        videoHeightPx = videoHeight,
        videoCornerRadiusDp = if (isFromMiniPlayer) lerp(12f, 0f, p) else 0f,
        videoAlpha = if (hasSource) 1f else (p / 0.25f).coerceIn(0f, 1f),
        detailTopPx = videoBottom,
        detailVisibleHeightPx = detailVisible,
        detailAlpha = detailAlpha,
        topBackdropTopPx = 0f,
        topBackdropBottomPx = statusBarPx,
        topBackdropAlpha = 1f,
        veilAlpha = (p * 0.72f).coerceIn(0f, 0.72f),
    )
}

/** 旧版关闭逐帧几何：详情在前 36% 淡出，视频画布向右下角小窗位或继续微缩渐隐。 */
@Suppress("unused")
internal fun computeLegacyVideoCloseFrame(
    progress: Float,
    screenWidthPx: Float,
    screenHeightPx: Float,
    statusBarPx: Float,
    playerHeightPx: Float,
    targetMiniRect: VideoLaunchRect,
    keepMiniPlayer: Boolean,
    startRect: VideoLaunchRect? = null,
    startCornerRadiusDp: Float = 0f,
): VideoOverlayFrame = computeVideoCloseFrame(
    progress = progress,
    screenWidthPx = screenWidthPx,
    screenHeightPx = screenHeightPx,
    statusBarPx = statusBarPx,
    playerHeightPx = playerHeightPx,
    targetMiniRect = targetMiniRect,
    keepMiniPlayer = keepMiniPlayer,
    startRect = startRect,
    startCornerRadiusDp = startCornerRadiusDp,
)
