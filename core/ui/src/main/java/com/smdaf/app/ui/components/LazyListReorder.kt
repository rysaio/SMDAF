package com.smdaf.app.ui.components

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

const val LAZY_REORDER_EDGE_ZONE_DP = 40f
const val LAZY_REORDER_MAX_VIEWPORT_FRACTION = 0.16f
const val LAZY_REORDER_MIN_SPEED_DP_PER_SEC = 55f
const val LAZY_REORDER_MAX_SPEED_DP_PER_SEC = 420f
const val LAZY_REORDER_INTENT_SLOP_DP = 6f
const val LAZY_REORDER_MAX_FRAME_DT_SEC = 0.05f

/**
 * 计算拖动排序时的边缘自动滚动速度（px/s，帧率无关）：
 * 边缘感应区收窄为 `min(edgeZonePx, viewportHeight * 0.16)`，起始即在边缘区时须朝边界移动超过防误触阈值才滚。
 */
fun computeLazyListAutoScrollSpeedPxPerSec(
    pointerY: Float,
    startPointerY: Float,
    viewportHeightPx: Float,
    edgeZonePx: Float,
    minSpeedPxPerSec: Float,
    maxSpeedPxPerSec: Float,
    intentSlopPx: Float,
    canScrollBackward: Boolean,
    canScrollForward: Boolean,
): Float {
    if (viewportHeightPx <= 1f || edgeZonePx <= 0f) return 0f
    val effectiveZone = minOf(edgeZonePx, viewportHeightPx * LAZY_REORDER_MAX_VIEWPORT_FRACTION)
    if (effectiveZone <= 1f) return 0f

    if (pointerY < effectiveZone && canScrollBackward) {
        val startedInTop = startPointerY < effectiveZone
        val upwardIntent = !startedInTop ||
            pointerY <= startPointerY - intentSlopPx ||
            (pointerY <= 0f && pointerY < startPointerY)
        if (!upwardIntent) return 0f
        val ratio = ((effectiveZone - pointerY) / effectiveZone).coerceIn(0f, 1f)
        return -(minSpeedPxPerSec + (maxSpeedPxPerSec - minSpeedPxPerSec) * ratio * ratio)
    }

    val bottomEdgeStart = viewportHeightPx - effectiveZone
    if (pointerY > bottomEdgeStart && canScrollForward) {
        val startedInBottom = startPointerY > bottomEdgeStart
        val downwardIntent = !startedInBottom ||
            pointerY >= startPointerY + intentSlopPx ||
            (pointerY >= viewportHeightPx && pointerY > startPointerY)
        if (!downwardIntent) return 0f
        val ratio = ((pointerY - bottomEdgeStart) / effectiveZone).coerceIn(0f, 1f)
        return minSpeedPxPerSec + (maxSpeedPxPerSec - minSpeedPxPerSec) * ratio * ratio
    }

    return 0f
}

/**
 * 通用 LazyColumn 右侧手柄拖动排序状态（供播放队列、收藏夹与收藏夹内视频排序共用）：
 * 支持按索引限制可拖动项与允许落点，跨格换位与边缘自动滚动期间无单帧跳动。
 */
