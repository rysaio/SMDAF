@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)

package com.smdaf.app.data.bilibili

import com.smdaf.app.core.security.BilibiliAppSessionStorage
import com.smdaf.app.domain.BilibiliIdCodec
import com.smdaf.app.domain.RecallSource
import com.smdaf.app.domain.RecommendationCandidate
import com.smdaf.app.domain.SearchAllPage
import com.smdaf.app.domain.SearchChannel
import com.smdaf.app.domain.SearchCreator
import com.smdaf.app.domain.SearchUserSort
import com.smdaf.app.domain.SearchUsersPage
import com.smdaf.app.domain.SearchVideo
import com.smdaf.app.domain.SearchVideoSort
import com.smdaf.app.domain.VideoStat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.encodeToByteArray
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.protobuf.ProtoBuf
import kotlinx.serialization.protobuf.ProtoNumber
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.URLDecoder

/**
 * B 站原生移动端双通道搜索客户端：
 * 1. **App gRPC 聚合搜索**（`grpc.biliapi.net/bilibili.polymer.app.search.v1.Search/{SearchAll,SearchByType}`）：
 *    HTTP/2 + Protobuf 直连，已登录时携带 `identify_v1 <access_key>` 获取个性化排序与关注态，未登录时以移动端设备元数据直连，
 *    彻底绕开 Web 搜索端点的 WBI `-412` 频控与 `v_voucher` 验证码静默吞空；
 * 2. **App 签名 REST v2 搜索**（`app.bilibili.com/x/v2/search` 与 `/x/v2/search/type`）：
 *    作为 gRPC 被代理/网络环境拦截时的同源移动端 JSON 备份通道；
 * 3. 严格执行反推广边界：仅映射 `av` 视频与 `author_new` / `author` 用户卡片，主动剥离 `game`、`pedia_card_pic`、
 *    `alienation_card`、`related_search`、`ad`、`cm` 等广告/游戏导流与推广条目。
 */
