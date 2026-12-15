package com.smdaf.app.feature.video.player

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ApplicationProvider
import com.smdaf.app.data.bilibili.PlaybackPart
import com.smdaf.app.data.bilibili.PlaybackSource
import com.smdaf.app.data.local.PlaybackProgressDao
import com.smdaf.app.data.local.PlaybackProgressEntity
import com.smdaf.app.domain.PlayerAspectMode
import com.smdaf.app.domain.PlayerEngineType
import com.smdaf.app.domain.PlaylistItem
import com.smdaf.app.domain.VideoChapter
import com.smdaf.app.domain.VideoCodecPreference
import com.smdaf.app.domain.VideoDetail
import com.smdaf.app.domain.VideoPage
import com.smdaf.app.feature.video.player.engine.EngineCallbacks
import com.smdaf.app.feature.video.player.engine.EngineMediaMetadata
import com.smdaf.app.feature.video.player.engine.EnginePlaybackState
import com.smdaf.app.feature.video.player.engine.PlaybackEngine
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * `ActivePlaybackHost` 宿主级协程运行时单测：
 * 使用 `testEngineFactory` 注入可控假内核，覆盖睡眠定时倒计时/Doze 补偿、
 * `EndOfVideo` 双内核队列截断与循环压制还原，以及 `seekVideo()` 加载前后与切视频清理行为。
 */
