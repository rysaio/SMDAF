package com.smdaf.app.feature.video.player

import android.content.pm.ActivityInfo
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.StreamMetadata
import com.smdaf.app.data.bilibili.PlaybackLoudness
import com.smdaf.app.data.bilibili.PlaybackPart
import com.smdaf.app.data.bilibili.PlaybackSource
import com.smdaf.app.data.bilibili.PlaybackTrack
import com.smdaf.app.data.bilibili.VideoDynamicRange
import com.smdaf.app.domain.PlayerAspectMode
import com.smdaf.app.domain.PlayerEngineType
import com.smdaf.app.domain.VideoCodecPreference
import com.smdaf.app.feature.video.player.engine.media3.MediaHttpOpenResult
import com.smdaf.app.feature.video.player.engine.media3.MediaHttpRequestSpec
import com.smdaf.app.feature.video.player.engine.media3.OkHttpMediaStream
import com.smdaf.app.feature.video.player.engine.media3.VolumeEqualizerAudioProcessor
import com.smdaf.app.feature.video.player.engine.media3.canonicalMediaCacheKey
import com.smdaf.app.feature.video.player.engine.media3.isSameMediaItemSeek
import com.smdaf.app.feature.video.player.engine.media3.planQueuePlaylistSync
import com.smdaf.app.feature.video.player.engine.media3.resolvePlayerRepeatMode
import com.smdaf.app.feature.video.player.engine.VideoAspectSessionState
import com.smdaf.app.feature.video.player.engine.computeVideoSurfaceSize
import com.smdaf.app.feature.video.player.engine.inferInitialVideoDimensions
import com.smdaf.app.feature.video.player.engine.resolveLongPressPlaybackSpeed
import com.smdaf.app.feature.video.player.engine.shouldSelfHealRenderedFirstFrame
import com.smdaf.app.feature.video.player.engine.shouldShowPlayerControls
import com.smdaf.app.feature.video.player.stream.CdnRoutes
import com.smdaf.app.feature.video.player.stream.LoudnessEstimator
import com.smdaf.app.feature.video.player.stream.StreamMimeTypes
import com.smdaf.app.feature.video.player.stream.VideoDeviceCapabilities
import com.smdaf.app.feature.video.player.stream.encodeTrackFormatId
import com.smdaf.app.feature.video.player.stream.filterPlayableVideoTracks
import com.smdaf.app.feature.video.player.stream.parseTrackFormatMeta
import com.smdaf.app.feature.video.player.stream.preferredVideoMimeTypes
import com.smdaf.app.feature.video.player.stream.rankVideoCandidates
import com.smdaf.app.feature.video.player.stream.selectAutoVideoCandidate
import com.smdaf.app.feature.video.player.stream.toVideoCandidate
import com.smdaf.app.feature.video.player.stream.videoMimeType
import com.smdaf.app.feature.video.player.ui.DragAxis
import com.smdaf.app.feature.video.player.ui.LONG_PRESS_SPEED_TIMEOUT_MS
import com.smdaf.app.feature.video.player.ui.PhysicalOrientation
import com.smdaf.app.feature.video.player.ui.PlayerControlsState
import com.smdaf.app.feature.video.player.ui.PlayerFullscreenController
import com.smdaf.app.feature.video.player.ui.PlayerFullscreenMode
import com.smdaf.app.feature.video.player.ui.PlayerOrientationOverride
import com.smdaf.app.feature.video.player.ui.PlayerOrientationState
import com.smdaf.app.feature.video.player.ui.PlayerSurfaceViewportFrame
import com.smdaf.app.feature.video.player.ui.PlayerZoomState
import com.smdaf.app.feature.video.player.ui.StageHandoverFrameLatch
import com.smdaf.app.feature.video.player.ui.applyThreeFingerZoomStep
import com.smdaf.app.feature.video.player.ui.clampZoomState
import com.smdaf.app.feature.video.player.ui.classifyPhysicalOrientation
import com.smdaf.app.feature.video.player.ui.classifyPlayerDragGesture
import com.smdaf.app.feature.video.player.ui.computePointerCluster
import com.smdaf.app.feature.video.player.ui.computePortraitTheaterVideoTopPx
import com.smdaf.app.feature.video.player.ui.formatQualityDisplayLabel
import com.smdaf.app.feature.video.player.ui.portraitFullscreenButtonExits
import com.smdaf.app.feature.video.player.ui.SeekPillAnchorSpec
import com.smdaf.app.feature.video.player.ui.SeekPillVerticalAnchor
import com.smdaf.app.feature.video.player.ui.computeSeekPillTopOffsetPx
import com.smdaf.app.feature.video.player.ui.dragAxis
import com.smdaf.app.feature.video.player.ui.dragPosition
import com.smdaf.app.feature.video.player.ui.playerTime
import com.smdaf.app.feature.video.player.ui.resolveActivityRequestedOrientation
import com.smdaf.app.feature.video.player.ui.resolveStageUseTextureView
import com.smdaf.app.feature.video.player.ui.seekBarRelativeDragFraction
import com.smdaf.app.feature.video.player.ui.seekBarTapPositionMs
import com.smdaf.app.feature.video.player.ui.seekPillAnchorSpec
import com.smdaf.app.feature.video.player.ui.settleZoomOnGestureEnd
import com.smdaf.app.feature.video.player.ui.shouldCaptureSurfaceSwitchBridge
import com.smdaf.app.feature.video.player.ui.shouldMountSharedPlayerSurface
import com.smdaf.app.feature.video.player.ui.shouldShowCompactBottomProgress
import com.smdaf.app.feature.video.player.ui.shouldShowResetZoomButton
import com.smdaf.app.feature.video.player.ui.shouldUsePortraitFullscreenLayout
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.io.InterruptedIOException

/** 播放器纯逻辑归口测试：控制状态机、手势轴向判定与 CDN 线路切换。 */
class PlayerLogicTest {
    @Test
    fun `player time rounds to the nearest second`() {
        assertEquals("00:00", playerTime(0L))
        assertEquals("00:00", playerTime(499L))
        assertEquals("00:01", playerTime(500L))
        assertEquals("00:01", playerTime(1_000L))
        assertEquals("00:13", playerTime(12_550L))
        assertEquals("1:00:00", playerTime(3_599_500L))
    }

    @Test
    fun `diagonal movement is neutral and scrubbing respects duration`() {
        assertNull(dragAxis(80f, -75f))
        assertEquals(DragAxis.Vertical, dragAxis(20f, -80f))
        assertEquals(DragAxis.Horizontal, dragAxis(-80f, 20f))
        // 竖屏上滑拉回支持自然拇指弧线（纵向略大于横向即识别），且向下拖动不误触、横向仍稳定归类为快进退
        assertEquals(
            DragAxis.Vertical,
            classifyPlayerDragGesture(dx = 22f, dy = -30f, allowHorizontalSeek = true, allowVerticalSwipeUp = true),
        )
        assertNull(
            classifyPlayerDragGesture(dx = 10f, dy = 40f, allowHorizontalSeek = true, allowVerticalSwipeUp = true),
        )
        assertEquals(
            DragAxis.Horizontal,
            classifyPlayerDragGesture(dx = 60f, dy = -20f, allowHorizontalSeek = true, allowVerticalSwipeUp = true),
        )
        assertNull(
            classifyPlayerDragGesture(dx = 0f, dy = -40f, allowHorizontalSeek = true, allowVerticalSwipeUp = false),
        )
        assertEquals(55_000L, dragPosition(10_000, 300_000, 0.5f))
        assertEquals(0L, dragPosition(10_000, 20_000, -0.75f))
        assertEquals(20_000L, dragPosition(15_000, 20_000, 1f))
    }

    @Test
    fun `seekbar tap maps coordinates directly and relative drag shifts proportionally from current progress`() {
        // 轨道总宽 220px，两侧各留 10px（有效轨道 200px）
        assertEquals(0L, seekBarTapPositionMs(tapX = 0f, widthPx = 220f, thumbRadiusPx = 10f, durationMs = 100_000L))
        assertEquals(0L, seekBarTapPositionMs(tapX = 10f, widthPx = 220f, thumbRadiusPx = 10f, durationMs = 100_000L))
        assertEquals(50_000L, seekBarTapPositionMs(tapX = 110f, widthPx = 220f, thumbRadiusPx = 10f, durationMs = 100_000L))
        assertEquals(100_000L, seekBarTapPositionMs(tapX = 210f, widthPx = 220f, thumbRadiusPx = 10f, durationMs = 100_000L))
        assertEquals(100_000L, seekBarTapPositionMs(tapX = 250f, widthPx = 220f, thumbRadiusPx = 10f, durationMs = 100_000L))
        assertEquals(0L, seekBarTapPositionMs(tapX = 110f, widthPx = 220f, thumbRadiusPx = 10f, durationMs = 0L))

        // 从当前进度 0.20 开始向右拖动 50px（占 200px 轨道的 0.25）-> 等量移动至 0.45
        assertEquals(0.45f, seekBarRelativeDragFraction(0.20f, deltaX = 50f, trackWidthPx = 200f), 0.0001f)
        // 向左拖动 60px -> 钳位至 0f，再向右拖动 20px 立刻响应为 0.10f
        val clampedStart = seekBarRelativeDragFraction(0.20f, deltaX = -60f, trackWidthPx = 200f)
        assertEquals(0f, clampedStart, 0.0001f)
        assertEquals(0.10f, seekBarRelativeDragFraction(clampedStart, deltaX = 20f, trackWidthPx = 200f), 0.0001f)
        // 超过末端钳位至 1f
        assertEquals(1f, seekBarRelativeDragFraction(0.90f, deltaX = 40f, trackWidthPx = 200f), 0.0001f)
    }

    @Test
    fun `seek pill positioning anchors bottom at quarter in compact, 3-16 in landscape, and top at 1-16 in portrait`() {
        // 缩小态：底边对齐画幅 1/4（高 400px，药丸高 24px -> 顶边 = 100 - 24 = 76）
        assertEquals(
            SeekPillAnchorSpec(1f / 4f, SeekPillVerticalAnchor.Bottom),
            seekPillAnchorSpec(fullscreen = false, fullscreenPortrait = false),
        )
        assertEquals(
            76,
            computeSeekPillTopOffsetPx(containerHeightPx = 400, pillHeightPx = 24, fullscreen = false, fullscreenPortrait = false),
        )
        // 横向全屏：底边对齐画幅 3/16（高 800px，药丸高 30px -> 顶边 = 150 - 30 = 120）
        assertEquals(
            SeekPillAnchorSpec(3f / 16f, SeekPillVerticalAnchor.Bottom),
            seekPillAnchorSpec(fullscreen = true, fullscreenPortrait = false),
        )
        assertEquals(
            120,
            computeSeekPillTopOffsetPx(containerHeightPx = 800, pillHeightPx = 30, fullscreen = true, fullscreenPortrait = false),
        )
        // 竖屏全屏：保持顶边对齐画幅 1/16（高 1600px，药丸高 30px -> 顶边 = 100）
        assertEquals(
            SeekPillAnchorSpec(1f / 16f, SeekPillVerticalAnchor.Top),
            seekPillAnchorSpec(fullscreen = true, fullscreenPortrait = true),
        )
        assertEquals(
            100,
            computeSeekPillTopOffsetPx(containerHeightPx = 1600, pillHeightPx = 30, fullscreen = true, fullscreenPortrait = true),
        )
    }

