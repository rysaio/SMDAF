package com.smdaf.app.feature.video.player.engine.rife

import android.content.Context
import com.smdaf.app.data.bilibili.PlaybackSource
import com.smdaf.app.data.bilibili.PlaybackTrack
import com.smdaf.app.data.bilibili.VideoDynamicRange
import com.smdaf.app.domain.RifeBackend
import com.smdaf.app.domain.RifeModel
import com.smdaf.app.feature.video.player.PlaybackRuntime
import com.smdaf.app.feature.video.player.engine.EngineMediaMetadata
import com.smdaf.app.feature.video.player.engine.RifeCapable
import com.smdaf.app.feature.video.player.engine.RifeGenerateOption
import com.smdaf.app.feature.video.player.engine.RifeSessionState
import com.smdaf.app.feature.video.player.engine.RifeTaskControls
import com.smdaf.app.feature.video.player.engine.RifeVersionItem
import com.smdaf.app.feature.video.player.engine.VideoCacheAction
import com.smdaf.app.feature.video.player.engine.media3.TrackDataSource
import com.smdaf.app.feature.video.player.stream.StreamMimeTypes
import com.smdaf.app.feature.video.player.stream.videoMimeType
import java.io.File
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

/** 任务与文件归应用持有，内核只绑定当前分 P 和正在播放的版本。 */
internal class RifeSession(
    private val tasks: RifeTasks,
    private val input: (PlaybackSource.Dash) -> TrackInput,
    private val title: () -> String,
    private val reload: () -> Unit,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
) : RifeCapable {
    constructor(context: Context, runtime: PlaybackRuntime?, metadata: () -> EngineMediaMetadata, reload: () -> Unit) :
        this(
            runtime?.rifeTasks ?: RifeTasks.get(context),
            { TrackDataSource(it, runtime, metadata = metadata()) },
            { metadata().title },
            reload,
        )

    override val rifeControls: RifeTaskControls get() = tasks

    private data class Video(val id: String, val dash: PlaybackSource.Dash, val quality: String?) {
        val cacheTrack = dash.cacheTrack(quality)
    }

    private val video = MutableStateFlow<Video?>(null)
    override val videoCacheAction = combine(video, tasks.sources) { current, sources ->
        val track = current?.cacheTrack ?: return@combine null
        VideoCacheAction(track.qualityLabel, sources[track.cacheKey(current.id)], ::cacheVideo)
    }.stateIn(scope, SharingStarted.Eagerly, null)

    private val playing = MutableStateFlow<RifeEntry?>(null)
    private val heldVersions = mutableSetOf<String>()
    private val heldSources = mutableSetOf<String>()
    private val failedOriginals = mutableSetOf<String>()
    private var originalKey: String? = null
    private var originalHasAudio = false

    private val config = combine(tasks.enabled, tasks.defaultModel) { on, model -> on to model }

    override val rifeSession = combine(video, config, tasks.entries, playing) { current, (enabled, defaultModel), entries, active ->
        val partId = current?.id ?: return@combine null
        val matchedEntries = entries.values
            .filter { it.belongsToPart(partId) }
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
            )
        }
        val generateOptions = if (enabled) {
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
        val defaultGenerate = if (enabled && effectiveDefaultModel != null) {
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
    val playingKey get() = playing.value?.key
    private val partKey get() = video.value?.id
    val prepared get() = playing.value?.prepared
    val quality get() = playing.value?.quality
    val usingDownload get() = originalHasAudio

    fun hasDownloadedAudio(track: PlaybackTrack?): Boolean {
        val key = partKey?.let { track?.cacheKey(it) } ?: return false
        return key !in failedOriginals && tasks.sources.value[key]?.let { it.ready && it.hasAudio } == true
    }

    fun bind(source: PlaybackSource?, id: String, quality: String?, version: String? = null) {
        val next = (source as? PlaybackSource.Dash)?.let { Video("$id:${it.partId}", it, quality) }
        if (partKey != next?.id) {
            playing.value = null
            originalKey = null
            originalHasAudio = false
            failedOriginals.clear()
        }
        video.value = next
        if (version != null) selectVersion(version)
    }

    private fun cacheVideo() {
        val current = video.value ?: return
        val track = current.cacheTrack ?: return
        tasks.cache(track.cacheKey(current.id), title().ifBlank { current.id }, track, current.dash.durationMs, input(current.dash))
    }

    private fun readyVersion(key: String): RifeEntry? {
        val part = partKey ?: return null
        return tasks.entries.value[key]?.takeIf { it.ready && it.belongsToPart(part) && it.prepared.isFile }
    }

    override fun selectRifeVersion(key: String?) {
        if (selectVersion(key)) reload()
    }

    private fun selectVersion(key: String?): Boolean {
        if (key == playingKey) return false
        val target = key?.let { readyVersion(it) ?: return false }
        if (key != null && heldVersions.add(key)) tasks.markInUse(key, true)
        originalKey = null
        originalHasAudio = false
        playing.value = target
        return true
    }

    fun downloadedFile(track: PlaybackTrack? = null): File? {
        val key = playing.value?.sourceKey ?: partKey?.let { track?.cacheKey(it) }
        return holdOriginal(key?.takeIf { tasks.sources.value[it]?.hasAudio == true })
    }

    fun downloadedFileByKey(key: String): File? =
        holdOriginal(key.takeIf { tasks.sources.value[it]?.hasAudio == true })

    fun cachedOriginal(track: PlaybackTrack?): File? = holdOriginal(partKey?.let { track?.cacheKey(it) })

    fun rejectCurrentOriginal(): Boolean {
        val key = originalKey ?: return false
        failedOriginals.add(key)
        originalKey = null
        originalHasAudio = false
        return true
    }

    private fun holdOriginal(key: String?): File? {
        originalKey = null
        originalHasAudio = false
        if (key == null || key in failedOriginals) return null
        val hasAudio = tasks.sources.value[key]?.hasAudio == true
        val file = if (key in heldSources) tasks.cachedFile(key) else tasks.acquireSource(key)
        if (file != null) {
            heldSources.add(key)
            originalKey = key
            originalHasAudio = hasAudio
        }
        return file
    }

    /** 换源是异步操作，收到新文件就绪事件后才可释放上一版。 */
    fun loaded() {
        for (key in heldVersions.toList()) {
            if (key == playingKey) continue
            heldVersions.remove(key)
            tasks.markInUse(key, false)
        }
        for (key in heldSources.toList()) {
            if (key == originalKey) continue
            heldSources.remove(key)
            tasks.releaseSource(key)
        }
    }

    override fun generateRife(model: RifeModel, quality: String) {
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
                title = title().ifBlank { current.id },
                video = track,
                durationMs = current.dash.durationMs,
                selected = model,
                factory = input(current.dash),
            )
        }
    }

    fun clear() {
        video.value = null
        playing.value = null
        originalKey = null
        originalHasAudio = false
        failedOriginals.clear()
        loaded()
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
