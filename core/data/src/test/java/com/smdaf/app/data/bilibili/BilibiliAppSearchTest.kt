@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)

package com.smdaf.app.data.bilibili

import com.smdaf.app.core.security.BilibiliAppSession
import com.smdaf.app.core.security.BilibiliAppSessionStorage
import com.smdaf.app.domain.BilibiliIdCodec
import com.smdaf.app.domain.SearchChannel
import com.smdaf.app.domain.SearchUserSort
import com.smdaf.app.domain.SearchVideoSort
import com.smdaf.app.domain.RecallSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class BilibiliAppSearchTest {
    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        explicitNulls = false
        isLenient = true
    }

    @Test
    fun `BilibiliIdCodec round-trips classic and 51-bit 15-digit aids accurately`() {
        val vectors = listOf(
            170001L to "BV17x411w7KC",
            455017605L to "BV1Q541167Qg",
            117733945515991L to "BV1EmCwzcEA5",
            116061206745034L to "BV1MxcLzyEVW",
            117732989278551L to "BV1AKkezxEh1",
        )
        for ((aid, bvid) in vectors) {
            assertEquals(bvid, BilibiliIdCodec.aidToBvid(aid))
            assertEquals(aid, BilibiliIdCodec.bvidToAid(bvid))
        }
        assertEquals("", BilibiliIdCodec.aidToBvid(0L))
        assertEquals(0L, BilibiliIdCodec.bvidToAid("invalid"))
    }

    @Test
    fun `decodeSearchAllReply parses real server wire frame strips game ads and retains cursor`() {
        val raw = Base64.getMimeDecoder().decode(
            javaClass.getResource("/fixtures/bilibili/search-all-wire.b64")!!.readText(),
        )

        val page = BilibiliAppSearchClient.decodeSearchAllReply(raw)

        assertEquals(SearchChannel.APP_GRPC, page.channel)
        assertTrue(page.hasMore)
        assertTrue(page.nextCursor.startsWith("CAIS"))
        assertEquals(1000, page.totalUserCount)

        // 置顶匹配 UP 主（剥离 keyword HTML 标签，保留官方认证、等级与粉丝/稿件数）
        assertEquals(1, page.inlineCreators.size)
        val creator = page.inlineCreators.single()
        assertEquals(1340190821L, creator.mid)
        assertEquals("崩坏星穹铁道", creator.name)
        assertEquals(6, creator.level)
        assertEquals(1, creator.officialType)
        assertTrue(creator.officialVerify.contains("官方账号"))
        assertTrue(creator.followerCount > 1_000_000L)
        assertTrue(creator.videoCount > 100)

        // 视频卡片（自动剥离 game 推广卡，保留播放量、弹幕数、发布时间与清晰度角标）
        assertEquals(2, page.videos.size)
        val firstVideo = page.videos[0]
        assertTrue(firstVideo.bvid.startsWith("BV1"))
        assertFalse(firstVideo.title.contains("<em"))
        assertTrue(firstVideo.viewCount > 0L)
        assertTrue(firstVideo.danmakuCount > 0L)
        assertTrue(firstVideo.coverUrl.startsWith("https://"))
        assertTrue(page.videos.any { "高帧数" in it.badges || "4K" in it.badges })

        // 非首屏或非默认排序时不混入置顶用户卡
        val sortedOnlyVideos = BilibiliAppSearchClient.decodeSearchAllReply(
            replyBytes = raw,
            includeInlineCreators = false,
        )
        assertTrue(sortedOnlyVideos.inlineCreators.isEmpty())
        assertEquals(2, sortedOnlyVideos.videos.size)
    }

    @Test
    fun `decodeSearchUsersReply parses real server wire frame for user tab`() {
        val raw = Base64.getMimeDecoder().decode(
            javaClass.getResource("/fixtures/bilibili/search-user-wire.b64")!!.readText(),
        )

        val page = BilibiliAppSearchClient.decodeSearchUsersReply(raw)

        assertEquals(SearchChannel.APP_GRPC, page.channel)
        assertEquals(2, page.creators.size)
        assertEquals(1000, page.totalCount)
        assertTrue(page.hasMore)
        assertTrue(page.nextCursor.startsWith("CAIS"))

        val official = page.creators[0]
        assertEquals(1340190821L, official.mid)
        assertEquals("崩坏星穹铁道", official.name)
        assertEquals(1, official.officialType)
        assertEquals(6, official.level)

        // official_verify.type = 127 在移动端表示未认证，应归一为 -1
        val normal = page.creators[1]
        assertEquals(10680644L, normal.mid)
        assertEquals(-1, normal.officialType)
    }

    @Test
    fun `parseRestSearchAll converts 15-digit aid fallback strips promotion gotos and maps stats`() {
        val data = json.parseToJsonElement(
            """
            {
              "page": 1,
              "nav": [{"name": "用户", "total": 42, "pages": 3, "type": 2}],
              "item": [
                {"goto": "game", "param": "107800", "title": "游戏推广"},
                {"goto": "related_search", "param": "12345", "title": "相关搜索"},
                {
                  "goto": "author_new",
                  "param": "1340190821",
                  "title": "崩坏<em>星穹铁道</em>",
                  "cover": "//fixture.invalid/face.jpg",
                  "sign": "愿此行，终抵群星。",
                  "fans": 12568777,
                  "archives": 342,
                  "level": 6,
                  "official_verify": {"type": 1, "desc": "官方账号"},
                  "relation": {"status": 2}
                },
                {
                  "goto": "av",
                  "param": "117733945515991",
                  "title": "S2<em>货币战争</em>现状",
                  "cover": "http://fixture.invalid/cover.jpg",
                  "author": "阿遥",
                  "mid": 3587297,
                  "play": 616542,
                  "danmaku": 841,
                  "duration": "6:03",
                  "ptime": 1796479200,
                  "show_card_desc_2": "· 2天前"
                }
              ]
            }
            """.trimIndent(),
        ).let { it as kotlinx.serialization.json.JsonObject }

        val parsed = BilibiliAppSearchClient.parseRestSearchAll(data, requestedPage = 1)

        assertEquals(SearchChannel.APP_REST, parsed.channel)
        assertEquals(42, parsed.totalUserCount)
        assertEquals(1, parsed.inlineCreators.size)
        assertTrue(parsed.inlineCreators.single().isFollowed)
        assertEquals(1, parsed.videos.size)
        val video = parsed.videos.single()
        assertEquals("BV1EmCwzcEA5", video.bvid)
        assertEquals("S2货币战争现状", video.title)
        assertEquals(616542L, video.viewCount)
        assertEquals(841L, video.danmakuCount)
        assertEquals("2天前", video.publishedText)
        assertEquals("https://fixture.invalid/cover.jpg", video.coverUrl)
    }

    @Test
    fun `searchRepository routes Tier1 gRPC to Tier2 REST to Tier3 Web and preserves pagination tier`() = runTest {
        var failGrpc = false
        var failRest = false
        var webReturnVoucherBlock = false
        val callTrace = mutableListOf<String>()
        val hintedFollows = mutableMapOf<Long, Boolean>()

        val sessionStore = object : BilibiliAppSessionStorage {
            override fun read(): BilibiliAppSession = BilibiliAppSession(accessKey = "app_token_1")
            override fun save(session: BilibiliAppSession?) = Unit
        }
        val wireAll = Base64.getMimeDecoder().decode(
            javaClass.getResource("/fixtures/bilibili/search-all-wire.b64")!!.readText(),
        )
        val wireUsers = Base64.getMimeDecoder().decode(
            javaClass.getResource("/fixtures/bilibili/search-user-wire.b64")!!.readText(),
        )

        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val host = req.url.host
                val path = req.url.encodedPath
                when {
                    host == "grpc.biliapi.net" && path.endsWith("/SearchAll") -> {
                        callTrace += "gRPC:SearchAll"
                        assertEquals("identify_v1 app_token_1", req.header("authorization"))
                        assertFalse(req.header("x-bili-device-bin").isNullOrBlank())
                        Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_2)
                            .code(200)
                            .message("OK")
                            .header("grpc-status", if (failGrpc) "14" else "0")
                            .body(BilibiliGrpcWire.wrapGrpcFrame(wireAll).toResponseBody())
                            .build()
                    }
                    host == "grpc.biliapi.net" && path.endsWith("/SearchByType") -> {
                        callTrace += "gRPC:SearchByType"
                        Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_2)
                            .code(200)
                            .message("OK")
                            .header("grpc-status", if (failGrpc) "14" else "0")
                            .body(BilibiliGrpcWire.wrapGrpcFrame(wireUsers).toResponseBody())
                            .build()
                    }
                    host == "app.bilibili.com" && path.endsWith("/x/v2/search") -> {
                        callTrace += "REST:SearchAll(pn=${req.url.queryParameter("pn")})"
                        assertEquals("app_token_1", req.url.queryParameter("access_key"))
                        assertFalse(req.url.queryParameter("sign").isNullOrBlank())
                        val status = if (failRest) 502 else 200
                        val body = """
                            {
                              "code": 0,
                              "data": {
                                "page": ${req.url.queryParameter("pn") ?: "1"},
                                "item": [
                                  {
                                    "goto": "author_new",
                                    "param": "777",
                                    "title": "REST作者",
                                    "fans": 100,
                                    "archives": 5,
                                    "relation": {"status": 2}
                                  },
                                  {
                                    "goto": "av",
                                    "param": "170001",
                                    "title": "REST视频",
                                    "author": "REST作者",
                                    "mid": 777,
                                    "play": 1234,
                                    "danmaku": 56,
                                    "duration": "03:19"
                                  }
                                ]
                              }
                            }
                        """.trimIndent()
                        Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(status)
                            .message("OK")
                            .body(body.toResponseBody("application/json".toMediaType()))
                            .build()
                    }
                    host == "app.bilibili.com" && path.endsWith("/x/v2/search/type") -> {
                        callTrace += "REST:SearchUsers(pn=${req.url.queryParameter("pn")})"
                        val status = if (failRest) 502 else 200
                        val body = """
                            {
                              "code": 0,
                              "data": {
                                "pages": 3,
                                "total": 30,
                                "items": [{"goto": "author", "param": "888", "title": "REST用户", "fans": 999, "archives": 12}]
                              }
                            }
                        """.trimIndent()
                        Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(status)
                            .message("OK")
                            .body(body.toResponseBody("application/json".toMediaType()))
                            .build()
                    }
                    path.endsWith("/x/frontend/finger/spi") -> Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body("""{"code":0,"data":{"b_3":"B3","b_4":"B4"}}""".toResponseBody("application/json".toMediaType()))
                        .build()
                    path.endsWith("/x/web-interface/nav") -> Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(
                            javaClass.getResource("/fixtures/bilibili/nav-logged-in.json")!!
                                .readText()
                                .toResponseBody("application/json".toMediaType()),
                        )
                        .build()
                    path.endsWith("/x/web-interface/wbi/search/type") -> {
                        val sType = req.url.queryParameter("search_type")
                        callTrace += "Web:$sType"
                        val body = if (webReturnVoucherBlock) {
                            """{"code":0,"data":{"v_voucher":"voucher_blocked_123"}}"""
                        } else if (sType == "bili_user") {
                            """{"code":0,"data":{"result":[{"mid":999,"uname":"Web用户","fans":50,"videos":3}]}}"""
                        } else {
                            """{"code":0,"data":{"page":1,"numPages":2,"result":[{"type":"video","bvid":"BV17x411w7KC","title":"Web视频","author":"Web作者","mid":999,"play":88,"danmaku":9,"duration":"01:00"}]}}"""
                        }
                        Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body(body.toResponseBody("application/json".toMediaType()))
                            .build()
                    }
                    else -> error("Unexpected request: ${req.url}")
                }
            }
            .build()

        val appSearch = BilibiliAppSearchClient(client = client, json = json, sessionStore = sessionStore)
        val webApi = BilibiliApi(client = client, json = json)
        val repo = BilibiliSearchRepository(
            appSearch = appSearch,
            webApi = webApi,
            onCreatorFollowHint = { mid, followed -> hintedFollows[mid] = followed },
        )

        // 1. Tier 1 Web WBI 正常命中（默认不触碰 App gRPC / App REST）
        val webAll = repo.searchAll("星穹铁道", sort = SearchVideoSort.DEFAULT)
        assertEquals(SearchChannel.WEB_WBI, webAll.channel)
        assertEquals("BV17x411w7KC", webAll.videos.single().bvid)
        assertEquals(9L, webAll.videos.single().danmakuCount)
        assertTrue(callTrace.containsAll(listOf("Web:video", "Web:bili_user")))
        assertTrue(callTrace.none { it.startsWith("gRPC:") || it.startsWith("REST:") })

        callTrace.clear()
        val cachedUsers = repo.searchUsers("星穹铁道")
        assertEquals(webAll.inlineCreators, cachedUsers.creators.take(3))
        assertTrue(callTrace.isEmpty())
        val webUsers = repo.searchUsers("星穹铁道", sort = SearchUserSort.FANS_DESC)
        assertEquals(SearchChannel.WEB_WBI, webUsers.channel)
        assertEquals(listOf("Web:bili_user"), callTrace)

        // 2. Web 返回 v_voucher 软风控时无缝切至 Tier 2 App REST（依然零 gRPC 调用）
        callTrace.clear()
        repo.clearCache()
        webReturnVoucherBlock = true
        val restP1 = repo.searchAll("星穹铁道", page = 1)
        assertEquals(SearchChannel.APP_REST, restP1.channel)
        assertEquals("BV17x411w7KC", restP1.videos.single().bvid)
        assertEquals(true, hintedFollows[777L])
        assertTrue(callTrace.contains("Web:video"))
        assertTrue(callTrace.contains("REST:SearchAll(pn=1)"))
        assertTrue(callTrace.none { it.startsWith("gRPC:") })

        callTrace.clear()
        val restP2 = repo.searchAll("星穹铁道", page = restP1.nextPage, cursor = restP1.nextCursor)
        assertEquals(SearchChannel.APP_REST, restP2.channel)
        assertTrue(callTrace.contains("REST:SearchAll(pn=2)"))
        assertTrue(callTrace.none { it.startsWith("gRPC:") })

        // 3. Web 软风控且 App REST 同样不可用时，不得静默伪装成「无搜索结果」，应显式抛出异常供 UI 呈现重试态
        callTrace.clear()
        repo.clearCache()
        failRest = true
        val blockedError = runCatching { webApi.search("星穹铁道") }.exceptionOrNull()
        assertTrue(blockedError is BilibiliApiException)
        assertEquals(-412, (blockedError as BilibiliApiException).code)
        assertNull(runCatching { repo.searchUsers("星穹铁道") }.getOrNull())
        assertTrue(callTrace.none { it.startsWith("gRPC:") })
    }

    @Test
    fun `searchRepository coalesces and caches recommendation candidates but honors zero ttl`() = runBlocking {
        val webCalls = AtomicInteger(0)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val blockFirst = java.util.concurrent.atomic.AtomicBoolean(true)
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val path = req.url.encodedPath
                when {
                    path.endsWith("/x/frontend/finger/spi") -> Response.Builder()
                        .request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                        .body("""{"code":0,"data":{"b_3":"B3","b_4":"B4"}}""".toResponseBody("application/json".toMediaType()))
                        .build()
                    path.endsWith("/x/web-interface/nav") -> Response.Builder()
                        .request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                        .body(
                            javaClass.getResource("/fixtures/bilibili/nav-logged-in.json")!!
                                .readText().toResponseBody("application/json".toMediaType()),
                        )
                        .build()
                    path.endsWith("/x/web-interface/wbi/search/type") -> {
                        webCalls.incrementAndGet()
                        if (blockFirst.compareAndSet(true, false)) {
                            entered.countDown()
                            release.await(2, TimeUnit.SECONDS)
                        }
                        val body = """{"code":0,"data":{"page":1,"numPages":1,"result":[{"type":"video","bvid":"BV17x411w7KC","title":"Web命中","author":"UP","mid":1,"play":100,"duration":"01:00"}]}}"""
                        Response.Builder()
                            .request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                            .body(body.toResponseBody("application/json".toMediaType()))
                            .build()
                    }
                    else -> error("Unexpected ${req.url}")
                }
            }
            .build()
        val sessionStore = object : BilibiliAppSessionStorage {
            override fun read(): BilibiliAppSession? = null
            override fun save(session: BilibiliAppSession?) = Unit
        }
        val repo = BilibiliSearchRepository(
            appSearch = BilibiliAppSearchClient(client, json, sessionStore),
            webApi = BilibiliApi(client, json),
            cacheTtlMs = 45_000L,
        )
        val first = async(Dispatchers.IO) { repo.searchRecommendationCandidates("原神") }
        assertTrue(entered.await(2, TimeUnit.SECONDS))
        val second = async(Dispatchers.IO, start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            repo.searchRecommendationCandidates("原神")
        }
        release.countDown()
        val a = first.await()
        val b = second.await()
        assertEquals(1, webCalls.get())
        assertEquals(a.map { it.bvid }, b.map { it.bvid })
        assertEquals("BV17x411w7KC", a.single().bvid)

        repo.searchRecommendationCandidates("原神")
        assertEquals(1, webCalls.get())
        repo.searchRecommendationCandidates("原神", recallSource = RecallSource.RELATED)
        assertEquals(2, webCalls.get())
        repo.clearCache()
        repo.searchRecommendationCandidates("原神")
        assertEquals(3, webCalls.get())

        val uncached = BilibiliSearchRepository(
            appSearch = BilibiliAppSearchClient(client, json, sessionStore),
            webApi = BilibiliApi(client, json),
            cacheTtlMs = 0L,
        )
        uncached.searchRecommendationCandidates("原神")
        uncached.searchRecommendationCandidates("原神")
        assertEquals(5, webCalls.get())
    }

    @Test
    fun `parseAppFeed maps PiliPlus x-v2-feed-index videos keeps vertical_av strips ads and live and tracks idx`() {
        val data = json.parseToJsonElement(
            """
            {
              "items": [
                {"card_goto": "ad_web_s", "card_type": "cm_v2", "idx": 1001, "title": "广告卡片"},
                {
                  "card_goto": "vertical_av",
                  "card_type": "small_cover_v2",
                  "idx": 1002,
                  "param": "455017605",
                  "uri": "bilibili://story/455017605?player_width=1080&player_height=1920",
                  "title": "竖屏短视频二创",
                  "cover": "//fixture.invalid/vert.jpg",
                  "cover_right_text": "00:35",
                  "args": {"up_id": 88, "up_name": "竖屏UP", "tname": "动画"},
                  "player_args": {"aid": 455017605, "duration": 35}
                },
                {"card_goto": "live", "card_type": "small_cover_v9", "idx": 1003, "title": "直播间"},
                {
                  "card_goto": "av",
                  "card_type": "small_cover_v2",
                  "idx": 1004,
                  "param": "170001",
                  "title": "不可播视频",
                  "can_play": 0
                },
                {
                  "card_goto": "av",
                  "card_type": "small_cover_v2",
                  "idx": 1004,
                  "param": "170001",
                  "title": "普通视频标题",
                  "can_play": 1,
                  "cover": "http://fixture.invalid/cover.jpg",
                  "cover_left_text_1": "12.5万",
                  "cover_left_text_2": "680",
                  "cover_right_text": "04:12",
                  "args": {"up_id": 42, "up_name": "测试UP", "tname": "动画"},
                  "player_args": {"aid": 170001, "cid": 9988, "duration": 252},
                  "mask": {"avatar": {"cover": "//fixture.invalid/avatar.jpg"}}
                }
              ]
            }
            """.trimIndent(),
        ) as kotlinx.serialization.json.JsonObject

        val page = BilibiliAppSearchClient.parseAppFeed(data)
        assertEquals(1004L, page.nextIdx)
        assertEquals(2, page.items.size)
        val vertical = page.items[0]
        assertTrue(vertical.resolvedIsVertical)
        assertEquals(1080 to 1920, vertical.width to vertical.height)
        assertEquals("BV1Q541167Qg", vertical.bvid)
        assertEquals(35L, vertical.durationSeconds)
        val item = page.items[1]
        assertFalse(item.resolvedIsVertical)
        assertEquals("BV17x411w7KC", item.bvid)
        assertEquals("普通视频标题", item.title)
        assertEquals(42L, item.creatorId)
        assertEquals("测试UP", item.creatorName)
        assertEquals("https://fixture.invalid/avatar.jpg", item.creatorAvatar)
        assertEquals("https://fixture.invalid/cover.jpg", item.coverUrl)
        assertEquals(252L, item.durationSeconds)
        assertEquals(125_000L, item.stat.view)
        assertEquals(680L, item.stat.danmaku)
    }

    @Test
    fun `parseStoryFeed and parseSpaceArchiveCursor map vertical stats and cursor pagination`() {
        val story = BilibiliAppSearchClient.parseStoryFeed(
            json.parseToJsonElement(
                """
                {
                  "items": [
                    {
                      "goto": "vertical_av",
                      "param": "455017605",
                      "title": "鸣潮竖屏手书",
                      "cover": "//fixture.invalid/story.jpg",
                      "duration": 42,
                      "dimension": {"width": 1080, "height": 1920, "rotate": 0},
                      "owner": {"mid": 700, "name": "画师", "face": "//fixture.invalid/face.jpg"},
                      "stat": {"view": 90000, "like": 9200, "coin": 1500, "favorite": 3200, "danmaku": 210},
                      "tname": "动画"
                    }
                  ]
                }
                """.trimIndent(),
            ) as kotlinx.serialization.json.JsonObject,
        )
        assertEquals(1, story.size)
        assertTrue(story.single().resolvedIsVertical)
        assertEquals(9200L, story.single().stat.like)
        assertTrue(story.single().hasLikeStat && story.single().hasSaveStat)

        val space = BilibiliAppSearchClient.parseSpaceArchiveCursor(
            json.parseToJsonElement(
                """
                {
                  "has_next": true,
                  "item": [
                    {
                      "param": "455017605",
                      "bvid": "BV1Q541167Qg",
                      "title": "《白银之城》实机演示",
                      "author": "白银之城",
                      "mid": 3546879304403742,
                      "cover": "//fixture.invalid/sp.jpg",
                      "duration": 210,
                      "ctime": 1765670400,
                      "play": 1800000,
                      "danmaku": 12000,
                      "tname": "手机游戏"
                    }
                  ]
                }
                """.trimIndent(),
            ) as kotlinx.serialization.json.JsonObject,
            fallbackMid = 3546879304403742L,
            isOfficial = true,
        )
        assertTrue(space.hasMore)
        assertEquals(455017605L, space.nextAid)
        assertTrue(space.items.single().isOfficialAccount)
        assertEquals(1_800_000L, space.items.single().stat.view)
    }

    @Test
    fun `guest feed denial does not retry the same guest request`() = runBlocking {
        val requests = AtomicInteger()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            requests.incrementAndGet()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("""{"code":-403}""".toResponseBody("application/json".toMediaType())).build()
        }.build()
        val sessions = object : BilibiliAppSessionStorage {
            override fun read(): BilibiliAppSession? = null
            override fun save(session: BilibiliAppSession?) = Unit
        }
        val result = runCatching { BilibiliAppSearchClient(client, json, sessions).fetchAppFeed() }
        assertEquals(-403, (result.exceptionOrNull() as BilibiliApiException).code)
        assertEquals(1, requests.get())
    }

    @Test
    fun `fetchAppFeed falls back to guest and skips login probe during cooldown until expiry`() = runTest {
        var now = 100_000L
        val withAccessKey = mutableListOf<Boolean>()
        val sessionStore = object : BilibiliAppSessionStorage {
            override fun read(): BilibiliAppSession = BilibiliAppSession(accessKey = "app_token_1")
            override fun save(session: BilibiliAppSession?) = Unit
        }
        val feedBody = """
            {
              "code": 0,
              "data": {
                "items": [
                  {
                    "card_goto": "av",
                    "card_type": "small_cover_v2",
                    "idx": 1001,
                    "param": "170001",
                    "title": "普通视频",
                    "cover": "http://fixture.invalid/cover.jpg",
                    "args": {"up_id": 42, "up_name": "测试UP"},
                    "player_args": {"aid": 170001, "duration": 60}
                  }
                ]
              }
            }
        """.trimIndent()
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                assertTrue(req.url.encodedPath.endsWith("/x/v2/feed/index"))
                val hasAccessKey = req.url.queryParameter("access_key") != null
                withAccessKey += hasAccessKey
                val body = if (hasAccessKey) {
                    """{"code":-101,"message":"账号未登录"}"""
                } else {
                    feedBody
                }
                Response.Builder()
                    .request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()
        val appSearch = BilibiliAppSearchClient(
            client = client,
            json = json,
            sessionStore = sessionStore,
            nowSeconds = { now },
        )

        val first = appSearch.fetchAppFeed()
        assertEquals(1, first.items.size)
        assertEquals(listOf(true, false), withAccessKey.toList())

        // 冷却期内直接走游客请求，不再先打登录请求
        withAccessKey.clear()
        val second = appSearch.fetchAppFeed(idx = 1001L)
        assertEquals(1, second.items.size)
        assertEquals(listOf(false), withAccessKey.toList())

        // 冷却过期后重新先尝试登录
        withAccessKey.clear()
        now += 301L
        appSearch.fetchAppFeed(idx = 1002L)
        assertEquals(listOf(true, false), withAccessKey.toList())
    }

    @Test
    fun `searchRepository caches repeated queries and trips Web WBI circuit breaker after consecutive failures`() = runTest {
        var now = 10_000L
        var grpcCalls = 0
        var webVideoCalls = 0
        var restCalls = 0
        var failWeb = true

        val sessionStore = object : BilibiliAppSessionStorage {
            override fun read(): BilibiliAppSession? = null
            override fun save(session: BilibiliAppSession?) = Unit
        }
        val wireAll = Base64.getMimeDecoder().decode(
            javaClass.getResource("/fixtures/bilibili/search-all-wire.b64")!!.readText(),
        )
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val path = req.url.encodedPath
                when {
                    req.url.host == "grpc.biliapi.net" -> {
                        grpcCalls++
                        Response.Builder()
                            .request(req).protocol(Protocol.HTTP_2).code(200).message("OK")
                            .header("grpc-status", "0")
                            .body(BilibiliGrpcWire.wrapGrpcFrame(wireAll).toResponseBody())
                            .build()
                    }
                    path.endsWith("/x/frontend/finger/spi") -> Response.Builder()
                        .request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                        .body("""{"code":0,"data":{"b_3":"B3","b_4":"B4"}}""".toResponseBody("application/json".toMediaType()))
                        .build()
                    path.endsWith("/x/web-interface/nav") -> Response.Builder()
                        .request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                        .body(
                            javaClass.getResource("/fixtures/bilibili/nav-logged-in.json")!!
                                .readText()
                                .toResponseBody("application/json".toMediaType()),
                        )
                        .build()
                    path.endsWith("/x/web-interface/wbi/search/type") -> {
                        val sType = req.url.queryParameter("search_type")
                        if (sType == "video") webVideoCalls++
                        val body = if (failWeb) {
                            """{"code":0,"data":{"v_voucher":"voucher_blocked"}}"""
                        } else if (sType == "bili_user") {
                            """{"code":0,"data":{"result":[]}}"""
                        } else {
                            """{"code":0,"data":{"page":1,"numPages":1,"result":[{"type":"video","bvid":"BV17x411w7KC","title":"Web命中","author":"UP","mid":1,"play":100,"duration":"01:00"}]}}"""
                        }
                        Response.Builder()
                            .request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                            .body(body.toResponseBody("application/json".toMediaType()))
                            .build()
                    }
                    req.url.host == "app.bilibili.com" -> {
                        restCalls++
                        val body = """{"code":0,"data":{"page":1,"item":[{"goto":"av","param":"170001","title":"REST命中","author":"UP","mid":1,"play":100,"duration":"01:00"}]}}"""
                        Response.Builder()
                            .request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                            .body(body.toResponseBody("application/json".toMediaType()))
                            .build()
                    }
                    else -> error("Unexpected ${req.url}")
                }
            }
            .build()

        val repo = BilibiliSearchRepository(
            appSearch = BilibiliAppSearchClient(client, json, sessionStore),
            webApi = BilibiliApi(client, json),
            nowMs = { now },
            cacheTtlMs = 45_000L,
            circuitFailureThreshold = 2,
            circuitCooldownMs = 60_000L,
        )

        // 第 1 次 & 第 2 次不同词触发 Web WBI 连续失败 2 次 -> 熔断开启，自动降级 App REST（零 gRPC）
        assertEquals(SearchChannel.APP_REST, repo.searchAll("词A").channel)
        assertEquals(SearchChannel.APP_REST, repo.searchAll("词B").channel)
        assertEquals(2, webVideoCalls)
        assertEquals(2, restCalls)
        assertEquals(0, grpcCalls)

        // 第 3 次新词直接跳过已熔断的 Web WBI（webVideoCalls 不增，直接命中 App REST）
        assertEquals(SearchChannel.APP_REST, repo.searchAll("词C").channel)
        assertEquals(2, webVideoCalls)
        assertEquals(3, restCalls)
        assertEquals(0, grpcCalls)

        // 重复查 词A 命中 LRU 缓存（零新增网络请求）
        assertEquals(SearchChannel.APP_REST, repo.searchAll("词A").channel)
        assertEquals(2, webVideoCalls)
        assertEquals(3, restCalls)
        assertEquals(0, grpcCalls)

        // 冷却期结束后自动探活恢复 Tier 1 Web WBI
        failWeb = false
        now += 61_000L
        assertEquals(SearchChannel.WEB_WBI, repo.searchAll("词D").channel)
        assertEquals(3, webVideoCalls)
        assertEquals(0, grpcCalls)
    }
}
