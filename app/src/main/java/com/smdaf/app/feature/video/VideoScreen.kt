package com.smdaf.app.feature.video

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smdaf.app.domain.PlaybackPlaylist
import com.smdaf.app.domain.PlaylistItem
import com.smdaf.app.domain.VideoDetail
import com.smdaf.app.feature.video.player.ActivePlaybackHost
import com.smdaf.app.feature.video.player.NativeVideoPlayer
import com.smdaf.app.feature.video.player.PlaybackRuntime
import com.smdaf.app.feature.video.player.PlayerFullscreen
import com.smdaf.app.feature.video.player.PlayerSettingsIcon
import com.smdaf.app.feature.video.player.PlayerSettingsSheet
import com.smdaf.app.navigation.VideoTransitionSeed
import com.smdaf.app.ui.components.AuthorAvatar
import com.smdaf.app.ui.components.FEED_CARD_SPACING
import com.smdaf.app.ui.components.LocalIsTopRoute
import com.smdaf.app.ui.components.MessagePanel
import com.smdaf.app.ui.components.SmdafVerticalFeedList
import com.smdaf.app.ui.components.YouTubeVideoCardSkeleton
import com.smdaf.app.ui.components.rememberFeedListState
import com.smdaf.app.ui.designsystem.SmdafIcons
import com.smdaf.app.ui.designsystem.SmdafShimmerBox
import com.smdaf.app.ui.formatViewCount
import com.smdaf.app.ui.relativePublishedTime

