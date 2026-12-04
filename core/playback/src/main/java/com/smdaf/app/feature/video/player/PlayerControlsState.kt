package com.smdaf.app.feature.video.player

import kotlin.math.abs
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

/**
 * 进度拖动时间药丸顶部对齐比例（自视频画幅顶部向下计量）：
 * - 竖屏全屏：1/16；
 * - 非全屏与横屏全屏：1/4。
 */
internal fun seekPillTopFraction(
    fullscreen: Boolean,
    fullscreenPortrait: Boolean,
): Float = if (fullscreen && fullscreenPortrait) 1f / 16f else 1f / 4f
