/*
 * 验证播放选择的主要业务分支，测试只消费 JSON，不访问网络或 Android 环境。
 */
package com.smdaf.app.data.bilibili

import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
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
        assertEquals(listOf(320000, 128000), dash.audio.map { it.bandwidth })
        assertEquals(listOf("https://audio.invalid/320.m4s", "https://backup.invalid/audio.m4s"), dash.audio.first().urls)
        assertEquals(
            listOf(
                "https://video.invalid/1080.m4s",
                "https://backup.invalid/1080-a.m4s",
                "https://backup.invalid/1080-b.m4s",
            ),
            dash.video[1].urls,
        )
        assertEquals("1080P", dash.video[1].qualityLabel)
        assertEquals(80, dash.video[1].qualityId)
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
        assertEquals("720P", dash.video.single().qualityLabel)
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
        assertEquals("720P", track.qualityLabel)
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
    fun `cdn health lets measured standard beat unmeasured preferred and keeps cooling hosts last`() {
        val ali = "https://upos-sz-mirrorali.bilivideo.com/upgcxcode/12345-1-30080.m4s"
        val standard = "https://cdn.example.com/12345-1-30080.m4s"
        val aliHost = "upos-sz-mirrorali.bilivideo.com"
        val standardHost = "cdn.example.com"

        val fastStandard = CdnHealthTracker(nowMs = { 1_000L })
        fastStandard.recordSuccess(standardHost, 30L)
        assertEquals(listOf(standard, ali), fastStandard.rankUrls(listOf(ali, standard)))

        val slowPreferred = CdnHealthTracker(nowMs = { 1_000L })
        slowPreferred.recordSuccess(aliHost, 300L)
        slowPreferred.recordSuccess(standardHost, 30L)
        assertEquals(listOf(standard, ali), slowPreferred.rankUrls(listOf(ali, standard)))

        val coolingPreferred = CdnHealthTracker(nowMs = { 1_000L }, baseCooldownMs = 30_000L)
        coolingPreferred.recordSuccess(aliHost, 10L)
        coolingPreferred.recordFailure(aliHost, 503)
        val mcdn = "https://xy1.mcdn.bilivideo.cn/v1/resource/12345-1-30080.m4s"
        assertEquals(listOf(standard, mcdn, ali), coolingPreferred.rankUrls(listOf(mcdn, ali, standard)))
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

        // Both tracks already have a fresh preferred route.
        probedHosts.clear()
        now += 1_000L
        optimizer.optimize(source)
        assertTrue(probedHosts.isEmpty())
    }

    @Test
    fun `quick switches share the probe limit and drop metrics from the previous network`() = runTest {
        var now = 0L
        val health = CdnHealthTracker(nowMs = { now })
        var active = 0
        val optimizer = CdnRouteOptimizer(
            health,
            CdnUrlProbe { _, _ ->
                active++
                try { kotlinx.coroutines.awaitCancellation() } finally { active-- }
            },
            probeScope = backgroundScope,
        )
        repeat(3) { video ->
            val urls = (1..5).map { "https://cdn-$video-$it.bilivideo.com/test" }
            optimizer.optimize(PlaybackSource.Progressive(listOf(PlaybackPart(urls, 1000)), "test"))
        }
        testScheduler.runCurrent()
        assertEquals(5, active)
        val routes = listOf("https://upos-sz-mirrorali.bilivideo.com/1", "https://cdn.bilivideo.com/1")
        health.recordSuccess("cdn.bilivideo.com", 2)
        assertEquals(routes.last(), health.rankUrls(routes).first())
        now += 600_000
        assertEquals(routes, health.rankUrls(routes))
        health.recordSuccess("cdn.bilivideo.com", 2)
        optimizer.onNetworkChanged()
        testScheduler.runCurrent()
        assertEquals(0, active)
        assertEquals(routes, health.rankUrls(routes))
    }

    @Test
    fun `background probe scope returns immediately dedups in-flight hosts and records health`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val started = CompletableDeferred<Unit>()
        val probed = Collections.synchronizedList(mutableListOf<String>())
        val health = CdnHealthTracker()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val optimizer = CdnRouteOptimizer(
            health = health,
            probe = CdnUrlProbe { url, _ ->
                val host = CdnClassifier.hostOf(url)
                probed += host
                started.complete(Unit)
                gate.await()
                if (host.contains("mirrorali")) throw IllegalStateException("probe failed")
                CdnProbeResult.Success(30)
            },
            settleWindowMs = 20L,
            maxWaitMs = 500L,
            probeScope = scope,
        )
        val ali = "https://upos-sz-mirrorali.bilivideo.com/upgcxcode/12345-1-30080.m4s"
        val cos = "https://upos-sz-mirrorcos.bilivideo.com/upgcxcode/12345-1-30080.m4s"
        val aliHost = CdnClassifier.hostOf(ali)
        val cosHost = CdnClassifier.hostOf(cos)
        val source = PlaybackSource.Dash(
            video = listOf(PlaybackTrack(listOf(cos, ali), "1080p", "avc1", 2_000_000, 1920, 1080, 30f, null)),
            audio = emptyList(),
            durationMs = 60_000L,
        )
        val watchdog = Thread {
            runCatching { Thread.sleep(2_000L) }.onSuccess { gate.complete(Unit) }
        }.apply {
            isDaemon = true
            start()
        }

        try {
            val begin = System.nanoTime()
            val immediate = optimizer.optimize(source) as PlaybackSource.Dash
            val elapsedMs = (System.nanoTime() - begin) / 1_000_000L
            assertTrue("optimize blocked for $elapsedMs ms", elapsedMs < 500L)
            assertEquals(listOf(cos, ali), immediate.video.single().urls)

            withContext(Dispatchers.Default) { withTimeout(2_000L) { started.await() } }
            withContext(Dispatchers.Default) { withTimeout(2_000L) { while (probed.size < 2) delay(5) } }
            optimizer.optimize(source)
            assertEquals(2, probed.size)
            assertFalse(health.isCoolingDown(aliHost))
            assertNull(health.latencyMs(cosHost))

            gate.complete(Unit)
            withContext(Dispatchers.Default) {
                withTimeout(2_000L) {
                    while (health.latencyMs(cosHost) == null || !health.isCoolingDown(aliHost)) delay(5)
                }
            }
            assertEquals(30L, health.latencyMs(cosHost))
            assertFalse(health.isFresh(aliHost))

            health.clear()
            probed.clear()
            withContext(Dispatchers.Default) {
                withTimeout(2_000L) {
                    while (probed.size < 2) {
                        optimizer.optimize(source)
                        delay(5)
                    }
                }
            }
        } finally {
            gate.complete(Unit)
            scope.cancel()
            watchdog.interrupt()
        }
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
                val path = chain.request().url.encodedPath
                val payload = when {
                    path.endsWith("/x/frontend/finger/spi") ->
                        """{"code":0,"data":{"b_3":"TEST-B3"}}"""
                    path.endsWith("/x/web-interface/nav") ->
                        """{"code":0,"data":{"wbi_img":{"img_url":"https://i0.hdslb.com/bfs/wbi/7cd084941338484aae1ad9425b84077c.png","sub_url":"https://i0.hdslb.com/bfs/wbi/4932caff0ff746eab6f01bf08b70ac45.png"}}}"""
                    else -> {
                        apiCalls += 1
                        """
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
                    }
                }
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
    fun `playback resolver does not wait for cache preparation when background scope is provided`() = runTest {
        val release = CountDownLatch(1)
        val started = CountDownLatch(1)
        val finished = CountDownLatch(1)
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val path = chain.request().url.encodedPath
                val payload = when {
                    path.endsWith("/x/frontend/finger/spi") ->
                        """{"code":0,"data":{"b_3":"TEST-B3"}}"""
                    path.endsWith("/x/web-interface/nav") ->
                        """{"code":0,"data":{"wbi_img":{"img_url":"https://i0.hdslb.com/bfs/wbi/7cd084941338484aae1ad9425b84077c.png","sub_url":"https://i0.hdslb.com/bfs/wbi/4932caff0ff746eab6f01bf08b70ac45.png"}}}"""
                    else ->
                        """{"code":0,"data":{"dash":{"duration":60,"video":[{"id":80,"height":1080,"baseUrl":"https://upos-sz-mirrorali.bilivideo.com/upgcxcode/12345-1-30080.m4s?deadline=1700000600"}]}}}"""
                }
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
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val resolver = PlaybackResolver(
            api = api,
            nowMs = { 1_700_000_000_000L },
            onPrepareCache = {
                started.countDown()
                release.await()
                finished.countDown()
            },
            backgroundScope = scope,
        )
        val watchdog = Thread {
            runCatching { Thread.sleep(2_000L) }.onSuccess { release.countDown() }
        }.apply {
            isDaemon = true
            start()
        }

        try {
            val begin = System.nanoTime()
            val source = resolver.resolve("BV1ASYNC", 12345L, forceRefresh = true) as PlaybackSource.Dash
            val elapsedMs = (System.nanoTime() - begin) / 1_000_000L
            assertTrue("resolve blocked for $elapsedMs ms", elapsedMs < 1_000L)
            assertEquals(
                "https://upos-sz-mirrorali.bilivideo.com/upgcxcode/12345-1-30080.m4s?deadline=1700000600",
                source.video.single().urls.single(),
            )
            assertTrue(started.await(2, TimeUnit.SECONDS))
            assertFalse(finished.await(100, TimeUnit.MILLISECONDS))
            release.countDown()
            assertTrue(finished.await(2, TimeUnit.SECONDS))
        } finally {
            release.countDown()
            scope.cancel()
            watchdog.interrupt()
        }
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

    @Test
    fun `parses hi-res flac dolby atmos and standard audio tracks in quality priority order`() {
        val dash = select(
            """
            {
              "timelength": 180000,
              "dash": {
                "video": [
                  {"id": 116, "width": 1920, "height": 1080, "frameRate": "60.000", "codecid": 12, "codecs": "hev1.1.6.L120.90", "bandwidth": 4800000, "baseUrl": "https://video.invalid/1080p60.m4s"},
                  {"id": 125, "width": 3840, "height": 2160, "frameRate": "60.000", "codecid": 12, "codecs": "hev1.2.4.L153.B0", "bandwidth": 12000000, "baseUrl": "https://video.invalid/hdr.m4s"},
                  {"id": 126, "width": 3840, "height": 2160, "frameRate": "60.000", "codecid": 12, "codecs": "dvh1.05.06", "bandwidth": 14000000, "baseUrl": "https://video.invalid/dv.m4s"}
                ],
                "audio": [
                  {"id": 30216, "bandwidth": 64000, "codecs": "mp4a.40.2", "baseUrl": "https://audio.invalid/64k.m4s"},
                  {"id": 30280, "bandwidth": 192000, "codecs": "mp4a.40.2", "baseUrl": "https://audio.invalid/192k.m4s"}
                ],
                "dolby": {
                  "type": 2,
                  "audio": [
                    {"id": 30250, "bandwidth": 448000, "codecs": "ec-3", "baseUrl": "https://audio.invalid/dolby.m4s"}
                  ]
                },
                "flac": {
                  "display": true,
                  "audio": {
                    "id": 30251,
                    "bandwidth": 1536000,
                    "codecs": "fLaC",
                    "mimeType": "audio/mp4",
                    "baseUrl": "https://audio.invalid/hires.m4s"
                  }
                }
              }
            }
            """,
        ) as PlaybackSource.Dash

        assertEquals(
            listOf(VideoDynamicRange.SDR, VideoDynamicRange.HDR, VideoDynamicRange.DOLBY_VISION),
            dash.video.map { it.dynamicRange },
        )
        assertEquals(listOf("1080P60", "HDR", "杜比视界"), dash.video.map { it.qualityLabel })
        assertEquals(listOf(30251, 30250, 30280, 30216), dash.audio.map { it.qualityId })
        assertEquals(listOf("fLaC", "ec-3", "mp4a.40.2", "mp4a.40.2"), dash.audio.map { it.codec })
        assertEquals(listOf("Hi-Res 无损", "杜比全景声", "192K", "64K"), dash.audio.map { it.qualityLabel })
    }

    @Test
    fun `infers dynamic range and resolution labels for future non-bilibili high bitrate sites`() {
        assertEquals(
            VideoDynamicRange.HDR,
            detectVideoDynamicRange(0, "av01.0.09M.10.0.110.09.16.09.0"),
        )
        assertEquals(
            VideoDynamicRange.HDR,
            detectVideoDynamicRange(0, "vp09.02.51.10.01.09.16.09.00"),
        )
        assertEquals(
            VideoDynamicRange.DOLBY_VISION,
            detectVideoDynamicRange(0, "dvh1.08.06"),
        )
        assertEquals(
            VideoDynamicRange.SDR,
            detectVideoDynamicRange(0, "hev1.2.4.L120.90"),
        )
        assertEquals("4K60 HDR", resolveVideoQualityLabel(0, 3840, 2160, 60f, VideoDynamicRange.HDR))
        assertEquals("2K60", resolveVideoQualityLabel(0, 2560, 1440, 60f, VideoDynamicRange.SDR))
        assertEquals("1080P", resolveVideoQualityLabel(0, 1920, 800, 24f, VideoDynamicRange.SDR))
        assertEquals("1080P", resolveVideoQualityLabel(0, 1080, 1920, 30f, VideoDynamicRange.SDR))
    }

    @Test
    fun `expands same-vendor official upos mirrors while keeping original signed url first and skipping pcdn`() {
        val cos = "https://upos-sz-mirrorcos.bilivideo.com/upgcxcode/1/2/999-1-30080.m4s?os=cosbv&deadline=1700009999"
        val expanded = CdnClassifier.expandOfficialUposMirrors(listOf(cos))
        assertEquals(cos, expanded.first())
        assertTrue(expanded.any { it.contains("upos-sz-estgcos.bilivideo.com") })
        assertTrue(expanded.any { it.contains("upos-sz-mirrorcosb.bilivideo.com") })
        assertTrue(expanded.all { it.contains("os=cosbv") && it.contains("deadline=1700009999") })

        val pcdnOnly = "https://xy1x2.mcdn.bilivideo.cn:4483/v1/resource/999-1-30080.m4s?mcdnid=1"
        assertEquals(listOf(pcdnOnly), CdnClassifier.expandOfficialUposMirrors(listOf(pcdnOnly)))
    }

    @Test
    fun `expanded official upos mirrors preserve signed path and query bytes and skip akamai`() {
        val suffix = "/upgcxcode/1/2/999%2F1-1-30080.m4s?os=cosbv&deadline=1700009999" +
            "&hdnts=exp=1700009999~hmac=abc+def/ghi%3D&foo=1&foo=2&x=a+b%2Fc"
        val cos = "https://upos-sz-mirrorcos.bilivideo.com$suffix"
        val expanded = CdnClassifier.expandOfficialUposMirrors(listOf(cos))
        assertEquals(cos, expanded.first())
        assertTrue(expanded.size > 1)
        assertTrue(expanded.all { it.endsWith(suffix) })
        assertTrue(expanded.all { url -> url.substringAfter("://").substringAfter('/') == suffix.removePrefix("/") })

        val akamai = "https://upos-sz-mirrorcos.akamaized.net$suffix"
        assertEquals(listOf(akamai), CdnClassifier.expandOfficialUposMirrors(listOf(akamai)))
    }

    @Test
    fun `optional web playinfo fallback upgrades degraded api playback source`() = runTest {
        val deadline = 1_700_000_600L
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val url = chain.request().url.toString()
                val body = when {
                    url.contains("/x/frontend/finger/spi") -> """{"code":0,"data":{"b_3":"B3"}}"""
                    url.contains("/x/web-interface/nav") ->
                        """{"code":0,"data":{"wbi_img":{"img_url":"https://i0.hdslb.com/bfs/wbi/7cd084941338484aae1ad9425b84077c.png","sub_url":"https://i0.hdslb.com/bfs/wbi/4932caff0ff746eab6f01bf08b70ac45.png"}}}"""
                    url.contains("/x/web-interface/view/detail") ->
                        """{"code":0,"data":{"View":{"bvid":"BV1WEB","cid":1,"pages":[{"cid":1,"page":1},{"cid":2,"page":2}]}}}"""
                    url.contains("/x/player/") ->
                        """{"code":0,"data":{"volume":{"measured_i":-16.3,"measured_tp":-0.6},"dash":{"duration":60,"video":[{"id":32,"height":480,"bandwidth":500000,"baseUrl":"https://upos-sz-mirrorcos.bilivideo.com/upgcxcode/480.m4s?deadline=$deadline"}]}}}"""
                    url.contains("www.bilibili.com/video/BV1WEB") ->
                        """<html><script>window.__playinfo__={"code":0,"data":{"dash":{"duration":60,"video":[{"id":116,"width":1920,"height":1080,"frameRate":"60","bandwidth":6000000,"codecs":"hev1.1.6.L120.90","baseUrl":"https://upos-sz-mirrorcos.bilivideo.com/upgcxcode/1080p60.m4s?deadline=$deadline"}]}}};</script></html>"""
                    else -> """{"code":0,"data":{}}"""
                }
                val contentType = if (url.contains("www.bilibili.com/video/")) "text/html" else "application/json"
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody(contentType.toMediaType()))
                    .build()
            }
            .build()
        val api = BilibiliApi(client, Json { ignoreUnknownKeys = true })
        val resolver = PlaybackResolver(api = api, nowMs = { 1_700_000_000_000L })

        // 默认关闭时不访问网页兜底，保留标准接口结果
        val defaultSource = resolver.resolve("BV1WEB", 1L) as PlaybackSource.Dash
        assertEquals(32, defaultSource.video.single().qualityId)

        // 开启可选网页兜底后，检测到降级为 480P 时自动通过 __playinfo__ 升级至 1080P60
        resolver.enableWebPlayinfoFallback = true
        val upgraded = resolver.resolve("BV1WEB", 1L, forceRefresh = true) as PlaybackSource.Dash
        assertEquals(116, upgraded.video.single().qualityId)
        assertEquals("1080P60", upgraded.video.single().qualityLabel)
        assertNull(upgraded.loudness)

        resolver.resolveDetail("BV1WEB")
        val secondPage = resolver.resolve("BV1WEB", 2L) as PlaybackSource.Dash
        assertEquals(116, secondPage.video.single().qualityId)
        assertEquals(PlaybackLoudness(-16.3, -0.6), secondPage.loudness)
    }

    @Test
    fun `parses valid server loudness metadata for dash and progressive streams and filters placeholders`() = runTest {
        val dash = select(
            """
            {
              "volume": {
                "measured_i": -13.5,
                "measured_tp": 1.1,
                "target_i": -14,
                "target_offset": 0.5
              },
              "dash": {
                "duration": 60,
                "video": [{"id": 80, "height": 1080, "baseUrl": "https://upos-sz-mirrorcos.bilivideo.com/v.m4s"}],
                "audio": [{"id": 30280, "codecs": "mp4a.40.2", "baseUrl": "https://upos-sz-mirrorcos.bilivideo.com/a.m4s"}]
              }
            }
            """,
        ) as PlaybackSource.Dash
        val dashLoudness = checkNotNull(dash.loudness)
        assertEquals(-13.5, dashLoudness.measuredLoudnessLufs, 0.001)
        assertEquals(1.1, checkNotNull(dashLoudness.measuredTruePeakDbtp), 0.001)

        // 字符串数值兼容 + Progressive durl 透传
        val progressive = select(
            """
            {
              "volume": {
                "measured_i": "-21.4",
                "measured_tp": "-0.8",
                "target_i": "-14"
              },
              "durl": [{"url": "https://video.invalid/progressive.mp4", "length": 10000}],
              "quality": 64
            }
            """,
        ) as PlaybackSource.Progressive
        val progLoudness = checkNotNull(progressive.loudness)
        assertEquals(-21.4, progLoudness.measuredLoudnessLufs, 0.001)
        assertEquals(-0.8, checkNotNull(progLoudness.measuredTruePeakDbtp), 0.001)

        // CdnRouteOptimizer.optimize / reorderOnly 拷贝后仍完整保留 loudness 元数据
        val optimizer = CdnRouteOptimizer(
            health = CdnHealthTracker(nowMs = { 1_000L }),
            probe = CdnUrlProbe { _, _ -> CdnProbeResult.Success(20) },
        )
        assertEquals(dashLoudness, optimizer.reorderOnly(dash).loudness)
        assertEquals(dashLoudness, optimizer.optimize(dash).loudness)
        assertEquals(progLoudness, optimizer.reorderOnly(progressive).loudness)

        // B 站未测量占位值（0、0.001、>0）及极端静音异常值（-75）均应过滤为 null
        for (invalid in listOf("0", "0.001", "2.5", "-75.0", "-0.2")) {
            val filtered = select(
                """
                {
                  "volume": {"measured_i": $invalid, "target_i": -14},
                  "durl": [{"url": "https://video.invalid/progressive.mp4", "length": 10000}]
                }
                """,
            )
            assertNull("Expected measured_i=$invalid to be filtered", filtered.loudness)
        }
    }

    private fun select(raw: String): PlaybackSource =
        PlaybackSelector.select(jsonObject(raw))

    private fun jsonObject(raw: String): JsonObject =
        Json.parseToJsonElement(raw.trimIndent()).jsonObject
}
