package com.smdaf.app.feature.video.player.engine.media3

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.smdaf.app.domain.RifeModel
import com.smdaf.app.vfi.RifeProgressUpdate
import com.smdaf.app.vfi.RifeStage
import com.smdaf.app.vfi.RifeStalled
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RifeTasksTest {
    @get:Rule val temp = TemporaryFolder()

    private val app: Application
        get() = ApplicationProvider.getApplicationContext()

    private fun prepareSource(root: File, sourceKey: String, title: String = "测试视频", quality: String = "720P") {
        val folder = root.sourceFolder(sourceKey)
        folder.saveInfo(sourceKey, title, quality)
        folder.resolve("source.mp4").writeText("source-bytes")
    }

    private fun newTasks(
        root: File,
        scope: CoroutineScope,
        supported: List<RifeModel> = listOf(RifeModel.V4_6, RifeModel.V4_25_LITE, RifeModel.V4_25_LITE_QNN),
        requestForeground: () -> Boolean = { true },
        autoResumeOnRestore: Boolean = false,
        delayFn: suspend (Long) -> Unit = {},
        prepare: suspend (RifePrepareRequest, Flow<Boolean>, (RifeProgressUpdate) -> Unit) -> Boolean,
    ): RifeTasks = RifeTasks(
        app = app,
        directory = root,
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
        val keyA = "$sourceA:${RifeModel.V4_6.version}"
        val keyB = "$sourceB:${RifeModel.V4_25_LITE.version}"
        prepareSource(root, sourceA, "视频 A")
        prepareSource(root, sourceB, "视频 B")

        val attemptsA = AtomicInteger(0)
        val bCompleted = CompletableDeferred<Unit>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val tasks = newTasks(root = root, scope = scope) { req, _, onProgress ->
                if (req.model == RifeModel.V4_6) {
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
            val entryA = RifeEntry(keyA, "视频 A", "720P", RifeModel.V4_6, File(root, "a"), 60_000L, queueOrder = 1L)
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
        val keyA = "$sourceA:${RifeModel.V4_6.version}"
        val keyB = "$sourceB:${RifeModel.V4_25_LITE.version}"
        prepareSource(root, sourceA, "视频 A")
        prepareSource(root, sourceB, "视频 B")

        val events = CopyOnWriteArrayList<String>()
        val aStarted = CompletableDeferred<Unit>()
        val aCalls = AtomicInteger(0)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val tasks = newTasks(root = root, scope = scope) { req, pausedFlow, _ ->
                if (req.model == RifeModel.V4_6) {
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
            val entryA = RifeEntry(keyA, "视频 A", "720P", RifeModel.V4_6, File(root, "a"), 60_000L, queueOrder = 1L)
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

        val k1 = "$s1:${RifeModel.V4_6.version}"
        val k2 = "$s2:${RifeModel.V4_6.version}"
        val k3 = "$s3:${RifeModel.V4_25_LITE.version}"
        File(root, "f1").apply {
            saveInfo(k1, "暂停任务", "720P", RifeModel.V4_6, 60_000L, order = 1L, intent = RifeTaskIntent.PAUSED)
            resolve("prepared.mp4.0").writeText("seg")
            resolve("prepared.mp4.0.cut").writeText("200 4000\n")
        }
        File(root, "f2").saveInfo(k2, "普通队列任务", "720P", RifeModel.V4_6, 60_000L, order = 2L, intent = RifeTaskIntent.RUNNING)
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
}