    @Test
    fun `timeout hides playing controls and preserves paused or scrubbing controls`() {
        val controls = PlayerControlsState()

        assertFalse(controls.hideAfterTimeout(isPlaying = true).visible)
        assertTrue(controls.hideAfterTimeout(isPlaying = false).visible)
        assertTrue(controls.scrub(2_000, 10_000).hideAfterTimeout(isPlaying = true).visible)
    }

    @Test
    fun `scrubbing clamps to media bounds and ignores unknown duration`() {
        val controls = PlayerControlsState()

        assertEquals(0L, controls.scrub(-1_000, 10_000).seekPositionMs)
        assertEquals(10_000L, controls.scrub(20_000, 10_000).seekPositionMs)
        assertEquals(controls, controls.scrub(2_000, 0))
    }

    @Test
    fun `finishing a scrub clears preview and restarts visible controls timeout`() {
        val dragging = PlayerControlsState().scrub(5_000, 10_000)
        val finished = dragging.finishScrubbing()

        assertNull(finished.seekPositionMs)
        assertTrue(finished.visible)
        assertTrue(finished.interactionId > dragging.interactionId)
        assertFalse(finished.hideAfterTimeout(isPlaying = true).visible)
    }

    @Test
    fun `long press speed boost switches to 2x and restores previous playback speed cleanly`() {
        assertTrue(
            "Long-press speed boost timeout should be much faster than Android default 400ms",
            LONG_PRESS_SPEED_TIMEOUT_MS in 150L..250L,
        )
        assertEquals(2f, resolveLongPressPlaybackSpeed(baseSpeed = 1f, boosting = true), 0.001f)
        assertEquals(1f, resolveLongPressPlaybackSpeed(baseSpeed = 1f, boosting = false), 0.001f)
        assertEquals(2f, resolveLongPressPlaybackSpeed(baseSpeed = 1.5f, boosting = true), 0.001f)
        assertEquals(1.5f, resolveLongPressPlaybackSpeed(baseSpeed = 1.5f, boosting = false), 0.001f)
        assertEquals(2f, resolveLongPressPlaybackSpeed(baseSpeed = 0.75f, boosting = true), 0.001f)
        assertEquals(0.75f, resolveLongPressPlaybackSpeed(baseSpeed = 0.75f, boosting = false), 0.001f)
        assertEquals(2f, resolveLongPressPlaybackSpeed(baseSpeed = 2f, boosting = false), 0.001f)
    }

    @Test
    fun `loop settings map directly to Media3 native repeat modes`() {
        assertEquals(Player.REPEAT_MODE_OFF, resolvePlayerRepeatMode(singleLoop = false, listLoop = false))
        assertEquals(Player.REPEAT_MODE_ONE, resolvePlayerRepeatMode(singleLoop = true, listLoop = false))
        assertEquals(Player.REPEAT_MODE_ONE, resolvePlayerRepeatMode(singleLoop = true, listLoop = true))
        assertEquals(Player.REPEAT_MODE_ALL, resolvePlayerRepeatMode(singleLoop = false, listLoop = true))
    }

    @Test
    fun `native Media3 playlist sync preserves playing item while updating surrounding queue items`() {
        fun applySync(existing: List<String>, currentIndex: Int, desired: List<String>): Pair<List<String>, Int> {
            val plan = checkNotNull(planQueuePlaylistSync(existing, currentIndex, desired))
            val list = existing.toMutableList()
            if (plan.removePrefixEndExclusive > plan.removePrefixStart) {
                list.subList(plan.removePrefixStart, plan.removePrefixEndExclusive).clear()
            }
            if (!plan.insertPrefixIndices.isEmpty()) {
                list.addAll(plan.removePrefixStart, plan.insertPrefixIndices.map { desired[it] })
            }
            if (plan.removeSuffixEndExclusive > plan.removeSuffixStart) {
                list.subList(plan.removeSuffixStart, plan.removeSuffixEndExclusive).clear()
            }
            if (!plan.insertSuffixIndices.isEmpty()) {
                list.addAll(plan.removeSuffixStart, plan.insertSuffixIndices.map { desired[it] })
            }
            return list to plan.anchorIndexAfterPrefix
        }

        // 1. 单条播放时加入「下一个播放」与合集后续项：仅追加后缀，不触碰当前项 A
        val (appended, anchor1) = applySync(listOf("A"), 0, listOf("A", "B", "C"))
        assertEquals(listOf("A", "B", "C"), appended)
        assertEquals(0, anchor1)

        // 2. 从合集中间集激活完整顺序：在当前项 A 前后插入上下文条目，保持 A 不断播
        val (surrounded, anchor2) = applySync(listOf("A"), 0, listOf("P1", "P2", "A", "N1", "N2"))
        assertEquals(listOf("P1", "P2", "A", "N1", "N2"), surrounded)
        assertEquals(2, anchor2)

        // 3. 拖动队列重排后续项：前缀不变，仅更新后缀，保持当前项 A 原地不动
        val reorderPlan = checkNotNull(planQueuePlaylistSync(surrounded, anchor2, listOf("P1", "P2", "A", "N2", "N1")))
        assertEquals(0, reorderPlan.removePrefixCount)
        assertTrue(reorderPlan.insertPrefixIndices.isEmpty())
        val (reordered, anchor3) = applySync(surrounded, anchor2, listOf("P1", "P2", "A", "N2", "N1"))
        assertEquals(listOf("P1", "P2", "A", "N2", "N1"), reordered)
        assertEquals(2, anchor3)

        // 4. 队列未变化时无结构操作
        val noopPlan = checkNotNull(planQueuePlaylistSync(reordered, anchor3, reordered))
        assertFalse(noopPlan.hasStructuralChanges)

        // 5. 收窄为单条目队列：移除前后缀，仅保留当前项 A
        val (trimmed, anchor4) = applySync(reordered, anchor3, listOf("A"))
        assertEquals(listOf("A"), trimmed)
        assertEquals(0, anchor4)

        // 6. 消费前置插播仅删除被消费条目，保留更早基础条目不重建
        val consumePlan = checkNotNull(planQueuePlaylistSync(listOf("A1", "X2", "X1"), 2, listOf("A1", "X1")))
        assertEquals(1, consumePlan.removePrefixStart)
        assertEquals(2, consumePlan.removePrefixEndExclusive)
        assertTrue(consumePlan.insertPrefixIndices.isEmpty())
        assertEquals(1, consumePlan.anchorIndexAfterPrefix)
        assertEquals(listOf("A1", "X1") to 1, applySync(listOf("A1", "X2", "X1"), 2, listOf("A1", "X1")))

        // 7. 队首插入新插播仅在紧邻当前项后插入，保留已有后继源不销毁重解析
        val insertNextPlan = checkNotNull(planQueuePlaylistSync(listOf("A1", "X1"), 0, listOf("A1", "X2", "X1")))
        assertEquals(1, insertNextPlan.removeSuffixStart)
        assertEquals(1, insertNextPlan.removeSuffixEndExclusive)
        assertEquals(1..1, insertNextPlan.insertSuffixIndices)
        assertEquals(listOf("A1", "X2", "X1") to 0, applySync(listOf("A1", "X1"), 0, listOf("A1", "X2", "X1")))

        // 8. 当前条目不在目标队列中时返回 null（不破坏当前播放）
        assertNull(planQueuePlaylistSync(listOf("A"), 0, listOf("B", "C")))
    }

    @Test
    fun `foreground playlist transition keeps controls responsive guards same-item seek and self-heals first frame`() {
        // 单集列表循环按系统下一集重播同一条目时，不视为新视频切换以免清空首帧与流状态
        assertTrue(isSameMediaItemSeek("BV1A", "BV1A", Player.MEDIA_ITEM_TRANSITION_REASON_SEEK))
        assertFalse(isSameMediaItemSeek("BV1A", "BV1B", Player.MEDIA_ITEM_TRANSITION_REASON_SEEK))
        assertFalse(isSameMediaItemSeek("BV1A", "BV1A", Player.MEDIA_ITEM_TRANSITION_REASON_AUTO))
        assertFalse(isSameMediaItemSeek("", "BV1A", Player.MEDIA_ITEM_TRANSITION_REASON_SEEK))

        // 冷启动未出首帧时不提前暴露控件；但原生队列切集期间保持控件层存活（含内置加载指示与手势），不卡死在无响应封面层
        assertFalse(
            shouldShowPlayerControls(
                displayPlayer = true,
                hasRenderedFirstFrame = false,
                hasSource = true,
                isTransitioningMediaItem = false,
                playWhenReady = true,
            ),
        )
        assertTrue(
            shouldShowPlayerControls(
                displayPlayer = true,
                hasRenderedFirstFrame = true,
                hasSource = true,
                isTransitioningMediaItem = false,
                playWhenReady = true,
            ),
        )
        assertTrue(
            shouldShowPlayerControls(
                displayPlayer = true,
                hasRenderedFirstFrame = false,
                hasSource = false,
                isTransitioningMediaItem = true,
                playWhenReady = true,
            ),
        )
        assertFalse(
            shouldShowPlayerControls(
                displayPlayer = false,
                hasRenderedFirstFrame = false,
                hasSource = true,
                isTransitioningMediaItem = true,
                playWhenReady = true,
            ),
        )

        // 首帧回调偶发丢失时，一旦播放器进入 READY 且有有效视频尺寸并推进超过 250ms 即自愈，防止页面永久停在黑幕封面层
        assertFalse(
            shouldSelfHealRenderedFirstFrame(
                hasRenderedFirstFrame = true,
                isReady = true,
                isPlaying = true,
                videoWidth = 1920,
                videoHeight = 1080,
                currentPositionMs = 500L,
            ),
        )
        assertFalse(
            shouldSelfHealRenderedFirstFrame(
                hasRenderedFirstFrame = false,
                isReady = false,
                isPlaying = false,
                videoWidth = 1920,
                videoHeight = 1080,
                currentPositionMs = 500L,
            ),
        )
        assertFalse(
            shouldSelfHealRenderedFirstFrame(
                hasRenderedFirstFrame = false,
                isReady = true,
                isPlaying = true,
                videoWidth = 1920,
                videoHeight = 1080,
                currentPositionMs = 100L,
            ),
        )
        assertFalse(
            shouldSelfHealRenderedFirstFrame(
                hasRenderedFirstFrame = false,
                isReady = true,
                isPlaying = true,
                videoWidth = 0,
                videoHeight = 0,
                currentPositionMs = 500L,
            ),
        )
        assertTrue(
            shouldSelfHealRenderedFirstFrame(
                hasRenderedFirstFrame = false,
                isReady = true,
                isPlaying = true,
                videoWidth = 1920,
                videoHeight = 1080,
                currentPositionMs = 300L,
            ),
        )
    }

