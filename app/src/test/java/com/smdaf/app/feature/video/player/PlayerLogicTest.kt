package com.smdaf.app.feature.video.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 播放器纯逻辑归口测试：控制状态机、手势轴向判定与 CDN 线路切换。 */
class PlayerLogicTest {
    @Test
    fun `diagonal movement is neutral and scrubbing respects duration`() {
        assertNull(dragAxis(80f, -75f))
        assertEquals(DragAxis.Vertical, dragAxis(20f, -80f))
        assertEquals(DragAxis.Horizontal, dragAxis(-80f, 20f))
        assertEquals(55_000L, dragPosition(10_000, 300_000, 0.5f))
        assertEquals(0L, dragPosition(10_000, 20_000, -0.75f))
        assertEquals(20_000L, dragPosition(15_000, 20_000, 1f))
    }

    @Test
    fun `timeout hides playing controls and preserves paused or scrubbing controls`() {
        val controls = PlayerControlsState()

        assertFalse(controls.hideAfterTimeout(isPlaying = true).visible)
        assertTrue(controls.hideAfterTimeout(isPlaying = false).visible)
        assertTrue(controls.scrub(2_000, 10_000).hideAfterTimeout(isPlaying = true).visible)
    }

    @Test
    fun `scrubbing clamps to media bounds and ignores unknown duration`() {
        val controls = PlayerControlsState()

        assertEquals(0L, controls.scrub(-1_000, 10_000).seekPositionMs)
        assertEquals(10_000L, controls.scrub(20_000, 10_000).seekPositionMs)
        assertEquals(controls, controls.scrub(2_000, 0))
    }

    @Test
    fun `finishing a scrub clears preview and restarts visible controls timeout`() {
        val dragging = PlayerControlsState().scrub(5_000, 10_000)
        val finished = dragging.finishScrubbing()

        assertNull(finished.seekPositionMs)
        assertTrue(finished.visible)
        assertTrue(finished.interactionId > dragging.interactionId)
        assertFalse(finished.hideAfterTimeout(isPlaying = true).visible)
    }

    @Test
    fun `vertical drag enters fullscreen on swipe down and exits on swipe up`() {
        val threshold = 50f
        assertTrue(shouldToggleFullscreenOnVerticalDrag(fullscreen = false, offsetY = 60f, threshold = threshold))
        assertFalse(shouldToggleFullscreenOnVerticalDrag(fullscreen = false, offsetY = -60f, threshold = threshold))
        assertFalse(shouldToggleFullscreenOnVerticalDrag(fullscreen = false, offsetY = 40f, threshold = threshold))

        assertTrue(shouldToggleFullscreenOnVerticalDrag(fullscreen = true, offsetY = -60f, threshold = threshold))
        assertFalse(shouldToggleFullscreenOnVerticalDrag(fullscreen = true, offsetY = 60f, threshold = threshold))
        assertFalse(shouldToggleFullscreenOnVerticalDrag(fullscreen = true, offsetY = -40f, threshold = threshold))
    }

    @Test
    fun `each track stays on its working signed mirror across requests`() {
        val video = listOf("video", "v?sig=%2Fa")
        val audio = listOf("audio", "a?sig=%2Fb", "a?sig=%2Fc")
        val routes = CdnRoutes(listOf(video, audio))
        assertTrue(routes.advance(audio[0], audio[0]))
        assertEquals(audio[1], routes.current(audio[0]))
        assertEquals(video[0], routes.current(video[0]))
        assertTrue(routes.advance(audio[0], audio[0]))
        assertEquals(audio[1], routes.current(audio[0]))
        assertFalse(routes.advance(video[0], audio[1]))
        assertTrue(routes.advance(audio[0], audio[1]))
        assertFalse(routes.advance(audio[0], audio[2]))
        assertFalse(routes.hasBackup(audio[0]))
        assertTrue(routes.advance(video[0], video[0]))
        assertEquals(video[1], routes.current(video[0]))
    }
}
