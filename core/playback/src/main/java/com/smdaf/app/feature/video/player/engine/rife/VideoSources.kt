package com.smdaf.app.feature.video.player.engine.rife

import com.smdaf.app.data.bilibili.PlaybackTrack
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
}

internal class VideoSources(
    private val root: File,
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
        items.value = withContext(ioDispatcher) {
            root.resolve("sources").listFiles().orEmpty().mapNotNull(::restoreVideoSource).associateBy { it.key }
        }
    }

    fun file(key: String): File? {
        if (items.value[key]?.ready != true) return null
        return root.sourceFolder(key).resolve("source.mp4").takeIf { it.length() > 0 }
    }

    fun markInUse(key: String, used: Boolean) {
        items.update { map -> map[key]?.let { map + (key to it.copy(inUse = used)) } ?: map }
    }

    fun invalidateIfMissing(key: String) {
        val current = items.value[key] ?: return
        if (current.ready && root.sourceFolder(key).resolve("source.mp4").length() == 0L) {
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
                val source = VideoCacheState(key, title, video.qualityLabel)
                items.update { it + (key to source) }
                scope.launch {
                    val folder = root.sourceFolder(key)
                    changed(key)
                    var failure = "缓存中断"
                    try {
                        if (independent && !foreground()) {
                            throw IOException("需回到前台继续")
                        }
                        downloadSlots.withPermit {
                            withContext(ioDispatcher) {
                                folder.mkdirs()
                                if (folder.usableSpace < video.bandwidth / 8 * durationMs / 1000 + RESERVE) {
                                    throw IOException("空间不足")
                                }
                                val pending = folder.resolve("source.mp4.pending")
                                download(factory, video, pending) { bytes ->
                                    items.update { map -> map[key]?.let { map + (key to it.copy(bytes = bytes)) } ?: map }
                                }
                                folder.saveInfo(key, title, source.quality)
                                if (!pending.renameTo(folder.resolve("source.mp4"))) throw IOException("保存失败")
                            }
                        }
                    } catch (cancel: CancellationException) {
                        stopReason.get()?.let { failure = it }
                        throw cancel
                    } catch (cause: Exception) {
                        failure = when (cause.message) {
                            "空间不足", "需回到前台继续" -> cause.message!!
                            else -> "缓存失败"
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
            withContext(ioDispatcher) { root.sourceFolder(key).deleteRecursively() }
            removing.remove(key)
        }
    }

    fun stopAll(reason: String = "缓存中断") {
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
                        if (bytes == 0L) throw IOException("缓存失败")
                    }
                }
                return
            } catch (error: IOException) {
                if (url == video.urls.last()) throw error
            }
        }
        throw IOException("缓存失败")
    }
}
