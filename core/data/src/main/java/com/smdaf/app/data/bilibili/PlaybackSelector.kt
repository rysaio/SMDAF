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
        data.objectOrNull("dash")?.let { dash ->
            val video = dash.objects("video").mapNotNull { it.toTrack() }
            if (video.isNotEmpty()) {
                return PlaybackSource.Dash(
                    video = video,
                    audio = dash.objects("audio").mapNotNull { it.toTrack() },
                    durationMs = data.long("timelength").takeIf { it > 0 } ?: dash.long("duration") * 1000,
                )
            }
        }
        selectProgressive(data)?.let { return it }
        throw BilibiliApiException("当前视频没有可用的公开播放流")
    }

    private fun selectProgressive(data: JsonObject): PlaybackSource? {
        val items = data.objects("durl")
        val first = items.firstOrNull() ?: return null
        val parts = items.map { item ->
            val urls = item.mediaUrls()
            if (urls.isEmpty()) return null
            PlaybackPart(urls, item.long("length"))
        }
        val quality = first.int("quality").takeIf { it > 0 } ?: data.int("quality")
        return PlaybackSource.Progressive(parts, qualityLabel(quality))
    }

    private fun JsonObject.toTrack(): PlaybackTrack? {
        val urls = mediaUrls()
        if (urls.isEmpty()) return null
        val height = int("height")
        val id = int("id")
        val segmentBase = objectOrNull("SegmentBase") ?: objectOrNull("segment_base")
        val init = segmentBase?.let { it.byteRange("Initialization") ?: it.byteRange("initialization") }
        val index = segmentBase?.let { it.byteRange("indexRange") ?: it.byteRange("index_range") }
        val rate = string("frameRate").ifBlank { string("frame_rate") }
        val numerator = rate.substringBefore('/').toFloatOrNull()
        val denominator = rate.substringAfter('/', "1").toFloatOrNull()
        return PlaybackTrack(
            urls = urls,
            qualityLabel = if (height > 0 && id !in specialQualities) "${height}p" else qualityLabel(id),
            codec = string("codecs").ifBlank {
                when (int("codecid")) {
                    7 -> "avc1"
                    12 -> "hev1"
                    13 -> "av01"
                    else -> ""
                }
            },
            bandwidth = int("bandwidth"),
            width = int("width"),
            height = height,
            frameRate = if (numerator != null && denominator != null && denominator > 0) numerator / denominator else 0f,
            index = if (init != null && index != null) SegmentIndex(init, index) else null,
        )
    }

    private val specialQualities = setOf(74, 112, 116, 120, 125, 126, 127)

    private fun JsonObject.byteRange(key: String): LongRange? {
        val parts = string(key).split('-', limit = 2)
        val first = parts.first().toLongOrNull() ?: return null
        val last = parts.getOrNull(1)?.toLongOrNull() ?: return null
        return (first..last).takeIf { first >= 0 && last >= first && last < Long.MAX_VALUE }
    }

    private fun JsonObject.mediaUrls(): List<String> =
        (listOf(string("baseUrl"), string("base_url"), string("url")) +
            stringList("backup_url") + stringList("backupUrl")).mapNotNull(::secureMediaUrl).distinct()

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
        return normalized.takeIf { isPublicHost(url.host) }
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

}