    @Test
    fun `volume equalizer normalizes loudness across videos while preserving intra-video dynamics and toggling live`() {
        val processor = VolumeEqualizerAudioProcessor()
        processor.configure(AudioFormat(48_000, 1, C.ENCODING_PCM_16BIT))
        processor.flush(StreamMetadata.DEFAULT)
        // 始终保持管线就绪（关闭态零改动直通拷贝并后台静默测量），确保播放中途开启时立即对当前视频生效
        assertTrue(processor.isActive())

        // 每块 2400 采样 = 50ms（48kHz 单声道）
        fun feedSine(amplitude: Float, blocks: Int = 60): Float {
            var lastRms = 0f
            repeat(blocks) {
                val samples = 2400
                val input = ByteBuffer.allocateDirect(samples * 2).order(ByteOrder.nativeOrder())
                for (i in 0 until samples) {
                    val value = (sin(2.0 * Math.PI * i / 48.0) * amplitude * 32767.0).toInt()
                        .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                    input.putShort(value.toShort())
                }
                input.flip()
                processor.queueInput(input)
                val out = processor.output
                var sumSq = 0.0
                var count = 0
                while (out.remaining() >= 2) {
                    val s = out.short / 32768f
                    assertTrue(abs(s) <= 1.0f)
                    sumSq += s * s
                    count += 1
                }
                lastRms = sqrt(sumSq / count.coerceAtLeast(1)).toFloat()
            }
            return lastRms
        }

        // 0. 关闭态直通零染色，同时后台已记录当前响度；中途开启无需 flush 立即对当前视频生效
        val quietInputRms = 0.05f / sqrt(2f)
        val bypassedRms = feedSine(amplitude = 0.05f, blocks = 20)
        assertEquals(quietInputRms, bypassedRms, 0.002f)
        assertEquals(1f, processor.currentGain, 0.001f)
        processor.enabled = true
        val liveToggledOutRms = feedSine(amplitude = 0.05f, blocks = 20)
        assertTrue("Enabling mid-video should lift immediately without waiting for next video", liveToggledOutRms > quietInputRms * 1.8f)

        // 1. 较轻视频整体响度被平滑拉升
        processor.resetForNewVideo()
        val quietOutRms = feedSine(amplitude = 0.05f, blocks = 60)
        assertTrue("Quiet video should be lifted toward target loudness", quietOutRms > quietInputRms * 1.8f)

        // 2. 切换新视频后重置校准，较响视频整体响度被平滑压低
        processor.resetForNewVideo()
        val loudInputRms = 0.92f / sqrt(2f)
        val loudOutRms = feedSine(amplitude = 0.92f, blocks = 60)
        assertTrue("Loud video should be attenuated without clipping", loudOutRms < loudInputRms * 0.55f)

        // 3. 同一视频内部：先完成 3 秒稳态校准，再穿插轻声、静音、短促重音与进度 seek，增益保持稳定不抽吸
        processor.resetForNewVideo()
        feedSine(amplitude = 0.30f, blocks = 60) // ~3s 稳态校准
        val calibratedGain = processor.currentGain
        // 片内轻声段（-10 LU 相对门控过滤）与静音段不拉高增益
        feedSine(amplitude = 0.06f, blocks = 12)
        feedSine(amplitude = 0.001f, blocks = 12)
        assertEquals(calibratedGain, processor.currentGain, 0.04f)
        // 片内短促重音（0.4s）不剧烈压缩增益，保留原声动态
        feedSine(amplitude = 0.70f, blocks = 8)
        assertEquals(calibratedGain, processor.currentGain, 0.08f)
        // 同视频内 seek（onFlush）保留已校准增益
        processor.flush(StreamMetadata.DEFAULT)
        assertEquals(calibratedGain, processor.currentGain, 0.08f)

        // 中途关闭无需 flush 即平滑退回 1.0 增益直通
        processor.enabled = false
        feedSine(amplitude = 0.30f, blocks = 12)
        assertEquals(1f, processor.currentGain, 0.01f)

        // 0..0.985 区间 100% 纯线性零失真，仅对极端 >0.985 瞬态做防 DAC 溢出保护
        assertEquals(0.95f, VolumeEqualizerAudioProcessor.safetyGuardClip(0.95f), 0.0001f)
        assertTrue(VolumeEqualizerAudioProcessor.safetyGuardClip(1.05f) in 0.985f..1.0f)
        assertTrue(VolumeEqualizerAudioProcessor.safetyGuardClip(3.5f) <= 1f)
        assertTrue(VolumeEqualizerAudioProcessor.safetyGuardClip(-3.5f) >= -1f)
    }

    @Test
    fun `first loud audio is level with sustained playback even after a quiet lead or misleading metadata`() {
        val processor = VolumeEqualizerAudioProcessor()
        processor.enabled = true
        processor.configure(AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT))
        processor.flush(StreamMetadata.DEFAULT)
        val input = ByteBuffer.allocateDirect(960 * 4).order(ByteOrder.nativeOrder())

        fun play(amplitude: Double): Double {
            input.clear()
            repeat(960) { frame ->
                val sample = (sin(2.0 * Math.PI * frame / 48.0) * amplitude * 32767).toInt().toShort()
                input.putShort(sample).putShort(sample)
            }
            input.flip()
            processor.queueInput(input)
            val output = processor.output
            assertEquals(input.capacity(), output.remaining())
            var energy = 0.0
            while (output.hasRemaining()) {
                val sample = output.short / 32768.0
                energy += sample * sample
            }
            return sqrt(energy / 1920)
        }

        fun verifyOpening(lead: Double?, metadata: PlaybackLoudness? = null) {
            processor.resetForNewVideo(metadata)
            if (lead != null) repeat(16) { play(lead) }
            val opening = List(25) { play(0.85) }
            repeat(125) { play(0.85) }
            val steady = play(0.85)
            assertTrue("Opening was muted", opening.first() > 0.09)
            assertTrue("Opening $opening exceeded steady RMS $steady", opening.max() <= steady * 1.06)
            assertTrue("Loud opening escaped normalization", opening.max() < 0.13)
        }

        verifyOpening(null)
        verifyOpening(0.0)
        verifyOpening(0.018)
        verifyOpening(null, PlaybackLoudness(-24.0, -1.0))

