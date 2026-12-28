package com.smdaf.app.feature.video.player.engine.media3

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.StreamMetadata
import androidx.media3.common.audio.AudioProcessor.UnhandledAudioFormatException
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import com.smdaf.app.data.bilibili.PlaybackLoudness
import com.smdaf.app.feature.video.player.stream.LoudnessEstimator
import java.nio.ByteBuffer
import java.util.ArrayDeque
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * 基于 Media3 原生 `BaseAudioProcessor` 的跨视频无染色响度均衡器（ITU-R BS.1770 K 加权门控积分）：
 * - 起播时先测量当前 PCM 内的短窗，再将增益用于同一块的首帧；静音不消耗校准期。
 * - 关闭态直通并后台测量响度，中途开关平滑生效。
 * - 频响零染色：K 加权仅作用于侧链测量，音频主路只施加全声道联动的纯线性增益，不改变频谱、相位与声场平衡；
 * - 峰值余量联动限幅：基于缓冲块多声道峰值动态限制增益上限（0.96 线性余量），
 *   消除传统逐样本 tanh 软削波带来的谐波染色，仅在极端溢出点（>0.985）做最后一道防削波保护；
 * - 完整支持 16-bit / 24-bit / 32-bit / Float PCM（覆盖 B 站 Hi-Res 24-bit FLAC 无损音轨）。
 */
@OptIn(UnstableApi::class)
internal class VolumeEqualizerAudioProcessor : BaseAudioProcessor() {
    private val stateLock = Any()

    @Volatile
    var enabled: Boolean = false

    private val pendingStreams = ArrayDeque<Pair<Any, PlaybackLoudness?>>()
    private var latestInputStream: Pair<Any, PlaybackLoudness?>? = null
    private var activeStreamKey: Any? = null
    private var awaitingFirstStreamBuffer: Boolean = true
    private var wasEnabledLastBuffer: Boolean = false
    private var toggleCatchupRemainingSec: Float = 0f

    private val estimator = LoudnessEstimator(minGainDb = -20.0)
    private var appliedGain: Float = 1f
    private var blockPeak = 0f
    private var metadataPeak = 0f

    internal val currentGain: Float
        get() = synchronized(stateLock) { appliedGain }

    internal val targetGain: Float
        get() = synchronized(stateLock) { estimator.targetGain }

    fun resetForNewVideo(loudness: PlaybackLoudness? = null) =
        activateStreamImmediately(Any(), loudness)

    fun activateStreamImmediately(streamKey: Any, loudness: PlaybackLoudness?) {
        synchronized(stateLock) {
            pendingStreams.clear()
            latestInputStream = streamKey to loudness
            switchToStreamLocked(streamKey, loudness)
        }
    }

    fun onStreamInputChanged(streamKey: Any, loudness: PlaybackLoudness?) {
        synchronized(stateLock) {
            val next = streamKey to loudness
            latestInputStream = next
            pendingStreams.addLast(next)
        }
    }

    fun onProcessedStreamChange() {
        synchronized(stateLock) {
            val (key, loudness) = pendingStreams.pollFirst() ?: latestInputStream ?: return
            switchToStreamLocked(key, loudness)
        }
    }

    fun onStreamPositionReset() {
        synchronized(stateLock) {
            pendingStreams.clear()
            val (key, loudness) = latestInputStream ?: return
            switchToStreamLocked(key, loudness)
        }
    }

