package com.smdaf.app.feature.video

import androidx.compose.ui.text.font.FontWeight
import com.smdaf.app.feature.video.player.ui.computeDefaultMiniPlayerRect
import com.smdaf.app.navigation.VideoLaunchRect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoTransitionGeometryTest {
    @Test
    fun `video expand and close geometry behaves cleanly`() {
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
        assertEquals(0f, start.topBackdropTopPx, 0.01f)
        assertEquals(96f, start.topBackdropBottomPx, 0.01f)
        assertEquals(1f, start.topBackdropAlpha, 0.01f)
        assertEquals(0f, start.veilAlpha, 0.01f)

        val lateExpand = computeVideoExpandFrame(
            progress = 0.8f,
            launchRect = launch,
            isFromMiniPlayer = false,
            screenWidthPx = 1080f,
            screenHeightPx = 2400f,
            statusBarPx = 96f,
            playerHeightPx = 607.5f,
        )
        assertEquals(0f, lateExpand.topBackdropTopPx, 0.01f)
        assertEquals(96f, lateExpand.topBackdropBottomPx, 0.01f)
        assertEquals(1f, lateExpand.topBackdropAlpha, 0.01f)
        assertTrue("Background veil should gently fade during expand", lateExpand.veilAlpha in 0.5f..0.7f)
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
        assertEquals(1080f - 36f, miniRect.leftPx + miniRect.widthPx, 0.01f)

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

        assertEquals(340, VIDEO_EXPAND_DURATION_MS)
        assertEquals(295, VIDEO_EXPAND_REVEAL_DELAY_MS)
        assertEquals(360, VIDEO_CLOSE_DURATION_MS)
        assertTrue(
            "Non-linear expand curve should start noticeably faster than linear yet stay smooth without overshoot",
            VideoExpandEasing.transform(0.25f) in 0.42f..0.58f &&
                VideoExpandEasing.transform(0.50f) > 0.75f &&
                VideoExpandEasing.transform(0.85f) <= 1f,
        )
        assertTrue(
            "Non-linear close curve should start noticeably faster than linear yet stay smooth without overshoot",
            VideoCloseEasing.transform(0.25f) in 0.40f..0.58f &&
                VideoCloseEasing.transform(0.50f) > 0.74f &&
                VideoCloseEasing.transform(0.85f) <= 1f,
        )
        assertFalse(resolveVideoRevealReady(VideoOverlayPhase.EXPANDING, expandRevealReached = false, isFromMiniPlayer = false))
        assertTrue(resolveVideoRevealReady(VideoOverlayPhase.EXPANDING, expandRevealReached = true, isFromMiniPlayer = false))
        assertTrue(resolveVideoRevealReady(VideoOverlayPhase.SETTLED, expandRevealReached = false, isFromMiniPlayer = false))
        assertTrue(resolveVideoRevealReady(VideoOverlayPhase.CLOSING, expandRevealReached = false, isFromMiniPlayer = false))
        assertTrue(resolveVideoRevealReady(VideoOverlayPhase.EXPANDING, expandRevealReached = false, isFromMiniPlayer = true))
        // 展开中途触发返回时，从当前半空位置平滑拐弯收缩而非瞬间跳回顶部
        val midAirStart = VideoLaunchRect(leftPx = 40f, topPx = 420f, widthPx = 980f, heightPx = 551f)
        val interruptedCloseStart = computeVideoCloseFrame(
            progress = 0f,
            screenWidthPx = 1080f,
            screenHeightPx = 2400f,
            statusBarPx = 96f,
            playerHeightPx = 607.5f,
            targetMiniRect = miniRect,
            keepMiniPlayer = false,
            startRect = midAirStart,
            startCornerRadiusDp = 6f,
        )
        assertEquals(40f, interruptedCloseStart.videoLeftPx, 0.01f)
        assertEquals(420f, interruptedCloseStart.videoTopPx, 0.01f)
        assertEquals(980f, interruptedCloseStart.videoWidthPx, 0.01f)
        assertEquals(551f, interruptedCloseStart.videoHeightPx, 0.01f)
        assertEquals(6f, interruptedCloseStart.videoCornerRadiusDp, 0.01f)

        // 其他入口（历史/发现页等）默认走底部快速带出：整页从下方快速上带，不拉伸宽度
        val bottomRevealStart = computeVideoExpandFrame(
            progress = 0f,
            launchRect = launch,
            isFromMiniPlayer = false,
            screenWidthPx = 1080f,
            screenHeightPx = 2400f,
            statusBarPx = 96f,
            playerHeightPx = 607.5f,
            preferBottomReveal = true,
        )
        assertEquals(0f, bottomRevealStart.videoLeftPx, 0.01f)
        assertEquals(1080f, bottomRevealStart.videoWidthPx, 0.01f)
        assertEquals(96f + 2400f * VIDEO_BOTTOM_REVEAL_TRAVEL_FRACTION, bottomRevealStart.videoTopPx, 0.1f)
        assertEquals(bottomRevealStart.videoTopPx + 607.5f, bottomRevealStart.detailTopPx, 0.1f)
        assertEquals(2400f - 96f - 607.5f, bottomRevealStart.detailVisibleHeightPx, 0.1f)
        val bottomRevealEnd = computeVideoExpandFrame(
            progress = 1f,
            launchRect = VideoLaunchRect(),
            isFromMiniPlayer = false,
            screenWidthPx = 1080f,
            screenHeightPx = 2400f,
            statusBarPx = 96f,
            playerHeightPx = 607.5f,
        )
        assertEquals(96f, bottomRevealEnd.videoTopPx, 0.1f)
        assertEquals(96f + 607.5f, bottomRevealEnd.detailTopPx, 0.1f)
        assertEquals(1f, bottomRevealEnd.videoAlpha, 0.01f)

        // 悬浮小窗放大：封面自小窗起势，详情页自屏幕底部快速上带而非跟随封面底部下展
        val movedMini = miniRect.copy(leftPx = 50f, topPx = 1600f)
        val fromMiniStart = computeVideoExpandFrame(0f, movedMini, true, 1080f, 2400f, 96f, 607.5f)
        assertEquals(50f, fromMiniStart.videoLeftPx, 0.01f)
        assertEquals(1600f, fromMiniStart.videoTopPx, 0.01f)
        assertEquals(12f, fromMiniStart.videoCornerRadiusDp, 0.01f)
        assertEquals(2400f, fromMiniStart.detailTopPx, 0.1f)
        assertEquals(2400f - 96f - 607.5f, fromMiniStart.detailVisibleHeightPx, 0.1f)
        val fromMiniMid = computeVideoExpandFrame(0.5f, movedMini, true, 1080f, 2400f, 96f, 607.5f)
        assertTrue(
            "Detail sheet should sweep upward from bottom independently of cover bottom",
            fromMiniMid.detailTopPx < 2400f && fromMiniMid.detailTopPx > 96f + 607.5f,
        )
    }

    @Test
    fun `cupertino transition and preserved legacy transition compute valid frames`() {
        val launch = VideoLaunchRect(leftPx = 24f, topPx = 640f, widthPx = 1032f, heightPx = 580.5f)
        val miniRect = computeDefaultMiniPlayerRect(
            screenWidthPx = 1080f,
            screenHeightPx = 2400f,
            statusBarPx = 96f,
            bottomOffsetPx = 180f,
            marginPx = 36f,
            minWidthPx = 528f,
            maxWidthPx = 684f,
        )

        val cupertinoSpec = cupertinoVideoExpandSpec()
        assertEquals(CUPERTINO_VIDEO_DURATION_MS, cupertinoSpec.durationMillis)
        val cupStart = computeCupertinoVideoExpandFrame(0f, launch, false, 1080f, 2400f, 96f, 607.5f)
        assertEquals(14f, cupStart.videoCornerRadiusDp, 0.01f)
        val cupEnd = computeCupertinoVideoExpandFrame(1f, launch, false, 1080f, 2400f, 96f, 607.5f)
        assertEquals(96f, cupEnd.videoTopPx, 0.1f)
        assertEquals(0f, cupEnd.videoCornerRadiusDp, 0.01f)
        val cupCloseMini = computeCupertinoVideoCloseFrame(1f, 1080f, 2400f, 96f, 607.5f, miniRect, true)
        assertEquals(miniRect.leftPx, cupCloseMini.videoLeftPx, 0.1f)
        assertEquals(12f, cupCloseMini.videoCornerRadiusDp, 0.01f)
        val cupCloseDismiss = computeCupertinoVideoCloseFrame(1f, 1080f, 2400f, 96f, 607.5f, miniRect, false)
        assertEquals(0f, cupCloseDismiss.videoAlpha, 0.01f)

        // 校验保留的旧版动效代码仍保持原几何契约
        assertEquals(400, LEGACY_VIDEO_EXPAND_DURATION_MS)
        assertEquals(420, LEGACY_VIDEO_CLOSE_DURATION_MS)
        val legacyNoCard = computeLegacyVideoExpandFrame(0f, VideoLaunchRect(), false, 1080f, 2400f, 96f, 607.5f)
        assertEquals(0f, legacyNoCard.videoAlpha, 0.001f)
        assertTrue(legacyNoCard.videoTopPx > 96f)
        val legacyMini = computeLegacyVideoExpandFrame(0f, miniRect, true, 1080f, 2400f, 96f, 607.5f)
        assertEquals(legacyMini.videoTopPx + legacyMini.videoHeightPx, legacyMini.detailTopPx, 0.1f)
    }

    @Test
    fun `video detail typography and related spacing scale match hierarchy`() {
        assertEquals(12f, VIDEO_DETAIL_HEADER_TOP_PADDING.value, 0.01f)
        assertEquals(20.5f, VIDEO_DETAIL_TITLE_FONT_SIZE.value, 0.01f)
        assertEquals(26.5f, VIDEO_DETAIL_TITLE_LINE_HEIGHT.value, 0.01f)
        assertEquals(FontWeight.Bold, VIDEO_DETAIL_TITLE_FONT_WEIGHT)
        assertEquals(-0.1f, VIDEO_DETAIL_TITLE_LETTER_SPACING.value, 0.01f)
        assertEquals(21f, VIDEO_DETAIL_TITLE_LATIN_FONT_SIZE.value, 0.01f)
        assertEquals(FontWeight.SemiBold, VIDEO_DETAIL_TITLE_LATIN_FONT_WEIGHT)
        assertEquals(0f, VIDEO_DETAIL_TITLE_LATIN_LETTER_SPACING.value, 0.01f)
        assertEquals(36f, VIDEO_DETAIL_TITLE_FADE_WIDTH.value, 0.01f)
        assertEquals(13.5f, VIDEO_DETAIL_META_FONT_SIZE.value, 0.01f)
        assertEquals(18f, VIDEO_DETAIL_META_LINE_HEIGHT.value, 0.01f)
        assertEquals(14.5f, VIDEO_DETAIL_DESCRIPTION_FONT_SIZE.value, 0.01f)
        assertEquals(21.5f, VIDEO_DETAIL_DESCRIPTION_LINE_HEIGHT.value, 0.01f)
        assertEquals(12f, VIDEO_DETAIL_RELATED_TOP_SPACING.value, 0.01f)
        assertEquals(24f, VIDEO_DETAIL_ACTION_ICON_SIZE.value, 0.01f)
        assertEquals(40f, VIDEO_DETAIL_ACTION_BUTTON_WIDTH.value, 0.01f)
        assertEquals(40f, VIDEO_DETAIL_ACTION_HEIGHT.value, 0.01f)
        assertEquals(32f, DESCRIPTION_AVATAR_SIZE.value, 0.01f)
        assertEquals(17f, DESCRIPTION_CREATOR_NAME_FONT_SIZE.value, 0.01f)
        assertEquals(20f, DESCRIPTION_STAT_VALUE_FONT_SIZE.value, 0.01f)
        assertEquals(13f, DESCRIPTION_STAT_LABEL_FONT_SIZE.value, 0.01f)
        assertEquals(1.5f, DESCRIPTION_STAT_VALUE_LABEL_SPACING.value, 0.01f)
        assertEquals(32f, STAFF_STACK_AVATAR_SIZE.value, 0.01f)
        assertEquals(26f, STAFF_STACK_STEP.value, 0.01f)
        assertTrue("Multi-staff avatar overlap should stay modest", STAFF_STACK_AVATAR_SIZE.value - STAFF_STACK_STEP.value <= 6f)
    }

    @Test
    fun `video detail title applies semibold barlow font spans only to latin and digits`() {
        val mixed = "Plus 用户狂欢? ChatGPT Skydive 登陆 Windows，1 月 2 日"
        val styled = buildVideoDetailTitleAnnotatedString(mixed)
        assertEquals(mixed, styled.text)
        val spanned = styled.spanStyles.map { mixed.substring(it.start, it.end) }
        assertEquals(listOf("Plus", "ChatGPT", "Skydive", "Windows", "1", "2"), spanned)
        styled.spanStyles.forEach { span ->
            assertEquals(com.smdaf.app.ui.theme.VideoDetailLatinTitleFontFamily, span.item.fontFamily)
            assertEquals(21f, span.item.fontSize.value, 0.01f)
            assertEquals(FontWeight.SemiBold, span.item.fontWeight)
            assertEquals(0f, span.item.letterSpacing.value, 0.01f)
        }

        val english = "Steal the Spotlight (ft. C!naH) - Honka"
        val englishSpans = buildVideoDetailTitleAnnotatedString(english)
            .spanStyles.map { english.substring(it.start, it.end) }
        assertEquals(listOf("Steal", "the", "Spotlight", "(ft.", "C!naH)", "Honka"), englishSpans)
    }

    @Test
    fun `video description fluid morph curve and banner push preserve exact endpoints`() {
        val start = androidx.compose.ui.geometry.Offset(30f, 180f)
        val target = androidx.compose.ui.geometry.Offset(27f, 110f)
        val atZero = evaluateQuadraticBezier(start, target, arcLiftX = -24f, arcLiftY = -12f, t = 0f)
        val atMid = evaluateQuadraticBezier(start, target, arcLiftX = -24f, arcLiftY = -12f, t = 0.5f)
        val atOne = evaluateQuadraticBezier(start, target, arcLiftX = -24f, arcLiftY = -12f, t = 1f)

        assertEquals(start.x, atZero.x, 0.001f)
        assertEquals(start.y, atZero.y, 0.001f)
        assertEquals(target.x, atOne.x, 0.001f)
        assertEquals(target.y, atOne.y, 0.001f)
        assertTrue("Arc midpoint should curve outward along arcLiftX", atMid.x < (start.x + target.x) * 0.5f - 8f)

        assertEquals(0f, computeBannerPushTranslationY(0f, 1600f), 0.01f)
        assertTrue(computeBannerPushTranslationY(1f, 1600f) > 1000f)
        assertEquals(1f, computeBannerPushAlpha(0f), 0.001f)
        assertEquals(0f, computeBannerPushAlpha(1f), 0.001f)
        assertEquals(1f, computeCollapsedChromeAlpha(0f), 0.001f)
        assertEquals(0f, computeCollapsedChromeAlpha(0.5f), 0.001f)

        assertEquals(1.2f, computeHeroScale(startSizePx = 36f, targetSizePx = 30f, t = 0f), 0.001f)
        assertEquals(1.0f, computeHeroScale(startSizePx = 36f, targetSizePx = 30f, t = 1f), 0.001f)

        assertEquals(0f, intervalProgress(0.1f, 0.2f, 0.8f), 0.001f)
        assertEquals(0.5f, intervalProgress(0.5f, 0.2f, 0.8f), 0.001f)
        assertEquals(1f, intervalProgress(0.9f, 0.2f, 0.8f), 0.001f)
    }

    @Test
    fun `video description drop sheet extends top-down monotonically without title flicker`() {
        val heightPx = 1400
        val titleClearancePx = 132f
        val rampSpanPx = 156f

        assertEquals(0, computeDropSheetShownHeightPx(heightPx, 0f))
        assertEquals(350, computeDropSheetShownHeightPx(heightPx, 0.25f))
        assertEquals(700, computeDropSheetShownHeightPx(heightPx, 0.5f))
        assertEquals(1400, computeDropSheetShownHeightPx(heightPx, 1f))
        assertEquals(0, computeDropSheetShownHeightPx(heightPx, -0.2f))
        assertEquals(1400, computeDropSheetShownHeightPx(heightPx, 1.3f))

        // 底缘圆角与投影在经过首行标题保护区时保持为 0（避免扫过标题引发闪烁），越过标题区后平顺显现并于满屏归零
        assertEquals(0f, computeDropSheetEdgeWeight(0f, 0f, titleClearancePx, rampSpanPx), 0.001f)
        assertEquals(0f, computeDropSheetEdgeWeight(100f, 100f / heightPx, titleClearancePx, rampSpanPx), 0.001f)
        assertEquals(0f, computeDropSheetEdgeWeight(titleClearancePx, titleClearancePx / heightPx, titleClearancePx, rampSpanPx), 0.001f)
        assertEquals(0.5f, computeDropSheetEdgeWeight(titleClearancePx + rampSpanPx * 0.5f, 0.15f, titleClearancePx, rampSpanPx), 0.001f)
        assertEquals(1f, computeDropSheetEdgeWeight(700f, 0.5f, titleClearancePx, rampSpanPx), 0.001f)
        assertEquals(0f, computeDropSheetEdgeWeight(heightPx.toFloat(), 1f, titleClearancePx, rampSpanPx), 0.001f)
    }

    @Test
    fun `video detail meta keeps creator name views and time without like count`() {
        val annotated = buildDetailMetaAnnotatedString(
            creatorName = "黑鸦Heya",
            viewCount = 25_000L,
            publishedAtEpochSeconds = 1_700_000_000L,
            creatorColor = androidx.compose.ui.graphics.Color.White,
            metaColor = androidx.compose.ui.graphics.Color.Gray,
        )
        assertTrue(annotated.text.startsWith("@黑鸦Heya  2.5万次观看  "))
        assertFalse(annotated.text.contains("赞"))
    }

    @Test
    fun `portrait pull-down geometry moves landscape video near center, expands portrait video, and fades detail smoothly off bottom`() {
        val statusBarPx = 96f
        val playerH = 607.5f
        val settledDetailTop = statusBarPx + playerH

        // 1. 详情透明度曲线：全程渐隐，接近屏幕底沿（p=0.90）仍可见半透明元素，p=1.0 彻底隐去
        assertEquals(1f, computePortraitCollapseDetailAlpha(0f), 0.001f)
        assertTrue(computePortraitCollapseDetailAlpha(0.5f) in 0.45f..0.65f)
        assertTrue("Elements near bottom edge should remain faintly visible", computePortraitCollapseDetailAlpha(0.90f) in 0.14f..0.28f)
        assertEquals(0f, computePortraitCollapseDetailAlpha(1f), 0.001f)

        // 2. 横屏视频下拉：保持 1080x607.5 横屏画幅不拉伸，下移至屏幕居中偏上；详情等高下移不改变内部尺寸
        val landStart = computePortraitCollapseFrame(0f, 1080f, 2400f, statusBarPx, playerH, isPortraitVideo = false)
        assertEquals(statusBarPx, landStart.videoTopPx, 0.01f)
        assertEquals(playerH, landStart.videoHeightPx, 0.01f)
        assertEquals(settledDetailTop, landStart.detailTopPx, 0.01f)
        assertEquals(1f, landStart.detailAlpha, 0.001f)

        val landMid = computePortraitCollapseFrame(0.5f, 1080f, 2400f, statusBarPx, playerH, isPortraitVideo = false)
        assertEquals(playerH, landMid.videoHeightPx, 0.01f)
        assertTrue(landMid.videoTopPx > statusBarPx)
        assertTrue("Video bottom must remain above sliding detail top", landMid.videoTopPx + landMid.videoHeightPx < landMid.detailTopPx)
        assertEquals(2400f - settledDetailTop, landMid.detailVisibleHeightPx, 0.01f)

        val landEnd = computePortraitCollapseFrame(1f, 1080f, 2400f, statusBarPx, playerH, isPortraitVideo = false)
        assertEquals(playerH, landEnd.videoHeightPx, 0.01f)
        assertTrue(landEnd.videoTopPx < (2400f - playerH) / 2f)
        assertEquals(2400f, landEnd.detailTopPx, 0.01f)
        assertEquals(0f, landEnd.detailAlpha, 0.001f)

        // 3. 竖屏视频下拉：画幅平滑展开至满屏，且底边与下滑详情顶边严格齐平
        val portStart = computePortraitCollapseFrame(0f, 1080f, 2400f, statusBarPx, playerH, isPortraitVideo = true)
        assertEquals(statusBarPx, portStart.videoTopPx, 0.01f)
        assertEquals(playerH, portStart.videoHeightPx, 0.01f)

        val portMid = computePortraitCollapseFrame(0.5f, 1080f, 2400f, statusBarPx, playerH, isPortraitVideo = true)
        assertEquals(48f, portMid.videoTopPx, 0.01f)
        assertEquals(portMid.detailTopPx, portMid.videoTopPx + portMid.videoHeightPx, 0.01f)

        val portEnd = computePortraitCollapseFrame(1f, 1080f, 2400f, statusBarPx, playerH, isPortraitVideo = true)
        assertEquals(0f, portEnd.videoTopPx, 0.01f)
        assertEquals(2400f, portEnd.videoHeightPx, 0.01f)
        assertEquals(2400f, portEnd.detailTopPx, 0.01f)

        // 4. 松手落位判定（进度阈值 + 甩动速度）与过渡态防 1 帧闪跳守卫
        assertTrue(shouldSettlePortraitCollapsed(0.30f, 0f, 1440f, fromCollapsed = false))
        assertFalse(shouldSettlePortraitCollapsed(0.15f, 0f, 1440f, fromCollapsed = false))
        assertTrue(shouldSettlePortraitCollapsed(0.08f, 1600f, 1440f, fromCollapsed = false))
        assertFalse(shouldSettlePortraitCollapsed(0.70f, 0f, 1440f, fromCollapsed = true))
        assertTrue(shouldSettlePortraitCollapsed(0.85f, 0f, 1440f, fromCollapsed = true))
        assertFalse(shouldSettlePortraitCollapsed(0.92f, -1600f, 1440f, fromCollapsed = true))

        assertFalse(isPortraitCollapseTransitioning(progress = 0f, isPortraitFullscreen = false, isDragging = false))
        assertTrue(isPortraitCollapseTransitioning(progress = 1f, isPortraitFullscreen = false, isDragging = false))
        assertFalse(isPortraitCollapseTransitioning(progress = 1f, isPortraitFullscreen = true, isDragging = false))
        assertTrue(isPortraitCollapseTransitioning(progress = 0f, isPortraitFullscreen = true, isDragging = false))
        assertTrue(isPortraitCollapseTransitioning(progress = 0f, isPortraitFullscreen = false, isDragging = true))
    }
}
