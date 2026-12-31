package com.smdaf.app.feature.library

import androidx.arch.core.executor.testing.InstantTaskExecutorRule
import androidx.lifecycle.Observer
import androidx.lifecycle.SavedStateHandle
import com.smdaf.app.data.bilibili.NavData
import com.smdaf.app.data.library.FavoriteFoldersOverview
import com.smdaf.app.data.library.FavoriteFoldersRepository
import com.smdaf.app.domain.BilibiliFavoriteFolder
import com.smdaf.app.domain.FavoriteFolderSortOrder
import com.smdaf.app.domain.FavoriteResourceItem
import com.smdaf.app.domain.FavoriteResourcesPage
import com.smdaf.app.domain.LibraryVideo
import com.smdaf.app.testing.MainDispatcherRule
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LibraryViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @get:Rule
    val instantTaskExecutorRule = InstantTaskExecutorRule()

    @Test
    fun `separates created and collected folders respects remote order and commits created reorder`() = runTest {
        val gateway = FakeLibraryGateway(
            initialHistory = listOf(sampleHistory("BV1"), sampleHistory("BV2")),
            createdFolders = listOf(
                BilibiliFavoriteFolder(id = 20L, title = "教程", mediaCount = 3, isDefault = false, coverUrl = "https://img/20a.jpg"),
                BilibiliFavoriteFolder(id = 10L, title = "默认收藏夹", mediaCount = 4, isDefault = true, coverUrl = "https://img/10a.jpg"),
                BilibiliFavoriteFolder(id = 30L, title = "音乐", mediaCount = 1, isDefault = false, coverUrl = "https://img/30a.jpg"),
                BilibiliFavoriteFolder(id = 40L, title = "动画", mediaCount = 2, isDefault = false, coverUrl = "https://img/40a.jpg"),
            ),
            collectedFolders = listOf(
                BilibiliFavoriteFolder(id = 90L, title = "他人合集", mediaCount = 6, isCollected = true, isSeason = true, creatorName = "某UP"),
            ),
            previewCoversByFolder = mapOf(
                10L to ("https://img/10a.jpg" to "https://img/10b.jpg"),
                20L to ("https://img/20a.jpg" to "https://img/20b.jpg"),
                40L to ("https://img/40a.jpg" to "https://img/40b.jpg"),
                90L to ("https://img/90a.jpg" to "https://img/90b.jpg"),
            ),
        )
        val viewModel = LibraryViewModel(gateway, SavedStateHandle())
        val observer = Observer<LibraryUiState> {}
        viewModel.libraryState.observeForever(observer)
        try {
            advanceUntilIdle()

            val current = checkNotNull(viewModel.libraryState.value)
            assertTrue(current.loggedIn)
            assertEquals(listOf("BV1", "BV2"), current.history.map { it.bvid })
            assertEquals(listOf(10L, 20L, 30L, 40L), current.createdFolders.map { it.id })
            assertEquals(listOf(90L), current.collectedFolders.map { it.id })
            assertEquals("https://img/10b.jpg", current.createdFolders.first { it.id == 10L }.secondaryCoverUrl)
            assertEquals("", current.createdFolders.first { it.id == 30L }.secondaryCoverUrl)
            assertFalse(current.canPinCreatedFolder(current.createdFolders[0]))
            assertFalse(current.canPinCreatedFolder(current.createdFolders[1]))
            assertTrue(current.canPinCreatedFolder(current.createdFolders[2]))

            viewModel.selectFolderTab(FavoriteFolderTab.COLLECTED)
            assertEquals(FavoriteFolderTab.COLLECTED, viewModel.state.value.activeFolderTab)

            // 进入排序自动切回「我创建的」，默认收藏夹不可移出首位
            viewModel.beginFolderSort()
            assertTrue(viewModel.state.value.folderSortMode)
            assertEquals(FavoriteFolderTab.CREATED, viewModel.state.value.activeFolderTab)
            viewModel.moveCreatedFolder(0, 2)
            assertEquals(10L, viewModel.state.value.createdFolders.first().id)

            viewModel.moveCreatedFolder(3, 1)
            val loadsBefore = gateway.overviewLoadCalls
            gateway.createdFolders = listOf(
                BilibiliFavoriteFolder(id = 10L, title = "默认收藏夹", mediaCount = 4, isDefault = true),
                BilibiliFavoriteFolder(id = 40L, title = "动画", mediaCount = 2),
                BilibiliFavoriteFolder(id = 20L, title = "教程", mediaCount = 3),
                BilibiliFavoriteFolder(id = 30L, title = "音乐", mediaCount = 1),
            )
            viewModel.commitCreatedFolderOrder()
            advanceUntilIdle()

            assertFalse(viewModel.state.value.folderSortMode)
            assertNull(viewModel.state.value.folderSortError)
            assertEquals(loadsBefore + 1, gateway.overviewLoadCalls)
            assertEquals(listOf(10L, 40L, 20L, 30L), gateway.syncedCreatedSort)
            assertEquals(listOf(10L, 40L, 20L, 30L), viewModel.state.value.createdFolders.map { it.id })

            // 远端顺序变化后下拉刷新直接反映远端顺序，不被本地旧序覆盖
            gateway.createdFolders = listOf(
                BilibiliFavoriteFolder(id = 10L, title = "默认收藏夹", mediaCount = 4, isDefault = true),
                BilibiliFavoriteFolder(id = 30L, title = "音乐", mediaCount = 1),
                BilibiliFavoriteFolder(id = 40L, title = "动画", mediaCount = 2),
                BilibiliFavoriteFolder(id = 20L, title = "教程", mediaCount = 3),
            )
            viewModel.loadFavoriteFolders(force = true)
            advanceUntilIdle()
            assertEquals(listOf(10L, 30L, 40L, 20L), viewModel.state.value.createdFolders.map { it.id })

            // 收藏为空时自动回退 CREATED 标签，防止锁死在空白页
            viewModel.selectFolderTab(FavoriteFolderTab.COLLECTED)
            gateway.collectedFolders = emptyList()
            viewModel.loadFavoriteFolders(force = true)
            advanceUntilIdle()
            assertEquals(FavoriteFolderTab.CREATED, viewModel.state.value.activeFolderTab)

            viewModel.removeHistory("BV1")
            advanceUntilIdle()
            assertEquals(listOf("BV2"), checkNotNull(viewModel.libraryState.value).history.map { it.bvid })
        } finally {
            viewModel.libraryState.removeObserver(observer)
        }
    }

    @Test
    fun `folder sort stays in edit mode on failure blocks moves during submit and cancels back to cached list`() = runTest {
        val gateway = FakeLibraryGateway(
            initialHistory = emptyList(),
            createdFolders = listOf(
                BilibiliFavoriteFolder(id = 10L, title = "默认收藏夹", mediaCount = 2, isDefault = true),
                BilibiliFavoriteFolder(id = 20L, title = "夹A", mediaCount = 1),
                BilibiliFavoriteFolder(id = 30L, title = "夹B", mediaCount = 1),
            ),
        )
        val viewModel = LibraryViewModel(gateway, SavedStateHandle())
        advanceUntilIdle()

        // 提交期间拒绝新的拖动改动
        val gate = CompletableDeferred<Unit>()
        gateway.sortGate = gate
        viewModel.beginFolderSort()
        viewModel.moveCreatedFolder(2, 1)
        viewModel.commitCreatedFolderOrder()
        runCurrent()
        assertTrue(viewModel.state.value.folderSortSubmitting)
        viewModel.moveCreatedFolder(1, 2)
        assertEquals(listOf(10L, 30L, 20L), viewModel.state.value.createdFolders.map { it.id })
        gateway.failSort = true
        gate.complete(Unit)
        advanceUntilIdle()

        assertTrue(viewModel.state.value.folderSortMode)
        assertEquals("保存失败", viewModel.state.value.folderSortError)

        // 主动退出编辑且远端失败：恢复旧缓存且静默不报错
        gateway.sortGate = null
        gateway.failOverviewLoad = true
        viewModel.cancelFolderSort()
        advanceUntilIdle()

        assertFalse(viewModel.state.value.folderSortMode)
        assertNull(viewModel.state.value.folderSortError)
        assertNull(viewModel.state.value.favoriteFoldersError)
        assertEquals(listOf(10L, 20L, 30L), viewModel.state.value.createdFolders.map { it.id })

        // 再次编辑失败后退出且远端已更新：静默拉取并直接刷新为远端顺序
        viewModel.beginFolderSort()
        viewModel.moveCreatedFolder(2, 1)
        viewModel.commitCreatedFolderOrder()
        advanceUntilIdle()
        gateway.failOverviewLoad = false
        gateway.createdFolders = listOf(
            BilibiliFavoriteFolder(id = 10L, title = "默认收藏夹", mediaCount = 2, isDefault = true),
            BilibiliFavoriteFolder(id = 30L, title = "夹B", mediaCount = 1),
            BilibiliFavoriteFolder(id = 20L, title = "夹A", mediaCount = 1),
        )
        viewModel.cancelFolderSort()
        advanceUntilIdle()
        assertFalse(viewModel.state.value.folderSortMode)
        assertEquals(listOf(10L, 30L, 20L), viewModel.state.value.createdFolders.map { it.id })
    }

    @Test
    fun `canPinCreatedFolder handles folders without default pinned at index zero`() = runTest {
        val gateway = FakeLibraryGateway(
            initialHistory = emptyList(),
            createdFolders = listOf(
                BilibiliFavoriteFolder(id = 20L, title = "夹A", mediaCount = 1, isDefault = false),
                BilibiliFavoriteFolder(id = 30L, title = "夹B", mediaCount = 1, isDefault = false),
            ),
        )
        val viewModel = LibraryViewModel(gateway, SavedStateHandle())
        advanceUntilIdle()

        val state = viewModel.state.value
        assertFalse(state.canPinCreatedFolder(state.createdFolders[0]))
        assertTrue(state.canPinCreatedFolder(state.createdFolders[1]))
    }

    @Test
    fun `favorite folder detail handles sort diff after deletion refresh pagination errors and target picker retry`() = runTest {
        val gateway = FakeFavoriteFolderGateway(
            initialPages = mapOf(
                1 to FavoriteResourcesPage(
                    items = listOf(
                        favItem(101L, "BV1A", "视频A", "UP甲"),
                        favItem(102L, "BV1B", "视频B", "UP乙"),
                        favItem(103L, "BV1C", "视频C", "UP丙"),
                    ),
                    hasMore = true,
                    page = 1,
                ),
                2 to FavoriteResourcesPage(
                    items = listOf(favItem(104L, "BV1D", "视频D", "UP丁")),
                    hasMore = false,
                    page = 2,
                ),
            ),
            targetFolders = listOf(
                BilibiliFavoriteFolder(id = 10L, title = "当前夹", mediaCount = 4, isDefault = true),
                BilibiliFavoriteFolder(id = 20L, title = "目标夹", mediaCount = 1),
            ),
        )
        val vm = FavoriteFolderViewModel(folderId = 10L, initialTitle = "默认收藏夹", gateway = gateway)
        advanceUntilIdle()

        // 加载第 1、2 页后刷新失败：保留现有条目且不污染 nextPage
        gateway.failPage = 1
        vm.refresh()
        advanceUntilIdle()
        assertEquals("网络不可用", vm.state.value.error)
        assertNull(vm.state.value.loadMoreError)
        gateway.failPage = null
        vm.loadMore()
        advanceUntilIdle()
        assertEquals(listOf("BV1A", "BV1B", "BV1C", "BV1D"), vm.state.value.items.map { it.bvid })

        // 批量态：先拖动再删除涉及锚点项，提交时仅发送剩余有效 ID 的最小指令
        vm.enterBatchMode()
        vm.moveItemInBatch(2, 1) // [A, C, B, D]
        vm.toggleSelection(vm.state.value.items[0]) // 选中 A
        vm.batchRemoveSelected()
        advanceUntilIdle()
        assertEquals(listOf("BV1C", "BV1B", "BV1D"), vm.state.value.items.map { it.bvid })

        gateway.remotePages[1] = FavoriteResourcesPage(
            items = listOf(
                favItem(103L, "BV1C", "视频C", "UP丙"),
                favItem(102L, "BV1B", "视频B", "UP乙"),
                favItem(104L, "BV1D", "视频D", "UP丁"),
            ),
            hasMore = false,
            page = 1,
        )
        vm.finishBatchMode()
        advanceUntilIdle()
        assertFalse(vm.state.value.batchMode)
        assertEquals(1, gateway.sortSpecs.size)
        assertFalse("101:" in gateway.sortSpecs.single())
        assertEquals(
            listOf(103L, 102L, 104L),
            simulateSortTokens(listOf(102L, 103L, 104L), gateway.sortSpecs.single()),
        )

        // 从 VIEW 排序进入批量态再取消，恢复原排序与条目
        vm.cycleSortOrder()
        advanceUntilIdle()
        assertEquals(FavoriteFolderSortOrder.VIEW, vm.state.value.sortOrder)
        vm.enterBatchMode()
        advanceUntilIdle()
        vm.cancelBatchMode()
        advanceUntilIdle()
        assertEquals(FavoriteFolderSortOrder.VIEW, vm.state.value.sortOrder)
        assertFalse(vm.state.value.batchMode)

        // 目标收藏夹加载失败时显式暴露错误并支持重试
        vm.enterBatchMode()
        advanceUntilIdle()
        gateway.failTargets = true
        vm.ensureTargetFoldersLoaded()
        advanceUntilIdle()
        assertEquals("加载失败", vm.state.value.targetFoldersError)
        assertTrue(vm.state.value.targetFolders.isEmpty())

        gateway.failTargets = false
        vm.ensureTargetFoldersLoaded(force = true)
        advanceUntilIdle()
        assertNull(vm.state.value.targetFoldersError)
        assertEquals(listOf(20L), vm.state.value.targetFolders.map { it.id })

        // 普通态单条移出失败后，下次刷新可清除错误条
        vm.cancelBatchMode()
        advanceUntilIdle()
        gateway.failRemove = true
        vm.removeSingleItem(vm.state.value.items.first())
        advanceUntilIdle()
        assertEquals("删除失败", vm.state.value.batchError)
        vm.refresh()
        advanceUntilIdle()
        assertNull(vm.state.value.batchError)
    }

    @Test
    fun `computeFavoriteResourceSortTokens skips invalid predecessor ids and produces empty list on noop`() {
        val a = favItem(101L, "BV1A", "A", "UP")
        val invalid = favItem(0L, "BV1X", "已失效", "UP")
        val b = favItem(102L, "BV1B", "B", "UP")
        val c = favItem(103L, "BV1C", "C", "UP")

        assertEquals(emptyList<String>(), computeFavoriteResourceSortTokens(listOf(a, b, c), listOf(a, b, c)))
        val tokens = computeFavoriteResourceSortTokens(listOf(a, invalid, b, c), listOf(a, invalid, c, b))
        assertEquals(1, tokens.size)
        assertFalse("0:0:" in tokens.single())
        assertEquals(listOf(101L, 103L, 102L), simulateSortTokens(listOf(101L, 102L, 103L), tokens.single()))
    }

    private fun simulateSortTokens(initialIds: List<Long>, spec: String): List<Long> {
        val list = initialIds.toMutableList()
        spec.split(',').filter { it.isNotBlank() }.forEach { token ->
            val parts = token.split(':')
            val prevId = parts[0].toLong()
            val curId = parts[2].toLong()
            assertTrue("token referenced missing id $curId", list.remove(curId))
            if (prevId == 0L) {
                list.add(0, curId)
            } else {
                val anchorIdx = list.indexOf(prevId)
                assertTrue("token referenced missing anchor $prevId", anchorIdx >= 0)
                list.add(anchorIdx + 1, curId)
            }
        }
        return list
    }

    private fun sampleHistory(bvid: String) = LibraryVideo(
        bvid = bvid,
        title = "历史 $bvid",
        creatorName = "UP",
        creatorId = 10L,
        coverUrl = "",
        durationText = "01:00",
        viewedAtEpochMillis = 1_000L,
    )

    private fun favItem(aid: Long, bvid: String, title: String, creator: String) = FavoriteResourceItem(
        id = aid,
        type = 2,
        bvid = bvid,
        title = title,
        creatorName = creator,
        creatorId = aid,
        coverUrl = "https://img/$bvid.jpg",
        durationText = "03:00",
        viewCount = 1_000L,
        danmakuCount = 20L,
    )

    private class FakeLibraryGateway(
        initialHistory: List<LibraryVideo>,
        var createdFolders: List<BilibiliFavoriteFolder>,
        var collectedFolders: List<BilibiliFavoriteFolder> = emptyList(),
        private val previewCoversByFolder: Map<Long, Pair<String, String>> = emptyMap(),
    ) : LibraryGateway {
        override val history = MutableStateFlow(initialHistory)
        override val sessionCleared = MutableSharedFlow<Unit>()
        override val folderMutations = MutableSharedFlow<Unit>()
        var syncedCreatedSort: List<Long> = emptyList()
        var failSort: Boolean = false
        var failOverviewLoad: Boolean = false
        var sortGate: CompletableDeferred<Unit>? = null
        var overviewLoadCalls: Int = 0
        private val cachedCovers = HashMap<Long, Pair<String, String>>()

        override suspend fun removeHistory(bvid: String) {
            history.value = history.value.filterNot { it.bvid == bvid }
        }

        override suspend fun clearHistory() {
            history.value = emptyList()
        }

        override suspend fun loadAccount(): NavData =
            NavData(isLogin = true, uname = "测试号", mid = 999L, face = "")

        override suspend fun loadFoldersOverview(mid: Long, clearCoverCache: Boolean): FavoriteFoldersOverview {
            overviewLoadCalls += 1
            if (clearCoverCache) cachedCovers.clear()
            if (failOverviewLoad) throw IOException("网络不可用")
            return FavoriteFoldersOverview(
                created = FavoriteFoldersRepository.pinDefaultFirst(createdFolders),
                collected = collectedFolders,
            )
        }

        override fun cachedCoverPair(folder: BilibiliFavoriteFolder): Pair<String, String>? = cachedCovers[folder.id]

        override suspend fun loadFolderCoverPreview(folder: BilibiliFavoriteFolder): Pair<Pair<String, String>, Int>? {
            val pair = previewCoversByFolder[folder.id] ?: return null
            cachedCovers[folder.id] = pair
            return pair to folder.mediaCount
        }

        override suspend fun sortCreatedFolders(folderIds: List<Long>) {
            sortGate?.await()
            if (failSort) throw IOException("保存失败")
            syncedCreatedSort = folderIds
        }
    }

    private class FakeFavoriteFolderGateway(
        initialPages: Map<Int, FavoriteResourcesPage>,
        private val targetFolders: List<BilibiliFavoriteFolder>,
    ) : FavoriteFolderGateway {
        val remotePages = initialPages.toMutableMap()
        var failSort: Boolean = false
        var failPage: Int? = null
        var failTargets: Boolean = false
        var failRemove: Boolean = false
        val sortSpecs = mutableListOf<String>()
        val removedBatches = mutableListOf<List<Pair<Long, Int>>>()
        val copyMoveOps = mutableListOf<Triple<Long, Boolean, List<Pair<Long, Int>>>>()

        override suspend fun loadResources(
            folderId: Long,
            isSeason: Boolean,
            isCollected: Boolean,
            page: Int,
            pageSize: Int,
            keyword: String,
            order: FavoriteFolderSortOrder,
        ): FavoriteResourcesPage {
            if (failPage == page) throw IOException("网络不可用")
            return remotePages[page] ?: FavoriteResourcesPage(items = emptyList(), hasMore = false, page = page)
        }

        override suspend fun loadTargetCreatedFolders(): List<BilibiliFavoriteFolder> {
            if (failTargets) throw IOException("加载失败")
            return targetFolders
        }

        override suspend fun sortResources(mediaId: Long, sortSpec: String) {
            if (failSort) throw IOException("保存失败")
            sortSpecs.add(sortSpec)
        }

        override suspend fun removeResources(mediaId: Long, resources: List<Pair<Long, Int>>) {
            if (failRemove) throw IOException("删除失败")
            removedBatches.add(resources)
        }

        override suspend fun copyOrMoveResources(
            srcMediaId: Long,
            tarMediaId: Long,
            resources: List<Pair<Long, Int>>,
            move: Boolean,
        ) {
            copyMoveOps.add(Triple(tarMediaId, move, resources))
        }
    }
}
