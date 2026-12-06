package com.smdaf.app.feature.search

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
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
import com.smdaf.app.ui.components.EmptyCanvas
import com.smdaf.app.ui.components.FeedChromeState
import com.smdaf.app.ui.components.MessagePanel
import com.smdaf.app.ui.components.SmdafVerticalFeedList
import com.smdaf.app.ui.components.YouTubeVideoCard
import com.smdaf.app.ui.components.YouTubeVideoCardSkeleton
import com.smdaf.app.ui.components.lighterVideoCardContainerColor
import com.smdaf.app.ui.components.rememberFeedChromeNestedScroll
import com.smdaf.app.ui.components.rememberFeedListState
import com.smdaf.app.ui.components.shouldCollapseTopBar

/**
 * 横版发现信息流：只展示 16:9 视频卡片，不插入竖屏推荐或右侧功能列。
 * 卡片复用关注页组件，保留标题、元信息与单个三点菜单。
 */
@Composable
fun DiscoverScreen(
    viewModel: DiscoverViewModel,
    contentPadding: PaddingValues,
    topContentPadding: Dp,
    chromeState: FeedChromeState?,
    isActive: Boolean,
    scrollToTopNonce: Int = 0,
    onOpenVideo: (String, String) -> Unit,
    onOpenAuthor: (Long, String, String) -> Unit = { _, _, _ -> },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val listState = rememberFeedListState()
    var handledScrollToTopNonce by rememberSaveable { mutableIntStateOf(0) }
    val cardColor = lighterVideoCardContainerColor()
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
    val isAtTop by remember(listState) {
        derivedStateOf {
            listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset <= 4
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

    LaunchedEffect(isActive, shouldCollapse) {
        if (isActive) chromeState?.updateTopBarCollapsed(shouldCollapse)
    }
    LaunchedEffect(isActive, isAtTop) {
        if (isActive && isAtTop) chromeState?.showBottomBar()
    }

    Box(modifier = Modifier.fillMaxSize()) {
        when {
            state.items.isEmpty() && (state.refreshing || !state.initialized) -> {
                SmdafVerticalFeedList(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        top = topContentPadding + 8.dp,
                        bottom = contentPadding.calculateBottomPadding() + 18.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(21.dp),
                    isRefreshing = state.refreshing,
                    onRefresh = { viewModel.refresh(force = true) },
                    refreshIndicatorTopPadding = topContentPadding,
                ) {
                    items(count = 3, key = { "discover-skeleton-$it" }) {
                        YouTubeVideoCardSkeleton(
                            containerColor = cardColor,
                            showCreatorAvatar = false,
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
                        top = topContentPadding + 8.dp,
                        bottom = contentPadding.calculateBottomPadding() + 18.dp,
                    ),
                    verticalArrangement = Arrangement.spacedBy(21.dp),
                    isRefreshing = state.refreshing,
                    onRefresh = { viewModel.refresh(force = true) },
                    refreshIndicatorTopPadding = topContentPadding,
                    loadMoreEnabled = state.hasMore,
                    loadMoreBuffer = 5,
                    loadMoreMinVisibleIndex = 6,
                    onLoadMore = viewModel::loadMore,
                ) {
                    items(
                        items = state.items,
                        key = { item -> item.candidate.bvid },
                        contentType = { "discover-video-card" },
                    ) { item ->
                        val video = item.candidate
                        YouTubeVideoCard(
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
                            showCreatorAvatar = false,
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
                    if (state.loadingMore) {
                        item(key = "discover-loading-more", contentType = "loading-more") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 12.dp),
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
