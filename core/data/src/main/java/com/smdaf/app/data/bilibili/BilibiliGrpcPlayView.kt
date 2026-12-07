package com.smdaf.app.data.bilibili

import com.smdaf.app.core.security.BilibiliAppSessionStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URLDecoder
import java.util.zip.GZIPInputStream

/**
 * 零依赖轻量 Protobuf 线协议编码器（支持 Varint / Bool / String / Bytes / 嵌套消息）。
 */
internal class ProtoWriter {
    private val out = ByteArrayOutputStream(128)

    fun writeVarintField(fieldNumber: Int, value: Long) {
        if (value == 0L) return
        writeTag(fieldNumber, WIRE_VARINT)
        writeVarint(value)
    }

    fun writeBoolField(fieldNumber: Int, value: Boolean) {
        if (!value) return
        writeTag(fieldNumber, WIRE_VARINT)
        out.write(1)
    }

    fun writeStringField(fieldNumber: Int, value: String) {
        if (value.isEmpty()) return
        writeBytesField(fieldNumber, value.toByteArray(Charsets.UTF_8))
    }

    fun writeBytesField(fieldNumber: Int, bytes: ByteArray) {
        if (bytes.isEmpty()) return
        writeTag(fieldNumber, WIRE_LENGTH_DELIMITED)
        writeVarint(bytes.size.toLong())
        out.write(bytes)
    }

    fun toByteArray(): ByteArray = out.toByteArray()

    private fun writeTag(fieldNumber: Int, wireType: Int) {
        writeVarint(((fieldNumber shl 3) or wireType).toLong())
    }

    private fun writeVarint(raw: Long) {
        var v = raw
        while (true) {
            if ((v and 0x7FL.inv()) == 0L) {
                out.write(v.toInt())
                return
            }
            out.write(((v and 0x7FL) or 0x80L).toInt())
            v = v ushr 7
        }
    }

    companion object {
        const val WIRE_VARINT = 0
        const val WIRE_FIXED64 = 1
        const val WIRE_LENGTH_DELIMITED = 2
        const val WIRE_FIXED32 = 5
    }
}

/**
 * 零依赖轻量 Protobuf 线协议解码器（按字段号顺序流式解析，自动安全跳过未知字段）。
 */
internal class ProtoReader(
    private val data: ByteArray,
    private var pos: Int = 0,
    private val end: Int = data.size,
) {
    fun hasNext(): Boolean = pos < end

    fun readTag(): Int {
        if (pos >= end) return 0
        return readVarint().toInt()
    }

    fun readVarint(): Long {
        var shift = 0
        var result = 0L
        while (pos < end && shift < 64) {
            val b = data[pos++].toInt() and 0xFF
            result = result or ((b and 0x7F).toLong() shl shift)
            if ((b and 0x80) == 0) return result
            shift += 7
        }
        throw IllegalArgumentException("Malformed protobuf varint")
    }

    fun readBytes(): ByteArray {
        val len = readVarint().toInt()
        if (len < 0 || pos + len > end) {
            throw IllegalArgumentException("Malformed protobuf length-delimited field: $len")
        }
        val slice = data.copyOfRange(pos, pos + len)
        pos += len
        return slice
    }

    fun readString(): String = readBytes().toString(Charsets.UTF_8)

    fun skipField(wireType: Int) {
        when (wireType) {
            ProtoWriter.WIRE_VARINT -> readVarint()
            ProtoWriter.WIRE_FIXED64 -> {
                if (pos + 8 > end) throw IllegalArgumentException("Truncated fixed64")
                pos += 8
            }
            ProtoWriter.WIRE_LENGTH_DELIMITED -> {
                val len = readVarint().toInt()
                if (len < 0 || pos + len > end) throw IllegalArgumentException("Truncated bytes")
                pos += len
            }
            ProtoWriter.WIRE_FIXED32 -> {
                if (pos + 4 > end) throw IllegalArgumentException("Truncated fixed32")
                pos += 4
            }
            else -> throw IllegalArgumentException("Unsupported protobuf wire type: $wireType")
        }
    }
}

