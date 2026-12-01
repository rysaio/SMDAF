package com.smdaf.app.data.ai

import com.smdaf.app.domain.DiscussionComment
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiCommentSummarizerTest {
    @Test
    fun `missing configuration does not send request`() = runTest {
        var requests = 0
        val summarizer = summarizer(
            config = AiServiceConfig("", "", null),
            client = stubClient { _, _ -> requests += 1 },
        )

        val error = runCatching {
            summarizer.summarize("视频", listOf(comment("有效信息")), "")
        }.exceptionOrNull()

        assertEquals(0, requests)
        assertEquals("请先在设置中配置 OpenAI 兼容的 AI 服务", error?.message)
    }

    @Test
    fun `empty comments do not send request`() = runTest {
        var requests = 0
        val summarizer = summarizer(
            config = configured(),
            client = stubClient { _, _ -> requests += 1 },
        )

        val error = runCatching {
            summarizer.summarize("视频", emptyList(), "")
        }.exceptionOrNull()

        assertEquals(0, requests)
        assertEquals("筛选后没有可供提炼的评论", error?.message)
    }

    @Test
    fun `request contains selected comments and returns text content`() = runTest {
        var request: Request? = null
        var body: String? = null
        val summarizer = summarizer(
            config = configured(),
            client = stubClient(
                responseBody = """{"choices":[{"message":{"content":"  可用信息：曝光建议更稳妥  "}}]}""",
            ) { captured, capturedBody ->
                request = captured
                body = capturedBody
            },
        )

        val summary = summarizer.summarize(
            videoTitle = "曝光教程",
            comments = listOf(comment("使用手动模式时先降低高光")),
            focus = "拍摄参数",
        )

        assertEquals("https://api.example.invalid/v1/chat/completions", request?.url.toString())
        assertEquals("Bearer test-key-placeholder", request?.header("Authorization"))
        assertTrue(body.orEmpty().contains("\"model\":\"test-model\""))
        assertTrue(body.orEmpty().contains("使用手动模式时先降低高光"))
        assertTrue(body.orEmpty().contains("拍摄参数"))
        assertFalse(body.orEmpty().contains("没有传入的推广评论"))
        assertEquals("可用信息：曝光建议更稳妥", summary.text)
        assertEquals(1, summary.sourceCount)
        assertEquals("api.example.invalid", summary.providerLabel)
    }

    @Test
    fun `array content is joined into readable summary`() = runTest {
        val summarizer = summarizer(
            config = configured(),
            client = stubClient(
                responseBody = """
                {
                  "choices": [{
                    "message": {
                      "content": [
                        {"type": "text", "text": "第一段"},
                        {"type": "text", "text": "第二段"}
                      ]
                    }
                  }]
                }
                """.trimIndent(),
            ) { _, _ -> },
        )

        val summary = summarizer.summarize(
            "视频",
            listOf(comment("包含具体步骤")),
            "",
        )

        assertEquals("第一段\n第二段", summary.text)
    }

    @Test
    fun `http error exposes service message without api key`() = runTest {
        val summarizer = summarizer(
            config = configured(),
            client = stubClient(
                statusCode = 500,
                responseBody = """{"error":{"message":"配额不足"}}""",
            ) { _, _ -> },
        )

        val error = runCatching {
            summarizer.summarize("视频", listOf(comment("有效信息")), "")
        }.exceptionOrNull()

        assertEquals("AI 服务返回 HTTP 500：配额不足", error?.message)
        assertFalse(error?.message.orEmpty().contains("test-key-placeholder"))
    }

    @Test
    fun `malformed response returns stable error`() = runTest {
        val summarizer = summarizer(
            config = configured(),
            client = stubClient(
                responseBody = "not-json",
            ) { _, _ -> },
        )

        val error = runCatching {
            summarizer.summarize("视频", listOf(comment("有效信息")), "")
        }.exceptionOrNull()

        assertEquals("AI 服务没有返回可读内容", error?.message)
    }

    private fun summarizer(
        config: AiServiceConfig,
        client: OkHttpClient,
    ) = AiCommentSummarizer(
        configProvider = AiConfigProvider { config },
        client = client,
        json = Json,
    )

    private fun configured() = AiServiceConfig(
        endpoint = "https://api.example.invalid/v1",
        model = "test-model",
        apiKey = "test-key-placeholder",
    )

    private fun comment(text: String) = DiscussionComment(
        id = 1,
        author = "用户",
        text = text,
        likeCount = 2,
        createdAtEpochSeconds = 0,
    )

    private fun stubClient(
        statusCode: Int = 200,
        responseBody: String,
        capture: (Request, String?) -> Unit,
    ): OkHttpClient {
        return OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                val buffer = Buffer()
                request.body?.writeTo(buffer)
                capture(request, buffer.readUtf8().ifBlank { null })
                Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(statusCode)
                    .message("stub")
                    .body(responseBody.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()
    }

    private fun stubClient(
        capture: (Request, String?) -> Unit,
    ): OkHttpClient = stubClient(
        responseBody = """{"choices":[{"message":{"content":"摘要"}}]}""",
        capture = capture,
    )
}
