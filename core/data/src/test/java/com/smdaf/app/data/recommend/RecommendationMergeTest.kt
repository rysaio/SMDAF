package com.smdaf.app.data.recommend

import com.smdaf.app.domain.RecommendationBatch
import com.smdaf.app.domain.RecommendationBucket
import com.smdaf.app.domain.RecommendationCandidate
import com.smdaf.app.domain.RecommendedVideo
import org.junit.Assert.assertEquals
import org.junit.Test

class RecommendationMergeTest {
    @Test
    fun `merging preliminary and enriched batches preserves already-shown prefix without flashing`() {
        val preliminary = RecommendationBatch(
            seedBvid = "BV1SEED",
            items = listOf(rec("BV1A"), rec("BV1B")),
        )
        val enriched = RecommendationBatch(
            seedBvid = "BV1SEED",
            items = listOf(rec("BV1X"), rec("BV1B"), rec("BV1Y"), rec("BV1A")),
        )

        val merged = mergePreliminaryRecommendationBatch(
            preliminary = preliminary,
            enriched = enriched,
            limit = 4,
        )

        assertEquals(
            listOf("BV1A", "BV1B", "BV1X", "BV1Y"),
            merged.items.map { it.candidate.bvid },
        )
    }

    private fun rec(bvid: String) = RecommendedVideo(
        candidate = RecommendationCandidate(
            bvid = bvid,
            title = "视频 $bvid",
            creatorName = "UP",
            creatorId = 1L,
        ),
        totalScore = 80f,
        qualityScore = 80f,
        affinityScore = 80f,
        badges = emptyList(),
        bucket = RecommendationBucket.DISCOVERY,
    )
}
