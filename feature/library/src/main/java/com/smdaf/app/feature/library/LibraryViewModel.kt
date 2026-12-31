package com.smdaf.app.feature.library

import android.os.Bundle
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.asLiveData
import androidx.lifecycle.viewModelScope
import com.smdaf.app.data.bilibili.BilibiliApi
import com.smdaf.app.data.bilibili.LoginRequiredException
import com.smdaf.app.data.bilibili.NavData
import com.smdaf.app.data.library.FavoriteFoldersOverview
import com.smdaf.app.data.library.FavoriteFoldersRepository
import com.smdaf.app.data.library.LibraryStore
import com.smdaf.app.data.library.favoriteFolderStableKey
import com.smdaf.app.domain.BilibiliFavoriteFolder
import com.smdaf.app.domain.LibraryVideo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

enum class FavoriteFolderTab(val label: String) {
    CREATED("我创建的"),
    COLLECTED("我收藏的"),
}

data class LibraryUiState(
    val history: List<LibraryVideo> = emptyList(),
    val loggedIn: Boolean = false,
    val currentUserMid: Long = 0L,
    val accountName: String = "",
    val accountAvatar: String = "",
    val createdFolders: List<BilibiliFavoriteFolder> = emptyList(),
    val collectedFolders: List<BilibiliFavoriteFolder> = emptyList(),
    val collectedFoldersError: String? = null,
    val favoriteFoldersLoading: Boolean = false,
    val favoriteFoldersRefreshing: Boolean = false,
    val favoriteFoldersLoaded: Boolean = false,
    val favoriteFoldersError: String? = null,
    val activeFolderTab: FavoriteFolderTab = FavoriteFolderTab.CREATED,
    val folderSortMode: Boolean = false,
    val folderSortSubmitting: Boolean = false,
    val folderSortError: String? = null,
) {
    val previewCreatedFolders: List<BilibiliFavoriteFolder>
        get() = createdFolders.take(MINE_PREVIEW_CREATED_LIMIT)

    val previewCollectedFolders: List<BilibiliFavoriteFolder>
        get() = collectedFolders.take(MINE_PREVIEW_COLLECTED_LIMIT)

    val hasCollectedFolders: Boolean
        get() = collectedFolders.isNotEmpty()

    val canSortCreatedFolders: Boolean
        get() = createdFolders.size > 1

    fun pinTargetIndexForCreated(): Int {
        val defaultPinned = createdFolders.firstOrNull()?.let { !it.isCollected && it.isDefault } == true
        return if (defaultPinned) 1 else 0
    }

    fun canPinCreatedFolder(folder: BilibiliFavoriteFolder): Boolean {
        if (folder.isCollected || folder.isDefault) return false
        val idx = createdFolders.indexOfFirst { favoriteFolderStableKey(it) == favoriteFolderStableKey(folder) }
        return idx > pinTargetIndexForCreated()
    }

    companion object {
        const val MINE_PREVIEW_CREATED_LIMIT = 4
        const val MINE_PREVIEW_COLLECTED_LIMIT = 3
    }
}

internal interface LibraryGateway {
    val history: Flow<List<LibraryVideo>>
    val sessionCleared: Flow<Unit>
    val folderMutations: Flow<Unit> get() = emptyFlow()

    suspend fun removeHistory(bvid: String)
    suspend fun clearHistory()
    suspend fun loadAccount(): NavData = NavData(isLogin = false)
    suspend fun cachedAccount(): NavData? = null
    suspend fun loadFoldersOverview(mid: Long, clearCoverCache: Boolean): FavoriteFoldersOverview =
        FavoriteFoldersOverview(emptyList(), emptyList())
    fun cachedCoverPair(folder: BilibiliFavoriteFolder): Pair<String, String>? = null
    suspend fun loadFolderCoverPreview(folder: BilibiliFavoriteFolder): Pair<Pair<String, String>, Int>? = null
    suspend fun sortCreatedFolders(folderIds: List<Long>) {}
}

