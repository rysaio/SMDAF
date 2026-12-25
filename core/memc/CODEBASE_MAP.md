# core/memc MAP
src: `core/memc/src/main/java/com/smdaf/app/memc/`（包名 `com.smdaf.app.memc`）

独立 GPU 实时 60fps 补帧（MEMC）模块：
- `MemcPolicy`：直通策略、光流分辨率、帧步进、历史同步和持续掉帧检测
- `GlslMemcShaders`：GLES 3.1 计算着色器与画面合成
- `OpticalFlowMotionEstimator`：五级双向光流，长边上限 1024，支持遮挡和切镜检测
- `MemcEglRenderer`：独立高优先级 GL 线程、零拷贝 `SurfaceTexture -> SurfaceView` 管线与同步解绑保护
