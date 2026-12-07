package com.smdaf.app.data.recommend

import com.smdaf.app.domain.DiscoverDropReason
import com.smdaf.app.domain.DiscoverSourceKind
import com.smdaf.app.domain.DiscoverTopic
import com.smdaf.app.domain.RecommendationCandidate
import com.smdaf.app.domain.VideoStat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    ) = RecommendationCandidate(
        bvid = "BV1DISCOVER01",
        title = title,
        creatorName = "测试UP",
        creatorId = 7L,
        durationSeconds = duration,
        publishedAtEpochSeconds = publishedAt,
        stat = VideoStat(view = view, like = like, coin = coin, favorite = favorite),
        tags = tags,
    )

    private fun verdict(title: String, kind: DiscoverSourceKind = DiscoverSourceKind.FAN_ANIMATION) =
        DiscoverQualityFilter.evaluate(candidate(title), kind, now)

    @Test
    fun `normal fan animation title passes`() {
        assertFalse(verdict("【崩铁/手书】开拓者的列车日常").dropped)
        assertFalse(verdict("【MMD】星穹铁道 花火 / 极乐净土").dropped)
        assertFalse(verdict("原神 纳塔地图音乐赏析").dropped)
    }

    @Test
    fun `non visual non music content is removed`() {
        assertEquals(
            DiscoverDropReason.CONTENT_MISMATCH,
            verdict("原神 深渊12层满星攻略").reason,
        )
        assertEquals(
            DiscoverDropReason.CONTENT_MISMATCH,
            verdict("崩铁 2.7版本剧情梳理").reason,
        )
        assertEquals(
            DiscoverDropReason.CONTENT_MISMATCH,
            verdict("原神 动画解析：芙宁娜的角色弧光").reason,
        )
    }

    @Test
    fun `marketing and account selling titles are removed`() {
        assertEquals(DiscoverDropReason.SPAM, verdict("绝区零内部号，低价出，私信加微信").reason)
        assertEquals(DiscoverDropReason.SPAM, verdict("崩铁初始号自抽号，十元一个").reason)
        assertEquals(DiscoverDropReason.SPAM, verdict("原神外挂脚本，稳定不封，免费试用").reason)
        assertEquals(DiscoverDropReason.SPAM, verdict("鸣潮代肝代练，价格美丽").reason)
    }

    @Test
    fun `aggressive anti and harassment titles are removed`() {
        assertEquals(DiscoverDropReason.ATTACK, verdict("原批别急，原神就是垃圾游戏").reason)
        assertEquals(DiscoverDropReason.ATTACK, verdict("米孝子快来看，米哈游又赢了").reason)
        assertEquals(DiscoverDropReason.ATTACK, verdict("挂一个原神区的抄袭狗，大家避雷").reason)
        assertEquals(DiscoverDropReason.ATTACK, verdict("开盒这个崩铁UP，看看他长什么样").reason)
    }

    @Test
    fun `clickbait and anti-fandom phrasing is removed`() {
        assertEquals(
            DiscoverDropReason.CLICKBAIT,
            verdict("震惊！原神官方竟然偷偷改概率，99%的人不知道").reason,
        )
        assertEquals(
            DiscoverDropReason.CLICKBAIT,
            verdict("家人们谁懂啊，崩铁这个角色也太逆天了").reason,
        )
        assertEquals(
            DiscoverDropReason.CLICKBAIT,
            verdict("全网首发！星穹铁道新角色爆料，删前速看").reason,
        )
    }

    @Test
    fun `short clips are removed but official short pv is allowed`() {
        val short = DiscoverQualityFilter.evaluate(candidate("原神 同人动画", duration = 30L), DiscoverSourceKind.FAN_ANIMATION, now)
        assertTrue(short.dropped)
        assertEquals(DiscoverDropReason.SHORT, short.reason)

        val official = DiscoverQualityFilter.evaluate(
            candidate("《原神》角色演示-「哥伦比娅：半醒之梦」", duration = 45L),
            DiscoverSourceKind.OFFICIAL,
            now,
        )
        assertFalse(official.dropped)
    }

    @Test
    fun `low engagement viral video is removed after the freshness window`() {
        val low = candidate(
            title = "原神 纳塔地图音乐赏析",
            view = 500_000L,
            like = 500L,
            coin = 50L,
            favorite = 100L,
            publishedAt = now - 30L * 86_400L,
        )
        val result = DiscoverQualityFilter.evaluate(low, DiscoverSourceKind.CLIP, now)
        assertTrue(result.dropped)
        assertEquals(DiscoverDropReason.LOW_ENGAGEMENT, result.reason)
    }

    @Test
    fun `topic matcher accepts game terms from title or tags`() {
        assertTrue(
            DiscoverQualityFilter.matchesTopic(
                candidate("角色演示逐帧赏析", tags = listOf("流萤", "星穹铁道")),
                DiscoverTopic.STAR_RAIL,
            ),
        )
        assertTrue(
            DiscoverQualityFilter.matchesTopic(
                candidate("雨夜都市漫步", tags = listOf("异环")),
                DiscoverTopic.NTE,
            ),
        )
        assertFalse(
            DiscoverQualityFilter.matchesTopic(
                candidate("开放世界游戏横评"),
                DiscoverTopic.ZZZ,
            ),
        )
        assertTrue(
            DiscoverQualityFilter.matchesTopic(
                candidate("《明日方舟：终末地》塔卫二实机巡礼", tags = listOf("佩丽卡")),
                DiscoverTopic.ENDFIELD,
            ),
        )
    }

    @Test
    fun `showcase aesthetics pass quality gate across six games`() {
        assertFalse(verdict("【绝区零】星见雅无伤动作美学实机演出", DiscoverSourceKind.SHOWCASE).dropped)
        assertFalse(verdict("【鸣潮】今汐无伤战斗演出 4K60帧", DiscoverSourceKind.SHOWCASE).dropped)
        assertFalse(verdict("【终末地】塔卫二工业美学实机场景巡礼", DiscoverSourceKind.SHOWCASE).dropped)
        assertFalse(verdict("【异环】海特洛市雨夜实机漫游", DiscoverSourceKind.SHOWCASE).dropped)
        assertFalse(verdict("【原神】尘歌壶中式园林延时建筑美学", DiscoverSourceKind.SHOWCASE).dropped)
    }

    @Test
    fun `dual head title model scores clean craft low risk and clickbait high risk`() {
        val officialRisk = DiscoverTitleModel.risk("《原神》角色演示-「芙宁娜」")
        val endfieldRisk = DiscoverTitleModel.risk("《明日方舟：终末地》实机演示：塔卫二开拓")
        val baitRisk = DiscoverTitleModel.risk("震惊！！官方竟然偷偷改概率，删前速看！！")

        assertTrue("Expected low official risk, was $officialRisk", officialRisk < 0.15f)
        assertTrue("Expected low endfield risk, was $endfieldRisk", endfieldRisk < 0.15f)
        assertTrue("Expected high clickbait risk, was $baitRisk", baitRisk > 0.70f)

        val highCraft = DiscoverTitleModel.craftScore("【崩铁/同人动画】交响演奏 4K60帧 原创短片", listOf("手书", "原创动画"))
        val lowCraft = DiscoverTitleModel.craftScore("随便剪的录屏切片水视频", emptyList())
        assertTrue("Expected high craft > low craft ($highCraft vs $lowCraft)", highCraft > lowCraft + 0.45f)
    }

    @Test
    fun `deduplicator detects 4k reupload and near duplicate variants`() {
        val original = DiscoverDeduplicator.signature("《原神》角色演示-「芙宁娜：世界皆舞台」", creatorId = 401742377L)
        val reupload = DiscoverDeduplicator.signature("【4K60帧 HDR】原神 角色演示 芙宁娜 世界皆舞台 纯享版", creatorId = 999L)
        val unrelated = DiscoverDeduplicator.signature("【鸣潮/手书】守岸人的星空回响", creatorId = 888L)

        assertTrue(DiscoverDeduplicator.isNearDuplicate(reupload, original))
        assertFalse(DiscoverDeduplicator.isNearDuplicate(unrelated, original))
    }
}
