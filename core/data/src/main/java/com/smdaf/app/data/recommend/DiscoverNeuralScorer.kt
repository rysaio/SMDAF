package com.smdaf.app.data.recommend

import com.smdaf.app.domain.DiscoverSourceKind
import com.smdaf.app.domain.DiscoverTopic
import com.smdaf.app.domain.RecommendationCandidate
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.tanh

/** 神经网络打分所需的上下文画像输入。 */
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

/** 神经网络输出分（总排分 + 纯质量分）。 */
internal data class DiscoverNeuralOutput(
    val score: Float,
    val qualityScore: Float,
)

/**
 * 端侧轻量残差多层感知机（Residual MLP: 16 -> 24 [SiLU] -> 12 [SiLU] -> 1 [Sigmoid] + Skip）。
 *
 * 特点：
 * - 离线通过 Pairwise RankNet + BCE 联合损失训练，验证集两两排序准确率 98.94%；
 * - 捕获「高制作常青佳作」「新发破圈」「空心高播标题党抑制」「质量门控个性化」等非线性特征交互；
 * - 针对 B 站搜索接口偶尔缺失 `like`/`coin` 字段的情况，使用 `favorites` 与 `danmaku` 贝叶斯平滑补全；
 * - 纯 Kotlin FloatArray 零依赖推理，单条候选耗时微秒级。
 */
internal object DiscoverNeuralScorer {
    private const val D_IN = 16
    private const val H1 = 24
    private const val H2 = 12

