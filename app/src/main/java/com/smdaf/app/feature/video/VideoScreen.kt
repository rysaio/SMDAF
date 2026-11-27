package com.smdaf.app.feature.video

import androidx.activity.compose.LocalActivity
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.core.view.WindowCompat
import com.smdaf.app.domain.PlaybackPlaylist
import com.smdaf.app.domain.PlaylistItem
import com.smdaf.app.feature.video.player.NativeVideoPlayer
import com.smdaf.app.feature.video.player.PlaybackRuntime
import com.smdaf.app.feature.video.player.PlayerFullscreen
import com.smdaf.app.feature.video.player.PlayerSettingsIcon
import com.smdaf.app.feature.video.player.PlayerSettingsSheet
import com.smdaf.app.ui.components.AuthorAvatar
import com.smdaf.app.ui.components.CompactTabRow
import com.smdaf.app.ui.components.LocalIsTopRoute
import com.smdaf.app.ui.components.MessagePanel
import com.smdaf.app.ui.components.SlideTabPager
import com.smdaf.app.ui.components.SmdafVerticalFeedList
import com.smdaf.app.ui.designsystem.LocalSmdafDesignTokens
import com.smdaf.app.ui.designsystem.SmdafIcons
import com.smdaf.app.ui.designsystem.SmdafShimmerBox
import com.smdaf.app.ui.relativePublishedTime

