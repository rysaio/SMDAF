package com.smdaf.app.feature.video

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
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
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.zIndex
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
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
import com.smdaf.app.ui.components.computeHeaderScrollDelta
import com.smdaf.app.ui.components.rememberFeedListState
import com.smdaf.app.ui.components.switchToPage
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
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
import java.time.Instant
import java.time.ZoneId
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

internal val VIDEO_DETAIL_HEADER_TOP_PADDING = 12.dp
internal val VIDEO_DETAIL_TITLE_FONT_SIZE = 19.sp
internal val VIDEO_DETAIL_TITLE_LINE_HEIGHT = 24.sp
// 标题字体家族固定：中文使用系统 CJK 字体 Bold 搭配紧凑字距与行距；英文/数字保持 Barlow Semi Condensed SemiBold。
internal val VIDEO_DETAIL_TITLE_FONT_WEIGHT = FontWeight.Bold
internal val VIDEO_DETAIL_TITLE_LETTER_SPACING = (-0.3).sp
internal val VIDEO_DETAIL_TITLE_LATIN_FONT_SIZE = 19.5.sp
internal val VIDEO_DETAIL_TITLE_LATIN_FONT_WEIGHT = FontWeight.SemiBold
internal val VIDEO_DETAIL_TITLE_LATIN_LETTER_SPACING = (-0.15).sp
internal val VIDEO_DETAIL_META_FONT_SIZE = 12.5.sp
internal val VIDEO_DETAIL_META_LINE_HEIGHT = 16.5.sp
internal val VIDEO_DETAIL_DESCRIPTION_FONT_SIZE = 13.sp
internal val VIDEO_DETAIL_DESCRIPTION_LINE_HEIGHT = 19.5.sp
internal val VIDEO_DETAIL_RELATED_TOP_SPACING = 12.dp
internal val VIDEO_DETAIL_ACTION_HEIGHT = 38.dp
/** 详情区线性图标描边（24 视口单位）：兼顾清晰度与克制感，避免过粗抢标题重心。 */
internal const val VIDEO_DETAIL_ICON_STROKE = 2.05f
/** 赞/踩/收藏/分享/更多单排紧凑线框互动图标尺寸（对齐 YouTube 样式）。 */
internal val VIDEO_DETAIL_ACTION_ICON_SIZE = 22.dp
internal val VIDEO_DETAIL_ACTION_BUTTON_WIDTH = 38.dp
internal val VIDEO_DETAIL_ACTION_LABEL_FONT_SIZE = 13.sp
internal val VIDEO_DETAIL_ACTION_LABEL_LINE_HEIGHT = 17.sp
/** 单行主标题折叠时的右侧渐隐宽度（对齐参考图无箭头全宽标题的柔和淡出）。 */
internal val VIDEO_DETAIL_TITLE_FADE_WIDTH = 36.dp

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
    var descriptionSheetVisible by remember(viewModel) { mutableStateOf(false) }
    var moreSheetVisible by remember(viewModel) { mutableStateOf(false) }
    var relatedSheetVisible by remember(viewModel) { mutableStateOf(false) }
    var staffSheetVisible by remember(viewModel) { mutableStateOf(false) }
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
    val dismissDetailSheets = {
        playerSettingsVisible = false
        playbackQueueVisible = false
        pagesSheetVisible = false
        categorySheetVisible = false
        descriptionSheetVisible = false
        moreSheetVisible = false
        relatedSheetVisible = false
        staffSheetVisible = false
    }
    val enterFullscreenAction: (Boolean) -> Unit = { portrait ->
        dismissDetailSheets()
        if (externallyManagedFullscreen) {
            onEnterFullscreen(portrait)
        } else {
            localFullscreenPortrait = portrait
        }
    }
    val exitFullscreenAction: () -> Unit = {
        dismissDetailSheets()
        if (externallyManagedFullscreen) {
            onExitFullscreen()
        } else {
            localFullscreenPortrait = null
        }
    }
    val latestExitFullscreen by rememberUpdatedState(exitFullscreenAction)
    LaunchedEffect(fullscreen, fullscreenPortrait) {
        dismissDetailSheets()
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

    val handleSeekToTimestamp: (Long) -> Unit = { targetMs ->
        val host = activePlayback
        if (host != null) {
            host.seekVideo(viewModel.videoBvid, targetMs, autoPlay = true)
            if (!host.hasStartedVideo(viewModel.videoBvid)) {
                playStartSignal += 1
            }
            Toast.makeText(context, "已跳转至 ${playerTime(targetMs)}", Toast.LENGTH_SHORT).show()
        }
    }
    val handleOpenUrl: (String) -> Unit = { rawUrl ->
        val uri = runCatching { Uri.parse(rawUrl) }.getOrNull()
        if (uri != null) {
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
        }
    }
    val handleShareCurrentVideo: () -> Unit = {
        val shareText = buildBilibiliShareText(displayTitle, viewModel.videoBvid)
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
    }
    val handleOpenFavoriteSheet: () -> Unit = {
        if (!state.isFavorite) {
            viewModel.favoriteAndLoadFolders()
        } else {
            viewModel.loadFavoriteFolders()
        }
        categorySheetVisible = true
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
                            playlistExpanded = playlistExpanded,
                            scroll = detailScroll,
                            blockedAuthorMid = blockedAuthorMid,
                            isTopRoute = isTopRoute,
                            fullscreen = fullscreen,
                            onCollapsedHeaderHeightChanged = { heightPx -> collapsedHeaderHeightPx = heightPx },
                            onRetryDetail = viewModel::load,
                            onOpenDescription = { descriptionSheetVisible = true },
                            onOpenMore = { moreSheetVisible = true },
                            onOpenStaffSheet = { staffSheetVisible = true },
                            onOpenRelatedSheet = {
                                if (state.recommendationsError != null && state.recommendations == null) {
                                    viewModel.retryRecommendations()
                                }
                                relatedSheetVisible = true
                            },
                            onToggleLike = viewModel::toggleLike,
                            onToggleDislike = viewModel::toggleDislike,
                            onFavoriteClick = handleOpenFavoriteSheet,
                            onShare = handleShareCurrentVideo,
                            onClearInteractionNotice = viewModel::clearInteractionNotice,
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

    val staffMembers = state.detail?.staff.orEmpty()
    val hasMultiStaff = staffMembers.size > 1
    if (staffSheetVisible && hasMultiStaff && !fullscreen && isTopRoute) {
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
            onToggleFollowMember = viewModel::toggleFollowFor,
            onDismiss = { staffSheetVisible = false },
        )
    }

    if (descriptionSheetVisible && !fullscreen && isTopRoute) {
        VideoDescriptionSheet(
            bvid = viewModel.videoBvid,
            title = displayTitle,
            creatorName = displayCreatorName,
            creatorId = displayCreatorId,
            creatorAvatar = displayCreatorAvatar,
            hasMultiStaff = hasMultiStaff,
            blockedAuthorMid = blockedAuthorMid,
            likeCount = state.detail?.stat?.like ?: 0L,
            viewCount = displayViewCount,
            publishedAtEpochSeconds = displayPublishedAt,
            description = state.detail?.description?.trim().orEmpty(),
            durationSeconds = state.detail?.durationSeconds ?: 0L,
            anchorTopPx = detailTopPx,
            onOpenAuthor = {
                descriptionSheetVisible = false
                if (hasMultiStaff) {
                    staffSheetVisible = true
                } else if (displayCreatorId > 0L && displayCreatorId != blockedAuthorMid) {
                    onOpenAuthor(displayCreatorId, displayCreatorName, displayCreatorAvatar)
                }
            },
            onSeekToTimestamp = handleSeekToTimestamp,
            onOpenUrl = handleOpenUrl,
            onDismiss = { descriptionSheetVisible = false },
        )
    }

    if (moreSheetVisible && !fullscreen && isTopRoute) {
        VideoDetailMoreSheet(
            bvid = viewModel.videoBvid,
            title = displayTitle,
            creatorName = displayCreatorName,
            creatorId = displayCreatorId,
            hasMultiStaff = hasMultiStaff,
            blockedAuthorMid = blockedAuthorMid,
            isFavorite = state.isFavorite,
            favoriteCategory = state.favoriteCategory,
            pagesCount = activePages.size,
            onOpenDescription = {
                moreSheetVisible = false
                descriptionSheetVisible = true
            },
            onOpenAuthor = {
                moreSheetVisible = false
                if (hasMultiStaff) {
                    staffSheetVisible = true
                } else if (displayCreatorId > 0L && displayCreatorId != blockedAuthorMid) {
                    onOpenAuthor(displayCreatorId, displayCreatorName, displayCreatorAvatar)
                }
            },
            onFavoriteClick = {
                moreSheetVisible = false
                handleOpenFavoriteSheet()
            },
            onShare = {
                moreSheetVisible = false
                handleShareCurrentVideo()
            },
            onOpenPlaybackQueue = {
                moreSheetVisible = false
                playbackQueueVisible = true
            },
            onOpenAllPages = {
                moreSheetVisible = false
                pagesSheetVisible = true
            },
            onOpenSettings = {
                moreSheetVisible = false
                onOpenSettings()
            },
            onDismiss = { moreSheetVisible = false },
        )
    }

    if (relatedSheetVisible && !fullscreen && isTopRoute) {
        RelatedRecommendationsSheet(
            parentBvid = state.detail?.bvid ?: viewModel.videoBvid,
            batch = state.recommendations,
            loading = state.recommendationsLoading || (state.detail == null && state.error == null),
            error = state.recommendationsError,
            anchorTopPx = detailTopPx,
            onRetry = viewModel::retryRecommendations,
            onOpenVideo = onOpenVideo,
            onOpenAuthor = onOpenAuthor,
            onDismiss = { relatedSheetVisible = false },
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
    playlistExpanded: Boolean,
    scroll: LazyListState,
    blockedAuthorMid: Long?,
    isTopRoute: Boolean = true,
    fullscreen: Boolean = false,
    onCollapsedHeaderHeightChanged: (Int) -> Unit,
    onRetryDetail: () -> Unit,
    onOpenDescription: () -> Unit,
    onOpenMore: () -> Unit,
    onOpenStaffSheet: () -> Unit,
    onOpenRelatedSheet: () -> Unit,
    onToggleLike: () -> Unit,
    onToggleDislike: () -> Unit,
    onFavoriteClick: () -> Unit,
    onShare: () -> Unit,
    onClearInteractionNotice: () -> Unit,
    onToggleFollow: () -> Unit,
    onClearFollowError: () -> Unit,
    onOpenAuthor: (Long, String, String) -> Unit,
    onLogin: () -> Unit,
    onTogglePlaylistExpanded: () -> Unit,
    onTogglePlaylistReverse: () -> Unit,
    onPlayCollectionInCurrentOrder: () -> Unit,
    onSelectPlaylistItem: (PlaylistItem) -> Unit,
    pages: List<VideoPage> = emptyList(),
    activeCid: Long = 0L,
    onSelectPage: (VideoPage) -> Unit = {},
    onOpenAllPages: () -> Unit = {},
) {
    val activeNativeCollection = nativeCollection?.takeIf { it.orderedItems().isNotEmpty() }
    val recommendationsLoading = state.recommendationsLoading || (state.detail == null && state.error == null)
    val detailHeaderSlot: @Composable () -> Unit = {
        VideoDetailHeaderBlock(
            state = state,
            displayTitle = displayTitle,
            displayCreatorName = displayCreatorName,
            displayCreatorId = displayCreatorId,
            displayCreatorAvatar = displayCreatorAvatar,
            displayPublishedAt = displayPublishedAt,
            displayViewCount = displayViewCount,
            blockedAuthorMid = blockedAuthorMid,
            onCollapsedHeaderHeightChanged = onCollapsedHeaderHeightChanged,
            onRetryDetail = onRetryDetail,
            onOpenDescription = onOpenDescription,
            onOpenMore = onOpenMore,
            onOpenStaffSheet = onOpenStaffSheet,
            onToggleLike = onToggleLike,
            onToggleDislike = onToggleDislike,
            onFavoriteClick = onFavoriteClick,
            onShare = onShare,
            onClearInteractionNotice = onClearInteractionNotice,
            onToggleFollow = onToggleFollow,
            onClearFollowError = onClearFollowError,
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
            item(key = "related-recommendations-banner", contentType = "related-banner") {
                RelatedRecommendationsBanner(
                    batch = state.recommendations,
                    loading = recommendationsLoading,
                    error = state.recommendationsError,
                    onClick = onOpenRelatedSheet,
                )
            }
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
                    contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp),
                    verticalArrangement = Arrangement.spacedBy(FEED_CARD_SPACING),
                    blockHorizontalDragClick = false,
                ) {
                    item(key = "related-recommendations-banner", contentType = "related-banner") {
                        RelatedRecommendationsBanner(
                            batch = state.recommendations,
                            loading = recommendationsLoading,
                            error = state.recommendationsError,
                            onClick = onOpenRelatedSheet,
                        )
                    }
                }
            } else {
                VideoCommentsPane(bvid, state, viewModel, displayCreatorId, blockedAuthorMid, commentsListState, threadListState, collapseHeaderForInput, onOpenAuthor, onLogin)
            }
        }
    }
}

