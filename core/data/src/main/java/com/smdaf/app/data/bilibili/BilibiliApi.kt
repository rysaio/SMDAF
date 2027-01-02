package com.smdaf.app.data.bilibili

import com.smdaf.app.domain.AuthorCollectionsPage
import com.smdaf.app.domain.AuthorDynamicsPage
import com.smdaf.app.domain.AuthorProfile
import com.smdaf.app.domain.AuthorVideosPage
import com.smdaf.app.domain.BilibiliFavoriteFolder
import com.smdaf.app.domain.BilibiliIdCodec
import com.smdaf.app.domain.CommentPage
import com.smdaf.app.domain.CommentSortMode
import com.smdaf.app.domain.CommentSubRepliesPage
import com.smdaf.app.domain.DiscussionComment
import com.smdaf.app.domain.FavoriteFolderSortOrder
import com.smdaf.app.domain.FavoriteResourcesPage
import com.smdaf.app.domain.FeedPage
import com.smdaf.app.domain.FollowedCreator
import com.smdaf.app.domain.FollowingsPage
import com.smdaf.app.domain.PlaylistItem
import com.smdaf.app.domain.RecallSource
import com.smdaf.app.domain.RecommendationCandidate
import com.smdaf.app.domain.SearchCreator
import com.smdaf.app.domain.SearchVideo
import com.smdaf.app.domain.VideoChapter
import com.smdaf.app.domain.VideoDetail
import com.smdaf.app.domain.VideoInteractionState
import com.smdaf.app.domain.VideoTag
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Cookie
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resumeWithException

/** B 站网页端登录首页推荐分页结果，附带上一批 `last_showlist` 去重令牌。 */
data class WebRecommendPage(
    val items: List<RecommendationCandidate>,
    val showlistTokens: List<String> = emptyList(),
)

