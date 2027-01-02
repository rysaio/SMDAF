package com.smdaf.app.data.recommend

import com.smdaf.app.domain.RecommendationCandidate
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sqrt

data class PprSeeds(
    val videos: Map<String, Float> = emptyMap(),
    val creators: Map<Long, Float> = emptyMap(),
    val tags: Map<String, Float> = emptyMap(),
    val concepts: Map<String, Float> = emptyMap(),
)

data class PprResult(
    val tagScores: Map<String, Float> = emptyMap(),
    val videoScores: Map<String, Float> = emptyMap(),
    val creatorScores: Map<Long, Float> = emptyMap(),
)

enum class QueryTier { PRECISION_PAIR, PREFERENCE_GUIDED, EXPLORATION_NOVELTY }
data class PlannedQuery(val query: String, val tier: QueryTier, val primaryTag: String, val priority: Float)
data class TagDiffusionTarget(val tag: String, val tagId: Long, val score: Float)
data class ExpansionPlan(val queries: List<PlannedQuery>, val tagTargets: List<TagDiffusionTarget>)

/**
 * 端侧局部二分兴趣图谱 (Video <-> Tag <-> Creator <-> Concept)：
 * 滚动 2,000 视频动态本地 IDF/NPMI（无死停用词表）+ 度阻尼 Forward-Push PPR (<1ms) + 3 层检索/标签扩散规划。
 */
