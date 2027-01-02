package com.smdaf.app.feature.video.player.engine.rife

import com.smdaf.app.data.bilibili.PlaybackSource
import com.smdaf.app.data.bilibili.PlaybackTrack
import com.smdaf.app.data.bilibili.VideoDynamicRange
import com.smdaf.app.domain.RifeModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RifeTrackTest {
    private val qnn = RifeModel.V4_25_LITE_QNN
    private val avc = PlaybackTrack(
        listOf("https://example.org/video.m4s"), "720P", "avc1.64001f",
        800000, 1280, 720, 24f, null,
    )

    @Test
    fun compactAndExtendedKeysKeepTheSamePartAndFileName() {
        val part = "BVdemo:4294967296"
        val compact = avc.cacheKey(part)
        val extended = avc.copy(codec = "hev1.1.6.L120", qualityId = 64).cacheKey(part)
        assertEquals("$part:1280x720", compact)
        assertEquals("$part:1280x720:hev1.1.6.L120:64:800000", extended)
        for (key in listOf(compact, extended)) {
            val source = SourceKey.parse(key)!!
            assertEquals(part, source.partKey)
            assertEquals(1280L * 720, source.pixels)
            assertEquals("视频 - 720P [BVdemo-4294967296]", videoName("视频", source, "720P"))
        }
    }

    @Test
    fun standaloneCacheReusesInterpolationInputButAlsoAcceptsOtherTracks() {
        val highRate = avc.copy(qualityLabel = "1080P60", frameRate = 60f, codec = "hev1.1.6.L120")
        val source = PlaybackSource.Dash(listOf(avc, highRate), emptyList(), 5000)
        assertEquals(source.rifeTrack("720P"), source.cacheTrack("720P"))
        assertEquals(highRate, source.cacheTrack("1080P60"))
        assertEquals(highRate, source.copy(video = listOf(highRate)).cacheTrack(null))
        org.junit.Assert.assertNotEquals(avc.cacheKey("part"), highRate.cacheKey("part"))
    }

    @Test
    fun usesBestAvailableSdrAvcIncludingPortrait() {
        val portrait = avc.copy(width = 1080, height = 1920, qualityLabel = "1080P")
        val tracks = listOf(avc, portrait, portrait.copy(width = 2160, height = 3840))
        assertEquals(portrait, PlaybackSource.Dash(tracks, emptyList(), 5000).rifeTrack())
    }

    @Test
    fun followsSelected720pWithoutFallingBackToFullHd() {
        val fullHd = avc.copy(width = 1920, height = 1080, qualityLabel = "1080P")
        val source = PlaybackSource.Dash(listOf(avc, fullHd), emptyList(), 5000)
        assertEquals(avc, source.rifeTrack("720P"))
        assertEquals(fullHd, source.rifeTrack("1080P"))
        assertNull(source.copy(video = listOf(fullHd)).rifeTrack("720P"))
    }

    @Test
    fun switchingToQnnUsesAvailable720pWithoutChangingThe1080pCache() {
        val fullHd = avc.copy(width = 1920, height = 1080, qualityLabel = "1080P")
        val wide = avc.copy(height = 768, qualityLabel = "768P")
        val source = PlaybackSource.Dash(listOf(fullHd, wide, avc), emptyList(), 5000)
        assertEquals(avc, source.rifeTrack("1080P", qnn))
        assertEquals(fullHd, source.cacheTrack("1080P"))
        assertEquals(fullHd, source.rifeTrack("1080P", RifeModel.V4_25_LITE))
        assertEquals(wide, source.copy(video = listOf(fullHd, wide)).rifeTrack("1080P", qnn))
        assertNull(source.copy(video = listOf(fullHd)).rifeTrack("1080P", qnn))
    }

    @Test
    fun qnnUsesActualLowerQualityWhen720pIsOnlyAvailableInHevc() {
        val hevc = avc.copy(codec = "hev1.1.6.L120")
        val lower = avc.copy(width = 854, height = 480, qualityLabel = "480P")
        val source = PlaybackSource.Dash(listOf(hevc, lower), emptyList(), 5000)
        assertEquals(lower, source.rifeTrack("720P", qnn))
        assertEquals(hevc, source.cacheTrack("720P"))
    }

    @Test
    fun qnnAcceptsSquareButDoesNotRotatePortraitOrResizeOversizedTracks() {
        val square = avc.copy(width = 768, height = 768)
        val tracks = listOf(avc.copy(width = 1281), avc.copy(height = 769), avc.copy(width = 540))
        val source = PlaybackSource.Dash(tracks, emptyList(), 5000)
        assertNull(source.rifeTrack(model = qnn))
        assertEquals(square, source.copy(video = tracks + square).rifeTrack(model = qnn))
    }

    @Test
    fun hidesActionForUnsupportedStreams() {
        val tracks = listOf(
            avc.copy(frameRate = 60f),
            avc.copy(codec = "av01"),
            avc.copy(dynamicRange = VideoDynamicRange.HDR),
            avc.copy(urls = emptyList()),
        )
        val source = PlaybackSource.Dash(tracks, emptyList(), 5000)
        assertNull(source.rifeTrack())
        assertNull(source.rifeTrack(model = qnn))
    }
}