class BilibiliAppSearchClient(
    private val client: OkHttpClient,
    private val json: Json,
    private val sessionStore: BilibiliAppSessionStorage,
    private val buvidProvider: () -> String = { DEFAULT_BUVID },
    private val grpcBaseUrl: String = GRPC_BASE_URL,
    private val appRestBaseUrl: String = APP_REST_BASE_URL,
    private val nowSeconds: () -> Long = { System.currentTimeMillis() / 1000L },
) {
    private val proto = ProtoBuf { encodeDefaults = false }

    suspend fun searchAllGrpc(
        query: String,
        sort: SearchVideoSort = SearchVideoSort.DEFAULT,
        cursor: String = "",
        pageSize: Int = DEFAULT_PAGE_SIZE,
    ): SearchAllPage = withContext(Dispatchers.IO) {
        val keyword = query.trim()
        if (keyword.isEmpty()) return@withContext SearchAllPage(videos = emptyList())
        val reqBytes = proto.encodeToByteArray(
            GrpcSearchAllRequest(
                keyword = keyword,
                order = sort.appGrpcOrder,
                pagination = GrpcSearchPagination(
                    pageSize = pageSize.coerceIn(1, 30),
                    next = cursor.trim(),
                ),
            ),
        )
        val payload = executeGrpc(
            url = "${grpcBaseUrl.trimEnd('/')}/bilibili.polymer.app.search.v1.Search/SearchAll",
            requestBytes = reqBytes,
        )
        decodeSearchAllReply(
            replyBytes = payload,
            proto = proto,
            includeInlineCreators = cursor.isBlank() && sort == SearchVideoSort.DEFAULT,
        )
    }

    suspend fun searchUsersGrpc(
        query: String,
        sort: SearchUserSort = SearchUserSort.DEFAULT,
        cursor: String = "",
        pageSize: Int = DEFAULT_PAGE_SIZE,
    ): SearchUsersPage = withContext(Dispatchers.IO) {
        val keyword = query.trim()
        if (keyword.isEmpty()) return@withContext SearchUsersPage(creators = emptyList())
        val reqBytes = proto.encodeToByteArray(
            GrpcSearchByTypeRequest(
                type = USER_SEARCH_TYPE,
                keyword = keyword,
                userSort = sort.appGrpcUserSort,
                pagination = GrpcSearchPagination(
                    pageSize = pageSize.coerceIn(1, 30),
                    next = cursor.trim(),
                ),
            ),
        )
        val payload = executeGrpc(
            url = "${grpcBaseUrl.trimEnd('/')}/bilibili.polymer.app.search.v1.Search/SearchByType",
            requestBytes = reqBytes,
        )
        decodeSearchUsersReply(replyBytes = payload, proto = proto)
    }

    suspend fun searchAllRest(
        query: String,
        page: Int = 1,
        sort: SearchVideoSort = SearchVideoSort.DEFAULT,
        pageSize: Int = DEFAULT_PAGE_SIZE,
    ): SearchAllPage = withContext(Dispatchers.IO) {
        val keyword = query.trim()
        if (keyword.isEmpty()) return@withContext SearchAllPage(videos = emptyList(), channel = SearchChannel.APP_REST)
        val safePage = page.coerceAtLeast(1)
        val params = buildMap {
            put("keyword", keyword)
            put("pn", safePage.toString())
            put("ps", pageSize.coerceIn(1, 30).toString())
            if (sort != SearchVideoSort.DEFAULT) {
                put("order", sort.appRestOrder)
            }
        }
        val data = executeSignedRest(path = "x/v2/search", params = params)
        parseRestSearchAll(
            data = data,
            requestedPage = safePage,
            includeInlineCreators = safePage == 1 && sort == SearchVideoSort.DEFAULT,
        )
    }

    suspend fun searchUsersRest(
        query: String,
        page: Int = 1,
        sort: SearchUserSort = SearchUserSort.DEFAULT,
        pageSize: Int = DEFAULT_PAGE_SIZE,
    ): SearchUsersPage = withContext(Dispatchers.IO) {
        val keyword = query.trim()
        if (keyword.isEmpty()) return@withContext SearchUsersPage(creators = emptyList(), channel = SearchChannel.APP_REST)
        val safePage = page.coerceAtLeast(1)
        val params = buildMap {
            put("keyword", keyword)
            put("type", USER_SEARCH_TYPE.toString())
            put("pn", safePage.toString())
            put("ps", pageSize.coerceIn(1, 30).toString())
            if (sort != SearchUserSort.DEFAULT) {
                put("order", sort.appRestOrder)
                put("order_sort", sort.appRestOrderSort.toString())
            }
        }
        val data = executeSignedRest(path = "x/v2/search/type", params = params)
        parseRestSearchUsers(data = data, requestedPage = safePage)
    }

    /** 供发现页/推荐多路召回复用的原生移动端视频搜索通道，避免并发挤占 Web WBI 配额。 */
    suspend fun searchRecommendationCandidates(
        query: String,
        order: String = "totalrank",
        page: Int = 1,
        recallSource: RecallSource = RecallSource.TAG_SEARCH,
    ): List<RecommendationCandidate> {
        val mappedSort = when (order) {
            "pubdate" -> SearchVideoSort.PUBDATE
            "click", "view" -> SearchVideoSort.VIEW
            "dm", "danmaku" -> SearchVideoSort.DANMAKU
            else -> SearchVideoSort.DEFAULT
        }
        val videos = if (page <= 1) {
            runCatching { searchAllGrpc(query = query, sort = mappedSort).videos }
                .getOrElse { searchAllRest(query = query, page = 1, sort = mappedSort).videos }
        } else {
            searchAllRest(query = query, page = page, sort = mappedSort).videos
        }
        return videos.map { video ->
            val durationSec = parseDurationSeconds(video.durationText)
            RecommendationCandidate(
                bvid = video.bvid,
                aid = BilibiliIdCodec.bvidToAid(video.bvid),
                title = video.title,
                creatorName = video.creatorName,
                creatorId = video.creatorId,
                creatorAvatar = video.creatorAvatar,
                isOfficialAccount = video.creatorName.contains("官方"),
                coverUrl = video.coverUrl,
                durationSeconds = durationSec,
                durationText = video.durationText,
                publishedAtEpochSeconds = video.publishedAtEpochSeconds,
                stat = VideoStat(
                    view = video.viewCount,
                    danmaku = video.danmakuCount,
                ),
                recallSource = recallSource,
            )
        }
    }

    private fun executeGrpc(url: String, requestBytes: ByteArray): ByteArray {
        val session = sessionStore.read()?.takeIf { it.isUsable(nowSeconds()) }
        val accessKey = session?.accessKey.orEmpty()
        val buvid = buvidProvider().ifBlank { DEFAULT_BUVID }
        val metadataBin = BilibiliGrpcPlayViewClient.encodeBase64NoPad(
            BilibiliGrpcPlayViewClient.encodeMetadataHeader(
                accessKey = accessKey,
                buvid = buvid,
            ),
        )
        val deviceBin = BilibiliGrpcPlayViewClient.encodeBase64NoPad(
            encodeDeviceHeader(buvid = buvid),
        )
        val framed = BilibiliGrpcPlayViewClient.wrapGrpcFrame(requestBytes)
        val requestBuilder = Request.Builder()
            .url(url)
            .post(framed.toRequestBody(GRPC_MEDIA_TYPE))
            .header("Content-Type", "application/grpc")
            .header("te", "trailers")
            .header("grpc-encoding", "identity")
            .header("grpc-accept-encoding", "identity,gzip")
            .header("x-bili-metadata-bin", metadataBin)
            .header("x-bili-device-bin", deviceBin)
            .header("x-bili-network-bin", "")
            .header("x-bili-fawkes-req-bin", "")
            .header("x-bili-locale-bin", "")
            .header("x-bili-aurora-eid", "")
            .header("buvid", buvid)
            .header("User-Agent", APP_USER_AGENT)
        if (accessKey.isNotBlank()) {
            requestBuilder.header("authorization", "identify_v1 $accessKey")
        }

        val responseBytes = try {
            client.newCall(requestBuilder.build()).execute().use { response ->
                if (!response.isSuccessful) {
                    throw BilibiliApiException("App 搜索 gRPC 返回 HTTP ${response.code}", response.code)
                }
                val headerStatus = response.header("grpc-status")?.toIntOrNull()
                if (headerStatus != null && headerStatus != 0) {
                    val msg = decodeGrpcMessage(response.header("grpc-message"))
                    throw BilibiliApiException(msg.ifBlank { "App 搜索 gRPC 状态异常（$headerStatus）" }, headerStatus)
                }
                val bytes = response.body?.bytes() ?: ByteArray(0)
                val trailerStatus = runCatching { response.trailers()["grpc-status"]?.toIntOrNull() }.getOrNull()
                if (trailerStatus != null && trailerStatus != 0) {
                    val msg = decodeGrpcMessage(runCatching { response.trailers()["grpc-message"] }.getOrNull())
                    throw BilibiliApiException(msg.ifBlank { "App 搜索 gRPC 响应失败（$trailerStatus）" }, trailerStatus)
                }
                bytes
            }
        } catch (error: IOException) {
            throw BilibiliApiException("App 搜索 gRPC 网络连接失败", cause = error)
        }
        return BilibiliGrpcPlayViewClient.unwrapGrpcFrame(responseBytes)
    }

    private fun executeSignedRest(path: String, params: Map<String, String>): JsonObject {
        val now = nowSeconds()
        val session = sessionStore.read()?.takeIf { it.isUsable(now) }
        val useTvKey = session != null
        val appKey = if (useTvKey) BilibiliAppSigner.TV_APP_KEY else ANDROID_APP_KEY
        val appSec = if (useTvKey) BilibiliAppSigner.TV_APP_SEC else ANDROID_APP_SEC
        val rawParams = LinkedHashMap<String, String>(params.size + 6).apply {
            putAll(params)
            put("build", APP_BUILD.toString())
            put("mobi_app", if (useTvKey) "android_tv_yst" else "android")
            put("platform", "android")
            if (session != null) {
                put("access_key", session.accessKey)
            }
        }
        val signed = BilibiliAppSigner.sign(
            params = rawParams,
            appKey = appKey,
            appSec = appSec,
            nowSeconds = now,
        )
        val baseUrl = appRestBaseUrl.trimEnd('/').toHttpUrl()
        val url = baseUrl.newBuilder()
            .addPathSegments(path.trimStart('/'))
            .apply { signed.forEach { (k, v) -> addQueryParameter(k, v) } }
            .build()
        val buvid = buvidProvider().ifBlank { DEFAULT_BUVID }
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", APP_USER_AGENT)
            .header("buvid", buvid)
            .header("Accept", "application/json")
            .build()

        val rawBody = try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw BilibiliApiException("App 搜索接口返回 HTTP ${response.code}", response.code)
                }
                response.body?.string().orEmpty()
            }
        } catch (error: IOException) {
            throw BilibiliApiException("App 搜索网络连接失败", cause = error)
        }

        val root = try {
            json.parseToJsonElement(rawBody).jsonObject
        } catch (error: Exception) {
            throw BilibiliApiException("无法解析 App 搜索响应", cause = error)
        }
        val code = root["code"]?.jsonPrimitive?.intOrNull ?: -1
        if (code != 0) {
            val msg = root["message"]?.jsonPrimitive?.contentOrNull.orEmpty()
            throw BilibiliApiException(msg.ifBlank { "App 搜索接口错误（$code）" }, code)
        }
        return root["data"] as? JsonObject ?: throw BilibiliApiException("App 搜索接口没有返回数据")
    }

    internal companion object {
        const val GRPC_BASE_URL = "https://grpc.biliapi.net"
        const val APP_REST_BASE_URL = "https://app.bilibili.com"
        private const val USER_SEARCH_TYPE = 2
        private const val DEFAULT_PAGE_SIZE = 20
        private const val APP_BUILD = 7740200
        private const val DEFAULT_BUVID = "XY00000000000000000000000000000000000"
        private const val ANDROID_APP_KEY = "1d8b6e7d45233436"
        private const val ANDROID_APP_SEC = "560c52ccd288fed045859ed18bffd973"
        private const val APP_USER_AGENT =
            "Mozilla/5.0 BiliDroid/7.74.0 (bbcallen@gmail.com) os/android model/Pixel mobi_app/android build/7740200 channel/master innerVer/7740200 osVer/14 network/2"
        private val GRPC_MEDIA_TYPE = "application/grpc".toMediaType()
        private val ALLOWED_QUALITY_BADGES = setOf("8K", "4K", "高帧数", "杜比视界", "杜比音效", "HDR", "Hi-Res")

        internal fun encodeDeviceHeader(buvid: String): ByteArray =
            ProtoBuf.encodeToByteArray(
                GrpcDeviceHeader(
                    appId = 1,
                    build = APP_BUILD,
                    buvid = buvid,
                    mobiApp = "android",
                    platform = "android",
                    device = "android",
                    model = "Pixel",
                    brand = "google",
                    osver = "14",
                ),
            )

        internal fun decodeSearchAllReply(
            replyBytes: ByteArray,
            proto: ProtoBuf = ProtoBuf,
            includeInlineCreators: Boolean = true,
        ): SearchAllPage {
            val reply = proto.decodeFromByteArray<GrpcSearchAllResponse>(replyBytes)
            val videos = ArrayList<SearchVideo>(reply.items.size)
            val creators = ArrayList<SearchCreator>(3)

            for (item in reply.items) {
                when (item.goto) {
                    "av" -> mapGrpcVideoItem(item)?.let(videos::add)
                    "author_new", "author" -> if (includeInlineCreators) {
                        mapGrpcCreatorItem(item)?.let(creators::add)
                    }
                    // 严格丢弃 game / pedia_card_pic / alienation_card / related_search / ad / cm 等非核心卡片
                    else -> Unit
                }
            }

            val distinctVideos = videos.distinctBy { it.bvid }
            val distinctCreators = creators.distinctBy { it.mid }
            val userTotal = reply.nav.firstOrNull { it.type == USER_SEARCH_TYPE }?.total ?: distinctCreators.size
            val nextCursor = reply.pagination?.next.orEmpty().trim()
            return SearchAllPage(
                videos = distinctVideos,
                inlineCreators = distinctCreators,
                totalUserCount = userTotal,
                nextCursor = nextCursor,
                nextPage = 2,
                hasMore = nextCursor.isNotBlank() && (distinctVideos.isNotEmpty() || distinctCreators.isNotEmpty()),
                channel = SearchChannel.APP_GRPC,
            )
        }

        internal fun decodeSearchUsersReply(
            replyBytes: ByteArray,
            proto: ProtoBuf = ProtoBuf,
        ): SearchUsersPage {
            val reply = proto.decodeFromByteArray<GrpcSearchByTypeResponse>(replyBytes)
            val creators = reply.items
                .mapNotNull(::mapGrpcCreatorItem)
                .distinctBy { it.mid }
            val nextCursor = reply.pagination?.next.orEmpty().trim()
            return SearchUsersPage(
                creators = creators,
                totalCount = reply.total.takeIf { it > 0 } ?: creators.size,
                nextCursor = nextCursor,
                nextPage = 2,
                hasMore = nextCursor.isNotBlank() && creators.isNotEmpty(),
                channel = SearchChannel.APP_GRPC,
            )
        }

        internal fun parseRestSearchAll(
            data: JsonObject,
            requestedPage: Int,
            includeInlineCreators: Boolean = true,
        ): SearchAllPage {
            val items = (data["item"] as? JsonArray)
                ?: (data["items"] as? JsonArray)
                ?: JsonArray(emptyList())
            val videos = ArrayList<SearchVideo>(items.size)
            val creators = ArrayList<SearchCreator>(3)

            for (elem in items) {
                val obj = elem as? JsonObject ?: continue
                when (obj.str("goto")) {
                    "av" -> mapRestVideoItem(obj)?.let(videos::add)
                    "author_new", "author" -> if (includeInlineCreators) {
                        mapRestCreatorItem(obj)?.let(creators::add)
                    }
                    else -> Unit
                }
            }

            val distinctVideos = videos.distinctBy { it.bvid }
            val distinctCreators = creators.distinctBy { it.mid }
            val userNavTotal = (data["nav"] as? JsonArray).orEmpty()
                .firstNotNullOfOrNull { navEl ->
                    val navObj = navEl as? JsonObject ?: return@firstNotNullOfOrNull null
                    if (navObj.intVal("type") == USER_SEARCH_TYPE) navObj.intVal("total") else null
                } ?: distinctCreators.size
            val hasMore = distinctVideos.isNotEmpty() && requestedPage < MAX_REST_PAGES
            return SearchAllPage(
                videos = distinctVideos,
                inlineCreators = distinctCreators,
                totalUserCount = userNavTotal,
                nextCursor = "",
                nextPage = requestedPage + 1,
                hasMore = hasMore,
                channel = SearchChannel.APP_REST,
            )
        }

        internal fun parseRestSearchUsers(
            data: JsonObject,
            requestedPage: Int,
        ): SearchUsersPage {
            val items = (data["items"] as? JsonArray)
                ?: (data["item"] as? JsonArray)
                ?: JsonArray(emptyList())
            val creators = items.mapNotNull { elem ->
                mapRestCreatorItem(elem as? JsonObject ?: return@mapNotNull null)
            }.distinctBy { it.mid }
            val totalPages = data.intVal("pages")
            val totalCount = data.intVal("total").takeIf { it > 0 } ?: creators.size
            val hasMore = creators.isNotEmpty() && (totalPages <= 0 || requestedPage < totalPages)
            return SearchUsersPage(
                creators = creators,
                totalCount = totalCount,
                nextCursor = "",
                nextPage = requestedPage + 1,
                hasMore = hasMore,
                channel = SearchChannel.APP_REST,
            )
        }

        private fun mapGrpcVideoItem(item: GrpcSearchItem): SearchVideo? {
            val card = item.av ?: return null
            val shareVideo = card.share?.video
            val aid = item.param.trim().toLongOrNull() ?: 0L
            val bvid = shareVideo?.bvid.orEmpty().trim()
                .takeIf { it.startsWith("BV1") && it.length == 12 }
                ?: BilibiliIdCodec.aidToBvid(aid)
            if (bvid.isBlank()) return null
            val title = cleanHtml(card.title).trim()
            if (title.isBlank()) return null

            val cleanDescTime = cleanPublishedDesc(card.showCardDesc2)
            val badges = card.badges
                .map { it.text.trim() }
                .filter { it in ALLOWED_QUALITY_BADGES }
                .distinct()

            return SearchVideo(
                bvid = bvid,
                title = title,
                creatorName = cleanHtml(card.author).trim(),
                creatorId = card.mid,
                coverUrl = normalizeUrl(card.cover),
                durationText = normalizeDurationLabel(card.duration),
                publishedAtEpochSeconds = card.ptime,
                viewCount = card.play.takeIf { it > 0L } ?: parsePlayCount(card.viewContent),
                creatorAvatar = normalizeUrl(card.face),
                danmakuCount = card.danmaku.coerceAtLeast(0L),
                publishedText = cleanDescTime,
                badges = badges,
                cid = shareVideo?.cid ?: 0L,
            )
        }

        private fun mapGrpcCreatorItem(item: GrpcSearchItem): SearchCreator? {
            item.authorNew?.let { card ->
                val mid = card.mid.takeIf { it > 0L } ?: item.param.trim().toLongOrNull() ?: 0L
                val name = cleanHtml(card.title).trim()
                if (mid <= 0L || name.isBlank()) return null
                val verifyType = card.officialVerify?.type?.takeIf { it == 0 || it == 1 } ?: -1
                return SearchCreator(
                    mid = mid,
                    name = name,
                    avatarUrl = normalizeUrl(card.cover),
                    sign = card.sign.trim(),
                    followerCount = card.fans.coerceAtLeast(0L),
                    videoCount = card.archives.coerceAtLeast(0),
                    officialVerify = card.officialVerify?.desc.orEmpty().trim(),
                    officialType = verifyType,
                    level = card.level.coerceIn(0, 6),
                    isVip = (card.vip?.status ?: 0) == 1 && (card.vip?.type ?: 0) > 0,
                    isFollowed = isRelationFollowedStatus(card.relation?.status ?: 0),
                    roomId = card.roomId.coerceAtLeast(0L),
                )
            }
            item.author?.let { card ->
                val mid = item.param.trim().toLongOrNull() ?: 0L
                val name = cleanHtml(card.title).trim()
                if (mid <= 0L || name.isBlank()) return null
                val verifyType = card.officialVerify?.type?.takeIf { it == 0 || it == 1 } ?: -1
                return SearchCreator(
                    mid = mid,
                    name = name,
                    avatarUrl = normalizeUrl(card.cover),
                    sign = card.sign.trim(),
                    followerCount = card.fans.coerceAtLeast(0L),
                    videoCount = card.archives.coerceAtLeast(0),
                    officialVerify = card.officialVerify?.desc.orEmpty().trim(),
                    officialType = verifyType,
                    level = card.level.coerceIn(0, 6),
                    isVip = (card.vip?.status ?: 0) == 1 && (card.vip?.type ?: 0) > 0,
                    roomId = card.roomId.coerceAtLeast(0L),
                )
            }
            return null
        }

        private fun mapRestVideoItem(obj: JsonObject): SearchVideo? {
            if (obj["is_ad"]?.jsonPrimitive?.booleanOrNull == true) return null
            val shareVideo = (obj["share"] as? JsonObject)?.get("video") as? JsonObject
            val aid = obj.str("param").trim().toLongOrNull() ?: obj.longVal("aid")
            val bvid = shareVideo?.str("bvid").orEmpty().trim()
                .ifBlank { obj.str("bvid").trim() }
                .takeIf { it.startsWith("BV1") && it.length == 12 }
                ?: BilibiliIdCodec.aidToBvid(aid)
            if (bvid.isBlank()) return null
            val title = cleanHtml(obj.str("title")).trim()
            if (title.isBlank()) return null

            val viewCount = obj.longVal("play").takeIf { it > 0L }
                ?: parsePlayCount(obj.str("view_content"))
            val badges = (obj["badges"] as? JsonArray).orEmpty().mapNotNull { el ->
                (el as? JsonObject)?.str("text")?.trim()?.takeIf { it in ALLOWED_QUALITY_BADGES }
            }.distinct()

            return SearchVideo(
                bvid = bvid,
                title = title,
                creatorName = cleanHtml(obj.str("author")).trim(),
                creatorId = obj.longVal("mid"),
                coverUrl = normalizeUrl(obj.str("cover").ifBlank { obj.str("pic") }),
                durationText = normalizeDurationLabel(obj.str("duration")),
                publishedAtEpochSeconds = obj.longVal("ptime").takeIf { it > 0L } ?: obj.longVal("pubdate"),
                viewCount = viewCount,
                creatorAvatar = normalizeUrl(obj.str("face").ifBlank { obj.str("upic") }),
                danmakuCount = obj.longVal("danmaku").coerceAtLeast(0L),
                publishedText = cleanPublishedDesc(obj.str("show_card_desc_2")),
                badges = badges,
                cid = shareVideo?.longVal("cid") ?: 0L,
            )
        }

        private fun mapRestCreatorItem(obj: JsonObject): SearchCreator? {
            val mid = obj.longVal("mid").takeIf { it > 0L }
                ?: obj.str("param").trim().toLongOrNull()
                ?: 0L
            val name = cleanHtml(obj.str("title").ifBlank { obj.str("uname") }).trim()
            if (mid <= 0L || name.isBlank()) return null
            val official = obj["official_verify"] as? JsonObject
            val rawOfficialType = official?.intVal("type") ?: -1
            val officialType = if (rawOfficialType == 0 || rawOfficialType == 1) rawOfficialType else -1
            val vip = obj["vip"] as? JsonObject
            val relation = obj["relation"] as? JsonObject
            return SearchCreator(
                mid = mid,
                name = name,
                avatarUrl = normalizeUrl(obj.str("cover").ifBlank { obj.str("upic") }),
                sign = obj.str("sign").ifBlank { obj.str("usign") }.trim(),
                followerCount = obj.longVal("fans").coerceAtLeast(0L),
                videoCount = obj.intVal("archives").takeIf { it > 0 } ?: obj.intVal("videos"),
                officialVerify = official?.str("desc").orEmpty().trim(),
                officialType = officialType,
                level = obj.intVal("level").coerceIn(0, 6),
                isVip = (vip?.intVal("status") ?: 0) == 1 && (vip?.intVal("type") ?: 0) > 0,
                isFollowed = isRelationFollowedStatus(relation?.intVal("status") ?: 0),
                roomId = obj.longVal("roomid").coerceAtLeast(0L),
            )
        }

        private fun isRelationFollowedStatus(status: Int): Boolean =
            status == 2 || status == 3 || status == 4

        private fun cleanPublishedDesc(raw: String): String =
            raw.trim().trimStart('·', '•', ' ').trim()

        private fun normalizeDurationLabel(raw: String): String =
            raw.trim()

        private fun decodeGrpcMessage(raw: String?): String {
            if (raw.isNullOrBlank()) return ""
            return runCatching { URLDecoder.decode(raw, Charsets.UTF_8.name()) }.getOrDefault(raw)
        }

        private fun JsonObject.str(key: String): String =
            this[key]?.jsonPrimitive?.contentOrNull.orEmpty()

        private fun JsonObject.longVal(key: String): Long =
            this[key]?.jsonPrimitive?.longOrNull ?: 0L

        private fun JsonObject.intVal(key: String): Int =
            this[key]?.jsonPrimitive?.intOrNull ?: 0

        private const val MAX_REST_PAGES = 50
    }
}

