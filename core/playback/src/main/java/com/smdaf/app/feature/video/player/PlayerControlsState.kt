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

internal fun shouldToggleFullscreenOnVerticalDrag(
    fullscreen: Boolean,
    offsetY: Float,
    threshold: Float,
): Boolean = (!fullscreen && offsetY > threshold) || (fullscreen && offsetY < -threshold)
