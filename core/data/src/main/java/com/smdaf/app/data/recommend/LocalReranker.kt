package com.smdaf.app.data.recommend

import com.smdaf.app.domain.DiscoverDropReason
import com.smdaf.app.domain.RecallSource
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.random.Random

/** 召回通道与横竖屏格式的折扣 Thompson Sampling 配额器 (gamma=0.97)。 */
enum class RecallChannel { SEARCH_EXPLOIT, SEARCH_PREF, SEARCH_EXPLORE, TAG_TOP, TAG_LATEST, RELATED_MAIN, RELATED_VERTICAL, CREATOR }

class ChannelBandit(
    private val gamma: Float = 0.97f,
    private val random: Random = Random.Default,
) {
    private val chA = FloatArray(RecallChannel.entries.size) { 1.5f }
    private val chB = FloatArray(RecallChannel.entries.size) { 1.5f }
    private var vA = 1.5f; private var vB = 1.5f
    private var hA = 1.5f; private var hB = 1.5f

    @Synchronized
    fun observeChannel(ch: RecallChannel, reward: Float, w: Float = 1f) {
        val r = reward.coerceIn(0f, 1f)
        for (i in chA.indices) { chA[i] = 1.5f + gamma * (chA[i] - 1.5f); chB[i] = 1.5f + gamma * (chB[i] - 1.5f) }
        chA[ch.ordinal] += w * r; chB[ch.ordinal] += w * (1f - r)
    }

    @Synchronized
    fun observeFormat(isVertical: Boolean, reward: Float, w: Float = 1f) {
        val r = reward.coerceIn(0f, 1f)
        vA = 1.5f + gamma * (vA - 1.5f); vB = 1.5f + gamma * (vB - 1.5f)
        hA = 1.5f + gamma * (hA - 1.5f); hB = 1.5f + gamma * (hB - 1.5f)
        if (isVertical) { vA += w * r; vB += w * (1f - r) } else { hA += w * r; hB += w * (1f - r) }
    }

    @Synchronized
    fun sampleChannelScore(ch: RecallChannel): Float = sampleBeta(chA[ch.ordinal], chB[ch.ordinal])

    @Synchronized
    fun sampleVerticalRatio(bounds: ClosedFloatingPointRange<Float>): Float {
        val vs = sampleBeta(vA, vB); val hs = sampleBeta(hA, hB)
        return (bounds.start + (vs / (vs + hs + 1e-6f)) * (bounds.endInclusive - bounds.start)).coerceIn(bounds.start, bounds.endInclusive)
    }

    private fun sampleBeta(a: Float, b: Float): Float {
        val x = sampleGamma(a.toDouble().coerceAtLeast(0.05)); val y = sampleGamma(b.toDouble().coerceAtLeast(0.05))
        return if (x + y <= 0.0) 0.5f else (x / (x + y)).toFloat()
    }

    private fun sampleGamma(shape: Double): Double {
        if (shape < 1.0) return sampleGamma(shape + 1.0) * random.nextDouble().coerceAtLeast(1e-12).pow(1.0 / shape)
        val d = shape - 1.0 / 3.0; val c = 1.0 / sqrt(9.0 * d)
        while (true) {
            val z = sqrt(-2.0 * ln(random.nextDouble().coerceAtLeast(1e-12))) * cos(2.0 * Math.PI * random.nextDouble())
            val v0 = 1.0 + c * z; if (v0 <= 0.0) continue
            val v = v0 * v0 * v0; val u = random.nextDouble().coerceAtLeast(1e-12)
            if (u < 1.0 - 0.0331 * z * z * z * z || ln(u) < 0.5 * z * z + d * (1.0 - v + ln(v))) return d * v
        }
    }
}

/** 多原型分布外 (OOD) 门控：K=6 正子兴趣原型 + 快慢双负原型 + 用户屏蔽词硬拦截，防止无关搜索噪声混入。 */
data class OodVerdict(val rejected: Boolean, val reason: DiscoverDropReason? = null, val posSim: Float = 0f, val negSim: Float = 0f)

class MultiPrototypeOodGate(private val maxPos: Int = 6, private val maxNeg: Int = 4) {
    private data class Proto(val vec: FloatArray, var w: Float, var ts: Long, val explicit: Boolean = false, val halfLife: Float = 0f)
    private val posBehavior = ArrayList<Proto>(maxPos)
    private val posConcepts = ArrayList<FloatArray>(16)
    private val neg = ArrayList<Proto>(maxNeg)

    @Synchronized
    fun syncConcepts(vectors: List<FloatArray>, @Suppress("UNUSED_PARAMETER") nowSec: Long = 0L) {
        posConcepts.clear()
        for (raw in vectors.take(16)) {
            val u = raw.copyOf()
            if (FeatureHasher.l2Normalize(u) > 1e-6f) posConcepts += u
        }
    }

