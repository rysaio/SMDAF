package com.smdaf.app.memc

import com.smdaf.app.domain.FrameInterpolationBackend
import com.smdaf.app.domain.FrameInterpolationMode
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 实时 60fps 补帧（MEMC）只读遥测快照：
 * 仅在开启性能调试浮窗时低频刷新，避免常态播放产生额外重组开销。
 */
data class FrameInterpolationTelemetry(
    val active: Boolean = false,
    val backend: FrameInterpolationBackend = FrameInterpolationBackend.OPTICAL_FLOW_GPU,
    val bypassReason: String = "",
    val sourceFps: Float = 0f,
    val outputFps: Float = 0f,
    val flowMs: Float = 0f,
    val warpMs: Float = 0f,
    val sceneCutActive: Boolean = false,
    val flowWidth: Int = 0,
    val flowHeight: Int = 0,
)

data class FlowDimensions(
    val width: Int,
    val height: Int,
    val pyramidLevels: Int,
)

data class FramePairUpdate(
    val pairValid: Boolean,
    val estimatedIntervalNs: Long,
    val sourceFps: Float,
)

const val MEMC_TARGET_OUTPUT_FPS = 60f
const val MEMC_HIGH_FPS_BYPASS_THRESHOLD = 48f
private const val MEMC_SPEED_TOLERANCE = 0.02f
private const val MIN_VALID_DELTA_PTS_NS = 10_000_000L // 100fps
private const val MAX_VALID_DELTA_PTS_NS = 120_000_000L // ~8.3fps
private const val DISCONTINUITY_GAP_NS = 150_000_000L // 150ms
private const val DEFAULT_INTERVAL_NS = 33_333_333L // 30fps
private const val ONE_SECOND_NS = 1_000_000_000L
private const val ALIGN_MULTIPLE = 16
private const val MIN_FLOW_EDGE = 64
private const val BALANCED_MAX_LONG_EDGE = 640
private const val ULTRA_MAX_LONG_EDGE = 960
private const val DEFAULT_TARGET_PYRAMID_LEVELS = 5
private const val MIN_TOP_PYRAMID_EDGE = 4

/**
 * 计算光流金字塔基础分辨率与层数：
 * - `BALANCED`：长边上限 640px；`ULTRA`：长边上限 960px（面向骁龙 8 Gen 5 / Adreno 840）；
 * - 保持源视频纵横比且不放大超过源分辨率，宽高向下对齐至 16 的倍数（最小 64×64）；
 * - `maxPyramidLevels` 允许不同补帧方案定制金字塔深度（如 5 级多尺度 vs 3 级轻量光流），并确保顶层宽高均 ≥ 4px。
 */
fun computeFlowResolution(
    videoWidth: Int,
    videoHeight: Int,
    mode: FrameInterpolationMode,
    maxPyramidLevels: Int = DEFAULT_TARGET_PYRAMID_LEVELS,
): FlowDimensions {
    val safeW = videoWidth.coerceAtLeast(MIN_FLOW_EDGE)
    val safeH = videoHeight.coerceAtLeast(MIN_FLOW_EDGE)
    val maxLongEdge = when (mode) {
        FrameInterpolationMode.ULTRA -> ULTRA_MAX_LONG_EDGE
        FrameInterpolationMode.BALANCED,
        FrameInterpolationMode.OFF,
        -> BALANCED_MAX_LONG_EDGE
    }
    val longEdge = maxOf(safeW, safeH)
    val scale = if (longEdge > maxLongEdge) maxLongEdge.toFloat() / longEdge.toFloat() else 1f
    val rawW = (safeW * scale).roundToInt()
    val rawH = (safeH * scale).roundToInt()
    val alignedW = ((rawW / ALIGN_MULTIPLE) * ALIGN_MULTIPLE).coerceAtLeast(MIN_FLOW_EDGE)
    val alignedH = ((rawH / ALIGN_MULTIPLE) * ALIGN_MULTIPLE).coerceAtLeast(MIN_FLOW_EDGE)

    val cappedMaxLevels = maxPyramidLevels.coerceIn(1, DEFAULT_TARGET_PYRAMID_LEVELS)
    var levels = 1
    var w = alignedW
    var h = alignedH
    while (levels < cappedMaxLevels && (w / 2) >= MIN_TOP_PYRAMID_EDGE && (h / 2) >= MIN_TOP_PYRAMID_EDGE) {
        w /= 2
        h /= 2
        levels += 1
    }
    return FlowDimensions(width = alignedW, height = alignedH, pyramidLevels = levels)
}

