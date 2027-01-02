package com.smdaf.app.feature.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smdaf.app.domain.DiscoverFeedBatch
import com.smdaf.app.domain.DiscoverFeedItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class DiscoverUiState(
    val items: List<DiscoverFeedItem> = emptyList(),
    val singleColumnEntries: List<DiscoverSingleColumnEntry> = emptyList(),
    val refreshing: Boolean = false,
    val loadingMore: Boolean = false,
    val error: String? = null,
    val loadMoreError: String? = null,
    val hasMore: Boolean = true,
    val initialized: Boolean = false,
    val refreshGeneration: Int = 0,
    val requiresLogin: Boolean = false,
    val inAppRecommendEnabled: Boolean = true,
)

/** 发现页推送状态：首轮刷新、连续下拉换一批与触底无缝持续下滑共用同一份召回缓冲池。 */
class DiscoverViewModel(
    private val refreshAction: suspend (Boolean) -> DiscoverFeedBatch,
    private val loadMoreAction: suspend () -> DiscoverFeedBatch,
    private val interestedAction: (suspend (DiscoverFeedItem) -> Unit)? = null,
    private val notInterestedAction: (suspend (DiscoverFeedItem) -> Unit)? = null,
    private val blockCreatorAction: (suspend (Long, String) -> Unit)? = null,
    private val minRefreshDurationMs: Long = DEFAULT_MIN_REFRESH_DURATION_MS,
    private val inAppRecommendFlow: Flow<Boolean>? = null,
    private val refreshWithModeAction: (suspend (Boolean, Boolean) -> DiscoverFeedBatch)? = null,
    private val loadMoreWithModeAction: (suspend (Boolean) -> DiscoverFeedBatch)? = null,
    private val onModeChangedAction: ((Boolean) -> Unit)? = null,
    private val sessionCleared: Flow<Unit>? = null,
) : ViewModel() {
    private val mutableState = MutableStateFlow(DiscoverUiState())
    val state: StateFlow<DiscoverUiState> = mutableState.asStateFlow()
    private var refreshJob: Job? = null
    private var loadMoreJob: Job? = null
    private var consecutiveEmptyLoads: Int = 0
    private var singleColumnFeed = DiscoverSingleColumnFeedState()
    private var modeReady: Boolean = inAppRecommendFlow == null
    private var pendingEnsureLoaded: Boolean = false
    private var pendingRefreshForce: Boolean? = null

    init {
        inAppRecommendFlow?.let { flow ->
            viewModelScope.launch {
                var lastObserved: Boolean? = null
                flow.distinctUntilChanged().collect { enabled ->
                    val isFirst = lastObserved == null
                    val changed = lastObserved != null && lastObserved != enabled
                    lastObserved = enabled
                    modeReady = true
                    mutableState.update { it.copy(inAppRecommendEnabled = enabled) }
                    if (changed) {
                        onModeChangedAction?.invoke(enabled)
                        val hadPending = pendingEnsureLoaded || pendingRefreshForce != null
                        pendingEnsureLoaded = false
                        pendingRefreshForce = null
                        if (mutableState.value.initialized || mutableState.value.refreshing || hadPending) {
                            clearAndReload()
                        }
                    } else if (isFirst) {
                        val deferredRefresh = pendingRefreshForce
                        val deferredEnsure = pendingEnsureLoaded
                        pendingRefreshForce = null
                        pendingEnsureLoaded = false
                        when {
                            deferredRefresh != null -> startRefresh(
                                force = deferredRefresh,
                                holdMinDuration = deferredRefresh,
                            )
                            deferredEnsure -> {
                                val cur = mutableState.value
                                if (!cur.initialized && !cur.refreshing) {
                                    startRefresh(force = false, holdMinDuration = false)
                                }
                            }
                        }
                    }
                }
            }
        }
        sessionCleared?.let { cleared ->
            viewModelScope.launch {
                cleared.collect { onSessionCleared() }
            }
        }
    }

    fun ensureLoaded() {
        val current = mutableState.value
        if (current.initialized || current.refreshing) return
        if (!modeReady) {
            pendingEnsureLoaded = true
            return
        }
        startRefresh(force = false, holdMinDuration = false)
    }

    /** 登录后由宿主通知刷新：仅在网页端登录推送模式或当前处于需登录态时重建推荐流。 */
    fun onSessionChanged() {
        val current = mutableState.value
        if (!current.initialized && !current.refreshing && !current.requiresLogin) return
        if (!current.inAppRecommendEnabled || current.requiresLogin) {
            clearAndReload()
        }
    }

    /** 退出登录后直接清空网页推送并进入登录引导态，不与 WebView 异步删 Cookie 竞态。 */
    fun onSessionCleared() {
        val current = mutableState.value
        if (current.inAppRecommendEnabled) return
        loadMoreJob?.cancel()
        loadMoreJob = null
        refreshJob?.cancel()
        refreshJob = null
        consecutiveEmptyLoads = 0
        updateFeed(emptyList(), singleColumnFeed.resetForRefresh()) {
            it.copy(
                refreshing = false,
                loadingMore = false,
                initialized = true,
                error = null,
                loadMoreError = null,
                hasMore = false,
                requiresLogin = true,
            )
        }
    }

    fun refresh(force: Boolean = true) {
        if (!modeReady) {
            pendingRefreshForce = (pendingRefreshForce == true) || force
            return
        }
        startRefresh(force = force, holdMinDuration = force)
    }

    private fun clearAndReload() {
        loadMoreJob?.cancel()
        loadMoreJob = null
        refreshJob?.cancel()
        refreshJob = null
        consecutiveEmptyLoads = 0
        updateFeed(emptyList(), singleColumnFeed.resetForRefresh()) {
            it.copy(
                refreshing = false,
                loadingMore = false,
                error = null,
                loadMoreError = null,
                hasMore = true,
                requiresLogin = false,
            )
        }
        startRefresh(force = true, holdMinDuration = false)
    }

    private fun startRefresh(force: Boolean, holdMinDuration: Boolean) {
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
                    requiresLogin = false,
                )
            }
            val targetInApp = mutableState.value.inAppRecommendEnabled
            val batchResult = coroutineScope {
                val minDurationGate = if (holdMinDuration && minRefreshDurationMs > 0L) {
                    async { delay(minRefreshDurationMs) }
                } else {
                    null
                }
                val result = runCatching {
                    refreshWithModeAction?.invoke(force, targetInApp) ?: refreshAction(force)
                }
                if (result.exceptionOrNull() is CancellationException) {
                    throw result.exceptionOrNull() as CancellationException
                }
                minDurationGate?.await()
                result
            }
            ensureActive()
            batchResult.onSuccess { batch ->
                val current = mutableState.value
                val needLogin = !current.inAppRecommendEnabled && batch.requiresLogin
                val nextItems = when {
                    needLogin -> emptyList()
                    force -> batch.items
                    else -> merge(current.items, batch.items)
                }
                val nextFeed = when {
                    needLogin -> singleColumnFeed.resetForRefresh()
                    force || current.items.isEmpty() -> singleColumnFeed.resetForRefresh().append(nextItems)
                    else -> singleColumnFeed.append(newItemsOnly(current.items, batch.items))
                }
                updateFeed(nextItems, nextFeed) {
                    it.copy(
                        refreshing = false,
                        loadingMore = false,
                        initialized = true,
                        hasMore = if (needLogin) false else batch.hasMore,
                        requiresLogin = needLogin,
                        error = null,
                        loadMoreError = null,
                        refreshGeneration = if (force) it.refreshGeneration + 1 else it.refreshGeneration,
                    )
                }
            }.onFailure { error ->
                mutableState.update {
                    it.copy(
                        refreshing = false,
                        loadingMore = false,
                        initialized = true,
                        requiresLogin = false,
                        error = error.message ?: "发现页加载失败",
                    )
                }
            }
        }
    }

    fun loadMore(forceRetry: Boolean = false) {
        if (!modeReady) return
        val current = mutableState.value
        if (current.loadingMore || current.refreshing || current.requiresLogin) return
        if (!current.hasMore && !forceRetry) return
        if (current.loadMoreError != null && !forceRetry) return

        val targetInApp = current.inAppRecommendEnabled
        loadMoreJob = viewModelScope.launch {
            mutableState.update { it.copy(loadingMore = true, loadMoreError = null) }
            try {
                val batch = loadMoreWithModeAction?.invoke(targetInApp) ?: loadMoreAction()
                ensureActive()
                if (batch.requiresLogin && !mutableState.value.inAppRecommendEnabled) {
                    updateFeed(emptyList(), singleColumnFeed.resetForRefresh()) {
                        it.copy(
                            loadingMore = false,
                            loadMoreError = null,
                            hasMore = false,
                            requiresLogin = true,
                        )
                    }
                    return@launch
                }
                val stateNow = mutableState.value
                val appended = newItemsOnly(stateNow.items, batch.items)
                val nextFeed = if (appended.isNotEmpty()) {
                    consecutiveEmptyLoads = 0
                    singleColumnFeed.append(appended)
                } else {
                    consecutiveEmptyLoads++
                    singleColumnFeed
                }
                updateFeed(if (appended.isEmpty()) stateNow.items else stateNow.items + appended, nextFeed) {
                    it.copy(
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

    fun markInterested(item: DiscoverFeedItem) {
        if (item.candidate.bvid.isBlank()) return
        interestedAction?.let { action -> viewModelScope.launch { runCatching { action(item) } } }
    }

    fun markNotInterested(item: DiscoverFeedItem) {
        val bvid = item.candidate.bvid
        if (bvid.isBlank()) return
        val filter: (DiscoverFeedItem) -> Boolean = { it.candidate.bvid == bvid }
        updateFeed(mutableState.value.items.filterNot(filter), singleColumnFeed.removeWhere(filter))
        notInterestedAction?.let { action -> viewModelScope.launch { runCatching { action(item) } } }
    }

    fun blockCreator(creatorId: Long, creatorName: String) {
        if (creatorId <= 0L) return
        val filter: (DiscoverFeedItem) -> Boolean = { it.candidate.creatorId == creatorId }
        updateFeed(mutableState.value.items.filterNot(filter), singleColumnFeed.removeWhere(filter))
        blockCreatorAction?.let { action -> viewModelScope.launch { runCatching { action(creatorId, creatorName) } } }
    }

    private fun updateFeed(
        items: List<DiscoverFeedItem>,
        feed: DiscoverSingleColumnFeedState,
        transform: (DiscoverUiState) -> DiscoverUiState = { it },
    ) {
        singleColumnFeed = feed
        mutableState.update { transform(it).copy(items = items, singleColumnEntries = feed.entries) }
    }

    private fun newItemsOnly(
        current: List<DiscoverFeedItem>,
        incoming: List<DiscoverFeedItem>,
    ): List<DiscoverFeedItem> {
        if (incoming.isEmpty()) return emptyList()
        val seen = current.mapTo(HashSet()) { it.candidate.bvid }
        return incoming.filter { it.candidate.bvid !in seen }
    }

    private fun merge(
        current: List<DiscoverFeedItem>,
        incoming: List<DiscoverFeedItem>,
    ): List<DiscoverFeedItem> {
        val appended = newItemsOnly(current, incoming)
        return if (appended.isEmpty()) current else current + appended
    }

    private companion object {
        const val MAX_EMPTY_LOAD_RETRIES = 2
        const val DEFAULT_MIN_REFRESH_DURATION_MS = 1_500L
    }
}
