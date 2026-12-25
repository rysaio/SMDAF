package com.smdaf.app.feature.home

import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.smdaf.app.ui.designsystem.smdafFrostedTopBar
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlin.math.abs

private val TOP_STRIP_CONTENT_HEIGHT = 82.dp
private val TOP_STRIP_EXPANDED_BOTTOM_SPACE = 4.dp
internal val TOP_STRIP_EXPANDED_HEIGHT = TOP_STRIP_CONTENT_HEIGHT + TOP_STRIP_EXPANDED_BOTTOM_SPACE
internal val TOP_STRIP_CONTENT_GAP = 32.dp
internal val TOP_STRIP_ALL_WIDTH = 62.dp

@Composable
internal fun FollowingTopStripFrame(
    hazeState: HazeState?,
    hiddenProgress: () -> Float,
    topOffset: Dp = 0.dp,
    interactive: Boolean = true,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier = modifier.fillMaxWidth().graphicsLayer {
            translationY = -(TOP_STRIP_EXPANDED_HEIGHT + topOffset).toPx() * hiddenProgress()
        },
    ) {
        Box(
            modifier = Modifier
                .matchParentSize()
                .smdafFrostedTopBar(hazeState),
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (interactive) {
                        Modifier.pointerInput(Unit) { detectTapGestures { } }
                    } else {
                        Modifier
                    },
                )
                .padding(bottom = TOP_STRIP_EXPANDED_BOTTOM_SPACE)
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                )
                .height(TOP_STRIP_CONTENT_HEIGHT)
                .graphicsLayer { alpha = 1f - hiddenProgress() },
            content = content,
        )
    }
}

internal enum class StripRevealMode { NONE, SCROLL_BY, ANIMATE_BY, ANIMATE_TO_ITEM }

internal data class StripRevealAction(val mode: StripRevealMode, val deltaPx: Float = 0f)

/** 跨过指定头像数量时向选中侧跟随；较近的选择只补齐被边缘遮住的部分。 */
internal fun computeStripRevealAction(
    itemOffset: Int?,
    itemSize: Int,
    viewportStart: Int,
    viewportEnd: Int,
    previousIndex: Int = -1,
    selectedIndex: Int = -1,
): StripRevealAction {
    if (itemOffset == null) return StripRevealAction(StripRevealMode.ANIMATE_TO_ITEM)
    val indexDelta = selectedIndex - previousIndex
    if (previousIndex >= 0 && abs(indexDelta) >= 2) {
        val centerDelta = itemOffset + itemSize / 2f - (viewportStart + viewportEnd) / 2f
        val delta = if (indexDelta > 0) centerDelta.coerceAtLeast(0f) else centerDelta.coerceAtMost(0f)
        return StripRevealAction(
            mode = if (delta == 0f) StripRevealMode.NONE else StripRevealMode.ANIMATE_BY,
            deltaPx = delta,
        )
    }
    return when {
        itemOffset < viewportStart -> StripRevealAction(
            StripRevealMode.SCROLL_BY, (itemOffset - viewportStart).toFloat(),
        )
        itemOffset + itemSize > viewportEnd -> StripRevealAction(
            StripRevealMode.SCROLL_BY, (itemOffset + itemSize - viewportEnd).toFloat(),
        )
        else -> StripRevealAction(StripRevealMode.NONE)
    }
}

@Composable
internal fun FollowSelectedAuthor(
    authors: List<FollowingAuthorSection>,
    selectedKey: String?,
    listState: LazyListState,
    visible: Boolean,
) {
    val currentAuthors by rememberUpdatedState(authors)
    val currentKey by rememberUpdatedState(selectedKey)
    val isVisible by rememberUpdatedState(visible)
    val endInsetPx = with(LocalDensity.current) { TOP_STRIP_ALL_WIDTH.roundToPx() }
    LaunchedEffect(listState, endInsetPx) {
        var previousKey: String? = null
        snapshotFlow { currentKey }.collectLatest { key ->
            val fromKey = previousKey
            previousKey = key
            if (key == null) return@collectLatest
            snapshotFlow {
                isVisible && !listState.isScrollInProgress && listState.layoutInfo.visibleItemsInfo.isNotEmpty()
            }.first { it }

            val selectedIndex = currentAuthors.indexOfFirst { it.sectionKey == key }
            if (selectedIndex < 0) return@collectLatest
            val info = listState.layoutInfo
            val item = info.visibleItemsInfo.firstOrNull { it.key == key }
            val start = info.viewportStartOffset + info.beforeContentPadding
            val end = info.viewportEndOffset - endInsetPx
            val action = computeStripRevealAction(
                itemOffset = item?.offset,
                itemSize = item?.size ?: 0,
                viewportStart = start,
                viewportEnd = end,
                previousIndex = currentAuthors.indexOfFirst { it.sectionKey == fromKey },
                selectedIndex = selectedIndex,
            )
            when (action.mode) {
                StripRevealMode.NONE -> Unit
                StripRevealMode.SCROLL_BY -> listState.scrollBy(action.deltaPx)
                StripRevealMode.ANIMATE_BY -> listState.animateScrollBy(action.deltaPx)
                StripRevealMode.ANIMATE_TO_ITEM -> {
                    val firstVisibleSize = info.visibleItemsInfo.firstOrNull()?.size ?: 0
                    listState.animateScrollToItem(
                        index = selectedIndex,
                        scrollOffset = -((end - start - firstVisibleSize) / 2),
                    )
                }
            }
        }
    }
}
