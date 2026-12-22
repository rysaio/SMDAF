package com.smdaf.app.feature.video

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.zIndex
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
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
import com.smdaf.app.domain.VideoTransitionStyle
import com.smdaf.app.domain.VideoPage
import com.smdaf.app.domain.VideoStaffMember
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
import com.smdaf.app.ui.components.SmdafBottomSheet
import com.smdaf.app.ui.components.SmdafVerticalFeedList
import com.smdaf.app.ui.components.SlideTabPager
import com.smdaf.app.ui.components.YouTubeVideoCardSkeleton
import com.smdaf.app.ui.components.computeHeaderScrollDelta
import com.smdaf.app.ui.components.rememberFeedListState
import com.smdaf.app.ui.components.switchToPage
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import com.smdaf.app.ui.designsystem.SmdafIcons
import com.smdaf.app.ui.designsystem.SmdafShimmerBox
import com.smdaf.app.ui.formatViewCount
import com.smdaf.app.ui.relativePublishedTime
import com.smdaf.app.ui.theme.ActionDislikeEndDark
import com.smdaf.app.ui.theme.ActionDislikeEndLight
import com.smdaf.app.ui.theme.ActionDislikeStartDark
import com.smdaf.app.ui.theme.ActionDislikeStartLight
import com.smdaf.app.ui.theme.ActionFavoriteEndDark
import com.smdaf.app.ui.theme.ActionFavoriteEndLight
import com.smdaf.app.ui.theme.ActionFavoriteStartDark
import com.smdaf.app.ui.theme.ActionFavoriteStartLight
import com.smdaf.app.ui.theme.ActionLikeEndDark
import com.smdaf.app.ui.theme.ActionLikeEndLight
import com.smdaf.app.ui.theme.ActionLikeStartDark
import com.smdaf.app.ui.theme.ActionLikeStartLight
import com.smdaf.app.ui.theme.ActionShareEndDark
import com.smdaf.app.ui.theme.ActionShareEndLight
import com.smdaf.app.ui.theme.ActionShareStartDark
import com.smdaf.app.ui.theme.ActionShareStartLight
import com.smdaf.app.ui.theme.FollowPillContainerDark
import com.smdaf.app.ui.theme.FollowPillContainerLight
import com.smdaf.app.ui.theme.FollowPillContentDark
import com.smdaf.app.ui.theme.FollowPillContentLight
import com.smdaf.app.ui.theme.VideoDetailBackgroundDark
import com.smdaf.app.ui.theme.VideoDetailBackgroundLight
import com.smdaf.app.ui.theme.VideoDetailChipDark
import com.smdaf.app.ui.theme.VideoDetailChipLight
import com.smdaf.app.ui.theme.VideoDetailDividerDark
import com.smdaf.app.ui.theme.VideoDetailDividerLight
import com.smdaf.app.ui.theme.VideoDetailLatinTitleFontFamily
import com.smdaf.app.ui.theme.VideoDetailLinkBlueDark
import com.smdaf.app.ui.theme.VideoDetailLinkBlueLight
import com.smdaf.app.ui.theme.VideoDetailPageCardDark
import com.smdaf.app.ui.theme.VideoDetailPageCardLight
import com.smdaf.app.ui.theme.VideoDetailTextPrimaryDark
import com.smdaf.app.ui.theme.VideoDetailTextPrimaryLight
import com.smdaf.app.ui.theme.VideoDetailTextSecondaryDark
import com.smdaf.app.ui.theme.VideoDetailTextSecondaryLight
import com.smdaf.app.ui.theme.VideoDetailTitleDark
import com.smdaf.app.ui.theme.fixedControlSp
import com.smdaf.app.ui.designsystem.withStrokeWidth
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

