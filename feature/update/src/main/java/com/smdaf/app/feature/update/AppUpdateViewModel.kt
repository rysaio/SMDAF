package com.smdaf.app.feature.update

import android.app.Application
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.smdaf.app.domain.UpdateChannel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import org.xmlpull.v1.XmlPullParserException
import java.io.File
import java.io.IOException

class AppUpdateFileProvider : FileProvider()

enum class ManualUpdateCheckResult {
    OPENED_DIALOG,
    UP_TO_DATE,
    FAILED,
}

internal sealed interface UpdateDownload {
    data object Available : UpdateDownload
    data object Downloading : UpdateDownload
    data object Failed : UpdateDownload
    data class Ready(val apk: File) : UpdateDownload
}

internal class AppUpdateViewModel internal constructor(
    private val currentVersion: String,
    private val findUpdate: suspend (String, UpdateChannel) -> AppRelease?,
    private val findDownloadedApk: suspend (AppRelease) -> File?,
    private val downloadRelease: suspend (AppRelease) -> File,
    private val clearCache: suspend () -> Unit,
    private val isSkipped: (String) -> Boolean,
    private val markSkipped: (String) -> Unit,
    private val clearSkipped: (String) -> Unit,
) : ViewModel() {
    constructor(
        application: Application,
        currentVersion: String,
    ) : this(
        currentVersion = currentVersion,
        updates = GitHubAppUpdates(application),
        preferences = AppUpdatePreferences(application),
    )

    private constructor(
        currentVersion: String,
        updates: GitHubAppUpdates,
        preferences: AppUpdatePreferences,
    ) : this(
        currentVersion = currentVersion,
        findUpdate = updates::findUpdate,
        findDownloadedApk = updates::findDownloadedApk,
        downloadRelease = updates::download,
        clearCache = updates::clearCache,
        isSkipped = preferences::isSkipped,
        markSkipped = preferences::skip,
        clearSkipped = preferences::clearSkip,
    )

    private var startupChecked = false
    private var currentChannel: UpdateChannel = UpdateChannel.BETA
    private var checkJob: Job? = null
    private var downloadJob: Job? = null

    var release by mutableStateOf<AppRelease?>(null)
        private set
    var dialogOpen by mutableStateOf(false)
        private set
    var skipped by mutableStateOf(false)
        private set
    var checking by mutableStateOf(false)
        private set
    var download by mutableStateOf<UpdateDownload>(UpdateDownload.Available)
        private set

    val hasUpdate: Boolean get() = release != null && !skipped

    fun onChannelObserved(channel: UpdateChannel) {
        currentChannel = channel
        if (!startupChecked) {
            startupChecked = true
            checkOnStartup(channel)
            return
        }
        val existing = release
        if (existing != null && !existing.matchesChannel(channel) && download != UpdateDownload.Downloading) {
            release = null
            skipped = false
            dialogOpen = false
            download = UpdateDownload.Available
            viewModelScope.launch { clearCache() }
        }
    }

    private fun checkOnStartup(channel: UpdateChannel) {
        if (checkJob?.isActive == true || download == UpdateDownload.Downloading) return
        checkJob = viewModelScope.launch {
            val found = try {
                withTimeout(CHECK_TIMEOUT_MS) { findUpdate(currentVersion, channel) }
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
            if (currentChannel != channel) return@launch
            applyFoundRelease(found, manual = false)
        }
    }

    fun checkManually(
        channel: UpdateChannel = currentChannel,
        onResult: (ManualUpdateCheckResult) -> Unit = {},
    ) {
        currentChannel = channel
        if (download == UpdateDownload.Downloading && release != null) {
            dialogOpen = true
            onResult(ManualUpdateCheckResult.OPENED_DIALOG)
            return
        }
        if (checking) return
        checkJob?.cancel()
        checking = true
        checkJob = viewModelScope.launch {
            try {
                val found = withTimeout(CHECK_TIMEOUT_MS) { findUpdate(currentVersion, channel) }
                applyFoundRelease(found, manual = true)
                onResult(if (found != null) ManualUpdateCheckResult.OPENED_DIALOG else ManualUpdateCheckResult.UP_TO_DATE)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("AppUpdate", "Manual release check failed", e)
                onResult(ManualUpdateCheckResult.FAILED)
            } finally {
                checking = false
            }
        }
    }

    private suspend fun applyFoundRelease(found: AppRelease?, manual: Boolean) {
        if (found == null) {
            if (download != UpdateDownload.Downloading) {
                clearCache()
                release = null
                skipped = false
                dialogOpen = false
                download = UpdateDownload.Available
            }
            return
        }
        if (found.tag != release?.tag && download != UpdateDownload.Downloading) {
            if (release != null) clearCache()
        }
        release = found
        if (manual) {
            clearSkipped(found.tag)
            skipped = false
        } else {
            skipped = isSkipped(found.tag)
        }
        if (skipped) {
            if (download != UpdateDownload.Downloading) {
                clearCache()
                download = UpdateDownload.Available
            }
            return
        }
        if (download != UpdateDownload.Downloading) {
            val cached = findDownloadedApk(found)
            download = if (cached != null) UpdateDownload.Ready(cached) else UpdateDownload.Available
        }
        if (manual) dialogOpen = true
    }

    fun openDialog() {
        val current = release ?: return
        if (!hasUpdate) return
        val ready = download as? UpdateDownload.Ready
        if (ready != null && !ready.apk.isFile) {
            download = UpdateDownload.Available
        }
        dialogOpen = true
        if (download == UpdateDownload.Available) {
            viewModelScope.launch {
                val cached = findDownloadedApk(current)
                if (cached != null && release?.tag == current.tag && download == UpdateDownload.Available) {
                    download = UpdateDownload.Ready(cached)
                }
            }
        }
    }

    fun dismissDialog() {
        dialogOpen = false
    }

    fun skip() {
        dialogOpen = false
        val tag = release?.tag ?: return
        cancelDownload()
        markSkipped(tag)
        skipped = true
    }

    fun startDownload() {
        val selected = release ?: return
        if (download == UpdateDownload.Downloading) return
        download = UpdateDownload.Downloading
        lateinit var job: Job
        job = viewModelScope.launch {
            try {
                val apk = downloadRelease(selected)
                if (downloadJob === job) {
                    download = UpdateDownload.Ready(apk)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                if (downloadJob === job && isActive) {
                    Log.w("AppUpdate", "APK download failed", e)
                    clearCache()
                    download = UpdateDownload.Failed
                }
            } finally {
                if (downloadJob === job) downloadJob = null
            }
        }
        downloadJob = job
    }

    fun cancelDownload() {
        val job = downloadJob
        downloadJob = null
        job?.cancel()
        download = UpdateDownload.Available
        viewModelScope.launch {
            job?.join()
            clearCache()
        }
    }

    fun onDownloadedFileMissing() {
        if (download != UpdateDownload.Downloading) {
            download = UpdateDownload.Available
            viewModelScope.launch { clearCache() }
        }
    }

    private companion object {
        const val CHECK_TIMEOUT_MS = 15_000L
    }
}
