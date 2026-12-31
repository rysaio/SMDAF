package com.smdaf.app.feature.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smdaf.app.data.library.FavoriteFoldersRepository
import com.smdaf.app.domain.BilibiliFavoriteFolder
import com.smdaf.app.domain.FavoriteFolderSortOrder
import com.smdaf.app.domain.FavoriteResourceItem
import com.smdaf.app.domain.FavoriteResourcesPage
import com.smdaf.app.domain.PlaybackPlaylist
import com.smdaf.app.domain.PlaylistItem
import com.smdaf.app.domain.PlaylistSourceType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class FavoriteFolderDetailUiState(
    val folderId: Long,
    val title: String,
    val intro: String = "",
    val creatorName: String = "",
    val isCollected: Boolean = false,
    val isSeason: Boolean = false,
    val totalCount: Int = 0,
    val items: List<FavoriteResourceItem> = emptyList(),
    val loading: Boolean = true,
    val refreshing: Boolean = false,
    val loadingMore: Boolean = false,
    val hasMore: Boolean = false,
    val error: String? = null,
    val loadMoreError: String? = null,
    val sortOrder: FavoriteFolderSortOrder = FavoriteFolderSortOrder.MTIME,
    val searchActive: Boolean = false,
    val searchQuery: String = "",
    val batchMode: Boolean = false,
    val selectedKeys: Set<String> = emptySet(),
    val batchActionInFlight: Boolean = false,
    val batchError: String? = null,
    val targetFolders: List<BilibiliFavoriteFolder> = emptyList(),
    val targetFoldersLoading: Boolean = false,
    val targetFoldersError: String? = null,
) {
    val canManage: Boolean
        get() = !isCollected && !isSeason

    val canCustomSort: Boolean
        get() = canManage && sortOrder == FavoriteFolderSortOrder.MTIME && searchQuery.isBlank()

    val canDragInBatch: Boolean
        get() = batchMode && canCustomSort && !batchActionInFlight && !loading && !refreshing

    val allSelected: Boolean
        get() = items.isNotEmpty() && items.all { favoriteItemStableKey(it) in selectedKeys }

    val selectedCount: Int
        get() = selectedKeys.size
}

internal fun favoriteItemStableKey(item: FavoriteResourceItem): String =
    "${item.id}:${item.type}:${item.bvid}"

/**
 * 基于最长公共子序列（LCS）计算从 [baseline] 到 [target] 的最小 B 站排序操作序列（`prevId:prevType:curId:curType`）：
 * 仅依据提交时的终态有效列表生成指令，彻底规避同会话内先拖动再删除/移出产生的失效资源 ID，且自动跳过 `id <= 0L` 的无效前驱。
 */
internal fun computeFavoriteResourceSortTokens(
    baseline: List<FavoriteResourceItem>,
    target: List<FavoriteResourceItem>,
): List<String> {
    val base = baseline.filter { it.id > 0L }
    val goal = target.filter { it.id > 0L }
    if (base.size <= 1 || goal.size <= 1) return emptyList()
    val baseIds = base.map { it.id to it.type }
    val goalIds = goal.map { it.id to it.type }
    if (baseIds == goalIds) return emptyList()

    val n = baseIds.size
    val m = goalIds.size
    val dp = Array(n + 1) { IntArray(m + 1) }
    for (i in n - 1 downTo 0) {
        for (j in m - 1 downTo 0) {
            dp[i][j] = if (baseIds[i] == goalIds[j]) {
                dp[i + 1][j + 1] + 1
            } else {
                maxOf(dp[i + 1][j], dp[i][j + 1])
            }
        }
    }
    val inLcs = BooleanArray(m)
    var i = 0
    var j = 0
    while (i < n && j < m) {
        when {
            baseIds[i] == goalIds[j] -> {
                inLcs[j] = true
                i++
                j++
            }
            dp[i + 1][j] >= dp[i][j + 1] -> i++
            else -> j++
        }
    }

    val tokens = ArrayList<String>()
    for (idx in goal.indices) {
        if (inLcs[idx]) continue
        val item = goal[idx]
        val prev = goal.getOrNull(idx - 1)
        val prevSpec = if (prev == null) "0:0" else "${prev.id}:${prev.type}"
        tokens.add("$prevSpec:${item.id}:${item.type}")
    }
    return tokens
}

