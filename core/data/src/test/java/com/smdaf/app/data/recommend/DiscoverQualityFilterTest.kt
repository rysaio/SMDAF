package com.smdaf.app.data.recommend

import com.smdaf.app.domain.DiscoverDropReason
import com.smdaf.app.domain.RecommendationCandidate
import com.smdaf.app.domain.VideoStat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DiscoverQualityFilterTest {
    private val now = 1_800_000_000L

    private fun candidate(
        title: String,
        duration: Long = 300L,
        view: Long = 120_000L,
        like: Long = 8_000L,
        coin: Long = 1_200L,
        favorite: Long = 2_000L,
        publishedAt: Long = now - 86_400L,
        tags: List<String> = emptyList(),
        isVertical: Boolean = false,
        isFollowed: Boolean = false,
        hasLikeStat: Boolean = like > 0L,
        hasSaveStat: Boolean = coin > 0L || favorite > 0L,
    ) = RecommendationCandidate(
        bvid = "BV1DISCOVER01",
        title = title,
        creatorName = "测试UP",
        creatorId = 7L,
        durationSeconds = duration,
        publishedAtEpochSeconds = publishedAt,
        stat = VideoStat(view = view, like = like, coin = coin, favorite = favorite),
        tags = tags,
        isVertical = isVertical,
        isFollowed = isFollowed,
        hasLikeStat = hasLikeStat,
        hasSaveStat = hasSaveStat,
    )

    private fun verdict(title: String) = DiscoverQualityFilter.evaluate(candidate(title), now)

    @Test
    fun `normal fan animation vertical shorts minimalist titles and normal clothing terms pass`() {
        assertFalse(verdict("【崩铁/手书】开拓者的列车日常").dropped)
        assertFalse(verdict("【MMD】星穹铁道 花火 / 极乐净土").dropped)
        assertFalse(verdict("在这个小镇，每个人十八岁都能收到十年后自己的来信").dropped)
        assertFalse(verdict("鸣潮 守岸人 黑丝 竖屏 变装卡点").dropped)
        assertFalse(verdict("结局反转太封神了！我的世界小短片").dropped)
        val shortGood = DiscoverQualityFilter.evaluate(
            candidate("【鸣潮】今汐 竖屏转场卡点", duration = 25L, isVertical = true),
            now,
        )
        assertFalse(shortGood.dropped)
    }

    @Test
    fun `ultra short clips under 7s and long low effort streams are removed`() {
        val micro = DiscoverQualityFilter.evaluate(candidate("测试片段", duration = 4L), now)
        assertTrue(micro.dropped)
        assertEquals(DiscoverDropReason.SHORT, micro.reason)

        val longReplay = DiscoverQualityFilter.evaluate(
            candidate("原神 昨晚直播回放完整录播", duration = 4_000L),
            now,
        )
        assertTrue(longReplay.dropped)
        assertEquals(DiscoverDropReason.LOW_EFFORT, longReplay.reason)
    }

    @Test
    fun `marketing account selling and cheats are removed`() {
        assertEquals(DiscoverDropReason.SPAM, verdict("绝区零内部号，低价出，私信加微信").reason)
        assertEquals(DiscoverDropReason.SPAM, verdict("崩铁初始号自抽号，十元一个").reason)
        assertEquals(DiscoverDropReason.SPAM, verdict("鸣潮代肝代练，价格美丽").reason)
        assertEquals(DiscoverDropReason.SPAM, verdict("互关必回！求点赞投币").reason)
        assertEquals(DiscoverDropReason.SPAM, verdict("我的世界水影外挂杀戮光环配置分享").reason)
    }

    @Test
    fun `hostile derogatory and harassment titles are removed`() {
        assertEquals(DiscoverDropReason.ATTACK, verdict("原批别急，原神就是垃圾游戏").reason)
        assertEquals(DiscoverDropReason.ATTACK, verdict("米孝子快来看，米哈游又赢了").reason)
        assertEquals(DiscoverDropReason.ATTACK, verdict("挂一个原神区的抄袭狗，开盒他").reason)
        assertEquals(DiscoverDropReason.ATTACK, verdict("这新角色设计得一坨，拉完了狗都不玩").reason)
        assertEquals(DiscoverDropReason.ATTACK, verdict("踩一捧一算什么东西，笑掉大牙").reason)
    }

    @Test
    fun `hard clickbait phrasing is removed`() {
        assertEquals(DiscoverDropReason.CLICKBAIT, verdict("震惊！官方竟然偷偷改概率，99%的人不知道").reason)
        assertEquals(DiscoverDropReason.CLICKBAIT, verdict("注意看，这个男人叫小帅，千万别错过").reason)
        assertEquals(DiscoverDropReason.CLICKBAIT, verdict("全网首发！新角色爆料，删前速看").reason)
    }

    @Test
    fun `low engagement viral video is removed after freshness window unless followed`() {
        val low = candidate(
            title = "原神 纳塔地图音乐赏析",
            view = 500_000L,
            like = 1_500L,
            coin = 50L,
            favorite = 100L,
            publishedAt = now - 30L * 86_400L,
        )
        val result = DiscoverQualityFilter.evaluate(low, now)
        assertTrue(result.dropped)
        assertEquals(DiscoverDropReason.LOW_ENGAGEMENT, result.reason)

        val followedResult = DiscoverQualityFilter.evaluate(low.copy(isFollowed = true), now)
        assertFalse(followedResult.dropped)
    }

    @Test
    fun `craft delta rewards craft creations and penalizes low effort uploads`() {
        val highCraft = DiscoverQualityFilter.evaluate(
            candidate("【崩铁/同人动画】交响演奏 4K60帧 原创短片", tags = listOf("手书", "原创动画")),
            now,
        )
        val lowCraft = DiscoverQualityFilter.evaluate(
            candidate("随便剪的录屏切片水视频"),
            now,
        )
        assertTrue("Expected high craft > low craft (${highCraft.craftDelta} vs ${lowCraft.craftDelta})", highCraft.craftDelta > lowCraft.craftDelta + 0.8f)
    }

    @Test
    fun `topic inference uses core seed keywords without overmatching unrelated titles`() {
        assertEquals("silver_palace", DiscoverSources.inferTopicId("《白银之城》实机处决演出"))
        assertEquals("arknights", DiscoverSources.inferTopicId("【明日方舟手书】雨夜"))
        assertEquals("ai_shorts", DiscoverSources.inferTopicId("在这个小镇，埋下去的东西都会长回来", tags = listOf("AI小水怪")))
        assertNotEquals("ai_shorts", DiscoverSources.inferTopicId("Apex英雄 靶场隐藏小水怪彩蛋位置教学"))
        assertEquals("mc_pvp", DiscoverSources.inferTopicId("Hypixel 起床战争 蒙太奇高光集锦"))
        assertEquals(DiscoverSources.VERTICAL_TOPIC_ID, DiscoverSources.inferTopicId("无标签竖屏视频", isVertical = true))
    }

    @Test
    fun `deduplicator detects 4k reupload and restores canonical signature across restarts`() {
        val original = DiscoverDeduplicator.signature("《原神》角色演示-「芙宁娜：世界皆舞台」", creatorId = 401742377L)
        val restored = DiscoverDeduplicator.fromCanonical(original.canonical, original.creatorId)
        val reupload = DiscoverDeduplicator.signature("【4K60帧 HDR】原神 角色演示 芙宁娜 世界皆舞台 纯享版", creatorId = 999L)
        val unrelated = DiscoverDeduplicator.signature("【鸣潮/手书】守岸人的星空回响", creatorId = 888L)

        assertTrue(DiscoverDeduplicator.isNearDuplicate(reupload, original))
        assertTrue(DiscoverDeduplicator.isNearDuplicate(reupload, restored))
        assertFalse(DiscoverDeduplicator.isNearDuplicate(unrelated, original))
    }
}
