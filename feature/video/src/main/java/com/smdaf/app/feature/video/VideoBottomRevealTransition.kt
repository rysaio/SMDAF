package com.smdaf.app.feature.video

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.tween
import androidx.compose.ui.util.lerp
import com.smdaf.app.navigation.VideoLaunchRect

/**
 * 独立实现：底部快速带出过渡动画（对应设计参考图）。
 *
 * 适用场景：
 * 1. 默认模式下非全宽外卡入口（发现页、历史记录、收藏/点赞、搜索结果及其他无全宽封面入口）：
 *    视频画布与下方详情页作为整体自屏幕下方约 34% 位置高速上带到位，前段极快、落位干脆、弱化过程体感。
 * 2. 悬浮小窗放大（[computeMiniPlayerBottomRevealExpandFrame]）：
 *    视频画布自小窗位置快速非线性落位顶部，同时详情页不再挂在封面底部下展，而是同步自屏幕下方快速上带到位。
 */
internal const val VIDEO_BOTTOM_REVEAL_DURATION_MS = 260
internal const val VIDEO_BOTTOM_REVEAL_LEAD_MS = 35
internal const val VIDEO_BOTTOM_REVEAL_DELAY_MS =
    VIDEO_BOTTOM_REVEAL_DURATION_MS - VIDEO_BOTTOM_REVEAL_LEAD_MS
internal const val VIDEO_BOTTOM_REVEAL_TRAVEL_FRACTION = 0.20f

// 流畅快出慢停曲线配较短纵向行程，保证高帧率连贯顺滑的同时弱化拖沓位移感
internal val VideoBottomRevealEasing = CubicBezierEasing(0.24f, 0.62f, 0.38f, 1.0f)

internal fun videoBottomRevealExpandSpec(): TweenSpec<Float> = tween(
    durationMillis = VIDEO_BOTTOM_REVEAL_DURATION_MS,
    easing = VideoBottomRevealEasing,
)

/** 整页（播放器 + 详情区）自下方快速带出，无水平拉伸、无下展裁切。 */
internal fun computeVideoBottomRevealExpandFrame(
    progress: Float,
    screenWidthPx: Float,
    screenHeightPx: Float,
    statusBarPx: Float,
    playerHeightPx: Float,
): VideoOverlayFrame {
    val p = progress.coerceIn(0f, 1f)
    val startOffsetY = screenHeightPx * VIDEO_BOTTOM_REVEAL_TRAVEL_FRACTION
    val offsetY = lerp(startOffsetY, 0f, p)
    val fullDetailHeight = (screenHeightPx - statusBarPx - playerHeightPx).coerceAtLeast(0f)
    val sheetAlpha = lerp(0.15f, 1f, (p / 0.30f).coerceIn(0f, 1f))

    return VideoOverlayFrame(
        videoLeftPx = 0f,
        videoTopPx = statusBarPx + offsetY,
        videoWidthPx = screenWidthPx,
        videoHeightPx = playerHeightPx,
        videoCornerRadiusDp = 0f,
        videoAlpha = sheetAlpha,
        detailTopPx = statusBarPx + playerHeightPx + offsetY,
        detailVisibleHeightPx = fullDetailHeight,
        detailAlpha = sheetAlpha,
        topBackdropTopPx = 0f,
        topBackdropBottomPx = statusBarPx,
        topBackdropAlpha = (p / 0.42f).coerceIn(0f, 1f),
        veilAlpha = (p * 0.72f).coerceIn(0f, 0.72f),
    )
}

/**
 * 悬浮小窗放大逐帧几何：
 * - 视频画布从小窗当前位置快速非线性移向顶部播放位（圆角 12dp -> 0dp）；
 * - 详情页同步从屏幕底部快速向上带出至播放器下沿，不再跟随上滑封面底部下展。
 */
internal fun computeMiniPlayerBottomRevealExpandFrame(
    progress: Float,
    launchRect: VideoLaunchRect,
    screenWidthPx: Float,
    screenHeightPx: Float,
    statusBarPx: Float,
    playerHeightPx: Float,
): VideoOverlayFrame {
    val p = progress.coerceIn(0f, 1f)
    val hasSource = launchRect.isValid
    val srcLeft = if (hasSource) launchRect.leftPx else 0f
    val srcTop = if (hasSource) launchRect.topPx else (screenHeightPx - playerHeightPx)
    val srcWidth = if (hasSource) launchRect.widthPx else screenWidthPx
    val srcHeight = if (hasSource) launchRect.heightPx else playerHeightPx

    val videoLeft = lerp(srcLeft, 0f, p)
    val videoTop = lerp(srcTop, statusBarPx, p)
    val videoWidth = lerp(srcWidth, screenWidthPx, p)
    val videoHeight = lerp(srcHeight, playerHeightPx, p)

    val settledDetailTop = statusBarPx + playerHeightPx
    val fullDetailHeight = (screenHeightPx - settledDetailTop).coerceAtLeast(0f)
    val detailTop = lerp(screenHeightPx, settledDetailTop, p)
    val detailAlpha = (p / 0.26f).coerceIn(0f, 1f)

    return VideoOverlayFrame(
        videoLeftPx = videoLeft,
        videoTopPx = videoTop,
        videoWidthPx = videoWidth,
        videoHeightPx = videoHeight,
        videoCornerRadiusDp = lerp(12f, 0f, p),
        videoAlpha = 1f,
        detailTopPx = detailTop,
        detailVisibleHeightPx = fullDetailHeight,
        detailAlpha = detailAlpha,
        topBackdropTopPx = 0f,
        topBackdropBottomPx = statusBarPx,
        topBackdropAlpha = 1f,
        veilAlpha = (p * 0.72f).coerceIn(0f, 0.72f),
    )
}