internal interface FavoriteFolderGateway {
    fun cachedFolder(isCollected: Boolean, isSeason: Boolean, folderId: Long): BilibiliFavoriteFolder? = null

    suspend fun loadResources(
        folderId: Long,
        isSeason: Boolean,
        isCollected: Boolean,
        page: Int,
        pageSize: Int,
        keyword: String,
        order: FavoriteFolderSortOrder,
    ): FavoriteResourcesPage

    suspend fun loadTargetCreatedFolders(): List<BilibiliFavoriteFolder> = emptyList()
    suspend fun sortResources(mediaId: Long, sortSpec: String) {}
    suspend fun removeResources(mediaId: Long, resources: List<Pair<Long, Int>>) {}
    suspend fun copyOrMoveResources(
        srcMediaId: Long,
        tarMediaId: Long,
        resources: List<Pair<Long, Int>>,
        move: Boolean,
    ) {}
}

private class RepositoryFavoriteFolderGateway(
    private val repository: FavoriteFoldersRepository,
) : FavoriteFolderGateway {
    override fun cachedFolder(isCollected: Boolean, isSeason: Boolean, folderId: Long): BilibiliFavoriteFolder? =
        repository.cachedFolder(isCollected = isCollected, isSeason = isSeason, folderId = folderId)

    override suspend fun loadResources(
        folderId: Long,
        isSeason: Boolean,
        isCollected: Boolean,
        page: Int,
        pageSize: Int,
        keyword: String,
        order: FavoriteFolderSortOrder,
    ): FavoriteResourcesPage = repository.loadResources(
        folderId = folderId,
        isSeason = isSeason,
        isCollected = isCollected,
        page = page,
        pageSize = pageSize,
        keyword = keyword,
        order = order,
    )

    override suspend fun loadTargetCreatedFolders(): List<BilibiliFavoriteFolder> =
        repository.loadTargetCreatedFolders()

    override suspend fun sortResources(mediaId: Long, sortSpec: String) =
        repository.sortResources(mediaId = mediaId, sortSpec = sortSpec)

    override suspend fun removeResources(mediaId: Long, resources: List<Pair<Long, Int>>) =
        repository.removeResources(mediaId = mediaId, resources = resources)

    override suspend fun copyOrMoveResources(
        srcMediaId: Long,
        tarMediaId: Long,
        resources: List<Pair<Long, Int>>,
        move: Boolean,
    ) = repository.copyOrMoveResources(
        srcMediaId = srcMediaId,
        tarMediaId = tarMediaId,
        resources = resources,
        move = move,
    )
}

