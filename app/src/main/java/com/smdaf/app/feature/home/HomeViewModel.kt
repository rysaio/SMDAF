package com.smdaf.app.feature.home

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smdaf.app.data.bilibili.NavData
import com.smdaf.app.data.feed.FollowingState
import com.smdaf.app.di.AppContainer
import com.smdaf.app.domain.AuthorProfile
import com.smdaf.app.domain.AuthorVideosPage
import com.smdaf.app.domain.FollowedCreator
import com.smdaf.app.domain.LibraryVideo
import com.smdaf.app.domain.PlaybackPlaylist
import com.smdaf.app.domain.PlaylistItem
import com.smdaf.app.domain.PlaylistSourceType
import com.smdaf.app.domain.RecommendationBatch
import com.smdaf.app.domain.SubscriptionVideo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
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

/** 首页关注页单个 UP 主的卡片与全屏展开分页状态。 */
@Immutable
data class FollowingAuthorSection(
    val mid: Long,
    val sectionKey: String,
    val creatorName: String,
    val creatorAvatar: String,
    val latestPublishedAtEpochSeconds: Long,
    val videos: List<SubscriptionVideo>,
    val expanded: Boolean = false,
    val previewLoading: Boolean = false,
    val previewLoaded: Boolean = false,
    val loadingMore: Boolean = false,
    val hasMore: Boolean = true,
    val nextPage: Int = 1,
    val error: String? = null,
)

internal data class AuthorSectionCursor(
    val previewLoading: Boolean = false,
    val previewLoaded: Boolean = false,
    val loadingMore: Boolean = false,
    val hasMore: Boolean = true,
    val nextPage: Int = 1,
    val error: String? = null,
)

