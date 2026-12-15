package com.smdaf.app.data.sponsorblock

import com.smdaf.app.domain.SponsorBlockCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SponsorBlockClientTest {
    @Test
    fun `parseSponsorSegments maps valid skip segments, filters non-skip and invalid ranges, and sorts by start`() {
        val raw = """
            [
              {"UUID": "seg-2", "segment": [120.5, 150.0], "category": "selfpromo", "actionType": "skip"},
              {"UUID": "seg-1", "segment": [10.0, 42.25], "category": "sponsor", "actionType": "skip"},
              {"UUID": "seg-1", "segment": [10.0, 42.25], "category": "sponsor", "actionType": "skip"},
              {"UUID": "poi-1", "segment": [50.0, 50.0], "category": "poi_highlight", "actionType": "poi"},
              {"UUID": "short-1", "segment": [60.0, 60.2], "category": "sponsor", "actionType": "skip"},
              {"UUID": "bad-1", "segment": [90.0, 80.0], "category": "intro", "actionType": "skip"},
              {"UUID": "seg-3", "segment": [200.0, 215.0], "category": "outro", "actionType": "skip"}
            ]
        """.trimIndent()

        val parsed = parseSponsorSegments(raw)

        assertEquals(3, parsed.size)
        assertEquals("seg-1", parsed[0].uuid)
        assertEquals(10_000L, parsed[0].startMs)
        assertEquals(42_250L, parsed[0].endMs)
        assertEquals(SponsorBlockCategory.SPONSOR, parsed[0].category)

        assertEquals("seg-2", parsed[1].uuid)
        assertEquals(120_500L, parsed[1].startMs)
        assertEquals(150_000L, parsed[1].endMs)
        assertEquals(SponsorBlockCategory.SELFPROMO, parsed[1].category)

        assertEquals("seg-3", parsed[2].uuid)
        assertEquals(SponsorBlockCategory.OUTRO, parsed[2].category)
    }

    @Test
    fun `parseSponsorSegments returns empty list for blank or malformed payload`() {
        assertTrue(parseSponsorSegments("").isEmpty())
        assertTrue(parseSponsorSegments("not-json").isEmpty())
        assertTrue(parseSponsorSegments("{}").isEmpty())
    }
}
