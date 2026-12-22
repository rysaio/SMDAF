package com.smdaf.app.feature.author

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smdaf.app.domain.AuthorCollectionSummary
import com.smdaf.app.domain.AuthorDynamicItem
import com.smdaf.app.domain.AuthorDynamicType
import com.smdaf.app.domain.AuthorProfile
import com.smdaf.app.domain.PlaybackPlaylist
import com.smdaf.app.domain.PlaylistItem
import com.smdaf.app.ui.components.FadingTitle
import com.smdaf.app.ui.components.AuthorAvatar
import com.smdaf.app.ui.components.CompactTabRow
import com.smdaf.app.ui.components.EmptyCanvas
import com.smdaf.app.ui.components.ExpandableText
import com.smdaf.app.ui.components.FEED_CARD_SPACING
import com.smdaf.app.ui.components.MessagePanel
import com.smdaf.app.ui.components.SharedVideoCover
import com.smdaf.app.ui.components.SizedAsyncImage
import com.smdaf.app.ui.components.SlideTabPager
import com.smdaf.app.ui.components.SmdafVerticalFeedList
import com.smdaf.app.ui.components.VideoDurationBadge
import com.smdaf.app.ui.components.YouTubeVideoCard
import com.smdaf.app.ui.components.computeHeaderScrollDelta
import com.smdaf.app.ui.components.rememberFeedListState
import com.smdaf.app.ui.components.rememberVideoCoverClick
import com.smdaf.app.ui.components.videoCoverTransitionKey
import com.smdaf.app.ui.designsystem.LocalSmdafDesignTokens
import com.smdaf.app.ui.designsystem.SmdafFlatCard
import com.smdaf.app.ui.designsystem.SmdafIcons
import com.smdaf.app.ui.theme.clampedControlSp
import com.smdaf.app.ui.theme.fixedControlSp
import com.smdaf.app.ui.formatViewCount
import com.smdaf.app.ui.relativePublishedTime
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AuthorScreen(
    viewModel: AuthorViewModel,
    onBack: () -> Unit,
    onOpenVideo: (String, String) -> Unit,
    onOpenPlaylist: ((PlaybackPlaylist, Int) -> Unit)? = null,
    onLogin: () -> Unit = {},
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val selectedIndex = when (state.selectedTab) {
        AuthorTab.VIDEOS -> 0
        AuthorTab.COLLECTIONS -> 1
        AuthorTab.DYNAMICS -> 2
    }
    val pagerState = rememberPagerState(initialPage = selectedIndex, pageCount = { 3 })
    val videosListState = rememberFeedListState()
    val dynamicsListState = rememberLazyListState()
    var headerHeightPx by remember(state.mid) { mutableIntStateOf(0) }
    var headerOffsetPx by remember(state.mid) { mutableFloatStateOf(0f) }

    LaunchedEffect(headerHeightPx) {
        if (headerHeightPx > 0) {
            headerOffsetPx = headerOffsetPx.coerceIn(-headerHeightPx.toFloat(), 0f)
        }
    }

    val nestedScrollConnection = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (available.y >= 0f || headerHeightPx <= 0) return Offset.Zero
                val (next, consumedY) = computeHeaderScrollDelta(
                    currentOffsetPx = headerOffsetPx,
                    deltaY = available.y,
                    minOffsetPx = -headerHeightPx.toFloat(),
                )
                headerOffsetPx = next
                return Offset(0f, consumedY)
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (available.y <= 0f || headerHeightPx <= 0) return Offset.Zero
                val (next, consumedY) = computeHeaderScrollDelta(
                    currentOffsetPx = headerOffsetPx,
                    deltaY = available.y,
                    minOffsetPx = -headerHeightPx.toFloat(),
                )
                headerOffsetPx = next
                return Offset(0f, consumedY)
            }
        }
    }

    val headerCollapsed = headerHeightPx > 0 && headerOffsetPx < -headerHeightPx * 0.45f
    val showVideosTab = !(state.isSelf && !state.videosLoading && state.videos.isEmpty() && (state.profile.videoCount ?: 0) <= 0)

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    AnimatedVisibility(
                        visible = headerCollapsed,
                        enter = fadeIn(tween(140)),
                        exit = fadeOut(tween(120)),
                    ) {
                        Text(
                            text = state.profile.name.ifBlank { "个人主页" },
                            fontSize = 16.sp,
                            lineHeight = 20.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = SmdafIcons.Back,
                            contentDescription = "返回",
                        )
                    }
                },
            )
        },
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = (state.profileLoading || state.videosLoading) &&
                (state.videos.isNotEmpty() || state.dynamics.isNotEmpty()),
            onRefresh = { viewModel.refresh(force = true) },
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .nestedScroll(nestedScrollConnection),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clipToBounds()
                        .layout { measurable, constraints ->
                            val placeable = measurable.measure(constraints)
                            val collapsedHeight = (placeable.height + headerOffsetPx)
                                .roundToInt()
                                .coerceIn(0, placeable.height)
                            layout(placeable.width, collapsedHeight) {
                                placeable.placeRelative(0, headerOffsetPx.roundToInt())
                            }
                        },
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .onSizeChanged { headerHeightPx = it.height },
                    ) {
                        AuthorProfileHeader(
                            profile = state.profile,
                            isSelf = state.isSelf,
                            loading = state.profileLoading,
                            isFollowed = state.isFollowed,
                            followLoading = state.followLoading,
                            onToggleFollow = viewModel::toggleFollow,
                        )

                        if (state.followError != null && !state.isSelf) {
                            MessagePanel(
                                title = "关注操作未完成",
                                detail = state.followError.orEmpty(),
                                actionLabel = if (state.followRequiresLogin) "去登录" else "关闭",
                                onAction = {
                                    if (state.followRequiresLogin) {
                                        viewModel.clearFollowError()
                                        onLogin()
                                    } else {
                                        viewModel.clearFollowError()
                                    }
                                },
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                            )
                        }

                        if (state.profileError != null) {
                            MessagePanel(
                                title = "部分资料加载失败",
                                detail = state.profileError.orEmpty(),
                                actionLabel = "重试",
                                onAction = { viewModel.refresh(force = true) },
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                            )
                        }
                    }
                }

                if (!showVideosTab) {
                    CompactTabRow(
                        titles = listOf("动态"),
                        selectedIndex = 0,
                        fillWidth = false,
                        onSelect = { viewModel.selectTab(AuthorTab.DYNAMICS) },
                    )
                    AuthorDynamicsList(
                        state = state,
                        dynamicsListState = dynamicsListState,
                        onRetryDynamics = viewModel::retryDynamics,
                        onLoadMoreDynamics = viewModel::loadMoreDynamics,
                        onOpenVideo = onOpenVideo,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    CompactTabRow(
                        titles = listOf("视频", "合集", "动态"),
                        selectedIndex = selectedIndex,
                        pagerState = pagerState,
                        fillWidth = true,
                        onSelect = { idx ->
                            val tab = when (idx) {
                                0 -> AuthorTab.VIDEOS
                                1 -> AuthorTab.COLLECTIONS
                                else -> AuthorTab.DYNAMICS
                            }
                            viewModel.selectTab(tab)
                        },
                    )

                    SlideTabPager(
                        pagerState = pagerState,
                        onPageSettled = { page ->
                            val tab = when (page) {
                                0 -> AuthorTab.VIDEOS
                                1 -> AuthorTab.COLLECTIONS
                                else -> AuthorTab.DYNAMICS
                            }
                            if (state.selectedTab != tab) {
                                viewModel.selectTab(tab)
                            }
                        },
                        modifier = Modifier.weight(1f),
                    ) { page ->
                        when (page) {
                            0 -> SmdafVerticalFeedList(
                                state = videosListState,
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(top = 4.dp, bottom = 28.dp),
                                verticalArrangement = Arrangement.spacedBy(FEED_CARD_SPACING),
                            ) {
                                when {
                                    state.videosLoading && state.videos.isEmpty() -> item(key = "videos-loading") {
                                        LoadingRow()
                                    }
                                    state.videosError != null && state.videos.isEmpty() -> item(key = "videos-error") {
                                        MessagePanel(
                                            title = "投稿视频没有加载出来",
                                            detail = state.videosError.orEmpty(),
                                            actionLabel = "重试",
                                            onAction = viewModel::retryVideos,
                                            modifier = Modifier.padding(16.dp),
                                        )
                                    }
                                    state.videos.isEmpty() -> item(key = "videos-empty") {
                                        EmptyCanvas(title = "暂无视频投稿")
                                    }
                                    else -> {
                                        item(key = "videos-play-all") {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 14.dp, vertical = 6.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                            ) {
                                                Text(
                                                    text = "投稿视频 (${state.videos.size}${if (state.videosHasMore) "+" else ""})",
                                                    fontSize = 12.5.sp,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                                Surface(
                                                    shape = CircleShape,
                                                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                                                    modifier = Modifier
                                                        .clip(CircleShape)
                                                        .clickable {
                                                            val playlist = viewModel.buildUploadsPlaylist()
                                                            if (playlist != null && onOpenPlaylist != null) {
                                                                onOpenPlaylist(playlist, 0)
                                                            } else {
                                                                state.videos.firstOrNull()?.let { first ->
                                                                    onOpenVideo(first.bvid, first.coverUrl)
                                                                }
                                                            }
                                                        },
                                                ) {
                                                    Row(
                                                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                                                    ) {
                                                        Icon(
                                                            imageVector = SmdafIcons.ListVideo,
                                                            contentDescription = null,
                                                            tint = MaterialTheme.colorScheme.primary,
                                                            modifier = Modifier.size(14.dp),
                                                        )
                                                        Text(
                                                            text = "顺序播放全部",
                                                            fontSize = clampedControlSp(12f),
                                                            fontWeight = FontWeight.Medium,
                                                            color = MaterialTheme.colorScheme.primary,
                                                            maxLines = 1,
                                                            softWrap = false,
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                        items(
                                            items = state.videos,
                                            key = { "author-video-${it.bvid}" },
                                            contentType = { "youtube-video-card" },
                                        ) { video ->
                                            YouTubeVideoCard(
                                                bvid = video.bvid,
                                                title = video.title,
                                                creatorName = video.creatorName.ifBlank { state.profile.name },
                                                creatorId = video.creatorId.takeIf { it > 0L } ?: state.mid,
                                                creatorAvatar = video.creatorAvatar.ifBlank { state.profile.avatarUrl },
                                                coverUrl = video.coverUrl,
                                                durationText = video.durationText,
                                                publishedAtEpochSeconds = video.publishedAtEpochSeconds,
                                                viewCount = video.viewCount,
                                                transitionScene = "author-videos:${state.mid}",
                                                onClick = { onOpenVideo(video.bvid, video.coverUrl) },
                                            )
                                        }
                                        item(key = "videos-footer") {
                                            PaginationFooter(
                                                loadingMore = state.videosLoadingMore,
                                                hasMore = state.videosHasMore,
                                                error = state.videosError,
                                                endLabel = "已展示全部视频",
                                                itemCount = state.videos.size,
                                                onLoadMore = viewModel::loadMoreVideos,
                                                onRetry = viewModel::retryVideos,
                                            )
                                        }
                                    }
                                }
                            }
                            1 -> AuthorCollectionsTab(
                                state = state,
                                onRetry = viewModel::retryCollections,
                                onToggleCollection = viewModel::toggleCollection,
                                onToggleCollectionReverse = viewModel::toggleCollectionReverse,
                                onPlayCollection = { summary, startBvid ->
                                    val playlist = viewModel.buildCollectionPlaylist(summary, startBvid)
                                    if (playlist != null && onOpenPlaylist != null) {
                                        onOpenPlaylist(playlist, playlist.currentIndex)
                                    } else {
                                        val fallback = startBvid ?: summary.previewVideos.firstOrNull()?.bvid
                                        if (fallback != null) {
                                            onOpenVideo(fallback, summary.coverUrl)
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxSize(),
                            )
                            else -> AuthorDynamicsList(
                                state = state,
                                dynamicsListState = dynamicsListState,
                                onRetryDynamics = viewModel::retryDynamics,
                                onLoadMoreDynamics = viewModel::loadMoreDynamics,
                                onOpenVideo = onOpenVideo,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AuthorCollectionsTab(
    state: AuthorUiState,
    onRetry: () -> Unit,
    onToggleCollection: (AuthorCollectionSummary) -> Unit,
    onToggleCollectionReverse: (AuthorCollectionSummary) -> Unit,
    onPlayCollection: (AuthorCollectionSummary, String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        when {
            state.collectionsLoading && state.collections.isEmpty() -> item(key = "collections-loading") {
                LoadingRow()
            }
            state.collectionsError != null && state.collections.isEmpty() -> item(key = "collections-error") {
                MessagePanel(
                    title = "合集列表没有加载出来",
                    detail = state.collectionsError.orEmpty(),
                    actionLabel = "重试",
                    onAction = onRetry,
                )
            }
            state.collectionsLoaded && state.collections.isEmpty() -> item(key = "collections-empty") {
                EmptyCanvas(title = "暂无合集")
            }
            else -> items(
                items = state.collections,
                key = { AuthorViewModel.collectionKey(it) },
            ) { summary ->
                val key = AuthorViewModel.collectionKey(summary)
                val expanded = state.expandedCollectionKey == key
                val rawEpisodes = state.collectionVideosByKey[key] ?: summary.previewVideos
                val reverseOrder = state.collectionReverseOrderByKey[key] ?: true
                val episodes = remember(rawEpisodes, reverseOrder) {
                    if (reverseOrder) rawEpisodes.asReversed() else rawEpisodes
                }
                val isLoadingEpisodes = state.loadingCollectionKey == key

                SmdafFlatCard(
                    shape = RoundedCornerShape(16.dp),
                    cornerRadius = 16.dp,
                    modifier = Modifier.animateContentSize(
                        animationSpec = LocalSmdafDesignTokens.current.motion.quickSpatialSpring(),
                    ),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onToggleCollection(summary) }
                            .padding(12.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(96.dp)
                                    .aspectRatio(16f / 9f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant),
                            ) {
                                if (summary.coverUrl.isNotBlank()) {
                                    SizedAsyncImage(
                                        url = summary.coverUrl,
                                        widthDp = 96.dp,
                                        heightDp = 54.dp,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                }
                                Surface(
                                    color = Color.Black.copy(alpha = 0.62f),
                                    shape = RoundedCornerShape(5.dp),
                                    modifier = Modifier
                                        .align(Alignment.BottomEnd)
                                        .padding(4.dp),
                                ) {
                                    Text(
                                        text = if (summary.isSeries) "系列" else "合集",
                                        fontSize = 9.5.sp,
                                        color = Color.White,
                                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.5.dp),
                                    )
                                }
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                FadingTitle(
                                    text = summary.title,
                                    fontSize = 14.5.sp,
                                    lineHeight = 19.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 2,
                                )
                                Spacer(Modifier.height(3.dp))
                                Text(
                                    text = "共 ${summary.totalCount} 个视频",
                                    fontSize = 11.5.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Icon(
                                imageVector = if (expanded) SmdafIcons.ChevronUp else SmdafIcons.ChevronDown,
                                contentDescription = if (expanded) "收起合集" else "展开合集",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                        }

                        if (expanded) {
                            Spacer(Modifier.height(10.dp))
                            HorizontalDivider(
                                thickness = 0.5.dp,
                                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
                            )
                            Spacer(Modifier.height(8.dp))

                            if (episodes.isNotEmpty()) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Text(
                                            text = "剧集目录 (${episodes.size})",
                                            fontSize = 12.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        Row(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(6.dp))
                                                .clickable { onToggleCollectionReverse(summary) }
                                                .padding(horizontal = 5.dp, vertical = 3.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        ) {
                                            Icon(
                                                imageVector = SmdafIcons.ArrowUpDown,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onSurface,
                                                modifier = Modifier.size(13.dp),
                                            )
                                            Text(
                                                text = if (reverseOrder) "倒序" else "正序",
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Medium,
                                                color = MaterialTheme.colorScheme.onSurface,
                                            )
                                        }
                                    }
                                    TextButton(
                                        onClick = { onPlayCollection(summary, episodes.first().bvid) },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                        modifier = Modifier.height(28.dp),
                                    ) {
                                        Icon(
                                            imageVector = SmdafIcons.Play,
                                            contentDescription = null,
                                            modifier = Modifier.size(13.dp),
                                        )
                                        Spacer(Modifier.width(4.dp))
                                        Text("按当前顺序播放", fontSize = 12.sp)
                                    }
                                }
                                episodes.forEachIndexed { idx, ep ->
                                    CollectionEpisodeRow(
                                        index = idx + 1,
                                        item = ep,
                                        onClick = { onPlayCollection(summary, ep.bvid) },
                                    )
                                }
                            } else if (isLoadingEpisodes) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 12.dp),
                                    horizontalArrangement = Arrangement.Center,
                                ) {
                                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                }
                            } else {
                                Text(
                                    text = "暂未获取到合集视频",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(vertical = 6.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CollectionEpisodeRow(
    index: Int,
    item: PlaylistItem,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 7.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = index.toString().padStart(2, '0'),
            fontSize = 11.5.sp,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FadingTitle(
            text = item.title,
            fontSize = 13.sp,
            lineHeight = 17.sp,
            maxLines = 1,
            modifier = Modifier.weight(1f),
        )
        if (item.durationText.isNotBlank()) {
            Text(
                text = item.durationText,
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun AuthorDynamicsList(
    state: AuthorUiState,
    dynamicsListState: androidx.compose.foundation.lazy.LazyListState,
    onRetryDynamics: () -> Unit,
    onLoadMoreDynamics: () -> Unit,
    onOpenVideo: (String, String) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        state = dynamicsListState,
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 2.dp, bottom = 28.dp),
    ) {
        when {
            state.dynamicsLoading && state.dynamics.isEmpty() -> item(key = "dynamics-loading") {
                LoadingRow()
            }
            state.dynamicsError != null && state.dynamics.isEmpty() -> item(key = "dynamics-error") {
                MessagePanel(
                    title = "动态没有加载出来",
                    detail = state.dynamicsError.orEmpty(),
                    actionLabel = "重试",
                    onAction = onRetryDynamics,
                    modifier = Modifier.padding(16.dp),
                )
            }
            state.dynamicsLoaded && state.dynamics.isEmpty() -> item(key = "dynamics-empty") {
                EmptyCanvas(title = "暂无动态内容")
            }
            else -> {
                items(
                    items = state.dynamics,
                    key = { "author-dyn-${it.id}" },
                    contentType = { "author-dynamic" },
                ) { item ->
                    AuthorDynamicCard(
                        item = item,
                        onOpenVideo = onOpenVideo,
                    )
                }
                item(key = "dynamics-footer") {
                    PaginationFooter(
                        loadingMore = state.dynamicsLoadingMore,
                        hasMore = state.dynamicsHasMore,
                        error = state.dynamicsError,
                        endLabel = "没有更多动态了",
                        itemCount = state.dynamics.size,
                        onLoadMore = onLoadMoreDynamics,
                        onRetry = onRetryDynamics,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AuthorProfileHeader(
    profile: AuthorProfile,
    isSelf: Boolean,
    loading: Boolean,
    isFollowed: Boolean,
    followLoading: Boolean,
    onToggleFollow: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Row(
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            AuthorAvatar(avatarUrl = profile.avatarUrl, size = 72.dp)
            Column(Modifier.weight(1f)) {
                Text(
                    text = profile.name,
                    fontSize = 20.sp,
                    lineHeight = 25.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )

                val metaParts = buildList {
                    if (profile.mid > 0L) add("UID ${profile.mid}")
                    profile.followerCount?.let { add("${formatViewCount(it)} 粉丝") }
                    profile.videoCount?.let { add("$it 个视频") }
                }
                if (metaParts.isNotEmpty()) {
                    FlowRow(
                        modifier = Modifier.padding(top = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        metaParts.forEachIndexed { idx, part ->
                            Text(
                                text = if (idx == 0) part else "· $part",
                                fontSize = 12.5.sp,
                                lineHeight = 16.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                } else if (loading) {
                    Text(
                        text = "正在加载主页资料…",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }

                if (profile.sign.isNotBlank()) {
                    ExpandableText(
                        text = profile.sign,
                        collapseCharLimit = 54,
                        collapsedMaxLines = 2,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontSize = 12.5.sp,
                            lineHeight = 17.5.sp,
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        expandLabel = "...更多",
                        collapseLabel = "收起",
                        modifier = Modifier.padding(top = 6.dp),
                    )
                }

                if (!isSelf) {
                    Spacer(Modifier.height(10.dp))
                    YouTubeSubscribeButton(
                        isFollowed = isFollowed,
                        followLoading = followLoading,
                        onClick = onToggleFollow,
                    )
                }
            }
        }
    }
}

@Composable
private fun YouTubeSubscribeButton(
    isFollowed: Boolean,
    followLoading: Boolean,
    onClick: () -> Unit,
) {
    val scale = remember { Animatable(1f) }
    var initialized by remember { mutableStateOf(false) }
    LaunchedEffect(isFollowed) {
        if (!initialized) {
            initialized = true
            return@LaunchedEffect
        }
        scale.animateTo(0.92f, tween(70))
        scale.animateTo(
            1f,
            spring(
                dampingRatio = Spring.DampingRatioMediumBouncy,
                stiffness = Spring.StiffnessMedium,
            ),
        )
    }

    val containerColor by animateColorAsState(
        targetValue = if (isFollowed) {
            MaterialTheme.colorScheme.surfaceVariant
        } else {
            MaterialTheme.colorScheme.onSurface
        },
        animationSpec = tween(180),
        label = "subscribe-bg",
    )
    val contentColor by animateColorAsState(
        targetValue = if (isFollowed) {
            MaterialTheme.colorScheme.onSurface
        } else {
            MaterialTheme.colorScheme.surface
        },
        animationSpec = tween(180),
        label = "subscribe-fg",
    )

    Surface(
        color = containerColor,
        contentColor = contentColor,
        shape = CircleShape,
        modifier = Modifier
            .height(34.dp)
            .graphicsLayer {
                scaleX = scale.value
                scaleY = scale.value
            }
            .animateContentSize(
                animationSpec = spring(
                    dampingRatio = Spring.DampingRatioNoBouncy,
                    stiffness = 500f,
                    visibilityThreshold = IntSize.VisibilityThreshold,
                ),
            )
            .clip(CircleShape)
            .clickable(enabled = !followLoading, onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            if (followLoading) {
                CircularProgressIndicator(
                    modifier = Modifier.size(14.dp),
                    strokeWidth = 2.dp,
                    color = contentColor,
                )
            } else {
                AnimatedVisibility(
                    visible = isFollowed,
                    enter = fadeIn(tween(150)) + scaleIn(tween(160), initialScale = 0.6f),
                    exit = fadeOut(tween(100)),
                ) {
                    Icon(
                        imageVector = SmdafIcons.Check,
                        contentDescription = null,
                        tint = contentColor,
                        modifier = Modifier.size(15.dp),
                    )
                }
                Text(
                    text = if (isFollowed) "已关注" else "关注",
                    fontSize = fixedControlSp(13f),
                    lineHeight = fixedControlSp(16.25f),
                    fontWeight = FontWeight.SemiBold,
                    color = contentColor,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

@Composable
private fun AuthorDynamicCard(
    item: AuthorDynamicItem,
    onOpenVideo: (String, String) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AuthorAvatar(avatarUrl = item.authorAvatar, size = 34.dp)
            Column(Modifier.weight(1f)) {
                Text(
                    text = item.authorName.ifBlank { "UP 主" },
                    fontSize = 13.5.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val timeText = item.publishedText.ifBlank {
                    relativePublishedTime(item.publishedAtEpochSeconds)
                }
                Text(
                    text = timeText,
                    fontSize = 11.sp,
                    lineHeight = 14.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant,
                shape = RoundedCornerShape(5.dp),
            ) {
                Text(
                    text = item.typeLabel,
                    fontSize = 10.5.sp,
                    lineHeight = 14.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }

        if (item.text.isNotBlank()) {
            ExpandableText(
                text = item.text,
                collapseCharLimit = 120,
                collapsedMaxLines = 4,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontSize = 14.sp,
                    lineHeight = 20.5.sp,
                ),
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(top = 8.dp),
            )
        }

        if (item.videoBvid.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            DynamicVideoAttachment(
                bvid = item.videoBvid,
                transitionScene = "author-dyn:${item.id}",
                title = item.videoTitle.ifBlank { "查看视频" },
                coverUrl = item.videoCoverUrl,
                durationText = item.videoDurationText,
                onClick = { onOpenVideo(item.videoBvid, item.videoCoverUrl) },
            )
        }

        if (item.imageUrls.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            DynamicImageGallery(urls = item.imageUrls)
        }

        if (item.type == AuthorDynamicType.FORWARD &&
            (item.forwardText.isNotBlank() || item.forwardVideoBvid.isNotBlank() || item.forwardAuthorName.isNotBlank())
        ) {
            Spacer(Modifier.height(8.dp))
            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(10.dp)) {
                    if (item.forwardAuthorName.isNotBlank()) {
                        Text(
                            text = "@${item.forwardAuthorName}",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    if (item.forwardText.isNotBlank()) {
                        ExpandableText(
                            text = item.forwardText,
                            collapseCharLimit = 80,
                            collapsedMaxLines = 3,
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontSize = 13.sp,
                                lineHeight = 18.5.sp,
                            ),
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                    if (item.forwardVideoBvid.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        DynamicVideoAttachment(
                            bvid = item.forwardVideoBvid,
                            transitionScene = "author-dyn-fwd:${item.id}",
                            title = item.forwardVideoTitle.ifBlank { "查看原视频" },
                            coverUrl = item.forwardCoverUrl,
                            durationText = "",
                            onClick = { onOpenVideo(item.forwardVideoBvid, item.forwardCoverUrl) },
                        )
                    }
                }
            }
        }

        HorizontalDivider(
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f),
            modifier = Modifier.padding(top = 12.dp),
        )
    }
}

@Composable
private fun DynamicVideoAttachment(
    bvid: String,
    transitionScene: String,
    title: String,
    coverUrl: String,
    durationText: String,
    onClick: () -> Unit,
) {
    val transitionKey = videoCoverTransitionKey(transitionScene, bvid)
    val handleClick = rememberVideoCoverClick(
        bvid = bvid,
        transitionKey = transitionKey,
        coverUrl = coverUrl,
        widthDp = 320.dp,
        heightDp = 180.dp,
        onClick = onClick,
    )
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = handleClick),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            SharedVideoCover(
                coverUrl = coverUrl,
                widthDp = 320.dp,
                heightDp = 180.dp,
                shape = RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp),
                transitionKey = transitionKey,
                durationText = durationText,
                compactBadge = true,
                badgePadding = 6.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(
                    imageVector = SmdafIcons.Play,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(38.dp)
                        .clip(RoundedCornerShape(19.dp))
                        .background(Color.Black.copy(alpha = 0.52f))
                        .padding(7.dp),
                )
            }
            FadingTitle(
                text = title,
                fontSize = 13.5.sp,
                lineHeight = 18.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            )
        }
    }
}

@Composable
private fun DynamicImageGallery(urls: List<String>) {
    val shown = urls.take(9)
    if (shown.size == 1) {
        SizedAsyncImage(
            url = shown.first(),
            widthDp = 360.dp,
            heightDp = 202.dp,
            resolutionMultiplier = 1.25f,
            minEdgePx = 720,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentScale = ContentScale.Crop,
        )
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        shown.chunked(3).forEach { rowUrls ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                rowUrls.forEach { url ->
                    SizedAsyncImage(
                        url = url,
                        widthDp = 120.dp,
                        heightDp = 120.dp,
                        resolutionMultiplier = 1.5f,
                        minEdgePx = 360,
                        modifier = Modifier
                            .weight(1f)
                            .aspectRatio(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                        contentScale = ContentScale.Crop,
                    )
                }
                repeat(3 - rowUrls.size) {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun LoadingRow() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 36.dp),
        horizontalArrangement = Arrangement.Center,
    ) {
        CircularProgressIndicator()
    }
}

@Composable
private fun PaginationFooter(
    loadingMore: Boolean,
    hasMore: Boolean,
    error: String?,
    endLabel: String,
    itemCount: Int,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
) {
    LaunchedEffect(itemCount, hasMore, loadingMore, error) {
        if (hasMore && !loadingMore && error == null) {
            onLoadMore()
        }
    }
    when {
        error != null -> MessagePanel(
            title = "加载更多未完成",
            detail = error,
            actionLabel = "重试",
            onAction = onRetry,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
        )
        loadingMore -> Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 18.dp),
            horizontalArrangement = Arrangement.Center,
        ) {
            CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
        }
        hasMore -> Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 10.dp),
            horizontalArrangement = Arrangement.Center,
        ) {
            TextButton(onClick = onLoadMore) {
                Text("加载更多")
            }
        }
        else -> Text(
            text = endLabel,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 18.dp),
        )
    }
}
