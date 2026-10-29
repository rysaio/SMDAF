package com.smdaf.app.data.bilibili

import com.smdaf.app.domain.DiscussionComment
import com.smdaf.app.domain.FeedPage
import com.smdaf.app.domain.SearchVideo
import com.smdaf.app.domain.VideoDetail
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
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
        mapNav(payload["data"]?.jsonObject ?: JsonObject(emptyMap()))
    }

    suspend fun searchVideos(query: String, page: Int = 1): SearchData =
        withContext(Dispatchers.IO) {
            val data = getDataObject(
                "x/web-interface/search/type",
                mapOf(
                    "search_type" to "video",
                    "keyword" to query.trim(),
                    "page" to page.toString(),
                ),
            )
            mapSearch(data, page)
        }

    suspend fun search(query: String, page: Int = 1): List<SearchVideo> =
        searchVideos(query, page).result.map { dto ->
            SearchVideo(
                bvid = dto.bvid,
                title = dto.title,
                creatorName = dto.author,
                creatorId = dto.mid,
                coverUrl = dto.pic,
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
        mapFollowingFeed(data)
    }

    suspend fun videoDetail(bvid: String): VideoDetail = withContext(Dispatchers.IO) {
        val data = getDataObject(
            "x/web-interface/view",
            mapOf("bvid" to bvid),
        )
        mapVideoView(data)
    }

    suspend fun playUrl(bvid: String, cid: Long): JsonObject = withContext(Dispatchers.IO) {
        getDataObject(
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
        val data = getDataObject(
            "x/v2/reply",
            mapOf(
                "type" to "1",
                "oid" to aid.toString(),
                "sort" to "2",
                "pn" to page.toString(),
                "ps" to pageSize.toString(),
            ),
        )
        mapReplies(data)
    }

    private suspend fun getDataObject(
        path: String,
        query: Map<String, String> = emptyMap(),
    ): JsonObject = withContext(Dispatchers.IO) {
        val root = execute(path, query, requireSuccess = true)
        root["data"] as? JsonObject
            ?: throw BilibiliApiException("接口没有返回数据")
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

    companion object {
        const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/122.0 Mobile Safari/537.36"
    }
}