@Serializable
private data class GrpcDeviceHeader(
    @ProtoNumber(1) val appId: Int = 1,
    @ProtoNumber(2) val build: Int = 7740200,
    @ProtoNumber(3) val buvid: String = "",
    @ProtoNumber(4) val mobiApp: String = "android",
    @ProtoNumber(5) val platform: String = "android",
    @ProtoNumber(6) val device: String = "android",
    @ProtoNumber(7) val model: String = "Pixel",
    @ProtoNumber(8) val brand: String = "google",
    @ProtoNumber(10) val osver: String = "14",
)

@Serializable
private data class GrpcSearchPagination(
    @ProtoNumber(1) val pageSize: Int = 20,
    @ProtoNumber(2) val next: String = "",
)

@Serializable
private data class GrpcPaginationReply(
    @ProtoNumber(1) val next: String = "",
)

@Serializable
private data class GrpcSearchAllRequest(
    @ProtoNumber(1) val keyword: String = "",
    @ProtoNumber(2) val order: Int = 0,
    @ProtoNumber(10) val pagination: GrpcSearchPagination? = null,
)

@Serializable
private data class GrpcSearchByTypeRequest(
    @ProtoNumber(1) val type: Int = 2,
    @ProtoNumber(2) val keyword: String = "",
    @ProtoNumber(5) val userType: Int = 0,
    @ProtoNumber(6) val userSort: Int = 0,
    @ProtoNumber(7) val pagination: GrpcSearchPagination? = null,
)

