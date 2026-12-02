package com.smdaf.app.feature.settings

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smdaf.app.core.settings.SettingsStore
import com.smdaf.app.domain.PlayerAspectMode
import com.smdaf.app.ui.components.MessagePanel
import com.smdaf.app.ui.designsystem.SmdafIcons
import kotlin.math.abs
import kotlin.math.roundToInt

private data class FontPreset(val label: String, val scale: Float)

private val FONT_PRESETS = listOf(
    FontPreset("小", 0.88f),
    FontPreset("标准", 1.00f),
    FontPreset("偏大", 1.12f),
    FontPreset("大", 1.24f),
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onBack: () -> Unit,
    onLogin: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val settings = state.settings
    val context = LocalContext.current
    var endpoint by rememberSaveable { mutableStateOf("") }
    var model by rememberSaveable { mutableStateOf("") }
    var apiKey by rememberSaveable { mutableStateOf("") }
    var sliderFontScale by remember { mutableFloatStateOf(settings.fontScale) }
    var sliderPlayerVolume by remember { mutableFloatStateOf(settings.playerVolume) }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            viewModel.setNotificationsEnabled(true)
        } else {
            viewModel.setNotificationsEnabled(false)
            viewModel.showMessage("系统未授予通知权限，可在系统设置中开启")
        }
    }

    LaunchedEffect(settings.aiEndpoint, settings.aiModel) {
        endpoint = settings.aiEndpoint
        model = settings.aiModel
    }
    LaunchedEffect(settings.fontScale) {
        sliderFontScale = settings.fontScale
    }
    LaunchedEffect(settings.playerVolume) {
        sliderPlayerVolume = settings.playerVolume
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("设置") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            SmdafIcons.Back,
                            contentDescription = "返回",
                        )
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            state.message?.let { message ->
                item {
                    MessagePanel(
                        title = "设置提示",
                        detail = message,
                        actionLabel = "关闭",
                        onAction = viewModel::clearMessage,
                    )
                }
            }
            item {
                SettingsGroupCard(title = "账号管理") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = if (state.loggedIn) state.accountName else "未登录 B 站账号",
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(
                                text = if (state.loggedIn) "已同步关注动态与评论权限" else "登录后可查看关注更新和个人动态",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (state.loggedIn) {
                            OutlinedButton(onClick = viewModel::logout) {
                                Text("退出登录")
                            }
                        } else {
                            Button(onClick = onLogin) {
                                Text("登录 B 站")
                            }
                        }
                    }
                }
            }
            item {
                SettingsGroupCard(title = "显示与字号") {
                    val percent = (sliderFontScale * 100f).roundToInt()
                    val presetLabel = fontScaleLabel(sliderFontScale)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "全应用字体大小",
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            text = "$presetLabel · $percent%",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 10.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Column(Modifier.padding(12.dp)) {
                            Text(
                                text = "示例标题：哔哩哔哩视频播放界面默认字号效果预览",
                                fontSize = (15f * (sliderFontScale / settings.fontScale.coerceAtLeast(0.01f))).sp,
                                lineHeight = (21f * (sliderFontScale / settings.fontScale.coerceAtLeast(0.01f))).sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = "标题、简介与列表文字字号预览",
                                fontSize = (13f * (sliderFontScale / settings.fontScale.coerceAtLeast(0.01f))).sp,
                                lineHeight = (18f * (sliderFontScale / settings.fontScale.coerceAtLeast(0.01f))).sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Slider(
                        value = sliderFontScale,
                        onValueChange = { sliderFontScale = it },
                        onValueChangeFinished = { viewModel.updateFontScale(sliderFontScale) },
                        valueRange = SettingsStore.MIN_FONT_SCALE..SettingsStore.MAX_FONT_SCALE,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        FONT_PRESETS.forEach { preset ->
                            FilterChip(
                                selected = abs(settings.fontScale - preset.scale) < 0.03f,
                                onClick = {
                                    sliderFontScale = preset.scale
                                    viewModel.updateFontScale(preset.scale)
                                },
                                label = { Text(preset.label) },
                            )
                        }
                    }
                }
            }
            item {
                SettingsGroupCard(title = "播放设置") {
                    SettingsSwitchRow(
                        title = "进入视频直接播放",
                        subtitle = "点开视频详情页后自动起播，关闭则停留在封面等待手动播放",
                        checked = settings.autoPlayOnOpen,
                        onCheckedChange = viewModel::setAutoPlayOnOpen,
                    )
                    HorizontalDivider(Modifier.padding(vertical = 10.dp))
                    SettingsSwitchRow(
                        title = "退出视频保留迷你播放条",
                        subtitle = "播放中退出视频页时在底部开启 MiniPlayer 继续播放",
                        checked = settings.miniPlayerOnExit,
                        onCheckedChange = viewModel::setMiniPlayerOnExit,
                    )
                    HorizontalDivider(Modifier.padding(vertical = 10.dp))
                    SettingsSwitchRow(
                        title = "后台播放",
                        subtitle = "应用切入后台时保留音频继续播放",
                        checked = settings.backgroundPlayback,
                        onCheckedChange = viewModel::setBackgroundPlayback,
                    )
                    HorizontalDivider(Modifier.padding(vertical = 10.dp))
                    SettingsSwitchRow(
                        title = "单集循环",
                        subtitle = "当前视频播放结束后自动重播",
                        checked = settings.playerSingleLoop,
                        onCheckedChange = viewModel::setPlayerSingleLoop,
                    )
                    HorizontalDivider(Modifier.padding(vertical = 10.dp))
                    SettingsSwitchRow(
                        title = "合集切集自动播放",
                        subtitle = "播放过程中切换合集内其他视频时自动播放",
                        checked = settings.autoPlayPlaylistSwitch,
                        onCheckedChange = viewModel::setAutoPlayPlaylistSwitch,
                    )
                    HorizontalDivider(Modifier.padding(vertical = 10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "播放器音量",
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            text = "${(sliderPlayerVolume * 100f).roundToInt()}%",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Slider(
                        value = sliderPlayerVolume,
                        onValueChange = { sliderPlayerVolume = it },
                        onValueChangeFinished = { viewModel.setPlayerVolume(sliderPlayerVolume) },
                        valueRange = 0f..1f,
                    )
                    HorizontalDivider(Modifier.padding(vertical = 10.dp))
                    SettingsSwitchRow(
                        title = "音量均衡",
                        subtitle = "自动平滑不同视频响度差异，收敛突发爆音并提升轻声细节",
                        checked = settings.volumeEqualizerEnabled,
                        onCheckedChange = viewModel::setVolumeEqualizerEnabled,
                    )
                    HorizontalDivider(Modifier.padding(vertical = 10.dp))
                    Text(
                        text = "默认画面比例",
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        PlayerAspectMode.entries.forEach { mode ->
                            FilterChip(
                                selected = settings.playerAspectMode == mode,
                                onClick = { viewModel.setPlayerAspectMode(mode) },
                                label = { Text(mode.label) },
                            )
                        }
                    }
                }
            }
            item {
                SettingsGroupCard(title = "消息与通知") {
                    SettingsSwitchRow(
                        title = "推送与更新通知",
                        subtitle = "允许关注更新与播放状态提醒",
                        checked = settings.notificationsEnabled,
                        onCheckedChange = { enable ->
                            if (!enable) {
                                viewModel.setNotificationsEnabled(false)
                            } else if (
                                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.POST_NOTIFICATIONS,
                                ) != PackageManager.PERMISSION_GRANTED
                            ) {
                                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } else {
                                viewModel.setNotificationsEnabled(true)
                            }
                        },
                    )
                }
            }
            item {
                SettingsGroupCard(title = "AI 讨论提炼") {
                    OutlinedTextField(
                        value = endpoint,
                        onValueChange = { endpoint = it },
                        label = { Text("API 地址或 /v1 基址") },
                        placeholder = { Text("https://api.example.com/v1") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(9.dp))
                    OutlinedTextField(
                        value = model,
                        onValueChange = { model = it },
                        label = { Text("模型名") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(9.dp))
                    OutlinedTextField(
                        value = apiKey,
                        onValueChange = { apiKey = it },
                        label = {
                            Text(if (state.hasAiKey) "API Key（已保存，留空则不修改）" else "API Key")
                        },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier.padding(top = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Button(
                            onClick = {
                                viewModel.saveAi(endpoint, model, apiKey)
                                apiKey = ""
                            },
                        ) {
                            Text("保存 AI 配置")
                        }
                        if (state.hasAiKey) {
                            TextButton(onClick = viewModel::clearAiKey) {
                                Text("清除密钥")
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun fontScaleLabel(scale: Float): String = when {
    scale < 0.94f -> "小"
    scale < 1.06f -> "标准"
    scale < 1.18f -> "偏大"
    else -> "大"
}

@Composable
private fun SettingsGroupCard(
    title: String,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f)),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(10.dp))
            content()
        }
    }
}

@Composable
private fun SettingsSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
        )
    }
}
