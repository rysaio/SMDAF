package com.smdaf.app.feature.video.player.engine.media3

import com.smdaf.app.domain.FrameInterpolationMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Media3VideoOutputRouterTest {

    private class FakeOutputOps(
        var decoderSurfaceToProvide: String? = "decoder-surface",
    ) : Media3VideoOutputOps<String, String, String> {
        val log = mutableListOf<String>()
        var activePlayerSurfaceView: String? = null
        var activePlayerTextureView: String? = null
        var activePlayerDecoderSurface: String? = null
        var activeMemcOutputSurface: String? = null
        var registeredHolderView: String? = null
        var releaseMemcCalls = 0
        var memcInitFailedCalls = 0

        override fun setVideoSurfaceView(view: String) {
            log += "setVideoSurfaceView($view)"
            activePlayerSurfaceView = view
        }

        override fun clearVideoSurfaceView(view: String) {
            log += "clearVideoSurfaceView($view)"
            if (activePlayerSurfaceView == view) activePlayerSurfaceView = null
        }

        override fun setVideoTextureView(view: String) {
            log += "setVideoTextureView($view)"
            activePlayerTextureView = view
        }

        override fun clearVideoTextureView(view: String) {
            log += "clearVideoTextureView($view)"
            if (activePlayerTextureView == view) activePlayerTextureView = null
        }

        override fun setVideoSurface(surface: String) {
            log += "setVideoSurface($surface)"
            activePlayerDecoderSurface = surface
        }

        override fun clearVideoSurface(surface: String) {
            log += "clearVideoSurface($surface)"
            if (activePlayerDecoderSurface == surface) activePlayerDecoderSurface = null
        }

        override fun registerSurfaceHolderCallback(view: String) {
            registeredHolderView = view
        }

        override fun unregisterSurfaceHolderCallback() {
            registeredHolderView = null
        }

        override fun acquireMemcDecoderSurface(): String? {
            log += "acquireMemcDecoderSurface"
            return decoderSurfaceToProvide
        }

        override fun attachMemcOutputSurface(surface: String, width: Int, height: Int) {
            log += "attachMemcOutputSurface($surface,${width}x$height)"
            activeMemcOutputSurface = surface
        }

        override fun resizeMemcOutputSurface(width: Int, height: Int) {
            log += "resizeMemcOutputSurface(${width}x$height)"
        }

        override fun detachMemcOutputSurfaceSync() {
            log += "detachMemcOutputSurfaceSync"
            activeMemcOutputSurface = null
        }

        override fun releaseMemcRenderer() {
            log += "releaseMemcRenderer"
            releaseMemcCalls += 1
        }

        override fun onMemcInitFailed() {
            log += "onMemcInitFailed"
            memcInitFailedCalls += 1
        }
    }

    @Test
    fun hdrMiniPlayerToDetailSurfaceView_bindsNewSurfaceViewWithoutBlackScreen() {
        val ops = FakeOutputOps()
        val router = Media3VideoOutputRouter(ops)

        // 1. 小窗 TextureView 播放 HDR 片源（补帧开关开启）
        assertEquals(
            Media3VideoOutputState.TEXTURE_DIRECT,
            router.reconcile(
                VideoOutputRouteRequest(
                    surfaceView = null,
                    textureView = "mini-tv",
                    surfaceHolderSurface = null,
                    surfaceHolderValid = false,
                    surfaceWidth = 0,
                    surfaceHeight = 0,
                    mode = FrameInterpolationMode.ULTRA,
                    isSdr = false,
                    sourceFps = 24f,
                    memcFallbackDisabled = false,
                ),
            ),
        )
        assertEquals("mini-tv", ops.activePlayerTextureView)

        // 2. 返回详情/全屏新 SurfaceView（HDR 直出，此前未挂载 MEMC）
        assertEquals(
            Media3VideoOutputState.SURFACE_DIRECT,
            router.reconcile(
                VideoOutputRouteRequest(
                    surfaceView = "detail-sv",
                    textureView = null,
                    surfaceHolderSurface = "detail-holder-surface",
                    surfaceHolderValid = true,
                    surfaceWidth = 1920,
                    surfaceHeight = 1080,
                    mode = FrameInterpolationMode.ULTRA,
                    isSdr = false,
                    sourceFps = 24f,
                    memcFallbackDisabled = false,
                ),
            ),
        )
        assertNull(ops.activePlayerTextureView)
        assertEquals("detail-sv", ops.activePlayerSurfaceView)
        assertNull(ops.activePlayerDecoderSurface)
        assertFalse("HDR stream should never init MEMC", "acquireMemcDecoderSurface" in ops.log)
    }

    @Test
    fun sixtyFpsMiniPlayerToDetailSurfaceView_bindsNewSurfaceView() {
        val ops = FakeOutputOps()
        val router = Media3VideoOutputRouter(ops)

        router.reconcile(
            VideoOutputRouteRequest(
                surfaceView = null,
                textureView = "mini-tv",
                surfaceHolderSurface = null,
                surfaceHolderValid = false,
                surfaceWidth = 0,
                surfaceHeight = 0,
                mode = FrameInterpolationMode.BALANCED,
                isSdr = true,
                sourceFps = 60f,
                memcFallbackDisabled = false,
            ),
        )

        assertEquals(
            Media3VideoOutputState.SURFACE_DIRECT,
            router.reconcile(
                VideoOutputRouteRequest(
                    surfaceView = "full-sv",
                    textureView = null,
                    surfaceHolderSurface = "full-holder-surface",
                    surfaceHolderValid = true,
                    surfaceWidth = 1920,
                    surfaceHeight = 1080,
                    mode = FrameInterpolationMode.BALANCED,
                    isSdr = true,
                    sourceFps = 60f,
                    memcFallbackDisabled = false,
                ),
            ),
        )
        assertNull(ops.activePlayerTextureView)
        assertEquals("full-sv", ops.activePlayerSurfaceView)
        assertNull(ops.activeMemcOutputSurface)
    }

    @Test
    fun gpuInitFailure_fallsBackImmediatelyAndBindsSurfaceAfterMiniPlayerReturn() {
        val ops = FakeOutputOps(decoderSurfaceToProvide = null)
        val router = Media3VideoOutputRouter(ops)

        // 初次尝试 MEMC 时 GPU 初始化失败 -> 立刻直出绑定 SurfaceView
        assertEquals(
            Media3VideoOutputState.SURFACE_DIRECT,
            router.reconcile(
                VideoOutputRouteRequest(
                    surfaceView = "sv-1",
                    textureView = null,
                    surfaceHolderSurface = "surf-1",
                    surfaceHolderValid = true,
                    surfaceWidth = 1920,
                    surfaceHeight = 1080,
                    mode = FrameInterpolationMode.ULTRA,
                    isSdr = true,
                    sourceFps = 24f,
                    memcFallbackDisabled = false,
                ),
            ),
        )
        assertEquals(1, ops.memcInitFailedCalls)
        assertEquals("sv-1", ops.activePlayerSurfaceView)

        // 进入小窗再返回新 SurfaceView（memcFallbackDisabled = true）-> 必绑定新 SurfaceView
        router.reconcile(
            VideoOutputRouteRequest(
                surfaceView = null,
                textureView = "mini-tv",
                surfaceHolderSurface = null,
                surfaceHolderValid = false,
                surfaceWidth = 0,
                surfaceHeight = 0,
                mode = FrameInterpolationMode.ULTRA,
                isSdr = true,
                sourceFps = 24f,
                memcFallbackDisabled = true,
            ),
        )
        assertEquals("mini-tv", ops.activePlayerTextureView)
        assertNull(ops.activePlayerSurfaceView)

        assertEquals(
            Media3VideoOutputState.SURFACE_DIRECT,
            router.reconcile(
                VideoOutputRouteRequest(
                    surfaceView = "sv-2",
                    textureView = null,
                    surfaceHolderSurface = "surf-2",
                    surfaceHolderValid = true,
                    surfaceWidth = 1920,
                    surfaceHeight = 1080,
                    mode = FrameInterpolationMode.ULTRA,
                    isSdr = true,
                    sourceFps = 24f,
                    memcFallbackDisabled = true,
                ),
            ),
        )
        assertNull(ops.activePlayerTextureView)
        assertEquals("sv-2", ops.activePlayerSurfaceView)
    }

    @Test
    fun disablingMemcDuringPlayback_detachesMemcBeforeRebindingSurfaceViewAndReleasesRenderer() {
        val ops = FakeOutputOps()
        val router = Media3VideoOutputRouter(ops)

        // 先挂载 MEMC
        assertEquals(
            Media3VideoOutputState.MEMC_ACTIVE,
            router.reconcile(
                VideoOutputRouteRequest(
                    surfaceView = "sv-main",
                    textureView = null,
                    surfaceHolderSurface = "surf-main",
                    surfaceHolderValid = true,
                    surfaceWidth = 1920,
                    surfaceHeight = 1080,
                    mode = FrameInterpolationMode.ULTRA,
                    isSdr = true,
                    sourceFps = 30f,
                    memcFallbackDisabled = false,
                ),
            ),
        )
        assertEquals("decoder-surface", ops.activePlayerDecoderSurface)
        assertEquals("surf-main", ops.activeMemcOutputSurface)
        assertNull(ops.activePlayerSurfaceView)

        ops.log.clear()

        // 播放中关闭补帧
        assertEquals(
            Media3VideoOutputState.SURFACE_DIRECT,
            router.reconcile(
                VideoOutputRouteRequest(
                    surfaceView = "sv-main",
                    textureView = null,
                    surfaceHolderSurface = "surf-main",
                    surfaceHolderValid = true,
                    surfaceWidth = 1920,
                    surfaceHeight = 1080,
                    mode = FrameInterpolationMode.OFF,
                    isSdr = true,
                    sourceFps = 30f,
                    memcFallbackDisabled = false,
                ),
            ),
        )

        val clearDecoderIdx = ops.log.indexOf("clearVideoSurface(decoder-surface)")
        val detachMemcIdx = ops.log.indexOf("detachMemcOutputSurfaceSync")
        val releaseIdx = ops.log.indexOf("releaseMemcRenderer")
        val bindSvIdx = ops.log.indexOf("setVideoSurfaceView(sv-main)")

        assertTrue("Must clear decoder surface", clearDecoderIdx >= 0)
        assertTrue("Must detach MEMC EGL surface before binding SurfaceView", detachMemcIdx in (clearDecoderIdx + 1) until bindSvIdx)
        assertTrue("Must release MEMC renderer when turned OFF", releaseIdx >= 0)
        assertEquals("sv-main", ops.activePlayerSurfaceView)
        assertNull(ops.activePlayerDecoderSurface)
        assertNull(ops.activeMemcOutputSurface)
        assertNull(ops.registeredHolderView)
    }

    @Test
    fun waitingSurfacePromotesToMemcAndHandlesDestroyCleanly() {
        val ops = FakeOutputOps()
        val router = Media3VideoOutputRouter(ops)

        // SurfaceHolder 尚未就绪
        assertEquals(
            Media3VideoOutputState.WAITING_SURFACE_FOR_MEMC,
            router.reconcile(
                VideoOutputRouteRequest(
                    surfaceView = "sv-wait",
                    textureView = null,
                    surfaceHolderSurface = null,
                    surfaceHolderValid = false,
                    surfaceWidth = 0,
                    surfaceHeight = 0,
                    mode = FrameInterpolationMode.BALANCED,
                    isSdr = true,
                    sourceFps = 24f,
                    memcFallbackDisabled = false,
                ),
            ),
        )
        assertNull(ops.activePlayerSurfaceView)
        assertEquals("sv-wait", ops.registeredHolderView)
        assertEquals(
            Media3VideoOutputState.MEMC_ACTIVE,
            router.reconcile(
                VideoOutputRouteRequest(
                    surfaceView = "sv-wait",
                    textureView = null,
                    surfaceHolderSurface = "surf-ready",
                    surfaceHolderValid = true,
                    surfaceWidth = 1920,
                    surfaceHeight = 1080,
                    mode = FrameInterpolationMode.BALANCED,
                    isSdr = true,
                    sourceFps = 24f,
                    memcFallbackDisabled = false,
                ),
            ),
        )
        assertFalse("Media3 must not register a competing surfaceCreated callback", "setVideoSurfaceView(sv-wait)" in ops.log)
        assertEquals("decoder-surface", ops.activePlayerDecoderSurface)
        assertEquals("surf-ready", ops.activeMemcOutputSurface)

        // surfaceDestroyed -> 同步解绑 MEMC
        router.onSurfaceDestroyed()
        assertEquals(Media3VideoOutputState.WAITING_SURFACE_FOR_MEMC, router.state)
        assertNull(ops.activePlayerDecoderSurface)
        assertNull(ops.activeMemcOutputSurface)
    }

    @Test
    fun enablingBeforeSurfaceCreationTransfersOwnershipAndDecoderFailureReturnsIt() {
        val ops = FakeOutputOps()
        val router = Media3VideoOutputRouter(ops)
        val waiting = VideoOutputRouteRequest<String, String, String>(
            surfaceView = "detail", textureView = null, surfaceHolderSurface = null,
            surfaceHolderValid = false, surfaceWidth = 0, surfaceHeight = 0,
            mode = FrameInterpolationMode.BALANCED, isSdr = true, sourceFps = 30f, memcFallbackDisabled = false,
        )
        router.reconcile(waiting.copy(mode = FrameInterpolationMode.OFF))
        assertEquals("detail", ops.activePlayerSurfaceView)
        router.reconcile(waiting)
        assertNull(ops.activePlayerSurfaceView)
        assertEquals("detail", ops.registeredHolderView)

        val ready = waiting.copy(surfaceHolderSurface = "screen", surfaceHolderValid = true, surfaceWidth = 1920, surfaceHeight = 1080)
        router.reconcile(ready)
        assertEquals("decoder-surface", ops.activePlayerDecoderSurface)
        router.reconcile(ready.copy(memcFallbackDisabled = true))
        assertNull(ops.registeredHolderView)
        assertNull(ops.activePlayerDecoderSurface)
        assertNull(ops.activeMemcOutputSurface)
        assertEquals("detail", ops.activePlayerSurfaceView)
    }
}
