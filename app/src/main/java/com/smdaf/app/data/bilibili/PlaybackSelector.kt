/*
 * 将 playurl 响应转换为播放器媒体源。
 * DASH 优先选择最高可用视频和最高带宽音频，再回退到 durl 渐进流。
 */
package com.smdaf.app.data.bilibili

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.InetAddress

internal object PlaybackSelector {
    fun select(data: JsonObject): PlaybackSource {
        data.objectOrNull("dash")?.let { selectDash(it) }?.let { return it }
        selectProgressive(data)?.let { return it }
        throw BilibiliApiException("当前视频没有可用的公开播放流")
    }

    private fun selectDash(dash: JsonObject): PlaybackSource? {
        val video = dash.objects("video")
            .mapNotNull { it.toDashVideo() }
            .maxByOrNull { it.height }
            ?: return null
        val audio = dash.objects("audio")
            .mapNotNull { it.toDashAudio() }
            .maxByOrNull { it.bandwidth }

        return PlaybackSource(
            videoUrl = video.url,
            audioUrl = audio?.url,
            fallbackVideoUrls = video.backupUrls.without(video.url),
            qualityLabel = video.qualityLabel(),
            headers = playbackHeaders(),
        )
    }

    private fun selectProgressive(data: JsonObject): PlaybackSource? {
        val item = data.objects("durl")
            .firstOrNull { it.mediaUrl().isNotBlank() }
            ?: return null
        val url = item.mediaUrl()
        val quality = item.int("quality").takeIf { it != 0 } ?: data.int("quality")

        return PlaybackSource(
            videoUrl = url,
            fallbackVideoUrls = item.backupUrls().without(url),
            qualityLabel = qualityLabel(quality),
            headers = playbackHeaders(),
        )
    }

    private fun JsonObject.toDashVideo(): DashVideo? {
        val url = mediaUrl()
        if (url.isBlank()) return null
        return DashVideo(
            url = url,
            backupUrls = backupUrls(),
            height = long("height"),
            qualityId = int("id"),
        )
    }

    private fun JsonObject.toDashAudio(): DashAudio? {
        val url = mediaUrl()
        if (url.isBlank()) return null
        return DashAudio(url = url, bandwidth = long("bandwidth"))
    }

    private fun JsonObject.mediaUrl(): String =
        string("baseUrl").ifBlank { string("base_url") }
            .ifBlank { string("url") }
            .let(::secureMediaUrl)
            .orEmpty()

    private fun JsonObject.backupUrls(): List<String> =
        stringList("backup_url") + stringList("backupUrl")

    private fun List<String>.without(primaryUrl: String): List<String> =
        mapNotNull(::secureMediaUrl)
            .filterNot { it == primaryUrl }
            .distinct()

    private fun DashVideo.qualityLabel(): String =
        height.takeIf { it > 0 }?.let { "${it}p" } ?: qualityLabel(qualityId)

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

    private fun JsonObject.objectOrNull(key: String): JsonObject? = this[key] as? JsonObject

    private fun JsonObject.objects(key: String): List<JsonObject> =
        (this[key] as? JsonArray)
            .orEmpty()
            .mapNotNull { it as? JsonObject }

    private fun JsonObject.string(key: String): String =
        primitive(key)?.contentOrNull.orEmpty()

    private fun JsonObject.int(key: String): Int =
        primitive(key)?.intOrNull ?: 0

    private fun JsonObject.long(key: String): Long =
        primitive(key)?.longOrNull ?: 0L

    private fun JsonObject.primitive(key: String): JsonPrimitive? =
        this[key] as? JsonPrimitive

    private fun JsonObject.stringList(key: String): List<String> =
        (this[key] as? JsonArray)
            .orEmpty()
            .mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim() }
            .filter { it.isNotEmpty() }

    private fun secureMediaUrl(value: String): String? {
        val normalized = when {
            value.startsWith("//") -> "https:$value"
            value.startsWith("http://", ignoreCase = true) ->
                "https://${value.substringAfter("://")}"
            else -> value
        }
        val url = normalized.toHttpUrlOrNull() ?: return null
        if (url.scheme != "https" || url.username.isNotEmpty() || url.password.isNotEmpty()) {
            return null
        }
        return url.toString().takeIf { isPublicHost(url.host) }
    }

    private fun isPublicHost(host: String): Boolean {
        val normalized = host.trimEnd('.').lowercase()
        if (normalized == "localhost" || normalized.endsWith(".localhost")) return false

        val isIpLiteral = normalized.contains(':') ||
            normalized.count { it == '.' } == 3 && normalized.all { it.isDigit() || it == '.' }
        if (!isIpLiteral) return true

        val address = runCatching { InetAddress.getByName(normalized.substringBefore('%')) }
            .getOrNull()
            ?: return false
        if (
            address.isAnyLocalAddress ||
            address.isLoopbackAddress ||
            address.isLinkLocalAddress ||
            address.isSiteLocalAddress ||
            address.isMulticastAddress
        ) {
            return false
        }

        val bytes = address.address
        val ipv4Cgnat = bytes.size == 4 &&
            (bytes[0].toInt() and 0xff) == 100 &&
            (bytes[1].toInt() and 0xff) in 64..127
        val ipv6UniqueLocal = bytes.size == 16 && (bytes[0].toInt() and 0xfe) == 0xfc
        return !ipv4Cgnat && !ipv6UniqueLocal
    }

    private data class DashVideo(
        val url: String,
        val backupUrls: List<String>,
        val height: Long,
        val qualityId: Int,
    )

    private data class DashAudio(
        val url: String,
        val bandwidth: Long,
    )
}