@Immutable
data class VideoRecommendationState(
    val loading: Boolean = false,
    val batch: RecommendationBatch? = null,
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
    val expandedSectionKey: String? = null,
    val refreshing: Boolean = false,
    val loadingMoreFollowing: Boolean = false,
    val followingHasMore: Boolean = false,
    val lastRefreshedEpochMillis: Long? = null,
    val error: String? = null,
    val videoRecommendations: Map<String, VideoRecommendationState> = emptyMap(),
)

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
    private val loadVideoRecommendations: (suspend (SubscriptionVideo) -> RecommendationBatch)? = null,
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
        loadVideoRecommendations = { video ->
            container.recommendations.recommendForVideo(
                bvid = video.bvid,
                fallbackTitle = video.title,
                fallbackCreatorMid = video.creatorId,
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
    private var previewRebuildJob: Job? = null
    private var listScrolling = false
    private var hasPendingPreviewRebuild = false
    private val previewSemaphore = Semaphore(4)
    private val inFlightPreviews = HashSet<Long>()
    private var previousSectionsByKey = emptyMap<String, FollowingAuthorSection>()
    private val authorJobs = mutableMapOf<Long, Job>()
    private val authorExtraVideos = mutableMapOf<Long, List<SubscriptionVideo>>()
    private val authorCursors = mutableMapOf<Long, AuthorSectionCursor>()
    private var expandedSectionKey: String? = null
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
                if (mutableState.value.loggedIn && !listScrolling) {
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
                    expandedSectionKey = if (nav.isLogin) it.expandedSectionKey else null,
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

    fun setListScrolling(scrolling: Boolean) {
        if (listScrolling == scrolling) return
        listScrolling = scrolling
        if (!scrolling && hasPendingPreviewRebuild) {
            hasPendingPreviewRebuild = false
            previewRebuildJob?.cancel()
            rebuildSections()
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

    fun onLoginCompleted() {
        refresh()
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

    fun ensureAuthorPreview(
        mid: Long,
        minVideos: Int = COLLAPSED_PREVIEW_COUNT,
    ) {
        val stateSnapshot = mutableState.value
        if (mid <= 0L || !stateSnapshot.loggedIn || mid == stateSnapshot.currentUserMid) return
        val section = stateSnapshot.authorSections.firstOrNull { it.mid == mid } ?: return
        val cursor = authorCursors[mid] ?: AuthorSectionCursor()
        if (section.videos.size >= minVideos ||
            cursor.previewLoaded ||
            cursor.previewLoading ||
            cursor.loadingMore ||
            mid in inFlightPreviews ||
            authorJobs[mid]?.isActive == true
        ) {
            return
        }
        val generation = refreshGeneration
        inFlightPreviews.add(mid)
        val fallbackProfile = AuthorProfile(
            mid = mid,
            name = section.creatorName,
            avatarUrl = section.creatorAvatar,
            sign = "",
        )
        authorJobs[mid] = viewModelScope.launch {
            try {
                previewSemaphore.withPermit {
                    if (generation != refreshGeneration || !mutableState.value.loggedIn) return@withPermit
                    try {
                        val page = fetchAuthorVideos(mid, 1, AUTHOR_PAGE_SIZE, fallbackProfile)
                        if (generation != refreshGeneration || !mutableState.value.loggedIn) return@withPermit
                        mergeAuthorPage(mid, section.creatorName, section.creatorAvatar, page)
                        authorCursors[mid] = (authorCursors[mid] ?: AuthorSectionCursor()).copy(
                            previewLoading = false,
                            previewLoaded = true,
                            nextPage = 2,
                            hasMore = page.hasMore && page.videos.isNotEmpty(),
                            error = null,
                        )
                        schedulePreviewRebuild()
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        if (generation != refreshGeneration) return@withPermit
                        authorCursors[mid] = (authorCursors[mid] ?: AuthorSectionCursor()).copy(
                            previewLoading = false,
                            previewLoaded = true,
                        )
                        schedulePreviewRebuild()
                    }
                }
            } finally {
                inFlightPreviews.remove(mid)
            }
        }
    }

    fun expandAuthor(sectionKey: String) {
        if (!mutableState.value.loggedIn) return
        val section = mutableState.value.authorSections.firstOrNull { it.sectionKey == sectionKey } ?: return
        expandedSectionKey = section.sectionKey
        if (section.mid > 0L) {
            val current = authorCursors[section.mid] ?: AuthorSectionCursor()
            authorCursors[section.mid] = current.copy(error = null)
        }
        rebuildSections()
        if (section.mid > 0L) {
            val cursor = authorCursors[section.mid] ?: AuthorSectionCursor()
            if (cursor.nextPage == 1 && !cursor.loadingMore) {
                loadMoreAuthorVideos(section.mid)
            }
        }
    }

    fun collapseAuthor() {
        if (expandedSectionKey == null) return
        expandedSectionKey = null
        rebuildSections()
    }

    fun ensureVideoRecommendations(
        video: SubscriptionVideo,
        forceRefresh: Boolean = false,
    ) {
        val loader = loadVideoRecommendations ?: return
        val current = mutableState.value.videoRecommendations[video.bvid]
        if (!forceRefresh && (current?.loading == true || current?.batch != null)) return
        val generation = refreshGeneration
        mutableState.update { state ->
            state.copy(
                videoRecommendations = state.videoRecommendations + (
                    video.bvid to VideoRecommendationState(loading = true, batch = current?.batch)
                    ),
            )
        }
        viewModelScope.launch {
            try {
                val batch = loader(video)
                if (generation != refreshGeneration) return@launch
                mutableState.update { state ->
                    state.copy(
                        videoRecommendations = state.videoRecommendations + (
                            video.bvid to VideoRecommendationState(loading = false, batch = batch)
                            ),
                    )
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (generation != refreshGeneration) return@launch
                mutableState.update { state ->
                    state.copy(
                        videoRecommendations = state.videoRecommendations + (
                            video.bvid to VideoRecommendationState(
                                loading = false,
                                batch = current?.batch,
                                error = error.message ?: "推荐加载失败",
                            )
                            ),
                    )
                }
            }
        }
    }

    fun buildAuthorUploadsPlaylist(
        section: FollowingAuthorSection,
        startBvid: String,
    ): PlaybackPlaylist? {
        if (section.videos.isEmpty()) return null
        val items = section.videos.map { video ->
            PlaylistItem(
                bvid = video.bvid,
                title = video.title,
                creatorName = video.creatorName.ifBlank { section.creatorName },
                creatorId = video.creatorId.takeIf { it > 0L } ?: section.mid,
                coverUrl = video.coverUrl,
                durationText = video.durationText,
                publishedAtEpochSeconds = video.publishedAtEpochSeconds,
            )
        }
        val startIndex = items.indexOfFirst { it.bvid == startBvid }.takeIf { it >= 0 } ?: 0
        return PlaybackPlaylist(
            id = "home-author-${section.sectionKey}",
            title = "${section.creatorName} · 近期投稿",
            subtitle = "UP 主顺序播放",
            sourceType = PlaylistSourceType.AUTHOR_UPLOADS,
            items = items,
            currentIndex = startIndex,
        )
    }

    fun buildRecommendedMixPlaylist(
        seedVideo: SubscriptionVideo,
        batch: RecommendationBatch,
        startBvid: String = seedVideo.bvid,
    ): PlaybackPlaylist? {
        if (batch.items.isEmpty()) return null
        val seedItem = PlaylistItem(
            bvid = seedVideo.bvid,
            title = seedVideo.title,
            creatorName = seedVideo.creatorName,
            creatorId = seedVideo.creatorId,
            coverUrl = seedVideo.coverUrl,
            durationText = seedVideo.durationText,
            publishedAtEpochSeconds = seedVideo.publishedAtEpochSeconds,
        )
        val recItems = batch.items.map { rec ->
            PlaylistItem(
                bvid = rec.candidate.bvid,
                title = rec.candidate.title,
                creatorName = rec.candidate.creatorName,
                creatorId = rec.candidate.creatorId,
                coverUrl = rec.candidate.coverUrl,
                durationText = rec.candidate.durationText,
                publishedAtEpochSeconds = rec.candidate.publishedAtEpochSeconds,
            )
        }
        val merged = (listOf(seedItem) + recItems).distinctBy { it.bvid }
        val startIndex = merged.indexOfFirst { it.bvid == startBvid }.takeIf { it >= 0 } ?: 0
        return PlaybackPlaylist(
            id = "mix-${seedVideo.bvid}",
            title = "推荐合集 · ${seedVideo.title.take(16)}",
            subtitle = "个性化高质量连播 Mix",
            sourceType = PlaylistSourceType.RECOMMENDED_MIX,
            items = merged,
            currentIndex = startIndex,
        )
    }

    fun toggleAuthorExpanded(mid: Long) {
        if (!mutableState.value.loggedIn) return
        val section = mutableState.value.authorSections.firstOrNull { it.mid == mid } ?: return
        if (expandedSectionKey == section.sectionKey) {
            collapseAuthor()
        } else {
            expandAuthor(section.sectionKey)
        }
    }

    fun loadMoreAuthorVideos(mid: Long) {
        val stateSnapshot = mutableState.value
        if (mid <= 0L || !stateSnapshot.loggedIn || mid == stateSnapshot.currentUserMid) return
        val section = stateSnapshot.authorSections.firstOrNull { it.mid == mid } ?: return
        val cursor = authorCursors[mid] ?: AuthorSectionCursor()
        if (cursor.loadingMore || !cursor.hasMore) return

        if (cursor.previewLoading || inFlightPreviews.remove(mid)) {
            authorJobs[mid]?.cancel()
        } else if (authorJobs[mid]?.isActive == true) {
            return
        }

        val targetPage = cursor.nextPage.coerceAtLeast(1)
        val generation = refreshGeneration
        val fallbackProfile = AuthorProfile(
            mid = mid,
            name = section.creatorName,
            avatarUrl = section.creatorAvatar,
            sign = "",
        )
        updateCursor(mid) { it.copy(previewLoading = false, loadingMore = true, error = null) }
        authorJobs[mid] = viewModelScope.launch {
            try {
                val page = fetchAuthorVideos(mid, targetPage, AUTHOR_PAGE_SIZE, fallbackProfile)
                if (generation != refreshGeneration || !mutableState.value.loggedIn) return@launch
                mergeAuthorPage(mid, section.creatorName, section.creatorAvatar, page)
                updateCursor(mid) {
                    it.copy(
                        previewLoading = false,
                        previewLoaded = true,
                        loadingMore = false,
                        nextPage = targetPage + 1,
                        hasMore = page.hasMore && page.videos.isNotEmpty(),
                        error = null,
                    )
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (generation != refreshGeneration) return@launch
                updateCursor(mid) {
                    it.copy(
                        previewLoading = false,
                        loadingMore = false,
                        error = error.message ?: "更早视频加载失败",
                    )
                }
            }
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
            )
        }
        val existing = authorExtraVideos[mid].orEmpty()
        authorExtraVideos[mid] = (existing + converted).distinctBy { it.bvid }
    }

    private suspend fun fetchAuthorVideos(
        mid: Long,
        page: Int,
        pageSize: Int,
        fallbackProfile: AuthorProfile?,
    ): AuthorVideosPage =
        loadAuthorVideosWithProfile?.invoke(mid, page, pageSize, fallbackProfile)
            ?: loadAuthorVideos(mid, page, pageSize)

    private fun schedulePreviewRebuild() {
        hasPendingPreviewRebuild = true
        if (previewRebuildJob?.isActive == true) return
        val generation = refreshGeneration
        previewRebuildJob = viewModelScope.launch {
            delay(90L)
            if (generation != refreshGeneration) return@launch
            if (!listScrolling && hasPendingPreviewRebuild) {
                hasPendingPreviewRebuild = false
                rebuildSections()
            }
        }
    }

    private fun updateCursor(
        mid: Long,
        transform: (AuthorSectionCursor) -> AuthorSectionCursor,
    ) {
        val current = authorCursors[mid] ?: AuthorSectionCursor()
        authorCursors[mid] = transform(current)
        rebuildSections()
    }

    private fun stabilizeSections(raw: List<FollowingAuthorSection>): List<FollowingAuthorSection> {
        val stabilized = raw.map { candidate ->
            val prev = previousSectionsByKey[candidate.sectionKey]
            if (prev == candidate) prev else candidate
        }
        previousSectionsByKey = stabilized.associateBy { it.sectionKey }
        return stabilized
    }

    private fun rebuildSections() {
        mutableState.update { state ->
            if (!state.loggedIn) {
                previousSectionsByKey = emptyMap()
                expandedSectionKey = null
                state.copy(authorSections = emptyList(), expandedSectionKey = null)
            } else {
                val raw = groupAuthorSections(
                    feedVideos = state.videos,
                    followedCreators = state.followedCreators,
                    extraVideos = authorExtraVideos,
                    cursors = authorCursors,
                    excludedMid = state.currentUserMid,
                    expandedSectionKey = expandedSectionKey,
                    creatorAffinities = latestCreatorAffinities,
                )
                if (raw.isNotEmpty() && raw.none { it.sectionKey == expandedSectionKey }) {
                    expandedSectionKey = null
                }
                val resolvedExpanded = expandedSectionKey
                val adjusted = if (resolvedExpanded == null && raw.any { it.expanded }) {
                    raw.map { if (it.expanded) it.copy(expanded = false) else it }
                } else {
                    raw
                }
                state.copy(
                    authorSections = stabilizeSections(adjusted),
                    expandedSectionKey = resolvedExpanded,
                )
            }
        }
    }

    private fun applyFeed(feed: FollowingState) {
        mutableState.update {
            if (it.loggedIn) {
                val visibleFeedVideos = filterOwnVideos(feed.videos, it.currentUserMid)
                val visibleCreators = filterOwnCreators(feed.followedCreators, it.currentUserMid)
                val rawSections = groupAuthorSections(
                    feedVideos = visibleFeedVideos,
                    followedCreators = visibleCreators,
                    extraVideos = authorExtraVideos,
                    cursors = authorCursors,
                    excludedMid = it.currentUserMid,
                    expandedSectionKey = expandedSectionKey,
                    creatorAffinities = latestCreatorAffinities,
                )
                if (rawSections.isNotEmpty() && rawSections.none { sec -> sec.sectionKey == expandedSectionKey }) {
                    expandedSectionKey = null
                }
                val resolvedExpanded = expandedSectionKey
                val adjustedSections = if (resolvedExpanded == null && rawSections.any { sec -> sec.expanded }) {
                    rawSections.map { sec -> if (sec.expanded) sec.copy(expanded = false) else sec }
                } else {
                    rawSections
                }
                it.copy(
                    videos = visibleFeedVideos,
                    followedCreators = visibleCreators,
                    authorSections = stabilizeSections(adjustedSections),
                    expandedSectionKey = resolvedExpanded,
                    refreshing = feed.loading,
                    loadingMoreFollowing = feed.loadingMore,
                    followingHasMore = feed.hasMore,
                    lastRefreshedEpochMillis = feed.lastRefreshedEpochMillis,
                    error = feed.error ?: it.error.takeUnless { current ->
                        current?.contains("关注更新") == true
                    },
                )
            } else {
                previousSectionsByKey = emptyMap()
                expandedSectionKey = null
                it.copy(
                    videos = emptyList(),
                    followedCreators = emptyList(),
                    authorSections = emptyList(),
                    expandedSectionKey = null,
                    refreshing = false,
                    loadingMoreFollowing = false,
                    followingHasMore = false,
                )
            }
        }
    }

    private fun resetSessionState() {
        refreshGeneration += 1
        refreshJob?.cancel()
        refreshJob = null
        loadMoreFollowingJob?.cancel()
        loadMoreFollowingJob = null
        previewRebuildJob?.cancel()
        previewRebuildJob = null
        hasPendingPreviewRebuild = false
        listScrolling = false
        clearAuthorMemory()
        mutableState.value = HomeUiState(checkingAccount = false)
    }

    private fun clearAuthorMemory() {
        authorJobs.values.forEach { it.cancel() }
        authorJobs.clear()
        inFlightPreviews.clear()
        previousSectionsByKey = emptyMap()
        authorExtraVideos.clear()
        authorCursors.clear()
        expandedSectionKey = null
    }

    companion object {
        const val COLLAPSED_PREVIEW_COUNT = 1
        const val CARD_LIST_PREVIEW_COUNT = 3
        const val AUTHOR_PAGE_SIZE = 20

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

        internal fun groupAuthorSections(
            feedVideos: List<SubscriptionVideo>,
            followedCreators: List<FollowedCreator> = emptyList(),
            extraVideos: Map<Long, List<SubscriptionVideo>>,
            cursors: Map<Long, AuthorSectionCursor>,
            excludedMid: Long = 0L,
            expandedSectionKey: String? = null,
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
                val merged = (feedList + extra)
                    .distinctBy { it.bvid }
                    .sortedByDescending { it.publishedAtEpochSeconds }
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
                    expanded = key == expandedSectionKey,
                    previewLoading = cursor.previewLoading,
                    previewLoaded = cursor.previewLoaded,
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
                        expanded = sectionKey == expandedSectionKey,
                        previewLoading = cursor.previewLoading,
                        previewLoaded = cursor.previewLoaded,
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
