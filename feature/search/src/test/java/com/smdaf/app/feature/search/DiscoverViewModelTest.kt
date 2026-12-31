package com.smdaf.app.feature.search

import com.smdaf.app.domain.DiscoverFeedBatch
import com.smdaf.app.domain.DiscoverFeedItem
import com.smdaf.app.domain.RecommendationCandidate
import com.smdaf.app.testing.MainDispatcherRule
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DiscoverViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private fun item(bvid: String) = DiscoverFeedItem(
        candidate = RecommendationCandidate(
            bvid = bvid,
            title = "标题 $bvid",
            creatorName = "UP",
            creatorId = 1001L,
        ),
        topicId = "endfield",
        score = 85f,
    )

    @Test
    fun `manual refresh cancels in-flight loadMore and advances refreshGeneration`() = runTest {
        var refreshCount = 0
        val loadMoreGate = CompletableDeferred<DiscoverFeedBatch>()

        val vm = DiscoverViewModel(
            refreshAction = {
                refreshCount++
                DiscoverFeedBatch(items = listOf(item("BV_R$refreshCount")), hasMore = true)
            },
            loadMoreAction = { withContext(NonCancellable) { loadMoreGate.await() } },
        )

        vm.ensureLoaded()
        advanceUntilIdle()
        assertEquals(listOf("BV_R1"), vm.state.value.items.map { it.candidate.bvid })
        assertEquals(0, vm.state.value.refreshGeneration)

        vm.loadMore()
        runCurrent()
        assertTrue(vm.state.value.loadingMore)

        vm.refresh(force = true)
        advanceUntilIdle()

        loadMoreGate.complete(DiscoverFeedBatch(items = listOf(item("BV_STALE")), hasMore = true))
        advanceUntilIdle()

        assertFalse(vm.state.value.loadingMore)
        assertEquals(1, vm.state.value.refreshGeneration)
        assertEquals(listOf("BV_R2"), vm.state.value.items.map { it.candidate.bvid })
    }

    @Test
    fun `transient loadMore error pauses auto spin and recovers on retry`() = runTest {
        var attempts = 0
        val vm = DiscoverViewModel(
            refreshAction = {
                DiscoverFeedBatch(items = listOf(item("BV_INIT")), hasMore = true)
            },
            loadMoreAction = {
                attempts++
                if (attempts == 1) throw RuntimeException("临时超时")
                DiscoverFeedBatch(items = listOf(item("BV_MORE")), hasMore = true)
            },
        )

        vm.ensureLoaded()
        advanceUntilIdle()

        vm.loadMore()
        advanceUntilIdle()
        assertFalse(vm.state.value.loadingMore)
        assertTrue("Transient error should not permanently disable hasMore", vm.state.value.hasMore)
        assertNotNull(vm.state.value.loadMoreError)

        // 无 forceRetry 时不会陷入底部死循环重试
        vm.loadMore()
        advanceUntilIdle()
        assertEquals(1, attempts)

        // 用户继续下滑或轻点重试（forceRetry=true）后立刻恢复续载
        vm.loadMore(forceRetry = true)
        advanceUntilIdle()
        assertEquals(2, attempts)
        assertNull(vm.state.value.loadMoreError)
        assertEquals(listOf("BV_INIT", "BV_MORE"), vm.state.value.items.map { it.candidate.bvid })
    }

    @Test
    fun `notInterested and blockCreator immediately remove items and invoke persistence actions`() = runTest {
        val disliked = mutableListOf<String>()
        val blocked = mutableListOf<Long>()
        val vm = DiscoverViewModel(
            refreshAction = {
                DiscoverFeedBatch(
                    items = listOf(
                        item("BV_A"),
                        item("BV_B").copy(candidate = item("BV_B").candidate.copy(creatorId = 2002L)),
                        item("BV_C").copy(candidate = item("BV_C").candidate.copy(creatorId = 2002L)),
                    ),
                    hasMore = true,
                )
            },
            loadMoreAction = { DiscoverFeedBatch(emptyList(), hasMore = false) },
            notInterestedAction = { disliked += it.candidate.bvid },
            blockCreatorAction = { id, _ -> blocked += id },
        )

        vm.ensureLoaded()
        advanceUntilIdle()
        assertEquals(listOf("BV_A", "BV_B", "BV_C"), vm.state.value.items.map { it.candidate.bvid })

        vm.markNotInterested(vm.state.value.items.first())
        advanceUntilIdle()
        assertEquals(listOf("BV_B", "BV_C"), vm.state.value.items.map { it.candidate.bvid })
        assertEquals(listOf("BV_A"), disliked)

        vm.blockCreator(2002L, "UP")
        advanceUntilIdle()
        assertTrue(vm.state.value.items.isEmpty())
        assertTrue(vm.state.value.singleColumnEntries.isEmpty())
        assertEquals(listOf(2002L), blocked)
    }

    @Test
    fun `single column state groups vertical items across loadMore and resets on refresh`() = runTest {
        fun v(n: Int) = item("BV_V_$n").copy(candidate = item("BV_V_$n").candidate.copy(isVertical = true))
        val vm = DiscoverViewModel(
            refreshAction = { DiscoverFeedBatch((1..8).map { item("BV_H_$it") } + v(1), hasMore = true) },
            loadMoreAction = { DiscoverFeedBatch((9..16).map { item("BV_H_$it") } + (2..4).map(::v), hasMore = true) },
        )

        vm.ensureLoaded(); advanceUntilIdle()
        assertEquals(8, vm.state.value.singleColumnEntries.size)
        assertTrue(vm.state.value.singleColumnEntries.none { it is DiscoverSingleColumnEntry.VerticalGroup })

        vm.loadMore(); advanceUntilIdle()
        val group = vm.state.value.singleColumnEntries.filterIsInstance<DiscoverSingleColumnEntry.VerticalGroup>().single()
        assertEquals(listOf("BV_V_1", "BV_V_2", "BV_V_3", "BV_V_4"), group.items.map { it.candidate.bvid })

        vm.refresh(force = true); advanceUntilIdle()
        assertEquals(8, vm.state.value.singleColumnEntries.size)
        assertTrue(vm.state.value.singleColumnEntries.none { it is DiscoverSingleColumnEntry.VerticalGroup })
    }

    @Test
    fun `manual refresh holds minimum 1500ms duration on fast cache hit and adds no extra wait on slow fetch`() = runTest {
        var fetchDelayMs = 0L
        var seq = 0
        val vm = DiscoverViewModel(
            refreshAction = {
                if (fetchDelayMs > 0L) delay(fetchDelayMs)
                seq++
                DiscoverFeedBatch(items = listOf(item("BV_$seq")), hasMore = true)
            },
            loadMoreAction = { DiscoverFeedBatch(emptyList(), hasMore = false) },
        )

        vm.ensureLoaded()
        advanceUntilIdle()
        assertEquals(listOf("BV_1"), vm.state.value.items.map { it.candidate.bvid })

        // 命中内存池（0ms 返回）时仍维持 1500ms 刷新状态
        vm.refresh(force = true)
        advanceTimeBy(1_400L)
        runCurrent()
        assertTrue(vm.state.value.refreshing)
        assertEquals(listOf("BV_1"), vm.state.value.items.map { it.candidate.bvid })

        advanceTimeBy(100L)
        runCurrent()
        assertFalse(vm.state.value.refreshing)
        assertEquals(listOf("BV_2"), vm.state.value.items.map { it.candidate.bvid })

        // 慢网（2000ms）不叠加额外延迟，接口返回即完成刷新
        fetchDelayMs = 2_000L
        vm.refresh(force = true)
        advanceTimeBy(1_900L)
        runCurrent()
        assertTrue(vm.state.value.refreshing)

        advanceTimeBy(100L)
        runCurrent()
        assertFalse(vm.state.value.refreshing)
        assertEquals(listOf("BV_3"), vm.state.value.items.map { it.candidate.bvid })
    }
}
