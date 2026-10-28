package com.smdaf.app.data.bilibili

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

data class PlaybackSource(
    val videoUrl: String,
    val audioUrl: String? = null,
    val fallbackVideoUrls: List<String> = emptyList(),
    val qualityLabel: String,
    val headers: Map<String, String>,
)

class PlaybackResolver(private val api: BilibiliApi) {
    suspend fun resolve(bvid: String, cid: Long): PlaybackSource {
        val data = api.playUrl(bvid, cid)
        val dash = data["dash"] as? JsonObject
        if (dash != null) {
            val videos = dash["video"]?.jsonArray.orEmpty()
                .mapNotNull { it as? JsonObject }
                .sortedByDescending { it.long("height") }
            val audios = dash["audio"]?.jsonArray.orEmpty()
                .mapNotNull { it as? JsonObject }
                .sortedByDescending { it.long("bandwidth") }
            val video = videos.firstOrNull()
            if (video != null) {
                val url = video.string("baseUrl").ifBlank { video.string("base_url") }
                if (url.isNotBlank()) {
                    return PlaybackSource(
                        videoUrl = url,
                        audioUrl = audios.firstOrNull()?.let { audio ->
                            audio.string("baseUrl").ifBlank { audio.string("base_url") }
                        }?.ifBlank { null },
                        fallbackVideoUrls = video.stringArray("backupUrl", "backup_url"),
                        qualityLabel = video.long("height").takeIf { it > 0 }?.let { "${it}p" }
                            ?: qualityLabel(video.int("id")),
                        headers = playbackHeaders(),
                    )
                }
            }
        }

        val durl = data["durl"]?.jsonArray.orEmpty().firstOrNull() as? JsonObject
        val url = durl?.string("url").orEmpty()
        if (url.isBlank()) {
            throw BilibiliApiException("当前视频没有可用的公开播放流")
        }
        return PlaybackSource(
            videoUrl = url,
            fallbackVideoUrls = durl?.stringArray("backup_url", "backupUrl").orEmpty(),
            qualityLabel = qualityLabel(data.int("quality")),
            headers = playbackHeaders(),
        )
    }

    private fun qualityLabel(quality: Int): String = when (quality) {
        127 -> "8K"
        126 -> "杜比视界"
        125 -> "HDR"
        120 -> "4K"
        116 -> "1080P60"
        112 -> "1080P+"
        80 -> "1080P"
        74 -> "720P60"
        64 -> "720P"
        32 -> "480P"
        16 -> "360P"
        else -> "自动"
    }

    private fun playbackHeaders(): Map<String, String> = mapOf(
        "User-Agent" to BilibiliApi.USER_AGENT,
        "Referer" to "https://www.bilibili.com/",
        "Origin" to "https://www.bilibili.com",
    )

    private fun JsonObject.string(key: String): String =
        this[key]?.jsonPrimitive?.contentOrNull.orEmpty()

    private fun JsonObject.int(key: String): Int =
        this[key]?.jsonPrimitive?.intOrNull ?: 0

    private fun JsonObject.long(key: String): Long =
        this[key]?.jsonPrimitive?.longOrNull ?: 0L

    private fun JsonObject.stringArray(vararg keys: String): List<String> {
        keys.forEach { key ->
            val values = this[key] as? JsonArray ?: return@forEach
            return values.mapNotNull { it.jsonPrimitive.contentOrNull }
        }
        return emptyList()
    }

    private fun kotlinx.serialization.json.JsonElement?.jsonArray(): JsonArray =
        this as? JsonArray ?: JsonArray(emptyList())
}

