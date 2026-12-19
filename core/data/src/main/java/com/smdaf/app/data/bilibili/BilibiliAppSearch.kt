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
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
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
import java.util.concurrent.TimeUnit

/** B 站 App 端首页推荐流单页返回结果（参考 PiliPlus / PiliNara `x/v2/feed/index`）。 */
data class AppFeedPage(
    val items: List<RecommendationCandidate>,
    val nextIdx: Long = 0L,
)

/**
 * B 站原生移动端客户端（搜索 + App 端首页推荐推送）：
 * - 搜索：App gRPC（Protobuf + Header 缓存）与签名 REST v2 双通道，fast-fail 超时控制；
 * - 推荐：参考 PiliPlus / PiliNara 接入 `app.bilibili.com/x/v2/feed/index`，支持登录 `access_key` 与游客态；
 * - 严格剥离广告、推广、游戏卡、直播卡与竖屏短视频，只保留横版常规视频（`av`）与 UP 主卡片。
 */
class BilibiliAppSearchClient(
    client: OkHttpClient,
    private val json: Json,
    private val sessionStore: BilibiliAppSessionStorage,
    private val buvidProvider: () -> String = { DEFAULT_BUVID },
    private val grpcBaseUrl: String = GRPC_BASE_URL,
    private val appRestBaseUrl: String = APP_REST_BASE_URL,
    private val nowSeconds: () -> Long = { System.currentTimeMillis() / 1000L },
) {
    private val fastClient: OkHttpClient = client.newBuilder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .callTimeout(8, TimeUnit.SECONDS)
        .build()
    private val proto = ProtoBuf { encodeDefaults = false }
    @Volatile
    private var cachedGrpcHeaders: GrpcHeaderCache? = null
    @Volatile
    private var guestCooldown: Pair<String, Long>? = null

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
                pagination = GrpcSearchPagination(pageSize.coerceIn(1, 30), cursor.trim()),
            ),
        )
        val payload = executeGrpc("${grpcBaseUrl.trimEnd('/')}/bilibili.polymer.app.search.v1.Search/SearchAll", reqBytes)
        decodeSearchAllReply(payload, proto, includeInlineCreators = cursor.isBlank() && sort == SearchVideoSort.DEFAULT)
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
                pagination = GrpcSearchPagination(pageSize.coerceIn(1, 30), cursor.trim()),
            ),
        )
        val payload = executeGrpc("${grpcBaseUrl.trimEnd('/')}/bilibili.polymer.app.search.v1.Search/SearchByType", reqBytes)
        decodeSearchUsersReply(payload, proto)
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
            if (sort != SearchVideoSort.DEFAULT) put("order", sort.appRestOrder)
        }
        parseRestSearchAll(
            data = executeSignedRest("x/v2/search", params),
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
        parseRestSearchUsers(executeSignedRest("x/v2/search/type", params), safePage)
    }

    /** 参考 PiliPlus / PiliNara 调用 B 站 App 端首页推荐流 `app.bilibili.com/x/v2/feed/index`。 */
    suspend fun fetchAppFeed(
        idx: Long = 0L,
        pull: Boolean = true,
        flush: Int = 0,
        column: Int = 4,
    ): AppFeedPage = withContext(Dispatchers.IO) {
        val params = mapOf(
            "idx" to idx.coerceAtLeast(0L).toString(),
            "pull" to pull.toString(),
            "flush" to flush.toString(),
            "column" to column.toString(),
            "login_event" to if (pull && idx <= 0L) "2" else "0",
            "network" to "wifi",
            "fnval" to "4048",
            "fnver" to "0",
            "fourk" to "1",
            "qn" to "64",
        )
        val now = nowSeconds()
        val accessKey = sessionStore.read()?.takeIf { it.isUsable(now) }?.accessKey.orEmpty()
        val guestOnly = guestCooldown?.let { it.first == accessKey && now < it.second } == true
        val data = if (guestOnly) {
            executeSignedRest(path = "x/v2/feed/index", params = params, preferAndroidKey = true, allowSession = false)
        } else {
            try {
                executeSignedRest(path = "x/v2/feed/index", params = params, preferAndroidKey = true)
            } catch (error: BilibiliApiException) {
                // 若部分账号/网络对 Android Key + TV access_key 返回鉴权错误，自动降级为游客态重试一次
                if (error.code == -3 || error.code == -101 || error.code == -403) {
                    executeSignedRest(path = "x/v2/feed/index", params = params, preferAndroidKey = true, allowSession = false)
                        .also { guestCooldown = accessKey to (nowSeconds() + GUEST_COOLDOWN_SECONDS) }
                } else {
                    throw error
                }
            }
        }
        parseAppFeed(data)
    }

    suspend fun searchRecommendationCandidates(
        query: String,
        order: String = "totalrank",
        page: Int = 1,
        recallSource: RecallSource = RecallSource.TAG_SEARCH,
    ): List<RecommendationCandidate> {
        val sort = when (order) {
            "pubdate" -> SearchVideoSort.PUBDATE
            "click", "view" -> SearchVideoSort.VIEW
            "dm", "danmaku" -> SearchVideoSort.DANMAKU
            else -> SearchVideoSort.DEFAULT
        }
        val videos = searchAllRest(query, page.coerceAtLeast(1), sort).videos
        return videos.map { v ->
            RecommendationCandidate(
                bvid = v.bvid,
                aid = BilibiliIdCodec.bvidToAid(v.bvid),
                title = v.title,
                creatorName = v.creatorName,
                creatorId = v.creatorId,
                creatorAvatar = v.creatorAvatar,
                isOfficialAccount = v.creatorName.contains("官方"),
                coverUrl = v.coverUrl,
                durationSeconds = parseDurationSeconds(v.durationText),
                durationText = v.durationText,
                publishedAtEpochSeconds = v.publishedAtEpochSeconds,
                stat = VideoStat(view = v.viewCount, danmaku = v.danmakuCount),
                recallSource = recallSource,
            )
        }
    }

    private fun grpcHeaders(accessKey: String, buvid: String): GrpcHeaderCache {
        cachedGrpcHeaders?.takeIf { it.accessKey == accessKey && it.buvid == buvid }?.let { return it }
        return GrpcHeaderCache(
            accessKey = accessKey,
            buvid = buvid,
            metadataBin = BilibiliGrpcWire.encodeBase64NoPad(BilibiliGrpcWire.encodeMetadataHeader(accessKey, buvid)),
            deviceBin = BilibiliGrpcWire.encodeBase64NoPad(encodeDeviceHeader(buvid)),
        ).also { cachedGrpcHeaders = it }
    }

    private suspend fun executeGrpc(url: String, requestBytes: ByteArray): ByteArray {
        val accessKey = sessionStore.read()?.takeIf { it.isUsable(nowSeconds()) }?.accessKey.orEmpty()
        val buvid = buvidProvider().ifBlank { DEFAULT_BUVID }
        val headers = grpcHeaders(accessKey, buvid)
        val req = Request.Builder()
            .url(url)
            .post(BilibiliGrpcWire.wrapGrpcFrame(requestBytes).toRequestBody(GRPC_MEDIA_TYPE))
            .header("Content-Type", "application/grpc")
            .header("te", "trailers")
            .header("grpc-encoding", "identity")
            .header("grpc-accept-encoding", "identity,gzip")
            .header("x-bili-metadata-bin", headers.metadataBin)
            .header("x-bili-device-bin", headers.deviceBin)
            .header("x-bili-network-bin", "")
            .header("x-bili-fawkes-req-bin", "")
            .header("x-bili-locale-bin", "")
            .header("x-bili-aurora-eid", "")
            .header("buvid", buvid)
            .header("User-Agent", APP_USER_AGENT)
            .apply { if (accessKey.isNotBlank()) header("authorization", "identify_v1 $accessKey") }
            .build()

        val responseBytes = try {
            awaitCall(fastClient.newCall(req)).use { res ->
                if (!res.isSuccessful) throw BilibiliApiException("App gRPC 返回 HTTP ${res.code}", res.code)
                res.header("grpc-status")?.toIntOrNull()?.takeIf { it != 0 }?.let { status ->
                    throw BilibiliApiException(decodeGrpcMessage(res.header("grpc-message")).ifBlank { "App gRPC 状态异常（$status）" }, status)
                }
                val bytes = res.body?.bytes() ?: ByteArray(0)
                runCatching { res.trailers()["grpc-status"]?.toIntOrNull() }.getOrNull()?.takeIf { it != 0 }?.let { status ->
                    val msg = decodeGrpcMessage(runCatching { res.trailers()["grpc-message"] }.getOrNull())
                    throw BilibiliApiException(msg.ifBlank { "App gRPC 响应失败（$status）" }, status)
                }
                bytes
            }
        } catch (error: IOException) {
            throw BilibiliApiException("App gRPC 网络连接失败", cause = error)
        }
        return BilibiliGrpcWire.unwrapGrpcFrame(responseBytes)
    }

    private suspend fun executeSignedRest(
        path: String,
        params: Map<String, String>,
        preferAndroidKey: Boolean = false,
        allowSession: Boolean = true,
    ): JsonObject {
        val now = nowSeconds()
        val session = if (allowSession) sessionStore.read()?.takeIf { it.isUsable(now) } else null
        val useTvKey = session != null && !preferAndroidKey
        val signed = BilibiliAppSigner.sign(
            params = LinkedHashMap<String, String>(params.size + 6).apply {
                putAll(params)
                put("build", APP_BUILD.toString())
                put("mobi_app", if (useTvKey) "android_tv_yst" else "android")
                put("platform", "android")
                if (preferAndroidKey) put("device", "android")
                if (session != null) put("access_key", session.accessKey)
            },
            appKey = if (useTvKey) BilibiliAppSigner.TV_APP_KEY else ANDROID_APP_KEY,
            appSec = if (useTvKey) BilibiliAppSigner.TV_APP_SEC else ANDROID_APP_SEC,
            nowSeconds = now,
        )
        val url = appRestBaseUrl.trimEnd('/').toHttpUrl().newBuilder()
            .addPathSegments(path.trimStart('/'))
            .apply { signed.forEach { (k, v) -> addQueryParameter(k, v) } }
            .build()
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", APP_USER_AGENT)
            .header("buvid", buvidProvider().ifBlank { DEFAULT_BUVID })
            .header("Accept", "application/json")
            .build()
        val rawBody = try {
            awaitCall(fastClient.newCall(req)).use { res ->
                if (!res.isSuccessful) throw BilibiliApiException("App 接口返回 HTTP ${res.code}", res.code)
                res.body?.string().orEmpty()
            }
        } catch (error: IOException) {
            throw BilibiliApiException("App 网络连接失败", cause = error)
        }
        val root = try {
            json.parseToJsonElement(rawBody).jsonObject
        } catch (error: Exception) {
            throw BilibiliApiException("无法解析 App 响应", cause = error)
        }
        val code = root["code"]?.jsonPrimitive?.intOrNull ?: -1
        if (code != 0) {
            throw BilibiliApiException(root["message"]?.jsonPrimitive?.contentOrNull.orEmpty().ifBlank { "App 接口错误（$code）" }, code)
        }
        return root["data"] as? JsonObject ?: throw BilibiliApiException("App 接口没有返回数据")
    }

    private data class GrpcHeaderCache(
        val accessKey: String,
        val buvid: String,
        val metadataBin: String,
        val deviceBin: String,
    )

    internal companion object {
        const val GRPC_BASE_URL = "https://grpc.biliapi.net"
        const val APP_REST_BASE_URL = "https://app.bilibili.com"
        private const val USER_SEARCH_TYPE = 2
        private const val DEFAULT_PAGE_SIZE = 20
        private const val APP_BUILD = 7740200
        private const val MAX_REST_PAGES = 50
        private const val GUEST_COOLDOWN_SECONDS = 300L
        private const val DEFAULT_BUVID = "XY00000000000000000000000000000000000"
        private const val ANDROID_APP_KEY = "1d8b6e7d45233436"
        private const val ANDROID_APP_SEC = "560c52ccd288fed045859ed18bffd973"
        private const val APP_USER_AGENT =
            "Mozilla/5.0 BiliDroid/7.74.0 (bbcallen@gmail.com) os/android model/Pixel mobi_app/android build/7740200 channel/master innerVer/7740200 osVer/14 network/2"
        private val GRPC_MEDIA_TYPE = "application/grpc".toMediaType()
        private val ALLOWED_QUALITY_BADGES = setOf("8K", "4K", "高帧数", "杜比视界", "杜比音效", "HDR", "Hi-Res")

        internal fun encodeDeviceHeader(buvid: String): ByteArray = ProtoBuf.encodeToByteArray(
            GrpcDeviceHeader(buvid = buvid),
        )

        internal fun parseAppFeed(data: JsonObject): AppFeedPage {
            val rawItems = (data["items"] as? JsonArray).orEmpty()
            val out = ArrayList<RecommendationCandidate>(rawItems.size)
            var lastIdx = 0L
            for (el in rawItems) {
                val obj = el as? JsonObject ?: continue
                val idx = obj.longVal("idx")
                if (idx > 0L) lastIdx = idx
                mapAppFeedItem(obj)?.let(out::add)
            }
            return AppFeedPage(items = out.distinctBy { it.bvid }, nextIdx = lastIdx)
        }

        private fun mapAppFeedItem(obj: JsonObject): RecommendationCandidate? {
            val cardGoto = obj.str("card_goto").ifBlank { obj.str("goto") }
            if (cardGoto != "av") return null
            obj["can_play"]?.takeUnless { it is JsonNull }?.let { raw ->
                val prim = raw as? JsonPrimitive ?: return null
                val playable = if (prim.isString) prim.content == "1" else prim.booleanOrNull ?: (prim.content == "1")
                if (!playable) return null
            }
            if (obj["is_ad"]?.jsonPrimitive?.booleanOrNull == true) return null
            val adInfo = obj["ad_info"] as? JsonObject
            if (adInfo != null && adInfo.isNotEmpty()) return null
            val cardType = obj.str("card_type").lowercase()
            if (cardType.contains("ad") || cardType.contains("cm") || cardType.contains("vertical") || cardType.contains("banner")) {
                return null
            }
            val playerArgs = obj["player_args"] as? JsonObject
            val args = obj["args"] as? JsonObject
            val aid = playerArgs?.longVal("aid")?.takeIf { it > 0L }
                ?: obj.str("param").trim().toLongOrNull()
                ?: 0L
            val bvid = obj.str("bvid").trim().takeIf { it.startsWith("BV1") && it.length == 12 }
                ?: BilibiliIdCodec.aidToBvid(aid)
            val title = cleanHtml(obj.str("title")).trim()
            if (bvid.isBlank() || title.isBlank()) return null

            val durationText = obj.str("cover_right_text").trim()
            val durationSec = playerArgs?.longVal("duration")?.takeIf { it > 0L } ?: parseDurationSeconds(durationText)
            val creatorName = args?.str("up_name").orEmpty()
                .ifBlank { (obj["desc_button"] as? JsonObject)?.str("text").orEmpty() }
                .ifBlank { obj.str("desc") }
                .trim()
            val creatorAvatar = ((obj["mask"] as? JsonObject)?.get("avatar") as? JsonObject)?.str("cover").orEmpty()
                .ifBlank { (obj["avatar"] as? JsonObject)?.str("cover").orEmpty() }
            val tname = args?.str("tname").orEmpty().trim()
            return RecommendationCandidate(
                bvid = bvid,
                aid = aid.takeIf { it > 0L } ?: BilibiliIdCodec.bvidToAid(bvid),
                title = title,
                creatorName = creatorName,
                creatorId = args?.longVal("up_id") ?: 0L,
                creatorAvatar = normalizeUrl(creatorAvatar),
                coverUrl = normalizeUrl(obj.str("cover")),
                durationSeconds = durationSec,
                durationText = durationText,
                publishedAtEpochSeconds = obj.longVal("ptime"),
                tname = tname,
                stat = VideoStat(
                    view = parsePlayCount(obj.str("cover_left_text_1")),
                    danmaku = parsePlayCount(obj.str("cover_left_text_2")),
                ),
                tags = if (tname.isNotEmpty()) listOf(tname) else emptyList(),
            )
        }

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
                    "author_new", "author" -> if (includeInlineCreators) mapGrpcCreatorItem(item)?.let(creators::add)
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

        internal fun decodeSearchUsersReply(replyBytes: ByteArray, proto: ProtoBuf = ProtoBuf): SearchUsersPage {
            val reply = proto.decodeFromByteArray<GrpcSearchByTypeResponse>(replyBytes)
            val creators = reply.items.mapNotNull(::mapGrpcCreatorItem).distinctBy { it.mid }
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
            val items = (data["item"] as? JsonArray) ?: (data["items"] as? JsonArray) ?: JsonArray(emptyList())
            val videos = ArrayList<SearchVideo>(items.size)
            val creators = ArrayList<SearchCreator>(3)
            for (elem in items) {
                val obj = elem as? JsonObject ?: continue
                when (obj.str("goto")) {
                    "av" -> mapRestVideoItem(obj)?.let(videos::add)
                    "author_new", "author" -> if (includeInlineCreators) mapRestCreatorItem(obj)?.let(creators::add)
                }
            }
            val distinctVideos = videos.distinctBy { it.bvid }
            val distinctCreators = creators.distinctBy { it.mid }
            val userNavTotal = (data["nav"] as? JsonArray).orEmpty().firstNotNullOfOrNull { el ->
                (el as? JsonObject)?.takeIf { it.intVal("type") == USER_SEARCH_TYPE }?.intVal("total")
            } ?: distinctCreators.size
            return SearchAllPage(
                videos = distinctVideos,
                inlineCreators = distinctCreators,
                totalUserCount = userNavTotal,
                nextPage = requestedPage + 1,
                hasMore = distinctVideos.isNotEmpty() && requestedPage < MAX_REST_PAGES,
                channel = SearchChannel.APP_REST,
            )
        }

        internal fun parseRestSearchUsers(data: JsonObject, requestedPage: Int): SearchUsersPage {
            val items = (data["items"] as? JsonArray) ?: (data["item"] as? JsonArray) ?: JsonArray(emptyList())
            val creators = items.mapNotNull { (it as? JsonObject)?.let(::mapRestCreatorItem) }.distinctBy { it.mid }
            val totalPages = data.intVal("pages")
            return SearchUsersPage(
                creators = creators,
                totalCount = data.intVal("total").takeIf { it > 0 } ?: creators.size,
                nextPage = requestedPage + 1,
                hasMore = creators.isNotEmpty() && (totalPages <= 0 || requestedPage < totalPages),
                channel = SearchChannel.APP_REST,
            )
        }

        private fun mapGrpcVideoItem(item: GrpcSearchItem): SearchVideo? {
            val card = item.av ?: return null
            val shareVideo = card.share?.video
            val bvid = shareVideo?.bvid.orEmpty().trim().takeIf { it.startsWith("BV1") && it.length == 12 }
                ?: BilibiliIdCodec.aidToBvid(item.param.trim().toLongOrNull() ?: 0L)
            val title = cleanHtml(card.title).trim()
            if (bvid.isBlank() || title.isBlank()) return null
            return SearchVideo(
                bvid = bvid,
                title = title,
                creatorName = cleanHtml(card.author).trim(),
                creatorId = card.mid,
                coverUrl = normalizeUrl(card.cover),
                durationText = card.duration.trim(),
                publishedAtEpochSeconds = card.ptime,
                viewCount = card.play.takeIf { it > 0L } ?: parsePlayCount(card.viewContent),
                creatorAvatar = normalizeUrl(card.face),
                danmakuCount = card.danmaku.coerceAtLeast(0L),
                publishedText = card.showCardDesc2.trim().trimStart('·', '•', ' ').trim(),
                badges = card.badges.map { it.text.trim() }.filter { it in ALLOWED_QUALITY_BADGES }.distinct(),
                cid = shareVideo?.cid ?: 0L,
            )
        }

        private fun mapGrpcCreatorItem(item: GrpcSearchItem): SearchCreator? {
            item.authorNew?.let { c ->
                val mid = c.mid.takeIf { it > 0L } ?: item.param.trim().toLongOrNull() ?: 0L
                val name = cleanHtml(c.title).trim()
                if (mid <= 0L || name.isBlank()) return null
                return SearchCreator(
                    mid = mid, name = name, avatarUrl = normalizeUrl(c.cover), sign = c.sign.trim(),
                    followerCount = c.fans.coerceAtLeast(0L), videoCount = c.archives.coerceAtLeast(0),
                    officialVerify = c.officialVerify?.desc.orEmpty().trim(),
                    officialType = c.officialVerify?.type?.takeIf { it == 0 || it == 1 } ?: -1,
                    level = c.level.coerceIn(0, 6),
                    isVip = (c.vip?.status ?: 0) == 1 && (c.vip?.type ?: 0) > 0,
                    isFollowed = isRelationFollowed(c.relation?.status ?: 0),
                    roomId = c.roomId.coerceAtLeast(0L),
                )
            }
            return item.author?.let { c ->
                val mid = item.param.trim().toLongOrNull() ?: 0L
                val name = cleanHtml(c.title).trim()
                if (mid <= 0L || name.isBlank()) return null
                SearchCreator(
                    mid = mid, name = name, avatarUrl = normalizeUrl(c.cover), sign = c.sign.trim(),
                    followerCount = c.fans.coerceAtLeast(0L), videoCount = c.archives.coerceAtLeast(0),
                    officialVerify = c.officialVerify?.desc.orEmpty().trim(),
                    officialType = c.officialVerify?.type?.takeIf { it == 0 || it == 1 } ?: -1,
                    level = c.level.coerceIn(0, 6),
                    isVip = (c.vip?.status ?: 0) == 1 && (c.vip?.type ?: 0) > 0,
                    roomId = c.roomId.coerceAtLeast(0L),
                )
            }
        }

        private fun mapRestVideoItem(obj: JsonObject): SearchVideo? {
            if (obj["is_ad"]?.jsonPrimitive?.booleanOrNull == true) return null
            val shareVideo = (obj["share"] as? JsonObject)?.get("video") as? JsonObject
            val aid = obj.str("param").trim().toLongOrNull() ?: obj.longVal("aid")
            val bvid = shareVideo?.str("bvid").orEmpty().trim().ifBlank { obj.str("bvid").trim() }
                .takeIf { it.startsWith("BV1") && it.length == 12 } ?: BilibiliIdCodec.aidToBvid(aid)
            val title = cleanHtml(obj.str("title")).trim()
            if (bvid.isBlank() || title.isBlank()) return null
            return SearchVideo(
                bvid = bvid,
                title = title,
                creatorName = cleanHtml(obj.str("author")).trim(),
                creatorId = obj.longVal("mid"),
                coverUrl = normalizeUrl(obj.str("cover").ifBlank { obj.str("pic") }),
                durationText = obj.str("duration").trim(),
                publishedAtEpochSeconds = obj.longVal("ptime").takeIf { it > 0L } ?: obj.longVal("pubdate"),
                viewCount = obj.longVal("play").takeIf { it > 0L } ?: parsePlayCount(obj.str("view_content")),
                creatorAvatar = normalizeUrl(obj.str("face").ifBlank { obj.str("upic") }),
                danmakuCount = obj.longVal("danmaku").coerceAtLeast(0L),
                publishedText = obj.str("show_card_desc_2").trim().trimStart('·', '•', ' ').trim(),
                badges = (obj["badges"] as? JsonArray).orEmpty().mapNotNull { el ->
                    (el as? JsonObject)?.str("text")?.trim()?.takeIf { it in ALLOWED_QUALITY_BADGES }
                }.distinct(),
                cid = shareVideo?.longVal("cid") ?: 0L,
            )
        }

        private fun mapRestCreatorItem(obj: JsonObject): SearchCreator? {
            val mid = obj.longVal("mid").takeIf { it > 0L } ?: obj.str("param").trim().toLongOrNull() ?: 0L
            val name = cleanHtml(obj.str("title").ifBlank { obj.str("uname") }).trim()
            if (mid <= 0L || name.isBlank()) return null
            val official = obj["official_verify"] as? JsonObject
            val vip = obj["vip"] as? JsonObject
            val relation = obj["relation"] as? JsonObject
            return SearchCreator(
                mid = mid, name = name,
                avatarUrl = normalizeUrl(obj.str("cover").ifBlank { obj.str("upic") }),
                sign = obj.str("sign").ifBlank { obj.str("usign") }.trim(),
                followerCount = obj.longVal("fans").coerceAtLeast(0L),
                videoCount = obj.intVal("archives").takeIf { it > 0 } ?: obj.intVal("videos"),
                officialVerify = official?.str("desc").orEmpty().trim(),
                officialType = official?.intVal("type")?.takeIf { it == 0 || it == 1 } ?: -1,
                level = obj.intVal("level").coerceIn(0, 6),
                isVip = (vip?.intVal("status") ?: 0) == 1 && (vip?.intVal("type") ?: 0) > 0,
                isFollowed = isRelationFollowed(relation?.intVal("status") ?: 0),
                roomId = obj.longVal("roomid").coerceAtLeast(0L),
            )
        }

        private fun isRelationFollowed(status: Int): Boolean = status in 2..4
        private fun decodeGrpcMessage(raw: String?): String =
            if (raw.isNullOrBlank()) "" else runCatching { URLDecoder.decode(raw, Charsets.UTF_8.name()) }.getOrDefault(raw)
        private fun JsonObject.str(key: String): String = this[key]?.jsonPrimitive?.contentOrNull.orEmpty()
        private fun JsonObject.longVal(key: String): Long = this[key]?.jsonPrimitive?.longOrNull ?: 0L
        private fun JsonObject.intVal(key: String): Int = this[key]?.jsonPrimitive?.intOrNull ?: 0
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
private data class GrpcSearchPagination(@ProtoNumber(1) val pageSize: Int = 20, @ProtoNumber(2) val next: String = "")
@Serializable
private data class GrpcPaginationReply(@ProtoNumber(1) val next: String = "")
@Serializable
private data class GrpcSearchAllRequest(@ProtoNumber(1) val keyword: String = "", @ProtoNumber(2) val order: Int = 0, @ProtoNumber(10) val pagination: GrpcSearchPagination? = null)
@Serializable
private data class GrpcSearchByTypeRequest(@ProtoNumber(1) val type: Int = 2, @ProtoNumber(2) val keyword: String = "", @ProtoNumber(5) val userType: Int = 0, @ProtoNumber(6) val userSort: Int = 0, @ProtoNumber(7) val pagination: GrpcSearchPagination? = null)
@Serializable
private data class GrpcSearchNav(@ProtoNumber(1) val name: String = "", @ProtoNumber(2) val total: Int = 0, @ProtoNumber(3) val pages: Int = 0, @ProtoNumber(4) val type: Int = 0)
@Serializable
private data class GrpcSearchAllResponse(@ProtoNumber(1) val keyword: String = "", @ProtoNumber(2) val trackid: String = "", @ProtoNumber(3) val nav: List<GrpcSearchNav> = emptyList(), @ProtoNumber(4) val items: List<GrpcSearchItem> = emptyList(), @ProtoNumber(11) val pagination: GrpcPaginationReply? = null)
@Serializable
private data class GrpcSearchByTypeResponse(@ProtoNumber(1) val trackid: String = "", @ProtoNumber(2) val pages: Int = 0, @ProtoNumber(5) val total: Int = 0, @ProtoNumber(6) val items: List<GrpcSearchItem> = emptyList(), @ProtoNumber(7) val pagination: GrpcPaginationReply? = null)
@Serializable
private data class GrpcSearchItem(@ProtoNumber(1) val uri: String = "", @ProtoNumber(2) val param: String = "", @ProtoNumber(3) val goto: String = "", @ProtoNumber(4) val linkType: String = "", @ProtoNumber(5) val position: Int = 0, @ProtoNumber(23) val authorNew: GrpcSearchAuthorNewCard? = null, @ProtoNumber(36) val author: GrpcSearchUpperCard? = null, @ProtoNumber(37) val av: GrpcSearchVideoCard? = null)
@Serializable
private data class GrpcSearchVideoCard(@ProtoNumber(1) val title: String = "", @ProtoNumber(2) val cover: String = "", @ProtoNumber(6) val share: GrpcSharePlane? = null, @ProtoNumber(8) val play: Long = 0L, @ProtoNumber(9) val danmaku: Long = 0L, @ProtoNumber(10) val author: String = "", @ProtoNumber(12) val duration: String = "", @ProtoNumber(14) val mid: Long = 0L, @ProtoNumber(16) val showCardDesc2: String = "", @ProtoNumber(22) val face: String = "", @ProtoNumber(23) val ptime: Long = 0L, @ProtoNumber(24) val viewContent: String = "", @ProtoNumber(35) val badges: List<GrpcReasonBadge> = emptyList())
@Serializable
private data class GrpcSharePlane(@ProtoNumber(1) val type: String = "", @ProtoNumber(2) val video: GrpcShareVideo? = null)
@Serializable
private data class GrpcShareVideo(@ProtoNumber(1) val bvid: String = "", @ProtoNumber(2) val cid: Long = 0L)
@Serializable
private data class GrpcReasonBadge(@ProtoNumber(1) val text: String = "")
@Serializable
private data class GrpcSearchAuthorNewCard(@ProtoNumber(1) val title: String = "", @ProtoNumber(2) val cover: String = "", @ProtoNumber(6) val fans: Long = 0L, @ProtoNumber(7) val level: Int = 0, @ProtoNumber(8) val sign: String = "", @ProtoNumber(10) val archives: Int = 0, @ProtoNumber(11) val mid: Long = 0L, @ProtoNumber(12) val roomId: Long = 0L, @ProtoNumber(13) val relation: GrpcRelation? = null, @ProtoNumber(14) val officialVerify: GrpcOfficialVerify? = null, @ProtoNumber(29) val vip: GrpcVipInfo? = null)
@Serializable
private data class GrpcSearchUpperCard(@ProtoNumber(1) val title: String = "", @ProtoNumber(2) val cover: String = "", @ProtoNumber(3) val sign: String = "", @ProtoNumber(4) val fans: Long = 0L, @ProtoNumber(5) val archives: Int = 0, @ProtoNumber(7) val roomId: Long = 0L, @ProtoNumber(8) val officialVerify: GrpcOfficialVerify? = null, @ProtoNumber(14) val level: Int = 0, @ProtoNumber(16) val vip: GrpcVipInfo? = null)
@Serializable
private data class GrpcRelation(@ProtoNumber(1) val status: Int = 0)
@Serializable
private data class GrpcOfficialVerify(@ProtoNumber(1) val type: Int = -1, @ProtoNumber(2) val desc: String = "")
@Serializable
private data class GrpcVipInfo(@ProtoNumber(1) val type: Int = 0, @ProtoNumber(2) val status: Int = 0)
