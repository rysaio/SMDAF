package com.smdaf.app.feature.update

import android.app.Application
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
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
) : AndroidViewModel(application) {
    private val updates = GitHubAppUpdates(application)
    private val preferences = AppUpdatePreferences(application)
    private var downloadJob: Job? = null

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
        viewModelScope.launch {
            val found = try {
                withTimeoutOrNull(8_000) { updates.findUpdate(currentVersion) }
            } catch (e: IOException) {
                Log.w("AppUpdate", "Release check failed", e)
                null
            } catch (e: XmlPullParserException) {
                Log.w("AppUpdate", "Release feed could not be read", e)
                null
            }
            release = found
            val tag = found?.tag ?: return@launch
            skipped = preferences.isSkipped(tag)
            dialogOpen = !skipped && !preferences.isDeferred(tag)
        }
    }

    fun openDialog() {
        if (hasUpdate) dialogOpen = true
    }

    fun later() {
        dialogOpen = false
        val tag = release?.tag ?: return
        if (download == UpdateDownload.Downloading) cancelDownload()
        preferences.defer(tag)
    }

    fun skip() {
        dialogOpen = false
        val tag = release?.tag ?: return
        if (download == UpdateDownload.Downloading) cancelDownload()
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
                UpdateDownload.Failed
            }
        }
    }

    fun cancelDownload() {
        downloadJob?.cancel()
        downloadJob = null
        download = UpdateDownload.Available
    }
}
