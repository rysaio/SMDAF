package com.smdaf.app.feature.video.player

import androidx.media3.common.PlaybackException
import com.smdaf.app.data.bilibili.PlaybackPart
import com.smdaf.app.data.bilibili.PlaybackSource
import com.smdaf.app.data.bilibili.PlaybackTrack
import com.smdaf.app.feature.video.player.engine.StreamRecoveryPolicy
import com.smdaf.app.feature.video.player.engine.computeProactiveRefreshDelayMs
import com.smdaf.app.feature.video.player.engine.computeResolvedCacheExpiryMs
import com.smdaf.app.feature.video.player.engine.extractEarliestStreamDeadlineMs
import com.smdaf.app.feature.video.player.engine.extractStreamDeadlineEpochMs
import com.smdaf.app.feature.video.player.engine.isRecoverableStreamHttpStatus
import com.smdaf.app.feature.video.player.engine.media3.Media3SourceFactory
import com.smdaf.app.feature.video.player.engine.media3.canonicalMediaCacheKey
import com.smdaf.app.feature.video.player.engine.media3.isRecoverableStreamError
import com.smdaf.app.feature.video.player.stream.CdnRoutes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamRecoveryPolicyTest {

    @Test
    fun `recovery policy limits rapid retries within window and resets after window expires`() {
        val policy = StreamRecoveryPolicy(
            maxAttemptsPerWindow = 3,
            windowMs = 120_000L,
            healthyResetDelayMs = 10_000L,
        )
        assertTrue(policy.tryConsumeAttempt(1_000L))
        assertTrue(policy.tryConsumeAttempt(2_000L))
        assertTrue(policy.tryConsumeAttempt(3_000L))
        assertFalse(policy.tryConsumeAttempt(4_000L))

        // 超过冷却窗口后恢复配额
        assertTrue(policy.tryConsumeAttempt(121_000L))
    }

    @Test
    fun `recovery policy resets quota after sustained healthy audio playback without video frames`() {
        val policy = StreamRecoveryPolicy(
            maxAttemptsPerWindow = 2,
            windowMs = 120_000L,
            healthyResetDelayMs = 10_000L,
        )
        assertTrue(policy.tryConsumeAttempt(10_000L))
        assertTrue(policy.tryConsumeAttempt(12_000L))
        assertFalse(policy.tryConsumeAttempt(13_000L))

        // 稳定播放不足 10 秒时不重置
        policy.onPlaybackHealthy(20_000L)
        assertFalse(policy.tryConsumeAttempt(21_000L))

        // 持续播放满 10 秒后重置配额，允许后台长视频再次经历 URL 过期时继续刷新
        policy.onPlaybackHealthy(23_000L)
        assertTrue(policy.tryConsumeAttempt(24_000L))
    }

    @Test
    fun `extracts earliest deadline from dash and progressive sources`() {
        val earlierSec = 1_800_000_000L
        val laterSec = 1_800_003_600L
        assertEquals(
            earlierSec * 1_000L,
            extractStreamDeadlineEpochMs("https://upos-sz-mirrorcos.bilivideo.com/a.m4s?deadline=$earlierSec&sign=abc"),
        )
        assertEquals(
            laterSec * 1_000L,
            extractStreamDeadlineEpochMs("https://upos-sz-mirrorali.bilivideo.com/a.m4s?e=$laterSec&sign=abc"),
        )
        assertNull(extractStreamDeadlineEpochMs("https://example.com/a.m4s?deadline=123"))

        val dash = PlaybackSource.Dash(
            video = listOf(sampleTrack("https://upos.bilivideo.com/v.m4s?deadline=$laterSec")),
            audio = listOf(sampleTrack("https://upos.bilivideo.com/a.m4s?deadline=$earlierSec")),
            durationMs = 3_600_000L,
        )
        assertEquals(earlierSec * 1_000L, extractEarliestStreamDeadlineMs(dash))

        val progressive = PlaybackSource.Progressive(
            parts = listOf(PlaybackPart(listOf("https://upos.bilivideo.com/p.mp4?e=$laterSec"), 600_000L)),
            qualityLabel = "1080P",
        )
        assertEquals(laterSec * 1_000L, extractEarliestStreamDeadlineMs(progressive))
    }

    @Test
    fun `proactive refresh schedules ahead of deadline and enforces minimum guard delay`() {
        val nowMs = 1_800_000_000_000L
        val deadlineOneHourSec = (nowMs + 3_600_000L) / 1_000L
        val source = PlaybackSource.Dash(
            video = listOf(sampleTrack("https://upos.bilivideo.com/v.m4s?deadline=$deadlineOneHourSec")),
            audio = listOf(sampleTrack("https://upos.bilivideo.com/a.m4s?deadline=$deadlineOneHourSec")),
            durationMs = 7_200_000L,
        )
        // 距到期 60 分钟 -> 提前 3 分钟（57 分钟后）刷新
        assertEquals(3_420_000L, computeProactiveRefreshDelayMs(source, nowMs))

        // 距到期仅剩 2 分钟 -> 遵守最小 60 秒间隔避免死循环刷流
        val imminentSec = (nowMs + 120_000L) / 1_000L
        val imminentSource = PlaybackSource.Dash(
            video = emptyList(),
            audio = listOf(sampleTrack("https://upos.bilivideo.com/a.m4s?deadline=$imminentSec")),
            durationMs = 600_000L,
        )
        assertEquals(60_000L, computeProactiveRefreshDelayMs(imminentSource, nowMs))

        // 已过期或无签名时返回 null
        val expiredSec = (nowMs - 10_000L) / 1_000L
        val expiredSource = PlaybackSource.Dash(
            video = emptyList(),
            audio = listOf(sampleTrack("https://upos.bilivideo.com/a.m4s?deadline=$expiredSec")),
            durationMs = 600_000L,
        )
        assertNull(computeProactiveRefreshDelayMs(expiredSource, nowMs))
    }

    @Test
    fun `recoverable stream errors cover expired http statuses and background io disconnects`() {
        assertTrue(isRecoverableStreamHttpStatus(403))
        assertTrue(isRecoverableStreamHttpStatus(404))
        assertTrue(isRecoverableStreamHttpStatus(410))
        assertTrue(isRecoverableStreamHttpStatus(416))
        assertTrue(isRecoverableStreamHttpStatus(429))
        assertTrue(isRecoverableStreamHttpStatus(503))
        assertFalse(isRecoverableStreamHttpStatus(400))
        assertFalse(isRecoverableStreamHttpStatus(null))

        val networkDrop = PlaybackException(
            "network lost",
            null,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
        )
        assertTrue(networkDrop.isRecoverableStreamError)

        val timeout = PlaybackException(
            "timeout",
            null,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
        )
        assertTrue(timeout.isRecoverableStreamError)

        val badHttpStatus = PlaybackException(
            "forbidden",
            null,
            PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
        )
        assertTrue(badHttpStatus.isRecoverableStreamError)

        val readOutOfRange = PlaybackException(
            "range",
            null,
            PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE,
        )
        assertTrue(readOutOfRange.isRecoverableStreamError)

        val decoderError = PlaybackException(
            "decoder",
            null,
            PlaybackException.ERROR_CODE_DECODING_FAILED,
        )
        assertFalse(decoderError.isRecoverableStreamError)

        assertTrue(PlaybackException("stuck", null, PlaybackException.ERROR_CODE_TIMEOUT).isRecoverableStreamError)
        assertTrue(PlaybackException("audio write", null, PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED).isRecoverableStreamError)
        assertTrue(PlaybackException("audio init", null, PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED).isRecoverableStreamError)
        assertTrue(PlaybackException("reclaimed", null, PlaybackException.ERROR_CODE_DECODING_RESOURCES_RECLAIMED).isRecoverableStreamError)
        assertTrue(PlaybackException("malformed", null, PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED).isRecoverableStreamError)
    }

    @Test
    fun `hot swap retries retired url without blacklisting, enforces audio coverage, and caps cache expiry`() {
        val oldV = "https://upos-sz-mirrorcos.bilivideo.com/upgcxcode/1/2/99999-1-30080.m4s?deadline=1800001000&sign=v1"
        val oldA = "https://upos-sz-mirrorcos.bilivideo.com/upgcxcode/1/2/99999-1-30280.m4s?deadline=1800001000&sign=a1"
        val newV = "https://upos-sz-mirrorali.bilivideo.com/upgcxcode/1/2/99999-1-30080.m4s?deadline=1800009000&sign=v2"
        val newA = "https://upos-sz-mirrorcos.bilivideo.com/upgcxcode/1/2/99999-1-30280.m4s?deadline=1800009000&sign=a2"
        val wrongA = "https://upos-sz-mirrorali.bilivideo.com/upgcxcode/1/2/99999-1-30251.m4s?deadline=1800009000&sign=a3"

        val failedHosts = mutableListOf<String>()
        val routes = CdnRoutes(listOf(listOf(oldA)), onHostFailed = { h, _ -> failedHosts += h })
        assertEquals(1, routes.replaceGroupsByStreamKey(listOf(listOf(newA)), ::canonicalMediaCacheKey))
        assertTrue(routes.advance(oldA, oldA, 403))
        assertEquals(newA, routes.current(oldA))
        assertTrue(failedHosts.isEmpty())

        val factory = Media3SourceFactory(PlaybackSource.Dash(listOf(sampleTrack(oldV)), listOf(sampleTrack(oldA)), 3_600_000L))
        assertFalse(factory.hotSwapUrls(PlaybackSource.Dash(listOf(sampleTrack(newV)), listOf(sampleTrack(wrongA)), 3_600_000L)))
        assertTrue(factory.hotSwapUrls(PlaybackSource.Dash(listOf(sampleTrack(newV)), listOf(sampleTrack(newA)), 3_600_000L)))

        val nowMs = 1_800_000_000_000L
        val far = PlaybackSource.Dash(emptyList(), listOf(sampleTrack("https://upos.bilivideo.com/a.m4s?deadline=${(nowMs + 7_200_000L) / 1_000L}")), 600_000L)
        val near = PlaybackSource.Dash(emptyList(), listOf(sampleTrack("https://upos.bilivideo.com/a.m4s?deadline=${(nowMs + 300_000L) / 1_000L}")), 600_000L)
        assertEquals(nowMs + 15 * 60_000L, computeResolvedCacheExpiryMs(far, nowMs))
        assertEquals(nowMs + 120_000L, computeResolvedCacheExpiryMs(near, nowMs))
    }

    @Test
    fun `cdn routes hot swap replaces signed urls in place by canonical stream key and clears degraded hosts`() {
        val oldPrimary = "https://upos-sz-mirrorcos.bilivideo.com/upgcxcode/12/34/12345678-1-30280.m4s?deadline=1800000100&sign=old1"
        val oldBackup = "https://upos-sz-mirrorali.bilivideo.com/upgcxcode/12/34/12345678-1-30280.m4s?deadline=1800000100&sign=old2"
        val freshPrimary = "https://upos-sz-mirrorcos.bilivideo.com/upgcxcode/12/34/12345678-1-30280.m4s?deadline=1800007200&sign=new1"
        val freshBackup = "https://upos-sz-mirrorhw.bilivideo.com/upgcxcode/12/34/12345678-1-30280.m4s?deadline=1800007200&sign=new2"

        val routes = CdnRoutes(groups = listOf(listOf(oldPrimary, oldBackup)))
        assertEquals(oldPrimary, routes.current(oldPrimary))

        // 模拟主节点失效切到备用节点
        assertTrue(routes.advance(oldPrimary, oldPrimary, statusCode = 403))
        assertEquals(oldBackup, routes.current(oldPrimary))

        // 原位热替换新签名 URL：无需重建 MediaSource，后续分片自动走新签名主节点且清空历史降级黑名单
        val updatedCount = routes.replaceGroupsByStreamKey(
            freshGroups = listOf(listOf(freshPrimary, freshBackup)),
            keyOf = ::canonicalMediaCacheKey,
        )
        assertEquals(1, updatedCount)
        assertEquals(freshPrimary, routes.current(oldPrimary))
        assertTrue(routes.hasBackup(oldPrimary))
    }

    private fun sampleTrack(url: String) = PlaybackTrack(
        urls = listOf(url),
        qualityLabel = "1080P",
        codec = "avc1",
        bandwidth = 1_000_000,
        width = 1920,
        height = 1080,
        frameRate = 30f,
        index = null,
    )
}
