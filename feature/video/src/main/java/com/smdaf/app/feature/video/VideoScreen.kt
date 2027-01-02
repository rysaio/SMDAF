package com.smdaf.app.feature.video

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.gestures.verticalDrag
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.zIndex
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.boundsInRoot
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
import androidx.compose.ui.util.lerp
import androidx.core.net.toUri
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smdaf.app.domain.LocalDiscoverFeedback
import com.smdaf.app.domain.PlaybackPlaylist
import com.smdaf.app.domain.PlaylistItem
import com.smdaf.app.domain.PlaylistSourceType
import com.smdaf.app.domain.VideoTransitionStyle
import com.smdaf.app.domain.VideoPage
import com.smdaf.app.domain.VideoStaffMember
import com.smdaf.app.feature.video.player.ActivePlaybackHost
import com.smdaf.app.feature.video.player.NativeVideoPlayer
import com.smdaf.app.feature.video.player.PlaybackRuntime
import com.smdaf.app.feature.video.player.resolveVideoPortraitState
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
import com.smdaf.app.ui.theme.VideoDetailCardBorderDark
import com.smdaf.app.ui.theme.VideoDetailCardBorderLight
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
import com.smdaf.app.ui.theme.clampedControlSp
import com.smdaf.app.ui.theme.fixedControlSp
import com.smdaf.app.ui.designsystem.withStrokeWidth
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

internal val VIDEO_DETAIL_HEADER_TOP_PADDING = 12.dp
internal val VIDEO_DETAIL_TITLE_FONT_SIZE = 20.5.sp
internal val VIDEO_DETAIL_TITLE_LINE_HEIGHT = 26.5.sp
// 标题字体家族固定：中文使用系统 CJK 字体 Bold + 克制微收字距；英文/数字保持 Barlow Semi Condensed SemiBold 原生字距。
internal val VIDEO_DETAIL_TITLE_FONT_WEIGHT = FontWeight.Bold
internal val VIDEO_DETAIL_TITLE_LETTER_SPACING = (-0.1).sp
internal val VIDEO_DETAIL_TITLE_LATIN_FONT_SIZE = 21.sp
internal val VIDEO_DETAIL_TITLE_LATIN_FONT_WEIGHT = FontWeight.SemiBold
internal val VIDEO_DETAIL_TITLE_LATIN_LETTER_SPACING = 0.sp
internal val VIDEO_DETAIL_META_FONT_SIZE = 13.5.sp
internal val VIDEO_DETAIL_META_LINE_HEIGHT = 18.sp
internal val VIDEO_DETAIL_DESCRIPTION_FONT_SIZE = 14.5.sp
internal val VIDEO_DETAIL_DESCRIPTION_LINE_HEIGHT = 21.5.sp
internal val VIDEO_DETAIL_RELATED_TOP_SPACING = 12.dp
internal val VIDEO_DETAIL_ACTION_HEIGHT = 40.dp
/** 详情区线性图标描边（24 视口单位）：兼顾清晰度与克制感，避免过粗抢标题重心。 */
internal const val VIDEO_DETAIL_ICON_STROKE = 2.05f
/** 赞/踩/收藏/分享/更多单排紧凑线框互动图标尺寸（对齐 YouTube 样式）。 */
internal val VIDEO_DETAIL_ACTION_ICON_SIZE = 24.dp
internal val VIDEO_DETAIL_ACTION_BUTTON_WIDTH = 40.dp
internal val VIDEO_DETAIL_ACTION_LABEL_FONT_SIZE = 13.sp
internal val VIDEO_DETAIL_ACTION_LABEL_LINE_HEIGHT = 17.sp
/** 单行主标题折叠时的右侧渐隐宽度（对齐参考图无箭头全宽标题的柔和淡出）。 */
internal val VIDEO_DETAIL_TITLE_FADE_WIDTH = 36.dp

/** 判定退出视频页时是否应保留底栏 MiniPlayer 续播：仅在开关开启且当前视频处于播放/就绪态时保留。 */
fun shouldKeepMiniPlayerOnExit(
    miniPlayerEnabled: Boolean,
    isActivelyPlaying: Boolean,
): Boolean = miniPlayerEnabled && isActivelyPlaying

/**
 * 判定播放宿主实际已装载的分 P `loadedCid` 是否应同步回详情页选中态：
 * 仅在当前详情未处于手动切 P 加载中、且宿主确实已切换到同视频有效分 P 时返回目标 `cid`。
 */
internal fun resolveExternalSyncedCid(
    videoBvid: String,
    snapshotBvid: String,
    snapshotLoadedCid: Long,
    pageSwitching: Boolean,
    pages: List<VideoPage>,
): Long? {
    if (pageSwitching || snapshotLoadedCid <= 0L || pages.size <= 1) return null
    if (snapshotBvid != videoBvid) return null
    return snapshotLoadedCid.takeIf { cid -> pages.any { it.cid == cid } }
}

