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
import com.smdaf.app.data.bilibili.PlaybackTrack
import com.smdaf.app.data.local.PlaybackProgressDao
import com.smdaf.app.data.local.PlaybackProgressEntity
import com.smdaf.app.domain.PlayerAspectMode
import com.smdaf.app.domain.PlayerEngineType
import com.smdaf.app.domain.PlaylistItem
import com.smdaf.app.domain.SponsorBlockCategory
import com.smdaf.app.domain.SponsorBlockSkipMode
import com.smdaf.app.domain.SponsorSegment
import com.smdaf.app.domain.VideoChapter
import com.smdaf.app.domain.VideoCodecPreference
import com.smdaf.app.domain.VideoDetail
import com.smdaf.app.domain.VideoPage
import com.smdaf.app.feature.video.player.engine.EngineCallbacks
import com.smdaf.app.feature.video.player.engine.EngineMediaMetadata
import com.smdaf.app.feature.video.player.engine.EnginePlaybackState
import com.smdaf.app.feature.video.player.engine.FrameInterpolationCapable
import com.smdaf.app.feature.video.player.engine.PlaybackEngine
import com.smdaf.app.feature.video.player.engine.PlaybackSelection
import kotlinx.coroutines.CompletableDeferred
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
    fun switchingEnginesResumesTheSelectedVersionAndOriginalAtTheirCurrentPositions() {
        val media3 = FakePlaybackEngine(PlayerEngineType.MEDIA3)
        val host = createHost(TestScope(StandardTestDispatcher()), media3)
        val mpv = FakePlaybackEngine(PlayerEngineType.LIBMPV)
        host.testEngineFactory = { if (it == PlayerEngineType.MEDIA3) media3 else mpv }
        val source = PlaybackSource.Dash(emptyList(), emptyList(), 300_000L, partId = 7L)
        host.ensureSourceLoaded("BV1TEST", 7L, 0L, source, 1, true)
        media3.selection = PlaybackSelection("1080P", 30280, "BV1TEST:7:1280x720:4.25-lite")
        media3.seekTo(27_500L)
        media3.selectPlaybackSpeed(1.25f)
        media3.pause()

        host.setPlayerEngine(PlayerEngineType.LIBMPV)
        assertEquals(media3.selection, mpv.selection)
        assertEquals(source, mpv.currentSource)
        assertEquals(27_500L, mpv.lastOpenStartPositionMs)
        assertFalse(mpv.state.value.playWhenReady)
        assertEquals(1.25f, mpv.state.value.playbackSpeed)

        mpv.selection = mpv.selection.copy(rifeKey = null)
        mpv.seekTo(42_000L)
        mpv.play()
        host.setPlayerEngine(PlayerEngineType.MEDIA3)
        assertEquals(mpv.selection, media3.selection)
        assertEquals(42_000L, media3.lastOpenStartPositionMs)
        assertTrue(media3.state.value.playWhenReady)
    }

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

        // 到达前 1 秒仍保持播放
        nowMs += 119_000L
        testScope.advanceTimeBy(119_000L)
        testScope.runCurrent()
        assertTrue(fakeEngine.state.value.isPlaying)
        assertTrue(host.sleepTimer.value is SleepTimerState.Countdown)

        // 到点触发暂停并归零定时态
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
        host.setSleepTimerMinutes(5) // endAt = 310_000ms

        // 模拟 Doze 休眠 2 分钟（未到期），coroutine delay 未推进但墙钟前进
        host.background()
        val pausesBeforeReturn = fakeEngine.pauseCalls
        nowMs = 130_000L
        host.foreground()
        testScope.runCurrent()
        assertTrue(host.sleepTimer.value is SleepTimerState.Countdown)
        assertEquals(pausesBeforeReturn, fakeEngine.pauseCalls)

        // 再模拟 Doze 休眠 4 分钟（已超期），foreground() 应立刻补偿到期暂停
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

        // 常规状态下双循环生效，且完整队列 [V1, V2, V3] 已同步给引擎
        assertEquals(listOf("BV1V1", "BV1V2", "BV1V3"), fakeEngine.syncedQueueBvids)
        assertTrue(fakeEngine.singleLoop)
        assertTrue(fakeEngine.listLoop)

        // 开启「播完当前视频」：压制单集/列表循环，并截断 V1 之后的队列，防止 Media3 提前切到 V2 00:00
        host.setSleepTimerEndOfVideo()
        assertEquals(SleepTimerState.EndOfVideo, host.sleepTimer.value)
        assertFalse(fakeEngine.singleLoop)
        assertFalse(fakeEngine.listLoop)
        assertEquals(listOf("BV1V1"), fakeEngine.syncedQueueBvids)

        // 模拟 V1 播放结束：应停在 V1 结尾并暂停，清除定时，恢复循环设置与完整队列，不触发 onVideoEnded
        fakeEngine.emitEnded()
        assertEquals(SleepTimerState.Off, host.sleepTimer.value)
        assertEquals("BV1V1", host.snapshot.value.bvid)
        assertEquals(1, fakeEngine.pauseCalls)
        assertEquals(0, endedCallbacks)
        assertTrue(fakeEngine.singleLoop)
        assertTrue(fakeEngine.listLoop)
        assertEquals(listOf("BV1V1", "BV1V2", "BV1V3"), fakeEngine.syncedQueueBvids)

        loadVideo(host, "BV1V1", cid = 301L, autoPlay = host.hasStartedVideo("BV1V1"))
        assertTrue(fakeEngine.state.value.isEnded)
        assertFalse(fakeEngine.state.value.playWhenReady)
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

        // 1. 加载前调用 seekVideo -> 返回 false 并暂存目标时间点
        assertFalse(host.seekVideo("BV1SEEK1", 45_000L, autoPlay = true))

        // 首播加载同一视频时直接以暂存时间点 45_000ms 起播，覆盖 resumePositionMs
        loadVideo(host, "BV1SEEK1", cid = 501L, resumePositionMs = 12_000L)
        assertEquals(45_000L, fakeEngine.lastOpenStartPositionMs)

        // 2. 已加载状态下调用 seekVideo -> 立即 seekTo 并返回 true
        assertTrue(host.seekVideo("BV1SEEK1", 90_000L, autoPlay = true))
        assertEquals(90_000L, fakeEngine.lastSeekPositionMs)

        // 3. 为未加载的视频暂存 seek 目标，但随后切换加载另一个视频 -> 旧暂存目标被清理
        assertFalse(host.seekVideo("BV1STALE", 77_000L, autoPlay = true))
        loadVideo(host, "BV1OTHER", cid = 502L, resumePositionMs = 5_000L)
        assertEquals(5_000L, fakeEngine.lastOpenStartPositionMs)

        // 稍后再加载 BV1STALE，不再误用已被清理的 77_000ms，而是使用其 resumePositionMs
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

        // 多集队列中 V1 包含 2 个分 P，且开启 listLoop = true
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
        // P1 仍在播放且有 P2，因此向内核同步的队列被截断为 [BV1MP] 且临时压制 listLoop，避免 Media3 循环 P1 或跳过 P2
        assertEquals(listOf("BV1MP"), fakeEngine.syncedQueueBvids)
        assertFalse(fakeEngine.listLoop)
        assertEquals(1001L, host.snapshot.value.loadedCid)

        // P1 播到 45s 后切到 P2，再把 P2 播到 88s 后切回 P1：两分 P 各自独立保留进度
        fakeEngine.seekTo(45_000L)
        assertTrue(host.switchPage(1002L, autoPlay = true))
        // 切 P 异步解析期间 snapshot.cid 预先切至目标值，snapshot.loadedCid 仍停留在旧 P 直到真正加载落位
        assertEquals(1002L, host.snapshot.value.cid)
        assertEquals(1001L, host.snapshot.value.loadedCid)
        testScope.runCurrent()
        assertEquals(1002L, host.currentCid)
        assertEquals(1002L, host.snapshot.value.loadedCid)
        assertEquals(0L, fakeEngine.lastOpenStartPositionMs)
        assertEquals(listOf(1002L), loadedPartCids)
        // 到达末 P（P2）时，恢复完整多集队列同步 [BV1MP, BV1NEXT] 与 listLoop = true
        assertEquals(listOf("BV1MP", "BV1NEXT"), fakeEngine.syncedQueueBvids)
        assertTrue(fakeEngine.listLoop)

        fakeEngine.seekTo(88_000L)
        assertTrue(host.switchPage(1001L, autoPlay = true))
        testScope.runCurrent()
        assertEquals(1001L, host.currentCid)
        assertEquals(1001L, host.snapshot.value.loadedCid)
        assertEquals(45_000L, fakeEngine.lastOpenStartPositionMs)
        assertFalse(fakeEngine.listLoop)

        // P1 播放结束 -> 自动连播 P2（恢复 P2 此前保存的 88s 进度），且不触发 onVideoEnded；loadedCid 在真正切源后更新
        fakeEngine.emitEnded()
        assertEquals(1002L, host.snapshot.value.cid)
        assertEquals(1001L, host.snapshot.value.loadedCid)
        testScope.runCurrent()
        assertEquals(1002L, host.currentCid)
        assertEquals(1002L, host.snapshot.value.loadedCid)
        assertEquals(88_000L, fakeEngine.lastOpenStartPositionMs)
        assertTrue(fakeEngine.listLoop)
        assertTrue(endedBvids.isEmpty())

        // 末 P（P2）上触发 retryActiveVideo -> 必须保留 P2 cid，不得退回 P1
        host.retryActiveVideo()
        testScope.runCurrent()
        assertEquals(1002L, host.currentCid)
        assertEquals(1002L, loadedPartCids.last())

        // 末 P（P2）播放结束 -> 正常触发 onVideoEnded 交由队列/合集续播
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
        // 播放立即起播，不等待章节接口
        assertTrue(fakeEngine.state.value.isPlaying)
        testScope.runCurrent()
        assertEquals(listOf("开场", "总结"), host.chapters.value.map { it.title })

        // 切至接口报错的分 P -> 静默清空章节且播放不受影响
        loadVideo(host, "BV1CHAP", cid = 702L)
        assertTrue(fakeEngine.state.value.isPlaying)
        testScope.runCurrent()
        assertTrue(host.chapters.value.isEmpty())
    }

    @Test
    fun `sponsorBlock sends zero requests when disabled and skips once with undo and rescheduled expiry when enabled`() {
        val dispatcher = StandardTestDispatcher()
        val testScope = TestScope(dispatcher)
        var nowMs = 1_000L
        val fakeEngine = FakePlaybackEngine(PlayerEngineType.MEDIA3)
        var sponsorFetchCalls = 0
        val seg1 = SponsorSegment(
            uuid = "sb-1",
            startMs = 20_000L,
            endMs = 50_000L,
            category = SponsorBlockCategory.SPONSOR,
        )
        val seg2 = SponsorSegment(
            uuid = "sb-2",
            startMs = 80_000L,
            endMs = 100_000L,
            category = SponsorBlockCategory.SELFPROMO,
        )
        val host = ActivePlaybackHost(
            context = context,
            runtime = PlaybackRuntime(context),
            progressDao = FakeProgressDao(),
            scope = testScope,
            loadMiniMedia = { bvid, _ -> makeDetail(bvid, cid = 1L) to makeSource(bvid) },
            onVideoEnded = {},
            loadSponsorSegments = { _, _ ->
                sponsorFetchCalls += 1
                listOf(seg1, seg2)
            },
        )
        host.ioDispatcher = dispatcher
        host.sleepTimerClockMs = { nowMs }
        host.testEngineFactory = { fakeEngine }

        // 默认关闭：加载视频不发出任何第三方请求
        loadVideo(host, "BV1SB", cid = 801L)
        testScope.runCurrent()
        assertEquals(0, sponsorFetchCalls)
        assertTrue(host.sponsorBlockState.value.segments.isEmpty())

        // 开启自动跳过：异步拉取片段，不阻塞播放
        host.setSponsorBlockConfig(enabled = true, skipMode = SponsorBlockSkipMode.AUTO)
        testScope.runCurrent()
        assertEquals(1, sponsorFetchCalls)
        assertEquals(listOf(seg1, seg2), host.sponsorBlockState.value.segments)

        // 进入恰饭区间 22_000ms -> 自动跳至 50_000ms
        fakeEngine.seekTo(22_000L)
        assertEquals(50_000L, fakeEngine.state.value.positionMs)
        assertEquals(22_000L, host.sponsorBlockState.value.undoPrompt?.returnPositionMs)

        // 2s 后连续触发第二段跳过 -> 撤销提示定时应重新调度为 5s，不会提前失效，也不会永不过期
        nowMs += 2_000L
        testScope.advanceTimeBy(2_000L)
        fakeEngine.seekTo(82_000L)
        assertEquals(100_000L, fakeEngine.state.value.positionMs)
        assertEquals("sb-2", host.sponsorBlockState.value.undoPrompt?.segment?.uuid)

        // 再过 3s（原第一段定时到点，但第二段还剩 2s）-> 第二段撤销提示仍应存在
        nowMs += 3_000L
        testScope.advanceTimeBy(3_000L)
        testScope.runCurrent()
        assertEquals("sb-2", host.sponsorBlockState.value.undoPrompt?.segment?.uuid)

        // 再过 2s（第二段 5s 到期）-> 自动清除撤销提示
        nowMs += 2_000L
        testScope.advanceTimeBy(2_000L)
        testScope.runCurrent()
        assertEquals(null, host.sponsorBlockState.value.undoPrompt)

        // 切至手动模式并进入已跳过片段外再验证撤销防重跳：手动跳回 seg1 后切回 AUTO 不再重跳
        fakeEngine.seekTo(25_000L)
        assertEquals(25_000L, fakeEngine.state.value.positionMs)

        // 关闭开关 -> 立刻清理片段与提示
        host.setSponsorBlockConfig(enabled = false, skipMode = SponsorBlockSkipMode.AUTO)
        assertTrue(host.sponsorBlockState.value.segments.isEmpty())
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

    @Test
    fun `background transitions preserve timeline and recover transition error race`() {
        val dispatcher = StandardTestDispatcher()
        val testScope = TestScope(dispatcher)
        val fakeEngine = FakePlaybackEngine(PlayerEngineType.MEDIA3)
        val refreshed = mutableListOf<String>()
        val host = ActivePlaybackHost(
            context = context,
            runtime = PlaybackRuntime(context),
            progressDao = FakeProgressDao(),
            scope = testScope,
            loadMiniMedia = { bvid, refresh ->
                if (refresh) refreshed += bvid
                makeDetail(bvid, cid = bvid.hashCode().toLong() and 0xFFFF) to makeSource(bvid)
            },
            onVideoEnded = {},
        ).apply {
            ioDispatcher = dispatcher
            serviceConnector = { null }
            testEngineFactory = { fakeEngine }
            setBackgroundPlayback(true)
        }

        host.syncPlaybackQueue(listOf(playlistItem("BV1BG1"), playlistItem("BV1BG2"), playlistItem("BV1NEXT")))
        loadVideo(host, "BV1BG1", cid = 2001L)
        host.background()

        // 1. 后台 openMiniItem 不清空时间线（不触发 stopAndReset），避免前台服务掉活
        host.openMiniItem(playlistItem("BV1BG2"), autoPlay = true)
        testScope.runCurrent()
        assertEquals(0, fakeEngine.stopAndResetCalls)
        assertEquals("BV1BG2", fakeEngine.currentMediaId)
        assertTrue(fakeEngine.state.value.isPlaying)

        // 2. Media3 切集首错竞态：currentMediaId 已切至 BV1NEXT 但 transition 尚未落位时即触发错误刷新
        fakeEngine.simulateTransitionErrorRace("BV1NEXT")
        testScope.runCurrent()
        assertEquals(listOf("BV1NEXT"), refreshed)
        assertEquals("BV1NEXT", host.snapshot.value.bvid)
        assertTrue(fakeEngine.state.value.isPlaying)
        assertTrue(host.shouldKeepAliveOnTaskRemoved())
    }

    @Test
    fun miniAdvanceReusesReadyAndInFlightPrefetch() {
        for (ready in listOf(true, false)) {
            val dispatcher = StandardTestDispatcher()
            val scope = TestScope(dispatcher)
            val engine = FakePlaybackEngine(PlayerEngineType.LIBMPV)
            val next = playlistItem("BV1B")
            val resolved = CompletableDeferred<Unit>()
            val requests = mutableListOf<String>()
            lateinit var host: ActivePlaybackHost
            host = ActivePlaybackHost(
                context, PlaybackRuntime(context), FakeProgressDao(), scope,
                loadMiniMedia = { id, refresh ->
                    requests += if (refresh) "refresh" else "mini"
                    makeDetail(id, 2L) to makeSource(id)
                },
                onVideoEnded = { host.openMiniItem(next, autoPlay = true) },
                prefetchMedia = { id ->
                    requests += "prefetch"
                    resolved.await()
                    makeDetail(id, 2L) to makeSource(id)
                },
            ).apply {
                ioDispatcher = dispatcher
                serviceConnector = { null }
                testEngineFactory = { engine }
                setPlayerEngine(PlayerEngineType.LIBMPV)
            }
            host.syncPlaybackQueue(listOf(playlistItem("BV1A"), next))
            loadVideo(host, "BV1A", cid = 1L)
            host.pinMiniPlayer("BV1A")
            if (ready) resolved.complete(Unit)
            scope.advanceTimeBy(1_500L)
            engine.emitEnded()
            scope.runCurrent()
            if (!ready) {
                assertFalse(host.ownsSource(next.bvid))
                host.togglePlayPause()
                resolved.complete(Unit)
                scope.runCurrent()
            }
            assertEquals(listOf("prefetch"), requests)
            assertEquals(next.bvid, engine.currentMediaId)
            assertEquals(ready, engine.state.value.playWhenReady)

            host.retryActiveVideo()
            scope.runCurrent()
            assertEquals(listOf("prefetch", "refresh"), requests)
        }
    }

    @Test
    fun `proactive refresh retries transient failures, compensates wall clock, and expires stale cache`() {
        val dispatcher = StandardTestDispatcher()
        val testScope = TestScope(dispatcher)
        val fakeEngine = FakePlaybackEngine(PlayerEngineType.MEDIA3)
        var wallNowMs = 1_800_000_000_000L
        fun signedSource(tag: String, ttlMs: Long) = PlaybackSource.Progressive(
            parts = listOf(PlaybackPart(listOf("https://upos.bilivideo.com/$tag.mp4?deadline=${(wallNowMs + ttlMs) / 1_000L}"), 300_000L)),
            qualityLabel = "1080P",
        )
        var refreshCalls = 0
        var prefetchCalls = 0
        val host = ActivePlaybackHost(
            context = context,
            runtime = PlaybackRuntime(context),
            progressDao = FakeProgressDao(),
            scope = testScope,
            loadMiniMedia = { bvid, _ -> makeDetail(bvid, cid = 4001L) to makeSource(bvid) },
            onVideoEnded = {},
            prefetchMedia = { bvid -> prefetchCalls += 1; makeDetail(bvid, cid = 5002L) to signedSource("$bvid-$prefetchCalls", 600_000L) },
            loadPartMedia = { bvid, cid, _ ->
                if (++refreshCalls == 1) throw java.io.IOException("transient blip")
                makeDetail(bvid, cid = cid) to signedSource(bvid, 7_200_000L)
            },
        ).apply {
            ioDispatcher = dispatcher
            wallClockMs = { wallNowMs }
            serviceConnector = { null }
            testEngineFactory = { fakeEngine }
            setBackgroundPlayback(true)
        }

        host.syncPlaybackQueue(listOf(playlistItem("BV1LONG"), playlistItem("BV1P2")))
        host.ensureSourceLoaded("BV1LONG", 4001L, 0L, signedSource("BV1LONG", 300_000L), 1, autoPlay = true)
        host.background()

        // 1. 预取缓存按墙钟过期，避免长视频播完后复用到期 URL
        testScope.advanceTimeBy(1_000L); testScope.runCurrent()
        assertEquals(1, prefetchCalls)

        // 2. 主动续期遇瞬态失败按 15s 退避重试并成功热替换
        wallNowMs += 119_000L; testScope.advanceTimeBy(119_000L); testScope.runCurrent()
        assertEquals(1, refreshCalls)
        wallNowMs += 15_000L; testScope.advanceTimeBy(15_000L); testScope.runCurrent()
        assertEquals(2, refreshCalls)
        assertEquals(1, fakeEngine.hotSwapCalls)

        // 3. 墙钟跨越预取缓存安全窗口后重新拉取最新签名流
        wallNowMs += 500_000L
        host.syncPlaybackQueue(listOf(playlistItem("BV1LONG"), playlistItem("BV1P2")))
        testScope.advanceTimeBy(1_000L); testScope.runCurrent()
        assertEquals(2, prefetchCalls)

        // 4. 暂停期间 Doze 导致墙钟跨越下一次续期点 -> 恢复播放立即墙钟补偿续期
        fakeEngine.pause()
        wallNowMs += 7_000_000L
        fakeEngine.play()
        testScope.runCurrent()
        assertEquals(3, refreshCalls)
        assertEquals(2, fakeEngine.hotSwapCalls)
    }

    @Test
    fun hostAppliesFrameInterpolationToNewEngineAndUpdatesItDuringPlayback() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val testScope = TestScope(StandardTestDispatcher())
        val host = ActivePlaybackHost(
            context = context,
            runtime = PlaybackRuntime(context),
            progressDao = FakeProgressDao(),
            scope = testScope,
            loadMiniMedia = { _, _ -> error("unused") },
            onVideoEnded = {},
        )
        val fakeEngine = FakePlaybackEngine(PlayerEngineType.MEDIA3)
        host.testEngineFactory = { fakeEngine }

        host.setFrameInterpolationEnabled(true)
        host.obtainEngine()
        assertTrue(fakeEngine.interpolationEnabled)
        host.setFrameInterpolationEnabled(false)
        assertFalse(fakeEngine.interpolationEnabled)
    }

    @Test
    fun `savePosition captures live snapshot position for online playback while local download starts at zero without touching Room or telemetry`() {
        val dispatcher = StandardTestDispatcher()
        val testScope = TestScope(dispatcher)
        val dao = FakeProgressDao()
        val fakeEngine = FakePlaybackEngine(PlayerEngineType.MEDIA3)
        val telemetryCalls = mutableListOf<String>()
        var chapterCalls = 0
        var sponsorCalls = 0
        val host = ActivePlaybackHost(
            context = context,
            runtime = PlaybackRuntime(context),
            progressDao = dao,
            scope = testScope,
            loadMiniMedia = { bvid, _ -> makeDetail(bvid, cid = 77L) to makeSource(bvid) },
            onVideoEnded = {},
            loadChapters = { _, _ -> chapterCalls += 1; emptyList() },
            loadSponsorSegments = { _, _ -> sponsorCalls += 1; emptyList() },
            onWatchProgress = { bvid, _, _, _, _, _ -> telemetryCalls += bvid },
        ).apply {
            ioDispatcher = dispatcher
            serviceConnector = { null }
            testEngineFactory = { fakeEngine }
            setSponsorBlockConfig(enabled = true, skipMode = SponsorBlockSkipMode.AUTO)
        }
        val online = PlaybackSource.Dash(
            video = listOf(PlaybackTrack(listOf("https://upos.bilivideo.com/v.m4s"), "1080P", "avc1", 2_000_000, 1920, 1080, 30f, null, 80)),
            audio = emptyList(),
            durationMs = 300_000L,
            partId = 77L,
        )
        val localKey = "BV1DL:77:1920x1080"
        val local = PlaybackSource.Dash(
            video = listOf(PlaybackTrack(listOf("file:///storage/emulated/0/Download/SMDAF/v.mp4"), "1080P", "avc1", 2_000_000, 1920, 1080, 30f, null, 80)),
            audio = emptyList(),
            durationMs = 300_000L,
            partId = 77L,
        )

        // 1. 在线播放退出时保存实时进度并上报遥测
        host.ensureSourceLoaded("BV1DL", 77L, 0L, online, revision = 1, autoPlay = true)
        testScope.runCurrent()
        assertEquals(1, chapterCalls)
        assertEquals(1, sponsorCalls)
        fakeEngine.livePositionOverrideMs = 92_000L
        host.stopAndClear()
        testScope.runCurrent()
        assertEquals(92_000L, kotlinx.coroutines.runBlocking { dao.get("BV1DL", 77L)?.positionMs })
        val telemetryBeforeLocal = telemetryCalls.size

        // 2. 本地下载播放强制从 0L 起播（无视 Room 中的 92_000L），不拉章节/空降，退出时不改写 Room 或上报遥测
        host.ensureSourceLoaded(
            bvid = "BV1DL",
            cid = 77L,
            resumePositionMs = 92_000L,
            source = local,
            revision = 1,
            autoPlay = true,
            downloadKey = localKey,
        )
        testScope.runCurrent()
        assertEquals(local, fakeEngine.currentSource)
        assertEquals(localKey, fakeEngine.currentMediaId)
        assertEquals(0L, fakeEngine.lastOpenStartPositionMs)
        assertEquals(localKey, host.snapshot.value.downloadKey)
        assertEquals(1, chapterCalls)
        assertEquals(1, sponsorCalls)

        fakeEngine.livePositionOverrideMs = 145_000L
        host.stopAndClear()
        testScope.runCurrent()
        assertEquals(92_000L, kotlinx.coroutines.runBlocking { dao.get("BV1DL", 77L)?.positionMs })
        assertEquals(telemetryBeforeLocal, telemetryCalls.size)
    }

    @Test
    fun `local downloads queue switches same-bvid parts using downloadKey without any online request`() {
        val dispatcher = StandardTestDispatcher()
        val testScope = TestScope(dispatcher)
        val dao = FakeProgressDao()
        val fakeEngine = FakePlaybackEngine(PlayerEngineType.LIBMPV)
        val runtime = PlaybackRuntime(context)
        val tasks = runtime.rifeTasks
        val restoreDeadline = System.currentTimeMillis() + 5_000L
        while (!tasks.restored.isCompleted && System.currentTimeMillis() < restoreDeadline) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        assertTrue("RifeTasks.restored should complete", tasks.restored.isCompleted)

        val keyP1 = "BV1LOCALQ:101:1280x720"
        val keyP4 = "BV1LOCALQ:104:1280x720"
        val fileP1 = java.io.File(context.cacheDir, "test-local-p1.mp4").apply { writeText("mp4-p1") }
        val fileP4 = java.io.File(context.cacheDir, "test-local-p4.mp4").apply { writeText("mp4-p4") }
        val videosField = tasks.javaClass.getDeclaredField("videos").apply { isAccessible = true }
        val videos = videosField.get(tasks)
        val itemsField = videos.javaClass.getDeclaredField("items").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val sourceState = itemsField.get(videos) as MutableStateFlow<Map<String, com.smdaf.app.feature.video.player.engine.VideoCacheState>>
        val previousSources = sourceState.value
        sourceState.value = previousSources + mapOf(
            keyP1 to com.smdaf.app.feature.video.player.engine.VideoCacheState(
                key = keyP1, title = "多P教程", quality = "720P", bytes = fileP1.length(),
                ready = true, file = fileP1, hasAudio = true, durationMs = 120_000L, pageNumber = 1,
            ),
            keyP4 to com.smdaf.app.feature.video.player.engine.VideoCacheState(
                key = keyP4, title = "多P教程", quality = "720P", bytes = fileP4.length(),
                ready = true, file = fileP4, hasAudio = true, durationMs = 180_000L, pageNumber = 4,
            ),
        )

        var onlineRequests = 0
        try {
            val host = ActivePlaybackHost(
                context = context,
                runtime = runtime,
                progressDao = dao,
                scope = testScope,
                loadMiniMedia = { _, _ -> onlineRequests += 1; error("本地队列切集不应发在线请求") },
                onVideoEnded = {},
                prefetchMedia = { _ -> onlineRequests += 1; error("本地队列不应触发在线预取") },
            ).apply {
                ioDispatcher = dispatcher
                serviceConnector = { null }
                testEngineFactory = { fakeEngine }
                setPlayerEngine(PlayerEngineType.LIBMPV)
            }
            val itemP1 = PlaylistItem("BV1LOCALQ", "多P教程 · P1", "UP", 1L, "", downloadKey = keyP1)
            val itemP4 = PlaylistItem("BV1LOCALQ", "多P教程 · P4", "UP", 1L, "", downloadKey = keyP4)
            host.syncPlaybackQueue(listOf(itemP1, itemP4))
            host.setPlayerVolume(0.35f)
            host.setVolumeEqualizerEnabled(false)

            // 预存一份 Room 在线进度，验证本地切集绝不读取它
            kotlinx.coroutines.runBlocking {
                dao.upsert(PlaybackProgressEntity("BV1LOCALQ", 104L, 66_000L, 180_000L, 1L))
            }

            host.switchToQueueItem(itemP1, autoPlay = true)
            val p1Deadline = System.currentTimeMillis() + 5_000L
            while (fakeEngine.currentMediaId != keyP1 && System.currentTimeMillis() < p1Deadline) {
                testScope.runCurrent()
                Thread.sleep(10)
            }
            assertEquals(keyP1, fakeEngine.currentMediaId)
            assertEquals(0L, fakeEngine.lastOpenStartPositionMs)
            assertEquals(listOf(keyP1, keyP4), fakeEngine.syncedQueueKeys)
            assertTrue("活跃播放中的本地下载应标记为使用中", tasks.sources.value.getValue(keyP1).inUse)
            assertEquals(0.35f, fakeEngine.appliedVolume)
            assertFalse(fakeEngine.equalizerOn)
            host.setPlayerVolume(0.6f)
            host.setVolumeEqualizerEnabled(true)

            // 同 BV 切至第 4 P：零在线请求、从 0L 起播、释放旧文件使用锁并锁定新文件
            host.switchToQueueItem(itemP4, autoPlay = true)
            val p4Deadline = System.currentTimeMillis() + 5_000L
            while (fakeEngine.currentMediaId != keyP4 && System.currentTimeMillis() < p4Deadline) {
                testScope.runCurrent()
                Thread.sleep(10)
            }
            assertEquals(0, onlineRequests)
            assertEquals(keyP4, fakeEngine.currentMediaId)
            assertEquals(keyP4, host.snapshot.value.downloadKey)
            assertEquals(104L, host.currentCid)
            assertEquals(0L, fakeEngine.lastOpenStartPositionMs)
            assertFalse(tasks.sources.value.getValue(keyP1).inUse)
            assertTrue(tasks.sources.value.getValue(keyP4).inUse)
            assertEquals(0.6f, fakeEngine.appliedVolume)
            assertTrue(fakeEngine.equalizerOn)

            fakeEngine.selectPlaybackSpeed(1.25f)
            fakeEngine.seekTo(18_000L)
            fakeEngine.pause()
            val media3 = FakePlaybackEngine(PlayerEngineType.MEDIA3)
            host.testEngineFactory = { media3 }
            host.setPlayerEngine(PlayerEngineType.MEDIA3)
            assertEquals(keyP4, media3.currentMediaId)
            assertEquals(18_000L, media3.lastOpenStartPositionMs)
            assertEquals(1.25f, media3.state.value.playbackSpeed)
            assertFalse(media3.state.value.playWhenReady)
            assertEquals(0.6f, media3.appliedVolume)
            assertTrue(media3.equalizerOn)
            assertEquals(0, onlineRequests)

            host.stopAndClear()
            assertFalse(tasks.sources.value.getValue(keyP4).inUse)
            assertEquals(66_000L, kotlinx.coroutines.runBlocking { dao.get("BV1LOCALQ", 104L)?.positionMs })
        } finally {
            sourceState.value = previousSources
            fileP1.delete()
            fileP4.delete()
        }
    }

    @Test
    fun `B2 B3 B4 m2 media3 prebuffered local transition preserves source cid pinnedMiniKey and pageNumber`() {
        val dispatcher = StandardTestDispatcher()
        val testScope = TestScope(dispatcher)
        val dao = FakeProgressDao()
        val fakeEngine = FakePlaybackEngine(PlayerEngineType.MEDIA3)
        val runtime = PlaybackRuntime(context)
        val tasks = runtime.rifeTasks
        val restoreDeadline = System.currentTimeMillis() + 5_000L
        while (!tasks.restored.isCompleted && System.currentTimeMillis() < restoreDeadline) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        assertTrue(tasks.restored.isCompleted)

        val keyP1 = "BV1REV:101:1280x720"
        val keyP4 = "BV1REV:104:1280x720"
        val fileP1 = java.io.File(context.cacheDir, "rev-p1.mp4").apply { writeText("mp4-p1") }
        val fileP4 = java.io.File(context.cacheDir, "rev-p4.mp4").apply { writeText("mp4-p4") }
        val videosField = tasks.javaClass.getDeclaredField("videos").apply { isAccessible = true }
        val videos = videosField.get(tasks)
        val itemsField = videos.javaClass.getDeclaredField("items").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val sourceState = itemsField.get(videos) as MutableStateFlow<Map<String, com.smdaf.app.feature.video.player.engine.VideoCacheState>>
        val previousSources = sourceState.value
        sourceState.value = previousSources + mapOf(
            keyP1 to com.smdaf.app.feature.video.player.engine.VideoCacheState(
                key = keyP1, title = "多P教程", quality = "720P", bytes = fileP1.length(),
                ready = true, file = fileP1, hasAudio = true, durationMs = 120_000L, pageNumber = 1,
            ),
            keyP4 to com.smdaf.app.feature.video.player.engine.VideoCacheState(
                key = keyP4, title = "多P教程", quality = "720P", bytes = fileP4.length(),
                ready = true, file = fileP4, hasAudio = true, durationMs = 180_000L, pageNumber = 4,
            ),
        )
        try {
            val host = ActivePlaybackHost(
                context = context,
                runtime = runtime,
                progressDao = dao,
                scope = testScope,
                loadMiniMedia = { _, _ -> error("不应发起在线请求") },
                onVideoEnded = {},
            ).apply {
                ioDispatcher = dispatcher
                serviceConnector = { null }
                testEngineFactory = { fakeEngine }
            }

            // B3: 多 P 在线视频在 P1 状态下手动切至 P4 后，传给 engine.open 的 EngineMediaMetadata.pageNumber 必须为 4（而非旧值 1）
            val pages = listOf(
                VideoPage(cid = 101L, page = 1, part = "P1", durationSeconds = 120L),
                VideoPage(cid = 102L, page = 2, part = "P2", durationSeconds = 120L),
                VideoPage(cid = 103L, page = 3, part = "P3", durationSeconds = 120L),
                VideoPage(cid = 104L, page = 4, part = "P4", durationSeconds = 180L),
            )
            host.updateMetadata(bvid = "BV1REV", title = "多P教程", cid = 101L, pages = pages)
            host.ensureSourceLoaded("BV1REV", 104L, 0L, makeSource("BV1REV-104"), revision = 1, autoPlay = true)
            assertEquals(4, fakeEngine.lastOpenMetadata.pageNumber)
            assertEquals(3, host.snapshot.value.pageIndex)

            // B4: 严格按 mediaKey 区分同 BV 在线版与本地下载版
            assertTrue(host.ownsSource("BV1REV"))
            assertFalse(host.ownsSource(keyP1))
            assertFalse(host.canShowMini(keyP1))

            // 切至本地下载队列第 1 P，并按 mediaKey 固定小窗
            val itemP1 = PlaylistItem("BV1REV", "多P教程 · P1", "UP", 1L, "", downloadKey = keyP1)
            val itemP4 = PlaylistItem("BV1REV", "多P教程 · P4", "UP", 1L, "", downloadKey = keyP4)
            host.syncPlaybackQueue(listOf(itemP1, itemP4))
            val localP1 = makeSource("local-p1")
            val localP4 = makeSource("local-p4")
            host.ensureSourceLoaded("BV1REV", 101L, 0L, localP1, revision = 1, autoPlay = true, downloadKey = keyP1)
            assertTrue(host.ownsSource(keyP1))
            assertFalse("播放本地下载时裸 bvid 不得误认归属", host.ownsSource("BV1REV"))
            assertTrue(host.pinMiniPlayer(keyP1))
            assertEquals(keyP1, host.pinnedMiniBvid.value)

            // B2: Media3 预缓冲完成下一条本地 P4 并发生原生切集：必须回填 loadedCid/loadedSource、调用 attachResolvedSource 并把 pinnedMiniBvid 推进为 keyP4
            val p4Detail = makeDetail("BV1REV", cid = 104L, pages = listOf(VideoPage(104L, 4, "P4", 180L)))
            fakeEngine.lastOnDeferredResolved?.invoke(keyP4, p4Detail, localP4)
            fakeEngine.reusableDeferredIds += keyP4
            fakeEngine.simulateNativeQueueTransition(
                nextMediaId = keyP4,
                reason = com.smdaf.app.feature.video.player.engine.EngineTransitionReason.AUTO,
            )
            testScope.runCurrent()

            assertEquals(keyP4, host.snapshot.value.downloadKey)
            assertEquals(104L, host.currentCid)
            assertEquals(104L, host.snapshot.value.loadedCid)
            assertEquals(localP4, fakeEngine.currentSource)
            assertTrue(fakeEngine.attachedSources.contains(keyP4 to localP4))
            assertEquals(keyP4, host.pinnedMiniBvid.value)

            // m2: 当 pendingRouteSync 指向 keyP4 时，同 BV 在线版 ensureSourceLoaded 不得绕过门禁抢占
            host.unpinMiniPlayer()
            fakeEngine.simulateNativeQueueTransition(
                nextMediaId = keyP1,
                reason = com.smdaf.app.feature.video.player.engine.EngineTransitionReason.SEEK,
            )
            val beforeOnlineAttempt = fakeEngine.currentMediaId
            host.ensureSourceLoaded("BV1REV", 101L, 0L, makeSource("online-hijack"), revision = 1, autoPlay = true, downloadKey = null)
            assertEquals(beforeOnlineAttempt, fakeEngine.currentMediaId)

            host.stopAndClear()
        } finally {
            sourceState.value = previousSources
            fileP1.delete()
            fileP4.delete()
        }
    }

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
    ) : PlaybackEngine, FrameInterpolationCapable {
        private val mutableState = MutableStateFlow(EnginePlaybackState(engineType = engineType))
        override val state: StateFlow<EnginePlaybackState> = mutableState.asStateFlow()
        override var currentSource: PlaybackSource? = null
            private set
        override var currentMediaId: String = ""
            private set
        override var allowBackgroundPlayback: Boolean = false
        override var backgroundKeepVideoStream: Boolean = false
        override val callbacks: EngineCallbacks = EngineCallbacks()
        override var selection = PlaybackSelection()

        var singleLoop: Boolean = false
            private set
        var listLoop: Boolean = false
            private set
        var syncedQueueBvids: List<String> = emptyList()
            private set
        var syncedQueueKeys: List<String> = emptyList()
            private set
        var pauseCalls: Int = 0
            private set
        var stopAndResetCalls: Int = 0
            private set
        var hotSwapCalls: Int = 0
            private set
        var lastOpenStartPositionMs: Long = -1L
            private set
        var lastOpenMetadata: EngineMediaMetadata = EngineMediaMetadata.EMPTY
            private set
        val attachedSources = mutableListOf<Pair<String, PlaybackSource>>()
        val reusableDeferredIds = mutableSetOf<String>()
        var lastOnDeferredResolved: ((String, VideoDetail, PlaybackSource) -> Unit)? = null
            private set
        var lastSeekPositionMs: Long = -1L
            private set
        var interpolationEnabled = false
            private set
        var livePositionOverrideMs: Long? = null

        override fun open(
            source: PlaybackSource,
            startPositionMs: Long,
            autoPlay: Boolean,
            metadata: EngineMediaMetadata,
            resetForNewVideo: Boolean,
            mediaId: String,
            selection: PlaybackSelection?,
        ) {
            if (selection != null) this.selection = selection
            currentSource = source
            currentMediaId = mediaId
            lastOpenStartPositionMs = startPositionMs
            lastOpenMetadata = metadata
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
            attachedSources += mediaId to source
        }

        override fun refreshStreamUrlsInPlace(mediaId: String, source: PlaybackSource): Boolean {
            if (currentMediaId != mediaId) return false
            currentSource = source
            hotSwapCalls += 1
            return true
        }

        override fun updateMediaMetadata(metadata: EngineMediaMetadata, mediaId: String) = Unit

        override fun syncQueue(
            items: List<PlaylistItem>,
            resolveMedia: suspend (String) -> Pair<VideoDetail, PlaybackSource>,
            onDeferredResolved: (String, VideoDetail, PlaybackSource) -> Unit,
        ) {
            syncedQueueBvids = items.map { it.bvid }
            syncedQueueKeys = items.map { it.itemKey }
            lastOnDeferredResolved = onDeferredResolved
        }

        override fun canReuseDeferredItem(mediaId: String): Boolean = mediaId in reusableDeferredIds

        fun simulateNativeQueueTransition(
            nextMediaId: String,
            reason: com.smdaf.app.feature.video.player.engine.EngineTransitionReason,
        ) {
            currentMediaId = nextMediaId
            currentSource = null
            callbacks.onMediaItemTransitioned?.invoke(nextMediaId, reason)
        }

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

        override fun refreshPositionSnapshot(): EnginePlaybackState {
            val override = livePositionOverrideMs ?: return mutableState.value
            return mutableState.value.copy(positionMs = override).also { mutableState.value = it }
        }
        override fun selectQuality(label: String?) = Unit
        override fun setVideoCodecPreference(preference: VideoCodecPreference) = Unit
        override fun setFrameInterpolationEnabled(enabled: Boolean) {
            interpolationEnabled = enabled
        }
        override fun setDefaultPlaybackSpeed(speed: Float, applyImmediately: Boolean) = Unit
        override fun selectPlaybackSpeed(speed: Float) {
            mutableState.value = mutableState.value.copy(playbackSpeed = speed)
        }
        override fun setLongPressBoost(active: Boolean) = Unit
        override fun setLoopMode(singleLoop: Boolean, listLoop: Boolean) {
            this.singleLoop = singleLoop
            this.listLoop = listLoop
        }

        var appliedVolume = 1f
        var equalizerOn = false
        override fun setPlayerVolume(volume: Float) { appliedVolume = volume }
        override fun setVolumeEqualizerEnabled(enabled: Boolean) { equalizerOn = enabled }
        override fun background() {
            if (!allowBackgroundPlayback) pause()
        }

        override fun foreground() = Unit
        override fun pauseForCover() = pause()
        override fun pauseAwaitingManualStart() = pause()
        override fun stopAndReset() {
            stopAndResetCalls += 1
            currentSource = null
            currentMediaId = ""
            mutableState.value = EnginePlaybackState(engineType = engineType)
        }

        override fun release() = Unit

        @Composable
        override fun RenderSurface(modifier: Modifier, aspectMode: PlayerAspectMode, useTextureView: Boolean) = Unit

        override fun captureCurrentFrame(): ImageBitmap? = null

        override fun mediaSessionPlayer(): Player = throw UnsupportedOperationException("Not used in fake engine")

        fun simulateTransitionErrorRace(nextMediaId: String) {
            currentMediaId = nextMediaId
            currentSource = null
            val next = mutableState.value.copy(isPlaying = false, playWhenReady = true, isEnded = false)
            mutableState.value = next
            callbacks.onExpiredUrlRefresh?.invoke()
        }

        fun emitEnded() {
            val next = mutableState.value.copy(isPlaying = false, isEnded = true, positionMs = mutableState.value.durationMs)
            mutableState.value = next
            callbacks.onStateChanged?.invoke(next)
            callbacks.onPlaybackEnded?.invoke()
        }
    }
}