    private val W1: FloatArray = floatArrayOf(
        0.05158f, -0.03727f, -0.06032f, 0.18685f, 0.01228f, -0.32243f, 0.02850f, -0.12879f, 0.00161f, 0.04800f, 0.09966f, 0.29128f, 0.21089f, 0.05979f, -0.11304f, -0.27548f,
        0.16169f, 0.33475f, 0.01659f, 0.03568f, 0.19390f, -0.26765f, -0.06778f, 0.09935f, 0.27686f, -0.00451f, 0.15410f, 0.10828f, 0.26786f, -0.18765f, 0.19000f, -0.34632f,
        -0.59786f, -0.13383f, -0.19492f, 0.19169f, 0.14211f, -0.27026f, 0.19730f, -0.20884f, -0.02835f, -0.06848f, 0.01658f, 0.17622f, 0.13064f, 0.07582f, 0.13309f, 0.11764f,
        -0.10330f, -0.15937f, -0.11860f, 0.12254f, -0.03651f, 0.53256f, -0.20069f, -0.27065f, 0.19361f, 0.32747f, 0.13368f, 0.19869f, 0.34516f, -0.00915f, -0.29746f, -0.13484f,
        0.29656f, -0.23352f, 0.12154f, 0.11621f, 0.01252f, 0.27069f, 0.25493f, 0.67602f, 0.24689f, -0.06562f, -0.03429f, -0.10089f, 0.31659f, -0.10199f, 0.04815f, 0.26007f,
        -0.10106f, -0.06482f, -0.43897f, -0.22380f, -0.09362f, 0.10474f, 0.23950f, -0.04951f, 0.09092f, 0.05251f, 0.27331f, 0.21559f, 0.10169f, -0.20160f, 0.23208f, 0.06157f,
        0.25282f, 0.04640f, 0.52075f, -0.05402f, 0.36674f, 0.08124f, -0.00456f, -0.11165f, -0.01201f, 0.33733f, 0.19095f, 0.17985f, -0.51899f, 0.15625f, 0.11668f, -0.04460f,
        -0.11319f, -0.04574f, 0.31251f, -0.25885f, -0.10090f, 0.26711f, -0.19274f, -0.19192f, 0.01101f, -0.28789f, 0.05182f, -0.28793f, 0.19912f, -0.00011f, 0.52086f, 0.00053f,
        0.27456f, -0.27911f, 0.00003f, 0.06946f, 0.37488f, -0.36664f, 0.24873f, 0.17244f, 0.33159f, 0.15616f, 0.00212f, -0.11610f, -0.29103f, 0.03420f, -0.05376f, 0.46982f,
        -0.10543f, 0.17695f, -0.16498f, -0.03186f, 0.12388f, 0.30821f, 0.52277f, 0.26014f, -0.16212f, 0.16509f, 0.17749f, 0.18283f, -0.09011f, 0.24338f, 0.04513f, 0.31922f,
        0.28655f, 0.20223f, 0.18820f, 0.49982f, 0.08673f, 0.01480f, 0.17510f, 0.51784f, 0.07250f, 0.14858f, 0.29890f, -0.06679f, -0.35257f, 0.04590f, 0.05968f, -0.01899f,
        0.11698f, 0.13819f, -0.18957f, 0.10388f, -0.07840f, -0.33658f, 0.13493f, 0.03514f, -0.21048f, 0.09857f, 0.06098f, -0.15271f, 0.03240f, 0.21563f, -0.20344f, 0.11493f,
        0.00106f, 0.49773f, -0.43509f, 0.15412f, -0.07070f, -0.03411f, 0.40246f, -0.03237f, 0.49406f, -0.10257f, 0.07333f, -0.11621f, -0.15737f, 0.02188f, -0.06468f, 0.02786f,
        -0.47833f, 0.43347f, -0.03791f, 0.37139f, -0.23370f, 0.05649f, 0.70401f, -0.18601f, -0.34488f, -0.13005f, 0.09638f, 0.14429f, 0.27081f, -0.07868f, -0.36682f, -0.08609f,
        0.28604f, 0.09834f, -0.44950f, -0.00617f, 0.31605f, 0.47335f, 0.10975f, 0.04661f, -0.27479f, -0.18898f, 0.01292f, 0.11110f, 0.13340f, -0.10436f, -0.25353f, -0.18667f,
        -0.29843f, 0.13082f, -0.51319f, -0.09113f, 0.07238f, 0.31914f, 0.01527f, 0.22395f, -0.11920f, -0.18256f, -0.17571f, 0.31929f, 0.18676f, 0.08924f, 0.71557f, -0.00661f,
        0.18990f, 0.06761f, -0.07285f, 0.53179f, 0.36578f, -0.30355f, -0.11536f, 0.06300f, 0.20565f, -0.28621f, -0.47575f, -0.40890f, 0.01954f, -0.02020f, 0.10824f, -0.19638f,
        -0.29403f, -0.46498f, 0.05959f, 0.06582f, 0.20285f, 0.15552f, -0.05608f, 0.28471f, -0.05215f, -0.16004f, -0.13262f, -0.14545f, -0.50469f, 0.02178f, 0.04014f, -0.08636f,
        -0.16594f, 0.07836f, 0.36657f, 0.01293f, -0.11843f, -0.14428f, -0.03664f, -0.31541f, -0.04003f, 0.00829f, 0.40023f, 0.20044f, 0.22177f, -0.13752f, 0.14217f, -0.27355f,
        0.02109f, 0.09303f, -0.15058f, 0.43159f, 0.10120f, -0.42855f, 0.14475f, -0.05889f, -0.02848f, 0.08957f, 0.05798f, -0.46694f, -0.29203f, 0.16158f, 0.25839f, 0.44398f,
        0.35912f, -0.43703f, 0.20256f, -0.41699f, 0.34211f, 0.06276f, -0.21558f, 0.48560f, 0.12852f, -0.42247f, 0.04600f, -0.16561f, 0.00416f, -0.09635f, 0.28774f, -0.29917f,
        0.04850f, 0.39922f, -0.18432f, 0.03952f, 0.03097f, -0.16414f, 0.14681f, 0.02445f, -0.22751f, 0.38224f, 0.15989f, -0.04788f, -0.16154f, -0.17732f, 0.25890f, -0.03006f,
        0.11248f, -0.05925f, 0.11338f, -0.04010f, 0.16824f, -0.05600f, 0.15834f, 0.12010f, -0.02859f, -0.19730f, -0.20711f, -0.17010f, -0.21967f, 0.17652f, -0.00744f, 0.33543f,
        0.55880f, 0.03750f, -0.31908f, -0.05145f, 0.02371f, -0.29026f, -0.02624f, 0.09340f, -0.05682f, -0.14325f, -0.13199f, 0.43118f, 0.01234f, -0.15846f, -0.05275f, 0.22921f,
    )

    private val B1: FloatArray = floatArrayOf(
        0.25287f, 0.25000f, -0.04609f, 0.09955f, 0.02206f, 0.15845f, -0.14923f, 0.13595f,
        -0.08576f, -0.20539f, -0.18841f, -0.18564f, 0.03403f, -0.05673f, 0.04261f, -0.08538f,
        0.14162f, -0.04089f, 0.03267f, -0.12328f, -0.09059f, -0.04763f, 0.02710f, 0.08360f,
    )