@Stable
class LazyListReorderState(
    private val listState: LazyListState,
    private val scope: CoroutineScope,
    private val edgeZonePx: Float,
    private val minScrollPxPerSec: Float,
    private val maxScrollPxPerSec: Float,
    private val intentSlopPx: Float,
    private val canDragIndexProvider: () -> (Int) -> Boolean,
    private val canDropAtIndexProvider: () -> (Int) -> Boolean,
    private val onMoveProvider: () -> (Int, Int) -> Unit,
    private val onDragEndProvider: () -> () -> Unit,
    private val onSwapHaptic: () -> Unit,
) {
    var draggingKey by mutableStateOf<Any?>(null)
        private set

    val isDragging: Boolean
        get() = draggingKey != null

    private var expectedIndex: Int = -1
    private var grabOffsetY: Float = 0f
    private var draggedItemSize: Int = 0
    private var startPointerY: Float = 0f
    private var rawPointerY: Float = 0f
    private var fingerContentY by mutableFloatStateOf(0f)
    private var autoScrollJob: Job? = null

    fun startDrag(pointerY: Float, haptics: HapticFeedback): Boolean {
        val layout = listState.layoutInfo
        if (layout.totalItemsCount <= 1) return false
        val contentY = pointerY + layout.viewportStartOffset
        val hit = layout.visibleItemsInfo.firstOrNull { contentY >= it.offset && contentY <= it.offset + it.size }
            ?: return false
        if (!canDragIndexProvider().invoke(hit.index)) return false
        draggingKey = hit.key
        expectedIndex = hit.index
        grabOffsetY = contentY - hit.offset
        draggedItemSize = hit.size
        startPointerY = pointerY
        rawPointerY = pointerY
        fingerContentY = clampFingerContentY(contentY, layout)
        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
        startAutoScrollLoop()
        return true
    }

    fun dragTo(pointerY: Float) {
        if (draggingKey == null) return
        val layout = listState.layoutInfo
        rawPointerY = pointerY
        fingerContentY = clampFingerContentY(pointerY + layout.viewportStartOffset, layout)
        checkSwap()
    }

    fun offsetForKey(key: Any): Float {
        if (draggingKey != key) return 0f
        val current = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key } ?: return 0f
        return (fingerContentY - grabOffsetY) - current.offset
    }

    fun endDrag() {
        val wasDragging = draggingKey != null
        autoScrollJob?.cancel()
        autoScrollJob = null
        draggingKey = null
        expectedIndex = -1
        if (wasDragging) onDragEndProvider().invoke()
    }

    private fun clampFingerContentY(rawContentY: Float, layout: LazyListLayoutInfo): Float {
        val minTop = layout.viewportStartOffset - draggedItemSize * 0.15f
        val maxTop = (layout.viewportEndOffset - draggedItemSize * 0.85f).coerceAtLeast(minTop)
        return (rawContentY - grabOffsetY).coerceIn(minTop, maxTop) + grabOffsetY
    }

    private fun checkSwap() {
        val key = draggingKey ?: return
        val layout = listState.layoutInfo
        val current = layout.visibleItemsInfo.firstOrNull { it.key == key } ?: return
        if (current.index != expectedIndex) return

        val canDrop = canDropAtIndexProvider()
        val desiredCenter = (fingerContentY - grabOffsetY) + current.size / 2f
        val currentCenter = current.offset + current.size / 2f
        val target = when {
            desiredCenter > currentCenter -> layout.visibleItemsInfo
                .filter { it.index > current.index && canDrop(it.index) && (it.offset + it.size / 2f) <= desiredCenter }
                .maxByOrNull { it.index }
            desiredCenter < currentCenter -> layout.visibleItemsInfo
                .filter { it.index < current.index && canDrop(it.index) && (it.offset + it.size / 2f) >= desiredCenter }
                .minByOrNull { it.index }
            else -> null
        } ?: return

        if (target.index == current.index || target.index !in 0 until layout.totalItemsCount) return
        expectedIndex = target.index
        val firstIndex = listState.firstVisibleItemIndex
        val firstOffset = listState.firstVisibleItemScrollOffset
        if (current.index == firstIndex || target.index == firstIndex) {
            listState.requestScrollToItem(firstIndex, firstOffset)
        }
        onMoveProvider().invoke(current.index, target.index)
        onSwapHaptic()
    }

    private fun startAutoScrollLoop() {
        autoScrollJob?.cancel()
        autoScrollJob = scope.launch {
            var lastFrameNanos = withFrameNanos { it }
            while (isActive && draggingKey != null) {
                val nowNanos = withFrameNanos { it }
                val dtSec = ((nowNanos - lastFrameNanos) / 1_000_000_000f)
                    .coerceIn(0f, LAZY_REORDER_MAX_FRAME_DT_SEC)
                lastFrameNanos = nowNanos
                val layout = listState.layoutInfo
                val speed = computeLazyListAutoScrollSpeedPxPerSec(
                    pointerY = rawPointerY,
                    startPointerY = startPointerY,
                    viewportHeightPx = layout.viewportSize.height.toFloat(),
                    edgeZonePx = edgeZonePx,
                    minSpeedPxPerSec = minScrollPxPerSec,
                    maxSpeedPxPerSec = maxScrollPxPerSec,
                    intentSlopPx = intentSlopPx,
                    canScrollBackward = listState.canScrollBackward,
                    canScrollForward = listState.canScrollForward,
                )
                val delta = speed * dtSec
                if (delta != 0f) {
                    val consumed = listState.scrollBy(delta)
                    if (consumed != 0f) checkSwap()
                }
            }
        }
    }
}

