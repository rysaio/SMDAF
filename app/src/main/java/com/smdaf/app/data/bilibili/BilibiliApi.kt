package com.smdaf.app.data.bilibili

import com.smdaf.app.domain.DiscussionComment
import com.smdaf.app.domain.FeedPage
import com.smdaf.app.domain.SearchVideo
import com.smdaf.app.domain.SubscriptionVideo
import com.smdaf.app.domain.VideoDetail
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

class BilibiliApi(
    private val client: OkHttpClient,
    private val json: Json,
) {
    suspend fun nav(): NavData = withContext(Dispatchers.IO) {
        val payload = execute("x/web-interface/nav")
        val data = payload["data"]?.jsonObject ?: JsonObject(emptyMap())
        NavData(
            isLogin = data["isLogin"]?.jsonPrimitive?.booleanOrNull ?: false,
            uname = data["uname"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            mid = data["mid"]?.jsonPrimitive?.longOrNull ?: 0L,
            face = data["face"]?.jsonPrimitive?.contentOrNull.orEmpty(),
        )
    }

    suspend fun searchVideos(query: String, page: Int = 1): SearchData =
        withContext(Dispatchers.IO) {
            val data = getData<JsonObject>(
                "x/web-interface/search/type",
                mapOf(
                    "search_type" to "video",
                    "keyword" to query.trim(),
                    "page" to page.toString(),
                ),
            )
            val items = data["result"]?.jsonArray.orEmpty().mapNotNull(::mapSearchItem)
            SearchData(
                result = items.map { item ->
                    SearchItemDto(
                        type = "video",
                        aid = 0,
                        bvid = item.bvid,
                        title = item.title,
                        author = item.creatorName,
                        mid = item.creatorId,
                        pic = item.coverUrl,
                        duration = item.durationText,
                        pubdate = item.publishedAtEpochSeconds,
                        play = item.viewCount,
                    )
                },
                page = data["page"]?.jsonPrimitive?.intOrNull ?: page,
                numberOfPages = data["numPages"]?.jsonPrimitive?.intOrNull ?: 1,
                numberOfResults = data["numResults"]?.jsonPrimitive?.intOrNull ?: items.size,
            )
        }

    suspend fun search(query: String, page: Int = 1): List<SearchVideo> =
        searchVideos(query, page).result.map { dto ->
            SearchVideo(
                bvid = dto.bvid,
                title = dto.title,
                creatorName = dto.author,
                creatorId = dto.mid,
                coverUrl = normalizeUrl(dto.pic),
                durationText = dto.duration,
                publishedAtEpochSeconds = dto.pubdate,
                viewCount = dto.play,
            )
        }

    suspend fun followingFeed(page: Int = 1): FeedPage = withContext(Dispatchers.IO) {
        val root = execute(
            "x/polymer/web-dynamic/v1/feed/all",
            mapOf(
                "type" to "video",
                "page" to page.toString(),
            ),
            requireSuccess = true,
        )
        val data = root["data"]?.jsonObject ?: JsonObject(emptyMap())
        val items = (data["items"] ?: data["cards"])
            ?.takeIf { it is JsonArray }
            ?.jsonArray
            .orEmpty()
        val videos = items.mapNotNull(::mapDynamicVideo).distinctBy { it.bvid }

        FeedPage(
            videos = videos,
            hasMore = data["has_more"]?.jsonPrimitive?.booleanOrNull ?: false,
            nextOffset = data["offset"]?.jsonPrimitive?.contentOrNull.orEmpty(),
        )
    }

    suspend fun videoDetail(bvid: String): VideoDetail = withContext(Dispatchers.IO) {
        val data = getData<VideoViewData>(
            "x/web-interface/view",
            mapOf("bvid" to bvid),
        )
        VideoDetail(
            bvid = data.bvid,
            aid = data.aid,
            cid = data.cid,
            title = data.title,
            description = data.desc,
            creatorName = data.owner.name,
            creatorId = data.owner.mid,
            creatorAvatar = normalizeUrl(data.owner.face),
            publishedAtEpochSeconds = data.pubdate,
            durationSeconds = data.duration,
            coverUrl = normalizeUrl(data.pic),
        )
    }

    suspend fun playUrl(bvid: String, cid: Long): JsonObject = withContext(Dispatchers.IO) {
        getData(
            "x/player/playurl",
            mapOf(
                "bvid" to bvid,
                "cid" to cid.toString(),
                "qn" to "64",
                "fnver" to "0",
                "fnval" to "4048",
                "fourk" to "1",
            ),
        )
    }

    suspend fun comments(
        aid: Long,
        page: Int = 1,
        pageSize: Int = 20,
    ): List<DiscussionComment> = withContext(Dispatchers.IO) {
        val data = getData<ReplyData>(
            "x/v2/reply",
            mapOf(
                "type" to "1",
                "oid" to aid.toString(),
                "sort" to "2",
                "pn" to page.toString(),
                "ps" to pageSize.toString(),
            ),
        )
        data.replies.orEmpty().map { reply ->
            DiscussionComment(
                id = reply.rpid,
                author = reply.member.uname,
                text = reply.content.message,
                likeCount = reply.like,
                createdAtEpochSeconds = reply.ctime,
            )
        }
    }

    private suspend inline fun <reified T> getData(
        path: String,
        query: Map<String, String> = emptyMap(),
    ): T = withContext(Dispatchers.IO) {
        val root = execute(path, query, requireSuccess = true)
        val data = root["data"]
            ?: throw BilibiliApiException("接口没有返回数据")
        json.decodeFromJsonElement<T>(data)
    }

    private fun execute(
        path: String,
        query: Map<String, String> = emptyMap(),
        requireSuccess: Boolean = false,
    ): JsonObject {
        val url = HttpUrl.Builder()
            .scheme("https")
            .host("api.bilibili.com")
            .addPathSegments(path)
            .apply { query.forEach { (key, value) -> addQueryParameter(key, value) } }
            .build()
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Referer", "https://www.bilibili.com/")
            .header("Accept", "application/json")
            .build()

        val body = try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw BilibiliApiException("哔哩哔哩接口返回 HTTP ${response.code}")
                }
                response.body?.string().orEmpty()
            }
        } catch (error: IOException) {
            throw BilibiliApiException("网络连接失败，请稍后重试", cause = error)
        }

        val root = try {
            json.parseToJsonElement(body).jsonObject
        } catch (error: Exception) {
            throw BilibiliApiException("无法解析哔哩哔哩响应", cause = error)
        }
        val code = root["code"]?.jsonPrimitive?.intOrNull ?: -1
        if (requireSuccess && code != 0) {
            if (code == -101) throw LoginRequiredException()
            val message = root["message"]?.jsonPrimitive?.contentOrNull.orEmpty()
            throw BilibiliApiException(
                message.ifBlank { "哔哩哔哩接口错误（$code）" },
                code,
            )
        }
        return root
    }

    private fun mapSearchItem(element: JsonElement): SearchVideo? {
        val item = element as? JsonObject ?: return null
        val bvid = item.string("bvid")
        if (bvid.isBlank()) return null
        if (item.int("is_union_video") == 1) return null
        return SearchVideo(
            bvid = bvid,
            title = cleanHtml(item.string("title")),
            creatorName = item.string("author"),
            creatorId = item.long("mid"),
            coverUrl = normalizeUrl(item.string("pic")),
            durationText = item.string("duration"),
            publishedAtEpochSeconds = item.long("pubdate"),
            viewCount = item.long("play"),
        )
    }

    private fun mapDynamicVideo(element: JsonElement): SubscriptionVideo? {
        val item = element as? JsonObject ?: return null
        val modules = item.obj("modules")
        val author = modules?.obj("module_author")
            ?: item.obj("module_author")
        val dynamic = modules?.obj("module_dynamic")
        val archive = dynamic?.obj("major")?.obj("archive")
            ?: item.obj("major")?.obj("archive")
        val bvid = archive?.string("bvid").orEmpty()
        if (bvid.isBlank()) return null

        return SubscriptionVideo(
            bvid = bvid,
            title = archive?.string("title").orEmpty().ifBlank { "未命名视频" },
            creatorName = author?.string("name").orEmpty(),
            creatorId = author?.long("mid") ?: 0L,
            coverUrl = normalizeUrl(archive?.string("cover").orEmpty()),
            publishedAtEpochSeconds = author?.long("pub_ts") ?: 0L,
            durationText = archive?.string("duration_text").orEmpty(),
        )
    }

    private fun JsonObject.string(key: String): String =
        this[key]?.jsonPrimitive?.contentOrNull.orEmpty()

    private fun JsonObject.long(key: String): Long =
        this[key]?.jsonPrimitive?.longOrNull ?: 0L

    private fun JsonObject.int(key: String): Int =
        this[key]?.jsonPrimitive?.intOrNull ?: 0

    private fun JsonObject.obj(key: String): JsonObject? =
        this[key] as? JsonObject

    private fun JsonElement.jsonArrayOrEmpty(): JsonArray = this as? JsonArray ?: JsonArray(emptyList())

    private fun JsonElement?.jsonArray(): JsonArray = this?.jsonArrayOrEmpty() ?: JsonArray(emptyList())

    private fun cleanHtml(input: String): String =
        input
            .replace(Regex("<[^>]+>"), "")
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")

    private fun normalizeUrl(value: String): String = when {
        value.startsWith("//") -> "https:$value"
        value.startsWith("http://") -> value.replaceFirst("http://", "https://")
        else -> value
    }

    companion object {
        const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/122.0 Mobile Safari/537.36"
    }
}

