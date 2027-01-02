package com.smdaf.app.feature.video.player.engine.rife

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.smdaf.app.data.bilibili.PlaybackSource
import com.smdaf.app.data.bilibili.PlaybackTrack
import com.smdaf.app.domain.RifeModel
import com.smdaf.app.feature.video.player.engine.VideoCacheState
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

    private fun newSession(tasks: RifeTasks, reload: () -> Unit = {}) = RifeSession(
        tasks, { TrackInput { error("应复用原片") } }, { "测试视频" }, reload, CoroutineScope(Dispatchers.Unconfined),
    )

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
        val file = root.rifeOriginalFolder(sourceKey).rifeOriginalFile()
        file.parentFile!!.mkdirs()
        file.writeText("src-$quality")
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
        val oldQnn = RifeModel.fromStorage("4.25-lite-qnn")!!
        val keyQnn = "$src720:${oldQnn.version}"
        val otherPartKey = "video:70:1920x1080:${RifeModel.V4_25_LITE.version}"

        writeSource(root, src1080, "1080P")
        writeSource(root, src720, "720P")
        writeReadyEntry(root, "v46", key46, "1080P", RifeModel.fromStorage("V4_6")!!)
        writeReadyEntry(root, "v425", key425, "1080P", RifeModel.V4_25_LITE)
        writeReadyEntry(root, "vqnn", keyQnn, "720P", oldQnn)
        writeReadyEntry(root, "otherPart", otherPartKey, "1080P", RifeModel.V4_25_LITE)

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val tasks = RifeTasks(
            app = app,
            directory = root,
            downloadStore = VideoDownloadStore(app, temp.newFolder()),
            scope = scope,
            ioDispatcher = Dispatchers.Unconfined,
            supportedModelsOverride = RifeModel.generationModels,
            requestForegroundFn = { true },
            autoResumeOnRestore = false,
        )
        tasks.restored.join()
        val session = newSession(tasks)
        try {
            tasks.configure(enabled = true, selected = RifeModel.V4_25_LITE)
            val dashBoth = PlaybackSource.Dash(listOf(track1080, track720), emptyList(), 60_000L, partId = 7L)
            session.bind(dashBoth, "video", "1080P")

            val state1 = session.rifeSession.first { it != null }!!
            assertEquals(setOf(key46, key425, keyQnn), state1.versions.map { it.key }.toSet())
            assertFalse("跨分P video:70 不应串入 video:7", state1.versions.any { it.key == otherPartKey })
            assertFalse(state1.generateOptions.any { it.key == key46 })
            assertEquals(key425, state1.defaultGenerate?.key)

            assertFalse(state1.generateOptions.any { it.key == keyQnn })
            tasks.configure(enabled = true, selected = RifeModel.V4_25_QNN)
            session.bind(PlaybackSource.Dash(listOf(track1080), emptyList(), 60_000L, partId = 7L), "video", "1080P")
            val state2 = session.rifeSession.value!!
            assertEquals(setOf(key46, key425, keyQnn), state2.versions.map { it.key }.toSet())
            assertEquals("$src1080:${RifeModel.V4_25_QNN.version}", state2.defaultGenerate?.key)

            // 仅有 60fps 轨（无任何合格生成轨）：隐藏生成入口但保留已有成片
            session.bind(PlaybackSource.Dash(listOf(track60fps), emptyList(), 60_000L, partId = 7L), "video", "1080P60")
            val state3 = session.rifeSession.value!!
            assertFalse(state3.canGenerate)
            assertEquals(setOf(key46, key425, keyQnn), state3.versions.map { it.key }.toSet())

            val hevc = track720.copy(codec = "hev1.1.6.L120", urls = listOf("https://example.org/hevc.m4s"))
            session.bind(dashBoth.copy(video = listOf(hevc)), "video", "720P")
            assertFalse(session.rifeSession.value!!.canGenerate)
            session.selectRifeVersion(keyQnn)
            session.bind(dashBoth, "video", null)
            assertEquals(keyQnn, session.playingKey)
            session.bind(dashBoth.copy(partId = 70), "video", null)
            session.loaded()
            assertNull(session.playingKey)
            assertFalse(tasks.entries.value.getValue(keyQnn).inUse)
            session.selectRifeVersion(keyQnn)
            assertNull(session.playingKey)
        } finally {
            session.release()
            scope.cancel()
        }
    }

    @Test
    fun preparedVideoPlaysWithoutOriginalAndStaysProtectedUntilReplacementLoads() = runBlocking {
        val root = temp.newFolder("rife-session-switch")
        val src1080 = "video:7:1920x1080"
        val src720 = "video:7:1280x720"
        val keyVulkan = "$src1080:${RifeModel.V4_25_LITE.version}"
        val keyQnn = "$src720:${RifeModel.V4_25_QNN.version}"

        // 仅保留 720P 原片，1080P 原片已被清理
        writeSource(root, src720, "720P")
        writeReadyEntry(root, "vulkan", keyVulkan, "1080P", RifeModel.V4_25_LITE)
        writeReadyEntry(root, "vqnn", keyQnn, "720P", RifeModel.V4_25_QNN)

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val tasks = RifeTasks(
            app = app,
            directory = root,
            downloadStore = VideoDownloadStore(app, temp.newFolder()),
            scope = scope,
            ioDispatcher = Dispatchers.Unconfined,
            supportedModelsOverride = RifeModel.generationModels,
            requestForegroundFn = { true },
            autoResumeOnRestore = false,
        )
        tasks.restored.join()
        var reloads = 0
        val session = newSession(tasks) { reloads++ }
        try {
            tasks.configure(enabled = true, selected = RifeModel.V4_25_LITE)
            session.bind(PlaybackSource.Dash(listOf(track1080, track720), emptyList(), 60_000L, partId = 7L), "video", "1080P")
            session.selectRifeVersion(keyVulkan)
            session.selectRifeVersion(keyVulkan)
            assertEquals(1, reloads)
            assertEquals(keyVulkan, session.rifeSession.value!!.playingKey)
            session.selectRifeVersion(keyQnn)
            tasks.remove(keyVulkan)
            assertTrue(tasks.entries.value.getValue(keyVulkan).inUse)
            session.loaded()
            assertFalse(tasks.entries.value[keyVulkan]!!.inUse)
            assertTrue(tasks.entries.value[keyQnn]!!.inUse)
            session.selectRifeVersion(null)
            session.loaded()
            assertNull(session.rifeSession.value!!.playingKey)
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
        val keyQnn = "$src720:${RifeModel.V4_25_QNN.version}"
        val key425 = "$src720:${RifeModel.V4_25_LITE.version}"
        writeSource(root, src720, "720P")
        writeReadyEntry(root, "vqnn", keyQnn, "720P", RifeModel.V4_25_QNN)

        val releaseJob = CompletableDeferred<Unit>()
        val started = CompletableDeferred<RifeModel>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val tasks = RifeTasks(
            app = app,
            directory = root,
            downloadStore = VideoDownloadStore(app, temp.newFolder()),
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
        val session = newSession(tasks)
        val next = newSession(tasks)
        try {
            val dash = PlaybackSource.Dash(listOf(track720), emptyList(), 60_000L, partId = 7L)
            tasks.configure(enabled = true, selected = RifeModel.V4_25_LITE)
            session.bind(dash, "video", "720P")

            session.generateRife(RifeModel.V4_25_LITE, "720P")
            val runningModel = withTimeout(5_000) { started.await() }
            assertEquals(RifeModel.V4_25_LITE, runningModel)

            // 排队/运行期间修改默认模型为 QNN，不重定向已排队任务，且可同时播放已有 QNN 版本
            tasks.configure(enabled = true, selected = RifeModel.V4_25_QNN)
            assertEquals(RifeModel.V4_25_LITE, tasks.entries.value[key425]!!.model)

            session.selectRifeVersion(keyQnn)
            val selected = session.playingKey

            session.release()
            next.bind(dash, "video", null, selected)
            assertEquals(keyQnn, next.playingKey)
            assertTrue(next.rifeSession.value!!.versions.any { it.key == key425 && !it.entry.ready })
            releaseJob.complete(Unit)
            withTimeout(5_000) {
                next.rifeSession.first { state -> state?.versions?.any { it.key == key425 && it.entry.ready } == true }
            }
            next.selectRifeVersion(key425)
            assertEquals("done-425", next.prepared?.readText())
            assertEquals(RifeModel.V4_25_LITE, tasks.entries.value[key425]!!.model)
        } finally {
            releaseJob.complete(Unit)
            next.release()
            session.release()
            scope.cancel()
        }
    }

    @Test
    fun localDownloadPlaybackHidesCacheAndGenerateOptionsButExposesReadyVersions() = runBlocking {
        val root = temp.newFolder("rife-session-local")
        val downloads = temp.newFolder("downloads-local")
        val src720 = "video:7:1280x720"
        val readyKey = "$src720:${RifeModel.V4_25_LITE.version}"
        val incompleteKey = "$src720:${RifeModel.V4_25_QNN.version}"
        val file = downloads.resolve("video-720.mp4").apply { writeText("muxed-720") }
        root.sourceFolder(src720).saveSource(
            VideoCacheState(src720, "测试视频", "720P", bytes = file.length(), ready = true, file = file, hasAudio = true),
        )
        writeReadyEntry(root, "ready", readyKey, "720P", RifeModel.V4_25_LITE)
        File(root, "pending").saveInfo(incompleteKey, "测试视频", "720P", RifeModel.V4_25_QNN, 60_000L, intent = RifeTaskIntent.PAUSED)

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val tasks = RifeTasks(
            app = app,
            directory = root,
            downloadStore = VideoDownloadStore(app, downloads),
            scope = scope,
            ioDispatcher = Dispatchers.Unconfined,
            supportedModelsOverride = RifeModel.generationModels,
            requestForegroundFn = { true },
            autoResumeOnRestore = false,
        )
        tasks.restored.join()
        var reloads = 0
        val session = newSession(tasks) { reloads++ }
        try {
            tasks.configure(enabled = true, selected = RifeModel.V4_25_LITE)
            val localSource = tasks.loadDownload(src720)!!.source
            // 传入 downloadKey 作为 mediaId 时，仍能按 bvid:partId 精准匹配到就绪补帧版本
            session.bind(localSource, src720, "720P")

            assertNull("本地下载播放不应暴露再次下载入口", session.videoCacheAction.value)
            val state = session.rifeSession.first { it != null }!!
            assertFalse("本地下载播放不应暴露在线补帧生成项", state.canGenerate)
            assertTrue(state.generateOptions.isEmpty())
            assertNull(state.defaultGenerate)
            assertEquals(listOf(readyKey), state.versions.map { it.key })

            session.selectRifeVersion(readyKey)
            assertEquals(1, reloads)
            assertEquals(readyKey, session.playingKey)
            assertTrue(session.active)
            assertEquals("prepared-ready", session.prepared?.readText())

            // 本地播放下调用 generateRife 不会触发任务创建
            session.generateRife(RifeModel.V4_25_QNN, "720P")
            assertFalse(tasks.entries.value[incompleteKey]?.ready == true)
        } finally {
            session.release()
            scope.cancel()
        }
    }

    @Test
    fun localDownloadWithoutReadyRifeHidesSessionMenuCompletely() = runBlocking {
        val root = temp.newFolder("rife-session-local-empty")
        val downloads = temp.newFolder("downloads-local-empty")
        val src720 = "video:9:1280x720"
        val file = downloads.resolve("video-9.mp4").apply { writeText("muxed") }
        root.sourceFolder(src720).saveSource(
            VideoCacheState(src720, "测试视频", "720P", bytes = file.length(), ready = true, file = file, hasAudio = true),
        )

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val tasks = RifeTasks(
            app = app,
            directory = root,
            downloadStore = VideoDownloadStore(app, downloads),
            scope = scope,
            ioDispatcher = Dispatchers.Unconfined,
            supportedModelsOverride = RifeModel.generationModels,
            requestForegroundFn = { true },
            autoResumeOnRestore = false,
        )
        tasks.restored.join()
        val session = newSession(tasks)
        try {
            tasks.configure(enabled = true, selected = RifeModel.V4_25_LITE)
            val localSource = tasks.loadDownload(src720)!!.source
            session.bind(localSource, src720, "720P")

            assertNull(session.videoCacheAction.value)
            assertNull(session.rifeSession.value)
        } finally {
            session.release()
            scope.cancel()
        }
    }
}
