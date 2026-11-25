package com.smdaf.app.data.bilibili

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

sealed interface PlaybackSource {
    data class Dash(
        val video: List<PlaybackTrack>,
        val audio: List<PlaybackTrack>,
        val durationMs: Long,
    ) : PlaybackSource

    data class Progressive(val parts: List<PlaybackPart>, val qualityLabel: String) : PlaybackSource

    val headers: Map<String, String> get() = mediaHeaders
}

data class PlaybackTrack(
    val urls: List<String>,
    val qualityLabel: String,
    val codec: String,
    val bandwidth: Int,
    val width: Int,
    val height: Int,
    val frameRate: Float,
    val index: SegmentIndex?,
)

data class SegmentIndex(val initialization: LongRange, val segments: LongRange)

data class PlaybackPart(val urls: List<String>, val durationMs: Long)

private val mediaHeaders = mapOf(
    "User-Agent" to BilibiliApi.USER_AGENT,
    "Referer" to "https://www.bilibili.com/",
    "Origin" to "https://www.bilibili.com",
)

class PlaybackResolver(private val api: BilibiliApi) {
    suspend fun resolve(bvid: String, cid: Long): PlaybackSource = withContext(Dispatchers.Default) {
        PlaybackSelector.select(api.playUrl(bvid, cid))
    }
}