private class StoreLibraryGateway(
    private val store: LibraryStore,
    private val api: BilibiliApi,
    private val favoriteFolders: FavoriteFoldersRepository,
    override val sessionCleared: Flow<Unit>,
) : LibraryGateway {
    override val history: Flow<List<LibraryVideo>> = store.history
    override val folderMutations: Flow<Unit> = favoriteFolders.mutations
    override suspend fun removeHistory(bvid: String) = store.removeHistory(bvid)
    override suspend fun clearHistory() = store.clearHistory()
    override suspend fun loadAccount(): NavData = api.nav()
    override suspend fun cachedAccount(): NavData? = api.cachedAccount()
    override suspend fun loadFoldersOverview(mid: Long, clearCoverCache: Boolean): FavoriteFoldersOverview =
        favoriteFolders.loadFoldersOverview(mid = mid, clearCoverCache = clearCoverCache)
    override fun cachedCoverPair(folder: BilibiliFavoriteFolder): Pair<String, String>? =
        favoriteFolders.cachedCoverPair(folder)
    override suspend fun loadFolderCoverPreview(folder: BilibiliFavoriteFolder): Pair<Pair<String, String>, Int>? =
        favoriteFolders.loadFolderCoverPreview(folder)
    override suspend fun sortCreatedFolders(folderIds: List<Long>) =
        favoriteFolders.sortCreatedFolders(folderIds)
}

