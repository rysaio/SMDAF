package com.smdaf.app.feature.update

import android.app.Application
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import org.xmlpull.v1.XmlPullParserException
import java.io.File
import java.io.IOException

class AppUpdateFileProvider : FileProvider()

internal sealed interface UpdateDownload {
    data object Available : UpdateDownload
    data object Downloading : UpdateDownload
    data object Failed : UpdateDownload
    data class Ready(val apk: File) : UpdateDownload
}

internal class AppUpdateViewModel(
    application: Application,
    private val currentVersion: String,
    private val clock: () -> Long = SystemClock::elapsedRealtime,
) : AndroidViewModel(application) {
    private val updates = GitHubAppUpdates(application)
    private val preferences = AppUpdatePreferences(application)
    private var checkJob: Job? = null
    private var downloadJob: Job? = null
    private var lastCheckedAtMs: Long = 0L

    var release by mutableStateOf<AppRelease?>(null)
        private set
    var dialogOpen by mutableStateOf(false)
        private set
    var skipped by mutableStateOf(false)
        private set
    var download by mutableStateOf<UpdateDownload>(UpdateDownload.Available)
        private set

    val hasUpdate: Boolean get() = release != null && !skipped

    init {
        checkForUpdate(force = true)
    }

    fun checkForUpdate(force: Boolean = false) {
        if (checkJob?.isActive == true || download == UpdateDownload.Downloading) return
        val now = clock()
        if (!force && lastCheckedAtMs > 0L && now - lastCheckedAtMs < CHECK_COOLDOWN_MS) return
        checkJob = viewModelScope.launch {
            val found = try {
                withTimeout(CHECK_TIMEOUT_MS) { updates.findUpdate(currentVersion) }
            } catch (e: TimeoutCancellationException) {
                Log.w("AppUpdate", "Release check timed out", e)
                return@launch
            } catch (e: IOException) {
                Log.w("AppUpdate", "Release check failed", e)
                return@launch
            } catch (e: XmlPullParserException) {
                Log.w("AppUpdate", "Release feed could not be read", e)
                return@launch
            }
            lastCheckedAtMs = clock()
            if (found == null) {
                if (download != UpdateDownload.Downloading) {
                    updates.clearCache()
                    release = null
                    skipped = false
                    dialogOpen = false
                    download = UpdateDownload.Available
                }
                return@launch
            }
            if (found.tag != release?.tag) {
                if (release != null) updates.clearCache()
                release = found
                download = UpdateDownload.Available
            }
            skipped = preferences.isSkipped(found.tag)
            if (skipped) {
                updates.clearCache()
                download = UpdateDownload.Available
            }
        }
    }

    private companion object {
        const val CHECK_TIMEOUT_MS = 15_000L
        const val CHECK_COOLDOWN_MS = 30_000L
    }

    fun openDialog() {
        if (hasUpdate) dialogOpen = true
    }

    fun later() {
        dialogOpen = false
        if (download == UpdateDownload.Downloading) cancelDownload()
    }

    fun skip() {
        dialogOpen = false
        val tag = release?.tag ?: return
        clearDownloaded()
        preferences.skip(tag)
        skipped = true
    }

    fun startDownload() {
        val selected = release ?: return
        if (download == UpdateDownload.Downloading) return
        download = UpdateDownload.Downloading
        downloadJob = viewModelScope.launch {
            download = try {
                UpdateDownload.Ready(updates.download(selected))
            } catch (e: IOException) {
                Log.w("AppUpdate", "APK download failed", e)
                updates.clearCache()
                UpdateDownload.Failed
            }
        }
    }

    fun cancelDownload() {
        clearDownloaded()
    }

    fun clearDownloaded() {
        val job = downloadJob
        downloadJob = null
        job?.cancel()
        download = UpdateDownload.Available
        viewModelScope.launch {
            job?.join()
            updates.clearCache()
        }
    }
}
