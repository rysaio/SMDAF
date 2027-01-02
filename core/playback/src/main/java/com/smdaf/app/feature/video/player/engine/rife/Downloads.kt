package com.smdaf.app.feature.video.player.engine.rife

import android.media.MediaExtractor
import android.media.MediaFormat
import androidx.core.net.toUri
import com.smdaf.app.data.bilibili.PlaybackSource
import com.smdaf.app.data.bilibili.PlaybackTrack
import com.smdaf.app.domain.DownloadedVideo
import com.smdaf.app.domain.LibraryVideo
import com.smdaf.app.domain.VideoDetail
import com.smdaf.app.domain.VideoPage
import com.smdaf.app.feature.video.player.DownloadedPlayback
import com.smdaf.app.feature.video.player.engine.VideoCacheState
import com.smdaf.app.feature.video.player.ui.formatClockTimeMs
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.withContext

internal fun RifeTasks.downloads() = combine(
    sources.map { map -> map.values.filter { it.ready }.sortedByDescending { it.completedAt } }.distinctUntilChanged(),
    entries.map { map -> map.values.filter { it.ready }.groupBy({ it.partKey }, { it.prepared }) }
        .distinctUntilChanged()
        .map { files -> files.mapValues { (_, versions) -> versions.firstNotNullOfOrNull { it.frameLabel() } } },
) { originals, prepared ->
    originals.mapNotNull { source ->
        if (source.file?.isFile != true) return@mapNotNull null
        val video = LibraryVideo(
            bvid = source.bvid, title = source.title, creatorName = source.creatorName,
            creatorId = 0L, coverUrl = source.coverUrl,
            durationText = if (source.durationMs > 0) formatClockTimeMs(source.durationMs) else "",
        )
        val partKey = extractPartKey(source.key)
        DownloadedVideo(
            key = source.key,
            video = video,
            partId = source.partId,
            quality = source.quality,
            frameLabel = prepared[partKey],
            pageNumber = source.pageNumber,
            pageTitle = source.pageTitle,
            bytes = source.bytes,
        )
    }
}.onStart { refreshDownloads() }.flowOn(Dispatchers.IO)

internal suspend fun RifeTasks.loadDownload(key: String): DownloadedPlayback? {
    restored.join()
    val local = sources.value[key] ?: return null
    val source = withContext(Dispatchers.IO) { local.localPlayback() } ?: return null
    val localPages = if (local.pageNumber > 0) {
        listOf(
            VideoPage(
                cid = local.partId,
                page = local.pageNumber,
                part = local.pageTitle.ifBlank { "P${local.pageNumber}" },
                durationSeconds = local.durationMs / 1000L,
            ),
        )
    } else {
        emptyList()
    }
    val offlineTitle = if (local.pageNumber > 0) {
        if (local.title.isBlank()) "P${local.pageNumber}" else "${local.title} · P${local.pageNumber}"
    } else {
        local.title
    }
    val detail = VideoDetail(
        bvid = local.bvid,
        aid = 0L,
        cid = local.partId,
        title = offlineTitle,
        description = "",
        creatorName = local.creatorName,
        creatorId = 0L,
        creatorAvatar = "",
        publishedAtEpochSeconds = 0L,
        durationSeconds = local.durationMs / 1000L,
        coverUrl = local.coverUrl,
        pages = localPages,
    )
    return DownloadedPlayback(detail, source)
}

private fun File.frameLabel(): String? {
    if (!isFile) return null
    val extractor = MediaExtractor()
    return try {
        extractor.setDataSource(absolutePath)
        val track = extractor.getTrackFormat(0)
        val height = minOf(track.getInteger(MediaFormat.KEY_WIDTH), track.getInteger(MediaFormat.KEY_HEIGHT))
        val fps = track.getInteger(MediaFormat.KEY_FRAME_RATE)
        if (fps > 0) "${height}P$fps" else null
    } catch (_: Exception) {
        null
    } finally {
        extractor.release()
    }
}

/** 本地 MP4 已重新封装，不沿用原 DASH 的分段偏移。 */
internal fun VideoCacheState.localPlayback(): PlaybackSource.Dash? {
    val video = file?.takeIf { it.isFile && hasAudio } ?: return null
    val fields = key.substringAfter("${extractPartKey(key)}:").split(':')
    val (width, height) = fields.first().split('x')
    val track = PlaybackTrack(
        urls = listOf(video.toUri().toString()), qualityLabel = quality,
        codec = fields.getOrNull(1) ?: "avc1", bandwidth = fields.getOrNull(3)?.toIntOrNull() ?: 0,
        width = width.toInt(), height = height.toInt(), frameRate = frameRate, index = null,
        qualityId = fields.getOrNull(2)?.toIntOrNull() ?: 0,
    )
    return PlaybackSource.Dash(listOf(track), emptyList(), durationMs, partId = partId)
}
