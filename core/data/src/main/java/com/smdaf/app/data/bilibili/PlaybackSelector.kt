package com.smdaf.app.data.bilibili

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.InetAddress

internal object PlaybackSelector {
    fun select(data: JsonObject): PlaybackSource {
        val loudness = parsePlaybackLoudness(data)
        data.objectOrNull("dash")?.let { dash ->
            val video = dash.objects("video").mapNotNull { it.toVideoTrack() }
            if (video.isNotEmpty()) {
                val audio = extractAudioTracks(dash)
                return PlaybackSource.Dash(
                    video = video,
                    audio = audio,
                    durationMs = data.long("timelength").takeIf { it > 0 } ?: dash.long("duration") * 1000,
                    loudness = loudness,
                )
            }
        }
        selectProgressive(data, loudness)?.let { return it }
        throw BilibiliApiException("当前视频没有可用的公开播放流")
    }

    private fun selectProgressive(data: JsonObject, loudness: PlaybackLoudness?): PlaybackSource? {
        val items = data.objects("durl")
        val first = items.firstOrNull() ?: return null
        val parts = items.map { item ->
            val urls = item.mediaUrls()
            if (urls.isEmpty()) return null
            PlaybackPart(urls, item.long("length"))
        }
        val quality = first.int("quality").takeIf { it > 0 } ?: data.int("quality")
        return PlaybackSource.Progressive(
            parts = parts,
            qualityLabel = bilibiliQualityLabel(quality) ?: "自动",
            loudness = loudness,
        )
    }

    private fun extractAudioTracks(dash: JsonObject): List<PlaybackTrack> {
        val collected = ArrayList<PlaybackTrack>()
        dash.objectOrNull("flac")
            ?.objectsOrSingle("audio")
            ?.mapNotNullTo(collected) { it.toAudioTrack(AudioSourceKind.FLAC) }
        dash.objectOrNull("dolby")
            ?.objectsOrSingle("audio")
            ?.mapNotNullTo(collected) { it.toAudioTrack(AudioSourceKind.DOLBY) }
        dash.objects("audio")
            .mapNotNullTo(collected) { it.toAudioTrack(AudioSourceKind.STANDARD) }

        val seenUrls = HashSet<String>(collected.size)
        return collected
            .filter { track ->
                val primary = track.urls.firstOrNull() ?: return@filter false
                seenUrls.add(primary)
            }
            .sortedWith(
                compareByDescending<PlaybackTrack> { audioQualityPriority(it) }
                    .thenByDescending { it.bandwidth }
                    .thenByDescending { it.qualityId },
            )
    }

    private enum class AudioSourceKind {
        STANDARD,
        DOLBY,
        FLAC,
    }

    private fun JsonObject.toVideoTrack(): PlaybackTrack? {
        val urls = mediaUrls()
        if (urls.isEmpty()) return null
        val width = int("width")
        val height = int("height")
        val id = int("id")
        val codecId = int("codecid")
        val mimeType = string("mimeType").ifBlank { string("mime_type") }
        val codec = string("codecs").ifBlank {
            when (codecId) {
                7 -> "avc1"
                12 -> "hev1"
                13 -> "av01"
                else -> ""
            }
        }
        val frameRate = parsePlaybackFrameRate(string("frameRate").ifBlank { string("frame_rate") })
        val dynamicRange = detectVideoDynamicRange(qualityId = id, codec = codec)
        return PlaybackTrack(
            urls = urls,
            qualityLabel = resolveVideoQualityLabel(
                qualityId = id,
                width = width,
                height = height,
                frameRate = frameRate,
                dynamicRange = dynamicRange,
            ),
            codec = codec,
            bandwidth = int("bandwidth"),
            width = width,
            height = height,
            frameRate = frameRate,
            index = parseSegmentIndex(),
            qualityId = id,
            codecId = codecId,
            mimeType = mimeType.ifBlank { "video/mp4" },
            dynamicRange = dynamicRange,
        )
    }

