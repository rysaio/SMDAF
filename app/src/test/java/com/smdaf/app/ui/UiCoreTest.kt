package com.smdaf.app.ui

import androidx.compose.animation.core.Spring
import com.smdaf.app.feature.home.StripRevealMode
import com.smdaf.app.feature.home.computeStripRevealAction
import com.smdaf.app.ui.components.PagerSwitchAction
import com.smdaf.app.ui.components.computeHeaderScrollDelta
import com.smdaf.app.ui.components.formatYouTubeVideoMeta
import com.smdaf.app.ui.components.resolvePagerSwitchAction
import com.smdaf.app.ui.components.shouldTriggerFeedLoadMore
import com.smdaf.app.ui.designsystem.SmdafDesignTokens
import com.smdaf.app.ui.designsystem.SmdafIcons
import com.smdaf.app.ui.theme.SmdafTypography
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** UI 基础设施回归测试：高刷显示模式协商、设计令牌动效参数与可折叠头部偏移计算。 */
class UiCoreTest {
    @Test
    fun `selects highest refresh rate matching current physical resolution`() {
        val modes = listOf(
            DisplayModeSpec(modeId = 1, physicalWidth = 1080, physicalHeight = 2400, refreshRate = 60f),
            DisplayModeSpec(modeId = 2, physicalWidth = 1080, physicalHeight = 2400, refreshRate = 120f),
            DisplayModeSpec(modeId = 3, physicalWidth = 1080, physicalHeight = 2400, refreshRate = 144f),
            DisplayModeSpec(modeId = 4, physicalWidth = 720, physicalHeight = 1600, refreshRate = 165f),
        )

        val preferred = selectPreferredDisplayMode(1080, 2400, modes)
        assertEquals(3, preferred?.modeId)
        assertEquals(144f, preferred?.refreshRate ?: 0f, 0.01f)
    }

    @Test
    fun `falls back cleanly on 60hz or 90hz and handles empty or mismatched modes`() {
        val single60 = listOf(
            DisplayModeSpec(modeId = 1, physicalWidth = 1080, physicalHeight = 2340, refreshRate = 60f),
        )
        assertEquals(1, selectPreferredDisplayMode(1080, 2340, single60)?.modeId)

        val mixed90 = listOf(
            DisplayModeSpec(modeId = 1, physicalWidth = 1440, physicalHeight = 3200, refreshRate = 60f),
            DisplayModeSpec(modeId = 2, physicalWidth = 1440, physicalHeight = 3200, refreshRate = 90f),
        )
        assertEquals(2, selectPreferredDisplayMode(1440, 3200, mixed90)?.modeId)

        assertNull(selectPreferredDisplayMode(1080, 2400, emptyList()))
        assertNull(selectPreferredDisplayMode(1080, 2400, mixed90))
    }

    @Test
    fun `collapses header on upward scroll and clamps at min offset`() {
        val (offset1, consumed1) = computeHeaderScrollDelta(
            currentOffsetPx = 0f,
            deltaY = -80f,
            minOffsetPx = -200f,
        )
        assertEquals(-80f, offset1, 0.001f)
        assertEquals(-80f, consumed1, 0.001f)

        val (offset2, consumed2) = computeHeaderScrollDelta(
            currentOffsetPx = offset1,
            deltaY = -180f,
            minOffsetPx = -200f,
        )
        assertEquals(-200f, offset2, 0.001f)
        assertEquals(-120f, consumed2, 0.001f)
    }

    @Test
    fun `expands header on downward scroll and ignores non negative min offset`() {
        val (offset1, consumed1) = computeHeaderScrollDelta(
            currentOffsetPx = -120f,
            deltaY = 200f,
            minOffsetPx = -200f,
        )
        assertEquals(0f, offset1, 0.001f)
        assertEquals(120f, consumed1, 0.001f)

        val (offset2, consumed2) = computeHeaderScrollDelta(
            currentOffsetPx = 0f,
            deltaY = -50f,
            minOffsetPx = 0f,
        )
        assertEquals(0f, offset2, 0.001f)
        assertEquals(0f, consumed2, 0.001f)
    }

    @Test
    fun `appends webp resize suffix only to clean hdslb image urls`() {
        assertEquals(
            "https://i0.hdslb.com/bfs/archive/abc.jpg@360w_202h_1c.webp",
            biliThumbnailUrl("https://i0.hdslb.com/bfs/archive/abc.jpg", 360, 202),
        )
        assertEquals(
            "https://i0.hdslb.com/bfs/archive/abc.jpg@100w.webp",
            biliThumbnailUrl("https://i0.hdslb.com/bfs/archive/abc.jpg@100w.webp", 360, 202),
        )
        assertEquals(
            "https://example.invalid/cover.jpg",
            biliThumbnailUrl("https://example.invalid/cover.jpg", 360, 202),
        )
    }

