package com.smdaf.app.feature.video.player.engine.media3

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.media3.common.util.UnstableApi
import com.smdaf.app.data.bilibili.PlaybackTrack
import com.smdaf.app.domain.RifeModel
import com.smdaf.app.feature.video.player.engine.RifeStorage
import com.smdaf.app.feature.video.player.engine.RifeTaskState
import com.smdaf.app.vfi.RifePreparation
import java.io.File
import java.io.IOException
import java.util.Properties
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal data class RifeEntry(
    override val key: String,
    override val title: String,
    override val quality: String,
    override val model: RifeModel,
    internal val folder: File,
    override val progress: Int? = null,
    override val paused: Boolean = false,
    val queued: Boolean = false,
    val frames: Int = 0,
    override val ready: Boolean = false,
    override val error: String? = null,
    override val bytes: Long = 0,
    override val inUse: Boolean = false,
) : RifeTaskState {
    override val status get() = when {
        error != null -> error
        ready -> if (inUse) "播放中" else "已完成"
        paused -> "已暂停"
        queued -> "等待补帧"
        progress == null -> "缓存中"
        frames == 0 -> "初始化中"
        progress == 0 -> "已处理 $frames 帧"
        else -> "补帧中"
    }
    internal val original get() = folder.resolve("source.mp4")
    internal val prepared get() = folder.resolve("prepared.mp4")
    internal fun size() = original.length() + prepared.length() + folder.resolve("info").length()
}

internal class RifeTasks private constructor(private val app: Context) : RifeStorage {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val preparation = RifePreparation(app)
    override val supported = preparation.isSupported
    private val directory = File(app.cacheDir, "rife")
    override val path get() = directory.path
    private val items = MutableStateFlow<Map<String, RifeEntry>>(emptyMap())
    override val entries = items.asStateFlow()
    internal val model = MutableStateFlow<RifeModel?>(null)
    private val jobs = mutableMapOf<String, Job>()
    private val encoder = Mutex()
    private val restored = scope.launch {
        val saved = withContext(Dispatchers.IO) {
            directory.listFiles().orEmpty().mapNotNull { folder ->
                val info = folder.resolve("info")
                if (!info.isFile || !folder.resolve("prepared.mp4").isFile || !folder.resolve("source.mp4").isFile) {
                    folder.deleteRecursively()
                    return@mapNotNull null
                }
                val meta = Properties().apply { info.inputStream().use { load(it) } }
                val entry = RifeEntry(
                    meta.getProperty("key"), meta.getProperty("title"), meta.getProperty("quality"),
                    RifeModel.valueOf(meta.getProperty("model")), folder, ready = true,
                )
                entry.key to entry.copy(bytes = entry.size())
            }.toMap()
        }
        items.update { saved + it }
    }

    fun configure(enabled: Boolean, selected: RifeModel) {
        model.value = selected.takeIf { enabled && supported }
    }

    private fun change(key: String, transform: (RifeEntry) -> RifeEntry) {
        items.update { map -> map[key]?.let { map + (key to transform(it)) } ?: map }
    }

    internal fun markInUse(key: String, used: Boolean) = change(key) { it.copy(inUse = used) }

    override fun pause(key: String, paused: Boolean) {
        if (jobs[key]?.isActive == true) change(key) { it.copy(paused = paused) }
    }

    override fun cancel(key: String) {
        val job = jobs[key] ?: return
        job.cancel()
        change(key) { it.copy(paused = false) }
    }

    override fun remove(key: String) {
        val entry = items.value[key] ?: return
        if (entry.inUse) return
        if (key in jobs) return cancel(key)
        scope.launch {
            if (withContext(Dispatchers.IO) { entry.folder.deleteRecursively() }) {
                items.update { it - key }
            } else {
                change(key) { it.copy(error = "删除失败") }
            }
        }
    }

    internal fun stopAll() = jobs.keys.toList().forEach(::cancel)

