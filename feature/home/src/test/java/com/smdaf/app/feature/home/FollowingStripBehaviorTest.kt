package com.smdaf.app.feature.home

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import com.smdaf.app.ui.components.FeedChromeState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FollowingStripBehaviorTest {
    @Test
    fun `author strip reveal skips fully visible items sync scrolls clipped edges and animates offscreen`() {
        assertEquals(
            StripRevealMode.NONE,
            computeStripRevealAction(itemOffset = 100, itemSize = 200, viewportStart = 0, viewportEnd = 1000).mode,
        )
        val rightClipped = computeStripRevealAction(
            itemOffset = 920,
            itemSize = 200,
            viewportStart = 0,
            viewportEnd = 1000,
        )
        assertEquals(StripRevealMode.SCROLL_BY, rightClipped.mode)
        assertEquals(120f, rightClipped.deltaPx, 0.001f)

        val leftClipped = computeStripRevealAction(
            itemOffset = -60,
            itemSize = 200,
            viewportStart = 0,
            viewportEnd = 1000,
        )
        assertEquals(StripRevealMode.SCROLL_BY, leftClipped.mode)
        assertEquals(-60f, leftClipped.deltaPx, 0.001f)

        assertEquals(
            StripRevealMode.ANIMATE_TO_ITEM,
            computeStripRevealAction(itemOffset = null, itemSize = 0, viewportStart = 0, viewportEnd = 1000).mode,
        )
    }

    @Test
    fun `only a touch from the top crossing the threshold hides the strip`() {
        scroll.startTouch(atTop = true)
        move(-30f, past = false)
        assertTrue(chrome.followingStripVisible)
        move(-5f, past = true)
        assertFalse(chrome.followingStripVisible)
        scroll.endTouch()
        move(10f, past = false, source = NestedScrollSource.SideEffect)
        assertTrue(chrome.followingStripVisible)
        scroll.startTouch(atTop = false)
        move(-10f, past = true)
        assertTrue(chrome.followingStripVisible)
    }

    @Test
    fun `restoring a lower position and scrolling there preserve the strip`() {
        pastThreshold = true
        chrome.updateTopBarCollapsed(true)
        scroll.startTouch(atTop = false)
        move(-50f, past = true)
        assertTrue(chrome.followingStripVisible)
        chrome.toggleFollowingStrip()
        val restored = FollowingStripScroll({ pastThreshold }, chrome::updateFollowingStripVisible)
        assertFalse(chrome.followingStripVisible)
        chrome.toggleFollowingStrip()
        restored.startTouch(atTop = false)
        restored.onPreScroll(Offset(0f, -50f), NestedScrollSource.UserInput)
        restored.onPostScroll(Offset(0f, -50f), Offset.Zero, NestedScrollSource.UserInput)
        assertTrue(chrome.followingStripVisible)
    }

    @Test
    fun `fling from top collapses once and manual reveal lasts until another departure from top`() {
        scroll.startTouch(atTop = true)
        move(-10f, past = false)
        scroll.endTouch()
        move(-30f, past = true, source = NestedScrollSource.SideEffect)
        assertFalse(chrome.followingStripVisible)

        chrome.toggleFollowingStrip()
        move(-20f, past = true, source = NestedScrollSource.SideEffect)
        assertTrue(chrome.followingStripVisible)
        scroll.startTouch(atTop = false)
        move(30f, past = false)
        move(-30f, past = true)
        assertTrue(chrome.followingStripVisible)
        move(60f, past = false)
        scroll.endTouch()

        scroll.startTouch(atTop = true)
        move(-40f, past = true)
        assertFalse(chrome.followingStripVisible)
    }

    @Test
    fun `a second drag can finish the scroll from top`() {
        scroll.startTouch(atTop = true)
        move(-20f, past = false)
        scroll.endTouch()
        assertTrue(chrome.followingStripVisible)
        scroll.startTouch(atTop = false)
        move(-20f, past = true)
        assertFalse(chrome.followingStripVisible)
    }

    @Test
    fun `repositioning without a drag from top cannot collapse the strip`() {
        scroll.startTouch(atTop = true)
        move(-40f, past = true, source = NestedScrollSource.SideEffect)
        move(-10f, past = true)
        assertTrue(chrome.followingStripVisible)
        scroll.endTouch()
        pastThreshold = false
        move(-40f, past = true)
        assertTrue(chrome.followingStripVisible)
    }

    private val chrome = FeedChromeState()
    private var pastThreshold = false
    private val scroll = FollowingStripScroll({ pastThreshold }, chrome::updateFollowingStripVisible)

    private fun move(delta: Float, past: Boolean, source: NestedScrollSource = NestedScrollSource.UserInput) {
        val offset = Offset(0f, delta)
        assertEquals(Offset.Zero, scroll.onPreScroll(offset, source))
        pastThreshold = past
        assertEquals(Offset.Zero, scroll.onPostScroll(offset, Offset.Zero, source))
    }

    @Test
    fun `following tab slide direction tracks avatar order cleanly`() {
        assertEquals(1, resolveFeedTabSlideDirection(fromIndex = 0, toIndex = 2))
        assertEquals(-1, resolveFeedTabSlideDirection(fromIndex = 3, toIndex = 1))
        assertEquals(0, resolveFeedTabSlideDirection(fromIndex = 1, toIndex = 1))
        assertEquals(0, resolveFeedTabSlideDirection(fromIndex = -1, toIndex = 0))
    }
}