@Composable
fun rememberLazyListReorderState(
    listState: LazyListState,
    canDragIndex: (Int) -> Boolean = { true },
    canDropAtIndex: (Int) -> Boolean = canDragIndex,
    onMove: (Int, Int) -> Unit,
    onDragEnd: () -> Unit = {},
): LazyListReorderState {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val latestCanDrag by rememberUpdatedState(canDragIndex)
    val latestCanDrop by rememberUpdatedState(canDropAtIndex)
    val latestOnMove by rememberUpdatedState(onMove)
    val latestOnDragEnd by rememberUpdatedState(onDragEnd)
    val edgeZonePx = with(density) { LAZY_REORDER_EDGE_ZONE_DP.dp.toPx() }
    val minScrollPxPerSec = with(density) { LAZY_REORDER_MIN_SPEED_DP_PER_SEC.dp.toPx() }
    val maxScrollPxPerSec = with(density) { LAZY_REORDER_MAX_SPEED_DP_PER_SEC.dp.toPx() }
    val intentSlopPx = with(density) { LAZY_REORDER_INTENT_SLOP_DP.dp.toPx() }
    return remember(listState, scope, edgeZonePx, minScrollPxPerSec, maxScrollPxPerSec, intentSlopPx, haptics) {
        LazyListReorderState(
            listState = listState,
            scope = scope,
            edgeZonePx = edgeZonePx,
            minScrollPxPerSec = minScrollPxPerSec,
            maxScrollPxPerSec = maxScrollPxPerSec,
            intentSlopPx = intentSlopPx,
            canDragIndexProvider = { latestCanDrag },
            canDropAtIndexProvider = { latestCanDrop },
            onMoveProvider = { latestOnMove },
            onDragEndProvider = { latestOnDragEnd },
            onSwapHaptic = { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove) },
        )
    }
}

@Composable
fun Modifier.dragReorderHandleArea(
    reorderState: LazyListReorderState,
    enabled: Boolean = true,
    handleHitWidth: Dp = 52.dp,
): Modifier {
    LaunchedEffect(reorderState, enabled) {
        if (!enabled && reorderState.isDragging) reorderState.endDrag()
    }
    if (!enabled) return this
    val haptics = LocalHapticFeedback.current
    val hitWidthPx = with(LocalDensity.current) { handleHitWidth.toPx() }
    return pointerInput(reorderState, hitWidthPx, haptics) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            if (down.position.x < size.width - hitWidthPx) return@awaitEachGesture
            if (!reorderState.startDrag(down.position.y, haptics)) return@awaitEachGesture
            down.consume()
            try {
                var pointerId = down.id
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == pointerId }
                        ?: event.changes.firstOrNull { it.pressed }
                    if (change == null || !change.pressed) {
                        change?.consume()
                        break
                    }
                    pointerId = change.id
                    change.consume()
                    reorderState.dragTo(change.position.y)
                }
            } finally {
                reorderState.endDrag()
            }
        }
    }
}