@Serializable
private data class GrpcSearchNav(
    @ProtoNumber(1) val name: String = "",
    @ProtoNumber(2) val total: Int = 0,
    @ProtoNumber(3) val pages: Int = 0,
    @ProtoNumber(4) val type: Int = 0,
)

@Serializable
private data class GrpcSearchAllResponse(
    @ProtoNumber(1) val keyword: String = "",
    @ProtoNumber(2) val trackid: String = "",
    @ProtoNumber(3) val nav: List<GrpcSearchNav> = emptyList(),
    @ProtoNumber(4) val items: List<GrpcSearchItem> = emptyList(),
    @ProtoNumber(11) val pagination: GrpcPaginationReply? = null,
)

@Serializable
private data class GrpcSearchByTypeResponse(
    @ProtoNumber(1) val trackid: String = "",
    @ProtoNumber(2) val pages: Int = 0,
    @ProtoNumber(5) val total: Int = 0,
    @ProtoNumber(6) val items: List<GrpcSearchItem> = emptyList(),
    @ProtoNumber(7) val pagination: GrpcPaginationReply? = null,
)

@Serializable
private data class GrpcSearchItem(
    @ProtoNumber(1) val uri: String = "",
    @ProtoNumber(2) val param: String = "",
    @ProtoNumber(3) val goto: String = "",
    @ProtoNumber(4) val linkType: String = "",
    @ProtoNumber(5) val position: Int = 0,
    @ProtoNumber(23) val authorNew: GrpcSearchAuthorNewCard? = null,
    @ProtoNumber(36) val author: GrpcSearchUpperCard? = null,
    @ProtoNumber(37) val av: GrpcSearchVideoCard? = null,
)

