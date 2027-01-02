package com.smdaf.app.feature.video.player.engine.rife

import androidx.test.core.app.ApplicationProvider
import com.smdaf.app.data.bilibili.PlaybackTrack
import com.smdaf.app.data.bilibili.VideoDynamicRange
import com.smdaf.app.feature.video.player.engine.VideoCacheState
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DownloadMetadataTest {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun downloadedTracksKeepRangeAndCacheKeyAfterRestart() = runBlocking {
        val store = VideoDownloadStore(ApplicationProvider.getApplicationContext(), temp.newFolder())
        val sources = VideoSources(temp.root, store, this, { true })
        val avc = PlaybackTrack(listOf("local"), "1080P", "avc1.640028", 900_000, 1920, 1080, 25f, null, qualityId = 80)
        val tracks = listOf(
            avc,
            avc.copy(dynamicRange = VideoDynamicRange.HDR),
            avc.copy(codec = "dvhe.05.06", dynamicRange = VideoDynamicRange.DOLBY_VISION),
            avc.copy(codec = "hev1.1.6.L120", dynamicRange = VideoDynamicRange.HDR),
            avc.copy(codec = "av01.0.08M.08"),
            avc.copy(frameRate = 60f),
        )
        for ((index, track) in tracks.withIndex()) {
            val part = "BVdemo:${index + 1}"
            val key = track.cacheKey(part)
            sources.obtain(key, "测试视频", track, 5000L) { "video".byteInputStream() }
            val saved = restoreVideoSource(temp.root.sourceFolder(key))!!
            // 测试只下载视频轨，按音视频已合流的状态打开。
            val local = saved.copy(hasAudio = true).localPlayback()!!
            val restored = local.video.single()
            assertEquals(track.dynamicRange, restored.dynamicRange)
            assertEquals(key, restored.cacheKey("BVdemo:${local.partId}"))
        }
    }

    @Test
    fun malformedKeyCannotOpenLocalFile() {
        val file = temp.newFile("video.mp4")
        val malformed = listOf(
            "BVdemo:42:1920xbroken", "BVdemo:42:1920", "BVdemo:42:0x1080", "BVdemo:42:2147483648x1080",
            "BVdemo:part:1920x1080", "BVdemo:42:1920x1080:hev1:80", "BVdemo:42:1920x1080:av01:80:2147483648",
        )
        for (key in malformed) {
            val source = VideoCacheState(key, "视频", "1080P", file = file, hasAudio = true)
            assertNull(key, source.localPlayback())
        }
    }

    @Test
    fun legacyDownloadWithoutRangeStillPlaysAsSdr() {
        val folder = temp.newFolder()
        folder.resolve("source.mp4").writeText("video")
        folder.resolve("info").writeText("key=BVdemo:42:1280x720\ntitle=video\nquality=720P\nhasAudio=true\nframeRate=25")
        val track = restoreVideoSource(folder)!!.localPlayback()!!.video.single()
        assertEquals(VideoDynamicRange.SDR, track.dynamicRange)
        assertEquals("BVdemo:42:1280x720", track.cacheKey("BVdemo:42"))
    }
}
