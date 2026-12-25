package com.smdaf.app.memc

import com.smdaf.app.domain.FrameInterpolationBackend
import com.smdaf.app.domain.FrameInterpolationMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MemcPolicyTest {

    @Test
    fun shouldAttachMemcPipeline_respectsOffTextureHdrAndHighFps() {
        assertFalse(shouldAttachMemcPipeline(FrameInterpolationMode.OFF, useTextureView = false, isSdr = true, sourceFps = 24f))
        assertFalse(shouldAttachMemcPipeline(FrameInterpolationMode.BALANCED, useTextureView = true, isSdr = true, sourceFps = 24f))
        assertFalse(shouldAttachMemcPipeline(FrameInterpolationMode.ULTRA, useTextureView = false, isSdr = false, sourceFps = 30f))
        assertFalse(shouldAttachMemcPipeline(FrameInterpolationMode.ULTRA, useTextureView = false, isSdr = true, sourceFps = 48f))
        assertFalse(shouldAttachMemcPipeline(FrameInterpolationMode.BALANCED, useTextureView = false, isSdr = true, sourceFps = 60f))

        assertTrue(shouldAttachMemcPipeline(FrameInterpolationMode.BALANCED, useTextureView = false, isSdr = true, sourceFps = 23.976f))
        assertTrue(shouldAttachMemcPipeline(FrameInterpolationMode.ULTRA, useTextureView = false, isSdr = true, sourceFps = 30f))
        assertTrue(shouldAttachMemcPipeline(FrameInterpolationMode.BALANCED, useTextureView = false, isSdr = true, sourceFps = 0f))
    }

    @Test
    fun shouldPassthroughFrame_handlesSpeedPauseBufferingAndPairValidity() {
        assertFalse(shouldPassthroughFrame(playbackSpeed = 1.0f, isPlaying = true, isBuffering = false, hasValidPair = true))
        assertFalse(shouldPassthroughFrame(playbackSpeed = 1.01f, isPlaying = true, isBuffering = false, hasValidPair = true))
        assertTrue(shouldPassthroughFrame(playbackSpeed = 2.0f, isPlaying = true, isBuffering = false, hasValidPair = true))
        assertTrue(shouldPassthroughFrame(playbackSpeed = 1.5f, isPlaying = true, isBuffering = false, hasValidPair = true))
        assertTrue(shouldPassthroughFrame(playbackSpeed = 1.0f, isPlaying = false, isBuffering = false, hasValidPair = true))
        assertTrue(shouldPassthroughFrame(playbackSpeed = 1.0f, isPlaying = true, isBuffering = true, hasValidPair = true))
        assertTrue(shouldPassthroughFrame(playbackSpeed = 1.0f, isPlaying = true, isBuffering = false, hasValidPair = false))
    }

    @Test
    fun resolveMemcBypassReason_reportsExpectedLabels() {
        assertEquals("", resolveMemcBypassReason(FrameInterpolationMode.OFF, false, true, 30f, 1f, true, false))
        assertEquals("转场/小窗", resolveMemcBypassReason(FrameInterpolationMode.BALANCED, true, true, 30f, 1f, true, false))
        assertEquals("HDR直通", resolveMemcBypassReason(FrameInterpolationMode.BALANCED, false, false, 30f, 1f, true, false))
        assertEquals("原片高帧率", resolveMemcBypassReason(FrameInterpolationMode.ULTRA, false, true, 60f, 1f, true, false))
        assertEquals("倍速直通", resolveMemcBypassReason(FrameInterpolationMode.ULTRA, false, true, 30f, 2f, true, false))
        assertEquals("缓冲/暂停", resolveMemcBypassReason(FrameInterpolationMode.ULTRA, false, true, 30f, 1f, false, false))
        assertEquals("", resolveMemcBypassReason(FrameInterpolationMode.ULTRA, false, true, 24f, 1f, true, false))
    }

    @Test
    fun computeFlowResolution_alignsTo16AndRespectsAspectAndBackendDepth() {
        val balanced1080p = computeFlowResolution(1920, 1080, FrameInterpolationMode.BALANCED, maxPyramidLevels = 5)
        assertEquals(640, balanced1080p.width)
        assertEquals(352, balanced1080p.height)
        assertEquals(0, balanced1080p.width % 16)
        assertEquals(0, balanced1080p.height % 16)
        assertEquals(5, balanced1080p.pyramidLevels)

        val ultra1080p = computeFlowResolution(1920, 1080, FrameInterpolationMode.ULTRA, maxPyramidLevels = 5)
        assertEquals(960, ultra1080p.width)
        assertEquals(528, ultra1080p.height)
        assertEquals(5, ultra1080p.pyramidLevels)

        val ultra4k = computeFlowResolution(3840, 2160, FrameInterpolationMode.ULTRA, maxPyramidLevels = 5)
        assertEquals(960, ultra4k.width)
        assertEquals(528, ultra4k.height)

        val portrait = computeFlowResolution(1080, 1920, FrameInterpolationMode.ULTRA, maxPyramidLevels = 5)
        assertEquals(528, portrait.width)
        assertEquals(960, portrait.height)

        val fast3Level = computeFlowResolution(1920, 1080, FrameInterpolationMode.BALANCED, maxPyramidLevels = 3)
        assertEquals(3, fast3Level.pyramidLevels)
    }

    @Test
    fun framePacer_30fpsTo60fpsProducesMidpointCadence() {
        val pacer = MemcFramePacer(60f)
        val interval30 = 33_333_333L

        val f0 = pacer.onNewSourceFrame(ptsNs = 0L, arrivalNs = 0L, hintSourceFps = 30f)
        assertFalse(f0.pairValid)

        val f1 = pacer.onNewSourceFrame(ptsNs = interval30, arrivalNs = interval30, hintSourceFps = 30f)
        assertTrue(f1.pairValid)
        assertEquals(0f, pacer.computeAlpha(interval30), 0.02f)
        assertEquals(0.5f, pacer.computeAlpha(interval30 + interval30 / 2), 0.02f)
        assertFalse(pacer.isStalled)
    }

    @Test
    fun framePacer_24fpsTo60fpsProducesSmooth25xPhases() {
        val pacer = MemcFramePacer(60f)
        val interval24 = 41_666_667L
        val step60 = 16_666_667L

        pacer.onNewSourceFrame(ptsNs = 0L, arrivalNs = 0L, hintSourceFps = 24f)
        val f1 = pacer.onNewSourceFrame(ptsNs = interval24, arrivalNs = interval24, hintSourceFps = 24f)
        assertTrue(f1.pairValid)

        assertEquals(0.0f, pacer.computeAlpha(interval24), 0.02f)
        assertEquals(0.4f, pacer.computeAlpha(interval24 + step60), 0.02f)
        assertEquals(0.8f, pacer.computeAlpha(interval24 + step60 * 2), 0.02f)

        val t2 = interval24 * 2
        pacer.onNewSourceFrame(ptsNs = t2, arrivalNs = t2, hintSourceFps = 24f)
        assertEquals(0.2f, pacer.computeAlpha(t2 + step60 / 2), 0.02f)
        assertEquals(0.6f, pacer.computeAlpha(t2 + step60 / 2 + step60), 0.02f)
    }

    @Test
    fun framePacer_invalidatesOnSeekAndStallsOnPause() {
        val pacer = MemcFramePacer(60f)
        pacer.onNewSourceFrame(ptsNs = 100_000_000L, arrivalNs = 100_000_000L, hintSourceFps = 30f)
        assertTrue(pacer.onNewSourceFrame(ptsNs = 133_333_333L, arrivalNs = 133_333_333L, hintSourceFps = 30f).pairValid)

        assertFalse(pacer.onNewSourceFrame(ptsNs = 5_000_000_000L, arrivalNs = 166_666_666L, hintSourceFps = 30f).pairValid)
        assertTrue(pacer.onNewSourceFrame(ptsNs = 5_033_333_333L, arrivalNs = 200_000_000L, hintSourceFps = 30f).pairValid)

        assertEquals(1f, pacer.computeAlpha(200_000_000L + 100_000_000L), 0.001f)
        assertTrue(pacer.isStalled)
    }

    @Test
    fun framePacer_maintains60fpsOver10SecondsOn60_90_120_144Hz() {
        for (hz in listOf(60, 90, 120, 144)) {
            val pacer = MemcFramePacer(60f)
            val totalVsyncs = hz * 10
            var emitted = 0
            for (i in 0 until totalVsyncs) {
                val tNs = (i * 1_000_000_000.0 / hz).toLong()
                if (pacer.shouldEmitOnVsync(tNs)) {
                    emitted += 1
                }
            }
            val avgFps = emitted / 10.0
            assertEquals("Expected ~60fps at ${hz}Hz, got $avgFps ($emitted frames)", 60.0, avgFps, 0.5)
        }
    }

    @Test
    fun framePacer_maintains60fpsAcrossDynamicRefreshRateSwitches() {
        val pacer = MemcFramePacer(60f)
        val schedule = listOf(120 to 3, 90 to 3, 144 to 3, 60 to 3) // 共 12 秒
        var currentNs = 0L
        var totalEmitted = 0

        for ((hz, seconds) in schedule) {
            val stepNs = (1_000_000_000.0 / hz).toLong()
            var segmentEmitted = 0
            repeat(hz * seconds) {
                if (pacer.shouldEmitOnVsync(currentNs)) {
                    segmentEmitted += 1
                    totalEmitted += 1
                }
                currentNs += stepNs
            }
            val segFps = segmentEmitted.toDouble() / seconds.toDouble()
            assertEquals("Expected ~60fps in ${hz}Hz segment, got $segFps", 60.0, segFps, 1.0)
        }

        val overallFps = totalEmitted / 12.0
        assertEquals("Expected ~60fps overall, got $overallFps", 60.0, overallFps, 0.5)
    }

    @Test
    fun temporalSync_1xTo2xTo1xInvalidatesAndWaitsForTwoConsistentFrames() {
        val sync = MemcTemporalSyncController()
        val dt = 33_333_333L

        // 1× 正常预热 2 帧后进入插帧
        assertEquals(MemcFrameAction.WARM_FIRST_FRAME, sync.onNewSourceFrame(0L, 0L, 30f, 1f, true, false))
        assertFalse(sync.canInterpolateNow(1f, true, false))
        assertEquals(MemcFrameAction.ESTIMATE_AND_INTERPOLATE, sync.onNewSourceFrame(dt, dt, 30f, 1f, true, false))
        sync.markFlowReady()
        assertTrue(sync.canInterpolateNow(1f, true, false))

        // 切至长按 2×：立即同步失效，倍速期间持续来帧均仅直通，不保留旧帧对/旧光流
        assertTrue(sync.onRuntimeConfigChanged(false, false, playbackSpeed = 2f, isPlaying = true, isBuffering = false))
        assertFalse(sync.canInterpolateNow(2f, true, false))
        assertEquals(MemcFrameAction.PASSTHROUGH_ONLY, sync.onNewSourceFrame(dt * 2, dt * 2, 30f, 2f, true, false))
        assertEquals(MemcFrameAction.PASSTHROUGH_ONLY, sync.onNewSourceFrame(dt * 4, dt * 3, 30f, 2f, true, false))

        // 松手恢复 1×：新帧尚未到达时绝不可用旧光流插帧
        assertTrue(sync.onRuntimeConfigChanged(false, false, playbackSpeed = 1f, isPlaying = true, isBuffering = false))
        assertFalse(sync.canInterpolateNow(1f, true, false))

        // 恢复 1× 后第 1 帧仅预热金字塔，仍直通
        assertEquals(MemcFrameAction.WARM_FIRST_FRAME, sync.onNewSourceFrame(dt * 5, dt * 4, 30f, 1f, true, false))
        assertFalse(sync.canInterpolateNow(1f, true, false))

        // 恢复 1× 后第 2 帧连续帧到达并完成新光流估算后，才重新允许插帧
        assertEquals(MemcFrameAction.ESTIMATE_AND_INTERPOLATE, sync.onNewSourceFrame(dt * 6, dt * 5, 30f, 1f, true, false))
        assertFalse(sync.canInterpolateNow(1f, true, false))
        sync.markFlowReady()
        assertTrue(sync.canInterpolateNow(1f, true, false))
    }

    @Test
    fun temporalSync_modeAndBackendSwitchInvalidatePacerAndFlowTogether() {
        val sync = MemcTemporalSyncController()
        val dt = 41_666_667L

        assertEquals(MemcFrameAction.WARM_FIRST_FRAME, sync.onNewSourceFrame(0L, 0L, 24f, 1f, true, false))
        assertEquals(MemcFrameAction.ESTIMATE_AND_INTERPOLATE, sync.onNewSourceFrame(dt, dt, 24f, 1f, true, false))
        sync.markFlowReady()
        assertTrue(sync.canInterpolateNow(1f, true, false))

        // 切换画质档位 BALANCED -> ULTRA：pacer 与光流同时失效
        assertTrue(sync.onRuntimeConfigChanged(modeChanged = true, backendChanged = false, playbackSpeed = 1f, isPlaying = true, isBuffering = false))
        assertFalse(sync.pacer.isPairValid)
        assertFalse(sync.canInterpolateNow(1f, true, false))

        // 等 2 帧连续新帧重建新分辨率光流
        assertEquals(MemcFrameAction.WARM_FIRST_FRAME, sync.onNewSourceFrame(dt * 2, dt * 2, 24f, 1f, true, false))
        assertFalse(sync.canInterpolateNow(1f, true, false))
        assertEquals(MemcFrameAction.ESTIMATE_AND_INTERPOLATE, sync.onNewSourceFrame(dt * 3, dt * 3, 24f, 1f, true, false))
        sync.markFlowReady()
        assertTrue(sync.canInterpolateNow(1f, true, false))
    }

    @Test
    fun backendRegistry_createsAllBuiltInBackendsAndSupportsDynamicRegistration() {
        val supported = FrameInterpolationBackendRegistry.supportedBackends()
        assertTrue(FrameInterpolationBackend.OPTICAL_FLOW_GPU in supported)
        assertTrue(FrameInterpolationBackend.FAST_BLOCK_GPU in supported)

        val full = FrameInterpolationBackendRegistry.create(FrameInterpolationBackend.OPTICAL_FLOW_GPU)
        val fast = FrameInterpolationBackendRegistry.create(FrameInterpolationBackend.FAST_BLOCK_GPU)
        assertEquals(FrameInterpolationBackend.OPTICAL_FLOW_GPU, full.backend)
        assertEquals(FrameInterpolationBackend.FAST_BLOCK_GPU, fast.backend)
    }

    @Test
    fun glslComputeShaders_complyWithGles31MandatoryImageFormats() {
        val computeShaders = listOf(
            GlslMemcShaders.PYRAMID_BASE_COMPUTE,
            GlslMemcShaders.PYRAMID_DOWN_COMPUTE,
            GlslMemcShaders.SCENE_CUT_COMPUTE,
            GlslMemcShaders.FLOW_ESTIMATE_COMPUTE,
            GlslMemcShaders.FLOW_FILTER_OCCLUSION_COMPUTE,
        )
        computeShaders.forEach { src ->
            assertTrue("Missing #version 310 es", src.startsWith("#version 310 es"))
            assertTrue("Missing explicit image2D precision", "precision highp image2D;" in src)
            assertFalse("Disallowed non-mandatory rg16f image2D format", "rg16f" in src)
        }
    }
}
