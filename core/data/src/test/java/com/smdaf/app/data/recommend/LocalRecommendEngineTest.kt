package com.smdaf.app.data.recommend

import com.smdaf.app.domain.DiscoverDropReason
import com.smdaf.app.domain.DiscoverPreferencePreset
import com.smdaf.app.domain.RecallSource
import com.smdaf.app.domain.RecommendationCandidate
import com.smdaf.app.domain.UserPreferenceConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.random.Random

class LocalRecommendEngineTest {
    @Test
    fun `preset strategies have no auto preset no hardcoded personal up names and neutral empty mode`() {
        assertTrue(DiscoverPreferencePreset.entries.none { it.label.contains("自动") })
        assertEquals("二游", DiscoverPreferencePreset.ACG_GAME.label)
        assertFalse(DiscoverPreferencePreset.ACG_GAME.label.contains("二创"))
        val neutral = PresetStrategies.resolve(UserPreferenceConfig())
        assertFalse(neutral.hasExplicitPreference)
        assertTrue(neutral.conceptKeywords.isEmpty())

        val acg = PresetStrategies.resolve(UserPreferenceConfig(selectedPresets = listOf("acg_game"), excludedKeywords = listOf("MMD")))
        assertTrue(acg.hasExplicitPreference)
        assertTrue(acg.conceptKeywords.none { it.equals("MMD", ignoreCase = true) })
    }

    @Test
    fun `feature hasher normalizes outer hashes and matches unsegmented CJK bigrams`() {
        assertEquals("编程vlog", FeatureHasher.normalizeTag("#编程Vlog#"))
        val a = FeatureHasher.semanticVector(FeatureHasher.extract("开源操作系统内核调度原理", listOf("#操作系统#")))
        val b = FeatureHasher.semanticVector(FeatureHasher.extract("操作系统内核线程调度分析", listOf("操作系统")))
        val c = FeatureHasher.semanticVector(FeatureHasher.extract("红烧肉家庭做法美味教程", listOf("美食")))
        assertTrue(FeatureHasher.cosine(a, b) > FeatureHasher.cosine(a, c) + 0.15f)
    }

    @Test
    fun `interest graph suppresses ubiquitous generic tags via dynamic idf and hub-damped ppr`() {
        val graph = LocalInterestGraph()
        for (i in 1..40) {
            graph.observeVideo("BV1GEN$i", i.toLong(), listOf("日常", "生活", "随机话题$i"))
        }
        graph.observeVideo("BV1RUST1", 101L, listOf("日常", "Rust", "编译器"), mapOf("Rust" to 2608443L))
        graph.observeVideo("BV1RUST2", 102L, listOf("生活", "Rust", "编译器", "异步编程"))
        graph.observeVideo("BV1RUST3", 103L, listOf("Rust", "异步编程"))

        assertTrue(graph.idf("Rust") > graph.idf("日常") + 1.0f)
        assertTrue(graph.npmi("Rust", "编译器") > graph.npmi("Rust", "日常"))

        val ppr = graph.computePpr(PprSeeds(videos = mapOf("BV1RUST1" to 2f, "BV1RUST2" to 2f)))
        assertTrue((ppr.tagScores["rust"] ?: 0f) * graph.idf("rust") > (ppr.tagScores["日常"] ?: 0f) * graph.idf("日常"))
        val plan = graph.planExpansion(ppr, PresetStrategies.resolve(UserPreferenceConfig()), emptyList(), emptyList(), emptyMap())
        assertTrue(plan.queries.any { it.query.contains("rust", ignoreCase = true) })
        assertTrue(plan.tagTargets.any { it.tag == "rust" && it.tagId == 2608443L })
    }

    @Test
    fun `neural ranker converges online resists forgetting via DER++ handles D2Q and persists cleanly`() {
        val ranker = LocalNeuralRanker(Random(42))
        val rustF = FeatureHasher.extract("Rust 异步运行时深度解析", listOf("Rust", "编程"), creatorId = 10L, durationSeconds = 600L)
        val jazzF = FeatureHasher.extract("爵士钢琴即兴独奏现场", listOf("爵士", "钢琴"), creatorId = 20L, durationSeconds = 240L)
        val spamF = FeatureHasher.extract("无聊低质搬运水视频", listOf("水视频"), creatorId = 30L, durationSeconds = 120L)
        val dense = FloatArray(LocalNeuralRanker.DENSE_DIM) { 0.5f }

        repeat(15) {
            ranker.observeInteraction(rustF, dense, label = 1f, weight = 1.2f, skippedAbove = listOf(spamF to dense))
            ranker.observeInteraction(spamF, dense, label = 0f, weight = 1.2f)
        }
        assertTrue(ranker.score(rustF, dense).score > ranker.score(spamF, dense).score + 15f)

        // Binge on jazz — DER++ must keep Rust above spam
        repeat(15) { ranker.observeInteraction(jazzF, dense, label = 1f, weight = 1.0f) }
        assertTrue(ranker.score(rustF, dense).score > ranker.score(spamF, dense).score + 5f)
        assertTrue(ranker.score(jazzF, dense).score > ranker.score(spamF, dense).score + 10f)

        // D2Q fairness: high completion on short vertical & solid watch on long horizontal both score positively
        assertTrue(ranker.computeD2qReward(26f, 30L) > 0.5f)
        assertTrue(ranker.computeD2qReward(500f, 1200L) > 0.45f)
        assertTrue(ranker.computeD2qReward(2f, 300L) < 0.1f)

        val tmp = File.createTempFile("smdaf_rec_test", ".bin").apply { deleteOnExit() }
        ranker.saveTo(tmp)
        val loaded = LocalNeuralRanker(Random(7))
        assertTrue(loaded.loadFrom(tmp))
        assertEquals(ranker.score(rustF, dense).score, loaded.score(rustF, dense).score, 0.01f)

        tmp.writeBytes(byteArrayOf(1, 2, 3, 4))
        assertFalse(loaded.loadFrom(tmp))
        assertTrue(loaded.score(rustF, dense).score.isFinite())
    }

