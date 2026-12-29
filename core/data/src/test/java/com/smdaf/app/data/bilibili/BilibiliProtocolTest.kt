package com.smdaf.app.data.bilibili

import java.io.IOException
import com.smdaf.app.domain.CommentSortMode
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** B 站网络协议归口测试：API 错误域映射与 WBI 参数签名缓存。 */
class BilibiliProtocolTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `only a confirmed guest response signs out the account`() = runTest {
        assertFalse(apiReturning("""{"code":-101,"data":null}""").nav().isLogin)
        for (body in listOf("""{"code":-412}""", """{"code":0,"data":{}}""")) {
            assertTrue(runCatching { apiReturning(body).nav() }.exceptionOrNull() is BilibiliApiException)
        }
    }

    @Test
    fun `login required response has dedicated error`() = runTest {
        val api = apiReturning(
            """{"code":-101,"message":"账号未登录","data":null}""",
        )

        val error = runCatching { api.followingFeed() }.exceptionOrNull()

        assertTrue(error is LoginRequiredException)
    }

    @Test
    fun `http failure exposes status`() = runTest {
        val api = apiReturning("{}", status = 503)

        val error = runCatching { api.followingFeed() }.exceptionOrNull()

        assertTrue(error is BilibiliApiException)
        assertEquals("哔哩哔哩接口返回 HTTP 503", (error as BilibiliApiException).message)
    }

    @Test
    fun `malformed response exposes parse error`() = runTest {
        val api = apiReturning("not-json")

        val error = runCatching { api.followingFeed() }.exceptionOrNull()

        assertTrue(error is BilibiliApiException)
        assertEquals("无法解析哔哩哔哩响应", (error as BilibiliApiException).message)
    }

    @Test
    fun `io failure exposes network error`() = runTest {
        val api = apiFailing(IOException("offline"))

        val error = runCatching { api.followingFeed() }.exceptionOrNull()

        assertTrue(error is BilibiliApiException)
        assertEquals("网络连接失败，请稍后重试", (error as BilibiliApiException).message)
    }

    @Test
    fun `extracts wbi keys from hdslb image urls`() {
        val img = WbiSigner.extractKeyFromUrl("https://i0.hdslb.com/bfs/wbi/7cd084941338484aae1ad9425b84077c.png")
        val sub = WbiSigner.extractKeyFromUrl("https://i0.hdslb.com/bfs/wbi/4932caff0ff746eab6f01bf08b70ac45.png")

        assertEquals("7cd084941338484aae1ad9425b84077c", img)
        assertEquals("4932caff0ff746eab6f01bf08b70ac45", sub)
        assertEquals("ea1db124af3c7062474693fa704f4ff8", WbiSigner.mixinKey(img, sub))
    }

    @Test
    fun `signs sorted query parameters filters special characters and appends w_rid`() {
        val signer = WbiSigner(nowEpochSeconds = { 1700000000L })
        val keys = WbiKeys(
            imgKey = "7cd084941338484aae1ad9425b84077c",
            subKey = "4932caff0ff746eab6f01bf08b70ac45",
            fetchedAtEpochSeconds = 1700000000L,
        )

        val signed = signer.sign(
            params = mapOf("z_key" to "val!()*'", "a_key" to "hello world"),
            keys = keys,
        )

        assertEquals("1700000000", signed["wts"])
        assertEquals("val", signed["z_key"])
        assertEquals("hello world", signed["a_key"])
        assertFalse(signed["w_rid"].isNullOrBlank())
        assertEquals(32, signed["w_rid"]?.length)

        val repeated = signer.sign(
            params = mapOf("a_key" to "hello world", "z_key" to "val"),
            keys = keys,
        )
        assertEquals(signed["w_rid"], repeated["w_rid"])
    }

    @Test
    fun `cached wbi keys expire after ttl`() {
        var now = 1_000L
        val signer = WbiSigner(ttlSeconds = 60L, nowEpochSeconds = { now })
        val nav = NavData(
            wbiImgUrl = "https://i0.hdslb.com/bfs/wbi/7cd084941338484aae1ad9425b84077c.png",
            wbiSubUrl = "https://i0.hdslb.com/bfs/wbi/4932caff0ff746eab6f01bf08b70ac45.png",
        )

        assertNotNull(signer.updateFromNav(nav))
        assertNotNull(signer.currentKeysOrNull())

        now = 1_061L
        assertNull(signer.currentKeysOrNull())
    }

    @Test
    fun `video detail caches within ttl and clears on session reset`() = runTest {
        var now = 10_000L
        var networkCalls = 0
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                networkCalls += 1
                val body = """
                    {
                      "code": 0,
                      "data": {
                        "bvid": "BV1DETAIL",
                        "aid": 100,
                        "cid": 200,
                        "title": "缓存测试 #$networkCalls",
                        "desc": "",
                        "pic": "",
                        "pubdate": 0,
                        "duration": 90,
                        "owner": {"mid": 1, "name": "作者", "face": ""}
                      }
                    }
                """.trimIndent()
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()
        val api = BilibiliApi(client, json, nowMs = { now })

        val first = api.videoDetail("BV1DETAIL")
        val second = api.videoDetail("BV1DETAIL")
        assertEquals(1, networkCalls)
        assertEquals(first, second)

        api.clearSessionHints()
        val third = api.videoDetail("BV1DETAIL")
        assertEquals(2, networkCalls)
        assertEquals("缓存测试 #2", third.title)

        now += 6 * 60_000L
        val fourth = api.videoDetail("BV1DETAIL")
        assertEquals(3, networkCalls)
        assertEquals("缓存测试 #3", fourth.title)
    }

    @Test
    fun `view detail bundle warms related tags and follow hint in one request and falls back to view on error`() = runTest {
        var calls = 0
        val bundleClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                calls += 1
                val body = """
                    {
                      "code": 0,
                      "data": {
                        "View": {
                          "bvid": "BV1BUNDLE",
                          "aid": 10,
                          "cid": 20,
                          "title": "聚合详情",
                          "desc": "说明",
                          "pic": "https://i0.hdslb.com/bfs/a.jpg",
                          "pubdate": 1700000000,
                          "duration": 180,
                          "owner": {"mid": 77, "name": "UP甲", "face": ""}
                        },
                        "Card": {"following": true},
                        "Tags": [{"tag_name": "科技"}, {"tag_name": "安卓"}],
                        "Related": [{
                          "bvid": "BV1REL1",
                          "aid": 11,
                          "title": "关联视频",
                          "duration": 120,
                          "owner": {"mid": 88, "name": "UP乙", "face": ""}
                        }]
                      }
                    }
                """.trimIndent()
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()
        val bundleApi = BilibiliApi(bundleClient, json)

        val detail = bundleApi.videoDetail("BV1BUNDLE")
        val related = bundleApi.relatedVideos("BV1BUNDLE")
        val tags = bundleApi.videoTags("BV1BUNDLE")
        assertEquals(1, calls)
        assertEquals("聚合详情", detail.title)
        assertEquals(listOf("BV1REL1"), related.map { it.bvid })
        assertEquals(listOf("科技", "安卓"), tags)
        assertEquals(true, bundleApi.cachedFollowHint(77L))

        // view/detail 遇 412 风控时自动回退标准 x/web-interface/view
        val paths = mutableListOf<String>()
        val fallbackClient = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val path = chain.request().url.encodedPath
                paths += path
                val isDetailBundle = path.endsWith("/view/detail")
                val code = if (isDetailBundle) 412 else 200
                val body = if (isDetailBundle) {
                    "{}"
                } else {
                    """{"code":0,"data":{"bvid":"BV1FALL","aid":1,"cid":2,"title":"回退成功","owner":{"mid":5,"name":"UP","face":""}}}"""
                }
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message("Test")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()
        val fallbackApi = BilibiliApi(fallbackClient, json)
        val fallback = fallbackApi.videoDetail("BV1FALL")
        assertEquals("回退成功", fallback.title)
        assertEquals(listOf("/x/web-interface/view/detail", "/x/web-interface/view"), paths)
    }

    @Test
    fun `playUrl warms wbi keys requests max quality ceiling and falls back on api error`() = runTest {
        val capturedUrls = mutableListOf<okhttp3.HttpUrl>()
        var failWbi = false
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val url = chain.request().url
                capturedUrls += url
                val body = when {
                    url.encodedPath.endsWith("/x/frontend/finger/spi") ->
                        """{"code":0,"data":{"b_3":"TEST-BUVID3"}}"""
                    url.encodedPath.endsWith("/x/web-interface/nav") ->
                        """{"code":0,"data":{"wbi_img":{"img_url":"https://i0.hdslb.com/bfs/wbi/7cd084941338484aae1ad9425b84077c.png","sub_url":"https://i0.hdslb.com/bfs/wbi/4932caff0ff746eab6f01bf08b70ac45.png"}}}"""
                    url.encodedPath.endsWith("/x/player/wbi/playurl") ->
                        if (failWbi) """{"code":-412,"message":"风控"}""" else """{"code":0,"data":{"quality":116}}"""
                    url.encodedPath.endsWith("/x/player/playurl") ->
                        """{"code":0,"data":{"quality":80}}"""
                    else -> """{"code":0,"data":{}}"""
                }
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()
        val api = BilibiliApi(client, json)

        val result = api.playUrl("BV1HQ", 1001L)
        assertEquals("116", result["quality"].toString())
        val wbiCall = capturedUrls.last { it.encodedPath.endsWith("/x/player/wbi/playurl") }
        assertEquals("127", wbiCall.queryParameter("qn"))
        assertEquals("4048", wbiCall.queryParameter("fnval"))
        assertEquals("1", wbiCall.queryParameter("fourk"))
        assertEquals("1", wbiCall.queryParameter("voice_balance"))
        assertEquals("1", wbiCall.queryParameter("try_look"))
        assertFalse(wbiCall.queryParameter("w_rid").isNullOrBlank())
        assertFalse(wbiCall.queryParameter("wts").isNullOrBlank())

        // WBI 接口风控时自动回退旧端点并保留高画质请求参数
        failWbi = true
        val fallback = api.playUrl("BV1HQ", 1002L)
        assertEquals("80", fallback["quality"].toString())
        val legacyCall = capturedUrls.last { it.encodedPath.endsWith("/x/player/playurl") }
        assertEquals("127", legacyCall.queryParameter("qn"))
        assertEquals("4048", legacyCall.queryParameter("fnval"))
        assertEquals("1", legacyCall.queryParameter("voice_balance"))
    }

    @Test
    fun `extracts nested window playinfo json safely from html page`() {
        val html = """
            <html><head><script>window.__playinfo__={"code":0,"data":{"dash":{"video":[{"id":116,"note":"a}b\"c","baseUrl":"https://upos-sz-mirrorcos.bilivideo.com/v.m4s"}]}}};window.__INITIAL_STATE__={"x":1};</script></head></html>
        """.trimIndent()
        val parsed = extractWebPlayinfoJson(html, json)
        assertNotNull(parsed)
        assertEquals("0", parsed!!["code"].toString())
        assertTrue(parsed["data"].toString().contains("upos-sz-mirrorcos"))
        assertNull(extractWebPlayinfoJson("<html><body>no playinfo</body></html>", json))
    }

    @Test
    fun `commentsPage signs wbi falls back on risk control and write actions enforce csrf`() = runTest {
        val urls = mutableListOf<okhttp3.HttpUrl>()
        var failWbi = false
        val client = OkHttpClient.Builder()
            .cookieJar(object : okhttp3.CookieJar {
                override fun saveFromResponse(url: okhttp3.HttpUrl, cookies: List<okhttp3.Cookie>) = Unit
                override fun loadForRequest(url: okhttp3.HttpUrl) = listOf(
                    okhttp3.Cookie.Builder().name("bili_jct").value("csrf_tok").domain("bilibili.com").path("/").build(),
                )
            })
            .addInterceptor { chain ->
                val url = chain.request().url.also(urls::add)
                val body = when {
                    url.encodedPath.endsWith("/spi") -> """{"code":0,"data":{"b_3":"B3"}}"""
                    url.encodedPath.endsWith("/nav") -> """{"code":0,"data":{"wbi_img":{"img_url":"https://i0.hdslb.com/bfs/wbi/7cd084941338484aae1ad9425b84077c.png","sub_url":"https://i0.hdslb.com/bfs/wbi/4932caff0ff746eab6f01bf08b70ac45.png"}}}"""
                    url.encodedPath.endsWith("/wbi/main") -> if (failWbi) """{"code":-412}""" else """{"code":0,"data":{"cursor":{"all_count":12,"is_end":false,"pagination_reply":{"next_offset":"{\"pn\":2}"}},"replies":[{"rpid":11,"ctime":1,"member":{"mid":1,"uname":"甲"},"content":{"message":"内容"}}]}}"""
                    url.encodedPath.endsWith("/x/v2/reply") -> """{"code":0,"data":{"page":{"num":1,"size":20,"count":1},"replies":[{"rpid":22,"ctime":2,"member":{"mid":2,"uname":"乙"},"content":{"message":"兜底"}}]}}"""
                    url.encodedPath.endsWith("/reply/add") -> """{"code":0,"data":{"reply":{"rpid":777,"ctime":3,"member":{"mid":9,"uname":"我"},"content":{"message":"测试评论"}}}}"""
                    else -> """{"code":0,"data":{}}"""
                }
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                    .body(body.toResponseBody("application/json".toMediaType())).build()
            }.build()
        val api = BilibiliApi(client, json)

        val hot = api.commentsPage(123L, "BV1TEST", CommentSortMode.HOT)
        assertEquals(12 to """{"pn":2}""", hot.totalCount to hot.nextOffset)
        assertEquals("3", urls.last { it.encodedPath.endsWith("/wbi/main") }.queryParameter("mode"))

        failWbi = true
        assertEquals(22L, api.commentsPage(123L, "BV1TEST", CommentSortMode.LATEST).comments.single().id)
        assertEquals("0", urls.last { it.encodedPath.endsWith("/x/v2/reply") }.queryParameter("sort"))

        api.likeComment(10L, 20L, true, "BV1TEST")
        api.hateComment(10L, 20L, true, "BV1TEST")
        assertEquals(777L, api.postComment(10L, "测试评论", bvid = "BV1TEST")?.id)
        assertTrue(runCatching { apiReturning("""{"code":0}""").postComment(1L, "你好") }.exceptionOrNull() is LoginRequiredException)
    }

    private fun apiReturning(body: String, status: Int = 200): BilibiliApi {
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(status)
                    .message("Test")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()
        return BilibiliApi(client, json)
    }

    private fun apiFailing(error: IOException): BilibiliApi {
        val client = OkHttpClient.Builder()
            .addInterceptor { throw error }
            .build()
        return BilibiliApi(client, json)
    }
}
