package com.smdaf.app.feature.home

import org.junit.Assert.assertEquals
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
    fun `following top strip expands until the first video and then reveals compactly`() {
        assertEquals(TopStripMode.EXPANDED, resolveTopStripMode(pastFirstVideo = false, revealed = true))
        assertEquals(TopStripMode.EXPANDED, resolveTopStripMode(pastFirstVideo = false, revealed = false))
        assertEquals(TopStripMode.HIDDEN, resolveTopStripMode(pastFirstVideo = true, revealed = false))
        assertEquals(TopStripMode.COMPACT, resolveTopStripMode(pastFirstVideo = true, revealed = true))
        assertEquals(
            TopStripMode.HIDDEN,
            resolveTopStripMode(pastFirstVideo = true, revealed = true, compactRevealEnabled = false),
        )
        assertEquals(
            TopStripMode.EXPANDED,
            resolveTopStripMode(
                pastFirstVideo = true,
                revealed = false,
                compactRevealEnabled = false,
                manualExpanded = true,
            ),
        )
        assertEquals(
            TopStripMode.HIDDEN,
            resolveTopStripMode(
                pastFirstVideo = true,
                revealed = true,
                compactRevealEnabled = false,
                manualExpanded = false,
            ),
        )
    }

    @Test
    fun `following tab slide direction tracks avatar order cleanly`() {
        assertEquals(1, resolveFeedTabSlideDirection(fromIndex = 0, toIndex = 2))
        assertEquals(-1, resolveFeedTabSlideDirection(fromIndex = 3, toIndex = 1))
        assertEquals(0, resolveFeedTabSlideDirection(fromIndex = 1, toIndex = 1))
        assertEquals(0, resolveFeedTabSlideDirection(fromIndex = -1, toIndex = 0))
    }
}