@OptIn(ExperimentalLayoutApi::class)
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
    onOpenSearch: (String) -> Unit = {},
    onSwitchVideo: (String, String, Boolean) -> Unit = { _, _, _ -> },
    onOpenVideo: (String, String) -> Unit = { id, cover -> onSwitchVideo(id, cover, false) },
    onOpenPlaylist: ((PlaybackPlaylist, Int, Boolean) -> Unit)? = null,
    onSelectQueueItem: ((PlaylistItem, Boolean) -> Unit)? = null,
    onDownloadKeyChanged: (String?) -> Unit = {},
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
    var detailContainerHeightPx by remember(viewModel) { mutableIntStateOf(0) }
    var collapsedHeaderHeightPx by remember(viewModel) { mutableStateOf<Int?>(null) }
    var descriptionMorphProgress by remember(viewModel) { mutableFloatStateOf(0f) }
    val morphAnchors = remember(viewModel) { VideoDetailMorphAnchors() }
    var playStartSignal by remember(viewModel) { mutableIntStateOf(0) }
    val fullscreen = fullscreenPortrait != null
    // 横屏全屏由外层根级 FullscreenPlayerSession 托管；竖屏全屏/下拉隐藏详情在当前页内无缝连续承接，支持随时上滑拉回详情
    val delegatedFullscreenActive = externallyManagedFullscreen && fullscreenMode == PlayerFullscreenMode.LANDSCAPE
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
        descriptionMorphProgress = 0f
    }
    LaunchedEffect(state.animatedDescriptionExpand) {
        if (!state.animatedDescriptionExpand) {
            descriptionMorphProgress = 0f
        }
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
    val portraitCollapse = rememberPortraitCollapseController(
        key = viewModel,
        fullscreenPortrait = fullscreenPortrait,
        onEnterPortraitFullscreen = { enterFullscreenAction(true) },
        onExitPortraitFullscreen = exitFullscreenAction,
        onBeforeCollapse = dismissDetailSheets,
    )
    val immediateExitFullscreen: () -> Unit = {
        portraitCollapse.snapExpanded()
        exitFullscreenAction()
    }
    val latestExitFullscreen by rememberUpdatedState(immediateExitFullscreen)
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

    val hostSnapshot = activePlayback?.snapshot?.collectAsStateWithLifecycle()?.value
    val isPortraitVideo = resolveVideoPortraitState(
        snapshot = hostSnapshot,
        targetBvid = viewModel.videoBvid,
        source = matchedPlaybackSource,
    )
    val activeMediaKey = state.downloadKey?.takeIf { it.isNotBlank() } ?: viewModel.videoBvid
    val isCurrentVideoPlaying = hostSnapshot != null &&
        hostSnapshot.activeMediaKey == activeMediaKey &&
        hostSnapshot.isPlaying
    val hasDetailPages = activePages.size > 1
    val latestOnDownloadKeyChanged by rememberUpdatedState(onDownloadKeyChanged)
    LaunchedEffect(
        isTopRoute,
        blockedByMiniPlayer,
        deferPlaybackTakeover,
        state.downloadKey,
        hostSnapshot?.bvid,
        hostSnapshot?.downloadKey,
    ) {
        if (!isTopRoute || blockedByMiniPlayer || deferPlaybackTakeover) return@LaunchedEffect
        val pendingSync = hostSnapshot != null &&
            activePlayback.hasPendingRouteSyncFor(hostSnapshot.bvid, hostSnapshot.downloadKey)
        if (pendingSync) return@LaunchedEffect
        latestOnDownloadKeyChanged(state.downloadKey)
    }
    if (hostSnapshot != null) {
        LaunchedEffect(
            hostSnapshot.bvid,
            hostSnapshot.loadedCid,
            hostSnapshot.downloadKey,
            viewModel.videoBvid,
            hasDetailPages,
            isTopRoute,
            blockedByMiniPlayer,
            deferPlaybackTakeover,
        ) {
            if (!isTopRoute || blockedByMiniPlayer || deferPlaybackTakeover) return@LaunchedEffect
            if (activePlayback.hasPendingRouteSyncFor(hostSnapshot.bvid, hostSnapshot.downloadKey)) {
                return@LaunchedEffect
            }
            val targetCid = resolveExternalSyncedCid(
                videoBvid = viewModel.videoBvid,
                snapshotBvid = hostSnapshot.bvid,
                snapshotLoadedCid = hostSnapshot.loadedCid,
                pageSwitching = viewModel.state.value.pageSwitching,
                pages = viewModel.state.value.detail?.pages.orEmpty(),
            )
            if (targetCid != null) {
                viewModel.syncExternalCid(targetCid, externalDownloadKey = hostSnapshot.downloadKey)
            }
        }
    }
    val handleSelectPage: (VideoPage) -> Unit = { page ->
        val pageMediaKey = state.downloadKey?.takeIf { it.isNotBlank() } ?: viewModel.videoBvid
        val local = state.activePlaylist?.currentItem()?.takeIf { it.bvid == viewModel.videoBvid }
        val part = local?.downloadParts?.firstOrNull { it.partId == page.cid }
        if (local != null && part != null && part.key != pageMediaKey && onSelectQueueItem != null) {
            onSelectQueueItem(local.selectPart(part), true)
        } else if (page.cid == activeCid && activePlayback?.ownsSource(viewModel.videoBvid, page.cid, state.downloadKey) == true) {
            if (activePlayback.isAtEnd(pageMediaKey)) {
                activePlayback.replayCurrent(pageMediaKey)
            }
        } else {
            viewModel.selectPage(page.cid)
            if (activePlayback?.hasStartedVideo(pageMediaKey) != true) {
                playStartSignal += 1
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
        state.downloadKey,
    ) {
        if (isTopRoute && activePlayback != null && !blockedByMiniPlayer && !deferPlaybackTakeover) {
            val confirmedCid = if (!state.pageSwitching &&
                (!activePlayback.ownsSource(activeMediaKey) || activePlayback.ownsSource(viewModel.videoBvid, activeCid, state.downloadKey))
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
                downloadKey = state.downloadKey,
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

    BackHandler(enabled = isTopRoute && !fullscreen && !portraitCollapse.isActive, onBack = onBack)
    BackHandler(
        enabled = isTopRoute && !delegatedFullscreenActive && ((localUiFullscreen && fullscreenPortrait == true) || portraitCollapse.isActive),
        onBack = { portraitCollapse.settle(false) },
    )
    if (!externallyManagedFullscreen) {
        PlayerFullscreen(localFullscreenPortrait) {
            if (localFullscreenPortrait == true) portraitCollapse.settle(false) else localFullscreenPortrait = null
        }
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

    val currentItemKey = state.downloadKey?.takeIf { it.isNotBlank() } ?: viewModel.videoBvid
    val displayedCollection = remember(
        state.detail?.bvid,
        state.detail?.ugcSeason,
        state.activePlaylist,
        state.activeNativeCollection,
        collectionReverseOverride,
    ) {
        viewModel.resolveDisplayedCollection(collectionReverseOverride)
    }
    val isLocalDownloadsQueue = displayedCollection?.sourceType == PlaylistSourceType.LOCAL_DOWNLOADS
    LaunchedEffect(displayedCollection?.currentItem()?.downloadKey) {
        if (displayedCollection?.currentItem()?.hasDownloadParts == true) playlistExpanded = true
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
            val activeItemKey = currentState.downloadKey?.takeIf { it.isNotBlank() } ?: viewModel.videoBvid
            if (item.itemKey != activeItemKey) {
                val wasPreviousPlaying = activePlayback?.isActivelyPlaying(activeItemKey) == true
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
                val activeItemKey = viewModel.state.value.downloadKey?.takeIf { it.isNotBlank() } ?: viewModel.videoBvid
                if (result.removedItem.itemKey == activeItemKey) {
                    handleSelectQueueItem(replacement)
                } else if (activePlayback != null && activePlayback.snapshot.value.activeMediaKey == result.removedItem.itemKey) {
                    val wasPlaying = activePlayback.snapshot.value.playWhenReady
                    activePlayback.openMiniItem(replacement, autoPlay = wasPlaying)
                }
            }
        }
    }

    val handleSeekToTimestamp: (Long) -> Unit = { targetMs ->
        val host = activePlayback
        if (host != null) {
            val targetKey = state.downloadKey?.takeIf { it.isNotBlank() } ?: viewModel.videoBvid
            host.seekVideo(targetKey, targetMs, autoPlay = true)
            if (!host.hasStartedVideo(targetKey)) {
                playStartSignal += 1
            }
            Toast.makeText(context, "已跳转至 ${playerTime(targetMs)}", Toast.LENGTH_SHORT).show()
        }
    }
    val handleOpenUrl: (String) -> Unit = { rawUrl ->
        val uri = runCatching { rawUrl.toUri() }.getOrNull()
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
    val portraitPullDownEnabled = {
        isTopRoute &&
            !fullscreen &&
            portraitCollapse.progress < 0.95f &&
            !descriptionSheetVisible &&
            !playerSettingsVisible &&
            !playbackQueueVisible &&
            !pagesSheetVisible &&
            !categorySheetVisible &&
            !moreSheetVisible &&
            !relatedSheetVisible &&
            !staffSheetVisible
    }
    val activePageIndex = activePages.indexOfFirst { it.cid == activeCid }.coerceAtLeast(0)
    val activePage = activePages.getOrNull(activePageIndex)
    val fullscreenTitle = if (localUiFullscreen && activePages.size > 1 && activePage != null && activePage.part.isNotBlank()) {
        "$displayTitle · P${activePage.page} ${activePage.part}"
    } else {
        displayTitle
    }
    val fullscreenPageButtonLabel = if (localUiFullscreen && activePages.size > 1) {
        val pageNum = activePage?.page ?: (activePageIndex + 1)
        "P$pageNum/${activePages.size}"
    } else {
        null
    }
    VideoTransitionHost(
        bvid = viewModel.videoBvid,
        launchRect = transitionSeed.launchRect,
        isFromMiniPlayer = transitionSeed.isFromMiniPlayer,
        preferBottomReveal = transitionSeed.preferBottomReveal,
        transitionStyle = videoTransitionStyle,
        skipExpandAnimation = transitionSeed.skipExpandAnimation || fullscreenPortrait == true,
        bottomBarRestoredVisible = closeTarget?.aboveBottomBar == true,
        portraitFullscreen = localUiFullscreen && fullscreenPortrait == true,
        portraitCollapseActive = portraitCollapse.isActive,
        readPortraitCollapseProgress = { portraitCollapse.progress },
        isPortraitVideo = isPortraitVideo,
        onDetailTravelPxChanged = { portraitCollapse.detailTravelPx = it },
        onExpandSettled = onExpandSettled,
        onCloseComplete = { latestOnFolded() },
        contentController = { overlayController ->
            LaunchedEffect(closeTarget) {
                if (closeTarget != null) overlayController.close(closeTarget.toMiniPlayer)
            }
        },
        fullscreen = localUiFullscreen,
        videoCanvas = { canvasModifier, folding, revealReady, surfaceReady, useTextureSurface, blockStageTouches ->
            val playerSettingsCallbacks = remember(viewModel, activePlayback, onOpenSettings) {
                PlayerSettingsCallbacks(
                    onAspectModeChange = { mode ->
                        viewModel.setAspectMode(mode)
                        activePlayback?.selectVideoAspectMode(viewModel.videoBvid, mode)
                    },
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
                onBack = {
                    when {
                        (localUiFullscreen && fullscreenPortrait == true) || portraitCollapse.isActive -> portraitCollapse.settle(false)
                        fullscreen -> exitFullscreenAction()
                        else -> onBack()
                    }
                },
                fullscreen = localUiFullscreen,
                fullscreenPortrait = localUiFullscreen && fullscreenPortrait == true,
                fullscreenExitNonce = fullscreenExitNonce,
                portraitTransitioning = portraitCollapse.isTransitioning,
                onVerticalSwipeUpStart = { portraitCollapse.startDrag() },
                onVerticalSwipeUpDelta = portraitCollapse::dragBy,
                onVerticalSwipeUpEnd = { portraitCollapse.finishDrag(it, fromCollapsed = true) },
                onVerticalSwipeUpCancel = { portraitCollapse.finishDrag(0f, fromCollapsed = true) },
                onToggleFullscreen = { portrait ->
                    when {
                        localUiFullscreen && fullscreenPortrait == true -> portraitCollapse.settle(false)
                        fullscreen -> exitFullscreenAction()
                        portrait -> portraitCollapse.settle(true)
                        else -> enterFullscreenAction(false)
                    }
                },
                onFullscreenButtonClick = { videoIsPortrait ->
                    when {
                        localUiFullscreen && fullscreenPortrait == true ->
                            if (videoIsPortrait) portraitCollapse.settle(false) else enterFullscreenAction(false)
                        fullscreen -> exitFullscreenAction()
                        videoIsPortrait -> portraitCollapse.settle(true)
                        else -> enterFullscreenAction(false)
                    }
                },
                pageButtonLabel = fullscreenPageButtonLabel,
                onOpenPages = {
                    playerSettingsVisible = false
                    playbackQueueVisible = false
                    pagesSheetVisible = true
                },
                videoBvid = viewModel.videoBvid,
                videoTitle = fullscreenTitle,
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
                downloadKey = state.downloadKey,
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
                frameInterpolationEnabled = state.frameInterpolationEnabled,
                playStartSignal = playStartSignal,
                playerSettingsVisible = playerSettingsVisible,
                onPlayerSettingsVisibleChange = { visible ->
                    if (visible) {
                        playbackQueueVisible = false
                        pagesSheetVisible = false
                    }
                    playerSettingsVisible = visible
                },
                externalPanelVisible = playbackQueueVisible || pagesSheetVisible,
                onOpenPlaybackQueue = {
                    playerSettingsVisible = false
                    pagesSheetVisible = false
                    playbackQueueVisible = true
                },
                fullscreenSidebarOverlay = {
                    val queueState by viewModel.state.collectAsStateWithLifecycle()
                    PlaybackQueueSidebar(
                        visible = playbackQueueVisible,
                        playlist = queueState.activePlaylist,
                        currentItemKey = queueState.downloadKey?.takeIf { it.isNotBlank() } ?: viewModel.videoBvid,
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
                    val queue = state.activePlaylist
                    val playlist = queue?.playbackOrder()
                    val next = playlist?.nextIndex(wrapAround = state.playerListLoop)
                    if (!state.playerSingleLoop && playlist != null && next != null) {
                        val autoPlayNext = state.playerListLoop ||
                            playlist.sourceType == PlaylistSourceType.LOCAL_DOWNLOADS ||
                            playlist.sourceType.isNativeCollectionOrSeries ||
                            state.autoPlayOnOpen
                        if (onOpenPlaylist != null) {
                            val target = playlist.orderedItems()[next]
                            val selected = queue.jumpTo(target.itemKey)
                            onOpenPlaylist(selected, selected.currentIndex, autoPlayNext)
                        } else {
                            val item = playlist.orderedItems()[next]
                            onSwitchVideo(item.bvid, item.coverUrl, autoPlayNext)
                        }
                    }
                }) else null,
                modifier = canvasModifier,
            )
        },
        detailContent = { detailModifier, interactive ->
            val staffMembers = state.detail?.staff.orEmpty()
            val hasMultiStaff = staffMembers.size > 1
            Box(
                modifier = detailModifier
                    .onSizeChanged { detailContainerHeightPx = it.height }
                    .onGloballyPositioned { coords ->
                        if (coords.isAttached) {
                            val origin = coords.positionInRoot()
                            detailTopPx = origin.y.roundToInt()
                            morphAnchors.detailOriginInRoot = origin
                        }
                    }
                    .windowInsetsPadding(
                        WindowInsets.systemBarsIgnoringVisibility.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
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
                            nativeCollection = displayedCollection,
                            currentItemKey = currentItemKey,
                            playlistExpanded = playlistExpanded,
                            scroll = detailScroll,
                            blockedAuthorMid = blockedAuthorMid,
                            morphAnchors = morphAnchors,
                            descriptionMorphProgress = descriptionMorphProgress,
                            detailContainerHeightPx = detailContainerHeightPx,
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
                                if (isLocalDownloadsQueue) {
                                    viewModel.togglePlaylistReverse()
                                } else {
                                    val currentReverse = displayedCollection?.reverseOrder ?: true
                                    collectionReverseOverride = !currentReverse
                                }
                            },
                            onPlayCollectionInCurrentOrder = {
                                if (isLocalDownloadsQueue) {
                                    if (activePlayback?.hasStartedVideo(currentItemKey) != true) {
                                        playStartSignal += 1
                                    }
                                    playlistExpanded = false
                                    return@YouTubeVideoDetailFeed
                                }
                                val collection = displayedCollection ?: return@YouTubeVideoDetailFeed
                                viewModel.activateNativeCollection(collection)
                                if (activePlayback?.hasStartedVideo(viewModel.videoBvid) != true) {
                                    playStartSignal += 1
                                }
                                val orderLabel = if (collection.reverseOrder) "倒序" else "正序"
                                Toast.makeText(context, "已按${orderLabel}顺序播放", Toast.LENGTH_SHORT).show()
                                playlistExpanded = false
                            },
                            onSelectPlaylistItem = { item ->
                                if (isLocalDownloadsQueue) {
                                    playlistExpanded = false
                                    if (item.itemKey != currentItemKey) {
                                        handleSelectQueueItem(item)
                                    }
                                    return@YouTubeVideoDetailFeed
                                }
                                val collection = displayedCollection ?: return@YouTubeVideoDetailFeed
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
                            isPagePlaying = isCurrentVideoPlaying,
                            onSelectPage = handleSelectPage,
                            onOpenAllPages = { pagesSheetVisible = true },
                            canPullDownDetail = { interactive && portraitPullDownEnabled() },
                            onPullDownDetailStart = { portraitCollapse.startDrag(clearSheets = true) },
                            onPullDownDetailDelta = portraitCollapse::dragBy,
                            onPullDownDetailEnd = { portraitCollapse.finishDrag(it, fromCollapsed = false) },
                            onPullDownDetailCancel = { portraitCollapse.finishDrag(0f, fromCollapsed = false) },
                        )

                        if (!fullscreen) {
                            val descriptionData = VideoDescriptionDisplayData(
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
                                tags = state.detail?.tagNames.orEmpty(),
                            )
                            val handleOpenDescriptionAuthor = {
                                descriptionSheetVisible = false
                                if (hasMultiStaff) {
                                    staffSheetVisible = true
                                } else if (displayCreatorId > 0L && displayCreatorId != blockedAuthorMid) {
                                    onOpenAuthor(displayCreatorId, displayCreatorName, displayCreatorAvatar)
                                }
                            }
                            val handleOpenTag: (String) -> Unit = { tag ->
                                val query = tag.trim()
                                if (query.isNotEmpty()) {
                                    descriptionSheetVisible = false
                                    onOpenSearch(query)
                                }
                            }
                            if (state.animatedDescriptionExpand) {
                                VideoDescriptionMorphOverlay(
                                    visible = descriptionSheetVisible,
                                    data = descriptionData,
                                    anchors = morphAnchors,
                                    enabledBackHandler = isTopRoute,
                                    onProgressChanged = { progress -> descriptionMorphProgress = progress },
                                    onOpenAuthor = handleOpenDescriptionAuthor,
                                    onSeekToTimestamp = handleSeekToTimestamp,
                                    onOpenUrl = handleOpenUrl,
                                    onOpenTag = handleOpenTag,
                                    onDismiss = { descriptionSheetVisible = false },
                                    modifier = Modifier.fillMaxSize(),
                                )
                            } else {
                                VideoDescriptionDropSheet(
                                    visible = descriptionSheetVisible,
                                    data = descriptionData,
                                    enabledBackHandler = isTopRoute,
                                    onOpenAuthor = handleOpenDescriptionAuthor,
                                    onSeekToTimestamp = handleSeekToTimestamp,
                                    onOpenUrl = handleOpenUrl,
                                    onOpenTag = handleOpenTag,
                                    onDismiss = { descriptionSheetVisible = false },
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                        }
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
            currentItemKey = currentItemKey,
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
        val isPortraitFullscreen = localUiFullscreen && fullscreenPortrait == true
        PlayerPagesSheet(
            pages = activePages,
            currentCid = activeCid,
            darkSurface = isPortraitFullscreen,
            anchorTopPx = if (isPortraitFullscreen) null else settingsAnchorTopPx,
            heightFraction = if (isPortraitFullscreen) 0.5f else null,
            onSelectPage = handleSelectPage,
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

    if (moreSheetVisible && !fullscreen && isTopRoute) {
        VideoDetailMoreSheet(
            bvid = viewModel.videoBvid,
            title = displayTitle,
            creatorName = displayCreatorName,
            creatorId = displayCreatorId,
            hasMultiStaff = hasMultiStaff,
            blockedAuthorMid = blockedAuthorMid,
            localFeedback = state.localRecommendFeedback,
            onToggleLocalFeedback = { target ->
                viewModel.toggleLocalRecommendFeedback(target)
                moreSheetVisible = false
            },
            onOpenAuthor = {
                moreSheetVisible = false
                if (hasMultiStaff) {
                    staffSheetVisible = true
                } else if (displayCreatorId > 0L && displayCreatorId != blockedAuthorMid) {
                    onOpenAuthor(displayCreatorId, displayCreatorName, displayCreatorAvatar)
                }
            },
            onOpenPlaybackQueue = {
                moreSheetVisible = false
                playbackQueueVisible = true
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
    currentItemKey: String,
    playlistExpanded: Boolean,
    scroll: LazyListState,
    blockedAuthorMid: Long?,
    morphAnchors: VideoDetailMorphAnchors,
    descriptionMorphProgress: Float,
    detailContainerHeightPx: Int,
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
    isPagePlaying: Boolean = false,
    onSelectPage: (VideoPage) -> Unit = {},
    onOpenAllPages: () -> Unit = {},
    canPullDownDetail: () -> Boolean = { false },
    onPullDownDetailStart: () -> Unit = {},
    onPullDownDetailDelta: (Float) -> Unit = {},
    onPullDownDetailEnd: (Float) -> Unit = {},
    onPullDownDetailCancel: () -> Unit = {},
) {
    val activeNativeCollection = nativeCollection?.takeIf { it.orderedItems().isNotEmpty() }
    val bannerPushModifier = if (descriptionMorphProgress > 0.001f) {
        val pushY = computeBannerPushTranslationY(descriptionMorphProgress, detailContainerHeightPx.toFloat())
        val pushAlpha = computeBannerPushAlpha(descriptionMorphProgress)
        Modifier.graphicsLayer {
            translationY = pushY
            alpha = pushAlpha
        }
    } else {
        Modifier
    }
    val detailHeaderSlot: @Composable (
        canPullDown: () -> Boolean,
        consumePrePullDownDelta: (Float) -> Float,
    ) -> Unit = { canPullDown, consumePrePullDown ->
        DetailHeaderPullDownBox(
            enabled = canPullDown,
            consumePrePullDownDelta = consumePrePullDown,
            onPullDownStart = onPullDownDetailStart,
            onPullDownDelta = onPullDownDetailDelta,
            onPullDownEnd = onPullDownDetailEnd,
            onPullDownCancel = onPullDownDetailCancel,
        ) {
            VideoDetailHeaderBlock(
                state = state,
                displayTitle = displayTitle,
                displayCreatorName = displayCreatorName,
                displayCreatorId = displayCreatorId,
                displayCreatorAvatar = displayCreatorAvatar,
                displayPublishedAt = displayPublishedAt,
                displayViewCount = displayViewCount,
                blockedAuthorMid = blockedAuthorMid,
                morphAnchors = morphAnchors,
                descriptionMorphProgress = descriptionMorphProgress,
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
    }

    if (!state.commentsEnabled) {
        SmdafVerticalFeedList(
            state = scroll,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(FEED_CARD_SPACING),
            blockHorizontalDragClick = true,
        ) {
            item(key = "yt-detail-header", contentType = "detail-header") {
                detailHeaderSlot(
                    {
                        canPullDownDetail() &&
                            scroll.firstVisibleItemIndex == 0 &&
                            scroll.firstVisibleItemScrollOffset == 0
                    },
                    { 0f },
                )
            }
            if (pages.size > 1) {
                item(key = "video-pages-strip", contentType = "video-pages") {
                    Box(modifier = bannerPushModifier) {
                        VideoPagesStrip(pages, activeCid, isPagePlaying, onSelectPage, onOpenAllPages)
                    }
                }
            }
            if (activeNativeCollection != null) {
                item(key = "intro-playlist", contentType = "playlist") {
                    VideoPlaylistCard(
                        playlist = activeNativeCollection,
                        currentItemKey = currentItemKey,
                        expanded = playlistExpanded,
                        onToggleExpanded = onTogglePlaylistExpanded,
                        onSelectItem = onSelectPlaylistItem,
                        onToggleReverse = onTogglePlaylistReverse,
                        onPlayInCurrentOrder = onPlayCollectionInCurrentOrder,
                        modifier = bannerPushModifier,
                    )
                }
            }
            item(key = "related-recommendations-banner", contentType = "related-banner") {
                RelatedRecommendationsBanner(
                    onClick = onOpenRelatedSheet,
                    modifier = bannerPushModifier,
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
                detailHeaderSlot(canPullDownDetail, ::consumeHeaderDelta)
                if (pages.size > 1) {
                    Box(modifier = bannerPushModifier) {
                        VideoPagesStrip(pages, activeCid, isPagePlaying, onSelectPage, onOpenAllPages)
                    }
                }
                if (activeNativeCollection != null) {
                    VideoPlaylistCard(
                        playlist = activeNativeCollection,
                        currentItemKey = currentItemKey,
                        expanded = playlistExpanded,
                        onToggleExpanded = onTogglePlaylistExpanded,
                        onSelectItem = onSelectPlaylistItem,
                        onToggleReverse = onTogglePlaylistReverse,
                        onPlayInCurrentOrder = onPlayCollectionInCurrentOrder,
                        modifier = bannerPushModifier,
                    )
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
            modifier = Modifier
                .then(bannerPushModifier)
                .scrollable(headerDragScrollState, Orientation.Vertical),
        )

        SlideTabPager(
            pagerState = pagerState,
            onPageSettled = { page ->
                if (page == 1) viewModel.openComments() else viewModel.leaveComments()
            },
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .then(bannerPushModifier),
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
private fun DetailHeaderPullDownBox(
    enabled: () -> Boolean,
    consumePrePullDownDelta: (Float) -> Float,
    onPullDownStart: () -> Unit,
    onPullDownDelta: (Float) -> Unit,
    onPullDownEnd: (Float) -> Unit,
    onPullDownCancel: () -> Unit,
    content: @Composable () -> Unit,
) {
    val latestEnabled by rememberUpdatedState(enabled)
    val latestPreConsume by rememberUpdatedState(consumePrePullDownDelta)
    val latestOnStart by rememberUpdatedState(onPullDownStart)
    val latestOnDelta by rememberUpdatedState(onPullDownDelta)
    val latestOnEnd by rememberUpdatedState(onPullDownEnd)
    val latestOnCancel by rememberUpdatedState(onPullDownCancel)
    var headerCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }

    Box(
        Modifier
            .fillMaxWidth()
            .onGloballyPositioned { headerCoords = it }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (!latestEnabled()) return@awaitEachGesture
                    var initialDy = 0f
                    val start = awaitTouchSlopOrCancellation(down.id) { change, _ ->
                        val d = change.position - down.position
                        if (latestEnabled() && d.y > 0f && d.y > abs(d.x) * 1.15f) {
                            initialDy = d.y
                            change.consume()
                        }
                    } ?: return@awaitEachGesture
                    if (initialDy <= 0f || !latestEnabled()) return@awaitEachGesture

                    fun rootY(p: Offset) = headerCoords?.takeIf { it.isAttached }?.localToRoot(p)?.y ?: p.y
                    var prevY = rootY(start.position)
                    val tracker = VelocityTracker().apply {
                        addPosition(down.uptimeMillis, Offset(0f, rootY(down.position)))
                        addPosition(start.uptimeMillis, Offset(0f, prevY))
                    }
                    var pullStarted = false
                    var settled = false
                    fun feed(dy: Float) {
                        if (!pullStarted) {
                            val rem = dy - if (dy > 0f) latestPreConsume(dy) else 0f
                            if (rem > 0.5f) {
                                pullStarted = true
                                latestOnStart()
                                latestOnDelta(rem)
                            }
                        } else {
                            latestOnDelta(dy)
                        }
                    }
                    try {
                        feed(initialDy)
                        val finished = verticalDrag(start.id) { c ->
                            val y = rootY(c.position)
                            val dy = y - prevY
                            prevY = y
                            tracker.addPosition(c.uptimeMillis, Offset(0f, y))
                            c.consume()
                            if (dy != 0f) feed(dy)
                        }
                        settled = true
                        if (pullStarted) if (finished) latestOnEnd(tracker.calculateVelocity().y) else latestOnCancel()
                    } finally {
                        if (pullStarted && !settled) latestOnCancel()
                    }
                }
            },
    ) { content() }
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
    morphAnchors: VideoDetailMorphAnchors,
    descriptionMorphProgress: Float,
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
    val titleTextColor = videoDetailTitleColor()
    val secondaryTextColor = videoDetailSecondaryContentColor()
    val staffMembers = state.detail?.staff.orEmpty()
    val hasMultiStaff = staffMembers.size > 1
    val morphActive = descriptionMorphProgress > 0.001f
    val heroAlpha = if (morphActive) 0f else 1f
    val chromeAlpha = if (morphActive) computeCollapsedChromeAlpha(descriptionMorphProgress) else 1f
    val chromeScale = if (morphActive) lerp(1f, 0.94f, descriptionMorphProgress.coerceIn(0f, 1f)) else 1f
    val chromeOffsetPx = with(LocalDensity.current) { 10.dp.toPx() } * descriptionMorphProgress.coerceIn(0f, 1f)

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
        // 1. 全宽单行渐隐主标题 + 紧凑元信息（@UP主名  观看次数  时间  更多），点击向下展开简介面板（无触控高亮）
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onOpenDescription,
                ),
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
                modifier = Modifier
                    .fillMaxWidth()
                    .onGloballyPositioned { coords ->
                        if (coords.isAttached) morphAnchors.collapsedTitleRect = coords.boundsInRoot()
                    }
                    .graphicsLayer { alpha = heroAlpha },
            )
            Spacer(Modifier.height(5.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (displayCreatorName.isNotBlank()) {
                    Text(
                        text = "@$displayCreatorName",
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontSize = VIDEO_DETAIL_META_FONT_SIZE,
                            lineHeight = VIDEO_DETAIL_META_LINE_HEIGHT,
                            fontWeight = FontWeight.Medium,
                        ),
                        color = titleTextColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .onGloballyPositioned { coords ->
                                if (coords.isAttached) morphAnchors.collapsedCreatorNameRect = coords.boundsInRoot()
                            }
                            .graphicsLayer { alpha = heroAlpha },
                    )
                }
                if (displayViewCount > 0L) {
                    Text(
                        text = "${formatViewCount(displayViewCount)}次观看",
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontSize = VIDEO_DETAIL_META_FONT_SIZE,
                            lineHeight = VIDEO_DETAIL_META_LINE_HEIGHT,
                        ),
                        color = secondaryTextColor,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .onGloballyPositioned { coords ->
                                if (coords.isAttached) morphAnchors.collapsedViewsRect = coords.boundsInRoot()
                            }
                            .graphicsLayer { alpha = heroAlpha },
                    )
                }
                if (displayPublishedAt > 0L) {
                    Text(
                        text = relativePublishedTime(displayPublishedAt),
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontSize = VIDEO_DETAIL_META_FONT_SIZE,
                            lineHeight = VIDEO_DETAIL_META_LINE_HEIGHT,
                        ),
                        color = secondaryTextColor,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .onGloballyPositioned { coords ->
                                if (coords.isAttached) morphAnchors.collapsedTimeRect = coords.boundsInRoot()
                            }
                            .graphicsLayer { alpha = heroAlpha },
                    )
                }
                Text(
                    text = "更多",
                    style = MaterialTheme.typography.bodySmall.copy(
                        fontSize = VIDEO_DETAIL_META_FONT_SIZE,
                        lineHeight = VIDEO_DETAIL_META_LINE_HEIGHT,
                        fontWeight = FontWeight.Medium,
                    ),
                    color = titleTextColor,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.graphicsLayer { alpha = chromeAlpha },
                )
            }
        }

        Spacer(Modifier.height(12.dp))

        // 2. 单排创作者与互动区：左侧头像 + 关注胶囊（或联合投稿叠放头像），右侧 4 个线框互动按键 + 三点更多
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
                    primaryAvatarAlpha = heroAlpha,
                    secondaryAvatarsAlpha = chromeAlpha,
                    onPrimaryAvatarBounds = { morphAnchors.collapsedAvatarRect = it },
                )
            } else {
                val canOpenAuthor = displayCreatorId > 0L && displayCreatorId != blockedAuthorMid
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .onGloballyPositioned { coords ->
                            if (coords.isAttached) morphAnchors.collapsedAvatarRect = coords.boundsInRoot()
                        }
                        .graphicsLayer { alpha = heroAlpha }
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
                    Box(
                        modifier = Modifier.graphicsLayer {
                            alpha = chromeAlpha
                            scaleX = chromeScale
                            scaleY = chromeScale
                            translationY = chromeOffsetPx
                        },
                    ) {
                        DetailFollowButton(
                            followed = state.isFollowed,
                            loading = state.followLoading,
                            onClick = onToggleFollow,
                        )
                    }
                }
            }

            Spacer(Modifier.weight(1f))

            Box(
                modifier = Modifier.graphicsLayer {
                    alpha = chromeAlpha
                    scaleX = chromeScale
                    scaleY = chromeScale
                    translationY = chromeOffsetPx
                },
            ) {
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
    primaryAvatarAlpha: Float = 1f,
    secondaryAvatarsAlpha: Float = 1f,
    onPrimaryAvatarBounds: (androidx.compose.ui.geometry.Rect) -> Unit = {},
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
                    .graphicsLayer { alpha = if (index == 0) primaryAvatarAlpha else secondaryAvatarsAlpha }
                    .background(ringColor, CircleShape)
                    .padding(STAFF_STACK_RING_WIDTH)
                    .then(
                        if (index == 0) {
                            Modifier.onGloballyPositioned { coords ->
                                if (coords.isAttached) onPrimaryAvatarBounds(coords.boundsInRoot())
                            }
                        } else {
                            Modifier
                        },
                    ),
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
private val VIDEO_PAGE_CARD_WIDTH = 142.dp
private val VIDEO_PAGE_CARD_HEIGHT = 60.dp
private val VIDEO_PAGE_CARD_SPACING = 5.dp
private val VIDEO_PAGE_MORE_WIDTH = 44.dp

/**
 * B 站官方风格多 P 横向选集条：
 * - 统一定宽高圆角卡片（至少容纳两行标题），当前播放分 P 带动态三柱音波图标并随正文自然换行（最多 2 行）；
 * - 右侧叠放带渐隐过渡的 `>` 展开入口，点击弹出全部分 P 列表。
 */
@Composable
private fun VideoPagesStrip(
    pages: List<VideoPage>,
    activeCid: Long,
    isPlaying: Boolean,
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
    val latestIsPlaying by rememberUpdatedState(isPlaying)
    val inlinePlayingIcon = remember(colors.primary) {
        mapOf(
            PAGE_PLAYING_ICON_ID to InlineTextContent(
                placeholder = Placeholder(
                    width = 10.sp,
                    height = 10.sp,
                    placeholderVerticalAlign = PlaceholderVerticalAlign.TextCenter,
                ),
            ) {
                PlayingWaveBarsIcon(
                    color = colors.primary,
                    animated = latestIsPlaying,
                )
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
            contentPadding = PaddingValues(start = 12.dp, end = VIDEO_PAGE_MORE_WIDTH),
            horizontalArrangement = Arrangement.spacedBy(VIDEO_PAGE_CARD_SPACING),
        ) {
            items(items = pages, key = { it.cid }) { page ->
                val selected = page.cid == activeCid
                val cardShape = RoundedCornerShape(6.dp)
                Surface(
                    color = if (selected) selectedBg else cardBg,
                    shape = cardShape,
                    modifier = Modifier
                        .width(VIDEO_PAGE_CARD_WIDTH)
                        .height(VIDEO_PAGE_CARD_HEIGHT)
                        .clip(cardShape)
                        .clickable { onSelectPage(page) },
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 11.dp, vertical = 6.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (selected) {
                            val selectedTitle = remember(page.part) {
                                buildAnnotatedString {
                                    appendInlineContent(PAGE_PLAYING_ICON_ID, "[playing]")
                                    append('\u00A0')
                                    append(page.part)
                                }
                            }
                            Text(
                                text = selectedTitle,
                                inlineContent = inlinePlayingIcon,
                                fontSize = 13.5.sp,
                                lineHeight = 18.sp,
                                fontWeight = FontWeight.Medium,
                                color = colors.primary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        } else {
                            Text(
                                text = page.part,
                                fontSize = 13.5.sp,
                                lineHeight = 18.sp,
                                fontWeight = FontWeight.Normal,
                                color = primaryText,
                                maxLines = 2,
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
                .width(VIDEO_PAGE_MORE_WIDTH)
                .height(VIDEO_PAGE_CARD_HEIGHT)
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

/** 三条分 P 播放音波竖杠共用同一平滑周期波形，仅按 1/3 周期等距错相循环。 */
internal fun computePlayingWaveBarFraction(phase: Float, barIndex: Int): Float {
    val shifted = (phase - barIndex / 3f) * (2.0 * PI)
    val wave = (0.5 - 0.5 * cos(shifted)).toFloat()
    return 0.28f + 0.68f * wave
}

@Composable
private fun PlayingWaveBarsIcon(
    color: Color,
    animated: Boolean,
    modifier: Modifier = Modifier,
) {
    if (animated) {
        val transition = rememberInfiniteTransition(label = "page-playing-wave")
        val phase = transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 900, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "wave-phase",
        )
        PlayingWaveBarsCanvas(
            color = color,
            bar0Fraction = { computePlayingWaveBarFraction(phase.value, 0) },
            bar1Fraction = { computePlayingWaveBarFraction(phase.value, 1) },
            bar2Fraction = { computePlayingWaveBarFraction(phase.value, 2) },
            modifier = modifier,
        )
    } else {
        PlayingWaveBarsCanvas(
            color = color,
            bar0Fraction = { 0.84f },
            bar1Fraction = { 0.62f },
            bar2Fraction = { 0.38f },
            modifier = modifier,
        )
    }
}

@Composable
private fun PlayingWaveBarsCanvas(
    color: Color,
    bar0Fraction: () -> Float,
    bar1Fraction: () -> Float,
    bar2Fraction: () -> Float,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier.fillMaxSize()) {
        val barCount = 3
        val barWidth = (size.width * 0.19f).coerceAtLeast(1.3f)
        val gap = ((size.width - barWidth * barCount) / (barCount - 1)).coerceAtLeast(1f)
        val corner = CornerRadius(barWidth / 2f, barWidth / 2f)
        val fractions = floatArrayOf(bar0Fraction(), bar1Fraction(), bar2Fraction())
        for (i in 0 until barCount) {
            val barHeight = (size.height * fractions[i].coerceIn(0.18f, 1f)).coerceAtLeast(barWidth)
            val left = i * (barWidth + gap)
            val top = size.height - barHeight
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
internal fun videoDetailCardBorderColor(): Color =
    if (MaterialTheme.colorScheme.background.luminance() < 0.5f) VideoDetailCardBorderDark else VideoDetailCardBorderLight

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
    val height = if (compact) 26.dp else 33.dp
    val minWidth = if (compact) 50.dp else 58.dp
    val horizontalPad = if (compact) 11.dp else 14.dp
    val fontSize = if (compact) fixedControlSp(11.5f) else clampedControlSp(13.5f)
    val lineHeight = if (compact) fixedControlSp(14.5f) else clampedControlSp(17f)

    Surface(
        shape = CircleShape,
        color = containerColor,
        contentColor = contentColor,
        modifier = Modifier
            .height(height)
            .defaultMinSize(minWidth = minWidth)
            .clip(CircleShape)
            .clickable(enabled = !loading, onClick = onClick),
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
 * 常规态保持干净线框，点击仅播放图标自身的缩放/倾摆/位移与颜色切换（收藏附带星点），不绘制外圈扩散圆环或默认点击波纹。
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
    val inactiveColor = videoDetailTitleColor()
    val iconTint by animateColorAsState(
        targetValue = if (selected) activeColor else inactiveColor,
        animationSpec = tween(180),
        label = "actionTint",
    )
    val popScale = remember { Animatable(1f) }
    val tiltAngle = remember { Animatable(0f) }
    val nudgeProgress = remember { Animatable(0f) }
    val burstProgress = remember { Animatable(0f) }
    var prevSelected by remember { mutableStateOf(selected) }
    var tapPulseNonce by remember { mutableIntStateOf(0) }

    LaunchedEffect(selected) {
        if (selected && !prevSelected) {
            if (sparkleBurst) {
                launch {
                    burstProgress.snapTo(0f)
                    burstProgress.animateTo(1f, tween(420, easing = FastOutSlowInEasing))
                    burstProgress.snapTo(0f)
                }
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
        if (sparkleBurst) {
            launch {
                burstProgress.snapTo(0f)
                burstProgress.animateTo(1f, tween(340, easing = FastOutSlowInEasing))
                burstProgress.snapTo(0f)
            }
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
    val interactionSource = remember { MutableInteractionSource() }

    Box(
        modifier = Modifier
            .size(width = VIDEO_DETAIL_ACTION_BUTTON_WIDTH, height = VIDEO_DETAIL_ACTION_HEIGHT)
            .clip(CircleShape)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
            ) {
                if (pulseWhenSelectedTap && (selected || nudgeRight)) {
                    tapPulseNonce += 1
                }
                onClick()
            },
        contentAlignment = Alignment.Center,
    ) {
        if (sparkleBurst) {
            Canvas(modifier = Modifier.size(VIDEO_DETAIL_ACTION_HEIGHT)) {
                val t = burstProgress.value
                if (t <= 0.001f || t >= 0.999f) return@Canvas
                val center = Offset(size.width / 2f, size.height / 2f)
                val fade = (1f - t).coerceIn(0f, 1f)
                val eased = 1f - (1f - t) * (1f - t)
                val dotDistance = 9.dp.toPx() + 8.dp.toPx() * eased
                val dotRadius = 1.8.dp.toPx() * fade
                for (i in 0 until ACTION_SPARKLE_COUNT) {
                    val angle = (-PI / 2.0) + i * (2.0 * PI / ACTION_SPARKLE_COUNT)
                    val dotCenter = Offset(
                        x = center.x + (cos(angle) * dotDistance).toFloat(),
                        y = center.y + (sin(angle) * dotDistance).toFloat(),
                    )
                    drawCircle(
                        color = activeColor,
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

/** 详情页互动行右侧 `•••` 弹出的更多操作面板。 */
@Composable
private fun VideoDetailMoreSheet(
    bvid: String,
    title: String,
    creatorName: String,
    creatorId: Long,
    hasMultiStaff: Boolean,
    blockedAuthorMid: Long?,
    localFeedback: LocalDiscoverFeedback,
    onToggleLocalFeedback: (LocalDiscoverFeedback) -> Unit,
    onOpenAuthor: () -> Unit,
    onOpenPlaybackQueue: () -> Unit,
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
                icon = if (localFeedback == LocalDiscoverFeedback.LIKE) SmdafIcons.ThumbUpFilled else SmdafIcons.ThumbUpOutline,
                label = if (localFeedback == LocalDiscoverFeedback.LIKE) "已设为多推荐此类" else "多推荐此类（本机）",
                highlighted = localFeedback == LocalDiscoverFeedback.LIKE,
                onClick = {
                    val turningOff = localFeedback == LocalDiscoverFeedback.LIKE
                    onToggleLocalFeedback(LocalDiscoverFeedback.LIKE)
                    Toast.makeText(context, if (turningOff) "已取消推荐偏好" else "已记下，后续多推荐此类", Toast.LENGTH_SHORT).show()
                },
            )

            DetailMoreSheetRow(
                icon = if (localFeedback == LocalDiscoverFeedback.DISLIKE) SmdafIcons.ThumbDownFilled else SmdafIcons.ThumbDownOutline,
                label = if (localFeedback == LocalDiscoverFeedback.DISLIKE) "已设为少推荐此类" else "少推荐此类（本机）",
                highlighted = localFeedback == LocalDiscoverFeedback.DISLIKE,
                onClick = {
                    val turningOff = localFeedback == LocalDiscoverFeedback.DISLIKE
                    onToggleLocalFeedback(LocalDiscoverFeedback.DISLIKE)
                    Toast.makeText(context, if (turningOff) "已取消推荐偏好" else "已记下，后续减少此类推荐", Toast.LENGTH_SHORT).show()
                },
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
                icon = SmdafIcons.ListVideo,
                label = "播放队列",
                onClick = onOpenPlaybackQueue,
            )

            if (title.isNotBlank()) {
                DetailMoreSheetRow(
                    icon = SmdafIcons.Copy,
                    label = "复制标题",
                    onClick = {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        clipboard?.setPrimaryClip(ClipData.newPlainText("视频标题", title))
                        Toast.makeText(context, "已复制标题", Toast.LENGTH_SHORT).show()
                        onDismiss()
                    },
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
                icon = SmdafIcons.Settings,
                label = "播放设置",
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
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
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
            fontWeight = FontWeight.Normal,
            color = tint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

internal fun buildDescriptionAnnotatedString(
    description: String,
    durationSeconds: Long,
    timestampLinkColor: Color,
    urlLinkColor: Color,
    onSeekToTimestamp: (Long) -> Unit,
    onOpenUrl: (String) -> Unit,
    tags: List<String> = emptyList(),
    onOpenTag: (String) -> Unit = {},
): AnnotatedString = buildAnnotatedString {
    val normalizedTags = normalizeVideoDescriptionTags(tags)
    val hasDescription = description.isNotBlank()
    val body = if (hasDescription && normalizedTags.isNotEmpty()) {
        description.trimEnd()
    } else if (hasDescription) {
        description
    } else {
        ""
    }
    val urlLinkStyles = TextLinkStyles(
        style = SpanStyle(
            color = urlLinkColor,
            fontWeight = FontWeight.Normal,
        ),
    )

    if (body.isNotEmpty()) {
        append(body)
        val urls = parseDescriptionUrls(body)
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
        parseDescriptionTimestamps(body, durationSeconds)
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

    if (normalizedTags.isNotEmpty()) {
        if (body.isNotEmpty()) {
            append("\n\n")
        }
        normalizedTags.forEachIndexed { index, tagName ->
            val start = length
            append('#')
            append(tagName)
            val end = length
            addLink(
                clickable = LinkAnnotation.Clickable(
                    tag = "tag_${index}_$tagName",
                    styles = urlLinkStyles,
                    linkInteractionListener = { onOpenTag(tagName) },
                ),
                start = start,
                end = end,
            )
        }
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
                .height(44.dp),
        )
    }
}
