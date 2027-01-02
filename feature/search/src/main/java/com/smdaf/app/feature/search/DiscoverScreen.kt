package com.smdaf.app.feature.search

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smdaf.app.domain.DiscoverFeedItem
import com.smdaf.app.ui.components.DiscoverVerticalGroupCard
import com.smdaf.app.ui.components.DiscoverVideoCard
import com.smdaf.app.ui.components.DiscoverVideoCardSkeleton
import com.smdaf.app.ui.components.EmptyCanvas
import com.smdaf.app.ui.components.FeedChromeState
import com.smdaf.app.ui.components.MessagePanel
import com.smdaf.app.ui.components.discoverFeedBackgroundColor
import com.smdaf.app.ui.components.discoverVideoCardContainerColor
import com.smdaf.app.ui.components.rememberFeedChromeNestedScroll
import com.smdaf.app.ui.components.shouldCollapseTopBar

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiscoverScreen(
    viewModel: DiscoverViewModel,
    contentPadding: PaddingValues,
    topContentPadding: Dp,
    chromeState: FeedChromeState?,
    isActive: Boolean,
    dualColumn: Boolean = false,
    scrollToTopNonce: Int = 0,
    bottomReselectNonce: Int = 0,
    onOpenVideo: (String, String) -> Unit,
    onOpenAuthor: (Long, String, String) -> Unit = { _, _, _ -> },
    onLogin: () -> Unit = {},
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val gridState = rememberLazyStaggeredGridState()
    var handledScrollToTopNonce by rememberSaveable { mutableIntStateOf(0) }
    var handledBottomReselectNonce by rememberSaveable { mutableIntStateOf(0) }
    var handledRefreshGeneration by rememberSaveable { mutableIntStateOf(0) }
    val feedBackground = discoverFeedBackgroundColor()
    val cardColor = discoverVideoCardContainerColor()
    val density = LocalDensity.current
    val collapseThresholdPx = remember(density, topContentPadding) {
        with(density) { topContentPadding.toPx() }
    }

    LaunchedEffect(isActive) {
        if (isActive) viewModel.ensureLoaded()
    }
    LaunchedEffect(isActive, scrollToTopNonce) {
        if (isActive && scrollToTopNonce > handledScrollToTopNonce) {
            handledScrollToTopNonce = scrollToTopNonce
            if (gridState.firstVisibleItemIndex != 0 || gridState.firstVisibleItemScrollOffset != 0) {
                gridState.animateScrollToItem(0)
            }
        }
    }
    LaunchedEffect(isActive, bottomReselectNonce) {
        if (isActive && bottomReselectNonce > handledBottomReselectNonce) {
            handledBottomReselectNonce = bottomReselectNonce
            if (gridState.firstVisibleItemIndex != 0 || gridState.firstVisibleItemScrollOffset != 0) {
                gridState.animateScrollToItem(0)
            }
            viewModel.refresh(force = true)
        }
    }
    LaunchedEffect(state.refreshGeneration) {
        if (state.refreshGeneration > handledRefreshGeneration) {
            handledRefreshGeneration = state.refreshGeneration
            if (gridState.firstVisibleItemIndex != 0 || gridState.firstVisibleItemScrollOffset != 0) {
                gridState.scrollToItem(0)
            }
        }
    }

    val isAtTop by remember(gridState) {
        derivedStateOf {
            gridState.firstVisibleItemIndex == 0 && gridState.firstVisibleItemScrollOffset <= 4
        }
    }
    val isAtBottom by remember(gridState) {
        derivedStateOf {
            val total = gridState.layoutInfo.totalItemsCount
            total > 0 && !gridState.canScrollForward
        }
    }
    val shouldCollapse by remember(gridState, collapseThresholdPx) {
        derivedStateOf {
            shouldCollapseTopBar(
                firstVisibleItemIndex = gridState.firstVisibleItemIndex,
                firstVisibleItemScrollOffset = gridState.firstVisibleItemScrollOffset,
                thresholdPx = collapseThresholdPx,
            )
        }
    }
    val chromeNestedScroll = rememberFeedChromeNestedScroll(
        chromeState = if (isActive) chromeState else null,
        isAtTopProvider = {
            gridState.firstVisibleItemIndex == 0 && gridState.firstVisibleItemScrollOffset <= 4
        },
    )

    val nearEnd by remember(gridState) {
        derivedStateOf {
            val info = gridState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: -1
            last >= 2 && last >= info.totalItemsCount - 10
        }
    }
    val hasVisibleFeedItems = if (dualColumn) state.items.isNotEmpty() else state.singleColumnEntries.isNotEmpty()
    LaunchedEffect(
        nearEnd,
        isActive,
        isAtBottom,
        hasVisibleFeedItems,
        state.items.size,
        state.hasMore,
        state.loadingMore,
        state.refreshing,
        state.loadMoreError,
    ) {
        if (isActive &&
            (nearEnd || isAtBottom || !hasVisibleFeedItems) &&
            state.items.isNotEmpty() &&
            state.hasMore &&
            !state.loadingMore &&
            !state.refreshing &&
            state.loadMoreError == null
        ) {
            viewModel.loadMore()
        }
    }

    // 底部加载曾短暂受阻时，用户再次向底滑动即自动重试
    LaunchedEffect(isActive, isAtBottom, gridState.isScrollInProgress, state.loadMoreError) {
        if (isActive &&
            isAtBottom &&
            gridState.isScrollInProgress &&
            state.loadMoreError != null &&
            !state.loadingMore
        ) {
            viewModel.loadMore(forceRetry = true)
        }
    }

    LaunchedEffect(isActive, shouldCollapse) {
        if (isActive) chromeState?.updateTopBarCollapsed(shouldCollapse)
    }
    LaunchedEffect(isActive, isAtTop) {
        if (isActive && isAtTop) chromeState?.showBottomBar()
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(feedBackground),
    ) {
        when {
            state.items.isEmpty() && !state.refreshing && state.requiresLogin -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(
                            start = 16.dp,
                            end = 16.dp,
                            top = topContentPadding + 24.dp,
                            bottom = contentPadding.calculateBottomPadding(),
                        ),
                ) {
                    MessagePanel(
                        title = "登录哔哩哔哩",
                        detail = "登录后展示 B 站网页端推荐",
                        actionLabel = "去登录",
                        onAction = onLogin,
                    )
                }
            }
            state.items.isEmpty() && !state.refreshing && state.error != null -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(
                            start = 16.dp,
                            end = 16.dp,
                            top = topContentPadding + 24.dp,
                            bottom = contentPadding.calculateBottomPadding(),
                        ),
                ) {
                    MessagePanel(
                        title = "发现页加载失败",
                        detail = state.error.orEmpty(),
                        actionLabel = "重试",
                        onAction = { viewModel.refresh(force = true) },
                    )
                }
            }
            state.items.isEmpty() && state.initialized && !state.refreshing -> {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(
                            start = 16.dp,
                            end = 16.dp,
                            top = topContentPadding + 24.dp,
                            bottom = contentPadding.calculateBottomPadding(),
                        ),
                ) {
                    EmptyCanvas(
                        title = "暂无推荐",
                        detail = "稍后下拉刷新试试。",
                    )
                }
            }
            else -> {
                val pullState = rememberPullToRefreshState()
                val columnGap = 5.dp
                val sidePadding = if (dualColumn) columnGap else 0.dp
                val coverWidth = if (dualColumn) (maxWidth - sidePadding * 2 - columnGap) / 2 else maxWidth
                val renderCard: @Composable (DiscoverFeedItem, Boolean) -> Unit = { item, vertical ->
                    val video = item.candidate
                    DiscoverVideoCard(
                        containerColor = cardColor,
                        compact = dualColumn,
                        coverWidth = coverWidth,
                        isVertical = vertical,
                        bvid = video.bvid,
                        title = video.title,
                        creatorName = video.creatorName,
                        creatorId = video.creatorId,
                        creatorAvatar = video.creatorAvatar,
                        coverUrl = video.coverUrl,
                        durationText = video.durationText,
                        publishedAtEpochSeconds = video.publishedAtEpochSeconds,
                        viewCount = video.stat.view,
                        transitionScene = "discover",
                        onClick = { onOpenVideo(video.bvid, video.coverUrl) },
                        onCreatorClick = if (video.creatorId > 0L) ({ onOpenAuthor(video.creatorId, video.creatorName, video.creatorAvatar) }) else null,
                        onInterested = if (state.inAppRecommendEnabled) ({ viewModel.markInterested(item) }) else null,
                        onNotInterested = { viewModel.markNotInterested(item) },
                        onBlockCreator = if (video.creatorId > 0L) ({ viewModel.blockCreator(video.creatorId, video.creatorName) }) else null,
                    )
                }
                PullToRefreshBox(
                    isRefreshing = state.refreshing,
                    onRefresh = { viewModel.refresh(force = true) },
                    state = pullState,
                    modifier = Modifier.fillMaxSize().nestedScroll(chromeNestedScroll),
                    indicator = {
                        PullToRefreshDefaults.Indicator(
                            state = pullState,
                            isRefreshing = state.refreshing,
                            modifier = Modifier.align(Alignment.TopCenter).padding(top = topContentPadding),
                        )
                    },
                ) {
                    LazyVerticalStaggeredGrid(
                        columns = StaggeredGridCells.Fixed(if (dualColumn) 2 else 1),
                        state = gridState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = sidePadding,
                            end = sidePadding,
                            top = topContentPadding + 6.dp,
                            bottom = contentPadding.calculateBottomPadding() + 18.dp,
                        ),
                        horizontalArrangement = Arrangement.spacedBy(columnGap),
                        verticalItemSpacing = if (dualColumn) columnGap else 20.dp,
                    ) {
                        if (!hasVisibleFeedItems &&
                            (!state.initialized || state.refreshing || state.loadingMore || (state.hasMore && state.loadMoreError == null))
                        ) {
                            items(if (dualColumn) 6 else 3, key = { "discover-skeleton-$it" }) {
                                DiscoverVideoCardSkeleton(compact = dualColumn, containerColor = cardColor)
                            }
                        }
                        if (dualColumn) {
                            items(
                                items = state.items,
                                key = { it.candidate.bvid },
                                contentType = { if (it.candidate.resolvedIsVertical) "discover-video-card-vertical" else "discover-video-card" },
                            ) { item -> renderCard(item, item.candidate.resolvedIsVertical) }
                        } else {
                            items(
                                items = state.singleColumnEntries,
                                key = { it.key },
                                contentType = { entry ->
                                    when (entry) {
                                        is DiscoverSingleColumnEntry.Horizontal -> "discover-video-card"
                                        is DiscoverSingleColumnEntry.VerticalGroup -> if (entry.items.size > 2) "discover-vg-4" else "discover-vg-2"
                                    }
                                },
                            ) { entry ->
                                when (entry) {
                                    is DiscoverSingleColumnEntry.Horizontal -> renderCard(entry.item, false)
                                    is DiscoverSingleColumnEntry.VerticalGroup -> DiscoverVerticalGroupCard(
                                        items = entry.items,
                                        transitionScene = "discover",
                                        onOpenVideo = onOpenVideo,
                                        onOpenAuthor = onOpenAuthor,
                                        onInterested = if (state.inAppRecommendEnabled) viewModel::markInterested else null,
                                        onNotInterested = viewModel::markNotInterested,
                                        onBlockCreator = viewModel::blockCreator,
                                        groupWidth = coverWidth,
                                    )
                                }
                            }
                        }
                        when {
                            state.loadingMore -> {
                                item(key = "discover-loading-more", contentType = "loading-more", span = StaggeredGridItemSpan.FullLine) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 14.dp),
                                        horizontalArrangement = Arrangement.spacedBy(
                                            space = 8.dp,
                                            alignment = Alignment.CenterHorizontally,
                                        ),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(16.dp),
                                            strokeWidth = 2.dp,
                                        )
                                        Text(
                                            text = "正在加载新内容...",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                            state.loadMoreError != null -> {
                                item(key = "discover-load-more-error", contentType = "load-more-error", span = StaggeredGridItemSpan.FullLine) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { viewModel.loadMore(forceRetry = true) }
                                            .padding(vertical = 14.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = "加载新内容受阻，继续下滑或轻点重试",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.primary,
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
}
