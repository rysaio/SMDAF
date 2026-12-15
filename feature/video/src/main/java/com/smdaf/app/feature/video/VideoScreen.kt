package com.smdaf.app.feature.video

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smdaf.app.domain.PlaybackPlaylist
import com.smdaf.app.domain.PlaylistItem
import com.smdaf.app.domain.VideoPage
import com.smdaf.app.feature.video.player.ActivePlaybackHost
import com.smdaf.app.feature.video.player.NativeVideoPlayer
import com.smdaf.app.feature.video.player.PlaybackRuntime
import com.smdaf.app.feature.video.player.ui.PlayerFullscreen
import com.smdaf.app.feature.video.player.ui.PlayerFullscreenMode
import com.smdaf.app.feature.video.player.ui.PlayerPagesSheet
import com.smdaf.app.feature.video.player.ui.PlayerSettingsCallbacks
import com.smdaf.app.feature.video.player.ui.playerTime
import com.smdaf.app.navigation.VideoTransitionSeed
import com.smdaf.app.ui.components.FadingTitle
import com.smdaf.app.ui.components.AuthorAvatar
import com.smdaf.app.ui.components.FEED_CARD_SPACING
import com.smdaf.app.ui.components.FavoriteCategorySheet
import com.smdaf.app.ui.components.LocalIsTopRoute
import com.smdaf.app.ui.components.MessagePanel
import com.smdaf.app.ui.components.SmdafVerticalFeedList
import com.smdaf.app.ui.components.YouTubeVideoCardSkeleton
import com.smdaf.app.ui.components.rememberFeedListState
import com.smdaf.app.ui.designsystem.SmdafIcons
import com.smdaf.app.ui.designsystem.SmdafShimmerBox
import com.smdaf.app.ui.formatViewCount
import com.smdaf.app.ui.relativePublishedTime
import com.smdaf.app.ui.theme.FollowPillContainerDark
import com.smdaf.app.ui.theme.FollowPillContainerLight
import com.smdaf.app.ui.theme.FollowPillContentDark
import com.smdaf.app.ui.theme.FollowPillContentLight
import com.smdaf.app.ui.theme.VideoDetailBackgroundDark
import com.smdaf.app.ui.theme.VideoDetailBackgroundLight
import com.smdaf.app.ui.theme.VideoDetailChipDark
import com.smdaf.app.ui.theme.VideoDetailChipLight
import com.smdaf.app.ui.theme.VideoDetailTextPrimaryDark
import com.smdaf.app.ui.theme.VideoDetailTextPrimaryLight
import com.smdaf.app.ui.theme.VideoDetailTextSecondaryDark
import com.smdaf.app.ui.theme.VideoDetailTextSecondaryLight
import com.smdaf.app.ui.theme.VideoDetailTitleDark
import kotlin.math.roundToInt

internal val VIDEO_DETAIL_HEADER_TOP_PADDING = 18.dp
internal val VIDEO_DETAIL_TITLE_FONT_SIZE = 18.sp
internal val VIDEO_DETAIL_TITLE_LINE_HEIGHT = 23.sp
internal val VIDEO_DETAIL_TITLE_FONT_WEIGHT = FontWeight.Bold
internal val VIDEO_DETAIL_META_FONT_SIZE = 13.sp
internal val VIDEO_DETAIL_META_LINE_HEIGHT = 17.5.sp
internal val VIDEO_DETAIL_DESCRIPTION_FONT_SIZE = 12.5.sp
internal val VIDEO_DETAIL_DESCRIPTION_LINE_HEIGHT = 17.5.sp
internal val VIDEO_DETAIL_RELATED_TOP_SPACING = 72.dp
internal val VIDEO_DETAIL_ACTION_HEIGHT = 36.dp
private val VIDEO_DETAIL_ACTION_TEXT_STYLE = androidx.compose.ui.text.TextStyle(
    fontSize = 14.sp,
    lineHeight = 18.sp,
    fontWeight = FontWeight.Medium,
)
private val VIDEO_DETAIL_RELATED_TOP_SPACER_HEIGHT = VIDEO_DETAIL_RELATED_TOP_SPACING - FEED_CARD_SPACING * 2
private val VIDEO_DETAIL_SKELETON_RELATED_EXTRA_SPACING = VIDEO_DETAIL_RELATED_TOP_SPACING - FEED_CARD_SPACING

/** 判定退出视频页时是否应保留底栏 MiniPlayer 续播：仅在开关开启且当前视频处于播放/就绪态时保留。 */
fun shouldKeepMiniPlayerOnExit(
    miniPlayerEnabled: Boolean,
    isActivelyPlaying: Boolean,
): Boolean = miniPlayerEnabled && isActivelyPlaying

