package com.smdaf.app.feature.video

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smdaf.app.data.bilibili.LoginRequiredException
import com.smdaf.app.data.bilibili.PlaybackSource
import com.smdaf.app.di.AppContainer
import com.smdaf.app.domain.CommentFilterResult
import com.smdaf.app.domain.CommentSummary
import com.smdaf.app.domain.DiscussionComment
import com.smdaf.app.domain.LibraryVideo
import com.smdaf.app.domain.PlaybackPlaylist
import com.smdaf.app.domain.PlayerAspectMode
import com.smdaf.app.domain.PlaylistItem
import com.smdaf.app.domain.PlaylistSourceType
import com.smdaf.app.domain.RecommendationBatch
import com.smdaf.app.domain.SmdafSettings
import com.smdaf.app.domain.VideoDetail
import com.smdaf.app.feature.video.player.playerTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class VideoUiState(
    val loading: Boolean = true,
    val detail: VideoDetail? = null,
    val playback: PlaybackSource? = null,
    val playbackRevision: Int = 0,
    val playbackError: String? = null,
    val error: String? = null,
    val isFollowed: Boolean = false,
    val followLoading: Boolean = false,
    val followError: String? = null,
    val followRequiresLogin: Boolean = false,
    val isFavorite: Boolean = false,
    val isLiked: Boolean = false,
    val favoriteCategory: String = "",
    val availableCategories: List<String> = emptyList(),
    val playerSingleLoop: Boolean = false,
    val autoPlayOnOpen: Boolean = false,
    val miniPlayerOnExit: Boolean = false,
    val autoPlayPlaylistSwitch: Boolean = true,
    val playerAspectMode: PlayerAspectMode = PlayerAspectMode.FIT,
    val backgroundPlayback: Boolean = false,
    val commentsVisible: Boolean = false,
    val commentsLoading: Boolean = false,
    val commentsLoaded: Boolean = false,
    val comments: List<DiscussionComment> = emptyList(),
    val rawCommentCount: Int = 0,
    val filteredCommentCount: Int = 0,
    val commentsError: String? = null,
    val summaryLoading: Boolean = false,
    val summary: CommentSummary? = null,
    val summaryError: String? = null,
    val activePlaylist: PlaybackPlaylist? = null,
    val recommendations: RecommendationBatch? = null,
    val recommendationsLoading: Boolean = false,
    val recommendationsError: String? = null,
)

