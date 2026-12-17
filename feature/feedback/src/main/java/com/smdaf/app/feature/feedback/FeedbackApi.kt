package com.smdaf.app.feature.feedback

import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** 独立无 Cookie 的反馈提交客户端：只向固定接口 POST JSON，15 秒超时。 */
class FeedbackApi(
    private val client: OkHttpClient = OkHttpClient.Builder().callTimeout(15, TimeUnit.SECONDS).build(),
    private val endpoint: String = ENDPOINT,
) {
    private val json = Json

    suspend fun submit(draft: FeedbackDraft, auto: FeedbackAutoInfo): FeedbackResult = withContext(Dispatchers.IO) {
        val content = draft.content.trim()
        if (content.isEmpty() || content.length > MAX_CONTENT_CHARS) {
            return@withContext FeedbackResult.Failure("反馈内容需为 1–4000 个字符，请修改后重试")
        }
        val raw = buildJsonObject {
            put("type", draft.type.takeIf { it == "bug" || it == "suggestion" } ?: "other")
            put("category", draft.category)
            put("subcategory", draft.subcategory)
            put("content", content)
            put("contact", draft.contact?.trim()?.ifEmpty { null })
            put("appVersion", auto.appVersion)
            put("device", auto.device)
            put("platform", auto.platform)
            put("clientId", auto.clientId)
            put("extra", JsonNull)
        }.toString()
        if (raw.length > 16000) return@withContext FeedbackResult.Failure("反馈内容过长，请精简后重试")
        val request = Request.Builder().url(endpoint)
            .post(raw.toByteArray(Charsets.UTF_8).toRequestBody("application/json".toMediaType())).build()
        try {
            client.newCall(request).execute().use { parseResponse(it.code, it.body?.string().orEmpty()) }
        } catch (_: InterruptedIOException) {
            FeedbackResult.Failure("请求超时，请检查网络后重试")
        } catch (_: IOException) {
            FeedbackResult.Failure("网络连接失败，请检查网络后重试")
        }
    }

    private fun parseResponse(code: Int, body: String): FeedbackResult {
        val obj = runCatching { json.parseToJsonElement(body) }.getOrNull() as? JsonObject
        val ok = (obj?.get("ok") as? JsonPrimitive)?.booleanOrNull == true
        if (code == 201 && ok) return FeedbackResult.Success((obj["id"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull())
        val error = (obj?.get("error") as? JsonPrimitive)?.contentOrNull
        val message = when (error) {
            "content must be 1-4000 chars" -> "反馈内容需为 1–4000 个字符，请修改后重试"
            "too large", "extra too large" -> "反馈内容过长，请精简后重试"
            else -> if (code >= 500 || error == "not found") "反馈服务暂时不可用，请稍后重试" else "提交失败，请检查网络后重试"
        }
        return FeedbackResult.Failure(message)
    }

    companion object {
        const val ENDPOINT = "https://smdaf-feedback-api.tyhansyu.workers.dev/feedback"
    }
}
