package com.smdaf.app.feature.video.player.engine.media3

import com.smdaf.app.data.bilibili.PlaybackSource
import com.smdaf.app.data.bilibili.PlaybackTrack
import com.smdaf.app.data.bilibili.VideoDynamicRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RifeTrackTest {
    private val avc = PlaybackTrack(
        listOf("https://example.org/video.m4s"), "720P", "avc1.64001f",
        800000, 1280, 720, 24f, null,
    )

    @Test
    fun usesBestAvailableSdrAvcIncludingPortrait() {
        val portrait = avc.copy(width = 1080, height = 1920, qualityLabel = "1080P")
        val tracks = listOf(avc, portrait, portrait.copy(width = 2160, height = 3840))
        assertEquals(portrait, PlaybackSource.Dash(tracks, emptyList(), 5000).rifeTrack())
    }

    @Test
    fun hidesActionForUnsupportedStreams() {
        val tracks = listOf(
            avc.copy(frameRate = 60f),
            avc.copy(codec = "av01"),
            avc.copy(dynamicRange = VideoDynamicRange.HDR),
            avc.copy(urls = emptyList()),
        )
        assertNull(PlaybackSource.Dash(tracks, emptyList(), 5000).rifeTrack())
    }
}
