package com.smdaf.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smdaf.app.ui.theme.clampedControlSp
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlin.math.abs

internal enum class PagerSwitchAction {
    NONE,
    ANIMATE,
    SNAP,
}

/**
 * 判定点击切页时的滚动策略：
 * - 目标页越界，或已完全落定在目标页且偏移为 0 时不动作；
 * - 即使 `currentPage == targetPage`，只要仍处于未归零的过渡偏移（如连点折返），仍需平滑复位；
 * - 跨度 <= 2 平滑滚动，跨度 > 2 直接跳转避免掠过多页。
 */
internal fun resolvePagerSwitchAction(
    currentPage: Int,
    currentPageOffsetFraction: Float,
    targetPage: Int,
    pageCount: Int,
): PagerSwitchAction {
    if (targetPage !in 0 until pageCount) return PagerSwitchAction.NONE
    if (currentPage == targetPage && currentPageOffsetFraction == 0f) return PagerSwitchAction.NONE
    return if (abs(targetPage - currentPage) > 2) {
        PagerSwitchAction.SNAP
    } else {
        PagerSwitchAction.ANIMATE
    }
}

/**
 * 以 `PagerState` 为单一真相来源的统一切页入口：
 * 连续点击时交由 `PagerState` 内置 `MutatorMutex` 自动取消上一次过渡并平滑改道至新目标页。
 */
suspend fun PagerState.switchToPage(targetPage: Int) {
    when (
        resolvePagerSwitchAction(
            currentPage = currentPage,
            currentPageOffsetFraction = currentPageOffsetFraction,
            targetPage = targetPage,
            pageCount = pageCount,
        )
    ) {
        PagerSwitchAction.NONE -> Unit
        PagerSwitchAction.SNAP -> scrollToPage(targetPage)
        PagerSwitchAction.ANIMATE -> animateScrollToPage(targetPage)
    }
}

/**
 * 紧凑型哔哩哔哩风格 Tab 栏：支持与 PagerState 联动的平滑粉条指示器，以及右侧附加控件区。
 */
@Composable
fun CompactTabRow(
    titles: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    pagerState: PagerState? = null,
    fillWidth: Boolean = false,
    trailingContent: (@Composable RowScope.() -> Unit)? = null,
) {
    val tabBounds = remember(titles.size) { mutableStateMapOf<Int, Pair<Float, Float>>() }
    val density = LocalDensity.current
    val indicatorWidthPx = with(density) { 22.dp.toPx() }
    val containerHorizontalPaddingPx = with(density) { (if (fillWidth) 8.dp else 12.dp).toPx() }
    val scope = rememberCoroutineScope()
    val activeIndex by remember(pagerState, selectedIndex) {
        derivedStateOf { pagerState?.targetPage ?: selectedIndex }
    }

    Surface(
        color = MaterialTheme.colorScheme.surface,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(40.dp),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = if (fillWidth) 8.dp else 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = if (trailingContent != null || fillWidth) {
                            Modifier.weight(1f)
                        } else {
                            Modifier.fillMaxWidth()
                        },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = if (fillWidth) {
                            Arrangement.SpaceEvenly
                        } else {
                            Arrangement.spacedBy(20.dp)
                        },
                    ) {
                        titles.forEachIndexed { index, title ->
                            val selected = index == activeIndex
                            Box(
                                modifier = Modifier
                                    .then(if (fillWidth) Modifier.weight(1f) else Modifier)
                                    .height(40.dp)
                                    .onGloballyPositioned { coords ->
                                        val startX = coords.positionInParent().x
                                        val center = startX + coords.size.width / 2f
                                        tabBounds[index] = center to coords.size.width.toFloat()
                                    }
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                    ) {
                                        onSelect(index)
                                        if (pagerState != null) {
                                            scope.launch { pagerState.switchToPage(index) }
                                        }
                                    }
                                    .padding(horizontal = if (fillWidth) 4.dp else 6.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = title,
                                    fontSize = clampedControlSp(14f),
                                    lineHeight = 18.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (selected) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    if (trailingContent != null) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            content = trailingContent,
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .graphicsLayer {
                            val offsetX = computeIndicatorOffsetX(
                                tabCenters = tabBounds,
                                selectedIndex = activeIndex,
                                pagerState = pagerState,
                                indicatorWidthPx = indicatorWidthPx,
                                containerHorizontalPaddingPx = containerHorizontalPaddingPx,
                            )
                            if (offsetX != null) {
                                alpha = 1f
                                translationX = offsetX
                            } else {
                                alpha = 0f
                            }
                        }
                        .padding(bottom = 2.dp)
                        .width(22.dp)
                        .height(2.5.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(MaterialTheme.colorScheme.primary),
                )
            }
            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.55f),
            )
        }
    }
}

