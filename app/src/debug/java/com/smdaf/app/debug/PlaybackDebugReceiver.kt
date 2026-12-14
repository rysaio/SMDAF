package com.smdaf.app.debug

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.smdaf.app.SmdafApplication
import com.smdaf.app.domain.PlaybackDebugTrace

/**
 * 仅编译进 Debug 包的播放与队列动态调试广播接收器：
 * - `com.smdaf.app.debug.DUMP_PLAYBACK`：输出队列、宿主、内核实时快照及近期事件环，并回写到 `am broadcast` 终端；
 * - `com.smdaf.app.debug.SEEK_END`：将当前播放视频定位至 `duration - offset_ms`（默认 `500ms`），便于快速复现尾段切集；
 * - `com.smdaf.app.debug.CLEAR_TRACE`：清空内存追踪事件环。
 */
class PlaybackDebugReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as? SmdafApplication ?: return
        val container = app.container
        when (intent.action) {
            ACTION_DUMP -> {
                val limit = intent.getIntExtra(EXTRA_LIMIT, 40).coerceIn(1, 200)
                val report = buildString {
                    appendLine("=== SMDAF PLAYBACK DEBUG DUMP ===")
                    appendLine("queue: ${container.playbackQueue.debugSummary()}")
                    appendLine("host: ${container.activePlayback.debugSummary()}")
                    val events = PlaybackDebugTrace.recentEvents(limit)
                    appendLine("trace(${events.size}):")
                    events.forEach { appendLine("  $it") }
                }
                Log.i(PlaybackDebugTrace.TAG, report)
                resultCode = Activity.RESULT_OK
                resultData = report
            }
            ACTION_SEEK_END -> {
                val offsetMs = intent.getLongExtra(EXTRA_OFFSET_MS, 500L).coerceAtLeast(0L)
                val sought = container.activePlayback.debugSeekNearEnd(offsetMs)
                val message = "seek_end(offsetMs=$offsetMs) -> $sought | ${container.activePlayback.debugSummary()}"
                Log.i(PlaybackDebugTrace.TAG, message)
                resultCode = Activity.RESULT_OK
                resultData = message
            }
            ACTION_CLEAR_TRACE -> {
                PlaybackDebugTrace.clear()
                resultCode = Activity.RESULT_OK
                resultData = "trace cleared"
            }
        }
    }

    companion object {
        const val ACTION_DUMP = "com.smdaf.app.debug.DUMP_PLAYBACK"
        const val ACTION_SEEK_END = "com.smdaf.app.debug.SEEK_END"
        const val ACTION_CLEAR_TRACE = "com.smdaf.app.debug.CLEAR_TRACE"
        const val EXTRA_LIMIT = "limit"
        const val EXTRA_OFFSET_MS = "offset_ms"
    }
}
