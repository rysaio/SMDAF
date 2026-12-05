package com.smdaf.app.feature.video.player.engine.media3

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.StreamMetadata
import androidx.media3.common.audio.AudioProcessor.UnhandledAudioFormatException
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * 基于 Media3 原生 `BaseAudioProcessor` 的跨视频整体响度均衡器（门控积分响度归一化）：
 * - 参考 EBU R128 / ITU-R BS.1770 思路，通过绝对静音门控与 -10dB 相对门控累计视频整体节目响度；
 * - 开播前约 2 秒平滑收敛至该视频的稳态增益，随后进入大时间常数 + 死区锁定态，
 *   保留视频内部轻重对比与原声动态、不压缩也不抽吸，仅拉齐不同视频间的整体音量落差；
 * - 完整支持 16-bit / 24-bit / 32-bit / Float PCM，保障 B 站 Hi-Res 24-bit FLAC 无损音轨直通与均衡皆不异常；
 * - 同视频内拖动进度（`onFlush`）保留已校准增益，切换新视频调用 [resetForNewVideo] 重置。
 */
@OptIn(UnstableApi::class)
internal class VolumeEqualizerAudioProcessor : BaseAudioProcessor() {
    @Volatile
    var enabled: Boolean = false

    @Volatile
    private var pendingReset: Boolean = false

    private var windowEnergySum: Double = 0.0
    private var windowSampleCount: Int = 0
    private var integratedMeanSquare: Double = 0.0
    private var activeFrameCount: Int = 0
    private var targetGain: Float = 1f
    private var appliedGain: Float = 1f

    internal val currentGain: Float
        get() = appliedGain

