package com.smdaf.app.data.recommend

import org.junit.Assert.assertEquals
import org.junit.Test

class DiscoverSeenStoreTest {
    @Test
    fun `prune keeps only entries inside the repeat suppression window`() {
        val now = 1_800_000_000L
        val entries = mapOf(
            "fresh" to now - 60L,
            "edge" to now - 3L * 24L * 60L * 60L,
            "expired" to now - 4L * 24L * 60L * 60L,
            "future" to now + 20L,
            "badFuture" to now + 120L,
        )

        val pruned = pruneSeenEntries(entries, now, 3L * 24L * 60L * 60L)

        assertEquals(setOf("fresh", "edge", "future"), pruned.keys)
    }
}
