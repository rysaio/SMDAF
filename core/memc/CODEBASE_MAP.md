# core/memc MAP
src: `core/memc/src/main/java/com/smdaf/app/memc/`（包名 `com.smdaf.app.memc`）

独立 GPU 实时 60fps 补帧（MEMC）模块，零业务/Media3/Compose 依赖，仅依赖 `:core:model`：
- `MemcPolicy`：挂载/旁路判定、光流分辨率对齐、`MemcFramePacer`（60Hz VSync 与 24/30fps 相位步进）、`FrameInterpolationTelemetry`
- `MotionFlowEstimator`：可插拔光流估算器契约
- `FrameInterpolationBackendRegistry`：多补帧方案工厂注册表（支持设置内热切换与后续扩展新方案）
- `GlslMemcShaders`：GLES 3.1/3.2 Compute & Fragment 着色器（金字塔、硬切检测、双向光流、双边平滑/遮挡掩码、对称 Warp）
- `OpticalFlowMotionEstimator`：内置 `OPTICAL_FLOW_GPU`（5 级多尺度）与 `FAST_BLOCK_GPU`（3 级轻量）两套 GPU 光流方案
- `MemcEglRenderer`：独立高优先级 GL 线程、零拷贝 `SurfaceTexture -> SurfaceView` 管线与同步解绑保护
