package com.smdaf.app.feature.video.player.engine.media3

import com.smdaf.app.domain.FrameInterpolationMode
import com.smdaf.app.memc.shouldAttachMemcPipeline

internal enum class Media3VideoOutputState {
    NONE,
    TEXTURE_DIRECT,
    SURFACE_DIRECT,
    WAITING_SURFACE_FOR_MEMC,
    MEMC_ACTIVE,
}

internal data class VideoOutputRouteRequest<SV : Any, TV : Any, S : Any>(
    val surfaceView: SV?,
    val textureView: TV?,
    val surfaceHolderSurface: S?,
    val surfaceHolderValid: Boolean,
    val surfaceWidth: Int,
    val surfaceHeight: Int,
    val mode: FrameInterpolationMode,
    val isSdr: Boolean,
    val sourceFps: Float,
    val memcFallbackDisabled: Boolean,
)

/**
 * 与 Android View / ExoPlayer / EGL 解耦的输出绑定操作契约，
 * 供 [Media3VideoOutputRouter] 统一收口并支持纯 JVM 单测验证所有切换顺序与单生产者约束。
 */
internal interface Media3VideoOutputOps<SV : Any, TV : Any, S : Any> {
    fun setVideoSurfaceView(view: SV)
    fun clearVideoSurfaceView(view: SV)
    fun setVideoTextureView(view: TV)
    fun clearVideoTextureView(view: TV)
    fun setVideoSurface(surface: S)
    fun clearVideoSurface(surface: S)

    fun registerSurfaceHolderCallback(view: SV)
    fun unregisterSurfaceHolderCallback()

    fun acquireMemcDecoderSurface(): S?
    fun attachMemcOutputSurface(surface: S, width: Int, height: Int)
    fun resizeMemcOutputSurface(width: Int, height: Int)
    fun detachMemcOutputSurfaceSync()
    fun releaseMemcRenderer()
    fun onMemcInitFailed()
}

/**
 * Media3 单一视频输出路由器：
 * - 显式管理 5 种互斥状态（`NONE / TEXTURE_DIRECT / SURFACE_DIRECT / WAITING_SURFACE_FOR_MEMC / MEMC_ACTIVE`）；
 * - 任何切换结束后严格保证**有且仅有一个有效画面输出**，彻底消除补帧开启但片源为 HDR / ≥48fps / GPU 降级时
 *   从小窗（`TextureView`）返回 `SurfaceView` 未重新绑定播放器的黑屏风险；
 * - 严格按“先断开旧生产者 → 再连接新生产者”顺序执行交接，满足 Android `ANativeWindow` 单生产者约束；
 * - `mode == OFF` 时不注册 `SurfaceHolder.Callback`、不初始化且立即释放 MEMC 渲染器，保持原版直出零开销。
 */
