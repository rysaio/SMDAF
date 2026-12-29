package com.smdaf.app.feature.video.player.engine.media3

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.smdaf.app.data.bilibili.PlaybackSource
import com.smdaf.app.data.bilibili.PlaybackTrack
import com.smdaf.app.domain.RifeModel
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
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
class RifeSessionTest {
    @get:Rule val temp = TemporaryFolder()

    private val app: Application
        get() = ApplicationProvider.getApplicationContext()

    private val track1080 = PlaybackTrack(
        listOf("https://example.org/1080.m4s"), "1080P", "avc1.640028",
        2_000_000, 1920, 1080, 24f, null,
    )
    private val track720 = PlaybackTrack(
        listOf("https://example.org/720.m4s"), "720P", "avc1.64001f",
        900_000, 1280, 720, 24f, null,
    )
    private val track60fps = PlaybackTrack(
        listOf("https://example.org/1080p60.m4s"), "1080P60", "avc1.64002a",
        3_000_000, 1920, 1080, 60f, null,
    )

    private fun writeSource(root: File, sourceKey: String, quality: String) {
        val folder = root.sourceFolder(sourceKey)
        folder.saveInfo(sourceKey, "测试视频", quality)
        folder.resolve("source.mp4").writeText("src-$quality")
    }

    private fun writeReadyEntry(root: File, folderName: String, key: String, quality: String, model: RifeModel) {
        val folder = File(root, folderName)
        folder.saveInfo(key, "测试视频", quality, model, 60_000L)
        folder.resolve("prepared.mp4").writeText("prepared-$folderName")
    }

    @Test
    fun keepsAllReadyVersionsSelectableAcrossDefaultModelQualityAndNoGenerationTrack() = runBlocking {
        val root = temp.newFolder("rife-session-multi")
        val src1080 = "video:7:1920x1080"
        val src720 = "video:7:1280x720"
        val key46 = "$src1080:4.6"
        val key425 = "$src1080:${RifeModel.V4_25_LITE.version}"
        val keyQnn = "$src720:${RifeModel.V4_25_LITE_QNN.version}"
        val otherPartKey = "video:70:1920x1080:${RifeModel.V4_25_LITE.version}"

        writeSource(root, src1080, "1080P")
        writeSource(root, src720, "720P")
        writeReadyEntry(root, "v46", key46, "1080P", RifeModel.fromStorage("V4_6")!!)
        writeReadyEntry(root, "v425", key425, "1080P", RifeModel.V4_25_LITE)
        writeReadyEntry(root, "vqnn", keyQnn, "720P", RifeModel.V4_25_LITE_QNN)
        writeReadyEntry(root, "otherPart", otherPartKey, "1080P", RifeModel.V4_25_LITE)

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val tasks = RifeTasks(
            app = app,
            directory = root,
            scope = scope,
            ioDispatcher = Dispatchers.Unconfined,
            supportedModelsOverride = RifeModel.generationModels,
            requestForegroundFn = { true },
            autoResumeOnRestore = false,
        )
        tasks.restored.join()
        val session = RifeSession(tasks, {}, scope)
        try {
            tasks.configure(enabled = true, selected = RifeModel.V4_25_LITE)
            val dashBoth = PlaybackSource.Dash(listOf(track1080, track720), emptyList(), 60_000L, partId = 7L)
            session.bind(dashBoth, "video", "1080P")

            val state1 = session.session.first { it != null }!!
            assertEquals(setOf(key46, key425, keyQnn), state1.versions.map { it.key }.toSet())
            assertFalse("跨分P video:70 不应串入 video:7", state1.versions.any { it.key == otherPartKey })
            assertFalse(state1.generateOptions.any { it.key == key46 })
            assertEquals(key425, state1.defaultGenerate?.key)

            // 切换默认模型到 QNN 且仅提供 1080P 轨（无合格 QNN 生成轨）：全部已有版本仍可选播
            tasks.configure(enabled = true, selected = RifeModel.V4_25_LITE_QNN)
            session.bind(PlaybackSource.Dash(listOf(track1080), emptyList(), 60_000L, partId = 7L), "video", "1080P")
            val state2 = session.session.value!!
            assertEquals(setOf(key46, key425, keyQnn), state2.versions.map { it.key }.toSet())
            assertNull(state2.defaultGenerate)

            // 仅有 60fps 轨（无任何合格生成轨）：隐藏生成入口但保留已有成片
            session.bind(PlaybackSource.Dash(listOf(track60fps), emptyList(), 60_000L, partId = 7L), "video", "1080P60")
            val state3 = session.session.value!!
            assertFalse(state3.canGenerate)
            assertEquals(setOf(key46, key425, keyQnn), state3.versions.map { it.key }.toSet())
        } finally {
            session.release()
            scope.cancel()
        }
    }