@Serializable
private data class GrpcSearchVideoCard(
    @ProtoNumber(1) val title: String = "",
    @ProtoNumber(2) val cover: String = "",
    @ProtoNumber(6) val share: GrpcSharePlane? = null,
    @ProtoNumber(8) val play: Long = 0L,
    @ProtoNumber(9) val danmaku: Long = 0L,
    @ProtoNumber(10) val author: String = "",
    @ProtoNumber(12) val duration: String = "",
    @ProtoNumber(14) val mid: Long = 0L,
    @ProtoNumber(16) val showCardDesc2: String = "",
    @ProtoNumber(22) val face: String = "",
    @ProtoNumber(23) val ptime: Long = 0L,
    @ProtoNumber(24) val viewContent: String = "",
    @ProtoNumber(35) val badges: List<GrpcReasonBadge> = emptyList(),
)

@Serializable
private data class GrpcSharePlane(
    @ProtoNumber(1) val type: String = "",
    @ProtoNumber(2) val video: GrpcShareVideo? = null,
)

@Serializable
private data class GrpcShareVideo(
    @ProtoNumber(1) val bvid: String = "",
    @ProtoNumber(2) val cid: Long = 0L,
)

@Serializable
private data class GrpcReasonBadge(
    @ProtoNumber(1) val text: String = "",
)

