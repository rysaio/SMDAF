package com.smdaf.app.feature.video.player

import android.content.Context
import android.os.Looper
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.RenderersFactory
import androidx.media3.test.utils.FakeAudioRenderer
import androidx.media3.test.utils.FakeClock
import androidx.test.core.app.ApplicationProvider
import com.smdaf.app.data.bilibili.PlaybackPart
import com.smdaf.app.data.bilibili.PlaybackSource
import com.smdaf.app.data.local.PlaybackProgressDao
import com.smdaf.app.data.local.PlaybackProgressEntity
import com.smdaf.app.data.playlist.PlaybackQueueStore
import com.smdaf.app.domain.PlaylistItem
import com.smdaf.app.domain.VideoDetail
import com.smdaf.app.feature.video.player.engine.media3.Media3PlaybackEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Media3PlaybackQueueRuntimeTest {
    private lateinit var server: LocalWavServer
    private lateinit var scope: CoroutineScope
    private lateinit var host: ActivePlaybackHost
    private lateinit var queue: PlaybackQueueStore
    private lateinit var runtime: PlaybackRuntime
    private var fakeClock: FakeClock? = null
    private var lastPlayerError: Throwable? = null
    @Volatile
    private var uncaughtError: Throwable? = null
    private var previousUncaughtHandler: Thread.UncaughtExceptionHandler? = null
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        uncaughtError = null
        lastPlayerError = null
        previousUncaughtHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            uncaughtError = RuntimeException("Uncaught on ${thread.name}: ${throwable.message}", throwable)
            println("UNCAUGHT_EXCEPTION on ${thread.name}:\n${throwable.stackTraceToString()}")
        }
        server = LocalWavServer(durationMs = 1_200)
        server.start()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        queue = PlaybackQueueStore()
        runtime = PlaybackRuntime(context)
    }

    @After
    fun tearDown() {
        Thread.setDefaultUncaughtExceptionHandler(previousUncaughtHandler)
        if (::host.isInitialized) {
            host.stopAndClear()
            host.engineOrNull()?.release()
            drainMainLooper(100)
        }
        scope.cancel()
        server.stop()
    }

    private fun createHost(
        resolveDelayMs: (String) -> Long = { 0L },
        onEnded: (String) -> Unit = {},
        simulateRouteSyncOnTransition: Boolean = true,
        prefetchMedia: (suspend (String) -> Pair<VideoDetail, PlaybackSource>)? = null,
    ): ActivePlaybackHost {
        val dao = InMemoryProgressDao()
        val created = ActivePlaybackHost(
            context = context,
            runtime = runtime,
            progressDao = dao,
            scope = scope,
            loadMiniMedia = { bvid, _ ->
                val delayMs = resolveDelayMs(bvid)
                if (delayMs > 0L) delay(delayMs)
                makeMedia(bvid)
            },
            onVideoEnded = onEnded,
            onVideoStarted = { snap ->
                queue.beginPlayback(
                    PlaylistItem(
                        bvid = snap.bvid,
                        title = snap.title,
                        creatorName = snap.creatorName,
                        creatorId = snap.creatorId,
                        coverUrl = snap.coverUrl,
                    ),
                )
            },
            onPlaybackConfirmed = { snap ->
                queue.recordVideoPlayed(
                    PlaylistItem(
                        bvid = snap.bvid,
                        title = snap.title,
                        creatorName = snap.creatorName,
                        creatorId = snap.creatorId,
                        coverUrl = snap.coverUrl,
                    ),
                )
            },
            onQueueItemTransition = { _, nextBvid, autoPlay ->
                queue.jumpTo(nextBvid)
                if (simulateRouteSyncOnTransition) {
                    // Simulate NavigationViewModel + VideoScreen mounting the transitioned video
                    scope.launch {
                        val (detail, source) = makeMedia(nextBvid)
                        host.updateMetadata(
                            bvid = nextBvid,
                            title = detail.title,
                            creatorName = detail.creatorName,
                            creatorId = detail.creatorId,
                        )
                        host.ensureSourceLoaded(
                            bvid = nextBvid,
                            cid = detail.cid,
                            resumePositionMs = 0L,
                            source = source,
                            revision = 1,
                            autoPlay = autoPlay,
                        )
                    }
                }
            },
            shouldAutoPlayAutoTransition = { true },
            prefetchMedia = prefetchMedia,
        )
        created.testEngineFactory = {
            Media3PlaybackEngine(context, runtime = null, resolveScope = scope) { builder ->
                val clock = FakeClock(/* isAutoAdvancing= */ false)
                fakeClock = clock
                builder.setClock(clock)
                builder.setReleaseTimeoutMs(30_000L)
                builder.setDetachSurfaceTimeoutMs(30_000L)
                builder.setRenderersFactory(
                    RenderersFactory { handler, _, audioListener, _, _ ->
                        arrayOf(
                            FakeAudioRenderer(
                                clock.createHandler(handler.looper, null),
                                audioListener,
                            ),
                        )
                    },
                )
            }.also { engine ->
                engine.player.addListener(
                    object : androidx.media3.common.Player.Listener {
                        override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                            lastPlayerError = error
                            println("TEST_PLAYER_ERROR: code=${error.errorCodeName}(${error.errorCode})\n${error.stackTraceToString()}")
                        }
                    },
                )
            }
        }
        scope.launch {
            queue.activePlaylist.collect { playlist ->
                created.syncPlaybackQueue(playlist?.orderedItems().orEmpty())
            }
        }
        host = created
        return created
    }

    private fun makeMedia(bvid: String): Pair<VideoDetail, PlaybackSource> {
        val cid = bvid.hashCode().toLong().and(0x7fffffffL).coerceAtLeast(1L)
        val detail = VideoDetail(
            bvid = bvid,
            aid = cid,
            cid = cid,
            title = "Title-$bvid",
            description = "",
            creatorName = "UP-$bvid",
            creatorId = 1L,
            creatorAvatar = "",
            publishedAtEpochSeconds = 1_700_000_000L,
            durationSeconds = 2L,
            coverUrl = "",
        )
        val source = PlaybackSource.Progressive(
            parts = listOf(PlaybackPart(urls = listOf(server.urlFor(bvid)), durationMs = 1_200L)),
            qualityLabel = "720P",
            headers = emptyMap(),
        )
        return detail to source
    }

    private fun item(bvid: String) = PlaylistItem(
        bvid = bvid,
        title = "Title-$bvid",
        creatorName = "UP-$bvid",
        creatorId = 1L,
        coverUrl = "",
    )

    private fun drainMainLooper(steps: Int = 20) {
        repeat(steps) {
            fakeClock?.advanceTime(25L)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(25))
            Thread.sleep(5)
        }
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun waitUntil(timeoutMs: Long = 10_000L, description: String, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            uncaughtError?.let { throw AssertionError("Uncaught exception while waiting for $description", it) }
            fakeClock?.advanceTime(25L)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(25))
            if (predicate()) return
            Thread.sleep(5)
        }
        shadowOf(Looper.getMainLooper()).idle()
        uncaughtError?.let { throw AssertionError("Uncaught exception while waiting for $description", it) }
        val engine = host.engineOrNull() as? Media3PlaybackEngine
        val timelineIds = engine?.player?.let { p ->
            List(p.mediaItemCount) { i -> p.getMediaItemAt(i).mediaId }
        }
        assertTrue(
            "Timed out waiting for: $description; snapshot=${host.snapshot.value}, " +
                "queue=${queue.activePlaylist.value?.orderedItems()?.map { it.bvid }}@${queue.activePlaylist.value?.currentIndex}, " +
                "hasPlayNext=${queue.hasPlayNext}, exoItems=$timelineIds@${engine?.player?.currentMediaItemIndex}, " +
                "engineState=${host.engineOrNull()?.state?.value}\n" +
                "lastPlayerError=${lastPlayerError?.stackTraceToString()}",
            predicate(),
        )
    }

    @Test
    fun `two play next items finish first play next and transition cleanly to second play next in FILO order`() {
        val endedBvids = mutableListOf<String>()
        createHost(onEnded = { endedBvids += it })

        // 1. Open and play A1
        val (detailA1, sourceA1) = makeMedia("A1")
        host.updateMetadata(bvid = "A1", title = detailA1.title, creatorName = detailA1.creatorName)
        host.ensureSourceLoaded(
            bvid = "A1",
            cid = detailA1.cid,
            resumePositionMs = 0L,
            source = sourceA1,
            revision = 1,
            autoPlay = true,
        )
        waitUntil(description = "A1 starts playing") {
            host.ownsSource("A1") && host.engineOrNull()?.state?.value?.isPlaying == true
        }
        assertEquals(listOf("A1"), queue.activePlaylist.value?.orderedItems()?.map { it.bvid })

        // 2. Enqueue X1 then X2 -> FILO means [A1, X2, X1]
        queue.enqueueNext(item("X1"))
        queue.enqueueNext(item("X2"))
        drainMainLooper(4)
        assertEquals(listOf("A1", "X2", "X1"), queue.activePlaylist.value?.orderedItems()?.map { it.bvid })

        // 3. Let A1 finish and auto-transition to X2 (first play-next)
        waitUntil(description = "transition A1 -> X2 and X2 confirmed") {
            host.snapshot.value.bvid == "X2" &&
                queue.activePlaylist.value?.currentItem()?.bvid == "X2" &&
                host.engineOrNull()?.state?.value?.isPlaying == true
        }
        // Let X2 play to confirm playback & transition to X1
        waitUntil(description = "transition X2 -> X1 without crash") {
            host.snapshot.value.bvid == "X1" &&
                queue.activePlaylist.value?.currentItem()?.bvid == "X1"
        }
        assertEquals(listOf("A1", "X1"), queue.activePlaylist.value?.orderedItems()?.map { it.bvid })

        // 5. X1 plays to end
        waitUntil(description = "X1 finishes playing") {
            host.isAtEnd("X1")
        }
        assertNull(host.engineOrNull()?.state?.value?.failure)
        assertEquals(listOf("X1"), endedBvids)
    }

    @Test
    fun `two play next items with slow second resolution transitions without crash when seeking to end`() {
        createHost(resolveDelayMs = { bvid -> if (bvid == "X1") 250L else 50L })

        val (detailA1, sourceA1) = makeMedia("A1")
        host.updateMetadata(bvid = "A1", title = detailA1.title, creatorName = detailA1.creatorName)
        host.ensureSourceLoaded("A1", detailA1.cid, 0L, sourceA1, 1, autoPlay = true)
        waitUntil(description = "A1 playing") {
            host.engineOrNull()?.state?.value?.isPlaying == true
        }

        queue.enqueueNext(item("X1"))
        queue.enqueueNext(item("X2"))
        drainMainLooper(4)

        val engine = host.engineOrNull() as Media3PlaybackEngine
        val durA1 = engine.state.value.durationMs.coerceAtLeast(1_200L)
        engine.seekTo(durA1)

        waitUntil(description = "X2 playing after seek-to-end on A1") {
            host.snapshot.value.bvid == "X2" && engine.state.value.isPlaying
        }
        // Let playback progress confirm X2
        drainMainLooper(8)

        val durX2 = engine.state.value.durationMs.coerceAtLeast(1_200L)
        engine.seekTo(durX2)

        waitUntil(description = "X1 playing after seek-to-end on X2") {
            host.snapshot.value.bvid == "X1" && engine.state.value.isPlaying
        }
        assertNull(engine.state.value.failure)
        assertEquals(listOf("A1", "X1"), queue.activePlaylist.value?.orderedItems()?.map { it.bvid })
    }

    @Test
    fun `two play next items with MediaSession attached and slow second resolution do not crash`() {
        createHost(resolveDelayMs = { bvid -> if (bvid == "X1") 400L else 50L }, simulateRouteSyncOnTransition = false)
        val (detailA1, sourceA1) = makeMedia("A1")
        host.updateMetadata(bvid = "A1", title = detailA1.title, creatorName = detailA1.creatorName)
        host.ensureSourceLoaded("A1", detailA1.cid, 0L, sourceA1, 1, autoPlay = true)
        val session = androidx.media3.session.MediaSession.Builder(context, host.mediaSessionPlayer())
            .setId("test-session")
            .build()
        try {
            waitUntil(description = "A1 playing") {
                host.engineOrNull()?.state?.value?.isPlaying == true
            }
            queue.enqueueNext(item("X1"))
            queue.enqueueNext(item("X2"))
            drainMainLooper(4)

            waitUntil(description = "X2 playing") {
                host.snapshot.value.bvid == "X2" && host.engineOrNull()?.state?.value?.isPlaying == true
            }
            waitUntil(description = "X1 playing after X2 finishes") {
                host.snapshot.value.bvid == "X1" && host.engineOrNull()?.state?.value?.isPlaying == true
            }
            assertNull(host.engineOrNull()?.state?.value?.failure)
            assertEquals(listOf("A1", "X1"), queue.activePlaylist.value?.orderedItems()?.map { it.bvid })
        } finally {
            session.release()
        }
    }

    @Test
    fun `seek to exact duration on standalone video reaches ended and seeking back resumes cleanly`() {
        val endedBvids = mutableListOf<String>()
        createHost(onEnded = { endedBvids += it })

        val (detailA1, sourceA1) = makeMedia("A1")
        host.updateMetadata(bvid = "A1", title = detailA1.title, creatorName = detailA1.creatorName)
        host.ensureSourceLoaded("A1", detailA1.cid, 0L, sourceA1, 1, autoPlay = true)
        waitUntil(description = "A1 playing") {
            host.engineOrNull()?.state?.value?.isPlaying == true
        }
        val engine = host.engineOrNull() as Media3PlaybackEngine
        val dur = engine.state.value.durationMs.coerceAtLeast(1_200L)
        engine.seekTo(dur)
        waitUntil(timeoutMs = 5_000L, description = "A1 reaches ended after seekTo(dur)") {
            host.isAtEnd("A1")
        }
        assertEquals(listOf("A1"), endedBvids)

        // Seeking back after reaching end resumes cleanly without stalling
        engine.seekTo(200L)
        waitUntil(timeoutMs = 5_000L, description = "A1 resumes after seeking back from end") {
            !host.isAtEnd("A1") && engine.state.value.isPlaying
        }
        assertNull(engine.state.value.failure)
    }

    @Test
    fun `near-end seek with prefetched next item switches cleanly and reuses single-flight cache`() {
        val resolveCounts = ConcurrentHashMap<String, AtomicInteger>()
        createHost(
            prefetchMedia = { bvid ->
                resolveCounts.computeIfAbsent(bvid) { AtomicInteger(0) }.incrementAndGet()
                delay(40L)
                makeMedia(bvid)
            },
        )
        val (detailA1, sourceA1) = makeMedia("A1")
        host.updateMetadata(bvid = "A1", title = detailA1.title, creatorName = detailA1.creatorName)
        host.ensureSourceLoaded("A1", detailA1.cid, 0L, sourceA1, 1, autoPlay = true)
        waitUntil(description = "A1 playing") {
            host.engineOrNull()?.state?.value?.isPlaying == true
        }

        queue.enqueueNext(item("X1"))
        queue.enqueueNext(item("X2"))
        drainMainLooper(4)

        val engine = host.engineOrNull() as Media3PlaybackEngine
        val durA1 = engine.state.value.durationMs.coerceAtLeast(1_200L)
        engine.seekTo(durA1)
        waitUntil(description = "X2 playing immediately after end-seek on A1") {
            host.snapshot.value.bvid == "X2" && engine.state.value.isPlaying
        }
        assertEquals(1, resolveCounts["X2"]?.get() ?: 0)
    }

    @Test
    fun `rapid seek inside tail rebuffer margin with slow unresolved next item does not stall`() {
        createHost(resolveDelayMs = { bvid -> if (bvid == "X2") 600L else 0L })

        val (detailA1, sourceA1) = makeMedia("A1")
        host.updateMetadata(bvid = "A1", title = detailA1.title, creatorName = detailA1.creatorName)
        host.ensureSourceLoaded("A1", detailA1.cid, 0L, sourceA1, 1, autoPlay = true)
        waitUntil(description = "A1 playing") {
            host.engineOrNull()?.state?.value?.isPlaying == true
        }

        queue.enqueueNext(item("X2"))
        drainMainLooper(2)

        val engine = host.engineOrNull() as Media3PlaybackEngine
        val durA1 = engine.state.value.durationMs.coerceAtLeast(1_200L)
        // 拖动到结尾前 650ms（未触发 500ms 跳过阈值，且小于 1000ms 重缓冲门槛），尾段须直接续播并自然切至 X2，不得卡死缓冲
        engine.seekTo((durA1 - 650L).coerceAtLeast(0L))
        waitUntil(timeoutMs = 8_000L, description = "A1 finishes tail and transitions cleanly to X2") {
            host.snapshot.value.bvid == "X2" && engine.state.value.isPlaying
        }
        assertNull(engine.state.value.failure)
    }

    @Test
    fun `prequeued FILO items wait until playback starts and entering a prequeued item keeps remaining in FILO order`() {
        createHost(simulateRouteSyncOnTransition = false)
        queue.enqueueNext(item("X1"))
        queue.enqueueNext(item("X2"))
        queue.enqueueNext(item("X3"))
        assertNull(queue.basePlaylist)
        assertEquals(listOf("X3", "X2", "X1"), queue.activePlaylist.value?.orderedItems()?.map { it.bvid })

        // Enter X2 directly -> X2 plays immediately, followed by X3 then X1 (FILO)
        val (detailX2, sourceX2) = makeMedia("X2")
        host.updateMetadata(bvid = "X2", title = detailX2.title, creatorName = detailX2.creatorName)
        host.ensureSourceLoaded("X2", detailX2.cid, 0L, sourceX2, 1, autoPlay = true)
        val session = androidx.media3.session.MediaSession.Builder(context, host.mediaSessionPlayer())
            .setId("test-session-prequeued")
            .build()
        try {
            waitUntil(description = "X2 starts playing with remaining [X3, X1]") {
                host.snapshot.value.bvid == "X2" &&
                    host.engineOrNull()?.state?.value?.isPlaying == true &&
                    queue.activePlaylist.value?.orderedItems()?.map { it.bvid } == listOf("X2", "X3", "X1")
            }
            waitUntil(description = "X3 plays next") {
                host.snapshot.value.bvid == "X3" && host.engineOrNull()?.state?.value?.isPlaying == true
            }
            waitUntil(description = "X1 plays last after X3 consumed") {
                host.snapshot.value.bvid == "X1" && host.engineOrNull()?.state?.value?.isPlaying == true
            }
            assertEquals(listOf("X2", "X1"), queue.activePlaylist.value?.orderedItems()?.map { it.bvid })
            assertNull(host.engineOrNull()?.state?.value?.failure)
        } finally {
            session.release()
        }
    }
}

