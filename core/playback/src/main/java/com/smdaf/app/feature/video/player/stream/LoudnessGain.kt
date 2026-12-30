package com.smdaf.app.feature.video.player.stream

import com.smdaf.app.data.bilibili.PlaybackLoudness
import kotlin.math.PI
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.tan

internal const val MEDIA3_GAIN = 0.70
internal const val MPV_GAIN = 0.75
private const val TARGET_LUFS = -20.0
private const val PEAK_LIMIT_DBTP = -2.0
private const val MAX_BOOST_DB = 6.0

internal fun linearGain(db: Double) = 10.0.pow(db / 20.0).toFloat()

internal val PlaybackLoudness?.measuredLufs: Double?
    get() = this?.measuredLoudnessLufs?.takeIf { it in -60.0..-0.5 }

internal fun equalizerGainDb(loudness: PlaybackLoudness?, base: Double = MEDIA3_GAIN): Double {
    val baseDb = 20 * log10(base)
    val measured = loudness.measuredLufs ?: return baseDb - 6.0
    val peak = loudness?.measuredTruePeakDbtp?.takeIf { it in -60.0..15.0 }
    val maxDb = baseDb + MAX_BOOST_DB
    return minOf(TARGET_LUFS - measured, maxDb, peak?.let { PEAK_LIMIT_DBTP - it } ?: maxDb)
}

/** 缺少整段数据时按 100 ms 窗口调整，静音保持原增益。 */
internal class LiveGain(base: Double) {
    private val maxDb = 20 * log10(base) + MAX_BOOST_DB
    var db = equalizerGainDb(null, base)
        private set

    fun update(lufs: Double): Float {
        if (lufs.isFinite() && lufs > -70) {
            val target = minOf(TARGET_LUFS - lufs, maxDb)
            db += (target - db) * if (target < db) 1.0 else 0.2
        }
        return linearGain(db)
    }
}

internal val peakCeiling = linearGain(PEAK_LIMIT_DBTP - 0.3)
// 变换采样率会重建峰值，在滤镜内部额外预留回采样余量。
internal val resampledCeiling = linearGain(PEAK_LIMIT_DBTP - 1.5)

internal class LiveLevel(rate: Int, private val channels: Int, base: Double) {
    private val meter = LiveGain(base)
    private val shelf = WeightingFilter(rate, channels, 1681.97445, 0.707175, shelf = true)
    private val highPass = WeightingFilter(rate, channels, 38.13547, 0.500327, shelf = false)
    private val interval = rate / 10
    private var energy = 0.0
    private var frames = 0
    private var step = 0f
    var gain = linearGain(meter.db)
        private set

    fun apply(samples: FloatArray, count: Int) {
        var i = 0
        while (i < count) {
            repeat(channels) { channel ->
                val x = samples[i]
                val weighted = highPass.apply(channel, shelf.apply(channel, x.toDouble()))
                energy += weighted * weighted
                samples[i++] = x * gain
            }
            gain += step
            if (++frames == interval) {
                val target = meter.update(-0.691 + 10 * log10(energy / frames))
                step = (target - gain) / interval
                energy = 0.0
                frames = 0
            }
        }
    }
}

/** BS.1770 K 加权，两级滤波只用于测量。 */
private class WeightingFilter(rate: Int, channels: Int, frequency: Double, q: Double, shelf: Boolean) {
    private val z1 = DoubleArray(channels)
    private val z2 = DoubleArray(channels)
    private val k = tan(PI * frequency / rate)
    private val a = 1 + k / q + k * k
    private val a1 = 2 * (k * k - 1) / a
    private val a2 = (1 - k / q + k * k) / a
    private val b0 = if (shelf) (1.584864 + 1.25872 * k / q + k * k) / a else 1.0
    private val b1 = if (shelf) 2 * (k * k - 1.584864) / a else -2.0
    private val b2 = if (shelf) (1.584864 - 1.25872 * k / q + k * k) / a else 1.0

    fun apply(channel: Int, x: Double): Double {
        val y = b0 * x + z1[channel]
        z1[channel] = b1 * x - a1 * y + z2[channel]
        z2[channel] = b2 * x - a2 * y
        return y
    }
}
