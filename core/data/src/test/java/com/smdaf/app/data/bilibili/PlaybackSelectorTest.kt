/*
 * 验证播放选择的主要业务分支，测试只消费 JSON，不访问网络或 Android 环境。
 */
package com.smdaf.app.data.bilibili

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackSelectorTest {
    @Test
    fun `keeps dash renditions and independent signed mirrors`() {
        val source = select(
            """
            {
              "dash": {
                "video": [
                  {"id": 32, "height": 480, "baseUrl": "https://video.invalid/480.m4s"},
                  {
                    "id": 80,
                    "height": 1080,
                    "baseUrl": "https://video.invalid/1080.m4s",
                    "backupUrl": ["https://backup.invalid/1080-a.m4s", "https://backup.invalid/1080-b.m4s"]
                  },
                  {"id": 64, "height": 720, "base_url": "https://video.invalid/720.m4s"}
                ],
                "audio": [
                  {"id": 1, "bandwidth": 128000, "baseUrl": "https://audio.invalid/128.m4s"},
                  {
                    "id": 2,
                    "bandwidth": 320000,
                    "base_url": "https://audio.invalid/320.m4s",
                    "backup_url": ["https://backup.invalid/audio.m4s", "https://127.0.0.1/audio.m4s"]
                  }
                ]
              }
            }
            """,
        )

        val dash = source as PlaybackSource.Dash
        assertEquals(listOf(480, 1080, 720), dash.video.map { it.height })
        assertEquals(listOf(128000, 320000), dash.audio.map { it.bandwidth })
        assertEquals(listOf("https://audio.invalid/320.m4s", "https://backup.invalid/audio.m4s"), dash.audio.last().urls)
        assertEquals(
            listOf(
                "https://video.invalid/1080.m4s",
                "https://backup.invalid/1080-a.m4s",
                "https://backup.invalid/1080-b.m4s",
            ),
            dash.video[1].urls,
        )
        assertEquals("1080p", dash.video[1].qualityLabel)
        assertEquals(BilibiliApi.USER_AGENT, source.headers["User-Agent"])
        assertFalse(source.headers.getValue("User-Agent").contains("Mobile"))
        assertEquals("https://www.bilibili.com/", source.headers["Referer"])
        assertEquals("https://www.bilibili.com", source.headers["Origin"])
    }

    @Test
    fun `keeps alternate codecs for device selection and decoder recovery`() {
        val source = select(
            """
            {
              "dash": {
                "video": [
                  {"height": 1080, "codecid": 12, "baseUrl": "https://video.invalid/hevc.m4s"},
                  {"height": 2160, "codecid": 13, "baseUrl": "https://video.invalid/av1.m4s"},
                  {"height": 480, "codecid": 7, "baseUrl": "https://video.invalid/480-avc.m4s"},
                  {"height": 720, "codecs": "avc1.64001F", "baseUrl": "https://video.invalid/720-avc.m4s"}
                ]
              }
            }
            """,
        )

        val videos = (source as PlaybackSource.Dash).video
        assertEquals(listOf("hev1", "av01", "avc1", "avc1.64001F"), videos.map { it.codec })
    }

    @Test
    fun `skips unusable dash item and supports snake case url`() {
        val source = select(
            """
            {
              "dash": {
                "video": [
                  {"id": 80, "height": 1080, "baseUrl": ""},
                  {"id": 64, "height": 720, "base_url": "https://video.invalid/720.m4s"}
                ]
              }
            }
            """,
        )

        val dash = source as PlaybackSource.Dash
        assertEquals(listOf("https://video.invalid/720.m4s"), dash.video.single().urls)
        assertEquals(emptyList<PlaybackTrack>(), dash.audio)
        assertEquals("720p", dash.video.single().qualityLabel)
    }

    @Test
    fun `falls back to durl when dash has no usable video`() {
        val source = select(
            """
            {
              "dash": {"video": [{"id": 80, "height": 1080, "baseUrl": ""}]},
              "durl": [
                {"url": "https://video.invalid/progressive.m4s", "backup_url": ["https://backup.invalid/progressive.m4s"]}
              ],
              "quality": 80
            }
            """,
        )

        val progressive = source as PlaybackSource.Progressive
        assertEquals(
            listOf("https://video.invalid/progressive.m4s", "https://backup.invalid/progressive.m4s"),
            progressive.parts.single().urls,
        )
        assertEquals("1080P", progressive.qualityLabel)
    }

    @Test
    fun `selects progressive stream and both backup fields in order`() {
        val source = select(
            """
            {
              "durl": [
                {
                  "url": "https://video.invalid/progressive.m4s",
                  "backup_url": ["https://backup.invalid/first.m4s"],
                  "backupUrl": ["https://backup.invalid/second.m4s"]
                }
              ],
              "quality": 64
            }
            """,
        )

        val progressive = source as PlaybackSource.Progressive
        assertEquals(
            listOf(
                "https://video.invalid/progressive.m4s",
                "https://backup.invalid/first.m4s",
                "https://backup.invalid/second.m4s",
            ),
            progressive.parts.single().urls,
        )
        assertEquals("720P", progressive.qualityLabel)
    }

    @Test
    fun `uses quality id when dash height is absent`() {
        val source = select(
            """
            {"dash": {"video": [{"id": 80, "baseUrl": "https://video.invalid/1080.m4s"}]}}
            """,
        )

        assertEquals("1080P", (source as PlaybackSource.Dash).video.single().qualityLabel)
    }

    @Test
    fun `upgrades http media url and skips private host`() {
        val source = select(
            """
            {
              "dash": {
                "video": [
                  {"id": 80, "height": 1080, "baseUrl": "http://127.0.0.1/private.m4s"},
                  {"id": 74, "height": 900, "baseUrl": "https://localhost/private.m4s"},
                  {"id": 70, "height": 800, "baseUrl": "https://192.168.1.10/private.m4s"},
                  {"id": 68, "height": 760, "baseUrl": "https://[::1]/private.m4s"},
                  {"id": 64, "height": 720, "baseUrl": "http://video.invalid/720.m4s"}
                ]
              }
            }
            """,
        )

        val track = (source as PlaybackSource.Dash).video.single()
        assertEquals(listOf("https://video.invalid/720.m4s"), track.urls)
        assertEquals("720p", track.qualityLabel)
    }

    @Test
    fun `reads inclusive index ranges and preserves signed backup when primary is unusable`() {
        val url = "https://backup.invalid/track?sign=A%2fb+C&key=1&key=2"
        val dash = select(
            """{"timelength":12550,"dash":{"duration":13,"video":[
                {"baseUrl":"https://localhost/a","backup_url":["$url"],"frame_rate":"30000/1001",
                 "segment_base":{"initialization":"0-900","index_range":"901-1240"}},
                {"url":"https://video.invalid/b","SegmentBase":{"Initialization":"0-10","indexRange":"1240-901"}}
            ]}}""",
        ) as PlaybackSource.Dash
        assertEquals(12_550L, dash.durationMs)
        assertEquals(listOf(url), dash.video.first().urls)
        assertEquals(SegmentIndex(0L..900L, 901L..1240L), dash.video.first().index)
        assertEquals(29.97f, dash.video.first().frameRate, 0.01f)
        assertNull(dash.video.last().index)
    }

    @Test
    fun `keeps progressive parts in playback order`() {
        val source = select(
            """{"durl":[{"length":2000,"url":"https://video.invalid/1"},
                {"length":3000,"url":"https://video.invalid/2"}]}""",
        ) as PlaybackSource.Progressive
        assertEquals(listOf(2000L, 3000L), source.parts.map { it.durationMs })
        assertEquals("https://video.invalid/2", source.parts.last().urls.first())
    }

    @Test
    fun `rejects non https media url`() {
        val error = assertThrows(BilibiliApiException::class.java) {
            select(
                """
                {"durl": [{"url": "file:///sdcard/private.mp4"}]}
                """,
            )
        }

        assertEquals("当前视频没有可用的公开播放流", error.message)
    }

    @Test
    fun `rejects response without playable url`() {
        val error = assertThrows(BilibiliApiException::class.java) {
            select(
                """
                {"dash": {"video": [{"id": 80, "baseUrl": ""}]}, "durl": [{"url": " "}]}
                """,
            )
        }

        assertEquals("当前视频没有可用的公开播放流", error.message)
    }

    @Test
    fun `classifies official upos cdns ahead of pcdn and extracts deadline`() {
        val ali = "https://upos-sz-mirrorali.bilivideo.com/upgcxcode/1/2/123456-1-30080.m4s?deadline=1700007200&os=alibv"
        val tx = "https://upos-sz-mirrorcos.bilivideo.com/upgcxcode/1/2/123456-1-30080.m4s?e=1700003600&os=cosbv"
        val hw = "https://upos-sz-mirrorhw.bilivideo.com/upgcxcode/1/2/123456-1-30080.m4s"
        val ws = "https://upos-sz-mirrorws.bilivideo.com/upgcxcode/1/2/123456-1-30080.m4s"
        val bda2 = "https://upos-sz-mirrorbd.bilivideo.com/upgcxcode/1/2/123456-1-30080.m4s"
        val mcdn = "https://xy1x2x3x4xy.mcdn.bilivideo.cn:4483/v1/resource/123456-1-30080.m4s?mcdnid=88"
        val standard = "https://cdn.example.com/123456-1-30080.m4s"

        assertEquals(CdnTier.PREFERRED, CdnClassifier.classify(ali))
        assertEquals("ali", CdnClassifier.vendorTag(ali))
        assertEquals(CdnTier.PREFERRED, CdnClassifier.classify(tx))
        assertEquals("tx", CdnClassifier.vendorTag(tx))
        assertEquals(CdnTier.PREFERRED, CdnClassifier.classify(hw))
        assertEquals("hw", CdnClassifier.vendorTag(hw))
        assertEquals(CdnTier.PREFERRED, CdnClassifier.classify(ws))
        assertEquals("ws", CdnClassifier.vendorTag(ws))
        assertEquals(CdnTier.PREFERRED, CdnClassifier.classify(bda2))
        assertEquals("bda2", CdnClassifier.vendorTag(bda2))
        assertEquals(CdnTier.PCDN, CdnClassifier.classify(mcdn))
        assertEquals("pcdn", CdnClassifier.vendorTag(mcdn))
        assertEquals(CdnTier.STANDARD, CdnClassifier.classify(standard))

        assertEquals(1700007200L, CdnClassifier.extractDeadlineEpochSeconds(ali))
        assertEquals(1700003600L, CdnClassifier.extractDeadlineEpochSeconds(tx))
        assertNull(CdnClassifier.extractDeadlineEpochSeconds(hw))
    }

    @Test
    fun `cdn health tracker ranks by cooldown tier ewma latency and recovers after ttl`() {
        var now = 1_000L
        val tracker = CdnHealthTracker(
            nowMs = { now },
            probeTtlMs = 60_000L,
            baseCooldownMs = 30_000L,
            maxCooldownMs = 300_000L,
        )
        val mcdn = "https://xy1.mcdn.bilivideo.cn/v1/resource/12345-1-30080.m4s"
        val ali = "https://upos-sz-mirrorali.bilivideo.com/upgcxcode/12345-1-30080.m4s"
        val cos = "https://upos-sz-mirrorcos.bilivideo.com/upgcxcode/12345-1-30080.m4s"

        tracker.recordSuccess("upos-sz-mirrorali.bilivideo.com", 120L)
        tracker.recordSuccess("upos-sz-mirrorcos.bilivideo.com", 40L)
        assertEquals(listOf(cos, ali, mcdn), tracker.rankUrls(listOf(mcdn, ali, cos)))
        assertTrue(tracker.isFresh("upos-sz-mirrorcos.bilivideo.com"))

        // Penalize faster host on failure -> demoted below healthy hosts
        tracker.recordFailure("upos-sz-mirrorcos.bilivideo.com", 503)
        assertTrue(tracker.isCoolingDown("upos-sz-mirrorcos.bilivideo.com"))
        assertEquals(listOf(ali, mcdn, cos), tracker.rankUrls(listOf(mcdn, ali, cos)))

        // Exponential backoff after cooldown expiry + second failure (429 doubles cooldown)
        now += 31_000L
        assertFalse(tracker.isCoolingDown("upos-sz-mirrorcos.bilivideo.com"))
        tracker.recordFailure("upos-sz-mirrorcos.bilivideo.com", 429)
        now += 100_000L
        assertTrue(tracker.isCoolingDown("upos-sz-mirrorcos.bilivideo.com"))

        // Freshness expires after TTL
        assertFalse(tracker.isFresh("upos-sz-mirrorali.bilivideo.com"))
    }

    @Test
    fun `cdn route optimizer probes concurrently settles early and skips fresh hosts`() = runTest {
        var now = 10_000L
        val health = CdnHealthTracker(nowMs = { now }, probeTtlMs = 120_000L)
        val probedHosts = mutableListOf<String>()
        val optimizer = CdnRouteOptimizer(
            health = health,
            probe = CdnUrlProbe { url, _ ->
                val host = CdnClassifier.hostOf(url)
                probedHosts += host
                when {
                    host.contains("mirrorcos") -> {
                        delay(30)
                        CdnProbeResult.Success(30)
                    }
                    host.contains("mirrorali") -> {
                        delay(80)
                        CdnProbeResult.Success(80)
                    }
                    host.contains("mirrorhw") -> {
                        delay(900)
                        CdnProbeResult.Success(900)
                    }
                    else -> CdnProbeResult.Failure(503)
                }
            },
            settleWindowMs = 120L,
            maxWaitMs = 1_000L,
        )

        val mcdn = "https://xy1.mcdn.bilivideo.cn/v1/resource/12345-1-30080.m4s"
        val hw = "https://upos-sz-mirrorhw.bilivideo.com/upgcxcode/12345-1-30080.m4s"
        val ali = "https://upos-sz-mirrorali.bilivideo.com/upgcxcode/12345-1-30080.m4s"
        val cos = "https://upos-sz-mirrorcos.bilivideo.com/upgcxcode/12345-1-30080.m4s"
        val source = PlaybackSource.Dash(
            video = listOf(
                PlaybackTrack(listOf(mcdn, hw, ali, cos), "1080p", "avc1", 2_000_000, 1920, 1080, 30f, null),
            ),
            audio = listOf(
                PlaybackTrack(
                    listOf(
                        "https://upos-sz-mirrorhw.bilivideo.com/upgcxcode/12345-1-30280.m4s",
                        "https://upos-sz-mirrorcos.bilivideo.com/upgcxcode/12345-1-30280.m4s",
                        "https://upos-sz-mirrorali.bilivideo.com/upgcxcode/12345-1-30280.m4s",
                    ),
                    "自动",
                    "mp4a.40.2",
                    128_000,
                    0,
                    0,
                    0f,
                    null,
                ),
            ),
            durationMs = 60_000L,
        )

        val optimized = optimizer.optimize(source) as PlaybackSource.Dash

        // Settled early after cos + ali finished; slow hw cancelled without being marked failed; PCDN not probed
        assertEquals(listOf(cos, ali, hw, mcdn), optimized.video.single().urls)
        assertEquals(
            "https://upos-sz-mirrorcos.bilivideo.com/upgcxcode/12345-1-30280.m4s",
            optimized.audio.single().urls.first(),
        )
        assertFalse(health.isCoolingDown("upos-sz-mirrorhw.bilivideo.com"))
        assertFalse(probedHosts.any { it.contains("mcdn") })

        // Fresh hosts (cos, ali) are not re-probed on immediate second optimize; only unmeasured hw is probed
        probedHosts.clear()
        now += 1_000L
        optimizer.optimize(source)
        assertEquals(listOf("upos-sz-mirrorhw.bilivideo.com"), probedHosts)
    }

    @Test
    fun `okhttp cdn probe falls back from head 405 to single-byte range get`() = runTest {
        val methods = mutableListOf<Pair<String, String?>>()
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                methods += req.method to req.header("Range")
                val code = if (req.method == "HEAD") 405 else 206
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message("OK")
                    .body("x".toResponseBody("application/octet-stream".toMediaType()))
                    .build()
            }
            .build()

        val probe = OkHttpCdnUrlProbe(client)
        val result = probe.probe(
            "https://upos-sz-mirrorali.bilivideo.com/upgcxcode/12345-1-30080.m4s",
            mapOf("Referer" to "https://www.bilibili.com/"),
        )

        assertTrue(result is CdnProbeResult.Success)
        assertEquals(listOf("HEAD" to null, "GET" to "bytes=0-0"), methods)
    }

    @Test
    fun `playback resolver caches resolved source respects deadline and supports force refresh`() = runTest {
        var now = 1_700_000_000_000L
        var apiCalls = 0
        val deadlineSeconds = 1_700_000_300L
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                apiCalls += 1
                val payload = """
                    {
                      "code": 0,
                      "data": {
                        "dash": {
                          "duration": 60,
                          "video": [{
                            "id": 80,
                            "height": 1080,
                            "baseUrl": "https://upos-sz-mirrorali.bilivideo.com/upgcxcode/12345-1-30080.m4s?deadline=$deadlineSeconds&v=$apiCalls",
                            "backupUrl": ["https://upos-sz-mirrorcos.bilivideo.com/upgcxcode/12345-1-30080.m4s?deadline=$deadlineSeconds&v=$apiCalls"]
                          }]
                        }
                      }
                    }
                """.trimIndent()
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(payload.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()
        val api = BilibiliApi(client, Json { ignoreUnknownKeys = true })
        val health = CdnHealthTracker(nowMs = { now })
        val optimizer = CdnRouteOptimizer(
            health = health,
            probe = CdnUrlProbe { _, _ -> CdnProbeResult.Success(25) },
        )
        var cacheWarmed = 0
        val resolver = PlaybackResolver(
            api = api,
            cdnOptimizer = optimizer,
            nowMs = { now },
            onPrepareCache = { cacheWarmed += 1 },
        )

        val first = resolver.resolve("BV1CACHE", 12345L) as PlaybackSource.Dash
        assertEquals(1, apiCalls)
        assertEquals(1, cacheWarmed)

        // Runtime failure on ali causes cached hit to re-order to cos without hitting playurl API
        health.recordFailure("upos-sz-mirrorali.bilivideo.com", 503)
        val cached = resolver.resolve("BV1CACHE", 12345L) as PlaybackSource.Dash
        assertEquals(1, apiCalls)
        assertTrue(cached.video.single().urls.first().contains("mirrorcos"))
        assertTrue(first.video.single().urls.first().contains("v=1"))

        // Force refresh bypasses cache
        val refreshed = resolver.resolve("BV1CACHE", 12345L, forceRefresh = true) as PlaybackSource.Dash
        assertEquals(2, apiCalls)
        assertTrue(refreshed.video.single().urls.first().contains("v=2"))

        // Expires once within 120s safety margin before signed URL deadline (300 - 120 = 180s)
        now += 181_000L
        resolver.resolve("BV1CACHE", 12345L)
        assertEquals(3, apiCalls)
    }

    @Test
    fun `playback resolver deduplicates concurrent detail and stream fetches via single-flight cache`() = runTest {
        var now = 1_700_000_000_000L
        val detailCalls = AtomicInteger(0)
        val playUrlCalls = AtomicInteger(0)
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val url = chain.request().url.toString()
                Thread.sleep(60)
                val body = when {
                    url.contains("/x/web-interface/view/detail") -> {
                        val n = detailCalls.incrementAndGet()
                        """{"code":0,"data":{"View":{"bvid":"BV1SF","aid":99,"cid":777,"title":"单飞测试-$n","desc":"简介","pic":"https://example.invalid/cover.jpg","duration":120,"pubdate":1700000000,"owner":{"mid":42,"name":"UP主","face":"https://example.invalid/face.jpg"},"stat":{"view":100,"like":10,"favorite":5,"reply":2}}}}"""
                    }
                    url.contains("/x/web-interface/view") -> {
                        val n = detailCalls.incrementAndGet()
                        """{"code":0,"data":{"bvid":"BV1SF","aid":99,"cid":777,"title":"单飞测试-$n","desc":"简介","pic":"https://example.invalid/cover.jpg","duration":120,"pubdate":1700000000,"owner":{"mid":42,"name":"UP主","face":"https://example.invalid/face.jpg"},"stat":{"view":100,"like":10,"favorite":5,"reply":2}}}"""
                    }
                    url.contains("/x/player/wbi/playurl") || url.contains("/x/player/playurl") -> {
                        val n = playUrlCalls.incrementAndGet()
                        val deadline = (now / 1_000L) + 600L
                        """{"code":0,"data":{"timelength":60000,"dash":{"duration":60,"video":[{"id":80,"baseUrl":"https://upos-sz-mirrorcos.bilivideo.com/v$n.m4s?deadline=$deadline","backupUrl":[],"bandwidth":3000000,"width":1920,"height":1080,"frameRate":"30","codecs":"avc1.640028","SegmentBase":{"Initialization":"0-999","indexRange":"1000-2999"}}],"audio":[{"id":30280,"baseUrl":"https://upos-sz-mirrorcos.bilivideo.com/a$n.m4s?deadline=$deadline","backupUrl":[],"bandwidth":192000,"codecs":"mp4a.40.2","SegmentBase":{"Initialization":"0-500","indexRange":"501-1200"}}]}}}"""
                    }
                    else -> """{"code":0,"data":{"wbi_img":{"img_url":"https://i0.hdslb.com/bfs/wbi/7cd084941338484aae1ad9425b84077c.png","sub_url":"https://i0.hdslb.com/bfs/wbi/4932caff0ff746eab6f01bf08b70ac45.png"}}}"""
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
        val api = BilibiliApi(client, Json { ignoreUnknownKeys = true })
        val resolver = PlaybackResolver(api = api, nowMs = { now })

        // 模拟 DeferredBilibiliMediaSource 与 VideoViewModel 并发请求同一视频详情和播放流：仅发 1 次网络请求
        val (d1, d2) = coroutineScope {
            val a = async(Dispatchers.IO) { resolver.resolveDetail("BV1SF") }
            val b = async(Dispatchers.IO) { resolver.resolveDetail("BV1SF") }
            a.await() to b.await()
        }
        assertEquals(1, detailCalls.get())
        assertEquals(d1, d2)
        // 二次读取命中缓存
        assertEquals(d1, resolver.resolveDetail("BV1SF"))
        assertEquals(1, detailCalls.get())

        val (s1, s2) = coroutineScope {
            val a = async(Dispatchers.IO) { resolver.resolve("BV1SF", 777L) }
            val b = async(Dispatchers.IO) { resolver.resolve("BV1SF", 777L) }
            a.await() to b.await()
        }
        assertEquals(1, playUrlCalls.get())
        assertEquals(s1, s2)

        // 清空会话与解析器缓存后重新请求
        api.clearSessionHints()
        resolver.clearCache()
        resolver.resolveDetail("BV1SF")
        assertEquals(2, detailCalls.get())
        resolver.resolve("BV1SF", 777L)
        assertEquals(2, playUrlCalls.get())
    }

    private fun select(raw: String): PlaybackSource =
        PlaybackSelector.select(jsonObject(raw))

    private fun jsonObject(raw: String): JsonObject =
        Json.parseToJsonElement(raw.trimIndent()).jsonObject
}
