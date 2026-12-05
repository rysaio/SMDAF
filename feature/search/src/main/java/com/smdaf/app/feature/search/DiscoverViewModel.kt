package com.smdaf.app.feature.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smdaf.app.domain.DiscoverFeedBatch
import com.smdaf.app.domain.DiscoverFeedItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class DiscoverUiState(
    val items: List<DiscoverFeedItem> = emptyList(),
    val refreshing: Boolean = false,
    val loadingMore: Boolean = false,
    val error: String? = null,
    val hasMore: Boolean = true,
    val initialized: Boolean = false,
)

/** 发现页推送状态：首轮刷新与触底续载共用同一份本地召回池。 */
class DiscoverViewModel(
    private val refreshAction: suspend (Boolean) -> DiscoverFeedBatch,
    private val loadMoreAction: suspend () -> DiscoverFeedBatch,
) : ViewModel() {
    private val mutableState = MutableStateFlow(DiscoverUiState())
    val state: StateFlow<DiscoverUiState> = mutableState.asStateFlow()
    private var refreshJob: Job? = null
    private var loadMoreJob: Job? = null

    fun ensureLoaded() {
        val current = mutableState.value
        if (!current.initialized && !current.refreshing) refresh(force = false)
    }

    fun refresh(force: Boolean = true) {
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            mutableState.update {
                it.copy(
                    refreshing = it.items.isEmpty() || force,
                    error = null,
                )
            }
            try {
                val batch = refreshAction(force)
                mutableState.update {
                    it.copy(
                        items = if (force) batch.items else merge(it.items, batch.items),
                        refreshing = false,
                        initialized = true,
                        hasMore = batch.hasMore,
                        error = null,
                    )
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                mutableState.update {
                    it.copy(
                        refreshing = false,
                        initialized = true,
                        error = error.message ?: "发现页加载失败",
                    )
                }
            }
        }
    }

    fun loadMore() {
        val current = mutableState.value
        if (current.loadingMore || !current.hasMore) return
        loadMoreJob = viewModelScope.launch {
            mutableState.update { it.copy(loadingMore = true) }
            try {
                val batch = loadMoreAction()
                mutableState.update {
                    it.copy(
                        items = merge(it.items, batch.items),
                        loadingMore = false,
                        hasMore = batch.hasMore,
                    )
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                mutableState.update { it.copy(loadingMore = false, hasMore = false) }
            }
        }
    }

    private fun merge(
        current: List<DiscoverFeedItem>,
        incoming: List<DiscoverFeedItem>,
    ): List<DiscoverFeedItem> {
        if (incoming.isEmpty()) return current
        val seen = current.mapTo(HashSet()) { it.candidate.bvid }
        return current + incoming.filter { it.candidate.bvid !in seen }
    }
}