internal class Media3VideoOutputRouter<SV : Any, TV : Any, S : Any>(
    private val ops: Media3VideoOutputOps<SV, TV, S>,
) {
    var state: Media3VideoOutputState = Media3VideoOutputState.NONE
        private set

    private var boundSurfaceView: SV? = null
    private var boundTextureView: TV? = null
    private var boundMemcDecoderSurface: S? = null
    private var boundMemcOutputSurface: S? = null

    val isMemcActive: Boolean
        get() = state == Media3VideoOutputState.MEMC_ACTIVE

    fun reconcile(request: VideoOutputRouteRequest<SV, TV, S>): Media3VideoOutputState {
        val textureView = request.textureView
        val surfaceView = request.surfaceView

        // 1. TextureView 优先（小窗、转场动画、三指缩放态）：始终走原生 TextureView 直出
        if (textureView != null) {
            ops.unregisterSurfaceHolderCallback()
            unbindMemcIfBound()
            unbindSurfaceViewIfBound()
            if (state != Media3VideoOutputState.TEXTURE_DIRECT || boundTextureView !== textureView) {
                unbindTextureViewIfDifferent(textureView)
                ops.setVideoTextureView(textureView)
                boundTextureView = textureView
            }
            state = Media3VideoOutputState.TEXTURE_DIRECT
            if (request.mode == FrameInterpolationMode.OFF) {
                ops.releaseMemcRenderer()
            }
            return state
        }

        // 2. 无任何显示表面
        if (surfaceView == null) {
            ops.unregisterSurfaceHolderCallback()
            unbindMemcIfBound()
            unbindTextureViewIfBound()
            unbindSurfaceViewIfBound()
            state = Media3VideoOutputState.NONE
            if (request.mode == FrameInterpolationMode.OFF) {
                ops.releaseMemcRenderer()
            }
            return state
        }

        // 3. 有 SurfaceView：判断是否需要挂载 MEMC
        val wantsMemc = !request.memcFallbackDisabled &&
            shouldAttachMemcPipeline(
                mode = request.mode,
                useTextureView = false,
                isSdr = request.isSdr,
                sourceFps = request.sourceFps,
            )

        if (!wantsMemc) {
            routeToSurfaceDirect(surfaceView, releaseMemc = request.mode == FrameInterpolationMode.OFF)
            return state
        }

        // 4. 需要 MEMC：先注册 SurfaceHolder.Callback 跟踪表面生命周期
        ops.registerSurfaceHolderCallback(surfaceView)
        val holderSurface = request.surfaceHolderSurface
        val surfaceReady = holderSurface != null &&
            request.surfaceHolderValid &&
            request.surfaceWidth > 0 &&
            request.surfaceHeight > 0

        if (!surfaceReady) {
            // SurfaceView 尚未就绪：保持安全兜底直出并等待 surfaceCreated / surfaceChanged 晋升
            unbindMemcIfBound()
            unbindTextureViewIfBound()
            if (boundSurfaceView !== surfaceView) {
                unbindSurfaceViewIfBound()
                ops.setVideoSurfaceView(surfaceView)
                boundSurfaceView = surfaceView
            }
            state = Media3VideoOutputState.WAITING_SURFACE_FOR_MEMC
            return state
        }

        // 5. SurfaceView 已就绪：尝试获取 MEMC 解码器输入表面，失败则立刻无条件回退到原生 SurfaceView 直出
        val decoderSurface = ops.acquireMemcDecoderSurface()
        if (decoderSurface == null) {
            ops.onMemcInitFailed()
            routeToSurfaceDirect(surfaceView, releaseMemc = false)
            return state
        }

        // 严格遵守 ANativeWindow 单生产者顺序：先断开旧 SurfaceView / TextureView，再连接 MEMC EGL 窗口表面
        unbindTextureViewIfBound()
        unbindSurfaceViewIfBound()

        if (state == Media3VideoOutputState.MEMC_ACTIVE &&
            boundMemcOutputSurface === holderSurface &&
            boundMemcDecoderSurface === decoderSurface
        ) {
            ops.resizeMemcOutputSurface(request.surfaceWidth, request.surfaceHeight)
        } else {
            ops.attachMemcOutputSurface(holderSurface, request.surfaceWidth, request.surfaceHeight)
            boundMemcOutputSurface = holderSurface
            if (boundMemcDecoderSurface !== decoderSurface) {
                boundMemcDecoderSurface?.let(ops::clearVideoSurface)
                ops.setVideoSurface(decoderSurface)
                boundMemcDecoderSurface = decoderSurface
            }
        }
        state = Media3VideoOutputState.MEMC_ACTIVE
        return state
    }

    fun onSurfaceDestroyed() {
        if (state == Media3VideoOutputState.MEMC_ACTIVE) {
            unbindMemcIfBound()
            state = Media3VideoOutputState.WAITING_SURFACE_FOR_MEMC
        }
    }

    fun releaseAll() {
        ops.unregisterSurfaceHolderCallback()
        unbindMemcIfBound()
        unbindTextureViewIfBound()
        unbindSurfaceViewIfBound()
        ops.releaseMemcRenderer()
        state = Media3VideoOutputState.NONE
    }

    private fun routeToSurfaceDirect(surfaceView: SV, releaseMemc: Boolean) {
        if (releaseMemc) {
            ops.unregisterSurfaceHolderCallback()
        }
        unbindMemcIfBound()
        unbindTextureViewIfBound()
        if (releaseMemc) {
            ops.releaseMemcRenderer()
        }
        if (state != Media3VideoOutputState.SURFACE_DIRECT || boundSurfaceView !== surfaceView) {
            if (boundSurfaceView != null && boundSurfaceView !== surfaceView) {
                unbindSurfaceViewIfBound()
            }
            if (boundSurfaceView !== surfaceView) {
                ops.setVideoSurfaceView(surfaceView)
                boundSurfaceView = surfaceView
            }
        }
        state = Media3VideoOutputState.SURFACE_DIRECT
    }

    private fun unbindMemcIfBound() {
        val decoder = boundMemcDecoderSurface
        if (decoder != null) {
            ops.clearVideoSurface(decoder)
            boundMemcDecoderSurface = null
        }
        if (boundMemcOutputSurface != null || state == Media3VideoOutputState.MEMC_ACTIVE) {
            ops.detachMemcOutputSurfaceSync()
            boundMemcOutputSurface = null
        }
    }

    private fun unbindSurfaceViewIfBound() {
        val current = boundSurfaceView ?: return
        ops.clearVideoSurfaceView(current)
        boundSurfaceView = null
    }

    private fun unbindTextureViewIfBound() {
        val current = boundTextureView ?: return
        ops.clearVideoTextureView(current)
        boundTextureView = null
    }

    private fun unbindTextureViewIfDifferent(target: TV) {
        val current = boundTextureView ?: return
        if (current !== target) {
            ops.clearVideoTextureView(current)
            boundTextureView = null
        }
    }
}