    @Synchronized fun observePositive(vec: FloatArray, w: Float = 1f, nowSec: Long) = addProto(posBehavior, maxPos, vec, w, nowSec, false, 0f)
    @Synchronized fun observeNegative(vec: FloatArray, explicitDislike: Boolean, w: Float = 1f, nowSec: Long) =
        addProto(neg, maxNeg, vec, w, nowSec, explicitDislike, if (explicitDislike) 14f * 86_400f else 2f * 3_600f)

    @Synchronized
    fun evaluate(
        vec: FloatArray,
        title: String,
        tags: List<String>,
        excludedKeywords: List<String>,
        recallSource: RecallSource,
        isFollowed: Boolean,
        multiHit: Int,
        graphProximity: Float,
        nowSec: Long,
        allowExplore: Boolean,
    ): OodVerdict {
        if (excludedKeywords.isNotEmpty()) {
            val hay = (title + " " + tags.joinToString(" ")).lowercase()
            if (excludedKeywords.any { it.isNotBlank() && hay.contains(it.lowercase()) }) {
                return OodVerdict(true, DiscoverDropReason.EXCLUDED_KEYWORD)
            }
        }
        if (posBehavior.isEmpty() && posConcepts.isEmpty()) return OodVerdict(false)
        val behSim = posBehavior.maxOfOrNull { FeatureHasher.cosine(vec, it.vec).coerceAtLeast(0f) } ?: 0f
        val conSim = posConcepts.maxOfOrNull { FeatureHasher.cosine(vec, it).coerceAtLeast(0f) } ?: 0f
        val posSim = maxOf(behSim, conSim)
        val negSim = neg.maxOfOrNull { p ->
            val decay = if (p.halfLife > 0f) exp(-0.6931472f * (nowSec - p.ts).coerceAtLeast(0L) / p.halfLife) else 1f
            FeatureHasher.cosine(vec, p.vec).coerceAtLeast(0f) * decay
        } ?: 0f

        if (negSim > 0.42f && negSim > posSim + 0.10f && !isFollowed) return OodVerdict(true, DiscoverDropReason.OUT_OF_PROFILE, posSim, negSim)
        if (isFollowed) return OodVerdict(false, null, posSim, negSim)

        val noisyChannel = recallSource == RecallSource.TAG_SEARCH || recallSource == RecallSource.DYNAMIC_SEARCH || recallSource == RecallSource.TAG_DIFFUSION
        val baseMin = if (noisyChannel) 0.14f else 0.06f
        val minPos = if (multiHit >= 2) baseMin * 0.55f else baseMin
        val margin = posSim - 0.85f * negSim
        val rejected = (posSim < minPos || margin < 0.04f) && !(allowExplore && (graphProximity >= 0.02f || posSim >= minPos * 0.70f))
        return OodVerdict(rejected, if (rejected) DiscoverDropReason.OUT_OF_PROFILE else null, posSim, negSim)
    }

    @Synchronized fun reset() { posBehavior.clear(); posConcepts.clear(); neg.clear() }

    private fun addProto(list: ArrayList<Proto>, cap: Int, raw: FloatArray, w: Float, ts: Long, explicit: Boolean, halfLife: Float) {
        val u = raw.copyOf(); if (FeatureHasher.l2Normalize(u) <= 1e-6f) return
        val match = list.filter { it.explicit == explicit }.maxByOrNull { FeatureHasher.cosine(u, it.vec) }
        if (match != null && FeatureHasher.cosine(u, match.vec) >= 0.58f) {
            val total = match.w + w; val a = (w / total).coerceIn(0.1f, 0.5f)
            for (i in match.vec.indices) match.vec[i] = match.vec[i] * (1f - a) + u[i] * a
            FeatureHasher.l2Normalize(match.vec); match.w = total.coerceAtMost(20f); match.ts = maxOf(match.ts, ts)
            return
        }
        if (list.size >= cap) {
            val evict = list.indices.filter { !list[it].explicit || explicit }.minByOrNull { list[it].ts } ?: return
            list.removeAt(evict)
        }
        list += Proto(u, w, ts, explicit, halfLife)
    }
}

/** 滑动窗口快速贪心 MAP DPP 重排器 (Chen NeurIPS 2018, w=6) + UP/标签/竖屏跨源多样性护栏。 */
internal data class DppItem<T>(
    val payload: T,
    val bvid: String,
    val creatorId: Long,
    val primaryTag: String,
    val isVertical: Boolean,
    val relevance: Float,
    val embedding: FloatArray,
    val sig: DiscoverDeduplicator.TitleSignature,
)