private class InMemoryProgressDao : PlaybackProgressDao {
    private val map = ConcurrentHashMap<Pair<String, Long>, PlaybackProgressEntity>()
    private val flow = MutableStateFlow<Map<Pair<String, Long>, PlaybackProgressEntity>>(emptyMap())

    override suspend fun upsert(progress: PlaybackProgressEntity) {
        map[progress.bvid to progress.cid] = progress
        flow.value = map.toMap()
    }

    override suspend fun get(bvid: String): PlaybackProgressEntity? =
        map.values.filter { it.bvid == bvid }.maxByOrNull { it.updatedAtEpochMillis }

    override suspend fun get(bvid: String, cid: Long): PlaybackProgressEntity? =
        map[bvid to cid]

    override fun observe(bvid: String): Flow<PlaybackProgressEntity?> =
        flow.map { entries -> entries.values.filter { it.bvid == bvid }.maxByOrNull { it.updatedAtEpochMillis } }

    override suspend fun delete(bvid: String) {
        map.keys.removeIf { it.first == bvid }
        flow.value = map.toMap()
    }

    override suspend fun pruneOlderThan(cutoffEpochMillis: Long) = Unit
    override suspend fun trimToLimit(maxCount: Int) = Unit
    override suspend fun clearAll() {
        map.clear()
        flow.value = emptyMap()
    }
}