/** 判定退出视频页时是否应保留底栏 MiniPlayer 续播：仅在开关开启且当前视频处于播放/就绪态时保留。 */
internal fun shouldKeepMiniPlayerOnExit(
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
    @Suppress("UNUSED_PARAMETER") sharedTransitionKey: String = "",
    coverPlaceholderKey: String = "",
    transitionSeed: VideoTransitionSeed = VideoTransitionSeed(),
    bottomBarRestoredVisible: Boolean = true,
    onClosingStart: () -> Unit = {},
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
    var descriptionSheetVisible by remember(viewModel) { mutableStateOf(false) }
    var playlistExpanded by remember(viewModel) { mutableStateOf(false) }
    val fullscreen = fullscreenPortrait != null
    val detailScroll = rememberFeedListState()

    val effectivePlaceholderKey = transitionSeed.coverPlaceholderKey.ifBlank { coverPlaceholderKey }
    val activeCoverUrl = initialCoverUrl.ifBlank { state.detail?.coverUrl.orEmpty() }
    val blankInitialCanvas = !autoPlay && !transitionSeed.isFromMiniPlayer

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
        viewModel.videoBvid,
        displayTitle,
        displayCreatorName,
        displayCreatorId,
        displayCreatorAvatar,
        activeCoverUrl,
        displayPublishedAt,
        displayViewCount,
    ) {
        if (isTopRoute && activePlayback != null) {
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

    var overlayController by remember(viewModel.videoBvid) { mutableStateOf<VideoOverlayController?>(null) }
    var closingWithoutMiniPlayer by remember(viewModel.videoBvid) { mutableStateOf(false) }

    DisposableEffect(activePlayback, viewModel.videoBvid) {
        onDispose {
            // 若在关闭收缩尾段被用户提前点开新页面打断，仍需及时清理旧播放态防止残留
            if (closingWithoutMiniPlayer && activePlayback?.snapshot?.value?.bvid == viewModel.videoBvid) {
                activePlayback.stopAndClear()
            }
        }
    }

    val triggerCloseAnimation: () -> Unit = {
        val keepMiniPlayer = shouldKeepMiniPlayerOnExit(
            miniPlayerEnabled = state.miniPlayerOnExit,
            isActivelyPlaying = activePlayback?.isCurrentlyPlayingOrReadyFor(viewModel.videoBvid) == true,
        )
        val ctrl = overlayController
        if (ctrl != null) {
            ctrl.close(keepMiniPlayer)
        } else {
            closingWithoutMiniPlayer = !keepMiniPlayer
            onClosingStart()
            if (!keepMiniPlayer) activePlayback?.stopAndClear()
            onBack()
        }
    }

    // 退出视频页统一经关闭动画：先同步通知底栏弹出，详情快速淡出 + 画布带圆角向右下收缩，再清理/交接并出栈
    BackHandler(enabled = isTopRoute && !fullscreen, onBack = triggerCloseAnimation)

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

    VideoTransitionHost(
        bvid = viewModel.videoBvid,
        launchRect = transitionSeed.launchRect,
        isFromMiniPlayer = transitionSeed.isFromMiniPlayer,
        fullscreen = fullscreen,
        bottomBarRestoredVisible = bottomBarRestoredVisible,
        onClosingStart = { keepMiniPlayer ->
            closingWithoutMiniPlayer = !keepMiniPlayer
            if (!keepMiniPlayer) {
                // 不保留小窗时立刻暂停声音（同时保留末帧画面用于右下圆角收缩）
                activePlayback?.pauseForCover()
            }
            onClosingStart()
        },
        onCloseComplete = { keepMiniPlayer ->
            closingWithoutMiniPlayer = false
            if (!keepMiniPlayer) {
                activePlayback?.stopAndClear()
            }
            onBack()
        },
        contentController = { ctrl -> overlayController = ctrl },
        videoCanvas = { canvasModifier, isClosing ->
            NativeVideoPlayer(
                source = state.playback,
                revision = state.playbackRevision,
                fallbackMessage = state.playbackError,
                onBack = { if (fullscreen) fullscreenPortrait = null else triggerCloseAnimation() },
                fullscreen = fullscreen,
                onToggleFullscreen = { portrait -> fullscreenPortrait = if (fullscreen) null else portrait },
                videoBvid = viewModel.videoBvid,
                coverUrl = activeCoverUrl,
                coverPlaceholderKey = effectivePlaceholderKey,
                autoPlay = autoPlay,
                blankInitialCanvas = blankInitialCanvas,
                interactive = !isClosing,
                minimizeOnBack = state.miniPlayerOnExit,
                singleLoop = state.playerSingleLoop,
                aspectMode = state.playerAspectMode,
                backgroundPlayback = state.backgroundPlayback,
                onOpenPlayerSettings = { playerSettingsVisible = true },
                isLoading = state.loading,
                onRetry = if (state.detail != null && !state.loading) viewModel::retryPlayback else null,
                playbackRuntime = playbackRuntime,
                activePlayback = activePlayback,
                resetPositionKey = viewModel.videoBvid,
                onPlaybackEnded = {
                    val playlist = state.activePlaylist
                    if (!state.playerSingleLoop && playlist != null) {
                        val ordered = playlist.orderedItems()
                        val nextIdx = playlist.nextIndex()
                        if (nextIdx != null) {
                            val nextItem = ordered[nextIdx]
                            val shouldAutoPlay = state.autoPlayPlaylistSwitch
                            if (onOpenPlaylist != null) {
                                onOpenPlaylist(playlist, nextIdx, shouldAutoPlay)
                            } else {
                                onSwitchVideo(nextItem.bvid, nextItem.coverUrl, shouldAutoPlay)
                            }
                        }
                    }
                },
                modifier = canvasModifier,
            )
        },
        detailContent = { detailModifier ->
            Box(
                modifier = detailModifier.windowInsetsPadding(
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
                            playlistExpanded = playlistExpanded,
                            scroll = detailScroll,
                            blockedAuthorMid = blockedAuthorMid,
                            onRetryDetail = viewModel::load,
                            onOpenDescriptionSheet = { descriptionSheetVisible = true },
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
                                if (item.bvid == state.detail?.bvid) {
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

    if (descriptionSheetVisible) {
        VideoDescriptionSheet(
            bvid = viewModel.videoBvid,
            title = displayTitle,
            detail = state.detail,
            creatorName = displayCreatorName,
            publishedAtEpochSeconds = displayPublishedAt,
            viewCount = displayViewCount,
            onDismiss = { descriptionSheetVisible = false },
        )
    }

    if (playerSettingsVisible) {
        PlayerSettingsSheet(
            autoPlayOnOpen = state.autoPlayOnOpen,
            miniPlayerOnExit = state.miniPlayerOnExit,
            singleLoop = state.playerSingleLoop,
            autoPlayPlaylistSwitch = state.autoPlayPlaylistSwitch,
            backgroundPlayback = state.backgroundPlayback,
            aspectMode = state.playerAspectMode,
            onAutoPlayOnOpenChange = viewModel::setAutoPlayOnOpen,
            onMiniPlayerOnExitChange = viewModel::setMiniPlayerOnExit,
            onSingleLoopChange = viewModel::setSingleLoop,
            onAutoPlayPlaylistSwitchChange = viewModel::setAutoPlayPlaylistSwitch,
            onBackgroundPlaybackChange = viewModel::setBackgroundPlayback,
            onAspectModeChange = viewModel::setAspectMode,
            onOpenGlobalSettings = onOpenSettings,
            onDismiss = { playerSettingsVisible = false },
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
    playlistExpanded: Boolean,
    scroll: LazyListState,
    blockedAuthorMid: Long?,
    onRetryDetail: () -> Unit,
    onOpenDescriptionSheet: () -> Unit,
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
                        .padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 14.dp),
                ) {
                    // 1. 主标题 + 单行紧凑元信息（整块可点击弹出完整简介 Sheet）
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable(onClick = onOpenDescriptionSheet),
                    ) {
                        Text(
                            text = displayTitle,
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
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
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "更多",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VideoDescriptionSheet(
    bvid: String,
    title: String,
    detail: VideoDetail?,
    creatorName: String,
    publishedAtEpochSeconds: Long,
    viewCount: Long,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = 18.dp, end = 18.dp, bottom = 28.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "视频简介",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                TextButton(
                    onClick = {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                        clipboard?.setPrimaryClip(ClipData.newPlainText("BV号", bvid))
                        Toast.makeText(context, "已复制 $bvid", Toast.LENGTH_SHORT).show()
                    },
                ) {
                    Icon(SmdafIcons.Copy, contentDescription = null, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(bvid)
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(8.dp))
            val stats = buildList {
                if (creatorName.isNotBlank()) add("@$creatorName")
                if (viewCount > 0L) add("${formatViewCount(viewCount)} 次观看")
                val likes = detail?.stat?.like ?: 0L
                if (likes > 0L) add("${formatViewCount(likes)} 赞")
                if (publishedAtEpochSeconds > 0L) add(relativePublishedTime(publishedAtEpochSeconds))
            }.joinToString(" · ")
            if (stats.isNotBlank()) {
                Text(
                    text = stats,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(12.dp))
            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
            )
            Spacer(Modifier.height(12.dp))
            val desc = detail?.description?.trim().orEmpty()
            Text(
                text = desc.ifBlank { "暂无视频简介" },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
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
