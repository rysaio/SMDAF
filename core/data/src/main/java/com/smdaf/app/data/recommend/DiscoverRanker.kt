package com.smdaf.app.data.recommend

import com.smdaf.app.domain.DiscoverDropReason
import com.smdaf.app.domain.DiscoverFeedItem
import com.smdaf.app.domain.GENERAL_DISCOVER_TOPIC_ID
import com.smdaf.app.domain.RecallSource
import com.smdaf.app.domain.RecommendationCandidate
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.tanh

internal data class DiscoverRankSignals(
    val creatorAffinity: Float,
    val topicAffinity: Float,
    val verticalAffinity: Float,
    val sourceWeight: Float,
    val craftDelta: Float,
    val multiSourceCount: Int = 1,
    val refreshSalt: Int = 0,
)

internal data class DiscoverRankScore(val score: Float, val qualityScore: Float)
internal data class RankedCandidate(val item: DiscoverFeedItem, val signature: DiscoverDeduplicator.TitleSignature)

/** 透明线性打分与轻量多样性挑选器：保留搜索缺赞兜底、竖屏短视频公平评估、高播低赞惩罚与本地正负反馈亲和度。 */
internal object DiscoverRanker {
    fun score(candidate: RecommendationCandidate, nowSeconds: Long, signals: DiscoverRankSignals): DiscoverRankScore {
        val stat = candidate.stat
        val official = candidate.isOfficialAccount
        val view = stat.view.coerceAtLeast(0L).toFloat()
        val isShort = (candidate.resolvedIsVertical && candidate.durationSeconds in 1L..150L) || candidate.durationSeconds in 1L..90L
        val hasLike = candidate.hasLikeStat || stat.like > 0L
        val hasSave = candidate.hasSaveStat || stat.favorite > 0L || stat.coin > 0L

        val saveRate = when {
            view > 0f && hasSave -> ((stat.coin * 1.4f + stat.favorite) / (view + 400f) * if (isShort) 24f else if (candidate.durationSeconds > 600L) 14f else 18f).coerceIn(0f, 1f)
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
        val engage = if (isShort) 0.50f * likeRate + 0.32f * saveRate + 0.18f * dmRate else 0.42f * saveRate + 0.35f * likeRate + 0.23f * dmRate
        val freshness = if (candidate.publishedAtEpochSeconds <= 0L) 0.48f else {
            val days = (nowSeconds - candidate.publishedAtEpochSeconds).coerceAtLeast(0L) / 86_400f
            (0.62f * exp(-days / 14f) + 0.38f * exp(-days / 180f)).coerceIn(0f, 1f)
        }
        val durFit = durationFit(candidate)
        val rawCraft = (0.50f + signals.craftDelta.coerceIn(-1f, 1f) * 0.48f).coerceIn(0f, 1f)
        val craft = if (engage > 0.65f && signals.craftDelta >= 0f) maxOf(rawCraft, 0.55f + 0.35f * engage) else rawCraft

        val logView = tanh(ln(view + 1f) / 14f).coerceIn(0f, 1f)
        val hollowPenalty = if ((hasLike || hasSave) && logView > 0.65f && engage < 0.22f) (logView - 0.65f) * (0.22f - engage) * 140f else 0f
        val personal = (0.55f * signals.creatorAffinity.coerceIn(-1f, 1f) + 0.35f * signals.topicAffinity.coerceIn(-1f, 1f) +
            0.10f * (if (candidate.resolvedIsVertical) signals.verticalAffinity else 0f).coerceIn(-1f, 1f)).coerceIn(-1f, 1f)
        val quality = (engage * 40f + craft * 36f + durFit * 12f + freshness * 12f).coerceIn(0f, 100f)
        val saltJitter = if (signals.refreshSalt != 0) ((((candidate.bvid.hashCode() * 31 + signals.refreshSalt * 17) ushr 1) % 300) / 100f) - 1.5f else 0f
        val total = (quality * 0.78f + 12f + personal * 18f + (signals.multiSourceCount - 1).coerceIn(0, 3) * 4.5f +
            ((signals.sourceWeight - 0.9f) * 12f).coerceIn(-4f, 6f) + (if (official) 4f else 0f) + (if (candidate.isFollowed) 3f else 0f) - hollowPenalty + saltJitter).coerceIn(0f, 100f)
        return DiscoverRankScore(score = total, qualityScore = quality)
    }

    fun selectDiverse(
        ranked: List<RankedCandidate>,
        tail: List<DiscoverFeedItem>,
        blockedSignatures: List<DiscoverDeduplicator.TitleSignature>,
        limit: Int,
        drops: MutableMap<DiscoverDropReason, Int>,
    ): List<DiscoverFeedItem> {
        if (ranked.isEmpty() || limit <= 0) return emptyList()
        val seenCanonical = HashSet<String>(blockedSignatures.size + tail.size + ranked.size)
        val seenSigs = ArrayList<DiscoverDeduplicator.TitleSignature>(blockedSignatures.size + tail.size + ranked.size)
        fun track(sig: DiscoverDeduplicator.TitleSignature) { if (sig.canonical.isNotEmpty()) seenCanonical.add(sig.canonical); seenSigs.add(sig) }
        blockedSignatures.forEach(::track)
        val window = tail.toMutableList()
        val windowSigs = tail.mapTo(ArrayList(tail.size + limit)) { DiscoverDeduplicator.signature(it.candidate.title, it.candidate.creatorId).also(::track) }

        val pool = ArrayList<RankedCandidate>(ranked.size)
        for (entry in ranked.sortedWith(compareByDescending<RankedCandidate> { it.item.candidate.isOfficialAccount }.thenByDescending { it.item.score })) {
            val sig = entry.signature
            if ((sig.canonical.isNotEmpty() && sig.canonical in seenCanonical) || seenSigs.any { DiscoverDeduplicator.isNearDuplicate(sig, it) }) {
                drops[DiscoverDropReason.DUPLICATE] = (drops[DiscoverDropReason.DUPLICATE] ?: 0) + 1
                continue
            }
            pool.add(entry); track(sig)
        }
        pool.sortByDescending { it.item.score }

        val picked = ArrayList<DiscoverFeedItem>(limit)
        val creatorCounts = HashMap<Long, Int>(limit)
        val topicCounts = HashMap<String, Int>(limit)
        var relatedPicked = 0

        fun pickNext(relaxed: Boolean): Boolean {
            if (picked.size >= limit || pool.isEmpty()) return false
            val recentStart = (window.size - 6).coerceAtLeast(0)
            val last = window.lastOrNull()
            var bestIdx = -1
            var bestEff = Float.NEGATIVE_INFINITY
            for (i in pool.indices) {
                val cand = pool[i]; val item = cand.item; val mid = item.candidate.creatorId; val count = creatorCounts[mid] ?: 0
                if (mid > 0L && (count >= (if (relaxed) 3 else 2) || (!relaxed && (recentStart until window.size).any { window[it].candidate.creatorId == mid }))) continue
                var eff = item.score
                if (count > 0) eff *= if (count == 1) 0.72f else 0.45f
                if (item.topicId != GENERAL_DISCOVER_TOPIC_ID) {
                    val tCount = topicCounts[item.topicId] ?: 0
                    if (tCount > 0) eff *= 1f / (1f + tCount * 0.16f)
                }
                if (item.candidate.recallSource == RecallSource.RELATED && relatedPicked >= 6) eff *= 0.78f
                if (last != null && item.topicId == last.topicId) eff *= 0.85f
                if (last != null && item.candidate.resolvedIsVertical == last.candidate.resolvedIsVertical) eff *= 0.92f
                val maxSim = (recentStart until windowSigs.size).maxOfOrNull { DiscoverDeduplicator.similarity(cand.signature, windowSigs[it]) } ?: 0f
                eff -= maxSim * 15f
                if (eff > bestEff) { bestEff = eff; bestIdx = i }
            }
            if (bestIdx < 0) return false
            val chosen = pool.removeAt(bestIdx)
            picked.add(chosen.item); window.add(chosen.item); windowSigs.add(chosen.signature)
            chosen.item.candidate.creatorId.takeIf { it > 0L }?.let { creatorCounts[it] = (creatorCounts[it] ?: 0) + 1 }
            if (chosen.item.topicId != GENERAL_DISCOVER_TOPIC_ID) topicCounts[chosen.item.topicId] = (topicCounts[chosen.item.topicId] ?: 0) + 1
            if (chosen.item.candidate.recallSource == RecallSource.RELATED) relatedPicked++
            return true
        }

        while (picked.size < limit && pickNext(false)) {}
        while (picked.size < limit && pickNext(true)) {}
        return picked
    }

    private fun durationFit(c: RecommendationCandidate): Float = when (val sec = c.durationSeconds) {
        in Long.MIN_VALUE..0L -> 0.75f
        else -> when {
            c.resolvedIsVertical -> if (sec in 12L..90L) 0.96f else if (sec <= 150L) 0.88f else 0.72f
            sec in 15L..90L -> 0.90f
            sec <= 600L -> 0.95f
            sec <= 1800L -> 0.82f
            sec <= 3600L -> 0.65f
            else -> 0.48f
        }
    }
}
