package com.smdaf.app.feature.video.player.engine.rife

import com.smdaf.app.domain.RifeModel
import com.smdaf.app.feature.video.player.engine.VideoCacheState
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RifeCheckpointTest {
    @get:Rule val temp = TemporaryFolder()

    private fun task(model: RifeModel = RifeModel.V4_25_LITE) = RifeEntry(
        "video:part:1280x720:${model.version}", "视频", "720P", model, temp.newFolder(), 135_000,
    )

    private fun RifeEntry.checkpoint() = folder.saveInfo(key, title, quality, model, durationMs)

    @Test
    fun discardsIncompleteDownload() {
        val entry = task()
        val folder = entry.folder.parentFile!!.sourceFolder(entry.sourceKey)
        folder.saveInfo(entry.sourceKey, entry.title, entry.quality)
        folder.resolve("source.mp4.pending").writeText("partial")
        assertNull(restoreVideoSource(folder))
        assertFalse(folder.exists())
    }

    @Test
    fun cachesVideoWithoutStartingInterpolationAndPersistsPageNumber() {
        val entry = task()
        val root = entry.folder.parentFile!!
        val folder = root.sourceFolder(entry.sourceKey)
        val mp4 = root.resolve("video-p4.mp4").apply { writeText("source") }
        folder.saveSource(
            VideoCacheState(
                key = entry.sourceKey,
                title = entry.title,
                quality = entry.quality,
                bytes = mp4.length(),
                ready = true,
                file = mp4,
                hasAudio = true,
                pageNumber = 4,
            ),
        )
        assertFalse(folder.isLegacySilentRifeSource())
        val source = restoreVideoSource(folder)!!
        assertTrue(source.ready)
        assertTrue(source.hasAudio)
        assertEquals("video:part:1280x720", source.key)
        assertEquals(6L, source.bytes)
        assertEquals(4, source.pageNumber)
        assertNull(restoreRifeEntry(entry.folder))
        assertTrue(mp4.isFile)
    }

    @Test
    fun resumesCompletedSegmentsAndTailAfterInterruptedMerge() {
        val entry = task()
        entry.folder.resolve("source.mp4").writeText("source")
        entry.checkpoint()
        val folder = entry.folder
        for (suffix in listOf("0", "1", "tail", "pending", "merging")) {
            folder.resolve("prepared.mp4.$suffix").writeText(suffix)
        }
        val restored = restoreRifeEntry(folder)!!
        assertEquals(entry.key, restored.key)
        assertFalse(restored.ready)
        assertNotNull(restored.error)
        assertEquals("source", restored.original.readText())
        assertTrue(restored.canRetry)
        assertEquals(6L + folder.resolve("info").length(), restored.bytes)
        assertEquals(6L, restored.requiredBytes(100))
        assertEquals("封装中", entry.copy(progress = 100).progressLabel)
    }

    @Test
    fun migratesSharedLegacySourcesAndKeepsResultsAndSegmentsWhenSourceIsRemoved() {
        val entry = task(RifeModel.fromStorage("4.6")!!)
        entry.folder.resolve("info").writeText("key=${entry.key}\ntitle=video\nquality=720P\nmodel=V4_6\n")
        entry.folder.resolve("source.mp4").writeText("source")
        entry.prepared.writeText("published")
        val restored = restoreRifeEntry(entry.folder)!!
        assertTrue(restored.ready)
        assertNull(restored.error)
        val other = task(RifeModel.V4_25_LITE)
        other.checkpoint()
        other.folder.resolve("source.mp4").writeText("duplicate")
        other.folder.resolve("prepared.mp4.0").writeText("segment")
        assertTrue(restoreRifeEntry(other.folder)!!.canRetry)
        assertEquals("source", other.original.readText())
        assertFalse(other.folder.resolve("source.mp4").exists())
        restored.original.parentFile!!.deleteRecursively()
        assertTrue(restoreRifeEntry(entry.folder)!!.ready)
        assertFalse(restoreRifeEntry(other.folder)!!.canRetry)
        assertEquals("segment", other.folder.resolve("prepared.mp4.0").readText())
        other.original.parentFile!!.mkdirs()
        other.original.writeText("downloaded")
        assertTrue(restoreRifeEntry(other.folder)!!.canRetry)
    }

    @Test
    fun retiredModelKeepsOriginalWithoutResumingItsSegments() {
        val entry = task(RifeModel.fromStorage("V4_6")!!)
        entry.folder.saveInfo(entry.key, entry.title, entry.quality, entry.model, intent = RifeTaskIntent.PAUSED)
        entry.folder.resolve("source.mp4").writeText("source")
        entry.folder.resolve("prepared.mp4.0").writeText("part")
        val restored = restoreRifeEntry(entry.folder)!!
        assertFalse(restored.paused)
        assertFalse(restored.canRetry)
        assertEquals("source", restored.original.readText())
    }

    @Test
    fun resumesShortPausePointWithoutCountingItAsAnEntireMinute() {
        val entry = task().copy(durationMs = 20_000)
        entry.checkpoint()
        entry.original.parentFile!!.mkdirs()
        entry.original.writeText("source")
        entry.folder.resolve("prepared.mp4.0").writeBytes(ByteArray(500))
        entry.folder.resolve("prepared.mp4.0.cut").writeText("250 5000\n")
        entry.folder.resolve("prepared.mp4.pending").writeText("unfinished")
        val restored = restoreRifeEntry(entry.folder)!!
        assertTrue(restored.canRetry)
        assertFalse(restored.ready)
        assertEquals(3_500L, restored.requiredBytes(100))
    }

    @Test
    fun reservesMergeSpaceOnlyForMultipleSegmentsAndCreditsSavedWork() {
        val entry = task().copy(durationMs = 90_000)
        assertEquals(6_000L, entry.copy(durationMs = 60_000).requiredBytes(100))
        assertEquals(18_000L, entry.requiredBytes(100))
        entry.folder.resolve("prepared.mp4.0").writeBytes(ByteArray(5_000))
        assertEquals(11_000L, entry.requiredBytes(100))
    }

    @Test
    fun concurrentSaveInfoPreservesMetadataAndExistingSegments() {
        val entry = task()
        entry.original.parentFile!!.mkdirs()
        entry.original.writeText("source")
        entry.folder.resolve("prepared.mp4.0").writeText("seg0")
        entry.folder.saveInfo(entry.key, entry.title, entry.quality, entry.model, entry.durationMs, intent = RifeTaskIntent.RUNNING)

        val threads = 4
        val iterations = 40
        val pool = Executors.newFixedThreadPool(threads)
        val start = CountDownLatch(1)
        try {
            val futures = (0 until threads).map { worker ->
                pool.submit(Callable {
                    start.await(5, TimeUnit.SECONDS)
                    repeat(iterations) { idx ->
                        val intent = if ((worker + idx) % 2 == 0) RifeTaskIntent.PAUSED else RifeTaskIntent.RUNNING
                        entry.folder.saveInfo(
                            entry.key, entry.title, entry.quality, entry.model, entry.durationMs,
                            order = 1L, intent = intent,
                        )
                    }
                })
            }
            start.countDown()
            futures.forEach { it.get(15, TimeUnit.SECONDS) }
        } finally {
            pool.shutdownNow()
        }

        assertTrue("并发写入后 info 元数据不应丢失", entry.folder.resolve("info").isFile)
        val restored = restoreRifeEntry(entry.folder)
        assertNotNull("恢复不应因缺少 info 删除目录", restored)
        assertTrue("已有分段文件应保留", entry.folder.resolve("prepared.mp4.0").isFile)
        assertTrue(
            "不应残留临时 pending 文件",
            entry.folder.listFiles().orEmpty().none { it.name == "pending" || it.name.endsWith(".pending") },
        )
    }

    @Test
    fun legacySilentRifeMigrationPreservesSourceFolderWhenTargetCopyFails() {
        val legacyRoot = temp.newFolder("legacy-rife-fail")
        val targetRoot = temp.newFolder("target-rife-fail")
        val sourceKey = "BV1mig:1:1280x720"
        val legacyFolder = legacyRoot.sourceFolder(sourceKey)
        legacyFolder.mkdirs()
        val srcFile = legacyFolder.resolve("source.mp4").apply { writeText("silent-original-bytes") }
        legacyFolder.resolve("info").writeText("key=$sourceKey\ntitle=旧视频\nquality=720P\nhasAudio=false\n")

        // 预先在目标文件位置放置非空目录，强制 renameTo 与原子 move 失败
        val blockingTarget = targetRoot.rifeOriginalFolder(sourceKey).rifeOriginalFile()
        blockingTarget.mkdirs()
        blockingTarget.resolve("blocker").writeText("busy")

        migrateRifeTasks(legacyRoot, targetRoot)

        assertTrue("复制失败时必须保留旧原片文件", srcFile.isFile)
        assertEquals("silent-original-bytes", srcFile.readText())
        assertTrue("复制失败时必须保留旧原片目录", legacyFolder.isDirectory)
        assertFalse("失败后不应残留 .pending 临时文件", targetRoot.rifeOriginalFolder(sourceKey).resolve("source.mp4.pending").exists())
    }
}
