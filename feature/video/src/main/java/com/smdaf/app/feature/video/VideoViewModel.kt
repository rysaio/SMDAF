package com.smdaf.app.feature.video

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smdaf.app.data.bilibili.LoginRequiredException
import com.smdaf.app.data.bilibili.PlaybackSource
import com.smdaf.app.data.playlist.QueueRemoveResult
import com.smdaf.app.domain.BilibiliFavoriteFolder
import com.smdaf.app.domain.CommentFilterResult
import com.smdaf.app.domain.CommentPage
import com.smdaf.app.domain.CommentReplyTarget
import com.smdaf.app.domain.CommentSortMode
import com.smdaf.app.domain.CommentSubRepliesPage
import com.smdaf.app.domain.CommentSummary
import com.smdaf.app.domain.DiscussionComment
import com.smdaf.app.domain.LibraryVideo
import com.smdaf.app.domain.LocalDiscoverFeedback
import com.smdaf.app.domain.PlaybackPlaylist
import com.smdaf.app.domain.PlayerAspectMode
import com.smdaf.app.domain.PlayerEngineType
import com.smdaf.app.domain.PlaylistItem
import com.smdaf.app.domain.PlaylistSourceType
import com.smdaf.app.domain.RecommendationBatch
import com.smdaf.app.domain.SmdafSettings
import com.smdaf.app.domain.VideoCodecPreference
import com.smdaf.app.domain.VideoDetail
import com.smdaf.app.domain.VideoInteractionState
import com.smdaf.app.domain.VideoTag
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
    val downloadKey: String? = null,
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
    val isDisliked: Boolean = false,
    val localRecommendFeedback: LocalDiscoverFeedback = LocalDiscoverFeedback.NONE,
    val favoriteCategory: String = "",
    val availableCategories: List<String> = emptyList(),
    val bilibiliFavoriteFolders: List<BilibiliFavoriteFolder> = emptyList(),
    val favoriteFoldersLoading: Boolean = false,
    val interactionNotice: String? = null,
    val interactionRequiresLogin: Boolean = false,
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
    val frameInterpolationEnabled: Boolean = false,
    val animatedDescriptionExpand: Boolean = false,
    val commentsEnabled: Boolean = true,
    val commentSortMode: CommentSortMode = CommentSortMode.HOT,
    val commentsVisible: Boolean = false,
    val commentsLoading: Boolean = false,
    val commentsLoadingMore: Boolean = false,
    val commentsLoaded: Boolean = false,
    val comments: List<DiscussionComment> = emptyList(),
    val commentsTotalCount: Int = 0,
    val commentsHasMore: Boolean = false,
    val commentsNextOffset: String = "",
    val commentsNextPage: Int = 1,
    val rawCommentCount: Int = 0,
    val filteredCommentCount: Int = 0,
    val commentsError: String? = null,
    val commentsErrorRequiresLogin: Boolean = false,
    val commentSubmitting: Boolean = false,
    val commentActionError: String? = null,
    val commentRequiresLogin: Boolean = false,
    val commentNotice: String? = null,
    val replyTarget: CommentReplyTarget? = null,
    val activeThreadRoot: DiscussionComment? = null,
    val threadReplies: List<DiscussionComment> = emptyList(),
    val threadTotalCount: Int = 0,
    val threadLoading: Boolean = false,
    val threadLoadingMore: Boolean = false,
    val threadHasMore: Boolean = false,
    val threadNextPage: Int = 1,
    val threadError: String? = null,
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
    private val loadCommentsPage: (suspend (VideoDetail, CommentSortMode, String, Int) -> CommentPage)? = null,
    private val loadSubRepliesPage: (suspend (VideoDetail, Long, Int) -> CommentSubRepliesPage)? = null,
    private val likeCommentAction: (suspend (VideoDetail, Long, Boolean) -> Unit)? = null,
    private val hateCommentAction: (suspend (VideoDetail, Long, Boolean) -> Unit)? = null,
    private val postCommentAction: (suspend (VideoDetail, String, Long, Long) -> DiscussionComment?)? = null,
    private val loadVideoRelation: (suspend (VideoDetail) -> VideoInteractionState)? = null,
    private val likeVideoRemote: (suspend (VideoDetail, Boolean) -> Unit)? = null,
    private val dislikeVideoRemote: (suspend (VideoDetail, Boolean) -> Unit)? = null,
    private val loadFavoriteFoldersRemote: (suspend (VideoDetail) -> List<BilibiliFavoriteFolder>)? = null,
    private val dealFavoriteRemote: (suspend (VideoDetail, List<Long>, List<Long>) -> Unit)? = null,
    private val unfavAllRemote: (suspend (VideoDetail) -> Unit)? = null,
    private val createFavoriteFolderRemote: (suspend (String) -> BilibiliFavoriteFolder)? = null,
    private val loadLocalRecommendFeedback: (suspend (String) -> LocalDiscoverFeedback)? = null,
    private val setLocalRecommendFeedback: (suspend (VideoDetail, LocalDiscoverFeedback) -> Unit)? = null,
    private val loadDownloadedPlayback: (suspend () -> Pair<VideoDetail, PlaybackSource>?)? = null,
    private val downloadKey: String? = null,
    private val loadVideoTags: (suspend (String, Long) -> List<VideoTag>)? = null,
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

    private val mutableState = MutableStateFlow(VideoUiState(downloadKey = downloadKey))
    val state: StateFlow<VideoUiState> = mutableState.asStateFlow()
    val videoBvid: String
        get() = bvid
    private var localDownloadCid: Long = 0L
    private var loadJob: Job? = null
    private var playbackJob: Job? = null
    private var followJob: Job? = null
    private val staffFollowJobs = mutableMapOf<Long, Job>()
    private var recommendJob: Job? = null
    private var commentsJob: Job? = null
    private var silentCommentsRefreshJob: Job? = null
    private var commentsLoadedExtraPages = false
    private var threadJob: Job? = null
    private val commentReactionInFlight = mutableSetOf<Long>()
    private var likeInFlight = false
    private var dislikeInFlight = false
    private var favoriteInFlight = false
    private var remoteRelationLoaded = false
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
                if (!remoteRelationLoaded) {
                    mutableState.update { it.copy(isFavorite = favored) }
                }
            }
        }
        viewModelScope.launch {
            isLikedFlow.collect { liked ->
                if (!remoteRelationLoaded) {
                    mutableState.update { it.copy(isLiked = liked) }
                }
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
                if (!settings.commentsEnabled) {
                    commentsJob?.cancel()
                    silentCommentsRefreshJob?.cancel()
                    threadJob?.cancel()
                }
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
                        frameInterpolationEnabled = settings.frameInterpolationEnabled,
                        animatedDescriptionExpand = settings.animatedDescriptionExpand,
                        commentsEnabled = settings.commentsEnabled,
                        commentsLoading = if (settings.commentsEnabled) it.commentsLoading else false,
                        commentsLoadingMore = if (settings.commentsEnabled) it.commentsLoadingMore else false,
                        activeThreadRoot = if (settings.commentsEnabled) it.activeThreadRoot else null,
                        threadReplies = if (settings.commentsEnabled) it.threadReplies else emptyList(),
                        threadLoading = if (settings.commentsEnabled) it.threadLoading else false,
                        threadLoadingMore = if (settings.commentsEnabled) it.threadLoadingMore else false,
                        threadError = if (settings.commentsEnabled) it.threadError else null,
                        commentActionError = if (settings.commentsEnabled) it.commentActionError else null,
                        commentRequiresLogin = if (settings.commentsEnabled) it.commentRequiresLogin else false,
                        replyTarget = if (settings.commentsEnabled) it.replyTarget else null,
                    )
                }
            }
        }
        loadLocalRecommendFeedback?.let { loader ->
            viewModelScope.launch {
                val feedback = runCatching { loader(bvid) }.getOrDefault(LocalDiscoverFeedback.NONE)
                mutableState.update { it.copy(localRecommendFeedback = feedback) }
            }
        }
        load()
    }

    fun load() {
        if (loadJob?.isActive == true) return
        commentsJob?.cancel()
        silentCommentsRefreshJob?.cancel()
        commentsLoadedExtraPages = false
        threadJob?.cancel()
        commentReactionInFlight.clear()
        likeInFlight = false
        dislikeInFlight = false
        favoriteInFlight = false
        remoteRelationLoaded = false
        loadJob = viewModelScope.launch {
            mutableState.update { current ->
                VideoUiState(
                    loading = true,
                    downloadKey = downloadKey,
                    isFavorite = current.isFavorite,
                    isLiked = current.isLiked,
                    isDisliked = current.isDisliked,
                    localRecommendFeedback = current.localRecommendFeedback,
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
                    animatedDescriptionExpand = current.animatedDescriptionExpand,
                    commentsEnabled = current.commentsEnabled,
                    activePlaylist = current.activePlaylist,
                    activeNativeCollection = current.activeNativeCollection,
                )
            }
            val local = loadDownloadedPlayback?.let { runCatching { it() }.getOrNull() }
            if (local != null) {
                val (localDetail, localSource) = local
                localDownloadCid = localDetail.cid
                mutableState.update {
                    it.copy(
                        loading = false,
                        detail = localDetail,
                        selectedCid = localDetail.cid,
                        playbackCid = localDetail.cid,
                        downloadKey = downloadKey,
                        playback = localSource,
                        playbackError = null,
                        playbackRevision = it.playbackRevision + 1,
                    )
                }
            }
            val detail = runCatching { loadVideoDetail(bvid) }
                .getOrElse { error ->
                    if (local != null) return@launch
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
            val preferredCid = local?.first?.cid ?: initialCid()
                .takeIf { cid -> cid > 0L && detail.pages.any { it.cid == cid } }
                ?: detail.cid
            mutableState.update {
                it.copy(
                    detail = detail,
                    selectedCid = preferredCid,
                    recommendationsLoading = autoLoadRecommendations &&
                        (loadRecommendationsProgressive != null || loadRecommendations != null),
                    pageSwitching = false,
                    isFollowed = initialFollow,
                    staffFollowStates = initialStaffFollows,
                )
            }
            if (downloadKey == null && local == null) {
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
            }
            if (loadVideoRelation != null) {
                launch {
                    val relation = runCatching { loadVideoRelation.invoke(detail) }.getOrNull()
                    if (relation != null) {
                        remoteRelationLoaded = true
                        mutableState.update { current ->
                            current.copy(
                                isLiked = if (likeInFlight) current.isLiked else relation.isLiked,
                                isDisliked = if (dislikeInFlight) current.isDisliked else relation.isDisliked,
                                isFavorite = if (favoriteInFlight) current.isFavorite else relation.isFavorited,
                            )
                        }
                    }
                }
            }
            launch {
                val tagged = if (detail.tags.isEmpty() && loadVideoTags != null) {
                    detail.copy(tags = loadVideoTags(bvid, detail.cid)).also { updated ->
                        mutableState.update { it.copy(detail = updated) }
                    }
                } else detail
                if (autoLoadRecommendations) fetchRecommendations(tagged, forceRefresh = false)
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
            if (local == null) startResolvePlayback(detail, targetCid = preferredCid, forceRefresh = false)
        }
    }

    fun toggleFavorite() {
        val current = mutableState.value
        val detail = current.detail ?: return
        if (favoriteInFlight) return
        val target = !current.isFavorite
        val hasRemote = dealFavoriteRemote != null || unfavAllRemote != null
        favoriteInFlight = true
        mutableState.update {
            it.copy(
                isFavorite = target,
                interactionNotice = null,
                interactionRequiresLogin = false,
            )
        }
        viewModelScope.launch {
            try {
                if (hasRemote) {
                    if (target) {
                        val folders = current.bilibiliFavoriteFolders.ifEmpty {
                            loadFavoriteFoldersRemote?.invoke(detail).orEmpty()
                        }
                        val defaultFolder = folders.firstOrNull { it.isDefault } ?: folders.firstOrNull()
                            ?: throw IllegalStateException("未找到可用的 B 站收藏夹")
                        dealFavoriteRemote?.invoke(detail, listOf(defaultFolder.id), emptyList())
                        val updatedFolders = folders.map { folder ->
                            if (folder.id == defaultFolder.id && !folder.isFavorited) {
                                folder.copy(isFavorited = true, mediaCount = folder.mediaCount + 1)
                            } else {
                                folder
                            }
                        }
                        remoteRelationLoaded = true
                        mutableState.update {
                            it.copy(
                                isFavorite = true,
                                bilibiliFavoriteFolders = updatedFolders,
                            )
                        }
                        runCatching {
                            saveFavoriteWithCategory(
                                detail.toLibraryVideo(System.currentTimeMillis(), defaultFolder.title),
                                true,
                                defaultFolder.title,
                            )
                        }
                    } else {
                        if (unfavAllRemote != null) {
                            unfavAllRemote.invoke(detail)
                        } else {
                            val folders = current.bilibiliFavoriteFolders.ifEmpty {
                                loadFavoriteFoldersRemote?.invoke(detail).orEmpty()
                            }
                            val delIds = folders.filter { it.isFavorited }.map { it.id }
                                .ifEmpty {
                                    listOfNotNull(
                                        (folders.firstOrNull { it.isDefault } ?: folders.firstOrNull())?.id,
                                    )
                                }
                            if (delIds.isNotEmpty()) {
                                dealFavoriteRemote?.invoke(detail, emptyList(), delIds)
                            }
                        }
                        remoteRelationLoaded = true
                        mutableState.update { state ->
                            state.copy(
                                isFavorite = false,
                                bilibiliFavoriteFolders = state.bilibiliFavoriteFolders.map { folder ->
                                    if (folder.isFavorited) {
                                        folder.copy(isFavorited = false, mediaCount = (folder.mediaCount - 1).coerceAtLeast(0))
                                    } else {
                                        folder
                                    }
                                },
                            )
                        }
                        runCatching {
                            saveFavoriteWithCategory(
                                detail.toLibraryVideo(System.currentTimeMillis(), ""),
                                false,
                                "",
                            )
                        }
                    }
                } else {
                    saveFavoriteWithCategory(
                        detail.toLibraryVideo(System.currentTimeMillis(), current.favoriteCategory),
                        target,
                        current.favoriteCategory,
                    )
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: LoginRequiredException) {
                mutableState.update {
                    it.copy(
                        isFavorite = !target,
                        interactionNotice = error.message ?: "请先登录 B 站后再操作收藏",
                        interactionRequiresLogin = true,
                    )
                }
            } catch (error: Exception) {
                mutableState.update {
                    it.copy(
                        isFavorite = !target,
                        interactionNotice = error.message ?: if (target) "收藏失败" else "取消收藏失败",
                        interactionRequiresLogin = false,
                    )
                }
            } finally {
                favoriteInFlight = false
            }
        }
    }

    /** 收藏按钮入口：未收藏时先加入默认收藏夹再同步收藏夹列表，避免并发拉取造成旧状态覆盖。 */
    fun favoriteAndLoadFolders() {
        val current = mutableState.value
        val detail = current.detail ?: return
        if (current.isFavorite) {
            loadFavoriteFolders()
            return
        }
        if (favoriteInFlight) return
        val hasRemote = dealFavoriteRemote != null || unfavAllRemote != null
        favoriteInFlight = true
        mutableState.update {
            it.copy(
                isFavorite = true,
                favoriteFoldersLoading = hasRemote && loadFavoriteFoldersRemote != null,
                interactionNotice = null,
                interactionRequiresLogin = false,
            )
        }
        viewModelScope.launch {
            try {
                if (hasRemote) {
                    val folders = loadFavoriteFoldersRemote?.invoke(detail)
                        ?: current.bilibiliFavoriteFolders
                    val defaultFolder = folders.firstOrNull { it.isDefault } ?: folders.firstOrNull()
                        ?: throw IllegalStateException("未找到可用的 B 站收藏夹")
                    val alreadyInAnyFolder = folders.any { it.isFavorited }
                    val updatedFolders = if (alreadyInAnyFolder) {
                        folders
                    } else {
                        dealFavoriteRemote?.invoke(detail, listOf(defaultFolder.id), emptyList())
                        folders.map { folder ->
                            if (folder.id == defaultFolder.id) {
                                folder.copy(isFavorited = true, mediaCount = folder.mediaCount + 1)
                            } else {
                                folder
                            }
                        }
                    }
                    val primaryFolder = updatedFolders.firstOrNull { it.isFavorited } ?: defaultFolder
                    remoteRelationLoaded = true
                    mutableState.update {
                        it.copy(
                            isFavorite = true,
                            bilibiliFavoriteFolders = updatedFolders,
                            favoriteFoldersLoading = false,
                        )
                    }
                    runCatching {
                        saveFavoriteWithCategory(
                            detail.toLibraryVideo(System.currentTimeMillis(), primaryFolder.title),
                            true,
                            primaryFolder.title,
                        )
                    }
                } else {
                    saveFavoriteWithCategory(
                        detail.toLibraryVideo(System.currentTimeMillis(), current.favoriteCategory),
                        true,
                        current.favoriteCategory,
                    )
                    mutableState.update { it.copy(favoriteFoldersLoading = false) }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: LoginRequiredException) {
                mutableState.update {
                    it.copy(
                        isFavorite = false,
                        favoriteFoldersLoading = false,
                        interactionNotice = error.message ?: "请先登录 B 站后再操作收藏",
                        interactionRequiresLogin = true,
                    )
                }
            } catch (error: Exception) {
                mutableState.update {
                    it.copy(
                        isFavorite = false,
                        favoriteFoldersLoading = false,
                        interactionNotice = error.message ?: "收藏失败",
                        interactionRequiresLogin = false,
                    )
                }
            } finally {
                favoriteInFlight = false
            }
        }
    }

    fun loadFavoriteFolders() {
        val detail = mutableState.value.detail ?: return
        val loader = loadFavoriteFoldersRemote ?: return
        mutableState.update { it.copy(favoriteFoldersLoading = true) }
        viewModelScope.launch {
            try {
                val folders = loader.invoke(detail)
                remoteRelationLoaded = true
                mutableState.update { state ->
                    state.copy(
                        bilibiliFavoriteFolders = folders,
                        favoriteFoldersLoading = false,
                        isFavorite = if (favoriteInFlight) state.isFavorite else folders.any { it.isFavorited },
                    )
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: LoginRequiredException) {
                mutableState.update {
                    it.copy(
                        favoriteFoldersLoading = false,
                        interactionNotice = error.message ?: "请先登录 B 站后再管理收藏夹",
                        interactionRequiresLogin = true,
                    )
                }
            } catch (error: Exception) {
                mutableState.update {
                    it.copy(
                        favoriteFoldersLoading = false,
                        interactionNotice = error.message ?: "加载 B 站收藏夹失败",
                        interactionRequiresLogin = false,
                    )
                }
            }
        }
    }

    fun toggleBilibiliFavoriteFolder(folder: BilibiliFavoriteFolder) {
        val current = mutableState.value
        val detail = current.detail ?: return
        val dealRemote = dealFavoriteRemote ?: return
        if (favoriteInFlight) return
        val targetInFolder = !folder.isFavorited
        val prevFolders = current.bilibiliFavoriteFolders
        val prevFavorite = current.isFavorite
        val optimisticFolders = prevFolders.map { item ->
            if (item.id == folder.id) {
                item.copy(
                    isFavorited = targetInFolder,
                    mediaCount = (item.mediaCount + if (targetInFolder) 1 else -1).coerceAtLeast(0),
                )
            } else {
                item
            }
        }
        val optimisticFav = optimisticFolders.any { it.isFavorited }
        favoriteInFlight = true
        mutableState.update {
            it.copy(
                bilibiliFavoriteFolders = optimisticFolders,
                isFavorite = optimisticFav,
                interactionNotice = null,
                interactionRequiresLogin = false,
            )
        }
        viewModelScope.launch {
            try {
                dealRemote.invoke(
                    detail,
                    if (targetInFolder) listOf(folder.id) else emptyList(),
                    if (!targetInFolder) listOf(folder.id) else emptyList(),
                )
                remoteRelationLoaded = true
                val primaryTitle = optimisticFolders.firstOrNull { it.isFavorited }?.title.orEmpty()
                runCatching {
                    saveFavoriteWithCategory(
                        detail.toLibraryVideo(System.currentTimeMillis(), primaryTitle),
                        optimisticFav,
                        primaryTitle,
                    )
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: LoginRequiredException) {
                mutableState.update {
                    it.copy(
                        bilibiliFavoriteFolders = prevFolders,
                        isFavorite = prevFavorite,
                        interactionNotice = error.message ?: "请先登录 B 站后再操作收藏",
                        interactionRequiresLogin = true,
                    )
                }
            } catch (error: Exception) {
                mutableState.update {
                    it.copy(
                        bilibiliFavoriteFolders = prevFolders,
                        isFavorite = prevFavorite,
                        interactionNotice = error.message ?: "更新收藏夹失败",
                        interactionRequiresLogin = false,
                    )
                }
            } finally {
                favoriteInFlight = false
            }
        }
    }

    fun toggleLike() {
        val current = mutableState.value
        val detail = current.detail ?: return
        if (likeInFlight) return
        val target = !current.isLiked
        val prevDisliked = current.isDisliked
        likeInFlight = true
        mutableState.update {
            it.copy(
                isLiked = target,
                isDisliked = if (target) false else it.isDisliked,
                interactionNotice = null,
                interactionRequiresLogin = false,
            )
        }
        viewModelScope.launch {
            try {
                if (likeVideoRemote != null) {
                    likeVideoRemote.invoke(detail, target)
                    remoteRelationLoaded = true
                    runCatching {
                        saveLiked(detail.toLibraryVideo(System.currentTimeMillis()), target)
                    }
                } else {
                    saveLiked(detail.toLibraryVideo(System.currentTimeMillis()), target)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: LoginRequiredException) {
                mutableState.update {
                    it.copy(
                        isLiked = !target,
                        isDisliked = prevDisliked,
                        interactionNotice = error.message ?: "请先登录 B 站后再点赞",
                        interactionRequiresLogin = true,
                    )
                }
            } catch (error: Exception) {
                mutableState.update {
                    it.copy(
                        isLiked = !target,
                        isDisliked = prevDisliked,
                        interactionNotice = error.message ?: if (target) "点赞失败" else "取消点赞失败",
                        interactionRequiresLogin = false,
                    )
                }
            } finally {
                likeInFlight = false
            }
        }
    }

    fun toggleDislike() {
        val current = mutableState.value
        val detail = current.detail ?: return
        if (dislikeInFlight) return
        val target = !current.isDisliked
        val prevLiked = current.isLiked
        dislikeInFlight = true
        mutableState.update {
            it.copy(
                isDisliked = target,
                isLiked = if (target) false else it.isLiked,
                interactionNotice = null,
                interactionRequiresLogin = false,
            )
        }
        viewModelScope.launch {
            try {
                dislikeVideoRemote?.invoke(detail, target)
                remoteRelationLoaded = true
                if (target && prevLiked) {
                    runCatching {
                        saveLiked(detail.toLibraryVideo(System.currentTimeMillis()), false)
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: LoginRequiredException) {
                mutableState.update {
                    it.copy(
                        isDisliked = !target,
                        isLiked = prevLiked,
                        interactionNotice = error.message ?: "视频点踩需要完成 App 端授权",
                        interactionRequiresLogin = true,
                    )
                }
            } catch (error: Exception) {
                mutableState.update {
                    it.copy(
                        isDisliked = !target,
                        isLiked = prevLiked,
                        interactionNotice = error.message ?: if (target) "点踩失败" else "取消点踩失败",
                        interactionRequiresLogin = false,
                    )
                }
            } finally {
                dislikeInFlight = false
            }
        }
    }

    fun toggleLocalRecommendFeedback(target: LocalDiscoverFeedback) {
        val current = mutableState.value
        val detail = current.detail ?: return
        val next = if (current.localRecommendFeedback == target) LocalDiscoverFeedback.NONE else target
        mutableState.update { it.copy(localRecommendFeedback = next) }
        setLocalRecommendFeedback?.let { saver ->
            viewModelScope.launch {
                runCatching { saver(detail, next) }
            }
        }
    }

    fun clearInteractionNotice() {
        mutableState.update { it.copy(interactionNotice = null, interactionRequiresLogin = false) }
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
        if (createFavoriteFolderRemote != null && dealFavoriteRemote != null) {
            viewModelScope.launch {
                try {
                    val created = createFavoriteFolderRemote.invoke(trimmed)
                    if (created.id > 0L) {
                        dealFavoriteRemote.invoke(detail, listOf(created.id), emptyList())
                        remoteRelationLoaded = true
                        val added = created.copy(isFavorited = true, mediaCount = created.mediaCount.coerceAtLeast(1))
                        mutableState.update { state ->
                            state.copy(
                                isFavorite = true,
                                favoriteCategory = added.title,
                                bilibiliFavoriteFolders = (state.bilibiliFavoriteFolders.filterNot { it.id == added.id } + added),
                                interactionNotice = "已收藏到「${added.title}」",
                                interactionRequiresLogin = false,
                            )
                        }
                        runCatching {
                            createCategoryAction(added.title)
                            saveFavoriteWithCategory(
                                detail.toLibraryVideo(System.currentTimeMillis(), added.title),
                                true,
                                added.title,
                            )
                        }
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: LoginRequiredException) {
                    mutableState.update {
                        it.copy(
                            interactionNotice = error.message ?: "请先登录 B 站后再新建收藏夹",
                            interactionRequiresLogin = true,
                        )
                    }
                } catch (error: Exception) {
                    mutableState.update {
                        it.copy(
                            interactionNotice = error.message ?: "新建收藏夹失败",
                            interactionRequiresLogin = false,
                        )
                    }
                }
            }
            return
        }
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
    fun syncExternalCid(cid: Long, externalDownloadKey: String? = null) {
        val current = mutableState.value
        val detail = current.detail ?: return
        if (cid <= 0L || cid == current.selectedCid) return
        if (detail.pages.none { it.cid == cid }) return
        if (!externalDownloadKey.isNullOrBlank() && (externalDownloadKey != downloadKey || cid != localDownloadCid)) {
            return
        }
        playbackJob?.cancel()
        val matchedDownloadKey = externalDownloadKey
            ?.takeIf { it.isNotBlank() && it == downloadKey && cid == localDownloadCid }
        mutableState.update {
            it.copy(
                selectedCid = cid,
                playbackCid = cid,
                downloadKey = matchedDownloadKey,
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
            val localSource = if (downloadKey != null && effectiveCid == localDownloadCid) {
                loadDownloadedPlayback?.let { runCatching { it() }.getOrNull() }?.second
            } else {
                null
            }
            val source = localSource
                ?: loadPlaybackForCid?.invoke(detail, effectiveCid, forceRefresh)
                ?: if (forceRefresh) refreshPlayback(effectiveDetail) else loadPlayback(effectiveDetail)
            if (mutableState.value.selectedCid.let { it > 0L && it != effectiveCid }) return
            mutableState.update {
                it.copy(
                    loading = false,
                    pageSwitching = false,
                    selectedCid = effectiveCid,
                    playbackCid = effectiveCid,
                    downloadKey = if (localSource != null) downloadKey else null,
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
        val cur = mutableState.value
        if (cur.commentsLoading || !cur.commentsEnabled) return
        val detail = cur.detail ?: return
        if (cur.commentsLoaded) {
            if (!cur.commentsVisible) {
                mutableState.update { it.copy(commentsVisible = true) }
                refreshCommentsSilently(detail, cur.commentSortMode)
            }
        } else {
            loadComments(detail, cur.commentSortMode)
        }
    }

    fun leaveComments() {
        mutableState.update { if (it.commentsVisible) it.copy(commentsVisible = false) else it }
    }

    fun toggleComments() {
        val cur = mutableState.value
        if (cur.commentsLoading) return
        if (cur.commentsVisible) {
            leaveComments()
        } else {
            openComments()
        }
    }

    fun retryComments() {
        val cur = mutableState.value
        if (!cur.commentsLoading) cur.detail?.let { loadComments(it, cur.commentSortMode) }
    }

    fun refreshComments() {
        val cur = mutableState.value
        val detail = cur.detail ?: return
        commentsJob?.cancel()
        silentCommentsRefreshJob?.cancel()
        loadComments(detail, cur.commentSortMode)
    }

    fun switchCommentSort(mode: CommentSortMode) {
        val cur = mutableState.value
        if (cur.commentSortMode == mode && cur.commentsLoaded && cur.commentsError == null) return
        commentsJob?.cancel()
        silentCommentsRefreshJob?.cancel()
        commentsLoadedExtraPages = false
        mutableState.update {
            it.copy(
                commentSortMode = mode,
                comments = emptyList(),
                commentsLoaded = false,
                commentsLoading = false,
                commentsLoadingMore = false,
                commentsHasMore = false,
                commentsNextOffset = "",
                commentsNextPage = 1,
                rawCommentCount = 0,
                filteredCommentCount = 0,
                commentsError = null,
                commentsErrorRequiresLogin = false,
            )
        }
        cur.detail?.let { loadComments(it, mode) }
    }

    fun loadMoreComments() {
        val cur = mutableState.value
        val detail = cur.detail ?: return
        val loader = loadCommentsPage ?: return
        if (cur.commentsLoading || cur.commentsLoadingMore || !cur.commentsHasMore) return
        silentCommentsRefreshJob?.cancel()
        val sortMode = cur.commentSortMode
        val nextPage = cur.commentsNextPage.coerceAtLeast(2)
        mutableState.update { it.copy(commentsLoadingMore = true, commentsError = null) }
        commentsJob = viewModelScope.launch {
            try {
                val page = loader(detail, sortMode, cur.commentsNextOffset, nextPage)
                commentsLoadedExtraPages = true
                mutableState.update { s ->
                    if (s.commentSortMode != sortMode) return@update s
                    s.copy(
                        commentsLoadingMore = false,
                        comments = (s.comments + page.comments).distinctBy { it.id },
                        commentsTotalCount = page.totalCount.takeIf { it > 0 } ?: s.commentsTotalCount,
                        commentsHasMore = page.hasMore,
                        commentsNextOffset = page.nextOffset,
                        commentsNextPage = if (page.nextPage > 0) page.nextPage else nextPage + 1,
                        rawCommentCount = s.rawCommentCount + page.rawCount,
                        filteredCommentCount = s.filteredCommentCount + page.filteredOutCount,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                mutableState.update {
                    it.copy(
                        commentsLoadingMore = false,
                        commentActionError = e.message ?: "加载更多评论失败",
                        commentRequiresLogin = e is LoginRequiredException,
                    )
                }
            }
        }
    }

    fun toggleCommentLike(comment: DiscussionComment) = toggleCommentReaction(comment, isLike = true)

    fun toggleCommentHate(comment: DiscussionComment) = toggleCommentReaction(comment, isLike = false)

    private fun toggleCommentReaction(comment: DiscussionComment, isLike: Boolean) {
        if (comment.id <= 0L) return
        val detail = mutableState.value.detail ?: return
        val action = (if (isLike) likeCommentAction else hateCommentAction) ?: return
        if (!commentReactionInFlight.add(comment.id)) return
        val targetOn = if (isLike) !comment.isLiked else !comment.isHated
        val prev = Triple(comment.likeCount, comment.hateCount, comment.userAction)
        updateCommentById(comment.id) { applyReaction(it, isLike, targetOn) }
        viewModelScope.launch {
            try {
                action(detail, comment.id, targetOn)
            } catch (e: CancellationException) {
                rollbackReaction(comment.id, prev)
                throw e
            } catch (e: Exception) {
                rollbackReaction(comment.id, prev)
                val fallback = when {
                    e is LoginRequiredException && isLike -> "请先登录 B 站后再点赞"
                    e is LoginRequiredException -> "请先登录 B 站后再操作"
                    isLike -> "点赞操作失败"
                    else -> "点踩操作失败"
                }
                mutableState.update {
                    it.copy(commentActionError = e.message ?: fallback, commentRequiresLogin = e is LoginRequiredException)
                }
            } finally {
                commentReactionInFlight.remove(comment.id)
            }
        }
    }

    private fun rollbackReaction(id: Long, prev: Triple<Long, Long, Int>) =
        updateCommentById(id) { it.copy(likeCount = prev.first, hateCount = prev.second, userAction = prev.third) }

    fun startReplyTo(comment: DiscussionComment) {
        if (comment.id <= 0L) return
        val rootId = if (comment.rootId > 0L) comment.rootId else comment.id
        mutableState.update { it.copy(replyTarget = CommentReplyTarget(rootId, comment.id, comment.author)) }
    }

    fun clearReplyTarget() = mutableState.update { it.copy(replyTarget = null) }

    fun submitComment(rawMessage: String, onSubmitted: () -> Unit = {}) {
        val trimmed = rawMessage.trim()
        val cur = mutableState.value
        val detail = cur.detail ?: return
        val action = postCommentAction ?: return
        if (trimmed.isEmpty() || cur.commentSubmitting) return

        val target = cur.replyTarget
        val rootId = target?.rootId ?: cur.activeThreadRoot?.id ?: 0L
        val parentId = target?.parentId ?: cur.activeThreadRoot?.id ?: 0L
        val message = if (rootId > 0L && parentId != rootId && target != null && target.targetAuthor.isNotBlank() && !trimmed.startsWith("回复 @")) {
            "回复 @${target.targetAuthor} :$trimmed"
        } else {
            trimmed
        }

        mutableState.update { it.copy(commentSubmitting = true, commentActionError = null, commentRequiresLogin = false) }
        viewModelScope.launch {
            try {
                val created = action(detail, message, rootId, parentId) ?: DiscussionComment(
                    id = -System.currentTimeMillis(),
                    author = "我",
                    text = message,
                    likeCount = 0L,
                    createdAtEpochSeconds = System.currentTimeMillis() / 1000L,
                    rootId = rootId,
                    parentId = parentId,
                )
                mutableState.update { s ->
                    if (rootId == 0L) {
                        val (pinned, rest) = s.comments.partition { it.isTop }
                        val updated = (pinned + created + rest).distinctBy { it.id }
                        s.copy(
                            commentSubmitting = false,
                            comments = updated,
                            commentsLoaded = true,
                            commentsTotalCount = (s.commentsTotalCount + 1).coerceAtLeast(updated.size),
                            replyTarget = null,
                            commentNotice = "评论已发布",
                        )
                    } else {
                        val inThread = s.activeThreadRoot?.id == rootId
                        val replies = if (inThread) {
                            (s.threadReplies + created).distinctBy { it.id }.sortedWith(compareBy({ it.createdAtEpochSeconds }, { it.id }))
                        } else {
                            s.threadReplies
                        }
                        s.copy(
                            commentSubmitting = false,
                            comments = s.comments.map { if (it.id == rootId) it.copy(replyCount = it.replyCount + 1) else it },
                            commentsTotalCount = s.commentsTotalCount + 1,
                            activeThreadRoot = s.activeThreadRoot?.let { if (it.id == rootId) it.copy(replyCount = it.replyCount + 1) else it },
                            threadReplies = replies,
                            threadTotalCount = if (inThread) (s.threadTotalCount + 1).coerceAtLeast(replies.size) else s.threadTotalCount,
                            replyTarget = null,
                            commentNotice = "回复已发布",
                        )
                    }
                }
                onSubmitted()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val fallback = if (e is LoginRequiredException) "请先登录 B 站后再发表评论" else "发表评论失败"
                mutableState.update {
                    it.copy(commentSubmitting = false, commentActionError = e.message ?: fallback, commentRequiresLogin = e is LoginRequiredException)
                }
            }
        }
    }

    fun openCommentThread(root: DiscussionComment) {
        if (root.id <= 0L) return
        val detail = mutableState.value.detail ?: return
        threadJob?.cancel()
        mutableState.update {
            it.copy(
                activeThreadRoot = root, threadReplies = emptyList(), threadTotalCount = root.replyCount,
                threadLoading = true, threadLoadingMore = false, threadHasMore = false, threadNextPage = 1,
                threadError = null, replyTarget = null,
            )
        }
        fetchThreadPage(detail, root, page = 1, append = false)
    }

    fun retryThreadReplies() {
        val cur = mutableState.value
        val detail = cur.detail ?: return
        val root = cur.activeThreadRoot ?: return
        if (cur.threadLoading) return
        threadJob?.cancel()
        mutableState.update { it.copy(threadLoading = true, threadError = null) }
        fetchThreadPage(detail, root, page = 1, append = false)
    }

    fun loadMoreThreadReplies() {
        val cur = mutableState.value
        val detail = cur.detail ?: return
        val root = cur.activeThreadRoot ?: return
        if (cur.threadLoading || cur.threadLoadingMore || !cur.threadHasMore) return
        mutableState.update { it.copy(threadLoadingMore = true, threadError = null) }
        fetchThreadPage(detail, root, page = cur.threadNextPage.coerceAtLeast(2), append = true)
    }

    fun closeCommentThread() {
        val cur = mutableState.value
        val wasInThread = cur.activeThreadRoot != null
        threadJob?.cancel()
        mutableState.update {
            it.copy(
                activeThreadRoot = null, threadReplies = emptyList(), threadTotalCount = 0,
                threadLoading = false, threadLoadingMore = false, threadHasMore = false, threadNextPage = 1,
                threadError = null, replyTarget = null,
            )
        }
        if (wasInThread && cur.commentsVisible && cur.commentsLoaded && cur.commentsEnabled) {
            cur.detail?.let { refreshCommentsSilently(it, cur.commentSortMode) }
        }
    }

    fun clearCommentActionError() = mutableState.update { it.copy(commentActionError = null, commentRequiresLogin = false) }

    fun clearCommentNotice() = mutableState.update { it.copy(commentNotice = null) }

    private fun fetchThreadPage(detail: VideoDetail, root: DiscussionComment, page: Int, append: Boolean) {
        val loader = loadSubRepliesPage ?: run {
            mutableState.update { it.copy(threadLoading = false, threadLoadingMore = false, threadHasMore = false) }
            return
        }
        threadJob = viewModelScope.launch {
            try {
                val res = loader(detail, root.id, page)
                mutableState.update { s ->
                    if (s.activeThreadRoot?.id != root.id) return@update s
                    val merged = if (append) {
                        (s.threadReplies + res.replies).distinctBy { it.id }.sortedWith(compareBy({ it.createdAtEpochSeconds }, { it.id }))
                    } else {
                        res.replies
                    }
                    s.copy(
                        activeThreadRoot = res.root?.let { r -> r.copy(replyCount = maxOf(r.replyCount, res.totalCount, root.replyCount)) } ?: s.activeThreadRoot,
                        threadReplies = merged,
                        threadTotalCount = res.totalCount.coerceAtLeast(merged.size),
                        threadLoading = false,
                        threadLoadingMore = false,
                        threadHasMore = res.hasMore,
                        threadNextPage = res.page + 1,
                        threadError = null,
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                mutableState.update { s ->
                    if (s.activeThreadRoot?.id != root.id) return@update s
                    s.copy(threadLoading = false, threadLoadingMore = false, threadError = e.message ?: "楼中楼回复加载失败")
                }
            }
        }
    }

    private fun applyReaction(c: DiscussionComment, isLike: Boolean, targetOn: Boolean): DiscussionComment {
        val nextLikes = when {
            isLike && targetOn && !c.isLiked -> c.likeCount + 1L
            (isLike && !targetOn || !isLike && targetOn) && c.isLiked -> (c.likeCount - 1L).coerceAtLeast(0L)
            else -> c.likeCount
        }
        val nextHates = when {
            !isLike && targetOn && !c.isHated && c.hateCount > 0L -> c.hateCount + 1L
            (!isLike && !targetOn || isLike && targetOn) && c.isHated && c.hateCount > 0L -> (c.hateCount - 1L).coerceAtLeast(0L)
            else -> c.hateCount
        }
        return c.copy(likeCount = nextLikes, hateCount = nextHates, userAction = if (!targetOn) 0 else if (isLike) 1 else 2)
    }

    private fun updateCommentById(commentId: Long, transform: (DiscussionComment) -> DiscussionComment) {
        mutableState.update { s ->
            s.copy(
                comments = s.comments.map { if (it.id == commentId) transform(it) else it },
                activeThreadRoot = s.activeThreadRoot?.let { if (it.id == commentId) transform(it) else it },
                threadReplies = s.threadReplies.map { if (it.id == commentId) transform(it) else it },
            )
        }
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

    internal fun resolveDisplayedCollection(reverseOrderOverride: Boolean? = null): PlaybackPlaylist? {
        val local = state.value.activePlaylist?.takeIf {
            it.sourceType == PlaylistSourceType.LOCAL_DOWNLOADS && it.currentItem()?.bvid == bvid
        }
        return if (local != null || state.value.downloadKey != null) local else resolveNativeCollection(reverseOrderOverride)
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

    private fun loadComments(detail: VideoDetail, sortMode: CommentSortMode = mutableState.value.commentSortMode) {
        silentCommentsRefreshJob?.cancel()
        commentsLoadedExtraPages = false
        mutableState.update {
            it.copy(commentsLoading = true, commentsLoadingMore = false, commentsVisible = true, commentsError = null, commentsErrorRequiresLogin = false)
        }
        commentsJob = viewModelScope.launch {
            try {
                val page = loadCommentsPage?.invoke(detail, sortMode, "", 1)
                if (page != null) {
                    mutableState.update { s ->
                        if (s.commentSortMode != sortMode) return@update s
                        s.copy(
                            commentsLoading = false, commentsLoaded = true, comments = page.comments,
                            commentsTotalCount = page.totalCount, commentsHasMore = page.hasMore,
                            commentsNextOffset = page.nextOffset, commentsNextPage = if (page.nextPage > 0) page.nextPage else 2,
                            rawCommentCount = page.rawCount, filteredCommentCount = page.filteredOutCount,
                            commentsError = null, commentsErrorRequiresLogin = false,
                        )
                    }
                } else {
                    val res = loadFilteredComments(detail)
                    mutableState.update {
                        it.copy(
                            commentsLoading = false, commentsLoaded = true, comments = res.kept,
                            commentsTotalCount = res.rawCount, commentsHasMore = false,
                            rawCommentCount = res.rawCount, filteredCommentCount = res.dropped.size,
                            commentsError = null, commentsErrorRequiresLogin = false,
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                mutableState.update {
                    it.copy(commentsLoading = false, commentsLoaded = false, commentsError = e.message ?: "评论加载失败", commentsErrorRequiresLogin = e is LoginRequiredException)
                }
            }
        }
    }

    private fun refreshCommentsSilently(detail: VideoDetail, sortMode: CommentSortMode) {
        val cur = mutableState.value
        if (!cur.commentsEnabled || !cur.commentsLoaded || cur.commentsLoading || cur.commentsLoadingMore || silentCommentsRefreshJob?.isActive == true) {
            return
        }
        silentCommentsRefreshJob = viewModelScope.launch {
            try {
                val page = loadCommentsPage?.invoke(detail, sortMode, "", 1)
                if (page != null) {
                    mutableState.update { s ->
                        if (!s.commentsEnabled || s.commentSortMode != sortMode || !s.commentsLoaded || s.commentsLoading || s.commentsLoadingMore) {
                            return@update s
                        }
                        if (commentsLoadedExtraPages) {
                            val freshIds = page.comments.mapTo(HashSet(page.comments.size)) { it.id }
                            val merged = (page.comments + s.comments.filter { it.id > 0L && it.id !in freshIds }).distinctBy { it.id }
                            s.copy(
                                comments = merged,
                                commentsTotalCount = page.totalCount.takeIf { it > 0 } ?: s.commentsTotalCount,
                            )
                        } else {
                            s.copy(
                                comments = page.comments,
                                commentsTotalCount = page.totalCount,
                                commentsHasMore = page.hasMore,
                                commentsNextOffset = page.nextOffset,
                                commentsNextPage = if (page.nextPage > 0) page.nextPage else 2,
                                rawCommentCount = page.rawCount,
                                filteredCommentCount = page.filteredOutCount,
                            )
                        }
                    }
                } else {
                    val res = loadFilteredComments(detail)
                    mutableState.update { s ->
                        if (!s.commentsEnabled || s.commentSortMode != sortMode || !s.commentsLoaded || s.commentsLoading || s.commentsLoadingMore) {
                            return@update s
                        }
                        s.copy(
                            comments = res.kept,
                            commentsTotalCount = res.rawCount,
                            rawCommentCount = res.rawCount,
                            filteredCommentCount = res.dropped.size,
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // 静默刷新失败时不打断当前评论列表，也不覆盖已有数据或展示错误提示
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