@Composable
fun VideoScreen(
    viewModel: VideoViewModel,
    playbackRuntime: PlaybackRuntime? = null,
    activePlayback: ActivePlaybackHost? = null,
    blockedAuthorMid: Long? = null,
    initialCoverUrl: String = "",
    autoPlay: Boolean = false,
    ownsDisplay: Boolean = true,
    blockedByMiniPlayer: Boolean = false,
    deferPlaybackTakeover: Boolean = false,
    allowMinimizeOnBack: Boolean = true,
    fullscreenMode: PlayerFullscreenMode? = null,
    fullscreenExitNonce: Int = 0,
    onEnterFullscreen: ((Boolean) -> Unit)? = null,
    onExitFullscreen: (() -> Unit)? = null,
    onExpandSettled: () -> Unit = {},
    onRequestManualTakeover: () -> Unit = {},
    exitFrame: ImageBitmap? = null,
    closeTarget: VideoCloseTarget? = null,
    onFolded: () -> Unit = {},
    @Suppress("UNUSED_PARAMETER") sharedTransitionKey: String = "",
    coverPlaceholderKey: String = "",
    transitionSeed: VideoTransitionSeed = VideoTransitionSeed(),
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenAuthor: (Long, String, String) -> Unit = { _, _, _ -> },
    onLogin: () -> Unit = {},
    onSwitchVideo: (String, String, Boolean) -> Unit = { _, _, _ -> },
    onOpenVideo: (String, String) -> Unit = { id, cover -> onSwitchVideo(id, cover, false) },
    onOpenPlaylist: ((PlaybackPlaylist, Int, Boolean) -> Unit)? = null,
    onSelectQueueItem: ((PlaylistItem, Boolean) -> Unit)? = null,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val isTopRoute = LocalIsTopRoute.current
    var localFullscreenPortrait by remember(viewModel) { mutableStateOf<Boolean?>(null) }
    val externallyManagedFullscreen = onEnterFullscreen != null && onExitFullscreen != null
    val fullscreenPortrait: Boolean? = if (externallyManagedFullscreen) {
        when (fullscreenMode) {
            PlayerFullscreenMode.PORTRAIT -> true
            PlayerFullscreenMode.LANDSCAPE -> false
            null -> null
        }
    } else {
        localFullscreenPortrait
    }
    var playerSettingsVisible by remember(viewModel) { mutableStateOf(false) }
    var playbackQueueVisible by remember(viewModel) { mutableStateOf(false) }
    var pagesSheetVisible by remember(viewModel) { mutableStateOf(false) }
    var categorySheetVisible by remember(viewModel) { mutableStateOf(false) }
    var descriptionExpanded by remember(viewModel) { mutableStateOf(false) }
    var playlistExpanded by remember(viewModel) { mutableStateOf(false) }
    var collectionReverseOverride by remember(viewModel) { mutableStateOf<Boolean?>(null) }
    var detailTopPx by remember(viewModel) { mutableStateOf<Int?>(null) }
    var collapsedHeaderHeightPx by remember(viewModel) { mutableStateOf<Int?>(null) }
    var playStartSignal by remember(viewModel) { mutableIntStateOf(0) }
    val fullscreen = fullscreenPortrait != null
    // 外层根级 FullscreenPlayerSession 接管全屏时，详情页保持静默竖屏布局不与全屏播放层抢占舞台或返回键
    val delegatedFullscreenActive = externallyManagedFullscreen && fullscreen
    val localUiFullscreen = fullscreen && !delegatedFullscreenActive
    val detailScroll = rememberFeedListState()
    val enterFullscreenAction: (Boolean) -> Unit = { portrait ->
        playerSettingsVisible = false
        playbackQueueVisible = false
        categorySheetVisible = false
        if (externallyManagedFullscreen) {
            onEnterFullscreen(portrait)
        } else {
            localFullscreenPortrait = portrait
        }
    }
    val exitFullscreenAction: () -> Unit = {
        playerSettingsVisible = false
        playbackQueueVisible = false
        categorySheetVisible = false
        if (externallyManagedFullscreen) {
            onExitFullscreen()
        } else {
            localFullscreenPortrait = null
        }
    }
    val latestExitFullscreen by rememberUpdatedState(exitFullscreenAction)
    LaunchedEffect(fullscreen, fullscreenPortrait) {
        playerSettingsVisible = false
        playbackQueueVisible = false
        categorySheetVisible = false
    }

    val effectivePlaceholderKey = transitionSeed.coverPlaceholderKey.ifBlank { coverPlaceholderKey }
    val activeCoverUrl = initialCoverUrl.ifBlank { state.detail?.coverUrl.orEmpty() }

    val displayTitle = state.detail?.title?.ifBlank { transitionSeed.title } ?: transitionSeed.title
    val displayCreatorName = state.detail?.creatorName?.ifBlank { transitionSeed.creatorName } ?: transitionSeed.creatorName
    val displayCreatorId = state.detail?.creatorId?.takeIf { it > 0L } ?: transitionSeed.creatorId
    val displayCreatorAvatar = state.detail?.creatorAvatar?.ifBlank { transitionSeed.creatorAvatar }
        ?: transitionSeed.creatorAvatar
    val displayPublishedAt = state.detail?.publishedAtEpochSeconds?.takeIf { it > 0L }
        ?: transitionSeed.publishedAtEpochSeconds
    val displayViewCount = state.detail?.stat?.view?.takeIf { it > 0L } ?: transitionSeed.viewCount
    val activePages = state.detail?.pages.orEmpty()
    val activeCid = state.selectedCid.takeIf { it > 0L } ?: (state.detail?.cid ?: 0L)
    val matchedPlaybackSource = state.playback.takeIf {
        !state.pageSwitching && (state.playbackCid <= 0L || state.playbackCid == activeCid)
    }

    if (activePlayback != null) {
        val hostSnapshot by activePlayback.snapshot.collectAsStateWithLifecycle()
        LaunchedEffect(hostSnapshot.bvid, hostSnapshot.cid, viewModel.videoBvid, activePages, state.pageSwitching) {
            if (!state.pageSwitching &&
                hostSnapshot.bvid == viewModel.videoBvid &&
                hostSnapshot.cid > 0L &&
                hostSnapshot.cid == activePlayback.currentCid
            ) {
                viewModel.syncExternalCid(hostSnapshot.cid)
            }
        }
    }

    LaunchedEffect(
        activePlayback,
        isTopRoute,
        blockedByMiniPlayer,
        deferPlaybackTakeover,
        viewModel.videoBvid,
        displayTitle,
        displayCreatorName,
        displayCreatorId,
        displayCreatorAvatar,
        activeCoverUrl,
        displayPublishedAt,
        displayViewCount,
        activeCid,
        activePages,
        state.pageSwitching,
    ) {
        if (isTopRoute && activePlayback != null && !blockedByMiniPlayer && !deferPlaybackTakeover) {
            val confirmedCid = if (!state.pageSwitching &&
                (!activePlayback.ownsSource(viewModel.videoBvid) || activePlayback.ownsSource(viewModel.videoBvid, activeCid))
            ) {
                activeCid
            } else {
                0L
            }
            activePlayback.updateMetadata(
                bvid = viewModel.videoBvid,
                title = displayTitle,
                creatorName = displayCreatorName,
                creatorId = displayCreatorId,
                creatorAvatar = displayCreatorAvatar,
                coverUrl = activeCoverUrl,
                publishedAtEpochSeconds = displayPublishedAt,
                viewCount = displayViewCount,
                cid = confirmedCid,
                pages = activePages,
            )
        }
    }

    BackHandler(enabled = isTopRoute && !fullscreen, onBack = onBack)
    if (!externallyManagedFullscreen) {
        PlayerFullscreen(localFullscreenPortrait) { localFullscreenPortrait = null }
    }
    val activity = LocalActivity.current
    val view = LocalView.current
    val controller = activity?.let { WindowCompat.getInsetsController(it.window, view) }
    val isLightTheme = MaterialTheme.colorScheme.background.luminance() >= 0.5f
    DisposableEffect(activity, view, isTopRoute, isLightTheme) {
        if (isTopRoute) {
            controller?.isAppearanceLightStatusBars = false
        }
        onDispose {
            if (isTopRoute) {
                controller?.isAppearanceLightStatusBars = isLightTheme
            }
        }
    }

    val nativeCollection = remember(
        state.detail?.bvid,
        state.detail?.ugcSeason,
        state.activeNativeCollection,
        collectionReverseOverride,
    ) {
        viewModel.resolveNativeCollection(collectionReverseOverride)
    }

    val settingsAnchorTopPx = if (fullscreen) {
        null
    } else {
        detailTopPx?.let { top -> collapsedHeaderHeightPx?.let { height -> top + height } ?: top }
    }
    val latestFullscreen by rememberUpdatedState(fullscreen)
    val handleSelectQueueItem = remember(viewModel, activePlayback, onSelectQueueItem, onSwitchVideo) {
        { item: PlaylistItem ->
            val currentState = viewModel.state.value
            if (item.bvid != currentState.detail?.bvid && item.bvid != viewModel.videoBvid) {
                val wasPreviousPlaying = activePlayback?.isActivelyPlaying(viewModel.videoBvid) == true
                val shouldAutoPlay = shouldAutoPlayOnPlaylistSwitch(
                    sourceType = currentState.activePlaylist?.sourceType,
                    wasPreviousPlaying = wasPreviousPlaying,
                    autoPlayOnOpen = currentState.autoPlayOnOpen,
                    inFullscreen = latestFullscreen,
                )
                if (onSelectQueueItem != null) {
                    onSelectQueueItem(item, shouldAutoPlay)
                } else {
                    onSwitchVideo(item.bvid, item.coverUrl, shouldAutoPlay)
                }
            }
        }
    }
    val handleRemoveQueueItem = remember(viewModel, activePlayback, handleSelectQueueItem) {
        { index: Int ->
            val result = viewModel.removeQueueItem(index)
            val replacement = result?.replacementCurrent
            if (result != null && result.removedCurrent && replacement != null) {
                if (result.removedItem.bvid == viewModel.videoBvid) {
                    handleSelectQueueItem(replacement)
                } else if (activePlayback != null && activePlayback.snapshot.value.bvid == result.removedItem.bvid) {
                    val wasPlaying = activePlayback.snapshot.value.playWhenReady
                    activePlayback.openMiniItem(replacement, autoPlay = wasPlaying)
                }
            }
        }
    }

    val latestOnFolded by rememberUpdatedState(onFolded)
    VideoTransitionHost(
        bvid = viewModel.videoBvid,
        launchRect = transitionSeed.launchRect,
        isFromMiniPlayer = transitionSeed.isFromMiniPlayer,
        skipExpandAnimation = transitionSeed.skipExpandAnimation,
        bottomBarRestoredVisible = closeTarget?.aboveBottomBar == true,
        onExpandSettled = onExpandSettled,
        onClosingStart = {},
        onCloseComplete = { latestOnFolded() },
        contentController = { overlayController ->
            LaunchedEffect(closeTarget) {
                if (closeTarget != null) overlayController.close(closeTarget.toMiniPlayer)
            }
        },
        fullscreen = localUiFullscreen,
        videoCanvas = { canvasModifier, folding, revealReady, surfaceReady, useTextureSurface, blockStageTouches ->
            val playerSettingsCallbacks = remember(viewModel, onOpenSettings) {
                PlayerSettingsCallbacks(
                    onAspectModeChange = viewModel::setAspectMode,
                    onSingleLoopChange = viewModel::setSingleLoop,
                    onListLoopChange = viewModel::setListLoop,
                    onBackgroundPlaybackChange = viewModel::setBackgroundPlayback,
                    onOpenMorePlaybackSettings = {
                        latestExitFullscreen()
                        onOpenSettings()
                    },
                )
            }
            NativeVideoPlayer(
                source = matchedPlaybackSource,
                revision = state.playbackRevision,
                fallbackMessage = state.playbackError,
                onBack = { if (fullscreen) exitFullscreenAction() else onBack() },
                fullscreen = localUiFullscreen,
                fullscreenPortrait = localUiFullscreen && fullscreenPortrait == true,
                fullscreenExitNonce = fullscreenExitNonce,
                onToggleFullscreen = { portrait ->
                    if (fullscreen) exitFullscreenAction() else enterFullscreenAction(portrait)
                },
                videoBvid = viewModel.videoBvid,
                videoTitle = displayTitle,
                coverUrl = activeCoverUrl,
                coverPlaceholderKey = effectivePlaceholderKey,
                revealReady = revealReady,
                surfaceReady = surfaceReady,
                useTextureSurface = useTextureSurface,
                blockStageTouches = blockStageTouches,
                deferPlaybackTakeover = deferPlaybackTakeover,
                autoPlay = autoPlay,
                ownsDisplay = ownsDisplay && !delegatedFullscreenActive,
                blockedByMiniPlayer = blockedByMiniPlayer,
                onRequestManualTakeover = onRequestManualTakeover,
                exitFrame = exitFrame,
                videoCid = activeCid,
                interactive = isTopRoute && !folding && !delegatedFullscreenActive,
                minimizeOnBack = state.miniPlayerOnExit && allowMinimizeOnBack,
                singleLoop = state.playerSingleLoop,
                listLoop = state.playerListLoop,
                aspectMode = state.playerAspectMode,
                defaultPlaybackSpeed = state.playerPlaybackSpeed,
                backgroundPlayback = state.backgroundPlayback,
                playerVolume = state.playerVolume,
                volumeEqualizerEnabled = state.volumeEqualizerEnabled,
                videoCodecPreference = state.videoCodecPreference,
                playerEngine = state.playerEngine,
                playStartSignal = playStartSignal,
                playerSettingsVisible = playerSettingsVisible,
                onPlayerSettingsVisibleChange = { visible ->
                    if (visible) playbackQueueVisible = false
                    playerSettingsVisible = visible
                },
                externalPanelVisible = playbackQueueVisible,
                onOpenPlaybackQueue = {
                    playerSettingsVisible = false
                    playbackQueueVisible = true
                },
                fullscreenSidebarOverlay = {
                    val queueState by viewModel.state.collectAsStateWithLifecycle()
                    PlaybackQueueSidebar(
                        visible = playbackQueueVisible,
                        playlist = queueState.activePlaylist,
                        onSelectItem = handleSelectQueueItem,
                        onMoveItem = viewModel::moveQueueItem,
                        onRemoveItem = handleRemoveQueueItem,
                        onDismiss = { playbackQueueVisible = false },
                    )
                },
                settingsAnchorTopPx = settingsAnchorTopPx,
                playerSettingsCallbacks = playerSettingsCallbacks,
                isLoading = state.loading || state.pageSwitching,
                onRetry = if (state.detail != null && !state.loading && !state.pageSwitching) viewModel::retryPlayback else null,
                playbackRuntime = playbackRuntime,
                activePlayback = activePlayback,
                resetPositionKey = viewModel.videoBvid,
                onPlaybackEnded = if (activePlayback == null) ({
                    val playlist = state.activePlaylist
                    val next = playlist?.nextIndex(wrapAround = state.playerListLoop)
                    if (!state.playerSingleLoop && playlist != null && next != null) {
                        val autoPlayNext = state.playerListLoop ||
                            playlist.sourceType.isNativeCollectionOrSeries ||
                            state.autoPlayOnOpen
                        if (onOpenPlaylist != null) {
                            onOpenPlaylist(playlist, next, autoPlayNext)
                        } else {
                            val item = playlist.orderedItems()[next]
                            onSwitchVideo(item.bvid, item.coverUrl, autoPlayNext)
                        }
                    }
                }) else null,
                modifier = canvasModifier,
            )
        },
        detailContent = { detailModifier ->
            Box(
                modifier = detailModifier
                    .onGloballyPositioned { coords ->
                        if (coords.isAttached) {
                            detailTopPx = coords.positionInRoot().y.roundToInt()
                        }
                    }
                    .windowInsetsPadding(
                        WindowInsets.systemBars.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
                    ),
            ) {
                when {
                    state.error != null && state.detail == null && displayTitle.isBlank() -> {
                        MessagePanel(
                            title = "视频没有加载出来",
                            detail = state.error.orEmpty(),
                            actionLabel = "重试",
                            onAction = viewModel::load,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                    state.detail == null && displayTitle.isBlank() -> {
                        val detailBackgroundColor = if (isLightTheme) {
                            VideoDetailBackgroundLight
                        } else {
                            VideoDetailBackgroundDark
                        }
                        VideoDetailLoadingSkeleton(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(detailBackgroundColor),
                        )
                    }
                    else -> {
                        YouTubeVideoDetailFeed(
                            bvid = viewModel.videoBvid,
                            state = state,
                            displayTitle = displayTitle,
                            displayCreatorName = displayCreatorName,
                            displayCreatorId = displayCreatorId,
                            displayCreatorAvatar = displayCreatorAvatar,
                            displayPublishedAt = displayPublishedAt,
                            displayViewCount = displayViewCount,
                            nativeCollection = nativeCollection,
                            descriptionExpanded = descriptionExpanded,
                            playlistExpanded = playlistExpanded,
                            scroll = detailScroll,
                            blockedAuthorMid = blockedAuthorMid,
                            onCollapsedHeaderHeightChanged = { heightPx -> collapsedHeaderHeightPx = heightPx },
                            onRetryDetail = viewModel::load,
                            onToggleDescriptionExpanded = { descriptionExpanded = !descriptionExpanded },
                            onSeekToTimestamp = { targetMs ->
                                val host = activePlayback ?: return@YouTubeVideoDetailFeed
                                host.seekVideo(viewModel.videoBvid, targetMs, autoPlay = true)
                                if (!host.hasStartedVideo(viewModel.videoBvid)) {
                                    playStartSignal += 1
                                }
                                Toast.makeText(context, "已跳转至 ${playerTime(targetMs)}", Toast.LENGTH_SHORT).show()
                            },
                            onToggleLike = viewModel::toggleLike,
                            onToggleFavorite = viewModel::toggleFavorite,
                            onOpenFavoriteCategories = { categorySheetVisible = true },
                            onToggleFollow = viewModel::toggleFollow,
                            onClearFollowError = viewModel::clearFollowError,
                            onOpenAuthor = onOpenAuthor,
                            onLogin = onLogin,
                            onTogglePlaylistExpanded = {
                                playlistExpanded = !playlistExpanded
                            },
                            onTogglePlaylistReverse = {
                                val currentReverse = nativeCollection?.reverseOrder ?: true
                                collectionReverseOverride = !currentReverse
                            },
                            onPlayCollectionInCurrentOrder = {
                                val collection = nativeCollection ?: return@YouTubeVideoDetailFeed
                                viewModel.activateNativeCollection(collection)
                                if (activePlayback?.hasStartedVideo(viewModel.videoBvid) != true) {
                                    playStartSignal += 1
                                }
                                val orderLabel = if (collection.reverseOrder) "倒序" else "正序"
                                Toast.makeText(context, "已按${orderLabel}顺序播放", Toast.LENGTH_SHORT).show()
                                playlistExpanded = false
                            },
                            onSelectPlaylistItem = { item ->
                                val collection = nativeCollection ?: return@YouTubeVideoDetailFeed
                                if (item.bvid == state.detail?.bvid || item.bvid == viewModel.videoBvid) {
                                    viewModel.activateNativeCollection(collection)
                                    playlistExpanded = false
                                    return@YouTubeVideoDetailFeed
                                }
                                val targetIdx = collection.orderedItems()
                                    .indexOfFirst { it.bvid == item.bvid }
                                val wasPreviousPlaying = activePlayback?.isActivelyPlaying(viewModel.videoBvid) == true
                                val shouldAutoPlay = shouldAutoPlayOnPlaylistSwitch(
                                    sourceType = collection.sourceType,
                                    wasPreviousPlaying = wasPreviousPlaying,
                                    autoPlayOnOpen = state.autoPlayOnOpen,
                                )
                                playlistExpanded = false
                                if (targetIdx >= 0 && onOpenPlaylist != null) {
                                    onOpenPlaylist(collection, targetIdx, shouldAutoPlay)
                                } else {
                                    onSwitchVideo(item.bvid, item.coverUrl, shouldAutoPlay)
                                }
                            },
                            onRetryRecommendations = viewModel::retryRecommendations,
                            onOpenRecommendedVideo = onOpenVideo,
                            pages = activePages,
                            activeCid = activeCid,
                            onSelectPage = { page ->
                                viewModel.selectPage(page.cid)
                                if (activePlayback?.hasStartedVideo(viewModel.videoBvid) != true) {
                                    playStartSignal += 1
                                }
                            },
                            onOpenAllPages = { pagesSheetVisible = true },
                        )
                    }
                }
            }
        },
    )

    val useLandscapeSidebar = localUiFullscreen && fullscreenPortrait != true
    if (!delegatedFullscreenActive && !useLandscapeSidebar && playbackQueueVisible && isTopRoute) {
        val isPortraitFullscreen = localUiFullscreen && fullscreenPortrait == true
        PlaybackQueueSheet(
            playlist = state.activePlaylist,
            darkSurface = isPortraitFullscreen,
            anchorTopPx = if (isPortraitFullscreen) null else settingsAnchorTopPx,
            heightFraction = if (isPortraitFullscreen) 0.5f else null,
            onSelectItem = handleSelectQueueItem,
            onMoveItem = viewModel::moveQueueItem,
            onRemoveItem = handleRemoveQueueItem,
            onDismiss = { playbackQueueVisible = false },
        )
    }

    if (pagesSheetVisible && activePages.size > 1 && isTopRoute) {
        PlayerPagesSheet(
            pages = activePages,
            currentCid = activeCid,
            darkSurface = false,
            anchorTopPx = settingsAnchorTopPx,
            onSelectPage = { page ->
                viewModel.selectPage(page.cid)
                if (activePlayback?.hasStartedVideo(viewModel.videoBvid) != true) {
                    playStartSignal += 1
                }
            },
            onDismiss = { pagesSheetVisible = false },
        )
    }

    if (categorySheetVisible) {
        FavoriteCategorySheet(
            currentCategory = state.favoriteCategory,
            categories = state.availableCategories,
            onSelectCategory = viewModel::selectFavoriteCategory,
            onCreateCategory = viewModel::createAndSelectCategory,
            onRemoveFavorite = viewModel::toggleFavorite,
            onDismiss = { categorySheetVisible = false },
        )
    }
}

@Composable
private fun YouTubeVideoDetailFeed(
    bvid: String,
    state: VideoUiState,
    displayTitle: String,
    displayCreatorName: String,
    displayCreatorId: Long,
    displayCreatorAvatar: String,
    displayPublishedAt: Long,
    displayViewCount: Long,
    nativeCollection: PlaybackPlaylist?,
    descriptionExpanded: Boolean,
    playlistExpanded: Boolean,
    scroll: LazyListState,
    blockedAuthorMid: Long?,
    onCollapsedHeaderHeightChanged: (Int) -> Unit,
    onRetryDetail: () -> Unit,
    onToggleDescriptionExpanded: () -> Unit,
    onSeekToTimestamp: (Long) -> Unit,
    onToggleLike: () -> Unit,
    onToggleFavorite: () -> Unit,
    onOpenFavoriteCategories: () -> Unit,
    onToggleFollow: () -> Unit,
    onClearFollowError: () -> Unit,
    onOpenAuthor: (Long, String, String) -> Unit,
    onLogin: () -> Unit,
    onTogglePlaylistExpanded: () -> Unit,
    onTogglePlaylistReverse: () -> Unit,
    onPlayCollectionInCurrentOrder: () -> Unit,
    onSelectPlaylistItem: (PlaylistItem) -> Unit,
    onRetryRecommendations: () -> Unit,
    onOpenRecommendedVideo: (String, String) -> Unit,
    pages: List<VideoPage> = emptyList(),
    activeCid: Long = 0L,
    onSelectPage: (VideoPage) -> Unit = {},
    onOpenAllPages: () -> Unit = {},
) {
    val activeNativeCollection = nativeCollection?.takeIf { it.orderedItems().isNotEmpty() }
    SmdafVerticalFeedList(
        state = scroll,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(FEED_CARD_SPACING),
        blockHorizontalDragClick = true,
    ) {
        item(key = "yt-detail-header", contentType = "detail-header") {
            val context = LocalContext.current
            val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
            val followPillShape = CircleShape
            val primaryTextColor = videoDetailPrimaryContentColor()
            val titleTextColor = videoDetailTitleColor()
            val secondaryTextColor = videoDetailSecondaryContentColor()
            val descTransition = updateTransition(targetState = descriptionExpanded, label = "desc-expand")
            val chevronRotation by animateFloatAsState(
                targetValue = if (descriptionExpanded) 180f else 0f,
                animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
                label = "desc-chevron",
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .onGloballyPositioned { coords ->
                        if (coords.isAttached && !descTransition.currentState && !descTransition.targetState) {
                            onCollapsedHeaderHeightChanged(coords.size.height)
                        }
                    }
                    .padding(
                        start = 14.dp,
                        end = 14.dp,
                        top = VIDEO_DETAIL_HEADER_TOP_PADDING,
                        bottom = 14.dp,
                    ),
            ) {
                    // 1. 主标题 + 紧凑元信息（B 站风格点击原地展开/收起完整标题与视频简介）
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onToggleDescriptionExpanded),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            FadingTitle(
                                text = displayTitle,
                                style = MaterialTheme.typography.titleLarge.copy(
                                    fontSize = VIDEO_DETAIL_TITLE_FONT_SIZE,
                                    lineHeight = VIDEO_DETAIL_TITLE_LINE_HEIGHT,
                                    fontWeight = VIDEO_DETAIL_TITLE_FONT_WEIGHT,
                                    letterSpacing = 0.sp,
                                ),
                                color = titleTextColor,
                                maxLines = if (descriptionExpanded) Int.MAX_VALUE else 1,
                                modifier = Modifier.weight(1f),
                            )
                            Icon(
                                imageVector = SmdafIcons.ChevronDown,
                                contentDescription = if (descriptionExpanded) "收起简介" else "展开简介",
                                tint = titleTextColor,
                                modifier = Modifier
                                    .padding(top = 4.dp)
                                    .size(18.dp)
                                    .graphicsLayer { rotationZ = chevronRotation },
                            )
                        }
                        Spacer(Modifier.height(7.dp))
                        val metaSummary = buildDetailMetaAnnotatedString(
                            creatorName = displayCreatorName,
                            viewCount = displayViewCount,
                            publishedAtEpochSeconds = displayPublishedAt,
                            creatorColor = titleTextColor,
                            metaColor = secondaryTextColor,
                        )
                        Text(
                            text = metaSummary,
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontSize = VIDEO_DETAIL_META_FONT_SIZE,
                                lineHeight = VIDEO_DETAIL_META_LINE_HEIGHT,
                            ),
                            maxLines = if (descriptionExpanded) Int.MAX_VALUE else 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    descTransition.AnimatedVisibility(
                        visible = { it },
                        enter = expandVertically(
                            animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing),
                        ) + fadeIn(animationSpec = tween(durationMillis = 160)),
                        exit = shrinkVertically(
                            animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
                        ) + fadeOut(animationSpec = tween(durationMillis = 120)),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Surface(
                                    color = videoDetailChipColor(),
                                    shape = CircleShape,
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .clickable {
                                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                            clipboard?.setPrimaryClip(ClipData.newPlainText("BV号", bvid))
                                            Toast.makeText(context, "已复制 $bvid", Toast.LENGTH_SHORT).show()
                                        },
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Icon(
                                            imageVector = SmdafIcons.Copy,
                                            contentDescription = "复制 BV 号",
                                            tint = secondaryTextColor,
                                            modifier = Modifier.size(13.dp),
                                        )
                                        Text(
                                            text = bvid,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = secondaryTextColor,
                                        )
                                    }
                                }
                                Surface(
                                    color = videoDetailChipColor(),
                                    shape = CircleShape,
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .clickable {
                                            val shareText = buildBilibiliShareText(displayTitle, bvid)
                                            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                                type = "text/plain"
                                                putExtra(Intent.EXTRA_TEXT, shareText)
                                                if (displayTitle.isNotBlank()) {
                                                    putExtra(Intent.EXTRA_SUBJECT, displayTitle)
                                                }
                                            }
                                            runCatching {
                                                context.startActivity(Intent.createChooser(shareIntent, "分享视频"))
                                            }.onFailure {
                                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                                clipboard?.setPrimaryClip(ClipData.newPlainText("视频链接", shareText))
                                                Toast.makeText(context, "已复制视频链接", Toast.LENGTH_SHORT).show()
                                            }
                                        },
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Icon(
                                            imageVector = SmdafIcons.Share,
                                            contentDescription = "分享视频链接",
                                            tint = secondaryTextColor,
                                            modifier = Modifier.size(13.dp),
                                        )
                                        Text(
                                            text = "分享",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = secondaryTextColor,
                                        )
                                    }
                                }
                            }
                            val desc = state.detail?.description?.trim().orEmpty()
                            if (desc.isBlank()) {
                                Text(
                                    text = "暂无视频简介",
                                    style = MaterialTheme.typography.bodyMedium.copy(
                                        fontSize = VIDEO_DETAIL_DESCRIPTION_FONT_SIZE,
                                        lineHeight = VIDEO_DETAIL_DESCRIPTION_LINE_HEIGHT,
                                    ),
                                    color = primaryTextColor,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            } else {
                                val durationSeconds = state.detail?.durationSeconds ?: 0L
                                val linkColor = MaterialTheme.colorScheme.primary
                                val latestOnSeek by rememberUpdatedState(onSeekToTimestamp)
                                val annotatedDesc = remember(desc, durationSeconds, linkColor) {
                                    buildDescriptionAnnotatedString(
                                        description = desc,
                                        durationSeconds = durationSeconds,
                                        linkColor = linkColor,
                                        onSeekToTimestamp = { targetMs -> latestOnSeek(targetMs) },
                                    )
                                }
                                Text(
                                    text = annotatedDesc,
                                    style = MaterialTheme.typography.bodyMedium.copy(
                                        fontSize = VIDEO_DETAIL_DESCRIPTION_FONT_SIZE,
                                        lineHeight = VIDEO_DETAIL_DESCRIPTION_LINE_HEIGHT,
                                    ),
                                    color = primaryTextColor,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(16.5.dp))

                    // 2. YouTube 风格单行互动栏：左侧 UP 头像 + 底缘对齐柔和浅色关注胶囊，右侧紧凑点赞 / 收藏
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val canOpenAuthor = displayCreatorId > 0L && displayCreatorId != blockedAuthorMid
                        AuthorAvatar(
                            avatarUrl = displayCreatorAvatar,
                            size = 36.dp,
                            modifier = if (canOpenAuthor) {
                                Modifier
                                    .clip(CircleShape)
                                    .clickable {
                                        onOpenAuthor(displayCreatorId, displayCreatorName, displayCreatorAvatar)
                                    }
                            } else {
                                Modifier
                            },
                        )

                        if (displayCreatorId > 0L) {
                            val followContainer = when {
                                state.isFollowed -> videoDetailChipColor()
                                isDark -> FollowPillContainerDark
                                else -> FollowPillContainerLight
                            }
                            val followContent = when {
                                state.isFollowed -> primaryTextColor
                                isDark -> FollowPillContentDark
                                else -> FollowPillContentLight
                            }
                            Surface(
                                onClick = onToggleFollow,
                                enabled = !state.followLoading,
                                shape = followPillShape,
                                color = followContainer,
                                contentColor = followContent,
                                modifier = Modifier
                                    .height(VIDEO_DETAIL_ACTION_HEIGHT)
                                    .defaultMinSize(minWidth = 64.dp),
                            ) {
                                Box(
                                    modifier = Modifier.padding(horizontal = 16.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (state.followLoading) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(13.dp),
                                            strokeWidth = 2.dp,
                                            color = followContent,
                                        )
                                    } else {
                                        Text(
                                            text = if (state.isFollowed) "已关注" else "关注",
                                            style = VIDEO_DETAIL_ACTION_TEXT_STYLE.copy(
                                                fontWeight = if (state.isFollowed) FontWeight.Medium else FontWeight.SemiBold,
                                            ),
                                            color = followContent,
                                            maxLines = 1,
                                        )
                                    }
                                }
                            }
                        }

                        Spacer(Modifier.weight(1f))

                        CompactDetailActionPill(
                            selected = state.isLiked,
                            icon = SmdafIcons.ThumbUp,
                            label = if (state.isLiked) "已赞" else "赞",
                            contentDescription = if (state.isLiked) "取消点赞" else "点赞",
                            onClick = onToggleLike,
                        )

                        val favoriteChipColor = videoDetailActionChipColor(selected = state.isFavorite)
                        Surface(
                            color = favoriteChipColor,
                            shape = CircleShape,
                            modifier = Modifier.clip(CircleShape),
                        ) {
                            Row(
                                modifier = Modifier.height(VIDEO_DETAIL_ACTION_HEIGHT),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxHeight()
                                        .clickable(onClick = onToggleFavorite)
                                        .padding(
                                            start = 13.dp,
                                            end = if (state.isFavorite) 4.dp else 14.dp,
                                        ),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Icon(
                                        imageVector = SmdafIcons.Star,
                                        contentDescription = if (state.isFavorite) "取消收藏" else "收藏",
                                        tint = if (state.isFavorite) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            primaryTextColor
                                        },
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Text(
                                        text = if (state.isFavorite) "已藏" else "收藏",
                                        style = VIDEO_DETAIL_ACTION_TEXT_STYLE,
                                        color = primaryTextColor,
                                    )
                                }
                                if (state.isFavorite) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxHeight()
                                            .clickable(onClick = onOpenFavoriteCategories)
                                            .padding(start = 2.dp, end = 10.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            imageVector = SmdafIcons.ChevronDown,
                                            contentDescription = "选择收藏分类",
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(14.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (state.followError != null) {
                        Spacer(Modifier.height(10.dp))
                        MessagePanel(
                            title = "关注操作未完成",
                            detail = state.followError.orEmpty(),
                            actionLabel = if (state.followRequiresLogin) "去登录" else "关闭",
                            onAction = {
                                if (state.followRequiresLogin) {
                                    onClearFollowError()
                                    onLogin()
                                } else {
                                    onClearFollowError()
                                }
                            },
                        )
                    }

                    if (state.error != null && state.detail == null) {
                        Spacer(Modifier.height(10.dp))
                        MessagePanel(
                            title = "详情加载失败",
                            detail = state.error.orEmpty(),
                            actionLabel = "重试",
                            onAction = onRetryDetail,
                        )
                    }
            }
        }

        if (pages.size > 1) {
            item(key = "video-pages-strip", contentType = "video-pages") {
                VideoPagesStrip(
                    pages = pages,
                    activeCid = activeCid,
                    onSelectPage = onSelectPage,
                    onOpenAllPages = onOpenAllPages,
                )
            }
        }

        if (activeNativeCollection != null) {
            item(key = "intro-playlist", contentType = "playlist") {
                VideoPlaylistCard(
                    playlist = activeNativeCollection,
                    currentBvid = state.detail?.bvid ?: bvid,
                    expanded = playlistExpanded,
                    onToggleExpanded = onTogglePlaylistExpanded,
                    onSelectItem = onSelectPlaylistItem,
                    onToggleReverse = onTogglePlaylistReverse,
                    onPlayInCurrentOrder = onPlayCollectionInCurrentOrder,
                )
            }
        }

        item(key = "related-top-spacer", contentType = "spacer") {
            Spacer(Modifier.height(VIDEO_DETAIL_RELATED_TOP_SPACER_HEIGHT))
        }

        relatedVideoItems(
            parentBvid = state.detail?.bvid ?: bvid,
            batch = state.recommendations,
            loading = state.recommendationsLoading || (state.detail == null && state.error == null),
            error = state.recommendationsError,
            onRetry = onRetryRecommendations,
            onOpenVideo = onOpenRecommendedVideo,
            onOpenAuthor = onOpenAuthor,
        )
    }
}