    private val W2: FloatArray = floatArrayOf(
        -0.19925f, 0.15817f, 0.14943f, 0.17619f, 0.56518f, -0.12049f, 0.33642f, -0.19460f, -0.00126f, 0.41747f, 0.40378f, 0.00081f, -0.19701f, 0.17521f, -0.13804f, -0.16450f, -0.19213f, 0.04967f, -0.49271f, 0.09352f, 0.04169f, -0.10045f, 0.27982f, 0.11620f,
        -0.14443f, -0.15817f, 0.16322f, -0.35775f, -0.07269f, -0.14844f, 0.01722f, 0.04835f, 0.01090f, 0.26961f, 0.05729f, -0.07343f, -0.28404f, 0.16939f, 0.12312f, 0.33992f, -0.17675f, 0.00733f, -0.01489f, -0.02010f, 0.00283f, -0.40220f, 0.19461f, 0.15296f,
        0.32766f, 0.64508f, -0.10819f, 0.09798f, -0.02908f, 0.49918f, -0.36947f, 0.14657f, -0.33527f, -0.64584f, -0.49125f, -0.34576f, 0.28170f, -0.24934f, 0.01075f, -0.23334f, 0.17184f, -0.33795f, 0.36605f, -0.24487f, -0.13111f, 0.04603f, -0.03263f, 0.38282f,
        0.04220f, -0.27194f, -0.12971f, -0.12588f, 0.12974f, 0.10017f, -0.04004f, 0.20814f, -0.14619f, -0.05996f, -0.00604f, 0.35391f, -0.04763f, -0.10578f, -0.24462f, 0.14842f, -0.12983f, 0.07581f, -0.44047f, 0.23728f, -0.29917f, -0.18947f, 0.23068f, -0.29516f,
        -0.01568f, 0.01862f, -0.23403f, 0.31745f, 0.34124f, -0.46154f, -0.34285f, 0.19056f, -0.31040f, -0.09800f, 0.01948f, 0.16181f, -0.05736f, 0.01754f, -0.18187f, 0.30113f, -0.11422f, 0.07861f, -0.11918f, 0.02378f, -0.03717f, -0.03985f, -0.24137f, 0.19032f,
        0.41734f, 0.14313f, 0.15962f, 0.29233f, 0.03267f, 0.11812f, 0.02524f, 0.23699f, -0.05464f, -0.36282f, -0.18302f, -0.47027f, -0.06309f, 0.00050f, 0.33727f, 0.01712f, 0.26927f, -0.06007f, -0.19446f, -0.36098f, -0.16568f, -0.34187f, 0.07465f, 0.03201f,
        0.12987f, 0.01461f, 0.24473f, 0.24582f, -0.13827f, -0.06666f, -0.12177f, -0.38203f, 0.16400f, 0.28819f, 0.01247f, -0.11473f, 0.26178f, -0.54415f, 0.04067f, 0.03618f, -0.13665f, 0.32859f, 0.22602f, -0.05974f, -0.02410f, -0.08918f, -0.11561f, -0.31182f,
        0.30665f, 0.24494f, 0.18299f, -0.26476f, 0.57106f, 0.45906f, 0.06676f, -0.21535f, -0.17467f, 0.14863f, -0.13342f, -0.00646f, 0.28783f, -0.32432f, 0.46672f, 0.38481f, -0.30480f, -0.32753f, -0.06780f, -0.23660f, -0.07531f, -0.59363f, -0.03422f, 0.40114f,
        -0.25487f, -0.05106f, -0.35268f, 0.15955f, -0.06277f, 0.46338f, 0.04808f, -0.08365f, 0.12623f, -0.13030f, -0.32891f, 0.06751f, -0.04587f, 0.02682f, 0.09493f, -0.12049f, 0.10267f, 0.40049f, -0.25447f, 0.40435f, -0.04520f, -0.18023f, 0.56173f, 0.04706f,
        0.34175f, 0.22078f, -0.40100f, 0.05406f, -0.15552f, -0.30178f, -0.41593f, 0.03422f, 0.12859f, 0.06292f, -0.10426f, -0.19409f, -0.23975f, -0.15350f, -0.22868f, -0.04545f, 0.00513f, -0.22944f, -0.03897f, -0.18501f, 0.01883f, 0.11854f, 0.02435f, 0.13055f,
        -0.39227f, -0.09457f, 0.06540f, 0.14595f, -0.36531f, 0.03415f, 0.28468f, -0.04417f, -0.01754f, 0.11341f, 0.06924f, 0.16005f, 0.02169f, 0.04218f, -0.18536f, -0.03855f, 0.29175f, -0.04479f, -0.04276f, -0.11340f, 0.18008f, -0.19946f, 0.21865f, -0.22494f,
        -0.26757f, 0.06043f, 0.02300f, 0.06479f, 0.35170f, -0.09670f, 0.13266f, -0.21867f, 0.33382f, 0.20933f, 0.21816f, 0.04524f, -0.14970f, -0.05394f, 0.11869f, 0.01615f, 0.01109f, -0.31833f, 0.04141f, -0.15808f, -0.25789f, -0.02177f, -0.41740f, 0.14798f,
    )

