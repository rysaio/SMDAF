package com.smdaf.app.feature.video.player.stream

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

/** 只对检测信号插值。保留已输出的尾部，跨块峰值只调节尚未写入的样本。 */
internal class TruePeakLimiter(private val rate: Int, channels: Int) {
    private val history = Array(channels) { FloatArray(TAIL + BLOCK + TAIL) }
    private val ceiling = if (rate == 48_000) peakCeiling else resampledCeiling
    private val edgeLimit = ceiling * 0.94f
    private var attenuation = 1f
    private var first = true

    fun apply(pcm: FloatArray, sampleCount: Int) {
        val channels = history.size
        var start = 0
        while (start < sampleCount) {
            val left = (sampleCount - start) / channels
            val frames = if (left in (BLOCK + 1) until BLOCK * 2) left / 2 else minOf(BLOCK, left)
            var gain = minOf(1f, attenuation + 10f * frames / rate)
            for (channel in history.indices) {
                val x = history[channel]
                var peak = 0f
                for (i in 0 until frames) {
                    val sample = pcm[start + i * channels + channel]
                    x[TAIL + i] = sample
                    peak = maxOf(peak, abs(sample))
                }
                if (peak * gain > ceiling) gain = ceiling / peak
                for (i in 0 until TAIL) peak = maxOf(peak, abs(x[i]))
                if (peak * 3 < edgeLimit) continue
                x.fill(0f, TAIL + frames, TAIL * 2 + frames)
                if (first) {
                    for (i in 1..TAIL) x[TAIL - i] = x[TAIL + i]
                }
                gain = limit(x, frames, gain)
            }
            for (channel in history.indices) {
                val x = history[channel]
                for (i in 0 until frames) {
                    val pos = start + i * channels + channel
                    pcm[pos] *= gain
                    x[TAIL + i] = pcm[pos]
                }
                x.copyInto(x, 0, frames, frames + TAIL)
            }
            attenuation = gain
            first = false
            start += frames * channels
        }
    }

    private fun limit(x: FloatArray, frames: Int, initial: Float): Float {
        var gain = initial
        for (i in (if (first) 16 else 0) until frames + TAIL) {
            val split = if (first) 0 else maxOf(0, TAIL - i)
            // 尾部补零时留出余量，减少跨块瞬态引起的增益突降。
            val bound = if (i >= frames && split == 0) edgeLimit else ceiling
            for (h in phases) {
                var past = 0f
                var next = 0f
                for (j in 0 until split) past += x[i + j] * h[j]
                for (j in split..TAIL) next += x[i + j] * h[j]
                val y = past + gain * next
                if (y > bound && next > 0) gain = (bound - past) / next
                if (y < -bound && next < 0) gain = (-bound - past) / next
            }
        }
        return gain.coerceAtLeast(0f)
    }

    companion object {
        private const val BLOCK = 256
        private const val TAIL = 31

        // 与 FFmpeg 真峰值表相同的 32 点 Kaiser 窗，检测八相插值中的七个非整数位置。
        private val phases = Array(7) { phase ->
            FloatArray(TAIL + 1) { i ->
                val x = i - 15 - (phase + 1) / 8.0
                val window = i0(9 * sqrt(1 - x * x / 256)) / i0(9.0)
                (sin(PI * x) / (PI * x) * window).toFloat()
            }
        }

        private fun i0(x: Double): Double {
            var term = 1.0
            var sum = 1.0
            for (n in 1..18) {
                term *= x * x / (4 * n * n)
                sum += term
            }
            return sum
        }
    }
}
