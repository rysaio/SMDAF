package com.smdaf.app.ui.components

import androidx.compose.foundation.LocalOverscrollFactory
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.TargetedFlingBehavior
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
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
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smdaf.app.ui.designsystem.SmdafMotion
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sign

/**
 * 水平翻页与垂直滚动的触发阈值比例（水平触发门槛为垂直的 1.45 倍）：
 * 页面内垂直滚动维持系统 1.0x 灵敏度，垂直拥有约 ±55° 优先区防止斜滑误切，
 * 同时为自然带弧度的横向切页保留约 ±35° 触发角，避免左右切页发沉。
 */
internal const val HORIZONTAL_PAGER_TOUCH_SLOP_RATIO = 1.45f
internal const val HORIZONTAL_PAGER_SNAP_THRESHOLD = 0.27f
internal const val PAGER_SETTLE_UNLOCK_FRACTION = 0.06f
private val PAGER_SNAP_VISIBILITY_THRESHOLD_DP = 2.5.dp
private const val DEFAULT_PAGER_SNAP_VISIBILITY_THRESHOLD_PX = 6f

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
    val scope = rememberCoroutineScope()
    val activeIndex = pagerState?.targetPage ?: selectedIndex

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
                        modifier = if (trailingContent != null && !fillWidth) {
                            Modifier.weight(1f)
                        } else if (fillWidth) {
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
                                        if (pagerState != null && index in 0 until pagerState.pageCount) {
                                            scope.launch {
                                                pagerState.slideToPage(index)
                                            }
                                        }
                                    }
                                    .padding(horizontal = if (fillWidth) 4.dp else 6.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = title,
                                    fontSize = 14.sp,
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

                val indicatorOffsetX = computeIndicatorOffsetX(
                    tabCenters = tabBounds,
                    selectedIndex = activeIndex,
                    pagerState = pagerState,
                    indicatorWidthPx = indicatorWidthPx,
                    containerHorizontalPaddingPx = with(density) { (if (fillWidth) 8.dp else 12.dp).toPx() },
                )
                if (indicatorOffsetX != null) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .graphicsLayer { translationX = indicatorOffsetX }
                            .padding(bottom = 2.dp)
                            .width(22.dp)
                            .height(2.5.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(MaterialTheme.colorScheme.primary),
                    )
                }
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
            val t = kotlin.math.abs(fraction).coerceIn(0f, 1f)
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
 * 统一调整横纵滑动灵敏度比例并消除横滑收尾抢占的 HorizontalPager：
 * - 对 Pager 自身适度抬高水平 touchSlop（默认 1.45 倍）并关闭边界横向拉伸回弹，
 *   同时在页内还原原始 ViewConfiguration 与 Overscroll，保持上下列表 1.0x 原生灵敏度；
 * - 为翻页落位弹簧显式提供像素级 visibilityThreshold，避免亚像素尾振长时维持
 *   `isScrollInProgress = true` 导致下一次竖滑被 `startDragImmediately` 零门槛抢占；
 * - 脱手收尾接近落位时临时放行手势，确保刚横滑完立即竖直滑动跟手无阻。
 */
@Composable
fun SmdafHorizontalPager(
    state: PagerState,
    modifier: Modifier = Modifier,
    userScrollEnabled: Boolean = true,
    isProgrammaticScroll: Boolean = false,
    beyondViewportPageCount: Int = 1,
    flingBehavior: TargetedFlingBehavior? = null,
    horizontalToVerticalRatio: Float = HORIZONTAL_PAGER_TOUCH_SLOP_RATIO,
    key: ((index: Int) -> Any)? = null,
    pageContent: @Composable (Int) -> Unit,
) {
    val baseViewConfig = LocalViewConfiguration.current
    val baseOverscrollFactory = LocalOverscrollFactory.current
    val density = LocalDensity.current
    val snapVisibilityThresholdPx = remember(density) {
        with(density) { PAGER_SNAP_VISIBILITY_THRESHOLD_DP.toPx() }
    }
    val resolvedFlingBehavior = flingBehavior ?: PagerDefaults.flingBehavior(
        state = state,
        snapPositionalThreshold = HORIZONTAL_PAGER_SNAP_THRESHOLD,
        snapAnimationSpec = SmdafMotion.tabFlingSpring(
            visibilityThreshold = snapVisibilityThresholdPx,
        ),
    )
    val ratio = horizontalToVerticalRatio.coerceAtLeast(1f)
    val pagerViewConfig = remember(baseViewConfig, ratio) {
        object : ViewConfiguration by baseViewConfig {
            override val touchSlop: Float
                get() = baseViewConfig.touchSlop * ratio
        }
    }
    val isDraggedState = state.interactionSource.collectIsDraggedAsState()
    val isSettlingNearRest by remember(state, isDraggedState) {
        derivedStateOf {
            isPagerSettlingNearRest(
                isScrollInProgress = state.isScrollInProgress,
                isDragged = isDraggedState.value,
                currentPage = state.currentPage,
                targetPage = state.targetPage,
                currentPageOffsetFraction = state.currentPageOffsetFraction,
            )
        }
    }
    val effectiveUserScrollEnabled = isPagerUserScrollAllowed(
        userScrollEnabled = userScrollEnabled,
        isSettlingNearRest = isSettlingNearRest,
        isProgrammaticScroll = isProgrammaticScroll,
    )

    CompositionLocalProvider(
        LocalViewConfiguration provides pagerViewConfig,
        LocalOverscrollFactory provides null,
    ) {
        HorizontalPager(
            state = state,
            modifier = modifier,
            userScrollEnabled = effectiveUserScrollEnabled,
            beyondViewportPageCount = beyondViewportPageCount,
            flingBehavior = resolvedFlingBehavior,
            key = key,
        ) { page ->
            CompositionLocalProvider(
                LocalViewConfiguration provides baseViewConfig,
                LocalOverscrollFactory provides baseOverscrollFactory,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .then(
                            if (userScrollEnabled) {
                                Modifier.verticalPriorityPagerGuard(ratio)
                            } else {
                                Modifier
                            },
                        ),
                ) {
                    pageContent(page)
                }
            }
        }
    }
}