    fun onStreamDisabled() {
        synchronized(stateLock) {
            pendingStreams.clear()
            latestInputStream = null
        }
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
        synchronized(stateLock) {
            estimator.configure(
                sampleRate = inputAudioFormat.sampleRate,
                channelCount = inputAudioFormat.channelCount,
            )
        }
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return

        val output = replaceOutputBuffer(remaining)
        synchronized(stateLock) {
            val frames = remaining / inputAudioFormat.bytesPerFrame
            val dtSec = frames.toFloat() / inputAudioFormat.sampleRate
            val gainLimit = measureGainLimit(inputBuffer, frames)
            val isFirstBuffer = awaitingFirstStreamBuffer
            awaitingFirstStreamBuffer = false

            if (!enabled) {
                wasEnabledLastBuffer = false
                toggleCatchupRemainingSec = 0f
                if (isFirstBuffer || abs(appliedGain - 1f) < GAIN_EPSILON) {
                    appliedGain = 1f
                    output.put(inputBuffer)
                } else {
                    val startGain = appliedGain
                    val endGain = advanceGain(startGain, 1f, dtSec, TOGGLE_OFF_TAU_SEC)
                    appliedGain = if (abs(endGain - 1f) < GAIN_EPSILON) 1f else endGain
                    applyLinearGain(inputBuffer, output, startGain, appliedGain)
                }
                output.flip()
                return
            }

            if (!wasEnabledLastBuffer) {
                wasEnabledLastBuffer = true
                if (!isFirstBuffer) {
                    toggleCatchupRemainingSec = TOGGLE_ON_WINDOW_SEC
                }
            }

            val desiredGain = minOf(estimator.targetGain, gainLimit)
            if (isFirstBuffer) {
                appliedGain = desiredGain
                applyLinearGain(inputBuffer, output, desiredGain, desiredGain)
                output.flip()
                return
            }

            val startGain = if (toggleCatchupRemainingSec > 0f) appliedGain else minOf(appliedGain, gainLimit)
            val tauSec = when {
                toggleCatchupRemainingSec > 0f -> TOGGLE_ON_TAU_SEC
                estimator.activeBlocks == 0 && desiredGain > startGain -> BOOTSTRAP_RECOVERY_SEC
                !estimator.isSeededByMetadata && estimator.activeBlocks <= FAST_CALIBRATION_BLOCKS ->
                    if (desiredGain < startGain) INITIAL_ATTENUATE_TAU_SEC else INITIAL_BOOST_TAU_SEC
                !estimator.isSeededByMetadata && estimator.activeBlocks <= LoudnessEstimator.CALIBRATION_BLOCKS ->
                    CALIBRATION_TAU_SEC
                else -> STEADY_TAU_SEC
            }
            if (toggleCatchupRemainingSec > 0f) {
                toggleCatchupRemainingSec = (toggleCatchupRemainingSec - dtSec).coerceAtLeast(0f)
            }
            val endGain = advanceGain(startGain, desiredGain, dtSec, tauSec)
            appliedGain = endGain
            applyLinearGain(inputBuffer, output, startGain, endGain)
            output.flip()
        }
    }

    override fun onFlush(streamMetadata: StreamMetadata) {
        synchronized(stateLock) {
            estimator.flushWindow()
            if (!enabled) {
                appliedGain = 1f
            }
        }
    }

    override fun onReset() {
        synchronized(stateLock) {
            pendingStreams.clear()
            latestInputStream = null
            activeStreamKey = null
            estimator.reset()
            metadataPeak = 0f
            awaitingFirstStreamBuffer = true
            wasEnabledLastBuffer = false
            toggleCatchupRemainingSec = 0f
            appliedGain = if (enabled) estimator.targetGain else 1f
        }
    }

    /** 供纯逻辑单测直接馈入单窗平均能量。 */
    internal fun observeLoudnessFrame(frameMeanSquare: Double) {
        synchronized(stateLock) {
            estimator.observeLoudnessBlock(frameMeanSquare * 2.0)
        }
    }

    private fun switchToStreamLocked(streamKey: Any, loudness: PlaybackLoudness?) {
        if (activeStreamKey == streamKey) return
        activeStreamKey = streamKey
        estimator.seedFromMetadata(loudness)
        metadataPeak = estimator.peakAmplitude
        awaitingFirstStreamBuffer = true
        toggleCatchupRemainingSec = 0f
        appliedGain = if (enabled) estimator.targetGain else 1f
    }

    private fun measureGainLimit(input: ByteBuffer, frames: Int): Float {
        val calibrating = estimator.measuredBlocks < LoudnessEstimator.CALIBRATION_BLOCKS
        val windowCount = if (calibrating) {
            val windowFrames = inputAudioFormat.sampleRate / 100
            (frames + windowFrames - 1) / windowFrames
        } else 1
        blockPeak = metadataPeak
        var startFrame = 0
        var maxEnergy = 0.0
        for (window in 1..windowCount) {
            val endFrame = frames * window / windowCount
            val start = input.position() + startFrame * inputAudioFormat.bytesPerFrame
            val end = input.position() + endFrame * inputAudioFormat.bytesPerFrame
            val energy = measureWindow(input, start, end) / (endFrame - startFrame)
            maxEnergy = maxOf(maxEnergy, energy)
            startFrame = endFrame
        }
        val peakLimit = if (blockPeak > 0f) PEAK_CEILING / blockPeak else LoudnessEstimator.MAX_GAIN
        if (!calibrating || maxEnergy == 0.0) return peakLimit
        val localGain = sqrt(TARGET_ENERGY / maxEnergy).toFloat()
        if (estimator.isSeededByMetadata && estimator.targetGain <= localGain * METADATA_TOLERANCE) return peakLimit
        return minOf(peakLimit, localGain)
    }

