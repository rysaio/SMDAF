package com.smdaf.app.feature.video.player.stream

import com.smdaf.app.data.bilibili.PlaybackLoudness
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * ITU-R BS.1770-4 / EBU R128 K 加权门控积分响度估算器（纯 Kotlin，双内核共用）：
 * - K 加权双二阶滤波器（高频搁架 + 38Hz RLB 高通）仅作用于侧链测量，绝不修改原始音频频响与相位；
 * - 结合绝对静音门控（-50 LUFS）与 -10 LU 相对门控，忽略静音底噪与片内轻声气口，保留视频内部自然动态；
 * - 输出纯线性增益与对应 dB 值，配合峰值余量上限避免削波失真，
 *   最大限度缩小不同视频间音量差距而不劣化音质。
 */
internal class LoudnessEstimator(
    private val targetLufs: Double = TARGET_LUFS,
    private val minGainDb: Double = MIN_GAIN_DB,
    private val maxGain: Float = MAX_GAIN,
    private val frameWindowMs: Long = FRAME_WINDOW_MS,
) {
    private val minGain = dbToLinear(minGainDb)
    private var sampleRate: Int = 48_000
    private var channelCount: Int = 2
    private var windowFrames: Int = computeWindowFrames(sampleRate, frameWindowMs)

    // Stage 1: ITU-R BS.1770 高频搁架预滤波系数；Stage 2: RLB 高通系数
    private var s1b0 = 1.0
    private var s1b1 = 0.0
    private var s1b2 = 0.0
    private var s1a1 = 0.0
    private var s1a2 = 0.0

    private var s2b0 = 1.0
    private var s2b1 = 0.0
    private var s2b2 = 0.0
    private var s2a1 = 0.0
    private var s2a2 = 0.0

    // 每声道独立 Direct Form II Transposed 状态，上限 8 声道（7.1）
    private var s1z1 = DoubleArray(MAX_CHANNELS)
    private var s1z2 = DoubleArray(MAX_CHANNELS)
    private var s2z1 = DoubleArray(MAX_CHANNELS)
    private var s2z2 = DoubleArray(MAX_CHANNELS)

    private var windowEnergySum: Double = 0.0
    private var windowFrameCount: Int = 0
    private var currentFrameChannelSum: Double = 0.0
    private var currentChannelIndex: Int = 0

    private var integratedEnergy: Double = 0.0
    private var activeBlockCount: Int = 0
    private var seededByMetadata: Boolean = false
    private var bootstrapDone: Boolean = false
    private var measuredPeak: Float = 0f
    private var computedGain: Float = DEFAULT_PRE_GAIN.coerceIn(minGain, maxGain)

    val activeBlocks: Int
        get() = activeBlockCount

    val isSeededByMetadata: Boolean
        get() = seededByMetadata

    val measuredBlocks: Int
        get() = activeBlockCount - if (seededByMetadata) SEEDED_INITIAL_BLOCKS else 0

    val targetGain: Float
        get() = computedGain

    val peakAmplitude: Float
        get() = measuredPeak

    val integratedLufs: Double?
        get() = if (activeBlockCount > 0 && integratedEnergy > 1e-12) {
            energyToLufs(integratedEnergy)
        } else {
            null
        }

    init {
        configure(sampleRate = 48_000, channelCount = 2)
    }

    fun configure(sampleRate: Int, channelCount: Int) {
        val safeRate = sampleRate.coerceIn(8_000, 384_000)
        val safeChannels = channelCount.coerceIn(1, MAX_CHANNELS)
        val changed = this.sampleRate != safeRate || this.channelCount != safeChannels
        this.sampleRate = safeRate
        this.channelCount = safeChannels
        this.windowFrames = computeWindowFrames(safeRate, frameWindowMs)
        updateBiquadCoefficients(safeRate.toDouble())
        if (changed) {
            clearFilterState()
            currentFrameChannelSum = 0.0
            currentChannelIndex = 0
            windowEnergySum = 0.0
            windowFrameCount = 0
        }
    }

    fun reset() {
        clearFilterState()
        windowEnergySum = 0.0
        windowFrameCount = 0
        currentFrameChannelSum = 0.0
        currentChannelIndex = 0
        integratedEnergy = 0.0
        activeBlockCount = 0
        seededByMetadata = false
        bootstrapDone = false
        measuredPeak = 0f
        computedGain = DEFAULT_PRE_GAIN.coerceIn(minGain, maxGain)
    }

    fun seedFromMetadata(loudness: PlaybackLoudness?) {
        reset()
        val measured = loudness?.measuredLoudnessLufs?.takeIf { it.isValidMeasuredLufs() } ?: return
        seededByMetadata = true
        integratedEnergy = lufsToEnergy(measured)
        activeBlockCount = SEEDED_INITIAL_BLOCKS
        computedGain = gainForLufs(measured)
        loudness.measuredTruePeakDbtp?.takeIf { it.isFinite() && it > -40.0 }?.let {
            measuredPeak = dbToLinear(it).coerceAtLeast(0f)
        }
    }

    fun flushWindow() {
        clearFilterState()
        currentFrameChannelSum = 0.0
        currentChannelIndex = 0
        windowEnergySum = 0.0
        windowFrameCount = 0
    }

    /** 每个交错帧仅在最后一个声道返回 K 加权能量，供输出前的短窗测量复用。 */
    fun observeInterleavedSample(sample: Double): Double {
        val absVal = abs(sample).toFloat()
        if (absVal > measuredPeak) measuredPeak = absVal

        val ch = currentChannelIndex
        val weighted = filterSample(ch, sample)
        val weight = channelWeight(ch, channelCount)
        currentFrameChannelSum += weighted * weighted * weight
        currentChannelIndex += 1
        if (currentChannelIndex >= channelCount) {
            currentChannelIndex = 0
            // 归一化单声道使其与双声道对称（单声道播放到双耳等价于 2 声道能量之和）
            val frameEnergy = if (channelCount == 1) currentFrameChannelSum * 2.0 else currentFrameChannelSum
            currentFrameChannelSum = 0.0
            windowEnergySum += frameEnergy
            windowFrameCount += 1
            if (activeBlockCount == 0 && !seededByMetadata && !bootstrapDone &&
                windowFrameCount >= (windowFrames / 5).coerceAtLeast(64)
            ) {
                val earlyLufs = energyToLufs(windowEnergySum / windowFrameCount)
                if (earlyLufs < ABS_GATE_LUFS) {
                    windowEnergySum = 0.0
                    windowFrameCount = 0
                    return frameEnergy
                }
                bootstrapDone = true
                computedGain = gainForLufs(earlyLufs)
            }
            if (windowFrameCount >= windowFrames) {
                val blockEnergy = windowEnergySum / windowFrameCount
                windowEnergySum = 0.0
                windowFrameCount = 0
                observeLoudnessBlock(blockEnergy)
            }
            return frameEnergy
        }
        return 0.0
    }

    private fun gainForLufs(lufs: Double): Float =
        dbToLinear((targetLufs - lufs).coerceIn(minGainDb, MAX_GAIN_DB)).coerceAtMost(maxGain)

    /** 直接馈入单窗平均能量（用于纯逻辑单测或外部窗聚合）。 */
    fun observeLoudnessBlock(blockEnergy: Double) {
        if (!blockEnergy.isFinite() || blockEnergy <= 1e-12) return
        val blockLufs = energyToLufs(blockEnergy)
        if (seededByMetadata && measuredBlocks < CALIBRATION_BLOCKS && blockEnergy > integratedEnergy * 4.0) {
            seededByMetadata = false
            activeBlockCount = 0
        }
        if (blockLufs < ABS_GATE_LUFS) {
            // 绝对静音门控：跳过静音段与底噪，绝不拉高空场噪声
            return
        }
        if (activeBlockCount >= 2 && integratedEnergy > 1e-12) {
            val currentLufs = energyToLufs(integratedEnergy)
            if (blockLufs < currentLufs + REL_GATE_LU) {
                // -10 LU 相对门控：忽略片内轻声对白/气口，保留视频内部原有轻重对比
                return
            }
        }
        activeBlockCount += 1
        val weight = activeBlockCount.coerceAtMost(MAX_INTEGRATION_BLOCKS)
        integratedEnergy += (blockEnergy - integratedEnergy) / weight

        val nextLufs = energyToLufs(integratedEnergy)
        val candidateGain = gainForLufs(nextLufs)
        if (activeBlockCount <= CALIBRATION_BLOCKS) {
            computedGain = candidateGain
        } else {
            val relativeDiff = abs(candidateGain - computedGain) / computedGain.coerceAtLeast(0.01f)
            if (relativeDiff >= STEADY_DEADBAND_RATIO) {
                computedGain = candidateGain
            }
        }
    }

    /**
     * 计算带峰值余量保护的静态增益（dB），供 libmpv `volume-gain` 一次性无损施加：
     * 避免对高动态音频施加重度削波，确保 `measuredPeak * gain <= ceiling`。
     */
    fun safeStaticGainDb(ceiling: Float = STATIC_PEAK_CEILING): Double =
        if (activeBlockCount == 0) 0.0 else peakSafeGainDb(computedGain, measuredPeak, ceiling, minGain)

    private fun filterSample(ch: Int, x: Double): Double {
        // Stage 1: High-shelf pre-filter
        val y1 = s1b0 * x + s1z1[ch]
        s1z1[ch] = s1b1 * x - s1a1 * y1 + s1z2[ch]
        s1z2[ch] = s1b2 * x - s1a2 * y1
        // Stage 2: RLB high-pass filter
        val y2 = s2b0 * y1 + s2z1[ch]
        s2z1[ch] = s2b1 * y1 - s2a1 * y2 + s2z2[ch]
        s2z2[ch] = s2b2 * y1 - s2a2 * y2
        return y2
    }

    private fun clearFilterState() {
        s1z1.fill(0.0)
        s1z2.fill(0.0)
        s2z1.fill(0.0)
        s2z2.fill(0.0)
    }

    private fun updateBiquadCoefficients(fs: Double) {
        // ITU-R BS.1770-4 Stage 1 (pre-filter high-shelf)
        val f0Shelf = 1681.974450955533
        val gainDbShelf = 3.999843853973347
        val qShelf = 0.7071752369554196
        val k1 = tan(PI * f0Shelf / fs)
        val vh = 10.0.pow(gainDbShelf / 20.0)
        val vb = vh.pow(0.4996667741545416)
        val a01 = 1.0 + k1 / qShelf + k1 * k1
        s1b0 = (vh + vb * k1 / qShelf + k1 * k1) / a01
        s1b1 = 2.0 * (k1 * k1 - vh) / a01
        s1b2 = (vh - vb * k1 / qShelf + k1 * k1) / a01
        s1a1 = 2.0 * (k1 * k1 - 1.0) / a01
        s1a2 = (1.0 - k1 / qShelf + k1 * k1) / a01

        // ITU-R BS.1770-4 Stage 2 (RLB high-pass)
        val f0Hp = 38.13547087602444
        val qHp = 0.5003270373238773
        val k2 = tan(PI * f0Hp / fs)
        val a02 = 1.0 + k2 / qHp + k2 * k2
        s2b0 = 1.0 / a02
        s2b1 = -2.0 / a02
        s2b2 = 1.0 / a02
        s2a1 = 2.0 * (k2 * k2 - 1.0) / a02
        s2a2 = (1.0 - k2 / qHp + k2 * k2) / a02
    }

    companion object {
        const val TARGET_LUFS = -16.0
        const val DEFAULT_PRE_GAIN_DB = -12.0
        val DEFAULT_PRE_GAIN: Float = dbToLinear(DEFAULT_PRE_GAIN_DB)
        const val MIN_VALID_MEASURED_LUFS = -60.0
        const val MAX_VALID_MEASURED_LUFS = -0.5
        const val ABS_GATE_LUFS = -50.0
        const val REL_GATE_LU = -10.0
        const val MIN_GAIN_DB = -12.0
        const val MAX_GAIN_DB = 9.0
        const val MIN_GAIN = 0.25f
        const val MAX_GAIN = 2.82f
        const val STATIC_PEAK_CEILING = 0.96f
        const val FRAME_WINDOW_MS = 200L
        const val CALIBRATION_BLOCKS = 8
        const val SEEDED_INITIAL_BLOCKS = 24
        const val MAX_INTEGRATION_BLOCKS = 180
        const val STEADY_DEADBAND_RATIO = 0.06f
        private const val MAX_CHANNELS = 8

        private fun Double.isValidMeasuredLufs(): Boolean =
            isFinite() && this in MIN_VALID_MEASURED_LUFS..MAX_VALID_MEASURED_LUFS

        private fun peakSafeGainDb(
            rawGain: Float,
            peakLinear: Float,
            ceiling: Float = STATIC_PEAK_CEILING,
            floorGain: Float = MIN_GAIN,
        ): Double {
            val gain = if (peakLinear > 0.01f) minOf(rawGain, (ceiling / peakLinear).coerceAtLeast(floorGain)) else rawGain
            val db = linearToDb(gain)
            return if (abs(db) < 0.35) 0.0 else db.coerceIn(MIN_GAIN_DB, MAX_GAIN_DB)
        }

        fun energyToLufs(energy: Double): Double =
            -0.691 + 10.0 * log10(energy.coerceAtLeast(1e-12))

        fun lufsToEnergy(lufs: Double): Double =
            10.0.pow((lufs + 0.691) / 10.0)

        fun computeStaticGainDbFromMetadata(
            loudness: PlaybackLoudness,
            targetLufs: Double = TARGET_LUFS,
            ceiling: Float = STATIC_PEAK_CEILING,
        ): Double? {
            val measured = loudness.measuredLoudnessLufs.takeIf { it.isValidMeasuredLufs() } ?: return null
            val gain = dbToLinear((targetLufs - measured).coerceIn(MIN_GAIN_DB, MAX_GAIN_DB)).coerceIn(MIN_GAIN, MAX_GAIN)
            val peak = loudness.measuredTruePeakDbtp?.takeIf { it.isFinite() && it > -40.0 }?.let(::dbToLinear) ?: 0f
            return peakSafeGainDb(gain, peak, ceiling)
        }

        fun dbToLinear(db: Double): Float =
            10.0.pow(db / 20.0).toFloat()

        fun linearToDb(linear: Float): Double =
            20.0 * log10(linear.coerceAtLeast(1e-6f).toDouble())

        private fun computeWindowFrames(sampleRate: Int, windowMs: Long): Int =
            ((sampleRate.toLong() * windowMs) / 1000L).toInt().coerceAtLeast(64)

        private fun channelWeight(ch: Int, totalChannels: Int): Double = when {
            totalChannels >= 5 && ch == 3 -> 0.0 // LFE 通道不计入 ITU-R BS.1770 响度
            totalChannels >= 5 && (ch == 4 || ch == 5) -> 1.41
            else -> 1.0
        }
    }
}
