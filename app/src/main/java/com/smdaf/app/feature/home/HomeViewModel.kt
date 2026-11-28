package com.smdaf.app.feature.home

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smdaf.app.data.bilibili.NavData
import com.smdaf.app.data.feed.CreatorGroup
import com.smdaf.app.data.feed.CreatorGroupStore
import com.smdaf.app.data.feed.FollowingState
import com.smdaf.app.data.feed.InMemoryCreatorGroupStore
import com.smdaf.app.di.AppContainer
import com.smdaf.app.domain.AuthorProfile
import com.smdaf.app.domain.AuthorVideosPage
import com.smdaf.app.domain.FollowedCreator
import com.smdaf.app.domain.LibraryVideo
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

/** 首页关注顶栏标签类型：全量聚合、自定义 UP 分类、单个 UP 主。 */
enum class FollowingTabKind {
    ALL,
    GROUP,
    AUTHOR,
}

/** 首页关注页单个平行标签（“所有” / 自定义分类 / 单个 UP 主）的列表项与分页状态。 */
@Immutable
data class FollowingAuthorSection(
    val mid: Long,
    val sectionKey: String,
    val creatorName: String,
    val creatorAvatar: String,
    val latestPublishedAtEpochSeconds: Long,
    val videos: List<SubscriptionVideo>,
    val kind: FollowingTabKind = FollowingTabKind.AUTHOR,
    val groupId: Long? = null,
    val memberMids: List<Long> = emptyList(),
    val memberAvatars: List<String> = emptyList(),
    val initialLoading: Boolean = false,
    val refreshing: Boolean = false,
    val loadingMore: Boolean = false,
    val hasMore: Boolean = true,
    val nextPage: Int = 1,
    val error: String? = null,
)

internal data class AuthorSectionCursor(
    val firstPageLoaded: Boolean = false,
    val refreshing: Boolean = false,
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
    val allKnownCreators: List<FollowedCreator> = emptyList(),
    val creatorGroups: List<CreatorGroup> = emptyList(),
    val authorSections: List<FollowingAuthorSection> = emptyList(),
    val selectedAuthorKey: String? = null,
    val refreshing: Boolean = false,
    val loadingMoreFollowing: Boolean = false,
    val followingHasMore: Boolean = false,
    val loadingMoreDynamic: Boolean = false,
    val dynamicHasMore: Boolean = false,
    val lastRefreshedEpochMillis: Long? = null,
    val error: String? = null,
    val unfollowedCreatorMids: Set<Long> = emptySet(),
    val followBusyMids: Set<Long> = emptySet(),
    val followActionError: String? = null,
) {
    val selectedAuthor: FollowingAuthorSection?
        get() = authorSections.firstOrNull { it.sectionKey == selectedAuthorKey }
            ?: authorSections.firstOrNull()

    val selectedVideos: List<SubscriptionVideo>
        get() = selectedAuthor?.videos.orEmpty()
}

