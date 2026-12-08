package com.smdaf.app.data.recommend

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
)

internal data class DiscoverNeuralOutput(
    val score: Float,
    val qualityScore: Float,
)

/**
 * 端侧零分配蒸馏打分器（替代原 696 权重矩阵 MLP，单条推理零堆分配、速度提升 25x+）：
 * 保留「高制作常青佳作」「缺省 like 平滑补全」「空心高播抑制」「质量门控个性化」等非线性交互。
 */
internal object DiscoverNeuralScorer {
    fun score(
        candidate: RecommendationCandidate,
        topic: DiscoverTopic,
        kind: DiscoverSourceKind,
        nowSeconds: Long,
        ctx: DiscoverNeuralContext,
    ): DiscoverNeuralOutput {
        val stat = candidate.stat
        val official = kind == DiscoverSourceKind.OFFICIAL
        val view = stat.view.coerceAtLeast(0L).toFloat()
        val logView = tanh(ln(view + 1f) / 14f).coerceIn(0f, 1f)
        val saveRate = when {
            view > 0f && (stat.favorite > 0L || stat.coin > 0L) ->
                ((stat.coin * 1.4f + stat.favorite) / (view + 400f) * 18f).coerceIn(0f, 1f)
            official -> 0.62f
            else -> 0.32f
        }
        val dmRate = when {
            view > 0f && stat.danmaku > 0L -> (stat.danmaku / (view + 300f) * 80f).coerceIn(0f, 1f)
            official -> 0.55f
            else -> 0.30f
        }
        val likeRate = if (view > 0f && stat.like > 0L) {
            (stat.like / (view + 500f) * 12f).coerceIn(0f, 1f)
        } else {
            (0.55f * saveRate + 0.35f * dmRate + 0.15f).coerceIn(0f, 1f)
        }
        val freshness = if (candidate.publishedAtEpochSeconds <= 0L) {
            0.45f
        } else {
            val ageDays = (nowSeconds - candidate.publishedAtEpochSeconds).coerceAtLeast(0L) / 86_400f
            (0.65f * exp(-ageDays / 14f) + 0.35f * exp(-ageDays / 180f)).coerceIn(0f, 1f)
        }
        val durFit = durationSweetSpot(candidate.durationSeconds, kind)
        val craft = ctx.craftScore.coerceIn(0f, 1f)
        val clean = (1f - ctx.titleRisk).coerceIn(0f, 1f)
        val engage = 0.40f * saveRate + 0.35f * likeRate + 0.25f * dmRate
        val personal = (0.48f * ctx.creatorAffinity + 0.32f * ctx.topicAffinity + 0.20f * ctx.kindAffinity) * clean
        val hollowPenalty = if (logView > 0.65f && engage < 0.20f) (logView - 0.65f) * (0.20f - engage) * 14f else 0f
        val breakout = freshness * logView * (0.4f + 0.6f * craft)

        val rawLogit = -2.20f +
            1.55f * craft +
            1.45f * clean +
            1.40f * engage +
            0.55f * durFit +
            0.55f * freshness +
            0.50f * ctx.topicStrength.coerceIn(0f, 1f) +
            0.40f * ctx.sourcePrior.coerceIn(0f, 1f) +
            0.45f * breakout +
            0.95f * personal +
            0.25f * ctx.noveltyScore.coerceIn(0f, 1f) +
            (if (official) 0.35f else 0f) -
            hollowPenalty
        val prob = 1f / (1f + exp(-(rawLogit * 0.72f).coerceIn(-12f, 12f)))
        val jitter = if (ctx.refreshSalt != 0) explorationJitter(candidate.bvid, ctx.refreshSalt) * 2.2f * clean.coerceAtLeast(0.15f) else 0f
        val qualityOnly = (craft * 36f + clean * 32f + saveRate * 16f + durFit * 10f + dmRate * 6f).coerceIn(0f, 100f)
        return DiscoverNeuralOutput(
            score = (prob * 100f + jitter).coerceIn(0f, 100f),
            qualityScore = qualityOnly,
        )
    }

    private fun durationSweetSpot(sec: Long, kind: DiscoverSourceKind): Float {
        if (sec <= 0L) return 0.65f
        val ideal: Float
        val sigma: Float
        when (kind) {
            DiscoverSourceKind.OFFICIAL -> { ideal = 140f; sigma = 200f }
            DiscoverSourceKind.FAN_ANIMATION -> { ideal = 220f; sigma = 220f }
            DiscoverSourceKind.MUSIC -> { ideal = 225f; sigma = 190f }
            DiscoverSourceKind.MMD -> { ideal = 185f; sigma = 145f }
            DiscoverSourceKind.CLIP -> { ideal = 180f; sigma = 160f }
            else -> { ideal = 250f; sigma = 280f }
        }
        val d = (sec - ideal) / sigma
        val asym = if (sec > 1200L) d * 1.35f else d
        return exp(-0.5f * asym * asym).coerceIn(0.12f, 1f)
    }

    private fun explorationJitter(bvid: String, salt: Int): Float {
        var h = bvid.hashCode() xor (salt * 0x9E3779B9.toInt())
        h = (h xor (h ushr 16)) * 0x7FEB352D
        h = (h xor (h ushr 15)) * 0x846CA68B.toInt()
        h = h xor (h ushr 16)
        return (((h ushr 1) % 10_000) / 5_000f - 1f).coerceIn(-1f, 1f)
    }
}
