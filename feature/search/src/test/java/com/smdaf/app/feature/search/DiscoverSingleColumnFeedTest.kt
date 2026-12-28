package com.smdaf.app.feature.search

import com.smdaf.app.domain.DiscoverFeedItem
import com.smdaf.app.domain.RecommendationCandidate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DiscoverSingleColumnFeedTest {
    private fun h(id: Int, cid: Long = 100L + id) = DiscoverFeedItem(RecommendationCandidate("BV_H_$id", title = "横 $id", creatorName = "UP", creatorId = cid))
    private fun v(id: Int, cid: Long = 200L + id) = DiscoverFeedItem(RecommendationCandidate("BV_V_$id", title = "竖 $id", creatorName = "UP", creatorId = cid, isVertical = true))
    private fun shape(es: List<DiscoverSingleColumnEntry>) = es.map { if (it is DiscoverSingleColumnEntry.VerticalGroup) "V${it.items.size}" else "H" }
    private fun assertValid(es: List<DiscoverSingleColumnEntry>) {
        es.zipWithNext().forEach { (a, b) -> assertTrue(!(a is DiscoverSingleColumnEntry.VerticalGroup && b is DiscoverSingleColumnEntry.VerticalGroup)) }
        es.filterIsInstance<DiscoverSingleColumnEntry.VerticalGroup>().forEach { assertTrue(it.items.size == 2 || it.items.size == 4) }
    }

    @Test
    fun `holds lone vertical until second arrives and promotes leftover without reshuffling prefix`() {
        val s1 = DiscoverSingleColumnFeedState().append((1..10).map(::h) + v(1))
        assertEquals(List(10) { "H" }, shape(s1.entries))
        assertEquals(listOf("BV_V_1"), s1.pendingVerticals.map { it.candidate.bvid })

        val s2 = s1.append((11..20).map(::h) + v(2))
        assertEquals(List(10) { "H" } + "V2" + List(10) { "H" }, shape(s2.entries))

        val p1 = DiscoverSingleColumnFeedState().append((1..10).map(::h) + (1..3).map(::v))
        val p2 = p1.append((11..19).map(::h) + (4..6).map(::v))
        assertEquals(p1.entries, p2.entries.take(p1.entries.size))
        assertEquals(List(5) { "H" } + "V2" + List(7) { "H" } + "V4" + List(7) { "H" }, shape(p2.entries))
    }

    @Test
    fun `spaces evenly by density and never places vertical groups consecutively`() {
        assertEquals(List(5) { "H" } + "V4" + List(5) { "H" } + "V4" + List(5) { "H" }, shape(DiscoverSingleColumnFeedState().append((1..15).map(::h) + (1..8).map(::v)).entries))
        assertEquals(List(10) { "H" } + "V4" + List(10) { "H" }, shape(DiscoverSingleColumnFeedState().append((1..20).map(::h) + (1..4).map(::v)).entries))

        val heavy1 = DiscoverSingleColumnFeedState().append((1..6).map(::h) + (1..8).map(::v))
        val heavy2 = heavy1.append((7..14).map(::h))
        assertEquals(List(4) { "H" } + "V4" + List(5) { "H" } + "V4" + List(5) { "H" }, shape(heavy2.entries))
        assertValid(heavy2.entries)

        val onlyVert = DiscoverSingleColumnFeedState().append((1..8).map(::v)).append((9..12).map(::v))
        assertEquals(listOf("V4"), shape(onlyVert.entries))
        assertValid(onlyVert.entries)
    }

    @Test
    fun `removal backfills, shrinks cleanly, and merges or buffers adjacent vertical groups`() {
        val filled = DiscoverSingleColumnFeedState().append((1..8).map(::h) + (1..5).map(::v)).removeWhere { it.candidate.bvid == "BV_V_2" }
        assertEquals(listOf("BV_V_1", "BV_V_3", "BV_V_4", "BV_V_5"), filled.entries.filterIsInstance<DiscoverSingleColumnEntry.VerticalGroup>().single().items.map { it.candidate.bvid })

        val shrunk = filled.removeWhere { it.candidate.bvid == "BV_V_1" }
        assertEquals(listOf("BV_V_3", "BV_V_4"), shrunk.entries.filterIsInstance<DiscoverSingleColumnEntry.VerticalGroup>().single().items.map { it.candidate.bvid })
        assertEquals(listOf("BV_V_5"), shrunk.pendingVerticals.map { it.candidate.bvid })

        val two = DiscoverSingleColumnFeedState().append((1..4).map { h(it, 10L) } + (5..8).map { h(it, 999L) } + (9..12).map { h(it, 10L) } + (1..6).map(::v))
        assertValid(two.removeWhere { it.candidate.creatorId == 999L }.entries)
    }
}
