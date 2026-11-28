package com.smdaf.app.ui.components

import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.iamjosephmj.flinger.behaviours.FlingPresets
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter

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
 * 直接复用 Jetpack Compose 原生 `LazyColumn` 的触控、惯性减速与弹性越界回弹，
 * 不叠加离屏模糊层或位移 `graphicsLayer`；
 * 下拉刷新通过标准 Material 3 `PullToRefreshBox` 挂在单页列表自身（不包外层 Pager），
 * 触底续载通过统一 `snapshotFlow` 监听触发。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SmdafVerticalFeedList(
    modifier: Modifier = Modifier,
    state: LazyListState = rememberLazyListState(),
    contentPadding: PaddingValues = PaddingValues(bottom = 28.dp),
    verticalArrangement: Arrangement.Vertical = Arrangement.Top,
    isRefreshing: Boolean = false,
    onRefresh: (() -> Unit)? = null,
    loadMoreEnabled: Boolean = false,
    loadMoreBuffer: Int = 4,
    onLoadMore: (() -> Unit)? = null,
    flingBehavior: FlingBehavior = FlingPresets.smoothCurve(),
    content: LazyListScope.() -> Unit,
) {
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
        PullToRefreshBox(
            isRefreshing = isRefreshing,
            onRefresh = onRefresh,
            modifier = modifier,
        ) {
            LazyColumn(
                state = state,
                modifier = Modifier.fillMaxSize(),
                contentPadding = contentPadding,
                verticalArrangement = verticalArrangement,
                flingBehavior = flingBehavior,
                content = content,
            )
        }
    } else {
        LazyColumn(
            state = state,
            modifier = modifier,
            contentPadding = contentPadding,
            verticalArrangement = verticalArrangement,
            flingBehavior = flingBehavior,
            content = content,
        )
    }
}
