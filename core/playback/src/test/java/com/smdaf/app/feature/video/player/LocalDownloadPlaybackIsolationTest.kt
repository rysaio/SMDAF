package com.smdaf.app.feature.video.player

import android.content.Context
import android.os.Looper
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.Clock
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.test.utils.FakeAudioRenderer
import androidx.test.core.app.ApplicationProvider
import com.smdaf.app.data.bilibili.PlaybackSource
import com.smdaf.app.data.bilibili.PlaybackTrack
import com.smdaf.app.domain.VideoCodecPreference
import com.smdaf.app.domain.VideoDetail
import com.smdaf.app.feature.video.player.engine.VideoCacheState
import com.smdaf.app.feature.video.player.engine.media3.DeferredBilibiliMediaSource
import com.smdaf.app.feature.video.player.engine.media3.Media3SourceFactory
import com.smdaf.app.feature.video.player.engine.rife.cacheKey
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** 验证在线 Media3/懒加载源绝不查或复用本地下载，且本地下载源直连 FileDataSource 并在切 RIFE 时保留本地音频。 */
@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LocalDownloadPlaybackIsolationTest {
    @get:Rule val temp = TemporaryFolder()

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun `online media3 source and deferred queue never acquire or reuse matching local downloads`() {
        val runtime = PlaybackRuntime(context)
        val tasks = runtime.rifeTasks
        val restoreDeadline = System.currentTimeMillis() + 5_000L
        while (!tasks.restored.isCompleted && System.currentTimeMillis() < restoreDeadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        assertTrue("RifeTasks.restored should complete", tasks.restored.isCompleted)

        val videoTrack = PlaybackTrack(
            urls = listOf("https://upos.bilivideo.com/online-720.m4s"),
            qualityLabel = "720P",
            codec = "avc1.64001f",
            bandwidth = 900_000,
            width = 1280,
            height = 720,
            frameRate = 24f,
            index = null,
            qualityId = 64,
        )
        val audioTrack = PlaybackTrack(
            urls = listOf("https://upos.bilivideo.com/online-audio.m4s"),
            qualityLabel = "192K",
            codec = "mp4a.40.2",
            bandwidth = 192_000,
            width = 0,
            height = 0,
            frameRate = 0f,
            index = null,
            qualityId = 30280,
        )
        val onlineDash = PlaybackSource.Dash(
            video = listOf(videoTrack),
            audio = listOf(audioTrack),
            durationMs = 60_000L,
            partId = 7L,
        )
        val key = videoTrack.cacheKey("BV1ONLINE:7")
        val localFile = temp.newFile("downloaded.mp4").apply { writeText("local-mp4") }

        val videosField = tasks.javaClass.getDeclaredField("videos").apply { isAccessible = true }
        val videos = videosField.get(tasks)
        val itemsField = videos.javaClass.getDeclaredField("items").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val sourceState = itemsField.get(videos) as MutableStateFlow<Map<String, VideoCacheState>>
        val previous = sourceState.value
        sourceState.value = previous + (
            key to VideoCacheState(
                key = key,
                title = "在线测试",
                quality = "720P",
                bytes = localFile.length(),
                ready = true,
                file = localFile,
                hasAudio = true,
                durationMs = 60_000L,
            )
            )
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        try {
            // 1. Media3SourceFactory.create 对在线 DASH 绝不转为本地 ProgressiveMediaSource，也不锁定本地下载
            val onlineFactory = Media3SourceFactory(onlineDash, runtime)
            val builtOnline = onlineFactory.create(mediaId = "BV1ONLINE")
            assertFalse("在线流绝不应命中本地文件直播", builtOnline is ProgressiveMediaSource)
            assertFalse(tasks.sources.value.getValue(key).inUse)

            // 2. DeferredBilibiliMediaSource 解析在线条目时绝不锁定或替换为本地下载
            var resolvedMediaId: String? = null
            val deferred = DeferredBilibiliMediaSource(
                mediaId = "BV1ONLINE",
                initialMediaItem = MediaItem.Builder().setMediaId("BV1ONLINE").build(),
                runtime = runtime,
                codecPreferenceProvider = { VideoCodecPreference.AUTO },
                resolveScope = scope,
                resolveMedia = {
                    VideoDetail(
                        bvid = "BV1ONLINE", aid = 1L, cid = 7L, title = "在线标题", description = "",
                        creatorName = "UP", creatorId = 1L, creatorAvatar = "",
                        publishedAtEpochSeconds = 0L, durationSeconds = 60L, coverUrl = "",
                    ) to onlineDash
                },
                onResolved = { id, _, _, _ -> resolvedMediaId = id },
            )
            val player = ExoPlayer.Builder(context)
                .setRenderersFactory { handler, _, audioListener, _, _ ->
                    arrayOf(FakeAudioRenderer(Clock.DEFAULT.createHandler(handler.looper, null), audioListener))
                }
                .build()
            try {
                player.setMediaSource(deferred)
                player.prepare()
                val deadline = System.currentTimeMillis() + 5_000L
                while (resolvedMediaId == null && System.currentTimeMillis() < deadline) {
                    shadowOf(Looper.getMainLooper()).idle()
                    Thread.sleep(10)
                }
                assertEquals("BV1ONLINE", resolvedMediaId)
                assertFalse("懒加载在线条目绝不应锁定或复用本地下载", tasks.sources.value.getValue(key).inUse)
            } finally {
                player.release()
                shadowOf(Looper.getMainLooper()).idle()
            }
        } finally {
            scope.cancel()
            sourceState.value = previous
        }
    }

    @Test
    fun `local file dash source creates direct ProgressiveMediaSource and keeps local audio when switching to RIFE`() {
        val localMp4 = temp.newFile("offline [BV1-4].mp4").apply { writeText("muxed-mp4") }
        val rifeMp4 = temp.newFile("prepared.mp4").apply { writeText("rife-mp4") }
        val localDash = PlaybackSource.Dash(
            video = listOf(
                PlaybackTrack(
                    urls = listOf(localMp4.toUri().toString()),
                    qualityLabel = "720P",
                    codec = "avc1",
                    bandwidth = 900_000,
                    width = 1280,
                    height = 720,
                    frameRate = 30f,
                    index = null,
                ),
            ),
            audio = emptyList(),
            durationMs = 60_000L,
            partId = 4L,
        )
        val factory = Media3SourceFactory(localDash, runtime = null)
        val direct = factory.create(mediaMetadata = MediaMetadata.EMPTY, mediaId = "BV1:4:1280x720")
        assertTrue("本地 file: 源应直接构建 ProgressiveMediaSource", direct is ProgressiveMediaSource)
        assertEquals(localMp4.toUri(), direct.mediaItem.localConfiguration?.uri)

        val withRife = factory.localVideo(rifeMp4, MediaMetadata.EMPTY, "BV1:4:1280x720", audioQualityId = null)
        assertTrue("本地下载源切 RIFE 补帧应合并本地 MP4 音轨", withRife is MergingMediaSource)
    }
}