private class LocalWavServer(durationMs: Int) {
    private val wavBytes: ByteArray = generateSilentWav(durationMs = durationMs)
    private val running = AtomicBoolean(false)
    private lateinit var serverSocket: ServerSocket
    private var acceptThread: Thread? = null
    val requestCount = AtomicInteger(0)

    fun start() {
        serverSocket = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        running.set(true)
        acceptThread = Thread {
            while (running.get()) {
                val client = runCatching { serverSocket.accept() }.getOrNull() ?: break
                Thread { handle(client) }.apply { isDaemon = true; start() }
            }
        }.apply { isDaemon = true; start() }
    }

    fun stop() {
        running.set(false)
        runCatching { serverSocket.close() }
        acceptThread?.interrupt()
    }

    fun urlFor(name: String): String = "http://127.0.0.1:${serverSocket.localPort}/$name.wav"

    private fun handle(socket: Socket) {
        socket.use { s ->
            requestCount.incrementAndGet()
            val reader = s.getInputStream().bufferedReader()
            val requestLine = reader.readLine() ?: return
            var rangeHeader: String? = null
            while (true) {
                val line = reader.readLine() ?: break
                if (line.isEmpty()) break
                if (line.startsWith("Range:", ignoreCase = true)) {
                    rangeHeader = line.substringAfter(':').trim()
                }
            }
            val total = wavBytes.size
            var start = 0
            var end = total - 1
            var partial = false
            if (rangeHeader != null && rangeHeader.startsWith("bytes=")) {
                val parts = rangeHeader.removePrefix("bytes=").split("-")
                start = parts.getOrNull(0)?.toIntOrNull()?.coerceIn(0, total - 1) ?: 0
                end = parts.getOrNull(1)?.toIntOrNull()?.coerceIn(start, total - 1) ?: (total - 1)
                partial = true
            }
            val len = end - start + 1
            val out = s.getOutputStream()
            val headers = buildString {
                if (partial) {
                    append("HTTP/1.1 206 Partial Content\r\n")
                    append("Content-Range: bytes $start-$end/$total\r\n")
                } else {
                    append("HTTP/1.1 200 OK\r\n")
                }
                append("Accept-Ranges: bytes\r\n")
                append("Content-Type: audio/wav\r\n")
                append("Content-Length: $len\r\n")
                append("Connection: close\r\n\r\n")
            }
            out.write(headers.toByteArray())
            if (!requestLine.startsWith("HEAD ")) {
                out.write(wavBytes, start, len)
            }
            out.flush()
        }
    }

    private fun generateSilentWav(sampleRate: Int = 8_000, durationMs: Int = 1_200): ByteArray {
        val numSamples = (sampleRate * durationMs) / 1000
        val dataSize = numSamples * 2
        val buf = ByteBuffer.allocate(44 + dataSize).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("RIFF".toByteArray())
        buf.putInt(36 + dataSize)
        buf.put("WAVE".toByteArray())
        buf.put("fmt ".toByteArray())
        buf.putInt(16)
        buf.putShort(1) // PCM
        buf.putShort(1) // mono
        buf.putInt(sampleRate)
        buf.putInt(sampleRate * 2)
        buf.putShort(2)
        buf.putShort(16)
        buf.put("data".toByteArray())
        buf.putInt(dataSize)
        return buf.array()
    }
}