    private fun measureWindow(input: ByteBuffer, startPos: Int, limit: Int): Double {
        var energy = 0.0
        var peak = blockPeak
        var pos = startPos
        when (inputAudioFormat.encoding) {
            C.ENCODING_PCM_16BIT -> while (pos + 1 < limit) {
                val sample = input.getShort(pos) / 32768.0
                val mag = abs(sample).toFloat()
                if (mag > peak) peak = mag
                energy += estimator.observeInterleavedSample(sample)
                pos += 2
            }
            C.ENCODING_PCM_24BIT -> while (pos + 2 < limit) {
                val sample = readSignedInt24(input, pos) / PCM_24_SCALE_DOUBLE
                val mag = abs(sample).toFloat()
                if (mag > peak) peak = mag
                energy += estimator.observeInterleavedSample(sample)
                pos += 3
            }
            C.ENCODING_PCM_32BIT -> while (pos + 3 < limit) {
                val sample = input.getInt(pos) / PCM_32_SCALE_DOUBLE
                val mag = abs(sample).toFloat()
                if (mag > peak) peak = mag
                energy += estimator.observeInterleavedSample(sample)
                pos += 4
            }
            C.ENCODING_PCM_FLOAT -> while (pos + 3 < limit) {
                val sample = input.getFloat(pos).toDouble()
                val mag = abs(sample).toFloat()
                if (mag > peak) peak = mag
                energy += estimator.observeInterleavedSample(sample)
                pos += 4
            }
            else -> Unit
        }
        blockPeak = peak
        return energy
    }

    private fun applyLinearGain(input: ByteBuffer, output: ByteBuffer, startGain: Float, endGain: Float) {
        when (inputAudioFormat.encoding) {
            C.ENCODING_PCM_16BIT -> applyLinearGainPcm16(input, output, startGain, endGain)
            C.ENCODING_PCM_24BIT -> applyLinearGainPcm24(input, output, startGain, endGain)
            C.ENCODING_PCM_32BIT -> applyLinearGainPcm32(input, output, startGain, endGain)
            C.ENCODING_PCM_FLOAT -> applyLinearGainPcmFloat(input, output, startGain, endGain)
            else -> output.put(input)
        }
    }

    private fun applyLinearGainPcm16(input: ByteBuffer, output: ByteBuffer, startGain: Float, endGain: Float) {
        val startPos = input.position()
        val limit = input.limit()
        val channels = inputAudioFormat.channelCount.coerceAtLeast(1)
        val frameCount = (limit - startPos) / (2 * channels)
        if (frameCount <= 0) {
            output.put(input)
            return
        }
        val gainStep = if (frameCount > 1) (endGain - startGain) / (frameCount - 1) else 0f
        var gain = startGain
        var pos = startPos
        var ch = 0
        while (pos + 1 < limit) {
            val sample = input.getShort(pos) / 32768f
            val equalized = safetyGuardClip(sample * gain)
            val pcm = (equalized * 32767f).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            output.putShort(pcm.toShort())
            pos += 2
            ch += 1
            if (ch >= channels) {
                ch = 0
                gain += gainStep
            }
        }
        input.position(limit)
    }

    private fun applyLinearGainPcm24(input: ByteBuffer, output: ByteBuffer, startGain: Float, endGain: Float) {
        val startPos = input.position()
        val limit = input.limit()
        val channels = inputAudioFormat.channelCount.coerceAtLeast(1)
        val frameCount = (limit - startPos) / (3 * channels)
        if (frameCount <= 0) {
            output.put(input)
            return
        }
        val gainStep = if (frameCount > 1) (endGain - startGain) / (frameCount - 1) else 0f
        var gain = startGain
        var pos = startPos
        var ch = 0
        while (pos + 2 < limit) {
            val sample = (readSignedInt24(input, pos) / PCM_24_SCALE_DOUBLE).toFloat()
            val equalized = safetyGuardClip(sample * gain)
            val pcm = (equalized * PCM_24_MAX_DOUBLE).toInt().coerceIn(PCM_24_MIN, PCM_24_MAX)
            output.put((pcm and 0xFF).toByte())
            output.put(((pcm shr 8) and 0xFF).toByte())
            output.put(((pcm shr 16) and 0xFF).toByte())
            pos += 3
            ch += 1
            if (ch >= channels) {
                ch = 0
                gain += gainStep
            }
        }
        input.position(limit)
    }

