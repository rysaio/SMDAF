package com.smdaf.app.memc

import com.smdaf.app.domain.FrameInterpolationBackend
import com.smdaf.app.domain.FrameInterpolationMode
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 实时 60fps 补帧（MEMC）只读遥测快照：
 * 仅在开启性能调试浮窗时低频刷新，避免常态播放产生额外重组开销。
 * - `flowDispatchMs`：CPU 端光流 Compute Shader 提交耗时（不含 GPU 异步执行时间）；
 * - `presentMs`：合成提交与 `eglSwapBuffers` 呈现耗时。
 */
data class FrameInterpolationTelemetry(
    val active: Boolean = false,
    val backend: FrameInterpolationBackend = FrameInterpolationBackend.OPTICAL_FLOW_GPU,
    val bypassReason: String = "",
    val sourceFps: Float = 0f,
    val outputFps: Float = 0f,
    val flowDispatchMs: Float = 0f,
    val presentMs: Float = 0f,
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

enum class MemcFrameAction {
    /** 当前处于倍速/暂停/缓冲直通态，仅展示最新原帧并清空历史状态。 */
    PASSTHROUGH_ONLY,

    /** 首帧、恢复 1× 后第 1 帧、切档/切方案后第 1 帧或 Seek 后首帧：预热金字塔但仍直通不插帧。 */
    WARM_FIRST_FRAME,

    /** 已具备连续一致的前后两帧：执行光流估算，成功后方可进入插帧。 */
    ESTIMATE_AND_INTERPOLATE,
}

const val MEMC_TARGET_OUTPUT_FPS = 60f
const val MEMC_HIGH_FPS_BYPASS_THRESHOLD = 48f
private const val MEMC_SPEED_TOLERANCE = 0.02f
private const val MIN_VALID_DELTA_PTS_NS = 10_000_000L // 100fps
private const val MAX_VALID_DELTA_PTS_NS = 120_000_000L // ~8.3fps
private const val DISCONTINUITY_GAP_NS = 150_000_000L // 150ms
private const val DEFAULT_INTERVAL_NS = 33_333_333L // 30fps
private const val DEFAULT_VSYNC_PERIOD_NS = 8_333_333L // 120Hz 初始估计
private const val MIN_VSYNC_PERIOD_NS = 4_000_000L // 250Hz
private const val MAX_VSYNC_PERIOD_NS = 25_000_000L // 40Hz
private const val VSYNC_STALL_RESET_NS = 100_000_000L // 100ms
private const val ONE_SECOND_NS = 1_000_000_000L
private const val ALIGN_MULTIPLE = 16
private const val MIN_FLOW_EDGE = 64
private const val BALANCED_MAX_LONG_EDGE = 640
private const val ULTRA_MAX_LONG_EDGE = 960
private const val DEFAULT_TARGET_PYRAMID_LEVELS = 5
private const val MIN_TOP_PYRAMID_EDGE = 4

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
 * 纯 Kotlin 60Hz 累计目标时间步进与插值相位计算器（1 源帧前瞻窗口）：
 * - 按累计目标时间戳 `nextTargetEmitNs += outputPeriodNs` 保留亚 VSync 余量，
 *   在 60Hz / 90Hz / 120Hz / 144Hz 及动态刷新率切换下长期平均均严格稳定在 ~60.0fps；
 * - 对 30fps → 60fps 稳定产生 `0.0 / 0.5` 相位，对 24fps → 60fps 产生 `0.0 / 0.4 / 0.8 / 0.2 / 0.6` 等距相位；
 * - 遇到 Seek / 回跳 / 长时间停顿自动失效帧对或钳位到最新帧并停止空闲重绘。
 */
class MemcFramePacer(
    targetOutputFps: Float = MEMC_TARGET_OUTPUT_FPS,
) {
    val outputPeriodNs: Long = (ONE_SECOND_NS.toDouble() / targetOutputFps.coerceIn(30f, 120f).toDouble()).toLong()

    private var hasPrevFrame = false
    private var prevPtsNs: Long = 0L
    private var currPtsNs: Long = 0L
    private var currArrivalNs: Long = 0L
    private var estimatedIntervalNs: Long = DEFAULT_INTERVAL_NS
    private var hasValidPair: Boolean = false
    private var lastVsyncNs: Long = Long.MIN_VALUE
    private var nextTargetEmitNs: Long = Long.MIN_VALUE
    private var estimatedVsyncPeriodNs: Long = DEFAULT_VSYNC_PERIOD_NS
    private var stalled: Boolean = false

    val isPairValid: Boolean get() = hasValidPair
    val isStalled: Boolean get() = stalled
    val currentEstimatedIntervalNs: Long get() = estimatedIntervalNs
    val currentVsyncPeriodNs: Long get() = estimatedVsyncPeriodNs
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
        lastVsyncNs = Long.MIN_VALUE
        nextTargetEmitNs = Long.MIN_VALUE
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

    /**
     * 基于累计目标时间戳的最近 VSync 调度（保留帧间余量）：
     * - 60Hz：每 VSync 出帧（60.0fps）；
     * - 120Hz：每 2 VSync 出帧（60.0fps）；
     * - 90Hz：按 2/3 节奏出帧（60.0fps）；
     * - 144Hz：按 5/12 节奏出帧（60.0fps）；
     * - 动态刷新率切换时即时更新 `estimatedVsyncPeriodNs`，保持长期均值接近 60fps。
     */
    fun shouldEmitOnVsync(vsyncTimeNs: Long): Boolean {
        val prevVsync = lastVsyncNs
        lastVsyncNs = vsyncTimeNs
        if (prevVsync != Long.MIN_VALUE && vsyncTimeNs > prevVsync) {
            val delta = vsyncTimeNs - prevVsync
            if (delta in MIN_VSYNC_PERIOD_NS..MAX_VSYNC_PERIOD_NS) {
                estimatedVsyncPeriodNs = delta
            }
        }

        if (nextTargetEmitNs == Long.MIN_VALUE ||
            (prevVsync != Long.MIN_VALUE && (vsyncTimeNs < prevVsync || (vsyncTimeNs - prevVsync) > VSYNC_STALL_RESET_NS))
        ) {
            nextTargetEmitNs = vsyncTimeNs + outputPeriodNs
            return true
        }

        val halfVsync = estimatedVsyncPeriodNs / 2L
        if (vsyncTimeNs >= nextTargetEmitNs - halfVsync) {
            nextTargetEmitNs += outputPeriodNs
            // 若发生卡顿导致累计目标严重落后当前时间，重同步避免连续突刺
            if (nextTargetEmitNs < vsyncTimeNs - outputPeriodNs) {
                nextTargetEmitNs = vsyncTimeNs + outputPeriodNs
            }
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

/**
 * 统一管理直通（如长按 2×、暂停、缓冲）、档位/方案切换与光流历史帧一致性的纯 Kotlin 协调器：
 * - 任何进入/退出直通态、档位切换（BALANCED ↔ ULTRA）或方案切换均原子失效 `pacer` 与光流就绪态；
 * - 确保插帧阶段使用的 `(prevFrame, currFrame)` 与光流估算所用前后帧 100% 一致，杜绝错帧扭曲。
 */
class MemcTemporalSyncController(
    val pacer: MemcFramePacer = MemcFramePacer(MEMC_TARGET_OUTPUT_FPS),
) {
    private var hasWarmedFirstFrame: Boolean = false
    private var flowReadyForCurrentPair: Boolean = false
    private var wasInPassthrough: Boolean = false

    val isInterpolationReady: Boolean
        get() = flowReadyForCurrentPair && pacer.isPairValid

    fun invalidateAll() {
        pacer.reset()
        hasWarmedFirstFrame = false
        flowReadyForCurrentPair = false
    }

    /**
     * 响应运行参数变更（档位/方案切换、倍速、播放/缓冲态切换）。
     * 返回 `true` 表示调用方必须同步调用 `estimator.resetHistory()`。
     */
    fun onRuntimeConfigChanged(
        modeChanged: Boolean,
        backendChanged: Boolean,
        playbackSpeed: Float,
        isPlaying: Boolean,
        isBuffering: Boolean,
    ): Boolean {
        val inPassthroughNow = shouldPassthroughFrame(
            playbackSpeed = playbackSpeed,
            isPlaying = isPlaying,
            isBuffering = isBuffering,
            hasValidPair = true,
        )
        val passthroughTransition = inPassthroughNow != wasInPassthrough
        wasInPassthrough = inPassthroughNow

        if (modeChanged || backendChanged || passthroughTransition || inPassthroughNow) {
            invalidateAll()
            return true
        }
        return false
    }

    /**
     * 新解码帧到达时决定本帧处理动作：
     * - 直通态（如 2× 倍速）：强制失效历史，返回 `PASSTHROUGH_ONLY`；
     * - 恢复 1× 或切档后的第 1 帧：返回 `WARM_FIRST_FRAME`（仅预热金字塔，仍直通）；
     * - 连续第 2 帧起：返回 `ESTIMATE_AND_INTERPOLATE`，由调用方算完光流后调用 [markFlowReady]。
     */
    fun onNewSourceFrame(
        ptsNs: Long,
        arrivalNs: Long,
        hintSourceFps: Float,
        playbackSpeed: Float,
        isPlaying: Boolean,
        isBuffering: Boolean,
    ): MemcFrameAction {
        val inPassthroughNow = shouldPassthroughFrame(
            playbackSpeed = playbackSpeed,
            isPlaying = isPlaying,
            isBuffering = isBuffering,
            hasValidPair = true,
        )
        if (inPassthroughNow) {
            wasInPassthrough = true
            invalidateAll()
            return MemcFrameAction.PASSTHROUGH_ONLY
        }
        wasInPassthrough = false

        val update = pacer.onNewSourceFrame(
            ptsNs = ptsNs,
            arrivalNs = arrivalNs,
            hintSourceFps = hintSourceFps,
        )
        flowReadyForCurrentPair = false
        if (!update.pairValid || !hasWarmedFirstFrame) {
            hasWarmedFirstFrame = true
            return MemcFrameAction.WARM_FIRST_FRAME
        }
        return MemcFrameAction.ESTIMATE_AND_INTERPOLATE
    }

    fun markFlowReady() {
        if (pacer.isPairValid && hasWarmedFirstFrame) {
            flowReadyForCurrentPair = true
        }
    }

    fun canInterpolateNow(
        playbackSpeed: Float,
        isPlaying: Boolean,
        isBuffering: Boolean,
    ): Boolean = flowReadyForCurrentPair &&
        pacer.isPairValid &&
        !shouldPassthroughFrame(
            playbackSpeed = playbackSpeed,
            isPlaying = isPlaying,
            isBuffering = isBuffering,
            hasValidPair = true,
        )
}
