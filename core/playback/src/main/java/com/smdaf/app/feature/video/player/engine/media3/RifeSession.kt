package com.smdaf.app.feature.video.player.engine.media3

import android.content.Context
import androidx.media3.common.util.UnstableApi
import com.smdaf.app.data.bilibili.PlaybackSource
import com.smdaf.app.data.bilibili.PlaybackTrack
import com.smdaf.app.data.bilibili.VideoDynamicRange
import com.smdaf.app.domain.RifeModel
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

data class RifeAction(
    val key: String,
    val model: RifeModel,
    val quality: String,
    val entry: RifeEntry?,
    val playing: Boolean,
)

@androidx.annotation.OptIn(UnstableApi::class)
internal class RifeSession(context: Context) {
    private val tasks = RifeTasks.get(context)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private data class Selection(val id: String, val track: PlaybackTrack, val durationMs: Long)
    private val selection = MutableStateFlow<Selection?>(null)
    private val playing = MutableStateFlow<RifeEntry?>(null)
    private var comparing: RifeEntry? = null
    val action = combine(selection, tasks.model, tasks.entries, playing) { current, model, entries, active ->
        if (active != null) return@combine RifeAction(active.key, active.model, active.quality, active, true)
        if (model == null || current == null) return@combine null
        val video = current.track
        val key = "${current.id}:${video.width}x${video.height}:${model.version}"
        RifeAction(key, model, video.qualityLabel, entries[key], false)
    }.stateIn(scope, SharingStarted.Eagerly, null)

    val active get() = playing.value != null
    val prepared get() = playing.value?.prepared
    val quality get() = playing.value?.quality

    fun bind(source: PlaybackSource?, id: String, quality: String?) {
        val dash = source as? PlaybackSource.Dash
        selection.value = dash?.rifeTrack(quality)?.let {
            Selection("$id:${dash.partId}", it, dash.durationMs)
        }
    }

    fun beginComparison(): RifeEntry? {
        val entry = action.value?.entry?.takeIf { it.ready } ?: return null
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
        val entry = playing.value ?: state.entry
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
        playing.value?.let { tasks.markInUse(it.key, false) }
        playing.value = null
        endComparison()
    }

    fun release() {
        clear()
        scope.cancel()
    }
}
