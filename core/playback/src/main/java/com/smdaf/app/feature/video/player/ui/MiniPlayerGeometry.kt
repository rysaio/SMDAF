package com.smdaf.app.feature.video.player.ui

import com.smdaf.app.navigation.VideoLaunchRect

/** 计算 YouTube 悬浮小窗的默认右下角停靠矩形（供关闭落位与悬浮小窗共用，保证 0px 无缝交接）。 */
fun computeDefaultMiniPlayerRect(
    screenWidthPx: Float,
    screenHeightPx: Float,
    statusBarPx: Float,
    bottomOffsetPx: Float,
    marginPx: Float,
    minWidthPx: Float,
    maxWidthPx: Float,
): VideoLaunchRect {
    val safeMin = minWidthPx.coerceAtMost(screenWidthPx - marginPx * 2f).coerceAtLeast(1f)
    val safeMax = maxWidthPx.coerceAtLeast(safeMin)
    val width = (screenWidthPx * 0.48f).coerceIn(safeMin, safeMax)
    val height = width * 9f / 16f
    val left = (screenWidthPx - width - marginPx).coerceAtLeast(marginPx)
    val top = (screenHeightPx - bottomOffsetPx - height - marginPx).coerceAtLeast(statusBarPx + marginPx)
    return VideoLaunchRect(leftPx = left, topPx = top, widthPx = width, heightPx = height)
}
