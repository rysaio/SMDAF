package com.smdaf.app.feature.video.player.engine.media3

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.os.PowerManager
import android.util.Log
import androidx.media3.common.util.UnstableApi
import com.smdaf.app.data.bilibili.PlaybackTrack
import com.smdaf.app.domain.RifeModel
import com.smdaf.app.feature.video.player.engine.RifeStorage
import com.smdaf.app.feature.video.player.engine.RifeTaskState
import com.smdaf.app.vfi.RifePreparation
import com.smdaf.app.vfi.RifeStalled
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal const val RESERVE = 256L * 1024 * 1024

internal data class RifeEntry(
    override val key: String,
    override val title: String,
    override val quality: String,
    override val model: RifeModel,
    internal val folder: File,
    val durationMs: Long = 0,
    override val canRetry: Boolean = false,
    override val progress: Int? = null,
    override val paused: Boolean = false,
    val queued: Boolean = false,
    val recovering: Boolean = false,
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
        recovering -> "等待恢复"
        queued -> "等待补帧"
        progress == null -> "缓存中"
        progress == 100 -> "封装中"
        frames == 0 -> "初始化中"
        progress == 0 -> "已处理 $frames 帧"
        else -> "补帧中"
    }
    override val progressLabel get() = if (progress == 100) status else super.progressLabel
    override val sourceKey get() = key.substringBeforeLast(':')
    internal val original get() = folder.parentFile!!.sourceFolder(sourceKey).resolve("source.mp4")
    internal val prepared get() = folder.resolve("prepared.mp4")
}

@androidx.annotation.OptIn(UnstableApi::class)
internal class RifeTasks private constructor(private val app: Context) : RifeStorage {
    internal val playbackCache = VideoMediaCache(app)
    override suspend fun playbackCacheBytes() = playbackCache.sizeBytes()
    override suspend fun clearPlaybackCache() = playbackCache.clear()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val preparation = RifePreparation(app)
    override val supportedModels = RifeModel.entries.filter(preparation::supports)
    private val directory = File(app.cacheDir, "rife")
    override val path get() = directory.path
    private val items = MutableStateFlow<Map<String, RifeEntry>>(emptyMap())
    override val entries = items.asStateFlow()
    internal val model = MutableStateFlow<RifeModel?>(null)
    private val jobs = mutableMapOf<String, Job>()
    private val encoder = Mutex()
    private val videos = VideoSources(directory, scope, ::foreground, ::syncSource)
    override val sources = videos.states
    private val restored = scope.launch {
        val saved = withContext(Dispatchers.IO) {
            directory.listFiles().orEmpty().filterNot { it.name == "sources" }
                .mapNotNull { restoreRifeEntry(it) }.associateBy { it.key }
        }
        videos.restore()
        items.value = saved.mapValues { (_, entry) ->
            entry.copy(canRetry = !entry.ready && entry.model in supportedModels && entry.sourceKey in sources.value)
        }
    }

    private fun foreground() {
        app.startForegroundService(Intent(app, RifeService::class.java))
    }

    internal fun cachedFile(key: String): File? = videos.file(key)

    internal fun cache(key: String, title: String, video: PlaybackTrack, durationMs: Long, factory: Media3SourceFactory) {
        scope.launch {
            restored.join()
            videos.obtain(key, title, video, durationMs, factory, independent = true)
        }
    }

    private fun syncSource(key: String) {
        val available = sources.value[key]?.ready == true
        items.update { map -> map.mapValues { (_, entry) ->
            if (entry.sourceKey == key && entry.error != null && !entry.ready) {
                entry.copy(canRetry = available && entry.model in supportedModels)
            } else entry
        } }
        videos.markInUse(key, items.value.values.any { it.sourceKey == key && (it.inUse || it.key in jobs) })
    }

    fun configure(enabled: Boolean, selected: RifeModel) {
        model.value = selected.takeIf { enabled && it in supportedModels }
    }

    private fun change(key: String, transform: (RifeEntry) -> RifeEntry) {
        items.update { map -> map[key]?.let { map + (key to transform(it)) } ?: map }
    }

    internal fun markInUse(key: String, used: Boolean) {
        change(key) { it.copy(inUse = used) }
        items.value[key]?.let { syncSource(it.sourceKey) }
    }

    override fun pause(key: String, paused: Boolean) {
        if (jobs[key]?.isActive == true) change(key) { it.copy(paused = paused) }
    }

    override fun cancel(key: String) {
        if (key in jobs) removeTask(key, includeSource = false, cancelDownload = true)
    }

    override fun removeSource(key: String) = videos.remove(key)

    override fun remove(key: String, includeSource: Boolean) = removeTask(key, includeSource, cancelDownload = false)

    private fun removeTask(key: String, includeSource: Boolean, cancelDownload: Boolean) {
        val entry = items.value[key] ?: return
        if (entry.inUse) return
        val task = jobs[key]
        items.update { it - key }
        scope.launch {
            if (task != null) task.cancelAndJoin()
            else if (!withContext(Dispatchers.IO) { entry.folder.deleteRecursively() }) {
                items.update { mapOf(key to entry.copy(error = "删除失败")) + it }
            }
            syncSource(entry.sourceKey)
            if (includeSource && items.value.values.none { it.sourceKey == entry.sourceKey }) {
                videos.remove(entry.sourceKey)
            } else if (cancelDownload) videos.remove(entry.sourceKey, onlyAutomatic = true)
        }
    }