class VideoViewModel(
    private val bvid: String,
    private val loadVideoDetail: suspend (String) -> VideoDetail,
    private val loadPlayback: suspend (VideoDetail) -> PlaybackSource,
    private val loadFilteredComments: suspend (VideoDetail) -> CommentFilterResult,
    private val summarizeDiscussion: suspend (VideoDetail) -> CommentSummary,
    private val followStates: StateFlow<Map<Long, Boolean>>,
    private val loadFollowState: suspend (Long) -> Boolean,
    private val setFollowing: suspend (Long, Boolean) -> Boolean,
    private val recordHistory: suspend (LibraryVideo) -> Unit = {},
    private val isFavoriteFlow: Flow<Boolean> = emptyFlow(),
    private val saveFavorite: suspend (LibraryVideo, Boolean) -> Unit = { _, _ -> },
    private val settingsFlow: Flow<SmdafSettings> = emptyFlow(),
    private val saveSingleLoop: suspend (Boolean) -> Unit = {},
    private val saveAutoPlayOnOpen: suspend (Boolean) -> Unit = {},
    private val saveMiniPlayerOnExit: suspend (Boolean) -> Unit = {},
    private val saveAutoPlayPlaylistSwitch: suspend (Boolean) -> Unit = {},
    private val saveAspectMode: suspend (PlayerAspectMode) -> Unit = {},
    private val saveBackgroundPlayback: suspend (Boolean) -> Unit = {},
    private val isLikedFlow: Flow<Boolean> = emptyFlow(),
    private val saveLiked: suspend (LibraryVideo, Boolean) -> Unit = { _, _ -> },
    private val favoriteCategoryFlow: Flow<String?> = emptyFlow(),
    private val favoriteCategoriesFlow: Flow<List<String>> = emptyFlow(),
    private val saveFavoriteWithCategory: suspend (LibraryVideo, Boolean, String) -> Unit = { video, enabled, _ ->
        saveFavorite(video, enabled)
    },
    private val assignFavoriteCategoryAction: suspend (String, String) -> Unit = { _, _ -> },
    private val createCategoryAction: suspend (String) -> Unit = {},
    private val refreshPlayback: suspend (VideoDetail) -> PlaybackSource = loadPlayback,
    private val activePlaylistFlow: Flow<PlaybackPlaylist?> = emptyFlow(),
    private val startPlaylistAction: (PlaybackPlaylist, Int) -> Unit = { _, _ -> },
    private val toggleReverseOrderAction: () -> Unit = {},
    private val syncQueueOnOpen: (String) -> Unit = {},
    private val loadRecommendations: (suspend (VideoDetail, Boolean) -> RecommendationBatch)? = null,
    private val loadRecommendationsProgressive: (
        suspend (VideoDetail, Boolean, (RecommendationBatch) -> Unit) -> RecommendationBatch
    )? = null,
    private val autoLoadRecommendations: Boolean = true,
) : ViewModel() {
    constructor(
        bvid: String,
        loadVideoDetail: suspend (String) -> VideoDetail,
        loadPlayback: suspend (VideoDetail) -> PlaybackSource,
        loadFilteredComments: suspend (VideoDetail) -> CommentFilterResult,
        summarizeDiscussion: suspend (VideoDetail) -> CommentSummary,
    ) : this(
        bvid = bvid,
        loadVideoDetail = loadVideoDetail,
        loadPlayback = loadPlayback,
        loadFilteredComments = loadFilteredComments,
        summarizeDiscussion = summarizeDiscussion,
        followStates = MutableStateFlow(emptyMap()),
        loadFollowState = { false },
        setFollowing = { _, follow -> follow },
    )

    constructor(
        bvid: String,
        loadVideoDetail: suspend (String) -> VideoDetail,
        loadPlayback: suspend (VideoDetail) -> PlaybackSource,
        loadFilteredComments: suspend (VideoDetail) -> CommentFilterResult,
        summarizeDiscussion: suspend (VideoDetail) -> CommentSummary,
        followStates: StateFlow<Map<Long, Boolean>>,
        loadFollowState: suspend (Long) -> Boolean,
        setFollowing: suspend (Long, Boolean) -> Boolean,
    ) : this(
        bvid = bvid,
        loadVideoDetail = loadVideoDetail,
        loadPlayback = loadPlayback,
        loadFilteredComments = loadFilteredComments,
        summarizeDiscussion = summarizeDiscussion,
        followStates = followStates,
        loadFollowState = loadFollowState,
        setFollowing = setFollowing,
        recordHistory = {},
    )

    constructor(container: AppContainer, bvid: String) : this(
        bvid = bvid,
        loadVideoDetail = container.bilibiliApi::videoDetail,
        loadPlayback = { detail ->
            container.playbackResolver.resolve(detail.bvid, detail.cid)
        },
        loadFilteredComments = { detail -> container.discussions.loadFiltered(detail) },
        summarizeDiscussion = { detail -> container.discussions.summarize(detail) },
        followStates = container.authors.followStates,
        loadFollowState = container.authors::loadFollowState,
        setFollowing = container.authors::setFollowing,
        recordHistory = container.library::record,
        isFavoriteFlow = container.library.isFavorite(bvid),
        saveFavorite = { video, enabled -> container.library.setFavorite(video, enabled) },
        settingsFlow = container.settings.settings,
        saveSingleLoop = container.settings::setPlayerSingleLoop,
        saveAutoPlayOnOpen = container.settings::setAutoPlayOnOpen,
        saveMiniPlayerOnExit = container.settings::setMiniPlayerOnExit,
        saveAutoPlayPlaylistSwitch = container.settings::setAutoPlayPlaylistSwitch,
        saveAspectMode = container.settings::setPlayerAspectMode,
        saveBackgroundPlayback = container.settings::setBackgroundPlayback,
        isLikedFlow = container.library.isLiked(bvid),
        saveLiked = container.library::setLiked,
        favoriteCategoryFlow = container.library.favoriteCategoryOf(bvid),
        favoriteCategoriesFlow = container.library.favoriteCategories,
        saveFavoriteWithCategory = container.library::setFavorite,
        assignFavoriteCategoryAction = container.library::assignFavoriteCategory,
        createCategoryAction = container.library::createCategory,
        refreshPlayback = { detail ->
            container.playbackResolver.resolve(detail.bvid, detail.cid, forceRefresh = true)
        },
        activePlaylistFlow = container.playbackQueue.activePlaylist,
        startPlaylistAction = { playlist, startIndex ->
            container.playbackQueue.startPlaylist(playlist, startIndex = startIndex)
        },
        toggleReverseOrderAction = container.playbackQueue::toggleReverseOrder,
        syncQueueOnOpen = container.playbackQueue::syncStandaloneOpen,
        loadRecommendations = { detail, force ->
            container.recommendations.recommendForVideo(
                bvid = detail.bvid,
                fallbackTitle = detail.title,
                fallbackDurationSeconds = detail.durationSeconds,
                fallbackCreatorMid = detail.creatorId,
                forceRefresh = force,
            )
        },
        loadRecommendationsProgressive = { detail, force, onPreliminary ->
            container.recommendations.recommendForVideo(
                bvid = detail.bvid,
                fallbackTitle = detail.title,
                fallbackDurationSeconds = detail.durationSeconds,
                fallbackCreatorMid = detail.creatorId,
                forceRefresh = force,
                onPreliminary = onPreliminary,
            )
        },
    )

    private val mutableState = MutableStateFlow(VideoUiState())
    val state: StateFlow<VideoUiState> = mutableState.asStateFlow()
    val videoBvid: String
        get() = bvid
    private var loadJob: Job? = null
    private var followJob: Job? = null
    private var recommendJob: Job? = null

    init {
        syncQueueOnOpen(bvid)
        viewModelScope.launch {
            activePlaylistFlow.collect { playlist ->
                mutableState.update { it.copy(activePlaylist = playlist) }
            }
        }
        viewModelScope.launch {
            followStates.collect { states ->
                val mid = mutableState.value.detail?.creatorId ?: return@collect
                val followed = states[mid] ?: return@collect
                mutableState.update { it.copy(isFollowed = followed) }
            }
        }
        viewModelScope.launch {
            isFavoriteFlow.collect { favored ->
                mutableState.update { it.copy(isFavorite = favored) }
            }
        }
        viewModelScope.launch {
            isLikedFlow.collect { liked ->
                mutableState.update { it.copy(isLiked = liked) }
            }
        }
        viewModelScope.launch {
            favoriteCategoryFlow.collect { category ->
                if (category != null) {
                    mutableState.update { it.copy(favoriteCategory = category) }
                }
            }
        }
        viewModelScope.launch {
            favoriteCategoriesFlow.collect { categories ->
                mutableState.update { it.copy(availableCategories = categories) }
            }
        }
        viewModelScope.launch {
            settingsFlow.collect { settings ->
                mutableState.update {
                    it.copy(
                        playerSingleLoop = settings.playerSingleLoop,
                        autoPlayOnOpen = settings.autoPlayOnOpen,
                        miniPlayerOnExit = settings.miniPlayerOnExit,
                        autoPlayPlaylistSwitch = settings.autoPlayPlaylistSwitch,
                        playerAspectMode = settings.playerAspectMode,
                        backgroundPlayback = settings.backgroundPlayback,
                    )
                }
            }
        }
        load()
    }

    fun load() {
        if (loadJob?.isActive == true) return
        loadJob = viewModelScope.launch {
            mutableState.update { current ->
                VideoUiState(
                    loading = true,
                    isFavorite = current.isFavorite,
                    isLiked = current.isLiked,
                    favoriteCategory = current.favoriteCategory,
                    availableCategories = current.availableCategories,
                    playerSingleLoop = current.playerSingleLoop,
                    autoPlayOnOpen = current.autoPlayOnOpen,
                    miniPlayerOnExit = current.miniPlayerOnExit,
                    autoPlayPlaylistSwitch = current.autoPlayPlaylistSwitch,
                    playerAspectMode = current.playerAspectMode,
                    backgroundPlayback = current.backgroundPlayback,
                    activePlaylist = current.activePlaylist,
                )
            }
            val detail = runCatching { loadVideoDetail(bvid) }
                .getOrElse { error ->
                    mutableState.update {
                        it.copy(loading = false, error = error.message ?: "视频加载失败")
                    }
                    return@launch
                }
            val initialFollow = followStates.value[detail.creatorId] ?: false
            mutableState.update { it.copy(detail = detail, isFollowed = initialFollow) }
            launch {
                runCatching { recordHistory(detail.toLibraryVideo(System.currentTimeMillis())) }
            }
            if (autoLoadRecommendations && (loadRecommendationsProgressive != null || loadRecommendations != null)) {
                fetchRecommendations(detail, forceRefresh = false)
            }
            if (detail.creatorId > 0L) {
                launch {
                    val followed = runCatching { loadFollowState(detail.creatorId) }.getOrNull()
                    if (followed != null) {
                        mutableState.update { it.copy(isFollowed = followed) }
                    }
                }
            }
            resolvePlayback(detail)
        }
    }

    fun toggleFavorite() {
        val current = mutableState.value
        val detail = current.detail ?: return
        val target = !current.isFavorite
        mutableState.update { it.copy(isFavorite = target) }
        viewModelScope.launch {
            runCatching {
                saveFavoriteWithCategory(
                    detail.toLibraryVideo(System.currentTimeMillis(), current.favoriteCategory),
                    target,
                    current.favoriteCategory,
                )
            }.onFailure {
                mutableState.update { it.copy(isFavorite = !target) }
            }
        }
    }

    fun toggleLike() {
        val current = mutableState.value
        val detail = current.detail ?: return
        val target = !current.isLiked
        mutableState.update { it.copy(isLiked = target) }
        viewModelScope.launch {
            runCatching {
                saveLiked(detail.toLibraryVideo(System.currentTimeMillis()), target)
            }.onFailure {
                mutableState.update { it.copy(isLiked = !target) }
            }
        }
    }

    fun selectFavoriteCategory(category: String) {
        val current = mutableState.value
        val detail = current.detail ?: return
        val normalized = category.trim()
        val prevFav = current.isFavorite
        val prevCategory = current.favoriteCategory
        mutableState.update { it.copy(isFavorite = true, favoriteCategory = normalized) }
        viewModelScope.launch {
            runCatching {
                if (prevFav) {
                    assignFavoriteCategoryAction(detail.bvid, normalized)
                } else {
                    saveFavoriteWithCategory(
                        detail.toLibraryVideo(System.currentTimeMillis(), normalized),
                        true,
                        normalized,
                    )
                }
            }.onFailure {
                mutableState.update { it.copy(isFavorite = prevFav, favoriteCategory = prevCategory) }
            }
        }
    }

    fun createAndSelectCategory(name: String) {
        val trimmed = name.trim()
        if (trimmed.isBlank()) return
        val detail = mutableState.value.detail ?: return
        val updatedList = (mutableState.value.availableCategories + trimmed).distinct()
        mutableState.update {
            it.copy(
                availableCategories = updatedList,
                isFavorite = true,
                favoriteCategory = trimmed,
            )
        }
        viewModelScope.launch {
            runCatching {
                createCategoryAction(trimmed)
                if (mutableState.value.isFavorite) {
                    assignFavoriteCategoryAction(detail.bvid, trimmed)
                }
                saveFavoriteWithCategory(
                    detail.toLibraryVideo(System.currentTimeMillis(), trimmed),
                    true,
                    trimmed,
                )
            }
        }
    }

    fun setSingleLoop(enabled: Boolean) {
        mutableState.update { it.copy(playerSingleLoop = enabled) }
        viewModelScope.launch { saveSingleLoop(enabled) }
    }

    fun setAutoPlayOnOpen(enabled: Boolean) {
        mutableState.update { it.copy(autoPlayOnOpen = enabled) }
        viewModelScope.launch { saveAutoPlayOnOpen(enabled) }
    }

    fun setMiniPlayerOnExit(enabled: Boolean) {
        mutableState.update { it.copy(miniPlayerOnExit = enabled) }
        viewModelScope.launch { saveMiniPlayerOnExit(enabled) }
    }

    fun setAutoPlayPlaylistSwitch(enabled: Boolean) {
        mutableState.update { it.copy(autoPlayPlaylistSwitch = enabled) }
        viewModelScope.launch { saveAutoPlayPlaylistSwitch(enabled) }
    }

    fun setAspectMode(mode: PlayerAspectMode) {
        mutableState.update { it.copy(playerAspectMode = mode) }
        viewModelScope.launch { saveAspectMode(mode) }
    }

    fun setBackgroundPlayback(enabled: Boolean) {
        mutableState.update { it.copy(backgroundPlayback = enabled) }
        viewModelScope.launch { saveBackgroundPlayback(enabled) }
    }

    fun toggleFollow() {
        val current = mutableState.value
        val mid = current.detail?.creatorId ?: return
        if (mid <= 0L || current.followLoading || followJob?.isActive == true) return
        val targetFollow = !current.isFollowed
        followJob = viewModelScope.launch {
            mutableState.update {
                it.copy(followLoading = true, followError = null, followRequiresLogin = false)
            }
            try {
                val actualFollow = setFollowing(mid, targetFollow)
                mutableState.update {
                    it.copy(
                        isFollowed = actualFollow,
                        followLoading = false,
                        followError = null,
                        followRequiresLogin = false,
                    )
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: LoginRequiredException) {
                mutableState.update {
                    it.copy(
                        followLoading = false,
                        followError = error.message ?: "请先登录 B 站后再关注",
                        followRequiresLogin = true,
                    )
                }
            } catch (error: Exception) {
                mutableState.update {
                    it.copy(
                        followLoading = false,
                        followError = error.message ?: "关注操作失败",
                        followRequiresLogin = false,
                    )
                }
            }
        }
    }

    fun clearFollowError() {
        mutableState.update { it.copy(followError = null, followRequiresLogin = false) }
    }

    fun retryPlayback() {
        if (loadJob?.isActive == true) return
        val detail = mutableState.value.detail ?: return
        loadJob = viewModelScope.launch {
            mutableState.update { it.copy(loading = true, playback = null, playbackError = null) }
            resolvePlayback(detail, forceRefresh = true)
        }
    }

    private suspend fun resolvePlayback(detail: VideoDetail, forceRefresh: Boolean = false) {
        try {
            val source = if (forceRefresh) refreshPlayback(detail) else loadPlayback(detail)
            mutableState.update {
                it.copy(loading = false, playback = source, playbackError = null, playbackRevision = it.playbackRevision + 1)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            mutableState.update {
                it.copy(
                    loading = false,
                    playbackError = error.message ?: "当前视频无法播放",
                )
            }
        }
    }

    fun openComments() {
        val current = mutableState.value
        if (current.commentsLoading) return
        val detail = current.detail ?: return
        if (current.commentsLoaded) {
            if (!current.commentsVisible) {
                mutableState.update { it.copy(commentsVisible = true) }
            }
            return
        }
        loadComments(detail)
    }

    fun toggleComments() {
        if (mutableState.value.commentsLoading) return
        if (mutableState.value.commentsVisible) {
            mutableState.update { it.copy(commentsVisible = false) }
            return
        }
        val detail = mutableState.value.detail ?: return
        if (mutableState.value.commentsLoaded) {
            mutableState.update { it.copy(commentsVisible = true) }
            return
        }
        loadComments(detail)
    }

    fun retryComments() {
        if (mutableState.value.commentsLoading) return
        val detail = mutableState.value.detail ?: return
        loadComments(detail)
    }

    fun summarize() {
        if (mutableState.value.summaryLoading) return
        val detail = mutableState.value.detail ?: return
        mutableState.update {
            it.copy(summaryLoading = true, summaryError = null)
        }
        viewModelScope.launch {
            runCatching { summarizeDiscussion(detail) }
                .onSuccess { summary ->
                    mutableState.update {
                        it.copy(summaryLoading = false, summary = summary, summaryError = null)
                    }
                }
                .onFailure { error ->
                    mutableState.update {
                        it.copy(
                            summaryLoading = false,
                            summaryError = error.message ?: "讨论提炼失败",
                        )
                    }
                }
        }
    }

    fun togglePlaylistReverse() {
        toggleReverseOrderAction()
    }

    fun syncActivePlaylistForCurrentVideo() {
        syncQueueOnOpen(bvid)
    }

    fun activateSeasonPlaylist(): PlaybackPlaylist? {
        val seasonPlaylist = buildSeasonPlaylist() ?: return null
        startPlaylistAction(seasonPlaylist, seasonPlaylist.currentIndex)
        mutableState.update { it.copy(activePlaylist = seasonPlaylist) }
        return seasonPlaylist
    }

    fun retryRecommendations() {
        if (mutableState.value.recommendationsLoading) return
        val detail = mutableState.value.detail ?: return
        if (loadRecommendationsProgressive == null && loadRecommendations == null) return
        fetchRecommendations(detail, forceRefresh = true)
    }

    fun buildSeasonPlaylist(startBvid: String = bvid): PlaybackPlaylist? {
        val detail = mutableState.value.detail ?: return null
        val season = detail.ugcSeason ?: return null
        if (season.episodes.isEmpty()) return null
        return PlaybackPlaylist(
            id = "season-${season.seasonId}",
            title = season.title,
            subtitle = detail.creatorName,
            sourceType = PlaylistSourceType.AUTHOR_COLLECTION,
            items = season.episodes,
            reverseOrder = true,
        ).jumpTo(startBvid)
    }

    fun buildRecommendedMixPlaylist(startBvid: String = bvid): PlaybackPlaylist? {
        val detail = mutableState.value.detail ?: return null
        val recs = mutableState.value.recommendations?.items.orEmpty()
        if (recs.isEmpty()) return null
        val seedItem = PlaylistItem(
            bvid = detail.bvid,
            title = detail.title,
            creatorName = detail.creatorName,
            creatorId = detail.creatorId,
            coverUrl = detail.coverUrl,
            durationText = if (detail.durationSeconds > 0) playerTime(detail.durationSeconds * 1000L) else "",
            publishedAtEpochSeconds = detail.publishedAtEpochSeconds,
        )
        val recItems = recs.map { rec ->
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
        return PlaybackPlaylist(
            id = "mix-${detail.bvid}",
            title = detail.title.take(16),
            subtitle = detail.creatorName,
            sourceType = PlaylistSourceType.RECOMMENDED_MIX,
            items = merged,
            reverseOrder = false,
        ).jumpTo(startBvid)
    }

    private fun fetchRecommendations(detail: VideoDetail, forceRefresh: Boolean) {
        val progressive = loadRecommendationsProgressive
        val loader = loadRecommendations
        if (progressive == null && loader == null) return
        recommendJob?.cancel()
        mutableState.update { it.copy(recommendationsLoading = true, recommendationsError = null) }
        recommendJob = viewModelScope.launch {
            try {
                val batch = if (progressive != null) {
                    progressive(detail, forceRefresh) { preliminary ->
                        mutableState.update {
                            it.copy(
                                recommendations = preliminary,
                                recommendationsLoading = false,
                                recommendationsError = null,
                            )
                        }
                    }
                } else {
                    loader!!.invoke(detail, forceRefresh)
                }
                mutableState.update {
                    it.copy(
                        recommendations = batch,
                        recommendationsLoading = false,
                        recommendationsError = null,
                    )
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                mutableState.update {
                    it.copy(
                        recommendationsLoading = false,
                        recommendationsError = error.message ?: "相关推荐加载失败",
                    )
                }
            }
        }
    }

    private fun loadComments(detail: VideoDetail) {
        mutableState.update {
            it.copy(
                commentsLoading = true,
                commentsVisible = true,
                commentsError = null,
            )
        }
        viewModelScope.launch {
            try {
                val result = loadFilteredComments(detail)
                mutableState.update {
                    it.copy(
                        commentsLoading = false,
                        commentsLoaded = true,
                        comments = result.kept,
                        rawCommentCount = result.rawCount,
                        filteredCommentCount = result.dropped.size,
                        commentsError = null,
                    )
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                mutableState.update {
                    it.copy(
                        commentsLoading = false,
                        commentsLoaded = false,
                        commentsError = error.message ?: "评论加载失败",
                    )
                }
            }
        }
    }
}

internal fun VideoDetail.toLibraryVideo(
    viewedAtEpochMillis: Long,
    category: String = "",
) = LibraryVideo(
    bvid = bvid,
    title = title,
    creatorName = creatorName,
    creatorId = creatorId,
    coverUrl = coverUrl,
    durationText = if (durationSeconds > 0) playerTime(durationSeconds * 1000L) else "",
    viewedAtEpochMillis = viewedAtEpochMillis,
    category = category,
)
