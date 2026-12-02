package com.smdaf.app.feature.video.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.StreamMetadata
import androidx.media3.common.audio.AudioProcessor.UnhandledAudioFormatException
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * 基于 Media3 原生 `BaseAudioProcessor` 的实时响度均衡器（AGC + 软限幅）：
 * - 不依赖厂商 AudioEffect HAL，跨扬声器/蓝牙/有线耳机一致生效；
 * - 追踪滑动 RMS 响度，将偏轻或偏响的视频平滑收敛至目标响度，并以 `tanh` 软限幅避免削波破音；
 * - 支持运行期热切换，开启/关闭无断流、无爆音。
 */
@OptIn(UnstableApi::class)
internal class VolumeEqualizerAudioProcessor : BaseAudioProcessor() {
    @Volatile
    var enabled: Boolean = false

    private var smoothedGain: Float = 1f
    private var smoothedRms: Float = TARGET_RMS

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        val encoding = inputAudioFormat.encoding
        if (encoding != C.ENCODING_PCM_16BIT && encoding != C.ENCODING_PCM_FLOAT) {
            throw UnhandledAudioFormatException(inputAudioFormat)
        }
        return inputAudioFormat
    }

    override fun isActive(): Boolean = inputAudioFormat != AudioFormat.NOT_SET

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return

        val output = replaceOutputBuffer(remaining)
        if (!enabled) {
            smoothedGain += (1f - smoothedGain) * 0.25f
            output.put(inputBuffer)
            output.flip()
            return
        }

        when (inputAudioFormat.encoding) {
            C.ENCODING_PCM_16BIT -> processPcm16(inputBuffer, output)
            C.ENCODING_PCM_FLOAT -> processPcmFloat(inputBuffer, output)
            else -> output.put(inputBuffer)
        }
        output.flip()
    }

    override fun onFlush(streamMetadata: StreamMetadata) {
        smoothedGain = 1f
        smoothedRms = TARGET_RMS
    }

    override fun onReset() {
        smoothedGain = 1f
        smoothedRms = TARGET_RMS
    }

    private fun processPcm16(input: ByteBuffer, output: ByteBuffer) {
        val startPos = input.position()
        val limit = input.limit()
        val sampleCount = (limit - startPos) / 2
        if (sampleCount <= 0) return

        var sumSquares = 0.0
        var pos = startPos
        while (pos + 1 < limit) {
            val normalized = input.getShort(pos) / 32768.0
            sumSquares += normalized * normalized
            pos += 2
        }
        val targetGain = computeTargetGain(sqrt(sumSquares / sampleCount).toFloat())
        val startGain = smoothedGain
        val endGain = advanceGain(startGain, targetGain)
        smoothedGain = endGain

        val gainStep = if (sampleCount > 1) (endGain - startGain) / (sampleCount - 1) else 0f
        var currentGain = startGain
        pos = startPos
        while (pos + 1 < limit) {
            val sample = input.getShort(pos) / 32768f
            val equalized = softLimit(sample * currentGain)
            val pcm = (equalized * 32767f).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            output.putShort(pcm.toShort())
            currentGain += gainStep
            pos += 2
        }
        input.position(limit)
    }

    private fun processPcmFloat(input: ByteBuffer, output: ByteBuffer) {
        val startPos = input.position()
        val limit = input.limit()
        val sampleCount = (limit - startPos) / 4
        if (sampleCount <= 0) return

        var sumSquares = 0.0
        var pos = startPos
        while (pos + 3 < limit) {
            val sample = input.getFloat(pos).toDouble()
            sumSquares += sample * sample
            pos += 4
        }
        val targetGain = computeTargetGain(sqrt(sumSquares / sampleCount).toFloat())
        val startGain = smoothedGain
        val endGain = advanceGain(startGain, targetGain)
        smoothedGain = endGain

        val gainStep = if (sampleCount > 1) (endGain - startGain) / (sampleCount - 1) else 0f
        var currentGain = startGain
        pos = startPos
        while (pos + 3 < limit) {
            val sample = input.getFloat(pos)
            output.putFloat(softLimit(sample * currentGain))
            currentGain += gainStep
            pos += 4
        }
        input.position(limit)
    }

    internal fun computeTargetGain(blockRms: Float): Float {
        if (blockRms < NOISE_FLOOR_RMS) {
            // 静音或极低底噪区不强拉底噪，缓慢向 1.0 回归
            return 1f
        }
        val rmsAlpha = if (blockRms > smoothedRms) RMS_ATTACK_ALPHA else RMS_RELEASE_ALPHA
        smoothedRms += (blockRms - smoothedRms) * rmsAlpha
        val rawGain = TARGET_RMS / smoothedRms.coerceAtLeast(NOISE_FLOOR_RMS)
        return rawGain.coerceIn(MIN_GAIN, MAX_GAIN)
    }

    private fun advanceGain(current: Float, target: Float): Float {
        val alpha = if (target < current) GAIN_ATTACK_ALPHA else GAIN_RELEASE_ALPHA
        return current + (target - current) * alpha
    }

    companion object {
        // 对应约 -15 dBFS 的舒适人声/综合内容响度目标
        internal const val TARGET_RMS = 0.18f
        internal const val NOISE_FLOOR_RMS = 0.004f
        internal const val MIN_GAIN = 0.35f
        internal const val MAX_GAIN = 2.6f

        private const val RMS_ATTACK_ALPHA = 0.32f
        private const val RMS_RELEASE_ALPHA = 0.12f
        private const val GAIN_ATTACK_ALPHA = 0.45f
        private const val GAIN_RELEASE_ALPHA = 0.18f
        private const val LIMITER_KNEE = 0.86f

        internal fun softLimit(sample: Float): Float {
            val magnitude = abs(sample)
            if (magnitude <= LIMITER_KNEE) return sample
            val excess = magnitude - LIMITER_KNEE
            val headroom = 1f - LIMITER_KNEE
            val limited = LIMITER_KNEE + headroom * tanh((excess / headroom).toDouble()).toFloat()
            return if (sample >= 0f) limited else -limited
        }
    }
}
