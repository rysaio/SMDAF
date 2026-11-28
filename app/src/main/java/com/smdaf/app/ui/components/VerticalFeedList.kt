package com.smdaf.app.ui.components

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.layout.LazyLayoutCacheWindow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter

internal const val FEED_CACHE_WINDOW_AHEAD_FRACTION = 0.5f
internal const val FEED_CACHE_WINDOW_BEHIND_FRACTION = 0.35f

/** 视频信息流卡片统一上下间距（微缩以提升信息紧凑感）。 */
val FEED_CARD_SPACING = 6.dp

/**
 * 统一视频信息流 `LazyListState`：
 * 启用 Compose 1.11 官方 `LazyLayoutCacheWindow`（前置 0.5 屏预组合 + 后置 0.35 屏保活），
 * 配合默认开启的 `PausableComposition` 分帧消化卡片组合开销，并保留标准 `rememberSaveable` 位置恢复。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun rememberFeedListState(): LazyListState {
    val cacheWindow = remember {
        LazyLayoutCacheWindow(
            aheadFraction = FEED_CACHE_WINDOW_AHEAD_FRACTION,
            behindFraction = FEED_CACHE_WINDOW_BEHIND_FRACTION,
        )
    }
    return rememberLazyListState(cacheWindow = cacheWindow)
}

/**
 * 判定竖向列表是否达到触底续载阈值。
 */
internal fun shouldTriggerFeedLoadMore(
    lastVisibleIndex: Int,
    totalItemsCount: Int,
    buffer: Int = 4,
    enabled: Boolean = true,
): Boolean {
    if (!enabled || totalItemsCount <= 0 || lastVisibleIndex < 0) return false
    val safeBuffer = buffer.coerceAtLeast(1)
    return lastVisibleIndex >= totalItemsCount - safeBuffer
}

/**
 * 应用内统一的竖向滚动列表组件：
 * 接入 [rememberYouTubeFeedFlingBehavior]（基于 `flinger` 的 YouTube/OverScroller 对齐物理配置）与
 * [rememberFeedListState]（Compose 1.11 `LazyLayoutCacheWindow` 预取窗口），
 * 下拉刷新通过标准 Material 3 `PullToRefreshBox` 挂在单页列表自身（不包外层 Pager），
 * 触底续载通过统一 `snapshotFlow` 监听触发。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SmdafVerticalFeedList(
    modifier: Modifier = Modifier,
    state: LazyListState = rememberFeedListState(),
    contentPadding: PaddingValues = PaddingValues(bottom = 28.dp),
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
    isRefreshing: Boolean = false,
    onRefresh: (() -> Unit)? = null,
    refreshIndicatorTopPadding: Dp = 0.dp,
    loadMoreEnabled: Boolean = false,
    loadMoreBuffer: Int = 4,
    onLoadMore: (() -> Unit)? = null,
    blockHorizontalDragClick: Boolean = false,
    flingBehavior: FlingBehavior = rememberYouTubeFeedFlingBehavior(),
    content: LazyListScope.() -> Unit,
) {
    val horizontalGuard = if (blockHorizontalDragClick) {
        Modifier.consumeHorizontalDragToPreventClick()
    } else {
        Modifier
    }

    if (onLoadMore != null) {
        val latestOnLoadMore by rememberUpdatedState(onLoadMore)
        val latestLoadMoreEnabled by rememberUpdatedState(loadMoreEnabled)
        LaunchedEffect(state, loadMoreBuffer) {
            snapshotFlow {
                val info = state.layoutInfo
                val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: -1
                shouldTriggerFeedLoadMore(
                    lastVisibleIndex = lastVisible,
                    totalItemsCount = info.totalItemsCount,
                    buffer = loadMoreBuffer,
                    enabled = latestLoadMoreEnabled,
                )
            }
                .distinctUntilChanged()
                .filter { it }
                .collect { latestOnLoadMore() }
        }
    }

    if (onRefresh != null) {
        val pullState = rememberPullToRefreshState()
        PullToRefreshBox(
            isRefreshing = isRefreshing,
            onRefresh = onRefresh,
            state = pullState,
            indicator = {
                PullToRefreshDefaults.Indicator(
                    state = pullState,
                    isRefreshing = isRefreshing,
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(top = refreshIndicatorTopPadding),
                )
            },
            modifier = modifier,
        ) {
            LazyColumn(
                state = state,
                modifier = Modifier
                    .fillMaxSize()
                    .then(horizontalGuard),
                contentPadding = contentPadding,
                verticalArrangement = verticalArrangement,
                flingBehavior = flingBehavior,
                content = content,
            )
        }
    } else {
        LazyColumn(
            state = state,
            modifier = modifier.then(horizontalGuard),
            contentPadding = contentPadding,
            verticalArrangement = verticalArrangement,
            flingBehavior = flingBehavior,
            content = content,
        )
    }
}
