package com.smdaf.app.feature.video.player

import androidx.compose.runtime.Immutable

internal val SLEEP_TIMER_PRESET_MINUTES = listOf(15, 30, 45, 60)
internal const val SLEEP_TIMER_EXTEND_MINUTES = 5
internal const val SLEEP_TIMER_MAX_MINUTES = 240

/**
 * 播放器睡眠定时关闭状态：
 * - [Off]：未开启；
 * - [Countdown]：按单调时钟（`elapsedRealtime`）倒计时，到点自动暂停；
 * - [EndOfVideo]：当前视频播完后自动暂停，不继续自动连播或单集循环。
 */
@Immutable
sealed interface SleepTimerState {
    data object Off : SleepTimerState

    @Immutable
    data class Countdown(
        val durationMinutes: Int,
        val endAtElapsedMs: Long,
    ) : SleepTimerState

    data object EndOfVideo : SleepTimerState

    val isActive: Boolean
        get() = this !is Off
}

/** 计算倒计时剩余毫秒数；非倒计时模式返回 `null`，已过期钳位为 `0L`。 */
fun SleepTimerState.remainingMillis(nowElapsedMs: Long): Long? = when (this) {
    is SleepTimerState.Countdown -> (endAtElapsedMs - nowElapsedMs).coerceAtLeast(0L)
    SleepTimerState.Off,
    SleepTimerState.EndOfVideo,
    -> null
}

/** 根据当前状态与单调时间格式化设置项右侧展示文案（如 `关闭`、`播完当前`、`14:32`、`1:05:10`）。 */
fun SleepTimerState.formatBadgeText(nowElapsedMs: Long): String = when (this) {
    SleepTimerState.Off -> "关闭"
    SleepTimerState.EndOfVideo -> "播完当前"
    is SleepTimerState.Countdown -> formatSleepTimerDuration(remainingMillis(nowElapsedMs) ?: 0L)
}

/** 格式化剩余倒计时（向上取整到整秒，避免剩 0.4s 时提前显示 `00:00`）。 */
internal fun formatSleepTimerDuration(remainingMs: Long): String {
    val totalSeconds = ((remainingMs.coerceAtLeast(0L) + 999L) / 1_000L).coerceAtLeast(0L)
    val hours = totalSeconds / 3_600L
    val minutes = (totalSeconds % 3_600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        "%d:%02d:%02d".format(java.util.Locale.US, hours, minutes, seconds)
    } else {
        "%02d:%02d".format(java.util.Locale.US, minutes, seconds)
    }
}

/** 计算新设定时或延长定时后的倒计时状态与实际延迟毫秒数。 */
internal fun planCountdownSleepTimer(
    minutes: Int,
    nowElapsedMs: Long,
): Pair<SleepTimerState.Countdown, Long> {
    val clampedMinutes = minutes.coerceIn(1, SLEEP_TIMER_MAX_MINUTES)
    val delayMs = clampedMinutes * 60_000L
    val state = SleepTimerState.Countdown(
        durationMinutes = clampedMinutes,
        endAtElapsedMs = nowElapsedMs + delayMs,
    )
    return state to delayMs
}

/** 在当前倒计时基础上延长指定分钟数（总剩余时长上限 [SLEEP_TIMER_MAX_MINUTES] 分钟）；非倒计时态则新建倒计时。 */
internal fun extendCountdownSleepTimer(
    current: SleepTimerState,
    extraMinutes: Int,
    nowElapsedMs: Long,
): Pair<SleepTimerState.Countdown, Long> {
    val extra = extraMinutes.coerceIn(1, SLEEP_TIMER_MAX_MINUTES)
    val maxDurationMs = SLEEP_TIMER_MAX_MINUTES * 60_000L
    if (current !is SleepTimerState.Countdown) {
        return planCountdownSleepTimer(extra, nowElapsedMs)
    }
    val remainingMs = (current.endAtElapsedMs - nowElapsedMs).coerceAtLeast(0L)
    val nextDelayMs = (remainingMs + extra * 60_000L).coerceIn(1_000L, maxDurationMs)
    val nextDurationMinutes = ((nextDelayMs + 59_999L) / 60_000L).toInt().coerceIn(1, SLEEP_TIMER_MAX_MINUTES)
    val state = SleepTimerState.Countdown(
        durationMinutes = nextDurationMinutes,
        endAtElapsedMs = nowElapsedMs + nextDelayMs,
    )
    return state to nextDelayMs
}

/** 当「播完当前视频」定时激活时，临时压制内核单集循环，避免播完继续重头循环。 */
internal fun effectiveSingleLoopForSleepTimer(
    singleLoopEnabled: Boolean,
    sleepTimer: SleepTimerState,
): Boolean = singleLoopEnabled && sleepTimer !is SleepTimerState.EndOfVideo

/** 当「播完当前视频」定时激活时，同时临时压制内核列表循环，避免单视频队列在 REPEAT_MODE_ALL 下无限重播。 */
internal fun effectiveListLoopForSleepTimer(
    listLoopEnabled: Boolean,
    sleepTimer: SleepTimerState,
): Boolean = listLoopEnabled && sleepTimer !is SleepTimerState.EndOfVideo