    internal fun stopAll() {
        jobs.values.toList().forEach { it.cancel() }
        videos.stopAll()
    }

    internal fun start(
        key: String, title: String, video: PlaybackTrack, durationMs: Long,
        selected: RifeModel, factory: Media3SourceFactory,
    ) {
        scope.launch {
            restored.join()
            val folder = items.value[key]?.folder ?: directory.resolve(UUID.randomUUID().toString())
            val entry = RifeEntry(key, title, video.qualityLabel, selected, folder, durationMs)
            runTask(entry) {
                videos.obtain(entry.sourceKey, title, video, durationMs, factory, independent = false)
            }
        }
    }

    override fun retry(key: String) {
        scope.launch {
            restored.join()
            val saved = items.value[key]?.takeIf { it.canRetry } ?: return@launch
            runTask(saved.copy(error = null, canRetry = false))
        }
    }

    private suspend fun runTask(entry: RifeEntry, obtain: suspend () -> Unit = {}) {
        val key = entry.key
        val folder = entry.folder
        if (key in jobs || items.value[key]?.ready == true) return
        jobs[key] = currentCoroutineContext().job
        items.update { it + (key to entry) }
        syncSource(entry.sourceKey)
        var failure = "补帧中断"
        try {
            foreground()
            obtain()
            if (cachedFile(entry.sourceKey) == null) throw IOException(sources.value[entry.sourceKey]?.error ?: "原片已移除")
            withContext(Dispatchers.IO) {
                folder.saveInfo(key, entry.title, entry.quality, entry.model, entry.durationMs)
                val (width, height) = entry.sourceKey.substringAfterLast(':').split('x').map { it.toInt() }
                compute(entry, width, height)
                if (entry.prepared.length() == 0L) throw IOException("补帧失败")
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (cause: Throwable) {
            if (cause !is Exception && cause !is LinkageError) throw cause
            Log.w("RifeTasks", "补帧失败", cause)
            failure = when (val message = cause.message.orEmpty()) {
                "空间不足", "补帧超时", "封装超时", "编码超时", "补帧进程已退出", "缓存失败", "原片已移除", "QNN 补帧失败" -> message
                else -> "补帧失败"
            }
        } finally {
            withContext(NonCancellable) {
                val saved = withContext(Dispatchers.IO) { restoreRifeEntry(folder, failure) }
                if (key !in items.value) {
                    withContext(Dispatchers.IO) { folder.deleteRecursively() }
                } else {
                    change(key) { saved ?: entry.copy(error = failure) }
                }
                jobs.remove(key)
                syncSource(entry.sourceKey)
            }
        }
    }

    private suspend fun compute(entry: RifeEntry, width: Int, height: Int) {
        val key = entry.key
        val power = app.getSystemService(PowerManager::class.java)
        var retried = false
        while (!entry.prepared.isFile) {
            val bytes = entry.folder.cacheBytes()
            change(key) { it.copy(queued = true, recovering = false, bytes = bytes) }
            awaitRunning(key)
            try {
                val finished = encoder.withLock {
                    if (items.value[key]?.paused != false) return@withLock false
                    prepareSegment(entry, width, height)
                }
                if (finished) return
            } catch (stalled: RifeStalled) {
                if (entry.prepared.isFile) return
                if (items.value[key]?.paused == true) continue
                if (retried && power.isInteractive && inForeground()) throw stalled
                Log.w("RifeTasks", "${stalled.message}，已处理 ${items.value[key]?.frames} 帧，准备恢复")
                change(key) { it.copy(queued = true, recovering = true) }
                delay(1000)
                if (retried) {
                    while (!power.isInteractive || !inForeground()) delay(1000)
                }
                retried = true
            }
        }
    }

    private fun inForeground(): Boolean {
        val state = ActivityManager.RunningAppProcessInfo()
        ActivityManager.getMyMemoryState(state)
        return state.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    }

    private suspend fun prepareSegment(entry: RifeEntry, width: Int, height: Int): Boolean {
        val key = entry.key
        val folder = entry.folder
        folder.resolve("prepared.mp4.pending").delete()
        folder.resolve("prepared.mp4.merging").delete()
        if (folder.usableSpace < entry.requiredBytes(width.toLong() * height) + RESERVE) throw IOException("空间不足")
        change(key) { it.copy(queued = false, progress = it.progress ?: 0) }
        val divisor = if (maxOf(width, height) <= 1280) 3 else 4
        val paused = entries.map { it[key]?.paused == true }.distinctUntilChanged()
        var nextScan = 0L
        var bytes = 0L
        return preparation.prepare(
            entry.original, entry.prepared, entry.model, divisor, entry.durationMs, paused,
        ) { percent, frames ->
            if (folder.usableSpace < RESERVE) throw IOException("空间不足")
            val now = SystemClock.elapsedRealtime()
            if (now >= nextScan) {
                bytes = folder.cacheBytes()
                nextScan = now + 5_000
            }
            change(key) { it.copy(progress = percent, frames = frames, bytes = bytes) }
        }
    }

    private suspend fun awaitRunning(key: String) {
        currentCoroutineContext().ensureActive()
        if (items.value[key]?.paused == true) items.first { it[key]?.paused != true }
    }

    companion object {
        private var instance: RifeTasks? = null

        @Synchronized
        fun get(context: Context): RifeTasks =
            instance ?: RifeTasks(context.applicationContext).also { instance = it }
    }
}
