package com.smdaf.app.feature.video.player.engine.media3

import android.content.Context
import androidx.media3.common.util.UnstableApi
import com.smdaf.app.data.bilibili.PlaybackSource
import com.smdaf.app.data.bilibili.PlaybackTrack
import com.smdaf.app.data.bilibili.VideoDynamicRange
import com.smdaf.app.domain.RifeBackend
import com.smdaf.app.domain.RifeModel
import com.smdaf.app.feature.video.player.engine.RifeGenerateOption
import com.smdaf.app.feature.video.player.engine.RifeSessionState
import com.smdaf.app.feature.video.player.engine.RifeVersionItem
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

private fun PlaybackTrack.isRifeEligible(model: RifeModel): Boolean =
    videoMimeType == StreamMimeTypes.VIDEO_H264 &&
        dynamicRange == VideoDynamicRange.SDR &&
        frameRate in 1f..30.1f &&
        urls.isNotEmpty() &&
        model.supportsGenerationSize(width, height)

internal fun PlaybackSource.Dash.rifeTracks(model: RifeModel): List<PlaybackTrack> =
    video.filter { it.isRifeEligible(model) }
        .groupBy { it.qualityLabel }
        .values
        .mapNotNull { group -> group.maxWithOrNull(compareBy<PlaybackTrack> { it.width * it.height }.thenBy { it.bandwidth }) }
        .sortedWith(compareByDescending<PlaybackTrack> { it.width * it.height }.thenByDescending { it.bandwidth })

internal fun PlaybackSource.Dash.rifeTrack(
    quality: String? = null,
    model: RifeModel = RifeModel.V4_25_LITE,
): PlaybackTrack? {
    val qnn = model.backend == RifeBackend.QNN
    val preferred = model.preferredGenerationQuality ?: quality
    val hd = !qnn && quality?.startsWith("720", ignoreCase = true) == true
    return video.filter {
        it.isRifeEligible(model) &&
            (!hd || (minOf(it.width, it.height) in 1..720 && maxOf(it.width, it.height) <= 1280))
    }.maxWithOrNull(
        compareBy<PlaybackTrack> { it.qualityLabel.equals(preferred, ignoreCase = qnn) }
            .thenBy { it.width * it.height }
            .thenBy { it.bandwidth },
    )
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
        dynamicRange == VideoDynamicRange.SDR
    ) base else "$base:$codec:$qualityId:$bandwidth"
}

