package com.smdaf.app.data.recommend

import com.smdaf.app.data.bilibili.LoginRequiredException
import com.smdaf.app.data.bilibili.WebRecommendPage
import com.smdaf.app.domain.DiscoverDropReason
import com.smdaf.app.domain.DiscoverFeedMode
import com.smdaf.app.domain.LocalDiscoverFeedback
import com.smdaf.app.domain.RecallSource
import com.smdaf.app.domain.RecommendationCandidate
import com.smdaf.app.domain.UserPreferenceConfig
import com.smdaf.app.domain.VideoStat
import com.smdaf.app.domain.VideoTag
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

class DiscoverRepositoryTest {
    private val now = 1_800_000_000L

    private class FakeSeenTracker : DiscoverSeenTracker {
        private val entries = linkedMapOf<String, Long>()
        private val feedback = linkedMapOf<String, Pair<DiscoverExposureRecord, LocalDiscoverFeedback>>()
        private val blocked = hashSetOf<Long>()
        override suspend fun recentEntries(nowSeconds: Long, ttlSeconds: Long) = pruneSeenEntries(entries, nowSeconds, ttlSeconds)
        override suspend fun record(bvids: List<String>, nowSeconds: Long) { bvids.forEach { entries[it] = nowSeconds } }
        override suspend fun recordExposures(records: List<DiscoverExposureRecord>, nowSeconds: Long) { records.forEach { entries[it.bvid] = nowSeconds } }
        override suspend fun notInterestedBvids() = feedback.filterValues { it.second == LocalDiscoverFeedback.DISLIKE }.keys.toSet()
        override suspend fun blockedCreatorIds() = blocked.toSet()
        override suspend fun feedbackStateOf(bvid: String) = feedback[bvid]?.second ?: LocalDiscoverFeedback.NONE
        override suspend fun setFeedback(record: DiscoverExposureRecord, feedback: LocalDiscoverFeedback, nowSeconds: Long) {
            entries[record.bvid] = nowSeconds
            if (feedback == LocalDiscoverFeedback.NONE) this.feedback.remove(record.bvid) else this.feedback[record.bvid] = record to feedback
        }
        override suspend fun localFeedbackProfile() = LocalFeedbackProfile(
            likedSeeds = feedback.values.filter { it.second == LocalDiscoverFeedback.LIKE }.map { it.first.bvid to it.first.topicId },
            dislikedBvids = notInterestedBvids(),
        )
        override suspend fun blockCreator(creatorId: Long, creatorName: String, nowSeconds: Long) { blocked += creatorId }
        override suspend fun clear() { entries.clear(); feedback.clear(); blocked.clear() }
    }

    private fun video(
        bvid: String,
        title: String,
        mid: Long = 10L,
        tags: List<String> = emptyList(),
        isVertical: Boolean = false,
        source: RecallSource = RecallSource.TAG_SEARCH,
    ) = RecommendationCandidate(
        bvid = bvid, title = title, creatorName = "UP$mid", creatorId = mid,
        durationSeconds = if (isVertical) 45L else 300L, publishedAtEpochSeconds = now - 86_400L,
        stat = VideoStat(view = 60_000L, like = 4_000L, coin = 800L, favorite = 1_500L, danmaku = 300L),
        tags = tags, recallSource = source, isVertical = isVertical, hasLikeStat = true, hasSaveStat = true,
    )

