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

        assertEquals(400, VIDEO_EXPAND_DURATION_MS)
        assertEquals(350, VIDEO_EXPAND_REVEAL_DELAY_MS)
        assertEquals(420, VIDEO_CLOSE_DURATION_MS)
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
        val noCard = computeVideoExpandFrame(0f, VideoLaunchRect(), false, 1080f, 2400f, 96f, 607.5f)
        assertEquals(0f, noCard.videoAlpha, 0.001f)
        assertTrue(noCard.videoTopPx > 96f)
        val movedMini = miniRect.copy(leftPx = 50f, topPx = 280f)
        val fromMini = computeVideoExpandFrame(0f, movedMini, true, 1080f, 2400f, 96f, 607.5f)
        assertEquals(50f, fromMini.videoLeftPx, 0.01f)
        assertEquals(280f, fromMini.videoTopPx, 0.01f)
        assertEquals(12f, fromMini.videoCornerRadiusDp, 0.01f)
    }

    @Test
    fun `video detail typography and related spacing scale match hierarchy`() {
        assertEquals(18f, VIDEO_DETAIL_HEADER_TOP_PADDING.value, 0.01f)
        assertEquals(18f, VIDEO_DETAIL_TITLE_FONT_SIZE.value, 0.01f)
        assertEquals(23f, VIDEO_DETAIL_TITLE_LINE_HEIGHT.value, 0.01f)
        assertEquals(FontWeight.SemiBold, VIDEO_DETAIL_TITLE_FONT_WEIGHT)
        assertEquals(13f, VIDEO_DETAIL_META_FONT_SIZE.value, 0.01f)
        assertEquals(17.5f, VIDEO_DETAIL_META_LINE_HEIGHT.value, 0.01f)
        assertEquals(12.5f, VIDEO_DETAIL_DESCRIPTION_FONT_SIZE.value, 0.01f)
        assertEquals(17.5f, VIDEO_DETAIL_DESCRIPTION_LINE_HEIGHT.value, 0.01f)
        assertEquals(72f, VIDEO_DETAIL_RELATED_TOP_SPACING.value, 0.01f)
    }
}
