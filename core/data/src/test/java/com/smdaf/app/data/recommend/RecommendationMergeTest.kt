package com.smdaf.app.data.recommend

import com.smdaf.app.data.author.AuthorRepository
import com.smdaf.app.data.bilibili.BilibiliApi
import com.smdaf.app.data.feed.FollowingRepository
import com.smdaf.app.data.library.LibraryStore
import com.smdaf.app.data.local.FavoriteCategoryEntity
import com.smdaf.app.data.local.LibraryLocalDataSource
import com.smdaf.app.data.local.LibraryVideoEntity
import com.smdaf.app.data.local.SearchHistoryEntity
import com.smdaf.app.domain.RecommendationBatch
import com.smdaf.app.domain.RecommendationBucket
import com.smdaf.app.domain.RecommendationCandidate
import com.smdaf.app.domain.RecommendedVideo
import com.smdaf.app.domain.UserInterestProfile
import com.smdaf.app.domain.UserPreferenceConfig
import com.smdaf.app.domain.VideoDetail
import com.smdaf.app.domain.VideoStat
import com.smdaf.app.domain.VideoTag
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class RecommendationMergeTest {
    @Test
    fun `merging preliminary and enriched batches preserves already-shown prefix without flashing`() {
        val preliminary = RecommendationBatch(
            seedBvid = "BV1SEED",
            items = listOf(rec("BV1A"), rec("BV1B")),
        )
        val enriched = RecommendationBatch(
            seedBvid = "BV1SEED",
            items = listOf(rec("BV1X"), rec("BV1B"), rec("BV1Y"), rec("BV1A")),
        )

        val merged = mergePreliminaryRecommendationBatch(
            preliminary = preliminary,
            enriched = enriched,
            limit = 4,
        )

        assertEquals(
            listOf("BV1A", "BV1B", "BV1X", "BV1Y"),
            merged.items.map { it.candidate.bvid },
        )
    }

    @Test
    fun `recommendation engine removes hardcoded official and stopword bias and honors blocked disliked and excluded`() {
        // No hardcoded miHoYo / 米哈游 official marker
        val fanChannel = RecommendationCandidate(
            bvid = "BV1FAN",
            title = "玩家同人二创",
            creatorName = "miHoYo爱好者小站",
            creatorId = 10L,
            durationSeconds = 300L,
        )
        val trueOfficial = RecommendationCandidate(
            bvid = "BV1OFF",
            title = "项目发布宣传片",
            creatorName = "某开源基金会官方",
            creatorId = 11L,
            durationSeconds = 300L,
        )
        assertFalse(RecommendationEngine.isOfficialCandidate(fanChannel, emptyList()))
        assertTrue(RecommendationEngine.isOfficialCandidate(trueOfficial, emptyList()))

        // Dynamic IDF ordering replaces hardcoded GENERIC_TAGS stopword list
        val dynamicTags = RecommendationEngine.extractDistinctiveTags(
            tags = listOf("日常", "量子光学", "Vlog"),
            creatorName = "物理UP",
            limit = 2,
            idfLookup = { tag ->
                when (tag) {
                    "量子光学" -> 2.8f
                    "vlog" -> 1.6f
                    else -> 0.2f
                }
            },
        )
        assertEquals(listOf("量子光学", "Vlog"), dynamicTags)

        // Blocked creators, disliked bvids, and excluded keywords are filtered out
        val candidates = listOf(
            RecommendationCandidate("BV1GOOD", title = "光学干涉实验解析", creatorName = "正常UP", creatorId = 100L, durationSeconds = 300L, stat = VideoStat(50_000, 5_000, 1_500, 2_500)),
            RecommendationCandidate("BV1BLOCKED", title = "被屏蔽作者的视频", creatorName = "黑名单UP", creatorId = 200L, durationSeconds = 300L, stat = VideoStat(50_000, 5_000, 1_500, 2_500)),
            RecommendationCandidate("BV1DISLIKED", title = "已标记不喜欢的视频", creatorName = "普通UP", creatorId = 300L, durationSeconds = 300L, stat = VideoStat(50_000, 5_000, 1_500, 2_500)),
            RecommendationCandidate("BV1EXCL", title = "光学带货广告合集", creatorName = "广告UP", creatorId = 400L, durationSeconds = 300L, stat = VideoStat(50_000, 5_000, 1_500, 2_500)),
        )
        val batch = RecommendationEngine.rankAndDiversify(
            seedBvid = "BV1SEED",
            seedTitle = "光学基础",
            seedDurationSeconds = 300L,
            seedTags = listOf("光学"),
            candidates = candidates,
            profile = UserInterestProfile(),
            config = UserPreferenceConfig(excludedKeywords = listOf("带货广告")),
            limit = 8,
            blockedCreatorIds = setOf(200L),
            dislikedBvids = setOf("BV1DISLIKED"),
        )
        assertEquals(listOf("BV1GOOD"), batch.items.map { it.candidate.bvid })
    }

    @Test
    fun `recommendation repository reuses detail tags records metadata and enforces seenStore blocks`() = runBlocking {
        val tagApiCalls = AtomicInteger(0)
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val url = chain.request().url.toString()
                val body = when {
                    "x/web-interface/view/detail/tag" in url || "x/tag/archive/tags" in url -> {
                        tagApiCalls.incrementAndGet()
                        """{"code":0,"data":[]}"""
                    }
                    "x/web-interface/view/detail" in url -> {
                        """{"code":0,"data":{"View":{"bvid":"BV1SEED1","aid":1,"cid":2,"title":"量子计算专题","tname":"科技","pubdate":1700000000,"duration":360,"pic":"","owner":{"mid":10,"name":"作者","face":""},"stat":{"view":10000,"like":500,"coin":200,"favorite":300}},"Tags":[{"tag_id":9001,"tag_name":"量子计算"},{"tag_id":9002,"tag_name":"物理"}],"Related":[{"bvid":"BV1REL_OK","aid":2,"title":"超导量子比特解析","pic":"","duration":320,"pubdate":1700000100,"tname":"科技","owner":{"mid":20,"name":"量子UP","face":""},"stat":{"view":40000,"like":3000,"coin":1000,"favorite":2000}},{"bvid":"BV1REL_BLOCKED","aid":3,"title":"屏蔽UP量子视频","pic":"","duration":320,"pubdate":1700000100,"tname":"科技","owner":{"mid":999,"name":"屏蔽UP","face":""},"stat":{"view":40000,"like":3000,"coin":1000,"favorite":2000}},{"bvid":"BV1REL_DISLIKED","aid":4,"title":"不喜欢量子视频","pic":"","duration":320,"pubdate":1700000100,"tname":"科技","owner":{"mid":21,"name":"普通UP","face":""},"stat":{"view":40000,"like":3000,"coin":1000,"favorite":2000}}]}}"""
                    }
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

        val recordedDetails = mutableListOf<String>()
        val recordedCandidates = mutableListOf<String>()
        val fakeMetadata = object : VideoMetadataTracker {
            override suspend fun recordDetail(detail: VideoDetail, nowSec: Long) { recordedDetails += detail.bvid }
            override suspend fun recordCandidates(candidates: List<RecommendationCandidate>, nowSec: Long) {
                recordedCandidates += candidates.map { it.bvid }
            }
            override suspend fun getByBvids(bvids: List<String>) = emptyMap<String, CachedVideoMetadata>()
            override suspend fun recent(limit: Int) = emptyList<CachedVideoMetadata>()
            override suspend fun recentVertical(limit: Int) = emptyList<CachedVideoMetadata>()
            override suspend fun lookupTagIds(tagNames: List<String>) = emptyMap<String, Long>()
            override suspend fun saveTagIds(entries: List<Pair<VideoTag, Long>>, nowSec: Long) = Unit
        }
        val blocked = mutableSetOf(999L)
        val disliked = mutableSetOf("BV1REL_DISLIKED")
        val fakeSeen = object : DiscoverSeenTracker {
            override suspend fun recentEntries(nowSeconds: Long, ttlSeconds: Long) = emptyMap<String, Long>()
            override suspend fun record(bvids: List<String>, nowSeconds: Long) = Unit
            override suspend fun clear() = Unit
            override suspend fun notInterestedBvids() = disliked.toSet()
            override suspend fun blockedCreatorIds() = blocked.toSet()
        }
        val emptyLibrarySource = object : LibraryLocalDataSource {
            private val emptyVideos = MutableStateFlow<List<LibraryVideoEntity>>(emptyList())
            private val emptyStrings = MutableStateFlow<List<String>>(emptyList())
            private val falseFlow = MutableStateFlow(false)
            private val nullStringFlow = MutableStateFlow<String?>(null)
            override fun observeVideos(listType: String): Flow<List<LibraryVideoEntity>> = emptyVideos
            override fun observeIsVideoInList(listType: String, bvid: String): Flow<Boolean> = falseFlow
            override fun observeVideoCategory(listType: String, bvid: String): Flow<String?> = nullStringFlow
            override fun observeCategories(): Flow<List<String>> = emptyStrings
            override fun observeSearchHistory(): Flow<List<String>> = emptyStrings
            override suspend fun upsertVideo(entity: LibraryVideoEntity, maxCount: Int?) = Unit
            override suspend fun deleteVideo(listType: String, bvid: String) = Unit
            override suspend fun clearVideoList(listType: String) = Unit
            override suspend fun saveFavorite(entity: LibraryVideoEntity, normalizedCategory: String, maxCategoryCount: Int, categoryCreatedAtMs: Long) = Unit
            override suspend fun assignFavoriteCategory(bvid: String, normalizedCategory: String, maxCategoryCount: Int, categoryCreatedAtMs: Long) = Unit
            override suspend fun ensureCategory(name: String, maxCategoryCount: Int, createdAtMs: Long) = Unit
            override suspend fun deleteCategory(name: String) = Unit
            override suspend fun upsertSearch(entity: SearchHistoryEntity, maxCount: Int) = Unit
            override suspend fun deleteSearch(query: String) = Unit
            override suspend fun clearSearchHistory() = Unit
            override suspend fun importLegacyData(videos: List<LibraryVideoEntity>, categories: List<FavoriteCategoryEntity>, searches: List<SearchHistoryEntity>, historyMaxCount: Int, likedMaxCount: Int?, searchMaxCount: Int) = Unit
        }

        val api = BilibiliApi(client, Json { ignoreUnknownKeys = true })
        val repo = RecommendationRepository(
            api = api,
            library = LibraryStore(emptyLibrarySource),
            following = FollowingRepository(api),
            authors = AuthorRepository(api),
            loadConfig = { UserPreferenceConfig() },
            seenStore = fakeSeen,
            metadataStore = fakeMetadata,
        )

        val batch = repo.recommendForVideo("BV1SEED1")

        assertEquals("Should reuse detail.tagNames without calling extra videoTags API", 0, tagApiCalls.get())
        assertTrue("BV1SEED1" in recordedDetails)
        assertTrue("BV1REL_OK" in recordedCandidates)
        assertEquals(listOf("BV1REL_OK"), batch.items.map { it.candidate.bvid })

        blocked += 20L
        assertTrue("屏蔽后重开视频仍推荐该 UP", repo.recommendForVideo("BV1SEED1").items.isEmpty())
        blocked -= 20L
        disliked += "BV1REL_OK"
        assertTrue("重开视频仍推荐已标记不感兴趣的稿件", repo.recommendForVideo("BV1SEED1").items.isEmpty())
    }

    private fun rec(bvid: String) = RecommendedVideo(
        candidate = RecommendationCandidate(
            bvid = bvid,
            title = "视频 $bvid",
            creatorName = "UP",
            creatorId = 1L,
        ),
        totalScore = 80f,
        qualityScore = 80f,
        affinityScore = 80f,
        badges = emptyList(),
        bucket = RecommendationBucket.DISCOVERY,
    )
}
