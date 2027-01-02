package com.smdaf.app.feature.video

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.smdaf.app.domain.PlaylistItem
import com.smdaf.app.ui.components.LAZY_REORDER_EDGE_ZONE_DP
import com.smdaf.app.ui.components.LAZY_REORDER_INTENT_SLOP_DP
import com.smdaf.app.ui.components.LAZY_REORDER_MAX_FRAME_DT_SEC
import com.smdaf.app.ui.components.LAZY_REORDER_MAX_SPEED_DP_PER_SEC
import com.smdaf.app.ui.components.LAZY_REORDER_MAX_VIEWPORT_FRACTION
import com.smdaf.app.ui.components.LAZY_REORDER_MIN_SPEED_DP_PER_SEC
import com.smdaf.app.ui.components.LazyListReorderState
import com.smdaf.app.ui.components.computeLazyListAutoScrollSpeedPxPerSec
import com.smdaf.app.ui.components.dragReorderHandleArea
import com.smdaf.app.ui.components.rememberLazyListReorderState

internal const val QUEUE_AUTO_SCROLL_EDGE_ZONE_DP = LAZY_REORDER_EDGE_ZONE_DP
internal const val QUEUE_AUTO_SCROLL_MAX_VIEWPORT_FRACTION = LAZY_REORDER_MAX_VIEWPORT_FRACTION
internal const val QUEUE_AUTO_SCROLL_MIN_SPEED_DP_PER_SEC = LAZY_REORDER_MIN_SPEED_DP_PER_SEC
internal const val QUEUE_AUTO_SCROLL_MAX_SPEED_DP_PER_SEC = LAZY_REORDER_MAX_SPEED_DP_PER_SEC
internal const val QUEUE_AUTO_SCROLL_INTENT_SLOP_DP = LAZY_REORDER_INTENT_SLOP_DP
internal const val QUEUE_AUTO_SCROLL_MAX_FRAME_DT_SEC = LAZY_REORDER_MAX_FRAME_DT_SEC

internal typealias QueueReorderState = LazyListReorderState

/** 为队列条目生成唯一且随元素移动保持稳定的 LazyColumn key，避免重复 bvid 导致键冲突。 */
internal fun uniqueQueueKeys(items: List<PlaylistItem>): List<String> {
    val seen = HashMap<String, Int>(items.size)
    return items.map { item ->
        val base = item.itemKey
        val count = seen[base] ?: 0
        seen[base] = count + 1
        if (count == 0) base else "$base#$count"
    }
}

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
): Float = computeLazyListAutoScrollSpeedPxPerSec(
    pointerY = pointerY,
    startPointerY = startPointerY,
    viewportHeightPx = viewportHeightPx,
    edgeZonePx = edgeZonePx,
    minSpeedPxPerSec = minSpeedPxPerSec,
    maxSpeedPxPerSec = maxSpeedPxPerSec,
    intentSlopPx = intentSlopPx,
    canScrollBackward = canScrollBackward,
    canScrollForward = canScrollForward,
)

@Composable
internal fun rememberQueueReorderState(
    listState: LazyListState,
    onMove: (Int, Int) -> Unit,
): QueueReorderState = rememberLazyListReorderState(
    listState = listState,
    onMove = onMove,
)

@Composable
internal fun Modifier.queueDragReorderHandleArea(
    reorderState: QueueReorderState,
    handleHitWidth: Dp = 48.dp,
): Modifier = dragReorderHandleArea(
    reorderState = reorderState,
    handleHitWidth = handleHitWidth,
)
