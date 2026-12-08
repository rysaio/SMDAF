package com.smdaf.app.feature.video

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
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
import com.smdaf.app.domain.PlaylistItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal const val QUEUE_AUTO_SCROLL_EDGE_ZONE_DP = 40f
internal const val QUEUE_AUTO_SCROLL_MAX_VIEWPORT_FRACTION = 0.16f
internal const val QUEUE_AUTO_SCROLL_MIN_SPEED_DP_PER_SEC = 55f
internal const val QUEUE_AUTO_SCROLL_MAX_SPEED_DP_PER_SEC = 420f
internal const val QUEUE_AUTO_SCROLL_INTENT_SLOP_DP = 6f
internal const val QUEUE_AUTO_SCROLL_MAX_FRAME_DT_SEC = 0.05f

/** 为队列条目生成唯一且随元素移动保持稳定的 LazyColumn key，避免重复 bvid 导致键冲突。 */
internal fun uniqueQueueKeys(items: List<PlaylistItem>): List<String> {
    val seen = HashMap<String, Int>(items.size)
    return items.map { item ->
        val count = seen[item.bvid] ?: 0
        seen[item.bvid] = count + 1
        if (count == 0) item.bvid else "${item.bvid}#$count"
    }
}

/**
 * 计算播放队列拖动时的边缘自动滚动速度（px/s，帧率无关）：
 * - 以手指在列表视口中的位置为准，边缘感应区收窄为 `min(edgeZonePx, viewportHeight * 0.16)`，保留约 68%~80% 中央稳定区；
 * - 若起始按压就在边缘区（如首尾可见项），须先朝对应边缘方向移动超过防误触阈值才触发滚动，防止刚抓起就误滚；
 * - 使用二次缓入曲线：刚触边时缓慢微调（约 1 条/秒），贴近或越过边界后平滑加速至可控上限（约 6 条/秒）。
 */
internal fun computeQueueAutoScrollSpeedPxPerSec(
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
    val effectiveZone = minOf(edgeZonePx, viewportHeightPx * QUEUE_AUTO_SCROLL_MAX_VIEWPORT_FRACTION)
    if (effectiveZone <= 1f) return 0f

    if (pointerY < effectiveZone && canScrollBackward) {
        val startedInTopZone = startPointerY < effectiveZone
        val hasUpwardIntent = !startedInTopZone ||
            pointerY <= startPointerY - intentSlopPx ||
            (pointerY <= 0f && pointerY < startPointerY)
        if (!hasUpwardIntent) return 0f
        val ratio = ((effectiveZone - pointerY) / effectiveZone).coerceIn(0f, 1f)
        val eased = ratio * ratio
        return -(minSpeedPxPerSec + (maxSpeedPxPerSec - minSpeedPxPerSec) * eased)
    }

    val bottomEdgeStart = viewportHeightPx - effectiveZone
    if (pointerY > bottomEdgeStart && canScrollForward) {
        val startedInBottomZone = startPointerY > bottomEdgeStart
        val hasDownwardIntent = !startedInBottomZone ||
            pointerY >= startPointerY + intentSlopPx ||
            (pointerY >= viewportHeightPx && pointerY > startPointerY)
        if (!hasDownwardIntent) return 0f
        val ratio = ((pointerY - bottomEdgeStart) / effectiveZone).coerceIn(0f, 1f)
        val eased = ratio * ratio
        return minSpeedPxPerSec + (maxSpeedPxPerSec - minSpeedPxPerSec) * eased
    }

    return 0f
}

/**
 * 播放队列拖动排序状态：
 * - 指针监听挂在静止的外层容器，直接基于手指内容坐标减去条目实时 layout offset 计算 `translationY`，
 *   跨格换位与边缘自动滚动期间均无单帧跳动或坐标漂移；
 * - 仅响应右侧三条纹手柄热区，不干扰列表滚动、点按切集与底部弹层下拉关闭。
 */
@Stable
internal class QueueReorderState(
    private val listState: LazyListState,
    private val scope: CoroutineScope,
    private val edgeZonePx: Float,
    private val minScrollPxPerSec: Float,
    private val maxScrollPxPerSec: Float,
    private val intentSlopPx: Float,
    private val onMoveProvider: () -> (Int, Int) -> Unit,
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
        autoScrollJob?.cancel()
        autoScrollJob = null
        draggingKey = null
        expectedIndex = -1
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

        val desiredCenter = (fingerContentY - grabOffsetY) + current.size / 2f
        val currentCenter = current.offset + current.size / 2f
        val target = when {
            desiredCenter > currentCenter -> layout.visibleItemsInfo
                .filter { it.index > current.index && (it.offset + it.size / 2f) <= desiredCenter }
                .maxByOrNull { it.index }
            desiredCenter < currentCenter -> layout.visibleItemsInfo
                .filter { it.index < current.index && (it.offset + it.size / 2f) >= desiredCenter }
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
                    .coerceIn(0f, QUEUE_AUTO_SCROLL_MAX_FRAME_DT_SEC)
                lastFrameNanos = nowNanos
                val layout = listState.layoutInfo
                val speedPxPerSec = computeQueueAutoScrollSpeedPxPerSec(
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
                val scrollDelta = speedPxPerSec * dtSec
                if (scrollDelta != 0f) {
                    val consumed = listState.scrollBy(scrollDelta)
                    if (consumed != 0f) checkSwap()
                }
            }
        }
    }
}

@Composable
internal fun rememberQueueReorderState(
    listState: LazyListState,
    onMove: (Int, Int) -> Unit,
): QueueReorderState {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val latestOnMove by rememberUpdatedState(onMove)
    val edgeZonePx = with(density) { QUEUE_AUTO_SCROLL_EDGE_ZONE_DP.dp.toPx() }
    val minScrollPxPerSec = with(density) { QUEUE_AUTO_SCROLL_MIN_SPEED_DP_PER_SEC.dp.toPx() }
    val maxScrollPxPerSec = with(density) { QUEUE_AUTO_SCROLL_MAX_SPEED_DP_PER_SEC.dp.toPx() }
    val intentSlopPx = with(density) { QUEUE_AUTO_SCROLL_INTENT_SLOP_DP.dp.toPx() }
    return remember(listState, scope, edgeZonePx, minScrollPxPerSec, maxScrollPxPerSec, intentSlopPx, haptics) {
        QueueReorderState(
            listState = listState,
            scope = scope,
            edgeZonePx = edgeZonePx,
            minScrollPxPerSec = minScrollPxPerSec,
            maxScrollPxPerSec = maxScrollPxPerSec,
            intentSlopPx = intentSlopPx,
            onMoveProvider = { latestOnMove },
            onSwapHaptic = { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove) },
        )
    }
}

/** 拦截右侧手柄热区内的拖动手势，驱动 [QueueReorderState] 进行悬浮排序。 */
@Composable
internal fun Modifier.queueDragReorderHandleArea(
    reorderState: QueueReorderState,
    handleHitWidth: Dp = 48.dp,
): Modifier {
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
