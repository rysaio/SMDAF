package com.smdaf.app.feature.search

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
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
import com.smdaf.app.ui.components.DiscoverVideoCard
import com.smdaf.app.ui.components.DiscoverVideoCardSkeleton
import com.smdaf.app.ui.components.EmptyCanvas
import com.smdaf.app.ui.components.FeedChromeState
import com.smdaf.app.ui.components.MessagePanel
import com.smdaf.app.ui.components.SmdafVerticalFeedList
import com.smdaf.app.ui.components.discoverFeedBackgroundColor
import com.smdaf.app.ui.components.discoverVideoCardContainerColor
import com.smdaf.app.ui.components.rememberFeedChromeNestedScroll
import com.smdaf.app.ui.components.rememberFeedListState
import com.smdaf.app.ui.components.shouldCollapseTopBar

/**
 * 横版发现信息流：只展示 16:9 视频卡片，不插入竖屏推荐或右侧互动操作列。
 * 卡片采用全宽封面 + 置顶标题 + 头像/双行元信息 + 右侧三点菜单布局，
 * 并在距底部约 10 条及滑至底部时自动快速续载新内容，支持持续顺滑下滑。
 */
@Composable
fun DiscoverScreen(
    viewModel: DiscoverViewModel,
    contentPadding: PaddingValues,
    topContentPadding: Dp,
    chromeState: FeedChromeState?,
    isActive: Boolean,
    scrollToTopNonce: Int = 0,
    bottomReselectNonce: Int = 0,
    onOpenVideo: (String, String) -> Unit,
    onOpenAuthor: (Long, String, String) -> Unit = { _, _, _ -> },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val listState = rememberFeedListState()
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
            if (listState.firstVisibleItemIndex != 0 || listState.firstVisibleItemScrollOffset != 0) {
                listState.animateScrollToItem(0)
            }
        }
    }
    LaunchedEffect(isActive, bottomReselectNonce) {
        if (isActive && bottomReselectNonce > handledBottomReselectNonce) {
            handledBottomReselectNonce = bottomReselectNonce
            if (listState.firstVisibleItemIndex != 0 || listState.firstVisibleItemScrollOffset != 0) {
                listState.animateScrollToItem(0)
            }
            viewModel.refresh(force = true)
        }
    }
    LaunchedEffect(state.refreshGeneration) {
        if (state.refreshGeneration > handledRefreshGeneration) {
            handledRefreshGeneration = state.refreshGeneration
            if (listState.firstVisibleItemIndex != 0 || listState.firstVisibleItemScrollOffset != 0) {
                listState.scrollToItem(0)
            }
        }
    }

    val isAtTop by remember(listState) {
        derivedStateOf {
            listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset <= 4
        }
    }
    val isAtBottom by remember(listState) {
        derivedStateOf {
            val total = listState.layoutInfo.totalItemsCount
            total > 0 && !listState.canScrollForward
        }
    }
    val shouldCollapse by remember(listState, collapseThresholdPx) {
        derivedStateOf {
            shouldCollapseTopBar(
                firstVisibleItemIndex = listState.firstVisibleItemIndex,
                firstVisibleItemScrollOffset = listState.firstVisibleItemScrollOffset,
                thresholdPx = collapseThresholdPx,
            )
        }
    }
    val chromeNestedScroll = rememberFeedChromeNestedScroll(
        chromeState = if (isActive) chromeState else null,
        isAtTopProvider = {
            listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset <= 4
        },
    )

    // 触底自动快速续载：快速惯性滑动直达底部时，若当前未在加载则立即追加下一批新内容
    LaunchedEffect(
        isActive,
        isAtBottom,
        state.items.size,
        state.hasMore,
        state.loadingMore,
        state.refreshing,
        state.loadMoreError,
    ) {
        if (isActive &&
            isAtBottom &&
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
    LaunchedEffect(isActive, isAtBottom, listState.isScrollInProgress, state.loadMoreError) {
        if (isActive &&
            isAtBottom &&
            listState.isScrollInProgress &&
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

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(feedBackground),
    ) {
        when {
            state.items.isEmpty() && (state.refreshing || !state.initialized) -> {
                SmdafVerticalFeedList(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        top = topContentPadding + 6.dp,
                        bottom = contentPadding.calculateBottomPadding() + 18.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                    isRefreshing = state.refreshing,
                    onRefresh = { viewModel.refresh(force = true) },
                    refreshIndicatorTopPadding = topContentPadding,
                ) {
                    items(count = 3, key = { "discover-skeleton-$it" }) {
                        DiscoverVideoCardSkeleton(
                            containerColor = cardColor,
                        )
                    }
                }
            }
            state.items.isEmpty() && state.error != null -> {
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
            state.items.isEmpty() -> {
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
                SmdafVerticalFeedList(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .nestedScroll(chromeNestedScroll),
                    contentPadding = PaddingValues(
                        top = topContentPadding + 6.dp,
                        bottom = contentPadding.calculateBottomPadding() + 18.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                    isRefreshing = state.refreshing,
                    onRefresh = { viewModel.refresh(force = true) },
                    refreshIndicatorTopPadding = topContentPadding,
                    loadMoreEnabled = state.hasMore &&
                        !state.loadingMore &&
                        !state.refreshing &&
                        state.loadMoreError == null,
                    loadMoreBuffer = 10,
                    loadMoreMinVisibleIndex = 2,
                    onLoadMore = { viewModel.loadMore() },
                ) {
                    items(
                        items = state.items,
                        key = { item -> item.candidate.bvid },
                        contentType = { "discover-video-card" },
                    ) { item ->
                        val video = item.candidate
                        DiscoverVideoCard(
                            containerColor = cardColor,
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
                            onCreatorClick = if (video.creatorId > 0L) {
                                {
                                    onOpenAuthor(
                                        video.creatorId,
                                        video.creatorName,
                                        video.creatorAvatar,
                                    )
                                }
                            } else {
                                null
                            },
                        )
                    }
                    when {
                        state.loadingMore -> {
                            item(key = "discover-loading-more", contentType = "loading-more") {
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
                            item(key = "discover-load-more-error", contentType = "load-more-error") {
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
