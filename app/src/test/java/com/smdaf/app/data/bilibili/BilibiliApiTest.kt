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
import org.junit.Assert.assertTrue
import org.junit.Test

class BilibiliApiTest {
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
