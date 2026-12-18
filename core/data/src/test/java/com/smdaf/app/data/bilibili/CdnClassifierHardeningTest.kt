package com.smdaf.app.data.bilibili

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CdnClassifierHardeningTest {
    @Test
    fun `risky pcdn suffixes alternate ports and gotcha hosts rank below clean cdn`() {
        val clean = "https://upos-sz-mirrorcos.bilivideo.com/upgcxcode/1-1-30080.m4s"
        val risky = listOf(
            "https://edge.mountaintoys.cn/v1/resource/a.m4s",
            "https://node.qrstuvwxyzab.com/v1/resource/a.m4s",
            "https://node.zhenidc.cn/v1/resource/a.m4s",
            "https://xy123.szbdyd.com/v1/resource/a.m4s",
            "https://upos-sz-mirrorcos.bilivideo.com:8443/upgcxcode/1-1-30080.m4s",
            "https://upos-gotcha.bilivideo.com/upgcxcode/1-1-30080.m4s",
        )
        assertEquals(CdnTier.PREFERRED, CdnClassifier.classify(clean))
        risky.forEach { assertEquals(it, CdnTier.PCDN, CdnClassifier.classify(it)) }
        val ranked = CdnHealthTracker().rankUrls(risky + clean)
        assertEquals(clean, ranked.first())
    }

    @Test
    fun `trusted media host rejects suffix spoofing and malformed labels`() {
        assertTrue(CdnClassifier.isTrustedMediaHost("upos-sz-mirrorcos.bilivideo.com"))
        assertTrue(CdnClassifier.isTrustedMediaHost("upos-hz-mirrorakam.akamaized.net."))
        assertFalse(CdnClassifier.isTrustedMediaHost("bilivideo.com.attacker.com"))
        assertFalse(CdnClassifier.isTrustedMediaHost("evilbilivideo.com"))
        assertFalse(CdnClassifier.isTrustedMediaHost("-bad.bilivideo.com"))
        assertFalse(CdnClassifier.isTrustedMediaHost("upos..bilivideo.com"))
        assertFalse(CdnClassifier.isTrustedMediaHost(""))
    }
}
