package com.smdaf.app.feature.video.player

import androidx.compose.runtime.Immutable
import com.smdaf.app.domain.SponsorBlockSkipMode
import com.smdaf.app.domain.SponsorSegment

internal const val SPONSOR_UNDO_PROMPT_DURATION_MS = 5_000L
private const val SPONSOR_END_TOLERANCE_MS = 300L

@Immutable
data class SponsorBlockUndoPrompt(
    val segment: SponsorSegment,
    val returnPositionMs: Long,
    val expiresAtElapsedMs: Long,
)

@Immutable
data class SponsorBlockUiState(
    val segments: List<SponsorSegment> = emptyList(),
    val activeManualSegment: SponsorSegment? = null,
    val undoPrompt: SponsorBlockUndoPrompt? = null,
)

sealed interface SponsorBlockAction {
    data object None : SponsorBlockAction
    data class SeekTo(val targetMs: Long, val segment: SponsorSegment) : SponsorBlockAction
}

/**
 * 空降助手（SponsorBlock）单次播放会话状态机：
 * - 严格保证同一片段（按 `uuid`）在单次播放会话中至多自动跳过一次，防止用户手动拖回或撤销跳回后陷入死循环重跳；
 * - 支持自动跳过与手动点按跳过两种策略，并在跳过后提供限时撤销跳回提示；
 * - 切视频、切分 P 或关闭空降助手时调用 [reset] 清空全部记录。
 */
internal class SponsorBlockController {
    private var segments: List<SponsorSegment> = emptyList()
    private val autoSkippedUuids = LinkedHashSet<String>()
    private val dismissedManualUuids = LinkedHashSet<String>()
    private var activeManualSegment: SponsorSegment? = null
    private var undoPrompt: SponsorBlockUndoPrompt? = null

    fun snapshot(): SponsorBlockUiState = SponsorBlockUiState(
        segments = segments,
        activeManualSegment = activeManualSegment,
        undoPrompt = undoPrompt,
    )

    fun reset() {
        segments = emptyList()
        autoSkippedUuids.clear()
        dismissedManualUuids.clear()
        activeManualSegment = null
        undoPrompt = null
    }

    fun setSegments(newSegments: List<SponsorSegment>) {
        segments = newSegments
        if (activeManualSegment != null && newSegments.none { it.uuid == activeManualSegment?.uuid }) {
            activeManualSegment = null
        }
    }

    fun onPositionUpdate(
        positionMs: Long,
        durationMs: Long,
        isPlaying: Boolean,
        enabled: Boolean,
        skipMode: SponsorBlockSkipMode,
        nowElapsedMs: Long,
    ): SponsorBlockAction {
        val currentUndo = undoPrompt
        if (currentUndo != null && nowElapsedMs >= currentUndo.expiresAtElapsedMs) {
            undoPrompt = null
        }
        if (!enabled || segments.isEmpty() || positionMs < 0L) {
            activeManualSegment = null
            return SponsorBlockAction.None
        }
        val matched = findMatchingSegment(positionMs)
        if (matched == null) {
            activeManualSegment = null
            return SponsorBlockAction.None
        }
        return when (skipMode) {
            SponsorBlockSkipMode.AUTO -> {
                if (matched.uuid !in autoSkippedUuids) {
                    if (isPlaying) {
                        autoSkippedUuids.add(matched.uuid)
                        activeManualSegment = null
                        val targetMs = clampSkipTarget(matched.endMs, durationMs)
                        undoPrompt = SponsorBlockUndoPrompt(
                            segment = matched,
                            returnPositionMs = positionMs.coerceAtLeast(0L),
                            expiresAtElapsedMs = nowElapsedMs + SPONSOR_UNDO_PROMPT_DURATION_MS,
                        )
                        SponsorBlockAction.SeekTo(targetMs = targetMs, segment = matched)
                    } else {
                        SponsorBlockAction.None
                    }
                } else {
                    // 已自动跳过一次（如用户手动拖回或撤销跳回）：绝不再自动重跳
                    activeManualSegment = null
                    SponsorBlockAction.None
                }
            }
            SponsorBlockSkipMode.MANUAL -> {
                activeManualSegment = if (matched.uuid in dismissedManualUuids) null else matched
                SponsorBlockAction.None
            }
        }
    }

    fun manualSkip(
        segment: SponsorSegment,
        currentPositionMs: Long,
        durationMs: Long,
        nowElapsedMs: Long,
    ): Long {
        autoSkippedUuids.add(segment.uuid)
        dismissedManualUuids.add(segment.uuid)
        activeManualSegment = null
        undoPrompt = SponsorBlockUndoPrompt(
            segment = segment,
            returnPositionMs = currentPositionMs.coerceAtLeast(0L),
            expiresAtElapsedMs = nowElapsedMs + SPONSOR_UNDO_PROMPT_DURATION_MS,
        )
        return clampSkipTarget(segment.endMs, durationMs)
    }

    fun undoSkip(): Long? {
        val prompt = undoPrompt ?: return null
        // 撤销跳回后同样记入 autoSkippedUuids，确保回到区间内不会再次被自动跳过
        autoSkippedUuids.add(prompt.segment.uuid)
        undoPrompt = null
        return prompt.returnPositionMs
    }

    fun dismissManualPrompt(uuid: String) {
        if (uuid.isNotBlank()) {
            dismissedManualUuids.add(uuid)
        }
        if (activeManualSegment?.uuid == uuid) {
            activeManualSegment = null
        }
    }

    fun dismissUndoPrompt() {
        undoPrompt = null
    }

    fun expireUndoIfNeeded(nowElapsedMs: Long): Boolean {
        val prompt = undoPrompt ?: return false
        if (nowElapsedMs >= prompt.expiresAtElapsedMs) {
            undoPrompt = null
            return true
        }
        return false
    }

    private fun findMatchingSegment(positionMs: Long): SponsorSegment? =
        segments.firstOrNull { seg ->
            val effectiveEnd = (seg.endMs - SPONSOR_END_TOLERANCE_MS).coerceAtLeast(seg.startMs + 1L)
            positionMs in seg.startMs until effectiveEnd
        }

    private fun clampSkipTarget(endMs: Long, durationMs: Long): Long {
        val safeEnd = endMs.coerceAtLeast(0L)
        return if (durationMs > 0L) safeEnd.coerceAtMost(durationMs) else safeEnd
    }
}
