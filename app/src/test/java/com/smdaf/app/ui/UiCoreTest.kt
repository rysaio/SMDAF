package com.smdaf.app.ui

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.smdaf.app.ui.components.HORIZONTAL_PAGER_TOUCH_SLOP_RATIO
import com.smdaf.app.ui.components.PagerAxisLock
import com.smdaf.app.ui.components.PushPopLayerRole
import com.smdaf.app.ui.components.computeHeaderScrollDelta
import com.smdaf.app.ui.components.isPagerSettlingNearRest
import com.smdaf.app.ui.components.isPagerUserScrollAllowed
import com.smdaf.app.ui.components.resolvePagerAxisLock
import com.smdaf.app.ui.components.resolvePagerSlideHopIndex
import com.smdaf.app.ui.components.resolvePushPopMountedLayers
import com.smdaf.app.ui.components.shouldEmitPagerSettledPage
import org.junit.Assert.assertFalse
import com.smdaf.app.ui.designsystem.SmdafIcons
import com.smdaf.app.ui.designsystem.SmdafMotion
import com.smdaf.app.ui.designsystem.SmdafSquircleShape
import com.smdaf.app.ui.designsystem.computePushPopParallaxTransform
import com.smdaf.app.ui.designsystem.computeWalletCardTransform
import com.smdaf.app.ui.designsystem.computeWalletCarouselTransform
import com.smdaf.app.ui.designsystem.computeWalletStackOverlapDp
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
            SmdafIcons.Discover,
            SmdafIcons.Profile,
            SmdafIcons.ChevronRight,
            SmdafIcons.Back,
            SmdafIcons.Close,
            SmdafIcons.Settings,
            SmdafIcons.Play,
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
            SmdafIcons.ShieldCheck,
        )
        icons.forEach { icon ->
            assertTrue("Icon ${icon.name} should have positive defaultWidth", icon.defaultWidth.value > 0f)
            assertTrue("Icon ${icon.name} should have positive defaultHeight", icon.defaultHeight.value > 0f)
        }
    }

    @Test
    fun `wallet carousel transform elevates center card and shrinks side cards continuously`() {
        val center = computeWalletCarouselTransform(signedPageOffset = 0f, densityPx = 3f)
        val right = computeWalletCarouselTransform(signedPageOffset = 1f, densityPx = 3f)
        val left = computeWalletCarouselTransform(signedPageOffset = -1f, densityPx = 3f)
        val farRight = computeWalletCarouselTransform(signedPageOffset = 2f, densityPx = 3f)

        assertEquals(1f, center.scale, 0.0001f)
        assertEquals(1f, center.alpha, 0.0001f)
        assertTrue(center.translationY < 0f)
        assertTrue(center.elevationDp > right.elevationDp)
        assertTrue(center.zIndex > right.zIndex && right.zIndex > farRight.zIndex)

        assertTrue(right.scale < center.scale && farRight.scale < right.scale)
        assertTrue(right.alpha < center.alpha && farRight.alpha < right.alpha)
        assertTrue(right.translationY > center.translationY)
        assertTrue(right.translationX < 0f && left.translationX > 0f)
        assertEquals(right.scale, left.scale, 0.0001f)
        assertEquals(right.alpha, left.alpha, 0.0001f)
        assertTrue(right.rotationZ > 0f && left.rotationZ < 0f)
    }

    @Test
    fun `squircle shape creates generic outline and falls back on zero radius or size`() {
        val density = Density(2f)
        val squircle = SmdafSquircleShape(26.dp)
        val outline = squircle.createOutline(Size(300f, 400f), LayoutDirection.Ltr, density)
        assertTrue(outline is Outline.Generic)
        assertEquals(SmdafSquircleShape(26.dp), squircle)

        val rectOutline = SmdafSquircleShape(0.dp).createOutline(Size(100f, 100f), LayoutDirection.Ltr, density)
        assertTrue(rectOutline is Outline.Rectangle)

        val emptyOutline = squircle.createOutline(Size(0f, 100f), LayoutDirection.Ltr, density)
        assertTrue(emptyOutline is Outline.Rectangle)
    }

    @Test
    fun `wallet stack overlap increases with index so top creators expose larger area`() {
        val top0 = computeWalletStackOverlapDp(0)
        val top1 = computeWalletStackOverlapDp(1)
        val top2 = computeWalletStackOverlapDp(2)
        val deep3 = computeWalletStackOverlapDp(3)
        val deep8 = computeWalletStackOverlapDp(8)

        assertTrue(top0 < top1 && top1 < top2 && top2 < deep3)
        assertEquals(deep3, deep8, 0.0001f)
    }

    @Test
    fun `pop parallax moves both pages rightward with outer page strictly slower than exiting page`() {
        val width = 1080f
        val start = computePushPopParallaxTransform(progress = 0f, isPop = true, widthPx = width)
        val mid = computePushPopParallaxTransform(progress = 0.5f, isPop = true, widthPx = width)
        val end = computePushPopParallaxTransform(progress = 1f, isPop = true, widthPx = width)

        assertEquals(0f, start.topOffsetX, 0.01f)
        assertEquals(-width * SmdafMotion.NAV_PARALLAX_RATIO, start.underOffsetX, 0.01f)
        assertEquals(SmdafMotion.NAV_SCRIM_MAX_ALPHA, start.underScrimAlpha, 0.0001f)
        assertEquals(0f, start.topEdgeShadowAlpha, 0.0001f)

        assertEquals(width, end.topOffsetX, 0.01f)
        assertEquals(0f, end.underOffsetX, 0.01f)
        assertEquals(0f, end.underScrimAlpha, 0.0001f)
        assertEquals(0f, end.topEdgeShadowAlpha, 0.0001f)
        assertTrue(mid.topEdgeShadowAlpha > 0.9f)

        var previous = start
        for (step in 1..10) {
            val current = computePushPopParallaxTransform(progress = step / 10f, isPop = true, widthPx = width)
            val topDelta = current.topOffsetX - previous.topOffsetX
            val underDelta = current.underOffsetX - previous.underOffsetX
            assertTrue("Exiting page must move rightward at step $step", topDelta > 0f)
            assertTrue("Outer page must move rightward at step $step", underDelta > 0f)
            assertTrue("Outer page must move slower than exiting page at step $step", underDelta < topDelta)
            assertEquals(SmdafMotion.NAV_PARALLAX_RATIO, underDelta / topDelta, 0.001f)
            previous = current
        }
    }

    @Test
    fun `push parallax slides new page from right and recedes outer page slowly to left`() {
        val width = 1080f
        val start = computePushPopParallaxTransform(progress = 0f, isPop = false, widthPx = width)
        val mid = computePushPopParallaxTransform(progress = 0.5f, isPop = false, widthPx = width)
        val end = computePushPopParallaxTransform(progress = 1f, isPop = false, widthPx = width)

        assertEquals(width, start.topOffsetX, 0.01f)
        assertEquals(0f, start.underOffsetX, 0.01f)
        assertEquals(0f, start.underScrimAlpha, 0.0001f)

        assertEquals(0f, end.topOffsetX, 0.01f)
        assertEquals(-width * SmdafMotion.NAV_PARALLAX_RATIO, end.underOffsetX, 0.01f)
        assertEquals(SmdafMotion.NAV_SCRIM_MAX_ALPHA, end.underScrimAlpha, 0.0001f)

        val topTravel = start.topOffsetX - mid.topOffsetX
        val underTravel = start.underOffsetX - mid.underOffsetX
        assertTrue(topTravel > 0f && underTravel > 0f)
        assertEquals(SmdafMotion.NAV_PARALLAX_RATIO, underTravel / topTravel, 0.001f)
    }

    @Test
    fun `pager slide hop compresses distant jumps to single adjacent slide while keeping nearby slides direct`() {
        assertNull(resolvePagerSlideHopIndex(currentPage = 0, targetPage = 1, pageCount = 10))
        assertNull(resolvePagerSlideHopIndex(currentPage = 0, targetPage = 2, pageCount = 10))
        assertNull(resolvePagerSlideHopIndex(currentPage = 3, targetPage = 1, pageCount = 10))
        assertEquals(5, resolvePagerSlideHopIndex(currentPage = 0, targetPage = 6, pageCount = 10))
        assertEquals(2, resolvePagerSlideHopIndex(currentPage = 8, targetPage = 1, pageCount = 10))
        assertNull(resolvePagerSlideHopIndex(currentPage = 0, targetPage = 12, pageCount = 10))
    }

    @Test
    fun `pager axis lock favors vertical scroll over diagonal swipes while keeping natural horizontal swipes responsive`() {
        val verticalSlop = 24f

        assertTrue(HORIZONTAL_PAGER_TOUCH_SLOP_RATIO in 1.3f..1.6f)

        // 未越过阈值时保持未判定，不误抢点击或微抖动
        assertEquals(
            PagerAxisLock.UNDECIDED,
            resolvePagerAxisLock(dx = 16f, dy = 12f, verticalSlopPx = verticalSlop),
        )
        // 仅略超 1x 垂直阈值但未达 1.45x 水平门槛的轻度横向偏移，仍保持未判定
        assertEquals(
            PagerAxisLock.UNDECIDED,
            resolvePagerAxisLock(dx = 30f, dy = 8f, verticalSlopPx = verticalSlop),
        )
        // 纯上下滑动及 45°~53° 斜向滑动仍优先锁死垂直滚动
        assertEquals(
            PagerAxisLock.VERTICAL,
            resolvePagerAxisLock(dx = 0f, dy = 26f, verticalSlopPx = verticalSlop),
        )
        assertEquals(
            PagerAxisLock.VERTICAL,
            resolvePagerAxisLock(dx = 26f, dy = 26f, verticalSlopPx = verticalSlop),
        )
        assertEquals(
            PagerAxisLock.VERTICAL,
            resolvePagerAxisLock(dx = -34f, dy = -26f, verticalSlopPx = verticalSlop),
        )
        // 自然带轻微弧度（约 25°~32°）的横向滑动即可顺畅触发水平切页
        assertEquals(
            PagerAxisLock.HORIZONTAL,
            resolvePagerAxisLock(dx = 38f, dy = 18f, verticalSlopPx = verticalSlop),
        )
        assertEquals(
            PagerAxisLock.HORIZONTAL,
            resolvePagerAxisLock(dx = -44f, dy = 22f, verticalSlopPx = verticalSlop),
        )
    }

    @Test
    fun `pager settling unlock only triggers during final coast near target page`() {
        // 静止或用户手指仍在拖动时绝不解锁屏蔽
        assertFalse(
            isPagerSettlingNearRest(
                isScrollInProgress = false,
                isDragged = false,
                currentPage = 1,
                targetPage = 1,
                currentPageOffsetFraction = 0f,
            ),
        )
        assertFalse(
            isPagerSettlingNearRest(
                isScrollInProgress = true,
                isDragged = true,
                currentPage = 1,
                targetPage = 1,
                currentPageOffsetFraction = 0.02f,
            ),
        )
        // 跨页途中或剩余偏移仍较大时保持可连续横滑接管
        assertFalse(
            isPagerSettlingNearRest(
                isScrollInProgress = true,
                isDragged = false,
                currentPage = 0,
                targetPage = 1,
                currentPageOffsetFraction = 0.04f,
            ),
        )
        assertFalse(
            isPagerSettlingNearRest(
                isScrollInProgress = true,
                isDragged = false,
                currentPage = 1,
                targetPage = 1,
                currentPageOffsetFraction = -0.18f,
            ),
        )
        // 脱手后已到目标页且仅剩末端微偏移时放行，避免抢占紧随其后的竖滑
        assertTrue(
            isPagerSettlingNearRest(
                isScrollInProgress = true,
                isDragged = false,
                currentPage = 1,
                targetPage = 1,
                currentPageOffsetFraction = -0.04f,
            ),
        )
        assertTrue(
            isPagerSettlingNearRest(
                isScrollInProgress = true,
                isDragged = false,
                currentPage = 0,
                targetPage = 0,
                currentPageOffsetFraction = 0.06f,
            ),
        )
    }

    @Test
    fun `pager settled sync ignores intermediate slideToPage hop index and only emits genuine page settles`() {
        // slideToPage(4) 预跳到 hopIndex = 3 时短暂结束滚动，不得误回调 selected = 3（左侧一位）
        assertFalse(
            shouldEmitPagerSettledPage(
                isScrollInProgress = false,
                settledPage = 3,
                selectedIndex = 4,
                programmaticTargetPage = 4,
            ),
        )
        // 仍在滚动中不回调
        assertFalse(
            shouldEmitPagerSettledPage(
                isScrollInProgress = true,
                settledPage = 2,
                selectedIndex = 0,
                programmaticTargetPage = null,
            ),
        )
        // 落定页与当前选中一致时不重复回调
        assertFalse(
            shouldEmitPagerSettledPage(
                isScrollInProgress = false,
                settledPage = 4,
                selectedIndex = 4,
                programmaticTargetPage = 4,
            ),
        )
        // 用户手势翻页正常落定到新页时回调同步
        assertTrue(
            shouldEmitPagerSettledPage(
                isScrollInProgress = false,
                settledPage = 2,
                selectedIndex = 1,
                programmaticTargetPage = null,
            ),
        )
    }

    @Test
    fun `pager user scroll gate blocks accidental feed drag during programmatic slideToPage`() {
        assertTrue(
            isPagerUserScrollAllowed(
                userScrollEnabled = true,
                isSettlingNearRest = false,
                isProgrammaticScroll = false,
            ),
        )
        assertFalse(
            isPagerUserScrollAllowed(
                userScrollEnabled = true,
                isSettlingNearRest = false,
                isProgrammaticScroll = true,
            ),
        )
        assertFalse(
            isPagerUserScrollAllowed(
                userScrollEnabled = true,
                isSettlingNearRest = true,
                isProgrammaticScroll = false,
            ),
        )
        assertFalse(
            isPagerUserScrollAllowed(
                userScrollEnabled = false,
                isSettlingNearRest = false,
                isProgrammaticScroll = false,
            ),
        )
    }

    @Test
    fun `push pop mounted layers keep root warm while occluded without duplicating active layers`() {
        val idleAtRoot = resolvePushPopMountedLayers(
            rootEntry = "root",
            rootKey = "1:root",
            idleEntry = "root",
            idleKey = "1:root",
            underEntry = null,
            underKey = null,
            topEntry = null,
            topKey = null,
        )
        assertEquals(listOf("1:root" to PushPopLayerRole.IDLE), idleAtRoot.map { it.key to it.role })

        val idleAtVideo = resolvePushPopMountedLayers(
            rootEntry = "root",
            rootKey = "1:root",
            idleEntry = "video-1",
            idleKey = "2:video-1",
            underEntry = null,
            underKey = null,
            topEntry = null,
            topKey = null,
        )
        assertEquals(
            listOf(
                "1:root" to PushPopLayerRole.OCCLUDED_ROOT,
                "2:video-1" to PushPopLayerRole.IDLE,
            ),
            idleAtVideo.map { it.key to it.role },
        )

        val poppingVideoToRoot = resolvePushPopMountedLayers(
            rootEntry = "root",
            rootKey = "1:root",
            idleEntry = "root",
            idleKey = "1:root",
            underEntry = "root",
            underKey = "1:root",
            topEntry = "video-1",
            topKey = "2:video-1",
        )
        assertEquals(
            listOf(
                "1:root" to PushPopLayerRole.UNDER,
                "2:video-1" to PushPopLayerRole.TOP,
            ),
            poppingVideoToRoot.map { it.key to it.role },
        )

        val poppingNestedVideoToSearch = resolvePushPopMountedLayers(
            rootEntry = "root",
            rootKey = "1:root",
            idleEntry = "search-results",
            idleKey = "2:search-results",
            underEntry = "search-results",
            underKey = "2:search-results",
            topEntry = "video-2",
            topKey = "3:video-2",
        )
        assertEquals(
            listOf(
                "1:root" to PushPopLayerRole.OCCLUDED_ROOT,
                "2:search-results" to PushPopLayerRole.UNDER,
                "3:video-2" to PushPopLayerRole.TOP,
            ),
            poppingNestedVideoToSearch.map { it.key to it.role },
        )
    }
}
