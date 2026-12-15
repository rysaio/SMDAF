package com.smdaf.app.feature.video

import com.smdaf.app.data.local.PlaybackProgressEntity
import com.smdaf.app.feature.video.player.host.PlaybackPositions
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackPositionsTest {
    @Test
    fun `rapid reopen and cold start use the latest position of the matching video and part`() = runTest {
        val rows = mutableMapOf<Pair<String, Long>, PlaybackProgressEntity>()
        fun openStore() = PlaybackPositions(this, read = { bvid, cid -> rows[bvid to cid] }, write = { row ->
            delay(if (row.positionMs == 500L) 40L else 1L)
            rows[row.bvid to row.cid] = row
        })
        val store = openStore()
        val first = PlaybackProgressEntity("A", 10L, 500L, 8000L, 1L)
        assertEquals(0L, store.resume("A", 10L))
        store.save(first)
        store.save(first.copy(bvid = "A", cid = 11L, positionMs = 1800L))
        store.save(first.copy(bvid = "B", cid = 20L, positionMs = 3200L))
        store.save(first.copy(positionMs = 700L))
        assertEquals(700L, store.resume("A", 10L))
        assertEquals(1800L, store.resume("A", 11L))
        val cold = openStore()
        assertEquals(3200L, cold.resume("B", 20L))
        assertEquals(1800L, cold.resume("A", 11L))
        assertEquals(0L, cold.resume("A", 99L))
        cold.save(first.copy(positionMs = 0L))
        assertEquals(0L, cold.resume("A", 10L))
        assertEquals(1800L, cold.resume("A", 11L))
    }
}
