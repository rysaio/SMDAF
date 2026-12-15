package com.smdaf.app.feature.video

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smdaf.app.data.bilibili.LoginRequiredException
import com.smdaf.app.data.bilibili.PlaybackSource
import com.smdaf.app.data.playlist.QueueRemoveResult
import com.smdaf.app.domain.CommentFilterResult
import com.smdaf.app.domain.CommentSummary
import com.smdaf.app.domain.DiscussionComment
import com.smdaf.app.domain.LibraryVideo
import com.smdaf.app.domain.PlaybackPlaylist
import com.smdaf.app.domain.PlayerAspectMode
import com.smdaf.app.domain.PlayerEngineType
import com.smdaf.app.domain.PlaylistItem
import com.smdaf.app.domain.PlaylistSourceType
import com.smdaf.app.domain.RecommendationBatch
import com.smdaf.app.domain.SmdafSettings
import com.smdaf.app.domain.VideoCodecPreference
import com.smdaf.app.domain.VideoDetail
import com.smdaf.app.feature.video.player.ui.playerTime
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
    val selectedCid: Long = 0L,
    val playbackCid: Long = 0L,
    val pageSwitching: Boolean = false,
    val playback: PlaybackSource? = null,
    val playbackRevision: Int = 0,
    val playbackError: String? = null,
    val error: String? = null,
    val isFollowed: Boolean = false,
    val followLoading: Boolean = false,
    val followError: String? = null,
    val followRequiresLogin: Boolean = false,
    val staffFollowStates: Map<Long, Boolean> = emptyMap(),
    val staffFollowLoadingMids: Set<Long> = emptySet(),
    val isFavorite: Boolean = false,
    val isLiked: Boolean = false,
    val favoriteCategory: String = "",
    val availableCategories: List<String> = emptyList(),
    val playerSingleLoop: Boolean = false,
    val playerListLoop: Boolean = false,
    val autoPlayOnOpen: Boolean = true,
    val miniPlayerOnExit: Boolean = true,
    val keepMiniPlayerOnNewVideo: Boolean = true,
    val playerAspectMode: PlayerAspectMode = PlayerAspectMode.FIT,
    val playerPlaybackSpeed: Float = 1f,
    val backgroundPlayback: Boolean = false,
    val playerVolume: Float = 1f,
    val volumeEqualizerEnabled: Boolean = true,
    val videoCodecPreference: VideoCodecPreference = VideoCodecPreference.AUTO,
    val playerEngine: PlayerEngineType = PlayerEngineType.MEDIA3,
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
    val activeNativeCollection: PlaybackPlaylist? = null,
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
    private val saveListLoop: suspend (Boolean) -> Unit = {},
    private val saveAutoPlayOnOpen: suspend (Boolean) -> Unit = {},
    private val saveMiniPlayerOnExit: suspend (Boolean) -> Unit = {},
    private val saveKeepMiniPlayerOnNewVideo: suspend (Boolean) -> Unit = {},
    private val saveAspectMode: suspend (PlayerAspectMode) -> Unit = {},
    private val saveBackgroundPlayback: suspend (Boolean) -> Unit = {},
    private val savePlayerVolume: suspend (Float) -> Unit = {},
    private val saveVolumeEqualizerEnabled: suspend (Boolean) -> Unit = {},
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
    private val activeNativeCollectionFlow: Flow<PlaybackPlaylist?> = emptyFlow(),
    private val startPlaylistAction: (PlaybackPlaylist, Int) -> Unit = { _, _ -> },
    private val moveQueueItemAction: (Int, Int) -> Unit = { _, _ -> },
    private val removeQueueItemAction: (Int) -> QueueRemoveResult? = { null },
    private val toggleReverseOrderAction: () -> Unit = {},
    private val updatePlaylistMetadata: (PlaylistItem) -> Unit = {},
    private val loadRecommendations: (suspend (VideoDetail, Boolean) -> RecommendationBatch)? = null,
    private val loadRecommendationsProgressive: (
        suspend (VideoDetail, Boolean, (RecommendationBatch) -> Unit) -> RecommendationBatch
    )? = null,
    private val autoLoadRecommendations: Boolean = true,
    private val loadPlaybackForCid: (suspend (VideoDetail, Long, Boolean) -> PlaybackSource)? = null,
    private val initialCid: () -> Long = { 0L },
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

    private val mutableState = MutableStateFlow(VideoUiState())
    val state: StateFlow<VideoUiState> = mutableState.asStateFlow()
    val videoBvid: String
        get() = bvid
    private var loadJob: Job? = null
    private var playbackJob: Job? = null
    private var followJob: Job? = null
    private val staffFollowJobs = mutableMapOf<Long, Job>()
    private var recommendJob: Job? = null
    private var localAspectModeOverride: PlayerAspectMode? = null
    private var lastGlobalAspectMode: PlayerAspectMode? = null

    init {
        viewModelScope.launch {
            activePlaylistFlow.collect { playlist ->
                mutableState.update { it.copy(activePlaylist = playlist) }
            }
        }
        viewModelScope.launch {
            activeNativeCollectionFlow.collect { collection ->
                mutableState.update { it.copy(activeNativeCollection = collection) }
            }
        }
        viewModelScope.launch {
            followStates.collect { states ->
                val detail = mutableState.value.detail ?: return@collect
                val mid = detail.creatorId
                val primaryFollowed = states[mid]
                val staffUpdates = detail.staff.mapNotNull { member ->
                    states[member.mid]?.let { member.mid to it }
                }
                if (primaryFollowed == null && staffUpdates.isEmpty()) return@collect
                mutableState.update { current ->
                    val mergedStaff = if (staffUpdates.isEmpty() && primaryFollowed == null) {
                        current.staffFollowStates
                    } else {
                        buildMap {
                            putAll(current.staffFollowStates)
                            if (primaryFollowed != null && mid > 0L) put(mid, primaryFollowed)
                            staffUpdates.forEach { (staffMid, followed) -> put(staffMid, followed) }
                        }
                    }
                    current.copy(
                        isFollowed = primaryFollowed ?: current.isFollowed,
                        staffFollowStates = mergedStaff,
                    )
                }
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
                val globalAspectChanged = lastGlobalAspectMode != null && lastGlobalAspectMode != settings.playerAspectMode
                lastGlobalAspectMode = settings.playerAspectMode
                if (globalAspectChanged) {
                    localAspectModeOverride = null
                }
                val effectiveAspectMode = localAspectModeOverride ?: settings.playerAspectMode
                mutableState.update {
                    it.copy(
                        playerSingleLoop = settings.playerSingleLoop,
                        playerListLoop = settings.playerListLoop,
                        autoPlayOnOpen = settings.autoPlayOnOpen,
                        miniPlayerOnExit = settings.miniPlayerOnExit,
                        keepMiniPlayerOnNewVideo = settings.keepMiniPlayerOnNewVideo,
                        playerAspectMode = effectiveAspectMode,
                        playerPlaybackSpeed = settings.playerPlaybackSpeed,
                        backgroundPlayback = settings.backgroundPlayback,
                        playerVolume = settings.playerVolume,
                        volumeEqualizerEnabled = settings.volumeEqualizerEnabled,
                        videoCodecPreference = settings.videoCodecPreference,
                        playerEngine = settings.playerEngine,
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
                    playerListLoop = current.playerListLoop,
                    autoPlayOnOpen = current.autoPlayOnOpen,
                    miniPlayerOnExit = current.miniPlayerOnExit,
                    keepMiniPlayerOnNewVideo = current.keepMiniPlayerOnNewVideo,
                    playerAspectMode = current.playerAspectMode,
                    playerPlaybackSpeed = current.playerPlaybackSpeed,
                    backgroundPlayback = current.backgroundPlayback,
                    playerVolume = current.playerVolume,
                    volumeEqualizerEnabled = current.volumeEqualizerEnabled,
                    videoCodecPreference = current.videoCodecPreference,
                    playerEngine = current.playerEngine,
                    activePlaylist = current.activePlaylist,
                    activeNativeCollection = current.activeNativeCollection,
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
            val initialStaffFollows = buildMap {
                if (detail.creatorId > 0L) {
                    followStates.value[detail.creatorId]?.let { put(detail.creatorId, it) }
                }
                detail.staff.forEach { member ->
                    followStates.value[member.mid]?.let { put(member.mid, it) }
                }
            }
            val preferredCid = initialCid()
                .takeIf { cid -> cid > 0L && detail.pages.any { it.cid == cid } }
                ?: detail.cid
            mutableState.update {
                it.copy(
                    detail = detail,
                    selectedCid = preferredCid,
                    pageSwitching = false,
                    isFollowed = initialFollow,
                    staffFollowStates = initialStaffFollows,
                )
            }
            updatePlaylistMetadata(
                PlaylistItem(
                    bvid = detail.bvid,
                    title = detail.title,
                    creatorName = detail.creatorName,
                    creatorId = detail.creatorId,
                    coverUrl = detail.coverUrl,
                    durationText = if (detail.durationSeconds > 0) playerTime(detail.durationSeconds * 1000L) else "",
                    publishedAtEpochSeconds = detail.publishedAtEpochSeconds,
                ),
            )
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
                        mutableState.update { current ->
                            current.copy(
                                isFollowed = followed,
                                staffFollowStates = current.staffFollowStates + (detail.creatorId to followed),
                            )
                        }
                    }
                }
            }
            if (detail.staff.size > 1) {
                detail.staff
                    .asSequence()
                    .map { it.mid }
                    .filter { it > 0L && it != detail.creatorId }
                    .distinct()
                    .take(12)
                    .forEach { staffMid ->
                        launch {
                            val followed = runCatching { loadFollowState(staffMid) }.getOrNull()
                            if (followed != null) {
                                mutableState.update { current ->
                                    current.copy(
                                        staffFollowStates = current.staffFollowStates + (staffMid to followed),
                                    )
                                }
                            }
                        }
                    }
            }
            startResolvePlayback(detail, targetCid = preferredCid, forceRefresh = false)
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
        mutableState.update {
            it.copy(
                playerSingleLoop = enabled,
                playerListLoop = if (enabled) false else it.playerListLoop,
            )
        }
        viewModelScope.launch { saveSingleLoop(enabled) }
    }

    fun setListLoop(enabled: Boolean) {
        mutableState.update {
            it.copy(
                playerListLoop = enabled,
                playerSingleLoop = if (enabled) false else it.playerSingleLoop,
            )
        }
        viewModelScope.launch { saveListLoop(enabled) }
    }

    fun setAutoPlayOnOpen(enabled: Boolean) {
        mutableState.update { it.copy(autoPlayOnOpen = enabled) }
        viewModelScope.launch { saveAutoPlayOnOpen(enabled) }
    }

    fun setMiniPlayerOnExit(enabled: Boolean) {
        mutableState.update { it.copy(miniPlayerOnExit = enabled) }
        viewModelScope.launch { saveMiniPlayerOnExit(enabled) }
    }

    fun setKeepMiniPlayerOnNewVideo(enabled: Boolean) {
        mutableState.update { it.copy(keepMiniPlayerOnNewVideo = enabled) }
        viewModelScope.launch { saveKeepMiniPlayerOnNewVideo(enabled) }
    }

    /** 视频右上角设置内的画面比例仅在本视频内生效，不覆盖全局默认设置。 */
    fun setAspectMode(mode: PlayerAspectMode) {
        localAspectModeOverride = mode
        mutableState.update { it.copy(playerAspectMode = mode) }
    }

    fun setBackgroundPlayback(enabled: Boolean) {
        mutableState.update { it.copy(backgroundPlayback = enabled) }
        viewModelScope.launch { saveBackgroundPlayback(enabled) }
    }

    fun setPlayerVolume(volume: Float) {
        val clamped = volume.coerceIn(0f, 1f)
        mutableState.update { it.copy(playerVolume = clamped) }
        viewModelScope.launch { savePlayerVolume(clamped) }
    }

    fun setVolumeEqualizerEnabled(enabled: Boolean) {
        mutableState.update { it.copy(volumeEqualizerEnabled = enabled) }
        viewModelScope.launch { saveVolumeEqualizerEnabled(enabled) }
    }

    fun toggleFollow() {
        val mid = mutableState.value.detail?.creatorId ?: return
        toggleFollowFor(mid)
    }

    /** 切换指定 UP 主（含联合创作团队成员）的关注态，并同步主创 `isFollowed` 字段。 */
    fun toggleFollowFor(mid: Long) {
        val current = mutableState.value
        val detail = current.detail ?: return
        if (mid <= 0L) return
        val isPrimary = mid == detail.creatorId
        if (isPrimary) {
            if (current.followLoading || followJob?.isActive == true) return
        } else {
            if (mid in current.staffFollowLoadingMids || staffFollowJobs[mid]?.isActive == true) return
        }
        val currentlyFollowed = if (isPrimary) {
            current.staffFollowStates[mid] ?: current.isFollowed
        } else {
            current.staffFollowStates[mid] ?: false
        }
        val targetFollow = !currentlyFollowed
        val job = viewModelScope.launch {
            mutableState.update {
                it.copy(
                    followLoading = if (isPrimary) true else it.followLoading,
                    staffFollowLoadingMids = it.staffFollowLoadingMids + mid,
                    followError = null,
                    followRequiresLogin = false,
                )
            }
            try {
                val actualFollow = setFollowing(mid, targetFollow)
                mutableState.update {
                    it.copy(
                        isFollowed = if (isPrimary) actualFollow else it.isFollowed,
                        followLoading = if (isPrimary) false else it.followLoading,
                        staffFollowStates = it.staffFollowStates + (mid to actualFollow),
                        staffFollowLoadingMids = it.staffFollowLoadingMids - mid,
                        followError = null,
                        followRequiresLogin = false,
                    )
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: LoginRequiredException) {
                mutableState.update {
                    it.copy(
                        followLoading = if (isPrimary) false else it.followLoading,
                        staffFollowLoadingMids = it.staffFollowLoadingMids - mid,
                        followError = error.message ?: "请先登录 B 站后再关注",
                        followRequiresLogin = true,
                    )
                }
            } catch (error: Exception) {
                mutableState.update {
                    it.copy(
                        followLoading = if (isPrimary) false else it.followLoading,
                        staffFollowLoadingMids = it.staffFollowLoadingMids - mid,
                        followError = error.message ?: "关注操作失败",
                        followRequiresLogin = false,
                    )
                }
            } finally {
                if (!isPrimary) {
                    staffFollowJobs.remove(mid)
                }
            }
        }
        if (isPrimary) {
            followJob = job
        } else {
            staffFollowJobs[mid] = job
        }
    }

    fun clearFollowError() {
        mutableState.update { it.copy(followError = null, followRequiresLogin = false) }
    }

    fun retryPlayback() {
        val current = mutableState.value
        val detail = current.detail ?: return
        val targetCid = current.selectedCid.takeIf { it > 0L } ?: detail.cid
        mutableState.update { it.copy(loading = true, pageSwitching = false, playback = null, playbackError = null) }
        startResolvePlayback(detail, targetCid = targetCid, forceRefresh = true)
    }

    /** 切换当前多 P 视频的目标分 P：保留详情页主体不闪烁，仅加载目标 `cid` 音视频流。 */
    fun selectPage(cid: Long) {
        val current = mutableState.value
        val detail = current.detail ?: return
        if (cid <= 0L || detail.pages.none { it.cid == cid }) return
        if (cid == current.selectedCid && current.playback != null && current.playbackError == null && !current.pageSwitching) {
            return
        }
        mutableState.update {
            it.copy(
                selectedCid = cid,
                pageSwitching = true,
                playbackError = null,
            )
        }
        startResolvePlayback(detail, targetCid = cid, forceRefresh = false)
    }

    /** 全屏选集或播完自动连播下一 P 时同步当前分 P 高亮状态，并清空旧分 P 流引用避免退全屏时误回放旧分 P。 */
    fun syncExternalCid(cid: Long) {
        val current = mutableState.value
        val detail = current.detail ?: return
        if (cid <= 0L || cid == current.selectedCid) return
        if (detail.pages.none { it.cid == cid }) return
        playbackJob?.cancel()
        mutableState.update {
            it.copy(
                selectedCid = cid,
                playbackCid = cid,
                playback = null,
                pageSwitching = false,
                playbackError = null,
            )
        }
    }

    private fun startResolvePlayback(
        detail: VideoDetail,
        targetCid: Long,
        forceRefresh: Boolean,
    ) {
        playbackJob?.cancel()
        playbackJob = viewModelScope.launch {
            resolvePlayback(detail, targetCid = targetCid, forceRefresh = forceRefresh)
        }
    }

    private suspend fun resolvePlayback(
        detail: VideoDetail,
        targetCid: Long = detail.cid,
        forceRefresh: Boolean = false,
    ) {
        val effectiveCid = targetCid.takeIf { it > 0L } ?: detail.cid
        val effectiveDetail = if (effectiveCid == detail.cid) detail else detail.copy(cid = effectiveCid)
        try {
            val source = loadPlaybackForCid?.invoke(detail, effectiveCid, forceRefresh)
                ?: if (forceRefresh) refreshPlayback(effectiveDetail) else loadPlayback(effectiveDetail)
            if (mutableState.value.selectedCid.let { it > 0L && it != effectiveCid }) return
            mutableState.update {
                it.copy(
                    loading = false,
                    pageSwitching = false,
                    selectedCid = effectiveCid,
                    playbackCid = effectiveCid,
                    playback = source,
                    playbackError = null,
                    playbackRevision = it.playbackRevision + 1,
                )
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            if (mutableState.value.selectedCid.let { it > 0L && it != effectiveCid }) return
            mutableState.update {
                it.copy(
                    loading = false,
                    pageSwitching = false,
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

    fun activateSeasonPlaylist(reverseOrder: Boolean? = null): PlaybackPlaylist? {
        val collection = resolveNativeCollection(reverseOrder) ?: return null
        return activateNativeCollection(collection)
    }

    fun moveQueueItem(fromIndex: Int, toIndex: Int) {
        moveQueueItemAction(fromIndex, toIndex)
    }

    fun removeQueueItem(index: Int): QueueRemoveResult? =
        removeQueueItemAction(index)

    fun activateNativeCollection(playlist: PlaybackPlaylist): PlaybackPlaylist {
        val aligned = playlist.jumpTo(bvid)
        startPlaylistAction(aligned, aligned.currentIndex)
        mutableState.update { it.copy(activePlaylist = aligned, activeNativeCollection = aligned) }
        return aligned
    }

    /**
     * 解析当前视频页下方应展示的 B 站原生合集/系列（与顶部播放队列分离）：
     * - 优先展示视频详情自带的 `ugc_season`；
     * - 若视频由作者页「系列」或合集进入且包含当前视频，则在无 `ugc_season` 时沿用该原生系列。
     */
    fun resolveNativeCollection(reverseOrderOverride: Boolean? = null): PlaybackPlaylist? {
        val currentState = mutableState.value
        val detail = currentState.detail
        val season = detail?.ugcSeason
        if (season != null && season.episodes.isNotEmpty()) {
            val seasonId = "season-${season.seasonId}"
            val defaultReverse = currentState.activeNativeCollection
                ?.takeIf { it.id == seasonId || it.id == "season:${season.seasonId}" }
                ?.reverseOrder
                ?: currentState.activePlaylist
                    ?.takeIf { it.id == seasonId || it.id == "season:${season.seasonId}" }
                    ?.reverseOrder
                ?: true
            return buildSeasonPlaylist(
                startBvid = bvid,
                reverseOrder = reverseOrderOverride ?: defaultReverse,
            )
        }
        val carried = currentState.activeNativeCollection
            ?.takeIf { it.sourceType.isNativeCollectionOrSeries && it.items.any { ep -> ep.bvid == bvid } }
            ?: return null
        val targetReverse = reverseOrderOverride ?: carried.reverseOrder
        return carried.copy(reverseOrder = targetReverse).jumpTo(bvid)
    }

    fun retryRecommendations() {
        if (mutableState.value.recommendationsLoading) return
        val detail = mutableState.value.detail ?: return
        if (loadRecommendationsProgressive == null && loadRecommendations == null) return
        fetchRecommendations(detail, forceRefresh = true)
    }

    fun buildSeasonPlaylist(
        startBvid: String = bvid,
        reverseOrder: Boolean = true,
    ): PlaybackPlaylist? {
        val detail = mutableState.value.detail ?: return null
        return detail.ugcSeason?.asPlaybackPlaylist(detail.creatorName, startBvid, reverseOrder)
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

fun VideoDetail.toLibraryVideo(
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