internal val VIDEO_DETAIL_HEADER_TOP_PADDING = 12.dp
internal val VIDEO_DETAIL_TITLE_FONT_SIZE = 18.5.sp
internal val VIDEO_DETAIL_TITLE_LINE_HEIGHT = 26.sp
// 中文使用系统 CJK 字体保持 SemiBold 与默认字距；英文/数字使用 Barlow Semi Condensed SemiBold 对齐参考图字形与笔画墨量。
internal val VIDEO_DETAIL_TITLE_FONT_WEIGHT = FontWeight.SemiBold
internal val VIDEO_DETAIL_TITLE_LETTER_SPACING = 0.sp
internal val VIDEO_DETAIL_TITLE_LATIN_FONT_SIZE = 19.sp
internal val VIDEO_DETAIL_TITLE_LATIN_FONT_WEIGHT = FontWeight.SemiBold
internal val VIDEO_DETAIL_TITLE_LATIN_LETTER_SPACING = 0.sp
internal val VIDEO_DETAIL_META_FONT_SIZE = 12.5.sp
internal val VIDEO_DETAIL_META_LINE_HEIGHT = 16.5.sp
internal val VIDEO_DETAIL_DESCRIPTION_FONT_SIZE = 11.5.sp
internal val VIDEO_DETAIL_DESCRIPTION_LINE_HEIGHT = 16.5.sp
internal val VIDEO_DETAIL_RELATED_TOP_SPACING = 18.dp
internal val VIDEO_DETAIL_ACTION_HEIGHT = 38.dp
/** 详情区线性图标描边（24 视口单位）：兼顾清晰度与克制感，避免过粗抢标题重心。 */
internal const val VIDEO_DETAIL_ICON_STROKE = 2.05f
/** 赞/踩/收藏/分享等纯图标互动尺寸（对齐参考图约 21dp 视觉墨高）。 */
internal val VIDEO_DETAIL_ACTION_ICON_SIZE = 23.dp
internal val VIDEO_DETAIL_ACTION_LABEL_FONT_SIZE = 13.sp
internal val VIDEO_DETAIL_ACTION_LABEL_LINE_HEIGHT = 17.sp
/** 单行主标题折叠时的右侧渐隐宽度（对齐参考图无箭头全宽标题的柔和淡出）。 */
internal val VIDEO_DETAIL_TITLE_FADE_WIDTH = 36.dp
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
    videoTransitionStyle: VideoTransitionStyle = VideoTransitionStyle.DEFAULT,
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

    LaunchedEffect(state.commentNotice) {
        val notice = state.commentNotice
        if (!notice.isNullOrBlank()) {
            Toast.makeText(context, notice, Toast.LENGTH_SHORT).show()
            viewModel.clearCommentNotice()
        }
    }

    LaunchedEffect(state.interactionNotice, state.interactionRequiresLogin) {
        val notice = state.interactionNotice
        if (!notice.isNullOrBlank() && !state.interactionRequiresLogin) {
            Toast.makeText(context, notice, Toast.LENGTH_SHORT).show()
            viewModel.clearInteractionNotice()
        }
    }
    LaunchedEffect(state.interactionRequiresLogin) {
        if (state.interactionRequiresLogin) {
            categorySheetVisible = false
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
        preferBottomReveal = transitionSeed.preferBottomReveal,
        transitionStyle = videoTransitionStyle,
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
                            viewModel = viewModel,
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
                            isTopRoute = isTopRoute,
                            fullscreen = fullscreen,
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
                            onToggleDislike = viewModel::toggleDislike,
                            onFavoriteClick = {
                                if (!state.isFavorite) {
                                    viewModel.favoriteAndLoadFolders()
                                } else {
                                    viewModel.loadFavoriteFolders()
                                }
                                categorySheetVisible = true
                            },
                            onClearInteractionNotice = viewModel::clearInteractionNotice,
                            onToggleFollow = viewModel::toggleFollow,
                            onToggleFollowMember = viewModel::toggleFollowFor,
                            onClearFollowError = viewModel::clearFollowError,
                            onOpenUrl = { rawUrl ->
                                val uri = runCatching { Uri.parse(rawUrl) }.getOrNull() ?: return@YouTubeVideoDetailFeed
                                val intent = Intent(Intent.ACTION_VIEW, uri).apply {
                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                }
                                runCatching {
                                    context.startActivity(intent)
                                }.onFailure {
                                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    clipboard?.setPrimaryClip(ClipData.newPlainText("链接", rawUrl))
                                    Toast.makeText(context, "无法打开链接，已复制到剪贴板", Toast.LENGTH_SHORT).show()
                                }
                            },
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
            bilibiliFolders = state.bilibiliFavoriteFolders,
            foldersLoading = state.favoriteFoldersLoading,
            onToggleBilibiliFolder = viewModel::toggleBilibiliFavoriteFolder,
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
    viewModel: VideoViewModel,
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
    isTopRoute: Boolean = true,
    fullscreen: Boolean = false,
    onCollapsedHeaderHeightChanged: (Int) -> Unit,
    onRetryDetail: () -> Unit,
    onToggleDescriptionExpanded: () -> Unit,
    onSeekToTimestamp: (Long) -> Unit,
    onToggleLike: () -> Unit,
    onToggleDislike: () -> Unit,
    onFavoriteClick: () -> Unit,
    onClearInteractionNotice: () -> Unit,
    onToggleFollow: () -> Unit,
    onToggleFollowMember: (Long) -> Unit,
    onClearFollowError: () -> Unit,
    onOpenUrl: (String) -> Unit,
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
    val detailHeaderSlot: @Composable () -> Unit = {
        VideoDetailHeaderBlock(
            bvid = bvid,
            state = state,
            displayTitle = displayTitle,
            displayCreatorName = displayCreatorName,
            displayCreatorId = displayCreatorId,
            displayCreatorAvatar = displayCreatorAvatar,
            displayPublishedAt = displayPublishedAt,
            displayViewCount = displayViewCount,
            descriptionExpanded = descriptionExpanded,
            blockedAuthorMid = blockedAuthorMid,
            onCollapsedHeaderHeightChanged = onCollapsedHeaderHeightChanged,
            onRetryDetail = onRetryDetail,
            onToggleDescriptionExpanded = onToggleDescriptionExpanded,
            onSeekToTimestamp = onSeekToTimestamp,
            onToggleLike = onToggleLike,
            onToggleDislike = onToggleDislike,
            onFavoriteClick = onFavoriteClick,
            onClearInteractionNotice = onClearInteractionNotice,
            onToggleFollow = onToggleFollow,
            onToggleFollowMember = onToggleFollowMember,
            onClearFollowError = onClearFollowError,
            onOpenUrl = onOpenUrl,
            onOpenAuthor = onOpenAuthor,
            onLogin = onLogin,
        )
    }

    if (!state.commentsEnabled) {
        SmdafVerticalFeedList(
            state = scroll,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(FEED_CARD_SPACING),
            blockHorizontalDragClick = true,
        ) {
            item(key = "yt-detail-header", contentType = "detail-header") { detailHeaderSlot() }
            if (pages.size > 1) {
                item(key = "video-pages-strip", contentType = "video-pages") {
                    VideoPagesStrip(pages, activeCid, onSelectPage, onOpenAllPages)
                }
            }
            if (activeNativeCollection != null) {
                item(key = "intro-playlist", contentType = "playlist") {
                    VideoPlaylistCard(activeNativeCollection, state.detail?.bvid ?: bvid, playlistExpanded, onTogglePlaylistExpanded, onSelectPlaylistItem, onTogglePlaylistReverse, onPlayCollectionInCurrentOrder)
                }
            }
            item(key = "related-top-spacer", contentType = "spacer") { Spacer(Modifier.height(VIDEO_DETAIL_RELATED_TOP_SPACER_HEIGHT)) }
            relatedVideoItems(state.detail?.bvid ?: bvid, state.recommendations, state.recommendationsLoading || (state.detail == null && state.error == null), state.recommendationsError, onRetryRecommendations, onOpenRecommendedVideo, onOpenAuthor)
        }
        return
    }

    val detailBg = if (MaterialTheme.colorScheme.background.luminance() < 0.5f) VideoDetailBackgroundDark else VideoDetailBackgroundLight
    val density = LocalDensity.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val pinnedTolerancePx = with(density) { 8.dp.toPx() }
    val pagerState = rememberPagerState(initialPage = 0, pageCount = { 2 })
    val commentsListState = rememberFeedListState()
    val threadListState = rememberFeedListState()
    val scope = rememberCoroutineScope()
    var headerHeightPx by remember(bvid) { mutableIntStateOf(0) }
    var headerOffsetPx by remember(bvid) { mutableFloatStateOf(0f) }
    var headerAnimJob by remember(bvid) { mutableStateOf<Job?>(null) }

    val collapseHeaderForInput: () -> Unit = {
        if (headerHeightPx > 0 && headerOffsetPx > -headerHeightPx.toFloat()) {
            headerAnimJob?.cancel()
            headerAnimJob = scope.launch {
                animate(headerOffsetPx, -headerHeightPx.toFloat(), animationSpec = tween(180, easing = FastOutSlowInEasing)) { v, _ -> headerOffsetPx = v }
            }
        }
    }

    BackHandler(enabled = isTopRoute && !fullscreen && pagerState.currentPage == 1 && state.activeThreadRoot != null, onBack = viewModel::closeCommentThread)
    LaunchedEffect(headerHeightPx) { if (headerHeightPx > 0) headerOffsetPx = headerOffsetPx.coerceIn(-headerHeightPx.toFloat(), 0f) }
    LaunchedEffect(pagerState.targetPage, state.detail?.bvid) {
        if (pagerState.targetPage == 1 && state.detail != null) viewModel.openComments()
    }
    LaunchedEffect(pagerState.settledPage, pagerState.isScrollInProgress, state.detail?.bvid) {
        if (!pagerState.isScrollInProgress && pagerState.settledPage == pagerState.targetPage) {
            if (pagerState.settledPage == 0) {
                viewModel.leaveComments()
            } else if (state.detail != null) {
                viewModel.openComments()
            }
        }
    }
    LaunchedEffect(pagerState.currentPage) {
        if (pagerState.currentPage != 1) {
            focusManager.clearFocus()
            keyboardController?.hide()
        }
    }
    val imeBottomPx = WindowInsets.ime.getBottom(density)
    LaunchedEffect(imeBottomPx > 0, pagerState.currentPage, headerHeightPx) {
        if (imeBottomPx > 0 && pagerState.currentPage == 1 && headerHeightPx > 0 && headerOffsetPx > -headerHeightPx.toFloat()) {
            headerAnimJob?.cancel()
            headerOffsetPx = -headerHeightPx.toFloat()
        }
    }
    LaunchedEffect(state.activeThreadRoot?.id) { if (state.activeThreadRoot != null) threadListState.scrollToItem(0) }

    fun consumeHeaderDelta(deltaY: Float): Float {
        if (headerHeightPx <= 0) return 0f
        headerAnimJob?.cancel()
        val (next, consumed) = computeHeaderScrollDelta(headerOffsetPx, deltaY, -headerHeightPx.toFloat())
        headerOffsetPx = next
        return consumed
    }

    val nestedScrollConnection = remember(bvid) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset =
                if (available.y < 0f) Offset(0f, consumeHeaderDelta(available.y)) else Offset.Zero
            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
                if (available.y > 0f) Offset(0f, consumeHeaderDelta(available.y)) else Offset.Zero
        }
    }
    val headerDragScrollState = rememberScrollableState(::consumeHeaderDelta)
    val isTabBarPinned by remember(bvid, pinnedTolerancePx) {
        derivedStateOf { headerHeightPx > 0 && headerOffsetPx <= -headerHeightPx + pinnedTolerancePx }
    }

    Column(Modifier.fillMaxSize().background(detailBg).nestedScroll(nestedScrollConnection)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .clipToBounds()
                .scrollable(headerDragScrollState, Orientation.Vertical)
                .layout { measurable, constraints ->
                    val placeable = measurable.measure(constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity))
                    val collapsedHeight = (placeable.height + headerOffsetPx).roundToInt().coerceIn(0, constraints.maxHeight.coerceAtMost(placeable.height))
                    layout(placeable.width, collapsedHeight) { placeable.placeRelative(0, headerOffsetPx.roundToInt()) }
                },
        ) {
            Column(Modifier.fillMaxWidth().onSizeChanged { headerHeightPx = it.height }, verticalArrangement = Arrangement.spacedBy(FEED_CARD_SPACING)) {
                detailHeaderSlot()
                if (pages.size > 1) VideoPagesStrip(pages, activeCid, onSelectPage, onOpenAllPages)
                if (activeNativeCollection != null) {
                    VideoPlaylistCard(activeNativeCollection, state.detail?.bvid ?: bvid, playlistExpanded, onTogglePlaylistExpanded, onSelectPlaylistItem, onTogglePlaylistReverse, onPlayCollectionInCurrentOrder)
                }
                Spacer(Modifier.height(2.dp))
            }
        }

        VideoDetailTabBar(
            pagerState = pagerState,
            commentCount = state.commentsTotalCount,
            showScrollToTop = isTabBarPinned,
            onSelectTab = { index ->
                if (index == 1) viewModel.openComments()
                scope.launch { pagerState.switchToPage(index) }
            },
            onScrollToTop = {
                headerAnimJob?.cancel()
                headerAnimJob = scope.launch {
                    val activeList = if (pagerState.currentPage == 0) scroll else if (state.activeThreadRoot != null) threadListState else commentsListState
                    launch { activeList.animateScrollToItem(0) }
                    animate(headerOffsetPx, 0f, animationSpec = tween(240, easing = FastOutSlowInEasing)) { v, _ -> headerOffsetPx = v }
                }
            },
            modifier = Modifier.scrollable(headerDragScrollState, Orientation.Vertical),
        )

        SlideTabPager(
            pagerState = pagerState,
            onPageSettled = { page ->
                if (page == 1) viewModel.openComments() else viewModel.leaveComments()
            },
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) { page ->
            if (page == 0) {
                SmdafVerticalFeedList(
                    state = scroll,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(top = 8.dp, bottom = 28.dp),
                    verticalArrangement = Arrangement.spacedBy(FEED_CARD_SPACING),
                    blockHorizontalDragClick = false,
                ) {
                    relatedVideoItems(state.detail?.bvid ?: bvid, state.recommendations, state.recommendationsLoading || (state.detail == null && state.error == null), state.recommendationsError, onRetryRecommendations, onOpenRecommendedVideo, onOpenAuthor)
                }
            } else {
                VideoCommentsPane(bvid, state, viewModel, displayCreatorId, blockedAuthorMid, commentsListState, threadListState, collapseHeaderForInput, onOpenAuthor, onLogin)
            }
        }
    }
}

