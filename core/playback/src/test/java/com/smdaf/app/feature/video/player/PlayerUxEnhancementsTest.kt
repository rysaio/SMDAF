package com.smdaf.app.feature.video.player

import com.smdaf.app.domain.VideoChapter
import com.smdaf.app.feature.video.player.ui.computeChapterMarkerFractions
import com.smdaf.app.feature.video.player.ui.findChapterAtPosition
import com.smdaf.app.feature.video.player.ui.formatClockTimeMs
import com.smdaf.app.feature.video.player.ui.formatPlaybackSpeedLabel
import com.smdaf.app.feature.video.player.ui.formatPlayerTimeLabel
import com.smdaf.app.feature.video.player.ui.isPlayerTouchLockActive
import com.smdaf.app.feature.video.player.ui.shouldResetTouchLock
import com.smdaf.app.feature.video.player.ui.shouldShowFullscreenTitle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 播放器交互增强单测：全屏防误触锁屏、全屏标题、剩余时间切换与倍速格式化。 */
class PlayerUxEnhancementsTest {
    @Test
    fun `fullscreen touch lock only activates in healthy non-sidebar fullscreen and resets on exit or error`() {
        assertTrue(
            isPlayerTouchLockActive(
                fullscreen = true,
                screenLocked = true,
                failed = false,
                hideForSidebar = false,
            ),
        )
        assertFalse(
            isPlayerTouchLockActive(
                fullscreen = false,
                screenLocked = true,
                failed = false,
                hideForSidebar = false,
            ),
        )
        assertFalse(
            isPlayerTouchLockActive(
                fullscreen = true,
                screenLocked = true,
                failed = true,
                hideForSidebar = false,
            ),
        )
        assertFalse(
            isPlayerTouchLockActive(
                fullscreen = true,
                screenLocked = true,
                failed = false,
                hideForSidebar = true,
            ),
        )
        assertTrue(shouldResetTouchLock(fullscreen = false, failed = false))
        assertTrue(shouldResetTouchLock(fullscreen = true, failed = true))
        assertFalse(shouldResetTouchLock(fullscreen = true, failed = false))
    }

    @Test
    fun `fullscreen title displays only in fullscreen with non-blank title`() {
        assertTrue(shouldShowFullscreenTitle(fullscreen = true, videoTitle = "测试视频"))
        assertFalse(shouldShowFullscreenTitle(fullscreen = true, videoTitle = "   "))
        assertFalse(shouldShowFullscreenTitle(fullscreen = false, videoTitle = "测试视频"))
    }

    @Test
    fun `player time label toggles cleanly between elapsed and remaining formats`() {
        assertEquals("01:23 / 05:04", formatPlayerTimeLabel(83_000L, 304_000L, showRemaining = false))
        assertEquals("-03:41 / 05:04", formatPlayerTimeLabel(83_000L, 304_000L, showRemaining = true))
        // 超过总时长钳位为 -00:00
        assertEquals("-00:00 / 05:04", formatPlayerTimeLabel(350_000L, 304_000L, showRemaining = true))
        // 总时长为 0 时回退标准格式
        assertEquals("00:00 / 00:00", formatPlayerTimeLabel(0L, 0L, showRemaining = true))
        // 超过 1 小时展示 H:MM:SS
        assertEquals("1:00:00", formatClockTimeMs(3_599_500L))
        assertEquals("-1:00:00 / 1:05:00", formatPlayerTimeLabel(300_000L, 3_900_000L, showRemaining = true))
    }

    @Test
    fun `playback speed label strips trailing zeros and supports normal label`() {
        assertEquals("0.5×", formatPlaybackSpeedLabel(0.5f))
        assertEquals("0.75×", formatPlaybackSpeedLabel(0.75f))
        assertEquals("正常", formatPlaybackSpeedLabel(1f))
        assertEquals("1×", formatPlaybackSpeedLabel(1f, normalLabel = null))
        assertEquals("1.25×", formatPlaybackSpeedLabel(1.25f))
        assertEquals("1.5×", formatPlaybackSpeedLabel(1.5f))
        assertEquals("1.75×", formatPlaybackSpeedLabel(1.75f))
        assertEquals("2×", formatPlaybackSpeedLabel(2f))
        assertEquals("2.5×", formatPlaybackSpeedLabel(2.5f))
        assertEquals("3×", formatPlaybackSpeedLabel(3f))
        assertEquals("正常", formatPlaybackSpeedLabel(Float.NaN))
        assertEquals("1×", formatPlaybackSpeedLabel(0f, normalLabel = null))
    }

    @Test
    fun `chapter position lookup and marker fractions handle boundaries cleanly`() {
        val chapters = listOf(
            VideoChapter(title = "开场", startMs = 0L, endMs = 30_000L),
            VideoChapter(title = "正片", startMs = 30_000L, endMs = 150_000L),
            VideoChapter(title = "尾声", startMs = 150_000L, endMs = 200_000L),
        )
        assertEquals("开场", findChapterAtPosition(chapters, 0L)?.title)
        assertEquals("开场", findChapterAtPosition(chapters, 29_999L)?.title)
        assertEquals("正片", findChapterAtPosition(chapters, 30_000L)?.title)
        assertEquals("尾声", findChapterAtPosition(chapters, 150_000L)?.title)
        assertEquals("尾声", findChapterAtPosition(chapters, 200_000L)?.title)
        assertEquals(null, findChapterAtPosition(emptyList(), 10_000L))
        assertEquals(null, findChapterAtPosition(chapters, -1L))

        val markers = computeChapterMarkerFractions(chapters, durationMs = 200_000L)
        assertEquals(2, markers.size)
        assertEquals(0.15f, markers[0], 0.001f)
        assertEquals(0.75f, markers[1], 0.001f)
        assertTrue(computeChapterMarkerFractions(chapters, durationMs = 0L).isEmpty())
    }
}
