package com.smdaf.app.feature.video.player.ui

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

internal data class PlayerControlsState(
    val visible: Boolean = true,
    val seekPositionMs: Long? = null,
    val interactionId: Long = 0,
) {
    fun show(): PlayerControlsState = copy(visible = true, interactionId = interactionId + 1)

    fun toggle(): PlayerControlsState = show().copy(visible = !visible)

    fun scrub(positionMs: Long, durationMs: Long): PlayerControlsState =
        if (durationMs > 0) {
            show().copy(seekPositionMs = positionMs.coerceIn(0, durationMs))
        } else {
            this
        }

    fun finishScrubbing(): PlayerControlsState = show().copy(seekPositionMs = null)

    fun hideAfterTimeout(isPlaying: Boolean): PlayerControlsState =
        if (isPlaying && seekPositionMs == null) copy(visible = false) else this
}

internal enum class DragAxis { Horizontal, Vertical }

internal fun dragAxis(dx: Float, dy: Float): DragAxis? = when {
    abs(dx) > abs(dy) * 1.4f -> DragAxis.Horizontal
    abs(dy) > abs(dx) * 1.4f -> DragAxis.Vertical
    else -> null
}

internal fun dragPosition(startMs: Long, durationMs: Long, widthFraction: Float): Long =
    (startMs + (widthFraction * minOf(durationMs, 90_000L)).roundToLong()).coerceIn(0, durationMs)

/** 将进度条点击横坐标换算为目标播放位置（毫秒），轨道有效范围为 `[thumbRadiusPx, widthPx - thumbRadiusPx]`。 */
internal fun seekBarTapPositionMs(
    tapX: Float,
    widthPx: Float,
    thumbRadiusPx: Float,
    durationMs: Long,
): Long {
    if (durationMs <= 0L || widthPx <= 0f) return 0L
    val trackWidth = (widthPx - thumbRadiusPx * 2f).coerceAtLeast(1f)
    val fraction = ((tapX - thumbRadiusPx) / trackWidth).coerceIn(0f, 1f)
    return (fraction * durationMs).roundToLong().coerceIn(0L, durationMs)
}

/** 按水平拖动位移量从当前进度比例等量平移，触控点远离滑块时也不产生跳变。 */
internal fun seekBarRelativeDragFraction(
    currentFraction: Float,
    deltaX: Float,
    trackWidthPx: Float,
): Float {
    if (trackWidthPx <= 0f) return currentFraction.coerceIn(0f, 1f)
    return (currentFraction.coerceIn(0f, 1f) + deltaX / trackWidthPx).coerceIn(0f, 1f)
}

internal enum class SeekPillVerticalAnchor { Top, Bottom }

internal data class SeekPillAnchorSpec(
    val fraction: Float,
    val anchor: SeekPillVerticalAnchor,
)

/**
 * 进度拖动时间药丸纵向定位规范（自视频画幅顶部向下计量）：
 * - 竖屏全屏：顶边对齐 1/16；
 * - 横向全屏：底边对齐 3/16；
 * - 缩小态：底边对齐 1/4。
 */
internal fun seekPillAnchorSpec(
    fullscreen: Boolean,
    fullscreenPortrait: Boolean,
): SeekPillAnchorSpec = when {
    fullscreen && fullscreenPortrait -> SeekPillAnchorSpec(1f / 16f, SeekPillVerticalAnchor.Top)
    fullscreen -> SeekPillAnchorSpec(3f / 16f, SeekPillVerticalAnchor.Bottom)
    else -> SeekPillAnchorSpec(1f / 4f, SeekPillVerticalAnchor.Bottom)
}

/** 计算时间药丸顶边相对画幅顶部的像素偏移，保证不超出画幅上边界。 */
internal fun computeSeekPillTopOffsetPx(
    containerHeightPx: Int,
    pillHeightPx: Int,
    fullscreen: Boolean,
    fullscreenPortrait: Boolean,
): Int {
    val spec = seekPillAnchorSpec(fullscreen, fullscreenPortrait)
    val anchorY = (containerHeightPx * spec.fraction).roundToInt()
    val rawTop = when (spec.anchor) {
        SeekPillVerticalAnchor.Top -> anchorY
        SeekPillVerticalAnchor.Bottom -> anchorY - pillHeightPx
    }
    return rawTop.coerceIn(0, (containerHeightPx - pillHeightPx).coerceAtLeast(0))
}
