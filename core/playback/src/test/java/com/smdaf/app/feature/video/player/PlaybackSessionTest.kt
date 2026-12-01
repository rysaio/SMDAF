package com.smdaf.app.feature.video.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackSessionTest {
    @Test
    fun `opening or refreshing the same paused media preserves pause despite autoplay preference`() {
        assertFalse(playOnSourceLoad(sameVideo = true, playWhenReady = false, autoPlay = true))
        assertTrue(playOnSourceLoad(sameVideo = true, playWhenReady = true, autoPlay = false))
        assertTrue(playOnSourceLoad(sameVideo = false, playWhenReady = false, autoPlay = true))
        assertFalse(playOnSourceLoad(sameVideo = false, playWhenReady = true, autoPlay = false))
    }
}
