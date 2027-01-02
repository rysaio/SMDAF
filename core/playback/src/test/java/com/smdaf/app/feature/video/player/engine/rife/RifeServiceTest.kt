package com.smdaf.app.feature.video.player.engine.rife

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.smdaf.app.domain.RifeModel
import com.smdaf.app.feature.video.player.engine.VideoCacheState
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowPowerManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RifeServiceTest {
    private lateinit var app: Application

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        val tasks = RifeTasks.get(app)
        val deadline = System.nanoTime() + 5_000_000_000L
        while (!tasks.restored.isCompleted && System.nanoTime() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        ShadowPowerManager.reset()
        clearRifeState()
    }

    @After
    fun tearDown() {
        clearRifeState()
        ShadowPowerManager.reset()
    }

    @Suppress("UNCHECKED_CAST")
    private fun setRifeState(entries: Map<String, RifeEntry>, sources: Map<String, VideoCacheState>) {
        val tasks = RifeTasks.get(app)
        val itemsField = RifeTasks::class.java.getDeclaredField("items").apply { isAccessible = true }
        (itemsField.get(tasks) as MutableStateFlow<Map<String, RifeEntry>>).value = entries
        val videosField = RifeTasks::class.java.getDeclaredField("videos").apply { isAccessible = true }
        val videos = videosField.get(tasks)
        val srcField = videos.javaClass.getDeclaredField("items").apply { isAccessible = true }
        (srcField.get(videos) as MutableStateFlow<Map<String, VideoCacheState>>).value = sources
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun clearRifeState() {
        setRifeState(emptyMap(), emptyMap())
    }

    @Test
    fun snapshotComputesWakeLockAndLifecycleIndependentlyOfNotification() {
        val recoveringA = RifeEntry(
            key = "BV1a:1:1280x720:4.25-lite",
            title = "视频 A",
            quality = "720P",
            model = RifeModel.V4_25_LITE,
            folder = File(app.cacheDir, "rife/a"),
            progress = 15,
            queued = true,
            recovering = true,
            computing = false,
        )
        val downloadB = VideoCacheState(
            key = "BV1b:1:1920x1080",
            title = "视频 B",
            quality = "1080P",
            bytes = 86L * 1024 * 1024,
            ready = false,
        )
        val recoveringWithDownload = computeRifeServiceSnapshot(listOf(recoveringA), listOf(downloadB))
        assertTrue(recoveringWithDownload.keepServiceAlive)
        assertTrue(recoveringWithDownload.holdWakeLock)
        assertEquals("视频 B", recoveringWithDownload.notification?.title)
        assertTrue(recoveringWithDownload.notification!!.label.contains("下载中"))

        val recoveringOnly = computeRifeServiceSnapshot(listOf(recoveringA), emptyList())
        assertTrue(recoveringOnly.keepServiceAlive)
        assertFalse(recoveringOnly.holdWakeLock)
        assertEquals("视频 A", recoveringOnly.notification?.title)

        val finalizingA = recoveringA.copy(paused = true, computing = true, queued = false, recovering = false)
        val finalizingSnap = computeRifeServiceSnapshot(listOf(finalizingA), emptyList())
        assertTrue(finalizingSnap.keepServiceAlive)
        assertTrue(finalizingSnap.holdWakeLock)
        assertEquals("保存进度中", finalizingSnap.notification?.label)

        val pausedA = finalizingA.copy(computing = false)
        val allPausedSnap = computeRifeServiceSnapshot(listOf(pausedA), emptyList())
        assertFalse(allPausedSnap.keepServiceAlive)
        assertFalse(allPausedSnap.holdWakeLock)
        assertNull(allPausedSnap.notification)

        // M2: RIFE 私有原片下载阶段点击暂停，下载仍在进行中时必须保活前台服务与唤醒锁
        val pausedDownloadingA = recoveringA.copy(paused = true, downloading = true, computing = false, queued = false, recovering = false)
        val pausedDownloadSnap = computeRifeServiceSnapshot(listOf(pausedDownloadingA), emptyList())
        assertTrue(pausedDownloadSnap.keepServiceAlive)
        assertTrue(pausedDownloadSnap.holdWakeLock)
        assertNotNull(pausedDownloadSnap.notification)

        val computingA = recoveringA.copy(computing = true, queued = false, recovering = false, progress = 63, frames = 1200)
        val queuedB = recoveringA.copy(key = "BV1b:1:1280x720:4.25-lite", title = "视频 B", queued = true, recovering = false)
        val computingWithQueue = computeRifeServiceSnapshot(listOf(computingA, queuedB), emptyList())
        assertTrue(computingWithQueue.keepServiceAlive)
        assertTrue(computingWithQueue.holdWakeLock)
        assertNotNull(computingWithQueue.notification)
        assertTrue(computingWithQueue.notification!!.label.contains("另有 1 项排队"))
    }

    @Test
    fun keepsWakeLockWhenRecoveringTaskCoexistsWithIndependentDownload() {
        val taskA = RifeEntry(
            key = "BV1a:1:1280x720:4.25-lite",
            title = "视频 A",
            quality = "720P",
            model = RifeModel.V4_25_LITE,
            folder = File(app.cacheDir, "rife/a"),
            progress = 15,
            queued = true,
            recovering = true,
        )
        val downloadB = VideoCacheState(
            key = "BV1b:1:1920x1080",
            title = "视频 B",
            quality = "1080P",
            bytes = 1024L * 1024L,
            ready = false,
            error = null,
        )
        setRifeState(mapOf(taskA.key to taskA), mapOf(downloadB.key to downloadB))

        val controller = Robolectric.buildService(RifeService::class.java).create()
        shadowOf(Looper.getMainLooper()).idle()
        try {
            val wakeLock = ShadowPowerManager.getLatestWakeLock()
            assertTrue("独立下载 B 进行中时，即使 A 在等待恢复也应保持唤醒锁", wakeLock != null && wakeLock.isHeld)
            assertFalse(shadowOf(controller.get()).isStoppedBySelf)

            // 下载 B 完成后，若仅剩 A 在退避则释放唤醒锁但保活服务
            setRifeState(mapOf(taskA.key to taskA), mapOf(downloadB.key to downloadB.copy(ready = true)))
            assertFalse(wakeLock!!.isHeld)
            assertFalse(shadowOf(controller.get()).isStoppedBySelf)
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun stopsForegroundServiceAfterFinalPausedTaskFinishesShortSegment() {
        val finalizingA = RifeEntry(
            key = "BV1a:1:1280x720:4.25-lite",
            title = "视频 A",
            quality = "720P",
            model = RifeModel.V4_25_LITE,
            folder = File(app.cacheDir, "rife/a"),
            progress = 15,
            paused = true,
            computing = true,
        )
        setRifeState(mapOf(finalizingA.key to finalizingA), emptyMap())

        val controller = Robolectric.buildService(RifeService::class.java).create()
        shadowOf(Looper.getMainLooper()).idle()
        try {
            val wakeLock = ShadowPowerManager.getLatestWakeLock()
            assertTrue(wakeLock != null && wakeLock.isHeld)
            assertFalse(shadowOf(controller.get()).isStoppedBySelf)
            assertTrue(RifeService.isActive)

            // 短段提交结束后 computing 变为 false，应释放唤醒锁并退出前台服务
            setRifeState(mapOf(finalizingA.key to finalizingA.copy(computing = false)), emptyMap())
            assertFalse(wakeLock!!.isHeld)
            assertTrue(shadowOf(controller.get()).isStoppedBySelf)
            assertFalse(RifeService.isActive)
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun stopsForegroundServiceWhenAllTasksPausedAndNoDownloads() {
        val pausedA = RifeEntry(
            key = "BV1a:1:1280x720:4.25-lite",
            title = "视频 A",
            quality = "720P",
            model = RifeModel.V4_25_LITE,
            folder = File(app.cacheDir, "rife/a"),
            progress = 15,
            paused = true,
            computing = false,
        )
        setRifeState(mapOf(pausedA.key to pausedA), emptyMap())

        val controller = Robolectric.buildService(RifeService::class.java).create()
        shadowOf(Looper.getMainLooper()).idle()
        try {
            assertTrue("所有任务均已暂停且无下载时，应释放前台服务", shadowOf(controller.get()).isStoppedBySelf)
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun foregroundNotificationRequestsImmediateDisplayOnApi31Plus() {
        val running = RifeEntry(
            key = "BV1i:1:1280x720:4.25-lite",
            title = "视频 I",
            quality = "720P",
            model = RifeModel.V4_25_LITE,
            folder = File(app.cacheDir, "rife/i"),
            progress = 12,
            computing = true,
        )
        setRifeState(mapOf(running.key to running), emptyMap())

        val controller = Robolectric.buildService(RifeService::class.java).create()
        shadowOf(Looper.getMainLooper()).idle()
        try {
            val notification = shadowOf(controller.get()).lastForegroundNotification
            assertNotNull(notification)
            val behaviorField = android.app.Notification::class.java.getDeclaredField("mFgsDeferBehavior").apply {
                isAccessible = true
            }
            assertEquals(
                android.app.Notification.FOREGROUND_SERVICE_IMMEDIATE,
                behaviorField.getInt(notification),
            )
        } finally {
            controller.destroy()
        }
    }
}