    @Test
    fun `ood gate retains multi-interest clusters rejects unrelated topic and enforces excluded keywords`() {
        val ranker = LocalNeuralRanker(Random(1))
        val gate = MultiPrototypeOodGate()
        val now = 1_800_000_000L
        val rustVec = ranker.hybridEmbedding(FeatureHasher.extract("Rust 编译器内存安全", listOf("Rust", "编程")))
        val pianoVec = ranker.hybridEmbedding(FeatureHasher.extract("肖邦夜曲钢琴演奏", listOf("钢琴", "古典音乐")))
        val cookVec = ranker.hybridEmbedding(FeatureHasher.extract("麻辣小龙虾家庭做法教程", listOf("美食", "小龙虾")))
        gate.observePositive(rustVec, 2f, now)
        gate.observePositive(pianoVec, 2f, now)

        assertFalse(gate.evaluate(rustVec, "Rust 实战", listOf("Rust"), emptyList(), RecallSource.TAG_SEARCH, false, 1, 0f, now, false).rejected)
        assertFalse(gate.evaluate(pianoVec, "钢琴独奏", listOf("钢琴"), emptyList(), RecallSource.TAG_SEARCH, false, 1, 0f, now, false).rejected)
        val off = gate.evaluate(cookVec, "麻辣小龙虾做法", listOf("美食"), emptyList(), RecallSource.TAG_SEARCH, false, 1, 0f, now, false)
        assertTrue(off.rejected && off.reason == DiscoverDropReason.OUT_OF_PROFILE)

        val excl = gate.evaluate(rustVec, "Rust 广告带货", listOf("Rust"), listOf("带货"), RecallSource.TAG_SEARCH, true, 2, 1f, now, true)
        assertTrue(excl.rejected && excl.reason == DiscoverDropReason.EXCLUDED_KEYWORD)
    }

    @Test
    fun `dpp reranker enforces creator spacing and vertical cross-source breadth`() {
        val ranker = LocalNeuralRanker(Random(1))
        val drops = linkedMapOf<DiscoverDropReason, Int>()
        val items = listOf(
            // Two vertical items from same creator/tag + one from distinct creator/tag
            RecommendationCandidate("BV1V1", title = "竖屏舞蹈A", creatorName = "UP1", creatorId = 1L, isVertical = true, tags = listOf("舞蹈")),
            RecommendationCandidate("BV1V2", title = "竖屏舞蹈B", creatorName = "UP1", creatorId = 1L, isVertical = true, tags = listOf("舞蹈")),
            RecommendationCandidate("BV1V3", title = "竖屏风景C", creatorName = "UP2", creatorId = 2L, isVertical = true, tags = listOf("风景")),
            RecommendationCandidate("BV1H1", title = "横屏技术A", creatorName = "UP3", creatorId = 3L, tags = listOf("技术")),
            RecommendationCandidate("BV1H2", title = "横屏历史B", creatorName = "UP4", creatorId = 4L, tags = listOf("历史")),
            RecommendationCandidate("BV1H3", title = "横屏音乐C", creatorName = "UP5", creatorId = 5L, tags = listOf("音乐")),
        ).mapIndexed { idx, c ->
            val f = FeatureHasher.extract(c)
            DppItem(c.bvid, c.bvid, c.creatorId, c.tags.first(), c.resolvedIsVertical, 90f - idx, ranker.hybridEmbedding(f), DiscoverDeduplicator.signature(c.title, c.creatorId))
        }
        val selected = SlidingWindowDppReranker.select(items, 5, emptyList(), emptyList(), 0.4f, 0.1f..0.45f, drops)
        assertTrue("BV1V1" in selected && "BV1V3" in selected)
        assertFalse("BV1V2 should be deprioritized by vertical cross-source guard", "BV1V2" in selected)
    }
}
