package com.smdaf.app.feature.update

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleaseVersionTest {
    @Test
    fun followsReleaseOrderAcrossStagesAndNumbers() {
        assertTrue(isNewerVersion("v0.2.3", "0.2.2"))
        assertTrue(isNewerVersion("0.2.10", "0.2.9"))
        assertTrue(isNewerVersion("0.2.3-alpha", "0.2.2"))
        assertTrue(isNewerVersion("0.2.3-beta", "0.2.3-alpha"))
        assertTrue(isNewerVersion("0.2.3-rc.2", "0.2.3-beta.10"))
        assertTrue(isNewerVersion("0.2.3-rc.10", "0.2.3-rc.2"))
        assertTrue(isNewerVersion("0.2.3", "0.2.3-rc.10"))
        assertFalse(isNewerVersion("0.2.3-beta.10", "0.2.3-rc.2"))
        assertFalse(isNewerVersion("0.2.3", "0.2.3"))
        assertFalse(isNewerVersion("0.2.2", "0.2.3"))
    }

    @Test
    fun ignoresBuildMetadataAndTagPrefix() {
        assertTrue(isNewerVersion("v0.2.3+build.4", "0.2.2"))
        assertFalse(isNewerVersion("0.2.3+build.4", "0.2.3"))
    }
}
