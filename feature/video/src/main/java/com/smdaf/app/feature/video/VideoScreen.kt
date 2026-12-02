package com.smdaf.app.feature.video

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smdaf.app.domain.PlaybackPlaylist
import com.smdaf.app.domain.PlaylistItem
import com.smdaf.app.feature.video.player.ActivePlaybackHost
import com.smdaf.app.feature.video.player.NativeVideoPlayer
import com.smdaf.app.feature.video.player.PlaybackRuntime
import com.smdaf.app.feature.video.player.PlayerFullscreen
import com.smdaf.app.feature.video.player.PlayerSettingsIcon
import com.smdaf.app.feature.video.player.PlayerSettingsSheet
import com.smdaf.app.navigation.VideoTransitionSeed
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
import kotlin.math.roundToInt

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
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val isTopRoute = LocalIsTopRoute.current
    var fullscreenPortrait by remember(viewModel) { mutableStateOf<Boolean?>(null) }
    var playerSettingsVisible by remember(viewModel) { mutableStateOf(false) }
    var categorySheetVisible by remember(viewModel) { mutableStateOf(false) }
    var descriptionExpanded by remember(viewModel) { mutableStateOf(false) }
    var playlistExpanded by remember(viewModel) { mutableStateOf(false) }
    var detailTopPx by remember(viewModel) { mutableStateOf<Int?>(null) }
    var headerCardBottomPx by remember(viewModel) { mutableStateOf<Int?>(null) }
    val fullscreen = fullscreenPortrait != null
    val detailScroll = rememberFeedListState()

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
    val displayLikeCount = state.detail?.stat?.like ?: 0L

    LaunchedEffect(viewModel, isTopRoute) {
        if (isTopRoute) {
            viewModel.syncActivePlaylistForCurrentVideo()
        }
    }

    LaunchedEffect(
        activePlayback,
        isTopRoute,
        blockedByMiniPlayer,
        viewModel.videoBvid,
        displayTitle,
        displayCreatorName,
        displayCreatorId,
        displayCreatorAvatar,
        activeCoverUrl,
        displayPublishedAt,
        displayViewCount,
    ) {
        if (isTopRoute && activePlayback != null && !blockedByMiniPlayer) {
            activePlayback.updateMetadata(
                bvid = viewModel.videoBvid,
                title = displayTitle,
                creatorName = displayCreatorName,
                creatorId = displayCreatorId,
                creatorAvatar = displayCreatorAvatar,
                coverUrl = activeCoverUrl,
                publishedAtEpochSeconds = displayPublishedAt,
                viewCount = displayViewCount,
            )
        }
    }

    BackHandler(enabled = isTopRoute && !fullscreen, onBack = onBack)
    PlayerFullscreen(fullscreenPortrait) { fullscreenPortrait = null }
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

    val displayPlaylist = state.activePlaylist
        ?.takeIf { it.orderedItems().isNotEmpty() }
        ?: remember(state.detail?.bvid, state.detail?.ugcSeason) {
            viewModel.buildSeasonPlaylist()
        }

    val latestOnFolded by rememberUpdatedState(onFolded)
    VideoTransitionHost(
        bvid = viewModel.videoBvid,
        launchRect = transitionSeed.launchRect,
        isFromMiniPlayer = transitionSeed.isFromMiniPlayer,
        skipExpandAnimation = transitionSeed.skipExpandAnimation,
        bottomBarRestoredVisible = closeTarget?.aboveBottomBar == true,
        onClosingStart = {},
        onCloseComplete = { latestOnFolded() },
        contentController = { overlayController ->
            LaunchedEffect(closeTarget) {
                if (closeTarget != null) overlayController.close(closeTarget.toMiniPlayer)
            }
        },
        fullscreen = fullscreen,
        videoCanvas = { canvasModifier, folding, revealReady ->
            NativeVideoPlayer(
                source = state.playback,
                revision = state.playbackRevision,
                fallbackMessage = state.playbackError,
                onBack = { if (fullscreen) fullscreenPortrait = null else onBack() },
                fullscreen = fullscreen,
                onToggleFullscreen = { portrait -> fullscreenPortrait = if (fullscreen) null else portrait },
                videoBvid = viewModel.videoBvid,
                coverUrl = activeCoverUrl,
                coverPlaceholderKey = effectivePlaceholderKey,
                revealReady = revealReady,
                autoPlay = autoPlay,
                ownsDisplay = ownsDisplay,
                blockedByMiniPlayer = blockedByMiniPlayer,
                onRequestManualTakeover = onRequestManualTakeover,
                exitFrame = exitFrame,
                videoCid = state.detail?.cid ?: 0L,
                interactive = isTopRoute && !folding,
                minimizeOnBack = state.miniPlayerOnExit,
                singleLoop = state.playerSingleLoop,
                aspectMode = state.playerAspectMode,
                backgroundPlayback = state.backgroundPlayback,
                playerVolume = state.playerVolume,
                volumeEqualizerEnabled = state.volumeEqualizerEnabled,
                onOpenPlayerSettings = { playerSettingsVisible = true },
                isLoading = state.loading,
                onRetry = if (state.detail != null && !state.loading) viewModel::retryPlayback else null,
                playbackRuntime = playbackRuntime,
                activePlayback = activePlayback,
                resetPositionKey = viewModel.videoBvid,
                onPlaybackEnded = if (activePlayback == null) ({
                    val playlist = state.activePlaylist
                    val next = playlist?.nextIndex()
                    if (!state.playerSingleLoop && playlist != null && next != null) {
                        if (onOpenPlaylist != null) {
                            onOpenPlaylist(playlist, next, state.autoPlayPlaylistSwitch)
                        } else {
                            val item = playlist.orderedItems()[next]
                            onSwitchVideo(item.bvid, item.coverUrl, state.autoPlayPlaylistSwitch)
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
                        VideoDetailLoadingSkeleton(modifier = Modifier.fillMaxSize())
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
                            displayLikeCount = displayLikeCount,
                            displayPlaylist = displayPlaylist,
                            descriptionExpanded = descriptionExpanded,
                            playlistExpanded = playlistExpanded,
                            scroll = detailScroll,
                            blockedAuthorMid = blockedAuthorMid,
                            onHeaderCardBottomChanged = { bottomPx -> headerCardBottomPx = bottomPx },
                            onRetryDetail = viewModel::load,
                            onToggleDescriptionExpanded = { descriptionExpanded = !descriptionExpanded },
                            onToggleLike = viewModel::toggleLike,
                            onToggleFavorite = viewModel::toggleFavorite,
                            onOpenFavoriteCategories = { categorySheetVisible = true },
                            onOpenPlayerSettings = { playerSettingsVisible = true },
                            onToggleFollow = viewModel::toggleFollow,
                            onClearFollowError = viewModel::clearFollowError,
                            onOpenAuthor = onOpenAuthor,
                            onLogin = onLogin,
                            onTogglePlaylistExpanded = {
                                if (state.activePlaylist == null) {
                                    viewModel.activateSeasonPlaylist()
                                }
                                playlistExpanded = !playlistExpanded
                            },
                            onTogglePlaylistReverse = {
                                if (state.activePlaylist == null) {
                                    viewModel.activateSeasonPlaylist()
                                }
                                viewModel.togglePlaylistReverse()
                            },
                            onSelectPlaylistItem = { item ->
                                if (item.bvid == state.detail?.bvid || item.bvid == viewModel.videoBvid) {
                                    playlistExpanded = false
                                    return@YouTubeVideoDetailFeed
                                }
                                val playlist = state.activePlaylist
                                    ?: viewModel.activateSeasonPlaylist()
                                    ?: displayPlaylist
                                val targetIdx = playlist?.orderedItems()
                                    ?.indexOfFirst { it.bvid == item.bvid }
                                    ?: -1
                                val shouldAutoPlay = state.autoPlayPlaylistSwitch
                                playlistExpanded = false
                                if (playlist != null && targetIdx >= 0 && onOpenPlaylist != null) {
                                    onOpenPlaylist(playlist, targetIdx, shouldAutoPlay)
                                } else {
                                    onSwitchVideo(item.bvid, item.coverUrl, shouldAutoPlay)
                                }
                            },
                            onRetryRecommendations = viewModel::retryRecommendations,
                            onOpenRecommendedVideo = onOpenVideo,
                        )
                    }
                }
            }
        },
    )

    if (playerSettingsVisible) {
        val settingsAnchorTopPx = if (fullscreen) {
            null
        } else if (detailScroll.firstVisibleItemIndex == 0) {
            headerCardBottomPx?.coerceAtLeast(detailTopPx ?: 0) ?: detailTopPx
        } else {
            detailTopPx
        }
        PlayerSettingsSheet(
            autoPlayOnOpen = state.autoPlayOnOpen,
            miniPlayerOnExit = state.miniPlayerOnExit,
            singleLoop = state.playerSingleLoop,
            autoPlayPlaylistSwitch = state.autoPlayPlaylistSwitch,
            backgroundPlayback = state.backgroundPlayback,
            aspectMode = state.playerAspectMode,
            playerVolume = state.playerVolume,
            volumeEqualizerEnabled = state.volumeEqualizerEnabled,
            onAutoPlayOnOpenChange = viewModel::setAutoPlayOnOpen,
            onMiniPlayerOnExitChange = viewModel::setMiniPlayerOnExit,
            onSingleLoopChange = viewModel::setSingleLoop,
            onAutoPlayPlaylistSwitchChange = viewModel::setAutoPlayPlaylistSwitch,
            onBackgroundPlaybackChange = viewModel::setBackgroundPlayback,
            onAspectModeChange = viewModel::setAspectMode,
            onPlayerVolumeChange = viewModel::setPlayerVolume,
            onVolumeEqualizerEnabledChange = viewModel::setVolumeEqualizerEnabled,
            onOpenGlobalSettings = onOpenSettings,
            onDismiss = { playerSettingsVisible = false },
            anchorTopPx = settingsAnchorTopPx,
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
    displayLikeCount: Long,
    displayPlaylist: PlaybackPlaylist?,
    descriptionExpanded: Boolean,
    playlistExpanded: Boolean,
    scroll: LazyListState,
    blockedAuthorMid: Long?,
    onHeaderCardBottomChanged: (Int) -> Unit,
    onRetryDetail: () -> Unit,
    onToggleDescriptionExpanded: () -> Unit,
    onToggleLike: () -> Unit,
    onToggleFavorite: () -> Unit,
    onOpenFavoriteCategories: () -> Unit,
    onOpenPlayerSettings: () -> Unit,
    onToggleFollow: () -> Unit,
    onClearFollowError: () -> Unit,
    onOpenAuthor: (Long, String, String) -> Unit,
    onLogin: () -> Unit,
    onTogglePlaylistExpanded: () -> Unit,
    onTogglePlaylistReverse: () -> Unit,
    onSelectPlaylistItem: (PlaylistItem) -> Unit,
    onRetryRecommendations: () -> Unit,
    onOpenRecommendedVideo: (String, String) -> Unit,
) {
    SmdafVerticalFeedList(
        state = scroll,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(FEED_CARD_SPACING),
        blockHorizontalDragClick = true,
    ) {
        item(key = "yt-detail-header", contentType = "detail-header") {
            val context = LocalContext.current
            val chevronRotation by animateFloatAsState(
                targetValue = if (descriptionExpanded) 180f else 0f,
                animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
                label = "desc-chevron",
            )
            Surface(
                color = MaterialTheme.colorScheme.surface,
                shape = RoundedCornerShape(
                    topStart = 0.dp,
                    topEnd = 0.dp,
                    bottomStart = 14.dp,
                    bottomEnd = 14.dp,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .onGloballyPositioned { coords ->
                        if (coords.isAttached) {
                            onHeaderCardBottomChanged(coords.boundsInRoot().bottom.roundToInt())
                        }
                    },
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 14.dp),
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
                            Text(
                                text = displayTitle,
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = if (descriptionExpanded) Int.MAX_VALUE else 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Icon(
                                imageVector = SmdafIcons.ChevronDown,
                                contentDescription = if (descriptionExpanded) "收起简介" else "展开简介",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier
                                    .padding(top = 4.dp)
                                    .size(18.dp)
                                    .graphicsLayer { rotationZ = chevronRotation },
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        val metaSummary = buildDetailMetaLine(
                            creatorName = displayCreatorName,
                            likeCount = displayLikeCount,
                            viewCount = displayViewCount,
                            publishedAtEpochSeconds = displayPublishedAt,
                        )
                        Text(
                            text = metaSummary,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = if (descriptionExpanded) Int.MAX_VALUE else 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    AnimatedVisibility(
                        visible = descriptionExpanded,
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
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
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
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.size(13.dp),
                                    )
                                    Text(
                                        text = bvid,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            val desc = state.detail?.description?.trim().orEmpty()
                            Text(
                                text = desc.ifBlank { "暂无视频简介" },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }

                    Spacer(Modifier.height(14.dp))

                    // 2. YouTube 风格单行互动栏：左侧 UP 头像 + 关注胶囊，右侧紧凑点赞 / 收藏 / 播放器设置
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        val canOpenAuthor = displayCreatorId > 0L && displayCreatorId != blockedAuthorMid
                        AuthorAvatar(
                            avatarUrl = displayCreatorAvatar,
                            size = 34.dp,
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
                            if (state.isFollowed) {
                                OutlinedButton(
                                    onClick = onToggleFollow,
                                    enabled = !state.followLoading,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                                    modifier = Modifier.height(32.dp),
                                ) {
                                    if (state.followLoading) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(13.dp),
                                            strokeWidth = 2.dp,
                                        )
                                    } else {
                                        Text("已关注", style = MaterialTheme.typography.labelMedium)
                                    }
                                }
                            } else {
                                Button(
                                    onClick = onToggleFollow,
                                    enabled = !state.followLoading,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                                    modifier = Modifier.height(32.dp),
                                ) {
                                    if (state.followLoading) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(13.dp),
                                            strokeWidth = 2.dp,
                                            color = MaterialTheme.colorScheme.onPrimary,
                                        )
                                    } else {
                                        Text("+ 关注", style = MaterialTheme.typography.labelMedium)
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

                        Surface(
                            color = if (state.isFavorite) {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
                            },
                            shape = CircleShape,
                            modifier = Modifier.clip(CircleShape),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Row(
                                    modifier = Modifier
                                        .clickable(onClick = onToggleFavorite)
                                        .padding(
                                            start = 10.dp,
                                            end = if (state.isFavorite) 4.dp else 10.dp,
                                            top = 6.dp,
                                            bottom = 6.dp,
                                        ),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Icon(
                                        imageVector = SmdafIcons.Star,
                                        contentDescription = if (state.isFavorite) "取消收藏" else "收藏",
                                        tint = if (state.isFavorite) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                        modifier = Modifier.size(15.dp),
                                    )
                                    Text(
                                        text = if (state.isFavorite) "已藏" else "收藏",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (state.isFavorite) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                    )
                                }
                                if (state.isFavorite) {
                                    Box(
                                        modifier = Modifier
                                            .clickable(onClick = onOpenFavoriteCategories)
                                            .padding(start = 2.dp, end = 7.dp, top = 6.dp, bottom = 6.dp),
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

                        IconButton(
                            onClick = onOpenPlayerSettings,
                            modifier = Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)),
                        ) {
                            Icon(
                                imageVector = PlayerSettingsIcon,
                                contentDescription = "播放器设置",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp),
                            )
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
        }

        if (displayPlaylist != null && displayPlaylist.orderedItems().isNotEmpty()) {
            item(key = "intro-playlist", contentType = "playlist") {
                VideoPlaylistCard(
                    playlist = displayPlaylist,
                    expanded = playlistExpanded,
                    onToggleExpanded = onTogglePlaylistExpanded,
                    onSelectItem = onSelectPlaylistItem,
                    onToggleReverse = onTogglePlaylistReverse,
                )
            }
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
private fun CompactDetailActionPill(
    selected: Boolean,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    contentDescription: String,
    onClick: () -> Unit,
) {
    Surface(
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
        },
        shape = CircleShape,
        modifier = Modifier
            .clip(CircleShape)
            .clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(15.dp),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}

private fun buildDetailMetaLine(
    creatorName: String,
    likeCount: Long,
    viewCount: Long,
    publishedAtEpochSeconds: Long,
): String = buildList {
    if (creatorName.isNotBlank()) add("@$creatorName")
    if (likeCount > 0L) add("${formatViewCount(likeCount)}人赞过")
    if (viewCount > 0L) add("${formatViewCount(viewCount)}次观看")
    if (publishedAtEpochSeconds > 0L) add(relativePublishedTime(publishedAtEpochSeconds))
}.joinToString(" · ")

/** 视频详情未带预填数据时的首屏骨架。 */
@Composable
private fun VideoDetailLoadingSkeleton(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(
                topStart = 0.dp,
                topEnd = 0.dp,
                bottomStart = 14.dp,
                bottomEnd = 14.dp,
            ),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SmdafShimmerBox(
                    shape = RoundedCornerShape(4.dp),
                    modifier = Modifier.fillMaxWidth().height(18.dp),
                )
                SmdafShimmerBox(
                    shape = RoundedCornerShape(4.dp),
                    modifier = Modifier.fillMaxWidth(0.72f).height(18.dp),
                )
                SmdafShimmerBox(
                    shape = RoundedCornerShape(4.dp),
                    modifier = Modifier.fillMaxWidth(0.55f).height(12.dp),
                )
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SmdafShimmerBox(shape = CircleShape, modifier = Modifier.size(34.dp))
                    SmdafShimmerBox(shape = CircleShape, modifier = Modifier.width(68.dp).height(30.dp))
                    Spacer(Modifier.weight(1f))
                    SmdafShimmerBox(shape = CircleShape, modifier = Modifier.width(56.dp).height(30.dp))
                    SmdafShimmerBox(shape = CircleShape, modifier = Modifier.width(56.dp).height(30.dp))
                }
            }
        }
        repeat(2) {
            YouTubeVideoCardSkeleton()
        }
    }
}