    @Test
    fun `web mode requires login when logged out and streams logged-in web feed with showlist when logged in`() = runBlocking {
        var loggedIn = false
        val searchCalls = AtomicInteger(0)
        val seenShowlists = mutableListOf<List<String>>()
        val repo = DiscoverRepository(
            fetchSearch = { _, _, _, _, _ -> searchCalls.incrementAndGet(); emptyList() },
            contextLoader = { DiscoverRepository.DiscoveryContext() },
            seenStore = FakeSeenTracker(),
            modeProvider = { DiscoverFeedMode.BILIBILI_WEB },
            hasWebLogin = { loggedIn },
            fetchWebRecommend = { idx, _, _, _, _, _, _, lastShowlist ->
                seenShowlists += lastShowlist
                WebRecommendPage(
                    items = listOf(video("BV1WEB${idx}A", "网页推荐$idx", mid = idx.toLong(), source = RecallSource.WEB_FEED)),
                    showlistTokens = listOf("av_${idx}01"),
                )
            },
            nowSeconds = { now },
        )

        val guestBatch = repo.refresh(force = true)
        assertTrue(guestBatch.requiresLogin)
        assertTrue(guestBatch.items.isEmpty())
        assertEquals(0, searchCalls.get())

        loggedIn = true
        val first = repo.refresh(force = true)
        assertFalse(first.requiresLogin)
        assertEquals(listOf("BV1WEB1A"), first.items.map { it.candidate.bvid })
        assertEquals(emptyList<String>(), seenShowlists.last())

        val second = repo.loadMore()
        assertEquals(listOf("BV1WEB2A"), second.items.map { it.candidate.bvid })
        assertEquals(listOf("av_101"), seenShowlists.last())
        assertEquals(0, searchCalls.get())
    }

    @Test
    fun `local mode uses wide search tag diffusion and multi-seed vertical related without calling web rcmd and filters off-profile noise`() = runBlocking {
        val webCalls = AtomicInteger(0)
        val tagTopCalls = AtomicInteger(0)
        val relatedSeeds = CopyOnWriteArrayList<String>()
        val searchPageSizes = CopyOnWriteArrayList<Int>()

        val ctx = DiscoverRepository.DiscoveryContext(
            config = UserPreferenceConfig(selectedPresets = listOf("tech"), excludedKeywords = listOf("抽奖")),
            relatedSeedBvids = listOf("BV1SEED_H1"),
            verticalSeedBvids = listOf("BV1SEED_V1" to 501L, "BV1SEED_V2" to 502L),
            positiveVideos = mapOf("BV1SEED_H1" to 3f, "BV1SEED_V1" to 2f),
            positiveSamples = listOf(
                DiscoverRepository.BehaviorSample("BV1SEED_H1", 100L, "Rust 编译器架构与内存模型", listOf("Rust", "编程", "科技"), "科技", false, 600L, 3f),
                DiscoverRepository.BehaviorSample("BV1SEED_V1", 501L, "芯片微距工艺竖屏展示", listOf("芯片", "科技"), "科技", true, 40L, 2f),
            ),
            observedMeta = listOf(
                CachedVideoMetadata("BV1SEED_H1", 100L, "技术UP", "Rust 编译器架构", "科技", listOf("Rust", "编程", "科技"), mapOf("Rust" to 2608443L), false, 600L, now),
            ),
        )

        val repo = DiscoverRepository(
            fetchSearch = { _, _, _, _, ps ->
                searchPageSizes += ps
                listOf(
                    video("BV1S_GOOD", "Rust 异步编程与系统性能调优", mid = 201L, tags = listOf("Rust", "编程")),
                    video("BV1S_OFF", "麻辣火锅底料家庭炒制教程", mid = 202L, tags = listOf("美食", "火锅")),
                    video("BV1S_EXCL", "Rust 课程转发抽奖送礼", mid = 203L, tags = listOf("Rust")),
                )
            },
            contextLoader = { ctx },
            seenStore = FakeSeenTracker(),
            modeProvider = { DiscoverFeedMode.LOCAL_ENGINE },
            fetchWebRecommend = { _, _, _, _, _, _, _, _ -> webCalls.incrementAndGet(); WebRecommendPage(emptyList()) },
            fetchTagTop = { _, tagName, _, _ ->
                tagTopCalls.incrementAndGet()
                listOf(
                    video("BV1T_V1", "Rust 内存布局可视化竖屏讲解", mid = 301L, tags = listOf(tagName, "编程"), isVertical = true, source = RecallSource.TAG_DIFFUSION),
                    video("BV1T_H1", "Rust 宏系统进阶实践", mid = 302L, tags = listOf(tagName, "编程"), source = RecallSource.TAG_DIFFUSION),
                )
            },
            fetchTagLatest = { _, tagName, _, _ ->
                listOf(video("BV1T_NEW", "Rust 新版本特性速览", mid = 303L, tags = listOf(tagName, "科技"), source = RecallSource.TAG_DIFFUSION))
            },
            fetchRelated = { seed ->
                relatedSeeds += seed
                when (seed) {
                    "BV1SEED_V1" -> listOf(video("BV1RV1", "光刻机芯片结构竖屏科普", mid = 401L, tags = listOf("芯片", "科技"), isVertical = true, source = RecallSource.RELATED))
                    "BV1SEED_V2" -> listOf(video("BV1RV2", "开源硬件PCB焊接竖屏延时", mid = 402L, tags = listOf("硬件", "科技"), isVertical = true, source = RecallSource.RELATED))
                    else -> listOf(video("BV1RH1", "LLVM 与 Rust 后端优化", mid = 403L, tags = listOf("Rust", "编译器"), source = RecallSource.RELATED))
                }
            },
            resolveTagInfo = { VideoTag(id = 2608443L, name = it) to 50_000L },
            fetchSuggestTerms = { listOf("Rust教程", "Rust项目") },
            nowSeconds = { now },
        )

        val batch = repo.refresh(force = true)
        val ids = batch.items.map { it.candidate.bvid }

        assertEquals("Local mode must never call Bilibili web rcmd", 0, webCalls.get())
        assertTrue("Wide search should request page_size=42", searchPageSizes.any { it == 42 })
        assertTrue("Tag diffusion should be invoked", tagTopCalls.get() > 0)
        assertTrue("Both vertical seeds should participate in related diffusion", "BV1SEED_V1" in relatedSeeds && "BV1SEED_V2" in relatedSeeds)
        assertTrue("BV1S_GOOD" in ids && "BV1RH1" in ids)
        assertFalse("Excluded keyword must be dropped", "BV1S_EXCL" in ids)
        assertTrue((batch.dropCounts[DiscoverDropReason.EXCLUDED_KEYWORD] ?: 0) >= 1)
        assertFalse("Clearly off-profile cooking video must not leak into tech feed", "BV1S_OFF" in ids)

        // Online learning & dislike eviction work cleanly
        repo.observeWatchProgress("BV1S_GOOD", 201L, "Rust 异步编程", 280_000L, 300_000L, completed = true)
        assertTrue(repo.neuralRanker.observationCount >= 1L)
        repo.setLocalFeedback("BV1S_GOOD", "Rust 异步编程", 201L, feedback = LocalDiscoverFeedback.DISLIKE)
        assertEquals(LocalDiscoverFeedback.DISLIKE, repo.localFeedbackOf("BV1S_GOOD"))
    }

