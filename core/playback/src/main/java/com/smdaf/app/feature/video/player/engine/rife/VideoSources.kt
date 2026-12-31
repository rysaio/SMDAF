package com.smdaf.app.feature.video.player.engine.rife

import com.smdaf.app.data.bilibili.PlaybackTrack
import com.smdaf.app.feature.video.player.engine.EngineMediaMetadata
import com.smdaf.app.feature.video.player.engine.VideoCacheState
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

private const val MAX_CONCURRENT_DOWNLOADS = 2

internal fun interface TrackInput {
    fun openTrack(url: String): InputStream
    val audio: PlaybackTrack? get() = null
    val metadata: EngineMediaMetadata get() = EngineMediaMetadata()
}

internal class VideoSources(
    private val root: File,
    private val store: VideoDownloadStore,
    private val scope: CoroutineScope,
    private val foreground: () -> Boolean,
    private val changed: (String) -> Unit,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val items = MutableStateFlow<Map<String, VideoCacheState>>(emptyMap())
    val states = items.asStateFlow()
    private val downloads = ConcurrentHashMap<String, Job>()
    private val standalone: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val removing = ConcurrentHashMap<String, Job>()
    private val lock = Any()
    private val downloadSlots = Semaphore(MAX_CONCURRENT_DOWNLOADS)
    private val stopReason = AtomicReference<String?>(null)

    suspend fun restore() {
        items.value = withContext(ioDispatcher) { importSources(root).associateBy { it.key } }
    }

    suspend fun importSources(from: File): List<VideoCacheState> {
        val folders = from.resolve("sources").listFiles { file -> file.isDirectory && file.name.startsWith("v-") }
        return folders.orEmpty().mapNotNull { folder ->
            val source = restoreVideoSource(folder) ?: return@mapNotNull null
            val legacy = folder.resolve("source.mp4")
            if (source.file != legacy) return@mapNotNull source
            val target = root.sourceFolder(source.key)
            if (folder != target && target.resolve("info").exists()) return@mapNotNull null
            val saved = try {
                publish(target, source, legacy, null)
            } catch (_: IOException) {
                return@mapNotNull source
            }
            if (folder == target) legacy.delete() else folder.deleteRecursively()
            saved
        }
    }

    private suspend fun publish(folder: File, source: VideoCacheState, video: File, audio: File?): VideoCacheState {
        val file = store.publish(source.title, source.key, source.quality, video, audio)
        val saved = source.copy(
            ready = true, file = file, bytes = file.length(), hasAudio = audio != null,
            completedAt = source.completedAt.takeIf { it > 0L } ?: file.lastModified(),
        )
        try {
            folder.saveSource(saved)
        } catch (error: IOException) {
            store.delete(file)
            throw error
        }
        return saved
    }

    fun file(key: String): File? = items.value[key]?.file?.takeIf { it.length() > 0 }

    fun markInUse(key: String, used: Boolean) {
        items.update { map -> map[key]?.let { map + (key to it.copy(inUse = used)) } ?: map }
    }

    fun invalidateIfMissing(key: String) {
        val current = items.value[key] ?: return
        if (current.ready && file(key) == null) {
            items.update { map -> if (map[key]?.ready == true) map - key else map }
            changed(key)
        }
    }

    suspend fun obtain(
        key: String, title: String, video: PlaybackTrack, durationMs: Long, factory: TrackInput,
        independent: Boolean,
    ) {
        removing[key]?.join()
        if (file(key) != null) return
        if (independent) standalone.add(key)
        stopReason.set(null)
        val task = synchronized(lock) {
            downloads[key]?.takeIf { it.isActive } ?: run {
                val source = VideoCacheState(
                    key, title, video.qualityLabel, durationMs = durationMs, frameRate = video.frameRate,
                    coverUrl = factory.metadata.coverUrl, creatorName = factory.metadata.creatorName,
                )
                items.update { it + (key to source) }
                scope.launch {
                    val folder = root.sourceFolder(key)
                    changed(key)
                    var failure = "下载中断"
                    try {
                        if (independent && !foreground()) {
                            throw IOException("需回到前台继续")
                        }
                        downloadSlots.withPermit {
                            withContext(ioDispatcher) {
                                folder.mkdirs()
                                val audio = factory.audio
                                val bandwidth = video.bandwidth.toLong() + (audio?.bandwidth ?: 0)
                                if (folder.usableSpace < 2 * bandwidth / 8 * durationMs / 1000 + RESERVE) {
                                    throw IOException("空间不足")
                                }
                                val pending = folder.resolve("source.mp4.pending")
                                fun progress(bytes: Long) {
                                    items.update { map -> map[key]?.let { map + (key to it.copy(bytes = bytes)) } ?: map }
                                }
                                download(factory, video, pending, ::progress)
                                val pictureBytes = pending.length()
                                val sound = audio?.let { track ->
                                    folder.resolve("audio.m4a.pending").also { target ->
                                        download(factory, track, target) { progress(pictureBytes + it) }
                                    }
                                }
                                publish(folder, source, pending, sound)
                            }
                        }
                    } catch (cancel: CancellationException) {
                        stopReason.get()?.let { failure = it }
                        throw cancel
                    } catch (cause: Exception) {
                        failure = when (cause.message) {
                            "空间不足", "需回到前台继续" -> cause.message!!
                            else -> "下载失败"
                        }
                    } finally {
                        val saved = withContext(NonCancellable) { withContext(ioDispatcher) { restoreVideoSource(folder) } }
                        val selfJob = currentCoroutineContext().job
                        synchronized(lock) {
                            downloads.remove(key, selfJob)
                        }
                        standalone.remove(key)
                        if (!removing.containsKey(key)) {
                            items.update { it + (key to (saved ?: source.copy(error = failure))) }
                            changed(key)
                        }
                    }
                }.also { downloads[key] = it }
            }
        }
        task.join()
    }

    fun remove(key: String, onlyAutomatic: Boolean = false) {
        if (removing.containsKey(key) || items.value[key]?.inUse != false) return
        if (onlyAutomatic && (!downloads.containsKey(key) || key in standalone)) return
        scope.launch {
            removing[key] = currentCoroutineContext().job
            items.update { map ->
                if (map[key]?.inUse != false) {
                    removing.remove(key)
                    return@launch
                }
                map - key
            }
            changed(key)
            downloads[key]?.cancelAndJoin()
            withContext(ioDispatcher) {
                val folder = root.sourceFolder(key)
                val file = folder.sourceFile()
                if (file.isFile && file.parentFile != folder && !store.delete(file)) {
                    restoreVideoSource(folder)?.let { source -> items.update { it + (key to source) } }
                    changed(key)
                } else {
                    folder.deleteRecursively()
                }
            }
            removing.remove(key)
        }
    }

    fun stopAll(reason: String = "下载中断") {
        stopReason.set(reason)
        downloads.values.toList().forEach { it.cancel() }
    }

    private suspend fun download(
        factory: TrackInput, video: PlaybackTrack, pending: File, progress: (Long) -> Unit,
    ) {
        val buffer = ByteArray(128 * 1024)
        for (url in video.urls) {
            currentCoroutineContext().ensureActive()
            try {
                factory.openTrack(url).use { input ->
                    pending.outputStream().use { output ->
                        var bytes = 0L
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val count = input.read(buffer)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                            bytes += count
                            if (bytes % (1024 * 1024) < count) progress(bytes)
                        }
                        if (bytes == 0L) throw IOException("下载失败")
                    }
                }
                return
            } catch (error: IOException) {
                if (url == video.urls.last()) throw error
            }
        }
        throw IOException("下载失败")
    }
}
