package com.smdaf.app.data.recommend

import com.smdaf.app.domain.DiscoverFormatBucket
import com.smdaf.app.domain.DiscoverFormatBucket.*
import com.smdaf.app.domain.DiscoverSourceKind
import com.smdaf.app.domain.DiscoverTopic
import com.smdaf.app.domain.RecommendationCandidate
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.tanh

internal data class DiscoverNeuralContext(
    val creatorAffinity: Float,
    val topicAffinity: Float,
    val kindAffinity: Float,
    val topicStrength: Float,
    val sourcePrior: Float,
    val noveltyScore: Float,
    val titleRisk: Float,
    val craftScore: Float,
    val refreshSalt: Int = 0,
    val formatAffinity: Float = 0.5f,
    val multiChannelCount: Int = 1,
)

internal data class DiscoverNeuralOutput(val score: Float, val qualityScore: Float)

/** 分形态端侧打分器：公平评估竖屏/短视频，处理缺失 stat 字段并融合本地偏好与多路共识。 */
internal object DiscoverNeuralScorer {
    fun formatBucket(c: RecommendationCandidate): DiscoverFormatBucket = when {
        c.resolvedIsVertical && c.durationSeconds in 1L..150L -> VERTICAL_SHORT
        c.durationSeconds in 1L..90L -> HORIZ_SHORT
        c.durationSeconds > 600L -> LONG
        else -> STANDARD
    }

    fun score(
        candidate: RecommendationCandidate,
        topic: DiscoverTopic,
        kind: DiscoverSourceKind,
        nowSeconds: Long,
        ctx: DiscoverNeuralContext,
    ): DiscoverNeuralOutput {
        val stat = candidate.stat
        val official = kind == DiscoverSourceKind.OFFICIAL || candidate.isOfficialAccount
        val format = formatBucket(candidate)
        val view = stat.view.coerceAtLeast(0L).toFloat()
        val logView = tanh(ln(view + 1f) / 14f).coerceIn(0f, 1f)
        val hasLike = candidate.hasLikeStat || stat.like > 0L
        val hasSave = candidate.hasSaveStat || stat.favorite > 0L || stat.coin > 0L
        val isShort = format == VERTICAL_SHORT || format == HORIZ_SHORT

        val saveRate = when {
            view > 0f && hasSave -> ((stat.coin * 1.4f + stat.favorite) / (view + 400f) * if (isShort) 24f else if (format == LONG) 14f else 18f).coerceIn(0f, 1f)
            official -> 0.62f
            else -> 0.45f
        }
        val dmRate = if (view > 0f && stat.danmaku > 0L) (stat.danmaku / (view + 300f) * 80f).coerceIn(0f, 1f) else if (official) 0.55f else 0.38f
        val likeRate = when {
            view > 0f && hasLike -> (stat.like / (view + 500f) * if (isShort) 10f else 12f).coerceIn(0f, 1f)
            hasSave -> (0.55f * saveRate + 0.30f * dmRate + 0.15f).coerceIn(0f, 1f)
            official -> 0.60f
            else -> 0.48f
        }
        val rcmdBonus = when {
            candidate.rcmdReason.contains("百万") || candidate.rcmdReason.contains("万点赞") -> 0.24f
            candidate.rcmdReason.contains("高赞") || candidate.rcmdReason.contains("热门") -> 0.18f
            candidate.isFollowed || candidate.rcmdReason.contains("已关注") -> 0.16f
            else -> 0f
        }
        val freshness = if (candidate.publishedAtEpochSeconds <= 0L) 0.48f else {
            val d = (nowSeconds - candidate.publishedAtEpochSeconds).coerceAtLeast(0L) / 86_400f
            (0.62f * exp(-d / 14f) + 0.38f * exp(-d / 180f)).coerceIn(0f, 1f)
        }
        val durFit = durationFit(candidate.durationSeconds, format, kind)
        val clean = (1f - ctx.titleRisk).coerceIn(0f, 1f)
        val engage = if (isShort) 0.50f * likeRate + 0.32f * saveRate + 0.18f * dmRate else 0.42f * saveRate + 0.35f * likeRate + 0.23f * dmRate
        val craft = maxOf(ctx.craftScore.coerceIn(0f, 1f), if (engage > 0.65f && clean > 0.7f) 0.55f + 0.35f * engage else 0f)
        val personal = (0.42f * ctx.creatorAffinity + 0.28f * ctx.topicAffinity + 0.16f * ctx.kindAffinity + 0.14f * ctx.formatAffinity.coerceIn(0f, 1f)) * clean
        val hollow = if ((hasLike || hasSave) && logView > 0.65f && engage < 0.22f) (logView - 0.65f) * (0.22f - engage) * 14f else 0f
        val rawLogit = -2.15f + 1.45f * craft + 1.40f * clean + 1.35f * engage + 0.45f * durFit + 0.52f * freshness +
            0.45f * ctx.topicStrength.coerceIn(0f, 1f) + 0.38f * ctx.sourcePrior.coerceIn(0f, 1f) +
            0.42f * (freshness * logView * (0.4f + 0.6f * craft)) + 0.95f * personal + 0.22f * ctx.noveltyScore.coerceIn(0f, 1f) +
            rcmdBonus + (ctx.multiChannelCount - 1).coerceIn(0, 3) * 0.24f + (if (official) 0.30f else 0f) -
            hollow - (if (!official && candidate.copyright == 2) 0.28f else 0f)
        val prob = 1f / (1f + exp(-(rawLogit * 0.72f).coerceIn(-12f, 12f)))
        val jitter = if (ctx.refreshSalt != 0) explorationJitter(candidate.bvid, ctx.refreshSalt) * 2.0f * clean.coerceAtLeast(0.15f) else 0f
        return DiscoverNeuralOutput(
            score = (prob * 100f + jitter).coerceIn(0f, 100f),
            qualityScore = (craft * 34f + clean * 30f + engage * 26f + durFit * 10f).coerceIn(0f, 100f),
        )
    }

    private fun durationFit(sec: Long, format: DiscoverFormatBucket, kind: DiscoverSourceKind): Float = when {
        sec <= 0L -> 0.72f
        format == VERTICAL_SHORT -> if (sec in 12L..90L) 0.96f else if (sec <= 150L) 0.88f else 0.68f
        format == HORIZ_SHORT -> if (sec in 15L..90L) 0.92f else 0.70f
        format == STANDARD -> { val d = (sec - if (kind == DiscoverSourceKind.OFFICIAL) 150f else 230f) / 260f; exp(-0.5f * d * d).coerceIn(0.65f, 1f) }
        sec <= 1800L -> 0.82f
        sec <= 3600L -> 0.64f
        else -> 0.45f
    }

    private fun explorationJitter(bvid: String, salt: Int): Float {
        var h = bvid.hashCode() xor (salt * 0x9E3779B9.toInt())
        h = (h xor (h ushr 16)) * 0x7FEB352D; h = (h xor (h ushr 15)) * 0x846CA68B.toInt(); h = h xor (h ushr 16)
        return (((h ushr 1) % 10_000) / 5_000f - 1f).coerceIn(-1f, 1f)
    }
}
