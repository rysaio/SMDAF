package com.smdaf.app.feature.home

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smdaf.app.data.bilibili.NavData
import com.smdaf.app.data.feed.FollowingState
import com.smdaf.app.di.AppContainer
import com.smdaf.app.domain.AuthorCollectionSummary
import com.smdaf.app.domain.AuthorCollectionsPage
import com.smdaf.app.domain.AuthorProfile
import com.smdaf.app.domain.AuthorVideosPage
import com.smdaf.app.domain.FollowedCreator
import com.smdaf.app.domain.LibraryVideo
import com.smdaf.app.domain.PlaybackPlaylist
import com.smdaf.app.domain.PlaylistItem
import com.smdaf.app.domain.PlaylistSourceType
import com.smdaf.app.domain.SubscriptionVideo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 首页关注页单个 UP 主的列表项与分页状态。 */
@Immutable
data class FollowingAuthorSection(
    val mid: Long,
    val sectionKey: String,
    val creatorName: String,
    val creatorAvatar: String,
    val latestPublishedAtEpochSeconds: Long,
    val videos: List<SubscriptionVideo>,
    val initialLoading: Boolean = false,
    val loadingMore: Boolean = false,
    val hasMore: Boolean = true,
    val nextPage: Int = 1,
    val error: String? = null,
)

/** 选中 UP 主的单个视频条目，以及可选关联的 B 站原生合集/系列。 */
@Immutable
data class HomeVideoEntry(
    val video: SubscriptionVideo,
    val collection: AuthorCollectionSummary? = null,
    val collectionPreviewVideos: List<PlaylistItem> = emptyList(),
) {
    val playlistTransitionKey: String
        get() = collection?.let { HomeViewModel.transitionKey(video.bvid, it) }.orEmpty()
}

/** 展开成大封面纵向浏览的 B 站原生视频合集/系列状态。 */
@Immutable
data class ExpandedHomeCollection(
    val transitionKey: String,
    val authorMid: Long,
    val authorName: String,
    val authorAvatar: String,
    val collection: AuthorCollectionSummary,
    val anchorBvid: String,
    val videos: List<PlaylistItem>,
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val hasMore: Boolean = false,
    val nextPage: Int = 2,
    val error: String? = null,
)

internal data class AuthorSectionCursor(
    val firstPageLoaded: Boolean = false,
    val loadingMore: Boolean = false,
    val hasMore: Boolean = true,
    val nextPage: Int = 1,
    val error: String? = null,
)

@Immutable
data class HomeUiState(
    val checkingAccount: Boolean = true,
    val loggedIn: Boolean = false,
    val currentUserMid: Long = 0L,
    val accountName: String = "",
    val accountAvatar: String = "",
    val videos: List<SubscriptionVideo> = emptyList(),
    val followedCreators: List<FollowedCreator> = emptyList(),
    val authorSections: List<FollowingAuthorSection> = emptyList(),
    val selectedAuthorKey: String? = null,
    val selectedAuthorEntries: List<HomeVideoEntry> = emptyList(),
    val entriesByAuthorKey: Map<String, List<HomeVideoEntry>> = emptyMap(),
    val expandedCollection: ExpandedHomeCollection? = null,
    val refreshing: Boolean = false,
    val loadingMoreFollowing: Boolean = false,
    val followingHasMore: Boolean = false,
    val lastRefreshedEpochMillis: Long? = null,
    val error: String? = null,
) {
    val selectedAuthor: FollowingAuthorSection?
        get() = authorSections.firstOrNull { it.sectionKey == selectedAuthorKey }
            ?: authorSections.firstOrNull()
}

