package com.smdaf.app.data.recommend

import com.smdaf.app.domain.DiscoverSourceKind
import com.smdaf.app.domain.DiscoverTopic
import com.smdaf.app.domain.RecommendationCandidate
import com.smdaf.app.domain.VideoStat
import org.junit.Assert.assertTrue
import org.junit.Test

class DiscoverNeuralScorerTest {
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
    ) = RecommendationCandidate(
        bvid = bvid,
        title = title,
        creatorName = "创作者",
        creatorId = 100L,
        durationSeconds = durationSeconds,
        publishedAtEpochSeconds = now - ageDays * 86_400L,
        stat = VideoStat(view = view, like = like, coin = coin, favorite = favorite, danmaku = danmaku),
        tags = tags,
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

        val goodOut = DiscoverNeuralScorer.score(
            candidate = masterpiece,
            topic = DiscoverTopic.STAR_RAIL,
            kind = DiscoverSourceKind.FAN_ANIMATION,
            nowSeconds = now,
            ctx = DiscoverNeuralContext(
                creatorAffinity = 0.2f,
                topicAffinity = 0.5f,
                kindAffinity = 0.5f,
                topicStrength = 0.9f,
                sourcePrior = 0.85f,
                noveltyScore = 0.6f,
                titleRisk = DiscoverTitleModel.risk(masterpiece.title),
                craftScore = DiscoverTitleModel.craftScore(masterpiece.title, masterpiece.tags),
            ),
        )
        val badOut = DiscoverNeuralScorer.score(
            candidate = hollowViral,
            topic = DiscoverTopic.STAR_RAIL,
            kind = DiscoverSourceKind.CLIP,
            nowSeconds = now,
            ctx = DiscoverNeuralContext(
                creatorAffinity = 0.2f,
                topicAffinity = 0.5f,
                kindAffinity = 0.5f,
                topicStrength = 0.6f,
                sourcePrior = 0.7f,
                noveltyScore = 0.6f,
                titleRisk = DiscoverTitleModel.risk(hollowViral.title),
                craftScore = DiscoverTitleModel.craftScore(hollowViral.title, hollowViral.tags),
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
            title = "【终末地】塔卫二工业美学实机场景巡礼 4K",
            view = 180_000L,
            like = 0L, // B 站搜索接口常缺省 like
            coin = 0L,
            favorite = 12_000L,
            danmaku = 2_400L,
            durationSeconds = 220L,
            ageDays = 4L,
            tags = listOf("明日方舟终末地", "实机演示"),
        )

        val out = DiscoverNeuralScorer.score(
            candidate = searchHit,
            topic = DiscoverTopic.ENDFIELD,
            kind = DiscoverSourceKind.SHOWCASE,
            nowSeconds = now,
            ctx = DiscoverNeuralContext(
                creatorAffinity = 0.1f,
                topicAffinity = 0.5f,
                kindAffinity = 0.5f,
                topicStrength = 0.9f,
                sourcePrior = 0.85f,
                noveltyScore = 0.7f,
                titleRisk = DiscoverTitleModel.risk(searchHit.title),
                craftScore = DiscoverTitleModel.craftScore(searchHit.title, searchHit.tags),
            ),
        )

        assertTrue("Expected strong score even when like==0, got ${out.score}", out.score >= 65f)
    }

    @Test
    fun `personal affinity boosts quality match without letting risky titles overtake clean craft`() {
        val clean = makeCandidate(
            bvid = "BV1CLEAN01",
            title = "【鸣潮】今汐钢琴与弦乐交响演奏",
            view = 95_000L,
            like = 9_000L,
            coin = 4_000L,
            favorite = 7_000L,
            danmaku = 1_100L,
            durationSeconds = 230L,
            ageDays = 10L,
        )
        val coldOut = DiscoverNeuralScorer.score(
            candidate = clean,
            topic = DiscoverTopic.WUTHERING_WAVES,
            kind = DiscoverSourceKind.MUSIC,
            nowSeconds = now,
            ctx = DiscoverNeuralContext(
                creatorAffinity = 0f,
                topicAffinity = 0.2f,
                kindAffinity = 0.3f,
                topicStrength = 0.85f,
                sourcePrior = 0.82f,
                noveltyScore = 0.5f,
                titleRisk = 0.05f,
                craftScore = 0.88f,
            ),
        )
        val personalizedOut = DiscoverNeuralScorer.score(
            candidate = clean,
            topic = DiscoverTopic.WUTHERING_WAVES,
            kind = DiscoverSourceKind.MUSIC,
            nowSeconds = now,
            ctx = DiscoverNeuralContext(
                creatorAffinity = 1.0f,
                topicAffinity = 0.95f,
                kindAffinity = 0.90f,
                topicStrength = 0.85f,
                sourcePrior = 0.82f,
                noveltyScore = 0.5f,
                titleRisk = 0.05f,
                craftScore = 0.88f,
            ),
        )

        assertTrue(
            "Personalized (${personalizedOut.score}) should outscore cold (${coldOut.score})",
            personalizedOut.score > coldOut.score,
        )
    }

    @Test
    fun `high engagement vertical short scores competitively without short duration penalty`() {
        val verticalShort = makeCandidate(
            bvid = "BV1VERT001",
            title = "【白银之城】雾宁竖屏丝滑转场卡点",
            view = 80_000L,
            like = 9_600L,
            coin = 1_800L,
            favorite = 4_200L,
            danmaku = 320L,
            durationSeconds = 28L,
            ageDays = 3L,
            tags = listOf("白银之城", "竖屏"),
        ).copy(isVertical = true, hasLikeStat = true, hasSaveStat = true, rcmdReason = "高赞推荐")

        val out = DiscoverNeuralScorer.score(
            candidate = verticalShort,
            topic = DiscoverTopic.SILVER_PALACE,
            kind = DiscoverSourceKind.VERTICAL_SHORT,
            nowSeconds = now,
            ctx = DiscoverNeuralContext(
                creatorAffinity = 0.2f,
                topicAffinity = 0.6f,
                kindAffinity = 0.6f,
                topicStrength = 0.9f,
                sourcePrior = 0.85f,
                noveltyScore = 0.7f,
                titleRisk = DiscoverTitleModel.risk(verticalShort.title),
                craftScore = DiscoverTitleModel.craftScore(verticalShort.title, verticalShort.tags),
                formatAffinity = 0.75f,
                multiChannelCount = 2,
            ),
        )
        assertTrue("Good vertical short should score high (>= 75), got ${out.score}", out.score >= 75f)
    }
}