@OptIn(ExperimentalCoroutinesApi::class)
@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ActivePlaybackHostRuntimeTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun `countdown sleep timer pauses playback on expiry and clears timer state`() {
        val dispatcher = StandardTestDispatcher()
        val testScope = TestScope(dispatcher)
        var nowMs = 1_000L
        val fakeEngine = FakePlaybackEngine(PlayerEngineType.MEDIA3)
        val host = createHost(testScope, fakeEngine, clockMs = { nowMs })

        loadVideo(host, "BV1TIMER", cid = 101L)
        assertTrue(fakeEngine.state.value.isPlaying)

        host.setSleepTimerMinutes(2)
        assertTrue(host.sleepTimer.value is SleepTimerState.Countdown)

        nowMs += 119_000L
        testScope.advanceTimeBy(119_000L)
        testScope.runCurrent()
        assertTrue(fakeEngine.state.value.isPlaying)
        assertTrue(host.sleepTimer.value is SleepTimerState.Countdown)

        nowMs += 1_000L
        testScope.advanceTimeBy(1_000L)
        testScope.runCurrent()
        assertEquals(SleepTimerState.Off, host.sleepTimer.value)
        assertFalse(fakeEngine.state.value.playWhenReady)
        assertFalse(fakeEngine.state.value.isPlaying)
        assertEquals(1, fakeEngine.pauseCalls)
        assertFalse(host.snapshot.value.playWhenReady)
    }

    @Test
    fun `foreground compensates expired and partial countdown after Doze sleep`() {
        val dispatcher = StandardTestDispatcher()
        val testScope = TestScope(dispatcher)
        var nowMs = 10_000L
        val fakeEngine = FakePlaybackEngine(PlayerEngineType.MEDIA3)
        val host = createHost(testScope, fakeEngine, clockMs = { nowMs })

        loadVideo(host, "BV1DOZE", cid = 201L)
        host.setSleepTimerMinutes(5)

        host.background()
        val pausesBeforeReturn = fakeEngine.pauseCalls
        nowMs = 130_000L
        host.foreground()
        testScope.runCurrent()
        assertTrue(host.sleepTimer.value is SleepTimerState.Countdown)
        assertEquals(pausesBeforeReturn, fakeEngine.pauseCalls)

        host.background()
        val pausesBeforeExpiredReturn = fakeEngine.pauseCalls
        nowMs = 370_000L
        host.foreground()
        testScope.runCurrent()
        assertEquals(SleepTimerState.Off, host.sleepTimer.value)
        assertEquals(pausesBeforeExpiredReturn + 1, fakeEngine.pauseCalls)
        assertFalse(fakeEngine.state.value.playWhenReady)
    }

    @Test
    fun `end of video timer truncates trailing queue for Media3 and suppresses single and list loop until video ends`() {
        val dispatcher = StandardTestDispatcher()
        val testScope = TestScope(dispatcher)
        val fakeEngine = FakePlaybackEngine(PlayerEngineType.MEDIA3)
        var endedCallbacks = 0
        val host = createHost(
            testScope = testScope,
            engine = fakeEngine,
            onVideoEnded = { endedCallbacks += 1 },
        )

        val queue = listOf(
            playlistItem("BV1V1"),
            playlistItem("BV1V2"),
            playlistItem("BV1V3"),
        )
        host.syncPlaybackQueue(queue)
        host.setLoopMode(singleLoop = true, listLoop = true)
        loadVideo(host, "BV1V1", cid = 301L)

        assertEquals(listOf("BV1V1", "BV1V2", "BV1V3"), fakeEngine.syncedQueueBvids)
        assertTrue(fakeEngine.singleLoop)
        assertTrue(fakeEngine.listLoop)

        host.setSleepTimerEndOfVideo()
        assertEquals(SleepTimerState.EndOfVideo, host.sleepTimer.value)
        assertFalse(fakeEngine.singleLoop)
        assertFalse(fakeEngine.listLoop)
        assertEquals(listOf("BV1V1"), fakeEngine.syncedQueueBvids)

        fakeEngine.emitEnded()
        assertEquals(SleepTimerState.Off, host.sleepTimer.value)
        assertEquals("BV1V1", host.snapshot.value.bvid)
        assertEquals(1, fakeEngine.pauseCalls)
        assertEquals(0, endedCallbacks)
        assertTrue(fakeEngine.singleLoop)
        assertTrue(fakeEngine.listLoop)
        assertEquals(listOf("BV1V1", "BV1V2", "BV1V3"), fakeEngine.syncedQueueBvids)
    }

    @Test
    fun `cancelling end of video timer restores full queue sync and loop flags`() {
        val dispatcher = StandardTestDispatcher()
        val testScope = TestScope(dispatcher)
        val fakeEngine = FakePlaybackEngine(PlayerEngineType.MEDIA3)
        val host = createHost(testScope, fakeEngine)

        host.syncPlaybackQueue(listOf(playlistItem("BV1A"), playlistItem("BV1B")))
        host.setLoopMode(singleLoop = false, listLoop = true)
        loadVideo(host, "BV1A", cid = 401L)

        host.setSleepTimerEndOfVideo()
        assertEquals(listOf("BV1A"), fakeEngine.syncedQueueBvids)
        assertFalse(fakeEngine.listLoop)

        host.cancelSleepTimer()
        assertEquals(SleepTimerState.Off, host.sleepTimer.value)
        assertEquals(listOf("BV1A", "BV1B"), fakeEngine.syncedQueueBvids)
        assertTrue(fakeEngine.listLoop)
    }

    @Test
    fun `seekVideo queues pending target before load, seeks immediately after load, and clears stale target on switch`() {
        val dispatcher = StandardTestDispatcher()
        val testScope = TestScope(dispatcher)
        val fakeEngine = FakePlaybackEngine(PlayerEngineType.MEDIA3)
        val host = createHost(testScope, fakeEngine)

        assertFalse(host.seekVideo("BV1SEEK1", 45_000L, autoPlay = true))

        loadVideo(host, "BV1SEEK1", cid = 501L, resumePositionMs = 12_000L)
        assertEquals(45_000L, fakeEngine.lastOpenStartPositionMs)

        assertTrue(host.seekVideo("BV1SEEK1", 90_000L, autoPlay = true))
        assertEquals(90_000L, fakeEngine.lastSeekPositionMs)

        assertFalse(host.seekVideo("BV1STALE", 77_000L, autoPlay = true))
        loadVideo(host, "BV1OTHER", cid = 502L, resumePositionMs = 5_000L)
        assertEquals(5_000L, fakeEngine.lastOpenStartPositionMs)

        loadVideo(host, "BV1STALE", cid = 503L, resumePositionMs = 3_000L)
        assertEquals(3_000L, fakeEngine.lastOpenStartPositionMs)
    }

    @Test
    fun `filterQueueForEngineSync truncates after current item only when requested`() {
        val queue = listOf(playlistItem("BV1"), playlistItem("BV2"), playlistItem("BV3"))
        assertEquals(
            listOf("BV1", "BV2", "BV3"),
            filterQueueForEngineSync(queue, "BV2", truncateAfterCurrent = false).map { it.bvid },
        )
        assertEquals(
            listOf("BV1", "BV2"),
            filterQueueForEngineSync(queue, "BV2", truncateAfterCurrent = true).map { it.bvid },
        )
        assertTrue(filterQueueForEngineSync(queue, "BV_MISSING", truncateAfterCurrent = true).isEmpty())
    }

    @Test
    fun `switching pages preserves independent per-cid progress and auto-advances before continuing queue`() {
        val dispatcher = StandardTestDispatcher()
        val testScope = TestScope(dispatcher)
        val fakeEngine = FakePlaybackEngine(PlayerEngineType.MEDIA3)
        val dao = FakeProgressDao()
        val pages = listOf(
            VideoPage(cid = 1001L, page = 1, part = "上篇", durationSeconds = 300L),
            VideoPage(cid = 1002L, page = 2, part = "下篇", durationSeconds = 300L),
        )
        val endedBvids = mutableListOf<String>()
        val loadedPartCids = mutableListOf<Long>()
        val host = ActivePlaybackHost(
            context = context,
            runtime = PlaybackRuntime(context),
            progressDao = dao,
            scope = testScope,
            loadMiniMedia = { bvid, _ -> makeDetail(bvid, cid = 1001L, pages = pages) to makeSource("$bvid-1001") },
            onVideoEnded = { endedBvids += it },
            loadPartMedia = { bvid, cid, _ ->
                loadedPartCids += cid
                makeDetail(bvid, cid = 1001L, pages = pages) to makeSource("$bvid-$cid")
            },
        )
        host.testEngineFactory = { fakeEngine }

        host.setLoopMode(singleLoop = false, listLoop = true)
        host.syncPlaybackQueue(listOf(playlistItem("BV1MP"), playlistItem("BV1NEXT")))
        host.updateMetadata(bvid = "BV1MP", title = "多P视频", cid = 1001L, pages = pages)
        host.ensureSourceLoaded(
            bvid = "BV1MP",
            cid = 1001L,
            resumePositionMs = 0L,
            source = makeSource("BV1MP-1001"),
            revision = 1,
            autoPlay = true,
        )
        assertEquals(listOf("BV1MP"), fakeEngine.syncedQueueBvids)
        assertFalse(fakeEngine.listLoop)

        fakeEngine.seekTo(45_000L)
        assertTrue(host.switchPage(1002L, autoPlay = true))
        testScope.runCurrent()
        assertEquals(1002L, host.currentCid)
        assertEquals(0L, fakeEngine.lastOpenStartPositionMs)
        assertEquals(listOf(1002L), loadedPartCids)
        assertEquals(listOf("BV1MP", "BV1NEXT"), fakeEngine.syncedQueueBvids)
        assertTrue(fakeEngine.listLoop)

        fakeEngine.seekTo(88_000L)
        assertTrue(host.switchPage(1001L, autoPlay = true))
        testScope.runCurrent()
        assertEquals(1001L, host.currentCid)
        assertEquals(45_000L, fakeEngine.lastOpenStartPositionMs)
        assertFalse(fakeEngine.listLoop)

        fakeEngine.emitEnded()
        testScope.runCurrent()
        assertEquals(1002L, host.currentCid)
        assertEquals(88_000L, fakeEngine.lastOpenStartPositionMs)
        assertTrue(fakeEngine.listLoop)
        assertTrue(endedBvids.isEmpty())

        host.retryActiveVideo()
        testScope.runCurrent()
        assertEquals(1002L, host.currentCid)
        assertEquals(1002L, loadedPartCids.last())

        fakeEngine.emitEnded()
        testScope.runCurrent()
        assertEquals(listOf("BV1MP"), endedBvids)
    }

    @Test
    fun `chapters load asynchronously per cid and degrade silently on failure without blocking playback`() {
        val dispatcher = StandardTestDispatcher()
        val testScope = TestScope(dispatcher)
        val fakeEngine = FakePlaybackEngine(PlayerEngineType.MEDIA3)
        val host = ActivePlaybackHost(
            context = context,
            runtime = PlaybackRuntime(context),
            progressDao = FakeProgressDao(),
            scope = testScope,
            loadMiniMedia = { bvid, _ -> makeDetail(bvid, cid = 1L) to makeSource(bvid) },
            onVideoEnded = {},
            loadChapters = { _, cid ->
                if (cid == 701L) {
                    listOf(
                        VideoChapter(title = "开场", startMs = 0L, endMs = 60_000L),
                        VideoChapter(title = "总结", startMs = 60_000L, endMs = 120_000L),
                    )
                } else {
                    throw IllegalStateException("chapter api blocked")
                }
            },
        )
        host.ioDispatcher = dispatcher
        host.testEngineFactory = { fakeEngine }

        loadVideo(host, "BV1CHAP", cid = 701L)
        assertTrue(fakeEngine.state.value.isPlaying)
        testScope.runCurrent()
        assertEquals(listOf("开场", "总结"), host.chapters.value.map { it.title })

        loadVideo(host, "BV1CHAP", cid = 702L)
        assertTrue(fakeEngine.state.value.isPlaying)
        testScope.runCurrent()
        assertTrue(host.chapters.value.isEmpty())
    }

    private fun createHost(
        testScope: TestScope,
        engine: FakePlaybackEngine,
        clockMs: () -> Long = { 0L },
        onVideoEnded: (String) -> Unit = {},
    ): ActivePlaybackHost {
        val host = ActivePlaybackHost(
            context = context,
            runtime = PlaybackRuntime(context),
            progressDao = FakeProgressDao(),
            scope = testScope,
            loadMiniMedia = { bvid, _ -> makeDetail(bvid, cid = 1L) to makeSource(bvid) },
            onVideoEnded = onVideoEnded,
        )
        host.sleepTimerClockMs = clockMs
        host.testEngineFactory = { engine }
        return host
    }

    private fun loadVideo(
        host: ActivePlaybackHost,
        bvid: String,
        cid: Long,
        resumePositionMs: Long = 0L,
        autoPlay: Boolean = true,
    ) {
        host.updateMetadata(bvid = bvid, title = "Title $bvid")
        host.ensureSourceLoaded(
            bvid = bvid,
            cid = cid,
            resumePositionMs = resumePositionMs,
            source = makeSource(bvid),
            revision = 1,
            autoPlay = autoPlay,
        )
    }

    private fun playlistItem(bvid: String) = PlaylistItem(
        bvid = bvid,
        title = "Video $bvid",
        creatorName = "UP",
        creatorId = 1L,
        coverUrl = "",
    )

    private fun makeDetail(bvid: String, cid: Long, pages: List<VideoPage> = emptyList()) = VideoDetail(
        bvid = bvid,
        aid = 1L,
        cid = cid,
        title = "Video $bvid",
        description = "",
        creatorName = "UP",
        creatorId = 1L,
        creatorAvatar = "",
        publishedAtEpochSeconds = 0L,
        durationSeconds = 300L,
        coverUrl = "",
        pages = pages,
    )

    private fun makeSource(bvid: String) = PlaybackSource.Progressive(
        parts = listOf(PlaybackPart(urls = listOf("https://example.com/$bvid.mp4"), durationMs = 300_000L)),
        qualityLabel = "1080P",
    )

    private class FakeProgressDao : PlaybackProgressDao {
        private val store = MutableStateFlow<Map<Pair<String, Long>, PlaybackProgressEntity>>(emptyMap())

        override suspend fun upsert(progress: PlaybackProgressEntity) {
            store.value = store.value + ((progress.bvid to progress.cid) to progress)
        }

        override suspend fun get(bvid: String): PlaybackProgressEntity? =
            store.value.values.filter { it.bvid == bvid }.maxByOrNull { it.updatedAtEpochMillis }

        override suspend fun get(bvid: String, cid: Long): PlaybackProgressEntity? =
            store.value[bvid to cid]

        override fun observe(bvid: String): Flow<PlaybackProgressEntity?> =
            store.map { map -> map.values.filter { it.bvid == bvid }.maxByOrNull { it.updatedAtEpochMillis } }

        override suspend fun delete(bvid: String) {
            store.value = store.value.filterKeys { it.first != bvid }
        }

        override suspend fun pruneOlderThan(cutoffEpochMillis: Long) = Unit
        override suspend fun trimToLimit(maxCount: Int) = Unit
        override suspend fun clearAll() {
            store.value = emptyMap()
        }
    }

    private class FakePlaybackEngine(
        override val engineType: PlayerEngineType,
    ) : PlaybackEngine {
        private val mutableState = MutableStateFlow(EnginePlaybackState(engineType = engineType))
        override val state: StateFlow<EnginePlaybackState> = mutableState.asStateFlow()
        override var currentSource: PlaybackSource? = null
            private set
        override var currentMediaId: String = ""
            private set
        override var allowBackgroundPlayback: Boolean = false
        override var backgroundKeepVideoStream: Boolean = false
        override val callbacks: EngineCallbacks = EngineCallbacks()

        var singleLoop: Boolean = false
            private set
        var listLoop: Boolean = false
            private set
        var syncedQueueBvids: List<String> = emptyList()
            private set
        var pauseCalls: Int = 0
            private set
        var lastOpenStartPositionMs: Long = -1L
            private set
        var lastSeekPositionMs: Long = -1L
            private set

        override fun open(
            source: PlaybackSource,
            startPositionMs: Long,
            autoPlay: Boolean,
            metadata: EngineMediaMetadata,
            resetForNewVideo: Boolean,
            mediaId: String,
        ) {
            currentSource = source
            currentMediaId = mediaId
            lastOpenStartPositionMs = startPositionMs
            val next = mutableState.value.copy(
                positionMs = startPositionMs,
                durationMs = 300_000L,
                isPlaying = autoPlay,
                playWhenReady = autoPlay,
                isEnded = false,
                isSeekable = true,
                hasStartedPlayback = autoPlay,
                failure = null,
            )
            mutableState.value = next
            callbacks.onStateChanged?.invoke(next)
            if (autoPlay) callbacks.onPlaybackStarted?.invoke()
        }

        override fun attachResolvedSource(mediaId: String, source: PlaybackSource) {
            currentMediaId = mediaId
            currentSource = source
        }

        override fun updateMediaMetadata(metadata: EngineMediaMetadata, mediaId: String) = Unit

        override fun syncQueue(
            items: List<PlaylistItem>,
            resolveMedia: suspend (String) -> Pair<VideoDetail, PlaybackSource>,
            onDeferredResolved: (String, VideoDetail, PlaybackSource) -> Unit,
        ) {
            syncedQueueBvids = items.map { it.bvid }
        }

        override fun canReuseDeferredItem(mediaId: String): Boolean = false

        override fun play() {
            val next = mutableState.value.copy(isPlaying = true, playWhenReady = true, isEnded = false, hasStartedPlayback = true)
            mutableState.value = next
            callbacks.onStateChanged?.invoke(next)
        }

        override fun pause() {
            pauseCalls += 1
            val next = mutableState.value.copy(isPlaying = false, playWhenReady = false)
            mutableState.value = next
            callbacks.onStateChanged?.invoke(next)
        }

        override fun seekTo(positionMs: Long) {
            lastSeekPositionMs = positionMs
            val next = mutableState.value.copy(positionMs = positionMs, isEnded = false)
            mutableState.value = next
            callbacks.onStateChanged?.invoke(next)
        }

        override fun refreshPositionSnapshot(): EnginePlaybackState = mutableState.value
        override fun selectQuality(label: String?) = Unit
        override fun setVideoCodecPreference(preference: VideoCodecPreference) = Unit
        override fun setDefaultPlaybackSpeed(speed: Float, applyImmediately: Boolean) = Unit
        override fun selectPlaybackSpeed(speed: Float) = Unit
        override fun setLongPressBoost(active: Boolean) = Unit
        override fun setLoopMode(singleLoop: Boolean, listLoop: Boolean) {
            this.singleLoop = singleLoop
            this.listLoop = listLoop
        }

        override fun setPlayerVolume(volume: Float) = Unit
        override fun setVolumeEqualizerEnabled(enabled: Boolean) = Unit
        override fun background() {
            if (!allowBackgroundPlayback) pause()
        }

        override fun foreground() = Unit
        override fun pauseForCover() = pause()
        override fun pauseAwaitingManualStart() = pause()
        override fun stopAndReset() {
            currentSource = null
            currentMediaId = ""
            mutableState.value = EnginePlaybackState(engineType = engineType)
        }

        override fun release() = Unit

        @Composable
        override fun RenderSurface(modifier: Modifier, aspectMode: PlayerAspectMode, useTextureView: Boolean) = Unit

        override fun captureCurrentFrame(): ImageBitmap? = null

        override fun mediaSessionPlayer(): Player = throw UnsupportedOperationException("Not used in fake engine")

        fun emitEnded() {
            val next = mutableState.value.copy(isPlaying = false, isEnded = true, positionMs = mutableState.value.durationMs)
            mutableState.value = next
            callbacks.onStateChanged?.invoke(next)
            callbacks.onPlaybackEnded?.invoke()
        }
    }
}
