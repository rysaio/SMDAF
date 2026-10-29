package com.smdaf.app.feature.search

import com.smdaf.app.domain.SearchVideo
import com.smdaf.app.testing.MainDispatcherRule
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `typing does not request search`() = runTest {
        var calls = 0
        val viewModel = SearchViewModel {
            calls += 1
            emptyList()
        }

        viewModel.onQueryChange("Compose")
        advanceUntilIdle()

        assertEquals(0, calls)
        assertFalse(viewModel.state.value.hasSearched)
    }

    @Test
    fun `blank query remains unsubmitted`() = runTest {
        var calls = 0
        val viewModel = SearchViewModel {
            calls += 1
            emptyList()
        }

        viewModel.onQueryChange("   ")
        viewModel.search()
        advanceUntilIdle()

        assertEquals(0, calls)
        assertEquals("请输入搜索关键词", viewModel.state.value.error)
        assertFalse(viewModel.state.value.hasSearched)
    }

    @Test
    fun `submits trimmed query and exposes loading`() = runTest {
        val request = CompletableDeferred<List<SearchVideo>>()
        var receivedQuery = ""
        val viewModel = SearchViewModel { query ->
            receivedQuery = query
            request.await()
        }

        viewModel.onQueryChange("  Compose  ")
        viewModel.search()
        runCurrent()

        assertEquals("Compose", receivedQuery)
        assertTrue(viewModel.state.value.loading)
        assertTrue(viewModel.state.value.hasSearched)

        request.complete(listOf(video("result")))
        advanceUntilIdle()

        assertEquals("result", viewModel.state.value.results.single().bvid)
        assertFalse(viewModel.state.value.loading)
        assertNull(viewModel.state.value.error)
    }

    @Test
    fun `new search replaces result from older request`() = runTest {
        val oldStarted = CompletableDeferred<Unit>()
        val oldResult = CompletableDeferred<List<SearchVideo>>()
        val viewModel = SearchViewModel { query ->
            when (query) {
                "old" -> {
                    oldStarted.complete(Unit)
                    withContext(NonCancellable) { oldResult.await() }
                }
                else -> listOf(video("new"))
            }
        }

        viewModel.onQueryChange("old")
        viewModel.search()
        runCurrent()
        oldStarted.await()

        viewModel.onQueryChange("new")
        viewModel.search()
        runCurrent()
        oldResult.complete(listOf(video("old")))
        advanceUntilIdle()

        assertEquals("new", viewModel.state.value.submittedQuery)
        assertEquals("new", viewModel.state.value.results.single().bvid)
        assertFalse(viewModel.state.value.loading)
        assertNull(viewModel.state.value.error)
    }

    @Test
    fun `cancelling a running search does not write an error`() = runTest {
        val request = CompletableDeferred<List<SearchVideo>>()
        val viewModel = SearchViewModel { request.await() }

        viewModel.onQueryChange("first")
        viewModel.search()
        runCurrent()
        viewModel.onQueryChange("second")
        viewModel.search()
        runCurrent()

        assertEquals("second", viewModel.state.value.submittedQuery)
        assertTrue(viewModel.state.value.loading)
        assertNull(viewModel.state.value.error)
    }

    @Test
    fun `empty result remains a completed search`() = runTest {
        val viewModel = SearchViewModel { emptyList() }

        viewModel.onQueryChange("没有结果")
        viewModel.search()
        advanceUntilIdle()

        assertEquals("没有结果", viewModel.state.value.submittedQuery)
        assertTrue(viewModel.state.value.hasSearched)
        assertTrue(viewModel.state.value.results.isEmpty())
        assertFalse(viewModel.state.value.loading)
        assertNull(viewModel.state.value.error)
    }

    @Test
    fun `failed search keeps query and exposes error`() = runTest {
        val viewModel = SearchViewModel {
            error("搜索服务暂不可用")
        }

        viewModel.onQueryChange("Compose")
        viewModel.search()
        advanceUntilIdle()

        assertEquals("Compose", viewModel.state.value.submittedQuery)
        assertTrue(viewModel.state.value.hasSearched)
        assertTrue(viewModel.state.value.results.isEmpty())
        assertFalse(viewModel.state.value.loading)
        assertEquals("搜索服务暂不可用", viewModel.state.value.error)
    }

    @Test
    fun `failed search can be submitted again`() = runTest {
        var calls = 0
        val viewModel = SearchViewModel {
            calls += 1
            if (calls == 1) throw IOException("搜索服务暂不可用")
            listOf(video("retry-result"))
        }

        viewModel.onQueryChange("Compose")
        viewModel.search()
        advanceUntilIdle()
        assertEquals("搜索服务暂不可用", viewModel.state.value.error)

        viewModel.search()
        advanceUntilIdle()

        assertEquals(2, calls)
        assertEquals("retry-result", viewModel.state.value.results.single().bvid)
        assertNull(viewModel.state.value.error)
        assertFalse(viewModel.state.value.loading)
    }

    private fun video(bvid: String) = SearchVideo(
        bvid = bvid,
        title = "Title",
        creatorName = "Creator",
        creatorId = 1,
        coverUrl = "https://example.invalid/cover.jpg",
        durationText = "01:00",
        publishedAtEpochSeconds = 0,
        viewCount = 0,
    )
}
