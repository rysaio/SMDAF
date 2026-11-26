package com.smdaf.app.feature.home

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smdaf.app.domain.AuthorCollectionSummary
import com.smdaf.app.domain.PlaybackPlaylist
import com.smdaf.app.domain.PlaylistItem
import com.smdaf.app.ui.components.AuthorAvatar
import com.smdaf.app.ui.components.EmptyCanvas
import com.smdaf.app.ui.components.MessagePanel
import com.smdaf.app.ui.components.SizedAsyncImage
import com.smdaf.app.ui.components.VideoDurationBadge
import com.smdaf.app.ui.designsystem.SmdafFrostedTopBar
import com.smdaf.app.ui.designsystem.SmdafIcons
import com.smdaf.app.ui.designsystem.SmdafMotion
import com.smdaf.app.ui.designsystem.SmdafPullToRefreshBox
import com.smdaf.app.ui.designsystem.SmdafShimmerBox
import com.smdaf.app.ui.designsystem.SmdafSquircleShape
import com.smdaf.app.ui.relativePublishedTime
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter

@Composable
fun FollowingScreen(
    viewModel: HomeViewModel,
    contentPadding: PaddingValues,
    onOpenVideo: (String, String) -> Unit,
    @Suppress("UNUSED_PARAMETER") onOpenAuthor: (Long, String, String) -> Unit = { _, _, _ -> },
    onOpenPlaylist: ((PlaybackPlaylist, Int) -> Unit)? = null,
    onLogin: () -> Unit,
    @Suppress("UNUSED_PARAMETER") onSettings: () -> Unit = {},
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    FollowingScreenContent(
        state = state,
        contentPadding = contentPadding,
        onRefresh = viewModel::refresh,
        onSelectAuthor = viewModel::selectAuthor,
        onLoadMoreFollowing = viewModel::loadMoreFollowing,
        onLoadMoreAuthorVideos = viewModel::loadMoreAuthorVideos,
        onOpenVideo = onOpenVideo,
        onOpenCollection = viewModel::openCollection,
        onCloseCollection = viewModel::closeCollection,
        onLoadMoreExpandedCollection = viewModel::loadMoreExpandedCollection,
        onOpenExpandedItem = { expanded, item ->
            val playlist = viewModel.buildCollectionPlaylist(expanded, item.bvid)
            if (playlist != null && onOpenPlaylist != null) {
                onOpenPlaylist(playlist, playlist.currentIndex)
            } else {
                onOpenVideo(item.bvid, item.coverUrl)
            }
        },
        onLogin = onLogin,
    )
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
internal fun FollowingScreenContent(
    state: HomeUiState,
    contentPadding: PaddingValues,
    onRefresh: () -> Unit,
    onSelectAuthor: (String) -> Unit,
    onLoadMoreFollowing: () -> Unit,
    onLoadMoreAuthorVideos: (Long) -> Unit,
    onOpenVideo: (String, String) -> Unit,
    onOpenCollection: (com.smdaf.app.domain.SubscriptionVideo, AuthorCollectionSummary) -> Unit,
    onCloseCollection: () -> Unit,
    onLoadMoreExpandedCollection: () -> Unit,
    onOpenExpandedItem: (ExpandedHomeCollection, PlaylistItem) -> Unit,
    onLogin: () -> Unit,
) {
    val authorRowState = rememberLazyListState()
    val latestState by rememberUpdatedState(state)
    var lastTriggeredAuthorCount by remember(state.lastRefreshedEpochMillis) { mutableIntStateOf(-1) }
    val density = LocalDensity.current
    val containerWidthPx = LocalWindowInfo.current.containerSize.width
    val screenWidth = with(density) { containerWidthPx.toDp() }
    val coverWidth = (screenWidth - 32.dp).coerceAtLeast(180.dp)
    val coverHeight = coverWidth * 9f / 16f

    BackHandler(enabled = state.expandedCollection != null) {
        onCloseCollection()
    }

    LaunchedEffect(authorRowState, state.loggedIn, state.lastRefreshedEpochMillis) {
        if (!state.loggedIn) return@LaunchedEffect
        snapshotFlow {
            val info = authorRowState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            val total = info.totalItemsCount
            val current = latestState
            val count = current.authorSections.size
            val shouldTrigger = current.loggedIn &&
                current.followingHasMore &&
                !current.loadingMoreFollowing &&
                !current.refreshing &&
                total > 0 &&
                lastVisible >= total - 4 &&
                count != lastTriggeredAuthorCount
            if (shouldTrigger) count else -1
        }
            .distinctUntilChanged()
            .filter { it >= 0 }
            .collect { count ->
                lastTriggeredAuthorCount = count
                onLoadMoreFollowing()
            }
    }

    SharedTransitionLayout(modifier = Modifier.fillMaxSize()) {
        AnimatedContent(
            targetState = state.expandedCollection,
            contentKey = { it?.transitionKey ?: "__home_feed__" },
            transitionSpec = {
                if (targetState != null) {
                    val enter = fadeIn(tween(SmdafMotion.StandardFadeInMillis, easing = FastOutSlowInEasing))
                    val exit = fadeOut(tween(SmdafMotion.StandardFadeOutMillis, easing = FastOutSlowInEasing)) +
                        scaleOut(
                            targetScale = 0.98f,
                            animationSpec = tween(SmdafMotion.StandardFadeInMillis, easing = FastOutSlowInEasing),
                        )
                    enter.togetherWith(exit).apply {
                        targetContentZIndex = 2f
                    }
                } else {
                    val enter = fadeIn(tween(SmdafMotion.StandardFadeInMillis, easing = FastOutSlowInEasing)) +
                        scaleIn(
                            initialScale = 0.98f,
                            animationSpec = tween(SmdafMotion.StandardFadeInMillis, easing = FastOutSlowInEasing),
                        )
                    val exit = fadeOut(tween(SmdafMotion.StandardFadeOutMillis, easing = FastOutSlowInEasing))
                    enter.togetherWith(exit).apply {
                        targetContentZIndex = 0f
                    }
                }
            },
            label = "home-collection-expand",
        ) { expanded ->
            if (expanded == null) {
                HomeFeedContent(
                    sharedTransitionScope = this@SharedTransitionLayout,
                    animatedVisibilityScope = this@AnimatedContent,
                    state = state,
                    authorRowState = authorRowState,
                    contentPadding = contentPadding,
                    coverWidth = coverWidth,
                    coverHeight = coverHeight,
                    onRefresh = {
                        lastTriggeredAuthorCount = -1
                        onRefresh()
                    },
                    onSelectAuthor = onSelectAuthor,
                    onLoadMoreAuthorVideos = onLoadMoreAuthorVideos,
                    onOpenVideo = onOpenVideo,
                    onOpenCollection = onOpenCollection,
                    onLogin = onLogin,
                )
            } else {
                HomeCollectionOverlay(
                    sharedTransitionScope = this@SharedTransitionLayout,
                    animatedVisibilityScope = this@AnimatedContent,
                    expanded = expanded,
                    coverWidth = coverWidth,
                    coverHeight = coverHeight,
                    onClose = onCloseCollection,
                    onLoadMore = onLoadMoreExpandedCollection,
                    onOpenItem = { item -> onOpenExpandedItem(expanded, item) },
                )
            }
        }
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun HomeFeedContent(
    sharedTransitionScope: SharedTransitionScope,
    animatedVisibilityScope: AnimatedVisibilityScope,
    state: HomeUiState,
    authorRowState: LazyListState,
    contentPadding: PaddingValues,
    coverWidth: Dp,
    coverHeight: Dp,
    onRefresh: () -> Unit,
    onSelectAuthor: (String) -> Unit,
    onLoadMoreAuthorVideos: (Long) -> Unit,
    onOpenVideo: (String, String) -> Unit,
    onOpenCollection: (com.smdaf.app.domain.SubscriptionVideo, AuthorCollectionSummary) -> Unit,
    onLogin: () -> Unit,
) {
    val hazeState = rememberHazeState()
    val density = LocalDensity.current
    val statusBarTop = WindowInsets.safeDrawing.only(WindowInsetsSides.Top)
        .asPaddingValues()
        .calculateTopPadding()
    val bottomSafeInset = WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)
        .asPaddingValues()
        .calculateBottomPadding()
    val selectedAuthor = state.selectedAuthor
    val videoListState = rememberLazyListState()
    var topBarHeightPx by remember { mutableIntStateOf(0) }
    val showAuthorStrip = state.loggedIn && state.authorSections.isNotEmpty()
    val topBarHeightDp = when {
        !showAuthorStrip -> statusBarTop
        topBarHeightPx > 0 -> with(density) { topBarHeightPx.toDp() }
        else -> statusBarTop + 88.dp
    }

    LaunchedEffect(selectedAuthor?.sectionKey) {
        if (videoListState.firstVisibleItemIndex != 0 || videoListState.firstVisibleItemScrollOffset != 0) {
            videoListState.scrollToItem(0)
        }
    }

    val latestAuthor by rememberUpdatedState(selectedAuthor)
    LaunchedEffect(videoListState, selectedAuthor?.sectionKey) {
        snapshotFlow {
            val author = latestAuthor ?: return@snapshotFlow false
            val info = videoListState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            val total = info.totalItemsCount
            author.mid > 0L &&
                author.hasMore &&
                !author.loadingMore &&
                author.error == null &&
                total > 0 &&
                lastVisible >= total - 4
        }
            .distinctUntilChanged()
            .filter { it }
            .collect {
                latestAuthor?.let { onLoadMoreAuthorVideos(it.mid) }
            }
    }

    val headerFrostedTarget by remember(videoListState) {
        derivedStateOf {
            if (videoListState.firstVisibleItemIndex > 0) 1f
            else (videoListState.firstVisibleItemScrollOffset / 32f).coerceIn(0f, 1f)
        }
    }
    val headerFrosted by animateFloatAsState(
        targetValue = headerFrostedTarget,
        animationSpec = tween(durationMillis = SmdafMotion.QuickFadeMillis),
        label = "home-top-frosted",
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        SmdafPullToRefreshBox(
            isRefreshing = state.refreshing && state.authorSections.isNotEmpty(),
            onRefresh = onRefresh,
            hazeState = hazeState,
            topIndicatorPadding = topBarHeightDp,
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
        ) {
            val bottomPadding = contentPadding.calculateBottomPadding() + bottomSafeInset + 28.dp
            when {
                state.checkingAccount || (state.authorSections.isEmpty() && state.refreshing) -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .hazeSource(state = hazeState)
                            .padding(top = topBarHeightDp, bottom = bottomPadding),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(strokeWidth = 2.5.dp)
                    }
                }
                !state.loggedIn -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .hazeSource(state = hazeState)
                            .padding(top = topBarHeightDp + 24.dp, bottom = bottomPadding),
                    ) {
                        EmptyCanvas(
                            title = "登录 B 站",
                            actionLabel = "登录",
                            onAction = onLogin,
                        )
                    }
                }
                state.authorSections.isEmpty() -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .hazeSource(state = hazeState)
                            .padding(
                                start = 16.dp,
                                end = 16.dp,
                                top = topBarHeightDp + 24.dp,
                                bottom = bottomPadding,
                            ),
                    ) {
                        if (state.error != null) {
                            MessagePanel(
                                title = "同步失败",
                                detail = state.error,
                                actionLabel = "重试",
                                onAction = onRefresh,
                            )
                        } else {
                            EmptyCanvas(title = "暂无关注")
                        }
                    }
                }
                selectedAuthor != null -> {
                    LazyColumn(
                        state = videoListState,
                        modifier = Modifier
                            .fillMaxSize()
                            .hazeSource(state = hazeState),
                        contentPadding = PaddingValues(
                            top = topBarHeightDp + 12.dp,
                            bottom = bottomPadding,
                        ),
                        verticalArrangement = Arrangement.spacedBy(28.dp),
                    ) {
                        if (state.error != null) {
                            item(key = "home-error", contentType = "error") {
                                MessagePanel(
                                    title = "同步失败",
                                    detail = state.error,
                                    actionLabel = "重试",
                                    onAction = onRefresh,
                                    modifier = Modifier.padding(horizontal = 16.dp),
                                )
                            }
                        }

                        when {
                            state.selectedAuthorEntries.isEmpty() &&
                                (selectedAuthor.initialLoading || selectedAuthor.loadingMore) -> {
                                items(count = 2, key = { idx -> "video-skeleton-$idx" }) {
                                    FramelessVideoSkeleton(modifier = Modifier.padding(horizontal = 16.dp))
                                }
                            }
                            state.selectedAuthorEntries.isEmpty() && selectedAuthor.error != null -> {
                                item(key = "author-error", contentType = "error") {
                                    MessagePanel(
                                        title = "加载失败",
                                        detail = selectedAuthor.error,
                                        actionLabel = "重试",
                                        onAction = { onLoadMoreAuthorVideos(selectedAuthor.mid) },
                                        modifier = Modifier.padding(horizontal = 16.dp),
                                    )
                                }
                            }
                            state.selectedAuthorEntries.isEmpty() -> {
                                item(key = "author-empty", contentType = "empty") {
                                    EmptyCanvas(title = "暂无投稿")
                                }
                            }
                            else -> {
                                items(
                                    items = state.selectedAuthorEntries,
                                    key = { entry -> "${selectedAuthor.sectionKey}:${entry.video.bvid}" },
                                    contentType = { entry ->
                                        if (entry.collection != null) "video-with-collection" else "video-only"
                                    },
                                ) { entry ->
                                    AuthorVideoEntryBlock(
                                        sharedTransitionScope = sharedTransitionScope,
                                        animatedVisibilityScope = animatedVisibilityScope,
                                        entry = entry,
                                        coverWidth = coverWidth,
                                        coverHeight = coverHeight,
                                        onOpenVideo = { onOpenVideo(entry.video.bvid, entry.video.coverUrl) },
                                        onOpenCollection = { col -> onOpenCollection(entry.video, col) },
                                    )
                                }

                                if (selectedAuthor.loadingMore) {
                                    item(key = "author-loading-more", contentType = "loading-more") {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(vertical = 8.dp),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(18.dp),
                                                strokeWidth = 2.dp,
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

        if (showAuthorStrip) {
            SmdafFrostedTopBar(
                hazeState = hazeState,
                frostedFraction = headerFrosted,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .onSizeChanged { topBarHeightPx = it.height },
            ) {
                AuthorAvatarStrip(
                    authors = state.authorSections,
                    selectedKey = selectedAuthor?.sectionKey,
                    listState = authorRowState,
                    loadingMore = state.loadingMoreFollowing,
                    onSelect = onSelectAuthor,
                )
            }
        }
    }
}

@Composable
private fun AuthorAvatarStrip(
    authors: List<FollowingAuthorSection>,
    selectedKey: String?,
    listState: LazyListState,
    loadingMore: Boolean,
    onSelect: (String) -> Unit,
) {
    LazyRow(
        state = listState,
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.Top,
    ) {
        items(
            items = authors,
            key = { it.sectionKey },
            contentType = { "author-avatar" },
        ) { author ->
            val selected = author.sectionKey == selectedKey
            AuthorAvatarItem(
                author = author,
                selected = selected,
                onClick = { onSelect(author.sectionKey) },
            )
        }
        if (loadingMore) {
            item(key = "authors-loading-more") {
                Box(
                    modifier = Modifier
                        .height(54.dp)
                        .padding(horizontal = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 1.8.dp,
                    )
                }
            }
        }
    }
}

@Composable
private fun AuthorAvatarItem(
    author: FollowingAuthorSection,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val scale by animateFloatAsState(
        targetValue = if (selected) 1.05f else 0.97f,
        animationSpec = SmdafMotion.quickSpatialSpring(),
        label = "avatar-scale",
    )
    val contentAlpha by animateFloatAsState(
        targetValue = if (selected) 1f else 0.82f,
        animationSpec = tween(durationMillis = SmdafMotion.QuickFadeMillis),
        label = "avatar-alpha",
    )
    val ringColor = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent

    Column(
        modifier = Modifier
            .width(58.dp)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                alpha = contentAlpha
            },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(54.dp)
                .border(width = 2.dp, color = ringColor, shape = CircleShape)
                .padding(3.dp),
            contentAlignment = Alignment.Center,
        ) {
            AuthorAvatar(
                avatarUrl = author.creatorAvatar,
                size = 48.dp,
            )
        }
        Spacer(Modifier.height(5.dp))
        Text(
            text = author.creatorName,
            fontSize = 11.sp,
            lineHeight = 14.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun AuthorVideoEntryBlock(
    sharedTransitionScope: SharedTransitionScope,
    animatedVisibilityScope: AnimatedVisibilityScope,
    entry: HomeVideoEntry,
    coverWidth: Dp,
    coverHeight: Dp,
    onOpenVideo: () -> Unit,
    onOpenCollection: (AuthorCollectionSummary) -> Unit,
) {
    val video = entry.video
    val coverShape = remember { SmdafSquircleShape(14.dp) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onOpenVideo,
                ),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .clip(coverShape)
                    .background(MaterialTheme.colorScheme.surfaceVariant),
            ) {
                SizedAsyncImage(
                    url = video.coverUrl,
                    widthDp = coverWidth,
                    heightDp = coverHeight,
                    modifier = Modifier.fillMaxSize(),
                )
                VideoDurationBadge(
                    text = video.durationText,
                    compact = false,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(8.dp),
                )
            }

            Spacer(Modifier.height(10.dp))

            Text(
                text = video.title,
                fontSize = 16.sp,
                lineHeight = 22.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )

            if (video.publishedAtEpochSeconds > 0L) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = relativePublishedTime(video.publishedAtEpochSeconds),
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }

        val collection = entry.collection
        if (collection != null) {
            Spacer(Modifier.height(12.dp))
            AttachedCollectionPlaylist(
                sharedTransitionScope = sharedTransitionScope,
                animatedVisibilityScope = animatedVisibilityScope,
                transitionKey = entry.playlistTransitionKey,
                collection = collection,
                previewVideos = entry.collectionPreviewVideos,
                onClick = { onOpenCollection(collection) },
            )
        }
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun AttachedCollectionPlaylist(
    sharedTransitionScope: SharedTransitionScope,
    animatedVisibilityScope: AnimatedVisibilityScope,
    transitionKey: String,
    collection: AuthorCollectionSummary,
    previewVideos: List<PlaylistItem>,
    onClick: () -> Unit,
) {
    val thumbShape = remember { SmdafSquircleShape(8.dp) }
    val shownPreviews = remember(previewVideos) { previewVideos.take(4) }

    val containerModifier = with(sharedTransitionScope) {
        Modifier
            .fillMaxWidth()
            .sharedBounds(
                sharedContentState = rememberSharedContentState("playlist-container-$transitionKey"),
                animatedVisibilityScope = animatedVisibilityScope,
                enter = fadeIn(tween(SmdafMotion.StandardFadeInMillis, easing = FastOutSlowInEasing)),
                exit = fadeOut(tween(SmdafMotion.StandardFadeOutMillis, easing = FastOutSlowInEasing)),
                boundsTransform = SmdafMotion.WalletBoundsTransform,
                resizeMode = SharedTransitionScope.ResizeMode.RemeasureToBounds,
            )
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
    }

    Column(modifier = containerModifier) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = SmdafIcons.ListVideo,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(15.dp),
            )
            Text(
                text = collection.title,
                fontSize = 13.5.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            val total = maxOf(collection.totalCount, previewVideos.size)
            if (total > 0) {
                Text(
                    text = "$total",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
            Spacer(Modifier.weight(1f))
            Icon(
                imageVector = SmdafIcons.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(15.dp),
            )
        }

        if (shownPreviews.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                shownPreviews.forEachIndexed { index, item ->
                    val thumbModifier = if (index == 0) {
                        with(sharedTransitionScope) {
                            Modifier
                                .weight(1f)
                                .aspectRatio(16f / 9f)
                                .sharedElement(
                                    sharedContentState = rememberSharedContentState("playlist-cover-$transitionKey"),
                                    animatedVisibilityScope = animatedVisibilityScope,
                                    boundsTransform = SmdafMotion.WalletBoundsTransform,
                                )
                                .clip(thumbShape)
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                        }
                    } else {
                        Modifier
                            .weight(1f)
                            .aspectRatio(16f / 9f)
                            .clip(thumbShape)
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                    }
                    Box(modifier = thumbModifier) {
                        SizedAsyncImage(
                            url = item.coverUrl,
                            widthDp = 96.dp,
                            heightDp = 54.dp,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
                val emptySlots = (4 - shownPreviews.size).coerceAtLeast(0)
                repeat(emptySlots) {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun FramelessVideoSkeleton(modifier: Modifier = Modifier) {
    val coverShape = remember { SmdafSquircleShape(14.dp) }
    Column(modifier = modifier.fillMaxWidth()) {
        SmdafShimmerBox(
            shape = coverShape,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f),
        )
        Spacer(Modifier.height(10.dp))
        SmdafShimmerBox(
            shape = RoundedCornerShape(6.dp),
            modifier = Modifier
                .fillMaxWidth(0.82f)
                .height(18.dp),
        )
        Spacer(Modifier.height(6.dp))
        SmdafShimmerBox(
            shape = RoundedCornerShape(6.dp),
            modifier = Modifier
                .fillMaxWidth(0.32f)
                .height(13.dp),
        )
    }
}
