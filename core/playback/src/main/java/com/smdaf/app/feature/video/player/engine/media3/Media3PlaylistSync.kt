package com.smdaf.app.feature.video.player.engine.media3

import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.ColorInfo
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import com.smdaf.app.data.bilibili.VideoDynamicRange
import com.smdaf.app.domain.PlaylistItem
import com.smdaf.app.domain.VideoDetail
import com.smdaf.app.feature.video.player.engine.EngineMediaMetadata
import com.smdaf.app.feature.video.player.engine.isRecoverableStreamHttpStatus
import com.smdaf.app.feature.video.player.stream.VideoTrackCandidate
import com.smdaf.app.feature.video.player.stream.parseTrackFormatMeta

internal const val CANONICAL_VIDEO_URI_PREFIX = "smdaf://video/"

internal fun isSameMediaItemSeek(
    currentMediaId: String,
    nextMediaId: String,
    reason: Int,
): Boolean = nextMediaId.isNotBlank() &&
    nextMediaId == currentMediaId &&
    reason == Player.MEDIA_ITEM_TRANSITION_REASON_SEEK

/** 将单集循环/列表循环开关映射为 Media3 原生 `Player.RepeatMode`：列表循环对应 `REPEAT_MODE_ALL`。 */
internal fun resolvePlayerRepeatMode(singleLoop: Boolean, listLoop: Boolean): Int = when {
    singleLoop -> Player.REPEAT_MODE_ONE
    listLoop -> Player.REPEAT_MODE_ALL
    else -> Player.REPEAT_MODE_OFF
}

/** 在不中断当前正在播放条目的前提下，计算将 Media3 原生播放列表同步至目标队列所需的最小前后缀增删操作（保留未变动的前后缀源）。 */
internal data class QueuePlaylistSyncPlan(
    val removePrefixStart: Int,
    val removePrefixEndExclusive: Int,
    val insertPrefixIndices: IntRange,
    val anchorIndexAfterPrefix: Int,
    val removeSuffixStart: Int,
    val removeSuffixEndExclusive: Int,
    val insertSuffixIndices: IntRange,
) {
    val removePrefixCount: Int
        get() = (removePrefixEndExclusive - removePrefixStart).coerceAtLeast(0)

    val hasStructuralChanges: Boolean
        get() = removePrefixEndExclusive > removePrefixStart ||
            !insertPrefixIndices.isEmpty() ||
            removeSuffixEndExclusive > removeSuffixStart ||
            !insertSuffixIndices.isEmpty()
}