    @Test
    fun missingOriginalDisablesOnlyItsComparisonAndSwitchesProtectActiveFiles() = runBlocking {
        val root = temp.newFolder("rife-session-compare")
        val src1080 = "video:7:1920x1080"
        val src720 = "video:7:1280x720"
        val keyVulkan = "$src1080:${RifeModel.V4_25_LITE.version}"
        val keyQnn = "$src720:${RifeModel.V4_25_LITE_QNN.version}"

        // 仅保留 720P 原片，1080P 原片已被清理
        writeSource(root, src720, "720P")
        writeReadyEntry(root, "vulkan", keyVulkan, "1080P", RifeModel.V4_25_LITE)
        writeReadyEntry(root, "vqnn", keyQnn, "720P", RifeModel.V4_25_LITE_QNN)

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val tasks = RifeTasks(
            app = app,
            directory = root,
            scope = scope,
            ioDispatcher = Dispatchers.Unconfined,
            supportedModelsOverride = RifeModel.generationModels,
            requestForegroundFn = { true },
            autoResumeOnRestore = false,
        )
        tasks.restored.join()
        val session = RifeSession(tasks, {}, scope)
        try {
            tasks.configure(enabled = true, selected = RifeModel.V4_25_LITE)
            session.bind(PlaybackSource.Dash(listOf(track1080, track720), emptyList(), 60_000L, partId = 7L), "video", "1080P")
            val state = session.session.value!!

            val itemVulkan = state.versions.first { it.key == keyVulkan }
            val itemQnn = state.versions.first { it.key == keyQnn }
            assertFalse("1080P 原片已清理，应仅禁用 Vulkan 对比", itemVulkan.canCompare)
            assertTrue("720P 原片存在，QNN 对比应保持可用", itemQnn.canCompare)

            // 1080P 原片已清理，仍允许选播 Vulkan 成片，并锁定文件保护
            var reloads = 0
            session.selectVersion(keyVulkan) { reloads++ }
            assertEquals(1, reloads)
            assertEquals(keyVulkan, session.session.value!!.playingKey)
            assertTrue(tasks.entries.value[keyVulkan]!!.inUse)
            assertNull(session.beginComparison(keyVulkan))

            // 播放 Vulkan 期间打开 QNN 对比，关闭对比后仅释放 QNN 的 inUse，不影响正在播放的 Vulkan
            val compared = session.beginComparison(keyQnn)
            assertNotNull(compared)
            assertTrue(tasks.entries.value[keyQnn]!!.inUse)
            assertTrue(tasks.entries.value[keyVulkan]!!.inUse)
            session.endComparison()
            assertFalse(tasks.entries.value[keyQnn]!!.inUse)
            assertTrue(tasks.entries.value[keyVulkan]!!.inUse)

            // 从 Vulkan 切到 QNN，再切回原片
            session.selectVersion(keyQnn) { reloads++ }
            assertEquals(2, reloads)
            assertFalse(tasks.entries.value[keyVulkan]!!.inUse)
            assertTrue(tasks.entries.value[keyQnn]!!.inUse)
            session.selectVersion(null) { reloads++ }
            assertEquals(3, reloads)
            assertNull(session.session.value!!.playingKey)
            assertFalse(tasks.entries.value[keyQnn]!!.inUse)
        } finally {
            session.release()
            scope.cancel()
        }
    }

    @Test
    fun changingDefaultModelDoesNotRedirectQueuedTaskWhilePlayingReadyVersion() = runBlocking {
        val root = temp.newFolder("rife-session-queued")
        val src720 = "video:7:1280x720"
        val keyQnn = "$src720:${RifeModel.V4_25_LITE_QNN.version}"
        val key425 = "$src720:${RifeModel.V4_25_LITE.version}"
        writeSource(root, src720, "720P")
        writeReadyEntry(root, "vqnn", keyQnn, "720P", RifeModel.V4_25_LITE_QNN)

        val releaseJob = CompletableDeferred<Unit>()
        val started = CompletableDeferred<RifeModel>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val tasks = RifeTasks(
            app = app,
            directory = root,
            scope = scope,
            ioDispatcher = Dispatchers.Default,
            supportedModelsOverride = RifeModel.generationModels,
            requestForegroundFn = { true },
            autoResumeOnRestore = false,
            usableSpaceFn = { Long.MAX_VALUE / 2 },
            prepareFn = { req, _, _ ->
                started.complete(req.model)
                releaseJob.await()
                req.output.writeText("done-425")
                true
            },
        )
        tasks.restored.join()
        val session = RifeSession(tasks, {}, scope)
        try {
            val dash = PlaybackSource.Dash(listOf(track720), emptyList(), 60_000L, partId = 7L)
            tasks.configure(enabled = true, selected = RifeModel.V4_25_LITE)
            session.bind(dash, "video", "720P")

            session.generate(RifeModel.V4_25_LITE, "720P", Media3SourceFactory(dash), "测试视频")
            val runningModel = withTimeout(5_000) { started.await() }
            assertEquals(RifeModel.V4_25_LITE, runningModel)

            // 排队/运行期间修改默认模型为 QNN，不重定向已排队任务，且可同时播放已有 QNN 版本
            tasks.configure(enabled = true, selected = RifeModel.V4_25_LITE_QNN)
            assertEquals(RifeModel.V4_25_LITE, tasks.entries.value[key425]!!.model)

            session.selectVersion(keyQnn) {}
            assertEquals(keyQnn, session.session.first { it?.playingKey == keyQnn }!!.playingKey)

            releaseJob.complete(Unit)
            withTimeout(5_000) {
                tasks.entries.first { it[key425]?.ready == true }
            }
            assertEquals(RifeModel.V4_25_LITE, tasks.entries.value[key425]!!.model)
        } finally {
            releaseJob.complete(Unit)
            session.release()
            scope.cancel()
        }
    }
}
