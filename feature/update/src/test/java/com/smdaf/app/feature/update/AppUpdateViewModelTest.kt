package com.smdaf.app.feature.update

import com.smdaf.app.domain.UpdateChannel
import com.smdaf.app.testing.MainDispatcherRule
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files

@OptIn(ExperimentalCoroutinesApi::class)
class AppUpdateViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun startupChecksOnceWithoutPopupAndChannelSwitchClearsIncompatibleUpdate() = runTest {
        val betaRelease = AppRelease(tag = "v0.2.11-beta", prerelease = true)
        var checks = 0
        var clears = 0
        val vm = AppUpdateViewModel(
            currentVersion = "0.2.10-rc.3",
            findUpdate = { _, channel ->
                checks += 1
                if (channel == UpdateChannel.BETA) betaRelease else null
            },
            findDownloadedApk = { null },
            downloadRelease = { error("unused") },
            clearCache = { clears += 1 },
            isSkipped = { false },
            markSkipped = {},
            clearSkipped = {},
        )

        vm.onChannelObserved(UpdateChannel.BETA)
        advanceUntilIdle()
        assertEquals(1, checks)
        assertTrue(vm.hasUpdate)
        assertFalse(vm.dialogOpen)

        vm.onChannelObserved(UpdateChannel.BETA)
        advanceUntilIdle()
        assertEquals(1, checks)

        vm.onChannelObserved(UpdateChannel.STABLE)
        advanceUntilIdle()
        assertEquals(1, checks)
        assertFalse(vm.hasUpdate)
        assertNull(vm.release)
        assertEquals(1, clears)
    }

    @Test
    fun manualCheckHandlesUpToDateSkippedAndErrors() = runTest {
        val release = AppRelease(tag = "v0.2.11-beta", prerelease = true)
        var skippedTag: String? = "v0.2.11-beta"
        var failNext = false
        val vm = AppUpdateViewModel(
            currentVersion = "0.2.10-rc.3",
            findUpdate = { _, channel ->
                if (failNext) throw IOException("offline")
                if (channel == UpdateChannel.BETA) release else null
            },
            findDownloadedApk = { null },
            downloadRelease = { error("unused") },
            clearCache = {},
            isSkipped = { skippedTag == it },
            markSkipped = { skippedTag = it },
            clearSkipped = { if (skippedTag == it) skippedTag = null },
        )

        vm.onChannelObserved(UpdateChannel.BETA)
        advanceUntilIdle()
        assertFalse(vm.hasUpdate)

        var result: ManualUpdateCheckResult? = null
        vm.checkManually(UpdateChannel.STABLE) { result = it }
        advanceUntilIdle()
        assertEquals(ManualUpdateCheckResult.UP_TO_DATE, result)
        assertFalse(vm.dialogOpen)

        vm.checkManually(UpdateChannel.BETA) { result = it }
        advanceUntilIdle()
        assertEquals(ManualUpdateCheckResult.OPENED_DIALOG, result)
        assertTrue(vm.dialogOpen)
        assertTrue(vm.hasUpdate)
        assertNull(skippedTag)

        vm.dismissDialog()
        failNext = true
        vm.checkManually(UpdateChannel.BETA) { result = it }
        advanceUntilIdle()
        assertEquals(ManualUpdateCheckResult.FAILED, result)
    }

    @Test
    fun backgroundDownloadContinuesOnDismissCompletesSilentlyAndCancelsCleanly() = runTest {
        val dir = Files.createTempDirectory(File("build").toPath(), "update-vm").toFile()
        val apkFile = dir.resolve("update.apk").apply { writeText("apk") }
        try {
            val release = AppRelease(tag = "v0.2.11-beta")
            val gate = CompletableDeferred<File>()
            var clears = 0
            val vm = AppUpdateViewModel(
                currentVersion = "0.2.10-rc.3",
                findUpdate = { _, _ -> release },
                findDownloadedApk = { null },
                downloadRelease = { gate.await() },
                clearCache = { clears += 1 },
                isSkipped = { false },
                markSkipped = {},
                clearSkipped = {},
            )

            vm.onChannelObserved(UpdateChannel.BETA)
            advanceUntilIdle()
            vm.openDialog()
            vm.startDownload()
            assertEquals(UpdateDownload.Downloading, vm.download)

            // 退出下载弹窗继续后台下载
            vm.dismissDialog()
            assertFalse(vm.dialogOpen)
            assertEquals(UpdateDownload.Downloading, vm.download)
            assertEquals(0, clears)

            // 后台下完不弹窗，再次打开弹窗即呈已下载好状态
            gate.complete(apkFile)
            advanceUntilIdle()
            assertFalse(vm.dialogOpen)
            assertEquals(UpdateDownload.Ready(apkFile), vm.download)

            vm.openDialog()
            assertTrue(vm.dialogOpen)
            assertEquals(UpdateDownload.Ready(apkFile), vm.download)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun cancelDownloadStopsAndClearsCacheWithoutMarkingFailed() = runTest {
        val release = AppRelease(tag = "v0.2.11-beta")
        val started = CompletableDeferred<Unit>()
        var clears = 0
        val vm = AppUpdateViewModel(
            currentVersion = "0.2.10-rc.3",
            findUpdate = { _, _ -> release },
            findDownloadedApk = { null },
            downloadRelease = {
                started.complete(Unit)
                try {
                    CompletableDeferred<File>().await()
                } catch (_: CancellationException) {
                    throw IOException("Canceled")
                }
            },
            clearCache = { clears += 1 },
            isSkipped = { false },
            markSkipped = {},
            clearSkipped = {},
        )

        vm.onChannelObserved(UpdateChannel.BETA)
        advanceUntilIdle()
        vm.openDialog()
        vm.startDownload()
        started.await()

        vm.cancelDownload()
        advanceUntilIdle()

        assertEquals(UpdateDownload.Available, vm.download)
        assertTrue(clears >= 1)
    }
}
