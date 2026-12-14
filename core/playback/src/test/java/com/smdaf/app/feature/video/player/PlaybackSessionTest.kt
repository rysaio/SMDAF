package com.smdaf.app.feature.video.player

import com.smdaf.app.feature.video.player.engine.PlaybackProgress
import com.smdaf.app.feature.video.player.engine.playOnSourceLoad
import com.smdaf.app.feature.video.player.engine.shouldReuseLoadedStream
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackSessionTest {
    @Test
    fun `preload pause and seeking to a saved position do not confirm playback`() {
        val progress = PlaybackProgress()
        assertFalse(progress.observe(0L, playing = false))
        assertFalse(progress.observe(45_000L, playing = false))
        assertFalse(progress.observe(45_000L, playing = true))
        assertFalse(progress.observe(45_000L, playing = true))
        assertFalse(progress.observe(45_000L, playing = false))
        assertFalse(progress.observe(90_000L, playing = true))
        assertTrue(progress.observe(90_050L, playing = true))
        assertFalse(progress.observe(90_100L, playing = true))
        assertFalse(progress.observe(90_100L, playing = false))
        assertFalse(progress.observe(90_200L, playing = true))
    }

    @Test
    fun `continuous auto transitions need fresh progress for each selected item`() {
        val progress = PlaybackProgress()
        assertFalse(progress.observe(100L, playing = true))
        assertTrue(progress.observe(150L, playing = true))
        progress.reset()
        assertFalse(progress.observe(500L, playing = true))
        progress.reset()
        assertFalse(progress.observe(1_000L, playing = true))
        assertTrue(progress.observe(1_050L, playing = true))
        assertFalse(progress.observe(1_100L, playing = true))
    }

    @Test
    fun `opening or refreshing the same paused media preserves pause despite autoplay preference`() {
        assertFalse(playOnSourceLoad(sameVideo = true, playWhenReady = false, autoPlay = true))
        assertTrue(playOnSourceLoad(sameVideo = true, playWhenReady = true, autoPlay = false))
        assertTrue(playOnSourceLoad(sameVideo = false, playWhenReady = false, autoPlay = true))
        assertFalse(playOnSourceLoad(sameVideo = false, playWhenReady = true, autoPlay = false))
    }

    @Test
    fun `healthy active stream is reused on miniplayer expand and reloaded only on failure or explicit refresh`() {
        // MiniPlayer 展开新建 ViewModel（revision = 1），即使原 loadedRevision 不同或 URL 重排，只要健康即零中断复用
        assertTrue(
            shouldReuseLoadedStream(
                sameVideo = true,
                hasCurrentSource = true,
                hasFailure = false,
                revision = 1,
                loadedRevision = 2,
            ),
        )
        assertTrue(
            shouldReuseLoadedStream(
                sameVideo = true,
                hasCurrentSource = true,
                hasFailure = false,
                revision = 1,
                loadedRevision = null,
            ),
        )
        // 显式重试刷新（revision > 1 且与已加载版本不同）或当前流已失败时必须重载
        assertFalse(
            shouldReuseLoadedStream(
                sameVideo = true,
                hasCurrentSource = true,
                hasFailure = false,
                revision = 2,
                loadedRevision = 1,
            ),
        )
        assertFalse(
            shouldReuseLoadedStream(
                sameVideo = true,
                hasCurrentSource = true,
                hasFailure = true,
                revision = 1,
                loadedRevision = 1,
            ),
        )
        assertFalse(
            shouldReuseLoadedStream(
                sameVideo = false,
                hasCurrentSource = true,
                hasFailure = false,
                revision = 1,
                loadedRevision = 1,
            ),
        )
    }
}
