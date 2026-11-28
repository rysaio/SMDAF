package com.smdaf.app.data.bilibili

import com.smdaf.app.domain.AuthorCollectionsPage
import com.smdaf.app.domain.AuthorDynamicsPage
import com.smdaf.app.domain.AuthorProfile
import com.smdaf.app.domain.AuthorVideosPage
import com.smdaf.app.domain.DiscussionComment
import com.smdaf.app.domain.FeedPage
import com.smdaf.app.domain.FollowedCreator
import com.smdaf.app.domain.FollowingsPage
import com.smdaf.app.domain.PlaylistItem
import com.smdaf.app.domain.RecallSource
import com.smdaf.app.domain.RecommendationCandidate
import com.smdaf.app.domain.SearchCreator
import com.smdaf.app.domain.SearchVideo
import com.smdaf.app.domain.VideoDetail
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Cookie
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

class BilibiliApi(
    private val client: OkHttpClient,
    private val json: Json,
    private val wbiSigner: WbiSigner = WbiSigner(),
    nowMs: () -> Long = System::currentTimeMillis,
) {
    @Volatile
    private var buvidChecked = false
    private val videoDetailCache = TtlLruCache<String, VideoDetail>(
        maxEntries = VIDEO_DETAIL_CACHE_MAX_ENTRIES,
        nowMs = nowMs,
    )

    fun clearSessionHints() {
        wbiSigner.clear()
        buvidChecked = false
        videoDetailCache.clear()
    }

    fun hasSessionCookie(): Boolean = runCatching {
        client.cookieJar.loadForRequest(BILIBILI_API_BASE)
            .any { it.name == "SESSDATA" && it.value.isNotBlank() }
    }.getOrDefault(false)

    suspend fun nav(): NavData = withContext(Dispatchers.IO) {
        val payload = execute("x/web-interface/nav")
        mapNav(payload["data"]?.jsonObject ?: JsonObject(emptyMap())).also { navData ->
            wbiSigner.updateFromNav(navData)
        }
    }

    suspend fun searchVideos(query: String, page: Int = 1): SearchData =
        withContext(Dispatchers.IO) {
            val data = getSignedDataObject(
                path = "x/web-interface/search/type",
                query = mapOf(
                    "search_type" to "video",
                    "keyword" to query.trim(),
                    "page" to page.toString(),
                ),
                referer = "https://search.bilibili.com/",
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
                creatorAvatar = dto.upic,
            )
        }

    suspend fun searchCreators(query: String, page: Int = 1): List<SearchCreator> =
        withContext(Dispatchers.IO) {
            val data = getSignedDataObject(
                path = "x/web-interface/search/type",
                query = mapOf(
                    "search_type" to "bili_user",
                    "keyword" to query.trim(),
                    "page" to page.toString(),
                ),
                referer = "https://search.bilibili.com/",
            )
            mapSearchCreators(data)
        }

    suspend fun authorProfile(mid: Long): AuthorProfile = withContext(Dispatchers.IO) {
        val referer = "https://space.bilibili.com/$mid/"
        val infoData = getSignedDataObject(
            path = "x/space/wbi/acc/info",
            query = mapOf("mid" to mid.toString()),
            referer = referer,
        )
        val statData = runCatching {
            getDataObject(
                path = "x/relation/stat",
                query = mapOf("vmid" to mid.toString()),
                referer = referer,
            )
        }.getOrNull()
        mapAuthorProfile(infoData, statData)
    }

    suspend fun authorVideos(
        mid: Long,
        page: Int = 1,
        pageSize: Int = 20,
        cachedProfile: AuthorProfile? = null,
    ): AuthorVideosPage = withContext(Dispatchers.IO) {
        val referer = "https://space.bilibili.com/$mid/"
        val profile = cachedProfile ?: runCatching { authorProfile(mid) }.getOrElse {
            AuthorProfile(mid = mid, name = "UP 主", avatarUrl = "", sign = "")
        }
        val data = getSignedDataObject(
            path = "x/space/wbi/arc/search",
            query = mapOf(
                "mid" to mid.toString(),
                "pn" to page.toString(),
                "ps" to pageSize.toString(),
                "order" to "pubdate",
            ),
            referer = referer,
        )
        mapAuthorVideos(data, profile)
    }

    suspend fun authorDynamics(
        mid: Long,
        offset: String = "",
    ): AuthorDynamicsPage = withContext(Dispatchers.IO) {
        val query = buildMap {
            put("host_mid", mid.toString())
            put("features", "itemOpusStyle,listOnlyfans,opusBigPic,onlyfansVote")
            if (offset.isNotBlank()) put("offset", offset)
        }
        val data = getSignedDataObject(
            path = "x/polymer/web-dynamic/v1/feed/space",
            query = query,
            referer = "https://space.bilibili.com/$mid/dynamic",
        )
        mapAuthorDynamics(data)
    }

    suspend fun authorCollections(
        mid: Long,
        page: Int = 1,
        pageSize: Int = 20,
        creatorName: String = "",
    ): AuthorCollectionsPage = withContext(Dispatchers.IO) {
        val data = getSignedDataObject(
            path = "x/polymer/web-space/seasons_series_list",
            query = mapOf(
                "mid" to mid.toString(),
                "page_num" to page.toString(),
                "page_size" to pageSize.toString(),
            ),
            referer = "https://space.bilibili.com/$mid/lists",
        )
        mapAuthorCollections(data, fallbackMid = mid, creatorName = creatorName)
    }

    suspend fun seasonVideos(
        mid: Long,
        seasonId: Long,
        page: Int = 1,
        pageSize: Int = 30,
        creatorName: String = "",
    ): List<PlaylistItem> = withContext(Dispatchers.IO) {
        val data = getSignedDataObject(
            path = "x/polymer/web-space/seasons_archives_list",
            query = mapOf(
                "mid" to mid.toString(),
                "season_id" to seasonId.toString(),
                "sort_reverse" to "false",
                "page_num" to page.toString(),
                "page_size" to pageSize.toString(),
            ),
            referer = "https://space.bilibili.com/$mid/lists/$seasonId?type=season",
        )
        mapCollectionArchives(data, creatorName = creatorName, creatorMid = mid)
    }

    suspend fun seriesVideos(
        mid: Long,
        seriesId: Long,
        page: Int = 1,
        pageSize: Int = 30,
        creatorName: String = "",
    ): List<PlaylistItem> = withContext(Dispatchers.IO) {
        val data = getDataObject(
            path = "x/series/archives",
            query = mapOf(
                "mid" to mid.toString(),
                "series_id" to seriesId.toString(),
                "only_normal" to "true",
                "sort" to "desc",
                "pn" to page.toString(),
                "ps" to pageSize.toString(),
            ),
            referer = "https://space.bilibili.com/$mid/lists/$seriesId?type=series",
        )
        mapCollectionArchives(data, creatorName = creatorName, creatorMid = mid)
    }

    suspend fun relatedVideos(bvid: String): List<RecommendationCandidate> = withContext(Dispatchers.IO) {
        val data = getDataArray(
            path = "x/web-interface/archive/related",
            query = mapOf("bvid" to bvid.trim()),
            referer = "https://www.bilibili.com/video/${bvid.trim()}/",
        )
        mapRelatedVideos(data)
    }

    suspend fun videoTags(bvid: String): List<String> = withContext(Dispatchers.IO) {
        val data = getDataArray(
            path = "x/tag/archive/tags",
            query = mapOf("bvid" to bvid.trim()),
            referer = "https://www.bilibili.com/video/${bvid.trim()}/",
        )
        mapVideoTags(data)
    }

    suspend fun searchRecommendationCandidates(
        query: String,
        order: String = "totalrank",
        page: Int = 1,
        recallSource: RecallSource = RecallSource.TAG_SEARCH,
    ): List<RecommendationCandidate> = withContext(Dispatchers.IO) {
        val data = getSignedDataObject(
            path = "x/web-interface/search/type",
            query = mapOf(
                "search_type" to "video",
                "keyword" to query.trim(),
                "order" to order,
                "page" to page.toString(),
            ),
            referer = "https://search.bilibili.com/",
        )
        mapSearchRecommendationCandidates(data, recallSource = recallSource)
    }

    suspend fun relationFollowed(mid: Long): Boolean = withContext(Dispatchers.IO) {
        val data = getDataObject(
            path = "x/relation",
            query = mapOf("fid" to mid.toString()),
            referer = "https://space.bilibili.com/$mid/",
        )
        mapRelationFollowed(data)
    }

    suspend fun modifyRelation(mid: Long, follow: Boolean) = withContext(Dispatchers.IO) {
        val csrf = client.cookieJar.loadForRequest(BILIBILI_API_BASE)
            .firstOrNull { it.name == "bili_jct" && it.value.isNotBlank() }
            ?.value
            ?: throw LoginRequiredException("请先登录 B 站后再关注 UP 主")
        val form = FormBody.Builder()
            .add("fid", mid.toString())
            .add("act", if (follow) "1" else "2")
            .add("re_src", "11")
            .add("csrf", csrf)
            .build()
        val request = Request.Builder()
            .url("https://api.bilibili.com/x/relation/modify")
            .post(form)
            .header("User-Agent", USER_AGENT)
            .header("Origin", "https://www.bilibili.com")
            .header("Referer", "https://space.bilibili.com/$mid/")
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
        if (code != 0) {
            if (code == -101 || code == -111) {
                throw LoginRequiredException("登录状态已失效，请重新登录 B 站")
            }
            val message = root["message"]?.jsonPrimitive?.contentOrNull.orEmpty()
            throw BilibiliApiException(
                message.ifBlank { "关注操作失败（$code）" },
                code,
            )
        }
    }

    suspend fun followingFeed(page: Int = 1, offset: String = ""): FeedPage =
        withContext(Dispatchers.IO) {
            val query = buildMap {
                put("type", "video")
                put("page", page.toString())
                if (offset.isNotBlank()) put("offset", offset)
            }
            val root = execute(
                path = "x/polymer/web-dynamic/v1/feed/all",
                query = query,
                requireSuccess = true,
            )
            val data = root["data"]?.jsonObject ?: JsonObject(emptyMap())
            mapFollowingFeed(data)
        }

    suspend fun followings(
        vmid: Long,
        page: Int = 1,
        pageSize: Int = 50,
    ): FollowingsPage = withContext(Dispatchers.IO) {
        val data = getDataObject(
            path = "x/relation/followings",
            query = mapOf(
                "vmid" to vmid.toString(),
                "pn" to page.toString(),
                "ps" to pageSize.toString(),
            ),
            referer = "https://space.bilibili.com/$vmid/fans/follow",
        )
        mapFollowingsPage(data, page, pageSize)
    }

    suspend fun whispers(
        page: Int = 1,
        pageSize: Int = 50,
    ): List<FollowedCreator> = withContext(Dispatchers.IO) {
        val data = getDataObject(
            path = "x/relation/whispers",
            query = mapOf(
                "pn" to page.toString(),
                "ps" to pageSize.toString(),
            ),
            referer = "https://space.bilibili.com/",
        )
        mapFollowingsCreators(data)
    }

    suspend fun videoDetail(bvid: String): VideoDetail = withContext(Dispatchers.IO) {
        val key = bvid.trim()
        videoDetailCache.get(key)?.let { return@withContext it }
        val data = getDataObject(
            "x/web-interface/view",
            mapOf("bvid" to key),
        )
        mapVideoView(data).also { detail ->
            videoDetailCache.put(key, detail, VIDEO_DETAIL_CACHE_TTL_MS)
        }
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

    private suspend fun getSignedDataObject(
        path: String,
        query: Map<String, String> = emptyMap(),
        referer: String = DEFAULT_REFERER,
    ): JsonObject = withContext(Dispatchers.IO) {
        ensureBuvid3()
        val firstKeys = wbiSigner.currentKeysOrNull() ?: fetchWbiKeysQuietly()
        val firstParams = if (firstKeys != null) wbiSigner.sign(query, firstKeys) else query
        try {
            val root = execute(path, firstParams, referer = referer, requireSuccess = true)
            root["data"] as? JsonObject ?: throw BilibiliApiException("接口没有返回数据")
        } catch (error: BilibiliApiException) {
            if (error.code != -352 && error.code != -403) throw error
            wbiSigner.invalidateKeys()
            val refreshedKeys = fetchWbiKeysQuietly() ?: throw error
            val retriedParams = wbiSigner.sign(query, refreshedKeys)
            val root = execute(path, retriedParams, referer = referer, requireSuccess = true)
            root["data"] as? JsonObject ?: throw BilibiliApiException("接口没有返回数据")
        }
    }

    private suspend fun getDataObject(
        path: String,
        query: Map<String, String> = emptyMap(),
        referer: String = DEFAULT_REFERER,
    ): JsonObject = withContext(Dispatchers.IO) {
        val root = execute(path, query, referer = referer, requireSuccess = true)
        root["data"] as? JsonObject
            ?: throw BilibiliApiException("接口没有返回数据")
    }

    private suspend fun getDataArray(
        path: String,
        query: Map<String, String> = emptyMap(),
        referer: String = DEFAULT_REFERER,
    ): JsonArray = withContext(Dispatchers.IO) {
        val root = execute(path, query, referer = referer, requireSuccess = true)
        root["data"] as? JsonArray ?: JsonArray(emptyList())
    }

    private fun fetchWbiKeysQuietly(): WbiKeys? = runCatching {
        val payload = execute("x/web-interface/nav")
        val navData = mapNav(payload["data"]?.jsonObject ?: JsonObject(emptyMap()))
        wbiSigner.updateFromNav(navData)
    }.getOrNull()

    private fun ensureBuvid3() {
        if (buvidChecked || wbiSigner.buvid3.isNotBlank()) return
        buvidChecked = true
        val existing = runCatching {
            client.cookieJar.loadForRequest(BILIBILI_API_BASE)
                .firstOrNull { it.name == "buvid3" && it.value.isNotBlank() }
                ?.value
        }.getOrNull()
        if (!existing.isNullOrBlank()) {
            wbiSigner.updateBuvid3(existing)
            return
        }
        runCatching {
            val payload = execute("x/frontend/finger/spi")
            val b3 = payload["data"]?.jsonObject?.get("b_3")?.jsonPrimitive?.contentOrNull.orEmpty()
            if (b3.isNotBlank()) {
                wbiSigner.updateBuvid3(b3)
                val cookie = Cookie.Builder()
                    .name("buvid3")
                    .value(b3)
                    .domain("bilibili.com")
                    .path("/")
                    .build()
                client.cookieJar.saveFromResponse(BILIBILI_API_BASE, listOf(cookie))
            }
        }
    }

    private fun execute(
        path: String,
        query: Map<String, String> = emptyMap(),
        referer: String = DEFAULT_REFERER,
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
            .header("Referer", referer)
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
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        private const val DEFAULT_REFERER = "https://www.bilibili.com/"
        private const val VIDEO_DETAIL_CACHE_MAX_ENTRIES = 48
        private const val VIDEO_DETAIL_CACHE_TTL_MS = 5 * 60_000L
        private val BILIBILI_API_BASE = "https://api.bilibili.com/".toHttpUrl()
    }
}