internal object SlidingWindowDppReranker {
    fun <T> select(
        candidates: List<DppItem<T>>,
        limit: Int,
        tail: List<DppItem<T>>,
        blockedSigs: List<DiscoverDeduplicator.TitleSignature>,
        targetVerticalRatio: Float,
        verticalBounds: ClosedFloatingPointRange<Float>,
        drops: MutableMap<DiscoverDropReason, Int>,
    ): List<T> {
        if (candidates.isEmpty() || limit <= 0) return emptyList()
        val seenCanon = HashSet<String>(blockedSigs.size + tail.size + candidates.size)
        val seenSigs = ArrayList<DiscoverDeduplicator.TitleSignature>(blockedSigs.size + tail.size + candidates.size)
        fun track(s: DiscoverDeduplicator.TitleSignature) { if (s.canonical.isNotEmpty()) seenCanon += s.canonical; seenSigs += s }
        blockedSigs.forEach(::track); tail.forEach { track(it.sig) }

        val pool = ArrayList<DppItem<T>>(candidates.size)
        for (c in candidates.sortedByDescending { it.relevance }) {
            if ((c.sig.canonical.isNotEmpty() && c.sig.canonical in seenCanon) || seenSigs.any { DiscoverDeduplicator.isNearDuplicate(c.sig, it) }) {
                drops[DiscoverDropReason.DUPLICATE] = (drops[DiscoverDropReason.DUPLICATE] ?: 0) + 1
                continue
            }
            pool += c; track(c.sig)
        }
        if (pool.isEmpty()) return emptyList()

        val maxV = (limit * verticalBounds.endInclusive).roundToInt().coerceAtLeast(1)
        val targetV = (limit * targetVerticalRatio).roundToInt().coerceIn(0, maxV)
        val picked = ArrayList<DppItem<T>>(limit)
        val window = tail.takeLast(8).toMutableList()
        val vCreators = HashSet<Long>(); val vTags = HashSet<String>()
        var vCount = 0

        fun pickOne(relaxed: Boolean): Boolean {
            if (picked.size >= limit || pool.isEmpty()) return false
            val wStart = (window.size - 6).coerceAtLeast(0)
            val cStart = (window.size - 8).coerceAtLeast(0)
            var bestIdx = -1; var bestObj = Float.NEGATIVE_INFINITY
            val needMoreVertical = vCount < targetV && (limit - picked.size) <= (targetV - vCount) + 1
            for (i in pool.indices) {
                val c = pool[i]
                if (!relaxed) {
                    if (c.creatorId > 0L && (cStart until window.size).any { window[it].creatorId == c.creatorId }) continue
                    if (c.primaryTag.isNotEmpty() && (wStart until window.size).count { window[it].primaryTag == c.primaryTag } >= 2) continue
                    if (c.isVertical && vCount >= maxV) continue
                    // Enforce cross-source breadth among vertical picks (avoid narrow single-UP/single-tag chain)
                    if (c.isVertical && vCount >= 1 && ((c.creatorId > 0L && c.creatorId in vCreators) || (c.primaryTag.isNotEmpty() && c.primaryTag in vTags))) continue
                }
                // Log-det marginal gain in sliding window w=6: log(1 - maxProj^2) + relevance
                var projSq = 0f
                for (j in wStart until window.size) {
                    val sim = FeatureHasher.cosine(c.embedding, window[j].embedding)
                    projSq = maxOf(projSq, sim * sim)
                }
                val diversityGain = ln((1.02f - projSq.coerceAtMost(0.98f)).toDouble()).toFloat()
                val titlePenalty = (wStart until window.size).maxOfOrNull { DiscoverDeduplicator.similarity(c.sig, window[it].sig) } ?: 0f
                val vBonus = when {
                    c.isVertical && needMoreVertical -> 0.55f
                    c.isVertical && vCount >= maxV -> -0.8f
                    else -> 0f
                }
                val obj = c.relevance * 0.04f + 0.85f * diversityGain - titlePenalty * 0.6f + vBonus
                if (obj.isFinite() && obj > bestObj) { bestObj = obj; bestIdx = i }
            }
            if (bestIdx < 0) return false
            val chosen = pool.removeAt(bestIdx)
            picked += chosen; window += chosen
            if (chosen.isVertical) {
                vCount++
                if (chosen.creatorId > 0L) vCreators += chosen.creatorId
                if (chosen.primaryTag.isNotEmpty()) vTags += chosen.primaryTag
            }
            return true
        }
        while (picked.size < limit && pickOne(false)) {}
        while (picked.size < limit && pickOne(true)) {}
        return picked.map { it.payload }
    }
}
