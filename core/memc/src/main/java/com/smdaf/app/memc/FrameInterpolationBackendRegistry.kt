package com.smdaf.app.memc

import com.smdaf.app.domain.FrameInterpolationBackend
import java.util.concurrent.ConcurrentHashMap

typealias MotionFlowEstimatorFactory = () -> MotionFlowEstimator

/**
 * 补帧方案注册中心：
 * - 内置两套开箱即用的 GPU 光流方案（`OPTICAL_FLOW_GPU` / `FAST_BLOCK_GPU`）；
 * - 支持在运行期通过 [register] 注入或覆盖新方案实现（如未来接入 Hexagon NPU / RIFE-lite），
 *   配合设置页 [FrameInterpolationBackend] 即可零改播放链路完成方案切换。
 */
object FrameInterpolationBackendRegistry {
    private val factories = ConcurrentHashMap<FrameInterpolationBackend, MotionFlowEstimatorFactory>().apply {
        put(FrameInterpolationBackend.OPTICAL_FLOW_GPU) {
            OpticalFlowMotionEstimator(OpticalFlowProfile.FULL_MULTISCALE)
        }
        put(FrameInterpolationBackend.FAST_BLOCK_GPU) {
            OpticalFlowMotionEstimator(OpticalFlowProfile.FAST_LIGHTWEIGHT)
        }
    }

    fun register(backend: FrameInterpolationBackend, factory: MotionFlowEstimatorFactory) {
        factories[backend] = factory
    }

    fun create(backend: FrameInterpolationBackend): MotionFlowEstimator {
        val factory = factories[backend]
            ?: factories[FrameInterpolationBackend.OPTICAL_FLOW_GPU]
            ?: error("No MotionFlowEstimator registered for $backend")
        return factory()
    }

    fun supportedBackends(): List<FrameInterpolationBackend> =
        FrameInterpolationBackend.entries.filter { factories.containsKey(it) }
}