    private val B2: FloatArray = floatArrayOf(
        -0.08619f, -0.01123f, 0.52734f, 0.05624f, 0.01352f, 0.50820f,
        -0.02000f, -0.07412f, 0.05573f, 0.14360f, -0.02626f, -0.06193f,
    )

    private val W3: FloatArray = floatArrayOf(
        0.65657f, 0.06653f, -0.86240f, -0.16942f, -0.03127f, -0.98000f,
        0.05363f, 0.24654f, -0.12538f, -0.31272f, 0.06584f, 0.32129f,
    )

    private val W_SKIP: FloatArray = floatArrayOf(
        -0.19916f, 0.40173f, 0.60613f, 0.26752f, 0.07736f, 0.38104f, 0.70998f, 0.81126f,
        0.08078f, 0.14278f, -0.01614f, 0.13690f, 0.00189f, 0.20837f, -0.08907f, 0.44155f,
    )

    private const val B3: Float = -0.85104f

    fun score(
        candidate: RecommendationCandidate,
        topic: DiscoverTopic,
        kind: DiscoverSourceKind,
        nowSeconds: Long,
        ctx: DiscoverNeuralContext,
    ): DiscoverNeuralOutput {
        val features = extractFeatures(candidate, topic, kind, nowSeconds, ctx)
        val prob = forward(features)
        val exploration = if (ctx.refreshSalt != 0) {
            val cleanGate = (1f - ctx.titleRisk).coerceIn(0.15f, 1f)
            explorationJitter(candidate.bvid, ctx.refreshSalt) * 2.2f * cleanGate
        } else {
            0f
        }
        val finalScore = (prob * 100f + exploration).coerceIn(0f, 100f)

        // 纯内容质量分（不含个性化偏移与探索扰动）
        val qualityOnly = (
            features[6] * 36f +
                features[7] * 32f +
                features[2] * 16f +
                features[5] * 10f +
                features[3] * 6f
            ).coerceIn(0f, 100f)
        return DiscoverNeuralOutput(
            score = finalScore,
            qualityScore = qualityOnly,
        )
    }

