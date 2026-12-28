package com.smdaf.app.feature.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.smdaf.app.domain.LogExportScope
import com.smdaf.app.ui.components.smdafNeutralButtonColors
import java.io.File
import kotlin.math.roundToInt

@Composable
internal fun DiagnosticsSettingsSection(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
    onOpenPlayerDiagnostics: () -> Unit,
) {
    val context = LocalContext.current
    var showExportSheet by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxWidth()) {
        SettingsGroupCard(title = "问题排查") {
            SettingsCardSwitchRow(
                title = "详细运行日志",
                subtitle = "仅保存在本地，记录更多排查信息，隐藏账号凭据与观看内容",
                checked = state.settings.detailedLoggingEnabled,
                onCheckedChange = viewModel::setDetailedLoggingEnabled,
            )
            SettingsCardDivider()
            SettingsCardValueRow(
                title = "导出日志",
                subtitle = "默认导出崩溃摘要，详细错误记录需另选",
                onClick = { showExportSheet = true },
            )
            SettingsCardDivider()
            SettingsCardValueRow(
                title = "播放器诊断",
                subtitle = "出现黑屏、卡顿或画质切换失败时用于排查问题",
                onClick = onOpenPlayerDiagnostics,
            )
        }
    }

    if (showExportSheet) {
        SettingsSingleChoiceSheet(
            title = "导出日志",
            options = LogExportScope.entries.map { scope ->
                SettingsChoiceOption(
                    value = scope,
                    label = scope.label,
                    description = scope.description,
                )
            },
            selected = LogExportScope.CRASH_SUMMARY,
            onSelect = { scope ->
                viewModel.exportLog(scope) { file ->
                    shareDiagnosticsFile(
                        context = context,
                        file = file,
                        onError = viewModel::showMessage,
                    )
                }
            },
            onDismiss = { showExportSheet = false },
        )
    }
}

