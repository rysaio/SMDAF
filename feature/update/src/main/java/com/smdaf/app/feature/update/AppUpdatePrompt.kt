package com.smdaf.app.feature.update

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import androidx.core.text.HtmlCompat

@Composable
internal fun AppUpdatePrompt(updater: AppUpdateViewModel, currentVersion: String) {
    val release = updater.release ?: return
    if (!updater.dialogOpen) return
    val download = updater.download
    val context = LocalContext.current
    var launchFailed by remember(release.tag) { mutableStateOf(false) }

    fun launch(action: () -> Unit): Boolean {
        launchFailed = try {
            action()
            false
        } catch (_: ActivityNotFoundException) {
            true
        } catch (_: SecurityException) {
            true
        } catch (_: IllegalArgumentException) {
            true
        }
        return !launchFailed
    }

    val installLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {}

    fun install() {
        val ready = updater.download as? UpdateDownload.Ready ?: return
        if (!ready.apk.isFile) {
            launchFailed = true
            updater.onDownloadedFileMissing()
            return
        }
        launch {
            val apk = FileProvider.getUriForFile(context, "${context.packageName}.updates", ready.apk)
            installLauncher.launch(
                Intent(Intent.ACTION_VIEW)
                    .setDataAndType(apk, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
            )
        }
    }

    val installPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        if (context.packageManager.canRequestPackageInstalls()) {
            install()
        }
    }
    val notes = remember(release) {
        release.notesText?.trim()?.takeIf { it.isNotEmpty() }
            ?: release.notesHtml.trim().takeIf { it.isNotEmpty() && !it.equals("No content.", ignoreCase = true) }
                ?.let { raw ->
                    if ('<' in raw && '>' in raw) {
                        HtmlCompat.fromHtml(raw, HtmlCompat.FROM_HTML_MODE_COMPACT).toString().trim()
                    } else {
                        raw
                    }
                }
                .orEmpty()
    }
    val sourceLabelRes = when (release.source) {
        UpdateSource.CNB -> R.string.app_update_source_cnb
        UpdateSource.GITHUB -> R.string.app_update_source_github
    }
    val detailsLabelRes = when (release.source) {
        UpdateSource.CNB -> R.string.app_update_details_cnb
        UpdateSource.GITHUB -> R.string.app_update_details
    }

    AlertDialog(
        onDismissRequest = updater::dismissDialog,
        title = { Text(stringResource(R.string.app_update_title, release.versionName)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(stringResource(R.string.app_update_current_version, currentVersion))
                Text(
                    text = stringResource(sourceLabelRes),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                release.sizeBytes?.let { size ->
                    Text(stringResource(R.string.app_update_download_size, Formatter.formatShortFileSize(context, size)))
                }
                when (download) {
                    UpdateDownload.Downloading -> {
                        Text(stringResource(R.string.app_update_downloading))
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    is UpdateDownload.Ready -> Text(stringResource(R.string.app_update_ready))
                    UpdateDownload.Failed -> Text(
                        stringResource(R.string.app_update_download_failed),
                        color = MaterialTheme.colorScheme.error,
                    )
                    UpdateDownload.Available -> Unit
                }
                if (launchFailed) {
                    Text(
                        stringResource(R.string.app_update_launch_failed),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (notes.isNotEmpty()) Text(notes)
                TextButton(onClick = {
                    launch { context.startActivity(Intent(Intent.ACTION_VIEW, release.pageUrl.toString().toUri())) }
                }) {
                    Text(stringResource(detailsLabelRes))
                }
            }
        },
        confirmButton = {
            when (download) {
                UpdateDownload.Available -> TextButton(onClick = updater::startDownload) {
                    Text(stringResource(R.string.app_update_download))
                }
                UpdateDownload.Failed -> TextButton(onClick = updater::startDownload) {
                    Text(stringResource(R.string.app_update_retry))
                }
                is UpdateDownload.Ready -> TextButton(onClick = {
                    if (context.packageManager.canRequestPackageInstalls()) {
                        install()
                    } else {
                        launch {
                            installPermission.launch(
                                Intent(
                                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                    Uri.fromParts("package", context.packageName, null),
                                ),
                            )
                        }
                    }
                }) {
                    Text(stringResource(R.string.app_update_install))
                }
                UpdateDownload.Downloading -> TextButton(onClick = updater::dismissDialog) {
                    Text(stringResource(R.string.app_update_later))
                }
            }
        },
        dismissButton = {
            if (download == UpdateDownload.Downloading) {
                TextButton(onClick = updater::cancelDownload) {
                    Text(stringResource(R.string.app_update_cancel_download))
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = updater::dismissDialog) {
                        Text(stringResource(R.string.app_update_later))
                    }
                    TextButton(onClick = updater::skip) {
                        Text(stringResource(R.string.app_update_skip))
                    }
                }
            }
        },
    )
}
