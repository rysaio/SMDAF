package com.smdaf.app.data.bilibili

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.GZIPOutputStream

class BilibiliGrpcPlayViewTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `bvidToAid matches known bilibili BV1 to AV vectors`() {
        assertEquals(170001L, BilibiliGrpcPlayViewClient.bvidToAid("BV17x411w7KC"))
        assertEquals(455017605L, BilibiliGrpcPlayViewClient.bvidToAid("BV1Q541167Qg"))
        assertEquals(0L, BilibiliGrpcPlayViewClient.bvidToAid("invalid"))
        assertEquals(0L, BilibiliGrpcPlayViewClient.bvidToAid(""))
    }

    @Test
    fun `grpc frame wrap and unwrap supports both identity and gzip responses`() {
        val raw = "hello-playview-proto".toByteArray(Charsets.UTF_8)
        val identityFramed = BilibiliGrpcPlayViewClient.wrapGrpcFrame(raw)
        assertEquals(raw.toList(), BilibiliGrpcPlayViewClient.unwrapGrpcFrame(identityFramed).toList())

        val gzipBytes = ByteArrayOutputStream().use { bos ->
            GZIPOutputStream(bos).use { it.write(raw) }
            bos.toByteArray()
        }
        val gzipFramed = ByteArray(5 + gzipBytes.size).apply {
            this[0] = 1
            this[1] = ((gzipBytes.size ushr 24) and 0xFF).toByte()
            this[2] = ((gzipBytes.size ushr 16) and 0xFF).toByte()
            this[3] = ((gzipBytes.size ushr 8) and 0xFF).toByte()
            this[4] = (gzipBytes.size and 0xFF).toByte()
            gzipBytes.copyInto(this, destinationOffset = 5)
        }
        assertEquals(raw.toList(), BilibiliGrpcPlayViewClient.unwrapGrpcFrame(gzipFramed).toList())
    }

    @Test
    fun `encodeMetadataHeader and Base64NoPad produce valid unpadded gRPC bin header`() {
        val metaBytes = BilibiliGrpcPlayViewClient.encodeMetadataHeader(
            accessKey = "test_access_token_123",
            buvid = "XYTESTBUVID",
        )
        val b64 = BilibiliGrpcPlayViewClient.encodeBase64NoPad(metaBytes)
        assertTrue(b64.isNotBlank())
        assertFalse("gRPC -bin header should not contain padding '='", b64.contains('='))

        assertEquals("ChV0ZXN0X2FjY2Vzc190b2tlbl8xMjMSB2FuZHJvaWQaB2FuZHJvaWQgqLbYAyoGbWFzdGVyMgtYWVRFU1RCVVZJRDoHYW5kcm9pZA", b64)
    }

    @Test
    fun `decodePlayViewReplyToDash parses multi-codec video tracks and orders audio priority`() {
        val fixture = javaClass.getResource("/fixtures/bilibili/playview-multitrack.b64")!!.readText()
        val reply = Base64.getMimeDecoder().decode(fixture)
        val dash = BilibiliGrpcPlayViewClient.decodePlayViewReplyToDash(reply)
        assertEquals(245_000L, dash.durationMs)
        assertEquals(2, dash.video.size)
        assertEquals("1080P60", dash.video[0].qualityLabel)
        assertEquals("hev1", dash.video[0].codec)
        assertEquals(60f, dash.video[0].frameRate, 0.01f)
        assertEquals(
            listOf(
                "https://upos-sz-mirrorcos.bilivideo.com/v116.m4s",
                "https://upos-sz-mirrorhw.bilivideo.com/v116_b.m4s",
            ),
            dash.video[0].urls,
        )
        // 音轨按 Hi-Res > 杜比 > 标准 AAC 排序
        assertEquals(3, dash.audio.size)
        assertEquals(30251, dash.audio[0].qualityId)
        assertEquals(30250, dash.audio[1].qualityId)
        assertEquals(30280, dash.audio[2].qualityId)
    }

    @Test
    fun `app signer and oauth poll parser handle pending expired and success states`() {
        val signed1 = BilibiliAppSigner.sign(mapOf("local_id" to "0"), nowSeconds = 1_700_000_000L)
        val signed2 = BilibiliAppSigner.sign(mapOf("local_id" to "0"), nowSeconds = 1_700_000_000L)
        assertEquals(signed1["sign"], signed2["sign"])
        assertEquals(32, signed1["sign"]?.length)

        val pending = BilibiliAppAuth.parsePollResponse(
            json.parseToJsonElement("""{"code":86039,"message":"二维码尚未确认"}""").jsonObject,
            nowEpochSeconds = 1_700_000_000L,
        )
        assertTrue(pending is BilibiliAppAuthPollResult.Pending)

        val expired = BilibiliAppAuth.parsePollResponse(
            json.parseToJsonElement("""{"code":86038,"message":"二维码已失效"}""").jsonObject,
            nowEpochSeconds = 1_700_000_000L,
        )
        assertTrue(expired is BilibiliAppAuthPollResult.Expired)

        val success = BilibiliAppAuth.parsePollResponse(
            json.parseToJsonElement(
                """
                {
                  "code": 0,
                  "data": {
                    "token_info": {
                      "mid": 123456,
                      "access_token": "acc_token_xyz",
                      "refresh_token": "ref_token_xyz",
                      "expires_in": 15552000
                    },
                    "cookie_info": {
                      "cookies": [
                        {"name": "SESSDATA", "value": "sess_val", "http_only": 1, "expires": 1715552000},
                        {"name": "bili_jct", "value": "csrf_val", "http_only": 0, "expires": 1715552000}
                      ],
                      "domains": [".bilibili.com"]
                    }
                  }
                }
                """.trimIndent(),
            ).jsonObject,
            nowEpochSeconds = 1_700_000_000L,
        ) as BilibiliAppAuthPollResult.Success

        assertEquals("acc_token_xyz", success.session.accessKey)
        assertEquals("ref_token_xyz", success.session.refreshToken)
        assertEquals(123456L, success.session.mid)
        assertEquals(2, success.webCookies.size)
        assertEquals("SESSDATA", success.webCookies[0].name)
        assertTrue(success.webCookies[0].httpOnly)
    }
}