/**
 * 左右跟手滑动推入容器：手势滑动落定后回调外部选中索引，外部点击 Tab 时支持平滑推入切换。
 */
@Composable
fun SlideTabPager(
    pagerState: PagerState,
    selectedIndex: Int,
    onPageSettled: (Int) -> Unit,
    modifier: Modifier = Modifier,
    userScrollEnabled: Boolean = true,
    beyondViewportPageCount: Int = 1,
    key: ((index: Int) -> Any)? = null,
    pageContent: @Composable (Int) -> Unit,
) {
    val latestOnPageSettled by rememberUpdatedState(onPageSettled)
    val latestSelectedIndex by rememberUpdatedState(selectedIndex)
    var programmaticTargetPage by remember(pagerState) { mutableStateOf<Int?>(null) }

    LaunchedEffect(selectedIndex) {
        if (selectedIndex in 0 until pagerState.pageCount &&
            (pagerState.targetPage != selectedIndex ||
                pagerState.currentPage != selectedIndex ||
                pagerState.isScrollInProgress)
        ) {
            programmaticTargetPage = selectedIndex
            try {
                pagerState.slideToPage(selectedIndex)
            } finally {
                if (programmaticTargetPage == selectedIndex) {
                    programmaticTargetPage = null
                }
            }
        }
    }

    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.isScrollInProgress to pagerState.settledPage }
            .distinctUntilChanged()
            .collect { (scrolling, settled) ->
                if (shouldEmitPagerSettledPage(
                        isScrollInProgress = scrolling,
                        settledPage = settled,
                        selectedIndex = latestSelectedIndex,
                        programmaticTargetPage = programmaticTargetPage,
                    )
                ) {
                    latestOnPageSettled(settled)
                }
            }
    }

    SmdafHorizontalPager(
        state = pagerState,
        modifier = modifier.fillMaxSize(),
        userScrollEnabled = userScrollEnabled,
        isProgrammaticScroll = programmaticTargetPage != null,
        beyondViewportPageCount = beyondViewportPageCount,
        key = key,
        pageContent = pageContent,
    )
}

internal enum class PagerAxisLock {
    UNDECIDED,
    VERTICAL,
    HORIZONTAL,
}

/**
 * 根据横纵位移与垂直优先比例判定手势锁定轴向：
 * 只要垂直位移先越过基础阈值且横向比例未达到 horizontalToVerticalRatio，即优先锁定垂直滚动。
 */
internal fun resolvePagerAxisLock(
    dx: Float,
    dy: Float,
    verticalSlopPx: Float,
    horizontalToVerticalRatio: Float = HORIZONTAL_PAGER_TOUCH_SLOP_RATIO,
): PagerAxisLock {
    val absX = abs(dx)
    val absY = abs(dy)
    val safeRatio = horizontalToVerticalRatio.coerceAtLeast(1f)
    val horizontalSlopPx = verticalSlopPx * safeRatio
    return when {
        absY >= verticalSlopPx && absX < absY * safeRatio -> PagerAxisLock.VERTICAL
        absX >= horizontalSlopPx && absX >= absY * safeRatio -> PagerAxisLock.HORIZONTAL
        else -> PagerAxisLock.UNDECIDED
    }
}

