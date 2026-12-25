package com.smdaf.app.memc

import com.smdaf.app.domain.FrameInterpolationBackend
import com.smdaf.app.domain.FrameInterpolationMode

data class MotionEstimateMetrics(
    /** CPU 端提交光流 Compute Shader 耗时（毫秒），不含 GPU 异步执行时间。 */
    val flowDispatchMs: Float = 0f,
)

/**
 * 可插拔运动光流估算器契约：
 * - 不同补帧方案（GPU 多尺度双向光流、GPU 轻量光流，以及未来扩展的 NPU QNN / RIFE / Vulkan 方案）
 *   均实现此契约并通过 [FrameInterpolationBackendRegistry] 注册，即可在设置页内实时切换。
 */
interface MotionFlowEstimator {
    val backend: FrameInterpolationBackend
    val flowWidth: Int
    val flowHeight: Int
    val flowTextureId: Int
    val occlusionTextureId: Int
    val sceneMetaTextureId: Int

    fun ensureConfigured(
        videoWidth: Int,
        videoHeight: Int,
        mode: FrameInterpolationMode,
    ): Boolean

    fun onFramePair(
        prevFrameTexId: Int,
        currFrameTexId: Int,
        isFirstFrame: Boolean,
    ): MotionEstimateMetrics

    fun resetHistory()

    fun release()
}