@Composable
private fun VideoDetailHeaderBlock(
    bvid: String,
    state: VideoUiState,
    displayTitle: String,
    displayCreatorName: String,
    displayCreatorId: Long,
    displayCreatorAvatar: String,
    displayPublishedAt: Long,
    displayViewCount: Long,
    descriptionExpanded: Boolean,
    blockedAuthorMid: Long?,
    onCollapsedHeaderHeightChanged: (Int) -> Unit,
    onRetryDetail: () -> Unit,
    onToggleDescriptionExpanded: () -> Unit,
    onSeekToTimestamp: (Long) -> Unit,
    onToggleLike: () -> Unit,
    onToggleDislike: () -> Unit,
    onFavoriteClick: () -> Unit,
    onClearInteractionNotice: () -> Unit,
    onToggleFollow: () -> Unit,
    onToggleFollowMember: (Long) -> Unit,
    onClearFollowError: () -> Unit,
    onOpenUrl: (String) -> Unit,
    onOpenAuthor: (Long, String, String) -> Unit,
    onLogin: () -> Unit,
) {
            val context = LocalContext.current
            val primaryTextColor = videoDetailPrimaryContentColor()
            val titleTextColor = videoDetailTitleColor()
            val secondaryTextColor = videoDetailSecondaryContentColor()
            val staffMembers = state.detail?.staff.orEmpty()
            val hasMultiStaff = staffMembers.size > 1
            val descTransition = updateTransition(targetState = descriptionExpanded, label = "desc-expand")
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .onGloballyPositioned { coords ->
                        if (coords.isAttached && !descTransition.currentState && !descTransition.targetState) {
                            onCollapsedHeaderHeightChanged(coords.size.height)
                        }
                    }
                    .padding(
                        top = VIDEO_DETAIL_HEADER_TOP_PADDING,
                        bottom = 8.dp,
                    ),
            ) {
                    // 1. 全宽主标题（无右侧箭头，单行尾部柔和渐隐）+ 元信息与内联「更多/收起」（对齐中/英文参考图）。
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onToggleDescriptionExpanded),
                    ) {
                        val styledTitle = remember(displayTitle) {
                            buildVideoDetailTitleAnnotatedString(displayTitle)
                        }
                        FadingTitle(
                            text = styledTitle,
                            style = MaterialTheme.typography.titleLarge.copy(
                                fontSize = VIDEO_DETAIL_TITLE_FONT_SIZE,
                                lineHeight = VIDEO_DETAIL_TITLE_LINE_HEIGHT,
                                fontWeight = VIDEO_DETAIL_TITLE_FONT_WEIGHT,
                                letterSpacing = VIDEO_DETAIL_TITLE_LETTER_SPACING,
                            ),
                            color = titleTextColor,
                            maxLines = if (descriptionExpanded) Int.MAX_VALUE else 1,
                            fadeWidth = VIDEO_DETAIL_TITLE_FADE_WIDTH,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(8.dp))
                        val metaSummary = buildDetailMetaAnnotatedString(
                            creatorName = "",
                            viewCount = displayViewCount,
                            publishedAtEpochSeconds = displayPublishedAt,
                            creatorColor = titleTextColor,
                            metaColor = secondaryTextColor,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = metaSummary,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontSize = VIDEO_DETAIL_META_FONT_SIZE,
                                    lineHeight = VIDEO_DETAIL_META_LINE_HEIGHT,
                                ),
                                maxLines = if (descriptionExpanded) Int.MAX_VALUE else 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                text = if (descriptionExpanded) "收起" else "更多",
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontSize = VIDEO_DETAIL_META_FONT_SIZE,
                                    lineHeight = VIDEO_DETAIL_META_LINE_HEIGHT,
                                    fontWeight = FontWeight.Medium,
                                ),
                                color = primaryTextColor.copy(alpha = 0.90f),
                                maxLines = 1,
                            )
                        }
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
                                .padding(start = 12.dp, end = 12.dp, top = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            val desc = state.detail?.description?.trim().orEmpty()
                            val descriptionTextColor = secondaryTextColor.copy(alpha = 0.90f)
                            if (desc.isNotBlank()) {
                                val durationSeconds = state.detail?.durationSeconds ?: 0L
                                val timestampColor = MaterialTheme.colorScheme.primary
                                val urlLinkColor = videoDetailLinkBlueColor()
                                val latestOnSeek by rememberUpdatedState(onSeekToTimestamp)
                                val latestOnOpenUrl by rememberUpdatedState(onOpenUrl)
                                val annotatedDesc = remember(desc, durationSeconds, timestampColor, urlLinkColor) {
                                    buildDescriptionAnnotatedString(
                                        description = desc,
                                        durationSeconds = durationSeconds,
                                        timestampLinkColor = timestampColor,
                                        urlLinkColor = urlLinkColor,
                                        onSeekToTimestamp = { targetMs -> latestOnSeek(targetMs) },
                                        onOpenUrl = { url -> latestOnOpenUrl(url) },
                                    )
                                }
                                Text(
                                    text = annotatedDesc,
                                    style = MaterialTheme.typography.bodyMedium.copy(
                                        fontSize = VIDEO_DETAIL_DESCRIPTION_FONT_SIZE,
                                        lineHeight = VIDEO_DETAIL_DESCRIPTION_LINE_HEIGHT,
                                    ),
                                    color = descriptionTextColor,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                            Text(
                                text = bvid,
                                fontSize = 11.sp,
                                lineHeight = 14.sp,
                                letterSpacing = 0.2.sp,
                                color = secondaryTextColor.copy(alpha = 0.85f),
                                modifier = Modifier.clickable {
                                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                    clipboard?.setPrimaryClip(ClipData.newPlainText("BV号", bvid))
                                    Toast.makeText(context, "已复制 $bvid", Toast.LENGTH_SHORT).show()
                                },
                            )
                        }
                    }

                    Spacer(Modifier.height(14.dp))

                    // 2. 互动区：首行为创作者（单 UP：头像 + 昵称 + 紧随关注胶囊；联合投稿：叠放头像，点击弹出创作团队面板），
                    //    次行统一为纯图标赞/踩/收藏/分享从左至右全宽分布操作行。
                    if (hasMultiStaff) {
                        var staffSheetVisible by remember { mutableStateOf(false) }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            VideoStaffAvatarStack(
                                staff = staffMembers,
                                onClick = { staffSheetVisible = true },
                            )
                        }
                        if (staffSheetVisible) {
                            VideoStaffSheet(
                                staff = staffMembers,
                                primaryCreatorMid = displayCreatorId,
                                blockedAuthorMid = blockedAuthorMid,
                                staffFollowStates = state.staffFollowStates,
                                staffFollowLoadingMids = state.staffFollowLoadingMids,
                                primaryFollowed = state.isFollowed,
                                primaryFollowLoading = state.followLoading,
                                onOpenAuthor = { mid, name, avatar ->
                                    staffSheetVisible = false
                                    onOpenAuthor(mid, name, avatar)
                                },
                                onToggleFollowMember = onToggleFollowMember,
                                onDismiss = { staffSheetVisible = false },
                            )
                        }
                    } else {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val canOpenAuthor = displayCreatorId > 0L && displayCreatorId != blockedAuthorMid
                            Row(
                                modifier = Modifier
                                    .weight(1f, fill = false)
                                    .clip(RoundedCornerShape(18.dp))
                                    .then(
                                        if (canOpenAuthor) {
                                            Modifier.clickable {
                                                onOpenAuthor(displayCreatorId, displayCreatorName, displayCreatorAvatar)
                                            }
                                        } else {
                                            Modifier
                                        },
                                    )
                                    .padding(end = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                AuthorAvatar(
                                    avatarUrl = displayCreatorAvatar,
                                    size = 36.dp,
                                )
                                if (displayCreatorName.isNotBlank()) {
                                    Text(
                                        text = displayCreatorName,
                                        fontSize = 14.sp,
                                        lineHeight = 18.sp,
                                        fontWeight = FontWeight.Medium,
                                        letterSpacing = (-0.1).sp,
                                        color = primaryTextColor.copy(alpha = 0.92f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }

                            if (displayCreatorId > 0L) {
                                Spacer(Modifier.width(12.dp))
                                DetailFollowButton(
                                    followed = state.isFollowed,
                                    loading = state.followLoading,
                                    onClick = onToggleFollow,
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(8.dp))
                    DetailVideoInteractionActions(
                        isLiked = state.isLiked,
                        isDisliked = state.isDisliked,
                        isFavorite = state.isFavorite,
                        onToggleLike = onToggleLike,
                        onToggleDislike = onToggleDislike,
                        onFavoriteClick = onFavoriteClick,
                        onShare = {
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
                    )

                    if (state.interactionNotice != null && state.interactionRequiresLogin) {
                        Spacer(Modifier.height(10.dp))
                        MessagePanel(
                            title = "需要登录 B 站账号",
                            detail = state.interactionNotice.orEmpty(),
                            actionLabel = "去登录",
                            onAction = {
                                onClearInteractionNotice()
                                onLogin()
                            },
                            modifier = Modifier.padding(horizontal = 14.dp),
                        )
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
                            modifier = Modifier.padding(horizontal = 14.dp),
                        )
                    }

                    if (state.error != null && state.detail == null) {
                        Spacer(Modifier.height(10.dp))
                        MessagePanel(
                            title = "详情加载失败",
                            detail = state.error.orEmpty(),
                            actionLabel = "重试",
                            onAction = onRetryDetail,
                            modifier = Modifier.padding(horizontal = 14.dp),
                        )
                    }
            }
}

/** 联合创作叠放头像最多展示人数。 */
private const val STAFF_STACK_MAX_AVATARS = 4
internal val STAFF_STACK_AVATAR_SIZE = 36.dp
private val STAFF_STACK_RING_WIDTH = 2.dp
/** 联合创作叠放头像步进：相对 36dp 头像仅重叠 5dp，减少遮挡同时保持成组层次。 */
internal val STAFF_STACK_STEP = 31.dp

/**
 * B 站风格联合创作（多 UP）叠放头像：
 * 左侧头像压在右侧头像之上，不展示昵称与关注入口；点击整体弹出创作团队面板。
 */
@Composable
private fun VideoStaffAvatarStack(
    staff: List<VideoStaffMember>,
    onClick: () -> Unit,
) {
    if (staff.isEmpty()) return
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val ringColor = if (isDark) VideoDetailBackgroundDark else VideoDetailBackgroundLight
    val shown = staff.take(STAFF_STACK_MAX_AVATARS)
    val itemSize = STAFF_STACK_AVATAR_SIZE + STAFF_STACK_RING_WIDTH * 2
    val totalWidth = itemSize + STAFF_STACK_STEP * (shown.size - 1)

    Box(
        modifier = Modifier
            .width(totalWidth)
            .height(itemSize)
            .clip(RoundedCornerShape(itemSize / 2))
            .clickable(onClickLabel = "查看创作团队", onClick = onClick),
    ) {
        shown.forEachIndexed { index, member ->
            Box(
                modifier = Modifier
                    .offset(x = STAFF_STACK_STEP * index)
                    .zIndex((shown.size - index).toFloat())
                    .size(itemSize)
                    .background(ringColor, CircleShape)
                    .padding(STAFF_STACK_RING_WIDTH),
            ) {
                AuthorAvatar(
                    avatarUrl = member.avatarUrl,
                    size = STAFF_STACK_AVATAR_SIZE,
                )
            }
        }
    }
}

/** 联合创作团队底部面板：逐行展示头像、UP 名、创作角色及右侧独立关注按钮。 */
@Composable
private fun VideoStaffSheet(
    staff: List<VideoStaffMember>,
    primaryCreatorMid: Long,
    blockedAuthorMid: Long?,
    staffFollowStates: Map<Long, Boolean>,
    staffFollowLoadingMids: Set<Long>,
    primaryFollowed: Boolean,
    primaryFollowLoading: Boolean,
    onOpenAuthor: (Long, String, String) -> Unit,
    onToggleFollowMember: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    SmdafBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 6.dp, end = 18.dp, bottom = 20.dp),
        ) {
            staff.forEach { member ->
                val isPrimary = member.mid == primaryCreatorMid || member.role == "UP主"
                val followed = staffFollowStates[member.mid] ?: (member.mid == primaryCreatorMid && primaryFollowed)
                val loading = member.mid in staffFollowLoadingMids || (member.mid == primaryCreatorMid && primaryFollowLoading)
                val canOpen = member.mid > 0L && member.mid != blockedAuthorMid

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .then(
                                if (canOpen) {
                                    Modifier.clickable {
                                        onOpenAuthor(member.mid, member.name, member.avatarUrl)
                                    }
                                } else {
                                    Modifier
                                },
                            )
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        AuthorAvatar(
                            avatarUrl = member.avatarUrl,
                            size = 40.dp,
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = member.name,
                                fontSize = 14.sp,
                                lineHeight = 18.sp,
                                fontWeight = FontWeight.Medium,
                                color = colors.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (member.role.isNotBlank()) {
                                Text(
                                    text = member.role,
                                    fontSize = 12.sp,
                                    lineHeight = 15.sp,
                                    fontWeight = if (isPrimary) FontWeight.Medium else FontWeight.Normal,
                                    color = if (isPrimary) colors.primary.copy(alpha = 0.90f) else colors.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }

                    if (member.mid > 0L) {
                        Spacer(Modifier.width(8.dp))
                        DetailFollowButton(
                            followed = followed,
                            loading = loading,
                            compact = true,
                            onClick = { onToggleFollowMember(member.mid) },
                        )
                    }
                }
            }
        }
    }
}

private const val PAGE_PLAYING_ICON_ID = "page_playing_bars"

/**
 * B 站官方风格多 P 横向选集条：
 * - 统一定宽高圆角卡片，当前播放分 P 带粉红三柱音波图标并随正文自然换行（最多 2 行）；
 * - 右侧叠放带渐隐过渡的 `>` 展开入口，点击弹出全部分 P 列表。
 */
@Composable
private fun VideoPagesStrip(
    pages: List<VideoPage>,
    activeCid: Long,
    onSelectPage: (VideoPage) -> Unit,
    onOpenAllPages: () -> Unit,
) {
    if (pages.size <= 1) return
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val colors = MaterialTheme.colorScheme
    val primaryText = videoDetailPrimaryContentColor()
    val secondaryText = videoDetailSecondaryContentColor()
    val detailBg = if (isDark) VideoDetailBackgroundDark else VideoDetailBackgroundLight
    val cardBg = if (isDark) VideoDetailPageCardDark else VideoDetailPageCardLight
    val selectedBg = colors.primary.copy(alpha = if (isDark) 0.14f else 0.08f)
    val activeIndex = pages.indexOfFirst { it.cid == activeCid }.coerceAtLeast(0)
    val rowState = rememberLazyListState()
    val inlinePlayingIcon = remember(colors.primary) {
        mapOf(
            PAGE_PLAYING_ICON_ID to InlineTextContent(
                placeholder = Placeholder(
                    width = 14.sp,
                    height = 13.sp,
                    placeholderVerticalAlign = PlaceholderVerticalAlign.TextCenter,
                ),
            ) {
                PlayingWaveBarsIcon(color = colors.primary)
            },
        )
    }

    LaunchedEffect(activeCid, pages.size) {
        if (activeIndex in pages.indices) {
            rowState.animateScrollToItem((activeIndex - 1).coerceAtLeast(0))
        }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
    ) {
        LazyRow(
            state = rowState,
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(start = 14.dp, end = 48.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(items = pages, key = { it.cid }) { page ->
                val selected = page.cid == activeCid
                val cardShape = RoundedCornerShape(6.dp)
                Surface(
                    color = if (selected) selectedBg else cardBg,
                    shape = cardShape,
                    modifier = Modifier
                        .width(146.dp)
                        .height(44.dp)
                        .clip(cardShape)
                        .clickable { onSelectPage(page) },
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (selected) {
                            val selectedTitle = remember(page.part) {
                                buildAnnotatedString {
                                    appendInlineContent(PAGE_PLAYING_ICON_ID, "[playing]")
                                    append(" ")
                                    append(page.part)
                                }
                            }
                            Text(
                                text = selectedTitle,
                                inlineContent = inlinePlayingIcon,
                                fontSize = 13.sp,
                                lineHeight = 18.sp,
                                fontWeight = FontWeight.Medium,
                                color = colors.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        } else {
                            Text(
                                text = page.part,
                                fontSize = 13.sp,
                                lineHeight = 18.sp,
                                fontWeight = FontWeight.Normal,
                                color = primaryText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }

        // 右侧边缘渐隐 + 展开全部分 P 按钮（对齐 B 站官方样式）
        Box(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .width(48.dp)
                .height(44.dp)
                .background(
                    Brush.horizontalGradient(
                        0.0f to Color.Transparent,
                        0.38f to detailBg.copy(alpha = 0.86f),
                        0.72f to detailBg,
                        1.0f to detailBg,
                    ),
                )
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onOpenAllPages,
                ),
            contentAlignment = Alignment.CenterEnd,
        ) {
            Icon(
                imageVector = SmdafIcons.ChevronRight.withStrokeWidth(VIDEO_DETAIL_ICON_STROKE),
                contentDescription = "查看全部分集（共${pages.size}P）",
                tint = secondaryText,
                modifier = Modifier
                    .padding(end = 10.dp)
                    .size(18.dp),
            )
        }
    }
}

@Composable
private fun PlayingWaveBarsIcon(
    color: Color,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.fillMaxSize()) {
        val barCount = 3
        val barWidth = (size.width * 0.21f).coerceAtLeast(1.5f)
        val gap = (size.width - barWidth * barCount) / (barCount - 1)
        val heightFractions = floatArrayOf(0.50f, 0.94f, 0.66f)
        val corner = CornerRadius(barWidth / 2f, barWidth / 2f)
        for (i in 0 until barCount) {
            val barHeight = size.height * heightFractions[i]
            val left = i * (barWidth + gap)
            val top = (size.height - barHeight) / 2f
            drawRoundRect(
                color = color,
                topLeft = Offset(left, top),
                size = Size(barWidth, barHeight),
                cornerRadius = corner,
            )
        }
    }
}

@Composable
internal fun videoDetailLinkBlueColor(): Color =
    if (MaterialTheme.colorScheme.background.luminance() < 0.5f) VideoDetailLinkBlueDark else VideoDetailLinkBlueLight

@Composable
internal fun videoDetailDividerColor(): Color =
    if (MaterialTheme.colorScheme.background.luminance() < 0.5f) VideoDetailDividerDark else VideoDetailDividerLight

@Composable
internal fun videoDetailPageCardColor(): Color =
    if (MaterialTheme.colorScheme.background.luminance() < 0.5f) VideoDetailPageCardDark else VideoDetailPageCardLight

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

/**
 * 原版 YouTube 风格高对比实心关注胶囊：
 * 未关注采用实心反色胶囊，已关注转为柔和实心灰胶囊，保持清晰的视觉层次与质感。
 */
@Composable
private fun DetailFollowButton(
    followed: Boolean,
    loading: Boolean,
    onClick: () -> Unit,
    compact: Boolean = false,
) {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val primaryText = videoDetailPrimaryContentColor()
    val containerColor = when {
        followed -> videoDetailChipColor()
        isDark -> FollowPillContainerDark
        else -> FollowPillContainerLight
    }
    val contentColor = when {
        followed -> primaryText
        isDark -> FollowPillContentDark
        else -> FollowPillContentLight
    }
    val height = if (compact) 26.dp else 32.dp
    val minWidth = if (compact) 50.dp else 58.dp
    val horizontalPad = if (compact) 11.dp else 13.dp
    val fontSize = fixedControlSp(if (compact) 11.5f else 13f)
    val lineHeight = fixedControlSp(if (compact) 14.5f else 16.25f)

    Surface(
        onClick = onClick,
        enabled = !loading,
        shape = CircleShape,
        color = containerColor,
        contentColor = contentColor,
        modifier = Modifier
            .height(height)
            .defaultMinSize(minWidth = minWidth),
    ) {
        Box(
            modifier = Modifier.padding(horizontal = horizontalPad),
            contentAlignment = Alignment.Center,
        ) {
            if (loading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(if (compact) 11.dp else 13.dp),
                    strokeWidth = 2.dp,
                    color = contentColor,
                )
            } else {
                Text(
                    text = if (followed) "已关注" else "关注",
                    fontSize = fontSize,
                    lineHeight = lineHeight,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = (-0.1).sp,
                    color = contentColor,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

private val VIDEO_DETAIL_ACTION_BAR_HEIGHT = 44.dp
private val VIDEO_DETAIL_ACTION_BAR_RADIUS = 18.dp
private val VIDEO_DETAIL_ACTIVE_PILL_WIDTH = 56.dp
private val VIDEO_DETAIL_ACTIVE_PILL_HEIGHT = 34.dp
private val VIDEO_DETAIL_ACTIVE_PILL_RADIUS = 13.dp
private const val ACTION_SPARKLE_COUNT = 6

@Composable
private fun DetailVideoInteractionActions(
    isLiked: Boolean,
    isDisliked: Boolean,
    isFavorite: Boolean,
    onToggleLike: () -> Unit,
    onToggleDislike: () -> Unit,
    onFavoriteClick: () -> Unit,
    onShare: () -> Unit,
) {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val likeStart = if (isDark) ActionLikeStartDark else ActionLikeStartLight
    val likeEnd = if (isDark) ActionLikeEndDark else ActionLikeEndLight
    val dislikeStart = if (isDark) ActionDislikeStartDark else ActionDislikeStartLight
    val dislikeEnd = if (isDark) ActionDislikeEndDark else ActionDislikeEndLight
    val favoriteStart = if (isDark) ActionFavoriteStartDark else ActionFavoriteStartLight
    val favoriteEnd = if (isDark) ActionFavoriteEndDark else ActionFavoriteEndLight
    val shareStart = if (isDark) ActionShareStartDark else ActionShareStartLight
    val shareEnd = if (isDark) ActionShareEndDark else ActionShareEndLight

    val barShape = RoundedCornerShape(VIDEO_DETAIL_ACTION_BAR_RADIUS)
    val bridgeColors = remember(isDark) {
        listOf(
            likeStart,
            likeEnd,
            dislikeStart,
            dislikeEnd,
            favoriteStart,
            favoriteEnd,
            shareStart,
            shareEnd,
        )
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .height(VIDEO_DETAIL_ACTION_BAR_HEIGHT)
            .clip(barShape)
            .drawWithCache {
                val washBrush = Brush.horizontalGradient(
                    colors = bridgeColors.map { it.copy(alpha = if (isDark) 0.11f else 0.065f) },
                )
                val borderBrush = Brush.horizontalGradient(
                    colors = bridgeColors.map { it.copy(alpha = if (isDark) 0.24f else 0.16f) },
                )
                val strokePx = 0.7.dp.toPx()
                val corner = CornerRadius(VIDEO_DETAIL_ACTION_BAR_RADIUS.toPx())
                val inset = strokePx / 2f
                val strokeSize = Size(
                    width = (size.width - strokePx).coerceAtLeast(0f),
                    height = (size.height - strokePx).coerceAtLeast(0f),
                )
                onDrawBehind {
                    drawRoundRect(brush = washBrush, cornerRadius = corner)
                    drawRoundRect(
                        brush = borderBrush,
                        topLeft = Offset(inset, inset),
                        size = strokeSize,
                        cornerRadius = CornerRadius((corner.x - inset).coerceAtLeast(0f)),
                        style = Stroke(width = strokePx),
                    )
                }
            },
    ) {
        Row(
            modifier = Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(modifier = Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                DetailGradientActionButton(
                    selected = isLiked,
                    icon = SmdafIcons.ThumbUpFilled,
                    startColor = likeStart,
                    endColor = likeEnd,
                    isDark = isDark,
                    contentDescription = if (isLiked) "取消点赞" else "点赞",
                    tiltDegrees = -12f,
                    onClick = onToggleLike,
                )
            }
            Box(modifier = Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                DetailGradientActionButton(
                    selected = isDisliked,
                    icon = SmdafIcons.ThumbDownFilled,
                    startColor = dislikeStart,
                    endColor = dislikeEnd,
                    isDark = isDark,
                    contentDescription = if (isDisliked) "取消点踩" else "点踩",
                    tiltDegrees = 12f,
                    onClick = onToggleDislike,
                )
            }
            Box(modifier = Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                DetailGradientActionButton(
                    selected = isFavorite,
                    icon = SmdafIcons.StarFilled,
                    startColor = favoriteStart,
                    endColor = favoriteEnd,
                    isDark = isDark,
                    contentDescription = if (isFavorite) "管理收藏夹" else "收藏",
                    tiltDegrees = -14f,
                    sparkleBurst = true,
                    pulseWhenSelectedTap = true,
                    onClick = onFavoriteClick,
                )
            }
            Box(modifier = Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                DetailGradientActionButton(
                    selected = false,
                    icon = SmdafIcons.ShareFilled,
                    startColor = shareStart,
                    endColor = shareEnd,
                    isDark = isDark,
                    contentDescription = "分享视频链接",
                    nudgeRight = true,
                    pulseWhenSelectedTap = true,
                    onClick = onShare,
                )
            }
        }
    }
}

/**
 * 实心渐变互动按键：
 * - 常规态呈现柔和关联渐变色彩，选中态平滑显现同色系胶囊底与微描边；
 * - 状态切换与点击仅在原位执行缩放、轻摆、光环/星芒动效，不发生布局位移。
 */
@Composable
private fun DetailGradientActionButton(
    selected: Boolean,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    startColor: Color,
    endColor: Color,
    isDark: Boolean,
    contentDescription: String,
    tiltDegrees: Float = 0f,
    sparkleBurst: Boolean = false,
    nudgeRight: Boolean = false,
    pulseWhenSelectedTap: Boolean = false,
    onClick: () -> Unit,
) {
    val activeProgress by animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.70f, stiffness = 420f),
        label = "actionActive",
    )
    val popScale = remember { Animatable(1f) }
    val tiltAngle = remember { Animatable(0f) }
    val nudgeProgress = remember { Animatable(0f) }
    val burstProgress = remember { Animatable(0f) }
    var prevSelected by remember { mutableStateOf(selected) }
    var tapPulseNonce by remember { mutableIntStateOf(0) }

    LaunchedEffect(selected) {
        if (selected && !prevSelected) {
            launch {
                burstProgress.snapTo(0f)
                burstProgress.animateTo(1f, tween(420, easing = FastOutSlowInEasing))
                burstProgress.snapTo(0f)
            }
            launch {
                popScale.snapTo(0.86f)
                popScale.animateTo(
                    if (sparkleBurst) 1.28f else 1.22f,
                    spring(dampingRatio = 0.46f, stiffness = 680f),
                )
                popScale.animateTo(1f, spring(dampingRatio = 0.62f, stiffness = 460f))
            }
            if (tiltDegrees != 0f) {
                launch {
                    tiltAngle.snapTo(0f)
                    tiltAngle.animateTo(tiltDegrees, tween(110, easing = FastOutSlowInEasing))
                    tiltAngle.animateTo(-tiltDegrees * 0.36f, tween(110, easing = FastOutSlowInEasing))
                    tiltAngle.animateTo(0f, spring(dampingRatio = 0.62f, stiffness = 420f))
                }
            }
        } else if (!selected && prevSelected) {
            popScale.animateTo(0.88f, tween(80))
            popScale.animateTo(1f, spring(dampingRatio = 0.68f, stiffness = 460f))
        }
        prevSelected = selected
    }

    LaunchedEffect(tapPulseNonce) {
        if (tapPulseNonce == 0) return@LaunchedEffect
        launch {
            burstProgress.snapTo(0f)
            burstProgress.animateTo(1f, tween(340, easing = FastOutSlowInEasing))
            burstProgress.snapTo(0f)
        }
        launch {
            popScale.snapTo(0.92f)
            popScale.animateTo(1.15f, spring(dampingRatio = 0.50f, stiffness = 640f))
            popScale.animateTo(1f, spring(dampingRatio = 0.66f, stiffness = 460f))
        }
        if (nudgeRight) {
            launch {
                nudgeProgress.snapTo(0f)
                nudgeProgress.animateTo(1f, tween(110, easing = FastOutSlowInEasing))
                nudgeProgress.animateTo(0f, spring(dampingRatio = 0.58f, stiffness = 420f))
            }
        }
    }

    val iconAlpha = if (isDark) {
        0.88f + 0.12f * activeProgress
    } else {
        0.84f + 0.16f * activeProgress
    }
    val density = LocalDensity.current
    val maxNudgePx = with(density) { 4.5.dp.toPx() }
    val pillShape = RoundedCornerShape(VIDEO_DETAIL_ACTIVE_PILL_RADIUS)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 4.dp, vertical = 4.dp)
            .clip(pillShape)
            .clickable {
                if (pulseWhenSelectedTap && (selected || nudgeRight)) {
                    tapPulseNonce += 1
                }
                onClick()
            },
        contentAlignment = Alignment.Center,
    ) {
        // 选中态同色系渐变胶囊底与微描边（独立缩放淡入，不挤压相邻按键）
        Box(
            modifier = Modifier
                .size(width = VIDEO_DETAIL_ACTIVE_PILL_WIDTH, height = VIDEO_DETAIL_ACTIVE_PILL_HEIGHT)
                .graphicsLayer {
                    val scale = 0.84f + 0.16f * activeProgress
                    scaleX = scale
                    scaleY = scale
                    alpha = activeProgress
                }
                .drawWithCache {
                    val fillBrush = Brush.linearGradient(
                        colors = listOf(
                            startColor.copy(alpha = if (isDark) 0.27f else 0.16f),
                            endColor.copy(alpha = if (isDark) 0.23f else 0.14f),
                        ),
                        start = Offset.Zero,
                        end = Offset(size.width, size.height),
                    )
                    val rimBrush = Brush.linearGradient(
                        colors = listOf(
                            startColor.copy(alpha = if (isDark) 0.56f else 0.40f),
                            endColor.copy(alpha = if (isDark) 0.48f else 0.34f),
                        ),
                        start = Offset.Zero,
                        end = Offset(size.width, size.height),
                    )
                    val strokePx = 0.9.dp.toPx()
                    val corner = CornerRadius(VIDEO_DETAIL_ACTIVE_PILL_RADIUS.toPx())
                    val inset = strokePx / 2f
                    val strokeSize = Size(
                        width = (size.width - strokePx).coerceAtLeast(0f),
                        height = (size.height - strokePx).coerceAtLeast(0f),
                    )
                    onDrawBehind {
                        drawRoundRect(brush = fillBrush, cornerRadius = corner)
                        drawRoundRect(
                            brush = rimBrush,
                            topLeft = Offset(inset, inset),
                            size = strokeSize,
                            cornerRadius = CornerRadius((corner.x - inset).coerceAtLeast(0f)),
                            style = Stroke(width = strokePx),
                        )
                    }
                },
        )

        // 原位点击扩散光环与收藏星芒粒子
        Canvas(modifier = Modifier.size(44.dp)) {
            val t = burstProgress.value
            if (t <= 0.001f || t >= 0.999f) return@Canvas
            val center = Offset(size.width / 2f, size.height / 2f)
            val fade = (1f - t).coerceIn(0f, 1f)
            val eased = 1f - (1f - t) * (1f - t)
            val ringRadius = (9.dp.toPx() + 11.5.dp.toPx() * eased)
            val ringStroke = (1.8.dp.toPx() * fade).coerceAtLeast(0.4f)
            drawCircle(
                brush = Brush.linearGradient(
                    colors = listOf(startColor, endColor),
                    start = Offset(center.x - ringRadius, center.y - ringRadius),
                    end = Offset(center.x + ringRadius, center.y + ringRadius),
                ),
                radius = ringRadius,
                center = center,
                alpha = fade * if (isDark) 0.65f else 0.50f,
                style = Stroke(width = ringStroke),
            )
            if (sparkleBurst) {
                val dotDistance = 10.dp.toPx() + 10.dp.toPx() * eased
                val dotRadius = 2.1.dp.toPx() * fade
                for (i in 0 until ACTION_SPARKLE_COUNT) {
                    val angle = (-PI / 2.0) + i * (2.0 * PI / ACTION_SPARKLE_COUNT)
                    val dotCenter = Offset(
                        x = center.x + (cos(angle) * dotDistance).toFloat(),
                        y = center.y + (sin(angle) * dotDistance).toFloat(),
                    )
                    drawCircle(
                        color = if (i % 2 == 0) startColor else endColor,
                        radius = dotRadius,
                        center = dotCenter,
                        alpha = fade * 0.92f,
                    )
                }
            }
        }

        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = Color.White,
            modifier = Modifier
                .size(VIDEO_DETAIL_ACTION_ICON_SIZE)
                .graphicsLayer {
                    scaleX = popScale.value
                    scaleY = popScale.value
                    rotationZ = tiltAngle.value
                    translationX = nudgeProgress.value * maxNudgePx
                    compositingStrategy = CompositingStrategy.Offscreen
                }
                .drawWithCache {
                    val brush = Brush.linearGradient(
                        colors = listOf(startColor, endColor),
                        start = Offset.Zero,
                        end = Offset(size.width, size.height),
                    )
                    onDrawWithContent {
                        drawContent()
                        drawRect(
                            brush = brush,
                            alpha = iconAlpha,
                            blendMode = BlendMode.SrcIn,
                        )
                    }
                },
        )
    }
}

private fun buildDescriptionAnnotatedString(
    description: String,
    durationSeconds: Long,
    timestampLinkColor: Color,
    urlLinkColor: Color,
    onSeekToTimestamp: (Long) -> Unit,
    onOpenUrl: (String) -> Unit,
): AnnotatedString = buildAnnotatedString {
    append(description)
    val urlLinkStyles = TextLinkStyles(
        style = SpanStyle(
            color = urlLinkColor,
            fontWeight = FontWeight.Normal,
        ),
    )
    val urls = parseDescriptionUrls(description)
    urls.forEach { link ->
        addLink(
            clickable = LinkAnnotation.Clickable(
                tag = "url_${link.start}_${link.end}",
                styles = urlLinkStyles,
                linkInteractionListener = { onOpenUrl(link.url) },
            ),
            start = link.start,
            end = link.end,
        )
    }

    val timestampStyles = TextLinkStyles(
        style = SpanStyle(
            color = timestampLinkColor,
            fontWeight = FontWeight.Medium,
        ),
    )
    parseDescriptionTimestamps(description, durationSeconds)
        .filter { ts -> urls.none { url -> ts.start < url.end && ts.end > url.start } }
        .forEach { ts ->
            addLink(
                clickable = LinkAnnotation.Clickable(
                    tag = "timestamp_${ts.positionMs}",
                    styles = timestampStyles,
                    linkInteractionListener = { onSeekToTimestamp(ts.positionMs) },
                ),
                start = ts.start,
                end = ts.end,
            )
        }
}

private val VIDEO_DETAIL_LATIN_RUN_REGEX = Regex("[\\x21-\\x7E]*[A-Za-z0-9][\\x21-\\x7E]*")

internal fun buildVideoDetailTitleAnnotatedString(title: String): AnnotatedString =
    buildAnnotatedString {
        append(title)
        val latinStyle = SpanStyle(
            fontFamily = VideoDetailLatinTitleFontFamily,
            fontSize = VIDEO_DETAIL_TITLE_LATIN_FONT_SIZE,
            fontWeight = VIDEO_DETAIL_TITLE_LATIN_FONT_WEIGHT,
            letterSpacing = VIDEO_DETAIL_TITLE_LATIN_LETTER_SPACING,
        )
        VIDEO_DETAIL_LATIN_RUN_REGEX.findAll(title).forEach { match ->
            addStyle(latinStyle, match.range.first, match.range.last + 1)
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
                        start = 12.dp,
                        end = 12.dp,
                        top = VIDEO_DETAIL_HEADER_TOP_PADDING,
                        bottom = 8.dp,
                    ),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SmdafShimmerBox(
                    shape = RoundedCornerShape(4.dp),
                    modifier = Modifier.fillMaxWidth(0.84f).height(19.dp),
                )
                SmdafShimmerBox(
                    shape = RoundedCornerShape(4.dp),
                    modifier = Modifier.fillMaxWidth(0.55f).height(12.5.dp),
                )
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SmdafShimmerBox(shape = CircleShape, modifier = Modifier.size(36.dp))
                    SmdafShimmerBox(shape = CircleShape, modifier = Modifier.width(68.dp).height(VIDEO_DETAIL_ACTION_HEIGHT))
                    Spacer(Modifier.weight(1f))
                    SmdafShimmerBox(shape = RoundedCornerShape(4.dp), modifier = Modifier.width(44.dp).height(16.dp))
                    SmdafShimmerBox(shape = RoundedCornerShape(4.dp), modifier = Modifier.width(52.dp).height(16.dp))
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
