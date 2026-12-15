package com.smdaf.app.feature.video.player

import com.smdaf.app.domain.SponsorBlockCategory
import com.smdaf.app.domain.SponsorBlockSkipMode
import com.smdaf.app.domain.SponsorSegment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 空降助手区间命中、单次自动跳过防重跳与撤销跳回状态机单测。 */
class SponsorBlockControllerTest {
    private val sponsorSeg = SponsorSegment(
        uuid = "uuid-sponsor-1",
        startMs = 30_000L,
        endMs = 60_000L,
        category = SponsorBlockCategory.SPONSOR,
    )
    private val outroSeg = SponsorSegment(
        uuid = "uuid-outro-2",
        startMs = 200_000L,
        endMs = 240_000L,
        category = SponsorBlockCategory.OUTRO,
    )

    @Test
    fun `auto mode skips each segment only once and never re-skips after manual seek back or undo`() {
        val controller = SponsorBlockController()
        controller.setSegments(listOf(sponsorSeg, outroSeg))

        // 未进入区间不触发
        assertEquals(
            SponsorBlockAction.None,
            controller.onPositionUpdate(15_000L, 250_000L, isPlaying = true, enabled = true, SponsorBlockSkipMode.AUTO, nowElapsedMs = 1_000L),
        )

        // 首次进入恰饭区间 -> 自动跳至 60_000ms，并生成撤销提示
        val action = controller.onPositionUpdate(
            positionMs = 31_000L,
            durationMs = 250_000L,
            isPlaying = true,
            enabled = true,
            skipMode = SponsorBlockSkipMode.AUTO,
            nowElapsedMs = 2_000L,
        )
        assertTrue(action is SponsorBlockAction.SeekTo)
        assertEquals(60_000L, (action as SponsorBlockAction.SeekTo).targetMs)
        assertEquals(31_000L, controller.snapshot().undoPrompt?.returnPositionMs)

        // 用户点按撤销 -> 返回原位置 31_000ms，且随后在区间内继续播放绝不再次自动重跳
        assertEquals(31_000L, controller.undoSkip())
        assertNull(controller.snapshot().undoPrompt)
        assertEquals(
            SponsorBlockAction.None,
            controller.onPositionUpdate(32_000L, 250_000L, isPlaying = true, enabled = true, SponsorBlockSkipMode.AUTO, nowElapsedMs = 3_000L),
        )
        assertEquals(
            SponsorBlockAction.None,
            controller.onPositionUpdate(45_000L, 250_000L, isPlaying = true, enabled = true, SponsorBlockSkipMode.AUTO, nowElapsedMs = 4_000L),
        )

        // 进入第二个独立片段仍正常触发一次自动跳过
        val secondAction = controller.onPositionUpdate(
            positionMs = 205_000L,
            durationMs = 230_000L, // 测试钳位至视频总时长
            isPlaying = true,
            enabled = true,
            skipMode = SponsorBlockSkipMode.AUTO,
            nowElapsedMs = 5_000L,
        )
        assertTrue(secondAction is SponsorBlockAction.SeekTo)
        assertEquals(230_000L, (secondAction as SponsorBlockAction.SeekTo).targetMs)

        // 撤销提示超时自动消失
        assertTrue(controller.expireUndoIfNeeded(5_000L + SPONSOR_UNDO_PROMPT_DURATION_MS))
        assertNull(controller.snapshot().undoPrompt)
    }

    @Test
    fun `manual mode exposes skip prompt, supports dismiss, manual skip, and undo without auto seeking`() {
        val controller = SponsorBlockController()
        controller.setSegments(listOf(sponsorSeg))

        val action = controller.onPositionUpdate(
            positionMs = 35_000L,
            durationMs = 250_000L,
            isPlaying = true,
            enabled = true,
            skipMode = SponsorBlockSkipMode.MANUAL,
            nowElapsedMs = 1_000L,
        )
        assertEquals(SponsorBlockAction.None, action)
        assertEquals(sponsorSeg, controller.snapshot().activeManualSegment)

        // 点按手动跳过
        val target = controller.manualSkip(sponsorSeg, currentPositionMs = 35_000L, durationMs = 250_000L, nowElapsedMs = 2_000L)
        assertEquals(60_000L, target)
        assertNull(controller.snapshot().activeManualSegment)
        assertEquals(35_000L, controller.snapshot().undoPrompt?.returnPositionMs)

        // 离开区间或重置后恢复干净状态
        controller.reset()
        controller.setSegments(listOf(sponsorSeg))
        controller.onPositionUpdate(35_000L, 250_000L, isPlaying = true, enabled = true, SponsorBlockSkipMode.MANUAL, nowElapsedMs = 3_000L)
        assertEquals(sponsorSeg, controller.snapshot().activeManualSegment)
        controller.dismissManualPrompt(sponsorSeg.uuid)
        assertNull(controller.snapshot().activeManualSegment)
        // 仍在同一区间内不再反复弹出已关闭的提示
        controller.onPositionUpdate(40_000L, 250_000L, isPlaying = true, enabled = true, SponsorBlockSkipMode.MANUAL, nowElapsedMs = 4_000L)
        assertNull(controller.snapshot().activeManualSegment)
    }

    @Test
    fun `disabled state never skips or shows manual prompt`() {
        val controller = SponsorBlockController()
        controller.setSegments(listOf(sponsorSeg))
        assertEquals(
            SponsorBlockAction.None,
            controller.onPositionUpdate(35_000L, 250_000L, isPlaying = true, enabled = false, SponsorBlockSkipMode.AUTO, nowElapsedMs = 1_000L),
        )
        assertNull(controller.snapshot().activeManualSegment)
        assertNull(controller.snapshot().undoPrompt)
    }
}