/**
 * 判断当前是否应挂载 GPU MEMC 管线（区分“管线挂载”与“管线内直通”）：
 * - 仅在开启补帧、稳态 `SurfaceView`、SDR 动态范围、且源帧率未知或 `< 48fps` 时挂载；
 * - 关闭态、切入小窗/过渡动画（`TextureView`）、HDR10/杜比视界或原生 50/60fps 片源时自动走原生 HWC 直出。
 */
fun shouldAttachMemcPipeline(
    mode: FrameInterpolationMode,
    useTextureView: Boolean,
    isSdr: Boolean,
    sourceFps: Float,
): Boolean {
    if (mode == FrameInterpolationMode.OFF) return false
    if (useTextureView) return false
    if (!isSdr) return false
    if (sourceFps.isFinite() && sourceFps >= MEMC_HIGH_FPS_BYPASS_THRESHOLD) return false
    return true
}

/**
 * 判断运行中的 MEMC 管线当前帧是否应直接零延迟直通（不解绑 Surface，避免黑闪）：
 * 倍速播放（含长按 2x）、暂停、缓冲中或尚无连续有效帧对时直通最新帧。
 */
fun shouldPassthroughFrame(
    playbackSpeed: Float,
    isPlaying: Boolean,
    isBuffering: Boolean,
    hasValidPair: Boolean,
): Boolean = !hasValidPair ||
    !isPlaying ||
    isBuffering ||
    !playbackSpeed.isFinite() ||
    abs(playbackSpeed - 1f) > MEMC_SPEED_TOLERANCE

/**
 * 解析当前补帧未激活时的简短旁路原因，供可选性能浮窗展示。
 */
fun resolveMemcBypassReason(
    mode: FrameInterpolationMode,
    useTextureView: Boolean,
    isSdr: Boolean,
    sourceFps: Float,
    playbackSpeed: Float,
    isPlaying: Boolean,
    isBuffering: Boolean,
): String = when {
    mode == FrameInterpolationMode.OFF -> ""
    useTextureView -> "转场/小窗"
    !isSdr -> "HDR直通"
    sourceFps.isFinite() && sourceFps >= MEMC_HIGH_FPS_BYPASS_THRESHOLD -> "原片高帧率"
    !playbackSpeed.isFinite() || abs(playbackSpeed - 1f) > MEMC_SPEED_TOLERANCE -> "倍速直通"
    isBuffering || !isPlaying -> "缓冲/暂停"
    else -> ""
}

/**
 * 纯 Kotlin 60Hz 帧步进与插值相位计算器（1 源帧前瞻窗口）：
 * - 对 30fps → 60fps 稳定产生 `0.0 / 0.5` 相位；
 * - 对 24fps → 60fps 产生 `0.0 / 0.4 / 0.8 / 0.2 / 0.6` 精确 2.5× 等距相位，彻底消除 3:2 顿挫；
 * - 遇到 Seek / 回跳 / 长时间停顿自动失效帧对或钳位到最新帧并停止空闲重绘。
 */
