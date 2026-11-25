package com.smdaf.app.ui

import com.smdaf.app.ui.components.computeHeaderScrollDelta
import com.smdaf.app.ui.designsystem.SmdafIcons
import com.smdaf.app.ui.designsystem.SmdafMotion
import com.smdaf.app.ui.designsystem.computeWalletCardTransform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** UI 基础设施回归测试：高刷显示模式协商与可折叠头部偏移计算。 */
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
    fun `smoothStep clamps boundaries and progresses monotonically`() {
        assertEquals(0f, SmdafMotion.smoothStep(-0.5f), 0.0001f)
        assertEquals(0f, SmdafMotion.smoothStep(0f), 0.0001f)
        assertEquals(0.5f, SmdafMotion.smoothStep(0.5f), 0.0001f)
        assertEquals(1f, SmdafMotion.smoothStep(1f), 0.0001f)
        assertEquals(1f, SmdafMotion.smoothStep(1.5f), 0.0001f)

        var previous = 0f
        for (step in 1..20) {
            val current = SmdafMotion.smoothStep(step / 20f)
            assertTrue("smoothStep must stay monotonic at step $step", current >= previous)
            previous = current
        }
    }

    @Test
    fun `wallet card transform stays neutral inside viewport and transitions continuously at edges`() {
        val resting = computeWalletCardTransform(
            itemOffset = 120,
            itemSize = 600,
            viewportEnd = 2000,
            densityPx = 3f,
        )
        assertEquals(1f, resting.scale, 0.0001f)
        assertEquals(0f, resting.translationY, 0.0001f)
        assertEquals(0f, resting.dimAlpha, 0.0001f)

        // 顶部刚离开视口边界连续性（offset = 0 与 -1 之间无阶跃）
        val atTopEdge = computeWalletCardTransform(
            itemOffset = 0,
            itemSize = 600,
            viewportEnd = 2000,
            densityPx = 3f,
        )
        val slightlyAbove = computeWalletCardTransform(
            itemOffset = -1,
            itemSize = 600,
            viewportEnd = 2000,
            densityPx = 3f,
        )
        assertTrue(kotlin.math.abs(slightlyAbove.scale - atTopEdge.scale) < 0.001f)
        assertTrue(kotlin.math.abs(slightlyAbove.translationY - atTopEdge.translationY) < 1f)

        // 顶部深退让收敛
        val halfAbove = computeWalletCardTransform(
            itemOffset = -300,
            itemSize = 600,
            viewportEnd = 2000,
            densityPx = 3f,
        )
        val fullAbove = computeWalletCardTransform(
            itemOffset = -900,
            itemSize = 600,
            viewportEnd = 2000,
            densityPx = 3f,
        )
        assertTrue(halfAbove.scale < 1f && fullAbove.scale < halfAbove.scale)
        assertEquals(0.962f, fullAbove.scale, 0.001f)
        assertEquals(0.055f, fullAbove.dimAlpha, 0.001f)

        // 底部进入温和上托且数值有限不越界
        val enteringBottom = computeWalletCardTransform(
            itemOffset = 1950,
            itemSize = 600,
            viewportEnd = 2000,
            densityPx = 3f,
        )
        assertTrue(enteringBottom.scale in 0.98f..1f)
        assertTrue(enteringBottom.translationY > 0f && enteringBottom.translationY <= 18f)
        assertEquals(0f, enteringBottom.dimAlpha, 0.0001f)
    }

    @Test
    fun `design system icons expose valid vector viewports`() {
        val icons = listOf(
            SmdafIcons.Home,
            SmdafIcons.Search,
            SmdafIcons.Profile,
            SmdafIcons.ChevronRight,
            SmdafIcons.Back,
            SmdafIcons.Settings,
            SmdafIcons.Play,
            SmdafIcons.Check,
            SmdafIcons.Refresh,
        )
        icons.forEach { icon ->
            assertTrue("Icon ${icon.name} should have positive defaultWidth", icon.defaultWidth.value > 0f)
            assertTrue("Icon ${icon.name} should have positive defaultHeight", icon.defaultHeight.value > 0f)
        }
    }
}