@Composable
private fun VideoPagesStrip(
    pages: List<VideoPage>,
    activeCid: Long,
    onSelectPage: (VideoPage) -> Unit,
    onOpenAllPages: () -> Unit,
) {
    if (pages.size <= 1) return
    val colors = MaterialTheme.colorScheme
    val primaryText = videoDetailPrimaryContentColor()
    val secondaryText = videoDetailSecondaryContentColor()
    val activeIndex = pages.indexOfFirst { it.cid == activeCid }.coerceAtLeast(0)
    val rowState = rememberLazyListState()

    LaunchedEffect(activeIndex, pages.size) {
        if (activeIndex in pages.indices) {
            rowState.animateScrollToItem((activeIndex - 1).coerceAtLeast(0))
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 2.dp, bottom = 4.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            val activePageNumber = pages.getOrNull(activeIndex)?.page ?: (activeIndex + 1)
            Text(
                text = "选集 · P$activePageNumber/${pages.size}",
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = primaryText,
            )
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(onClick = onOpenAllPages)
                    .padding(horizontal = 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = "全部",
                    fontSize = 12.5.sp,
                    color = secondaryText,
                )
                Icon(
                    imageVector = SmdafIcons.ChevronDown,
                    contentDescription = "查看全部分集",
                    tint = secondaryText,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
        LazyRow(
            state = rowState,
            contentPadding = PaddingValues(horizontal = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(items = pages, key = { it.cid }) { page ->
                val selected = page.cid == activeCid
                val chipBg = videoDetailActionChipColor(selected = selected)
                val border = if (selected) BorderStroke(1.dp, colors.primary.copy(alpha = 0.72f)) else null
                Surface(
                    color = chipBg,
                    shape = RoundedCornerShape(10.dp),
                    border = border,
                    modifier = Modifier
                        .widthIn(min = 104.dp, max = 186.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { onSelectPage(page) },
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = "P${page.page}",
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (selected) colors.primary else secondaryText,
                                maxLines = 1,
                            )
                            if (page.durationSeconds > 0L) {
                                Text(
                                    text = playerTime(page.durationSeconds * 1_000L),
                                    fontSize = 11.sp,
                                    color = secondaryText,
                                    maxLines = 1,
                                )
                            }
                        }
                        Text(
                            text = page.part,
                            fontSize = 12.5.sp,
                            lineHeight = 16.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (selected) colors.primary else primaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun videoDetailChipColor(): androidx.compose.ui.graphics.Color =
    if (MaterialTheme.colorScheme.background.luminance() < 0.5f) VideoDetailChipDark else VideoDetailChipLight

@Composable
internal fun videoDetailPrimaryContentColor(): androidx.compose.ui.graphics.Color =
    if (MaterialTheme.colorScheme.background.luminance() < 0.5f) VideoDetailTextPrimaryDark else VideoDetailTextPrimaryLight

@Composable
internal fun videoDetailTitleColor(): androidx.compose.ui.graphics.Color =
    if (MaterialTheme.colorScheme.background.luminance() < 0.5f) VideoDetailTitleDark else VideoDetailTextPrimaryLight

@Composable
internal fun videoDetailSecondaryContentColor(): androidx.compose.ui.graphics.Color =
    if (MaterialTheme.colorScheme.background.luminance() < 0.5f) VideoDetailTextSecondaryDark else VideoDetailTextSecondaryLight

@Composable
private fun videoDetailActionChipColor(selected: Boolean): androidx.compose.ui.graphics.Color {
    val base = videoDetailChipColor()
    return if (selected) lerp(base, MaterialTheme.colorScheme.primary, 0.14f) else base
}

@Composable
private fun CompactDetailActionPill(
    selected: Boolean,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    contentDescription: String,
    onClick: () -> Unit,
) {
    val contentColor = videoDetailPrimaryContentColor()
    Surface(
        color = videoDetailActionChipColor(selected = selected),
        shape = CircleShape,
        modifier = Modifier
            .clip(CircleShape)
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier
                .height(VIDEO_DETAIL_ACTION_HEIGHT)
                .padding(start = 13.dp, end = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = if (selected) MaterialTheme.colorScheme.primary else contentColor,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = label,
                style = VIDEO_DETAIL_ACTION_TEXT_STYLE,
                color = contentColor,
                maxLines = 1,
            )
        }
    }
}

private fun buildDescriptionAnnotatedString(
    description: String,
    durationSeconds: Long,
    linkColor: androidx.compose.ui.graphics.Color,
    onSeekToTimestamp: (Long) -> Unit,
): AnnotatedString = buildAnnotatedString {
    append(description)
    val linkStyles = TextLinkStyles(
        style = SpanStyle(
            color = linkColor,
            fontWeight = FontWeight.Medium,
        ),
    )
    parseDescriptionTimestamps(description, durationSeconds).forEach { ts ->
        addLink(
            clickable = LinkAnnotation.Clickable(
                tag = "timestamp_${ts.positionMs}",
                styles = linkStyles,
                linkInteractionListener = { onSeekToTimestamp(ts.positionMs) },
            ),
            start = ts.start,
            end = ts.end,
        )
    }
}

internal fun buildDetailMetaAnnotatedString(
    creatorName: String,
    viewCount: Long,
    publishedAtEpochSeconds: Long,
    creatorColor: androidx.compose.ui.graphics.Color,
    metaColor: androidx.compose.ui.graphics.Color,
): AnnotatedString = buildAnnotatedString {
    if (creatorName.isNotBlank()) {
        withStyle(SpanStyle(color = creatorColor, fontWeight = FontWeight.Medium)) {
            append("@$creatorName")
        }
    }
    val tail = buildList {
        if (viewCount > 0L) add("${formatViewCount(viewCount)}次观看")
        if (publishedAtEpochSeconds > 0L) add(relativePublishedTime(publishedAtEpochSeconds))
    }.joinToString("  ")
    if (tail.isNotBlank()) {
        if (length > 0) append("  ")
        withStyle(SpanStyle(color = metaColor)) {
            append(tail)
        }
    }
}

internal fun buildDetailMetaLine(
    creatorName: String,
    viewCount: Long,
    publishedAtEpochSeconds: Long,
): String = buildList {
    if (creatorName.isNotBlank()) add("@$creatorName")
    if (viewCount > 0L) add("${formatViewCount(viewCount)}次观看")
    if (publishedAtEpochSeconds > 0L) add(relativePublishedTime(publishedAtEpochSeconds))
}.joinToString("  ")

/** 视频详情未带预填数据时的首屏骨架。 */
@Composable
private fun VideoDetailLoadingSkeleton(modifier: Modifier = Modifier) {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val detailBackgroundColor = if (isDark) VideoDetailBackgroundDark else VideoDetailBackgroundLight
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(FEED_CARD_SPACING),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = 14.dp,
                        end = 14.dp,
                        top = VIDEO_DETAIL_HEADER_TOP_PADDING,
                        bottom = 14.dp,
                    ),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SmdafShimmerBox(
                    shape = RoundedCornerShape(4.dp),
                    modifier = Modifier.fillMaxWidth(0.84f).height(20.dp),
                )
                SmdafShimmerBox(
                    shape = RoundedCornerShape(4.dp),
                    modifier = Modifier.fillMaxWidth(0.55f).height(13.dp),
                )
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 6.5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SmdafShimmerBox(shape = CircleShape, modifier = Modifier.size(36.dp))
                    SmdafShimmerBox(shape = CircleShape, modifier = Modifier.width(72.dp).height(VIDEO_DETAIL_ACTION_HEIGHT))
                    Spacer(Modifier.weight(1f))
                    SmdafShimmerBox(shape = CircleShape, modifier = Modifier.width(64.dp).height(VIDEO_DETAIL_ACTION_HEIGHT))
                    SmdafShimmerBox(shape = CircleShape, modifier = Modifier.width(72.dp).height(VIDEO_DETAIL_ACTION_HEIGHT))
                }
            }
            Spacer(Modifier.height(VIDEO_DETAIL_SKELETON_RELATED_EXTRA_SPACING))
        }
        repeat(2) {
            YouTubeVideoCardSkeleton(
                containerColor = detailBackgroundColor,
                shape = RectangleShape,
                infoTopPadding = VIDEO_DETAIL_RELATED_INFO_TOP_PADDING,
                infoBottomPadding = VIDEO_DETAIL_RELATED_INFO_BOTTOM_PADDING,
                modifier = Modifier.padding(bottom = VIDEO_DETAIL_RELATED_ITEM_EXTRA_SPACING),
            )
        }
    }
}
