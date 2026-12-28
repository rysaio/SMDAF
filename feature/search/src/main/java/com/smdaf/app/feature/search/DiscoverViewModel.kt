package com.smdaf.app.feature.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smdaf.app.domain.DiscoverFeedBatch
import com.smdaf.app.domain.DiscoverFeedItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class DiscoverUiState(
    val items: List<DiscoverFeedItem> = emptyList(),
    val refreshing: Boolean = false,
    val loadingMore: Boolean = false,
    val error: String? = null,
    val loadMoreError: String? = null,
    val hasMore: Boolean = true,
    val initialized: Boolean = false,
    val refreshGeneration: Int = 0,
)

/** 发现页推送状态：首轮刷新、连续下拉换一批与触底无缝持续下滑共用同一份召回缓冲池。 */
class DiscoverViewModel(
    private val refreshAction: suspend (Boolean) -> DiscoverFeedBatch,
    private val loadMoreAction: suspend () -> DiscoverFeedBatch,
    modeFlow: Flow<Boolean>? = null,
    private val notInterestedAction: (suspend (DiscoverFeedItem) -> Unit)? = null,
    private val blockCreatorAction: (suspend (Long, String) -> Unit)? = null,
) : ViewModel() {
    private val mutableState = MutableStateFlow(DiscoverUiState())
    val state: StateFlow<DiscoverUiState> = mutableState.asStateFlow()
    private var refreshJob: Job? = null
    private var loadMoreJob: Job? = null
    private var consecutiveEmptyLoads: Int = 0

    init {
        if (modeFlow != null) {
            viewModelScope.launch {
                modeFlow.distinctUntilChanged().drop(1).collect {
                    val wasInitialized = mutableState.value.initialized
                    refreshJob?.cancel()
                    loadMoreJob?.cancel()
                    consecutiveEmptyLoads = 0
                    mutableState.update {
                        it.copy(
                            items = emptyList(),
                            refreshing = false,
                            loadingMore = false,
                            error = null,
                            loadMoreError = null,
                            hasMore = true,
                            initialized = false,
                        )
                    }
                    if (wasInitialized) refresh(force = true)
                }
            }
        }
    }

    fun ensureLoaded() {
        val current = mutableState.value
        if (!current.initialized && !current.refreshing) refresh(force = false)
    }

    fun refresh(force: Boolean = true) {
        loadMoreJob?.cancel()
        loadMoreJob = null
        refreshJob?.cancel()
        consecutiveEmptyLoads = 0
        refreshJob = viewModelScope.launch {
            mutableState.update {
                it.copy(
                    refreshing = it.items.isEmpty() || force,
                    loadingMore = false,
                    error = null,
                    loadMoreError = null,
                )
            }
            try {
                val batch = refreshAction(force)
                ensureActive()
                mutableState.update {
                    it.copy(
                        items = if (force) batch.items else merge(it.items, batch.items),
                        refreshing = false,
                        loadingMore = false,
                        initialized = true,
                        hasMore = batch.hasMore,
                        error = null,
                        loadMoreError = null,
                        refreshGeneration = if (force) it.refreshGeneration + 1 else it.refreshGeneration,
                    )
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                ensureActive()
                mutableState.update {
                    it.copy(
                        refreshing = false,
                        loadingMore = false,
                        initialized = true,
                        error = error.message ?: "发现页加载失败",
                    )
                }
            }
        }
    }

    fun loadMore(forceRetry: Boolean = false) {
        val current = mutableState.value
        if (current.loadingMore || current.refreshing) return
        if (!current.hasMore && !forceRetry) return
        if (current.loadMoreError != null && !forceRetry) return

        loadMoreJob = viewModelScope.launch {
            mutableState.update { it.copy(loadingMore = true, loadMoreError = null) }
            try {
                val batch = loadMoreAction()
                ensureActive()
                mutableState.update { stateNow ->
                    val merged = merge(stateNow.items, batch.items)
                    val appendedCount = merged.size - stateNow.items.size
                    if (appendedCount > 0) {
                        consecutiveEmptyLoads = 0
                    } else {
                        consecutiveEmptyLoads++
                    }
                    stateNow.copy(
                        items = merged,
                        loadingMore = false,
                        loadMoreError = null,
                        hasMore = batch.hasMore && consecutiveEmptyLoads < MAX_EMPTY_LOAD_RETRIES,
                    )
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                ensureActive()
                // 临时网络抖动不永久关闭触底续载，保留错误提示并支持继续下滑或轻点重试
                mutableState.update {
                    it.copy(
                        loadingMore = false,
                        loadMoreError = error.message ?: "加载新内容失败",
                    )
                }
            }
        }
    }

    fun markNotInterested(item: DiscoverFeedItem) {
        val bvid = item.candidate.bvid
        if (bvid.isBlank()) return
        mutableState.update { it.copy(items = it.items.filterNot { existing -> existing.candidate.bvid == bvid }) }
        notInterestedAction?.let { action ->
            viewModelScope.launch { runCatching { action(item) } }
        }
    }

    fun blockCreator(creatorId: Long, creatorName: String) {
        if (creatorId <= 0L) return
        mutableState.update { it.copy(items = it.items.filterNot { existing -> existing.candidate.creatorId == creatorId }) }
        blockCreatorAction?.let { action ->
            viewModelScope.launch { runCatching { action(creatorId, creatorName) } }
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

    private companion object {
        const val MAX_EMPTY_LOAD_RETRIES = 2
    }
}
