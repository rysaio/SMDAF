package com.smdaf.app.data.recommend

import com.smdaf.app.domain.DiscoverDropReason
import com.smdaf.app.domain.RecommendationCandidate
import com.smdaf.app.domain.VideoStat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiscoverQualityFilterTest {
    private val now = 1_800_000_000L

    private fun cand(
        title: String,
        duration: Long = 240L,
        view: Long = 80_000L,
        like: Long = 4_000L,
        coin: Long = 600L,
        fav: Long = 1_200L,
        ageSec: Long = 200_000L,
        isVertical: Boolean = false,
        isFollowed: Boolean = false,
        isOfficial: Boolean = false,
    ) = RecommendationCandidate(
        bvid = "BV1FILTER001",
        title = title,
        creatorName = "UP",
        creatorId = 7L,
        isOfficialAccount = isOfficial,
        durationSeconds = duration,
        publishedAtEpochSeconds = now - ageSec,
        stat = VideoStat(view = view, like = like, coin = coin, favorite = fav, danmaku = 300L),
        isVertical = isVertical,
        isFollowed = isFollowed,
        hasLikeStat = like > 0L,
        hasSaveStat = coin > 0L || fav > 0L,
    )

    @Test
    fun `allows diverse genres and vertical shorts without hardcoded keyword bias`() {
        val tech = DiscoverQualityFilter.evaluate(cand("Rust 内存模型深度解析"), now)
        val acg = DiscoverQualityFilter.evaluate(cand("【手书】原创动画短片", duration = 35L, isVertical = true), now)
        assertFalse(tech.dropped)
        assertFalse(acg.dropped)
        assertEquals(tech.craftDelta, acg.craftDelta, 0.001f)
    }

    @Test
    fun `drops blank titles ultra short clips and statistically hollow viral videos`() {
        assertEquals(DiscoverDropReason.LOW_EFFORT, DiscoverQualityFilter.evaluate(cand("   "), now).reason)
        assertEquals(DiscoverDropReason.SHORT, DiscoverQualityFilter.evaluate(cand("过短片段", duration = 4L), now).reason)
        assertEquals(
            DiscoverDropReason.LOW_ENGAGEMENT,
            DiscoverQualityFilter.evaluate(cand("空心标题", view = 200_000L, like = 300L, coin = 10L, fav = 20L), now).reason,
        )
        assertFalse(DiscoverQualityFilter.evaluate(cand("已关注低赞", view = 200_000L, like = 300L, coin = 10L, fav = 20L, isFollowed = true), now).dropped)
    }

    @Test
    fun `generic title deduplicator strips only resolution noise without genre bias`() {
        val a = DiscoverDeduplicator.signature("Rust 编译器原理教程 4K60帧 HDR", 10L)
        val b = DiscoverDeduplicator.signature("Rust 编译器原理教程 1080P 完整版", 10L)
        assertTrue(DiscoverDeduplicator.isNearDuplicate(a, b))
    }
}