    private fun applyLinearGainPcm32(input: ByteBuffer, output: ByteBuffer, startGain: Float, endGain: Float) {
        val startPos = input.position()
        val limit = input.limit()
        val channels = inputAudioFormat.channelCount.coerceAtLeast(1)
        val frameCount = (limit - startPos) / (4 * channels)
        if (frameCount <= 0) {
            output.put(input)
            return
        }
        val gainStep = if (frameCount > 1) (endGain - startGain) / (frameCount - 1) else 0f
        var gain = startGain
        var pos = startPos
        var ch = 0
        while (pos + 3 < limit) {
            val sample = (input.getInt(pos) / PCM_32_SCALE_DOUBLE).toFloat()
            val equalized = safetyGuardClip(sample * gain)
            val pcm = (equalized.toDouble() * PCM_32_MAX_DOUBLE)
                .toLong()
                .coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong())
                .toInt()
            output.putInt(pcm)
            pos += 4
            ch += 1
            if (ch >= channels) {
                ch = 0
                gain += gainStep
            }
        }
        input.position(limit)
    }

    private fun applyLinearGainPcmFloat(input: ByteBuffer, output: ByteBuffer, startGain: Float, endGain: Float) {
        val startPos = input.position()
        val limit = input.limit()
        val channels = inputAudioFormat.channelCount.coerceAtLeast(1)
        val frameCount = (limit - startPos) / (4 * channels)
        if (frameCount <= 0) {
            output.put(input)
            return
        }
        val gainStep = if (frameCount > 1) (endGain - startGain) / (frameCount - 1) else 0f
        var gain = startGain
        var pos = startPos
        var ch = 0
        while (pos + 3 < limit) {
            val sample = input.getFloat(pos)
            output.putFloat(safetyGuardClip(sample * gain))
            pos += 4
            ch += 1
            if (ch >= channels) {
                ch = 0
                gain += gainStep
            }
        }
        input.position(limit)
    }

    private fun readSignedInt24(buffer: ByteBuffer, pos: Int): Int {
        val b0 = buffer.get(pos).toInt() and 0xFF
        val b1 = buffer.get(pos + 1).toInt() and 0xFF
        val b2 = buffer.get(pos + 2).toInt()
        return (b2 shl 16) or (b1 shl 8) or b0
    }

    private fun advanceGain(current: Float, target: Float, dtSec: Float, tauSec: Float): Float {
        if (dtSec <= 0f || tauSec <= 0f) return target
        val alpha = (1.0 - exp(-dtSec.toDouble() / tauSec.toDouble())).toFloat().coerceIn(0f, 1f)
        return current + (target - current) * alpha
    }

    companion object {
        private const val PCM_24_MIN = -8_388_608
        private const val PCM_24_MAX = 8_388_607
        private const val PCM_24_SCALE_DOUBLE = 8_388_608.0
        private const val PCM_24_MAX_DOUBLE = 8_388_607.0
        private const val PCM_32_SCALE_DOUBLE = 2_147_483_648.0
        private const val PCM_32_MAX_DOUBLE = 2_147_483_647.0

        private const val GAIN_EPSILON = 0.0005f
        private const val PEAK_CEILING = 0.96f
        private val TARGET_ENERGY = LoudnessEstimator.lufsToEnergy(LoudnessEstimator.TARGET_LUFS)
        private val METADATA_TOLERANCE = LoudnessEstimator.dbToLinear(3.0)
        private const val TOGGLE_ON_TAU_SEC = 0.08f
        private const val TOGGLE_ON_WINDOW_SEC = 0.45f
        private const val TOGGLE_OFF_TAU_SEC = 0.05f
        private const val FAST_CALIBRATION_BLOCKS = 2
        private const val BOOTSTRAP_RECOVERY_SEC = 0.035f
        private const val INITIAL_ATTENUATE_TAU_SEC = 0.045f
        private const val INITIAL_BOOST_TAU_SEC = 0.12f
        private const val CALIBRATION_TAU_SEC = 0.25f
        private const val STEADY_TAU_SEC = 6.0f
        private const val SAFETY_CLIP_KNEE = 0.985f

        /** 最后一道防 DAC 硬削波保护（仅作用于 >0.985 极端瞬态，日常 0..0.985 保持 100% 纯线性零失真）。 */
        internal fun safetyGuardClip(sample: Float): Float {
            val magnitude = abs(sample)
            if (magnitude <= SAFETY_CLIP_KNEE) return sample
            val excess = magnitude - SAFETY_CLIP_KNEE
            val headroom = 1f - SAFETY_CLIP_KNEE
            val limited = SAFETY_CLIP_KNEE + headroom * tanh((excess / headroom).toDouble()).toFloat()
            return if (sample >= 0f) limited else -limited
        }
    }
}
