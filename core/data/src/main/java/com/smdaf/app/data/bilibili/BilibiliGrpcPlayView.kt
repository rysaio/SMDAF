@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)

package com.smdaf.app.data.bilibili

import com.smdaf.app.core.security.BilibiliAppSessionStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.encodeToByteArray
import kotlinx.serialization.protobuf.ProtoBuf
import kotlinx.serialization.protobuf.ProtoNumber
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayInputStream
import java.io.IOException
import java.net.URLDecoder
import java.nio.ByteBuffer
import java.util.Base64
import java.util.zip.GZIPInputStream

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

        internal fun encodeMetadataHeader(accessKey: String, buvid: String): ByteArray =
            ProtoBuf.encodeToByteArray(Metadata(accessKey, "android", "android", APP_BUILD, "master", buvid, "android"))

        private fun encodePlayViewReq(aid: Long, cid: Long, qn: Long, fnval: Int, forceHost: Int, fourk: Boolean) =
            ProtoBuf.encodeToByteArray(PlayRequest(aid, cid, qn, fnval, forceHost, fourk))

        internal fun wrapGrpcFrame(payload: ByteArray): ByteArray =
            ByteBuffer.allocate(5 + payload.size).put(0.toByte()).putInt(payload.size).put(payload).array()

        internal fun unwrapGrpcFrame(framed: ByteArray): ByteArray {
            if (framed.size < 5) throw BilibiliApiException("App gRPC 响应帧不完整")
            val frame = ByteBuffer.wrap(framed)
            val compression = frame.get().toInt()
            val length = frame.int
            if (length !in 0..frame.remaining()) throw BilibiliApiException("App gRPC 响应帧长度异常")
            return when (compression) {
                0 -> framed.copyOfRange(5, 5 + length)
                1 -> GZIPInputStream(ByteArrayInputStream(framed, 5, length)).use { it.readBytes() }
                else -> throw BilibiliApiException("不支持的 gRPC 压缩标记：$compression")
            }
        }

        internal fun decodePlayViewReplyToDash(replyBytes: ByteArray): PlaybackSource.Dash {
            val info = ProtoBuf.decodeFromByteArray<PlayReply>(replyBytes).videoInfo
                ?: throw BilibiliApiException("App gRPC 响应缺少 video_info")
            val video = info.streams.mapNotNull { stream ->
                val track = stream.video ?: return@mapNotNull null
                val urls = buildUrls(track.baseUrl, track.backupUrls)
                if (urls.isEmpty()) return@mapNotNull null
                val quality = stream.info.quality
                val fps = parsePlaybackFrameRate(track.frameRate)
                PlaybackTrack(
                    urls, resolveLabel(quality, track.width, track.height, fps, stream.info),
                    when (track.codecId) {
                        7 -> "avc1"
                        12 -> "hev1"
                        13 -> "av01"
                        else -> ""
                    },
                    track.bandwidth, track.width, track.height, fps, index = null, qualityId = quality,
                    codecId = track.codecId, mimeType = "video/mp4", dynamicRange = detectVideoDynamicRange(quality, ""),
                )
            }
            if (video.isEmpty()) throw BilibiliApiException("App gRPC 未返回可用 DASH 视频轨")
            val audio = buildList {
                info.audio.mapNotNullTo(this) { it.toTrack(30280) }
                info.dolby?.tracks?.mapNotNullTo(this) { it.toTrack(30250) }
                info.lossless?.track?.toTrack(30251)?.let(::add)
            }.distinctBy { it.urls.first() }.sortedWith(
                compareByDescending<PlaybackTrack> { audioPriority(it) }.thenByDescending { it.bandwidth }.thenByDescending { it.qualityId },
            )
            return PlaybackSource.Dash(video, audio, info.durationMs, APP_MEDIA_HEADERS)
        }

        private fun DashAudio.toTrack(defaultId: Int): PlaybackTrack? {
            val urls = buildUrls(baseUrl, backupUrls)
            if (urls.isEmpty()) return null
            val quality = id.takeIf { it > 0 } ?: defaultId
            val (codec, mimeType, label) = when {
                defaultId == 30251 || quality == 30251 -> Triple("fLaC", "audio/flac", "Hi-Res 无损")
                defaultId == 30250 || quality == 30250 -> Triple("ec-3", "audio/mp4", "杜比全景声")
                else -> Triple("mp4a.40.2", "audio/mp4", "音频")
            }
            return PlaybackTrack(urls, label, codec, bandwidth, 0, 0, 0f, index = null,
                qualityId = quality, codecId = codecId, mimeType = mimeType)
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
            info: StreamInfo,
        ): String {
            bilibiliQualityLabel(qn)?.let { return it }
            val shortSide = minOf(width, height).takeIf { it > 0 } ?: maxOf(width, height)
            if (shortSide >= 2160) return "4K"
            if (shortSide >= 1080) return if (fps >= 50f) "1080P60" else "1080P"
            if (shortSide >= 720) return if (fps >= 50f) "720P60" else "720P"
            return info.displayDesc.ifBlank { info.newDescription.ifBlank { info.description.ifBlank { "自动" } } }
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

        internal fun encodeBase64NoPad(bytes: ByteArray): String = Base64.getEncoder().withoutPadding().encodeToString(bytes)
    }
}