        processor.resetForNewVideo()
        val inputRms = 0.05 / sqrt(2.0)
        assertTrue(play(0.05) in inputRms * 0.24..inputRms * 0.26)
        repeat(9) { play(0.05) }
        assertTrue("Quiet opening stayed attenuated", play(0.05) > inputRms * 2.5)
    }

    @Test
    fun `k-weighted loudness estimator computes peak-safe static gain db for libmpv`() {
        val loudEstimator = LoudnessEstimator()
        loudEstimator.configure(48_000, 2)
        repeat(48_000 * 2) { i ->
            val s = sin(2.0 * Math.PI * 1000.0 * i / 48_000.0) * 0.85
            loudEstimator.observeInterleavedSample(s)
            loudEstimator.observeInterleavedSample(s)
        }
        assertTrue("Loud track should produce negative gain dB", loudEstimator.safeStaticGainDb() < -6.0)

        val quietEstimator = LoudnessEstimator()
        quietEstimator.configure(48_000, 2)
        repeat(48_000 * 2) { i ->
            val s = sin(2.0 * Math.PI * 1000.0 * i / 48_000.0) * 0.05
            quietEstimator.observeInterleavedSample(s)
            quietEstimator.observeInterleavedSample(s)
        }
        assertTrue("Quiet track should produce positive gain dB", quietEstimator.safeStaticGainDb() > 4.0)
        assertTrue("Gain dB stays bounded", quietEstimator.safeStaticGainDb() <= LoudnessEstimator.MAX_GAIN_DB)
    }

    @Test
    fun `loudness estimator provides pre-gain metadata seeding and 40ms bootstrap`() {
        val estimator = LoudnessEstimator()
        estimator.configure(48_000, 2)
        assertEquals(LoudnessEstimator.DEFAULT_PRE_GAIN, estimator.targetGain, 0.001f)
        assertFalse(estimator.isSeededByMetadata)

        // 服务端元数据预置立即生效（-10 dBTP 有充足峰值余量时完整应用 +8 dB；-4 dBTP 时自动按 0.96 线性峰值上限钳位至 +3.65 dB）
        estimator.seedFromMetadata(PlaybackLoudness(measuredLoudnessLufs = -24.0, measuredTruePeakDbtp = -10.0))
        assertTrue(estimator.isSeededByMetadata)
        assertEquals(LoudnessEstimator.dbToLinear(8.0), estimator.targetGain, 0.01f)
        assertEquals(8.0, checkNotNull(LoudnessEstimator.computeStaticGainDbFromMetadata(PlaybackLoudness(-24.0, -10.0))), 0.1)
        assertEquals(3.65, checkNotNull(LoudnessEstimator.computeStaticGainDbFromMetadata(PlaybackLoudness(-24.0, -4.0))), 0.05)

        // 真峰值保护上限：measured_i = -22 (+6dB)，但 true peak = -0.5 dBTP -> 仅能抬升至 0.96 / 0.944 ≈ +0.14dB -> 死区归零
        assertEquals(0.0, checkNotNull(LoudnessEstimator.computeStaticGainDbFromMetadata(PlaybackLoudness(-22.0, -0.5))), 0.001)
        assertNull(LoudnessEstimator.computeStaticGainDbFromMetadata(PlaybackLoudness(0.001)))

        // 40ms 子窗口在 200ms 主窗口完成前即可快速估算出初始增益
        estimator.reset()
        assertEquals(LoudnessEstimator.DEFAULT_PRE_GAIN, estimator.targetGain, 0.001f)
        repeat(2_000) { i -> // ~41.7ms @ 48kHz stereo
            val s = sin(2.0 * Math.PI * 1000.0 * i / 48_000.0) * 0.40
            estimator.observeInterleavedSample(s)
            estimator.observeInterleavedSample(s)
        }
        assertEquals(0, estimator.activeBlocks)
        assertTrue("40ms bootstrap should replace the fallback with the measured gain", estimator.targetGain in 0.37f..0.42f)
    }

    @Test
    fun `stream boundary transitions apply new metadata gain on sample zero and mid-video toggle converges fast`() {
        val processor = VolumeEqualizerAudioProcessor()
        processor.configure(AudioFormat(48_000, 1, C.ENCODING_PCM_16BIT))
        processor.flush(StreamMetadata.DEFAULT)

        fun feed20ms(amplitude: Float, blocks: Int = 1) {
            repeat(blocks) {
                val input = ByteBuffer.allocateDirect(960 * 2).order(ByteOrder.nativeOrder())
                for (i in 0 until 960) {
                    val v = (sin(2.0 * Math.PI * i / 48.0) * amplitude * 32767.0).toInt()
                        .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                    input.putShort(v.toShort())
                }
                input.flip()
                processor.queueInput(input)
            }
        }

        // 1. 中途开启：关闭态后台已测量轻声视频，开启后 15 块（300ms）内须收敛 >90%（避免跌入 6s 稳态）
        processor.enabled = false
        feed20ms(amplitude = 0.05f, blocks = 30)
        assertEquals(1f, processor.currentGain, 0.001f)
        processor.enabled = true
        feed20ms(amplitude = 0.05f, blocks = 15)
        assertTrue(processor.currentGain >= 1f + (processor.targetGain - 1f) * 0.90f)

        // 2. 跨视频流边界切换：A（轻声 +8 dB）-> 预缓冲 B（响亮 -7 dB）-> 无元数据 C
        val keyA = Any()
        val keyB = Any()
        val keyC = Any()
        val gainA = LoudnessEstimator.dbToLinear(8.0)
        val gainB = LoudnessEstimator.dbToLinear(-7.0)
        processor.onStreamInputChanged(keyA, PlaybackLoudness(-24.0))
        processor.onProcessedStreamChange()
        feed20ms(amplitude = 0.08f)
        assertEquals(gainA, processor.currentGain, 0.02f)

        // 队列预缓冲：B 在输入端入队，但 A 尾帧仍在输出 -> 继续保持 A 增益
        processor.onStreamInputChanged(keyB, PlaybackLoudness(-9.0))
        feed20ms(amplitude = 0.08f)
        assertEquals(gainA, processor.currentGain, 0.02f)

        // A 尾帧结束，onProcessedStreamChange 切入 B -> 第 0 块即命中 -7 dB，无旧增益泄漏与 1.0f 跳变
        processor.onProcessedStreamChange()
        feed20ms(amplitude = 0.30f)
        assertEquals(gainB, processor.currentGain, 0.02f)

        // 同视频 seek（onStreamPositionReset）幂等保留 B 增益
        processor.onStreamPositionReset()
        feed20ms(amplitude = 0.30f)
        assertEquals(gainB, processor.currentGain, 0.02f)

        processor.onStreamInputChanged(keyC, null)
        processor.onProcessedStreamChange()
        feed20ms(amplitude = 0.85f)
        val openingGain = processor.currentGain
        feed20ms(amplitude = 0.85f, blocks = 50)
        assertEquals(processor.currentGain, openingGain, 0.01f)
    }

    @Test
    fun `each track stays on its working signed mirror across requests`() {
        val video = listOf("video", "v?sig=%2Fa")
        val audio = listOf("audio", "a?sig=%2Fb", "a?sig=%2Fc")
        val routes = CdnRoutes(listOf(video, audio))
        assertTrue(routes.advance(audio[0], audio[0]))
        assertEquals(audio[1], routes.current(audio[0]))
        assertEquals(video[0], routes.current(video[0]))
        assertTrue(routes.advance(audio[0], audio[0]))
        assertEquals(audio[1], routes.current(audio[0]))
        assertFalse(routes.advance(video[0], audio[1]))
        assertTrue(routes.advance(audio[0], audio[1]))
        assertFalse(routes.advance(audio[0], audio[2]))
        assertFalse(routes.hasBackup(audio[0]))
        assertTrue(routes.advance(video[0], video[0]))
        assertEquals(video[1], routes.current(video[0]))
    }

    @Test
    fun `cdn routes propagates host failure across video and audio tracks`() {
        val failedCallbacks = mutableListOf<Pair<String, Int?>>()
        val video = listOf(
            "https://upos-sz-mirrorali.bilivideo.com/upgcxcode/1/2/12345-1-30080.m4s?v=1",
            "https://upos-sz-mirrorali.bilivideo.com/upgcxcode/1/2/12345-1-30080.m4s?v=2",
            "https://upos-sz-mirrorcos.bilivideo.com/upgcxcode/1/2/12345-1-30080.m4s",
            "https://upos-sz-mirrorhw.bilivideo.com/upgcxcode/1/2/12345-1-30080.m4s",
        )
        val audio = listOf(
            "https://upos-sz-mirrorali.bilivideo.com/upgcxcode/1/2/12345-1-30280.m4s",
            "https://upos-sz-mirrorcos.bilivideo.com/upgcxcode/1/2/12345-1-30280.m4s",
            "https://upos-sz-mirrorhw.bilivideo.com/upgcxcode/1/2/12345-1-30280.m4s",
        )
        val routes = CdnRoutes(listOf(video, audio)) { host, code ->
            failedCallbacks += host to code
        }

        // Video fails on mirrorali -> skips duplicate mirrorali URL and jumps straight to mirrorcos
        assertTrue(routes.advance(video[0], video[0], 503))
        assertEquals(video[2], routes.current(video[0]))
        assertEquals(listOf("upos-sz-mirrorali.bilivideo.com" to 503), failedCallbacks)

        // Audio automatically skips degraded mirrorali on its next request without paying a timeout
        assertEquals(audio[1], routes.current(audio[0]))
        assertTrue(routes.hasBackup(audio[0]))

        // Already-in-flight audio failure on mirrorali tells ExoPlayer to retry immediately without double-reporting
        assertTrue(routes.advance(audio[0], audio[0], 503))
        assertEquals(1, failedCallbacks.size)
        assertEquals(audio[1], routes.current(audio[0]))
    }

    @Test
    fun `canonical cache key unifies bilibili stream mirrors across cdns and signatures`() {
        val ali = "https://upos-sz-mirrorali.bilivideo.com/upgcxcode/12/34/987654/987654-1-30080.m4s?e=1700001&deadline=1700001&os=alibv&sign=aaa"
        val cos = "https://upos-sz-mirrorcos.bilivideo.com/upgcxcode/12/34/987654/987654-1-30080.m4s?e=1700099&deadline=1700099&os=cosbv&sign=bbb"
        val mcdn = "https://xy12x34x56x78xy.mcdn.bilivideo.cn:4483/v1/resource/987654-1-30080.m4s?mcdnid=42&deadline=1700099"
        val audio = "https://upos-sz-mirrorali.bilivideo.com/upgcxcode/12/34/987654/987654-1-30280.m4s?deadline=1700001"
        val altEncode = "https://upos-sz-mirrorali.bilivideo.com/upgcxcode/12/34/987654/987654_nb3-1-30080.m4s?deadline=1700001"

        assertEquals("bili-stream:987654-1-30080.m4s", canonicalMediaCacheKey(ali))
        assertEquals(canonicalMediaCacheKey(ali), canonicalMediaCacheKey(cos))
        assertEquals(canonicalMediaCacheKey(ali), canonicalMediaCacheKey(mcdn))
        assertNotEquals(canonicalMediaCacheKey(ali), canonicalMediaCacheKey(audio))
        assertNotEquals(canonicalMediaCacheKey(ali), canonicalMediaCacheKey(altEncode))

        val genericA = "https://cdn.example.com/media/clip.mp4?id=1&sign=abc&deadline=123"
        val genericB = "https://cdn.example.com/media/clip.mp4?id=1&sign=xyz&deadline=456"
        val genericC = "https://cdn.example.com/media/clip.mp4?id=2&sign=xyz&deadline=456"
        assertEquals(canonicalMediaCacheKey(genericA), canonicalMediaCacheKey(genericB))
        assertNotEquals(canonicalMediaCacheKey(genericA), canonicalMediaCacheKey(genericC))
    }

    @Test
    fun `okhttp media data source sends range headers reports health and ignores cancellation`() {
        val successes = mutableListOf<String>()
        val failures = mutableListOf<Pair<String, Int?>>()
        var capturedRange: String? = null
        var capturedEncoding: String? = null
        var mode = "ok"

        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                capturedRange = req.header("Range")
                capturedEncoding = req.header("Accept-Encoding")
                when (mode) {
                    "ok" -> Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(206)
                        .message("Partial Content")
                        .body("0123456789".toResponseBody("application/octet-stream".toMediaType()))
                        .build()
                    "403" -> Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(403)
                        .message("Forbidden")
                        .body("denied".toResponseBody("text/plain".toMediaType()))
                        .build()
                    "interrupt" -> throw InterruptedIOException("canceled")
                    else -> throw IOException("timeout")
                }
            }
            .build()

        val stream = OkHttpMediaStream(
            callFactory = client,
            onHostSuccess = { host, _ -> successes += host },
            onHostFailure = { host, code -> failures += host to code },
        )
        val spec = MediaHttpRequestSpec(
            url = "https://upos-sz-mirrorcos.bilivideo.com/upgcxcode/12345-1-30080.m4s",
            position = 10,
            length = 10,
            headers = mapOf("Referer" to "https://www.bilibili.com/"),
        )

        val opened = stream.open(spec) as MediaHttpOpenResult.Opened
        val buf = ByteArray(10)
        val read = stream.read(buf, 0, 10)
        assertEquals(10L, opened.bytesToRead)
        assertEquals(10, read)
        assertEquals("0123456789", String(buf))
        assertEquals(C.RESULT_END_OF_INPUT, stream.read(buf, 0, 1))
        stream.close()
        assertEquals("bytes=10-19", capturedRange)
        assertEquals("identity", capturedEncoding)
        assertEquals(listOf("upos-sz-mirrorcos.bilivideo.com"), successes)
        assertTrue(failures.isEmpty())

        mode = "403"
        val httpError = stream.open(spec) as MediaHttpOpenResult.HttpError
        assertEquals(403, httpError.code)
        assertEquals(listOf("upos-sz-mirrorcos.bilivideo.com" to 403), failures)

        mode = "interrupt"
        assertThrows(InterruptedIOException::class.java) {
            stream.open(spec)
        }
        assertEquals(1, failures.size)

        mode = "io"
        assertThrows(IOException::class.java) {
            stream.open(spec)
        }
        assertEquals(2, failures.size)
        assertNull(failures.last().second)
    }

    @Test
    fun `video track ranking separates 1080p tiers by qn weights codec efficiency hardware decode and hdr support`() {
        val midRangeSdrPhone = VideoDeviceCapabilities(
            hardwareVideoMimeTypes = setOf(MimeTypes.VIDEO_H264, MimeTypes.VIDEO_H265),
            supportedDisplayHdrTypes = emptySet(),
            supportsHdr10HardwareDecode = false,
            supportsDolbyVisionHardwareDecode = false,
            maxDisplayRefreshRate = 120f,
            maxDisplayLongEdgePx = 2400,
            maxDisplayShortEdgePx = 1080,
        )
        val flagshipHdrDvPhone = VideoDeviceCapabilities(
            hardwareVideoMimeTypes = setOf(
                MimeTypes.VIDEO_H264,
                MimeTypes.VIDEO_H265,
                MimeTypes.VIDEO_AV1,
                MimeTypes.VIDEO_VP9,
                MimeTypes.VIDEO_DOLBY_VISION,
            ),
            supportedDisplayHdrTypes = setOf(VideoDynamicRange.HDR, VideoDynamicRange.DOLBY_VISION),
            supportsHdr10HardwareDecode = true,
            supportsDolbyVisionHardwareDecode = true,
            maxDisplayRefreshRate = 120f,
            maxDisplayLongEdgePx = 3168,
            maxDisplayShortEdgePx = 1440,
        )

        val tracks = listOf(
            // 1080P (80)
            track(qn = 80, label = "1080P", codec = "avc1.640028", bw = 2_800_000, h = 1080, fps = 30f),
            track(qn = 80, label = "1080P", codec = "hev1.1.6.L120.90", bw = 2_300_000, h = 1080, fps = 30f),
            // 1080P+ (112) 同 1080 高度含 AVC / HEVC / AV1 不同码率
            track(qn = 112, label = "1080P+", codec = "avc1.640032", bw = 4_200_000, h = 1080, fps = 30f),
            track(qn = 112, label = "1080P+", codec = "hev1.1.6.L120.90", bw = 3_600_000, h = 1080, fps = 30f),
            track(qn = 112, label = "1080P+", codec = "av01.0.08M.08", bw = 3_500_000, h = 1080, fps = 30f),
            // 1080P60 (116) 同 1080 高度 60fps
            track(qn = 116, label = "1080P60", codec = "avc1.640032", bw = 5_800_000, h = 1080, fps = 60f),
            track(qn = 116, label = "1080P60", codec = "hev1.1.6.L123.90", bw = 4_900_000, h = 1080, fps = 60f),
            track(qn = 116, label = "1080P60", codec = "av01.0.09M.08", bw = 4_800_000, h = 1080, fps = 60f),
            // HDR (125) & 杜比视界 (126) & 8K (127)
            track(qn = 125, label = "HDR", codec = "hev1.2.4.L153.B0", bw = 12_000_000, w = 3840, h = 2160, fps = 60f, dr = VideoDynamicRange.HDR),
            track(qn = 126, label = "杜比视界", codec = "dvh1.05.06", bw = 14_000_000, w = 3840, h = 2160, fps = 60f, dr = VideoDynamicRange.DOLBY_VISION),
            track(qn = 127, label = "8K", codec = "hev1.1.6.L180.90", bw = 45_000_000, w = 7680, h = 4320, fps = 60f),
        )

        // 1. SDR 且无 AV1 硬解机型：过滤不支持的 HDR/杜比视界，菜单严格按 8K > 1080P60 > 1080P+ > 1080P 排序
        val sdrPlayable = filterPlayableVideoTracks(tracks, midRangeSdrPhone)
        assertTrue(sdrPlayable.none { it.dynamicRange != VideoDynamicRange.SDR })
        val sdrRanked = rankVideoCandidates(sdrPlayable, midRangeSdrPhone, selector = PlaybackTrack::toVideoCandidate)
        assertEquals(listOf("8K", "1080P60", "1080P+", "1080P"), sdrRanked.map { it.qualityLabel }.distinct())
        // 1080P60 档位中，硬件 HEVC 胜过软解 AV1 与低效率 AVC
        val sdr1080p60 = sdrRanked.first { it.qualityLabel == "1080P60" }
        assertEquals(MimeTypes.VIDEO_H265, sdr1080p60.videoMimeType)
        // 1080p 屏幕自动模式跳过 8K，首选硬件 1080P60 HEVC
        val sdrAuto = selectAutoVideoCandidate(sdrRanked, midRangeSdrPhone, selector = PlaybackTrack::toVideoCandidate)
        assertEquals("1080P60", sdrAuto?.qualityLabel)
        assertEquals(MimeTypes.VIDEO_H265, sdrAuto?.videoMimeType)

        // 2. 支持 AV1 硬解 + HDR + 杜比视界旗舰机型：保留杜比视界/HDR 且 AV1 凭更高编码效率胜出
        val flagshipPlayable = filterPlayableVideoTracks(tracks, flagshipHdrDvPhone)
        val flagshipRanked = rankVideoCandidates(flagshipPlayable, flagshipHdrDvPhone, selector = PlaybackTrack::toVideoCandidate)
        assertEquals(
            listOf("8K", "杜比视界", "HDR", "1080P60", "1080P+", "1080P"),
            flagshipRanked.map { it.qualityLabel }.distinct(),
        )
        val flagship1080pPlus = flagshipRanked.first { it.qualityLabel == "1080P+" }
        assertEquals(MimeTypes.VIDEO_AV1, flagship1080pPlus.videoMimeType)
        val flagshipAuto = selectAutoVideoCandidate(flagshipRanked, flagshipHdrDvPhone, selector = PlaybackTrack::toVideoCandidate)
        assertEquals("杜比视界", flagshipAuto?.qualityLabel)

        // 3. 同档位若 AV1 被严重压低码率（如 1.2M vs 4.5M HEVC），有效码率自动选择画质更好的 HEVC
        val starvedAv1 = listOf(
            track(qn = 112, label = "1080P+", codec = "av01.0.08M.08", bw = 1_200_000, h = 1080, fps = 30f),
            track(qn = 112, label = "1080P+", codec = "hev1.1.6.L120.90", bw = 4_500_000, h = 1080, fps = 30f),
        )
        val rankedStarved = rankVideoCandidates(starvedAv1, flagshipHdrDvPhone, selector = PlaybackTrack::toVideoCandidate)
        assertEquals(MimeTypes.VIDEO_H265, rankedStarved.first().videoMimeType)

        // 4. 编码与解析 Format 元信息无损往返
        val encodedId = encodeTrackFormatId(isVideo = true, index = 2, track = tracks.first { it.qualityId == 126 })
        val parsedMeta = parseTrackFormatMeta(encodedId)
        assertEquals(126, parsedMeta.qualityId)
        assertEquals(VideoDynamicRange.DOLBY_VISION, parsedMeta.dynamicRange)

        // 5. 预留未来外站高码率流（无 B 站 qn）按分辨率/帧率/HDR 正常排序
        val externalTracks = listOf(
            track(qn = 0, label = "1080P60", codec = "vp09.00.41.08", bw = 8_000_000, w = 1920, h = 1080, fps = 60f),
            track(qn = 0, label = "2K60", codec = "vp09.00.50.08", bw = 16_000_000, w = 2560, h = 1440, fps = 60f),
            track(qn = 0, label = "4K60 HDR", codec = "av01.0.09M.10.0.110.09.16.09.0", bw = 35_000_000, w = 3840, h = 2160, fps = 60f, dr = VideoDynamicRange.HDR),
        )
        val rankedExternal = rankVideoCandidates(externalTracks, flagshipHdrDvPhone, selector = PlaybackTrack::toVideoCandidate)
        assertEquals(listOf("4K60 HDR", "2K60", "1080P60"), rankedExternal.map { it.qualityLabel })
    }

    @Test
    fun `codec preference respects explicit av1 hevc avc selection and auto-configures high-quality av1 on hardware devices`() {
        val av1HwDevice = VideoDeviceCapabilities(
            hardwareVideoMimeTypes = setOf(StreamMimeTypes.VIDEO_H264, StreamMimeTypes.VIDEO_H265, StreamMimeTypes.VIDEO_AV1),
            supportedDisplayHdrTypes = emptySet(),
            supportsHdr10HardwareDecode = false,
            supportsDolbyVisionHardwareDecode = false,
        )
        val hevcOnlyHwDevice = VideoDeviceCapabilities(
            hardwareVideoMimeTypes = setOf(StreamMimeTypes.VIDEO_H264, StreamMimeTypes.VIDEO_H265),
            supportedDisplayHdrTypes = emptySet(),
            supportsHdr10HardwareDecode = false,
            supportsDolbyVisionHardwareDecode = false,
        )
        val avcOnlyHwDevice = VideoDeviceCapabilities(
            hardwareVideoMimeTypes = setOf(StreamMimeTypes.VIDEO_H264),
            supportedDisplayHdrTypes = emptySet(),
            supportsHdr10HardwareDecode = false,
            supportsDolbyVisionHardwareDecode = false,
        )

        // 设备硬解报告与智能推荐编码
        assertEquals(VideoCodecPreference.AV1, av1HwDevice.recommendedAutoCodec())
        assertEquals(VideoCodecPreference.HEVC, hevcOnlyHwDevice.recommendedAutoCodec())
        assertEquals(VideoCodecPreference.AVC, avcOnlyHwDevice.recommendedAutoCodec())
        assertEquals(VideoCodecPreference.AV1, av1HwDevice.toDeviceCodecReport().recommendedAutoCodec)
        assertTrue(VideoDeviceCapabilities.isSoftwareDecoderName("c2.android.av1-dav1d.decoder"))
        assertFalse(VideoDeviceCapabilities.isSoftwareDecoderName("c2.qti.av1.decoder"))

        // B 站常见 1080P60 码率比（AV1 ~4.0M / HEVC ~4.9M / AVC ~5.8M）
        val tracks = listOf(
            track(qn = 116, label = "1080P60", codec = "avc1.640032", bw = 5_800_000, h = 1080, fps = 60f),
            track(qn = 116, label = "1080P60", codec = "hev1.1.6.L123.90", bw = 4_900_000, h = 1080, fps = 60f),
            track(qn = 116, label = "1080P60", codec = "av01.0.09M.08", bw = 4_000_000, h = 1080, fps = 60f),
            // 4K 仅提供 HEVC（测试显式选择 AVC 时高画质轨不会丢失，同档位缺失平滑回退）
            track(qn = 120, label = "4K", codec = "hev1.1.6.L150.90", bw = 12_000_000, w = 3840, h = 2160, fps = 30f),
        )

        // 1. AUTO 模式：AV1 硬解机自动选 AV1；HEVC 硬解机自动选 HEVC；AVC 硬解机自动选 AVC
        val only1080p60 = tracks.filter { it.qualityId == 116 }
        assertEquals(
            StreamMimeTypes.VIDEO_AV1,
            selectAutoVideoCandidate(
                rankVideoCandidates(only1080p60, av1HwDevice, VideoCodecPreference.AUTO, selector = PlaybackTrack::toVideoCandidate),
                av1HwDevice,
                VideoCodecPreference.AUTO,
                PlaybackTrack::toVideoCandidate,
            )?.videoMimeType,
        )
        assertEquals(
            StreamMimeTypes.VIDEO_H265,
            selectAutoVideoCandidate(
                rankVideoCandidates(only1080p60, hevcOnlyHwDevice, VideoCodecPreference.AUTO, selector = PlaybackTrack::toVideoCandidate),
                hevcOnlyHwDevice,
                VideoCodecPreference.AUTO,
                PlaybackTrack::toVideoCandidate,
            )?.videoMimeType,
        )
        assertEquals(
            StreamMimeTypes.VIDEO_H264,
            selectAutoVideoCandidate(
                rankVideoCandidates(only1080p60, avcOnlyHwDevice, VideoCodecPreference.AUTO, selector = PlaybackTrack::toVideoCandidate),
                avcOnlyHwDevice,
                VideoCodecPreference.AUTO,
                PlaybackTrack::toVideoCandidate,
            )?.videoMimeType,
        )

        // 2. 显式偏好：即使在无 AV1 硬解机上强制选 AV1，同画质仍优先 AV1；选 AVC 时同档位优先 AVC，4K 仍保留并回退 HEVC
        val forcedAv1 = rankVideoCandidates(only1080p60, hevcOnlyHwDevice, VideoCodecPreference.AV1, selector = PlaybackTrack::toVideoCandidate)
        assertEquals(
            StreamMimeTypes.VIDEO_AV1,
            selectAutoVideoCandidate(forcedAv1, hevcOnlyHwDevice, VideoCodecPreference.AV1, PlaybackTrack::toVideoCandidate)?.videoMimeType,
        )
        val forcedAvc = rankVideoCandidates(tracks, av1HwDevice, VideoCodecPreference.AVC, selector = PlaybackTrack::toVideoCandidate)
        assertEquals(listOf("4K", "1080P60"), forcedAvc.map { it.qualityLabel }.distinct())
        assertEquals(StreamMimeTypes.VIDEO_H264, forcedAvc.first { it.qualityId == 116 }.videoMimeType)
        assertEquals(StreamMimeTypes.VIDEO_H265, forcedAvc.first { it.qualityId == 120 }.videoMimeType)

        // 3. MIME 首选数组排序与硬解/偏好一致
        assertEquals(
            listOf(StreamMimeTypes.VIDEO_AV1, StreamMimeTypes.VIDEO_H265, StreamMimeTypes.VIDEO_H264, StreamMimeTypes.VIDEO_VP9),
            preferredVideoMimeTypes(av1HwDevice, VideoCodecPreference.AUTO).toList(),
        )
        assertEquals(
            listOf(StreamMimeTypes.VIDEO_H264, StreamMimeTypes.VIDEO_AV1, StreamMimeTypes.VIDEO_H265, StreamMimeTypes.VIDEO_VP9),
            preferredVideoMimeTypes(av1HwDevice, VideoCodecPreference.AVC).toList(),
        )
    }

    @Test
    fun `volume equalizer supports 24-bit and 32-bit pcm output from hi-res flac tracks`() {
        val processor = VolumeEqualizerAudioProcessor()
        // 24-bit / 96kHz Hi-Res FLAC PCM 解码输出：关闭态保持管线激活并做比特级直通，不抛出 UnhandledAudioFormatException
        val format24 = AudioFormat(96_000, 2, C.ENCODING_PCM_24BIT)
        assertEquals(format24, processor.configure(format24))
        processor.flush(StreamMetadata.DEFAULT)
        assertTrue(processor.isActive())

        // 开启态正常激活并处理 24-bit PCM
        processor.enabled = true
        assertEquals(format24, processor.configure(format24))
        processor.flush(StreamMetadata.DEFAULT)
        assertTrue(processor.isActive())

        val samples = 600
        val buf24 = ByteBuffer.allocateDirect(samples * 3).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until samples) {
            val v = (sin(2.0 * Math.PI * i / 48.0) * 0.25 * 8_388_607.0).toInt()
            buf24.put((v and 0xFF).toByte())
            buf24.put(((v shr 8) and 0xFF).toByte())
            buf24.put(((v shr 16) and 0xFF).toByte())
        }
        buf24.flip()
        processor.queueInput(buf24)
        assertEquals(samples * 3, processor.output.remaining())

        val format32 = AudioFormat(48_000, 2, C.ENCODING_PCM_32BIT)
        assertEquals(format32, processor.configure(format32))
        processor.flush(StreamMetadata.DEFAULT)
        val buf32 = ByteBuffer.allocateDirect(samples * 4).order(ByteOrder.nativeOrder())
        for (i in 0 until samples) {
            buf32.putInt((sin(2.0 * Math.PI * i / 48.0) * 0.25 * 2_147_483_647.0).toInt())
        }
        buf32.flip()
        processor.queueInput(buf32)
        assertEquals(samples * 4, processor.output.remaining())
    }

    @Test
    fun `quality display label formats resolution and framerate without video codec`() {
        assertEquals("1080P 60", formatQualityDisplayLabel("1080P60"))
        assertEquals("1080P 60", formatQualityDisplayLabel("1080P60", frameRate = 60f))
        assertEquals("720P 60", formatQualityDisplayLabel("720P60"))
        assertEquals("4K 60 HDR", formatQualityDisplayLabel("4K60 HDR", frameRate = 60f))
        assertEquals("4K 60", formatQualityDisplayLabel("4K", frameRate = 60f))
        assertEquals("1080P", formatQualityDisplayLabel("1080P", frameRate = 30f))
        assertEquals("1080P+", formatQualityDisplayLabel("1080P+", frameRate = 30f))
        assertEquals("自动", formatQualityDisplayLabel("自动", frameRate = 60f))
    }

    @Test
    fun `dual engine preload gating shared stage surface policy and handover latch stay glitch free`() {
        // Media3 展开期间始终允许后台预热流；libmpv 在展开动画期或未点播时推迟初始化，防主线程加载 libmpv.so 掉帧
        assertTrue(shouldLoadPlaybackSource(PlayerEngineType.MEDIA3, playRequested = false, hasStartedThis = false, surfaceReady = false))
        assertTrue(shouldLoadPlaybackSource(PlayerEngineType.MEDIA3, playRequested = true, hasStartedThis = false, surfaceReady = false))
        assertFalse(shouldLoadPlaybackSource(PlayerEngineType.LIBMPV, playRequested = true, hasStartedThis = false, surfaceReady = false))
        assertFalse(shouldLoadPlaybackSource(PlayerEngineType.LIBMPV, playRequested = false, hasStartedThis = false, surfaceReady = true))
        assertTrue(shouldLoadPlaybackSource(PlayerEngineType.LIBMPV, playRequested = true, hasStartedThis = false, surfaceReady = true))
        assertTrue(shouldLoadPlaybackSource(PlayerEngineType.LIBMPV, playRequested = false, hasStartedThis = true, surfaceReady = true))

        // 详情稳态/全屏统一使用 SurfaceView（useTextureSurface=false），过渡动画期切 TextureView
        assertFalse(resolveDetailUseTextureView(useTextureSurface = false))
        assertTrue(resolveDetailUseTextureView(useTextureSurface = true))

        // 根舞台隐藏态强制回切 TextureView，杜绝 SurfaceView 打洞穿透 UP 主页/设置页/新视频展开层
        assertTrue(resolveStageUseTextureView(hasVisibleSurface = false, detailUseTextureView = false))
        assertFalse(resolveStageUseTextureView(hasVisibleSurface = true, detailUseTextureView = false))
        assertTrue(resolveStageUseTextureView(hasVisibleSurface = true, detailUseTextureView = true))
        assertTrue(resolveStageUseTextureView(hasVisibleSurface = true, detailUseTextureView = null))
        // 暂停时从小窗展开回详情页：保持 TextureView 不切换 SurfaceView，避免暂停多推 1 帧；恢复播放后再切回 SurfaceView
        assertTrue(
            resolveStageUseTextureView(
                hasVisibleSurface = true,
                detailUseTextureView = false,
                previousUseTextureView = true,
                keepTextureWhilePaused = true,
            ),
        )
        assertFalse(
            resolveStageUseTextureView(
                hasVisibleSurface = true,
                detailUseTextureView = false,
                previousUseTextureView = true,
                keepTextureWhilePaused = false,
            ),
        )
        assertFalse(
            resolveStageUseTextureView(
                hasVisibleSurface = true,
                detailUseTextureView = false,
                previousUseTextureView = false,
                keepTextureWhilePaused = true,
            ),
        )

        // 表面挂载守卫：未起播封面与 libmpv 展开期零挂载，队列切集保活不销毁常驻 TextureView
        assertFalse(
            shouldMountSharedPlayerSurface(
                snapshotActive = true,
                hasStartedVideo = false,
                detailAllowsMount = false,
                hasMiniSlot = false,
                keepMountedForDetailTransition = false,
            ),
        )
        assertTrue(
            shouldMountSharedPlayerSurface(
                snapshotActive = true,
                hasStartedVideo = false,
                detailAllowsMount = false,
                hasMiniSlot = false,
                keepMountedForDetailTransition = true,
            ),
        )
        assertFalse(
            shouldMountSharedPlayerSurface(
                snapshotActive = false,
                hasStartedVideo = true,
                detailAllowsMount = true,
                hasMiniSlot = true,
                keepMountedForDetailTransition = true,
            ),
        )

        // 小窗 <-> 详情 1 帧交接锁存：同视频空档保留上帧几何与表面类型，跨视频或真隐藏立即作废
        val latch = StageHandoverFrameLatch()
        val miniFrame = PlayerSurfaceViewportFrame(leftPx = 420f, topPx = 1500f, widthPx = 560f, heightPx = 315f, cornerRadiusDp = 12f, alpha = 1f)
        latch.record("BV1HANDOVER", miniFrame, useTextureView = false)
        assertEquals(miniFrame, latch.fallbackFor("BV1HANDOVER", handoverEligible = true))
        assertEquals(false, latch.fallbackUseTextureViewFor("BV1HANDOVER", handoverEligible = true))
        assertFalse(resolveStageUseTextureView(hasVisibleSurface = true, detailUseTextureView = null, handoverUseTextureView = false))
        assertNull(latch.fallbackFor("BV1OTHER", handoverEligible = true))
        assertNull(latch.fallbackFor("BV1HANDOVER", handoverEligible = false))
        latch.clear()
        assertNull(latch.fallbackFor("BV1HANDOVER", handoverEligible = true))

        // TextureView <-> SurfaceView 表面切换冻结桥接帧守卫：仅同视频可见切换时抓取，消除小窗展开落定黑闪
        assertTrue(
            shouldCaptureSurfaceSwitchBridge(
                visible = true,
                previousUseTextureView = true,
                nextUseTextureView = false,
                previousBvid = "BV1MINI",
                currentBvid = "BV1MINI",
            ),
        )
        assertFalse(
            shouldCaptureSurfaceSwitchBridge(
                visible = true,
                previousUseTextureView = false,
                nextUseTextureView = false,
                previousBvid = "BV1MINI",
                currentBvid = "BV1MINI",
            ),
        )
        assertFalse(
            shouldCaptureSurfaceSwitchBridge(
                visible = true,
                previousUseTextureView = true,
                nextUseTextureView = false,
                previousBvid = "BV1A",
                currentBvid = "BV1B",
            ),
        )
        assertFalse(
            shouldCaptureSurfaceSwitchBridge(
                visible = false,
                previousUseTextureView = true,
                nextUseTextureView = false,
                previousBvid = "BV1MINI",
                currentBvid = "BV1MINI",
            ),
        )

        // 退出全屏旋转未落定或仍处于横屏配置时，暂缓显示详情页底部 2dp 小进度条
        assertFalse(
            shouldShowCompactBottomProgress(
                controlsVisible = false,
                failed = false,
                fullscreen = false,
                compactProgressReady = false,
                isConfigLandscape = false,
            ),
        )
        assertFalse(
            shouldShowCompactBottomProgress(
                controlsVisible = false,
                failed = false,
                fullscreen = false,
                compactProgressReady = true,
                isConfigLandscape = true,
            ),
        )
        assertTrue(
            shouldShowCompactBottomProgress(
                controlsVisible = false,
                failed = false,
                fullscreen = false,
                compactProgressReady = true,
                isConfigLandscape = false,
            ),
        )
        assertFalse(
            shouldShowCompactBottomProgress(
                controlsVisible = true,
                failed = false,
                fullscreen = false,
                compactProgressReady = true,
                isConfigLandscape = false,
            ),
        )
        assertFalse(
            shouldShowCompactBottomProgress(
                controlsVisible = false,
                failed = false,
                fullscreen = false,
                compactProgressReady = true,
                isConfigLandscape = false,
                hasRenderedFirstFrame = false,
            ),
        )
    }

    @Test
    fun `video orientation state machine handles sensor auto-fullscreen, manual portrait exit, and non-video free rotation`() {
        // 1. 传感器角度归类含 30° 迟滞死区与倒置忽略，并支持平板自然横屏偏移
        assertNull(classifyPhysicalOrientation(-1))
        assertEquals(PhysicalOrientation.PORTRAIT, classifyPhysicalOrientation(0))
        assertEquals(PhysicalOrientation.PORTRAIT, classifyPhysicalOrientation(28))
        assertEquals(PhysicalOrientation.PORTRAIT, classifyPhysicalOrientation(332))
        assertNull(classifyPhysicalOrientation(45))
        assertEquals(PhysicalOrientation.LANDSCAPE, classifyPhysicalOrientation(90))
        assertEquals(PhysicalOrientation.LANDSCAPE, classifyPhysicalOrientation(270))
        assertNull(classifyPhysicalOrientation(180))
        assertEquals(PhysicalOrientation.LANDSCAPE, classifyPhysicalOrientation(0, naturalOrientationOffsetDegrees = 90))
        assertEquals(PhysicalOrientation.PORTRAIT, classifyPhysicalOrientation(270, naturalOrientationOffsetDegrees = 90))

        // 2. Activity 方向映射：非视频页保持自由旋转，视频详情锁定竖屏，全屏锁定横/竖全屏
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED,
            resolveActivityRequestedOrientation(isVideoSessionActive = false, fullscreenMode = null),
        )
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT,
            resolveActivityRequestedOrientation(isVideoSessionActive = true, fullscreenMode = null),
        )
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE,
            resolveActivityRequestedOrientation(isVideoSessionActive = true, fullscreenMode = PlayerFullscreenMode.LANDSCAPE),
        )
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT,
            resolveActivityRequestedOrientation(isVideoSessionActive = true, fullscreenMode = PlayerFullscreenMode.PORTRAIT),
        )

        // 3. 视频页自动旋转开启：横握自动进横向全屏，转回竖握回到竖屏详情页
        var s = PlayerOrientationState().onEnterVideoRoute(
            systemAutoRotateEnabled = true,
            currentConfigLandscape = false,
        )
        assertNull(s.fullscreenMode)
        s = s.onSensorOrientationChanged(PhysicalOrientation.LANDSCAPE, systemAutoRotateEnabled = true)
        assertEquals(PlayerFullscreenMode.LANDSCAPE, s.fullscreenMode)
        s = s.onSensorOrientationChanged(PhysicalOrientation.PORTRAIT, systemAutoRotateEnabled = true)
        assertNull(s.fullscreenMode)

        // 4. 横握状态下点击按键退出全屏：立即回到竖屏详情并锁定，保持横握不反弹；转回竖屏后再横握恢复自动全屏
        s = s.onSensorOrientationChanged(PhysicalOrientation.LANDSCAPE, systemAutoRotateEnabled = true)
        assertEquals(PlayerFullscreenMode.LANDSCAPE, s.fullscreenMode)
        s = s.onManualExitFullscreen(currentConfigLandscape = true)
        assertNull(s.fullscreenMode)
        assertEquals(PlayerOrientationOverride.FORCED_PORTRAIT_DETAIL, s.override)
        s = s.onSensorOrientationChanged(PhysicalOrientation.LANDSCAPE, systemAutoRotateEnabled = true)
        assertNull("Staying landscape after manual exit must remain in portrait detail", s.fullscreenMode)
        s = s.onSensorOrientationChanged(PhysicalOrientation.PORTRAIT, systemAutoRotateEnabled = true)
        assertNull(s.fullscreenMode)
        assertEquals(PlayerOrientationOverride.NONE, s.override)
        s = s.onSensorOrientationChanged(PhysicalOrientation.LANDSCAPE, systemAutoRotateEnabled = true)
        assertEquals(PlayerFullscreenMode.LANDSCAPE, s.fullscreenMode)

        // 5. 竖握状态下手动点击全屏：锁定横向全屏直至横握解锁，之后再转回竖握可自动退出；若未横握直接退出则不留死锁
        var manual = PlayerOrientationState().onEnterVideoRoute(
            systemAutoRotateEnabled = true,
            currentConfigLandscape = false,
        )
        manual = manual.onManualEnterFullscreen(portraitVideo = false)
        assertEquals(PlayerFullscreenMode.LANDSCAPE, manual.fullscreenMode)
        assertEquals(PlayerOrientationOverride.FORCED_LANDSCAPE_FULLSCREEN, manual.override)
        manual = manual.onSensorOrientationChanged(PhysicalOrientation.PORTRAIT, systemAutoRotateEnabled = true)
        assertEquals(PlayerFullscreenMode.LANDSCAPE, manual.fullscreenMode)
        manual = manual.onSensorOrientationChanged(PhysicalOrientation.LANDSCAPE, systemAutoRotateEnabled = true)
        assertEquals(PlayerOrientationOverride.NONE, manual.override)
        manual = manual.onSensorOrientationChanged(PhysicalOrientation.PORTRAIT, systemAutoRotateEnabled = true)
        assertNull(manual.fullscreenMode)

        val quickExit = PlayerOrientationState()
            .onEnterVideoRoute(systemAutoRotateEnabled = true, currentConfigLandscape = false)
            .onManualEnterFullscreen(portraitVideo = false)
            .onManualExitFullscreen(currentConfigLandscape = false)
        assertEquals(PlayerOrientationOverride.NONE, quickExit.override)
        assertEquals(
            PlayerFullscreenMode.LANDSCAPE,
            quickExit.onSensorOrientationChanged(PhysicalOrientation.LANDSCAPE, systemAutoRotateEnabled = true).fullscreenMode,
        )

        // 6. 关闭系统自动旋转时，物理横握不触发自动全屏，但手动全屏仍正常工作
        var locked = PlayerOrientationState().onEnterVideoRoute(
            systemAutoRotateEnabled = false,
            currentConfigLandscape = false,
        )
        locked = locked.onSensorOrientationChanged(PhysicalOrientation.LANDSCAPE, systemAutoRotateEnabled = false)
        assertNull(locked.fullscreenMode)
        locked = locked.onManualEnterFullscreen(portraitVideo = false)
        assertEquals(PlayerFullscreenMode.LANDSCAPE, locked.fullscreenMode)
        locked = locked.onSensorOrientationChanged(PhysicalOrientation.PORTRAIT, systemAutoRotateEnabled = false)
        assertEquals(PlayerFullscreenMode.LANDSCAPE, locked.fullscreenMode)

        // 7. 从横屏普通页进入视频页：开启自动旋转直接进入横向全屏；切集不离路由时控制器保持全屏状态
        val controller = PlayerFullscreenController()
        controller.onEnterVideoRoute(
            systemAutoRotateEnabled = true,
            currentConfigLandscape = true,
            allowAutoFullscreen = true,
        )
        assertEquals(PlayerFullscreenMode.LANDSCAPE, controller.fullscreenMode)
        assertTrue(controller.isFullscreen)
        controller.onLeaveVideoRoute()
        assertNull(controller.fullscreenMode)
        assertFalse(controller.isFullscreen)
    }

    @Test
    fun `three finger zoom scales clamps snaps and controls reset button and texture surface`() {
        // 少于三指不触发集群计算
        assertNull(computePointerCluster(floatArrayOf(100f, 200f), floatArrayOf(100f, 200f)))

        // 三指外扩 2 倍 -> 画面从 1x 放大至 2x，且启用 TextureView 承载缩放裁切
        val prev = computePointerCluster(
            xs = floatArrayOf(400f, 500f, 600f),
            ys = floatArrayOf(250f, 350f, 250f),
        )!!
        val expanded = computePointerCluster(
            xs = floatArrayOf(300f, 500f, 700f),
            ys = floatArrayOf(200f, 400f, 200f),
        )!!
        val zoomed = applyThreeFingerZoomStep(
            current = PlayerZoomState.Identity,
            previous = prev,
            next = expanded,
            containerWidthPx = 1000f,
            containerHeightPx = 600f,
        )
        assertTrue(zoomed.isZoomed)
        assertTrue(zoomed.scale > 1.8f && zoomed.scale <= 4f)
        assertTrue(
            resolveStageUseTextureView(
                hasVisibleSurface = true,
                detailUseTextureView = false,
                zoomActive = zoomed.isZoomed,
            ),
        )
        assertFalse(
            resolveStageUseTextureView(
                hasVisibleSurface = true,
                detailUseTextureView = false,
                zoomActive = false,
            ),
        )

        // 过大平移被钳位到可视画幅边界内
        val clamped = clampZoomState(
            state = PlayerZoomState(scale = 2f, offsetX = 9999f, offsetY = -9999f),
            containerWidthPx = 1000f,
            containerHeightPx = 600f,
        )
        assertEquals(500f, clamped.offsetX, 0.01f)
        assertEquals(-300f, clamped.offsetY, 0.01f)

        // 接近 1x 松手自动吸附还原；大于阈值保持放大态
        assertEquals(PlayerZoomState.Identity, settleZoomOnGestureEnd(PlayerZoomState(scale = 1.02f, offsetX = 8f, offsetY = -4f)))
        assertTrue(settleZoomOnGestureEnd(PlayerZoomState(scale = 1.25f, offsetX = 12f, offsetY = 6f)).isZoomed)

        // 还原大小方框按键仅在「已放大 + 控件/进度条可见 + 无报错 + 非侧边栏 + 非缩放手势中」展示
        assertTrue(shouldShowResetZoomButton(isZoomed = true, controlsVisible = true, failed = false, hideForSidebar = false, zooming = false))
        assertFalse(shouldShowResetZoomButton(isZoomed = false, controlsVisible = true, failed = false, hideForSidebar = false, zooming = false))
        assertFalse(shouldShowResetZoomButton(isZoomed = true, controlsVisible = false, failed = false, hideForSidebar = false, zooming = false))
        assertFalse(shouldShowResetZoomButton(isZoomed = true, controlsVisible = true, failed = true, hideForSidebar = false, zooming = false))
        assertFalse(shouldShowResetZoomButton(isZoomed = true, controlsVisible = true, failed = false, hideForSidebar = true, zooming = false))
        assertFalse(shouldShowResetZoomButton(isZoomed = true, controlsVisible = true, failed = false, hideForSidebar = false, zooming = true))
    }

    @Test
    fun `computeVideoSurfaceSize derives exact surface bounds for all five aspect modes and orientations`() {
        // 1. 20:9 横屏全屏 (2400x1080) 播放 16:9 视频
        val fit16x9 = computeVideoSurfaceSize(2400f, 1080f, 16f / 9f, PlayerAspectMode.FIT)
        assertEquals(1920f, fit16x9.widthPx, 0.5f)
        assertEquals(1080f, fit16x9.heightPx, 0.5f)

        val fill16x9 = computeVideoSurfaceSize(2400f, 1080f, 16f / 9f, PlayerAspectMode.FILL)
        assertEquals(2400f, fill16x9.widthPx, 0.5f)
        assertEquals(1350f, fill16x9.heightPx, 0.5f)

        val ratio4x3 = computeVideoSurfaceSize(2400f, 1080f, 16f / 9f, PlayerAspectMode.RATIO_4_3)
        assertEquals(1440f, ratio4x3.widthPx, 0.5f)
        assertEquals(1080f, ratio4x3.heightPx, 0.5f)

        val ratio16x9 = computeVideoSurfaceSize(2400f, 1080f, 4f / 3f, PlayerAspectMode.RATIO_16_9)
        assertEquals(1920f, ratio16x9.widthPx, 0.5f)
        assertEquals(1080f, ratio16x9.heightPx, 0.5f)

        val stretch = computeVideoSurfaceSize(2400f, 1080f, 4f / 3f, PlayerAspectMode.STRETCH)
        assertEquals(2400f, stretch.widthPx, 0.5f)
        assertEquals(1080f, stretch.heightPx, 0.5f)

        // 2. 20:9 横屏全屏播放 21:9 超宽电影：FIT 按宽适配上下黑边，FILL 按高铺满左右裁切
        val fit21x9 = computeVideoSurfaceSize(2400f, 1080f, 21f / 9f, PlayerAspectMode.FIT)
        assertEquals(2400f, fit21x9.widthPx, 0.5f)
        assertEquals(2400f * 9f / 21f, fit21x9.heightPx, 0.5f)

        val fill21x9 = computeVideoSurfaceSize(2400f, 1080f, 21f / 9f, PlayerAspectMode.FILL)
        assertEquals(1080f * 21f / 9f, fill21x9.widthPx, 0.5f)
        assertEquals(1080f, fill21x9.heightPx, 0.5f)

        // 3. 竖屏全屏 (1080x2400) 播放 9:16 竖屏视频
        val portraitFit = computeVideoSurfaceSize(1080f, 2400f, 9f / 16f, PlayerAspectMode.FIT)
        assertEquals(1080f, portraitFit.widthPx, 0.5f)
        assertEquals(1920f, portraitFit.heightPx, 0.5f)

        val portraitFill = computeVideoSurfaceSize(1080f, 2400f, 9f / 16f, PlayerAspectMode.FILL)
        assertEquals(1350f, portraitFill.widthPx, 0.5f)
        assertEquals(2400f, portraitFill.heightPx, 0.5f)

        // 4. 视频分辨率尚未解码 (videoAspectRatio == 0f)：FIT/FILL/STRETCH 安全回退容器尺寸，固定比例依然准确
        val unknownFit = computeVideoSurfaceSize(2400f, 1080f, 0f, PlayerAspectMode.FIT)
        assertEquals(2400f, unknownFit.widthPx, 0.5f)
        assertEquals(1080f, unknownFit.heightPx, 0.5f)
        val unknown4x3 = computeVideoSurfaceSize(2400f, 1080f, 0f, PlayerAspectMode.RATIO_4_3)
        assertEquals(1440f, unknown4x3.widthPx, 0.5f)
        assertEquals(1080f, unknown4x3.heightPx, 0.5f)
    }

    @Test
    fun `video aspect session keeps per-video override across fullscreen reentry and resets on video or global default change`() {
        var session = VideoAspectSessionState(defaultMode = PlayerAspectMode.FILL)
        assertEquals(PlayerAspectMode.FILL, session.resolve("BV1A"))

        // 单视频全屏调整为 4:3：同视频保留（含退出全屏再进入），切其他视频立即使用全局默认 FILL
        session = session.withOverride("BV1A", PlayerAspectMode.RATIO_4_3)
        assertEquals(PlayerAspectMode.RATIO_4_3, session.resolve("BV1A"))
        assertEquals(PlayerAspectMode.FILL, session.resolve("BV1B"))

        // 相同默认比例再次下发（如其他设置项变动触发 settings collect）不冲掉当前视频覆盖
        session = session.withDefault(PlayerAspectMode.FILL)
        assertEquals(PlayerAspectMode.RATIO_4_3, session.resolve("BV1A"))

        // 切集到 BV1B 后清除旧覆盖，此后即使再回到 BV1A 也重新按全局默认生效
        session = session.clearIfNotMatching("BV1B")
        assertEquals(PlayerAspectMode.FILL, session.resolve("BV1B"))
        assertEquals(PlayerAspectMode.FILL, session.resolve("BV1A"))

        // 全局默认变更时立即生效并清除单视频覆盖
        session = session.withOverride("BV1B", PlayerAspectMode.RATIO_16_9)
        session = session.withDefault(PlayerAspectMode.STRETCH)
        assertEquals(PlayerAspectMode.STRETCH, session.resolve("BV1B"))
    }

    @Test
    fun `portrait theater layout and early portrait dimension inference prevent episode switch glitches`() {
        // 1. 竖屏全屏布局与全屏键行为：横屏视频下拉后全屏键用于进入横向全屏，竖屏视频全屏键用于退出竖屏全屏
        assertFalse(shouldUsePortraitFullscreenLayout(fullscreen = false, fullscreenPortrait = false))
        assertFalse(shouldUsePortraitFullscreenLayout(fullscreen = true, fullscreenPortrait = false))
        assertTrue(shouldUsePortraitFullscreenLayout(fullscreen = true, fullscreenPortrait = true))

        assertFalse(portraitFullscreenButtonExits(fullscreen = false, fullscreenPortrait = false, isPortraitVideo = false))
        assertTrue(portraitFullscreenButtonExits(fullscreen = true, fullscreenPortrait = false, isPortraitVideo = false))
        assertFalse(portraitFullscreenButtonExits(fullscreen = true, fullscreenPortrait = true, isPortraitVideo = false))
        assertTrue(portraitFullscreenButtonExits(fullscreen = true, fullscreenPortrait = true, isPortraitVideo = true))

        // 2. 横屏视频在 1080x2400 竖屏中的目标位置：接近居中但略微偏上，不侵入状态栏
        val theaterTop = computePortraitTheaterVideoTopPx(
            screenHeightPx = 2400f,
            statusBarPx = 96f,
            playerHeightPx = 607.5f,
        )
        val exactCenterTop = (2400f - 607.5f) / 2f
        assertTrue("Portrait theater video should sit slightly above exact vertical center", theaterTop < exactCenterTop)
        assertTrue("Portrait theater video should remain close to center", theaterTop > exactCenterTop - 160f)
        assertTrue("Portrait theater video must never overshoot above status bar", theaterTop >= 96f)

        // 3. DASH 首帧前宽高预置与竖屏全屏换集方向保持：不回退为横屏导致首帧闪跳
        val portraitDash = PlaybackSource.Dash(
            video = listOf(track(qn = 80, label = "1080P", codec = "avc1", bw = 2_000_000, w = 1080, h = 1920)),
            audio = emptyList(),
            durationMs = 30_000L,
        )
        val landscapeDash = PlaybackSource.Dash(
            video = listOf(track(qn = 80, label = "1080P", codec = "avc1", bw = 2_000_000, w = 1920, h = 1080)),
            audio = emptyList(),
            durationMs = 30_000L,
        )
        val progressive = PlaybackSource.Progressive(
            parts = listOf(PlaybackPart(listOf("https://example.com/a.mp4"), 10_000L)),
            qualityLabel = "720P",
        )
        assertEquals(1080 to 1920, inferInitialVideoDimensions(portraitDash))
        assertEquals(1920 to 1080, inferInitialVideoDimensions(landscapeDash))
        assertNull(inferInitialVideoDimensions(progressive))

        val portraitSnap = ActivePlaybackSnapshot(bvid = "BV1P1", videoWidth = 1080, videoHeight = 1920)
        val landscapeSnap = ActivePlaybackSnapshot(bvid = "BV1L1", videoWidth = 1920, videoHeight = 1080)
        // 同视频直接使用活跃快照尺寸
        assertTrue(resolveVideoPortraitState(portraitSnap, "BV1P1", null))
        assertFalse(resolveVideoPortraitState(landscapeSnap, "BV1L1", null))
        // 换集瞬间新源已就绪：立即按新源轨道尺寸判定（横 -> 竖或竖 -> 横零闪帧）
        assertTrue(resolveVideoPortraitState(landscapeSnap, "BV1P2", portraitDash))
        assertFalse(resolveVideoPortraitState(portraitSnap, "BV1L2", landscapeDash))
        // 换集空档新源尚未返回：沿用上一快照竖屏状态，不误重置为横屏
        assertTrue(resolveVideoPortraitState(portraitSnap, "BV1P2", null))
    }

    private fun track(
        qn: Int,
        label: String,
        codec: String,
        bw: Int,
        w: Int = 1920,
        h: Int = 1080,
        fps: Float = 30f,
        dr: VideoDynamicRange = VideoDynamicRange.SDR,
    ) = PlaybackTrack(
        urls = listOf("https://upos-sz-mirrorcos.bilivideo.com/upgcxcode/$qn-$codec.m4s"),
        qualityLabel = label,
        codec = codec,
        bandwidth = bw,
        width = w,
        height = h,
        frameRate = fps,
        index = null,
        qualityId = qn,
        dynamicRange = dr,
    )
}