@Composable
private fun VideoDetailHeaderBlock(
    state: VideoUiState,
    displayTitle: String,
    displayCreatorName: String,
    displayCreatorId: Long,
    displayCreatorAvatar: String,
    displayPublishedAt: Long,
    displayViewCount: Long,
    blockedAuthorMid: Long?,
    onCollapsedHeaderHeightChanged: (Int) -> Unit,
    onRetryDetail: () -> Unit,
    onOpenDescription: () -> Unit,
    onOpenMore: () -> Unit,
    onOpenStaffSheet: () -> Unit,
    onToggleLike: () -> Unit,
    onToggleDislike: () -> Unit,
    onFavoriteClick: () -> Unit,
    onShare: () -> Unit,
    onClearInteractionNotice: () -> Unit,
    onToggleFollow: () -> Unit,
    onClearFollowError: () -> Unit,
    onOpenAuthor: (Long, String, String) -> Unit,
    onLogin: () -> Unit,
) {
    val primaryTextColor = videoDetailPrimaryContentColor()
    val titleTextColor = videoDetailTitleColor()
    val secondaryTextColor = videoDetailSecondaryContentColor()
    val staffMembers = state.detail?.staff.orEmpty()
    val hasMultiStaff = staffMembers.size > 1

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .onGloballyPositioned { coords ->
                if (coords.isAttached) {
                    onCollapsedHeaderHeightChanged(coords.size.height)
                }
            }
            .padding(
                top = VIDEO_DETAIL_HEADER_TOP_PADDING,
                bottom = 8.dp,
            ),
    ) {
        // 1. 全宽单行渐隐主标题 + 紧凑元信息（@UP主名  观看次数  时间  更多），点击弹出简介详情面板
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp)
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClick = onOpenDescription),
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
                maxLines = 1,
                fadeWidth = VIDEO_DETAIL_TITLE_FADE_WIDTH,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(5.dp))
            val metaSummary = remember(
                displayCreatorName,
                displayViewCount,
                displayPublishedAt,
                titleTextColor,
                secondaryTextColor,
            ) {
                buildDetailMetaAnnotatedString(
                    creatorName = displayCreatorName,
                    viewCount = displayViewCount,
                    publishedAtEpochSeconds = displayPublishedAt,
                    creatorColor = titleTextColor,
                    metaColor = secondaryTextColor,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FadingTitle(
                    text = metaSummary,
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontSize = VIDEO_DETAIL_META_FONT_SIZE,
                        lineHeight = VIDEO_DETAIL_META_LINE_HEIGHT,
                    ),
                    maxLines = 1,
                    fadeWidth = 20.dp,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Text(
                    text = "更多",
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontSize = VIDEO_DETAIL_META_FONT_SIZE,
                        lineHeight = VIDEO_DETAIL_META_LINE_HEIGHT,
                        fontWeight = FontWeight.Medium,
                    ),
                    color = primaryTextColor.copy(alpha = 0.92f),
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }

        Spacer(Modifier.height(12.dp))

        // 2. 单排创作者与互动区（对齐 YouTube 样式）：左侧头像 + 关注胶囊（或联合投稿叠放头像），右侧 4 个线框互动按键 + 三点更多
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (hasMultiStaff) {
                VideoStaffAvatarStack(
                    staff = staffMembers,
                    onClick = onOpenStaffSheet,
                )
            } else {
                val canOpenAuthor = displayCreatorId > 0L && displayCreatorId != blockedAuthorMid
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .then(
                            if (canOpenAuthor) {
                                Modifier.clickable {
                                    onOpenAuthor(displayCreatorId, displayCreatorName, displayCreatorAvatar)
                                }
                            } else {
                                Modifier
                            },
                        ),
                ) {
                    AuthorAvatar(
                        avatarUrl = displayCreatorAvatar,
                        size = 36.dp,
                    )
                }

                if (displayCreatorId > 0L) {
                    Spacer(Modifier.width(9.dp))
                    DetailFollowButton(
                        followed = state.isFollowed,
                        loading = state.followLoading,
                        onClick = onToggleFollow,
                    )
                }
            }

            Spacer(Modifier.weight(1f))

            DetailVideoInteractionActions(
                isLiked = state.isLiked,
                isDisliked = state.isDisliked,
                isFavorite = state.isFavorite,
                onToggleLike = onToggleLike,
                onToggleDislike = onToggleDislike,
                onFavoriteClick = onFavoriteClick,
                onShare = onShare,
                onOpenMore = onOpenMore,
            )
        }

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
internal val STAFF_STACK_AVATAR_SIZE = 32.dp
private val STAFF_STACK_RING_WIDTH = 2.dp
/** 联合创作叠放头像步进：相对 32dp 头像重叠 6dp，适配单排右侧 5 个互动图标。 */
internal val STAFF_STACK_STEP = 26.dp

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
    val minWidth = if (compact) 50.dp else 56.dp
    val horizontalPad = if (compact) 11.dp else 14.dp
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
    onOpenMore: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        DetailInlineActionIconButton(
            selected = isLiked,
            icon = if (isLiked) SmdafIcons.ThumbUpFilled else SmdafIcons.ThumbUpOutline,
            contentDescription = if (isLiked) "取消点赞" else "点赞",
            tiltDegrees = -12f,
            onClick = onToggleLike,
        )
        DetailInlineActionIconButton(
            selected = isDisliked,
            icon = if (isDisliked) SmdafIcons.ThumbDownFilled else SmdafIcons.ThumbDownOutline,
            contentDescription = if (isDisliked) "取消点踩" else "点踩",
            tiltDegrees = 12f,
            onClick = onToggleDislike,
        )
        DetailInlineActionIconButton(
            selected = isFavorite,
            icon = if (isFavorite) SmdafIcons.StarFilled else SmdafIcons.StarOutline,
            contentDescription = if (isFavorite) "管理收藏夹" else "收藏",
            tiltDegrees = -14f,
            sparkleBurst = true,
            pulseWhenSelectedTap = true,
            onClick = onFavoriteClick,
        )
        DetailInlineActionIconButton(
            selected = false,
            icon = SmdafIcons.ShareOutline,
            contentDescription = "分享视频链接",
            nudgeRight = true,
            pulseWhenSelectedTap = true,
            onClick = onShare,
        )
        DetailInlineActionIconButton(
            selected = false,
            icon = SmdafIcons.MoreHorizontalDots,
            contentDescription = "更多选项",
            onClick = onOpenMore,
        )
    }
}

