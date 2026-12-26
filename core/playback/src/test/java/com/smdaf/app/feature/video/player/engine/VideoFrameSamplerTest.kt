package com.smdaf.app.feature.video.player.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VideoFrameSamplerTest {
    private val sampler = VideoFrameSampler()

    @Test
    fun measuresSubmittedFramesOverElapsedTimeAndDetectsBypass() {
        val renderer = Any()
        assertNull(sampler.sample(VideoFrameReading(renderer, 120, 60), 0))
        val active = sampler.sample(VideoFrameReading(renderer, 186, 92), 1_200_000_000L)
        assertEquals(VideoFrameRate(55.0, VideoOutputMode.INTERPOLATING), active)
        val direct = sampler.sample(VideoFrameReading(renderer, 246, 92), 2_200_000_000L)
        assertEquals(VideoFrameRate(60.0, VideoOutputMode.DIRECT), direct)
        val stalled = sampler.sample(VideoFrameReading(renderer, 246, 92), 3_200_000_000L)
        assertEquals(0.0, stalled!!.fps, 0.001)
    }

    @Test
    fun doesNotCombineMemcAndDecoderCountsOnFallbackOrReset() {
        val decoder = Any()
        sampler.sample(VideoFrameReading(Any(), 180, 90), 0)
        assertNull(sampler.sample(VideoFrameReading(decoder, 800, fallback = true), 1_000_000_000L))
        val recovered = sampler.sample(VideoFrameReading(decoder, 824, fallback = true), 2_000_000_000L)
        assertEquals(VideoFrameRate(24.0, VideoOutputMode.FALLBACK), recovered)
        assertNull(sampler.sample(VideoFrameReading(decoder, 0), 3_000_000_000L))
    }

    @Test
    fun estimatesStayExplicitlyLabelled() {
        val reading = VideoFrameReading(Any(), estimatedFps = 29.97)
        assertEquals(VideoFrameRate(29.97, VideoOutputMode.ESTIMATED), sampler.sample(reading, 0))
    }
}