class FavoriteFolderViewModel internal constructor(
    folderId: Long,
    initialTitle: String,
    initialCreatorName: String = "",
    isCollected: Boolean = false,
    isSeason: Boolean = false,
    private val gateway: FavoriteFolderGateway,
) : ViewModel() {
    constructor(
        folderId: Long,
        initialTitle: String,
        initialCreatorName: String,
        isCollected: Boolean,
        isSeason: Boolean,
        favoriteFolders: FavoriteFoldersRepository,
    ) : this(
        folderId = folderId,
        initialTitle = initialTitle,
        initialCreatorName = initialCreatorName,
        isCollected = isCollected,
        isSeason = isSeason,
        gateway = RepositoryFavoriteFolderGateway(favoriteFolders),
    )

    private val cachedMeta = gateway.cachedFolder(isCollected = isCollected, isSeason = isSeason, folderId = folderId)
    private val mutableState = MutableStateFlow(
        FavoriteFolderDetailUiState(
            folderId = folderId,
            title = initialTitle.ifBlank { cachedMeta?.title.orEmpty() }.ifBlank { "收藏夹" },
            intro = cachedMeta?.intro.orEmpty(),
            creatorName = initialCreatorName.ifBlank { cachedMeta?.creatorName.orEmpty() },
            isCollected = isCollected,
            isSeason = isSeason,
            totalCount = cachedMeta?.mediaCount ?: 0,
        ),
    )
    val state: StateFlow<FavoriteFolderDetailUiState> = mutableState.asStateFlow()

    private var loadJob: Job? = null
    private var submitJob: Job? = null
    private var nextPage = 1
    private var baselineItemsForSort: List<FavoriteResourceItem> = emptyList()
    private var awaitingReloadAfterSortSubmit = false

    private var cachedItemsBeforeEdit: List<FavoriteResourceItem> = emptyList()
    private var cachedTotalBeforeEdit: Int = cachedMeta?.mediaCount ?: 0
    private var cachedHasMoreBeforeEdit: Boolean = false
    private var cachedNextPageBeforeEdit: Int = 1
    private var cachedSortOrderBeforeEdit: FavoriteFolderSortOrder = FavoriteFolderSortOrder.MTIME
    private var cachedSearchQueryBeforeEdit: String = ""
    private var cachedSearchActiveBeforeEdit: Boolean = false

    init {
        refresh()
    }

    fun refresh(silentError: Boolean = false) {
        loadPage(reset = true, silentError = silentError)
    }

    fun loadMore() {
        val current = mutableState.value
        if (loadJob?.isActive == true ||
            current.loading ||
            current.refreshing ||
            current.loadingMore ||
            current.batchActionInFlight ||
            !current.hasMore
        ) {
            return
        }
        loadPage(reset = false, silentError = false)
    }

    private suspend fun fetchResourcesPage(
        page: Int,
        keyword: String = mutableState.value.searchQuery,
        order: FavoriteFolderSortOrder = mutableState.value.sortOrder,
    ): FavoriteResourcesPage {
        val current = mutableState.value
        return gateway.loadResources(
            folderId = current.folderId,
            isSeason = current.isSeason,
            isCollected = current.isCollected,
            page = page,
            pageSize = PAGE_SIZE,
            keyword = keyword,
            order = order,
        )
    }

    private fun applyFreshFirstPage(
        state: FavoriteFolderDetailUiState,
        page: FavoriteResourcesPage,
    ): FavoriteFolderDetailUiState {
        val merged = page.items.distinctBy(::favoriteItemStableKey)
        val validKeys = merged.mapTo(HashSet(), ::favoriteItemStableKey)
        val folderInfo = page.folder
        val resolvedTotal = folderInfo?.mediaCount?.takeIf { it > 0 || state.searchQuery.isBlank() }
            ?: state.totalCount.coerceAtLeast(merged.size)
        val hasMore = page.hasMore && page.items.isNotEmpty()
        nextPage = 2
        if (state.batchMode) {
            baselineItemsForSort = merged
        } else {
            cachedItemsBeforeEdit = merged
            cachedTotalBeforeEdit = resolvedTotal
            cachedHasMoreBeforeEdit = hasMore
            cachedNextPageBeforeEdit = nextPage
        }
        return state.copy(
            title = folderInfo?.title?.takeIf { it.isNotBlank() } ?: state.title,
            intro = folderInfo?.intro?.takeIf { it.isNotBlank() } ?: state.intro,
            creatorName = folderInfo?.creatorName?.takeIf { it.isNotBlank() } ?: state.creatorName,
            totalCount = resolvedTotal,
            items = merged,
            selectedKeys = state.selectedKeys.intersect(validKeys),
            loading = false,
            refreshing = false,
            loadingMore = false,
            hasMore = hasMore,
            error = null,
            loadMoreError = null,
        )
    }

    private fun loadPage(reset: Boolean, silentError: Boolean) {
        val current = mutableState.value
        if (reset) {
            loadJob?.cancel()
        } else if (loadJob?.isActive == true) {
            return
        }
        val targetPage = if (reset) 1 else nextPage
        val hasExisting = current.items.isNotEmpty()
        loadJob = viewModelScope.launch {
            mutableState.update {
                if (reset) {
                    it.copy(
                        loading = !hasExisting,
                        refreshing = hasExisting,
                        loadingMore = false,
                        error = if (silentError) it.error else null,
                        loadMoreError = null,
                        batchError = if (it.batchMode) it.batchError else null,
                    )
                } else {
                    it.copy(loadingMore = true, loadMoreError = null)
                }
            }
            try {
                val page = fetchResourcesPage(page = targetPage)
                mutableState.update { state ->
                    if (reset) {
                        applyFreshFirstPage(state, page)
                    } else {
                        nextPage = targetPage + 1
                        val existingKeys = state.items.mapTo(HashSet(), ::favoriteItemStableKey)
                        val appended = page.items.distinctBy(::favoriteItemStableKey)
                            .filterNot { favoriteItemStableKey(it) in existingKeys }
                        val merged = state.items + appended
                        val hasMore = page.hasMore && page.items.isNotEmpty()
                        if (state.batchMode) {
                            baselineItemsForSort = baselineItemsForSort + appended
                        } else {
                            cachedItemsBeforeEdit = merged
                            cachedHasMoreBeforeEdit = hasMore
                            cachedNextPageBeforeEdit = nextPage
                        }
                        state.copy(
                            items = merged,
                            loading = false,
                            refreshing = false,
                            loadingMore = false,
                            hasMore = hasMore,
                            loadMoreError = null,
                        )
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                mutableState.update {
                    if (reset) {
                        it.copy(
                            loading = false,
                            refreshing = false,
                            loadingMore = false,
                            error = if (silentError) null else (error.message ?: "加载失败"),
                        )
                    } else {
                        it.copy(
                            loadingMore = false,
                            loadMoreError = error.message ?: "加载更多失败",
                        )
                    }
                }
            }
        }
    }

    fun openSearch() {
        mutableState.update { it.copy(searchActive = true, batchError = null) }
    }

    fun closeSearch() {
        val hadQuery = mutableState.value.searchQuery.isNotBlank()
        mutableState.update { it.copy(searchActive = false, searchQuery = "", batchError = null) }
        if (hadQuery) refresh()
    }

    fun updateSearchQuery(query: String) {
        mutableState.update { it.copy(searchQuery = query) }
    }

    fun submitSearch() {
        refresh()
    }

    fun cycleSortOrder() {
        val current = mutableState.value
        if (current.isSeason) return
        val entries = FavoriteFolderSortOrder.entries
        val next = entries[(entries.indexOf(current.sortOrder) + 1) % entries.size]
        mutableState.update { it.copy(sortOrder = next, batchError = null) }
        refresh()
    }

    fun enterBatchMode() {
        val current = mutableState.value
        if (!current.canManage || current.batchActionInFlight) return
        loadJob?.cancel()
        val needsResetOrder = current.sortOrder != FavoriteFolderSortOrder.MTIME || current.searchQuery.isNotBlank()
        cachedItemsBeforeEdit = current.items
        cachedTotalBeforeEdit = current.totalCount
        cachedHasMoreBeforeEdit = current.hasMore
        cachedNextPageBeforeEdit = nextPage
        cachedSortOrderBeforeEdit = current.sortOrder
        cachedSearchQueryBeforeEdit = current.searchQuery
        cachedSearchActiveBeforeEdit = current.searchActive
        baselineItemsForSort = if (needsResetOrder) emptyList() else current.items
        awaitingReloadAfterSortSubmit = false
        mutableState.update {
            it.copy(
                batchMode = true,
                searchActive = false,
                searchQuery = "",
                sortOrder = FavoriteFolderSortOrder.MTIME,
                items = if (needsResetOrder) emptyList() else it.items,
                loading = if (needsResetOrder) true else it.loading,
                selectedKeys = emptySet(),
                error = null,
                loadMoreError = null,
                batchError = null,
            )
        }
        if (needsResetOrder) refresh()
    }

    fun toggleSelection(item: FavoriteResourceItem) {
        if (mutableState.value.batchActionInFlight) return
        val key = favoriteItemStableKey(item)
        mutableState.update { state ->
            val next = if (key in state.selectedKeys) state.selectedKeys - key else state.selectedKeys + key
            state.copy(selectedKeys = next, batchError = null)
        }
    }

    fun toggleSelectAll() {
        if (mutableState.value.batchActionInFlight) return
        mutableState.update { state ->
            val next = if (state.allSelected) {
                emptySet()
            } else {
                state.items.mapTo(LinkedHashSet(), ::favoriteItemStableKey)
            }
            state.copy(selectedKeys = next, batchError = null)
        }
    }

    fun moveItemInBatch(fromIndex: Int, toIndex: Int) {
        val current = mutableState.value
        if (!current.canDragInBatch) return
        val list = current.items.toMutableList()
        if (fromIndex !in list.indices || toIndex !in list.indices || fromIndex == toIndex) return
        val moved = list.removeAt(fromIndex)
        list.add(toIndex, moved)
        mutableState.update { it.copy(items = list, batchError = null) }
    }

    fun finishBatchMode() {
        val current = mutableState.value
        if (!current.batchMode || current.batchActionInFlight || current.loading || current.refreshing) return
        loadJob?.cancel()
        val pendingTokens = computeFavoriteResourceSortTokens(baselineItemsForSort, current.items)
        if (pendingTokens.isEmpty() && !awaitingReloadAfterSortSubmit) {
            mutableState.update { it.copy(batchMode = false, selectedKeys = emptySet(), batchError = null) }
            return
        }
        submitJob?.cancel()
        submitJob = viewModelScope.launch {
            mutableState.update { it.copy(batchActionInFlight = true, batchError = null) }
            try {
                if (pendingTokens.isNotEmpty()) {
                    gateway.sortResources(current.folderId, pendingTokens.joinToString(","))
                    baselineItemsForSort = current.items
                    awaitingReloadAfterSortSubmit = true
                }
                val latestPage = fetchResourcesPage(page = 1, keyword = "", order = FavoriteFolderSortOrder.MTIME)
                awaitingReloadAfterSortSubmit = false
                mutableState.update { state ->
                    applyFreshFirstPage(state.copy(batchMode = false), latestPage).copy(
                        batchActionInFlight = false,
                        selectedKeys = emptySet(),
                        batchError = null,
                    )
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                mutableState.update {
                    it.copy(
                        batchActionInFlight = false,
                        batchError = "保存失败",
                    )
                }
            }
        }
    }

    fun cancelBatchMode() {
        submitJob?.cancel()
        loadJob?.cancel()
        val current = mutableState.value
        val hadPendingOrError = computeFavoriteResourceSortTokens(baselineItemsForSort, current.items).isNotEmpty() ||
            awaitingReloadAfterSortSubmit ||
            current.batchError != null
        awaitingReloadAfterSortSubmit = false
        baselineItemsForSort = emptyList()
        nextPage = cachedNextPageBeforeEdit
        mutableState.update { state ->
            state.copy(
                items = cachedItemsBeforeEdit,
                totalCount = cachedTotalBeforeEdit,
                hasMore = cachedHasMoreBeforeEdit,
                sortOrder = cachedSortOrderBeforeEdit,
                searchQuery = cachedSearchQueryBeforeEdit,
                searchActive = cachedSearchActiveBeforeEdit,
                loading = false,
                refreshing = false,
                loadingMore = false,
                batchMode = false,
                batchActionInFlight = false,
                selectedKeys = emptySet(),
                error = null,
                loadMoreError = null,
                batchError = null,
            )
        }
        if (hadPendingOrError) {
            loadPage(reset = true, silentError = true)
        }
    }

    fun removeSingleItem(item: FavoriteResourceItem) {
        val current = mutableState.value
        if (!current.canManage || current.batchActionInFlight || item.id <= 0L) return
        viewModelScope.launch {
            mutableState.update { it.copy(batchActionInFlight = true, batchError = null) }
            try {
                gateway.removeResources(current.folderId, listOf(item.id to item.type))
                val key = favoriteItemStableKey(item)
                mutableState.update { state ->
                    val remaining = state.items.filterNot { favoriteItemStableKey(it) == key }
                    val nextTotal = (state.totalCount - 1).coerceAtLeast(0)
                    cachedItemsBeforeEdit = cachedItemsBeforeEdit.filterNot { favoriteItemStableKey(it) == key }
                    cachedTotalBeforeEdit = nextTotal
                    state.copy(
                        items = remaining,
                        totalCount = nextTotal,
                        selectedKeys = state.selectedKeys - key,
                        batchActionInFlight = false,
                    )
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                mutableState.update {
                    it.copy(batchActionInFlight = false, batchError = "删除失败")
                }
            }
        }
    }

    fun batchRemoveSelected() {
        val current = mutableState.value
        if (!current.canManage || current.batchActionInFlight) return
        val targets = current.items.filter { favoriteItemStableKey(it) in current.selectedKeys && it.id > 0L }
        if (targets.isEmpty()) return
        loadJob?.cancel()
        viewModelScope.launch {
            mutableState.update { it.copy(batchActionInFlight = true, batchError = null) }
            try {
                gateway.removeResources(current.folderId, targets.map { it.id to it.type })
                val removedKeys = targets.mapTo(HashSet(), ::favoriteItemStableKey)
                mutableState.update { state ->
                    val remaining = state.items.filterNot { favoriteItemStableKey(it) in removedKeys }
                    val nextTotal = (state.totalCount - targets.size).coerceAtLeast(0)
                    baselineItemsForSort = baselineItemsForSort.filterNot { favoriteItemStableKey(it) in removedKeys }
                    cachedItemsBeforeEdit = cachedItemsBeforeEdit.filterNot { favoriteItemStableKey(it) in removedKeys }
                    cachedTotalBeforeEdit = nextTotal
                    state.copy(
                        items = remaining,
                        totalCount = nextTotal,
                        selectedKeys = emptySet(),
                        batchActionInFlight = false,
                    )
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                mutableState.update {
                    it.copy(batchActionInFlight = false, batchError = "删除失败")
                }
            }
        }
    }

    fun ensureTargetFoldersLoaded(force: Boolean = false) {
        val current = mutableState.value
        if (current.targetFoldersLoading || (!force && current.targetFolders.isNotEmpty())) return
        viewModelScope.launch {
            mutableState.update { it.copy(targetFoldersLoading = true, targetFoldersError = null) }
            try {
                val loaded = gateway.loadTargetCreatedFolders()
                mutableState.update {
                    it.copy(
                        targetFolders = loaded.filter { folder -> folder.id != current.folderId },
                        targetFoldersLoading = false,
                        targetFoldersError = null,
                    )
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                mutableState.update {
                    it.copy(
                        targetFoldersLoading = false,
                        targetFoldersError = error.message ?: "目标收藏夹加载失败",
                    )
                }
            }
        }
    }

    fun batchCopyOrMoveSelected(targetFolder: BilibiliFavoriteFolder, move: Boolean) {
        val current = mutableState.value
        if (!current.canManage || current.batchActionInFlight) return
        val targets = current.items.filter { favoriteItemStableKey(it) in current.selectedKeys && it.id > 0L }
        if (targets.isEmpty()) return
        loadJob?.cancel()
        viewModelScope.launch {
            mutableState.update { it.copy(batchActionInFlight = true, batchError = null) }
            try {
                gateway.copyOrMoveResources(
                    srcMediaId = current.folderId,
                    tarMediaId = targetFolder.id,
                    resources = targets.map { it.id to it.type },
                    move = move,
                )
                val movedKeys = if (move) targets.mapTo(HashSet(), ::favoriteItemStableKey) else emptySet()
                mutableState.update { state ->
                    val remaining = if (move) {
                        state.items.filterNot { favoriteItemStableKey(it) in movedKeys }
                    } else {
                        state.items
                    }
                    val nextTotal = if (move) (state.totalCount - targets.size).coerceAtLeast(0) else state.totalCount
                    if (move) {
                        baselineItemsForSort = baselineItemsForSort.filterNot { favoriteItemStableKey(it) in movedKeys }
                        cachedItemsBeforeEdit = cachedItemsBeforeEdit.filterNot { favoriteItemStableKey(it) in movedKeys }
                        cachedTotalBeforeEdit = nextTotal
                    }
                    state.copy(
                        items = remaining,
                        totalCount = nextTotal,
                        selectedKeys = emptySet(),
                        batchActionInFlight = false,
                    )
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                mutableState.update {
                    it.copy(
                        batchActionInFlight = false,
                        batchError = if (move) "移动失败" else "复制失败",
                    )
                }
            }
        }
    }

    fun clearBatchError() {
        mutableState.update { it.copy(batchError = null) }
    }

    fun buildPlaylist(startBvid: String? = null): PlaybackPlaylist? {
        val current = mutableState.value
        val playable = current.items.filter { !it.isInvalid && it.bvid.isNotBlank() }
        if (playable.isEmpty()) return null
        val playlistItems = playable.map { item ->
            PlaylistItem(
                bvid = item.bvid,
                title = item.title,
                creatorName = item.creatorName,
                creatorId = item.creatorId,
                coverUrl = item.coverUrl,
                durationText = item.durationText,
                publishedAtEpochSeconds = item.publishedAtEpochSeconds,
                viewCount = item.viewCount,
            )
        }
        val base = PlaybackPlaylist(
            id = "fav-${if (current.isSeason) "season" else "folder"}-${current.folderId}",
            title = current.title,
            subtitle = current.creatorName,
            sourceType = PlaylistSourceType.FAVORITE_FOLDER,
            items = playlistItems,
            reverseOrder = false,
        )
        return if (startBvid != null) base.jumpTo(startBvid) else base
    }

    private companion object {
        const val PAGE_SIZE = 20
    }
}
