package com.smdaf.app.data.recommend

import com.smdaf.app.domain.DiscoverDropReason
import com.smdaf.app.domain.RecommendationCandidate

internal data class DiscoverVerdict(
    val dropped: Boolean,
    val reason: DiscoverDropReason? = null,
    val craftDelta: Float = 0f,
)

/** 通用无偏内容卫生过滤器：仅保留结构完整性与统计型高播低赞检查，零硬编码垂直词库与品类偏置。 */
internal object DiscoverQualityFilter {
    private val REPEAT_PUNCT = Regex("[!！?？]{3,}")

    fun evaluate(candidate: RecommendationCandidate, nowSec: Long): DiscoverVerdict {
        val title = candidate.title.trim()
        if (title.isBlank() || candidate.bvid.isBlank()) return DiscoverVerdict(true, DiscoverDropReason.LOW_EFFORT)
        if (candidate.durationSeconds in 1L..6L) return DiscoverVerdict(true, DiscoverDropReason.SHORT)

        val stat = candidate.stat
        val ageSec = if (candidate.publishedAtEpochSeconds > 0L) nowSec - candidate.publishedAtEpochSeconds else 0L
        if (!candidate.isOfficialAccount && !candidate.isFollowed && ageSec >= 172_800L && stat.view >= 50_000L) {
            val view = stat.view.toFloat()
            val hasLike = candidate.hasLikeStat || stat.like > 0L
            val hasSave = candidate.hasSaveStat || stat.favorite > 0L || stat.coin > 0L
            val saveRatio = (stat.coin + stat.favorite) / view
            val hollow = when {
                hasLike && stat.view >= 100_000L -> (stat.like / view) < 0.012f && (!hasSave || saveRatio < 0.0018f)
                hasLike && hasSave -> (stat.like / view) < 0.007f && saveRatio < 0.0012f
                !hasLike && hasSave -> saveRatio < 0.001f && (stat.danmaku / view) < 0.0003f
                else -> false
            }
            if (hollow) return DiscoverVerdict(true, DiscoverDropReason.LOW_ENGAGEMENT, -0.5f)
        }

        var delta = when (candidate.copyright) { 1 -> 0.10f; 2 -> -0.15f; else -> 0f }
        if (REPEAT_PUNCT.containsMatchIn(title)) delta -= 0.12f
        return DiscoverVerdict(false, craftDelta = delta)
    }
}

/** 通用标题 2-gram 去重器（仅剥离清晰度/帧率等技术后缀，无品类词偏置）。 */
internal object DiscoverDeduplicator {
    private val TECH_NOISE = Regex("(4k|8k|2k|1080p|720p|60fps|120fps|60帧|120帧|hdr|杜比视界|杜比|无损|纯享版?|完整版?|超清|高清|重制版?|hd|uhd)", RegexOption.IGNORE_CASE)
    private val NON_WORD = Regex("[^\\p{IsHan}\\p{IsHiragana}\\p{IsKatakana}a-z0-9]+")

    data class TitleSignature(val canonical: String, val bigrams: Set<Int>, val creatorId: Long)

    fun signature(title: String, creatorId: Long): TitleSignature =
        fromCanonical(title.lowercase().replace(TECH_NOISE, " ").replace(NON_WORD, ""), creatorId)

    fun fromCanonical(canonical: String, creatorId: Long): TitleSignature = when {
        canonical.isEmpty() -> TitleSignature("", emptySet(), creatorId)
        canonical.length == 1 -> TitleSignature(canonical, setOf(canonical[0].code), creatorId)
        else -> TitleSignature(canonical, HashSet<Int>(canonical.length).apply {
            for (i in 0 until canonical.length - 1) add((canonical[i].code shl 16) or canonical[i + 1].code)
        }, creatorId)
    }

    fun similarity(a: TitleSignature, b: TitleSignature): Float {
        if (a.canonical.isEmpty() || b.canonical.isEmpty()) return 0f
        if (a.canonical == b.canonical) return 1f
        val (small, large) = if (a.bigrams.size <= b.bigrams.size) a.bigrams to b.bigrams else b.bigrams to a.bigrams
        val inter = small.count { it in large }
        if (inter == 0) return 0f
        val jaccard = inter.toFloat() / (a.bigrams.size + b.bigrams.size - inter).toFloat()
        val contain = if (minOf(a.canonical.length, b.canonical.length) >= 6) inter.toFloat() / small.size else 0f
        return maxOf(jaccard, contain * 0.84f)
    }

    fun isNearDuplicate(a: TitleSignature, b: TitleSignature): Boolean =
        (a.canonical.isNotEmpty() && a.canonical == b.canonical) ||
            similarity(a, b) >= if (a.creatorId > 0L && a.creatorId == b.creatorId) 0.48f else 0.66f
}