private fun Modifier.verticalPriorityPagerGuard(
    horizontalToVerticalRatio: Float = HORIZONTAL_PAGER_TOUCH_SLOP_RATIO,
): Modifier = pointerInput(horizontalToVerticalRatio) {
    val verticalSlopPx = viewConfiguration.touchSlop
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Main)
        val pointerId = down.id
        var lock = PagerAxisLock.UNDECIDED
        while (true) {
            val event = awaitPointerEvent(pass = PointerEventPass.Main)
            val change = event.changes.firstOrNull { it.id == pointerId } ?: break
            if (!change.pressed || change.changedToUpIgnoreConsumed() || change.isConsumed) {
                break
            }
            if (lock == PagerAxisLock.UNDECIDED) {
                val total = change.position - down.position
                lock = resolvePagerAxisLock(
                    dx = total.x,
                    dy = total.y,
                    verticalSlopPx = verticalSlopPx,
                    horizontalToVerticalRatio = horizontalToVerticalRatio,
                )
            }
            when (lock) {
                PagerAxisLock.VERTICAL -> change.consume()
                PagerAxisLock.HORIZONTAL -> break
                PagerAxisLock.UNDECIDED -> Unit
            }
        }
    }
}

/**
 * 计算长距离点击切换 Pager 时的预跳页索引：
 * 相隔 <= 2 页直接连续推入；跨越 >= 3 页先瞬移至目标相邻页再平滑推入，避免掠过多张无关页面。
 */
internal fun resolvePagerSlideHopIndex(
    currentPage: Int,
    targetPage: Int,
    pageCount: Int,
): Int? {
    if (pageCount <= 1 || targetPage !in 0 until pageCount) return null
    val delta = targetPage - currentPage
    if (abs(delta) <= 2) return null
    return (targetPage - delta.sign).coerceIn(0, pageCount - 1)
}

/**
 * 判定 Pager 落定事件是否应同步回外部选中态：
 * 仅在 Pager 停止滚动、落定页与外部选中页不同，且未处于程序化预跳页中间态时才回调，
 * 避免 `slideToPage` 的 `scrollToPage(hopIndex)` 中间态把选中项回写到相邻上一位。
 */
internal fun shouldEmitPagerSettledPage(
    isScrollInProgress: Boolean,
    settledPage: Int,
    selectedIndex: Int,
    programmaticTargetPage: Int?,
): Boolean {
    if (isScrollInProgress) return false
    if (programmaticTargetPage != null && settledPage != programmaticTargetPage) return false
    return settledPage != selectedIndex
}

/**
 * 判定 Pager 是否处于脱手后的末端收尾期（已越过目标页边界且仅剩极小落位偏移）：
 * 该阶段临时解除 HorizontalPager 的 `startDragImmediately` 即时抢占，
 * 避免用户刚横滑完立即竖直滑动时首帧无响应或被误读成轻微横滑。
 */
internal fun isPagerSettlingNearRest(
    isScrollInProgress: Boolean,
    isDragged: Boolean,
    currentPage: Int,
    targetPage: Int,
    currentPageOffsetFraction: Float,
    unlockFraction: Float = PAGER_SETTLE_UNLOCK_FRACTION,
): Boolean = isScrollInProgress &&
    !isDragged &&
    currentPage == targetPage &&
    abs(currentPageOffsetFraction) <= unlockFraction

/**
 * 判定 Pager 当前是否允许手势水平拖拽：
 * 外部禁用、末端惯性落位期，或程序化点击切页推入期间均临时屏蔽水平手势抢占，
 * 避免点击头像/Tab 推入目标页时触碰下方列表把 `animateScrollToPage` 打断并弹回上一页。
 */
internal fun isPagerUserScrollAllowed(
    userScrollEnabled: Boolean,
    isSettlingNearRest: Boolean,
    isProgrammaticScroll: Boolean,
): Boolean = userScrollEnabled && !isSettlingNearRest && !isProgrammaticScroll

/** 以统一物理弹簧平滑推入目标页（远距离点击自动压缩为单页方向性推入，并主动抢断残余手势拖动）。 */
suspend fun PagerState.slideToPage(
    targetPage: Int,
    visibilityThresholdPx: Float = DEFAULT_PAGER_SNAP_VISIBILITY_THRESHOLD_PX,
    preemptUserInput: Boolean = true,
) {
    if (targetPage !in 0 until pageCount) return
    if (preemptUserInput && isScrollInProgress) {
        scroll(MutatePriority.UserInput) {}
    }
    val hopIndex = resolvePagerSlideHopIndex(currentPage, targetPage, pageCount)
    if (hopIndex != null) {
        scrollToPage(hopIndex)
    }
    animateScrollToPage(
        page = targetPage,
        animationSpec = SmdafMotion.tabPagerSpring(
            visibilityThreshold = visibilityThresholdPx,
        ),
    )
}

/**
 * 计算可折叠 Header 的垂直偏移增量，仅作用于 Y 轴滚动。
 *
 * @return Pair(newOffsetPx, consumedY)
 */
internal fun computeHeaderScrollDelta(
    currentOffsetPx: Float,
    deltaY: Float,
    minOffsetPx: Float,
): Pair<Float, Float> {
    if (minOffsetPx >= 0f) return 0f to 0f
    val target = (currentOffsetPx + deltaY).coerceIn(minOffsetPx, 0f)
    val consumed = target - currentOffsetPx
    return target to consumed
}