    private fun JsonObject.toAudioTrack(sourceKind: AudioSourceKind): PlaybackTrack? {
        val urls = mediaUrls()
        if (urls.isEmpty()) return null
        val id = int("id")
        val codecId = int("codecid")
        val mimeType = string("mimeType").ifBlank { string("mime_type") }
        val codec = string("codecs").ifBlank {
            when {
                sourceKind == AudioSourceKind.FLAC || id == AUDIO_ID_HI_RES_FLAC -> "fLaC"
                sourceKind == AudioSourceKind.DOLBY || id == AUDIO_ID_DOLBY_ATMOS -> "ec-3"
                mimeType.contains("webm", ignoreCase = true) -> "opus"
                else -> "mp4a.40.2"
            }
        }
        val bandwidth = int("bandwidth")
        return PlaybackTrack(
            urls = urls,
            qualityLabel = resolveAudioQualityLabel(
                qualityId = id,
                codec = codec,
                bandwidth = bandwidth,
                sourceKind = sourceKind,
            ),
            codec = codec,
            bandwidth = bandwidth,
            width = 0,
            height = 0,
            frameRate = 0f,
            index = parseSegmentIndex(),
            qualityId = id,
            codecId = codecId,
            mimeType = mimeType.ifBlank { "audio/mp4" },
            dynamicRange = VideoDynamicRange.SDR,
            isDolbyAtmos = sourceKind == AudioSourceKind.DOLBY || id == AUDIO_ID_DOLBY_ATMOS,
        )
    }

    private fun JsonObject.parseSegmentIndex(): SegmentIndex? {
        val segmentBase = objectOrNull("SegmentBase") ?: objectOrNull("segment_base")
        val init = segmentBase?.let { it.byteRange("Initialization") ?: it.byteRange("initialization") }
        val index = segmentBase?.let { it.byteRange("indexRange") ?: it.byteRange("index_range") }
        return if (init != null && index != null) SegmentIndex(init, index) else null
    }

    private fun audioQualityPriority(track: PlaybackTrack): Int {
        val lower = track.codec.trim().lowercase()
        return when {
            lower.startsWith("flac") || track.qualityId == AUDIO_ID_HI_RES_FLAC -> 400
            lower.startsWith("ec-3") || lower.startsWith("ec+3") || lower.startsWith("eac3") ||
                track.qualityId == AUDIO_ID_DOLBY_ATMOS -> 320
            lower.startsWith("ac-3") || lower.startsWith("ac3") -> 260
            lower.startsWith("opus") -> 240
            lower.startsWith("mp4a") || track.qualityId in setOf(AUDIO_ID_192K, AUDIO_ID_132K, AUDIO_ID_64K) -> 200
            else -> 100
        }
    }

    private fun resolveAudioQualityLabel(
        qualityId: Int,
        codec: String,
        bandwidth: Int,
        sourceKind: AudioSourceKind,
    ): String {
        val lower = codec.trim().lowercase()
        return when {
            sourceKind == AudioSourceKind.FLAC || lower.startsWith("flac") || qualityId == AUDIO_ID_HI_RES_FLAC ->
                "Hi-Res 无损"
            sourceKind == AudioSourceKind.DOLBY || lower.startsWith("ec-3") || lower.startsWith("ec+3") ||
                lower.startsWith("ac-3") || qualityId == AUDIO_ID_DOLBY_ATMOS -> "杜比全景声"
            qualityId == AUDIO_ID_192K -> "192K"
            qualityId == AUDIO_ID_132K -> "132K"
            qualityId == AUDIO_ID_64K -> "64K"
            bandwidth > 0 -> "${(bandwidth / 1000).coerceAtLeast(1)}K"
            else -> "默认音轨"
        }
    }

    private fun JsonObject.byteRange(key: String): LongRange? {
        val parts = string(key).split('-', limit = 2)
        val first = parts.first().toLongOrNull() ?: return null
        val last = parts.getOrNull(1)?.toLongOrNull() ?: return null
        return (first..last).takeIf { first >= 0 && last >= first && last < Long.MAX_VALUE }
    }

    private fun JsonObject.mediaUrls(): List<String> =
        (listOf(string("baseUrl"), string("base_url"), string("url")) +
            stringList("backup_url") + stringList("backupUrl")).mapNotNull(::secureMediaUrl).distinct()

    private fun JsonObject.objectOrNull(key: String): JsonObject? = this[key] as? JsonObject

    private fun JsonObject.objects(key: String): List<JsonObject> =
        (this[key] as? JsonArray)
            .orEmpty()
            .mapNotNull { it as? JsonObject }

    private fun JsonObject.objectsOrSingle(key: String): List<JsonObject> = when (val value = this[key]) {
        is JsonArray -> value.mapNotNull { it as? JsonObject }
        is JsonObject -> listOf(value)
        else -> emptyList()
    }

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

    private const val AUDIO_ID_64K = 30216
    private const val AUDIO_ID_132K = 30232
    private const val AUDIO_ID_192K = 30280
    private const val AUDIO_ID_DOLBY_ATMOS = 30250
    private const val AUDIO_ID_HI_RES_FLAC = 30251
}

private fun JsonObject.doubleOrNull(key: String): Double? {
    val p = this[key] as? JsonPrimitive ?: return null
    return p.doubleOrNull ?: p.contentOrNull?.trim()?.toDoubleOrNull()
}

