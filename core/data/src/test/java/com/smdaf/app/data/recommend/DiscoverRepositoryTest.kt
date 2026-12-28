package com.smdaf.app.data.recommend

import com.smdaf.app.domain.GENERAL_DISCOVER_TOPIC_ID
import com.smdaf.app.domain.LocalDiscoverFeedback
import com.smdaf.app.domain.RecommendationCandidate
import com.smdaf.app.domain.VideoStat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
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
        private val feedbackStates = linkedMapOf<String, Pair<DiscoverExposureRecord, LocalDiscoverFeedback>>()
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
                    this.records[r.bvid] = DiscoverTitleRecord(r.canonicalTitle, r.creatorId)
                }
            }
        }

        override suspend fun recentTitleSignatures(nowSeconds: Long, ttlSeconds: Long): List<DiscoverTitleRecord> =
            records.values.toList()

        override suspend fun notInterestedBvids(): Set<String> =
            feedbackStates.filterValues { it.second == LocalDiscoverFeedback.DISLIKE }.keys.toSet()

        override suspend fun blockedCreatorIds(): Set<Long> = blocked.toSet()

        override suspend fun feedbackStateOf(bvid: String): LocalDiscoverFeedback =
            feedbackStates[bvid]?.second ?: LocalDiscoverFeedback.NONE

        override suspend fun setFeedback(record: DiscoverExposureRecord, feedback: LocalDiscoverFeedback, nowSeconds: Long) {
            entries[record.bvid] = nowSeconds
            if (feedback == LocalDiscoverFeedback.NONE) {
                feedbackStates.remove(record.bvid)
            } else {
                feedbackStates[record.bvid] = record to feedback
            }
        }

        override suspend fun localFeedbackProfile(): LocalFeedbackProfile {
            val likedSeeds = mutableListOf<Pair<String, String>>()
            val likedCreators = hashMapOf<Long, Float>()
            val likedTopics = hashMapOf<String, Float>()
            val dislikedIds = hashSetOf<String>()
            val dislikedCreators = hashMapOf<Long, Float>()
            val dislikedTopics = hashMapOf<String, Float>()
            for ((rec, fb) in feedbackStates.values) {
                val topic = rec.topicId.takeIf { it.isNotBlank() && it != GENERAL_DISCOVER_TOPIC_ID }
                when (fb) {
                    LocalDiscoverFeedback.LIKE -> {
                        likedSeeds += rec.bvid to (topic ?: GENERAL_DISCOVER_TOPIC_ID)
                        if (rec.creatorId > 0L) likedCreators[rec.creatorId] = (likedCreators[rec.creatorId] ?: 0f) + 1f
                        if (topic != null) likedTopics[topic] = (likedTopics[topic] ?: 0f) + 1f
                    }
                    LocalDiscoverFeedback.DISLIKE -> {
                        dislikedIds += rec.bvid
                        if (rec.creatorId > 0L) dislikedCreators[rec.creatorId] = (dislikedCreators[rec.creatorId] ?: 0f) + 1f
                        if (topic != null) dislikedTopics[topic] = (dislikedTopics[topic] ?: 0f) + 1f
                    }
                    LocalDiscoverFeedback.NONE -> Unit
                }
            }
            return LocalFeedbackProfile(likedSeeds, likedCreators, likedTopics, dislikedIds, dislikedCreators, dislikedTopics)
        }

        override suspend fun markNotInterested(record: DiscoverExposureRecord, nowSeconds: Long) =
            setFeedback(record, LocalDiscoverFeedback.DISLIKE, nowSeconds)

        override suspend fun blockCreator(creatorId: Long, creatorName: String, nowSeconds: Long) {
            blocked += creatorId
        }

        override suspend fun clear() {
            entries.clear()
            records.clear()
            feedbackStates.clear()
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
        creatorCalls: AtomicInteger = AtomicInteger(0),
        slowDelayForFirst: Boolean = false,
        slowDelayMs: Long = 0L,
        softDeadlineMs: Long = 1_800L,
        sourceTimeoutMs: Long = 3_800L,
        context: DiscoverRepository.DiscoveryContext = DiscoverRepository.DiscoveryContext(),
    ): DiscoverRepository {
        val syllables = listOf("星海", "晨曦", "月影", "极光", "孤城", "回响", "长风", "落樱", "云巅", "微光", "苍穹", "织梦")
        return DiscoverRepository(
            fetchCreator = { mid, page, pageSize ->
                creatorCalls.incrementAndGet()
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
            fetchSearch = { query, order, page, recallSource, _ ->
                val callNum = searchCalls.incrementAndGet()
                if (slowDelayForFirst && callNum == 1 && slowDelayMs > 0L) delay(slowDelayMs)
                val game = topicPrefix(query)
                val marker = when {
                    query.contains("MMD") -> "MMD"
                    query.contains("音乐") || query.contains("EP") || query.contains("MV") -> "交响音乐"
                    query.contains("实机") -> "实机演示"
                    query.contains("混剪") -> "AMV混剪"
                    else -> "同人动画"
                }
                val qHash = query.hashCode() and 0xFFFF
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
                        stat = VideoStat(view = 120_000L + idx * 8_000L, favorite = 7_500L + idx * 350L, danmaku = 1_600L + idx * 90L),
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
    fun `wave planner rotates sources honors topic preference respects caps and skips low yield cursors`() {
        fun stub(id: String, topic: String, group: DiscoverSourceGroup, weight: Float = 1.0f) =
            DiscoverCandidateSource(id, topic, group, weight) { _, _ -> emptyList() }

        val sources = buildList {
            add(stub("web", GENERAL_DISCOVER_TOPIC_ID, DiscoverSourceGroup.WEB_FEED, 1.0f))
            add(stub("rel1", "wuthering_waves", DiscoverSourceGroup.RELATED, 1.12f))
            DiscoverSources.defaultTopicSeeds.forEach { seed ->
                if (seed.officialMid > 0L) add(stub("c_${seed.id}", seed.id, DiscoverSourceGroup.CREATOR, 1.08f))
                seed.queries.forEachIndexed { i, _ -> add(stub("s_${seed.id}_$i", seed.id, DiscoverSourceGroup.SEARCH, 1.04f)) }
            }
        }

        val pulls = mutableMapOf<String, Int>()
        val wave0 = DiscoverSources.planWave(0, sources, pulls)
        wave0.forEach { pulls[it.source.id] = (pulls[it.source.id] ?: 0) + 1 }
        val wave1 = DiscoverSources.planWave(1, sources, pulls)

        assertEquals(DiscoverSources.WAVE_SIZE, wave0.size)
        assertTrue(wave0.count { it.source.group == DiscoverSourceGroup.SEARCH } <= DiscoverSources.MAX_SEARCH_PER_WAVE)
        assertTrue(wave0.count { it.source.group == DiscoverSourceGroup.CREATOR } <= DiscoverSources.MAX_CREATOR_PER_WAVE)
        assertTrue(wave0.any { it.source.group == DiscoverSourceGroup.WEB_FEED })
        assertTrue(wave0.any { it.source.group == DiscoverSourceGroup.RELATED })
        assertTrue((wave0.filter { it.source.group == DiscoverSourceGroup.SEARCH }.map { it.source.id }.toSet() intersect
            wave1.filter { it.source.group == DiscoverSourceGroup.SEARCH }.map { it.source.id }.toSet()).isEmpty())

        // 用户强烈偏好终末地与白银之城时，规划器优先挑选对应主题
        val focused = DiscoverSources.planWave(
            waveIndex = 0,
            sources = sources.filter { it.group == DiscoverSourceGroup.SEARCH || it.group == DiscoverSourceGroup.CREATOR },
            topicScores = mapOf("endfield" to 1.0f, "silver_palace" to 0.9f),
        )
        assertTrue(focused.count { it.source.topicId == "endfield" || it.source.topicId == "silver_palace" } >= 4)

        // 连续低产游标触发切换排序并最终短暂跳过
        var cur: SourceCursor? = null
        repeat(10) { cur = DiscoverSources.advanceCursor(cur, unseenYield = 0.05f, currentWave = 2) }
        assertTrue((cur?.skipUntilWave ?: 0) > 2)
    }

    @Test
    fun `consecutive refreshes deliver brand new non-overlapping content and hit warm pool`() = runBlocking {
        val searchCalls = AtomicInteger(0)
        val creatorCalls = AtomicInteger(0)
        val repo = buildRichRepository(searchCalls = searchCalls, creatorCalls = creatorCalls)

        val batch1 = repo.refresh(force = true)
        val callsAfterFirst = searchCalls.get() + creatorCalls.get()
        val batch2 = repo.refresh(force = true)
        val callsAfterSecond = searchCalls.get() + creatorCalls.get()
        val batch3 = repo.refresh(force = true)

        assertEquals(24, batch1.items.size)
        assertEquals(24, batch2.items.size)
        assertEquals(24, batch3.items.size)
        assertEquals(callsAfterFirst, callsAfterSecond)

        val ids1 = batch1.items.map { it.candidate.bvid }.toSet()
        val ids2 = batch2.items.map { it.candidate.bvid }.toSet()
        val ids3 = batch3.items.map { it.candidate.bvid }.toSet()
        assertTrue((ids1 intersect ids2).isEmpty())
        assertTrue((ids2 intersect ids3).isEmpty())
        assertTrue((ids1 intersect ids3).isEmpty())
    }

    @Test
    fun `continuous loadMore appends unique batches seamlessly`() = runBlocking {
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
    }

    @Test
    fun `near duplicate 4k reuploads are collapsed with official preferred`() = runBlocking {
        val repo = DiscoverRepository(
            fetchCreator = { mid, _, _ ->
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
                } else emptyList()
            },
            fetchSearch = { query, _, _, _, _ ->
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
                } else emptyList()
            },
            contextLoader = { DiscoverRepository.DiscoveryContext(topicScores = mapOf("genshin" to 1.0f)) },
            seenStore = FakeSeenTracker(),
            nowSeconds = { baseTime },
            enableBackgroundPrefetch = false,
        )

        val batch = repo.refresh(force = true)
        val bvids = batch.items.map { it.candidate.bvid }
        assertTrue("BV1OFFICIAL_FURINA" in bvids)
        assertFalse("BV1REUPLOAD_4K" in bvids)
        assertTrue("BV1UNIQUE_FAN" in bvids)
    }

    @Test
    fun `soft deadline prevents slow straggler from blocking refresh`() = runBlocking {
        val repo = buildRichRepository(
            slowDelayForFirst = true,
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
    fun `default mode prefers web feed with app fallback and switches to custom push when toggled`() = runBlocking {
        var appFeedCalls = 0
        var webFeedCalls = 0
        var customSearchCalls = 0
        var failWeb = false
        val seen = FakeSeenTracker()

        val repo = DiscoverRepository(
            fetchCreator = { _, _, _ -> emptyList() },
            fetchSearch = { query, _, _, _, _ ->
                customSearchCalls++
                if (query.contains("终末地")) {
                    (1..16).map { idx ->
                        RecommendationCandidate(
                            bvid = "BV1CUSTOM_$idx",
                            title = "【终末地/同人动画】交响曲 第${idx}章星海",
                            creatorName = "创作者$idx",
                            creatorId = 3000L + idx,
                            durationSeconds = 200L,
                            publishedAtEpochSeconds = baseTime - idx * 86_400L,
                            stat = VideoStat(view = 150_000L, like = 12_000L, favorite = 9_000L, danmaku = 1_500L),
                        )
                    }
                } else emptyList()
            },
            contextLoader = { DiscoverRepository.DiscoveryContext(topicScores = mapOf("endfield" to 1.0f)) },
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
                if (failWeb) throw RuntimeException("web feed down")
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

        val webBatch = repo.refresh(force = true)
        assertEquals(12, webBatch.items.size)
        assertTrue(webBatch.items.all { it.candidate.bvid.startsWith("BV1WEB_") })
        assertEquals(1, webFeedCalls)
        assertEquals(0, appFeedCalls)
        assertEquals(0, customSearchCalls)

        failWeb = true
        val appBatch = repo.loadMore()
        assertEquals(10, appBatch.items.size)
        assertTrue(appBatch.items.all { it.candidate.bvid.startsWith("BV1APP_") })
        assertEquals(1, appFeedCalls)

        repo.setUseAppPush(true)
        assertTrue(repo.useAppPushFlow.value)
        val customBatch = repo.refresh(force = true)
        assertTrue(customBatch.items.any { it.candidate.bvid.startsWith("BV1CUSTOM_") })
        assertTrue(customSearchCalls > 0)
    }

    @Test
    fun `local like and dislike feedback updates ledger boosts related seeds and filters disliked or blocked items`() = runBlocking {
        val seen = FakeSeenTracker()
        val relatedQueried = mutableListOf<String>()
        val repo = DiscoverRepository(
            fetchCreator = { _, _, _ -> emptyList() },
            fetchSearch = { _, _, _, _, _ -> emptyList() },
            fetchWebFeed = {
                listOf(
                    RecommendationCandidate(
                        bvid = "BV1WEB_LIKED_CREATOR",
                        title = "【白银之城】同人手书作品",
                        creatorName = "喜欢UP",
                        creatorId = 6001L,
                        durationSeconds = 135L,
                        publishedAtEpochSeconds = baseTime - 40_000L,
                        stat = VideoStat(view = 120_000L, like = 10_000L, danmaku = 600L),
                        hasLikeStat = true,
                    ),
                    RecommendationCandidate(
                        bvid = "BV1WEB_DISLIKED_CREATOR",
                        title = "【异环】同人手书作品",
                        creatorName = "减少UP",
                        creatorId = 6002L,
                        durationSeconds = 135L,
                        publishedAtEpochSeconds = baseTime - 40_000L,
                        stat = VideoStat(view = 120_000L, like = 10_000L, danmaku = 600L),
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
            fetchRelated = { seed ->
                relatedQueried += seed
                listOf(
                    RecommendationCandidate(
                        bvid = "BV1REL_FROM_LIKE",
                        title = "鸣潮 竖屏丝滑转场卡点",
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
                val fb = seen.localFeedbackProfile()
                DiscoverRepository.DiscoveryContext(
                    creatorAffinities = buildMap {
                        fb.likedCreatorWeights.forEach { (mid, _) -> put(mid, 0.9f) }
                        fb.dislikedCreatorWeights.forEach { (mid, _) -> put(mid, -0.9f) }
                    },
                    topicScores = buildMap {
                        fb.likedTopicWeights.forEach { (t, _) -> put(t, 0.8f) }
                        fb.dislikedTopicWeights.forEach { (t, _) -> put(t, -0.8f) }
                    },
                    relatedSeedBvids = fb.likedSeeds,
                )
            },
            seenStore = seen,
            initialUseAppPush = true,
            nowSeconds = { baseTime },
            enableBackgroundPrefetch = false,
        )

        repo.setLocalFeedback("BV1SEED_LIKED", "【白银之城】精选短片", creatorId = 6001L, feedback = LocalDiscoverFeedback.LIKE)
        repo.setLocalFeedback("BV1SEED_DISLIKED", "【异环】不喜欢的视频", creatorId = 6002L, feedback = LocalDiscoverFeedback.DISLIKE)
        repo.blockCreator(9999L, "屏蔽UP")

        assertEquals(LocalDiscoverFeedback.LIKE, repo.localFeedbackOf("BV1SEED_LIKED"))
        assertEquals(LocalDiscoverFeedback.DISLIKE, repo.localFeedbackOf("BV1SEED_DISLIKED"))

        val batch = repo.refresh(force = true)
        val ids = batch.items.map { it.candidate.bvid }
        assertTrue("Local like should drive related seed recall", "BV1SEED_LIKED" in relatedQueried)
        assertTrue("BV1REL_FROM_LIKE" in ids)
        assertFalse("Blocked creator must be dropped", "BV1BLOCK_UP_1" in ids)

        val likedScore = batch.items.first { it.candidate.bvid == "BV1WEB_LIKED_CREATOR" }.score
        val dislikedScore = batch.items.first { it.candidate.bvid == "BV1WEB_DISLIKED_CREATOR" }.score
        assertTrue("Locally liked creator/topic ($likedScore) should outscore disliked ($dislikedScore)", likedScore > dislikedScore + 15f)
    }

    @Test
    fun `concurrent default mode refreshes share one in-flight web feed request`() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val webCalls = AtomicInteger(0)
        val repo = DiscoverRepository(
            fetchCreator = { _, _, _ -> emptyList() },
            fetchSearch = { _, _, _, _, _ -> emptyList() },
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
            fetchCreator = { _, _, _ -> emptyList() },
            fetchSearch = { _, _, _, _, _ -> emptyList() },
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
                fetchCreator = { _, _, _ -> emptyList() },
                fetchSearch = { _, _, _, _, _ -> emptyList() },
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
            fetchCreator = { _, _, _ -> emptyList() },
            fetchSearch = { _, _, _, _, _ -> emptyList() },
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
}