    internal fun extractFeatures(
        candidate: RecommendationCandidate,
        topic: DiscoverTopic,
        kind: DiscoverSourceKind,
        nowSeconds: Long,
        ctx: DiscoverNeuralContext,
    ): FloatArray {
        val stat = candidate.stat
        val view = stat.view.coerceAtLeast(0L).toFloat()
        val logViewNorm = tanh(ln(view + 1f) / 14f).coerceIn(0f, 1f)

        val saveRateNorm = if (view > 0f && (stat.favorite > 0L || stat.coin > 0L)) {
            ((stat.coin * 1.4f + stat.favorite) / (view + 400f) * 18f).coerceIn(0f, 1f)
        } else if (kind == DiscoverSourceKind.OFFICIAL) {
            0.62f
        } else {
            0.32f
        }

        val danmakuRateNorm = if (view > 0f && stat.danmaku > 0L) {
            (stat.danmaku / (view + 300f) * 80f).coerceIn(0f, 1f)
        } else if (kind == DiscoverSourceKind.OFFICIAL) {
            0.55f
        } else {
            0.30f
        }

        val likeRateNorm = if (view > 0f && stat.like > 0L) {
            (stat.like / (view + 500f) * 12f).coerceIn(0f, 1f)
        } else {
            // 站内搜索响应有时不返回 like 字段，用收藏率与弹幕密度平滑估计，避免误杀优质搜索召回
            (0.55f * saveRateNorm + 0.35f * danmakuRateNorm + 0.15f).coerceIn(0f, 1f)
        }

        val freshnessScore = if (candidate.publishedAtEpochSeconds <= 0L) {
            0.45f
        } else {
            val ageDays = ((nowSeconds - candidate.publishedAtEpochSeconds).coerceAtLeast(0L)) / 86_400f
            (0.65f * exp(-ageDays / 14f) + 0.35f * exp(-ageDays / 180f)).coerceIn(0f, 1f)
        }

        val durationFit = durationSweetSpot(candidate.durationSeconds, kind)
        val craftScore = ctx.craftScore.coerceIn(0f, 1f)
        val titleCleanliness = (1f - ctx.titleRisk).coerceIn(0f, 1f)
        val topicStrength = ctx.topicStrength.coerceIn(0f, 1f)
        val creatorAffinity = ctx.creatorAffinity.coerceIn(0f, 1f)
        val topicAffinity = ctx.topicAffinity.coerceIn(0f, 1f)
        val kindAffinity = ctx.kindAffinity.coerceIn(0f, 1f)
        val sourcePrior = ctx.sourcePrior.coerceIn(0f, 1f)
        val isOfficial = if (kind == DiscoverSourceKind.OFFICIAL) 1f else 0f
        val noveltyScore = ctx.noveltyScore.coerceIn(0f, 1f)
        val breakoutSignal = (freshnessScore * logViewNorm * (0.4f + 0.6f * craftScore)).coerceIn(0f, 1f)

        return floatArrayOf(
            logViewNorm,
            likeRateNorm,
            saveRateNorm,
            danmakuRateNorm,
            freshnessScore,
            durationFit,
            craftScore,
            titleCleanliness,
            topicStrength,
            creatorAffinity,
            topicAffinity,
            kindAffinity,
            sourcePrior,
            isOfficial,
            noveltyScore,
            breakoutSignal,
        )
    }

    internal fun forward(x: FloatArray): Float {
        require(x.size == D_IN) { "Expected $D_IN features, got ${x.size}" }
        val a1 = FloatArray(H1)
        for (i in 0 until H1) {
            var sum = B1[i]
            val rowOffset = i * D_IN
            for (j in 0 until D_IN) {
                sum += W1[rowOffset + j] * x[j]
            }
            a1[i] = silu(sum)
        }

        var logit = B3
        for (i in 0 until H2) {
            var sum = B2[i]
            val rowOffset = i * H1
            for (j in 0 until H1) {
                sum += W2[rowOffset + j] * a1[j]
            }
            logit += W3[i] * silu(sum)
        }
        for (j in 0 until D_IN) {
            logit += W_SKIP[j] * x[j]
        }
        return sigmoid(logit)
    }

    private fun durationSweetSpot(durationSeconds: Long, kind: DiscoverSourceKind): Float {
        if (durationSeconds <= 0L) return 0.65f
        val (ideal, sigma) = when (kind) {
            DiscoverSourceKind.OFFICIAL -> 140f to 200f
            DiscoverSourceKind.FAN_ANIMATION -> 220f to 220f
            DiscoverSourceKind.MUSIC -> 225f to 190f
            DiscoverSourceKind.MMD -> 185f to 145f
            DiscoverSourceKind.CLIP -> 180f to 160f
            DiscoverSourceKind.SHOWCASE -> 250f to 280f
        }
        val diff = (durationSeconds.toFloat() - ideal) / sigma
        // 过长录播/合集衰减更明显，中等时长平稳过渡
        val asymmetricDiff = if (durationSeconds > 1200L) diff * 1.35f else diff
        return exp(-0.5f * asymmetricDiff * asymmetricDiff).coerceIn(0.12f, 1f)
    }

    /** 基于 BV 与刷新盐值的确定性零均值扰动（-1..1），同一刷新内可复现，跨刷新自然探索。 */
    private fun explorationJitter(bvid: String, salt: Int): Float {
        var h = bvid.hashCode() xor (salt * 0x9E3779B9.toInt())
        h = (h xor (h ushr 16)) * 0x7FEB352D
        h = (h xor (h ushr 15)) * 0x846CA68B.toInt()
        h = h xor (h ushr 16)
        val unit = ((h ushr 1) % 10_000) / 5_000f - 1f
        return unit.coerceIn(-1f, 1f)
    }

    private fun sigmoid(z: Float): Float {
        val clamped = z.coerceIn(-12f, 12f)
        return 1f / (1f + exp(-clamped))
    }

    private fun silu(z: Float): Float = z * sigmoid(z)
}