@Composable
fun VideoScreen(
    viewModel: VideoViewModel,
    playbackRuntime: PlaybackRuntime? = null,
    blockedAuthorMid: Long? = null,
    initialCoverUrl: String = "",
    autoPlay: Boolean = false,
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
    var playlistExpanded by remember(viewModel) { mutableStateOf(false) }
    val pagerState = rememberPagerState(initialPage = 0, pageCount = { 2 })
    val fullscreen = fullscreenPortrait != null
    val introScroll = rememberLazyListState()
    val commentScroll = rememberLazyListState()
    LaunchedEffect(viewModel, isTopRoute) {
        if (isTopRoute) {
            viewModel.syncActivePlaylistForCurrentVideo()
        }
    }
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

    val activeCoverUrl = initialCoverUrl.ifBlank { state.detail?.coverUrl.orEmpty() }
    val displayPlaylist = state.activePlaylist
        ?.takeIf { it.orderedItems().isNotEmpty() }
        ?: remember(state.detail?.bvid, state.detail?.ugcSeason) {
            viewModel.buildSeasonPlaylist()
        }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val playerHeight by animateDpAsState(
                targetValue = if (fullscreen) {
                    maxHeight
                } else {
                    minOf(maxWidth * 10f / 16f, maxHeight * 0.40f)
                },
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = 440f,
                    visibilityThreshold = Dp.VisibilityThreshold,
                ),
                label = "播放器高度",
            )
            Column(
                Modifier
                    .fillMaxSize()
                    .then(if (fullscreen) Modifier else Modifier.windowInsetsPadding(
                        WindowInsets.systemBars.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
                    )),
            ) {
                if (!fullscreen) Spacer(
                    Modifier
                        .fillMaxWidth()
                        .background(Color.Black)
                        .windowInsetsTopHeight(WindowInsets.statusBars),
                )
                NativeVideoPlayer(
                    source = state.playback,
                    revision = state.playbackRevision,
                    fallbackMessage = state.playbackError,
                    onBack = { if (fullscreen) fullscreenPortrait = null else onBack() },
                    fullscreen = fullscreen,
                    onToggleFullscreen = { portrait -> fullscreenPortrait = if (fullscreen) null else portrait },
                    coverUrl = activeCoverUrl,
                    autoPlay = autoPlay,
                    singleLoop = state.playerSingleLoop,
                    aspectMode = state.playerAspectMode,
                    backgroundPlayback = state.backgroundPlayback,
                    onOpenPlayerSettings = { playerSettingsVisible = true },
                    isLoading = state.loading,
                    onRetry = if (state.detail != null && !state.loading) viewModel::retryPlayback else null,
                    playbackRuntime = playbackRuntime,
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
                    modifier = Modifier.fillMaxWidth().height(playerHeight),
                )
                if (!fullscreen) {
                    val bodyPhase = when {
                        state.error != null -> 0
                        state.detail == null -> 1
                        else -> 2
                    }
                    Crossfade(
                        targetState = bodyPhase,
                        animationSpec = tween(durationMillis = LocalSmdafDesignTokens.current.motion.quickFadeMillis),
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        label = "video-detail-body",
                    ) { phase ->
                        when (phase) {
                            0 -> MessagePanel(
                                title = "视频没有加载出来",
                                detail = state.error.orEmpty(),
                                actionLabel = "重试",
                                onAction = viewModel::load,
                                modifier = Modifier.padding(16.dp),
                            )
                            1 -> VideoDetailLoadingSkeleton(modifier = Modifier.fillMaxSize())
                            else -> Column(modifier = Modifier.fillMaxSize()) {
                            val commentTabTitle = if (state.commentsLoaded) {
                                "评论 ${state.comments.size}"
                            } else {
                                "评论"
                            }
                            CompactTabRow(
                                titles = listOf("简介", commentTabTitle),
                                selectedIndex = pagerState.targetPage,
                                pagerState = pagerState,
                                onSelect = { idx ->
                                    if (idx == 1) viewModel.openComments()
                                },
                                trailingContent = {
                                    if (state.playerSingleLoop) {
                                        Text(
                                            text = "循环",
                                            fontSize = 11.sp,
                                            color = MaterialTheme.colorScheme.primary,
                                            fontWeight = FontWeight.Medium,
                                        )
                                    }
                                    Row(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(8.dp))
                                            .clickable { playerSettingsVisible = true }
                                            .padding(horizontal = 6.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Text(
                                            text = state.playerAspectMode.label,
                                            fontSize = 11.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        Icon(
                                            imageVector = PlayerSettingsIcon,
                                            contentDescription = "播放器设置",
                                            tint = MaterialTheme.colorScheme.onSurface,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                },
                            )
                            SlideTabPager(
                                pagerState = pagerState,
                                onPageSettled = { page ->
                                    if (page == 1) viewModel.openComments()
                                },
                                modifier = Modifier.weight(1f),
                            ) { page ->
                                if (page == 0) {
                                    VideoIntroPage(
                                        state = state,
                                        displayPlaylist = displayPlaylist,
                                        playlistExpanded = playlistExpanded,
                                        scroll = introScroll,
                                        blockedAuthorMid = blockedAuthorMid,
                                        onToggleLike = viewModel::toggleLike,
                                        onToggleFavorite = viewModel::toggleFavorite,
                                        onOpenFavoriteCategories = { categorySheetVisible = true },
                                        onSummarize = viewModel::summarize,
                                        onToggleFollow = viewModel::toggleFollow,
                                        onClearFollowError = viewModel::clearFollowError,
                                        onOpenSettings = onOpenSettings,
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
                                                return@VideoIntroPage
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
                                } else {
                                    VideoCommentsPage(
                                        state = state,
                                        scroll = commentScroll,
                                        onRetryComments = viewModel::retryComments,
                                        onSummarize = viewModel::summarize,
                                        onOpenSettings = onOpenSettings,
                                    )
                                }
                            }
                        }
                        }
                    }
                }
            }
        }
    }

    if (playerSettingsVisible) {
        PlayerSettingsSheet(
            singleLoop = state.playerSingleLoop,
            autoPlayPlaylistSwitch = state.autoPlayPlaylistSwitch,
            backgroundPlayback = state.backgroundPlayback,
            aspectMode = state.playerAspectMode,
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
private fun VideoIntroPage(
    state: VideoUiState,
    displayPlaylist: PlaybackPlaylist?,
    playlistExpanded: Boolean,
    scroll: LazyListState,
    blockedAuthorMid: Long?,
    onToggleLike: () -> Unit,
    onToggleFavorite: () -> Unit,
    onOpenFavoriteCategories: () -> Unit,
    onSummarize: () -> Unit,
    onToggleFollow: () -> Unit,
    onClearFollowError: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenAuthor: (Long, String, String) -> Unit,
    onLogin: () -> Unit,
    onTogglePlaylistExpanded: () -> Unit,
    onTogglePlaylistReverse: () -> Unit,
    onSelectPlaylistItem: (PlaylistItem) -> Unit,
    onRetryRecommendations: () -> Unit,
    onOpenRecommendedVideo: (String, String) -> Unit,
) {
    val detail = state.detail ?: return
    var detailExpanded by remember(detail.bvid) { mutableStateOf(false) }

    SmdafVerticalFeedList(
        state = scroll,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 28.dp),
    ) {
        item(key = "intro-author") {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val canOpenAuthor = detail.creatorId > 0L && detail.creatorId != blockedAuthorMid
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .then(
                                if (canOpenAuthor) {
                                    Modifier.clickable {
                                        onOpenAuthor(
                                            detail.creatorId,
                                            detail.creatorName,
                                            detail.creatorAvatar,
                                        )
                                    }
                                } else {
                                    Modifier
                                },
                            )
                            .padding(vertical = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AuthorAvatar(avatarUrl = detail.creatorAvatar, size = 34.dp)
                        Column(Modifier.weight(1f, fill = false)) {
                            Text(
                                text = detail.creatorName,
                                fontSize = 14.sp,
                                lineHeight = 18.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (canOpenAuthor) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = relativePublishedTime(detail.publishedAtEpochSeconds),
                                fontSize = 11.5.sp,
                                lineHeight = 15.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (detail.creatorId > 0L) {
                        if (state.isFollowed) {
                            OutlinedButton(
                                onClick = onToggleFollow,
                                enabled = !state.followLoading,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                                modifier = Modifier.height(30.dp),
                            ) {
                                if (state.followLoading) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(13.dp),
                                        strokeWidth = 2.dp,
                                    )
                                } else {
                                    Text("已关注", fontSize = 12.sp)
                                }
                            }
                        } else {
                            Button(
                                onClick = onToggleFollow,
                                enabled = !state.followLoading,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                                modifier = Modifier.height(30.dp),
                            ) {
                                if (state.followLoading) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(13.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.onPrimary,
                                    )
                                } else {
                                    Text("+ 关注", fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
                if (state.followError != null) {
                    Spacer(Modifier.height(8.dp))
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
            }
        }

        item(key = "intro-title-desc") {
            val rawDescription = detail.description.trim()
            val hasLongDesc = rawDescription.length > 60
            val shownDesc = if (!detailExpanded && hasLongDesc) {
                rawDescription.take(60).trimEnd() + "…"
            } else {
                rawDescription
            }
            Column(
                Modifier
                    .padding(horizontal = 14.dp, vertical = 2.dp)
                    .animateContentSize(
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioNoBouncy,
                            stiffness = 420f,
                            visibilityThreshold = IntSize.VisibilityThreshold,
                        ),
                    ),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { detailExpanded = !detailExpanded }
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Text(
                        text = detail.title,
                        fontSize = 15.sp,
                        lineHeight = 21.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = if (detailExpanded) Int.MAX_VALUE else 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Icon(
                        imageVector = if (detailExpanded) SmdafIcons.ChevronUp else SmdafIcons.ChevronDown,
                        contentDescription = if (detailExpanded) "收起标题和简介" else "展开标题和简介",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .padding(start = 6.dp, top = 1.dp)
                            .size(19.dp),
                    )
                }
                if (rawDescription.isNotEmpty()) {
                    Text(
                        text = shownDesc,
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = if (detailExpanded) Int.MAX_VALUE else 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { detailExpanded = !detailExpanded }
                            .padding(top = 6.dp, bottom = 4.dp),
                    )
                }
                if (detailExpanded) {
                    Text(
                        text = detail.bvid,
                        fontSize = 11.5.sp,
                        lineHeight = 15.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp, bottom = 4.dp),
                    )
                }
            }
        }

        item(key = "intro-actions") {
            VideoActionBar(
                isLiked = state.isLiked,
                isFavorite = state.isFavorite,
                favoriteCategory = state.favoriteCategory,
                summaryLoading = state.summaryLoading,
                onToggleLike = onToggleLike,
                onToggleFavorite = onToggleFavorite,
                onOpenFavoriteCategories = onOpenFavoriteCategories,
                onSummarize = onSummarize,
                onOpenSettings = onOpenSettings,
            )
        }

        if (state.summaryError != null) {
            item(key = "intro-summary-error") {
                MessagePanel(
                    title = "讨论提炼未完成",
                    detail = state.summaryError.orEmpty(),
                    actionLabel = "设置 AI",
                    onAction = onOpenSettings,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                )
            }
        }
        state.summary?.let { summary ->
            item(key = "intro-summary") {
                SummaryCard(
                    text = summary.text,
                    providerLabel = summary.providerLabel,
                )
            }
        }

        if (displayPlaylist != null && displayPlaylist.orderedItems().isNotEmpty()) {
            item(key = "intro-playlist") {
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
            batch = state.recommendations,
            loading = state.recommendationsLoading,
            error = state.recommendationsError,
            onRetry = onRetryRecommendations,
            onOpenVideo = onOpenRecommendedVideo,
        )
    }
}

@Composable
private fun VideoCommentsPage(
    state: VideoUiState,
    scroll: LazyListState,
    onRetryComments: () -> Unit,
    onSummarize: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    SmdafVerticalFeedList(
        state = scroll,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 28.dp),
    ) {
        item(key = "comments-header") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (state.commentsLoaded) "全部评论 (${state.comments.size})" else "评论区",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = onSummarize,
                    enabled = !state.summaryLoading,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    modifier = Modifier.height(30.dp),
                ) {
                    Text(
                        text = if (state.summaryLoading) "提炼中…" else "AI 提炼",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
        if (state.summaryError != null) {
            item(key = "comments-summary-error") {
                MessagePanel(
                    title = "讨论提炼未完成",
                    detail = state.summaryError.orEmpty(),
                    actionLabel = "设置 AI",
                    onAction = onOpenSettings,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                )
            }
        }
        state.summary?.let { summary ->
            item(key = "comments-summary") {
                SummaryCard(
                    text = summary.text,
                    providerLabel = summary.providerLabel,
                )
            }
        }
        when {
            state.commentsLoading -> items(count = 4, key = { "comments-skeleton-$it" }) { index ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    SmdafShimmerBox(
                        shape = RoundedCornerShape(4.dp),
                        modifier = Modifier.fillMaxWidth(0.32f).height(12.dp),
                    )
                    SmdafShimmerBox(
                        shape = RoundedCornerShape(4.dp),
                        modifier = Modifier.fillMaxWidth().height(14.dp),
                    )
                    SmdafShimmerBox(
                        shape = RoundedCornerShape(4.dp),
                        modifier = Modifier.fillMaxWidth(0.76f).height(14.dp),
                    )
                    if (index < 3) {
                        HorizontalDivider(
                            thickness = 0.5.dp,
                            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }
            }
            state.commentsError != null -> item(key = "comments-error") {
                MessagePanel(
                    title = "评论没有加载出来",
                    detail = state.commentsError.orEmpty(),
                    actionLabel = "重试",
                    onAction = onRetryComments,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                )
            }
            state.commentsLoaded && state.comments.isEmpty() -> item(key = "comments-empty") {
                Text(
                    text = "暂无评论",
                    fontSize = 13.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 16.dp),
                )
            }
            else -> items(state.comments, key = { it.id }) { comment ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = comment.author,
                            fontSize = 12.5.sp,
                            lineHeight = 16.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = " · ${comment.likeCount} 赞",
                            fontSize = 11.5.sp,
                            lineHeight = 15.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(
                        text = comment.text,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                    HorizontalDivider(
                        thickness = 0.5.dp,
                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f),
                        modifier = Modifier.padding(top = 10.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun SummaryCard(
    text: String,
    providerLabel: String,
) {
    Surface(
        modifier = Modifier
            .padding(horizontal = 14.dp, vertical = 8.dp)
            .fillMaxWidth(),
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.46f),
        shape = RoundedCornerShape(12.dp),
    ) {
        Column(Modifier.padding(14.dp)) {
            Text(
                text = "讨论提炼",
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = text,
                fontSize = 13.5.sp,
                lineHeight = 20.sp,
                modifier = Modifier.padding(top = 8.dp),
            )
            Text(
                text = providerLabel,
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
    }
}

/** 视频详情首屏无内容骨架加载动画：替代旋转圆圈，保持与正文一致的版式节奏。 */
@Composable
private fun VideoDetailLoadingSkeleton(modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(40.dp)
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            SmdafShimmerBox(
                shape = RoundedCornerShape(4.dp),
                modifier = Modifier.width(34.dp).height(14.dp),
            )
            SmdafShimmerBox(
                shape = RoundedCornerShape(4.dp),
                modifier = Modifier.width(34.dp).height(14.dp),
            )
        }
        HorizontalDivider(
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                SmdafShimmerBox(
                    shape = CircleShape,
                    modifier = Modifier.size(34.dp),
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    SmdafShimmerBox(
                        shape = RoundedCornerShape(4.dp),
                        modifier = Modifier.fillMaxWidth(0.35f).height(14.dp),
                    )
                    SmdafShimmerBox(
                        shape = RoundedCornerShape(4.dp),
                        modifier = Modifier.fillMaxWidth(0.22f).height(11.dp),
                    )
                }
                SmdafShimmerBox(
                    shape = CircleShape,
                    modifier = Modifier.width(64.dp).height(30.dp),
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                SmdafShimmerBox(
                    shape = RoundedCornerShape(4.dp),
                    modifier = Modifier.fillMaxWidth().height(16.dp),
                )
                SmdafShimmerBox(
                    shape = RoundedCornerShape(4.dp),
                    modifier = Modifier.fillMaxWidth(0.76f).height(16.dp),
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                repeat(3) {
                    SmdafShimmerBox(
                        shape = CircleShape,
                        modifier = Modifier.width(68.dp).height(30.dp),
                    )
                }
            }
        }
        HorizontalDivider(
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.4f),
            modifier = Modifier.padding(horizontal = 14.dp),
        )
        repeat(3) { index ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 9.dp),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(11.dp),
            ) {
                SmdafShimmerBox(
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .width(144.dp)
                        .aspectRatio(16f / 9f),
                )
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .height(81.dp),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        SmdafShimmerBox(
                            shape = RoundedCornerShape(4.dp),
                            modifier = Modifier.fillMaxWidth().height(14.dp),
                        )
                        SmdafShimmerBox(
                            shape = RoundedCornerShape(4.dp),
                            modifier = Modifier.fillMaxWidth(0.7f).height(14.dp),
                        )
                    }
                    SmdafShimmerBox(
                        shape = RoundedCornerShape(4.dp),
                        modifier = Modifier.fillMaxWidth(0.45f).height(11.dp),
                    )
                }
            }
            if (index < 2) {
                HorizontalDivider(
                    thickness = 0.5.dp,
                    color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f),
                    modifier = Modifier.padding(horizontal = 14.dp),
                )
            }
        }
    }
}

