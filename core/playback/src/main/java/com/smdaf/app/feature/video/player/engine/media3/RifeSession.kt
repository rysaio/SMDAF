package com.smdaf.app.feature.video.player.engine.media3

import android.content.Context
import androidx.media3.common.util.UnstableApi
import com.smdaf.app.data.bilibili.PlaybackSource
import com.smdaf.app.data.bilibili.PlaybackTrack
import com.smdaf.app.data.bilibili.VideoDynamicRange
import com.smdaf.app.domain.RifeModel
import com.smdaf.app.feature.video.player.engine.RifeAction
import com.smdaf.app.feature.video.player.engine.VideoCacheAction
import com.smdaf.app.feature.video.player.stream.StreamMimeTypes
import com.smdaf.app.feature.video.player.stream.videoMimeType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

internal fun PlaybackSource.Dash.rifeTrack(
    quality: String? = null,
    model: RifeModel = RifeModel.V4_25_LITE,
): PlaybackTrack? {
    val qnn = model == RifeModel.V4_25_LITE_QNN
    val preferred = if (qnn) "720P" else quality
    val hd = quality?.startsWith("720", ignoreCase = true) == true
    return video.filter {
        it.videoMimeType == StreamMimeTypes.VIDEO_H264 && it.dynamicRange == VideoDynamicRange.SDR &&
            it.frameRate in 1f..30.1f && it.urls.isNotEmpty() &&
            when {
                qnn -> it.height in 1..768 && it.width in it.height..1280
                hd -> minOf(it.width, it.height) in 1..720 && maxOf(it.width, it.height) <= 1280
                else -> minOf(it.width, it.height) in 1..1080 && maxOf(it.width, it.height) <= 1920
            }
    }.maxWithOrNull(compareBy<PlaybackTrack> { it.qualityLabel.equals(preferred, ignoreCase = qnn) }
        .thenBy { it.width * it.height }.thenBy { it.bandwidth })
}

internal fun PlaybackSource.Dash.cacheTrack(quality: String?): PlaybackTrack? {
    val preferred = video.filter { it.qualityLabel == quality && it.urls.isNotEmpty() }
    val avc = rifeTrack(quality)
    if (avc != null && (preferred.isEmpty() || avc in preferred)) return avc
    return preferred.ifEmpty { video.filter { it.urls.isNotEmpty() } }.maxByOrNull { it.bandwidth }
}

internal fun PlaybackTrack.cacheKey(id: String): String {
    val base = "$id:${width}x$height"
    return if (videoMimeType == StreamMimeTypes.VIDEO_H264 && frameRate in 1f..30.1f &&
        dynamicRange == VideoDynamicRange.SDR) base else "$base:$codec:$qualityId:$bandwidth"
}

@androidx.annotation.OptIn(UnstableApi::class)
internal class RifeSession(context: Context, cacheVideo: () -> Unit) {
    val tasks = RifeTasks.get(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private data class Video(val id: String, val dash: PlaybackSource.Dash, val quality: String?) {
        val cacheTrack = dash.cacheTrack(quality)
    }
    private data class Selection(val video: Video, val track: PlaybackTrack, val model: RifeModel) {
        val sourceKey = track.cacheKey(video.id)
        val key = "$sourceKey:${model.version}"
    }
    private val video = MutableStateFlow<Video?>(null)
    private val selection = combine(video, tasks.model) { current, model ->
        if (current == null || model == null) return@combine null
        current.dash.rifeTrack(current.quality, model)?.let { Selection(current, it, model) }
    }.stateIn(scope, SharingStarted.Eagerly, null)
    val cacheAction = combine(video, tasks.sources) { current, sources ->
        val track = current?.cacheTrack ?: return@combine null
        VideoCacheAction(track.qualityLabel, sources[track.cacheKey(current.id)], cacheVideo)
    }.stateIn(scope, SharingStarted.Eagerly, null)
    private val playing = MutableStateFlow<RifeEntry?>(null)
    private var comparing: RifeEntry? = null
    val action = combine(selection, tasks.entries, playing, tasks.sources) { current, entries, active, sources ->
        if (active != null) return@combine RifeAction(active.key, active.model, active.quality, active, true,
            sources[active.sourceKey]?.ready == true)
        if (current == null) return@combine null
        RifeAction(current.key, current.model, current.track.qualityLabel, entries[current.key], false,
            sources[current.sourceKey]?.ready == true)
    }.stateIn(scope, SharingStarted.Eagerly, null)

    val active get() = playing.value != null
    val prepared get() = playing.value?.prepared
    val quality get() = playing.value?.quality

    fun bind(source: PlaybackSource?, id: String, quality: String?) {
        video.value = (source as? PlaybackSource.Dash)?.let { Video("$id:${it.partId}", it, quality) }
    }

    fun cache(factory: Media3SourceFactory, title: String) {
        val current = video.value ?: return
        val track = current.cacheTrack ?: return
        tasks.cache(track.cacheKey(current.id), title.ifBlank { current.id }, track, current.dash.durationMs, factory)
    }

    fun beginComparison(): RifeEntry? {
        val key = action.value?.key ?: return null
        val entry = tasks.entries.value[key]?.takeIf { it.ready } ?: return null
        if (tasks.cachedFile(entry.sourceKey) == null) return null
        comparing = entry
        tasks.markInUse(entry.key, true)
        return entry
    }

    fun endComparison() {
        comparing?.let { if (!active) tasks.markInUse(it.key, false) }
        comparing = null
    }

    fun toggle(factory: Media3SourceFactory, title: String, reload: () -> Unit) {
        val current = selection.value
        val entry = playing.value ?: current?.let { tasks.entries.value[it.key] }
        if (entry == null || entry.error != null && !entry.ready) {
            if (current == null) return
            tasks.start(current.key, title.ifBlank { current.video.id }, current.track, current.video.dash.durationMs,
                current.model, factory)
        } else if (entry.ready) {
            playing.value = if (active) null else entry
            tasks.markInUse(entry.key, active)
            reload()
        }
    }

    fun clear() {
        video.value = null
        playing.value?.let { tasks.markInUse(it.key, false) }
        playing.value = null
        endComparison()
    }

    fun release() {
        clear()
        scope.cancel()
    }
}