class LibraryViewModel internal constructor(
    private val gateway: LibraryGateway,
    savedState: SavedStateHandle,
) : ViewModel() {
    constructor(
        store: LibraryStore,
        api: BilibiliApi,
        favoriteFolders: FavoriteFoldersRepository,
        sessionCleared: Flow<Unit>,
        savedState: SavedStateHandle,
    ) : this(StoreLibraryGateway(store, api, favoriteFolders, sessionCleared), savedState)

    private val savedFilters = savedState.get<Bundle>("libraryFilters")
    internal val initialState = LibraryUiState(
        activeFolderTab = savedFilters?.getString("folderTab")
            ?.let { raw -> FavoriteFolderTab.entries.firstOrNull { it.name == raw } }
            ?: FavoriteFolderTab.CREATED,
    )
    private val mutableState = MutableStateFlow(initialState)
    val state: StateFlow<LibraryUiState> = mutableState.asStateFlow()
    val libraryState = combine(state, gateway.history) { controls, history ->
        controls.copy(history = history)
    }.asLiveData()

    private var accountJob: Job? = null
    private var foldersJob: Job? = null
    private var coverEnrichJob: Job? = null
    private var orderSyncJob: Job? = null

    private var cachedCreatedBeforeSort: List<BilibiliFavoriteFolder> = emptyList()
    private var folderSortDirty: Boolean = false
    private var awaitingFolderReloadAfterSubmit: Boolean = false

    init {
        savedState.setSavedStateProvider("libraryFilters") {
            Bundle().apply {
                putString("folderTab", state.value.activeFolderTab.name)
            }
        }
        viewModelScope.launch {
            gateway.sessionCleared.collect {
                cancelAllFolderWork()
                cachedCreatedBeforeSort = emptyList()
                folderSortDirty = false
                awaitingFolderReloadAfterSubmit = false
                mutableState.update {
                    it.copy(
                        loggedIn = false,
                        currentUserMid = 0L,
                        accountName = "",
                        accountAvatar = "",
                        createdFolders = emptyList(),
                        collectedFolders = emptyList(),
                        collectedFoldersError = null,
                        favoriteFoldersLoading = false,
                        favoriteFoldersRefreshing = false,
                        favoriteFoldersLoaded = false,
                        favoriteFoldersError = null,
                        activeFolderTab = FavoriteFolderTab.CREATED,
                        folderSortMode = false,
                        folderSortSubmitting = false,
                        folderSortError = null,
                    )
                }
            }
        }
        viewModelScope.launch {
            gateway.folderMutations.collect {
                val current = mutableState.value
                if (current.loggedIn && current.currentUserMid > 0L && !current.folderSortMode && !current.folderSortSubmitting) {
                    loadFavoriteFolders(force = true, silentError = true)
                }
            }
        }
        refreshAccount()
    }

    private fun cancelAllFolderWork() {
        accountJob?.cancel()
        foldersJob?.cancel()
        coverEnrichJob?.cancel()
        orderSyncJob?.cancel()
    }

    fun refreshAccount() {
        if (accountJob?.isActive == true) return
        accountJob = viewModelScope.launch {
            gateway.cachedAccount()?.let(::showAccount)
            val nav = runCatching { gateway.loadAccount() }.getOrNull() ?: return@launch
            showAccount(nav)
        }
    }

    private fun showAccount(nav: NavData) {
        val mid = if (nav.isLogin) nav.mid else 0L
        val midChanged = mid != mutableState.value.currentUserMid
        if (midChanged) {
            foldersJob?.cancel()
            coverEnrichJob?.cancel()
            orderSyncJob?.cancel()
            cachedCreatedBeforeSort = emptyList()
            folderSortDirty = false
            awaitingFolderReloadAfterSubmit = false
        }
        mutableState.update { current ->
            current.copy(
                loggedIn = nav.isLogin,
                currentUserMid = mid,
                accountName = nav.uname,
                accountAvatar = nav.face,
                createdFolders = if (midChanged) emptyList() else current.createdFolders,
                collectedFolders = if (midChanged) emptyList() else current.collectedFolders,
                collectedFoldersError = if (midChanged) null else current.collectedFoldersError,
                favoriteFoldersLoaded = if (midChanged) false else current.favoriteFoldersLoaded,
                favoriteFoldersError = if (midChanged) null else current.favoriteFoldersError,
                activeFolderTab = if (midChanged) FavoriteFolderTab.CREATED else current.activeFolderTab,
                folderSortMode = if (midChanged) false else current.folderSortMode,
                folderSortSubmitting = if (midChanged) false else current.folderSortSubmitting,
                folderSortError = if (midChanged) null else current.folderSortError,
            )
        }
        if (nav.isLogin && mid > 0L && (midChanged || (!mutableState.value.favoriteFoldersLoaded && foldersJob?.isActive != true))) {
            loadFavoriteFolders(force = false)
        }
    }

    fun loadFavoriteFolders(force: Boolean = false, silentError: Boolean = false) {
        val current = mutableState.value
        val mid = current.currentUserMid
        if (!current.loggedIn || mid <= 0L) return
        if (current.folderSortMode || current.folderSortSubmitting) return
        if (!force && (foldersJob?.isActive == true || current.favoriteFoldersLoaded)) return
        foldersJob?.cancel()
        coverEnrichJob?.cancel()

        val hasExisting = current.createdFolders.isNotEmpty() || current.collectedFolders.isNotEmpty()
        foldersJob = viewModelScope.launch {
            mutableState.update {
                it.copy(
                    favoriteFoldersLoading = !hasExisting,
                    favoriteFoldersRefreshing = hasExisting,
                    favoriteFoldersError = if (silentError) it.favoriteFoldersError else null,
                    collectedFoldersError = if (silentError) it.collectedFoldersError else null,
                )
            }
            try {
                val overview = gateway.loadFoldersOverview(mid = mid, clearCoverCache = force && !silentError)
                cachedCreatedBeforeSort = overview.created
                mutableState.update { state ->
                    val nextTab = if (overview.collected.isEmpty() && overview.collectedError == null) {
                        FavoriteFolderTab.CREATED
                    } else {
                        state.activeFolderTab
                    }
                    state.copy(
                        createdFolders = overview.created,
                        collectedFolders = overview.collected,
                        collectedFoldersError = if (silentError) null else overview.collectedError,
                        activeFolderTab = nextTab,
                        favoriteFoldersLoading = false,
                        favoriteFoldersRefreshing = false,
                        favoriteFoldersLoaded = true,
                        favoriteFoldersError = null,
                    )
                }
                enrichFolderStackCovers(overview.created + overview.collected)
            } catch (error: CancellationException) {
                throw error
            } catch (error: LoginRequiredException) {
                mutableState.update {
                    it.copy(
                        favoriteFoldersLoading = false,
                        favoriteFoldersRefreshing = false,
                        favoriteFoldersError = if (silentError) null else (error.message ?: "请先登录后查看收藏夹"),
                    )
                }
            } catch (error: Exception) {
                mutableState.update {
                    it.copy(
                        favoriteFoldersLoading = false,
                        favoriteFoldersRefreshing = false,
                        favoriteFoldersError = if (silentError) null else (error.message ?: "收藏夹加载失败"),
                    )
                }
            }
        }
    }

    private fun enrichFolderStackCovers(folders: List<BilibiliFavoriteFolder>) {
        val targets = folders.filter { folder ->
            gateway.cachedCoverPair(folder) == null &&
                (folder.mediaCount >= 2 || (folder.mediaCount >= 1 && folder.coverUrl.isBlank()))
        }
        if (targets.isEmpty()) return
        coverEnrichJob?.cancel()
        coverEnrichJob = viewModelScope.launch {
            val gate = Semaphore(4)
            targets.map { folder ->
                async {
                    gate.withPermit {
                        val preview = gateway.loadFolderCoverPreview(folder) ?: return@withPermit
                        val (covers, count) = preview
                        val key = favoriteFolderStableKey(folder)
                        mutableState.update { state ->
                            fun List<BilibiliFavoriteFolder>.patch() = map { current ->
                                if (favoriteFolderStableKey(current) == key) {
                                    current.copy(
                                        coverUrl = covers.first.ifBlank { current.coverUrl },
                                        secondaryCoverUrl = covers.second,
                                        mediaCount = count.takeIf { it > 0 } ?: current.mediaCount,
                                    )
                                } else {
                                    current
                                }
                            }
                            val nextCreated = if (!folder.isCollected) state.createdFolders.patch() else state.createdFolders
                            val nextCollected = if (folder.isCollected) state.collectedFolders.patch() else state.collectedFolders
                            if (!state.folderSortMode && !folder.isCollected) {
                                cachedCreatedBeforeSort = nextCreated
                            }
                            state.copy(createdFolders = nextCreated, collectedFolders = nextCollected)
                        }
                    }
                }
            }.awaitAll()
        }
    }

    fun selectFolderTab(tab: FavoriteFolderTab) {
        if (mutableState.value.folderSortMode) return
        mutableState.update { it.copy(activeFolderTab = tab) }
    }

    fun beginFolderSort() {
        val current = mutableState.value
        if (!current.canSortCreatedFolders || current.folderSortSubmitting) return
        foldersJob?.cancel()
        cachedCreatedBeforeSort = current.createdFolders
        folderSortDirty = false
        awaitingFolderReloadAfterSubmit = false
        mutableState.update {
            it.copy(
                activeFolderTab = FavoriteFolderTab.CREATED,
                folderSortMode = true,
                folderSortSubmitting = false,
                folderSortError = null,
            )
        }
    }

    fun moveCreatedFolder(fromIndex: Int, toIndex: Int) {
        if (mutableState.value.folderSortSubmitting) return
        var movedAny = false
        mutableState.update { state ->
            val list = state.createdFolders.toMutableList()
            if (fromIndex !in list.indices || toIndex !in list.indices || fromIndex == toIndex) return@update state
            val targetMin = state.pinTargetIndexForCreated()
            if (fromIndex < targetMin || toIndex < targetMin) return@update state
            val moved = list.removeAt(fromIndex)
            list.add(toIndex, moved)
            movedAny = true
            state.copy(createdFolders = list, folderSortError = null)
        }
        if (movedAny) folderSortDirty = true
    }

    fun pinCreatedFolderNearTop(folder: BilibiliFavoriteFolder) {
        val current = mutableState.value
        if (current.folderSortSubmitting || !current.canPinCreatedFolder(folder)) return
        val fromIdx = current.createdFolders.indexOfFirst {
            favoriteFolderStableKey(it) == favoriteFolderStableKey(folder)
        }
        val targetIdx = current.pinTargetIndexForCreated()
        if (fromIdx <= targetIdx || targetIdx !in current.createdFolders.indices) return
        foldersJob?.cancel()
        cachedCreatedBeforeSort = current.createdFolders
        folderSortDirty = false
        awaitingFolderReloadAfterSubmit = false
        moveCreatedFolder(fromIdx, targetIdx)
        commitCreatedFolderOrder(exitSilentlyOnFailure = true)
    }

    fun commitCreatedFolderOrder(
        onCompleted: () -> Unit = {},
        exitSilentlyOnFailure: Boolean = false,
    ) {
        val current = mutableState.value
        if (current.folderSortSubmitting) return
        val mid = current.currentUserMid
        val created = current.createdFolders
        if (!folderSortDirty && !awaitingFolderReloadAfterSubmit) {
            mutableState.update { it.copy(folderSortMode = false, folderSortError = null) }
            onCompleted()
            return
        }
        if (created.size <= 1) {
            folderSortDirty = false
            awaitingFolderReloadAfterSubmit = false
            mutableState.update { it.copy(folderSortMode = false, folderSortError = null) }
            onCompleted()
            return
        }

        foldersJob?.cancel()
        coverEnrichJob?.cancel()
        orderSyncJob?.cancel()
        orderSyncJob = viewModelScope.launch {
            mutableState.update { it.copy(folderSortSubmitting = true, folderSortError = null) }
            try {
                if (folderSortDirty && current.loggedIn) {
                    gateway.sortCreatedFolders(created.map { it.id })
                    folderSortDirty = false
                    awaitingFolderReloadAfterSubmit = true
                }
                val overview = if (current.loggedIn && mid > 0L) {
                    gateway.loadFoldersOverview(mid = mid, clearCoverCache = false)
                } else {
                    FavoriteFoldersOverview(created = created, collected = current.collectedFolders)
                }
                cachedCreatedBeforeSort = overview.created
                awaitingFolderReloadAfterSubmit = false
                mutableState.update {
                    it.copy(
                        createdFolders = overview.created,
                        collectedFolders = overview.collected,
                        collectedFoldersError = overview.collectedError,
                        favoriteFoldersLoaded = true,
                        folderSortMode = false,
                        folderSortSubmitting = false,
                        folderSortError = null,
                    )
                }
                enrichFolderStackCovers(overview.created + overview.collected)
                onCompleted()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                if (exitSilentlyOnFailure) {
                    cancelFolderSort()
                } else {
                    mutableState.update {
                        it.copy(
                            folderSortSubmitting = false,
                            folderSortError = "保存失败",
                        )
                    }
                }
            }
        }
    }

    fun cancelFolderSort() {
        orderSyncJob?.cancel()
        val hadChangesOrFailure = folderSortDirty ||
            awaitingFolderReloadAfterSubmit ||
            mutableState.value.folderSortError != null
        val restored = cachedCreatedBeforeSort.ifEmpty { mutableState.value.createdFolders }
        folderSortDirty = false
        awaitingFolderReloadAfterSubmit = false
        mutableState.update {
            it.copy(
                createdFolders = restored,
                folderSortMode = false,
                folderSortSubmitting = false,
                folderSortError = null,
            )
        }
        if (hadChangesOrFailure && mutableState.value.loggedIn && mutableState.value.currentUserMid > 0L) {
            loadFavoriteFolders(force = true, silentError = true)
        }
    }

    fun removeHistory(bvid: String) {
        viewModelScope.launch { gateway.removeHistory(bvid) }
    }

    fun clearHistory() {
        viewModelScope.launch { gateway.clearHistory() }
    }
}