    @Test
    fun `expired web session maps LoginRequiredException to requiresLogin and force refresh bypasses context cache`() = runBlocking {
        val repoWeb = DiscoverRepository(
            fetchSearch = { _, _, _, _, _ -> emptyList() },
            contextLoader = { DiscoverRepository.DiscoveryContext() },
            seenStore = FakeSeenTracker(),
            modeProvider = { DiscoverFeedMode.BILIBILI_WEB },
            hasWebLogin = { true },
            fetchWebRecommend = { _, _, _, _, _, _, _, _ -> throw LoginRequiredException("登录失效") },
            nowSeconds = { now },
        )
        val expired = repoWeb.refresh(force = true)
        assertTrue(expired.requiresLogin && expired.items.isEmpty())

        var excluded = emptyList<String>()
        val repoLocal = DiscoverRepository(
            fetchSearch = { _, _, _, _, _ -> listOf(video("BV1C1", "科技评测视频", mid = 10L, tags = listOf("科技"))) },
            contextLoader = { DiscoverRepository.DiscoveryContext(config = UserPreferenceConfig(selectedPresets = listOf("tech"), excludedKeywords = excluded)) },
            seenStore = FakeSeenTracker(),
            contextCacheTtlSeconds = 60L,
            nowSeconds = { now },
        )
        assertEquals(listOf("BV1C1"), repoLocal.refresh(force = true).items.map { it.candidate.bvid })
        excluded = listOf("评测")
        assertTrue(repoLocal.refresh(force = true).items.isEmpty())
    }
}
