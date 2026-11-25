package com.smdaf.app.feature.video

import androidx.activity.compose.LocalActivity
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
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
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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
import com.smdaf.app.feature.video.player.NativeVideoPlayer
import com.smdaf.app.feature.video.player.PlaybackRuntime
import com.smdaf.app.feature.video.player.PlayerFullscreen
import com.smdaf.app.feature.video.player.PlayerSettingsIcon
import com.smdaf.app.feature.video.player.PlayerSettingsSheet
import com.smdaf.app.ui.components.AuthorAvatar
import com.smdaf.app.ui.components.CompactTabRow
import com.smdaf.app.ui.components.MessagePanel
import com.smdaf.app.ui.components.SlideTabPager
import com.smdaf.app.ui.relativePublishedTime

@Composable
fun VideoScreen(
    viewModel: VideoViewModel,
    playbackRuntime: PlaybackRuntime? = null,
    blockedAuthorMid: Long? = null,
    initialCoverUrl: String = "",
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenAuthor: (Long, String, String) -> Unit = { _, _, _ -> },
    onLogin: () -> Unit = {},
    onSwitchVideo: (String, String) -> Unit = { _, _ -> },
    onOpenPlaylist: ((PlaybackPlaylist, Int) -> Unit)? = null,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var fullscreenPortrait by remember(viewModel) { mutableStateOf<Boolean?>(null) }
    var playerSettingsVisible by remember(viewModel) { mutableStateOf(false) }
    var categorySheetVisible by remember(viewModel) { mutableStateOf(false) }
    var playlistSheetVisible by remember(viewModel) { mutableStateOf(false) }
    var selectedTab by remember(viewModel) { mutableIntStateOf(0) }
    val pagerState = rememberPagerState(initialPage = 0, pageCount = { 2 })
    val fullscreen = fullscreenPortrait != null
    val introScroll = rememberLazyListState()
    val commentScroll = rememberLazyListState()
    PlayerFullscreen(fullscreenPortrait) { fullscreenPortrait = null }
    val activity = LocalActivity.current
    val view = LocalView.current
    val controller = activity?.let { WindowCompat.getInsetsController(it.window, view) }
    DisposableEffect(activity, view) {
        val originalLightStatusBars = controller?.isAppearanceLightStatusBars ?: false
        onDispose { controller?.isAppearanceLightStatusBars = originalLightStatusBars }
    }
    SideEffect { controller?.isAppearanceLightStatusBars = false }

    val activeCoverUrl = initialCoverUrl.ifBlank { state.detail?.coverUrl.orEmpty() }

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
                    singleLoop = state.playerSingleLoop,
                    aspectMode = state.playerAspectMode,
                    backgroundPlayback = state.backgroundPlayback,
                    onOpenPlayerSettings = { playerSettingsVisible = true },
                    isLoading = state.loading,
                    onRetry = if (state.detail != null && !state.loading) viewModel::retryPlayback else null,
                    playbackRuntime = playbackRuntime,
                    resetPositionKey = state.detail?.bvid ?: Unit,
                    onPlaybackEnded = {
                        val playlist = state.activePlaylist
                        if (!state.playerSingleLoop && playlist != null) {
                            val ordered = playlist.orderedItems()
                            val nextIdx = playlist.nextIndex()
                            if (nextIdx != null) {
                                val nextItem = ordered[nextIdx]
                                if (onOpenPlaylist != null) {
                                    onOpenPlaylist(playlist, nextIdx)
                                } else {
                                    onSwitchVideo(nextItem.bvid, nextItem.coverUrl)
                                }
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth().height(playerHeight),
                )
                if (!fullscreen) {
                    when {
                        state.error != null -> MessagePanel(
                            title = "视频没有加载出来",
                            detail = state.error.orEmpty(),
                            actionLabel = "重试",
                            onAction = viewModel::load,
                            modifier = Modifier.padding(16.dp),
                        )
                        state.detail == null -> Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(26.dp), strokeWidth = 2.5.dp)
                        }
                        else -> {
                            val commentTabTitle = if (state.commentsLoaded) {
                                "评论 ${state.comments.size}"
                            } else {
                                "评论"
                            }
                            CompactTabRow(
                                titles = listOf("简介", commentTabTitle),
                                selectedIndex = selectedTab,
                                pagerState = pagerState,
                                onSelect = { idx ->
                                    selectedTab = idx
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
                                selectedIndex = selectedTab,
                                onPageSettled = { page ->
                                    selectedTab = page
                                    if (page == 1) viewModel.openComments()
                                },
                                modifier = Modifier.weight(1f),
                            ) { page ->
                                if (page == 0) {
                                    VideoIntroPage(
                                        state = state,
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
                                        onExpandPlaylist = { playlistSheetVisible = true },
                                        onStepPlaylist = { step ->
                                            val playlist = state.activePlaylist ?: return@VideoIntroPage
                                            val ordered = playlist.orderedItems()
                                            val targetIdx = if (step > 0) playlist.nextIndex() else playlist.previousIndex()
                                            if (targetIdx != null) {
                                                val item = ordered[targetIdx]
                                                if (onOpenPlaylist != null) {
                                                    onOpenPlaylist(playlist, targetIdx)
                                                } else {
                                                    onSwitchVideo(item.bvid, item.coverUrl)
                                                }
                                            }
                                        },
                                        onStartSeasonPlaylist = {
                                            val seasonPlaylist = viewModel.buildSeasonPlaylist()
                                            if (seasonPlaylist != null && onOpenPlaylist != null) {
                                                onOpenPlaylist(seasonPlaylist, seasonPlaylist.currentIndex)
                                            }
                                        },
                                        onRetryRecommendations = viewModel::retryRecommendations,
                                        onPlayRecommendedMix = {
                                            val mix = viewModel.buildRecommendedMixPlaylist()
                                            if (mix != null && onOpenPlaylist != null) {
                                                onOpenPlaylist(mix, 0)
                                            }
                                        },
                                        onOpenRecommendedVideo = { targetBvid, coverUrl ->
                                            val mix = viewModel.buildRecommendedMixPlaylist(targetBvid)
                                            if (mix != null && onOpenPlaylist != null) {
                                                onOpenPlaylist(mix, mix.currentIndex)
                                            } else {
                                                onSwitchVideo(targetBvid, coverUrl)
                                            }
                                        },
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

    if (playerSettingsVisible) {
        PlayerSettingsSheet(
            singleLoop = state.playerSingleLoop,
            backgroundPlayback = state.backgroundPlayback,
            aspectMode = state.playerAspectMode,
            onSingleLoopChange = viewModel::setSingleLoop,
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

    val activePlaylist = state.activePlaylist
    if (playlistSheetVisible && activePlaylist != null) {
        VideoPlaylistModalSheet(
            playlist = activePlaylist,
            onSelectItem = { item ->
                val targetIdx = activePlaylist.orderedItems().indexOfFirst { it.bvid == item.bvid }
                if (targetIdx >= 0 && onOpenPlaylist != null) {
                    onOpenPlaylist(activePlaylist, targetIdx)
                } else {
                    onSwitchVideo(item.bvid, item.coverUrl)
                }
            },
            onToggleReverse = viewModel::togglePlaylistReverse,
            onDismiss = { playlistSheetVisible = false },
        )
    }
}

@Composable
private fun VideoIntroPage(
    state: VideoUiState,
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
    onExpandPlaylist: () -> Unit,
    onStepPlaylist: (Int) -> Unit,
    onStartSeasonPlaylist: () -> Unit,
    onRetryRecommendations: () -> Unit,
    onPlayRecommendedMix: () -> Unit,
    onOpenRecommendedVideo: (String, String) -> Unit,
) {
    val detail = state.detail ?: return
    var detailExpanded by remember(detail.bvid) { mutableStateOf(false) }

    LazyColumn(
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
                            Row(verticalAlignment = Alignment.CenterVertically) {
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
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                                if (canOpenAuthor) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                        contentDescription = "进入作者主页",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(15.dp),
                                    )
                                }
                            }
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
            val rawDescription = detail.description.ifBlank { "UP 主没有填写简介" }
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
                        imageVector = if (detailExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                        contentDescription = if (detailExpanded) "收起标题和简介" else "展开标题和简介",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .padding(start = 6.dp, top = 1.dp)
                            .size(19.dp),
                    )
                }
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
                if (detailExpanded) {
                    Text(
                        text = "${detail.bvid} · ${relativePublishedTime(detail.publishedAtEpochSeconds)}",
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

        val activePlaylist = state.activePlaylist
        val season = detail.ugcSeason
        if (activePlaylist != null && activePlaylist.orderedItems().isNotEmpty()) {
            item(key = "intro-active-playlist") {
                VideoPlaylistBar(
                    playlist = activePlaylist,
                    onExpand = onExpandPlaylist,
                    onPrevious = { onStepPlaylist(-1) },
                    onNext = { onStepPlaylist(1) },
                )
            }
        } else if (season != null && season.episodes.isNotEmpty()) {
            item(key = "intro-ugc-season") {
                VideoSeasonEntryBar(
                    season = season,
                    currentBvid = detail.bvid,
                    onStartSeasonPlaylist = onStartSeasonPlaylist,
                )
            }
        }

        if (SHOW_RELATED_RECOMMENDATIONS) {
            item(key = "intro-recommendations") {
                VideoRelatedRecommendSection(
                    batch = state.recommendations,
                    loading = state.recommendationsLoading,
                    error = state.recommendationsError,
                    onRetry = onRetryRecommendations,
                    onPlayMix = onPlayRecommendedMix,
                    onOpenVideo = onOpenRecommendedVideo,
                )
            }
        }
    }
}

private const val SHOW_RELATED_RECOMMENDATIONS = false

@Composable
private fun VideoCommentsPage(
    state: VideoUiState,
    scroll: LazyListState,
    onRetryComments: () -> Unit,
    onSummarize: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    LazyColumn(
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
            state.commentsLoading -> item(key = "comments-loading") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(28.dp),
                    horizontalArrangement = Arrangement.Center,
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(26.dp), strokeWidth = 2.5.dp)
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