@Composable
internal fun PlayerDiagnosticsSection(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val isDark = colors.background.luminance() < 0.5f
    val diag = state.playerDiagnostics
    val settings = state.settings
    val codec = state.deviceCodecReport

    LaunchedEffect(Unit) {
        viewModel.refreshPlayerDiagnostics()
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        SettingsGroupCard(title = "实时播放状态") {
            SettingsKeyValueRow(
                label = "当前内核",
                value = diag.engineLabel.ifBlank { settings.playerEngine.shortLabel },
                emphasizeValue = true,
            )
            SettingsCardDivider()
            SettingsKeyValueRow(
                label = "播放状态",
                value = diag.playbackState.ifBlank { "空闲" },
                emphasizeValue = true,
            )
            if (diag.resolution.isNotBlank()) {
                SettingsCardDivider()
                SettingsKeyValueRow(label = "画面分辨率", value = diag.resolution)
            }
            if (diag.positionLabel.isNotBlank()) {
                SettingsCardDivider()
                SettingsKeyValueRow(label = "播放进度", value = diag.positionLabel)
            }
            if (diag.surfaceAndMode.isNotBlank()) {
                SettingsCardDivider()
                SettingsKeyValueRow(label = "运行模式", value = diag.surfaceAndMode)
            }
            if (diag.queueAndCacheSummary.isNotBlank()) {
                SettingsCardDivider()
                SettingsKeyValueRow(label = "队列与缓存", value = diag.queueAndCacheSummary)
            }
            diag.lastError?.takeIf { it.isNotBlank() }?.let { err ->
                SettingsCardDivider()
                SettingsKeyValueRow(
                    label = "最近错误",
                    value = err,
                    emphasizeValue = true,
                )
            }
        }

        SettingsGroupCard(title = "当前播放配置") {
            SettingsKeyValueRow(label = "优先编码", value = settings.videoCodecPreference.label)
            SettingsCardDivider()
            SettingsKeyValueRow(
                label = "线路与画质",
                value = buildList {
                    if (settings.preferOfficialUposCdn) add("官方 CDN")
                    if (settings.enableWebPlayinfoFallback) add("网页补取")
                }.ifEmpty { listOf("默认") }.joinToString(" · "),
            )
            SettingsCardDivider()
            SettingsKeyValueRow(
                label = "补帧状态",
                value = buildList {
                    if (settings.frameInterpolationEnabled) add("MEMC 60fps")
                    if (settings.rifeEnabled) add("RIFE ${settings.rifeModel.label}")
                }.ifEmpty { listOf("关闭") }.joinToString(" · "),
            )
            SettingsCardDivider()
            SettingsKeyValueRow(label = "小窗模式", value = settings.miniPlayerMode.label)
            SettingsCardDivider()
            SettingsKeyValueRow(
                label = "后台播放",
                value = when {
                    !settings.backgroundPlayback -> "关闭"
                    settings.backgroundKeepVideoStream -> "开启（维持视频流）"
                    else -> "开启（仅音频）"
                },
            )
        }

        SettingsGroupCard(title = "设备硬解能力") {
            val displaySummary = buildList {
                add("${codec.maxDisplayRefreshRate.roundToInt()}Hz")
                if (codec.supportsHdr10Pipeline) add("HDR10")
                if (codec.supportsDolbyVisionPipeline) add("杜比视界")
            }.joinToString(" · ")
            SettingsKeyValueRow(label = "显示能力", value = displaySummary)
            SettingsCardDivider()
            SettingsKeyValueRow(
                label = "AV1",
                value = buildString {
                    append(codec.av1.statusBadge)
                    if (codec.av1.supports10BitHardware) append(" · 10bit")
                },
                emphasizeValue = codec.av1.hardwareSupported,
            )
            SettingsCardDivider()
            SettingsKeyValueRow(
                label = "HEVC (H.265)",
                value = buildString {
                    append(codec.hevc.statusBadge)
                    if (codec.hevc.supports10BitHardware) append(" · 10bit")
                },
                emphasizeValue = codec.hevc.hardwareSupported,
            )
            SettingsCardDivider()
            SettingsKeyValueRow(
                label = "AVC (H.264)",
                value = buildString {
                    append(codec.avc.statusBadge)
                    if (codec.avc.supports10BitHardware) append(" · 10bit")
                },
                emphasizeValue = codec.avc.hardwareSupported,
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Button(
                onClick = {
                    val report = viewModel.buildPlayerDiagnosticsReportText()
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    clipboard?.setPrimaryClip(ClipData.newPlainText("SMDAF 播放器诊断报告", report))
                    viewModel.showMessage("已复制诊断报告")
                },
                shape = CircleShape,
                colors = smdafNeutralButtonColors(),
            ) {
                Text("复制诊断报告")
            }
            OutlinedButton(
                onClick = viewModel::refreshPlayerDiagnostics,
                shape = CircleShape,
                colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.onSurface),
                border = BorderStroke(1.dp, if (isDark) Color.White.copy(alpha = 0.22f) else colors.outline),
            ) {
                Text("刷新")
            }
            if (diag.recentEvents.isNotEmpty()) {
                OutlinedButton(
                    onClick = viewModel::clearPlayerDiagnostics,
                    shape = CircleShape,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.onSurface),
                    border = BorderStroke(1.dp, if (isDark) Color.White.copy(alpha = 0.22f) else colors.outline),
                ) {
                    Text("清空")
                }
            }
        }

        if (diag.recentEvents.isNotEmpty()) {
            SettingsGroupCard(title = "近期播放追踪") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    diag.recentEvents.asReversed().forEach { line ->
                        Text(
                            text = line,
                            fontSize = 11.5.sp,
                            lineHeight = 16.sp,
                            fontFamily = FontFamily.Monospace,
                            color = colors.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

private fun shareDiagnosticsFile(
    context: Context,
    file: File,
    onError: (String) -> Unit,
) {
    runCatching {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, file.name)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(shareIntent, "导出日志").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }.onFailure { error ->
        onError(error.message ?: "无法调起系统分享")
    }
}
