package com.smdaf.app.feature.video.player.engine

import android.view.SurfaceView
import com.smdaf.app.domain.RifeModel
import kotlinx.coroutines.flow.StateFlow

data class RifeAction(
    val key: String,
    val model: RifeModel,
    val quality: String,
    val entry: RifeTaskState?,
    val playing: Boolean,
)

internal interface RifeCapable {
    val rifeControls: RifeTaskControls
    val rifeAction: StateFlow<RifeAction?>
    fun toggleRife()
    fun beginRifeComparison(): ComparisonSession?
    fun endRifeComparison()
}

internal data class ComparisonFrame(
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val aspect: Float = 16f / 9f,
    val buffering: Boolean = true,
    val ended: Boolean = false,
    val failed: Boolean = false,
)

internal interface ComparisonSession {
    fun attach(surface: SurfaceView, interpolated: Boolean)
    fun sync(playing: Boolean): ComparisonFrame
    fun pause()
    fun seek(positionMs: Long)
    fun release()
}
