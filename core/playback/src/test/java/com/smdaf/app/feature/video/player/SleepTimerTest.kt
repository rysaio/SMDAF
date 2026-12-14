package com.smdaf.app.feature.video.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 播放器睡眠定时关闭状态与计算逻辑单测。 */
class SleepTimerTest {
    @Test
    fun `off and end of video states expose expected badges and null remaining time`() {
        assertFalse(SleepTimerState.Off.isActive)
        assertNull(SleepTimerState.Off.remainingMillis(10_000L))
        assertEquals("关闭", SleepTimerState.Off.formatBadgeText(10_000L))

        assertTrue(SleepTimerState.EndOfVideo.isActive)
        assertNull(SleepTimerState.EndOfVideo.remainingMillis(10_000L))
        assertEquals("播完当前", SleepTimerState.EndOfVideo.formatBadgeText(10_000L))
    }

    @Test
    fun `planCountdownSleepTimer clamps bounds and formats remaining duration cleanly`() {
        val (planned, delayMs) = planCountdownSleepTimer(minutes = 15, nowElapsedMs = 1_000L)
        assertTrue(planned.isActive)
        assertEquals(15, planned.durationMinutes)
        assertEquals(900_000L, delayMs)
        assertEquals(901_000L, planned.endAtElapsedMs)
        assertEquals(900_000L, planned.remainingMillis(1_000L))
        assertEquals("15:00", planned.formatBadgeText(1_000L))
        assertEquals("14:59", planned.formatBadgeText(2_000L))
        // 剩余 400ms 向上取整显示 00:01，避免提前显示 00:00
        assertEquals("00:01", planned.formatBadgeText(900_600L))
        assertEquals("00:00", planned.formatBadgeText(901_000L))
        assertEquals("00:00", planned.formatBadgeText(905_000L))

        val (minClamped, minDelay) = planCountdownSleepTimer(minutes = 0, nowElapsedMs = 0L)
        assertEquals(1, minClamped.durationMinutes)
        assertEquals(60_000L, minDelay)

        val (maxClamped, maxDelay) = planCountdownSleepTimer(minutes = 999, nowElapsedMs = 0L)
        assertEquals(SLEEP_TIMER_MAX_MINUTES, maxClamped.durationMinutes)
        assertEquals(SLEEP_TIMER_MAX_MINUTES * 60_000L, maxDelay)
        assertEquals("4:00:00", maxClamped.formatBadgeText(0L))
    }

    @Test
    fun `extendCountdownSleepTimer extends active countdown and starts fresh from non-countdown`() {
        val (initial, _) = planCountdownSleepTimer(minutes = 15, nowElapsedMs = 10_000L)
        // 5 分钟后剩余 10 分钟，延长 5 分钟后应为 15 分钟
        val nowAfter5Min = 10_000L + 5 * 60_000L
        val (extended, extendedDelay) = extendCountdownSleepTimer(
            current = initial,
            extraMinutes = SLEEP_TIMER_EXTEND_MINUTES,
            nowElapsedMs = nowAfter5Min,
        )
        assertEquals(15 * 60_000L, extendedDelay)
        assertEquals(nowAfter5Min + 15 * 60_000L, extended.endAtElapsedMs)
        assertEquals(15, extended.durationMinutes)

        // 从关闭或播完当前状态延长，直接开启 5 分钟倒计时
        val (fromOff, offDelay) = extendCountdownSleepTimer(
            current = SleepTimerState.Off,
            extraMinutes = SLEEP_TIMER_EXTEND_MINUTES,
            nowElapsedMs = 5_000L,
        )
        assertEquals(5, fromOff.durationMinutes)
        assertEquals(5 * 60_000L, offDelay)

        val (fromEndOfVideo, eovDelay) = extendCountdownSleepTimer(
            current = SleepTimerState.EndOfVideo,
            extraMinutes = SLEEP_TIMER_EXTEND_MINUTES,
            nowElapsedMs = 5_000L,
        )
        assertEquals(5, fromEndOfVideo.durationMinutes)
        assertEquals(5 * 60_000L, eovDelay)
    }

    @Test
    fun `effective loop helpers suppress both single and list loop only for end of video mode`() {
        assertTrue(effectiveSingleLoopForSleepTimer(singleLoopEnabled = true, sleepTimer = SleepTimerState.Off))
        assertTrue(effectiveListLoopForSleepTimer(listLoopEnabled = true, sleepTimer = SleepTimerState.Off))
        val countdown = SleepTimerState.Countdown(durationMinutes = 30, endAtElapsedMs = 1_800_000L)
        assertTrue(effectiveSingleLoopForSleepTimer(singleLoopEnabled = true, sleepTimer = countdown))
        assertTrue(effectiveListLoopForSleepTimer(listLoopEnabled = true, sleepTimer = countdown))
        assertFalse(effectiveSingleLoopForSleepTimer(singleLoopEnabled = true, sleepTimer = SleepTimerState.EndOfVideo))
        assertFalse(effectiveListLoopForSleepTimer(listLoopEnabled = true, sleepTimer = SleepTimerState.EndOfVideo))
        assertFalse(effectiveSingleLoopForSleepTimer(singleLoopEnabled = false, sleepTimer = SleepTimerState.Off))
        assertFalse(effectiveListLoopForSleepTimer(listLoopEnabled = false, sleepTimer = SleepTimerState.Off))
    }

    @Test
    fun `formatSleepTimerDuration formats minutes and hours properly`() {
        assertEquals("00:00", formatSleepTimerDuration(-100L))
        assertEquals("00:00", formatSleepTimerDuration(0L))
        assertEquals("00:01", formatSleepTimerDuration(1L))
        assertEquals("00:59", formatSleepTimerDuration(59_000L))
        assertEquals("01:00", formatSleepTimerDuration(60_000L))
        assertEquals("1:00:00", formatSleepTimerDuration(3_600_000L))
        assertEquals("1:05:10", formatSleepTimerDuration(3_910_000L))
    }
}