private fun computeIndicatorOffsetX(
    tabCenters: Map<Int, Pair<Float, Float>>,
    selectedIndex: Int,
    pagerState: PagerState?,
    indicatorWidthPx: Float,
    containerHorizontalPaddingPx: Float,
): Float? {
    if (tabCenters.isEmpty()) return null
    val baseCenter = if (pagerState != null) {
        val current = pagerState.currentPage
        val fraction = pagerState.currentPageOffsetFraction
        val next = when {
            fraction > 0f -> current + 1
            fraction < 0f -> current - 1
            else -> current
        }
        val currentCenter = tabCenters[current]?.first
        val nextCenter = tabCenters[next]?.first
        if (currentCenter != null && nextCenter != null) {
            val t = abs(fraction).coerceIn(0f, 1f)
            currentCenter + (nextCenter - currentCenter) * t
        } else {
            tabCenters[selectedIndex]?.first
        }
    } else {
        tabCenters[selectedIndex]?.first
    } ?: return null
    return containerHorizontalPaddingPx + baseCenter - indicatorWidthPx / 2f
}

/**
 * 原生 `HorizontalPager` 的单一真相来源包装：
 * - 不覆盖 `LocalViewConfiguration` / `LocalOverscrollFactory`，不锁 `userScrollEnabled`；
 * - 不维护外部 `selectedIndex` 双向回写，切页由调用方直接通过 `PagerState.switchToPage(...)` 驱动，
 *   避免连续点击 Tab/头像时 `settledPage` 回写打断下一次切页。
 */
@Composable
fun SlideTabPager(
    pagerState: PagerState,
    onPageSettled: (Int) -> Unit,
    modifier: Modifier = Modifier,
    userScrollEnabled: Boolean = true,
    beyondViewportPageCount: Int = 1,
    key: ((index: Int) -> Any)? = null,
    pageContent: @Composable (Int) -> Unit,
) {
    val latestOnPageSettled by rememberUpdatedState(onPageSettled)

    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }
            .distinctUntilChanged()
            .drop(1)
            .collect { settled ->
                if (!pagerState.isScrollInProgress && pagerState.targetPage == settled) {
                    latestOnPageSettled(settled)
                }
            }
    }

    HorizontalPager(
        state = pagerState,
        modifier = modifier.fillMaxSize(),
        userScrollEnabled = userScrollEnabled,
        beyondViewportPageCount = beyondViewportPageCount,
        key = key,
    ) { page ->
        pageContent(page)
    }
}

/**
 * 计算可折叠 Header 的垂直偏移增量，仅作用于 Y 轴滚动。
 *
 * @return Pair(newOffsetPx, consumedY)
 */
fun computeHeaderScrollDelta(
    currentOffsetPx: Float,
    deltaY: Float,
    minOffsetPx: Float,
): Pair<Float, Float> {
    if (minOffsetPx >= 0f) return 0f to 0f
    val target = (currentOffsetPx + deltaY).coerceIn(minOffsetPx, 0f)
    val consumed = target - currentOffsetPx
    return target to consumed
}