    @androidx.annotation.OptIn(UnstableApi::class)
    internal fun start(
        key: String, title: String, video: PlaybackTrack, durationMs: Long,
        selected: RifeModel, factory: Media3SourceFactory,
    ) {
        if (key in jobs) return
        jobs[key] = scope.launch(Dispatchers.Main) {
            restored.join()
            if (items.value[key]?.ready == true) {
                jobs.remove(key)
                return@launch
            }
            val folder = directory.resolve(UUID.randomUUID().toString())
            val entry = RifeEntry(key, title, video.qualityLabel, selected, folder)
            items.update { it + (key to entry) }
            var failure: String? = null
            try {
                app.startForegroundService(Intent(app, RifeService::class.java))
                withContext(Dispatchers.IO) {
                    if (!folder.mkdirs()) throw IOException("创建缓存失败")
                    val estimated = (video.width.toLong() * video.height + video.bandwidth / 8) * durationMs / 1000
                    if (folder.usableSpace < estimated + RESERVE) throw IOException("空间不足")
                    download(factory, video, entry)
                    change(key) { it.copy(queued = true, bytes = entry.original.length()) }
                    encoder.withLock {
                        awaitRunning(key)
                        change(key) { it.copy(queued = false, progress = 0) }
                        val divisor = if (maxOf(video.width, video.height) <= 1280) 3 else 4
                        val paused = entries.map { it[key]?.paused == true }.distinctUntilChanged()
                        preparation.prepare(
                            entry.original, entry.prepared, selected.version, divisor, durationMs, paused,
                        ) { percent, frames ->
                            if (folder.usableSpace < RESERVE) throw IOException("空间不足")
                            val bytes = entry.size()
                            change(key) {
                                if (it.paused) it else it.copy(progress = percent, frames = frames, bytes = bytes)
                            }
                        }
                    }
                    val pending = folder.resolve("pending")
                    val meta = Properties().apply {
                        setProperty("key", key)
                        setProperty("title", title)
                        setProperty("quality", video.qualityLabel)
                        setProperty("model", selected.name)
                    }
                    pending.outputStream().use { meta.store(it, null) }
                    if (!pending.renameTo(folder.resolve("info"))) throw IOException("保存失败")
                    entry.size()
                }.let { size -> change(key) { entry.copy(ready = true, bytes = size) } }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (cause: Throwable) {
                if (cause !is Exception && cause !is LinkageError) throw cause
                Log.w("RifeTasks", "补帧失败", cause)
                failure = when (cause.message) {
                    "空间不足", "补帧超时", "补帧进程已退出" -> cause.message
                    else -> "补帧失败"
                }
            } finally {
                withContext(NonCancellable) {
                    if (items.value[key]?.ready != true) {
                        withContext(Dispatchers.IO) { folder.deleteRecursively() }
                        if (failure == null) items.update { it - key }
                        else change(key) { entry.copy(error = failure) }
                    }
                    jobs.remove(key)
                }
            }
        }
    }

    private suspend fun awaitRunning(key: String) {
        currentCoroutineContext().ensureActive()
        if (items.value[key]?.paused == true) items.first { it[key]?.paused != true }
    }

    @androidx.annotation.OptIn(UnstableApi::class)
    private suspend fun download(factory: Media3SourceFactory, video: PlaybackTrack, entry: RifeEntry) {
        val buffer = ByteArray(128 * 1024)
        for (url in video.urls) {
            awaitRunning(entry.key)
            try {
                factory.openTrack(url).use { input ->
                    entry.original.outputStream().use { output ->
                        var bytes = 0L
                        while (true) {
                            awaitRunning(entry.key)
                            val count = input.read(buffer)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                            bytes += count
                            if (bytes % (1024 * 1024) < count) change(entry.key) { it.copy(bytes = bytes) }
                        }
                    }
                }
                return
            } catch (error: IOException) {
                if (url == video.urls.last()) throw error
            }
        }
    }

    companion object {
        private const val RESERVE = 256L * 1024 * 1024
        private var instance: RifeTasks? = null

        @Synchronized
        fun get(context: Context): RifeTasks =
            instance ?: RifeTasks(context.applicationContext).also { instance = it }
    }
}