@Serializable
private data class GrpcSearchAuthorNewCard(
    @ProtoNumber(1) val title: String = "",
    @ProtoNumber(2) val cover: String = "",
    @ProtoNumber(6) val fans: Long = 0L,
    @ProtoNumber(7) val level: Int = 0,
    @ProtoNumber(8) val sign: String = "",
    @ProtoNumber(10) val archives: Int = 0,
    @ProtoNumber(11) val mid: Long = 0L,
    @ProtoNumber(12) val roomId: Long = 0L,
    @ProtoNumber(13) val relation: GrpcRelation? = null,
    @ProtoNumber(14) val officialVerify: GrpcOfficialVerify? = null,
    @ProtoNumber(29) val vip: GrpcVipInfo? = null,
)

@Serializable
private data class GrpcSearchUpperCard(
    @ProtoNumber(1) val title: String = "",
    @ProtoNumber(2) val cover: String = "",
    @ProtoNumber(3) val sign: String = "",
    @ProtoNumber(4) val fans: Long = 0L,
    @ProtoNumber(5) val archives: Int = 0,
    @ProtoNumber(7) val roomId: Long = 0L,
    @ProtoNumber(8) val officialVerify: GrpcOfficialVerify? = null,
    @ProtoNumber(14) val level: Int = 0,
    @ProtoNumber(16) val vip: GrpcVipInfo? = null,
)

@Serializable
private data class GrpcRelation(
    @ProtoNumber(1) val status: Int = 0,
)

@Serializable
private data class GrpcOfficialVerify(
    @ProtoNumber(1) val type: Int = -1,
    @ProtoNumber(2) val desc: String = "",
)

@Serializable
private data class GrpcVipInfo(
    @ProtoNumber(1) val type: Int = 0,
    @ProtoNumber(2) val status: Int = 0,
)
