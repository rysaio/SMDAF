package com.smdaf.app.domain

/**
 * 轻量播放与队列调试追踪器（默认关闭，仅 Debug 构建安装日志输出与崩溃快照）：
 * - Release 构建中 `enabled` 恒为 `false`，[record] 的消息 lambda 不会被求值或分配字符串；
 * - Debug 构建下保留近期环形缓冲，供 ADB 广播实时转储或崩溃前自动落日志，便于定位队列/切集/拖动卡顿问题。
 */
object PlaybackDebugTrace {
    const val TAG = "SMDAF_PLAYBACK"
    private const val MAX_EVENTS = 240

    @Volatile
    var enabled: Boolean = false
        private set

    @Volatile
    private var sink: ((tag: String, message: String) -> Unit)? = null

    private val lock = Any()
    private val ring = ArrayDeque<String>(MAX_EVENTS)

    fun install(logSink: (tag: String, message: String) -> Unit) {
        sink = logSink
        enabled = true
    }

    fun uninstall() {
        enabled = false
        sink = null
        clear()
    }

    fun clear() {
        synchronized(lock) {
            ring.clear()
        }
    }

    inline fun record(category: String, message: () -> String) {
        if (!enabled) return
        recordRaw(category, message())
    }

    fun recordRaw(category: String, message: String) {
        if (!enabled) return
        val threadName = Thread.currentThread().name
        val line = "${System.currentTimeMillis()} [$threadName/$category] $message"
        synchronized(lock) {
            if (ring.size >= MAX_EVENTS) ring.removeFirst()
            ring.addLast(line)
        }
        sink?.invoke(TAG, "[$category] $message")
    }

    fun recentEvents(limit: Int = 80): List<String> = synchronized(lock) {
        ring.takeLast(limit.coerceIn(1, MAX_EVENTS))
    }
}
