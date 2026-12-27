package com.smdaf.app.ui

import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VectorConverter
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.scene.OverlayScene
import androidx.navigation3.scene.SceneStrategyScope
import com.smdaf.app.navigation.AppNavigator
import com.smdaf.app.navigation.AppRoute
import com.smdaf.app.ui.components.DoubleTapTracker
import com.smdaf.app.ui.components.FEED_CACHE_WINDOW_AHEAD_FRACTION
import com.smdaf.app.ui.components.FEED_CACHE_WINDOW_BEHIND_FRACTION
import com.smdaf.app.ui.components.FeedChromeState
import com.smdaf.app.ui.components.IndexedNavKey
import com.smdaf.app.ui.components.PageMotion
import com.smdaf.app.ui.components.PagerSwitchAction
import com.smdaf.app.ui.components.ROUTE_METADATA
import com.smdaf.app.ui.components.VideoOverlayStrategy
import com.smdaf.app.ui.components.SmdafImageViewerItem
import com.smdaf.app.ui.components.buildIndexedNavStack
import com.smdaf.app.ui.components.computeHeaderScrollDelta
import com.smdaf.app.ui.components.resolveViewerInitialIndex
import com.smdaf.app.ui.components.formatYouTubeVideoMeta
import com.smdaf.app.ui.components.isHorizontalSlopExceeded
import com.smdaf.app.ui.components.normalizeBilibiliImageUrl
import com.smdaf.app.ui.components.pageMotion
import com.smdaf.app.ui.components.parseIndexedNavDepth
import com.smdaf.app.ui.components.resolveActiveNavDepth
import com.smdaf.app.ui.components.resolveBottomBarVisibility
import com.smdaf.app.ui.components.resolvePagerSwitchAction
import com.smdaf.app.ui.components.resolveSmdafImageSpec
import com.smdaf.app.ui.components.resolveVideoCoverSpec
import com.smdaf.app.ui.components.resolveYouTubeCardSkeletonTitleTopPadding
import com.smdaf.app.ui.components.shouldCollapseTopBar
import com.smdaf.app.ui.components.shouldTriggerFeedLoadMore
import com.smdaf.app.ui.components.sheetContentColor
import com.smdaf.app.ui.components.videoCardTransitionKey
import com.smdaf.app.ui.components.videoCoverTransitionKey
import com.smdaf.app.ui.designsystem.SmdafIcons
import com.smdaf.app.ui.designsystem.SmdafMotionTokens
import com.smdaf.app.ui.designsystem.SmdafNoIndication
import com.smdaf.app.ui.theme.APP_FONT_SCALE_MAX
import com.smdaf.app.ui.theme.Ink
import com.smdaf.app.ui.theme.NightText
import com.smdaf.app.ui.theme.computeAppDimOverlayAlpha
import com.smdaf.app.ui.theme.computeClampedControlDp
import com.smdaf.app.ui.theme.computeDampedAppFontScale
import com.smdaf.app.ui.theme.smdafColorScheme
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
    fun `selects highest integer multiple refresh rate for 60fps video playback`() {
        val modes144 = listOf(
            DisplayModeSpec(modeId = 1, physicalWidth = 1080, physicalHeight = 2400, refreshRate = 60f),
            DisplayModeSpec(modeId = 2, physicalWidth = 1080, physicalHeight = 2400, refreshRate = 90f),
            DisplayModeSpec(modeId = 3, physicalWidth = 1080, physicalHeight = 2400, refreshRate = 120f),
            DisplayModeSpec(modeId = 4, physicalWidth = 1080, physicalHeight = 2400, refreshRate = 144f),
        )
        // 60fps / 59.94fps 在 144Hz 屏上优先选择 120Hz（2x 整数倍），避免 144Hz 非整倍步进抖动
        assertEquals(3, selectPlaybackDisplayMode(1080, 2400, 60f, modes144)?.modeId)
        assertEquals(3, selectPlaybackDisplayMode(1080, 2400, 59.94f, modes144)?.modeId)
        // 30fps 常规视频保持最高刷新率（144Hz），避免切屏闪烁
        assertEquals(4, selectPlaybackDisplayMode(1080, 2400, 30f, modes144)?.modeId)

        // 90/60Hz 屏播放 60fps 时选择 60Hz（1x 整数倍），避免 90Hz 3:2 抖动
        val modes90 = listOf(
            DisplayModeSpec(modeId = 1, physicalWidth = 1080, physicalHeight = 2400, refreshRate = 60f),
            DisplayModeSpec(modeId = 2, physicalWidth = 1080, physicalHeight = 2400, refreshRate = 90f),
        )
        assertEquals(1, selectPlaybackDisplayMode(1080, 2400, 60f, modes90)?.modeId)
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
            SmdafIcons.ListPlus,
            SmdafIcons.ListVideo,
            SmdafIcons.SkipNext,
            SmdafIcons.SkipPrevious,
            SmdafIcons.ArrowUpDown,
            SmdafIcons.Plus,
            SmdafIcons.ChevronDown,
            SmdafIcons.ChevronUp,
            SmdafIcons.Star,
            SmdafIcons.ThumbUp,
            SmdafIcons.ThumbUpOutline,
            SmdafIcons.ThumbDownOutline,
            SmdafIcons.StarOutline,
            SmdafIcons.ShareOutline,
            SmdafIcons.ThumbUpFilled,
            SmdafIcons.ThumbDownFilled,
            SmdafIcons.StarFilled,
            SmdafIcons.ShareFilled,
            SmdafIcons.ShieldCheck,
            SmdafIcons.MoreHorizontal,
            SmdafIcons.MoreHorizontalDots,
            SmdafIcons.MoreVertical,
            SmdafIcons.Minimize,
            SmdafIcons.Copy,
            SmdafIcons.Brightness,
        )
        icons.forEach { icon ->
            assertTrue("Icon ${icon.name} should have positive defaultWidth", icon.defaultWidth.value > 0f)
            assertTrue("Icon ${icon.name} should have positive defaultHeight", icon.defaultHeight.value > 0f)
        }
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
        // 向下浏览未达到最低阈值且未触底时不提前触发；达到阈值或短列表触底时触发
        assertFalse(
            shouldTriggerFeedLoadMore(
                lastVisibleIndex = 2,
                totalItemsCount = 7,
                buffer = 6,
                enabled = true,
                minLastVisibleIndex = 4,
            ),
        )
        assertTrue(
            shouldTriggerFeedLoadMore(
                lastVisibleIndex = 4,
                totalItemsCount = 10,
                buffer = 6,
                enabled = true,
                minLastVisibleIndex = 4,
            ),
        )
        assertTrue(
            shouldTriggerFeedLoadMore(
                lastVisibleIndex = 2,
                totalItemsCount = 3,
                buffer = 6,
                enabled = true,
                minLastVisibleIndex = 4,
            ),
        )
    }

    @Test
    fun `formats youtube video meta cleanly`() {
        assertEquals("UP甲  1.2万", formatYouTubeVideoMeta("UP甲", 12_000L, 0L))
        assertEquals("UP甲", formatYouTubeVideoMeta("UP甲", 0L, 0L))
        assertTrue(
            formatYouTubeVideoMeta("UP甲", 500L, 1_700_000_000L).startsWith("UP甲  500  "),
        )
        assertEquals(0.00f, computeAppDimOverlayAlpha(1.00f), 0.0001f)
        assertEquals(0.10f, computeAppDimOverlayAlpha(0.90f), 0.0001f)
        assertEquals(0.30f, computeAppDimOverlayAlpha(0.70f), 0.0001f)
        assertEquals(0.70f, computeAppDimOverlayAlpha(0.10f), 0.0001f)
        assertEquals(16f * 0.95f, computeClampedControlDp(16f, fontScale = 0.70f), 0.001f)
        assertEquals(16f, computeClampedControlDp(16f, fontScale = 1.00f), 0.001f)
        assertEquals(16f * 1.05f, computeClampedControlDp(16f, fontScale = 1.50f), 0.001f)

        // 全局大字号阻尼：默认(1.0)与偏小原样透传，系统调大后温和增长并封顶
        assertEquals(0.85f, computeDampedAppFontScale(0.85f), 0.0001f)
        assertEquals(1.00f, computeDampedAppFontScale(1.00f), 0.0001f)
        assertEquals(1.0525f, computeDampedAppFontScale(1.15f), 0.0001f)
        assertEquals(1.07f, computeDampedAppFontScale(1.20f), 0.0001f)
        assertEquals(1.105f, computeDampedAppFontScale(1.30f), 0.0001f)
        assertEquals(APP_FONT_SCALE_MAX, computeDampedAppFontScale(1.50f), 0.0001f)
        assertEquals(APP_FONT_SCALE_MAX, computeDampedAppFontScale(2.00f), 0.0001f)
        assertEquals(1.00f, computeDampedAppFontScale(Float.NaN), 0.0001f)
        assertEquals(1.00f, computeDampedAppFontScale(0f), 0.0001f)
    }

    @Test
    fun `bottom sheet content color adapts to light and dark color schemes`() {
        val darkScheme = smdafColorScheme(darkTheme = true)
        val darkText = sheetContentColor(darkScheme)
        assertEquals(NightText, darkText)
        assertTrue("Dark sheet text should stay legible and softly toned on dark container", darkText.luminance() in 0.80f..0.92f)
        assertTrue("Dark sheet surface should stay dark", darkScheme.surfaceContainerLow.luminance() < 0.2f)

        val lightScheme = smdafColorScheme(darkTheme = false)
        val lightText = sheetContentColor(lightScheme)
        assertEquals(Ink, lightText)
        assertTrue("Light sheet text should stay dark on light container", lightText.luminance() < 0.1f)
        assertTrue("Light sheet surface should stay bright", lightScheme.surfaceContainerLow.luminance() > 0.8f)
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

        // FeedChromeState 默认不自动收回上下边栏，开启后按滚动显隐；关注页 UP 栏手动展开/缩回与该开关解耦
        val chrome = FeedChromeState()
        assertFalse(chrome.autoCollapseBars)
        assertFalse(chrome.topBarCollapsed)
        chrome.updateTopBarCollapsed(true)
        assertTrue(chrome.topBarCollapsed)
        // 默认不自动收回时，下滑不会隐藏底栏
        chrome.onVerticalScrollDelta(deltaY = -80f, isAtTop = false, thresholdPx = 40f)
        assertTrue(chrome.bottomBarVisible)

        // 关注页顶部单击「关注」不进入手动展开；下滑后单击弹出初始态，非顶部继续下滑不自动收回，仅再单击「关注」或回顶后重置
        chrome.updateTopBarCollapsed(false)
        chrome.toggleFollowingStrip()
        assertTrue(chrome.followingStripVisible)
        chrome.updateTopBarCollapsed(true)
        chrome.updateFollowingStripVisible(false)
        chrome.revealBottomBarFromReturn()
        assertFalse(chrome.followingStripVisible)
        chrome.toggleFollowingStrip()
        assertTrue(chrome.followingStripVisible)
        chrome.onVerticalScrollDelta(deltaY = -50f, isAtTop = false, thresholdPx = 40f)
        chrome.updateHomePage(0)
        chrome.onVerticalScrollDelta(deltaY = 50f, isAtTop = true, thresholdPx = 40f)
        chrome.requestHomeReselect()
        chrome.updateHomePage(1)
        chrome.updateTopBarCollapsed(true)
        assertTrue(chrome.followingStripVisible)
        chrome.toggleFollowingStrip()
        assertFalse(chrome.followingStripVisible)
        chrome.toggleFollowingStrip()
        assertTrue(chrome.followingStripVisible)
        assertTrue(chrome.bottomBarVisible)

        // 开启上下边栏自动收回后，下滑隐藏底栏，回到顶层或关闭开关立即恢复显示
        chrome.updateAutoCollapseBars(true)
        chrome.requestHomeReselect()
        assertFalse(chrome.topBarCollapsed)
        assertTrue(chrome.bottomBarVisible)
        assertEquals(2, chrome.homeReselectNonce)
        chrome.onVerticalScrollDelta(deltaY = -80f, isAtTop = false, thresholdPx = 40f)
        assertFalse(chrome.bottomBarVisible)
        val beforeReveal = chrome.bottomBarReturnRevealNonce
        chrome.revealBottomBarFromReturn()
        assertTrue(chrome.bottomBarVisible)
        assertEquals(beforeReveal + 1, chrome.bottomBarReturnRevealNonce)
        chrome.onVerticalScrollDelta(deltaY = -80f, isAtTop = false, thresholdPx = 40f)
        assertFalse(chrome.bottomBarVisible)
        chrome.updateAutoCollapseBars(false)
        assertTrue(chrome.bottomBarVisible)

        // 统一弹层与下拉面板动效：基于官方 Compose Animation Core 临界阻尼弹簧，严格单调无过冲、到位无回弹
        val motion = SmdafMotionTokens()
        val enterSpring = motion.sheetEnterSpring()
        val exitSpring = motion.sheetExitSpring()
        assertEquals(Spring.DampingRatioNoBouncy, enterSpring.dampingRatio, 0.0001f)
        assertEquals(Spring.DampingRatioNoBouncy, exitSpring.dampingRatio, 0.0001f)
        assertTrue(exitSpring.stiffness > enterSpring.stiffness)
        val vectorizedEnter = enterSpring.vectorize(Float.VectorConverter)
        val zeroVec = AnimationVector1D(0f)
        val oneVec = AnimationVector1D(1f)
        val durationNanos = vectorizedEnter.getDurationNanos(zeroVec, oneVec, zeroVec)
        assertTrue("Critically damped sheet enter spring should settle in bounded time", durationNanos > 0L)
        var prevValue = 0f
        for (step in 1..24) {
            val playTime = durationNanos * step / 24L
            val current = vectorizedEnter.getValueFromNanos(playTime, zeroVec, oneVec, zeroVec).value
            assertTrue(
                "Sheet enter spring must stay strictly monotonic in [0, 1] without overshoot (got $current)",
                current >= prevValue - 0.0001f && current <= 1.0001f,
            )
            prevValue = current
        }
        assertEquals(1f, vectorizedEnter.getValueFromNanos(durationNanos, zeroVec, oneVec, zeroVec).value, 0.005f)

        // 全局静默点击指示器：禁用默认水波纹、灰框、点击圆圈与自定义按压遮罩，且不挂载绘制节点
        val firstIndicationNode = SmdafNoIndication.create(MutableInteractionSource())
        val secondIndicationNode = SmdafNoIndication.create(MutableInteractionSource())
        assertEquals(SmdafNoIndication, SmdafNoIndication)
        assertTrue(firstIndicationNode !== secondIndicationNode)
        assertFalse(firstIndicationNode is DrawModifierNode)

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
    fun `feed prefetch window stays within one viewport`() {
        assertTrue(FEED_CACHE_WINDOW_AHEAD_FRACTION in 0.25f..1.0f)
        assertTrue(FEED_CACHE_WINDOW_BEHIND_FRACTION in 0.2f..0.75f)
    }

    @Test
    fun `horizontal drag slop avoids intercepting taps and vertical swipes`() {
        // 非上下滑动（水平拖动手势）防误触判定
        assertTrue(isHorizontalSlopExceeded(totalDx = 32f, totalDy = 6f, touchSlop = 24f))
        assertTrue(isHorizontalSlopExceeded(totalDx = -40f, totalDy = 10f, touchSlop = 24f))
        assertFalse(isHorizontalSlopExceeded(totalDx = 12f, totalDy = 2f, touchSlop = 24f)) // 普通单击抖动不拦截
        assertFalse(isHorizontalSlopExceeded(totalDx = 30f, totalDy = 35f, touchSlop = 24f)) // 纵向滑动不拦截
    }

    @Test
    fun `root tab pairs use push and pop and search page pushes above the current root`() {
        val tabs = listOf(AppRoute.Following, AppRoute.Library)
        for (from in tabs) for (to in tabs.filter { it != from }) {
            val nav = AppNavigator()
            nav.selectRoot(from)
            val before = nav.routes.value.size
            nav.selectRoot(to)
            val after = nav.routes.value.size
            assertEquals(if (after < before) PageMotion.POP else PageMotion.PUSH, pageMotion(before, after, false, switchingTabs = true))
        }
        val nav = AppNavigator()
        nav.push(AppRoute.AllSubscriptions)
        val before = nav.routes.value.size
        nav.push(AppRoute.Search)
        val after = nav.routes.value.size
        assertEquals(PageMotion.PUSH, pageMotion(before, after, false, switchingTabs = false))
        nav.back()
        assertEquals(AppRoute.AllSubscriptions, nav.current)
        assertEquals(PageMotion.PUSH, pageMotion(2, 2, false, switchingTabs = true))
        assertEquals(PageMotion.POP, pageMotion(after, nav.routes.value.size, true, switchingTabs = false))
    }

    @Test
    fun `video overlay holds its actual parent while author pages push inside that overlay`() {
        val scope = SceneStrategyScope<IndexedNavKey<AppRoute>>()
        val strategy = VideoOverlayStrategy {}
        val routes = listOf(AppRoute.Search, AppRoute.Video("A"), AppRoute.Author(7), AppRoute.Video("B"))
        val entries = buildIndexedNavStack(routes) { it }.map { key ->
            NavEntry(key, contentKey = key.contentKey, metadata = mapOf(ROUTE_METADATA to key.entry)) {}
        }
        with(strategy) {
            val nested = scope.calculateScene(entries) as OverlayScene
            assertEquals(entries.take(3), nested.overlaidEntries)
            assertEquals(listOf(entries.last()), nested.entries)
            val author = scope.calculateScene(nested.overlaidEntries) as OverlayScene
            val first = scope.calculateScene(entries.take(2)) as OverlayScene
            assertEquals(first.key, author.key)
            assertEquals(entries.subList(1, 3), author.entries)
            assertEquals(listOf(entries.first()), author.overlaidEntries)
            assertNull(scope.calculateScene(author.overlaidEntries))
        }
    }

    @Test
    fun `indexed nav stack disambiguates repeated routes by depth and keeps root key stable`() {
        val stack = listOf(
            AppRoute.Following,
            AppRoute.Video("BV1A"),
            AppRoute.Video("BV1B"),
            AppRoute.Video("BV1A"),
        )
        val keyOf: (AppRoute) -> Any = { route ->
            when (route) {
                AppRoute.Following, AppRoute.Search, AppRoute.Library -> "root"
                is AppRoute.Video -> "video-${route.bvid}"
                else -> route.toString()
            }
        }
        val keyed = buildIndexedNavStack(stack, keyOf)
        assertEquals(listOf("1:root", "2:video-BV1A", "3:video-BV1B", "4:video-BV1A"), keyed.map { it.contentKey })
        assertEquals(4, keyed.map { it.contentKey }.toSet().size)
        assertEquals(1, parseIndexedNavDepth(keyed.first().contentKey))
        assertEquals(4, parseIndexedNavDepth(keyed.last().contentKey))
        assertNull(parseIndexedNavDepth("malformed"))

        assertEquals(stack, keyed.map { it.entry })
    }

    @Test
    fun `active nav depth tracks top route through overlays, video exits, and repeated routes`() {
        val library = AppRoute.Library
        val video = AppRoute.Video("BV1MINI", visit = 1L)
        val author = AppRoute.Author(42L)
        val stack = listOf(AppRoute.Following, library, video, author)

        // 从「我的」-> 小窗视频 -> UP 主页：仅栈顶 UP 主页为活跃层，下层「我的」页保持非活跃屏蔽点击
        assertEquals(4, resolveActiveNavDepth(stack, author))
        // 视频退出动画期：displayStack 含退出中的 Video，但 active 已回退到「我的」页，立即恢复交互
        assertEquals(2, resolveActiveNavDepth(listOf(AppRoute.Following, library, video), library))
        // 同 UP 主页在栈中重复出现时仅命中栈顶实例
        val repeated = listOf(AppRoute.Following, author, video, author)
        assertEquals(4, resolveActiveNavDepth(repeated, author))
    }

    @Test
    fun `shared video transition keys encode their scene and video and reject blank input`() {
        assertEquals("video-card:home:all:BV1SEED", videoCardTransitionKey("home:all", "BV1SEED"))
        assertEquals("", videoCardTransitionKey("", "BV1SEED"))
        assertEquals("video-cover:home:mid:101:BV1SHARED", videoCoverTransitionKey("home:mid:101", "BV1SHARED"))
        assertEquals("", videoCoverTransitionKey("", "BV1SHARED"))
        assertEquals("", videoCoverTransitionKey("home", " "))
    }

    @Test
    fun `unified image spec keeps feed card and player cover on the exact same cache key`() {
        val rawUrl = "https://i0.hdslb.com/bfs/archive/cover.jpg"
        val playerSpec = resolveVideoCoverSpec(rawUrl, containerWidthPx = 1080)
        val cardSpec = resolveSmdafImageSpec(
            url = rawUrl,
            widthPx = 1080,
            heightPx = 608,
            resolutionMultiplier = 1.25f,
            minEdgePx = 720,
            preserveAspectRatio = true,
        )
        assertEquals(cardSpec, playerSpec)
        assertEquals("https://i0.hdslb.com/bfs/archive/cover.jpg@1350w.webp", playerSpec.url)
        assertEquals(
            playerSpec,
            resolveVideoCoverSpec("http://i0.hdslb.com/bfs/archive/cover.jpg", containerWidthPx = 1080),
        )
        assertEquals("https://i0.hdslb.com/bfs/archive/cover.jpg", normalizeBilibiliImageUrl("http://i0.hdslb.com/bfs/archive/cover.jpg"))
        assertEquals("http://example.com/a.jpg", normalizeBilibiliImageUrl("http://example.com/a.jpg"))
        assertEquals("", resolveVideoCoverSpec("   ", containerWidthPx = 1080).url)
    }

    @Test
    fun `youtube video card skeleton title top padding is never negative`() {
        assertTrue(resolveYouTubeCardSkeletonTitleTopPadding(showCreatorAvatar = true) >= 0.dp)
        assertTrue(resolveYouTubeCardSkeletonTitleTopPadding(showCreatorAvatar = false) >= 0.dp)
        assertEquals(0.dp, resolveYouTubeCardSkeletonTitleTopPadding(showCreatorAvatar = true, titleTopOffset = 0.dp))
        assertEquals(2.dp, resolveYouTubeCardSkeletonTitleTopPadding(showCreatorAvatar = true, titleTopOffset = 4.dp))
    }

    @Test
    fun `image viewer item normalizes bilibili url and clamps initial index safely`() {
        assertEquals(
            "https://i0.hdslb.com/bfs/new_dyn/pic.jpg",
            SmdafImageViewerItem("http://i0.hdslb.com/bfs/new_dyn/pic.jpg").normalizedUrl,
        )
        assertEquals(0, resolveViewerInitialIndex(size = 0, initialIndex = 3))
        assertEquals(0, resolveViewerInitialIndex(size = 4, initialIndex = -2))
        assertEquals(2, resolveViewerInitialIndex(size = 4, initialIndex = 2))
        assertEquals(3, resolveViewerInitialIndex(size = 4, initialIndex = 9))
    }
}
