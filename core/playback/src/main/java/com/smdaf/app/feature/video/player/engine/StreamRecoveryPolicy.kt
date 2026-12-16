package com.smdaf.app.feature.video.player.engine

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import com.smdaf.app.data.bilibili.PlaybackSource
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * 后台与长视频播放流恢复与主动续期策略（纯 Kotlin，双内核共用）：
 * - 替代旧版仅在 `onRenderedFirstFrame` 重置的单次布尔锁：后台纯音频播放无视频帧渲染，
 *   以「窗口内重试配额 + 稳定播放后自动重置」支持数小时长视频多次经历 CDN 签名过期或网络切换；
 * - 解析 B 站流 URL 的 `deadline` / `e` 过期时间戳，在到期前提前调度主动无感续期，避免后台播到中途突然 403 断流。
 */
internal class StreamRecoveryPolicy(
    private val maxAttemptsPerWindow: Int = DEFAULT_MAX_ATTEMPTS_PER_WINDOW,
    private val windowMs: Long = DEFAULT_WINDOW_MS,
    private val healthyResetDelayMs: Long = DEFAULT_HEALTHY_RESET_DELAY_MS,
) {
    private var attemptCount: Int = 0
    private var windowStartMs: Long = 0L
    private var lastAttemptMs: Long = 0L

    fun tryConsumeAttempt(nowMs: Long): Boolean {
        if (attemptCount > 0 && nowMs - windowStartMs >= windowMs) {
            attemptCount = 0
            windowStartMs = 0L
        }
        if (attemptCount >= maxAttemptsPerWindow) {
            return false
        }
        if (attemptCount == 0) {
            windowStartMs = nowMs
        }
        attemptCount += 1
        lastAttemptMs = nowMs
        return true
    }

    /** 播放器重新进入健康播放态（不依赖视频首帧渲染，纯音频后台同样生效）时尝试重置恢复配额。 */
    fun onPlaybackHealthy(nowMs: Long) {
        if (attemptCount == 0) return
        if (nowMs - lastAttemptMs >= healthyResetDelayMs) {
            reset()
        }
    }

    fun reset() {
        attemptCount = 0
        windowStartMs = 0L
        lastAttemptMs = 0L
    }

    companion object {
        const val DEFAULT_MAX_ATTEMPTS_PER_WINDOW = 3
        const val DEFAULT_WINDOW_MS = 120_000L
        const val DEFAULT_HEALTHY_RESET_DELAY_MS = 10_000L
    }
}

internal fun isRecoverableStreamHttpStatus(statusCode: Int?): Boolean =
    statusCode != null && (statusCode in RECOVERABLE_HTTP_STATUSES || statusCode in 500..599)

internal fun extractStreamDeadlineEpochMs(url: String): Long? {
    val parsed = url.toHttpUrlOrNull() ?: return null
    val raw = parsed.queryParameter("deadline") ?: parsed.queryParameter("e") ?: return null
    val epochSeconds = raw.toLongOrNull()?.takeIf { it > MIN_VALID_EPOCH_SECONDS } ?: return null
    return epochSeconds * 1_000L
}

internal fun extractEarliestStreamDeadlineMs(source: PlaybackSource): Long? {
    val urls = when (source) {
        is PlaybackSource.Dash -> source.audio.mapNotNull { it.urls.firstOrNull() } +
            source.video.mapNotNull { it.urls.firstOrNull() }
        is PlaybackSource.Progressive -> source.parts.mapNotNull { it.urls.firstOrNull() }
    }
    return urls.mapNotNull(::extractStreamDeadlineEpochMs).minOrNull()
}

/**
 * 计算下一次主动续期等待时长（毫秒）：
 * - 在流 URL 最早签名过期时间前 [leadTimeMs]（默认 3 分钟）触发一次静默换流；
 * - 若流无签名时间戳或已过期则返回 `null`（交由报错即时恢复兜底）；
 * - 若剩余时间已小于 [leadTimeMs] 但仍未过期，至少间隔 [minDelayMs] 后再刷新，避免刚换完流就紧接循环刷新。
 */
internal fun computeProactiveRefreshDelayMs(
    source: PlaybackSource,
    nowMs: Long,
    leadTimeMs: Long = PROACTIVE_REFRESH_LEAD_MS,
    minDelayMs: Long = PROACTIVE_REFRESH_MIN_DELAY_MS,
): Long? {
    val earliestDeadlineMs = extractEarliestStreamDeadlineMs(source) ?: return null
    val remainingMs = earliestDeadlineMs - nowMs
    if (remainingMs <= 0L) return null
    return (remainingMs - leadTimeMs).coerceAtLeast(minDelayMs)
}

internal val STREAM_REFRESH_RETRY_BACKOFFS_MS: LongArray = longArrayOf(2_000L, 4_000L, 8_000L, 15_000L, 30_000L)
internal val PROACTIVE_REFRESH_RETRY_BACKOFFS_MS: LongArray = longArrayOf(15_000L, 30_000L, 60_000L)

internal fun computeResolvedCacheExpiryMs(source: PlaybackSource, nowMs: Long): Long =
    extractEarliestStreamDeadlineMs(source)?.let { minOf(nowMs + 15 * 60_000L, it - PROACTIVE_REFRESH_LEAD_MS) }
        ?: (nowMs + 5 * 60_000L)

/** 双内核与宿主共用的轻量 WakeLock + WifiLock 保活器（支持周期续租与安全兜底超时）。 */
internal class PlaybackWakeLocks(context: Context, tag: String) {
    private val appContext = context.applicationContext
    private val wakeLock by lazy {
        runCatching {
            appContext.getSystemService(PowerManager::class.java)
                ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, tag)?.apply { setReferenceCounted(false) }
        }.getOrNull()
    }
    private val wifiLock by lazy {
        runCatching {
            @Suppress("DEPRECATION")
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF
            appContext.getSystemService(WifiManager::class.java)
                ?.createWifiLock(mode, "${tag}_wifi")?.apply { setReferenceCounted(false) }
        }.getOrNull()
    }
    private var lastAcquireElapsedMs: Long = 0L
    private var refCount: Int = 0

    fun setHeld(held: Boolean, timeoutMs: Long, renewAfterMs: Long = 0L) {
        val now = SystemClock.elapsedRealtime()
        runCatching {
            if (held) {
                val needRenew = renewAfterMs > 0L && now - lastAcquireElapsedMs >= renewAfterMs
                if (wakeLock?.let { !it.isHeld || needRenew } == true) {
                    wakeLock?.acquire(timeoutMs)
                    lastAcquireElapsedMs = now
                }
                if (wifiLock?.isHeld == false) wifiLock?.acquire()
            } else {
                releaseNow()
            }
        }
    }

    suspend inline fun <T> holdWhile(enabled: Boolean, timeoutMs: Long, block: () -> T): T {
        if (!enabled) return block()
        if (++refCount == 1) setHeld(true, timeoutMs)
        return try {
            block()
        } finally {
            if (refCount > 0 && --refCount == 0) releaseNow()
        }
    }

    fun releaseNow() {
        refCount = 0
        lastAcquireElapsedMs = 0L
        runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
        runCatching { if (wifiLock?.isHeld == true) wifiLock?.release() }
    }
}

private val RECOVERABLE_HTTP_STATUSES = setOf(403, 404, 408, 410, 416, 429)
private const val MIN_VALID_EPOCH_SECONDS = 1_600_000_000L
private const val PROACTIVE_REFRESH_LEAD_MS = 180_000L
private const val PROACTIVE_REFRESH_MIN_DELAY_MS = 60_000L
