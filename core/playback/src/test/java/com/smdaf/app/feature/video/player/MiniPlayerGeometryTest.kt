package com.smdaf.app.feature.video.player

import com.smdaf.app.feature.video.player.ui.clampMiniPlayerPosition
import org.junit.Assert.assertEquals
import org.junit.Test

class MiniPlayerGeometryTest {
    @Test
    fun `freely drags the mini player and clamps it within the safe area`() {
        // 悬浮小窗自由拖动：仅限幅在安全区内，不自动吸边
        val (midX, midY) = clampMiniPlayerPosition(x = 240f, y = 800f, minX = 36f, maxX = 520f, minY = 120f, maxY = 1900f)
        assertEquals(240f, midX, 0.01f)
        assertEquals(800f, midY, 0.01f)
        val (clampedX, clampedY) = clampMiniPlayerPosition(x = -50f, y = 2500f, minX = 36f, maxX = 520f, minY = 120f, maxY = 1900f)
        assertEquals(36f, clampedX, 0.01f)
        assertEquals(1900f, clampedY, 0.01f)
    }
}
