package com.smdaf.app.data.sponsorblock

import com.smdaf.app.data.bilibili.TtlLruCache
import com.smdaf.app.domain.SponsorBlockCategory
import com.smdaf.app.domain.SponsorSegment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit
import kotlin.math.roundToLong

/**
 * 独立第三方空降助手（BilibiliSponsorBlock / bsbsb.top）众包片段查询客户端：
 * - 使用独立无 Cookie 的 `OkHttpClient`，确保不会向第三方接口透传 B 站登录态或 Cookie；
 * - 仅在用户主动开启「空降助手」开关后调用；任何超时、404 或解析异常均静默降级为空列表，绝不阻塞视频播放。
 */
class SponsorBlockClient(
    private val json: Json,
    private val client: OkHttpClient = defaultCookielessClient(),
    private val baseUrl: String = DEFAULT_BASE_URL,
    nowMs: () -> Long = System::currentTimeMillis,
) {
    private val cache = TtlLruCache<Pair<String, Long>, List<SponsorSegment>>(
        maxEntries = MAX_CACHE_ENTRIES,
        nowMs = nowMs,
    )

    suspend fun fetchSegments(bvid: String, cid: Long): List<SponsorSegment> = withContext(Dispatchers.IO) {
        val cleanBvid = bvid.trim()
        if (cleanBvid.isEmpty()) return@withContext emptyList()
        val cacheKey = cleanBvid to cid.coerceAtLeast(0L)
        cache.get(cacheKey)?.let { return@withContext it }

        val urlBuilder = baseUrl.toHttpUrl().newBuilder()
            .addPathSegments("api/skipSegments")
            .addQueryParameter("videoID", cleanBvid)
            .addQueryParameter("categories", DEFAULT_CATEGORIES_JSON)
        if (cid > 0L) {
            urlBuilder.addQueryParameter("cid", cid.toString())
        }
        val request = Request.Builder()
            .url(urlBuilder.build())
            .header("Accept", "application/json")
            .header("User-Agent", "SMDAF-Android")
            .build()

        try {
            client.newCall(request).execute().use { response ->
                when (response.code) {
                    200 -> {
                        val body = response.body?.string().orEmpty()
                        val parsed = parseSponsorSegments(body, json)
                        cache.put(cacheKey, parsed, CACHE_TTL_MS)
                        parsed
                    }
                    404 -> {
                        cache.put(cacheKey, emptyList(), CACHE_TTL_MS)
                        emptyList()
                    }
                    else -> emptyList()
                }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun clearCache() {
        cache.clear()
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://bsbsb.top/"
        private const val DEFAULT_CATEGORIES_JSON =
            """["sponsor","selfpromo","interaction","intro","outro"]"""
        private const val MAX_CACHE_ENTRIES = 64
        private const val CACHE_TTL_MS = 5 * 60_000L

        private fun defaultCookielessClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .callTimeout(8, TimeUnit.SECONDS)
            .build()
    }
}

/** 解析 BilibiliSponsorBlock `skipSegments` JSON 数组，过滤无效区间与非 `skip` 动作并按起点排序。 */
internal fun parseSponsorSegments(
    rawJson: String,
    json: Json = Json { ignoreUnknownKeys = true; isLenient = true },
): List<SponsorSegment> {
    if (rawJson.isBlank()) return emptyList()
    val array = runCatching { json.parseToJsonElement(rawJson) as? JsonArray }.getOrNull()
        ?: return emptyList()
    return array.mapNotNull { element ->
        val obj = element as? JsonObject ?: return@mapNotNull null
        val actionType = obj["actionType"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().ifBlank { "skip" }
        if (!actionType.equals("skip", ignoreCase = true)) return@mapNotNull null
        val seg = obj["segment"] as? JsonArray ?: return@mapNotNull null
        if (seg.size < 2) return@mapNotNull null
        val startSec = seg[0].jsonPrimitive.doubleOrNull ?: return@mapNotNull null
        val endSec = seg[1].jsonPrimitive.doubleOrNull ?: return@mapNotNull null
        if (!startSec.isFinite() || !endSec.isFinite() || startSec < 0.0 || endSec <= startSec) {
            return@mapNotNull null
        }
        val startMs = (startSec * 1_000.0).roundToLong().coerceAtLeast(0L)
        val endMs = (endSec * 1_000.0).roundToLong()
        if (endMs - startMs < MIN_SEGMENT_DURATION_MS) return@mapNotNull null
        val uuid = obj["UUID"]?.jsonPrimitive?.contentOrNull?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: "${startMs}_${endMs}_${obj["category"]?.jsonPrimitive?.contentOrNull.orEmpty()}"
        val category = SponsorBlockCategory.fromApiName(
            obj["category"]?.jsonPrimitive?.contentOrNull.orEmpty(),
        )
        SponsorSegment(
            uuid = uuid,
            startMs = startMs,
            endMs = endMs,
            category = category,
            actionType = actionType,
        )
    }.distinctBy { it.uuid }.sortedBy { it.startMs }
}

private const val MIN_SEGMENT_DURATION_MS = 500L