/**
 * YouTube 风格单排线框互动按键（赞 / 踩 / 收藏 / 分享 / 更多）：
 * 常规态保持干净线框，选中态切为实心主题色并原位播放轻摆/扩散动效。
 */
@Composable
private fun DetailInlineActionIconButton(
    selected: Boolean,
    icon: ImageVector,
    contentDescription: String,
    tiltDegrees: Float = 0f,
    sparkleBurst: Boolean = false,
    nudgeRight: Boolean = false,
    pulseWhenSelectedTap: Boolean = false,
    onClick: () -> Unit,
) {
    val activeColor = MaterialTheme.colorScheme.primary
    val inactiveColor = videoDetailPrimaryContentColor().copy(alpha = 0.94f)
    val iconTint by animateColorAsState(
        targetValue = if (selected) activeColor else inactiveColor,
        animationSpec = tween(180),
        label = "actionTint",
    )
    val burstColor = if (selected || !nudgeRight) activeColor else inactiveColor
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
                    if (sparkleBurst) 1.24f else 1.18f,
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
            popScale.animateTo(1.14f, spring(dampingRatio = 0.50f, stiffness = 640f))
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

    val density = LocalDensity.current
    val maxNudgePx = with(density) { 4.dp.toPx() }

    Box(
        modifier = Modifier
            .size(width = VIDEO_DETAIL_ACTION_BUTTON_WIDTH, height = VIDEO_DETAIL_ACTION_HEIGHT)
            .clip(CircleShape)
            .clickable {
                if (pulseWhenSelectedTap && (selected || nudgeRight)) {
                    tapPulseNonce += 1
                }
                onClick()
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(VIDEO_DETAIL_ACTION_HEIGHT)) {
            val t = burstProgress.value
            if (t <= 0.001f || t >= 0.999f) return@Canvas
            val center = Offset(size.width / 2f, size.height / 2f)
            val fade = (1f - t).coerceIn(0f, 1f)
            val eased = 1f - (1f - t) * (1f - t)
            val ringRadius = 8.dp.toPx() + 9.dp.toPx() * eased
            val ringStroke = (1.5.dp.toPx() * fade).coerceAtLeast(0.4f)
            drawCircle(
                color = burstColor,
                radius = ringRadius,
                center = center,
                alpha = fade * 0.45f,
                style = Stroke(width = ringStroke),
            )
            if (sparkleBurst) {
                val dotDistance = 9.dp.toPx() + 8.dp.toPx() * eased
                val dotRadius = 1.8.dp.toPx() * fade
                for (i in 0 until ACTION_SPARKLE_COUNT) {
                    val angle = (-PI / 2.0) + i * (2.0 * PI / ACTION_SPARKLE_COUNT)
                    val dotCenter = Offset(
                        x = center.x + (cos(angle) * dotDistance).toFloat(),
                        y = center.y + (sin(angle) * dotDistance).toFloat(),
                    )
                    drawCircle(
                        color = burstColor,
                        radius = dotRadius,
                        center = dotCenter,
                        alpha = fade * 0.85f,
                    )
                }
            }
        }

        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = iconTint,
            modifier = Modifier
                .size(VIDEO_DETAIL_ACTION_ICON_SIZE)
                .graphicsLayer {
                    scaleX = popScale.value
                    scaleY = popScale.value
                    rotationZ = tiltAngle.value
                    translationX = nudgeProgress.value * maxNudgePx
                },
        )
    }
}

