package com.smdaf.app.feature.library

import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.preferencesOf
import com.smdaf.app.data.author.AuthorRepository
import com.smdaf.app.data.bilibili.BilibiliApi
import com.smdaf.app.data.bilibili.NavData
import com.smdaf.app.data.feed.FollowingRepository
import com.smdaf.app.data.library.LibraryListOps
import com.smdaf.app.data.library.LibraryStore
import com.smdaf.app.data.local.FavoriteCategoryEntity
import com.smdaf.app.data.local.LegacyLibraryMigrator
import com.smdaf.app.data.local.LegacyLibrarySource
import com.smdaf.app.data.local.LibraryListType
import com.smdaf.app.data.local.LibraryLocalDataSource
import com.smdaf.app.data.local.LibraryVideoEntity
import com.smdaf.app.data.local.SearchHistoryEntity
import com.smdaf.app.data.recommend.RecommendationRepository
import com.smdaf.app.domain.FollowedCreator
import com.smdaf.app.domain.FollowingsPage
import com.smdaf.app.domain.LibraryVideo
import com.smdaf.app.domain.UserPreferenceConfig
import com.smdaf.app.testing.MainDispatcherRule
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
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
import org.junit.Rule
import org.junit.Test

/** 片库模块归口测试：历史/点赞/收藏分类操作及 LibraryViewModel 状态流。 */
@OptIn(ExperimentalCoroutinesApi::class)
class LibraryModuleTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `upsertVideo deduplicates moves item to front and caps max size`() {
        val initial = listOf(
            video("BV1", 100L),
            video("BV2", 200L),
            video("BV3", 300L),
        )
        val updated = LibraryListOps.upsertVideo(initial, video("BV2", 999L), maxSize = 3)
        assertEquals(listOf("BV2", "BV1", "BV3"), updated.map { it.bvid })
        assertEquals(999L, updated.first().viewedAtEpochMillis)

