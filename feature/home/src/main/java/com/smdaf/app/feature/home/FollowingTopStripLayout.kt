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
internal val TOP_STRIP_COMPACT_HEIGHT = 52.dp
internal val TOP_STRIP_CONTENT_GAP = 32.dp
internal val TOP_STRIP_ALL_WIDTH = 62.dp

/** 展开态背景额外延伸 4dp，紧凑态背景和头像内容各自回到原有位置。 */
@Composable
internal fun FollowingTopStripFrame(
    hazeState: HazeState?,
    compactProgress: () -> Float,
    hiddenProgress: () -> Float,
    topOffset: Dp = 0.dp,
    interactive: Boolean = true,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(modifier = modifier.fillMaxWidth()) {
        Box(
            modifier = Modifier
                .matchParentSize()
                .graphicsLayer {
                    translationY = -((TOP_STRIP_EXPANDED_HEIGHT - TOP_STRIP_COMPACT_HEIGHT).toPx() *
                        compactProgress() + (TOP_STRIP_COMPACT_HEIGHT + topOffset).toPx() * hiddenProgress())
                }
                .smdafFrostedTopBar(hazeState),
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .graphicsLayer {
                    translationY = -((TOP_STRIP_CONTENT_HEIGHT - TOP_STRIP_COMPACT_HEIGHT).toPx() *
                        compactProgress() + (TOP_STRIP_COMPACT_HEIGHT + topOffset).toPx() * hiddenProgress())
                }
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
    compact: Boolean = false,
): StripRevealAction {
    if (itemOffset == null) return StripRevealAction(StripRevealMode.ANIMATE_TO_ITEM)
    val indexDelta = selectedIndex - previousIndex
    val threshold = if (compact) 3 else 2
    if (previousIndex >= 0 && abs(indexDelta) >= threshold) {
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
    mode: TopStripMode,
    compactProgress: () -> Float,
) {
    val currentAuthors by rememberUpdatedState(authors)
    val currentKey by rememberUpdatedState(selectedKey)
    val currentMode by rememberUpdatedState(mode)
    val endInsetPx = with(LocalDensity.current) { TOP_STRIP_ALL_WIDTH.roundToPx() }
    LaunchedEffect(listState, endInsetPx) {
        var previousKey: String? = null
        snapshotFlow { currentKey }.collectLatest { key ->
            val fromKey = previousKey
            val selectionWasCompact = currentMode == TopStripMode.COMPACT
            previousKey = key
            if (key == null) return@collectLatest
            snapshotFlow {
                currentMode != TopStripMode.HIDDEN &&
                    compactProgress() == (if (currentMode == TopStripMode.EXPANDED) 0f else 1f) &&
                    !listState.isScrollInProgress && listState.layoutInfo.visibleItemsInfo.isNotEmpty()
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
                compact = selectionWasCompact,
            )
            when (action.mode) {
                StripRevealMode.NONE -> Unit
                StripRevealMode.SCROLL_BY -> listState.scrollBy(action.deltaPx)
                StripRevealMode.ANIMATE_BY -> listState.animateScrollBy(action.deltaPx)
                StripRevealMode.ANIMATE_TO_ITEM -> listState.animateScrollToItem(
                    index = selectedIndex,
                    scrollOffset = -((end - start - info.visibleItemsInfo.first().size) / 2),
                )
            }
        }
    }
}
