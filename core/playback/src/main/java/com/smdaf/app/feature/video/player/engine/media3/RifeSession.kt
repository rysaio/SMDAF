package com.smdaf.app.feature.video.player.engine.media3

import android.content.Context
import androidx.media3.common.util.UnstableApi
import com.smdaf.app.data.bilibili.PlaybackSource
import com.smdaf.app.data.bilibili.PlaybackTrack
import com.smdaf.app.data.bilibili.VideoDynamicRange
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

internal fun PlaybackSource.Dash.rifeTrack(quality: String? = null): PlaybackTrack? {
    val hd = quality?.startsWith("720", ignoreCase = true) == true
    return video.filter {
        it.videoMimeType == StreamMimeTypes.VIDEO_H264 && it.dynamicRange == VideoDynamicRange.SDR &&
            it.frameRate in 1f..30.1f && it.urls.isNotEmpty() &&
            minOf(it.width, it.height) in 1..1080 && maxOf(it.width, it.height) <= 1920 &&
            (!hd || (minOf(it.width, it.height) <= 720 && maxOf(it.width, it.height) <= 1280))
    }.maxWithOrNull(compareBy<PlaybackTrack> { it.qualityLabel == quality }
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
    private data class Selection(val id: String, val track: PlaybackTrack, val durationMs: Long)
    private val selection = MutableStateFlow<Selection?>(null)
    private val cacheSelection = MutableStateFlow<Selection?>(null)
    val cacheAction = combine(cacheSelection, tasks.sources) { current, sources ->
        current?.let { VideoCacheAction(it.track.qualityLabel, sources[it.track.cacheKey(it.id)], cacheVideo) }
    }.stateIn(scope, SharingStarted.Eagerly, null)
    private val playing = MutableStateFlow<RifeEntry?>(null)
    private var comparing: RifeEntry? = null
    val action = combine(selection, tasks.model, tasks.entries, playing, tasks.sources) { current, model, entries, active, sources ->
        if (active != null) return@combine RifeAction(active.key, active.model, active.quality, active, true,
            sources[active.sourceKey]?.ready == true)
        if (model == null || current == null) return@combine null
        val video = current.track
        val sourceKey = video.cacheKey(current.id)
        val key = "$sourceKey:${model.version}"
        RifeAction(key, model, video.qualityLabel, entries[key], false, sources[sourceKey]?.ready == true)
    }.stateIn(scope, SharingStarted.Eagerly, null)

    val active get() = playing.value != null
    val prepared get() = playing.value?.prepared
    val quality get() = playing.value?.quality

    fun bind(source: PlaybackSource?, id: String, quality: String?) {
        val dash = source as? PlaybackSource.Dash
        cacheSelection.value = dash?.cacheTrack(quality)?.let {
            Selection("$id:${dash.partId}", it, dash.durationMs)
        }
        selection.value = dash?.rifeTrack(quality)?.let {
            Selection("$id:${dash.partId}", it, dash.durationMs)
        }
    }

    fun cache(factory: Media3SourceFactory, title: String) {
        val current = cacheSelection.value ?: return
        tasks.cache(current.track.cacheKey(current.id), title.ifBlank { current.id }, current.track, current.durationMs, factory)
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
        val current = selection.value ?: return
        val state = action.value ?: return
        val entry = playing.value ?: tasks.entries.value[state.key]
        if (entry == null || entry.error != null && !entry.ready) {
            tasks.start(state.key, title.ifBlank { current.id }, current.track, current.durationMs, state.model, factory)
        } else if (entry.ready) {
            playing.value = if (active) null else entry
            tasks.markInUse(entry.key, active)
            reload()
        }
    }

    fun clear() {
        selection.value = null
        cacheSelection.value = null
        playing.value?.let { tasks.markInUse(it.key, false) }
        playing.value = null
        endComparison()
    }

    fun release() {
        clear()
        scope.cancel()
    }
}
