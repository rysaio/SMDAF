package com.smdaf.app.feature.video.player.engine

/** 只在帧率浮层可见时采样。计数器随解码器或输出管线更换。 */
internal interface VideoFrameSource {
    fun readVideoFrames(): VideoFrameReading?
}

internal data class VideoFrameReading(
    val counter: Any,
    val submitted: Long = 0,
    val interpolationPasses: Long = 0,
    val fallback: Boolean = false,
    val estimatedFps: Double? = null,
)

internal enum class VideoOutputMode { DIRECT, INTERPOLATING, FALLBACK, ESTIMATED }

internal data class VideoFrameRate(val fps: Double, val mode: VideoOutputMode)

internal class VideoFrameSampler {
    private var previous: VideoFrameReading? = null
    private var previousNs = 0L

    fun sample(current: VideoFrameReading?, nowNs: Long): VideoFrameRate? {
        val last = previous
        val elapsed = nowNs - previousNs
        previous = current
        previousNs = nowNs
        if (current == null) return null
        current.estimatedFps?.let { return VideoFrameRate(it, VideoOutputMode.ESTIMATED) }
        if (last == null || last.counter !== current.counter || elapsed <= 0L) return null
        val frames = current.submitted - last.submitted
        if (frames < 0) return null
        val mode = when {
            current.fallback -> VideoOutputMode.FALLBACK
            current.interpolationPasses > last.interpolationPasses -> VideoOutputMode.INTERPOLATING
            else -> VideoOutputMode.DIRECT
        }
        return VideoFrameRate(frames * 1_000_000_000.0 / elapsed, mode)
    }
}