    @Test
    fun `design system icons expose valid vector viewports`() {
        val icons = listOf(
            SmdafIcons.Home,
            SmdafIcons.Search,
            SmdafIcons.Discover,
            SmdafIcons.Profile,
            SmdafIcons.ChevronRight,
            SmdafIcons.Back,
            SmdafIcons.Close,
            SmdafIcons.Settings,
            SmdafIcons.Play,
            SmdafIcons.Pause,
            SmdafIcons.Check,
            SmdafIcons.Refresh,
            SmdafIcons.History,
            SmdafIcons.Layers,
            SmdafIcons.Sparkles,
            SmdafIcons.Trash,
            SmdafIcons.ListVideo,
            SmdafIcons.SkipNext,
            SmdafIcons.SkipPrevious,
            SmdafIcons.ArrowUpDown,
            SmdafIcons.Plus,
            SmdafIcons.ChevronDown,
            SmdafIcons.ChevronUp,
            SmdafIcons.Star,
            SmdafIcons.ThumbUp,
            SmdafIcons.ShieldCheck,
            SmdafIcons.MoreHorizontal,
            SmdafIcons.Minimize,
            SmdafIcons.Copy,
        )
        icons.forEach { icon ->
            assertTrue("Icon ${icon.name} should have positive defaultWidth", icon.defaultWidth.value > 0f)
            assertTrue("Icon ${icon.name} should have positive defaultHeight", icon.defaultHeight.value > 0f)
        }
    }

    @Test
    fun `top level design tokens expose balanced motion defaults for springs and fade durations`() {
        val motion = SmdafDesignTokens().motion
        assertEquals(420f, motion.navSpring<Float>().stiffness, 0.01f)
        assertEquals(Spring.DampingRatioNoBouncy, motion.navSpring<Float>().dampingRatio, 0.001f)
        assertEquals(420f, motion.spatialSpring<Float>().stiffness, 0.01f)
        assertEquals(Spring.DampingRatioNoBouncy, motion.spatialSpring<Float>().dampingRatio, 0.001f)
        assertEquals(460f, motion.quickSpatialSpring<Float>().stiffness, 0.01f)
        assertEquals(Spring.DampingRatioNoBouncy, motion.quickSpatialSpring<Float>().dampingRatio, 0.001f)
        assertEquals(160, motion.quickFadeMillis)
        assertEquals(240, motion.standardFadeInMillis)
        assertEquals(180, motion.standardFadeOutMillis)
    }

    @Test
    fun `pager switch action handles consecutive taps mid transition and long jumps`() {
        assertEquals(
            PagerSwitchAction.NONE,
            resolvePagerSwitchAction(currentPage = 1, currentPageOffsetFraction = 0f, targetPage = 1, pageCount = 5),
        )
        assertEquals(
            PagerSwitchAction.ANIMATE,
            resolvePagerSwitchAction(currentPage = 0, currentPageOffsetFraction = 0.35f, targetPage = 0, pageCount = 5),
        )
        assertEquals(
            PagerSwitchAction.ANIMATE,
            resolvePagerSwitchAction(currentPage = 1, currentPageOffsetFraction = -0.12f, targetPage = 2, pageCount = 5),
        )
        assertEquals(
            PagerSwitchAction.SNAP,
            resolvePagerSwitchAction(currentPage = 0, currentPageOffsetFraction = 0f, targetPage = 4, pageCount = 5),
        )
        assertEquals(
            PagerSwitchAction.NONE,
            resolvePagerSwitchAction(currentPage = 0, currentPageOffsetFraction = 0f, targetPage = 5, pageCount = 5),
        )
    }

    @Test
    fun `feed load more triggers only when enabled and visible tail enters buffer`() {
        assertFalse(shouldTriggerFeedLoadMore(lastVisibleIndex = 4, totalItemsCount = 10, buffer = 4, enabled = true))
        assertTrue(shouldTriggerFeedLoadMore(lastVisibleIndex = 6, totalItemsCount = 10, buffer = 4, enabled = true))
        assertFalse(shouldTriggerFeedLoadMore(lastVisibleIndex = 9, totalItemsCount = 10, buffer = 4, enabled = false))
        assertFalse(shouldTriggerFeedLoadMore(lastVisibleIndex = -1, totalItemsCount = 10, buffer = 4, enabled = true))
        assertFalse(shouldTriggerFeedLoadMore(lastVisibleIndex = 0, totalItemsCount = 0, buffer = 4, enabled = true))
    }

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
    fun `formats youtube video meta cleanly and exposes tightened typography`() {
        assertEquals("UP甲 · ▷1.2万", formatYouTubeVideoMeta("UP甲", 12_000L, 0L))
        assertEquals("UP甲", formatYouTubeVideoMeta("UP甲", 0L, 0L))
        assertTrue(
            formatYouTubeVideoMeta("UP甲", 500L, 1_700_000_000L).startsWith("UP甲 · ▷500 · "),
        )
        assertEquals(15f, SmdafTypography.titleMedium.fontSize.value, 0.01f)
        assertEquals(19.5f, SmdafTypography.titleMedium.lineHeight.value, 0.01f)
        assertEquals(18.5f, SmdafTypography.titleLarge.fontSize.value, 0.01f)
    }
}
