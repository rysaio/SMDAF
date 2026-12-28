package com.smdaf.app.data.recommend

import com.smdaf.app.domain.DiscoverTopic
import com.smdaf.app.domain.RecommendationCandidate
import com.smdaf.app.domain.VideoStat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class DiscoverRepositoryTest {
    private val baseTime = 1_800_000_000L

    private class FakeSeenTracker : DiscoverSeenTracker {
        private val entries = linkedMapOf<String, Long>()
        private val records = linkedMapOf<String, DiscoverTitleRecord>()
        private val disliked = hashSetOf<String>()
        private val blocked = hashSetOf<Long>()

        override suspend fun recentEntries(nowSeconds: Long, ttlSeconds: Long): Map<String, Long> =
            pruneSeenEntries(entries, nowSeconds, ttlSeconds)

        override suspend fun record(bvids: List<String>, nowSeconds: Long) {
            bvids.forEach { entries[it] = nowSeconds }
        }

        override suspend fun recordExposures(records: List<DiscoverExposureRecord>, nowSeconds: Long) {
            records.forEach { r ->
                entries[r.bvid] = nowSeconds
                if (r.canonicalTitle.isNotEmpty()) {
                    this.records[r.bvid] = DiscoverTitleRecord(r.canonicalTitle, r.titleMask, r.creatorId)
                }
            }
        }

        override suspend fun recentTitleSignatures(nowSeconds: Long, ttlSeconds: Long): List<DiscoverTitleRecord> =
            records.values.toList()

        override suspend fun notInterestedBvids(): Set<String> = disliked.toSet()
        override suspend fun blockedCreatorIds(): Set<Long> = blocked.toSet()

        override suspend fun markNotInterested(record: DiscoverExposureRecord, nowSeconds: Long) {
            disliked += record.bvid
            entries[record.bvid] = nowSeconds
        }

        override suspend fun blockCreator(creatorId: Long, creatorName: String, nowSeconds: Long) {
            blocked += creatorId
        }

        override suspend fun clear() {
            entries.clear()
            records.clear()
            disliked.clear()
            blocked.clear()
        }
    }

    private fun topicPrefix(query: String): String = when {
        query.contains("原神") -> "原神"
        query.contains("鸣潮") -> "鸣潮"
        query.contains("绝区零") -> "绝区零"
        query.contains("异环") -> "异环"
        query.contains("终末地") -> "终末地"
        query.contains("白银之城") -> "白银之城"
        query.contains("明日方舟") -> "明日方舟"
        query.contains("无限大") -> "无限大"
        query.contains("竖屏") -> "竖屏二创"
        query.contains("AI小水怪") || query.contains("在这个小镇") || query.contains("AI动画") -> "在这个小镇"
        query.contains("PVP") -> "我的世界PVP"
        query.contains("我的世界") -> "我的世界"
        else -> "星穹铁道"
    }

    private fun officialTitlePrefix(mid: Long): String = when (mid) {
        401742377L -> "《原神》角色演示"
        1340190821L -> "《崩坏：星穹铁道》动画短片"
        1636034895L -> "《绝区零》角色EP"
        1955897084L -> "《鸣潮》共鸣者演示"
        3546636978489848L -> "《异环》实机演示"
        1265652806L -> "《明日方舟：终末地》实机演示"
        3546879304403742L -> "《白银之城》实机演示"
        161775300L -> "《明日方舟》概念PV"
        3494379073309365L -> "《无限大》实机演示"
        else -> "官方视频"
    }

    private fun buildRichRepository(
        seen: FakeSeenTracker = FakeSeenTracker(),
        beforeContext: suspend () -> Unit = {},
        nowSec: () -> Long = { baseTime },
        searchCalls: AtomicInteger = AtomicInteger(0),
        officialCalls: AtomicInteger = AtomicInteger(0),
        slowDelayForAllButFirst: Boolean = false,
        slowDelayMs: Long = 0L,
        softDeadlineMs: Long = 1_800L,
        sourceTimeoutMs: Long = 3_800L,
        context: DiscoverRepository.DiscoveryContext = DiscoverRepository.DiscoveryContext(),
    ): DiscoverRepository {
        val syllables = listOf("星海", "晨曦", "月影", "极光", "孤城", "回响", "长风", "落樱", "云巅", "微光", "苍穹", "织梦")
        return DiscoverRepository(
            fetchOfficial = { mid, page, pageSize ->
                officialCalls.incrementAndGet()
                val prefix = officialTitlePrefix(mid)
                (1..pageSize).map { idx ->
                    val unique = (mid % 1000).toInt() * 100 + page * 20 + idx
                    RecommendationCandidate(
                        bvid = "BV1OFF_${mid % 10000}_P${page}_$idx",
                        title = "$prefix - ${syllables[unique % syllables.size]}${syllables[(unique / 7) % syllables.size]} 第${page}章$idx",
                        creatorName = "官方号$mid",
                        creatorId = mid,
                        isOfficialAccount = true,
                        durationSeconds = 150L + idx * 8L,
                        publishedAtEpochSeconds = baseTime - (page * 10L + idx) * 86_400L,
                        stat = VideoStat(view = 500_000L - idx * 5_000L, like = 45_000L, coin = 12_000L, favorite = 25_000L, danmaku = 3_200L),
                    )
                }
            },
            fetchSearch = { query, order, page, recallSource ->
                val callNum = searchCalls.incrementAndGet()
                if (slowDelayForAllButFirst && callNum == 1 && slowDelayMs > 0L) {
                    delay(slowDelayMs)
                }
                val game = topicPrefix(query)
                val marker = when {
                    query.contains("MMD") -> "MMD"
                    query.contains("音乐") || query.contains("EP") || query.contains("MV") -> "交响音乐"
                    query.contains("实机") || query.contains("尘歌壶") || query.contains("基建") -> "实机演示"
                    query.contains("混剪") || query.contains("剪辑") -> "AMV混剪"
                    else -> "同人动画"
                }
                val qHash = (query.hashCode() and 0xFFFF)
                (1..14).map { idx ->
                    val seed = qHash + order.hashCode().and(0xFF) * 31 + page * 97 + idx
                    val wordA = syllables[seed % syllables.size]
                    val wordB = syllables[(seed / 5) % syllables.size]
                    val wordC = syllables[(seed / 13) % syllables.size]
                    RecommendationCandidate(
                        bvid = "BV1Q${qHash}_${order}_P${page}_$idx",
                        title = "【$game/$marker】$wordA$wordB$wordC 之章${page}x$idx 4K",
                        creatorName = "UP主_${seed % 500}",
                        creatorId = 10_000L + (seed % 5000),
                        durationSeconds = 180L + idx * 10L,
                        publishedAtEpochSeconds = baseTime - (idx * 3L + page * 5L) * 86_400L,
                        stat = VideoStat(
                            view = 120_000L + idx * 8_000L,
                            like = 0L,
                            coin = 0L,
                            favorite = 7_500L + idx * 350L,
                            danmaku = 1_600L + idx * 90L,
                        ),
                        tags = listOf(game, marker, "二创"),
                        recallSource = recallSource,
                    )
                }
            },
            contextLoader = {
                beforeContext()
                context
            },
            seenStore = seen,
            nowSeconds = nowSec,
            sourceTimeoutMs = sourceTimeoutMs,
            softDeadlineMs = softDeadlineMs,
            hardWaveDeadlineMs = softDeadlineMs + 800L,
            enableBackgroundPrefetch = false,
        )
    }


    @Test
    fun `cancelled append cannot record exposures after a refresh`() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        val seen = FakeSeenTracker()
        var hold = false
        val repo = buildRichRepository(seen = seen, beforeContext = {
            if (hold) {
                hold = false
                entered.complete(Unit)
                withContext(NonCancellable) { resume.await() }
            }
        })
        repo.refresh(true)
        hold = true
        val old = launch { repo.loadMore() }
        entered.await()
        old.cancel()
        repo.refresh(true)
        val afterRefresh = seen.recentEntries(baseTime, Long.MAX_VALUE)
        resume.complete(Unit)
        old.join()
        assertEquals(afterRefresh, seen.recentEntries(baseTime, Long.MAX_VALUE))
    }

    @Test
    fun `bandit wave planner adapts to user interest without fixed quotas and respects rate caps`() {
        val pulls = mutableMapOf<String, Int>()
        val wave0 = DiscoverSources.planBanditWave(waveIndex = 0, pullCounts = pulls)
        wave0.forEach { pulls[it.source.id] = (pulls[it.source.id] ?: 0) + 1 }
        val wave1 = DiscoverSources.planBanditWave(waveIndex = 1, pullCounts = pulls)

        assertEquals(DiscoverSources.WAVE_SIZE, wave0.size)
        assertEquals(DiscoverSources.WAVE_SIZE, wave1.size)
        assertTrue(wave0.all { it.source.topic in DiscoverTopic.entries })
        // UCB 探索驱动下，连续两波召回源显著切换，不再重复拉同一组
        val ids0 = wave0.map { it.source.id }.toSet()
        val ids1 = wave1.map { it.source.id }.toSet()
        assertTrue("Wave 0 and Wave 1 should explore distinct sources", (ids0 intersect ids1).isEmpty())

        // 当用户强烈偏好终末地与白银之城时，Bandit 自动向这两款游戏倾斜，不强制平均配比
        val focusedAffinity = DiscoverTopic.entries.filter { it.isSpecific }.associateWith { 0.15f } + mapOf(
            DiscoverTopic.ENDFIELD to 1.0f,
            DiscoverTopic.SILVER_PALACE to 0.95f,
        )
        val focusedWave = DiscoverSources.planBanditWave(
            waveIndex = 0,
            topicAffinity = focusedAffinity,
        )
        val focusedCount = focusedWave.count {
            it.source.topic == DiscoverTopic.ENDFIELD || it.source.topic == DiscoverTopic.SILVER_PALACE
        }
        assertTrue("Expected bandit to favor user-preferred games, got $focusedCount/${focusedWave.size}", focusedCount >= 5)

        // 启用 Web 推荐与关联扩散后，搜索与空间请求均受限频上限保护
        val mixedWave = DiscoverSources.planBanditWave(
            waveIndex = 0,
            includeWebFeed = true,
            includePopular = true,
            relatedSeeds = listOf("BV1SEED00001" to DiscoverTopic.WUTHERING_WAVES),
        )
        assertTrue(mixedWave.count { it.source.channel == DiscoverChannel.TOPIC_SEARCH } <= DiscoverSources.MAX_SEARCH_PER_WAVE)
        assertTrue(mixedWave.count { it.source.channel == DiscoverChannel.CREATOR_SPACE } <= DiscoverSources.MAX_SPACE_PER_WAVE)
        assertTrue(mixedWave.any { it.source.channel == DiscoverChannel.WEB_RECOMMEND })
        assertTrue(mixedWave.any { it.source.channel == DiscoverChannel.RELATED_GRAPH })
    }

    @Test
    fun `author diversity multiplier follows X-algorithm exponential decay with floor`() {
        val m0 = DiscoverRepository.diversityMultiplier(decayFactor = 0.55f, floor = 0.15f, occurrences = 0)
        val m1 = DiscoverRepository.diversityMultiplier(decayFactor = 0.55f, floor = 0.15f, occurrences = 1)
        val m2 = DiscoverRepository.diversityMultiplier(decayFactor = 0.55f, floor = 0.15f, occurrences = 2)
        val m10 = DiscoverRepository.diversityMultiplier(decayFactor = 0.55f, floor = 0.15f, occurrences = 10)

        assertEquals(1.0f, m0, 1e-5f)
        assertEquals(0.6175f, m1, 1e-4f)
        assertTrue(m1 > m2 && m2 > m10)
        assertTrue(m10 >= 0.15f)
    }

    @Test
    fun `consecutive refreshes deliver brand new non-overlapping content and hit warm reserve`() = runBlocking {
        val searchCalls = AtomicInteger(0)
        val officialCalls = AtomicInteger(0)
        val repo = buildRichRepository(searchCalls = searchCalls, officialCalls = officialCalls)

        val batch1 = repo.refresh(force = true)
        val callsAfterFirst = searchCalls.get() + officialCalls.get()

        val batch2 = repo.refresh(force = true)
        val callsAfterSecond = searchCalls.get() + officialCalls.get()

        val batch3 = repo.refresh(force = true)
        val batch4 = repo.refresh(force = true)

        assertEquals(24, batch1.items.size)
        assertEquals(24, batch2.items.size)
        assertEquals(24, batch3.items.size)
        assertEquals(24, batch4.items.size)

        // 第二次连续刷新直接命中内存热缓冲池，零新增阻塞网络请求
        assertEquals(callsAfterFirst, callsAfterSecond)

        val ids1 = batch1.items.map { it.candidate.bvid }.toSet()
        val ids2 = batch2.items.map { it.candidate.bvid }.toSet()
        val ids3 = batch3.items.map { it.candidate.bvid }.toSet()
        val ids4 = batch4.items.map { it.candidate.bvid }.toSet()

        assertTrue((ids1 intersect ids2).isEmpty())
        assertTrue((ids2 intersect ids3).isEmpty())
        assertTrue((ids3 intersect ids4).isEmpty())
        assertTrue((ids1 intersect ids4).isEmpty())
    }

    @Test
    fun `continuous loadMore appends unique batches seamlessly without dead end`() = runBlocking {
        val repo = buildRichRepository()
        val first = repo.refresh(force = true)
        val allSeen = first.items.mapTo(mutableSetOf()) { it.candidate.bvid }

        repeat(4) { step ->
            val more = repo.loadMore()
            assertTrue("Step $step should continue loading", more.hasMore)
            assertEquals("Step $step should return full loadMore batch", 20, more.items.size)
            val newIds = more.items.map { it.candidate.bvid }.toSet()
            assertTrue("Step $step must not overlap already shown items", (allSeen intersect newIds).isEmpty())
            allSeen += newIds
        }

        // 所有内容严格在 6 款目标游戏范围内，不要求单批强制均分
        assertTrue(first.items.all { it.topic in DiscoverTopic.entries })
    }

    @Test
    fun `single refresh does not require all six games when subset provides quality candidates`() = runBlocking {
        val seen = FakeSeenTracker()
        val wordsA = listOf("佩丽卡", "陈千语", "伊冯", "管理员", "帝江号", "四号谷地", "协议核心", "源石风暴", "荒原灯塔", "极昼航线", "工业纪元", "星门遗迹", "银翼突袭")
        val wordsB = listOf("黎明交响", "雨夜独白", "钢铁回声", "霜雪远征", "流光巡礼", "苍穹跃迁", "云端工厂", "赤红地平线", "幽谷诗篇", "碎星挽歌", "晨曦誓约", "孤帆破浪", "微尘奇迹")
        val subsetCandidates = (0 until 26).map { idx ->
            val a = wordsA[idx % wordsA.size]
            val b = wordsB[(idx / 2 + idx * 3) % wordsB.size]
            RecommendationCandidate(
                bvid = "BV1ENDFIELD_${idx + 1}",
                title = "【终末地/同人动画】$a × $b 特别篇${idx + 1}",
                creatorName = "创作者${idx + 1}",
                creatorId = 2000L + idx,
                durationSeconds = 210L,
                publishedAtEpochSeconds = baseTime - (idx + 1) * 86_400L,
                stat = VideoStat(view = 160_000L, like = 14_000L, favorite = 11_000L, danmaku = 1_500L),
                tags = listOf("终末地", "同人动画"),
            )
        }
        val repo = DiscoverRepository(
            fetchOfficial = { _, _, _ -> emptyList() },
            fetchSearch = { query, _, _, _ -> if (query.contains("终末地")) subsetCandidates else emptyList() },
            contextLoader = {
                DiscoverRepository.DiscoveryContext(
                    topicDistribution = mapOf(DiscoverTopic.ENDFIELD to 1.0f),
                )
            },
            seenStore = seen,
            nowSeconds = { baseTime },
            enableBackgroundPrefetch = false,
        )

        val batch = repo.refresh(force = true)
        assertEquals(24, batch.items.size)
        assertTrue(batch.items.all { it.topic == DiscoverTopic.ENDFIELD })
    }

    @Test
    fun `near duplicate 4k reuploads are collapsed with official preferred`() = runBlocking {
        val seen = FakeSeenTracker()
        val repo = DiscoverRepository(
            fetchOfficial = { mid, _, _ ->
                if (mid == 401742377L) {
                    listOf(
                        RecommendationCandidate(
                            bvid = "BV1OFFICIAL_FURINA",
                            title = "《原神》角色演示-「芙宁娜：世界皆舞台」",
                            creatorName = "原神",
                            creatorId = 401742377L,
                            isOfficialAccount = true,
                            durationSeconds = 180L,
                            publishedAtEpochSeconds = baseTime - 86_400L,
                            stat = VideoStat(view = 3_000_000L, like = 300_000L, favorite = 200_000L),
                        ),
                    )
                } else {
                    emptyList()
                }
            },
            fetchSearch = { query, _, _, _ ->
                if (query.contains("原神")) {
                    listOf(
                        RecommendationCandidate(
                            bvid = "BV1REUPLOAD_4K",
                            title = "【4K60帧 HDR】原神 角色演示 芙宁娜 世界皆舞台 纯享版",
                            creatorName = "高码率搬运君",
                            creatorId = 7777L,
                            durationSeconds = 180L,
                            publishedAtEpochSeconds = baseTime - 40_000L,
                            stat = VideoStat(view = 200_000L, like = 10_000L, favorite = 8_000L),
                            tags = listOf("原神", "角色演示"),
                        ),
                        RecommendationCandidate(
                            bvid = "BV1UNIQUE_FAN",
                            title = "【原神/手书】纳西妲的梦境交响曲",
                            creatorName = "原创画师",
                            creatorId = 8888L,
                            durationSeconds = 210L,
                            publishedAtEpochSeconds = baseTime - 86_400L,
                            stat = VideoStat(view = 180_000L, like = 20_000L, favorite = 15_000L),
                            tags = listOf("原神", "手书"),
                        ),
                    )
                } else {
                    emptyList()
                }
            },
            contextLoader = {
                DiscoverRepository.DiscoveryContext(
                    topicDistribution = mapOf(DiscoverTopic.GENSHIN to 1.0f),
                )
            },
            seenStore = seen,
            nowSeconds = { baseTime },
            enableBackgroundPrefetch = false,
        )

        val batch = repo.refresh(force = true)
        val bvids = batch.items.map { it.candidate.bvid }

        assertTrue("Official original should be kept", "BV1OFFICIAL_FURINA" in bvids)
        assertFalse("4K near-duplicate reupload must be dropped", "BV1REUPLOAD_4K" in bvids)
        assertTrue("Distinct fan creation should remain", "BV1UNIQUE_FAN" in bvids)
    }

    @Test
    fun `soft deadline prevents slow straggler from blocking refresh`() = runBlocking {
        val repo = buildRichRepository(
            slowDelayForAllButFirst = true,
            slowDelayMs = 2_500L,
            softDeadlineMs = 250L,
            sourceTimeoutMs = 3_000L,
        )
        val start = System.currentTimeMillis()
        val batch = repo.refresh(force = true)
        val elapsed = System.currentTimeMillis() - start

        assertEquals(24, batch.items.size)
        assertTrue("Soft deadline should return well before 2500ms straggler, took ${elapsed}ms", elapsed < 1_400L)
    }

    @Test
    fun `fallback recycling avoids repeating the immediately previous screen`() = runBlocking {
        val seen = FakeSeenTracker()
        val fixedVideos = (1..30).map { idx ->
            RecommendationCandidate(
                bvid = "BV1FIXED_$idx",
                title = "【终末地/同人动画】塔卫二开拓纪元第${idx}章星辰",
                creatorName = "创作者$idx",
                creatorId = 1000L + idx,
                durationSeconds = 200L,
                publishedAtEpochSeconds = baseTime - idx * 86_400L,
                stat = VideoStat(view = 90_000L, like = 8_000L, favorite = 6_000L, danmaku = 900L),
                tags = listOf("终末地", "同人动画"),
            )
        }
        val repo = DiscoverRepository(
            fetchOfficial = { _, _, _ -> emptyList() },
            fetchSearch = { query, _, _, _ -> if (query.contains("终末地")) fixedVideos else emptyList() },
            contextLoader = {
                DiscoverRepository.DiscoveryContext(
                    topicDistribution = mapOf(DiscoverTopic.ENDFIELD to 1.0f),
                )
            },
            seenStore = seen,
            nowSeconds = { baseTime },
            enableBackgroundPrefetch = false,
        )

        val first = repo.refresh(force = true)
        val second = repo.refresh(force = true)

        val firstSet = first.items.map { it.candidate.bvid }.toSet()
        val secondSet = second.items.map { it.candidate.bvid }.toSet()
        assertTrue(firstSet.isNotEmpty() && secondSet.isNotEmpty())
        assertTrue(firstSet != secondSet)
    }

    @Test
    fun `default mode uses Bilibili App feed with Web fallback and switches to App push when toggled`() = runBlocking {
        var appFeedCalls = 0
        var webFeedCalls = 0
        var customSearchCalls = 0
        var failAppFeed = false
        val seen = FakeSeenTracker()

        val repo = DiscoverRepository(
            fetchOfficial = { _, _, _ -> emptyList() },
            fetchSearch = { query, _, _, _ ->
                customSearchCalls++
                if (query.contains("终末地")) {
                    (1..16).map { idx ->
                        RecommendationCandidate(
                            bvid = "BV1CUSTOM_$idx",
                            title = "【终末地/同人动画】塔卫二交响曲 第${idx}章星海",
                            creatorName = "创作者$idx",
                            creatorId = 3000L + idx,
                            durationSeconds = 200L,
                            publishedAtEpochSeconds = baseTime - idx * 86_400L,
                            stat = VideoStat(view = 150_000L, like = 12_000L, favorite = 9_000L, danmaku = 1_500L),
                            tags = listOf("终末地", "同人动画"),
                        )
                    }
                } else emptyList()
            },
            contextLoader = { DiscoverRepository.DiscoveryContext(topicDistribution = mapOf(DiscoverTopic.ENDFIELD to 1.0f)) },
            seenStore = seen,
            fetchAppFeed = { idx, _, _ ->
                appFeedCalls++
                com.smdaf.app.data.bilibili.AppFeedPage(
                    items = (1..12).map { i ->
                        RecommendationCandidate(
                            bvid = "BV1APP_${appFeedCalls}_$i",
                            title = "B站App兜底视频 $i",
                            creatorName = "UP_$i",
                            creatorId = 500L + i,
                            durationSeconds = 180L,
                            stat = VideoStat(view = 80_000L),
                        )
                    },
                    nextIdx = idx + 100L,
                )
            },
            fetchWebFeed = { freshIdx ->
                webFeedCalls++
                if (failAppFeed) throw RuntimeException("web feed down")
                (1..12).map { i ->
                    RecommendationCandidate(
                        bvid = "BV1WEB_${freshIdx}_$i",
                        title = "B站Web推荐视频 $i",
                        creatorName = "WebUP_$i",
                        creatorId = 700L + i,
                        durationSeconds = 180L,
                        stat = VideoStat(view = 60_000L),
                    )
                }
            },
            initialUseAppPush = false,
            nowSeconds = { baseTime },
            enableBackgroundPrefetch = false,
        )

        // 1. 默认优先走 B 站 Web WBI 首页推荐流（零 App 推荐与自定义搜索调用）
        val webBatch = repo.refresh(force = true)
        assertEquals(12, webBatch.items.size)
        assertTrue(webBatch.items.all { it.candidate.bvid.startsWith("BV1WEB_") })
        assertEquals(1, webFeedCalls)
        assertEquals(0, appFeedCalls)
        assertEquals(0, customSearchCalls)

        // 2. Web 端推荐接口异常时自动兜底 App REST 推荐流
        failAppFeed = true
        val appBatch = repo.loadMore()
        assertEquals(10, appBatch.items.size)
        assertTrue(appBatch.items.all { it.candidate.bvid.startsWith("BV1APP_") })
        assertEquals(1, appFeedCalls)

        // 3. 设置内开启「应用推送」后无缝切回多路精选推送机制（且可混入 Web 推荐流）
        repo.setUseAppPush(true)
        assertTrue(repo.useAppPushFlow.value)
        val customBatch = repo.refresh(force = true)
        assertTrue(customBatch.items.isNotEmpty())
        assertTrue(customBatch.items.any { it.candidate.bvid.startsWith("BV1CUSTOM_") })
        assertTrue(customSearchCalls > 0)
    }

    @Test
    fun `app push mixes web feed related graph and respects not interested and blocked creators`() = runBlocking {
        val seen = FakeSeenTracker()
        val repo = DiscoverRepository(
            fetchOfficial = { _, _, _ -> emptyList() },
            fetchSearch = { query, _, _, _ ->
                if (query.contains("白银之城")) {
                    listOf(
                        RecommendationCandidate(
                            bvid = "BV1SP_SEARCH1",
                            title = "【白银之城】雾宁同人动画短片",
                            creatorName = "白银画师",
                            creatorId = 5001L,
                            durationSeconds = 45L,
                            publishedAtEpochSeconds = baseTime - 86_400L,
                            stat = VideoStat(view = 90_000L, like = 9_000L, favorite = 4_000L, danmaku = 500L),
                            tags = listOf("白银之城"),
                            hasLikeStat = true,
                            hasSaveStat = true,
                        ),
                    )
                } else emptyList()
            },
            fetchWebFeed = {
                listOf(
                    RecommendationCandidate(
                        bvid = "BV1WEB_MIX_1",
                        title = "在这个小镇，每个人都在藏着秘密",
                        creatorName = "AI小水怪",
                        creatorId = 6001L,
                        durationSeconds = 135L,
                        publishedAtEpochSeconds = baseTime - 40_000L,
                        stat = VideoStat(view = 420_000L, like = 38_000L, danmaku = 2_100L),
                        hasLikeStat = true,
                    ),
                    RecommendationCandidate(
                        bvid = "BV1BLOCK_UP_1",
                        title = "被屏蔽作者的视频",
                        creatorName = "屏蔽UP",
                        creatorId = 9999L,
                        durationSeconds = 180L,
                        publishedAtEpochSeconds = baseTime - 40_000L,
                        stat = VideoStat(view = 120_000L, like = 10_000L),
                        hasLikeStat = true,
                    ),
                )
            },
            fetchRelated = {
                listOf(
                    RecommendationCandidate(
                        bvid = "BV1REL_MIX_1",
                        title = "鸣潮 今汐 竖屏丝滑转场卡点",
                        creatorName = "竖屏UP",
                        creatorId = 7001L,
                        durationSeconds = 28L,
                        isVertical = true,
                        publishedAtEpochSeconds = baseTime - 50_000L,
                        stat = VideoStat(view = 150_000L, like = 16_000L, favorite = 8_000L, danmaku = 600L),
                        hasLikeStat = true,
                        hasSaveStat = true,
                    ),
                )
            },
            contextLoader = {
                DiscoverRepository.DiscoveryContext(
                    topicDistribution = mapOf(DiscoverTopic.SILVER_PALACE to 0.6f, DiscoverTopic.AI_SHORTS to 0.4f),
                    relatedSeedCandidates = listOf("BV1SEED_AI" to DiscoverTopic.AI_SHORTS),
                )
            },
            seenStore = seen,
            initialUseAppPush = true,
            nowSeconds = { baseTime },
            enableBackgroundPrefetch = false,
        )

        repo.blockCreator(9999L, "屏蔽UP")
        val batch = repo.refresh(force = true)
        val ids = batch.items.map { it.candidate.bvid }
        assertTrue("Web feed quality item should be mixed in", "BV1WEB_MIX_1" in ids)
        assertTrue("Related graph vertical short should be mixed in", "BV1REL_MIX_1" in ids)
        assertFalse("Blocked creator video must be dropped", "BV1BLOCK_UP_1" in ids)

        val target = batch.items.first { it.candidate.bvid == "BV1WEB_MIX_1" }
        repo.markNotInterested(target)
        assertTrue("BV1WEB_MIX_1" in seen.notInterestedBvids())
    }

    @Test
    fun `concurrent default mode refreshes share one in-flight web feed request`() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val webCalls = AtomicInteger(0)
        val repo = DiscoverRepository(
            fetchOfficial = { _, _, _ -> emptyList() },
            fetchSearch = { _, _, _, _ -> emptyList() },
            contextLoader = { DiscoverRepository.DiscoveryContext() },
            seenStore = FakeSeenTracker(),
            fetchWebFeed = {
                webCalls.incrementAndGet()
                entered.complete(Unit)
                release.await()
                (1..12).map { i ->
                    RecommendationCandidate(
                        bvid = "BV1SHARED_$i",
                        title = "共享请求视频 $i",
                        creatorName = "UP_$i",
                        creatorId = 900L + i,
                        durationSeconds = 180L,
                        stat = VideoStat(view = 60_000L),
                    )
                }
            },
            initialUseAppPush = false,
            nowSeconds = { baseTime },
            enableBackgroundPrefetch = false,
        )
        val first = async { repo.refresh(force = true) }
        entered.await()
        val second = async(start = CoroutineStart.UNDISPATCHED) { repo.refresh(force = true) }
        release.complete(Unit)
        val a = first.await()
        val b = second.await()

        assertEquals(1, webCalls.get())
        assertEquals(12, a.items.size)
        assertEquals(a.items.map { it.candidate.bvid }, b.items.map { it.candidate.bvid })
    }

    @Test
    fun `cancelling coalesced feed owner does not cancel waiter`() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val webCalls = AtomicInteger(0)
        val repo = DiscoverRepository(
            fetchOfficial = { _, _, _ -> emptyList() },
            fetchSearch = { _, _, _, _ -> emptyList() },
            contextLoader = { DiscoverRepository.DiscoveryContext() },
            seenStore = FakeSeenTracker(),
            fetchWebFeed = {
                webCalls.incrementAndGet()
                entered.complete(Unit)
                release.await()
                (1..12).map { i ->
                    RecommendationCandidate(
                        bvid = "BV1OWNER_$i",
                        title = "单飞取消测试 $i",
                        creatorName = "UP_$i",
                        creatorId = 700L + i,
                        durationSeconds = 180L,
                        stat = VideoStat(view = 50_000L),
                    )
                }
            },
            initialUseAppPush = false,
            nowSeconds = { baseTime },
            enableBackgroundPrefetch = false,
        )
        val owner = launch(Dispatchers.Default) { repo.refresh(force = true) }
        entered.await()
        val waiter = async(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) { repo.refresh(force = true) }
        owner.cancelAndJoin()
        release.complete(Unit)
        val batch = withTimeout(2_000L) { waiter.await() }

        assertEquals(1, webCalls.get())
        assertEquals(12, batch.items.size)
    }

    @Test
    fun `leaving discovery or switching account stops the unused feed request`() = runBlocking {
        for (switchAccount in listOf(false, true)) {
            val started = CompletableDeferred<Unit>()
            val stopped = CompletableDeferred<Unit>()
            val repo = DiscoverRepository(
                fetchOfficial = { _, _, _ -> emptyList() },
                fetchSearch = { _, _, _, _ -> emptyList() },
                contextLoader = { DiscoverRepository.DiscoveryContext() },
                seenStore = FakeSeenTracker(),
                initialUseAppPush = false,
                fetchWebFeed = {
                    started.complete(Unit)
                    try { kotlinx.coroutines.awaitCancellation() } finally { stopped.complete(Unit) }
                },
            )
            val refresh = launch { repo.refresh(force = true) }
            started.await()
            if (switchAccount) repo.clearSession() else refresh.cancel()
            withTimeout(1000) { stopped.await(); refresh.join() }
            assertTrue(refresh.isCancelled)
        }
    }

    @Test
    fun `web feed timeout falls back to app feed quickly`() = runBlocking {
        val repo = DiscoverRepository(
            fetchOfficial = { _, _, _ -> emptyList() },
            fetchSearch = { _, _, _, _ -> emptyList() },
            contextLoader = { DiscoverRepository.DiscoveryContext() },
            seenStore = FakeSeenTracker(),
            fetchAppFeed = { idx, _, _ ->
                com.smdaf.app.data.bilibili.AppFeedPage(
                    items = (1..12).map { i ->
                        RecommendationCandidate(
                            bvid = "BV1TIMEOUT_APP_$i",
                            title = "超时兜底视频 $i",
                            creatorName = "UP_$i",
                            creatorId = 800L + i,
                            durationSeconds = 180L,
                            stat = VideoStat(view = 80_000L),
                        )
                    },
                    nextIdx = idx + 100L,
                )
            },
            fetchWebFeed = {
                delay(2_000)
                emptyList()
            },
            initialUseAppPush = false,
            nowSeconds = { baseTime },
            enableBackgroundPrefetch = false,
            webFeedTimeoutMs = 50L,
            appFeedTimeoutMs = 500L,
        )
        val start = System.currentTimeMillis()
        val batch = repo.refresh(force = true)
        val elapsed = System.currentTimeMillis() - start

        assertEquals(12, batch.items.size)
        assertTrue(batch.items.all { it.candidate.bvid.startsWith("BV1TIMEOUT_APP_") })
        assertTrue("Expected fallback well before 2000ms, took ${elapsed}ms", elapsed < 1_000L)
    }

    @Test
    fun `compiled Aho-Corasick and 64-bit dedup push pipeline stays fast on warm 360-candidate batch`() = runBlocking {
        val samplesMs = List(5) {
            val repo = buildRichRepository()
            // 预热 JIT 与 reservePool
            assertEquals(24, repo.refresh(force = true).items.size)
            val startNs = System.nanoTime()
            val batch = repo.refresh(force = true)
            val elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0
            assertEquals(24, batch.items.size)
            elapsedMs
        }
        val bestMs = samplesMs.min()
        assertTrue(
            "Expected best warm push refresh < 100ms, samples=${samplesMs.joinToString { "%.2fms".format(it) }}",
            bestMs < 100.0,
        )
    }
}