internal fun parsePlaybackLoudness(data: JsonObject): PlaybackLoudness? {
    val volume = data["volume"] as? JsonObject ?: return null
    val measuredI = volume.doubleOrNull("measured_i")?.takeIf { it.isFinite() && it in -60.0..-0.5 } ?: return null
    val measuredTp = volume.doubleOrNull("measured_tp")?.takeIf { it.isFinite() && it in -60.0..15.0 }
    return PlaybackLoudness(measuredLoudnessLufs = measuredI, measuredTruePeakDbtp = measuredTp)
}

internal fun parsePlaybackFrameRate(rate: String): Float {
    if (rate.isBlank()) return 0f
    val numerator = rate.substringBefore('/').toFloatOrNull() ?: return 0f
    val denominator = rate.substringAfter('/', "1").toFloatOrNull() ?: return 0f
    if (!numerator.isFinite() || !denominator.isFinite() || denominator <= 0f) return 0f
    return (numerator / denominator).takeIf { it.isFinite() && it > 0f } ?: 0f
}

internal fun bilibiliQualityLabel(quality: Int): String? = when (quality) {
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
    else -> null
}

fun detectVideoDynamicRange(qualityId: Int, codec: String): VideoDynamicRange {
    val lower = codec.trim().lowercase()
    if (qualityId == 126 ||
        lower.startsWith("dvh1") ||
        lower.startsWith("dvhe") ||
        lower.startsWith("dav1") ||
        lower.startsWith("dvav")
    ) {
        return VideoDynamicRange.DOLBY_VISION
    }
    if (qualityId == 125 || isHdrTransferCodecString(lower)) {
        return VideoDynamicRange.HDR
    }
    return VideoDynamicRange.SDR
}

private fun isHdrTransferCodecString(lowerCodec: String): Boolean {
    val parts = lowerCodec.split('.')
    // ISOBMFF AV1: av01.P.LLT.DD.M.CCC.cp.tc.mc.F -> tc at index 7 (16=PQ/ST2084, 18=HLG)
    if (lowerCodec.startsWith("av01.") && parts.size > 7) {
        val tc = parts[7].toIntOrNull()
        if (tc == 16 || tc == 18) return true
    }
    // VP9: vp09.PP.LL.DD.CC.cp.tc.mc.F -> profile 02 + tc at index 6 (16=PQ, 18=HLG)
    if (lowerCodec.startsWith("vp09.") && parts.size > 6) {
        val profile = parts[1].toIntOrNull()
        val tc = parts[6].toIntOrNull()
        if (profile != null && profile >= 2 && (tc == 16 || tc == 18)) return true
    }
    return false
}

fun resolveVideoQualityLabel(
    qualityId: Int,
    width: Int,
    height: Int,
    frameRate: Float,
    dynamicRange: VideoDynamicRange,
): String {
    bilibiliQualityLabel(qualityId)?.let { return it }
    val tier = inferResolutionTier(width, height)
    val base = when {
        tier >= 4320 -> "8K"
        tier >= 2160 -> "4K"
        tier >= 1440 -> "2K"
        tier > 0 -> "${tier}P"
        else -> "自动"
    }
    if (base == "自动") {
        return when (dynamicRange) {
            VideoDynamicRange.DOLBY_VISION -> "杜比视界"
            VideoDynamicRange.HDR -> "HDR"
            VideoDynamicRange.SDR -> "自动"
        }
    }
    val fpsSuffix = if (frameRate >= 50f) "60" else ""
    val drSuffix = when (dynamicRange) {
        VideoDynamicRange.DOLBY_VISION -> " 杜比视界"
        VideoDynamicRange.HDR -> " HDR"
        VideoDynamicRange.SDR -> ""
    }
    return "$base$fpsSuffix$drSuffix"
}

fun inferResolutionTier(width: Int, height: Int): Int {
    val raw = when {
        width > 0 && height > 0 -> {
            val shortEdge = minOf(width, height)
            val longEdgeEquiv = (maxOf(width, height) * 9 + 8) / 16
            maxOf(shortEdge, longEdgeEquiv)
        }
        height > 0 -> height
        width > 0 -> (width * 9 + 8) / 16
        else -> 0
    }
    if (raw <= 0) return 0
    return when {
        raw >= 4000 -> 4320
        raw >= 2000 -> 2160
        raw >= 1350 -> 1440
        raw >= 1000 -> 1080
        raw >= 680 -> 720
        raw >= 440 -> 480
        raw >= 320 -> 360
        else -> raw
    }
}