class HomeViewModel(
    private val readAccount: suspend () -> NavData,
    private val followingState: StateFlow<FollowingState>,
    private val refreshFollowing: suspend () -> Unit,
    private val clearFollowing: () -> Unit,
    private val sessionCleared: Flow<Unit>,
    private val loadMoreFollowing: suspend (Long) -> Unit = {},
    private val loadMoreDynamicFeedAction: suspend () -> Unit = {},
    private val loadAuthorVideos: suspend (Long, Int, Int) -> AuthorVideosPage = { mid, _, _ ->
        AuthorVideosPage(
            profile = AuthorProfile(mid = mid, name = "", avatarUrl = "", sign = ""),
            videos = emptyList(),
            hasMore = false,
        )
    },
    private val hasSessionCookie: () -> Boolean = { false },
    private val loadAuthorVideosWithProfile: (suspend (Long, Int, Int, AuthorProfile?) -> AuthorVideosPage)? = null,
    private val creatorAffinitiesFlow: Flow<Map<Long, Float>> = emptyFlow(),
    private val creatorGroupStore: CreatorGroupStore = InMemoryCreatorGroupStore(),
    private val setCreatorFollowing: suspend (Long, Boolean) -> Boolean = { _, follow -> follow },
    private val creatorFollowStatesFlow: Flow<Map<Long, Boolean>> = emptyFlow(),
    private val forceRefreshAuthorFirstPage: (suspend (Long, Int, AuthorProfile?) -> AuthorVideosPage)? = null,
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
        loadMoreDynamicFeedAction = container.following::loadMoreDynamicFeed,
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
        creatorGroupStore = container.creatorGroups,
        setCreatorFollowing = container.authors::setFollowing,
        creatorFollowStatesFlow = container.authors.followStates,
        forceRefreshAuthorFirstPage = { mid, pageSize, fallback ->
            container.authors.videosPage(
                mid = mid,
                page = 1,
                pageSize = pageSize,
                fallbackProfile = fallback,
                forceRefresh = true,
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
    private var loadMoreDynamicJob: Job? = null
    private val authorJobs = mutableMapOf<Long, Job>()
    private val authorExtraVideos = mutableMapOf<Long, List<SubscriptionVideo>>()
    private val authorCursors = mutableMapOf<Long, AuthorSectionCursor>()
    private var selectedAuthorKey: String? = null
    private var latestCreatorAffinities: Map<Long, Float> = emptyMap()
    private var latestCreatorGroups: List<CreatorGroup> = emptyList()

    init {
        viewModelScope.launch {
            followingState.collect { feed ->
                applyFeed(feed)
            }
        }
        viewModelScope.launch {
            creatorGroupStore.groups.collect { groups ->
                latestCreatorGroups = groups
                if (mutableState.value.loggedIn) {
                    rebuildSections()
                } else {
                    mutableState.update { it.copy(creatorGroups = groups) }
                }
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
            creatorFollowStatesFlow.collect { followMap ->
                if (followMap.isEmpty()) return@collect
                mutableState.update { state ->
                    val updated = state.unfollowedCreatorMids.toMutableSet()
                    followMap.forEach { (mid, followed) ->
                        if (followed) updated.remove(mid) else updated.add(mid)
                    }
                    if (updated == state.unfollowedCreatorMids) state
                    else state.copy(unfollowedCreatorMids = updated)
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

    /** 轻量化切签：仅更新选中 key 并按需触发单 UP 懒加载，不再同步全量重算分组。 */
    fun selectAuthor(sectionKey: String) {
        val current = mutableState.value
        if (!current.loggedIn) return
        val target = current.authorSections.firstOrNull { it.sectionKey == sectionKey } ?: return
        if (selectedAuthorKey != target.sectionKey || current.selectedAuthorKey != target.sectionKey) {
            selectedAuthorKey = target.sectionKey
            mutableState.update { it.copy(selectedAuthorKey = target.sectionKey) }
        }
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

    fun loadMoreDynamicFeed() {
        val current = mutableState.value
        if (!current.loggedIn || !current.dynamicHasMore || current.loadingMoreDynamic || current.refreshing) {
            return
        }
        if (loadMoreDynamicJob?.isActive == true) return
        loadMoreDynamicJob = viewModelScope.launch {
            loadMoreDynamicFeedAction.invoke()
        }
    }

    fun createCreatorGroup(
        name: String,
        initialMemberMids: List<Long> = emptyList(),
        selectCreated: Boolean = false,
    ) {
        viewModelScope.launch {
            val createdId = creatorGroupStore.createGroup(name, initialMemberMids)
            if (selectCreated && createdId != null) {
                selectedAuthorKey = groupSectionKey(createdId)
                mutableState.update { it.copy(selectedAuthorKey = groupSectionKey(createdId)) }
            }
        }
    }

    fun renameCreatorGroup(groupId: Long, newName: String) {
        viewModelScope.launch {
            creatorGroupStore.renameGroup(groupId, newName)
        }
    }

    fun deleteCreatorGroup(groupId: Long) {
        viewModelScope.launch {
            if (selectedAuthorKey == groupSectionKey(groupId)) {
                selectedAuthorKey = ALL_SECTION_KEY
            }
            creatorGroupStore.deleteGroup(groupId)
        }
    }

    fun toggleCreatorGroupMember(groupId: Long, creatorMid: Long) {
        viewModelScope.launch {
            creatorGroupStore.toggleMember(groupId, creatorMid)
        }
    }

    /** 刷新当前选中标签：单 UP 标签强制刷新该作者首屏投稿，「所有/分类」刷新全量关注流。 */
    fun refreshCurrentSection() {
        val current = mutableState.value
        if (!current.loggedIn) return
        val active = current.selectedAuthor
        if (active != null && active.kind == FollowingTabKind.AUTHOR && active.mid > 0L) {
            refreshAuthor(active.mid)
        } else {
            refresh()
        }
    }

    /** 强制刷新指定 UP 主的首屏投稿（用于双击头像或底栏回顶刷新）。 */
    fun refreshAuthor(mid: Long) {
        val stateSnapshot = mutableState.value
        if (mid <= 0L || !stateSnapshot.loggedIn || mid == stateSnapshot.currentUserMid) return
        val section = stateSnapshot.authorSections.firstOrNull {
            it.kind == FollowingTabKind.AUTHOR && it.mid == mid
        } ?: return

        authorJobs[mid]?.cancel()
        val generation = refreshGeneration
        val fallbackProfile = AuthorProfile(
            mid = mid,
            name = section.creatorName,
            avatarUrl = section.creatorAvatar,
            sign = "",
        )
        updateCursor(mid) { it.copy(refreshing = true, error = null) }
        authorJobs[mid] = viewModelScope.launch {
            try {
                val page = forceRefreshAuthorFirstPage?.invoke(mid, AUTHOR_PAGE_SIZE, fallbackProfile)
                    ?: fetchAuthorVideos(mid, 1, AUTHOR_PAGE_SIZE, fallbackProfile)
                if (generation != refreshGeneration || !mutableState.value.loggedIn) return@launch
                authorExtraVideos.remove(mid)
                mergeAuthorPage(mid, section.creatorName, section.creatorAvatar, page)
                updateCursor(mid) {
                    it.copy(
                        firstPageLoaded = true,
                        refreshing = false,
                        loadingMore = false,
                        nextPage = 2,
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
                        refreshing = false,
                        loadingMore = false,
                        error = error.message ?: "视频刷新失败",
                    )
                }
            }
        }
    }

    /** 在「全部关注」边栏内对指定 UP 主执行关注或取关，并保留条目以便误操作时一键重新关注。 */
    fun toggleCreatorFollow(mid: Long) {
        val current = mutableState.value
        if (mid <= 0L || !current.loggedIn || mid in current.followBusyMids) return
        val targetFollow = mid in current.unfollowedCreatorMids
        mutableState.update {
            it.copy(
                followBusyMids = it.followBusyMids + mid,
                followActionError = null,
            )
        }
        viewModelScope.launch {
            runCatching { setCreatorFollowing(mid, targetFollow) }
                .onSuccess { followed ->
                    mutableState.update { state ->
                        val nextUnfollowed = if (followed) {
                            state.unfollowedCreatorMids - mid
                        } else {
                            state.unfollowedCreatorMids + mid
                        }
                        state.copy(
                            unfollowedCreatorMids = nextUnfollowed,
                            followBusyMids = state.followBusyMids - mid,
                            followActionError = null,
                        )
                    }
                }
                .onFailure { error ->
                    mutableState.update { state ->
                        state.copy(
                            followBusyMids = state.followBusyMids - mid,
                            followActionError = error.message ?: "关注状态更新失败",
                        )
                    }
                }
        }
    }

    fun clearFollowActionError() {
        mutableState.update { it.copy(followActionError = null) }
    }

    fun loadMoreAuthorVideos(mid: Long) {
        val stateSnapshot = mutableState.value
        if (mid <= 0L || !stateSnapshot.loggedIn || mid == stateSnapshot.currentUserMid) return
        val section = stateSnapshot.authorSections.firstOrNull {
            it.kind == FollowingTabKind.AUTHOR && it.mid == mid
        } ?: return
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

    private fun ensureSelectedAuthorLoaded(section: FollowingAuthorSection) {
        if (section.kind != FollowingTabKind.AUTHOR) return
        val mid = section.mid
        if (mid <= 0L || mid == mutableState.value.currentUserMid) return
        val cursor = authorCursors[mid] ?: AuthorSectionCursor()
        if (!cursor.firstPageLoaded && !cursor.loadingMore && cursor.nextPage == 1) {
            loadMoreAuthorVideos(mid)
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
                creatorAvatar = video.creatorAvatar.ifBlank { page.profile.avatarUrl }.ifBlank { fallbackAvatar },
                viewCount = video.viewCount,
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
                    allKnownCreators = emptyList(),
                    creatorGroups = latestCreatorGroups,
                )
            } else {
                val sections = groupAuthorSections(
                    feedVideos = state.videos,
                    followedCreators = state.followedCreators,
                    extraVideos = authorExtraVideos,
                    cursors = authorCursors,
                    excludedMid = state.currentUserMid,
                    creatorAffinities = latestCreatorAffinities,
                    creatorGroups = latestCreatorGroups,
                    dynamicHasMore = state.dynamicHasMore,
                    loadingMoreDynamic = state.loadingMoreDynamic,
                )
                val resolvedKey = resolveSelectedAuthorKey(sections, selectedAuthorKey)
                val selectionChanged = resolvedKey != selectedAuthorKey
                selectedAuthorKey = resolvedKey
                val selected = sections.firstOrNull { it.sectionKey == resolvedKey }
                if (selected != null && selectionChanged) {
                    autoSelectTarget = selected
                }
                state.copy(
                    creatorGroups = latestCreatorGroups,
                    allKnownCreators = collectKnownCreators(sections, state.followedCreators),
                    authorSections = sections,
                    selectedAuthorKey = resolvedKey,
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
                    creatorGroups = latestCreatorGroups,
                    dynamicHasMore = feed.dynamicHasMore,
                    loadingMoreDynamic = feed.loadingMoreDynamic,
                )
                val resolvedKey = resolveSelectedAuthorKey(sections, selectedAuthorKey)
                selectedAuthorKey = resolvedKey
                val selected = sections.firstOrNull { it.sectionKey == resolvedKey }
                if (selected != null) {
                    autoSelectTarget = selected
                }
                state.copy(
                    videos = visibleFeedVideos,
                    followedCreators = visibleCreators,
                    allKnownCreators = collectKnownCreators(sections, visibleCreators),
                    creatorGroups = latestCreatorGroups,
                    authorSections = sections,
                    selectedAuthorKey = resolvedKey,
                    refreshing = feed.loading,
                    loadingMoreFollowing = feed.loadingMore,
                    followingHasMore = feed.hasMore,
                    loadingMoreDynamic = feed.loadingMoreDynamic,
                    dynamicHasMore = feed.dynamicHasMore,
                    lastRefreshedEpochMillis = feed.lastRefreshedEpochMillis,
                    error = feed.error ?: state.error.takeUnless { current ->
                        current?.contains("关注更新") == true || current?.contains("关注动态") == true
                    },
                )
            } else {
                selectedAuthorKey = null
                state.copy(
                    videos = emptyList(),
                    followedCreators = emptyList(),
                    allKnownCreators = emptyList(),
                    creatorGroups = latestCreatorGroups,
                    authorSections = emptyList(),
                    selectedAuthorKey = null,
                    refreshing = false,
                    loadingMoreFollowing = false,
                    followingHasMore = false,
                    loadingMoreDynamic = false,
                    dynamicHasMore = false,
                )
            }
        }
        autoSelectTarget?.let(::ensureSelectedAuthorLoaded)
    }

    private fun resetSessionState() {
        refreshGeneration += 1
        refreshJob?.cancel()
        refreshJob = null
        loadMoreFollowingJob?.cancel()
        loadMoreFollowingJob = null
        loadMoreDynamicJob?.cancel()
        loadMoreDynamicJob = null
        clearAuthorMemory()
        mutableState.value = HomeUiState(
            checkingAccount = false,
            creatorGroups = latestCreatorGroups,
        )
    }

    private fun clearAuthorMemory() {
        authorJobs.values.forEach { it.cancel() }
        authorJobs.clear()
        authorExtraVideos.clear()
        authorCursors.clear()
        selectedAuthorKey = null
    }

    companion object {
        const val AUTHOR_PAGE_SIZE = 20
        const val ALL_SECTION_KEY = "all"

        fun groupSectionKey(groupId: Long): String = "group:$groupId"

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
                        viewCount = existing.viewCount.takeIf { it > 0L } ?: candidate.viewCount,
                        seasonId = existing.seasonId.takeIf { it > 0L } ?: candidate.seasonId,
                        seasonTitle = existing.seasonTitle.ifBlank { candidate.seasonTitle },
                        seasonCoverUrl = existing.seasonCoverUrl.ifBlank { candidate.seasonCoverUrl },
                        seasonEpCount = existing.seasonEpCount.takeIf { it > 0 } ?: candidate.seasonEpCount,
                    )
                }
            }
            return merged.values.sortedByDescending { it.publishedAtEpochSeconds }
        }

        internal fun groupAuthorSections(
            feedVideos: List<SubscriptionVideo>,
            followedCreators: List<FollowedCreator> = emptyList(),
            extraVideos: Map<Long, List<SubscriptionVideo>>,
            cursors: Map<Long, AuthorSectionCursor>,
            excludedMid: Long = 0L,
            creatorAffinities: Map<Long, Float> = emptyMap(),
            creatorGroups: List<CreatorGroup> = emptyList(),
            dynamicHasMore: Boolean = false,
            loadingMoreDynamic: Boolean = false,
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
                    kind = FollowingTabKind.AUTHOR,
                    initialLoading = !cursor.firstPageLoaded && cursor.loadingMore && merged.isEmpty(),
                    refreshing = cursor.refreshing,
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
                        kind = FollowingTabKind.AUTHOR,
                        initialLoading = !cursor.firstPageLoaded && cursor.loadingMore && videos.isEmpty(),
                        refreshing = cursor.refreshing,
                        loadingMore = cursor.loadingMore,
                        hasMore = cursor.hasMore,
                        nextPage = cursor.nextPage,
                        error = cursor.error,
                    )
                }
                .sortedByDescending { watchPriorityTier(creatorAffinities[it.mid] ?: 0f) }

            val authorTabs = tier0 + tier1
            if (authorTabs.isEmpty() && creatorGroups.isEmpty()) {
                return emptyList()
            }

            val avatarByMid = buildMap<Long, String> {
                authorTabs.forEach { tab ->
                    if (tab.mid > 0L && tab.creatorAvatar.isNotBlank()) {
                        put(tab.mid, tab.creatorAvatar)
                    }
                }
                visibleCreators.forEach { creator ->
                    if (creator.mid > 0L && creator.avatarUrl.isNotBlank()) {
                        putIfAbsent(creator.mid, creator.avatarUrl)
                    }
                }
            }

            val allVideos = mergeDistinctVideos(visibleFeed, emptyList())
            val allTab = FollowingAuthorSection(
                mid = 0L,
                sectionKey = ALL_SECTION_KEY,
                creatorName = "所有",
                creatorAvatar = "",
                latestPublishedAtEpochSeconds = allVideos.maxOfOrNull { it.publishedAtEpochSeconds } ?: 0L,
                videos = allVideos,
                kind = FollowingTabKind.ALL,
                loadingMore = loadingMoreDynamic,
                hasMore = dynamicHasMore,
            )

            val groupTabs = creatorGroups.map { group ->
                val memberSet = group.memberMids.toHashSet()
                val feedMatches = visibleFeed.filter { it.creatorId in memberSet }
                val extraMatches = group.memberMids.flatMap { mid -> extraVideos[mid].orEmpty() }
                val mergedGroupVideos = mergeDistinctVideos(feedMatches, extraMatches)
                val avatars = group.memberMids
                    .mapNotNull { mid -> avatarByMid[mid]?.takeIf { it.isNotBlank() } }
                    .distinct()
                    .take(4)
                FollowingAuthorSection(
                    mid = 0L,
                    sectionKey = groupSectionKey(group.id),
                    creatorName = group.name,
                    creatorAvatar = avatars.firstOrNull().orEmpty(),
                    latestPublishedAtEpochSeconds = mergedGroupVideos.maxOfOrNull { it.publishedAtEpochSeconds } ?: 0L,
                    videos = mergedGroupVideos,
                    kind = FollowingTabKind.GROUP,
                    groupId = group.id,
                    memberMids = group.memberMids,
                    memberAvatars = avatars,
                    loadingMore = loadingMoreDynamic,
                    hasMore = dynamicHasMore,
                )
            }

            return listOf(allTab) + groupTabs + authorTabs
        }

        private fun collectKnownCreators(
            sections: List<FollowingAuthorSection>,
            followedCreators: List<FollowedCreator>,
        ): List<FollowedCreator> {
            val map = linkedMapOf<Long, FollowedCreator>()
            sections.forEach { tab ->
                if (tab.kind == FollowingTabKind.AUTHOR && tab.mid > 0L) {
                    map[tab.mid] = FollowedCreator(
                        mid = tab.mid,
                        name = tab.creatorName,
                        avatarUrl = tab.creatorAvatar,
                    )
                }
            }
            followedCreators.forEach { creator ->
                if (creator.mid > 0L) {
                    map.putIfAbsent(creator.mid, creator)
                }
            }
            return map.values.toList()
        }

        private fun sectionKeyFor(video: SubscriptionVideo): String = when {
            video.creatorId > 0L -> "mid:${video.creatorId}"
            video.creatorName.isNotBlank() -> "name:${video.creatorName}"
            else -> "bvid:${video.bvid}"
        }
    }
}
