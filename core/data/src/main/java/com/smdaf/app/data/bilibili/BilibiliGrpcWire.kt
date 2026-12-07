@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)

package com.smdaf.app.data.bilibili

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToByteArray
import kotlinx.serialization.protobuf.ProtoBuf
import kotlinx.serialization.protobuf.ProtoNumber
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.util.Base64
import java.util.zip.GZIPInputStream

/**
 * B 站移动端 gRPC 基础帧编解码与 `x-bili-metadata-bin` 头构造器（供 App 端搜索通道使用）。
 */
internal object BilibiliGrpcWire {
    private const val APP_BUILD = 7740200

    fun encodeMetadataHeader(accessKey: String, buvid: String): ByteArray =
        ProtoBuf.encodeToByteArray(
            GrpcMetadataHeader(
                accessKey = accessKey,
                mobiApp = "android",
                device = "android",
                build = APP_BUILD,
                channel = "master",
                buvid = buvid,
                platform = "android",
            ),
        )

    fun wrapGrpcFrame(payload: ByteArray): ByteArray =
        ByteBuffer.allocate(5 + payload.size).put(0.toByte()).putInt(payload.size).put(payload).array()

    fun unwrapGrpcFrame(framed: ByteArray): ByteArray {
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

    fun encodeBase64NoPad(bytes: ByteArray): String =
        Base64.getEncoder().withoutPadding().encodeToString(bytes)
}

@Serializable
private data class GrpcMetadataHeader(
    @ProtoNumber(1) val accessKey: String,
    @ProtoNumber(2) val mobiApp: String,
    @ProtoNumber(3) val device: String,
    @ProtoNumber(4) val build: Int,
    @ProtoNumber(5) val channel: String,
    @ProtoNumber(6) val buvid: String,
    @ProtoNumber(7) val platform: String,
)