class MemcFramePacer(
    targetOutputFps: Float = MEMC_TARGET_OUTPUT_FPS,
) {
    val outputPeriodNs: Long = (ONE_SECOND_NS / targetOutputFps.coerceIn(30f, 120f)).toLong()

    private var hasPrevFrame = false
    private var prevPtsNs: Long = 0L
    private var currPtsNs: Long = 0L
    private var currArrivalNs: Long = 0L
    private var estimatedIntervalNs: Long = DEFAULT_INTERVAL_NS
    private var hasValidPair: Boolean = false
    private var lastEmitVsyncNs: Long = Long.MIN_VALUE
    private var stalled: Boolean = false

    val isPairValid: Boolean get() = hasValidPair
    val isStalled: Boolean get() = stalled
    val currentEstimatedIntervalNs: Long get() = estimatedIntervalNs
    val estimatedSourceFps: Float
        get() = if (estimatedIntervalNs > 0L) {
            (ONE_SECOND_NS.toDouble() / estimatedIntervalNs.toDouble()).toFloat()
        } else {
            0f
        }

    fun reset() {
        hasPrevFrame = false
        prevPtsNs = 0L
        currPtsNs = 0L
        currArrivalNs = 0L
        estimatedIntervalNs = DEFAULT_INTERVAL_NS
        hasValidPair = false
        lastEmitVsyncNs = Long.MIN_VALUE
        stalled = false
    }

    fun onNewSourceFrame(
        ptsNs: Long,
        arrivalNs: Long,
        hintSourceFps: Float = 0f,
    ): FramePairUpdate {
        stalled = false
        if (!hasPrevFrame) {
            hasPrevFrame = true
            prevPtsNs = ptsNs
            currPtsNs = ptsNs
            currArrivalNs = arrivalNs
            estimatedIntervalNs = intervalFromHint(hintSourceFps)
            hasValidPair = false
            return FramePairUpdate(
                pairValid = false,
                estimatedIntervalNs = estimatedIntervalNs,
                sourceFps = estimatedSourceFps,
            )
        }

        val deltaPtsNs = ptsNs - currPtsNs
        prevPtsNs = currPtsNs
        currPtsNs = ptsNs
        currArrivalNs = arrivalNs

        if (deltaPtsNs <= 0L || deltaPtsNs > DISCONTINUITY_GAP_NS) {
            hasValidPair = false
            if (hintSourceFps.isFinite() && hintSourceFps > 5f) {
                estimatedIntervalNs = intervalFromHint(hintSourceFps)
            }
        } else {
            hasValidPair = true
            if (deltaPtsNs in MIN_VALID_DELTA_PTS_NS..MAX_VALID_DELTA_PTS_NS) {
                estimatedIntervalNs = (estimatedIntervalNs * 0.75 + deltaPtsNs * 0.25).toLong()
                    .coerceIn(MIN_VALID_DELTA_PTS_NS, MAX_VALID_DELTA_PTS_NS)
            }
        }

        return FramePairUpdate(
            pairValid = hasValidPair,
            estimatedIntervalNs = estimatedIntervalNs,
            sourceFps = estimatedSourceFps,
        )
    }

    fun computeAlpha(nowNs: Long): Float {
        if (!hasValidPair || estimatedIntervalNs <= 0L) return 1f
        val elapsedNs = (nowNs - currArrivalNs).coerceAtLeast(0L)
        val stallLimitNs = (estimatedIntervalNs * 1.6).toLong()
        if (elapsedNs >= stallLimitNs) {
            stalled = true
            return 1f
        }
        stalled = false
        return (elapsedNs.toDouble() / estimatedIntervalNs.toDouble()).toFloat().coerceIn(0f, 1f)
    }

    fun shouldEmitOnVsync(vsyncTimeNs: Long): Boolean {
        if (lastEmitVsyncNs == Long.MIN_VALUE || vsyncTimeNs < lastEmitVsyncNs) {
            lastEmitVsyncNs = vsyncTimeNs
            return true
        }
        val elapsed = vsyncTimeNs - lastEmitVsyncNs
        val minStepNs = (outputPeriodNs * 0.80).toLong()
        if (elapsed >= minStepNs) {
            lastEmitVsyncNs = vsyncTimeNs
            return true
        }
        return false
    }

    private fun intervalFromHint(hintSourceFps: Float): Long =
        if (hintSourceFps.isFinite() && hintSourceFps in 8f..100f) {
            (ONE_SECOND_NS.toDouble() / hintSourceFps.toDouble()).toLong()
                .coerceIn(MIN_VALID_DELTA_PTS_NS, MAX_VALID_DELTA_PTS_NS)
        } else {
            DEFAULT_INTERVAL_NS
        }
}
