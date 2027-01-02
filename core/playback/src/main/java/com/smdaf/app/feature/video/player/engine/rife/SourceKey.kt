package com.smdaf.app.feature.video.player.engine.rife

import com.smdaf.app.data.bilibili.PlaybackTrack
import com.smdaf.app.data.bilibili.VideoDynamicRange
import com.smdaf.app.feature.video.player.stream.StreamMimeTypes
import com.smdaf.app.feature.video.player.stream.videoMimeType

/** 下载和补帧共用的磁盘标识。普通 AVC 保留旧版短格式。 */
internal class SourceKey private constructor(
    val bvid: String,
    val partId: Long,
    val width: Int,
    val height: Int,
    val codec: String,
    val qualityId: Int,
    val bandwidth: Int,
) {
    val partKey = partKey(bvid, partId)
    val pixels get() = width.toLong() * height

    companion object {
        private val pattern = Regex("""([^:\s]+):(\d+):([1-9]\d*)x([1-9]\d*)(?::([^:\s]+):(\d+):(\d+))?""")

        fun partKey(mediaId: String, partId: Long) = "${mediaId.substringBefore(':')}:$partId"

        fun parse(raw: String): SourceKey? {
            val (bvid, part, width, height, codec, quality, bandwidth) =
                pattern.matchEntire(raw)?.destructured ?: return null
            return SourceKey(
                bvid, part.toLongOrNull() ?: return null,
                width.toIntOrNull() ?: return null, height.toIntOrNull() ?: return null,
                codec.ifEmpty { "avc1" },
                quality.ifEmpty { "0" }.toIntOrNull() ?: return null,
                bandwidth.ifEmpty { "0" }.toIntOrNull() ?: return null,
            )
        }

        fun from(partKey: String, track: PlaybackTrack): String = with(track) {
            val base = "$partKey:${width}x$height"
            if (videoMimeType == StreamMimeTypes.VIDEO_H264 && frameRate in 1f..30.1f &&
                dynamicRange == VideoDynamicRange.SDR
            ) base else "$base:$codec:$qualityId:$bandwidth"
        }
    }
}

internal fun PlaybackTrack.cacheKey(id: String) = SourceKey.from(id, this)