internal fun planQueuePlaylistSync(
    existingBvids: List<String>,
    currentIndex: Int,
    desiredBvids: List<String>,
): QueuePlaylistSyncPlan? {
    if (currentIndex !in existingBvids.indices || desiredBvids.isEmpty()) return null
    val currentBvid = existingBvids[currentIndex]
    if (currentBvid.isBlank()) return null
    val targetIndex = desiredBvids.indexOf(currentBvid)
    if (targetIndex < 0) return null

    val existingPrefix = existingBvids.subList(0, currentIndex)
    val desiredPrefix = desiredBvids.subList(0, targetIndex)
    var prefixHead = 0
    val prefixMaxHead = minOf(existingPrefix.size, desiredPrefix.size)
    while (prefixHead < prefixMaxHead && existingPrefix[prefixHead] == desiredPrefix[prefixHead]) {
        prefixHead += 1
    }
    var prefixTail = 0
    val prefixMaxTail = minOf(existingPrefix.size - prefixHead, desiredPrefix.size - prefixHead)
    while (prefixTail < prefixMaxTail &&
        existingPrefix[existingPrefix.size - 1 - prefixTail] == desiredPrefix[desiredPrefix.size - 1 - prefixTail]
    ) {
        prefixTail += 1
    }
    val removePrefixStart = prefixHead
    val removePrefixEndExclusive = currentIndex - prefixTail
    val insertPrefixIndices = prefixHead until (targetIndex - prefixTail)
    val anchorAfterPrefix = targetIndex

    val existingSuffix = existingBvids.subList(currentIndex + 1, existingBvids.size)
    val desiredSuffix = desiredBvids.subList(targetIndex + 1, desiredBvids.size)
    var suffixHead = 0
    val suffixMaxHead = minOf(existingSuffix.size, desiredSuffix.size)
    while (suffixHead < suffixMaxHead && existingSuffix[suffixHead] == desiredSuffix[suffixHead]) {
        suffixHead += 1
    }
    var suffixTail = 0
    val suffixMaxTail = minOf(existingSuffix.size - suffixHead, desiredSuffix.size - suffixHead)
    while (suffixTail < suffixMaxTail &&
        existingSuffix[existingSuffix.size - 1 - suffixTail] == desiredSuffix[desiredSuffix.size - 1 - suffixTail]
    ) {
        suffixTail += 1
    }
    val removeSuffixStart = anchorAfterPrefix + 1 + suffixHead
    val removeSuffixEndExclusive = anchorAfterPrefix + 1 + existingSuffix.size - suffixTail
    val insertSuffixIndices = (targetIndex + 1 + suffixHead) until (desiredBvids.size - suffixTail)

    return QueuePlaylistSyncPlan(
        removePrefixStart = removePrefixStart,
        removePrefixEndExclusive = removePrefixEndExclusive,
        insertPrefixIndices = insertPrefixIndices,
        anchorIndexAfterPrefix = anchorAfterPrefix,
        removeSuffixStart = removeSuffixStart,
        removeSuffixEndExclusive = removeSuffixEndExclusive,
        insertSuffixIndices = insertSuffixIndices,
    )
}

internal fun EngineMediaMetadata.toMedia3Metadata(): MediaMetadata =
    MediaMetadata.Builder()
        .apply {
            if (title.isNotBlank()) setTitle(title)
            if (creatorName.isNotBlank()) setArtist(creatorName)
            if (coverUrl.isNotBlank()) setArtworkUri(coverUrl.toUri())
        }
        .build()

internal fun PlaylistItem.toMedia3Metadata(): MediaMetadata =
    MediaMetadata.Builder()
        .apply {
            if (title.isNotBlank()) setTitle(title)
            if (creatorName.isNotBlank()) setArtist(creatorName)
            if (coverUrl.isNotBlank()) setArtworkUri(coverUrl.toUri())
        }
        .build()

internal fun PlaylistItem.toQueueMediaItem(): MediaItem =
    MediaItem.Builder()
        .setMediaId(itemKey)
        .setUri("$CANONICAL_VIDEO_URI_PREFIX$itemKey")
        .setMediaMetadata(toMedia3Metadata())
        .build()

internal fun VideoDetail.toMedia3Metadata(): MediaMetadata =
    MediaMetadata.Builder()
        .apply {
            if (title.isNotBlank()) setTitle(title)
            if (creatorName.isNotBlank()) setArtist(creatorName)
            if (coverUrl.isNotBlank()) setArtworkUri(coverUrl.toUri())
        }
        .build()

internal fun mergeMediaMetadata(existing: MediaMetadata, incoming: MediaMetadata): MediaMetadata =
    existing.buildUpon().apply {
        if (existing.title.isNullOrBlank() && !incoming.title.isNullOrBlank()) setTitle(incoming.title)
        if (existing.artist.isNullOrBlank() && !incoming.artist.isNullOrBlank()) setArtist(incoming.artist)
        if (existing.artworkUri == null && incoming.artworkUri != null) setArtworkUri(incoming.artworkUri)
    }.build()

internal fun mergeMediaMetadataPreferIncoming(existing: MediaMetadata, incoming: MediaMetadata): MediaMetadata =
    existing.buildUpon().apply {
        if (!incoming.title.isNullOrBlank()) setTitle(incoming.title)
        if (!incoming.artist.isNullOrBlank()) setArtist(incoming.artist)
        if (incoming.artworkUri != null) setArtworkUri(incoming.artworkUri)
    }.build()