    fun resetForNewVideo() {
        pendingReset = true
    }

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        val encoding = inputAudioFormat.encoding
        if (encoding != C.ENCODING_PCM_16BIT &&
            encoding != C.ENCODING_PCM_24BIT &&
            encoding != C.ENCODING_PCM_32BIT &&
            encoding != C.ENCODING_PCM_FLOAT
        ) {
            throw UnhandledAudioFormatException(inputAudioFormat)
        }
        return inputAudioFormat
    }

    override fun isActive(): Boolean =
        inputAudioFormat != AudioFormat.NOT_SET && (enabled || abs(appliedGain - 1f) >= 0.001f)

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return

        consumePendingReset()
        val output = replaceOutputBuffer(remaining)
        if (!enabled) {
            bypassSmoothly(inputBuffer, output)
            output.flip()
            return
        }

        when (inputAudioFormat.encoding) {
            C.ENCODING_PCM_16BIT -> processPcm16(inputBuffer, output)
            C.ENCODING_PCM_24BIT -> processPcm24(inputBuffer, output)
            C.ENCODING_PCM_32BIT -> processPcm32(inputBuffer, output)
            C.ENCODING_PCM_FLOAT -> processPcmFloat(inputBuffer, output)
            else -> output.put(inputBuffer)
        }
        output.flip()
    }

    override fun onFlush(streamMetadata: StreamMetadata) {
        windowEnergySum = 0.0
        windowSampleCount = 0
        consumePendingReset()
        if (!enabled) {
            appliedGain = 1f
            targetGain = 1f
        }
    }

    override fun onReset() {
        pendingReset = false
        resetMeasurementState()
    }

    private fun consumePendingReset() {
        if (pendingReset) {
            pendingReset = false
            resetMeasurementState()
        }
    }

    private fun resetMeasurementState() {
        windowEnergySum = 0.0
        windowSampleCount = 0
        integratedMeanSquare = 0.0
        activeFrameCount = 0
        targetGain = 1f
        appliedGain = 1f
    }

    private fun bypassSmoothly(input: ByteBuffer, output: ByteBuffer) {
        if (abs(appliedGain - 1f) < 0.001f) {
            appliedGain = 1f
            output.put(input)
            return
        }
        when (inputAudioFormat.encoding) {
            C.ENCODING_PCM_16BIT -> {
                val sampleCount = input.remaining() / 2
                val startGain = appliedGain
                val endGain = advanceGain(startGain, 1f, bufferDurationSec(sampleCount), TOGGLE_TAU_SEC)
                appliedGain = endGain
                applyLinearGainPcm16(input, output, startGain, endGain)
            }
            C.ENCODING_PCM_24BIT -> {
                val sampleCount = input.remaining() / 3
                val startGain = appliedGain
                val endGain = advanceGain(startGain, 1f, bufferDurationSec(sampleCount), TOGGLE_TAU_SEC)
                appliedGain = endGain
                applyLinearGainPcm24(input, output, startGain, endGain)
            }
            C.ENCODING_PCM_32BIT -> {
                val sampleCount = input.remaining() / 4
                val startGain = appliedGain
                val endGain = advanceGain(startGain, 1f, bufferDurationSec(sampleCount), TOGGLE_TAU_SEC)
                appliedGain = endGain
                applyLinearGainPcm32(input, output, startGain, endGain)
            }
            C.ENCODING_PCM_FLOAT -> {
                val sampleCount = input.remaining() / 4
                val startGain = appliedGain
                val endGain = advanceGain(startGain, 1f, bufferDurationSec(sampleCount), TOGGLE_TAU_SEC)
                appliedGain = endGain
                applyLinearGainPcmFloat(input, output, startGain, endGain)
            }
            else -> output.put(input)
        }
    }

    private fun processPcm16(input: ByteBuffer, output: ByteBuffer) {
        val startPos = input.position()
        val limit = input.limit()
        val sampleCount = (limit - startPos) / 2
        if (sampleCount <= 0) return

        val windowSamples = measurementWindowSamples()
        var pos = startPos
        while (pos + 1 < limit) {
            val normalized = input.getShort(pos) / 32768.0
            windowEnergySum += normalized * normalized
            windowSampleCount += 1
            if (windowSampleCount >= windowSamples) {
                flushMeasurementWindow()
            }
            pos += 2
        }

        val startGain = appliedGain
        val tau = if (activeFrameCount <= CALIBRATION_FRAMES) CALIBRATION_TAU_SEC else STEADY_TAU_SEC
        val endGain = advanceGain(startGain, targetGain, bufferDurationSec(sampleCount), tau)
        appliedGain = endGain
        applyLinearGainPcm16(input, output, startGain, endGain)
    }

    private fun processPcm24(input: ByteBuffer, output: ByteBuffer) {
        val startPos = input.position()
        val limit = input.limit()
        val sampleCount = (limit - startPos) / 3
        if (sampleCount <= 0) return

        val windowSamples = measurementWindowSamples()
        var pos = startPos
        while (pos + 2 < limit) {
            val normalized = readSignedInt24(input, pos) / PCM_24_SCALE_DOUBLE
            windowEnergySum += normalized * normalized
            windowSampleCount += 1
            if (windowSampleCount >= windowSamples) {
                flushMeasurementWindow()
            }
            pos += 3
        }

        val startGain = appliedGain
        val tau = if (activeFrameCount <= CALIBRATION_FRAMES) CALIBRATION_TAU_SEC else STEADY_TAU_SEC
        val endGain = advanceGain(startGain, targetGain, bufferDurationSec(sampleCount), tau)
        appliedGain = endGain
        applyLinearGainPcm24(input, output, startGain, endGain)
    }

    private fun processPcm32(input: ByteBuffer, output: ByteBuffer) {
        val startPos = input.position()
        val limit = input.limit()
        val sampleCount = (limit - startPos) / 4
        if (sampleCount <= 0) return

        val windowSamples = measurementWindowSamples()
        var pos = startPos
        while (pos + 3 < limit) {
            val normalized = input.getInt(pos) / PCM_32_SCALE_DOUBLE
            windowEnergySum += normalized * normalized
            windowSampleCount += 1
            if (windowSampleCount >= windowSamples) {
                flushMeasurementWindow()
            }
            pos += 4
        }

        val startGain = appliedGain
        val tau = if (activeFrameCount <= CALIBRATION_FRAMES) CALIBRATION_TAU_SEC else STEADY_TAU_SEC
        val endGain = advanceGain(startGain, targetGain, bufferDurationSec(sampleCount), tau)
        appliedGain = endGain
        applyLinearGainPcm32(input, output, startGain, endGain)
    }

    private fun processPcmFloat(input: ByteBuffer, output: ByteBuffer) {
        val startPos = input.position()
        val limit = input.limit()
        val sampleCount = (limit - startPos) / 4
        if (sampleCount <= 0) return

        val windowSamples = measurementWindowSamples()
        var pos = startPos
        while (pos + 3 < limit) {
            val sample = input.getFloat(pos).toDouble()
            windowEnergySum += sample * sample
            windowSampleCount += 1
            if (windowSampleCount >= windowSamples) {
                flushMeasurementWindow()
            }
            pos += 4
        }

        val startGain = appliedGain
        val tau = if (activeFrameCount <= CALIBRATION_FRAMES) CALIBRATION_TAU_SEC else STEADY_TAU_SEC
        val endGain = advanceGain(startGain, targetGain, bufferDurationSec(sampleCount), tau)
        appliedGain = endGain
        applyLinearGainPcmFloat(input, output, startGain, endGain)
    }

    private fun applyLinearGainPcm16(input: ByteBuffer, output: ByteBuffer, startGain: Float, endGain: Float) {
        val startPos = input.position()
        val limit = input.limit()
        val sampleCount = (limit - startPos) / 2
        if (sampleCount <= 0) return
        val gainStep = if (sampleCount > 1) (endGain - startGain) / (sampleCount - 1) else 0f
        var gain = startGain
        var pos = startPos
        while (pos + 1 < limit) {
            val sample = input.getShort(pos) / 32768f
            val equalized = softLimit(sample * gain)
            val pcm = (equalized * 32767f).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            output.putShort(pcm.toShort())
            gain += gainStep
            pos += 2
        }
        input.position(limit)
    }

    private fun applyLinearGainPcm24(input: ByteBuffer, output: ByteBuffer, startGain: Float, endGain: Float) {
        val startPos = input.position()
        val limit = input.limit()
        val sampleCount = (limit - startPos) / 3
        if (sampleCount <= 0) return
        val gainStep = if (sampleCount > 1) (endGain - startGain) / (sampleCount - 1) else 0f
        var gain = startGain
        var pos = startPos
        while (pos + 2 < limit) {
            val sample = (readSignedInt24(input, pos) / PCM_24_SCALE_DOUBLE).toFloat()
            val equalized = softLimit(sample * gain)
            val pcm = (equalized * PCM_24_MAX_DOUBLE).toInt().coerceIn(PCM_24_MIN, PCM_24_MAX)
            output.put((pcm and 0xFF).toByte())
            output.put(((pcm shr 8) and 0xFF).toByte())
            output.put(((pcm shr 16) and 0xFF).toByte())
            gain += gainStep
            pos += 3
        }
        input.position(limit)
    }

    private fun applyLinearGainPcm32(input: ByteBuffer, output: ByteBuffer, startGain: Float, endGain: Float) {
        val startPos = input.position()
        val limit = input.limit()
        val sampleCount = (limit - startPos) / 4
        if (sampleCount <= 0) return
        val gainStep = if (sampleCount > 1) (endGain - startGain) / (sampleCount - 1) else 0f
        var gain = startGain
        var pos = startPos
        while (pos + 3 < limit) {
            val sample = (input.getInt(pos) / PCM_32_SCALE_DOUBLE).toFloat()
            val equalized = softLimit(sample * gain)
            val pcm = (equalized.toDouble() * PCM_32_MAX_DOUBLE)
                .toLong()
                .coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong())
                .toInt()
            output.putInt(pcm)
            gain += gainStep
            pos += 4
        }
        input.position(limit)
    }

    private fun applyLinearGainPcmFloat(input: ByteBuffer, output: ByteBuffer, startGain: Float, endGain: Float) {
        val startPos = input.position()
        val limit = input.limit()
        val sampleCount = (limit - startPos) / 4
        if (sampleCount <= 0) return
        val gainStep = if (sampleCount > 1) (endGain - startGain) / (sampleCount - 1) else 0f
        var gain = startGain
        var pos = startPos
        while (pos + 3 < limit) {
            val sample = input.getFloat(pos)
            output.putFloat(softLimit(sample * gain))
            gain += gainStep
            pos += 4
        }
        input.position(limit)
    }

    private fun readSignedInt24(buffer: ByteBuffer, pos: Int): Int {
        val b0 = buffer.get(pos).toInt() and 0xFF
        val b1 = buffer.get(pos + 1).toInt() and 0xFF
        val b2 = buffer.get(pos + 2).toInt()
        return (b2 shl 16) or (b1 shl 8) or b0
    }

    private fun measurementWindowSamples(): Int {
        val rate = inputAudioFormat.sampleRate.takeIf { it > 0 } ?: 48_000
        val channels = inputAudioFormat.channelCount.takeIf { it > 0 } ?: 1
        return ((rate.toLong() * channels * FRAME_WINDOW_MS) / 1000L).toInt().coerceAtLeast(channels)
    }

    private fun bufferDurationSec(sampleCount: Int): Float {
        val rate = inputAudioFormat.sampleRate.takeIf { it > 0 } ?: 48_000
        val channels = inputAudioFormat.channelCount.takeIf { it > 0 } ?: 1
        return (sampleCount.toFloat() / channels) / rate
    }

    private fun flushMeasurementWindow() {
        if (windowSampleCount <= 0) return
        val meanSquare = windowEnergySum / windowSampleCount
        windowEnergySum = 0.0
        windowSampleCount = 0
        observeLoudnessFrame(meanSquare)
    }

    internal fun observeLoudnessFrame(frameMeanSquare: Double) {
        val frameRms = sqrt(frameMeanSquare.coerceAtLeast(0.0)).toFloat()
        if (frameRms < ABS_GATE_RMS) {
            // 静音或底噪段落不参与节目响度统计，也不把已校准增益拉回 1.0
            return
        }
        if (activeFrameCount >= 2) {
            val currentIntegratedRms = sqrt(integratedMeanSquare.coerceAtLeast(0.0)).toFloat()
            if (frameRms < currentIntegratedRms * REL_GATE_RATIO) {
                // -10 dB 相对门控：忽略片内轻声气口/过渡段，保留视频内部自然轻重对比
                return
            }
        }
        activeFrameCount += 1
        val weight = activeFrameCount.coerceAtMost(MAX_INTEGRATION_FRAMES)
        integratedMeanSquare += (frameMeanSquare - integratedMeanSquare) / weight

        val integratedRms = sqrt(integratedMeanSquare.coerceAtLeast(0.0)).toFloat()
        val candidateGain = (TARGET_RMS / integratedRms.coerceAtLeast(ABS_GATE_RMS))
            .coerceIn(MIN_GAIN, MAX_GAIN)
        if (activeFrameCount <= CALIBRATION_FRAMES) {
            targetGain = candidateGain
        } else {
            val relativeDiff = abs(candidateGain - targetGain) / targetGain.coerceAtLeast(0.01f)
            if (relativeDiff >= STEADY_DEADBAND_RATIO) {
                targetGain = candidateGain
            }
        }
    }

    private fun advanceGain(current: Float, target: Float, dtSec: Float, tauSec: Float): Float {
        if (dtSec <= 0f || tauSec <= 0f) return target
        val alpha = (1.0 - exp(-dtSec.toDouble() / tauSec.toDouble())).toFloat().coerceIn(0f, 1f)
        return current + (target - current) * alpha
    }

    companion object {
        // 约 -16 dBFS 综合节目响度目标，接近常见视频平台归一化基准
        internal const val TARGET_RMS = 0.16f
        internal const val ABS_GATE_RMS = 0.012f
        internal const val REL_GATE_RATIO = 0.316f
        internal const val MIN_GAIN = 0.35f
        internal const val MAX_GAIN = 2.6f

        private const val PCM_24_MIN = -8_388_608
        private const val PCM_24_MAX = 8_388_607
        private const val PCM_24_SCALE_DOUBLE = 8_388_608.0
        private const val PCM_24_MAX_DOUBLE = 8_388_607.0
        private const val PCM_32_SCALE_DOUBLE = 2_147_483_648.0
        private const val PCM_32_MAX_DOUBLE = 2_147_483_647.0

        private const val FRAME_WINDOW_MS = 200L
        private const val CALIBRATION_FRAMES = 10
        private const val MAX_INTEGRATION_FRAMES = 150
        private const val CALIBRATION_TAU_SEC = 0.55f
        private const val STEADY_TAU_SEC = 4.5f
        private const val TOGGLE_TAU_SEC = 0.04f
        private const val STEADY_DEADBAND_RATIO = 0.08f
        private const val LIMITER_KNEE = 0.94f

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