@androidx.annotation.OptIn(UnstableApi::class)
internal class RifeSession internal constructor(
    val tasks: RifeTasks,
    private val cacheVideo: () -> Unit,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) {
    constructor(context: Context, cacheVideo: () -> Unit) : this(RifeTasks.get(context), cacheVideo)

    private data class Video(val id: String, val dash: PlaybackSource.Dash, val quality: String?) {
        val cacheTrack = dash.cacheTrack(quality)
    }

    private val video = MutableStateFlow<Video?>(null)
    val cacheAction = combine(video, tasks.sources) { current, sources ->
        val track = current?.cacheTrack ?: return@combine null
        VideoCacheAction(track.qualityLabel, sources[track.cacheKey(current.id)], cacheVideo)
    }.stateIn(scope, SharingStarted.Eagerly, null)

    private val playing = MutableStateFlow<RifeEntry?>(null)
    private var comparing: RifeEntry? = null

    private val config = combine(tasks.enabled, tasks.defaultModel) { on, model -> on to model }

    val session = combine(video, config, tasks.entries, playing, tasks.sources) { current, (enabled, defaultModel), entries, active, sources ->
        val partId = current?.id ?: active?.partKey ?: return@combine null
        val matchedEntries = entries.values
            .filter { it.belongsToPart(partId) || it.key == active?.key }
            .sortedWith(
                compareByDescending<RifeEntry> { it.key == active?.key }
                    .thenByDescending { it.ready }
                    .thenByDescending { resolutionPixels(it.sourceKey) }
                    .thenBy { it.model.backend.ordinal }
                    .then(RIFE_QUEUE_COMPARATOR),
            )
        val versions = matchedEntries.map { entry ->
            RifeVersionItem(
                key = entry.key,
                sourceKey = entry.sourceKey,
                model = entry.model,
                quality = entry.quality,
                entry = entry,
                playing = active?.key == entry.key,
                canCompare = entry.ready && sources[entry.sourceKey]?.ready == true,
            )
        }
        val generateOptions = if (enabled && current != null) {
            tasks.supportedModels.flatMap { model ->
                current.dash.rifeTracks(model).map { track ->
                    val sourceKey = track.cacheKey(current.id)
                    val key = "$sourceKey:${model.version}"
                    RifeGenerateOption(
                        key = key,
                        sourceKey = sourceKey,
                        model = model,
                        quality = track.qualityLabel,
                        width = track.width,
                        height = track.height,
                        existing = entries[key],
                    )
                }
            }
        } else {
            emptyList()
        }
        val effectiveDefaultModel = defaultModel.takeIf { it in tasks.supportedModels }
        val defaultGenerate = if (enabled && current != null && effectiveDefaultModel != null) {
            current.dash.rifeTrack(current.quality, effectiveDefaultModel)?.let { track ->
                val targetKey = "${track.cacheKey(current.id)}:${effectiveDefaultModel.version}"
                generateOptions.firstOrNull { it.key == targetKey }
            }
        } else {
            null
        }
        val state = RifeSessionState(
            playingKey = active?.key,
            versions = versions,
            supportedModels = tasks.supportedModels,
            defaultModel = effectiveDefaultModel,
            defaultGenerate = defaultGenerate,
            generateOptions = generateOptions,
        )
        state.takeIf { it.visible }
    }.stateIn(scope, SharingStarted.Eagerly, null)

    val active get() = playing.value != null
    val prepared get() = playing.value?.prepared
    val quality get() = playing.value?.quality

    fun bind(source: PlaybackSource?, id: String, quality: String?) {
        val next = (source as? PlaybackSource.Dash)?.let { Video("$id:${it.partId}", it, quality) }
        val prevId = video.value?.id
        if (prevId != null && prevId != next?.id) {
            playing.value?.let { current ->
                if (comparing?.key != current.key) tasks.markInUse(current.key, false)
            }
            playing.value = null
            endComparison()
        }
        video.value = next
    }

    fun cache(factory: Media3SourceFactory, title: String) {
        val current = video.value ?: return
        val track = current.cacheTrack ?: return
        tasks.cache(track.cacheKey(current.id), title.ifBlank { current.id }, track, current.dash.durationMs, factory)
    }

    fun beginComparison(key: String): RifeEntry? {
        val entry = tasks.entries.value[key]?.takeIf { it.ready } ?: return null
        val currentPart = video.value?.id
        if (currentPart != null && !entry.belongsToPart(currentPart)) return null
        if (tasks.cachedFile(entry.sourceKey) == null) return null
        comparing?.let { prev ->
            if (prev.key != entry.key && playing.value?.key != prev.key) tasks.markInUse(prev.key, false)
        }
        comparing = entry
        tasks.markInUse(entry.key, true)
        return entry
    }

    fun endComparison() {
        comparing?.let { prev ->
            if (playing.value?.key != prev.key) tasks.markInUse(prev.key, false)
        }
        comparing = null
    }

    fun selectVersion(key: String?, reload: () -> Unit) {
        if (key == null) {
            val prev = playing.value ?: return
            playing.value = null
            if (comparing?.key != prev.key) tasks.markInUse(prev.key, false)
            reload()
            return
        }
        val target = tasks.entries.value[key]?.takeIf { it.ready } ?: return
        val currentPart = video.value?.id
        if (currentPart != null && !target.belongsToPart(currentPart)) return
        val prev = playing.value
        if (prev?.key == target.key) return
        tasks.markInUse(target.key, true)
        playing.value = target
        if (prev != null && comparing?.key != prev.key) tasks.markInUse(prev.key, false)
        reload()
    }

    fun generate(model: RifeModel, quality: String, factory: Media3SourceFactory, title: String) {
        val current = video.value ?: return
        if (model !in tasks.supportedModels) return
        val track = current.dash.rifeTracks(model).firstOrNull { it.qualityLabel == quality }
            ?: current.dash.rifeTrack(quality, model)
            ?: return
        val sourceKey = track.cacheKey(current.id)
        val key = "$sourceKey:${model.version}"
        val existing = tasks.entries.value[key]
        when {
            existing?.ready == true -> return
            existing != null && existing.error == null -> return
            existing?.canRetry == true -> tasks.retry(key)
            else -> tasks.start(
                key = key,
                title = title.ifBlank { current.id },
                video = track,
                durationMs = current.dash.durationMs,
                selected = model,
                factory = factory,
            )
        }
    }

    fun clear() {
        video.value = null
        playing.value?.let { current ->
            if (comparing?.key != current.key) tasks.markInUse(current.key, false)
        }
        playing.value = null
        endComparison()
    }

    fun release() {
        clear()
        scope.cancel()
    }

    private fun resolutionPixels(sourceKey: String): Long {
        val part = extractPartKey(sourceKey)
        val dims = sourceKey.substringAfter("$part:").substringBefore(':')
        val parts = dims.split('x')
        if (parts.size != 2) return 0L
        val w = parts[0].toLongOrNull() ?: return 0L
        val h = parts[1].toLongOrNull() ?: return 0L
        return w * h
    }
}