class HomeViewModel(
    private val readAccount: suspend () -> NavData,
    private val followingState: StateFlow<FollowingState>,
    private val refreshFollowing: suspend () -> Unit,
    private val clearFollowing: () -> Unit,
    private val sessionCleared: Flow<Unit>,
    private val loadMoreFollowing: suspend (Long) -> Unit = {},
    private val loadAuthorVideos: suspend (Long, Int, Int) -> AuthorVideosPage = { mid, _, _ ->
        AuthorVideosPage(
            profile = AuthorProfile(mid = mid, name = "", avatarUrl = "", sign = ""),
            videos = emptyList(),
            hasMore = false,
        )
    },
    private val hasSessionCookie: () -> Boolean = { false },
    private val loadAuthorVideosWithProfile: (suspend (Long, Int, Int, AuthorProfile?) -> AuthorVideosPage)? = null,
    private val loadAuthorCollections: suspend (Long, String) -> AuthorCollectionsPage = { _, _ ->
        AuthorCollectionsPage(emptyList(), hasMore = false)
    },
    private val loadCollectionVideos: suspend (Long, Long, Boolean, Int, String) -> List<PlaylistItem> = { _, _, _, _, _ ->
        emptyList()
    },
    private val creatorAffinitiesFlow: Flow<Map<Long, Float>> = emptyFlow(),
) : ViewModel() {
    constructor(
        readAccount: suspend () -> NavData,
        followingState: StateFlow<FollowingState>,
        refreshFollowing: suspend () -> Unit,
        clearFollowing: () -> Unit,
        sessionCleared: Flow<Unit>,
    ) : this(
        readAccount = readAccount,
        followingState = followingState,
        refreshFollowing = refreshFollowing,
        clearFollowing = clearFollowing,
        sessionCleared = sessionCleared,
        loadMoreFollowing = { _ -> },
    )

    constructor(container: AppContainer) : this(
        readAccount = container.bilibiliApi::nav,
        followingState = container.following.state,
        refreshFollowing = { /* 由下面实例转发 currentUserMid */ },
        clearFollowing = container.following::clear,
        sessionCleared = container.sessionCleared,
        loadMoreFollowing = { excludedMid -> container.following.loadMore(excludedMid) },
        loadAuthorVideos = { mid, page, pageSize ->
            container.authors.videosPage(mid = mid, page = page, pageSize = pageSize)
        },
        hasSessionCookie = container.bilibiliApi::hasSessionCookie,
        loadAuthorVideosWithProfile = { mid, page, pageSize, fallback ->
            container.authors.videosPage(
                mid = mid,
                page = page,
                pageSize = pageSize,
                fallbackProfile = fallback,
            )
        },
        loadAuthorCollections = { mid, creatorName ->
            container.authors.collections(mid = mid, creatorName = creatorName)
        },
        loadCollectionVideos = { mid, collectionId, isSeries, page, creatorName ->
            container.authors.collectionVideos(
                mid = mid,
                collectionId = collectionId,
                isSeries = isSeries,
                page = page,
                creatorName = creatorName,
            )
        },
        creatorAffinitiesFlow = combine(
            container.library.history,
            container.library.favorites,
            container.library.likedVideos,
            container.recommendPrefs.config,
        ) { history, favorites, liked, config ->
            computeCreatorAffinities(
                history = history,
                favorites = favorites,
                likedVideos = liked,
                favoriteCreatorMids = config.favoriteCreatorMids,
            )
        },
    ) {
        containerFollowingRefresh = { mid -> container.following.refresh(currentUserMid = mid) }
        containerFollowingRefreshWithMidProvider = { provider ->
            container.following.refresh(userMidProvider = provider)
        }
    }

    private var containerFollowingRefresh: (suspend (Long) -> Unit)? = null
    private var containerFollowingRefreshWithMidProvider: (suspend (suspend () -> Long) -> Unit)? = null

    private val mutableState = MutableStateFlow(HomeUiState())
    val state: StateFlow<HomeUiState> = mutableState.asStateFlow()
    private var refreshGeneration = 0L
    private var refreshJob: Job? = null
    private var loadMoreFollowingJob: Job? = null
    private var expandedCollectionJob: Job? = null
    private val authorJobs = mutableMapOf<Long, Job>()
    private val authorCollectionJobs = mutableMapOf<Long, Job>()
    private val collectionPreviewJobs = mutableMapOf<String, Job>()
    private val authorExtraVideos = mutableMapOf<Long, List<SubscriptionVideo>>()
    private val authorCursors = mutableMapOf<Long, AuthorSectionCursor>()
    private val authorCollections = mutableMapOf<Long, List<AuthorCollectionSummary>>()
    private val loadedCollectionMids = mutableSetOf<Long>()
    private val collectionVideosByKey = mutableMapOf<String, List<PlaylistItem>>()
    private val loadedCollectionFullKeys = mutableSetOf<String>()
    private var selectedAuthorKey: String? = null
    private var latestCreatorAffinities: Map<Long, Float> = emptyMap()

    init {
        viewModelScope.launch {
            followingState.collect { feed ->
                applyFeed(feed)
            }
        }
        viewModelScope.launch {
            creatorAffinitiesFlow.collect { affinities ->
                latestCreatorAffinities = affinities
                if (mutableState.value.loggedIn) {
                    rebuildSections()
                }
            }
        }
        viewModelScope.launch {
            sessionCleared.collect {
                resetSessionState()
            }
        }
        refresh()
    }

    fun refresh() {
        if (refreshJob?.isActive == true) return
        val generation = ++refreshGeneration
        val cachedMid = if (mutableState.value.loggedIn) mutableState.value.currentUserMid else 0L
        refreshJob = viewModelScope.launch {
            mutableState.update {
                it.copy(checkingAccount = it.videos.isEmpty() && it.followedCreators.isEmpty(), error = null)
            }
            val navDeferred = async { runCatching { readAccount() } }
            val speculativeFeedDeferred = when {
                cachedMid > 0L -> async { triggerFollowingRefresh(cachedMid) }
                hasSessionCookie() && containerFollowingRefreshWithMidProvider != null -> async {
                    containerFollowingRefreshWithMidProvider?.invoke {
                        val nav = navDeferred.await().getOrNull()
                        if (nav?.isLogin == true) nav.mid else 0L
                    }
                }
                else -> null
            }
            val nav = navDeferred.await().getOrElse { error ->
                speculativeFeedDeferred?.cancel()
                if (generation != refreshGeneration) return@launch
                mutableState.update {
                    it.copy(
                        checkingAccount = false,
                        error = error.message ?: "无法检查登录状态",
                    )
                }
                return@launch
            }
            if (generation != refreshGeneration) {
                speculativeFeedDeferred?.cancel()
                return@launch
            }
            val resolvedMid = if (nav.isLogin) nav.mid else 0L
            mutableState.update {
                it.copy(
                    checkingAccount = false,
                    loggedIn = nav.isLogin,
                    currentUserMid = resolvedMid,
                    accountName = nav.uname,
                    accountAvatar = nav.face,
                )
            }
            if (nav.isLogin) {
                applyFeed(followingState.value)
                if (speculativeFeedDeferred != null && (cachedMid == 0L || resolvedMid == cachedMid)) {
                    speculativeFeedDeferred.await()
                } else {
                    speculativeFeedDeferred?.cancel()
                    triggerFollowingRefresh(resolvedMid)
                }
            } else {
                speculativeFeedDeferred?.cancel()
                clearAuthorMemory()
                clearFollowing()
            }
        }
    }

    fun onLoginCompleted() {
        refresh()
    }

    fun selectAuthor(sectionKey: String) {
        if (!mutableState.value.loggedIn) return
        val target = mutableState.value.authorSections.firstOrNull { it.sectionKey == sectionKey } ?: return
        if (selectedAuthorKey == target.sectionKey && mutableState.value.expandedCollection == null) {
            ensureSelectedAuthorLoaded(target)
            return
        }
        selectedAuthorKey = target.sectionKey
        expandedCollectionJob?.cancel()
        mutableState.update { it.copy(expandedCollection = null) }
        rebuildSections()
        ensureSelectedAuthorLoaded(target)
    }

    fun loadMoreFollowing() {
        val current = mutableState.value
        if (!current.loggedIn || !current.followingHasMore || current.loadingMoreFollowing || current.refreshing) {
            return
        }
        if (loadMoreFollowingJob?.isActive == true) return
        loadMoreFollowingJob = viewModelScope.launch {
            loadMoreFollowing.invoke(current.currentUserMid)
        }
    }

    fun loadMoreAuthorVideos(mid: Long) {
        val stateSnapshot = mutableState.value
        if (mid <= 0L || !stateSnapshot.loggedIn || mid == stateSnapshot.currentUserMid) return
        val section = stateSnapshot.authorSections.firstOrNull { it.mid == mid } ?: return
        val cursor = authorCursors[mid] ?: AuthorSectionCursor()
        if (cursor.loadingMore || !cursor.hasMore) return
        if (authorJobs[mid]?.isActive == true) return

        val targetPage = cursor.nextPage.coerceAtLeast(1)
        val generation = refreshGeneration
        val fallbackProfile = AuthorProfile(
            mid = mid,
            name = section.creatorName,
            avatarUrl = section.creatorAvatar,
            sign = "",
        )
        updateCursor(mid) { it.copy(loadingMore = true, error = null) }
        authorJobs[mid] = viewModelScope.launch {
            try {
                val page = fetchAuthorVideos(mid, targetPage, AUTHOR_PAGE_SIZE, fallbackProfile)
                if (generation != refreshGeneration || !mutableState.value.loggedIn) return@launch
                mergeAuthorPage(mid, section.creatorName, section.creatorAvatar, page)
                updateCursor(mid) {
                    it.copy(
                        firstPageLoaded = true,
                        loadingMore = false,
                        nextPage = targetPage + 1,
                        hasMore = page.hasMore && page.videos.isNotEmpty(),
                        error = null,
                    )
                }
                prefetchMissingSeasonPreviews(mid)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (generation != refreshGeneration) return@launch
                updateCursor(mid) {
                    it.copy(
                        loadingMore = false,
                        error = error.message ?: "视频加载失败",
                    )
                }
            }
        }
    }

    fun openCollection(
        video: SubscriptionVideo,
        collection: AuthorCollectionSummary,
    ) {
        val currentState = mutableState.value
        if (!currentState.loggedIn) return
        val author = currentState.selectedAuthor ?: return
        val key = collectionKey(collection)
        val cached = (collectionVideosByKey[key].orEmpty() + collection.previewVideos)
            .distinctBy { it.bvid }
            .ifEmpty { listOf(video.toPlaylistItem(author.creatorName, author.mid)) }
        val fullLoaded = key in loadedCollectionFullKeys
        val resolvedTotal = maxOf(collection.totalCount, cached.size)
        val initialHasMore = resolvedTotal > cached.size
        val expanded = ExpandedHomeCollection(
            transitionKey = transitionKey(video.bvid, collection),
            authorMid = collection.mid.takeIf { it > 0L } ?: author.mid,
            authorName = author.creatorName,
            authorAvatar = author.creatorAvatar,
            collection = collection.copy(totalCount = resolvedTotal),
            anchorBvid = video.bvid,
            videos = cached,
            loading = !fullLoaded && cached.size < resolvedTotal,
            hasMore = initialHasMore,
            nextPage = if (fullLoaded) 2 else 1,
        )
        mutableState.update { it.copy(expandedCollection = expanded) }
        if (!fullLoaded && expanded.authorMid > 0L) {
            fetchExpandedCollectionPage(expanded, page = 1)
        }
    }

    fun loadMoreExpandedCollection() {
        val expanded = mutableState.value.expandedCollection ?: return
        if (expanded.loading || expanded.loadingMore || !expanded.hasMore || expanded.authorMid <= 0L) return
        if (expandedCollectionJob?.isActive == true) return
        fetchExpandedCollectionPage(expanded, page = expanded.nextPage.coerceAtLeast(2))
    }

    fun closeCollection() {
        expandedCollectionJob?.cancel()
        expandedCollectionJob = null
        if (mutableState.value.expandedCollection == null) return
        mutableState.update { it.copy(expandedCollection = null) }
    }

    fun buildCollectionPlaylist(
        expanded: ExpandedHomeCollection,
        startBvid: String,
    ): PlaybackPlaylist? {
        if (expanded.videos.isEmpty()) return null
        val startIndex = expanded.videos.indexOfFirst { it.bvid == startBvid }.takeIf { it >= 0 } ?: 0
        val sourceType = if (expanded.collection.isSeries) {
            PlaylistSourceType.AUTHOR_SERIES
        } else {
            PlaylistSourceType.AUTHOR_COLLECTION
        }
        return PlaybackPlaylist(
            id = collectionKey(expanded.collection),
            title = expanded.collection.title,
            subtitle = expanded.authorName,
            sourceType = sourceType,
            items = expanded.videos,
            currentIndex = startIndex,
        )
    }

    private fun ensureSelectedAuthorLoaded(section: FollowingAuthorSection) {
        val mid = section.mid
        if (mid <= 0L || mid == mutableState.value.currentUserMid) return
        val cursor = authorCursors[mid] ?: AuthorSectionCursor()
        if (!cursor.firstPageLoaded && !cursor.loadingMore && cursor.nextPage == 1) {
            loadMoreAuthorVideos(mid)
        }
        ensureAuthorCollectionsLoaded(mid, section.creatorName)
    }

    private fun ensureAuthorCollectionsLoaded(
        mid: Long,
        creatorName: String,
    ) {
        if (mid <= 0L || mid in loadedCollectionMids || authorCollectionJobs[mid]?.isActive == true) return
        val generation = refreshGeneration
        authorCollectionJobs[mid] = viewModelScope.launch {
            try {
                val page = loadAuthorCollections(mid, creatorName)
                if (generation != refreshGeneration || !mutableState.value.loggedIn) return@launch
                authorCollections[mid] = page.collections
                loadedCollectionMids.add(mid)
                page.collections.forEach { col ->
                    val key = collectionKey(col)
                    if (col.previewVideos.isNotEmpty() && key !in collectionVideosByKey) {
                        collectionVideosByKey[key] = col.previewVideos
                    }
                    if (col.totalCount in 1..col.previewVideos.size) {
                        loadedCollectionFullKeys.add(key)
                    }
                }
                rebuildSections()
                prefetchMissingSeasonPreviews(mid)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                if (generation != refreshGeneration) return@launch
                loadedCollectionMids.add(mid)
            }
        }
    }

    private fun prefetchMissingSeasonPreviews(mid: Long) {
        val selected = mutableState.value.selectedAuthor
        if (selected == null || selected.mid != mid) return
        val generation = refreshGeneration
        val missingCollections = mutableState.value.selectedAuthorEntries
            .mapNotNull { entry ->
                val col = entry.collection ?: return@mapNotNull null
                val key = collectionKey(col)
                val needsFetch = key !in loadedCollectionFullKeys &&
                    entry.collectionPreviewVideos.size < 3 &&
                    (col.totalCount == 0 || col.totalCount > entry.collectionPreviewVideos.size) &&
                    collectionPreviewJobs[key]?.isActive != true
                if (needsFetch) key to col else null
            }
            .distinctBy { it.first }
            .take(MAX_PREVIEW_PREFETCH_COUNT)

        missingCollections.forEach { (key, col) ->
            val targetMid = col.mid.takeIf { it > 0L } ?: mid
            collectionPreviewJobs[key] = viewModelScope.launch {
                try {
                    val fetched = loadCollectionVideos(
                        targetMid,
                        col.id,
                        col.isSeries,
                        1,
                        selected.creatorName,
                    )
                    if (generation != refreshGeneration || !mutableState.value.loggedIn) return@launch
                    if (fetched.isNotEmpty()) {
                        val existing = collectionVideosByKey[key].orEmpty()
                        collectionVideosByKey[key] = (fetched + existing).distinctBy { it.bvid }
                        loadedCollectionFullKeys.add(key)
                        rebuildSections()
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    // 静默回退已有预览封面
                }
            }
        }
    }

    private fun fetchExpandedCollectionPage(
        target: ExpandedHomeCollection,
        page: Int,
    ) {
        val key = collectionKey(target.collection)
        val generation = refreshGeneration
        val isFirst = page <= 1
        mutableState.update { state ->
            val current = state.expandedCollection
            if (current == null || current.transitionKey != target.transitionKey) state
            else state.copy(
                expandedCollection = current.copy(
                    loading = isFirst && current.videos.isEmpty(),
                    loadingMore = !isFirst || current.videos.isNotEmpty(),
                    error = null,
                ),
            )
        }
        expandedCollectionJob = viewModelScope.launch {
            try {
                val fetched = loadCollectionVideos(
                    target.authorMid,
                    target.collection.id,
                    target.collection.isSeries,
                    page,
                    target.authorName,
                )
                if (generation != refreshGeneration || !mutableState.value.loggedIn) return@launch
                val existing = if (isFirst) emptyList() else collectionVideosByKey[key].orEmpty()
                val merged = if (isFirst) {
                    (fetched + target.collection.previewVideos).distinctBy { it.bvid }
                } else {
                    (existing + fetched).distinctBy { it.bvid }
                }
                val resolvedVideos = merged.ifEmpty { target.videos }
                if (resolvedVideos.isNotEmpty()) {
                    collectionVideosByKey[key] = resolvedVideos
                }
                if (isFirst) {
                    loadedCollectionFullKeys.add(key)
                }
                val expectedTotal = maxOf(target.collection.totalCount, resolvedVideos.size)
                val addedNew = if (isFirst) fetched.isNotEmpty() else resolvedVideos.size > existing.size
                val hasMore = addedNew && expectedTotal > resolvedVideos.size && fetched.size >= COLLECTION_PAGE_SIZE
                mutableState.update { state ->
                    val current = state.expandedCollection
                    if (current == null || current.transitionKey != target.transitionKey) {
                        state
                    } else {
                        state.copy(
                            expandedCollection = current.copy(
                                collection = current.collection.copy(totalCount = expectedTotal),
                                videos = resolvedVideos,
                                loading = false,
                                loadingMore = false,
                                hasMore = hasMore,
                                nextPage = page + 1,
                                error = null,
                            ),
                        )
                    }
                }
                rebuildSections()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (generation != refreshGeneration) return@launch
                mutableState.update { state ->
                    val current = state.expandedCollection
                    if (current == null || current.transitionKey != target.transitionKey) {
                        state
                    } else {
                        state.copy(
                            expandedCollection = current.copy(
                                loading = false,
                                loadingMore = false,
                                error = error.message ?: "合集加载失败",
                            ),
                        )
                    }
                }
            }
        }
    }

    private suspend fun triggerFollowingRefresh(mid: Long) {
        val refreshCall = containerFollowingRefresh
        if (refreshCall != null) {
            refreshCall(mid)
        } else {
            refreshFollowing()
        }
    }

    private fun mergeAuthorPage(
        mid: Long,
        fallbackName: String,
        fallbackAvatar: String,
        page: AuthorVideosPage,
    ) {
        val converted = page.videos.map { video ->
            SubscriptionVideo(
                bvid = video.bvid,
                title = video.title,
                creatorName = video.creatorName.ifBlank { fallbackName },
                creatorId = video.creatorId.takeIf { it > 0L } ?: mid,
                coverUrl = video.coverUrl,
                publishedAtEpochSeconds = video.publishedAtEpochSeconds,
                durationText = video.durationText,
                creatorAvatar = page.profile.avatarUrl.ifBlank { fallbackAvatar },
                seasonId = video.seasonId,
                seasonTitle = video.seasonTitle,
                seasonCoverUrl = video.seasonCoverUrl,
                seasonEpCount = video.seasonEpCount,
            )
        }
        val existing = authorExtraVideos[mid].orEmpty()
        authorExtraVideos[mid] = mergeDistinctVideos(converted, existing)
    }

    private suspend fun fetchAuthorVideos(
        mid: Long,
        page: Int,
        pageSize: Int,
        fallbackProfile: AuthorProfile?,
    ): AuthorVideosPage =
        loadAuthorVideosWithProfile?.invoke(mid, page, pageSize, fallbackProfile)
            ?: loadAuthorVideos(mid, page, pageSize)

    private fun updateCursor(
        mid: Long,
        transform: (AuthorSectionCursor) -> AuthorSectionCursor,
    ) {
        val current = authorCursors[mid] ?: AuthorSectionCursor()
        authorCursors[mid] = transform(current)
        rebuildSections()
    }

    private fun rebuildSections() {
        var autoSelectTarget: FollowingAuthorSection? = null
        mutableState.update { state ->
            if (!state.loggedIn) {
                selectedAuthorKey = null
                state.copy(
                    authorSections = emptyList(),
                    selectedAuthorKey = null,
                    selectedAuthorEntries = emptyList(),
                    entriesByAuthorKey = emptyMap(),
                    expandedCollection = null,
                )
            } else {
                val sections = groupAuthorSections(
                    feedVideos = state.videos,
                    followedCreators = state.followedCreators,
                    extraVideos = authorExtraVideos,
                    cursors = authorCursors,
                    excludedMid = state.currentUserMid,
                    creatorAffinities = latestCreatorAffinities,
                )
                val resolvedKey = resolveSelectedAuthorKey(sections, selectedAuthorKey)
                val selectionChanged = resolvedKey != selectedAuthorKey
                selectedAuthorKey = resolvedKey
                val selected = sections.firstOrNull { it.sectionKey == resolvedKey }
                if (selected != null && (selectionChanged || selected.mid !in loadedCollectionMids)) {
                    autoSelectTarget = selected
                }
                val entriesByKey = sections.associate { it.sectionKey to buildVideoEntries(it) }
                val entries = resolvedKey?.let { entriesByKey[it] }.orEmpty()
                state.copy(
                    authorSections = sections,
                    selectedAuthorKey = resolvedKey,
                    selectedAuthorEntries = entries,
                    entriesByAuthorKey = entriesByKey,
                )
            }
        }
        autoSelectTarget?.let(::ensureSelectedAuthorLoaded)
    }

    private fun applyFeed(feed: FollowingState) {
        var autoSelectTarget: FollowingAuthorSection? = null
        mutableState.update { state ->
            if (state.loggedIn) {
                val visibleFeedVideos = filterOwnVideos(feed.videos, state.currentUserMid)
                val visibleCreators = filterOwnCreators(feed.followedCreators, state.currentUserMid)
                val sections = groupAuthorSections(
                    feedVideos = visibleFeedVideos,
                    followedCreators = visibleCreators,
                    extraVideos = authorExtraVideos,
                    cursors = authorCursors,
                    excludedMid = state.currentUserMid,
                    creatorAffinities = latestCreatorAffinities,
                )
                val resolvedKey = resolveSelectedAuthorKey(sections, selectedAuthorKey)
                selectedAuthorKey = resolvedKey
                val selected = sections.firstOrNull { it.sectionKey == resolvedKey }
                if (selected != null) {
                    autoSelectTarget = selected
                }
                val entriesByKey = sections.associate { it.sectionKey to buildVideoEntries(it) }
                val entries = resolvedKey?.let { entriesByKey[it] }.orEmpty()
                state.copy(
                    videos = visibleFeedVideos,
                    followedCreators = visibleCreators,
                    authorSections = sections,
                    selectedAuthorKey = resolvedKey,
                    selectedAuthorEntries = entries,
                    entriesByAuthorKey = entriesByKey,
                    refreshing = feed.loading,
                    loadingMoreFollowing = feed.loadingMore,
                    followingHasMore = feed.hasMore,
                    lastRefreshedEpochMillis = feed.lastRefreshedEpochMillis,
                    error = feed.error ?: state.error.takeUnless { current ->
                        current?.contains("关注更新") == true
                    },
                )
            } else {
                selectedAuthorKey = null
                state.copy(
                    videos = emptyList(),
                    followedCreators = emptyList(),
                    authorSections = emptyList(),
                    selectedAuthorKey = null,
                    selectedAuthorEntries = emptyList(),
                    entriesByAuthorKey = emptyMap(),
                    expandedCollection = null,
                    refreshing = false,
                    loadingMoreFollowing = false,
                    followingHasMore = false,
                )
            }
        }
        autoSelectTarget?.let(::ensureSelectedAuthorLoaded)
    }

    private fun buildVideoEntries(section: FollowingAuthorSection): List<HomeVideoEntry> {
        val collections = authorCollections[section.mid].orEmpty()
        return resolveVideoEntries(
            section = section,
            collections = collections,
            collectionVideosByKey = collectionVideosByKey,
        )
    }

    private fun resetSessionState() {
        refreshGeneration += 1
        refreshJob?.cancel()
        refreshJob = null
        loadMoreFollowingJob?.cancel()
        loadMoreFollowingJob = null
        expandedCollectionJob?.cancel()
        expandedCollectionJob = null
        clearAuthorMemory()
        mutableState.value = HomeUiState(checkingAccount = false)
    }

    private fun clearAuthorMemory() {
        authorJobs.values.forEach { it.cancel() }
        authorJobs.clear()
        authorCollectionJobs.values.forEach { it.cancel() }
        authorCollectionJobs.clear()
        collectionPreviewJobs.values.forEach { it.cancel() }
        collectionPreviewJobs.clear()
        authorExtraVideos.clear()
        authorCursors.clear()
        authorCollections.clear()
        loadedCollectionMids.clear()
        collectionVideosByKey.clear()
        loadedCollectionFullKeys.clear()
        selectedAuthorKey = null
    }

    companion object {
        const val AUTHOR_PAGE_SIZE = 20
        private const val COLLECTION_PAGE_SIZE = 30
        private const val MAX_PREVIEW_PREFETCH_COUNT = 4

        fun collectionKey(collection: AuthorCollectionSummary): String =
            "${if (collection.isSeries) "series" else "season"}:${collection.id}"

        fun transitionKey(bvid: String, collection: AuthorCollectionSummary): String =
            "$bvid:${collectionKey(collection)}"

        internal fun filterOwnVideos(
            videos: List<SubscriptionVideo>,
            currentUserMid: Long,
        ): List<SubscriptionVideo> = if (currentUserMid > 0L) {
            videos.filterNot { it.creatorId == currentUserMid }
        } else {
            videos
        }

        internal fun filterOwnCreators(
            creators: List<FollowedCreator>,
            currentUserMid: Long,
        ): List<FollowedCreator> = if (currentUserMid > 0L) {
            creators.filterNot { it.mid == currentUserMid }
        } else {
            creators
        }

        internal fun computeCreatorAffinities(
            history: List<LibraryVideo>,
            favorites: List<LibraryVideo>,
            likedVideos: List<LibraryVideo>,
            favoriteCreatorMids: List<Long> = emptyList(),
        ): Map<Long, Float> {
            val map = linkedMapOf<Long, Float>()
            fun add(mid: Long, delta: Float) {
                if (mid > 0L) map[mid] = (map[mid] ?: 0f) + delta
            }
            history.take(40).forEach { add(it.creatorId, 1.0f) }
            likedVideos.take(40).forEach { add(it.creatorId, 2.2f) }
            favorites.take(50).forEach { add(it.creatorId, 3.0f) }
            favoriteCreatorMids.forEach { add(it, 5.0f) }
            return map
        }

        internal fun watchPriorityTier(affinity: Float): Int = when {
            affinity >= 5f -> 3
            affinity >= 1.5f -> 2
            affinity > 0f -> 1
            else -> 0
        }

        internal fun resolveSelectedAuthorKey(
            sections: List<FollowingAuthorSection>,
            currentKey: String?,
        ): String? = when {
            sections.isEmpty() -> null
            currentKey != null && sections.any { it.sectionKey == currentKey } -> currentKey
            else -> sections.first().sectionKey
        }

        internal fun mergeDistinctVideos(
            first: List<SubscriptionVideo>,
            second: List<SubscriptionVideo>,
        ): List<SubscriptionVideo> {
            val merged = linkedMapOf<String, SubscriptionVideo>()
            (first + second).forEach { candidate ->
                val existing = merged[candidate.bvid]
                merged[candidate.bvid] = if (existing == null) {
                    candidate
                } else {
                    existing.copy(
                        creatorAvatar = existing.creatorAvatar.ifBlank { candidate.creatorAvatar },
                        durationText = existing.durationText.ifBlank { candidate.durationText },
                        coverUrl = existing.coverUrl.ifBlank { candidate.coverUrl },
                        seasonId = existing.seasonId.takeIf { it > 0L } ?: candidate.seasonId,
                        seasonTitle = existing.seasonTitle.ifBlank { candidate.seasonTitle },
                        seasonCoverUrl = existing.seasonCoverUrl.ifBlank { candidate.seasonCoverUrl },
                        seasonEpCount = existing.seasonEpCount.takeIf { it > 0 } ?: candidate.seasonEpCount,
                    )
                }
            }
            return merged.values.sortedByDescending { it.publishedAtEpochSeconds }
        }

        internal fun resolveVideoEntries(
            section: FollowingAuthorSection,
            collections: List<AuthorCollectionSummary>,
            collectionVideosByKey: Map<String, List<PlaylistItem>>,
        ): List<HomeVideoEntry> {
            val seasonsById = collections
                .filterNot { it.isSeries }
                .associateBy { it.id }
            val collectionByBvid = linkedMapOf<String, AuthorCollectionSummary>()
            collections.forEach { col ->
                val key = collectionKey(col)
                val knownItems = (collectionVideosByKey[key].orEmpty() + col.previewVideos)
                knownItems.forEach { item ->
                    collectionByBvid.putIfAbsent(item.bvid, col)
                }
            }

            return section.videos.map { video ->
                val matched = when {
                    video.seasonId > 0L -> seasonsById[video.seasonId] ?: AuthorCollectionSummary(
                        id = video.seasonId,
                        mid = section.mid,
                        title = video.seasonTitle.ifBlank { video.title },
                        coverUrl = video.seasonCoverUrl.ifBlank { video.coverUrl },
                        totalCount = video.seasonEpCount,
                        isSeries = false,
                        previewVideos = listOf(video.toPlaylistItem(section.creatorName, section.mid)),
                    )
                    else -> collectionByBvid[video.bvid]
                }
                if (matched == null) {
                    HomeVideoEntry(video = video)
                } else {
                    val key = collectionKey(matched)
                    val previewItems = (collectionVideosByKey[key].orEmpty() + matched.previewVideos)
                        .distinctBy { it.bvid }
                        .ifEmpty { listOf(video.toPlaylistItem(section.creatorName, section.mid)) }
                    val resolvedTotal = maxOf(matched.totalCount, previewItems.size)
                    HomeVideoEntry(
                        video = video,
                        collection = matched.copy(totalCount = resolvedTotal),
                        collectionPreviewVideos = previewItems,
                    )
                }
            }
        }

        internal fun groupAuthorSections(
            feedVideos: List<SubscriptionVideo>,
            followedCreators: List<FollowedCreator> = emptyList(),
            extraVideos: Map<Long, List<SubscriptionVideo>>,
            cursors: Map<Long, AuthorSectionCursor>,
            excludedMid: Long = 0L,
            creatorAffinities: Map<Long, Float> = emptyMap(),
        ): List<FollowingAuthorSection> {
            val visibleFeed = filterOwnVideos(feedVideos, excludedMid)
            val visibleCreators = filterOwnCreators(followedCreators, excludedMid)

            val grouped = linkedMapOf<String, MutableList<SubscriptionVideo>>()
            visibleFeed.forEach { video ->
                val key = sectionKeyFor(video)
                grouped.getOrPut(key) { mutableListOf() }.add(video)
            }

            val tier0 = grouped.entries.map { (key, feedList) ->
                val first = feedList.first()
                val mid = first.creatorId
                val cursor = if (mid > 0L) cursors[mid] ?: AuthorSectionCursor() else AuthorSectionCursor()
                val extra = if (mid > 0L) extraVideos[mid].orEmpty() else emptyList()
                val merged = mergeDistinctVideos(feedList, extra)
                val latestTs = merged.maxOfOrNull { it.publishedAtEpochSeconds } ?: 0L
                val avatar = merged.firstOrNull { it.creatorAvatar.isNotBlank() }?.creatorAvatar.orEmpty()
                val name = merged.firstOrNull { it.creatorName.isNotBlank() }?.creatorName ?: "UP 主"
                FollowingAuthorSection(
                    mid = mid,
                    sectionKey = key,
                    creatorName = name,
                    creatorAvatar = avatar,
                    latestPublishedAtEpochSeconds = latestTs,
                    videos = merged,
                    initialLoading = !cursor.firstPageLoaded && cursor.loadingMore && merged.isEmpty(),
                    loadingMore = cursor.loadingMore,
                    hasMore = if (mid > 0L) cursor.hasMore else false,
                    nextPage = cursor.nextPage,
                    error = cursor.error,
                )
            }.sortedWith(
                compareByDescending<FollowingAuthorSection> {
                    watchPriorityTier(creatorAffinities[it.mid] ?: 0f)
                }.thenByDescending { it.latestPublishedAtEpochSeconds },
            )

            val tier0Mids = tier0.mapNotNull { it.mid.takeIf { id -> id > 0L } }.toHashSet()
            val tier1 = visibleCreators
                .filter { it.mid > 0L && it.mid !in tier0Mids }
                .map { creator ->
                    val sectionKey = "mid:${creator.mid}"
                    val cursor = cursors[creator.mid] ?: AuthorSectionCursor()
                    val videos = extraVideos[creator.mid].orEmpty()
                        .distinctBy { it.bvid }
                        .sortedByDescending { it.publishedAtEpochSeconds }
                    val latestTs = videos.maxOfOrNull { it.publishedAtEpochSeconds } ?: 0L
                    FollowingAuthorSection(
                        mid = creator.mid,
                        sectionKey = sectionKey,
                        creatorName = creator.name,
                        creatorAvatar = creator.avatarUrl,
                        latestPublishedAtEpochSeconds = latestTs,
                        videos = videos,
                        initialLoading = !cursor.firstPageLoaded && cursor.loadingMore && videos.isEmpty(),
                        loadingMore = cursor.loadingMore,
                        hasMore = cursor.hasMore,
                        nextPage = cursor.nextPage,
                        error = cursor.error,
                    )
                }
                .sortedByDescending { watchPriorityTier(creatorAffinities[it.mid] ?: 0f) }

            return tier0 + tier1
        }

        private fun sectionKeyFor(video: SubscriptionVideo): String = when {
            video.creatorId > 0L -> "mid:${video.creatorId}"
            video.creatorName.isNotBlank() -> "name:${video.creatorName}"
            else -> "bvid:${video.bvid}"
        }
    }
}

private fun SubscriptionVideo.toPlaylistItem(
    fallbackCreatorName: String,
    fallbackMid: Long,
): PlaylistItem = PlaylistItem(
    bvid = bvid,
    title = title,
    creatorName = creatorName.ifBlank { fallbackCreatorName },
    creatorId = creatorId.takeIf { it > 0L } ?: fallbackMid,
    coverUrl = coverUrl,
    durationText = durationText,
    publishedAtEpochSeconds = publishedAtEpochSeconds,
)
