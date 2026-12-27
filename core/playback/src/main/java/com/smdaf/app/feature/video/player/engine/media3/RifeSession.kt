package com.smdaf.app.feature.video.player.engine.media3

import android.content.Context
import android.util.Log
import androidx.media3.common.util.UnstableApi
import com.smdaf.app.data.bilibili.PlaybackSource
import com.smdaf.app.data.bilibili.PlaybackTrack
import com.smdaf.app.data.bilibili.VideoDynamicRange
import com.smdaf.app.feature.video.player.stream.StreamMimeTypes
import com.smdaf.app.feature.video.player.stream.videoMimeType
import com.smdaf.app.vfi.RifePreparation
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal fun PlaybackSource.Dash.rifeTrack(): PlaybackTrack? = video
    .filter {
        it.videoMimeType == StreamMimeTypes.VIDEO_H264 && it.dynamicRange == VideoDynamicRange.SDR &&
            it.frameRate in 1f..30.1f && it.urls.isNotEmpty() &&
            minOf(it.width, it.height) in 1..1080 && maxOf(it.width, it.height) <= 1920
    }
    .maxWithOrNull(compareBy<PlaybackTrack> { it.width * it.height }.thenBy { it.bandwidth })

@androidx.annotation.OptIn(UnstableApi::class)
private suspend fun Media3SourceFactory.downloadTrack(video: PlaybackTrack, input: File) {
    val context = currentCoroutineContext()
    for (url in video.urls) {
        context.ensureActive()
        try {
            openTrack(url).use { stream ->
                input.outputStream().use { out ->
                    val buffer = ByteArray(128 * 1024)
                    while (true) {
                        context.ensureActive()
                        val n = stream.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                    }
                }
            }
            return
        } catch (e: IOException) {
            if (url == video.urls.last()) throw e
        }
    }
}

/** 仅管理当前视频。工作线程完成、失败或取消后再释放其文件。 */
@androidx.annotation.OptIn(UnstableApi::class)
internal class RifeSession(context: Context) {
    private val preparation = RifePreparation(context)
    private val cache = File(context.cacheDir, "rife")
    private val action = MutableStateFlow<String?>(null)
    val label = action.asStateFlow()
    private var task: Job? = null
    private var track: PlaybackTrack? = null
    private var durationMs = 0L
    private var session: File? = null
    val original get() = session?.resolve("source.mp4")
    val prepared get() = session?.resolve("prepared.mp4")
    val quality get() = track?.qualityLabel
    var active = false
        private set

    fun bind(source: PlaybackSource?) {
        clear()
        val dash = source as? PlaybackSource.Dash ?: return
        if (!preparation.isSupported) return
        track = dash.rifeTrack()
        durationMs = dash.durationMs
        idle()
    }

    private fun idle() {
        action.value = track?.let { "准备 ${it.qualityLabel}" }
    }

    fun toggle(factory: Media3SourceFactory, reload: () -> Unit) {
        val video = track ?: return
        if (task != null) {
            task?.cancel()
            task = null
            idle()
        } else if (session != null) {
            active = !active
            action.value = if (active) "恢复原片" else "播放"
            reload()
        } else {
            action.value = "取消 · 缓存中"
            val duration = durationMs
            task = CoroutineScope(Dispatchers.Main).launch {
                val job = currentCoroutineContext()[Job]
                val dir = cache.resolve(java.util.UUID.randomUUID().toString())
                try {
                    withContext(Dispatchers.IO) {
                        cleanPreviousRun(cache)
                        if (!dir.mkdirs()) throw IOException("创建缓存失败")
                        val estimate = (video.width.toLong() * video.height + video.bandwidth / 8) * duration / 1000
                        if (dir.usableSpace < estimate + RESERVE) throw IOException("空间不足")
                        val input = dir.resolve("source.mp4")
                        factory.downloadTrack(video, input)
                        var last = -1
                        encoder.withLock {
                            preparation.prepare(input, dir.resolve("prepared.mp4")) { percent ->
                                if (percent != last) {
                                    last = percent
                                    if (dir.usableSpace < RESERVE) throw IOException("空间不足")
                                    if (job?.isActive == true) action.value = "取消 · $percent%"
                                }
                            }
                        }
                    }
                    session = dir
                    action.value = "播放"
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (failure: Throwable) {
                    if (failure !is Exception && failure !is LinkageError) throw failure
                    Log.w("RifeSession", "补帧失败", failure)
                    if (task === job) action.value = if (failure.message == "空间不足") "空间不足 · 重试" else "失败 · 重试"
                } finally {
                    if (session != dir) dir.deleteRecursively()
                    if (task === job) task = null
                }
            }
        }
    }

    fun clear() {
        task?.cancel()
        task = null
        active = false
        track = null
        action.value = null
        session?.deleteRecursively()
        session = null
    }

    private companion object {
        const val RESERVE = 256L * 1024 * 1024
        val encoder = Mutex()
        var cleaned = false

        @Synchronized
        fun cleanPreviousRun(directory: File) {
            if (cleaned) return
            directory.listFiles()?.forEach { it.deleteRecursively() }
            cleaned = true
        }
    }
}