class BilibiliApi(
    private val client: OkHttpClient,
    private val json: Json,
    private val wbiSigner: WbiSigner = WbiSigner(),
    nowMs: () -> Long = System::currentTimeMillis,
    private val readAccountHint: () -> String? = { null },
    private val writeAccountHint: (String?) -> Unit = {},
) {
    @Volatile
    private var buvidChecked = false
    private val buvidLock = Mutex()
    private val wbiInitLock = Mutex()
    private val videoDetailCache = TtlLruCache<String, VideoDetail>(
        maxEntries = VIDEO_DETAIL_CACHE_MAX_ENTRIES,
        nowMs = nowMs,
    )
    private val relatedVideosCache = TtlLruCache<String, List<RecommendationCandidate>>(
        maxEntries = VIDEO_DETAIL_CACHE_MAX_ENTRIES,
        nowMs = nowMs,
    )
    private val videoTagsCache = TtlLruCache<String, List<VideoTag>>(
        maxEntries = VIDEO_DETAIL_CACHE_MAX_ENTRIES,
        nowMs = nowMs,
    )
    private val tagInfoCache = TtlLruCache<String, Pair<VideoTag, Long>>(
        maxEntries = TAG_INFO_CACHE_MAX_ENTRIES,
        nowMs = nowMs,
    )
    private val suggestCache = TtlLruCache<String, List<String>>(
        maxEntries = TAG_INFO_CACHE_MAX_ENTRIES,
        nowMs = nowMs,
    )
    private val followHintCache = TtlLruCache<Long, Boolean>(
        maxEntries = VIDEO_DETAIL_CACHE_MAX_ENTRIES,
        nowMs = nowMs,
    )
    private val videoChaptersCache = TtlLruCache<Pair<String, Long>, List<VideoChapter>>(
        maxEntries = VIDEO_DETAIL_CACHE_MAX_ENTRIES,
        nowMs = nowMs,
    )
    private var sessionGeneration = 0L

    @Synchronized
    fun clearSessionHints() {
        wbiSigner.clear()
        buvidChecked = false
        videoDetailCache.clear()
        relatedVideosCache.clear()
        videoTagsCache.clear()
        followHintCache.clear()
        videoChaptersCache.clear()
        sessionGeneration++
        writeAccountHint(null)
    }

    /** 读取最近一次 `view/detail` 聚合响应顺带返回的 UP 关注态提示，避免进视频页再额外请求一次 `x/relation`。 */
    fun cachedFollowHint(mid: Long): Boolean? =
        if (mid > 0L) followHintCache.get(mid) else null

    fun hasSessionCookie(): Boolean = runCatching {
        client.cookieJar.loadForRequest(BILIBILI_API_BASE)
            .any { it.name == "SESSDATA" && it.value.isNotBlank() }
    }.getOrDefault(false)

    /** 仅用于显示上次确认的账号，按当前 WebView 会话匹配。 */
    suspend fun cachedAccount(): NavData? = withContext(Dispatchers.IO) {
        val cookies = client.cookieJar.loadForRequest(BILIBILI_API_BASE)
        if (cookies.none { it.name == "SESSDATA" && it.value.isNotBlank() }) return@withContext null
        val mid = cookies.firstOrNull { it.name == "DedeUserID" }?.value?.toLongOrNull()
        val saved = readAccountHint() ?: return@withContext null
        runCatching { json.decodeFromString<NavData>(saved) }.getOrNull()
            ?.takeIf { it.isLogin && it.mid > 0 && it.mid == mid }
    }

    suspend fun nav(): NavData = withContext(Dispatchers.IO) {
        val generation = synchronized(this@BilibiliApi) { sessionGeneration }
        val payload = execute("x/web-interface/nav")
        val code = payload["code"]?.jsonPrimitive?.intOrNull
        val data = payload["data"] as? JsonObject
        val account = when {
            code == -101 -> mapNav(data ?: JsonObject(emptyMap())).copy(isLogin = false)
            code == 0 && data?.get("isLogin")?.jsonPrimitive?.booleanOrNull != null -> mapNav(data)
            else -> throw BilibiliApiException("暂时无法确认登录状态", code)
        }
        synchronized(this@BilibiliApi) {
            if (generation != sessionGeneration) throw kotlinx.coroutines.CancellationException("账号已切换")
            wbiSigner.updateFromNav(account)
            val profile = account.takeIf { it.isLogin && it.mid > 0 }?.copy(wbiImgUrl = "", wbiSubUrl = "")
            writeAccountHint(profile?.let { json.encodeToString(NavData.serializer(), it) })
        }
        account
    }

    suspend fun searchVideos(
        query: String,
        page: Int = 1,
        order: String = "totalrank",
    ): SearchData =
        withContext(Dispatchers.IO) {
            val data = getSignedDataObject(
                path = "x/web-interface/wbi/search/type",
                query = buildMap {
                    put("search_type", "video")
                    put("keyword", query.trim())
                    put("page", page.coerceAtLeast(1).toString())
                    if (order.isNotBlank() && order != "totalrank") {
                        put("order", order)
                    }
                },
                referer = "https://search.bilibili.com/",
            )
            ensureNotSearchVoucherBlocked(data)
            mapSearch(data, page)
        }

    suspend fun search(
        query: String,
        page: Int = 1,
        order: String = "totalrank",
    ): List<SearchVideo> =
        searchVideos(query, page, order).result.map { dto ->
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
                danmakuCount = dto.danmaku,
            )
        }

    suspend fun searchCreators(
        query: String,
        page: Int = 1,
        order: String = "0",
        orderSort: Int = 0,
    ): List<SearchCreator> =
        withContext(Dispatchers.IO) {
            val data = getSignedDataObject(
                path = "x/web-interface/wbi/search/type",
                query = buildMap {
                    put("search_type", "bili_user")
                    put("keyword", query.trim())
                    put("page", page.coerceAtLeast(1).toString())
                    if (order.isNotBlank() && order != "0") {
                        put("order", order)
                        put("order_sort", orderSort.toString())
                    }
                },
                referer = "https://search.bilibili.com/",
            )
            ensureNotSearchVoucherBlocked(data)
            mapSearchCreators(data)
        }

    suspend fun authorProfile(mid: Long): AuthorProfile = withContext(Dispatchers.IO) {
        val referer = "https://space.bilibili.com/$mid/"
        coroutineScope {
            val infoDeferred = async {
                getSignedDataObject(
                    path = "x/space/wbi/acc/info",
                    query = mapOf("mid" to mid.toString()),
                    referer = referer,
                )
            }
            val statDeferred = async {
                runCatching {
                    getDataObject(
                        path = "x/relation/stat",
                        query = mapOf("vmid" to mid.toString()),
                        referer = referer,
                    )
                }.getOrNull()
            }
            val appSpaceDeferred = async {
                withTimeoutOrNull(APP_SPACE_TIMEOUT_MS) {
                    fetchAppSpaceBannerData(mid)
                }
            }
            mapAuthorProfile(
                info = infoDeferred.await(),
                stat = statDeferred.await(),
                appSpace = appSpaceDeferred.await(),
            )
        }
    }

    suspend fun authorVideos(
        mid: Long,
        page: Int = 1,
        pageSize: Int = 20,
        cachedProfile: AuthorProfile? = null,
        order: String = "pubdate",
    ): AuthorVideosPage = withContext(Dispatchers.IO) {
        val referer = "https://space.bilibili.com/$mid/"
        val resolvedOrder = order.takeIf { it in setOf("pubdate", "stow", "click") } ?: "pubdate"
        coroutineScope {
            val profileDeferred = if (cachedProfile != null) {
                null
            } else {
                async {
                    runCatching { authorProfile(mid) }.getOrElse {
                        AuthorProfile(mid = mid, name = "UP 主", avatarUrl = "", sign = "")
                    }
                }
            }
            val dataDeferred = async {
                getSignedDataObject(
                    path = "x/space/wbi/arc/search",
                    query = mapOf(
                        "mid" to mid.toString(),
                        "pn" to page.toString(),
                        "ps" to pageSize.toString(),
                        "order" to resolvedOrder,
                    ),
                    referer = referer,
                )
            }
            val profile = cachedProfile ?: profileDeferred!!.await()
            mapAuthorVideos(dataDeferred.await(), profile)
        }
    }

    suspend fun authorDynamics(
        mid: Long,
        offset: String = "",
    ): AuthorDynamicsPage = withContext(Dispatchers.IO) {
        val query = buildMap {
            put("host_mid", mid.toString())
            put("features", "itemOpusStyle,listOnlyfans,opusBigPic,opusBigCover,onlyfansVote")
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
        pageSize: Int = 100,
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
        pageSize: Int = 100,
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
        val key = bvid.trim()
        // 仅消费 `view/detail` 单 RTT 预热交接数据，长缓存统一由上层 RecommendationRepository 管理
        relatedVideosCache.take(key)?.let { return@withContext it }
        val data = getDataArray(
            path = "x/web-interface/archive/related",
            query = mapOf("bvid" to key),
            referer = "https://www.bilibili.com/video/$key/",
        )
        mapRelatedVideos(data)
    }

    suspend fun videoTags(bvid: String): List<String> =
        videoTagEntries(bvid).map { it.name }

    /** 获取视频完整原标签（含 `tag_id`、`tag_name`、`tag_type`），非破坏性缓存命中后回退 `view/detail/tag` 与 `x/tag/archive/tags`。 */
    suspend fun videoTagEntries(bvid: String, cid: Long = 0L): List<VideoTag> = withContext(Dispatchers.IO) {
        val key = bvid.trim()
        if (key.isBlank()) return@withContext emptyList()
        videoTagsCache.get(key)?.let { return@withContext it }
        val referer = "https://www.bilibili.com/video/$key/"
        val entries = runCatching {
            val query = buildMap {
                put("bvid", key)
                if (cid > 0L) put("cid", cid.toString())
            }
            mapVideoTagEntries(getDataArray("x/web-interface/view/detail/tag", query, referer))
        }.getOrNull()?.takeIf { it.isNotEmpty() }
            ?: runCatching {
                mapVideoTagEntries(getDataArray("x/tag/archive/tags", mapOf("bvid" to key), referer))
            }.getOrDefault(emptyList())
        if (entries.isNotEmpty()) {
            videoTagsCache.put(key, entries, VIDEO_DETAIL_CACHE_TTL_MS)
        }
        entries
    }

    /** B 站网页端登录首页推荐流（关闭应用内推送时使用；不附加任何播放/完播上报）。 */
    suspend fun webRecommendFeed(
        freshIdx: Int = 1,
        freshIdx1h: Int = freshIdx,
        pageSize: Int = 24,
        freshType: Int = 3,
        brush: Int = freshIdx,
        fetchRow: Int = 1,
        uniqId: String = "",
        lastShowlist: List<String> = emptyList(),
    ): WebRecommendPage = withContext(Dispatchers.IO) {
        val idx = freshIdx.coerceAtLeast(1).toString()
        val idx1h = freshIdx1h.coerceAtLeast(1).toString()
        val query = buildMap {
            put("web_location", "1430650")
            put("version", "1")
            put("y_num", "4")
            put("last_y_num", "5")
            put("homepage_ver", "1")
            put("fresh_type", freshType.coerceIn(3, 4).toString())
            put("feed_version", "V8")
            put("fresh_idx_1h", idx1h)
            put("fresh_idx", idx)
            put("brush", brush.coerceAtLeast(1).toString())
            put("fetch_row", fetchRow.coerceAtLeast(1).toString())
            put("ps", pageSize.coerceIn(6, 30).toString())
            if (uniqId.isNotBlank()) put("uniq_id", uniqId)
            if (lastShowlist.isNotEmpty()) {
                put("last_showlist", lastShowlist.take(30).joinToString(","))
            }
        }
        val data = try {
            getSignedDataObject(
                path = "x/web-interface/wbi/index/top/feed/rcmd",
                query = query,
                referer = DEFAULT_REFERER,
            )
        } catch (error: LoginRequiredException) {
            throw error
        } catch (error: BilibiliApiException) {
            if (error.cause is IOException) throw error
            getDataObject(
                path = "x/web-interface/index/top/rcmd",
                query = mapOf(
                    "fresh_type" to freshType.coerceIn(3, 4).toString(),
                    "version" to "1",
                    "ps" to pageSize.coerceIn(6, 30).toString(),
                    "fresh_idx" to idx,
                    "fresh_idx_1h" to idx1h,
                ),
                referer = DEFAULT_REFERER,
            )
        }
        mapWebRecommendFeed(data)
    }

    /** 标签精选视频扩散（免 WBI，单次最多 50 条且自带真实视频维度）。 */
    suspend fun tagTopVideos(
        tagId: Long,
        tagName: String = "",
        page: Int = 1,
        pageSize: Int = 50,
    ): List<RecommendationCandidate> = withContext(Dispatchers.IO) {
        if (tagId <= 0L) return@withContext emptyList()
        val data = getDataArray(
            path = "x/web-interface/tag/top",
            query = mapOf(
                "tid" to tagId.toString(),
                "pn" to page.coerceAtLeast(1).toString(),
                "ps" to pageSize.coerceIn(10, 50).toString(),
            ),
            referer = DEFAULT_REFERER,
        )
        val seedTag = tagName.trim().takeIf { it.isNotEmpty() }?.let { VideoTag(id = tagId, name = it) }
        mapTagTopVideos(data, seedTag)
    }

    /** 标签最新视频扩散（免 WBI，自带真实视频维度）。 */
    suspend fun tagDetailLatestVideos(
        tagId: Long,
        tagName: String = "",
        page: Int = 1,
        pageSize: Int = 30,
    ): List<RecommendationCandidate> = withContext(Dispatchers.IO) {
        if (tagId <= 0L) return@withContext emptyList()
        val data = getDataObject(
            path = "x/tag/detail",
            query = mapOf(
                "tag_id" to tagId.toString(),
                "pn" to page.coerceAtLeast(1).toString(),
                "ps" to pageSize.coerceIn(10, 50).toString(),
            ),
            referer = DEFAULT_REFERER,
        )
        val seedTag = tagName.trim().takeIf { it.isNotEmpty() }?.let { VideoTag(id = tagId, name = it) }
        mapTagDetailVideos(data, seedTag)
    }

    /** 解析标签名对应的 `tag_id` 与使用热度（免 WBI，带内存缓存）。 */
    suspend fun resolveTagInfo(tagName: String): Pair<VideoTag, Long>? = withContext(Dispatchers.IO) {
        val clean = normalizeBilibiliTagName(tagName)
        if (clean.isBlank()) return@withContext null
        val key = clean.lowercase()
        tagInfoCache.get(key)?.let { return@withContext it }
        val info = runCatching {
            val data = getDataObject(
                path = "x/tag/info",
                query = mapOf("tag_name" to clean),
                referer = DEFAULT_REFERER,
            )
            mapTagInfo(data)
        }.getOrNull()
        if (info != null) {
            tagInfoCache.put(key, info, TAG_INFO_CACHE_TTL_MS)
        }
        info
    }

    /** 快速搜索联想词扩展（`s.search.bilibili.com/main/suggest`，免 WBI、免 Cookie）。 */
    suspend fun searchSuggestTerms(term: String): List<String> = withContext(Dispatchers.IO) {
        val clean = term.trim()
        if (clean.length < 2) return@withContext emptyList()
        val key = clean.lowercase()
        suggestCache.get(key)?.let { return@withContext it }
        val url = "https://s.search.bilibili.com/main/suggest".toHttpUrl().newBuilder()
            .addQueryParameter("term", clean)
            .addQueryParameter("main_ver", "v1")
            .build()
        val request = Request.Builder()
            .url(url)
            .get()
            .header("User-Agent", USER_AGENT)
            .header("Referer", "https://search.bilibili.com/")
            .header("Accept", "application/json, text/plain, */*")
            .build()
        val terms = runCatching {
            val body = awaitCall(client.newCall(request)) { response ->
                if (!response.isSuccessful) "" else response.body?.string().orEmpty()
            }
            if (body.isBlank()) emptyList()
            else mapSearchSuggestTerms(json.parseToJsonElement(body).jsonObject)
        }.getOrDefault(emptyList())
        if (terms.isNotEmpty()) {
            suggestCache.put(key, terms, TAG_INFO_CACHE_TTL_MS)
        }
        terms
    }

    suspend fun searchRecommendationCandidates(
        query: String,
        order: String = "totalrank",
        page: Int = 1,
        recallSource: RecallSource = RecallSource.TAG_SEARCH,
        pageSize: Int = 30,
        duration: Int = 0,
    ): List<RecommendationCandidate> = withContext(Dispatchers.IO) {
        val data = getSignedDataObject(
            path = "x/web-interface/wbi/search/type",
            query = buildMap {
                put("search_type", "video")
                put("keyword", query.trim())
                put("order", order)
                put("page", page.coerceAtLeast(1).toString())
                put("page_size", pageSize.coerceIn(10, 42).toString())
                if (duration in 1..4) put("duration", duration.toString())
            },
            referer = "https://search.bilibili.com/",
        )
        ensureNotSearchVoucherBlocked(data)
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
            awaitCall(client.newCall(request)) { response ->
                if (!response.isSuccessful) {
                    val mappedCode = if (response.code == 412) -412 else response.code
                    throw BilibiliApiException("哔哩哔哩接口返回 HTTP ${response.code}", mappedCode)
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
        followHintCache.put(mid, follow, FOLLOW_HINT_CACHE_TTL_MS)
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
        val referer = "https://www.bilibili.com/video/$key/"
        // 优先走聚合接口 `view/detail`：单次 RTT 同步预热 View、Related、Tags 与 Card.following；遇风控自动回退 `view`
        val bundleData = try {
            getDataObject(
                path = "x/web-interface/view/detail",
                query = mapOf("bvid" to key),
                referer = referer,
            )
        } catch (_: BilibiliApiException) {
            null
        }
        val detail = if (bundleData != null) {
            val viewObj = bundleData["View"] as? JsonObject
            if (viewObj != null) {
                val tags = (bundleData["Tags"] as? JsonArray)?.let(::mapVideoTagEntries).orEmpty()
                if (tags.isNotEmpty()) videoTagsCache.put(key, tags, VIDEO_DETAIL_CACHE_TTL_MS)
                val parsed = mapVideoView(viewObj, tags = tags)
                (bundleData["Related"] as? JsonArray)?.let { relatedArr ->
                    val related = mapRelatedVideos(relatedArr)
                    if (related.isNotEmpty()) relatedVideosCache.put(key, related, VIDEO_DETAIL_CACHE_TTL_MS)
                }
                val following = (bundleData["Card"] as? JsonObject)
                    ?.get("following")
                    ?.jsonPrimitive
                    ?.booleanOrNull
                if (following != null && parsed.creatorId > 0L) {
                    followHintCache.put(parsed.creatorId, following, FOLLOW_HINT_CACHE_TTL_MS)
                }
                parsed
            } else {
                mapVideoView(bundleData)
            }
        } else {
            val data = getDataObject(
                path = "x/web-interface/view",
                query = mapOf("bvid" to key),
                referer = referer,
            )
            mapVideoView(data)
        }
        videoDetailCache.put(key, detail, VIDEO_DETAIL_CACHE_TTL_MS)
        detail
    }

    suspend fun playUrl(bvid: String, cid: Long): JsonObject = withContext(Dispatchers.IO) {
        val key = bvid.trim()
        val referer = "https://www.bilibili.com/video/$key/"
        val baseParams = buildMap {
            put("bvid", key)
            put("cid", cid.toString())
            // 始终请求最高可用档位（8K/杜比视界/HDR/4K/1080P60/1080P+）及完整 DASH 能力位，
            // 账号/视频权限不足时由服务端返回允许范围内的最高清晰度，避免前端人为锁死在 80 (1080P)。
            put("qn", "127")
            put("fnver", "0")
            put("fnval", "4048")
            put("fourk", "1")
            put("voice_balance", "1")
            if (!hasSessionCookie()) {
                // 未登录访客模式允许试看 720P/1080P，避免被默认压低至 360P/480P
                put("try_look", "1")
            }
        }
        // 冷启动时并行预热 buvid3 与 WBI 密钥，始终优先走签名 `x/player/wbi/playurl` 防止被降级限流
        ensureWbiSessionReady()
        try {
            return@withContext getSignedDataObject(
                path = "x/player/wbi/playurl",
                query = baseParams,
                referer = referer,
            )
        } catch (error: LoginRequiredException) {
            throw error
        } catch (error: BilibiliApiException) {
            if (error.cause is IOException) throw error
        }
        getDataObject("x/player/playurl", baseParams, referer = referer)
    }

    /**
     * 可选网页播放元数据兜底通道（参考 yt-dlp / BBDown / PiliPlus）：
     * 从 B 站公开播放页内嵌 `window.__playinfo__` 读取标准 DASH 流，
     * 仅在用户主动开启增强解析且标准 playurl 接口被风控或降级时触发。
     */
    suspend fun playUrlFromWebPage(bvid: String, page: Int = 1): JsonObject? = withContext(Dispatchers.IO) {
        val key = bvid.trim()
        if (key.isEmpty()) return@withContext null
        val pageUrl = if (page > 1) {
            "https://www.bilibili.com/video/$key/?p=$page"
        } else {
            "https://www.bilibili.com/video/$key/"
        }
        val request = Request.Builder()
            .url(pageUrl)
            .header("User-Agent", USER_AGENT)
            .header("Referer", DEFAULT_REFERER)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "zh-CN,zh;q=0.9")
            .build()
        val html = try {
            awaitCall(client.newCall(request)) { response ->
                if (!response.isSuccessful) return@awaitCall null
                response.body?.string()
            }
        } catch (_: IOException) {
            null
        } ?: return@withContext null
        val payload = extractWebPlayinfoJson(html, json) ?: return@withContext null
        val code = payload["code"]?.jsonPrimitive?.intOrNull ?: -1
        if (code != 0) return@withContext null
        payload["data"] as? JsonObject
    }

    /**
     * 异步可选拉取 B 站官方分段章节（`x/player/wbi/v2` 的 `view_points`）：
     * 失败、超时或匿名受限时静默返回空列表，绝不阻塞或中断视频起播。
     */
    suspend fun videoChapters(bvid: String, cid: Long): List<VideoChapter> = withContext(Dispatchers.IO) {
        val key = bvid.trim()
        if (key.isEmpty() || cid <= 0L) return@withContext emptyList()
        val cacheKey = key to cid
        videoChaptersCache.get(cacheKey)?.let { return@withContext it }
        try {
            val data = getSignedDataObject(
                path = "x/player/wbi/v2",
                query = mapOf(
                    "bvid" to key,
                    "cid" to cid.toString(),
                ),
                referer = "https://www.bilibili.com/video/$key/",
            )
            val chapters = mapVideoChapters(data)
            videoChaptersCache.put(cacheKey, chapters, VIDEO_DETAIL_CACHE_TTL_MS)
            chapters
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyList()
        }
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

    suspend fun commentsPage(
        aid: Long,
        bvid: String = "",
        sortMode: CommentSortMode = CommentSortMode.HOT,
        nextOffset: String = "",
        page: Int = 1,
        pageSize: Int = 20,
    ): CommentPage = withContext(Dispatchers.IO) {
        val referer = videoReferer(bvid)
        if (!(page > 1 && nextOffset.isBlank())) {
            val pagination = JsonObject(mapOf("offset" to JsonPrimitive(nextOffset))).toString()
            try {
                val data = getSignedDataObject(
                    path = "x/v2/reply/wbi/main",
                    query = mapOf(
                        "oid" to aid.toString(),
                        "type" to "1",
                        "mode" to sortMode.wbiMode.toString(),
                        "plat" to "1",
                        "pagination_str" to pagination,
                        "web_location" to "1315875",
                    ),
                    referer = referer,
                )
                return@withContext mapWbiCommentsPage(data, isFirstPage = nextOffset.isBlank())
            } catch (e: CancellationException) {
                throw e
            } catch (e: LoginRequiredException) {
                throw e
            } catch (e: BilibiliApiException) {
                if (e.cause is IOException || nextOffset.isNotBlank()) throw e
            }
        }
        val safePage = page.coerceAtLeast(1)
        val data = getDataObject(
            path = "x/v2/reply",
            query = mapOf("type" to "1", "oid" to aid.toString(), "sort" to sortMode.legacySort.toString(), "pn" to safePage.toString(), "ps" to pageSize.coerceIn(1, 30).toString()),
            referer = referer,
        )
        mapLegacyCommentsPage(data, safePage, pageSize)
    }

    suspend fun subRepliesPage(aid: Long, rootRpid: Long, bvid: String = "", page: Int = 1, pageSize: Int = 20): CommentSubRepliesPage =
        withContext(Dispatchers.IO) {
            val safePage = page.coerceAtLeast(1)
            val safeSize = pageSize.coerceIn(1, 30)
            val data = getDataObject(
                path = "x/v2/reply/reply",
                query = mapOf("type" to "1", "oid" to aid.toString(), "root" to rootRpid.toString(), "pn" to safePage.toString(), "ps" to safeSize.toString()),
                referer = videoReferer(bvid),
            )
            mapSubRepliesPage(data, safePage, safeSize)
        }

    suspend fun likeComment(aid: Long, rpid: Long, like: Boolean, bvid: String = "") = withContext(Dispatchers.IO) {
        postBilibiliForm("x/v2/reply/action", mapOf("type" to "1", "oid" to aid.toString(), "rpid" to rpid.toString(), "action" to if (like) "1" else "0"), videoReferer(bvid), "请先登录 B 站后再点赞评论", "点赞操作失败")
        Unit
    }

    suspend fun hateComment(aid: Long, rpid: Long, hate: Boolean, bvid: String = "") = withContext(Dispatchers.IO) {
        postBilibiliForm("x/v2/reply/hate", mapOf("type" to "1", "oid" to aid.toString(), "rpid" to rpid.toString(), "action" to if (hate) "1" else "0"), videoReferer(bvid), "请先登录 B 站后再操作", "点踩操作失败")
        Unit
    }

    suspend fun postComment(aid: Long, message: String, rootRpid: Long = 0L, parentRpid: Long = 0L, bvid: String = ""): DiscussionComment? =
        withContext(Dispatchers.IO) {
            val trimmed = message.trim()
            require(trimmed.isNotEmpty()) { "评论内容不能为空" }
            val fields = buildMap {
                put("type", "1"); put("oid", aid.toString()); put("message", trimmed); put("plat", "1")
                if (rootRpid > 0L) put("root", rootRpid.toString())
                if (parentRpid > 0L) put("parent", parentRpid.toString())
            }
            val root = postBilibiliForm("x/v2/reply/add", fields, videoReferer(bvid), "请先登录 B 站后再发表评论", "发表评论失败")
            ((root["data"] as? JsonObject)?.get("reply") as? JsonObject)?.let(::mapSingleReply)
        }

    suspend fun videoRelation(bvid: String, aid: Long = 0L): VideoInteractionState = withContext(Dispatchers.IO) {
        val cleanBvid = bvid.trim()
        val resolvedAid = aid.takeIf { it > 0L } ?: BilibiliIdCodec.bvidToAid(cleanBvid)
        val query = buildMap {
            if (cleanBvid.isNotEmpty()) put("bvid", cleanBvid)
            if (resolvedAid > 0L) put("aid", resolvedAid.toString())
        }
        val data = getDataObject(
            path = "x/web-interface/archive/relation",
            query = query,
            referer = videoReferer(cleanBvid),
        )
        mapVideoInteractionState(data)
    }

    suspend fun likeVideo(bvid: String, aid: Long = 0L, like: Boolean) = withContext(Dispatchers.IO) {
        val cleanBvid = bvid.trim()
        val resolvedAid = aid.takeIf { it > 0L } ?: BilibiliIdCodec.bvidToAid(cleanBvid)
        val fields = buildMap {
            if (cleanBvid.isNotEmpty()) put("bvid", cleanBvid)
            if (resolvedAid > 0L) put("aid", resolvedAid.toString())
            put("like", if (like) "1" else "2")
        }
        postBilibiliForm(
            path = "x/web-interface/archive/like",
            fields = fields,
            referer = videoReferer(cleanBvid),
            loginRequiredMessage = "请先登录 B 站后再点赞",
            fallbackError = if (like) "点赞失败" else "取消点赞失败",
            ignoredCodes = if (like) setOf(65006) else setOf(65004),
        )
        Unit
    }

    suspend fun createdFavoriteFolders(upMid: Long = 0L, rid: Long = 0L): List<BilibiliFavoriteFolder> =
        withContext(Dispatchers.IO) {
            val mid = upMid.takeIf { it > 0L }
                ?: cachedAccount()?.takeIf { it.isLogin && it.mid > 0L }?.mid
                ?: nav().takeIf { it.isLogin && it.mid > 0L }?.mid
                ?: throw LoginRequiredException("请先登录 B 站后再操作收藏")
            val query = buildMap {
                put("up_mid", mid.toString())
                if (rid > 0L) {
                    put("rid", rid.toString())
                    put("type", "2")
                }
            }
            val root = execute(
                path = "x/v3/fav/folder/created/list-all",
                query = query,
                referer = "https://space.bilibili.com/$mid/favlist",
                requireSuccess = true,
            )
            val data = root["data"] as? JsonObject ?: return@withContext emptyList()
            mapFavoriteFolders(data)
        }

    suspend fun dealFavoriteResource(
        aid: Long,
        addFolderIds: List<Long> = emptyList(),
        delFolderIds: List<Long> = emptyList(),
        bvid: String = "",
    ) = withContext(Dispatchers.IO) {
        val resolvedAid = aid.takeIf { it > 0L } ?: BilibiliIdCodec.bvidToAid(bvid)
        require(resolvedAid > 0L) { "缺少有效的视频 AV 号" }
        val fields = buildMap {
            put("rid", resolvedAid.toString())
            put("type", "2")
            put("add_media_ids", addFolderIds.filter { it > 0L }.distinct().joinToString(","))
            put("del_media_ids", delFolderIds.filter { it > 0L }.distinct().joinToString(","))
        }
        postBilibiliForm(
            path = "x/v3/fav/resource/deal",
            fields = fields,
            referer = videoReferer(bvid),
            loginRequiredMessage = "请先登录 B 站后再操作收藏",
            fallbackError = "收藏操作失败",
        )
        Unit
    }

    suspend fun unfavAllResource(aid: Long, bvid: String = "") = withContext(Dispatchers.IO) {
        val resolvedAid = aid.takeIf { it > 0L } ?: BilibiliIdCodec.bvidToAid(bvid)
        require(resolvedAid > 0L) { "缺少有效的视频 AV 号" }
        postBilibiliForm(
            path = "x/v3/fav/resource/unfav-all",
            fields = mapOf(
                "rid" to resolvedAid.toString(),
                "type" to "2",
            ),
            referer = videoReferer(bvid),
            loginRequiredMessage = "请先登录 B 站后再操作收藏",
            fallbackError = "取消收藏失败",
        )
        Unit
    }

    suspend fun createdFavoriteFoldersDetailed(
        upMid: Long = 0L,
        page: Int = 1,
        pageSize: Int = 20,
    ): Pair<List<BilibiliFavoriteFolder>, Boolean> = withContext(Dispatchers.IO) {
        val mid = resolveSessionMid(upMid, "请先登录后查看收藏夹")
        val root = execute(
            path = "x/v3/fav/folder/created/list",
            query = mapOf(
                "up_mid" to mid.toString(),
                "pn" to page.coerceAtLeast(1).toString(),
                "ps" to pageSize.coerceIn(1, 20).toString(),
            ),
            referer = "https://space.bilibili.com/$mid/favlist",
            requireSuccess = true,
        )
        val data = root["data"] as? JsonObject ?: return@withContext emptyList<BilibiliFavoriteFolder>() to false
        mapCreatedFavoriteFoldersPage(data, requestedPage = page.coerceAtLeast(1))
    }

    suspend fun collectedFavoriteFolders(
        upMid: Long = 0L,
        page: Int = 1,
        pageSize: Int = 20,
    ): Pair<List<BilibiliFavoriteFolder>, Boolean> = withContext(Dispatchers.IO) {
        val mid = resolveSessionMid(upMid, "请先登录后查看收藏夹")
        val root = execute(
            path = "x/v3/fav/folder/collected/list",
            query = mapOf(
                "up_mid" to mid.toString(),
                "pn" to page.coerceAtLeast(1).toString(),
                "ps" to pageSize.coerceIn(1, 20).toString(),
                "platform" to "web",
            ),
            referer = "https://space.bilibili.com/$mid/favlist",
            requireSuccess = true,
        )
        val data = root["data"] as? JsonObject ?: return@withContext emptyList<BilibiliFavoriteFolder>() to false
        mapCollectedFavoriteFoldersPage(data)
    }

    suspend fun favoriteFolderResources(
        mediaId: Long,
        page: Int = 1,
        pageSize: Int = 20,
        keyword: String = "",
        order: FavoriteFolderSortOrder = FavoriteFolderSortOrder.MTIME,
        isCollected: Boolean = false,
    ): FavoriteResourcesPage = withContext(Dispatchers.IO) {
        val root = execute(
            path = "x/v3/fav/resource/list",
            query = buildMap {
                put("media_id", mediaId.toString())
                put("pn", page.coerceAtLeast(1).toString())
                put("ps", pageSize.coerceIn(1, 20).toString())
                put("keyword", keyword.trim())
                put("order", order.apiValue)
                put("type", "0")
                put("tid", "0")
                put("platform", "web")
            },
            referer = DEFAULT_REFERER,
            requireSuccess = true,
        )
        val data = root["data"] as? JsonObject ?: return@withContext FavoriteResourcesPage(items = emptyList())
        mapFavoriteResourcesPage(data, requestedPage = page, isCollected = isCollected)
    }

    suspend fun collectedSeasonResources(
        seasonId: Long,
        page: Int = 1,
        pageSize: Int = 20,
    ): FavoriteResourcesPage = withContext(Dispatchers.IO) {
        val root = execute(
            path = "x/space/fav/season/list",
            query = mapOf(
                "season_id" to seasonId.toString(),
                "pn" to page.coerceAtLeast(1).toString(),
                "ps" to pageSize.coerceIn(1, 20).toString(),
            ),
            referer = DEFAULT_REFERER,
            requireSuccess = true,
        )
        val data = root["data"] as? JsonObject ?: return@withContext FavoriteResourcesPage(items = emptyList())
        mapCollectedSeasonResourcesPage(data, requestedPage = page)
    }

    suspend fun sortFavoriteFolders(folderIds: List<Long>) = withContext(Dispatchers.IO) {
        val ids = folderIds.filter { it > 0L }.distinct()
        if (ids.size <= 1) return@withContext
        postBilibiliForm(
            path = "x/v3/fav/folder/sort",
            fields = mapOf("sort" to ids.joinToString(",")),
            referer = DEFAULT_REFERER,
            loginRequiredMessage = "请先登录后排序收藏夹",
            fallbackError = "收藏夹排序失败",
            signAppParams = true,
        )
        Unit
    }

    suspend fun sortFavoriteResources(mediaId: Long, sortSpec: String) = withContext(Dispatchers.IO) {
        val trimmed = sortSpec.trim()
        if (mediaId <= 0L || trimmed.isEmpty()) return@withContext
        postBilibiliForm(
            path = "x/v3/fav/resource/sort",
            fields = mapOf(
                "media_id" to mediaId.toString(),
                "sort" to trimmed,
            ),
            referer = DEFAULT_REFERER,
            loginRequiredMessage = "请先登录后排序收藏夹视频",
            fallbackError = "收藏夹视频排序失败",
            signAppParams = true,
        )
        Unit
    }

    suspend fun batchRemoveFavoriteResources(
        mediaId: Long,
        resources: List<Pair<Long, Int>>,
    ) = withContext(Dispatchers.IO) {
        val encoded = resources.filter { it.first > 0L }.joinToString(",") { (id, type) -> "$id:$type" }
        if (mediaId <= 0L || encoded.isEmpty()) return@withContext
        postBilibiliForm(
            path = "x/v3/fav/resource/batch-deal",
            fields = mapOf(
                "resources" to encoded,
                "add_media_ids" to "",
                "del_media_ids" to mediaId.toString(),
            ),
            referer = DEFAULT_REFERER,
            loginRequiredMessage = "请先登录后管理收藏夹",
            fallbackError = "批量移除收藏失败",
        )
        Unit
    }

    suspend fun copyOrMoveFavoriteResources(
        srcMediaId: Long,
        tarMediaId: Long,
        mid: Long,
        resources: List<Pair<Long, Int>>,
        move: Boolean,
    ) = withContext(Dispatchers.IO) {
        val encoded = resources.filter { it.first > 0L }.joinToString(",") { (id, type) -> "$id:$type" }
        if (srcMediaId <= 0L || tarMediaId <= 0L || encoded.isEmpty()) return@withContext
        val resolvedMid = resolveSessionMid(mid, "请先登录后管理收藏夹")
        postBilibiliForm(
            path = if (move) "x/v3/fav/resource/move" else "x/v3/fav/resource/copy",
            fields = mapOf(
                "src_media_id" to srcMediaId.toString(),
                "tar_media_id" to tarMediaId.toString(),
                "mid" to resolvedMid.toString(),
                "resources" to encoded,
                "platform" to "web",
            ),
            referer = DEFAULT_REFERER,
            loginRequiredMessage = "请先登录后管理收藏夹",
            fallbackError = if (move) "批量移动收藏失败" else "批量复制收藏失败",
        )
        Unit
    }

    private suspend fun resolveSessionMid(explicitMid: Long, loginMessage: String): Long =
        explicitMid.takeIf { it > 0L }
            ?: cachedAccount()?.takeIf { it.isLogin && it.mid > 0L }?.mid
            ?: nav().takeIf { it.isLogin && it.mid > 0L }?.mid
            ?: throw LoginRequiredException(loginMessage)

    suspend fun createFavoriteFolder(title: String, privacy: Int = 0): BilibiliFavoriteFolder =
        withContext(Dispatchers.IO) {
            val trimmed = title.trim()
            require(trimmed.isNotEmpty()) { "收藏夹名称不能为空" }
            val root = postBilibiliForm(
                path = "x/v3/fav/folder/add",
                fields = mapOf(
                    "title" to trimmed,
                    "privacy" to privacy.coerceIn(0, 1).toString(),
                ),
                referer = DEFAULT_REFERER,
                loginRequiredMessage = "请先登录 B 站后再新建收藏夹",
                fallbackError = "创建收藏夹失败",
            )
            val data = root["data"] as? JsonObject
                ?: throw BilibiliApiException("创建收藏夹响应缺少数据")
            mapCreatedFavoriteFolder(data, fallbackTitle = trimmed)
        }

    private fun videoReferer(bvid: String): String =
        bvid.trim().takeIf { it.isNotEmpty() }?.let { "https://www.bilibili.com/video/$it/" } ?: DEFAULT_REFERER

    private fun postBilibiliForm(
        path: String,
        fields: Map<String, String>,
        referer: String,
        loginRequiredMessage: String,
        fallbackError: String,
        ignoredCodes: Set<Int> = emptySet(),
        signAppParams: Boolean = false,
    ): JsonObject {
        val csrf = client.cookieJar.loadForRequest(BILIBILI_API_BASE)
            .firstOrNull { it.name == "bili_jct" && it.value.isNotBlank() }?.value
            ?: throw LoginRequiredException(loginRequiredMessage)
        val payloadFields = if (signAppParams) {
            BilibiliAppSigner.sign(
                params = fields + ("csrf" to csrf),
                appKey = ANDROID_APP_KEY,
                appSec = ANDROID_APP_SEC,
            )
        } else {
            fields + ("csrf" to csrf)
        }
        val form = FormBody.Builder().apply { payloadFields.forEach(::add) }.build()
        val request = Request.Builder()
            .url(HttpUrl.Builder().scheme("https").host("api.bilibili.com").addPathSegments(path).build())
            .post(form)
            .header("User-Agent", USER_AGENT)
            .header("Origin", "https://www.bilibili.com")
            .header("Referer", referer)
            .header("Accept", "application/json")
            .build()
        val body = try {
            client.newCall(request).execute().use { res ->
                if (!res.isSuccessful) throw BilibiliApiException("哔哩哔哩接口返回 HTTP ${res.code}", if (res.code == 412) -412 else res.code)
                res.body?.string().orEmpty()
            }
        } catch (e: IOException) {
            throw BilibiliApiException("网络连接失败，请稍后重试", cause = e)
        }
        val root = try {
            json.parseToJsonElement(body).jsonObject
        } catch (e: Exception) {
            throw BilibiliApiException("无法解析哔哩哔哩响应", cause = e)
        }
        val code = root["code"]?.jsonPrimitive?.intOrNull ?: -1
        if (code != 0 && code !in ignoredCodes) {
            if (code == -101 || code == -111) throw LoginRequiredException("登录状态已失效，请重新登录 B 站")
            throw BilibiliApiException(root["message"]?.jsonPrimitive?.contentOrNull.orEmpty().ifBlank { "$fallbackError（$code）" }, code)
        }
        return root
    }

    private suspend fun getSignedDataObject(
        path: String,
        query: Map<String, String> = emptyMap(),
        referer: String = DEFAULT_REFERER,
    ): JsonObject = withContext(Dispatchers.IO) {
        ensureWbiSessionReady()
        val firstKeys = wbiSigner.currentKeysOrNull() ?: fetchWbiKeysQuietly()
        val firstParams = if (firstKeys != null) wbiSigner.sign(query, firstKeys) else query
        try {
            val root = execute(path, firstParams, referer = referer, requireSuccess = true)
            root["data"] as? JsonObject ?: throw BilibiliApiException("接口没有返回数据")
        } catch (error: BilibiliApiException) {
            if (error.code != -352 && error.code != -403 && error.code != -412) throw error
            wbiSigner.invalidateKeys()
            buvidChecked = false
            ensureBuvid3()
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

    private suspend fun ensureWbiSessionReady() {
        val needsBuvid = !buvidChecked && wbiSigner.buvid3.isBlank()
        val needsKeys = wbiSigner.currentKeysOrNull() == null
        if (!needsBuvid && !needsKeys) return
        coroutineScope {
            if (needsBuvid) async(Dispatchers.IO) { ensureBuvid3() }
            if (needsKeys) async(Dispatchers.IO) { fetchWbiKeysQuietly() }
        }
    }

    private suspend fun fetchWbiKeysQuietly(): WbiKeys? = wbiInitLock.withLock {
        wbiSigner.currentKeysOrNull()?.let { return@withLock it }
        runCatching {
            val payload = execute("x/web-interface/nav")
            val navData = mapNav(payload["data"]?.jsonObject ?: JsonObject(emptyMap()))
            wbiSigner.updateFromNav(navData)
        }.getOrElse { if (it is CancellationException) throw it; null }
    }

    private fun ensureNotSearchVoucherBlocked(data: JsonObject) {
        val voucher = data["v_voucher"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
        val hasResult = (data["result"] as? JsonArray)?.isNotEmpty() == true
        if (voucher.isNotEmpty() && !hasResult) {
            throw BilibiliApiException("网页端搜索触发风控校验（v_voucher）", code = -412)
        }
    }

    private suspend fun ensureBuvid3() {
        if (buvidChecked && wbiSigner.buvid3.isNotBlank()) return
        buvidLock.withLock {
            if (buvidChecked && wbiSigner.buvid3.isNotBlank()) return
            val existing = runCatching {
                client.cookieJar.loadForRequest(BILIBILI_API_BASE)
                    .firstOrNull { it.name == "buvid3" && it.value.isNotBlank() }
                    ?.value
            }.getOrNull()
            if (!existing.isNullOrBlank()) {
                wbiSigner.updateBuvid3(existing)
                buvidChecked = true
                return
            }
            try {
                val payload = execute("x/frontend/finger/spi")
                val dataObj = payload["data"]?.jsonObject
                val b3 = dataObj?.get("b_3")?.jsonPrimitive?.contentOrNull.orEmpty()
                val b4 = dataObj?.get("b_4")?.jsonPrimitive?.contentOrNull.orEmpty()
                if (b3.isNotBlank()) {
                    wbiSigner.updateBuvid3(b3)
                    val cookies = buildList {
                        add(
                            Cookie.Builder()
                                .name("buvid3")
                                .value(b3)
                                .domain("bilibili.com")
                                .path("/")
                                .build(),
                        )
                        if (b4.isNotBlank()) {
                            add(
                                Cookie.Builder()
                                    .name("buvid4")
                                    .value(b4)
                                    .domain("bilibili.com")
                                    .path("/")
                                    .build(),
                            )
                        }
                    }
                    client.cookieJar.saveFromResponse(BILIBILI_API_BASE, cookies)
                    buvidChecked = true
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
            }
        }
    }

    private suspend fun execute(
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
            awaitCall(client.newCall(request)) { response ->
                if (!response.isSuccessful) {
                    val mappedCode = if (response.code == 412) -412 else response.code
                    throw BilibiliApiException("哔哩哔哩接口返回 HTTP ${response.code}", mappedCode)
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

    private suspend fun fetchAppSpaceBannerData(mid: Long): JsonObject? = runCatching {
        val signed = BilibiliAppSigner.sign(
            params = mapOf(
                "vmid" to mid.toString(),
                "build" to APP_BUILD,
                "mobi_app" to "android",
                "platform" to "android",
                "device" to "android",
            ),
            appKey = ANDROID_APP_KEY,
            appSec = ANDROID_APP_SEC,
        )
        val url = HttpUrl.Builder()
            .scheme("https")
            .host("app.bilibili.com")
            .addPathSegments("x/v2/space")
            .apply { signed.forEach { (key, value) -> addQueryParameter(key, value) } }
            .build()
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", APP_USER_AGENT)
            .header("Accept", "application/json")
            .build()
        val body = awaitCall(client.newCall(request)) { response ->
            if (!response.isSuccessful) return@awaitCall null
            response.body?.string()
        } ?: return@runCatching null
        val root = json.parseToJsonElement(body).jsonObject
        if (root["code"]?.jsonPrimitive?.intOrNull != 0) return@runCatching null
        root["data"] as? JsonObject
    }.onFailure { error ->
        if (error is CancellationException) throw error
    }.getOrNull()

    companion object {
        const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        private const val APP_USER_AGENT =
            "Mozilla/5.0 BiliDroid/7.74.0 (bbcallen@gmail.com) os/android model/Pixel mobi_app/android build/7740200 channel/master innerVer/7740200 osVer/14 network/2"
        private const val ANDROID_APP_KEY = "1d8b6e7d45233436"
        private const val ANDROID_APP_SEC = "560c52ccd288fed045859ed18bffd973"
        private const val APP_BUILD = "7740200"
        private const val APP_SPACE_TIMEOUT_MS = 2_500L
        private const val DEFAULT_REFERER = "https://www.bilibili.com/"
        private const val VIDEO_DETAIL_CACHE_MAX_ENTRIES = 48
        private const val VIDEO_DETAIL_CACHE_TTL_MS = 5 * 60_000L
        private const val TAG_INFO_CACHE_MAX_ENTRIES = 256
        private const val TAG_INFO_CACHE_TTL_MS = 30 * 60_000L
        private const val FOLLOW_HINT_CACHE_TTL_MS = 30_000L
        private val BILIBILI_API_BASE = "https://api.bilibili.com/".toHttpUrl()
    }
}

internal suspend fun <T> awaitCall(call: Call, read: (Response) -> T): T = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { call.cancel() }
    call.enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            continuation.resumeWithException(e)
        }

        override fun onResponse(call: Call, response: Response) {
            continuation.resumeWith(runCatching { response.use(read) })
        }
    })
}

/** 从 B 站播放页 HTML 安全抽取 `window.__playinfo__` 平衡花括号 JSON 对象。 */
internal fun extractWebPlayinfoJson(html: String, json: Json): JsonObject? {
    val marker = "window.__playinfo__"
    val markerIndex = html.indexOf(marker)
    if (markerIndex < 0) return null
    val braceStart = html.indexOf('{', startIndex = markerIndex + marker.length)
    if (braceStart < 0) return null
    var depth = 0
    var inString = false
    var escaped = false
    var braceEnd = -1
    for (i in braceStart until html.length) {
        val ch = html[i]
        if (inString) {
            if (escaped) {
                escaped = false
            } else if (ch == '\\') {
                escaped = true
            } else if (ch == '"') {
                inString = false
            }
            continue
        }
        when (ch) {
            '"' -> inString = true
            '{' -> depth += 1
            '}' -> {
                depth -= 1
                if (depth == 0) {
                    braceEnd = i
                    break
                }
            }
        }
    }
    if (braceEnd <= braceStart) return null
    return runCatching {
        json.parseToJsonElement(html.substring(braceStart, braceEnd + 1)).jsonObject
    }.getOrNull()
}
