package com.smdaf.app.feature.update

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleaseVersionTest {
    @Test
    fun `cleanup preserves pending upgrades and active downloads`() {
        val directory = Files.createTempDirectory(File("build").toPath(), "app-updates").toFile()
        val apk = directory.resolve("update.apk").apply { createNewFile() }
        val partial = directory.resolve("download-1.apk").apply { createNewFile() }
        try {
            pruneUpdateCache(directory, "1.0.0") { "1.1.0" }
            assertTrue(apk.exists() && partial.exists())
            partial.setLastModified(1L)
            pruneUpdateCache(directory, "1.1.0") { "1.1.0" }
            assertFalse(apk.exists() || partial.exists())
            apk.createNewFile()
            pruneUpdateCache(directory, "1.1.0") { null }
            assertFalse(apk.exists())
        } finally {
            apk.delete()
            partial.delete()
            directory.delete()
        }
    }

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
