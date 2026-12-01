package com.smdaf.app.feature.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FollowingTopStripScrollTest {
    @Test
    fun `expanded follows both directions after two positions but leaves an adjacent selection still`() {
        assertEquals(StripRevealMode.NONE, action(previous = 3, selected = 4, offset = 250).mode)
        val forward = action(previous = 2, selected = 4, offset = 250)
        assertEquals(StripRevealMode.ANIMATE_BY, forward.mode)
        assertTrue(forward.deltaPx > 0f)
        val backward = action(previous = 4, selected = 2, offset = 20)
        assertEquals(StripRevealMode.ANIMATE_BY, backward.mode)
        assertTrue(backward.deltaPx < 0f)
    }

    @Test
    fun `compact includes selected avatar in four avatar threshold`() {
        assertEquals(StripRevealMode.NONE, action(previous = 2, selected = 4, offset = 250, compact = true).mode)
        assertEquals(StripRevealMode.NONE, action(previous = 4, selected = 2, offset = 20, compact = true).mode)
        val forward = action(previous = 1, selected = 4, offset = 250, compact = true)
        assertEquals(StripRevealMode.ANIMATE_BY, forward.mode)
        assertTrue(forward.deltaPx > 0f)
        val backward = action(previous = 4, selected = 1, offset = 20, compact = true)
        assertEquals(StripRevealMode.ANIMATE_BY, backward.mode)
        assertTrue(backward.deltaPx < 0f)
    }

    @Test
    fun `following does not reverse when selected avatar is already past viewport center`() {
        assertEquals(StripRevealMode.NONE, action(previous = 2, selected = 4, offset = 20).mode)
        assertEquals(StripRevealMode.NONE, action(previous = 4, selected = 2, offset = 250).mode)
    }

    @Test
    fun `nearby selection clears all button while offscreen selection uses native item scrolling`() {
        val covered = action(previous = 3, selected = 4, offset = 300)
        assertEquals(StripRevealMode.SCROLL_BY, covered.mode)
        assertEquals(27f, covered.deltaPx, 0.001f)
        assertEquals(StripRevealMode.ANIMATE_TO_ITEM, action(previous = 2, selected = 12, offset = null).mode)
        assertEquals(StripRevealMode.ANIMATE_TO_ITEM, action(previous = 12, selected = 2, offset = null).mode)
    }

    private fun action(previous: Int, selected: Int, offset: Int?, compact: Boolean = false) =
        computeStripRevealAction(
            itemOffset = offset,
            itemSize = if (compact) 43 else 65,
            viewportStart = 0,
            viewportEnd = 400 - 62,
            previousIndex = previous,
            selectedIndex = selected,
            compact = compact,
        )
}
