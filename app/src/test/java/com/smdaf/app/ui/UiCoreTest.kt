package com.smdaf.app.ui

import androidx.compose.animation.core.Spring
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Density
import com.smdaf.app.feature.home.StripRevealMode
import com.smdaf.app.feature.home.computeStripRevealAction
import com.smdaf.app.feature.home.resolveFeedTabSlideDirection
import com.smdaf.app.feature.video.CLOSE_TOUCH_RELEASE_PROGRESS
import com.smdaf.app.feature.video.EXPAND_TOUCH_RELEASE_PROGRESS
import com.smdaf.app.feature.video.VIDEO_CLOSE_DURATION_MS
import com.smdaf.app.feature.video.VIDEO_EXPAND_DURATION_MS
import com.smdaf.app.feature.video.VideoOverlayPhase
import com.smdaf.app.feature.video.VideoOverlayTouchMode
import com.smdaf.app.feature.video.computeDefaultMiniPlayerRect
import com.smdaf.app.feature.video.computeVideoCloseFrame
import com.smdaf.app.feature.video.computeVideoExpandFrame
import com.smdaf.app.feature.video.resolveVideoOverlayTouchMode
import com.smdaf.app.feature.video.player.clampMiniPlayerPosition
import com.smdaf.app.navigation.VideoLaunchRect
import com.smdaf.app.ui.components.DoubleTapTracker
import com.smdaf.app.ui.components.FEED_CACHE_WINDOW_AHEAD_FRACTION
import com.smdaf.app.ui.components.FEED_CACHE_WINDOW_BEHIND_FRACTION
import com.smdaf.app.ui.components.FeedChromeState
import com.smdaf.app.ui.components.PagerSwitchAction
import com.smdaf.app.ui.components.YouTubeFeedFlingConfig
import com.smdaf.app.ui.components.computeHeaderScrollDelta
import com.smdaf.app.ui.components.formatYouTubeVideoMeta
import com.smdaf.app.ui.components.isHorizontalSlopExceeded
import com.smdaf.app.ui.components.resolveBottomBarVisibility
import com.smdaf.app.ui.components.resolvePagerSwitchAction
import com.smdaf.app.ui.components.shouldCollapseTopBar
import com.smdaf.app.ui.components.shouldTriggerFeedLoadMore
import com.smdaf.app.ui.designsystem.SmdafDesignTokens
import com.smdaf.app.ui.designsystem.SmdafIcons
import com.smdaf.app.ui.theme.NightMuted
import com.smdaf.app.ui.theme.NightText
import com.smdaf.app.ui.theme.SmdafTypography
import io.iamjosephmj.flinger.flings.FlingCalculator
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
        assertEquals(
            "https://i0.hdslb.com/bfs/archive/abc.jpg@1080w.webp",
            biliFitThumbnailUrl("https://i0.hdslb.com/bfs/archive/abc.jpg", 1080),
        )
        assertEquals(
            "https://i0.hdslb.com/bfs/archive/abc.jpg@100w.webp",
            biliFitThumbnailUrl("https://i0.hdslb.com/bfs/archive/abc.jpg@100w.webp", 1080),
        )
        assertEquals(
            "https://example.invalid/cover.jpg",
            biliFitThumbnailUrl("https://example.invalid/cover.jpg", 1080),
        )
        assertEquals(
            "https://i0.hdslb.com/bfs/archive/abc.jpg",
            biliFitThumbnailUrl("https://i0.hdslb.com/bfs/archive/abc.jpg", 0),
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
            SmdafIcons.MoreVertical,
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
        assertEquals("UP甲  1.2万", formatYouTubeVideoMeta("UP甲", 12_000L, 0L))
        assertEquals("UP甲", formatYouTubeVideoMeta("UP甲", 0L, 0L))
        assertTrue(
            formatYouTubeVideoMeta("UP甲", 500L, 1_700_000_000L).startsWith("UP甲  500  "),
        )
        assertEquals(16f, SmdafTypography.titleMedium.fontSize.value, 0.01f)
        assertEquals(19f, SmdafTypography.titleMedium.lineHeight.value, 0.01f)
        assertEquals(0.35f, SmdafTypography.titleMedium.letterSpacing.value, 0.01f)
        assertEquals(17f, SmdafTypography.titleLarge.fontSize.value, 0.01f)
        assertEquals(22f, SmdafTypography.titleLarge.lineHeight.value, 0.01f)
        assertTrue("Dark primary text should match crisp YouTube brightness", NightText.luminance() >= 0.98f)
        assertTrue("Dark secondary text should stay bright and readable", NightMuted.luminance() >= 0.40f)
    }

    @Test
    fun `scroll chrome visibility collapse and double tap detection behave predictably`() {
        // 下滑超过阈值隐藏底栏，上划超过阈值显现，到顶强制显示
        val (v1, acc1) = resolveBottomBarVisibility(true, 0f, -20f, isAtTop = false, thresholdPx = 50f)
        assertTrue(v1)
        assertEquals(-20f, acc1, 0.01f)
        val (v2, acc2) = resolveBottomBarVisibility(v1, acc1, -35f, isAtTop = false, thresholdPx = 50f)
        assertFalse(v2)
        assertEquals(0f, acc2, 0.01f)
        val (v3, _) = resolveBottomBarVisibility(v2, acc2, 60f, isAtTop = false, thresholdPx = 50f)
        assertTrue(v3)
        val (vTop, _) = resolveBottomBarVisibility(false, -30f, -10f, isAtTop = true, thresholdPx = 50f)
        assertTrue(vTop)

        // 顶栏离散收缩判定：顶部阈值内保持展开，超过阈值或离开首项进入收缩态
        assertFalse(shouldCollapseTopBar(firstVisibleItemIndex = 0, firstVisibleItemScrollOffset = 0, thresholdPx = 100f))
        assertFalse(shouldCollapseTopBar(firstVisibleItemIndex = 0, firstVisibleItemScrollOffset = 100, thresholdPx = 100f))
        assertTrue(shouldCollapseTopBar(firstVisibleItemIndex = 0, firstVisibleItemScrollOffset = 101, thresholdPx = 100f))
        assertTrue(shouldCollapseTopBar(firstVisibleItemIndex = 1, firstVisibleItemScrollOffset = 0, thresholdPx = 100f))

        // FeedChromeState 跨路由保活顶栏折叠态，双击回顶刷新重置
        val chrome = FeedChromeState()
        assertFalse(chrome.topBarCollapsed)
        chrome.updateTopBarCollapsed(true)
        assertTrue(chrome.topBarCollapsed)
        chrome.requestCurrentTabRefresh()
        assertFalse(chrome.topBarCollapsed)
        assertTrue(chrome.bottomBarVisible)

        // 零延迟双击追踪器
        val tracker = DoubleTapTracker(windowMillis = 300L)
        assertFalse(tracker.registerTap("mid:1", 1000L))
        assertTrue(tracker.registerTap("mid:1", 1200L))
        assertFalse(tracker.registerTap("mid:1", 1300L)) // 触发后重置，三连击不重复触发
        assertFalse(tracker.registerTap("mid:2", 1400L)) // 切换目标不误判双击
        assertFalse(tracker.registerTap("mid:2", 1900L)) // 超窗过期

        // 高清头像与缩略图尺寸超采样提升
        val (aw, ah) = computeHighResThumbnailSizePx(102, 102, resolutionMultiplier = 2f, minEdgePx = 240)
        assertEquals(240, aw)
        assertEquals(240, ah)
        val (cw, ch) = computeHighResThumbnailSizePx(1080, 648, resolutionMultiplier = 1.25f, minEdgePx = 720)
        assertEquals(1350, cw)
        assertEquals(810, ch)
    }

    @Test
    fun `youtube feed fling config matches Android OverScroller coasting instead of multi-second drift`() {
        assertEquals(0.015f, YouTubeFeedFlingConfig.scrollFriction, 0.0001f)
        assertEquals(0.84f, YouTubeFeedFlingConfig.decelerationFriction, 0.0001f)
        assertEquals(0.35f, YouTubeFeedFlingConfig.splineInflection, 0.0001f)
        assertEquals(0.5f, YouTubeFeedFlingConfig.splineStartTension, 0.0001f)

        val calculator = FlingCalculator(
            density = Density(density = 3f, fontScale = 1f),
            flingConfiguration = YouTubeFeedFlingConfig,
        )
        val briskDurationMs = calculator.flingDuration(8_000f)
        val briskDistancePx = calculator.flingDistance(8_000f)
        assertTrue("Expected crisp ~1.1s deceleration, got ${briskDurationMs}ms", briskDurationMs in 900L..1_400L)
        assertTrue("Expected full-feed glide ~3200px, got ${briskDistancePx}px", briskDistancePx in 2_500f..4_000f)
        assertTrue(FEED_CACHE_WINDOW_AHEAD_FRACTION in 0.25f..1.0f)
        assertTrue(FEED_CACHE_WINDOW_BEHIND_FRACTION in 0.2f..0.75f)
    }

    @Test
    fun `following tab slide direction tracks avatar order cleanly`() {
        assertEquals(1, resolveFeedTabSlideDirection(fromIndex = 0, toIndex = 2))
        assertEquals(-1, resolveFeedTabSlideDirection(fromIndex = 3, toIndex = 1))
        assertEquals(0, resolveFeedTabSlideDirection(fromIndex = 1, toIndex = 1))
        assertEquals(0, resolveFeedTabSlideDirection(fromIndex = -1, toIndex = 0))

        // 非上下滑动（水平拖动手势）防误触判定
        assertTrue(isHorizontalSlopExceeded(totalDx = 32f, totalDy = 6f, touchSlop = 24f))
        assertTrue(isHorizontalSlopExceeded(totalDx = -40f, totalDy = 10f, touchSlop = 24f))
        assertFalse(isHorizontalSlopExceeded(totalDx = 12f, totalDy = 2f, touchSlop = 24f)) // 普通单击抖动不拦截
        assertFalse(isHorizontalSlopExceeded(totalDx = 30f, totalDy = 35f, touchSlop = 24f)) // 纵向滑动不拦截
    }

    @Test
    fun `video overlay expand close geometry and free draggable miniplayer clamp behave cleanly`() {
        val launch = VideoLaunchRect(leftPx = 0f, topPx = 700f, widthPx = 1080f, heightPx = 607.5f)
        val start = computeVideoExpandFrame(
            progress = 0f,
            launchRect = launch,
            isFromMiniPlayer = false,
            screenWidthPx = 1080f,
            screenHeightPx = 2400f,
            statusBarPx = 96f,
            playerHeightPx = 607.5f,
        )
        assertEquals(700f, start.videoTopPx, 0.1f)
        assertEquals(0f, start.topBackdropAlpha, 0.01f)

        val lateExpand = computeVideoExpandFrame(
            progress = 0.8f,
            launchRect = launch,
            isFromMiniPlayer = false,
            screenWidthPx = 1080f,
            screenHeightPx = 2400f,
            statusBarPx = 96f,
            playerHeightPx = 607.5f,
        )
        assertTrue("Top backdrop should expand in second half", lateExpand.topBackdropAlpha > 0.5f)
        assertTrue(
            "Top backdrop should sit immediately above rising video canvas",
            lateExpand.topBackdropBottomPx > lateExpand.topBackdropTopPx,
        )
        assertTrue("Detail visible height should grow downward", lateExpand.detailVisibleHeightPx > start.detailVisibleHeightPx)

        val miniRect = computeDefaultMiniPlayerRect(
            screenWidthPx = 1080f,
            screenHeightPx = 2400f,
            statusBarPx = 96f,
            bottomOffsetPx = 180f,
            marginPx = 36f,
            minWidthPx = 528f,
            maxWidthPx = 684f,
        )
        // 默认关闭 MiniPlayer：详情在前 36% 淡出、画布向右下圆角收起并渐隐
        val closeDismissMid = computeVideoCloseFrame(
            progress = 0.4f,
            screenWidthPx = 1080f,
            screenHeightPx = 2400f,
            statusBarPx = 96f,
            playerHeightPx = 607.5f,
            targetMiniRect = miniRect,
            keepMiniPlayer = false,
        )
        assertEquals(0f, closeDismissMid.detailAlpha, 0.01f)
        assertEquals(0f, closeDismissMid.topBackdropTopPx, 0.01f)
        assertEquals(96f, closeDismissMid.topBackdropBottomPx, 0.01f)
        assertTrue(closeDismissMid.veilAlpha > 0.1f)
        assertTrue(closeDismissMid.videoCornerRadiusDp > 5f)
        val closeDismissEnd = computeVideoCloseFrame(
            progress = 1f,
            screenWidthPx = 1080f,
            screenHeightPx = 2400f,
            statusBarPx = 96f,
            playerHeightPx = 607.5f,
            targetMiniRect = miniRect,
            keepMiniPlayer = false,
        )
        assertEquals(0f, closeDismissEnd.videoAlpha, 0.01f)
        assertEquals(0f, closeDismissEnd.veilAlpha, 0.01f)

        // 开启 MiniPlayer：精准落位右下角悬浮小窗且保持 1f 不透明无缝交接
        val closeMiniEnd = computeVideoCloseFrame(
            progress = 1f,
            screenWidthPx = 1080f,
            screenHeightPx = 2400f,
            statusBarPx = 96f,
            playerHeightPx = 607.5f,
            targetMiniRect = miniRect,
            keepMiniPlayer = true,
        )
        assertEquals(miniRect.leftPx, closeMiniEnd.videoLeftPx, 0.1f)
        assertEquals(miniRect.topPx, closeMiniEnd.videoTopPx, 0.1f)
        assertEquals(miniRect.widthPx, closeMiniEnd.videoWidthPx, 0.1f)
        assertEquals(12f, closeMiniEnd.videoCornerRadiusDp, 0.01f)
        assertEquals(1f, closeMiniEnd.videoAlpha, 0.01f)

        // 悬浮小窗自由拖动：仅限幅在安全区内，不自动吸边
        val (midX, midY) = clampMiniPlayerPosition(x = 240f, y = 800f, minX = 36f, maxX = 520f, minY = 120f, maxY = 1900f)
        assertEquals(240f, midX, 0.01f)
        assertEquals(800f, midY, 0.01f)
        val (clampedX, clampedY) = clampMiniPlayerPosition(x = -50f, y = 2500f, minX = 36f, maxX = 520f, minY = 120f, maxY = 1900f)
        assertEquals(36f, clampedX, 0.01f)
        assertEquals(1900f, clampedY, 0.01f)

        // 转场时长放缓、展开/关闭中途短暂禁触控并在尾段提前释放
        assertTrue(VIDEO_EXPAND_DURATION_MS >= 440)
        assertTrue(VIDEO_CLOSE_DURATION_MS >= 400)
        assertEquals(
            VideoOverlayTouchMode.BLOCK_ALL,
            resolveVideoOverlayTouchMode(VideoOverlayPhase.EXPANDING, EXPAND_TOUCH_RELEASE_PROGRESS - 0.1f),
        )
        assertEquals(
            VideoOverlayTouchMode.INTERACTIVE,
            resolveVideoOverlayTouchMode(VideoOverlayPhase.EXPANDING, EXPAND_TOUCH_RELEASE_PROGRESS),
        )
        assertEquals(
            VideoOverlayTouchMode.INTERACTIVE,
            resolveVideoOverlayTouchMode(VideoOverlayPhase.SETTLED, 1f),
        )
        assertEquals(
            VideoOverlayTouchMode.BLOCK_ALL,
            resolveVideoOverlayTouchMode(VideoOverlayPhase.CLOSING, CLOSE_TOUCH_RELEASE_PROGRESS - 0.1f),
        )
        assertEquals(
            VideoOverlayTouchMode.PASS_THROUGH_UNDERLYING,
            resolveVideoOverlayTouchMode(VideoOverlayPhase.CLOSING, CLOSE_TOUCH_RELEASE_PROGRESS),
        )
    }
}
