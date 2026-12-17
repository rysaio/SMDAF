package com.smdaf.app.feature.feedback

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class FeedbackApiTest {
    private val auto = FeedbackAutoInfo("1.2.0", "Xiaomi 14", "android", "installation-uuid")
    private val draft = FeedbackDraft("bug", "general", "ui", "  点击反馈按钮没有反应  ", " user@example.com ")

    private fun apiReturning(code: Int, body: String, onRequest: (Request) -> Unit = {}) = FeedbackApi(
        OkHttpClient.Builder().addInterceptor { chain ->
            onRequest(chain.request())
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(code).message("test")
                .body(body.toResponseBody("application/json".toMediaType())).build()
        }.build(),
    )

    private fun Request.bodyJson(): JsonObject = Buffer().also { body!!.writeTo(it) }.readUtf8().let {
        Json.parseToJsonElement(it) as JsonObject
    }

    @Test
    fun `submit posts contract json without auth or cookies`() = runBlocking {
        var request: Request? = null
        val result = apiReturning(201, "{\"ok\":true,\"id\":123}") { request = it }.submit(draft, auto)

        assertEquals(FeedbackResult.Success(123), result)
        val sent = checkNotNull(request)
        assertEquals("POST", sent.method)
        assertEquals("https://smdaf-feedback-api.tyhansyu.workers.dev/feedback", sent.url.toString())
        assertEquals("application/json", sent.body?.contentType().toString())
        assertNull(sent.header("Authorization"))
        assertNull(sent.header("Cookie"))
        val payload = sent.bodyJson()
        val keys = listOf("type", "category", "subcategory", "content", "contact", "appVersion", "device", "platform", "clientId")
        assertEquals(keys + "extra", payload.keys.toList())
        assertEquals(
            listOf("bug", "general", "ui", "点击反馈按钮没有反应", "user@example.com", "1.2.0", "Xiaomi 14", "android", "installation-uuid"),
            keys.map { payload[it]?.jsonPrimitive?.contentOrNull },
        )
        assertEquals(JsonNull, payload["extra"])
    }

    @Test
    fun `optional fields are null and unknown type saves as other`() = runBlocking {
        var request: Request? = null
        val result = apiReturning(201, "{\"ok\":true,\"id\":7}") { request = it }
            .submit(draft.copy(type = "unknown", category = null, subcategory = null, contact = "  "), auto)
        assertEquals(FeedbackResult.Success(7), result)
        val payload = request!!.bodyJson()
        assertEquals("other", payload["type"]?.jsonPrimitive?.contentOrNull)
        assertEquals(listOf(JsonNull, JsonNull, JsonNull), listOf("category", "subcategory", "contact").map { payload[it] })
    }

    @Test
    fun `only http 201 with ok true succeeds`() = runBlocking {
        assertEquals(FeedbackResult.Success(123), apiReturning(201, "{\"ok\":true,\"id\":123}").submit(draft, auto))
        listOf(
            201 to "{\"ok\":false}", 200 to "{\"ok\":true,\"id\":1}", 201 to "<html>not json</html>",
            500 to "{\"error\":\"boom\"}", 413 to "{\"error\":\"too large\"}", 400 to "{\"error\":\"content must be 1-4000 chars\"}",
        ).forEach { (code, body) -> assertTrue(apiReturning(code, body).submit(draft, auto) is FeedbackResult.Failure) }
    }

    @Test
    fun `blank oversized and overlong content are rejected before network`() = runBlocking {
        var called = false
        val api = FeedbackApi(OkHttpClient.Builder().addInterceptor { called = true; error("network") }.build())
        assertTrue(api.submit(draft.copy(content = "   "), auto) is FeedbackResult.Failure)
        assertTrue(api.submit(draft.copy(content = "a".repeat(4001)), auto) is FeedbackResult.Failure)
        assertTrue(api.submit(draft.copy(content = "\u0001".repeat(4000)), auto) is FeedbackResult.Failure)
        assertFalse(called)
    }
}
