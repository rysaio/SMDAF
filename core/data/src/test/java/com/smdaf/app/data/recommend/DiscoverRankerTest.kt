package com.smdaf.app.data.recommend

import com.smdaf.app.domain.RecommendationCandidate
import com.smdaf.app.domain.VideoStat
import org.junit.Assert.assertTrue
import org.junit.Test

class DiscoverRankerTest {
    private val now = 1_800_000_000L

    private fun makeCandidate(
        bvid: String,
        title: String,
        view: Long,
        like: Long,
        coin: Long,
        favorite: Long,
        danmaku: Long = 500L,
        durationSeconds: Long = 210L,
        ageDays: Long = 7L,
        tags: List<String> = emptyList(),
        isVertical: Boolean = false,
    ) = RecommendationCandidate(
        bvid = bvid,
        title = title,
        creatorName = "创作者",
        creatorId = 100L,
        durationSeconds = durationSeconds,
        publishedAtEpochSeconds = now - ageDays * 86_400L,
        stat = VideoStat(view = view, like = like, coin = coin, favorite = favorite, danmaku = danmaku),
        tags = tags,
        isVertical = isVertical,
        hasLikeStat = like > 0L,
        hasSaveStat = coin > 0L || favorite > 0L,
    )

    @Test
    fun `high craft evergreen masterpiece outscores hollow viral clip`() {
        val masterpiece = makeCandidate(
            bvid = "BV1CRAFT001",
            title = "【崩铁/原创同人动画】匹诺康尼交响短片 4K60帧",
            view = 450_000L,
            like = 42_000L,
            coin = 18_000L,
            favorite = 32_000L,
            danmaku = 4_800L,
            durationSeconds = 240L,
            ageDays = 120L,
            tags = listOf("星穹铁道", "同人动画", "交响"),
        )
        val hollowViral = makeCandidate(
            bvid = "BV1HOLLOW01",
            title = "崩铁 剪辑 随便剪的水视频",
            view = 900_000L,
            like = 1_200L,
            coin = 120L,
            favorite = 400L,
            danmaku = 180L,
            durationSeconds = 65L,
            ageDays = 20L,
            tags = listOf("崩铁"),
        )

        val goodOut = DiscoverRanker.score(
            candidate = masterpiece,
            nowSeconds = now,
            signals = DiscoverRankSignals(
                creatorAffinity = 0.2f,
                topicAffinity = 0.5f,
                verticalAffinity = 0f,
                sourceWeight = 1.05f,
                craftDelta = DiscoverQualityFilter.evaluate(masterpiece, now).craftDelta,
            ),
        )
        val badOut = DiscoverRanker.score(
            candidate = hollowViral,
            nowSeconds = now,
            signals = DiscoverRankSignals(
                creatorAffinity = 0.2f,
                topicAffinity = 0.5f,
                verticalAffinity = 0f,
                sourceWeight = 1.0f,
                craftDelta = DiscoverQualityFilter.evaluate(hollowViral, now).craftDelta,
            ),
        )

        assertTrue(
            "Masterpiece (${goodOut.score}) should strongly beat hollow viral (${badOut.score})",
            goodOut.score > badOut.score + 20f,
        )
    }

    @Test
    fun `missing search like field falls back smoothly to favorites and danmaku`() {
        val searchHit = makeCandidate(
            bvid = "BV1SEARCH01",
            title = "【终末地】工业美学实机场景巡礼 4K",
            view = 180_000L,
            like = 0L,
            coin = 0L,
            favorite = 12_000L,
            danmaku = 2_400L,
            durationSeconds = 220L,
            ageDays = 4L,
            tags = listOf("明日方舟终末地", "实机演示"),
        )

        val out = DiscoverRanker.score(
            candidate = searchHit,
            nowSeconds = now,
            signals = DiscoverRankSignals(
                creatorAffinity = 0.1f,
                topicAffinity = 0.3f,
                verticalAffinity = 0f,
                sourceWeight = 1.05f,
                craftDelta = DiscoverQualityFilter.evaluate(searchHit, now).craftDelta,
            ),
        )

        assertTrue("Expected strong score even when like==0, got ${out.score}", out.score >= 65f)
    }

    @Test
    fun `local like boosts and local dislike reduces candidate score`() {
        val clean = makeCandidate(
            bvid = "BV1CLEAN01",
            title = "【鸣潮】钢琴与弦乐交响演奏",
            view = 95_000L,
            like = 9_000L,
            coin = 4_000L,
            favorite = 7_000L,
            danmaku = 1_100L,
            durationSeconds = 230L,
            ageDays = 10L,
        )
        val craft = DiscoverQualityFilter.evaluate(clean, now).craftDelta
        val disliked = DiscoverRanker.score(clean, now, DiscoverRankSignals(-0.8f, -0.7f, 0f, 1.04f, craft))
        val neutral = DiscoverRanker.score(clean, now, DiscoverRankSignals(0f, 0f, 0f, 1.04f, craft))
        val liked = DiscoverRanker.score(clean, now, DiscoverRankSignals(0.9f, 0.8f, 0f, 1.04f, craft))

        assertTrue("Liked (${liked.score}) > Neutral (${neutral.score}) > Disliked (${disliked.score})", liked.score > neutral.score && neutral.score > disliked.score)
    }

    @Test
    fun `high engagement vertical short scores competitively without short duration penalty`() {
        val verticalShort = makeCandidate(
            bvid = "BV1VERT001",
            title = "【白银之城】竖屏丝滑转场卡点",
            view = 80_000L,
            like = 9_600L,
            coin = 1_800L,
            favorite = 4_200L,
            danmaku = 320L,
            durationSeconds = 28L,
            ageDays = 3L,
            tags = listOf("白银之城", "竖屏"),
            isVertical = true,
        )

        val out = DiscoverRanker.score(
            candidate = verticalShort,
            nowSeconds = now,
            signals = DiscoverRankSignals(
                creatorAffinity = 0.2f,
                topicAffinity = 0.5f,
                verticalAffinity = 0.6f,
                sourceWeight = 1.05f,
                craftDelta = DiscoverQualityFilter.evaluate(verticalShort, now).craftDelta,
                multiSourceCount = 2,
            ),
        )
        assertTrue("Good vertical short should score high (>= 75), got ${out.score}", out.score >= 75f)
    }
}
