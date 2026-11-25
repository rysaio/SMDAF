package com.smdaf.app.data.bilibili

import java.io.IOException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** B 站网络协议归口测试：API 错误域映射与 WBI 参数签名缓存。 */
class BilibiliProtocolTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `login required response has dedicated error`() = runTest {
        val api = apiReturning(
            """{"code":-101,"message":"账号未登录","data":null}""",
        )

        val error = runCatching { api.followingFeed() }.exceptionOrNull()

        assertTrue(error is LoginRequiredException)
    }

    @Test
    fun `http failure exposes status`() = runTest {
        val api = apiReturning("{}", status = 503)

        val error = runCatching { api.followingFeed() }.exceptionOrNull()

        assertTrue(error is BilibiliApiException)
        assertEquals("哔哩哔哩接口返回 HTTP 503", (error as BilibiliApiException).message)
    }

    @Test
    fun `malformed response exposes parse error`() = runTest {
        val api = apiReturning("not-json")

        val error = runCatching { api.followingFeed() }.exceptionOrNull()

        assertTrue(error is BilibiliApiException)
        assertEquals("无法解析哔哩哔哩响应", (error as BilibiliApiException).message)
    }

    @Test
    fun `io failure exposes network error`() = runTest {
        val api = apiFailing(IOException("offline"))

        val error = runCatching { api.followingFeed() }.exceptionOrNull()

        assertTrue(error is BilibiliApiException)
        assertEquals("网络连接失败，请稍后重试", (error as BilibiliApiException).message)
    }

    @Test
    fun `extracts wbi keys from hdslb image urls`() {
        val img = WbiSigner.extractKeyFromUrl("https://i0.hdslb.com/bfs/wbi/7cd084941338484aae1ad9425b84077c.png")
        val sub = WbiSigner.extractKeyFromUrl("https://i0.hdslb.com/bfs/wbi/4932caff0ff746eab6f01bf08b70ac45.png")

        assertEquals("7cd084941338484aae1ad9425b84077c", img)
        assertEquals("4932caff0ff746eab6f01bf08b70ac45", sub)
        assertEquals("ea1db124af3c7062474693fa704f4ff8", WbiSigner.mixinKey(img, sub))
    }

    @Test
    fun `signs sorted query parameters filters special characters and appends w_rid`() {
        val signer = WbiSigner(nowEpochSeconds = { 1700000000L })
        val keys = WbiKeys(
            imgKey = "7cd084941338484aae1ad9425b84077c",
            subKey = "4932caff0ff746eab6f01bf08b70ac45",
            fetchedAtEpochSeconds = 1700000000L,
        )

        val signed = signer.sign(
            params = mapOf("z_key" to "val!()*'", "a_key" to "hello world"),
            keys = keys,
        )

        assertEquals("1700000000", signed["wts"])
        assertEquals("val", signed["z_key"])
        assertEquals("hello world", signed["a_key"])
        assertFalse(signed["w_rid"].isNullOrBlank())
        assertEquals(32, signed["w_rid"]?.length)

        val repeated = signer.sign(
            params = mapOf("a_key" to "hello world", "z_key" to "val"),
            keys = keys,
        )
        assertEquals(signed["w_rid"], repeated["w_rid"])
    }

    @Test
    fun `cached wbi keys expire after ttl`() {
        var now = 1_000L
        val signer = WbiSigner(ttlSeconds = 60L, nowEpochSeconds = { now })
        val nav = NavData(
            wbiImgUrl = "https://i0.hdslb.com/bfs/wbi/7cd084941338484aae1ad9425b84077c.png",
            wbiSubUrl = "https://i0.hdslb.com/bfs/wbi/4932caff0ff746eab6f01bf08b70ac45.png",
        )

        assertNotNull(signer.updateFromNav(nav))
        assertNotNull(signer.currentKeysOrNull())

        now = 1_061L
        assertNull(signer.currentKeysOrNull())
    }

    @Test
    fun `video detail caches within ttl and clears on session reset`() = runTest {
        var now = 10_000L
        var networkCalls = 0
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                networkCalls += 1
                val body = """
                    {
                      "code": 0,
                      "data": {
                        "bvid": "BV1DETAIL",
                        "aid": 100,
                        "cid": 200,
                        "title": "缓存测试 #$networkCalls",
                        "desc": "",
                        "pic": "",
                        "pubdate": 0,
                        "duration": 90,
                        "owner": {"mid": 1, "name": "作者", "face": ""}
                      }
                    }
                """.trimIndent()
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()
        val api = BilibiliApi(client, json, nowMs = { now })

        val first = api.videoDetail("BV1DETAIL")
        val second = api.videoDetail("BV1DETAIL")
        assertEquals(1, networkCalls)
        assertEquals(first, second)

        api.clearSessionHints()
        val third = api.videoDetail("BV1DETAIL")
        assertEquals(2, networkCalls)
        assertEquals("缓存测试 #2", third.title)

        now += 6 * 60_000L
        val fourth = api.videoDetail("BV1DETAIL")
        assertEquals(3, networkCalls)
        assertEquals("缓存测试 #3", fourth.title)
    }

    private fun apiReturning(body: String, status: Int = 200): BilibiliApi {
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(status)
                    .message("Test")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()
        return BilibiliApi(client, json)
    }

    private fun apiFailing(error: IOException): BilibiliApi {
        val client = OkHttpClient.Builder()
            .addInterceptor { throw error }
            .build()
        return BilibiliApi(client, json)
    }
}