        val capped = LibraryListOps.upsertVideo(updated, video("BV4", 1000L), maxSize = 3)
        assertEquals(listOf("BV4", "BV2", "BV1"), capped.map { it.bvid })
    }

    @Test
    fun `removeVideo drops matching bvid only`() {
        val initial = listOf(video("BV1", 1L), video("BV2", 2L))
        val updated = LibraryListOps.removeVideo(initial, "BV1")
        assertEquals(listOf("BV2"), updated.map { it.bvid })
    }

    @Test
    fun `category helpers create remove and clear video category safely`() {
        val cats = LibraryListOps.upsertCategory(listOf("教程"), "  音乐  ")
        assertEquals(listOf("教程", "音乐"), cats)
        assertEquals(listOf("教程", "音乐"), LibraryListOps.upsertCategory(cats, "音乐"))

        val videos = listOf(
            video("BV1", 1L, "教程"),
            video("BV2", 2L, "音乐"),
        )
        val reassigned = LibraryListOps.assignVideoCategory(videos, "BV1", "音乐")
        assertEquals(listOf("音乐", "音乐"), reassigned.map { it.category })

        val cleared = LibraryListOps.clearCategoryFromVideos(reassigned, "音乐")
        assertEquals(listOf("", ""), cleared.map { it.category })
        assertEquals(listOf("教程"), LibraryListOps.removeCategoryFromList(cats, "音乐"))
    }

    @Test
    fun `upsertSearch trims blanks deduplicates to front and removes cleanly`() {
        val step1 = LibraryListOps.upsertSearch(listOf("Kotlin", "Android"), "   ")
        assertEquals(listOf("Kotlin", "Android"), step1)

        val step2 = LibraryListOps.upsertSearch(step1, "  Android  ", maxSize = 2)
        assertEquals(listOf("Android", "Kotlin"), step2)

        val step3 = LibraryListOps.upsertSearch(step2, "Compose", maxSize = 2)
        assertEquals(listOf("Compose", "Android"), step3)

        assertEquals(listOf("Compose"), LibraryListOps.removeSearch(step3, "Android"))
    }

    @Test
    fun `collects history favorites likes categories and loads followings subpage`() = runTest {
        val gateway = FakeLibraryGateway(
            initialHistory = listOf(sampleVideo("BV1"), sampleVideo("BV2")),
            initialFavorites = listOf(
                sampleVideo("BV3", category = "教程"),
                sampleVideo("BV4", category = ""),
            ),
            initialCategories = listOf("教程"),
            initialLiked = listOf(sampleVideo("BV5")),
        )
        val viewModel = LibraryViewModel(gateway)
        advanceUntilIdle()

        assertTrue(viewModel.state.value.loggedIn)
        assertEquals(999L, viewModel.state.value.currentUserMid)
        assertEquals(listOf("BV1", "BV2"), viewModel.state.value.history.map { it.bvid })
        assertEquals(listOf("BV3", "BV4"), viewModel.state.value.filteredFavorites.map { it.bvid })
        assertEquals(listOf("BV5"), viewModel.state.value.likedVideos.map { it.bvid })

        viewModel.selectCategory("教程")
        assertEquals(listOf("BV3"), viewModel.state.value.filteredFavorites.map { it.bvid })

        viewModel.createCategory("音乐")
        advanceUntilIdle()
        assertEquals("音乐", viewModel.state.value.selectedCategory)
        viewModel.assignFavoriteCategory("BV4", "音乐")
        advanceUntilIdle()
        assertEquals(listOf("BV4"), viewModel.state.value.filteredFavorites.map { it.bvid })

        viewModel.deleteCategory("音乐")
        advanceUntilIdle()
        assertNull(viewModel.state.value.selectedCategory)

        viewModel.openSubPage(LibrarySubPage.FOLLOWINGS)
        advanceUntilIdle()
        assertEquals(LibrarySubPage.FOLLOWINGS, viewModel.state.value.activeSubPage)
        assertEquals(listOf("关注作者1"), viewModel.state.value.filteredFollowings.map { it.name })

        viewModel.onFollowingsFilterChange("不存在")
        assertTrue(viewModel.state.value.filteredFollowings.isEmpty())
        viewModel.closeSubPage()
        assertNull(viewModel.state.value.activeSubPage)

        viewModel.removeLiked("BV5")
        viewModel.removeHistory("BV1")
        viewModel.clearFavorites()
        advanceUntilIdle()
        assertTrue(viewModel.state.value.likedVideos.isEmpty())
        assertEquals(listOf("BV2"), viewModel.state.value.history.map { it.bvid })
        assertTrue(viewModel.state.value.favorites.isEmpty())
    }

    @Test
    fun `room-backed LibraryStore keeps favorites unlimited while capping history and searches`() = runTest {
        var clock = 1_000L
        val local = FakeLibraryLocalDataSource()
        val store = LibraryStore(local = local, nowMs = { ++clock })

        repeat(150) { index ->
            store.setFavorite(video("BV_FAV_$index", viewedAt = 0L), enabled = true)
        }
        val favorites = store.favorites.first()
        assertEquals(150, favorites.size)
        assertEquals("BV_FAV_149", favorites.first().bvid)
        assertEquals("BV_FAV_0", favorites.last().bvid)

        repeat(LibraryStore.HISTORY_MAX_COUNT + 25) { index ->
            store.record(video("BV_HIS_$index", viewedAt = 0L))
        }
        val history = store.history.first()
        assertEquals(LibraryStore.HISTORY_MAX_COUNT, history.size)
        assertEquals("BV_HIS_${LibraryStore.HISTORY_MAX_COUNT + 24}", history.first().bvid)

        repeat(LibraryStore.MAX_SEARCH_COUNT + 5) { index ->
            store.recordSearch("查询 $index")
        }
        val searches = store.searchHistory.first()
        assertEquals(LibraryStore.MAX_SEARCH_COUNT, searches.size)
        assertEquals("查询 ${LibraryStore.MAX_SEARCH_COUNT + 4}", searches.first())
    }

    @Test
    fun `room-backed LibraryStore isolates flows across lists and preserves categories`() = runTest {
        var clock = 10_000L
        val local = FakeLibraryLocalDataSource()
        val store = LibraryStore(local = local, nowMs = { ++clock })

        val favEmissions = mutableListOf<List<LibraryVideo>>()
        val searchEmissions = mutableListOf<List<String>>()
        val favJob = launch(UnconfinedTestDispatcher(testScheduler)) {
            store.favorites.collect { favEmissions += it }
        }
        val searchJob = launch(UnconfinedTestDispatcher(testScheduler)) {
            store.searchHistory.collect { searchEmissions += it }
        }

        assertEquals(1, favEmissions.size)
        assertEquals(1, searchEmissions.size)

        store.record(video("BV_H1", viewedAt = 0L))
        store.setLiked(video("BV_L1", viewedAt = 0L), enabled = true)
        assertEquals(1, favEmissions.size)
        assertEquals(1, searchEmissions.size)

        store.setFavorite(video("BV_F1", viewedAt = 0L), enabled = true, category = "  教程  ")
        assertEquals(2, favEmissions.size)
        assertEquals(1, searchEmissions.size)
        assertEquals(listOf("教程"), store.favoriteCategories.first())
        assertEquals("教程", store.favoriteCategoryOf("BV_F1").first())
        assertTrue(store.isFavorite("BV_F1").first())

        // 再次收藏同一视频且未显式指定分类时，保留原分类
        store.setFavorite(video("BV_F1", viewedAt = 0L, category = ""), enabled = true)
        assertEquals("教程", store.favoriteCategoryOf("BV_F1").first())

        store.deleteCategory("教程")
        assertTrue(store.favoriteCategories.first().isEmpty())
        assertEquals("", store.favoriteCategoryOf("BV_F1").first())

        store.removeFavorite("BV_F1")
        assertFalse(store.isFavorite("BV_F1").first())
        assertNull(store.favoriteCategoryOf("BV_F1").first())
        assertTrue(store.isLiked("BV_L1").first())
        store.removeLiked("BV_L1")
        assertFalse(store.isLiked("BV_L1").first())

        favJob.cancel()
        searchJob.cancel()
    }

    @Test
    fun `legacy DataStore migration imports v2 and v1 data once and clears legacy source`() = runTest {
        val json = Json { ignoreUnknownKeys = true }
        val legacySource = FakeLegacyLibrarySource(
            preferencesOf(
                LegacyLibraryMigrator.HISTORY_V2 to json.encodeToString(
                    listOf(video("BV_H1", 200L), video("BV_H2", 100L)),
                ),
                LegacyLibraryMigrator.LEGACY_FAVORITES to setOf(
                    json.encodeToString(video("BV_F1", 300L, category = "精讲")),
                    "{corrupt-json",
                ),
                LegacyLibraryMigrator.LIKED_V1 to json.encodeToString(listOf(video("BV_L1", 400L))),
                LegacyLibraryMigrator.FAVORITE_CATEGORIES_V1 to json.encodeToString(listOf("精讲", "音乐")),
                LegacyLibraryMigrator.SEARCHES_V2 to json.encodeToString(listOf("Kotlin", "Room")),
            ),
        )
        val local = FakeLibraryLocalDataSource()
        val migrator = LegacyLibraryMigrator(source = legacySource, json = json, nowMs = { 5_000L })
        val store = LibraryStore(local = local, legacyMigrator = migrator, nowMs = { 6_000L })

        assertEquals(listOf("BV_H1", "BV_H2"), store.history.first().map { it.bvid })
        assertEquals(listOf("BV_F1"), store.favorites.first().map { it.bvid })
        assertEquals("精讲", store.favoriteCategoryOf("BV_F1").first())
        assertEquals(listOf("BV_L1"), store.likedVideos.first().map { it.bvid })
        assertEquals(listOf("精讲", "音乐"), store.favoriteCategories.first())
        assertEquals(listOf("Kotlin", "Room"), store.searchHistory.first())

        // 迁移仅执行一次并已清空旧存储
        store.record(video("BV_H3", 700L))
        assertEquals(1, legacySource.readCount)
        assertEquals(1, legacySource.clearCount)
    }

    @Test
    fun `legacy DataStore migration keeps legacy data intact when import fails and retries`() = runTest {
        val json = Json { ignoreUnknownKeys = true }
        val legacySource = FakeLegacyLibrarySource(
            preferencesOf(
                LegacyLibraryMigrator.FAVORITES_V2 to json.encodeToString(listOf(video("BV_RETRY", 500L))),
            ),
        )
        val local = FakeLibraryLocalDataSource(failNextImport = true)
        val migrator = LegacyLibraryMigrator(source = legacySource, json = json, nowMs = { 1_000L })
        val store = LibraryStore(local = local, legacyMigrator = migrator)

        assertTrue(store.favorites.first().isEmpty())
        assertEquals(0, legacySource.clearCount)

        // 第二次访问自动重试迁移并成功清空旧源
        assertEquals(listOf("BV_RETRY"), store.favorites.first().map { it.bvid })
        assertEquals(1, legacySource.clearCount)
    }

    @Test
    fun `AuthorRepository evicts LRU entries and expires entries after TTL`() = runTest {
        var now = 1_000L
        var profileCalls = 0
        var firstPageCalls = 0
        var collectionsCalls = 0
        var seriesVideosCalls = 0
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val url = chain.request().url.toString()
                val body = when {
                    "x/web-interface/nav" in url -> """
                        {"code":0,"data":{"isLogin":true,"uname":"u","mid":1,"face":"","wbi_img":{"img_url":"https://i0.hdslb.com/bfs/wbi/7cd084941338484aae1ad9425b84077c.png","sub_url":"https://i0.hdslb.com/bfs/wbi/4932caff0ff746eab6f01bf08b70ac45.png"}}}
                    """.trimIndent()
                    "x/space/wbi/acc/info" in url -> {
                        profileCalls += 1
                        val mid = chain.request().url.queryParameter("mid") ?: "1"
                        """{"code":0,"data":{"mid":$mid,"name":"UP$mid","face":"","sign":""}}"""
                    }
                    "x/relation/stat" in url -> """{"code":0,"data":{"follower":100,"following":1}}"""
                    "x/relation?" in url -> """{"code":0,"data":{"attribute":0}}"""
                    "x/space/wbi/arc/search" in url -> {
                        firstPageCalls += 1
                        val mid = chain.request().url.queryParameter("mid") ?: "1"
                        """{"code":0,"data":{"list":{"vlist":[{"bvid":"BV_$mid","title":"T$mid","author":"UP$mid","mid":$mid,"pic":"","length":"03:00","created":1700000000,"play":100}]},"page":{"pn":1,"ps":20,"count":1}}}"""
                    }
                    "seasons_series_list" in url -> {
                        collectionsCalls += 1
                        val mid = chain.request().url.queryParameter("mid") ?: "1"
                        """{"code":0,"data":{"items_lists":{"page":{"page_num":1,"page_size":20,"total":1},"seasons_list":[],"series_list":[{"meta":{"series_id":10,"mid":$mid,"name":"系列$mid","cover":"","total":1},"archives":[]}]}}}"""
                    }
                    "x/series/archives" in url -> {
                        seriesVideosCalls += 1
                        """{"code":0,"data":{"archives":[{"bvid":"BV_COL","title":"Col","pic":"","duration":180}]}}"""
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

        val api = BilibiliApi(client, Json { ignoreUnknownKeys = true }, nowMs = { now })
        val repo = AuthorRepository(
            api = api,
            nowMs = { now },
            profileCacheMaxEntries = 2,
            firstPageCacheMaxEntries = 2,
            collectionsCacheMaxEntries = 2,
            collectionVideosCacheMaxEntries = 2,
            cacheTtlMs = 5_000L,
        )

        repo.profile(1L)
        repo.profile(2L)
        repo.profile(1L) // 命中缓存并刷新 1L 热度
        assertEquals(2, profileCalls)

        repo.profile(3L) // 触发 LRU 淘汰 2L
        assertEquals(3, profileCalls)
        repo.profile(1L) // 1L 仍在缓存
        assertEquals(3, profileCalls)
        repo.profile(2L) // 2L 已被淘汰，重新请求
        assertEquals(4, profileCalls)

        // 其余 3 个缓存命中与 TTL 过期验证
        repo.videosPage(1L, page = 1)
        repo.videosPage(1L, page = 1)
        assertEquals(1, firstPageCalls)

        repo.collections(1L)
        repo.collections(1L)
        assertEquals(1, collectionsCalls)

        repo.collectionVideos(mid = 1L, collectionId = 10L, isSeries = true)
        repo.collectionVideos(mid = 1L, collectionId = 10L, isSeries = true)
        assertEquals(1, seriesVideosCalls)

        now += 6_000L // 超过 5s TTL
        repo.profile(1L) // 1L 资料已过期重新拉取并刷新缓存
        repo.videosPage(1L, page = 1) // 复用刚刷新的 1L 资料，但首屏缓存已过期重新拉取
        repo.collections(1L)
        repo.collectionVideos(mid = 1L, collectionId = 10L, isSeries = true)
        assertEquals(5, profileCalls)
        assertEquals(2, firstPageCalls)
        assertEquals(2, collectionsCalls)
        assertEquals(2, seriesVideosCalls)

        repo.clear()
        assertNull(repo.cachedFirstVideosPage(1L))
        assertTrue(repo.followStates.value.isEmpty())
    }

    @Test
    fun `RecommendationRepository evicts LRU entries expires after TTL and clears session`() = runTest {
        var now = 2_000L
        var relatedCalls = 0
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val url = chain.request().url.toString()
                val body = when {
                    "x/web-interface/view" in url -> {
                        val bvid = chain.request().url.queryParameter("bvid") ?: "BV1"
                        """{"code":0,"data":{"bvid":"$bvid","aid":1,"cid":2,"title":"视频 $bvid","tname":"科技","pubdate":1700000000,"duration":300,"pic":"","owner":{"mid":10,"name":"作者","face":""},"stat":{"view":10000,"like":500,"coin":200,"favorite":300}}}"""
                    }
                    "x/web-interface/archive/related" in url -> {
                        relatedCalls += 1
                        val bvid = chain.request().url.queryParameter("bvid") ?: "BV1"
                        """{"code":0,"data":[{"bvid":"${bvid}_R1","aid":2,"title":"关联内容解析","pic":"","duration":240,"pubdate":1700000100,"tname":"科技","owner":{"mid":20,"name":"关联UP","face":""},"stat":{"view":20000,"like":1000,"coin":400,"favorite":600}}]}"""
                    }
                    "x/tag/archive/tags" in url -> """{"code":0,"data":[]}"""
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

        val api = BilibiliApi(client, Json { ignoreUnknownKeys = true }, nowMs = { now })
        val repo = RecommendationRepository(
            api = api,
            library = LibraryStore(FakeLibraryLocalDataSource()),
            following = FollowingRepository(api),
            authors = AuthorRepository(api, nowMs = { now }),
            loadConfig = { UserPreferenceConfig() },
            nowMs = { now },
            cacheMaxEntries = 2,
            cacheTtlMs = 5_000L,
        )

        val first = repo.recommendForVideo("BV_A")
        assertTrue(first.items.isNotEmpty())
        assertEquals(1, relatedCalls)

        // 命中缓存，不重复请求
        repo.recommendForVideo("BV_A")
        assertEquals(1, relatedCalls)

        // 写入 BV_B 与 BV_C 触发容量 2 的 LRU 淘汰（BV_A 被逐出）
        repo.recommendForVideo("BV_B")
        repo.recommendForVideo("BV_C")
        assertEquals(3, relatedCalls)
        repo.recommendForVideo("BV_B")
        assertEquals(3, relatedCalls)
        repo.recommendForVideo("BV_A")
        assertEquals(4, relatedCalls)

        // 超过 TTL 后失效重建
        now += 6_000L
        repo.recommendForVideo("BV_A")
        assertEquals(5, relatedCalls)

        // clearSession 立即清空缓存
        repo.clearSession()
        repo.recommendForVideo("BV_A")
        assertEquals(6, relatedCalls)
    }

    private class FakeLegacyLibrarySource(
        initial: Preferences,
    ) : LegacyLibrarySource {
        private var current: Preferences = initial
        var readCount: Int = 0
            private set
        var clearCount: Int = 0
            private set

        override suspend fun read(): Preferences {
            readCount += 1
            return current
        }

        override suspend fun clear() {
            clearCount += 1
            current = emptyPreferences()
        }
    }

    private class FakeLibraryLocalDataSource(
        private var failNextImport: Boolean = false,
    ) : LibraryLocalDataSource {
        private var seq = 0L
        private val historyFlow = MutableStateFlow<List<Row<LibraryVideoEntity>>>(emptyList())
        private val favoritesFlow = MutableStateFlow<List<Row<LibraryVideoEntity>>>(emptyList())
        private val likedFlow = MutableStateFlow<List<Row<LibraryVideoEntity>>>(emptyList())
        private val categoriesFlow = MutableStateFlow<List<Row<FavoriteCategoryEntity>>>(emptyList())
        private val searchesFlow = MutableStateFlow<List<Row<SearchHistoryEntity>>>(emptyList())

        private data class Row<T>(val value: T, val rowId: Long)

        private fun flowFor(listType: String): MutableStateFlow<List<Row<LibraryVideoEntity>>> = when (listType) {
            LibraryListType.HISTORY -> historyFlow
            LibraryListType.FAVORITE -> favoritesFlow
            LibraryListType.LIKED -> likedFlow
            else -> error("Unknown listType: $listType")
        }

        private fun sortVideos(rows: List<Row<LibraryVideoEntity>>): List<Row<LibraryVideoEntity>> =
            rows.sortedWith(
                compareByDescending<Row<LibraryVideoEntity>> { it.value.viewedAtEpochMillis }
                    .thenByDescending { it.rowId },
            )

        override fun observeVideos(listType: String): Flow<List<LibraryVideoEntity>> =
            flowFor(listType).map { rows -> rows.map { it.value } }

        override fun observeIsVideoInList(listType: String, bvid: String): Flow<Boolean> =
            flowFor(listType).map { rows -> rows.any { it.value.bvid == bvid } }

        override fun observeVideoCategory(listType: String, bvid: String): Flow<String?> =
            flowFor(listType).map { rows -> rows.firstOrNull { it.value.bvid == bvid }?.value?.category }

        override fun observeCategories(): Flow<List<String>> =
            categoriesFlow.map { rows -> rows.map { it.value.name } }

        override fun observeSearchHistory(): Flow<List<String>> =
            searchesFlow.map { rows -> rows.map { it.value.query } }

        override suspend fun upsertVideo(entity: LibraryVideoEntity, maxCount: Int?) {
            val flow = flowFor(entity.listType)
            val updated = sortVideos(
                flow.value.filterNot { it.value.bvid == entity.bvid } + Row(entity, ++seq),
            )
            flow.value = if (maxCount != null && maxCount > 0) updated.take(maxCount) else updated
        }

        override suspend fun deleteVideo(listType: String, bvid: String) {
            val flow = flowFor(listType)
            flow.value = flow.value.filterNot { it.value.bvid == bvid }
        }

        override suspend fun clearVideoList(listType: String) {
            flowFor(listType).value = emptyList()
        }

        override suspend fun saveFavorite(
            entity: LibraryVideoEntity,
            normalizedCategory: String,
            maxCategoryCount: Int,
            categoryCreatedAtMs: Long,
        ) {
            val existingCategory = favoritesFlow.value
                .firstOrNull { it.value.bvid == entity.bvid }
                ?.value?.category.orEmpty()
            val targetCategory = normalizedCategory.ifBlank { existingCategory }
            upsertVideo(entity.copy(listType = LibraryListType.FAVORITE, category = targetCategory), maxCount = null)
            if (normalizedCategory.isNotBlank()) {
                ensureCategory(normalizedCategory, maxCategoryCount, categoryCreatedAtMs)
            }
        }

        override suspend fun assignFavoriteCategory(
            bvid: String,
            normalizedCategory: String,
            maxCategoryCount: Int,
            categoryCreatedAtMs: Long,
        ) {
            favoritesFlow.value = favoritesFlow.value.map { row ->
                if (row.value.bvid == bvid) row.copy(value = row.value.copy(category = normalizedCategory)) else row
            }
            if (normalizedCategory.isNotBlank()) {
                ensureCategory(normalizedCategory, maxCategoryCount, categoryCreatedAtMs)
            }
        }

        override suspend fun ensureCategory(name: String, maxCategoryCount: Int, createdAtMs: Long) {
            if (categoriesFlow.value.any { it.value.name == name }) return
            if (categoriesFlow.value.size >= maxCategoryCount) return
            categoriesFlow.value = (categoriesFlow.value + Row(FavoriteCategoryEntity(name, createdAtMs), ++seq))
                .sortedWith(
                    compareBy<Row<FavoriteCategoryEntity>> { it.value.createdAtEpochMillis }
                        .thenBy { it.rowId },
                )
        }

        override suspend fun deleteCategory(name: String) {
            categoriesFlow.value = categoriesFlow.value.filterNot { it.value.name == name }
            favoritesFlow.value = favoritesFlow.value.map { row ->
                if (row.value.category == name) row.copy(value = row.value.copy(category = "")) else row
            }
        }

        override suspend fun upsertSearch(entity: SearchHistoryEntity, maxCount: Int) {
            val updated = (searchesFlow.value.filterNot { it.value.query == entity.query } + Row(entity, ++seq))
                .sortedWith(
                    compareByDescending<Row<SearchHistoryEntity>> { it.value.searchedAtEpochMillis }
                        .thenByDescending { it.rowId },
                )
            searchesFlow.value = if (maxCount > 0) updated.take(maxCount) else updated
        }

        override suspend fun deleteSearch(query: String) {
            searchesFlow.value = searchesFlow.value.filterNot { it.value.query == query }
        }

        override suspend fun clearSearchHistory() {
            searchesFlow.value = emptyList()
        }

        override suspend fun importLegacyData(
            videos: List<LibraryVideoEntity>,
            categories: List<FavoriteCategoryEntity>,
            searches: List<SearchHistoryEntity>,
            historyMaxCount: Int,
            likedMaxCount: Int?,
            searchMaxCount: Int,
        ) {
            if (failNextImport) {
                failNextImport = false
                error("Simulated import failure")
            }
            videos.groupBy { it.listType }.forEach { (listType, incoming) ->
                val flow = flowFor(listType)
                val existingBvids = flow.value.mapTo(HashSet()) { it.value.bvid }
                val toAdd = incoming.filterNot { it.bvid in existingBvids }.map { Row(it, ++seq) }
                val merged = sortVideos(flow.value + toAdd)
                val limit = when (listType) {
                    LibraryListType.HISTORY -> historyMaxCount
                    LibraryListType.LIKED -> likedMaxCount
                    else -> null
                }
                flow.value = if (limit != null && limit > 0) merged.take(limit) else merged
            }
            if (categories.isNotEmpty()) {
                val existingNames = categoriesFlow.value.mapTo(HashSet()) { it.value.name }
                val toAdd = categories.filterNot { it.name in existingNames }.map { Row(it, ++seq) }
                categoriesFlow.value = (categoriesFlow.value + toAdd)
                    .sortedWith(
                        compareBy<Row<FavoriteCategoryEntity>> { it.value.createdAtEpochMillis }
                            .thenBy { it.rowId },
                    )
            }
            if (searches.isNotEmpty()) {
                val existingQueries = searchesFlow.value.mapTo(HashSet()) { it.value.query }
                val toAdd = searches.filterNot { it.query in existingQueries }.map { Row(it, ++seq) }
                searchesFlow.value = (searchesFlow.value + toAdd)
                    .sortedWith(
                        compareByDescending<Row<SearchHistoryEntity>> { it.value.searchedAtEpochMillis }
                            .thenByDescending { it.rowId },
                    )
                    .take(searchMaxCount)
            }
        }
    }

    private fun video(bvid: String, viewedAt: Long, category: String = "") = LibraryVideo(
        bvid = bvid,
        title = "Title $bvid",
        creatorName = "Creator",
        creatorId = 1L,
        coverUrl = "",
        viewedAtEpochMillis = viewedAt,
        category = category,
    )

    private fun sampleVideo(bvid: String, category: String = "") = LibraryVideo(
        bvid = bvid,
        title = "视频 $bvid",
        creatorName = "UP",
        creatorId = 10L,
        coverUrl = "",
        durationText = "01:00",
        viewedAtEpochMillis = 1_000L,
        category = category,
    )

    private class FakeLibraryGateway(
        initialHistory: List<LibraryVideo>,
        initialFavorites: List<LibraryVideo>,
        initialCategories: List<String> = emptyList(),
        initialLiked: List<LibraryVideo> = emptyList(),
    ) : LibraryGateway {
        override val history = MutableStateFlow(initialHistory)
        override val favorites = MutableStateFlow(initialFavorites)
        override val favoriteCategories = MutableStateFlow(initialCategories)
        override val likedVideos = MutableStateFlow(initialLiked)
        override val sessionCleared = MutableSharedFlow<Unit>()

        override suspend fun removeHistory(bvid: String) {
            history.value = history.value.filterNot { it.bvid == bvid }
        }

        override suspend fun clearHistory() {
            history.value = emptyList()
        }

        override suspend fun removeFavorite(bvid: String) {
            favorites.value = favorites.value.filterNot { it.bvid == bvid }
        }

        override suspend fun clearFavorites() {
            favorites.value = emptyList()
        }

        override suspend fun assignFavoriteCategory(bvid: String, category: String) {
            favorites.value = LibraryListOps.assignVideoCategory(favorites.value, bvid, category)
        }

        override suspend fun createCategory(name: String) {
            favoriteCategories.value = LibraryListOps.upsertCategory(favoriteCategories.value, name)
        }

        override suspend fun deleteCategory(name: String) {
            favoriteCategories.value = LibraryListOps.removeCategoryFromList(favoriteCategories.value, name)
            favorites.value = LibraryListOps.clearCategoryFromVideos(favorites.value, name)
        }

        override suspend fun removeLiked(bvid: String) {
            likedVideos.value = likedVideos.value.filterNot { it.bvid == bvid }
        }

        override suspend fun clearLiked() {
            likedVideos.value = emptyList()
        }

        override suspend fun loadAccount(): NavData =
            NavData(isLogin = true, uname = "测试号", mid = 999L, face = "")

        override suspend fun loadFollowings(vmid: Long, page: Int, pageSize: Int): FollowingsPage =
            FollowingsPage(
                creators = listOf(FollowedCreator(mid = 101L, name = "关注作者1", avatarUrl = "", sign = "签名")),
                page = page,
                total = 1,
                hasMore = false,
            )
    }
}