class LocalInterestGraph(
    private val maxVideos: Int = 2_400,
    private val maxIdfWindow: Int = 2_000,
) {
    private val adj = LinkedHashMap<String, LinkedHashSet<String>>(512)
    private val videoOrder = ArrayDeque<String>(maxVideos)
    private val idfWindow = ArrayDeque<Pair<String, List<String>>>(maxIdfWindow)
    private val windowSet = HashSet<String>(maxIdfWindow)
    private val tagDf = HashMap<String, Int>(512)
    private val pairCo = HashMap<String, Int>(1024)
    private val tagIds = HashMap<String, Long>(512)

    @Synchronized fun tagIdOf(tag: String): Long = tagIds[FeatureHasher.normalizeTag(tag)] ?: 0L

    @Synchronized
    fun observeVideo(c: RecommendationCandidate, relatedBvids: List<String> = emptyList()) {
        val ids = buildMap { c.tagEntries.forEach { if (it.id > 0L) put(FeatureHasher.normalizeTag(it.name), it.id) } }
        observeVideo(c.bvid, c.creatorId, c.resolvedTagNames, ids, c.tname, relatedBvids)
    }

    @Synchronized
    fun observeVideo(
        bvid: String,
        creatorId: Long,
        tags: List<String>,
        knownTagIds: Map<String, Long> = emptyMap(),
        tname: String = "",
        relatedBvids: List<String> = emptyList(),
    ) {
        if (bvid.isBlank()) return
        val vNode = "v:$bvid"
        val normTags = (tags + listOfNotNull(tname.takeIf { it.isNotBlank() }))
            .map(FeatureHasher::normalizeTag).filter { it.length >= 2 }.distinct().take(12)
        knownTagIds.forEach { (k, v) -> val n = FeatureHasher.normalizeTag(k); if (n.isNotEmpty() && v > 0L) tagIds[n] = v }

        if (vNode !in adj) {
            videoOrder.addLast(vNode)
            while (videoOrder.size > maxVideos) removeNode(videoOrder.removeFirst())
        }
        if (creatorId > 0L) link(vNode, "u:$creatorId")
        normTags.forEach { link(vNode, "t:$it") }
        relatedBvids.take(12).forEach { if (it.isNotBlank() && it != bvid) link(vNode, "v:$it") }

        if (normTags.isNotEmpty() && windowSet.add(bvid)) {
            idfWindow.addLast(bvid to normTags)
            updateCounts(normTags, +1)
            while (idfWindow.size > maxIdfWindow) {
                val (oldId, oldTags) = idfWindow.removeFirst()
                windowSet.remove(oldId)
                updateCounts(oldTags, -1)
            }
        }
    }

    @Synchronized
    fun registerConcepts(concepts: Collection<String>) {
        for (raw in concepts) {
            val norm = FeatureHasher.normalizeTag(raw)
            if (norm.length < 2) continue
            val cNode = "c:$norm"
            link(cNode, "t:$norm")
            for (tag in tagDf.keys) {
                if (tag != norm && (tag.contains(norm) || norm.contains(tag))) link(cNode, "t:$tag")
            }
        }
    }

    @Synchronized
    fun idf(tag: String): Float {
        val n = idfWindow.size.coerceAtLeast(1).toFloat()
        val df = tagDf[FeatureHasher.normalizeTag(tag)] ?: 0
        return ln((n + 1f) / (df + 1f)).coerceAtLeast(0.05f)
    }

    @Synchronized
    fun npmi(t1: String, t2: String): Float {
        val a = FeatureHasher.normalizeTag(t1); val b = FeatureHasher.normalizeTag(t2)
        if (a.isEmpty() || b.isEmpty() || a == b) return 0f
        val n = idfWindow.size.toFloat(); if (n < 3f) return 0f
        val co = pairCo[pairKey(a, b)] ?: return 0f
        val da = tagDf[a] ?: return 0f; val db = tagDf[b] ?: return 0f
        val pAb = co / n; val pA = da / n; val pB = db / n
        val denom = -ln(pAb)
        return if (denom <= 1e-6f) 0f else (ln(pAb / (pA * pB)) / denom).coerceIn(-1f, 1f)
    }

    /** 度阻尼 Forward-Push PPR (d(v)^-0.6)，防止大度泛化标签劫持随机游走。 */
    @Synchronized
    fun computePpr(seeds: PprSeeds, alpha: Float = 0.25f, beta: Float = 0.6f, eps: Float = 2e-4f): PprResult {
        val r = HashMap<String, Float>(64)
        val p = HashMap<String, Float>(128)
        var total = 0f
        fun addSeed(node: String, w: Float) { if (w > 0f && node in adj) { r[node] = (r[node] ?: 0f) + w; total += w } }
        seeds.videos.forEach { (id, w) -> addSeed("v:$id", w) }
        seeds.creators.forEach { (mid, w) -> addSeed("u:$mid", w) }
        seeds.tags.forEach { (t, w) -> addSeed("t:${FeatureHasher.normalizeTag(t)}", w) }
        seeds.concepts.forEach { (c, w) ->
            val n = FeatureHasher.normalizeTag(c); addSeed("c:$n", w); addSeed("t:$n", w * 0.8f)
        }
        if (total <= 0f) return PprResult()
        r.replaceAll { _, v -> v / total }

        val queue = ArrayDeque<String>(r.keys)
        val inQ = HashSet<String>(r.keys)
        var ops = 0
        while (queue.isNotEmpty() && ops < 4_000) {
            val u = queue.removeFirst(); inQ.remove(u)
            val ru = r[u] ?: 0f
            val nbrs = adj[u]
            if (nbrs.isNullOrEmpty() || ru < eps) continue
            ops++
            p[u] = (p[u] ?: 0f) + alpha * ru
            val push = (1f - alpha) * ru
            r[u] = 0f
            var wSum = 0f
            val nbrList = nbrs.toList()
            val wArr = FloatArray(nbrList.size) { idx ->
                val v = nbrList[idx]
                val deg = (adj[v]?.size ?: 1).coerceAtLeast(1).toFloat()
                val w = deg.pow(-beta) * if (v.startsWith("t:")) idf(v.substring(2)).coerceAtLeast(0.2f) else 1f
                wSum += w; w
            }
            if (wSum <= 0f) continue
            for (idx in nbrList.indices) {
                val v = nbrList[idx]
                val nv = (r[v] ?: 0f) + push * (wArr[idx] / wSum)
                r[v] = nv
                if (nv >= eps && inQ.add(v)) queue.addLast(v)
            }
        }

        val tOut = HashMap<String, Float>(); val vOut = HashMap<String, Float>(); val uOut = HashMap<Long, Float>()
        for ((k, v) in p) when {
            k.startsWith("t:") -> tOut[k.substring(2)] = v
            k.startsWith("v:") -> vOut[k.substring(2)] = v
            k.startsWith("u:") -> k.substring(2).toLongOrNull()?.let { uOut[it] = v }
        }
        return PprResult(tOut, vOut, uOut)
    }

    /** 3 层动态查询与标签扩散规划：精确双词 NPMI 对 (50%) + 偏好/联想扩展 (25%) + 新颖探索 (25%)。 */
    @Synchronized
    fun planExpansion(
        ppr: PprResult,
        strategy: PreferenceStrategy,
        recentSearches: List<String>,
        suggestTerms: List<String>,
        queryPullCounts: Map<String, Int>,
        maxQueries: Int = 8,
        maxTags: Int = 8,
    ): ExpansionPlan {
        val excluded = strategy.excludedKeywords.map { it.lowercase() }
        fun allowed(s: String) = s.length >= 2 && excluded.none { s.lowercase().contains(it) }

        val rankedTags = ppr.tagScores.entries
            .filter { allowed(it.key) }
            .map { (t, sc) -> TagDiffusionTarget(t, tagIds[t] ?: 0L, sc * idf(t)) }
            .sortedByDescending { it.score }

        val queries = ArrayList<PlannedQuery>(maxQueries)
        val used = HashSet<String>()
        fun addQ(q: String, tier: QueryTier, primary: String, prio: Float) {
            val clean = q.trim(); if (queries.size < maxQueries && allowed(clean) && used.add(clean.lowercase())) {
                queries += PlannedQuery(clean, tier, primary, prio)
            }
        }

        // Tier 1: Precision tag + highest-NPMI partner pairs (~50%)
        val t1Cap = (maxQueries + 1) / 2
        for (target in rankedTags) {
            if (queries.size >= t1Cap) break
            val partner = rankedTags.asSequence()
                .filter { it.tag != target.tag && !it.tag.contains(target.tag) && !target.tag.contains(it.tag) }
                .map { it.tag to npmi(target.tag, it.tag) }
                .filter { it.second > 0.12f }
                .maxByOrNull { it.second }?.first
            val q = if (partner != null) "${target.tag} $partner" else target.tag
            val novelty = 1f / (1f + (queryPullCounts[q.lowercase()] ?: 0) * 0.4f)
            addQ(q, QueryTier.PRECISION_PAIR, target.tag, target.score * novelty)
        }

        // Tier 2: User presets/custom keywords + suggest terms
        val prefTerms = (strategy.customKeywords + suggestTerms + strategy.conceptKeywords).filter(::allowed).distinctBy { it.lowercase() }
        for (kw in prefTerms) {
            if (queries.size >= (maxQueries * 3) / 4) break
            val partner = rankedTags.firstOrNull { !it.tag.equals(kw, true) && npmi(kw, it.tag) > 0.08f }?.tag
            val q = if (partner != null) "$kw $partner" else kw
            val novelty = 1f / (1f + (queryPullCounts[q.lowercase()] ?: 0) * 0.45f)
            addQ(q, QueryTier.PREFERENCE_GUIDED, kw, 1.2f * novelty)
        }

        // Tier 3: Recent searches + mid-PPR exploration tags
        recentSearches.filter(::allowed).forEach { addQ(it, QueryTier.EXPLORATION_NOVELTY, it, 0.9f) }
        rankedTags.drop(2).sortedBy { queryPullCounts[it.tag.lowercase()] ?: 0 }.forEach {
            addQ(it.tag, QueryTier.EXPLORATION_NOVELTY, it.tag, it.score)
        }

        val tagTargets = buildList {
            addAll(rankedTags.take(maxTags))
            if (size < maxTags) {
                for (kw in prefTerms) {
                    if (size >= maxTags) break
                    val norm = FeatureHasher.normalizeTag(kw)
                    if (none { it.tag.equals(norm, true) }) add(TagDiffusionTarget(norm, tagIds[norm] ?: 0L, 0.4f))
                }
            }
        }
        return ExpansionPlan(queries, tagTargets)
    }

    private fun link(a: String, b: String) {
        adj.getOrPut(a) { LinkedHashSet() }.add(b)
        adj.getOrPut(b) { LinkedHashSet() }.add(a)
    }

    private fun removeNode(node: String) {
        val nbrs = adj.remove(node) ?: return
        for (n in nbrs) {
            val s = adj[n] ?: continue
            s.remove(node)
            if (s.isEmpty()) adj.remove(n)
        }
    }

    private fun updateCounts(tags: List<String>, delta: Int) {
        for (i in tags.indices) {
            val t = tags[i]
            val nv = (tagDf[t] ?: 0) + delta
            if (nv <= 0) tagDf.remove(t) else tagDf[t] = nv
            for (j in i + 1 until tags.size) {
                val pk = pairKey(t, tags[j])
                val pv = (pairCo[pk] ?: 0) + delta
                if (pv <= 0) pairCo.remove(pk) else pairCo[pk] = pv
            }
        }
    }

    private fun pairKey(a: String, b: String) = if (a < b) "$a\u0000$b" else "$b\u0000$a"

    companion object {
        fun multiHitScore(hits: List<Float>): Float = hits.sumOf { sqrt(it.coerceAtLeast(0f)).toDouble() }.toFloat().pow(2)
    }
}