/**
 * B 站原生移动端 gRPC `PlayView` 音视频取流客户端：
 * 直连 `https://grpc.biliapi.net/bilibili.app.playurl.v1.PlayURL/PlayView`（HTTP/2 + Protobuf），
 * 携带 Keystore 托管的 `access_key`（`authorization: identify_v1 <token>`）与 `x-bili-metadata-bin`，
 * 获取与官方 Android B 站客户端一致的 DASH 高码率视频流与高解析音轨。
 */
class BilibiliGrpcPlayViewClient(
    private val client: OkHttpClient,
    private val sessionStore: BilibiliAppSessionStorage,
    private val buvidProvider: () -> String = { DEFAULT_BUVID },
    private val endpoint: String = PLAYVIEW_ENDPOINT,
) {
    fun hasUsableSession(): Boolean = sessionStore.hasValidSession()

    suspend fun resolvePlayView(
        bvid: String,
        cid: Long,
        aidHint: Long = 0L,
    ): PlaybackSource.Dash = withContext(Dispatchers.IO) {
        val session = sessionStore.read()?.takeIf { it.isUsable() }
            ?: throw BilibiliApiException("尚未完成 App 端授权登录")
        val aid = aidHint.takeIf { it > 0L } ?: bvidToAid(bvid)
        if (aid <= 0L || cid <= 0L) {
            throw BilibiliApiException("无效的视频标识（aid=$aid, cid=$cid）")
        }

        val reqBytes = encodePlayViewReq(
            aid = aid,
            cid = cid,
            qn = 127L,
            fnval = 4048,
            forceHost = 2,
            fourk = true,
        )
        val framedReq = wrapGrpcFrame(reqBytes)
        val buvid = buvidProvider().ifBlank { DEFAULT_BUVID }
        val metadataBin = encodeBase64NoPad(
            encodeMetadataHeader(
                accessKey = session.accessKey,
                buvid = buvid,
            ),
        )

        val request = Request.Builder()
            .url(endpoint)
            .post(framedReq.toRequestBody(GRPC_MEDIA_TYPE))
            .header("Content-Type", "application/grpc")
            .header("te", "trailers")
            .header("grpc-encoding", "identity")
            .header("grpc-accept-encoding", "identity,gzip")
            .header("authorization", "identify_v1 ${session.accessKey}")
            .header("x-bili-metadata-bin", metadataBin)
            .header("x-bili-aurora-eid", "")
            .header("buvid", buvid)
            .header("User-Agent", APP_GRPC_USER_AGENT)
            .build()

        val responseBytes = try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw BilibiliApiException("App gRPC 接口返回 HTTP ${response.code}")
                }
                val headerStatus = response.header("grpc-status")?.toIntOrNull()
                if (headerStatus != null && headerStatus != 0) {
                    val msg = decodeGrpcMessage(response.header("grpc-message"))
                    throw BilibiliApiException(msg.ifBlank { "App gRPC 返回状态 $headerStatus" }, headerStatus)
                }
                val bytes = response.body?.bytes() ?: ByteArray(0)
                val trailerStatus = runCatching { response.trailers()["grpc-status"]?.toIntOrNull() }.getOrNull()
                if (trailerStatus != null && trailerStatus != 0) {
                    val msg = decodeGrpcMessage(runCatching { response.trailers()["grpc-message"] }.getOrNull())
                    throw BilibiliApiException(msg.ifBlank { "App gRPC 响应失败（$trailerStatus）" }, trailerStatus)
                }
                bytes
            }
        } catch (error: IOException) {
            throw BilibiliApiException("App gRPC 网络连接失败", cause = error)
        }

        val payload = unwrapGrpcFrame(responseBytes)
        decodePlayViewReplyToDash(payload)
    }

    internal companion object {
        const val PLAYVIEW_ENDPOINT =
            "https://grpc.biliapi.net/bilibili.app.playurl.v1.PlayURL/PlayView"
        private val GRPC_MEDIA_TYPE = "application/grpc".toMediaType()
        private const val APP_BUILD = 7740200
        private const val DEFAULT_BUVID = "XY00000000000000000000000000000000000"
        private const val APP_GRPC_USER_AGENT =
            "Mozilla/5.0 BiliDroid/7.74.0 (bbcallen@gmail.com) os/android model/Pixel mobi_app/android build/7740200 channel/master innerVer/7740200 osVer/14 network/2"
        private val APP_MEDIA_HEADERS = mapOf(
            "User-Agent" to "Mozilla/5.0 BiliDroid/7.74.0 (bbcallen@gmail.com)",
            "Referer" to "https://www.bilibili.com/",
        )

        private const val BV_XOR_CODE = 23442827791579L
        private const val BV_MASK_CODE = 2251799813685247L
        private const val BV_BASE = 58L
        private const val BV_ALPHABET = "FcwAPNKTMug3GV5Lj7EJnHpWsx4tb8haYeviqBz6rkCy12mUSDQX9RdoZf"
        private val BV_INDEX = IntArray(128) { -1 }.apply {
            BV_ALPHABET.forEachIndexed { idx, ch -> this[ch.code] = idx }
        }

        /** B 站标准 BV1 -> AV (aid) 解码算法，避免额外发一次 view 请求。 */
        internal fun bvidToAid(bvid: String): Long {
            val clean = bvid.trim()
            if (clean.length != 12 || !clean.startsWith("BV1")) return 0L
            val chars = clean.toCharArray()
            val t1 = chars[3]
            chars[3] = chars[9]
            chars[9] = t1
            val t2 = chars[4]
            chars[4] = chars[7]
            chars[7] = t2

            var acc = 0L
            for (i in 3 until 12) {
                val ch = chars[i].code
                val digit = if (ch in BV_INDEX.indices) BV_INDEX[ch] else -1
                if (digit < 0) return 0L
                acc = acc * BV_BASE + digit
            }
            return (acc and BV_MASK_CODE) xor BV_XOR_CODE
        }

        internal fun encodeMetadataHeader(
            accessKey: String,
            buvid: String,
            mobiApp: String = "android",
            device: String = "android",
            build: Int = APP_BUILD,
            channel: String = "master",
            platform: String = "android",
        ): ByteArray = ProtoWriter().apply {
            writeStringField(1, accessKey)
            writeStringField(2, mobiApp)
            writeStringField(3, device)
            writeVarintField(4, build.toLong())
            writeStringField(5, channel)
            writeStringField(6, buvid)
            writeStringField(7, platform)
        }.toByteArray()

        internal fun encodePlayViewReq(
            aid: Long,
            cid: Long,
            qn: Long = 127L,
            fnver: Int = 0,
            fnval: Int = 4048,
            download: Int = 0,
            forceHost: Int = 2,
            fourk: Boolean = true,
            preferCodecType: Int = 0,
        ): ByteArray = ProtoWriter().apply {
            writeVarintField(1, aid)
            writeVarintField(2, cid)
            writeVarintField(3, qn)
            writeVarintField(4, fnver.toLong())
            writeVarintField(5, fnval.toLong())
            writeVarintField(6, download.toLong())
            writeVarintField(7, forceHost.toLong())
            writeBoolField(8, fourk)
            writeVarintField(12, preferCodecType.toLong())
        }.toByteArray()

        internal fun wrapGrpcFrame(payload: ByteArray): ByteArray {
            val out = ByteArray(5 + payload.size)
            out[0] = 0 // identity (uncompressed)
            val len = payload.size
            out[1] = ((len ushr 24) and 0xFF).toByte()
            out[2] = ((len ushr 16) and 0xFF).toByte()
            out[3] = ((len ushr 8) and 0xFF).toByte()
            out[4] = (len and 0xFF).toByte()
            payload.copyInto(out, destinationOffset = 5)
            return out
        }

        internal fun unwrapGrpcFrame(framed: ByteArray): ByteArray {
            if (framed.size < 5) {
                throw BilibiliApiException("App gRPC 响应帧不完整（${framed.size} bytes）")
            }
            val compressed = framed[0].toInt() and 0xFF
            val len = ((framed[1].toInt() and 0xFF) shl 24) or
                ((framed[2].toInt() and 0xFF) shl 16) or
                ((framed[3].toInt() and 0xFF) shl 8) or
                (framed[4].toInt() and 0xFF)
            if (len < 0 || 5 + len > framed.size) {
                throw BilibiliApiException("App gRPC 响应帧长度异常（declared=$len, actual=${framed.size - 5}）")
            }
            val slice = framed.copyOfRange(5, 5 + len)
            return when (compressed) {
                0 -> slice
                1 -> GZIPInputStream(ByteArrayInputStream(slice)).use { it.readBytes() }
                else -> throw BilibiliApiException("不支持的 gRPC 压缩标记：$compressed")
            }
        }

        /** 解析 `PlayViewReply` -> `PlaybackSource.Dash`（完整支持视频多编码轨 + 普通/杜比/Hi-Res 音轨）。 */
        internal fun decodePlayViewReplyToDash(replyBytes: ByteArray): PlaybackSource.Dash {
            val reader = ProtoReader(replyBytes)
            var videoInfoBytes: ByteArray? = null
            while (reader.hasNext()) {
                val tag = reader.readTag()
                val field = tag ushr 3
                val wire = tag and 0x07
                if (field == 1 && wire == ProtoWriter.WIRE_LENGTH_DELIMITED) {
                    videoInfoBytes = reader.readBytes()
                } else {
                    reader.skipField(wire)
                }
            }
            val infoBytes = videoInfoBytes
                ?: throw BilibiliApiException("App gRPC 响应缺少 video_info")
            return parseVideoInfo(infoBytes)
        }

        private fun parseVideoInfo(bytes: ByteArray): PlaybackSource.Dash {
            val reader = ProtoReader(bytes)
            var durationMs = 0L
            val videoTracks = mutableListOf<PlaybackTrack>()
            val audioTracks = mutableListOf<PlaybackTrack>()

            while (reader.hasNext()) {
                val tag = reader.readTag()
                val field = tag ushr 3
                val wire = tag and 0x07
                when {
                    field == 3 && wire == ProtoWriter.WIRE_VARINT -> durationMs = reader.readVarint()
                    field == 5 && wire == ProtoWriter.WIRE_LENGTH_DELIMITED -> {
                        parseStream(reader.readBytes())?.let(videoTracks::add)
                    }
                    field == 6 && wire == ProtoWriter.WIRE_LENGTH_DELIMITED -> {
                        parseDashAudioItem(reader.readBytes(), isDolby = false, isLossless = false)
                            ?.let(audioTracks::add)
                    }
                    field == 7 && wire == ProtoWriter.WIRE_LENGTH_DELIMITED -> {
                        parseDolbyItem(reader.readBytes()).forEach(audioTracks::add)
                    }
                    field == 9 && wire == ProtoWriter.WIRE_LENGTH_DELIMITED -> {
                        parseLossLessItem(reader.readBytes())?.let(audioTracks::add)
                    }
                    else -> reader.skipField(wire)
                }
            }

            if (videoTracks.isEmpty()) {
                throw BilibiliApiException("App gRPC 未返回可用 DASH 视频轨")
            }

            val seenAudioUrls = HashSet<String>(audioTracks.size)
            val orderedAudio = audioTracks
                .filter { track -> track.urls.firstOrNull()?.let(seenAudioUrls::add) == true }
                .sortedWith(
                    compareByDescending<PlaybackTrack> { audioPriority(it) }
                        .thenByDescending { it.bandwidth }
                        .thenByDescending { it.qualityId },
                )

            return PlaybackSource.Dash(
                video = videoTracks,
                audio = orderedAudio,
                durationMs = durationMs,
                headers = APP_MEDIA_HEADERS,
            )
        }

        private fun parseStream(bytes: ByteArray): PlaybackTrack? {
            val reader = ProtoReader(bytes)
            var info: ParsedStreamInfo? = null
            var video: ParsedDashVideo? = null
            while (reader.hasNext()) {
                val tag = reader.readTag()
                val field = tag ushr 3
                val wire = tag and 0x07
                when {
                    field == 1 && wire == ProtoWriter.WIRE_LENGTH_DELIMITED -> info = parseStreamInfo(reader.readBytes())
                    field == 2 && wire == ProtoWriter.WIRE_LENGTH_DELIMITED -> video = parseDashVideo(reader.readBytes())
                    else -> reader.skipField(wire)
                }
            }
            val v = video ?: return null
            val urls = buildUrls(v.baseUrl, v.backupUrls)
            if (urls.isEmpty()) return null

            val qn = info?.quality ?: 0
            val codec = when (v.codecId) {
                7 -> "avc1"
                12 -> "hev1"
                13 -> "av01"
                else -> ""
            }
            val fps = parseFrameRateString(v.frameRate)
            val dynamicRange = when (qn) {
                126 -> VideoDynamicRange.DOLBY_VISION
                125 -> VideoDynamicRange.HDR
                else -> VideoDynamicRange.SDR
            }
            val label = resolveLabel(qn, v.width, v.height, fps, dynamicRange, info)
            return PlaybackTrack(
                urls = urls,
                qualityLabel = label,
                codec = codec,
                bandwidth = v.bandwidth,
                width = v.width,
                height = v.height,
                frameRate = fps,
                index = null,
                qualityId = qn,
                codecId = v.codecId,
                mimeType = "video/mp4",
                dynamicRange = dynamicRange,
            )
        }

        private fun parseStreamInfo(bytes: ByteArray): ParsedStreamInfo {
            val reader = ProtoReader(bytes)
            var quality = 0
            var description = ""
            var newDescription = ""
            var displayDesc = ""
            while (reader.hasNext()) {
                val tag = reader.readTag()
                val field = tag ushr 3
                val wire = tag and 0x07
                when {
                    field == 1 && wire == ProtoWriter.WIRE_VARINT -> quality = reader.readVarint().toInt()
                    field == 3 && wire == ProtoWriter.WIRE_LENGTH_DELIMITED -> description = reader.readString()
                    field == 11 && wire == ProtoWriter.WIRE_LENGTH_DELIMITED -> newDescription = reader.readString()
                    field == 12 && wire == ProtoWriter.WIRE_LENGTH_DELIMITED -> displayDesc = reader.readString()
                    else -> reader.skipField(wire)
                }
            }
            return ParsedStreamInfo(
                quality = quality,
                description = description,
                newDescription = newDescription,
                displayDesc = displayDesc,
            )
        }

        private fun parseDashVideo(bytes: ByteArray): ParsedDashVideo {
            val reader = ProtoReader(bytes)
            var baseUrl = ""
            val backupUrls = mutableListOf<String>()
            var bandwidth = 0
            var codecId = 0
            var frameRate = ""
            var width = 0
            var height = 0
            while (reader.hasNext()) {
                val tag = reader.readTag()
                val field = tag ushr 3
                val wire = tag and 0x07
                when {
                    field == 1 && wire == ProtoWriter.WIRE_LENGTH_DELIMITED -> baseUrl = reader.readString()
                    field == 2 && wire == ProtoWriter.WIRE_LENGTH_DELIMITED -> backupUrls += reader.readString()
                    field == 3 && wire == ProtoWriter.WIRE_VARINT -> bandwidth = reader.readVarint().toInt()
                    field == 4 && wire == ProtoWriter.WIRE_VARINT -> codecId = reader.readVarint().toInt()
                    field == 9 && wire == ProtoWriter.WIRE_LENGTH_DELIMITED -> frameRate = reader.readString()
                    field == 10 && wire == ProtoWriter.WIRE_VARINT -> width = reader.readVarint().toInt()
                    field == 11 && wire == ProtoWriter.WIRE_VARINT -> height = reader.readVarint().toInt()
                    else -> reader.skipField(wire)
                }
            }
            return ParsedDashVideo(
                baseUrl = baseUrl,
                backupUrls = backupUrls,
                bandwidth = bandwidth,
                codecId = codecId,
                frameRate = frameRate,
                width = width,
                height = height,
            )
        }

        private fun parseDolbyItem(bytes: ByteArray): List<PlaybackTrack> {
            val reader = ProtoReader(bytes)
            val tracks = mutableListOf<PlaybackTrack>()
            while (reader.hasNext()) {
                val tag = reader.readTag()
                val field = tag ushr 3
                val wire = tag and 0x07
                if (field == 2 && wire == ProtoWriter.WIRE_LENGTH_DELIMITED) {
                    parseDashAudioItem(reader.readBytes(), isDolby = true, isLossless = false)
                        ?.let(tracks::add)
                } else {
                    reader.skipField(wire)
                }
            }
            return tracks
        }

        private fun parseLossLessItem(bytes: ByteArray): PlaybackTrack? {
            val reader = ProtoReader(bytes)
            var audioBytes: ByteArray? = null
            while (reader.hasNext()) {
                val tag = reader.readTag()
                val field = tag ushr 3
                val wire = tag and 0x07
                if (field == 2 && wire == ProtoWriter.WIRE_LENGTH_DELIMITED) {
                    audioBytes = reader.readBytes()
                } else {
                    reader.skipField(wire)
                }
            }
            return audioBytes?.let { parseDashAudioItem(it, isDolby = false, isLossless = true) }
        }

        private fun parseDashAudioItem(
            bytes: ByteArray,
            isDolby: Boolean,
            isLossless: Boolean,
        ): PlaybackTrack? {
            val reader = ProtoReader(bytes)
            var id = 0
            var baseUrl = ""
            val backupUrls = mutableListOf<String>()
            var bandwidth = 0
            var codecId = 0
            while (reader.hasNext()) {
                val tag = reader.readTag()
                val field = tag ushr 3
                val wire = tag and 0x07
                when {
                    field == 1 && wire == ProtoWriter.WIRE_VARINT -> id = reader.readVarint().toInt()
                    field == 2 && wire == ProtoWriter.WIRE_LENGTH_DELIMITED -> baseUrl = reader.readString()
                    field == 3 && wire == ProtoWriter.WIRE_LENGTH_DELIMITED -> backupUrls += reader.readString()
                    field == 4 && wire == ProtoWriter.WIRE_VARINT -> bandwidth = reader.readVarint().toInt()
                    field == 5 && wire == ProtoWriter.WIRE_VARINT -> codecId = reader.readVarint().toInt()
                    else -> reader.skipField(wire)
                }
            }
            val urls = buildUrls(baseUrl, backupUrls)
            if (urls.isEmpty()) return null
            val resolvedId = when {
                id > 0 -> id
                isLossless -> 30251
                isDolby -> 30250
                else -> 30280
            }
            val (codec, mimeType, label) = when {
                isLossless || resolvedId == 30251 -> Triple("fLaC", "audio/flac", "Hi-Res 无损")
                isDolby || resolvedId == 30250 -> Triple("ec-3", "audio/mp4", "杜比全景声")
                else -> Triple("mp4a.40.2", "audio/mp4", "音频")
            }
            return PlaybackTrack(
                urls = urls,
                qualityLabel = label,
                codec = codec,
                bandwidth = bandwidth,
                width = 0,
                height = 0,
                frameRate = 0f,
                index = null,
                qualityId = resolvedId,
                codecId = codecId,
                mimeType = mimeType,
            )
        }

        private fun buildUrls(base: String, backups: List<String>): List<String> =
            (listOf(base) + backups)
                .map { raw ->
                    val trimmed = raw.trim()
                    when {
                        trimmed.startsWith("//") -> "https:$trimmed"
                        trimmed.startsWith("http://") -> "https://${trimmed.removePrefix("http://")}"
                        else -> trimmed
                    }
                }
                .filter { it.startsWith("https://") }
                .distinct()

        private fun resolveLabel(
            qn: Int,
            width: Int,
            height: Int,
            fps: Float,
            dynamicRange: VideoDynamicRange,
            info: ParsedStreamInfo?,
        ): String {
            when (qn) {
                127 -> return "8K"
                126 -> return "杜比视界"
                125 -> return "HDR"
                120 -> return "4K"
                116 -> return "1080P60"
                112 -> return "1080P+"
                80 -> return "1080P"
                74 -> return "720P60"
                64 -> return "720P"
                32 -> return "480P"
                16 -> return "360P"
            }
            if (dynamicRange == VideoDynamicRange.DOLBY_VISION) return "杜比视界"
            if (dynamicRange == VideoDynamicRange.HDR) return "HDR"
            val shortSide = minOf(width, height).takeIf { it > 0 } ?: maxOf(width, height)
            if (shortSide >= 2160) return "4K"
            if (shortSide >= 1080) return if (fps >= 50f) "1080P60" else "1080P"
            if (shortSide >= 720) return if (fps >= 50f) "720P60" else "720P"
            return info?.displayDesc?.ifBlank { info.newDescription.ifBlank { info.description } }
                ?.ifBlank { "自动" }
                ?: "自动"
        }

        private fun parseFrameRateString(raw: String): Float {
            val clean = raw.trim()
            if (clean.isEmpty()) return 0f
            clean.toFloatOrNull()?.let { return if (it.isFinite() && it > 0f) it else 0f }
            val parts = clean.split('/')
            if (parts.size == 2) {
                val num = parts[0].toFloatOrNull() ?: return 0f
                val den = parts[1].toFloatOrNull() ?: return 0f
                if (den > 0f) {
                    val fps = num / den
                    if (fps.isFinite() && fps > 0f) return fps
                }
            }
            return 0f
        }

        private fun audioPriority(track: PlaybackTrack): Int = when {
            track.qualityId == 30251 || track.mimeType.equals("audio/flac", ignoreCase = true) -> 4
            track.qualityId == 30250 || track.codec.startsWith("ec-3", ignoreCase = true) -> 3
            track.qualityId >= 30280 -> 2
            else -> 1
        }

        private fun decodeGrpcMessage(raw: String?): String {
            if (raw.isNullOrBlank()) return ""
            return runCatching { URLDecoder.decode(raw, Charsets.UTF_8.name()) }.getOrDefault(raw)
        }

        private const val BASE64_CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"

        /** 纯 Kotlin 无填充 Base64 编码（符合 gRPC `-bin` Header 规范，兼容所有 Android API 与纯 JVM 单测）。 */
        internal fun encodeBase64NoPad(bytes: ByteArray): String {
            if (bytes.isEmpty()) return ""
            val sb = StringBuilder((bytes.size * 4 + 2) / 3)
            var i = 0
            while (i < bytes.size) {
                val b0 = bytes[i++].toInt() and 0xFF
                val has1 = i < bytes.size
                val b1 = if (has1) bytes[i++].toInt() and 0xFF else 0
                val has2 = i < bytes.size
                val b2 = if (has2) bytes[i++].toInt() and 0xFF else 0

                sb.append(BASE64_CHARS[b0 ushr 2])
                sb.append(BASE64_CHARS[((b0 and 0x03) shl 4) or (b1 ushr 4)])
                if (has1) sb.append(BASE64_CHARS[((b1 and 0x0F) shl 2) or (b2 ushr 6)])
                if (has2) sb.append(BASE64_CHARS[b2 and 0x3F])
            }
            return sb.toString()
        }

        private data class ParsedStreamInfo(
            val quality: Int,
            val description: String,
            val newDescription: String,
            val displayDesc: String,
        )

        private data class ParsedDashVideo(
            val baseUrl: String,
            val backupUrls: List<String>,
            val bandwidth: Int,
            val codecId: Int,
            val frameRate: String,
            val width: Int,
            val height: Int,
        )
    }
}