@Serializable
private data class Metadata(
    @ProtoNumber(1) val accessKey: String, @ProtoNumber(2) val mobiApp: String,
    @ProtoNumber(3) val device: String, @ProtoNumber(4) val build: Int,
    @ProtoNumber(5) val channel: String, @ProtoNumber(6) val buvid: String, @ProtoNumber(7) val platform: String,
)

@Serializable
private data class PlayRequest(
    @ProtoNumber(1) val aid: Long, @ProtoNumber(2) val cid: Long, @ProtoNumber(3) val quality: Long,
    @ProtoNumber(5) val flags: Int, @ProtoNumber(7) val forceHost: Int, @ProtoNumber(8) val fourK: Boolean,
)

@Serializable
private data class PlayReply(@ProtoNumber(1) val videoInfo: VideoInfo? = null)

@Serializable
private data class VideoInfo(
    @ProtoNumber(3) val durationMs: Long = 0,
    @ProtoNumber(5) val streams: List<VideoStream> = emptyList(),
    @ProtoNumber(6) val audio: List<DashAudio> = emptyList(),
    @ProtoNumber(7) val dolby: DolbyAudio? = null,
    @ProtoNumber(9) val lossless: LosslessAudio? = null,
)

@Serializable
private data class VideoStream(
    @ProtoNumber(1) val info: StreamInfo = StreamInfo(),
    @ProtoNumber(2) val video: DashVideo? = null,
)

@Serializable
private data class StreamInfo(
    @ProtoNumber(1) val quality: Int = 0,
    @ProtoNumber(3) val description: String = "",
    @ProtoNumber(11) val newDescription: String = "",
    @ProtoNumber(12) val displayDesc: String = "",
)

@Serializable
private data class DashVideo(
    @ProtoNumber(1) val baseUrl: String = "",
    @ProtoNumber(2) val backupUrls: List<String> = emptyList(),
    @ProtoNumber(3) val bandwidth: Int = 0,
    @ProtoNumber(4) val codecId: Int = 0,
    @ProtoNumber(9) val frameRate: String = "",
    @ProtoNumber(10) val width: Int = 0,
    @ProtoNumber(11) val height: Int = 0,
)

@Serializable
private data class DashAudio(
    @ProtoNumber(1) val id: Int = 0,
    @ProtoNumber(2) val baseUrl: String = "",
    @ProtoNumber(3) val backupUrls: List<String> = emptyList(),
    @ProtoNumber(4) val bandwidth: Int = 0,
    @ProtoNumber(5) val codecId: Int = 0,
)

@Serializable
private data class DolbyAudio(@ProtoNumber(2) val tracks: List<DashAudio> = emptyList())

@Serializable
private data class LosslessAudio(@ProtoNumber(2) val track: DashAudio? = null)
