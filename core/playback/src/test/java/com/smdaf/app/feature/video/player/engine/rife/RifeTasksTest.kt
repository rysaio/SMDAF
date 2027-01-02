package com.smdaf.app.feature.video.player.engine.rife

import android.app.Application
import android.media.MediaFormat
import androidx.test.core.app.ApplicationProvider
import com.smdaf.app.data.bilibili.PlaybackSource
import com.smdaf.app.data.bilibili.PlaybackTrack
import com.smdaf.app.domain.RifeModel
import com.smdaf.app.feature.video.player.engine.EngineMediaMetadata
import com.smdaf.app.feature.video.player.engine.VideoCacheState
import com.smdaf.app.feature.video.player.engine.media3.TrackDataSource
import com.smdaf.app.vfi.RifeProgressUpdate
import com.smdaf.app.vfi.RifeStage
import com.smdaf.app.vfi.RifeStalled
import com.smdaf.app.vfi.mapRifeFinishError
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowMediaExtractor
import org.robolectric.shadows.util.DataSource

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RifeTasksTest {
    @get:Rule val temp = TemporaryFolder()

    private val app: Application
        get() = ApplicationProvider.getApplicationContext()

    private fun prepareSource(root: File, sourceKey: String, title: String = "测试视频", quality: String = "720P") {
        val file = root.rifeOriginalFolder(sourceKey).rifeOriginalFile()
        file.parentFile!!.mkdirs()
        file.writeText("source-bytes")
    }

    private fun prepareLegacySource(root: File, sourceKey: String, title: String = "测试视频", quality: String = "720P") {
        val folder = root.sourceFolder(sourceKey)
        folder.saveInfo(sourceKey, title, quality)
        folder.resolve("source.mp4").writeText("source-bytes")
    }

    private fun newTasks(
        root: File,
        scope: CoroutineScope,
        supported: List<RifeModel> = RifeModel.generationModels,
        requestForeground: () -> Boolean = { true },
        autoResumeOnRestore: Boolean = false,
        delayFn: suspend (Long) -> Unit = {},
        prepare: suspend (RifePrepareRequest, Flow<Boolean>, (RifeProgressUpdate) -> Unit) -> Boolean,
    ): RifeTasks = RifeTasks(
        app = app,
        directory = root,
        downloadStore = VideoDownloadStore(app, temp.newFolder()),
        scope = scope,
        ioDispatcher = Dispatchers.Default,
        supportedModelsOverride = supported,
        prepareFn = prepare,
        requestForegroundFn = requestForeground,
        delayFn = delayFn,
        usableSpaceFn = { Long.MAX_VALUE / 2 },
        autoResumeOnRestore = autoResumeOnRestore,
    )

    @Test
    fun upgradeMovesOriginalAndPausedWorkSeparatelyAndRestoresThemOnce() = runBlocking {
        val old = temp.newFolder("legacy")
        val root = temp.newFolder("RIFE")
        val downloads = temp.newFolder("Downloads")
        val key = "BVdemo:42:1280x720"
        val version = "$key:${RifeModel.V4_25_LITE.version}"
        prepareLegacySource(old, key)
        old.resolve("paused").apply {
            saveInfo(version, "测试视频", "720P", RifeModel.V4_25_LITE, 60_000L, intent = RifeTaskIntent.PAUSED)
            resolve("prepared.mp4.0").writeText("first segment")
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            repeat(2) {
                val tasks = RifeTasks(
                    app, root, scope, supportedModelsOverride = RifeModel.generationModels,
                    downloadStore = VideoDownloadStore(app, downloads), legacyRoot = old,
                )
                tasks.restored.join()
                assertTrue("旧版补帧无声原片不应进入 Downloads 公开目录", downloads.listFiles().orEmpty().isEmpty())
                assertTrue("旧版补帧无声原片不应混入 RifeStorage.sources", tasks.sources.value.isEmpty())
                val entry = tasks.entries.value.getValue(version)
                assertTrue(entry.paused)
                assertTrue(entry.original.startsWith(root.resolve("originals")))
                assertEquals("source-bytes", entry.original.readText())
                assertEquals("first segment", entry.folder.resolve("prepared.mp4.0").readText())
            }
            assertFalse(old.exists())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun rifeOriginalsStayIsolatedFromUserDownloadsAndCleanUpWhenLastTaskRemoved() = runBlocking {
        val root = temp.newFolder()
        val downloads = temp.newFolder("Downloads-isolated")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val track = PlaybackTrack(listOf("local"), "720P", "avc1", 900_000, 1280, 720, 25f, null)
        val key = track.cacheKey("BVdemo:37")
        val versionVulkan = "$key:${RifeModel.V4_25_LITE.version}"
        val versionQnn = "$key:${RifeModel.V4_25_LITE_QNN.version}"
        val release = CompletableDeferred<Unit>()
        val requests = AtomicInteger()
        val input = object : TrackInput {
            override val metadata = EngineMediaMetadata(
                title = "测试视频", creatorName = "UP主", pageNumber = 4, pageTitle = "幕后花絮",
            )
            override fun openTrack(url: String) = "picture".byteInputStream().also { requests.incrementAndGet() }
        }
        try {
            val tasks = RifeTasks(
                app = app,
                directory = root,
                downloadStore = VideoDownloadStore(app, downloads),
                scope = scope,
                ioDispatcher = Dispatchers.Default,
                supportedModelsOverride = RifeModel.generationModels,
                prepareFn = { request, _, _ ->
                    assertEquals("picture", request.input.readText())
                    if (request.model == RifeModel.V4_25_LITE) release.await()
                    request.output.writeText("complete-${request.model.version}")
                    val format = MediaFormat.createVideoFormat("video/avc", 1280, 720)
                    format.setInteger(MediaFormat.KEY_FRAME_RATE, 50)
                    ShadowMediaExtractor.addTrack(DataSource.toDataSource(request.output.absolutePath), format, byteArrayOf(1))
                    true
                },
                requestForegroundFn = { true },
                delayFn = {},
                usableSpaceFn = { Long.MAX_VALUE / 2 },
                autoResumeOnRestore = false,
            )
            withTimeout(5_000) {
                // 1. 启动 RIFE 补帧：原片落在 RIFE/originals/，不进入 Downloads，也不进入 RifeStorage.sources
                tasks.start(versionVulkan, "测试视频", track, 90_000L, RifeModel.V4_25_LITE, input)
                tasks.entries.first { it[versionVulkan]?.computing == true }
                assertTrue("补帧原片绝不应进入 RifeStorage.sources", tasks.sources.value.isEmpty())
                assertTrue("补帧原片绝不应发布到 Downloads 目录", downloads.listFiles().orEmpty().isEmpty())
                val privateOriginal = tasks.entries.value.getValue(versionVulkan).original
                assertTrue(privateOriginal.isFile)
                assertTrue(privateOriginal.startsWith(root.resolve("originals")))

                // 2. 启动同原片第二个模型任务（复用私有原片，仍不污染 sources）
                tasks.start(versionQnn, "测试视频", track, 90_000L, RifeModel.V4_25_LITE_QNN, input)
                release.complete(Unit)
                tasks.entries.first { it[versionVulkan]?.ready == true && it[versionQnn]?.ready == true }
                assertTrue(tasks.sources.value.isEmpty())
                assertEquals("同源两补帧任务应共享一次私有原片下载", 1, requests.get())

                // 3. 用户主动下载：进入 Downloads 与 RifeStorage.sources，保存 pageNumber=4，且下载列表关联已有 RIFE 帧率标签
                tasks.cache(key, "测试视频", track, 90_000L, input)
                val downloaded = tasks.downloads().first { it.isNotEmpty() }.single()
                assertEquals(37L, downloaded.partId)
                assertEquals(4, downloaded.pageNumber)
                assertEquals("幕后花絮", downloaded.pageTitle)
                assertEquals("01:30", downloaded.video.durationText)
                assertEquals("720P50", downloaded.frameLabel)
                val userFile = tasks.cachedFile(key)!!
                assertTrue(userFile.startsWith(downloads))
                assertEquals(userFile.length(), downloaded.bytes)
                val restored = restoreVideoSource(root.sourceFolder(key))!!
                assertEquals(4, restored.pageNumber)
                assertEquals("幕后花絮", restored.pageTitle)

                // 4. 删除用户下载不影响 RIFE 任务与私有原片
                tasks.removeSource(key)
                tasks.sources.first { key !in it }
                assertTrue(privateOriginal.isFile)
                assertTrue(tasks.entries.value[versionVulkan]?.ready == true)

                // 5. 删除一个 RIFE 任务时私有原片仍被另一任务引用；删除最后一个 RIFE 任务时清理私有原片
                tasks.remove(versionVulkan)
                tasks.entries.first { versionVulkan !in it }
                assertTrue("仍有其他 RIFE 任务引用时应保留私有原片", privateOriginal.isFile)

                tasks.remove(versionQnn)
                tasks.entries.first { versionQnn !in it }
                withTimeout(2_000) {
                    while (privateOriginal.exists()) kotlinx.coroutines.delay(10)
                }
                assertFalse("删除最后一个 RIFE 任务后应清理私有原片", privateOriginal.exists())
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun restoreSkipsUnwritableStorageWithoutCrashing() = runBlocking {
        val blocked = temp.newFile("unwritable-root")
        var uncaught: Throwable? = null
        val scope = CoroutineScope(
            SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, error -> uncaught = error },
        )
        try {
            val tasks = newTasks(blocked, scope) { _, _, _ -> error("unexpected generation") }
            tasks.restored.join()
            assertNull(uncaught)
            assertTrue(tasks.entries.value.isEmpty())
            assertTrue(tasks.sources.value.isEmpty())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun cachedOriginalStaysProtectedUntilLastReaderCloses() = runBlocking {
        val root = temp.newFolder()
        val downloads = temp.newFolder("downloads-lock")
        val source = "video:1:1280x720"
        val file = downloads.resolve("video.mp4").apply { writeText("muxed-bytes") }
        root.sourceFolder(source).saveSource(
            VideoCacheState(source, "测试视频", "720P", bytes = file.length(), ready = true, file = file, hasAudio = true),
        )
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val tasks = RifeTasks(
                app = app,
                directory = root,
                downloadStore = VideoDownloadStore(app, downloads),
                scope = scope,
                ioDispatcher = Dispatchers.Unconfined,
                supportedModelsOverride = RifeModel.generationModels,
                prepareFn = { _, _, _ -> error("unexpected generation") },
                requestForegroundFn = { true },
                autoResumeOnRestore = false,
            )
            tasks.restored.join()
            assertNotNull(tasks.acquireSource(source))
            assertNotNull(tasks.acquireSource(source))
            tasks.releaseSource(source)
            tasks.removeSource(source)
            assertNotNull(tasks.cachedFile(source))
            tasks.releaseSource(source)
            assertFalse(tasks.sources.value.getValue(source).inUse)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun resetsConsecutiveStallCountAfterCommittedSegmentProgress() = runBlocking {
        val root = temp.newFolder("rife-reset")
        val sourceKey = "BV1test:1:1280x720"
        val taskKey = "$sourceKey:${RifeModel.V4_25_LITE.version}"
        prepareSource(root, sourceKey)

        val attempts = AtomicInteger(0)
        val backoffs = CopyOnWriteArrayList<Long>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val tasks = newTasks(
                root = root,
                scope = scope,
                delayFn = { backoffs.add(it) },
            ) { req, _, onProgress ->
                val n = attempts.incrementAndGet()
                val folder = req.output.parentFile!!
                onProgress(RifeProgressUpdate(n * 10, n * 100, 0, RifeStage.INFERENCING))
                when (n) {
                    1, 2 -> throw RifeStalled("补帧超时", RifeStage.INFERENCING)
                    3 -> {
                        // 第 3 次尝试提交新段后停滞：应重置连续失败次数
                        folder.resolve("prepared.mp4.0").writeText("seg0")
                        folder.resolve("prepared.mp4.0.cut").writeText("600 10000\n")
                        throw RifeStalled("补帧超时", RifeStage.INFERENCING)
                    }
                    4, 5 -> throw RifeStalled("编码超时", RifeStage.ENCODING)
                    else -> {
                        folder.resolve("prepared.mp4.1").writeText("seg1")
                        req.output.writeText("final-mp4")
                        true
                    }
                }
            }
            tasks.restored.join()
            val entry = RifeEntry(taskKey, "测试视频", "720P", RifeModel.V4_25_LITE, File(root, "task-a"), 60_000L)
            tasks.runTaskForTest(entry)

            val result = tasks.entries.value[taskKey]!!
            assertTrue("提交新段后重置重试额度，应最终完成而非卡死或报错", result.ready)
            assertNull(result.error)
            assertEquals(6, attempts.get())
            assertEquals(listOf(2_000L, 5_000L, 2_000L, 5_000L, 10_000L), backoffs)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun exhaustsRetriesWithoutCommittedProgressAndLetsOtherTaskRun() = runBlocking {
        val root = temp.newFolder("rife-exhaust")
        val sourceA = "BV1a:1:1280x720"
        val sourceB = "BV1b:1:1280x720"
        val keyA = "$sourceA:${RifeModel.V4_25_LITE_QNN.version}"
        val keyB = "$sourceB:${RifeModel.V4_25_LITE.version}"
        prepareSource(root, sourceA, "视频 A")
        prepareSource(root, sourceB, "视频 B")

        val attemptsA = AtomicInteger(0)
        val bCompleted = CompletableDeferred<Unit>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val tasks = newTasks(root = root, scope = scope) { req, _, onProgress ->
                if (req.model == RifeModel.V4_25_LITE_QNN) {
                    val n = attemptsA.incrementAndGet()
                    // 仅发心跳，不提交新段 -> 不应重置失败计数
                    onProgress(RifeProgressUpdate(n * 5, n * 50, 0, RifeStage.INFERENCING))
                    throw RifeStalled("补帧超时", RifeStage.INFERENCING)
                } else {
                    req.output.writeText("b-done")
                    bCompleted.complete(Unit)
                    true
                }
            }
            tasks.restored.join()
            val entryA = RifeEntry(keyA, "视频 A", "720P", RifeModel.V4_25_LITE_QNN, File(root, "a"), 60_000L, queueOrder = 1L)
            val entryB = RifeEntry(keyB, "视频 B", "720P", RifeModel.V4_25_LITE, File(root, "b"), 60_000L, queueOrder = 2L)

            val jobA = scope.launch { tasks.runTaskForTest(entryA) }
            val jobB = scope.launch { tasks.runTaskForTest(entryB) }
            withTimeout(5_000) {
                jobA.join()
                jobB.join()
            }

            assertEquals(RIFE_MAX_STALL_RETRIES + 1, attemptsA.get())
            val stateA = tasks.entries.value[keyA]!!
            assertFalse(stateA.ready)
            assertEquals("补帧超时", stateA.error)
            assertEquals(RifeStage.INFERENCING.label, stateA.failedStage)
            assertTrue("失败后应保留断点并可续算", stateA.canRetry)

            val stateB = tasks.entries.value[keyB]!!
            assertTrue("A 退避/失败后应让出计算槽让 B 完成", stateB.ready)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun pauseFinalizesShortSegmentAndResumeRequestsForeground() = runBlocking {
        val root = temp.newFolder("rife-pause")
        val sourceKey = "BV1p:1:1280x720"
        val taskKey = "$sourceKey:${RifeModel.V4_25_LITE.version}"
        prepareSource(root, sourceKey)

        val foregroundStarts = AtomicInteger(0)
        val enteredFirst = CompletableDeferred<Unit>()
        val allowYieldFinish = CompletableDeferred<Unit>()
        val runCount = AtomicInteger(0)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val tasks = newTasks(
                root = root,
                scope = scope,
                requestForeground = {
                    foregroundStarts.incrementAndGet()
                    true
                },
            ) { req, pausedFlow, onProgress ->
                val count = runCount.incrementAndGet()
                val folder = req.output.parentFile!!
                if (count == 1) {
                    onProgress(RifeProgressUpdate(20, 400, 0, RifeStage.INFERENCING))
                    enteredFirst.complete(Unit)
                    pausedFlow.first { it }
                    allowYieldFinish.await()
                    folder.resolve("prepared.mp4.0").writeText("short-seg")
                    folder.resolve("prepared.mp4.0.cut").writeText("400 8000\n")
                    false
                } else {
                    req.output.writeText("done")
                    true
                }
            }
            tasks.restored.join()
            val entry = RifeEntry(taskKey, "视频 P", "720P", RifeModel.V4_25_LITE, File(root, "p"), 60_000L)
            val job = scope.launch { tasks.runTaskForTest(entry) }

            withTimeout(5_000) { enteredFirst.await() }
            assertEquals(1, foregroundStarts.get())

            // 用户暂停：在短段提交完成前 computing 保持 true，状态为「保存进度中」
            tasks.pause(taskKey, true)
            val finalizing = tasks.entries.value[taskKey]!!
            assertTrue(finalizing.paused)
            assertTrue(finalizing.computing)
            assertEquals("保存进度中", finalizing.status)

            allowYieldFinish.complete(Unit)
            withTimeout(5_000) {
                tasks.entries.first { it[taskKey]?.let { e -> e.paused && !e.computing } == true }
            }
            assertEquals("已暂停", tasks.entries.value[taskKey]!!.status)

            // 用户继续：应先重新申请前台服务再继续计算
            tasks.pause(taskKey, false)
            assertEquals(2, foregroundStarts.get())
            withTimeout(5_000) { job.join() }
            assertTrue(tasks.entries.value[taskKey]!!.ready)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun pinPreemptsRunningTaskAtShortSegmentAndResumesItLater() = runBlocking {
        val root = temp.newFolder("rife-pin")
        val sourceA = "BV1a:1:1280x720"
        val sourceB = "BV1b:1:1280x720"
        val keyA = "$sourceA:${RifeModel.V4_25_LITE_QNN.version}"
        val keyB = "$sourceB:${RifeModel.V4_25_LITE.version}"
        prepareSource(root, sourceA, "视频 A")
        prepareSource(root, sourceB, "视频 B")

        val events = CopyOnWriteArrayList<String>()
        val aStarted = CompletableDeferred<Unit>()
        val aCalls = AtomicInteger(0)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val tasks = newTasks(root = root, scope = scope) { req, pausedFlow, _ ->
                if (req.model == RifeModel.V4_25_LITE_QNN) {
                    val call = aCalls.incrementAndGet()
                    events.add("A-start-$call")
                    if (call == 1) {
                        aStarted.complete(Unit)
                        pausedFlow.first { it }
                        req.output.parentFile!!.resolve("prepared.mp4.0").writeText("a-short")
                        req.output.parentFile!!.resolve("prepared.mp4.0.cut").writeText("300 6000\n")
                        events.add("A-yield")
                        false
                    } else {
                        req.output.writeText("a-done")
                        events.add("A-done")
                        true
                    }
                } else {
                    events.add("B-start")
                    req.output.writeText("b-done")
                    events.add("B-done")
                    true
                }
            }
            tasks.restored.join()
            val entryA = RifeEntry(keyA, "视频 A", "720P", RifeModel.V4_25_LITE_QNN, File(root, "a"), 60_000L, queueOrder = 1L)
            val entryB = RifeEntry(keyB, "视频 B", "720P", RifeModel.V4_25_LITE, File(root, "b"), 60_000L, queueOrder = 2L)

            val jobA = scope.launch { tasks.runTaskForTest(entryA) }
            withTimeout(5_000) { aStarted.await() }
            val jobB = scope.launch { tasks.runTaskForTest(entryB) }
            withTimeout(5_000) {
                tasks.entries.first { it[keyB]?.queued == true }
            }
            tasks.pin(keyB)
            withTimeout(5_000) {
                jobA.join()
                jobB.join()
            }

            assertEquals(listOf("A-start-1", "A-yield", "B-start", "B-done", "A-start-2", "A-done"), events)
            assertTrue(tasks.entries.value[keyA]!!.ready)
            assertTrue(tasks.entries.value[keyB]!!.ready)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun foregroundTimeoutSetsDistinctResumableReasonAndPreservesCheckpoint() = runBlocking {
        val root = temp.newFolder("rife-fgs-timeout")
        val sourceKey = "BV1t:1:1280x720"
        val taskKey = "$sourceKey:${RifeModel.V4_25_LITE.version}"
        prepareSource(root, sourceKey)

        val started = CompletableDeferred<Unit>()
        val attempts = AtomicInteger(0)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val tasks = newTasks(root = root, scope = scope) { req, _, _ ->
                if (attempts.incrementAndGet() == 1) {
                    req.output.parentFile!!.resolve("prepared.mp4.0").writeText("seg0")
                    req.output.parentFile!!.resolve("prepared.mp4.0.cut").writeText("500 10000\n")
                    started.complete(Unit)
                    CompletableDeferred<Boolean>().await()
                } else {
                    req.output.writeText("finished")
                    true
                }
            }
            tasks.restored.join()
            val entry = RifeEntry(taskKey, "视频 T", "720P", RifeModel.V4_25_LITE, File(root, "t"), 60_000L)
            val job = scope.launch { tasks.runTaskForTest(entry) }
            withTimeout(5_000) { started.await() }

            tasks.onForegroundTimeout()
            withTimeout(5_000) { job.join() }

            val afterTimeout = tasks.entries.value[taskKey]!!
            assertFalse(afterTimeout.ready)
            assertEquals(RIFE_FGS_TIMEOUT_ERROR, afterTimeout.error)
            assertTrue(afterTimeout.canRetry)
            assertTrue(afterTimeout.folder.resolve("prepared.mp4.0").isFile)

            tasks.retry(taskKey)
            withTimeout(5_000) {
                tasks.entries.first { it[taskKey]?.ready == true }
            }
            assertTrue(tasks.entries.value[taskKey]!!.ready)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun restoresPausedIntentAndAutoResumesRunningTasksInPriorityOrder() = runBlocking {
        val root = temp.newFolder("rife-restore")
        val s1 = "BV1r1:1:1280x720"
        val s2 = "BV1r2:1:1280x720"
        val s3 = "BV1r3:1:1280x720"
        prepareSource(root, s1, "暂停任务")
        prepareSource(root, s2, "普通队列任务")
        prepareSource(root, s3, "置顶任务")

        val k1 = "$s1:${RifeModel.V4_25_LITE_QNN.version}"
        val k2 = "$s2:${RifeModel.V4_25_LITE_QNN.version}"
        val k3 = "$s3:${RifeModel.V4_25_LITE.version}"
        File(root, "f1").apply {
            saveInfo(k1, "暂停任务", "720P", RifeModel.V4_25_LITE_QNN, 60_000L, order = 1L, intent = RifeTaskIntent.PAUSED)
            resolve("prepared.mp4.0").writeText("seg")
            resolve("prepared.mp4.0.cut").writeText("200 4000\n")
        }
        File(root, "f2").saveInfo(k2, "普通队列任务", "720P", RifeModel.V4_25_LITE_QNN, 60_000L, order = 2L, intent = RifeTaskIntent.RUNNING)
        File(root, "f3").saveInfo(
            k3, "置顶任务", "720P", RifeModel.V4_25_LITE, 60_000L,
            order = 3L, pinned = true, pinOrder = 1L, intent = RifeTaskIntent.RUNNING,
        )

        val runOrder = CopyOnWriteArrayList<String>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val tasks = newTasks(
                root = root,
                scope = scope,
                autoResumeOnRestore = true,
            ) { req, _, _ ->
                runOrder.add(req.output.parentFile!!.name)
                req.output.writeText("done")
                true
            }
            tasks.restored.join()
            withTimeout(5_000) {
                tasks.entries.first { it[k2]?.ready == true && it[k3]?.ready == true }
            }
            assertEquals(listOf("f3", "f2"), runOrder)

            val pausedState = tasks.entries.value[k1]!!
            assertTrue("进程重启后应保留用户暂停意图", pausedState.paused)
            assertNull(pausedState.error)

            // 用户手动继续已还原的暂停任务
            tasks.pause(k1, false)
            withTimeout(5_000) {
                tasks.entries.first { it[k1]?.ready == true }
            }
            assertTrue(tasks.entries.value[k1]!!.ready)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun resumeThenImmediatePauseCommitsLatestPausedStateWhenRunningWriteIsDelayed() = runBlocking {
        val root = temp.newFolder("rife-delayed-meta")
        val sourceKey = "BV1dm:1:1280x720"
        val taskKey = "$sourceKey:${RifeModel.V4_25_LITE.version}"
        prepareSource(root, sourceKey)

        val holdAll = AtomicBoolean(false)
        val inflight = AtomicInteger(0)
        val queued = java.util.concurrent.ConcurrentLinkedQueue<Pair<CoroutineContext, Runnable>>()
        fun forward(dispatch: Pair<CoroutineContext, Runnable>) {
            inflight.incrementAndGet()
            Dispatchers.Default.dispatch(dispatch.first, Runnable {
                try {
                    dispatch.second.run()
                } finally {
                    inflight.decrementAndGet()
                }
            })
        }
        val controllingIo = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                val dispatch = context to block
                if (holdAll.get()) queued.add(dispatch) else forward(dispatch)
            }
        }
        suspend fun awaitIdle() {
            withTimeout(5_000) {
                while (inflight.get() != 0) kotlinx.coroutines.delay(5)
            }
        }

        val entered = CompletableDeferred<Unit>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val tasks = RifeTasks(
                app = app,
                directory = root,
                downloadStore = VideoDownloadStore(app, temp.newFolder()),
                scope = scope,
                ioDispatcher = controllingIo,
                supportedModelsOverride = listOf(RifeModel.V4_25_LITE),
                prepareFn = { req, pausedFlow, _ ->
                    entered.complete(Unit)
                    pausedFlow.first { it }
                    req.output.parentFile!!.resolve("prepared.mp4.0").writeText("short-seg")
                    req.output.parentFile!!.resolve("prepared.mp4.0.cut").writeText("200 4000\n")
                    false
                },
                requestForegroundFn = { true },
                delayFn = {},
                usableSpaceFn = { Long.MAX_VALUE / 2 },
                autoResumeOnRestore = false,
            )
            tasks.restored.join()
            val folder = File(root, "dm")
            val entry = RifeEntry(taskKey, "视频 DM", "720P", RifeModel.V4_25_LITE, folder, 60_000L)
            scope.launch { tasks.runTaskForTest(entry) }

            withTimeout(5_000) { entered.await() }
            tasks.pause(taskKey, true)
            withTimeout(5_000) {
                tasks.entries.first { it[taskKey]?.let { e -> e.paused && !e.computing } == true }
            }
            awaitIdle()
            assertEquals(RifeTaskIntent.PAUSED, restoreRifeEntry(folder)?.restoredIntent)

            // 多轮快切：偶数额先压住全部 IO 派发，再倒序释放让旧写入最后落地；
            // 奇数额先放行恢复让补帧重新进入一瞬，再立即暂停并乱序释放其余派发
            repeat(6) { round ->
                holdAll.set(true)
                tasks.pause(taskKey, false)
                if (round % 2 == 0) {
                    tasks.pause(taskKey, true)
                    val batch = queued.toList()
                    queued.clear()
                    holdAll.set(false)
                    batch.reversed().forEach(::forward)
                } else {
                    queued.poll()?.let(::forward)
                    awaitIdle()
                    tasks.pause(taskKey, true)
                    val batch = queued.toList()
                    queued.clear()
                    holdAll.set(false)
                    batch.shuffled(java.util.Random(round.toLong())).forEach(::forward)
                }
                awaitIdle()
                val restored = restoreRifeEntry(folder)
                assertNotNull("round $round 恢复不应为空", restored)
                assertEquals("round $round 最新意图应为暂停", RifeTaskIntent.PAUSED, restored!!.restoredIntent)
                assertTrue("round $round 分段不应丢失", folder.resolve("prepared.mp4.0").isFile)
            }

            // 重启开启 autoResumeOnRestore 时不应自动恢复计算
            val resumedCount = AtomicInteger(0)
            val restartScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val restarted = newTasks(
                    root = root,
                    scope = restartScope,
                    autoResumeOnRestore = true,
                ) { _, _, _ ->
                    resumedCount.incrementAndGet()
                    true
                }
                restarted.restored.join()
                kotlinx.coroutines.delay(100)
                assertTrue(restarted.entries.value[taskKey]!!.paused)
                assertEquals(0, resumedCount.get())
            } finally {
                restartScope.cancel()
            }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun resumeRejectedByForegroundServiceAllowsRetryAfterReturningForeground() = runBlocking {
        val root = temp.newFolder("rife-fgs-blocked-retry")
        val sourceKey = "BV1fg:1:1280x720"
        val taskKey = "$sourceKey:${RifeModel.V4_25_LITE.version}"
        prepareSource(root, sourceKey)

        val allowForeground = AtomicBoolean(true)
        val foregroundCalls = AtomicInteger(0)
        val entered = CompletableDeferred<Unit>()
        val runs = AtomicInteger(0)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val tasks = newTasks(
                root = root,
                scope = scope,
                requestForeground = {
                    foregroundCalls.incrementAndGet()
                    allowForeground.get()
                },
            ) { req, pausedFlow, _ ->
                if (runs.incrementAndGet() == 1) {
                    entered.complete(Unit)
                    pausedFlow.first { it }
                    req.output.parentFile!!.resolve("prepared.mp4.0").writeText("seg0")
                    req.output.parentFile!!.resolve("prepared.mp4.0.cut").writeText("200 4000\n")
                    false
                } else {
                    req.output.writeText("done")
                    true
                }
            }
            tasks.restored.join()
            val entry = RifeEntry(taskKey, "视频 FG", "720P", RifeModel.V4_25_LITE, File(root, "fg"), 60_000L)
            scope.launch { tasks.runTaskForTest(entry) }

            withTimeout(5_000) { entered.await() }
            tasks.pause(taskKey, true)
            withTimeout(5_000) {
                tasks.entries.first { it[taskKey]?.let { e -> e.paused && !e.computing } == true }
            }

            allowForeground.set(false)
            tasks.pause(taskKey, false)
            val blocked = tasks.entries.value[taskKey]!!
            assertEquals(RIFE_FGS_BLOCKED_ERROR, blocked.error)
            assertTrue(blocked.canRetry)

            val beforeRetryCalls = foregroundCalls.get()
            allowForeground.set(true)
            tasks.retry(taskKey)
            withTimeout(5_000) {
                tasks.entries.first { it[taskKey]?.ready == true }
            }
            assertTrue("回前台点续算应重新申请前台服务并完成", foregroundCalls.get() > beforeRetryCalls)
            assertTrue(tasks.entries.value[taskKey]!!.ready)
        } finally {
            scope.cancel()
        }
    }

    private fun startStubHttpServer(
        onRequest: (path: String) -> ByteArray,
    ): Pair<Int, () -> Unit> {
        val server = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        val pool = Executors.newCachedThreadPool()
        pool.execute {
            while (!server.isClosed) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                pool.execute {
                    socket.use { s ->
                        val reader = s.getInputStream().bufferedReader()
                        val requestLine = reader.readLine().orEmpty()
                        while (true) {
                            val header = reader.readLine()
                            if (header.isNullOrEmpty()) break
                        }
                        val path = requestLine.split(' ').getOrNull(1).orEmpty()
                        val payload = onRequest(path)
                        val out = s.getOutputStream()
                        val head = "HTTP/1.1 200 OK\r\nContent-Length: ${payload.size}\r\nConnection: close\r\n\r\n"
                        out.write(head.toByteArray())
                        out.write(payload)
                        out.flush()
                    }
                }
            }
        }
        return server.localPort to {
            runCatching { server.close() }
            pool.shutdownNow()
        }
    }

    @Test
    fun removingUserDownloadDoesNotBreakPausedRifeTaskWhileMissingPrivateOriginalMarksError() = runBlocking {
        val root = temp.newFolder("rife-del-src-paused")
        val downloads = temp.newFolder("downloads-del-src")
        val sourceKey = "BV1ds:1:1280x720"
        val taskKey = "$sourceKey:${RifeModel.V4_25_LITE.version}"
        prepareSource(root, sourceKey, "测试视频", "720P")
        val userMp4 = downloads.resolve("user.mp4").apply { writeText("user-muxed") }
        root.sourceFolder(sourceKey).saveSource(
            VideoCacheState(sourceKey, "测试视频", "720P", bytes = userMp4.length(), ready = true, file = userMp4, hasAudio = true),
        )

        val taskFolder = File(root, "paused-task").apply {
            saveInfo(taskKey, "测试视频", "720P", RifeModel.V4_25_LITE, 60_000L, order = 1L, intent = RifeTaskIntent.PAUSED)
            resolve("prepared.mp4.0").writeText("seg0")
            resolve("prepared.mp4.0.cut").writeText("300 6000\n")
        }

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val tasks = RifeTasks(
                app = app,
                directory = root,
                downloadStore = VideoDownloadStore(app, downloads),
                scope = scope,
                ioDispatcher = Dispatchers.Default,
                supportedModelsOverride = RifeModel.generationModels,
                prepareFn = { req, _, _ ->
                    req.output.writeText("completed")
                    true
                },
                requestForegroundFn = { true },
                delayFn = {},
                usableSpaceFn = { Long.MAX_VALUE / 2 },
                autoResumeOnRestore = false,
            )
            tasks.restored.join()
            assertTrue(tasks.entries.value[taskKey]!!.paused)
            assertNull(tasks.entries.value[taskKey]!!.error)

            // 删除用户下载不影响独立暂停中的 RIFE 任务
            tasks.removeSource(sourceKey)
            withTimeout(5_000) { tasks.sources.first { sourceKey !in it } }
            assertTrue(tasks.entries.value[taskKey]!!.paused)
            assertNull(tasks.entries.value[taskKey]!!.error)

            // 当私有原片缺失时，点击继续会识别原片已移除并保留已有分段
            assertTrue(root.rifeOriginalFolder(sourceKey).rifeOriginalFile().delete())
            tasks.pause(taskKey, false)
            val missingState = withTimeout(5_000) {
                tasks.entries.first { it[taskKey]?.error == "原片已移除" }[taskKey]!!
            }
            assertFalse(missingState.paused)
            assertFalse(missingState.canRetry)
            assertTrue(taskFolder.resolve("prepared.mp4.0").isFile)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun foregroundTimeoutOnlyAffectsInterruptedWorkAndPreservesPausedTask() = runBlocking {
        val root = temp.newFolder("rife-timeout-preserves-paused")
        val sourceA = "BV1pa:1:1280x720"
        val sourceB = "BV1pb:1:1280x720"
        val keyA = "$sourceA:${RifeModel.V4_25_LITE_QNN.version}"
        val keyB = "$sourceB:${RifeModel.V4_25_LITE.version}"
        prepareSource(root, sourceA, "视频 A")
        prepareSource(root, sourceB, "视频 B")

        val aEntered = CompletableDeferred<Unit>()
        val bEntered = CompletableDeferred<Unit>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val tasks = newTasks(root = root, scope = scope) { req, pausedFlow, _ ->
                if (req.model == RifeModel.V4_25_LITE_QNN) {
                    aEntered.complete(Unit)
                    pausedFlow.first { it }
                    req.output.parentFile!!.resolve("prepared.mp4.0").writeText("a-seg")
                    req.output.parentFile!!.resolve("prepared.mp4.0.cut").writeText("200 4000\n")
                    false
                } else {
                    bEntered.complete(Unit)
                    CompletableDeferred<Boolean>().await()
                }
            }
            tasks.restored.join()
            val folderA = File(root, "a")
            val entryA = RifeEntry(keyA, "视频 A", "720P", RifeModel.V4_25_LITE_QNN, folderA, 60_000L, queueOrder = 1L)
            val entryB = RifeEntry(keyB, "视频 B", "720P", RifeModel.V4_25_LITE, File(root, "b"), 60_000L, queueOrder = 2L)

            scope.launch { tasks.runTaskForTest(entryA) }
            withTimeout(5_000) { aEntered.await() }
            tasks.pause(keyA, true)
            withTimeout(5_000) {
                tasks.entries.first { it[keyA]?.let { e -> e.paused && !e.computing } == true }
            }

            val jobB = scope.launch { tasks.runTaskForTest(entryB) }
            withTimeout(5_000) { bEntered.await() }

            tasks.onForegroundTimeout()
            withTimeout(5_000) { jobB.join() }

            val stateB = tasks.entries.value[keyB]!!
            assertFalse(stateB.paused)
            assertTrue(stateB.canRetry)
            assertEquals(RIFE_FGS_TIMEOUT_ERROR, stateB.error)

            val stateA = tasks.entries.value[keyA]!!
            assertTrue("系统超时不应覆盖手动暂停任务 A", stateA.paused)
            assertFalse(stateA.canRetry)
            assertNull(stateA.error)

            val diskA = restoreRifeEntry(folderA)!!
            assertTrue("重读磁盘后 A 仍应为暂停态", diskA.paused)
            assertNull(diskA.error)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun persistsThirdQueuedTaskBeforeDownloadSlotAcquiredAcrossRestart() = runBlocking {
        val root = temp.newFolder("rife-queue-download-slot")
        val releaseDownloads = CountDownLatch(1)
        val startedDownloads = AtomicInteger(0)
        val twoStarted = CountDownLatch(2)

        val (port, stopServer) = startStubHttpServer { path ->
            if (path.startsWith("/slow")) {
                startedDownloads.incrementAndGet()
                twoStarted.countDown()
                releaseDownloads.await(10, TimeUnit.SECONDS)
                ByteArray(1024) { 3 }
            } else {
                ByteArray(1024) { 5 }
            }
        }

        fun makeTrack(path: String) = PlaybackTrack(
            urls = listOf("http://127.0.0.1:$port$path"),
            qualityLabel = "720P",
            codec = "avc1.64001f",
            bandwidth = 900_000,
            width = 1280,
            height = 720,
            frameRate = 24f,
            index = null,
        )

        val k1 = "BV1q1:1:1280x720:${RifeModel.V4_25_LITE.version}"
        val k2 = "BV1q2:1:1280x720:${RifeModel.V4_25_LITE.version}"
        val k3 = "BV1q3:1:1280x720:${RifeModel.V4_25_LITE.version}"

        val scope1 = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val tasks1 = newTasks(root = root, scope = scope1) { req, _, _ ->
                req.output.writeText("done")
                true
            }
            tasks1.restored.join()

            val t1 = makeTrack("/slow?id=1")
            val t2 = makeTrack("/slow?id=2")
            val t3 = makeTrack("/slow?id=3")
            tasks1.start(k1, "视频 1", t1, 60_000L, RifeModel.V4_25_LITE, TrackDataSource(PlaybackSource.Dash(listOf(t1), emptyList(), 60_000L, partId = 1L)))
            tasks1.start(k2, "视频 2", t2, 60_000L, RifeModel.V4_25_LITE, TrackDataSource(PlaybackSource.Dash(listOf(t2), emptyList(), 60_000L, partId = 1L)))
            tasks1.start(k3, "视频 3", t3, 60_000L, RifeModel.V4_25_LITE, TrackDataSource(PlaybackSource.Dash(listOf(t3), emptyList(), 60_000L, partId = 1L)))

            withTimeout(5_000) {
                tasks1.entries.first { k1 in it && k2 in it && k3 in it }
            }
            assertTrue(twoStarted.await(5, TimeUnit.SECONDS))
            // 仅前两条进入下载，第三条正在等待 downloadSlots
            assertEquals(2, startedDownloads.get())

            // 在第三条仍阻塞于 downloadSlots 时快照目录，模拟进程异常结束
            val snapshotDir = temp.newFolder("rife-queue-snapshot")
            root.copyRecursively(snapshotDir, overwrite = true)

            val scope2 = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val tasks2 = newTasks(root = snapshotDir, scope = scope2) { req, _, _ ->
                    req.output.writeText("done-after-restart")
                    true
                }
                tasks2.restored.join()

                val restoredEntries = tasks2.entries.value
                assertTrue("重启后应找到第三条排队任务", k3 in restoredEntries)
                assertEquals(listOf(k1, k2, k3), restoredEntries.values.sortedWith(RIFE_QUEUE_COMPARATOR).map { it.key })

                val fast3 = makeTrack("/fast?id=3")
                tasks2.start(k3, "视频 3", fast3, 60_000L, RifeModel.V4_25_LITE, TrackDataSource(PlaybackSource.Dash(listOf(fast3), emptyList(), 60_000L, partId = 1L)))
                withTimeout(5_000) {
                    tasks2.entries.first { it[k3]?.ready == true }
                }
                assertTrue(tasks2.entries.value[k3]!!.ready)
            } finally {
                scope2.cancel()
            }
        } finally {
            releaseDownloads.countDown()
            scope1.cancel()
            stopServer()
        }
    }

    @Test
    fun backgroundStallRetryDoesNotRestartAlreadyActiveForegroundService() = runBlocking {
        val root = temp.newFolder("rife-bg-retry-active-fgs")
        val sourceKey = "BV1bg:1:1280x720"
        val taskKey = "$sourceKey:${RifeModel.V4_25_LITE.version}"
        prepareSource(root, sourceKey)

        val fgsStartCalls = AtomicInteger(0)
        val wrappedApp = object : android.content.ContextWrapper(app) {
            override fun startForegroundService(service: android.content.Intent?): android.content.ComponentName? {
                fgsStartCalls.incrementAndGet()
                throw IllegalStateException("ForegroundServiceStartNotAllowedException")
            }
        }

        val previousActive = RifeService.isActive
        val attempts = AtomicInteger(0)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            RifeService.isActive = true
            val tasks = RifeTasks(
                app = wrappedApp,
                directory = root,
                downloadStore = VideoDownloadStore(app, temp.newFolder()),
                scope = scope,
                ioDispatcher = Dispatchers.Default,
                supportedModelsOverride = listOf(RifeModel.V4_25_LITE),
                prepareFn = { req, _, _ ->
                    if (attempts.incrementAndGet() == 1) {
                        req.output.parentFile!!.resolve("prepared.mp4.0").writeText("seg0")
                        req.output.parentFile!!.resolve("prepared.mp4.0.cut").writeText("600 10000\n")
                        throw RifeStalled("渲染中断", RifeStage.INFERENCING)
                    } else {
                        req.output.writeText("done-in-bg")
                        true
                    }
                },
                requestForegroundFn = null,
                delayFn = {},
                usableSpaceFn = { Long.MAX_VALUE / 2 },
                autoResumeOnRestore = false,
            )
            tasks.restored.join()
            val entry = RifeEntry(taskKey, "视频 BG", "720P", RifeModel.V4_25_LITE, File(root, "bg"), 60_000L)
            tasks.runTaskForTest(entry)

            val result = tasks.entries.value[taskKey]!!
            assertTrue("前台服务已在运行时，后台停滞重试不应因重复拉起 FGS 而失败: error=${result.error}", result.ready)
            assertNull(result.error)
            assertEquals(2, attempts.get())
            assertEquals("服务已活跃时不应重复调用 startForegroundService", 0, fgsStartCalls.get())
        } finally {
            scope.cancel()
            RifeService.isActive = previousActive
        }
    }

    @Test
    fun switchesToSoftwareEncoderAfterEncodingInterruption() = runBlocking {
        val root = temp.newFolder("rife-sw-fallback")
        val sourceKey = "BV1sw:1:1280x720"
        val taskKey = "$sourceKey:${RifeModel.V4_25_LITE.version}"
        prepareSource(root, sourceKey)

        val encoderModes = CopyOnWriteArrayList<Boolean>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val tasks = newTasks(root = root, scope = scope) { req, _, _ ->
                encoderModes.add(req.preferSoftwareEncoder)
                if (!req.preferSoftwareEncoder) {
                    req.output.parentFile!!.resolve("prepared.mp4.0").writeText("seg0")
                    req.output.parentFile!!.resolve("prepared.mp4.0.cut").writeText("600 10000\n")
                    throw RifeStalled("编码中断", RifeStage.ENCODING)
                } else {
                    req.output.writeText("done-sw")
                    true
                }
            }
            tasks.restored.join()
            val entry = RifeEntry(taskKey, "视频 SW", "720P", RifeModel.V4_25_LITE, File(root, "sw"), 60_000L)
            tasks.runTaskForTest(entry)

            val result = tasks.entries.value[taskKey]!!
            assertTrue("编码中断后自动切软编续算应成功完成", result.ready)
            assertNull(result.error)
            assertEquals(listOf(false, true), encoderModes)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun mapsNativeFinishCodesToRecoverableOrFatalErrors() {
        val encoderErr = mapRifeFinishError(-1002, qnn = false) as RifeStalled
        assertEquals("编码中断", encoderErr.message)
        assertEquals(RifeStage.ENCODING, encoderErr.stage)

        val vulkanErr = mapRifeFinishError(-1001, qnn = false) as RifeStalled
        assertEquals("渲染中断", vulkanErr.message)
        assertEquals(RifeStage.INFERENCING, vulkanErr.stage)

        val qnnErr = mapRifeFinishError(-1001, qnn = true) as RifeStalled
        assertEquals("QNN 推理中断", qnnErr.message)
        assertEquals(RifeStage.INFERENCING, qnnErr.stage)

        val initErr = mapRifeFinishError(-1003, qnn = false) as RifeStalled
        assertEquals("模型初始化失败", initErr.message)
        assertEquals(RifeStage.MODEL_INIT, initErr.stage)

        val muxerErr = mapRifeFinishError(-1004, qnn = false)
        assertFalse(muxerErr is RifeStalled)
        assertEquals("封装失败", muxerErr?.message)
    }

    @Test
    fun preservesSpecificEncoderAndInferenceInterruptReasonsWhenRetriesExhausted() = runBlocking {
        val root = temp.newFolder("rife-specific-errors")
        val sourceKey = "BV1se:1:1280x720"
        val encKey = "$sourceKey:${RifeModel.V4_25_LITE_QNN.version}"
        val infKey = "$sourceKey:${RifeModel.V4_25_LITE.version}"
        prepareSource(root, sourceKey)

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val tasks = newTasks(root = root, scope = scope) { req, _, _ ->
                if (req.model == RifeModel.V4_25_LITE_QNN) {
                    throw RifeStalled("编码中断", RifeStage.ENCODING)
                } else {
                    throw RifeStalled("渲染中断", RifeStage.INFERENCING)
                }
            }
            tasks.restored.join()
            tasks.runTaskForTest(RifeEntry(encKey, "编码测试", "720P", RifeModel.V4_25_LITE_QNN, File(root, "enc"), 60_000L))
            tasks.runTaskForTest(RifeEntry(infKey, "推理测试", "720P", RifeModel.V4_25_LITE, File(root, "inf"), 60_000L))

            val encState = tasks.entries.value[encKey]!!
            assertEquals("编码中断", encState.error)
            assertEquals(RifeStage.ENCODING.label, encState.failedStage)
            assertTrue(encState.canRetry)

            val infState = tasks.entries.value[infKey]!!
            assertEquals("渲染中断", infState.error)
            assertEquals(RifeStage.INFERENCING.label, infState.failedStage)
            assertTrue(infState.canRetry)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun loadDownloadWaitsForRestoreBeforeResolvingLocalPlayback() = verifyRestoredPage("", "P4")

    @Test
    fun loadDownloadRestoresPageTitleAfterRestart() = verifyRestoredPage("幕后花絮", "幕后花絮")

    private fun verifyRestoredPage(pageTitle: String, expectedPart: String) = runBlocking {
        val root = temp.newFolder("rife-cold-download")
        val downloads = temp.newFolder("downloads-cold")
        val key = "BV1cold:42:1280x720"
        val file = downloads.resolve("cold.mp4").apply { writeText("mp4-bytes") }
        root.sourceFolder(key).saveSource(
            VideoCacheState(
                key = key,
                title = "离线标题",
                quality = "720P",
                bytes = file.length(),
                ready = true,
                file = file,
                hasAudio = true,
                creatorName = "UP主",
                durationMs = 95_000L,
                pageNumber = 4,
                pageTitle = pageTitle,
            ),
        )
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val tasks = RifeTasks(
                app = app,
                directory = root,
                downloadStore = VideoDownloadStore(app, downloads),
                scope = scope,
                ioDispatcher = Dispatchers.IO,
                supportedModelsOverride = emptyList(),
                autoResumeOnRestore = false,
            )
            // 不预先 join restored，直接调用 loadDownload 验证冷启动恢复路径与 pageNumber 保留
            val loaded = tasks.loadDownload(key)
            assertNotNull(loaded)
            assertEquals("BV1cold", loaded!!.detail.bvid)
            assertEquals(42L, loaded.detail.cid)
            assertEquals("离线标题 · P4", loaded.detail.title)
            assertEquals(1, loaded.detail.pages.size)
            assertEquals(4, loaded.detail.pages.single().page)
            assertEquals(expectedPart, loaded.detail.pages.single().part)
            assertEquals(95L, loaded.detail.durationSeconds)
            assertEquals(42L, loaded.source.partId)
            assertTrue(loaded.source.video.single().urls.single().startsWith("file:"))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun pauseAndResumeDuringRifePrivateOriginalDownloadDoesNotFailAsMissingOriginal() = runBlocking {
        val root = temp.newFolder("rife-pause-during-dl")
        val sourceKey = "BV1dlpause:1:1280x720"
        val taskKey = "$sourceKey:${RifeModel.V4_25_LITE.version}"
        val downloadStarted = CompletableDeferred<Unit>()
        val allowDownloadFinish = CompletableDeferred<Unit>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val tasks = newTasks(root = root, scope = scope) { req, _, _ ->
                req.output.writeText("done")
                true
            }
            tasks.restored.join()
            val entry = RifeEntry(taskKey, "下载中暂停测试", "720P", RifeModel.V4_25_LITE, File(root, "dl-pause"), 60_000L)
            val runJob = scope.launch {
                tasks.runTaskForTest(entry) {
                    downloadStarted.complete(Unit)
                    allowDownloadFinish.await()
                    entry.original.parentFile!!.mkdirs()
                    entry.original.writeText("downloaded-private-original")
                }
            }

            withTimeout(5_000) { downloadStarted.await() }
            withTimeout(5_000) { tasks.entries.first { it[taskKey]?.downloading == true } }

            // 原片尚未落地（original.length() == 0）时点击暂停再点继续，绝不可误报「原片已移除」
            tasks.pause(taskKey, true)
            withTimeout(5_000) { tasks.entries.first { it[taskKey]?.paused == true } }
            tasks.pause(taskKey, false)
            val resumed = tasks.entries.value[taskKey]!!
            assertFalse(resumed.paused)
            assertNull("原片下载阶段恢复不应误报错误", resumed.error)

            allowDownloadFinish.complete(Unit)
            withTimeout(5_000) { runJob.join() }
            val finished = tasks.entries.value[taskKey]!!
            assertTrue("原片下载完成后应继续完成补帧", finished.ready)
            assertNull(finished.error)
        } finally {
            scope.cancel()
        }
    }
}