/**
 * YouTube 风格视频简介详情弹层（对齐参考图一）：
 * 从播放器底部弹出，包含完整多行标题、关闭按钮、UP 主行、赞/观看次数/日期统计三列与圆角简介正文卡。
 */
@Composable
private fun VideoDescriptionSheet(
    bvid: String,
    title: String,
    creatorName: String,
    creatorId: Long,
    creatorAvatar: String,
    hasMultiStaff: Boolean,
    blockedAuthorMid: Long?,
    likeCount: Long,
    viewCount: Long,
    publishedAtEpochSeconds: Long,
    description: String,
    durationSeconds: Long,
    anchorTopPx: Int?,
    onOpenAuthor: () -> Unit,
    onSeekToTimestamp: (Long) -> Unit,
    onOpenUrl: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val sheetBg = if (isDark) VideoDetailBackgroundDark else VideoDetailBackgroundLight
    val titleColor = videoDetailTitleColor()
    val primaryText = videoDetailPrimaryContentColor()
    val secondaryText = videoDetailSecondaryContentColor()
    val cardBg = videoDetailPageCardColor()
    val dividerColor = videoDetailDividerColor()
    val timestampColor = MaterialTheme.colorScheme.primary
    val urlLinkColor = videoDetailLinkBlueColor()
    val latestOnSeek by rememberUpdatedState(onSeekToTimestamp)
    val latestOnOpenUrl by rememberUpdatedState(onOpenUrl)
    val canOpenAuthor = hasMultiStaff || (creatorId > 0L && creatorId != blockedAuthorMid)

    val dateParts = remember(publishedAtEpochSeconds) {
        if (publishedAtEpochSeconds <= 0L) {
            null
        } else {
            val zoned = Instant.ofEpochSecond(publishedAtEpochSeconds).atZone(ZoneId.systemDefault())
            "${zoned.monthValue}月${zoned.dayOfMonth}日" to "${zoned.year}年"
        }
    }

    SmdafBottomSheet(
        onDismissRequest = onDismiss,
        anchorTopPx = anchorTopPx,
        containerColor = sheetBg,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, bottom = 28.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val styledTitle = remember(title) { buildVideoDetailTitleAnnotatedString(title) }
                Text(
                    text = styledTitle,
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontSize = VIDEO_DETAIL_TITLE_FONT_SIZE,
                        lineHeight = VIDEO_DETAIL_TITLE_LINE_HEIGHT,
                        fontWeight = VIDEO_DETAIL_TITLE_FONT_WEIGHT,
                        letterSpacing = VIDEO_DETAIL_TITLE_LETTER_SPACING,
                    ),
                    color = titleColor,
                    modifier = Modifier.weight(1f),
                )
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = SmdafIcons.Close.withStrokeWidth(VIDEO_DETAIL_ICON_STROKE),
                        contentDescription = "关闭简介",
                        tint = primaryText,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            if (creatorName.isNotBlank()) {
                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(16.dp))
                        .then(if (canOpenAuthor) Modifier.clickable(onClick = onOpenAuthor) else Modifier)
                        .padding(vertical = 2.dp, horizontal = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    AuthorAvatar(avatarUrl = creatorAvatar, size = 28.dp)
                    Text(
                        text = creatorName,
                        fontSize = 15.sp,
                        lineHeight = 20.sp,
                        fontWeight = FontWeight.Medium,
                        color = primaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (likeCount > 0L || viewCount > 0L || dateParts != null) {
                Spacer(Modifier.height(18.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (likeCount > 0L) {
                        DescriptionStatColumn(
                            value = formatViewCount(likeCount),
                            label = "赞",
                            primaryColor = titleColor,
                            secondaryColor = secondaryText,
                        )
                    }
                    if (viewCount > 0L) {
                        DescriptionStatColumn(
                            value = formatViewCount(viewCount),
                            label = "观看次数",
                            primaryColor = titleColor,
                            secondaryColor = secondaryText,
                        )
                    }
                    if (dateParts != null) {
                        DescriptionStatColumn(
                            value = dateParts.first,
                            label = dateParts.second,
                            primaryColor = titleColor,
                            secondaryColor = secondaryText,
                        )
                    }
                }
            }

            Spacer(Modifier.height(16.dp))

            Surface(
                color = cardBg,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (description.isNotBlank()) {
                        val annotatedDesc = remember(description, durationSeconds, timestampColor, urlLinkColor) {
                            buildDescriptionAnnotatedString(
                                description = description,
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
                            color = primaryText.copy(alpha = 0.90f),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        Text(
                            text = "暂无视频简介",
                            fontSize = 13.sp,
                            lineHeight = 18.sp,
                            color = secondaryText,
                        )
                    }

                    HorizontalDivider(thickness = 0.5.dp, color = dividerColor)

                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                clipboard?.setPrimaryClip(ClipData.newPlainText("BV号", bvid))
                                Toast.makeText(context, "已复制 $bvid", Toast.LENGTH_SHORT).show()
                            }
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = SmdafIcons.Copy,
                            contentDescription = "复制 BV 号",
                            tint = secondaryText,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = bvid,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            letterSpacing = 0.2.sp,
                            color = secondaryText,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DescriptionStatColumn(
    value: String,
    label: String,
    primaryColor: Color,
    secondaryColor: Color,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text(
            text = value,
            fontSize = 18.sp,
            lineHeight = 22.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.2).sp,
            color = primaryColor,
            maxLines = 1,
        )
        Text(
            text = label,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            color = secondaryColor,
            maxLines = 1,
        )
    }
}

/** 详情页互动行右侧 `•••` 弹出的更多操作面板。 */
@Composable
private fun VideoDetailMoreSheet(
    bvid: String,
    title: String,
    creatorName: String,
    creatorId: Long,
    hasMultiStaff: Boolean,
    blockedAuthorMid: Long?,
    isFavorite: Boolean,
    favoriteCategory: String,
    pagesCount: Int,
    onOpenDescription: () -> Unit,
    onOpenAuthor: () -> Unit,
    onFavoriteClick: () -> Unit,
    onShare: () -> Unit,
    onOpenPlaybackQueue: () -> Unit,
    onOpenAllPages: () -> Unit,
    onOpenSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val sheetBg = if (isDark) VideoDetailBackgroundDark else VideoDetailBackgroundLight
    val canOpenAuthor = hasMultiStaff || (creatorId > 0L && creatorId != blockedAuthorMid)

    SmdafBottomSheet(onDismissRequest = onDismiss, containerColor = sheetBg) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, bottom = 28.dp),
        ) {
            if (title.isNotBlank()) {
                FadingTitle(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                )
                Spacer(Modifier.height(8.dp))
                HorizontalDivider(
                    thickness = 0.5.dp,
                    color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
                )
                Spacer(Modifier.height(6.dp))
            }

            DetailMoreSheetRow(
                icon = SmdafIcons.Comment,
                label = "视频简介与详情",
                onClick = onOpenDescription,
            )

            if (canOpenAuthor) {
                DetailMoreSheetRow(
                    icon = SmdafIcons.Profile,
                    label = when {
                        hasMultiStaff -> "查看创作团队"
                        creatorName.isNotBlank() -> "前往 $creatorName 的主页"
                        else -> "前往 UP 主主页"
                    },
                    onClick = onOpenAuthor,
                )
            }

            DetailMoreSheetRow(
                icon = if (isFavorite) SmdafIcons.StarFilled else SmdafIcons.StarOutline,
                label = when {
                    !isFavorite -> "收藏到收藏夹"
                    favoriteCategory.isNotBlank() -> "已收藏（$favoriteCategory）· 管理收藏夹"
                    else -> "已收藏 · 管理收藏夹"
                },
                highlighted = isFavorite,
                onClick = onFavoriteClick,
            )

            DetailMoreSheetRow(
                icon = SmdafIcons.ShareOutline,
                label = "分享视频",
                onClick = onShare,
            )

            DetailMoreSheetRow(
                icon = SmdafIcons.ListVideo,
                label = "播放队列",
                onClick = onOpenPlaybackQueue,
            )

            if (pagesCount > 1) {
                DetailMoreSheetRow(
                    icon = SmdafIcons.Layers,
                    label = "分集选集（共 ${pagesCount}P）",
                    onClick = onOpenAllPages,
                )
            }

            DetailMoreSheetRow(
                icon = SmdafIcons.Copy,
                label = "复制 BV 号（$bvid）",
                onClick = {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    clipboard?.setPrimaryClip(ClipData.newPlainText("BV号", bvid))
                    Toast.makeText(context, "已复制 $bvid", Toast.LENGTH_SHORT).show()
                    onDismiss()
                },
            )

            DetailMoreSheetRow(
                icon = SmdafIcons.Copy,
                label = "复制视频链接",
                onClick = {
                    val url = "https://www.bilibili.com/video/$bvid"
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    clipboard?.setPrimaryClip(ClipData.newPlainText("视频链接", url))
                    Toast.makeText(context, "已复制视频链接", Toast.LENGTH_SHORT).show()
                    onDismiss()
                },
            )

            DetailMoreSheetRow(
                icon = SmdafIcons.Settings,
                label = "播放与全局设置",
                onClick = onOpenSettings,
            )
        }
    }
}

@Composable
private fun DetailMoreSheetRow(
    icon: ImageVector,
    label: String,
    highlighted: Boolean = false,
    onClick: () -> Unit,
) {
    val tint = if (highlighted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(20.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = if (highlighted) FontWeight.Medium else FontWeight.Normal,
            color = tint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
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

/** 视频详情未带预填数据时的首屏骨架（对齐单排创作者+互动与相关推荐横幅布局）。 */
@Composable
private fun VideoDetailLoadingSkeleton(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = 12.dp,
                    end = 12.dp,
                    top = VIDEO_DETAIL_HEADER_TOP_PADDING,
                    bottom = 2.dp,
                ),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SmdafShimmerBox(
                shape = RoundedCornerShape(4.dp),
                modifier = Modifier.fillMaxWidth(0.84f).height(20.dp),
            )
            SmdafShimmerBox(
                shape = RoundedCornerShape(4.dp),
                modifier = Modifier.fillMaxWidth(0.58f).height(13.dp),
            )
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                SmdafShimmerBox(shape = CircleShape, modifier = Modifier.size(36.dp))
                SmdafShimmerBox(shape = CircleShape, modifier = Modifier.width(62.dp).height(32.dp))
                Spacer(Modifier.weight(1f))
                repeat(5) {
                    SmdafShimmerBox(shape = CircleShape, modifier = Modifier.size(24.dp))
                }
            }
        }
        SmdafShimmerBox(
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp)
                .height(62.dp),
        )
    }
}