@OptIn(UnstableApi::class)
internal fun resolveFormatDynamicRange(format: Format): VideoDynamicRange {
    val parsed = parseTrackFormatMeta(format.id).dynamicRange
    if (parsed != VideoDynamicRange.SDR) return parsed
    if (format.sampleMimeType == MimeTypes.VIDEO_DOLBY_VISION) return VideoDynamicRange.DOLBY_VISION
    val colorInfo: ColorInfo = format.colorInfo ?: return VideoDynamicRange.SDR
    return when (colorInfo.colorTransfer) {
        C.COLOR_TRANSFER_ST2084,
        C.COLOR_TRANSFER_HLG,
        -> VideoDynamicRange.HDR
        else -> VideoDynamicRange.SDR
    }
}

@OptIn(UnstableApi::class)
internal fun Format.toVideoCandidate(): VideoTrackCandidate {
    val meta = parseTrackFormatMeta(id)
    val effectiveBitrate = when {
        bitrate != Format.NO_VALUE && bitrate > 0 -> bitrate
        averageBitrate != Format.NO_VALUE && averageBitrate > 0 -> averageBitrate
        peakBitrate != Format.NO_VALUE && peakBitrate > 0 -> peakBitrate
        else -> 0
    }
    val fps = if (frameRate != Format.NO_VALUE.toFloat() && frameRate > 0f) frameRate else 0f
    val fallbackLabel = label ?: height.takeIf { it > 0 }?.let { "${it}P" } ?: "自动"
    return VideoTrackCandidate(
        label = fallbackLabel,
        qualityId = meta.qualityId,
        mimeType = sampleMimeType,
        bitrate = effectiveBitrate,
        width = width.coerceAtLeast(0),
        height = height.coerceAtLeast(0),
        frameRate = fps,
        dynamicRange = resolveFormatDynamicRange(this),
    )
}

internal val PlaybackException.isExpiredMediaUrlError: Boolean
    @OptIn(UnstableApi::class)
    get() = generateSequence(cause) { it.cause }
        .filterIsInstance<HttpDataSource.InvalidResponseCodeException>()
        .firstOrNull()
        ?.responseCode in setOf(403, 404, 410)

internal val PlaybackException.isRecoverableStreamError: Boolean
    @OptIn(UnstableApi::class)
    get() {
        val httpStatus = generateSequence(cause) { it.cause }
            .filterIsInstance<HttpDataSource.InvalidResponseCodeException>()
            .firstOrNull()
            ?.responseCode
        if (isRecoverableStreamHttpStatus(httpStatus)) return true
        return when (errorCode) {
            PlaybackException.ERROR_CODE_TIMEOUT,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
            PlaybackException.ERROR_CODE_IO_INVALID_HTTP_CONTENT_TYPE,
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
            PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE,
            PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
            PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
            PlaybackException.ERROR_CODE_DECODING_RESOURCES_RECLAIMED,
            PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
            PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED,
            PlaybackException.ERROR_CODE_AUDIO_TRACK_OFFLOAD_WRITE_FAILED,
            PlaybackException.ERROR_CODE_AUDIO_TRACK_OFFLOAD_INIT_FAILED,
            -> true
            else -> false
        }
    }

internal val PlaybackException.isDecoderFailure: Boolean
    get() = when (errorCode) {
        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES -> true
        else -> false
    }

@OptIn(UnstableApi::class)
internal fun PlaybackException.playbackMessage(): String {
    val status = generateSequence(cause) { it.cause }
        .filterIsInstance<HttpDataSource.InvalidResponseCodeException>().firstOrNull()?.responseCode
    return when {
        status == 403 -> "媒体服务器拒绝访问（HTTP 403），请重试或切换网络"
        status == 404 || status == 410 -> "播放地址已失效（HTTP $status），请重试获取新地址"
        status == 429 -> "媒体请求过于频繁（HTTP 429），请稍后重试"
        status != null -> "媒体服务器返回 HTTP $status，请稍后重试"
        isDecoderFailure -> "当前设备无法解码此播放流"
        errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
            errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> "媒体网络连接失败，请检查网络后重试"
        else -> "播放失败（错误码 $errorCode），请重试"
    }
}
