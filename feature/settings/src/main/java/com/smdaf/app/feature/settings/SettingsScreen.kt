package com.smdaf.app.feature.settings

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smdaf.app.core.settings.SettingsStore
import com.smdaf.app.domain.CodecDecodeSupport
import com.smdaf.app.domain.DeviceCodecReport
import com.smdaf.app.domain.PlayerAspectMode
import com.smdaf.app.domain.PlayerEngineType
import com.smdaf.app.domain.RifeModel
import com.smdaf.app.feature.video.player.engine.RifeStorage
import com.smdaf.app.domain.SponsorBlockSkipMode
import com.smdaf.app.domain.VideoCodecPreference
import com.smdaf.app.domain.VideoTransitionStyle
import com.smdaf.app.navigation.SettingsCategory
import com.smdaf.app.ui.components.SmdafChoiceChip
import com.smdaf.app.ui.components.SmdafSlider
import com.smdaf.app.ui.components.SmdafSwitch
import com.smdaf.app.ui.components.smdafNeutralButtonColors
import com.smdaf.app.ui.components.smdafNeutralOutlinedTextFieldColors
import com.smdaf.app.ui.components.smdafNeutralTextButtonColors
import com.smdaf.app.ui.designsystem.SmdafIcons
import com.smdaf.app.ui.theme.LocalAppBrightnessPreview
import com.smdaf.app.ui.theme.LocalDiscoverAmbientStrengthPreview
import com.smdaf.app.ui.theme.SettingsBackgroundDark
import com.smdaf.app.ui.theme.SettingsBackgroundLight
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

private data class BrightnessPreset(val label: String, val brightness: Float)

private val BRIGHTNESS_PRESETS = listOf(
    BrightnessPreset("暗", 0.50f),
    BrightnessPreset("护眼", 0.70f),
    BrightnessPreset("柔和", 0.85f),
    BrightnessPreset("默认", SettingsStore.DEFAULT_APP_BRIGHTNESS),
)

private val PLAYBACK_SPEED_PRESETS = listOf(0.50f, 0.75f, 1.00f, 1.25f, 1.50f, 1.75f, 2.00f, 2.50f, 3.00f)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onBack: () -> Unit,
    onLogin: () -> Unit,
    category: SettingsCategory? = null,
    onOpenCategory: (SettingsCategory) -> Unit = {},
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val colors = MaterialTheme.colorScheme
    val isDark = colors.background.luminance() < 0.5f
    val pageBackground = if (isDark) SettingsBackgroundDark else SettingsBackgroundLight
    val hairlineColor = if (isDark) Color.White.copy(alpha = 0.10f) else colors.outline.copy(alpha = 0.4f)

    Scaffold(
        containerColor = pageBackground,
        topBar = {
            Column {
                TopAppBar(
                    title = {
                        Text(
                            text = category?.label() ?: "设置",
                            fontSize = 20.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.onSurface,
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = onBack) {
                            Icon(
                                imageVector = SmdafIcons.Back,
                                contentDescription = "返回",
                                tint = colors.onSurface,
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = pageBackground,
                        scrolledContainerColor = pageBackground,
                    ),
                )
                HorizontalDivider(
                    thickness = 0.5.dp,
                    color = hairlineColor,
                )
            }
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(top = 6.dp, bottom = 28.dp),
        ) {
            state.message?.let { message ->
                item(key = "settings-notice") {
                    SettingsNoticeBanner(
                        detail = message,
                        onDismiss = viewModel::clearMessage,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                    )
                }
            }
            if (category == null) {
                item(key = "settings-categories") {
                    SettingsCategoryIndex(
                        state = state,
                        onOpenCategory = onOpenCategory,
                    )
                }
            } else {
                item(key = "settings-${category.name}") {
                    when (category) {
                        SettingsCategory.ACCOUNT -> AccountSettingsSection(
                            state = state,
                            onLogin = onLogin,
                            onLogout = viewModel::logout,
                        )
                        SettingsCategory.APPEARANCE -> AppearanceSettingsSection(
                            appBrightness = state.settings.appBrightness,
                            autoCollapseBars = state.settings.autoCollapseBars,
                            commentsEnabled = state.settings.commentsEnabled,
                            videoTransitionStyle = state.settings.videoTransitionStyle,
                            animatedDescriptionExpand = state.settings.animatedDescriptionExpand,
                            onAppBrightnessChange = viewModel::updateAppBrightness,
                            onAutoCollapseBarsChange = viewModel::setAutoCollapseBars,
                            onCommentsEnabledChange = viewModel::setCommentsEnabled,
                            onVideoTransitionStyleChange = viewModel::setVideoTransitionStyle,
                            onAnimatedDescriptionExpandChange = viewModel::setAnimatedDescriptionExpand,
                        )
                        SettingsCategory.PLAYBACK -> PlaybackSettingsSection(
                            state = state,
                            viewModel = viewModel,
                        )
                        SettingsCategory.STORAGE -> Column {
                            viewModel.rifeStorage?.let { RifeStorageSection(it) }
                        }
                        SettingsCategory.NETWORK -> NetworkSettingsSection(
                            preferOfficialUposCdn = state.settings.preferOfficialUposCdn,
                            enableWebPlayinfoFallback = state.settings.enableWebPlayinfoFallback,
                            onPreferOfficialUposCdnChange = viewModel::setPreferOfficialUposCdn,
                            onEnableWebPlayinfoFallbackChange = viewModel::setEnableWebPlayinfoFallback,
                        )
                        SettingsCategory.AI -> AiSettingsSection(
                            state = state,
                            onSaveAi = viewModel::saveAi,
                            onClearAiKey = viewModel::clearAiKey,
                        )
                        SettingsCategory.NOTIFICATIONS -> NotificationSettingsSection(
                            notificationsEnabled = state.settings.notificationsEnabled,
                            onNotificationsEnabledChange = viewModel::setNotificationsEnabled,
                            onShowMessage = viewModel::showMessage,
                        )
                        SettingsCategory.DISCOVER -> DiscoverSettingsSection(
                            state = state,
                            onToggleDualColumn = viewModel::setDiscoverDualColumn,
                            onAmbientStrengthChange = viewModel::setDiscoverAmbientStrength,
                            onToggleAppDiscoverPush = viewModel::setEnableAppDiscoverPush,
                        )
                    }
                }
            }
        }
    }
}

private fun SettingsCategory.label(): String = when (this) {
    SettingsCategory.ACCOUNT -> "账号"
    SettingsCategory.PLAYBACK -> "播放"
    SettingsCategory.STORAGE -> "存储"
    SettingsCategory.NETWORK -> "网络"
    SettingsCategory.APPEARANCE -> "外观"
    SettingsCategory.DISCOVER -> "发现"
    SettingsCategory.AI -> "AI"
    SettingsCategory.NOTIFICATIONS -> "通知"
}

@Composable
private fun SettingsCategoryIndex(
    state: SettingsUiState,
    onOpenCategory: (SettingsCategory) -> Unit,
) {
    val settings = state.settings
    val networkSummary = when {
        settings.preferOfficialUposCdn && settings.enableWebPlayinfoFallback -> "官方 CDN · 网页补取"
        settings.preferOfficialUposCdn -> "优先官方 CDN"
        settings.enableWebPlayinfoFallback -> "网页高画质补取"
        else -> "默认线路"
    }
    Column(modifier = Modifier.fillMaxWidth()) {
        SettingsSectionLabel("账号")
        YouTubeCategoryRow(
            icon = SmdafIcons.Profile,
            title = SettingsCategory.ACCOUNT.label(),
            summary = if (state.loggedIn) state.accountName.ifBlank { "已登录" } else "未登录",
            onClick = { onOpenCategory(SettingsCategory.ACCOUNT) },
        )
        SettingsSectionDivider()
        SettingsSectionLabel("偏好设置")
        YouTubeCategoryRow(
            icon = SmdafIcons.Play,
            title = SettingsCategory.PLAYBACK.label(),
            summary = buildString {
                append("${settings.playerEngine.shortLabel} · ${settings.videoCodecPreference.shortLabel}")
                if (settings.frameInterpolationEnabled && settings.playerEngine == PlayerEngineType.MEDIA3) {
                    append(" · 60fps补帧")
                }
            },
            onClick = { onOpenCategory(SettingsCategory.PLAYBACK) },
        )
        YouTubeCategoryRow(
            icon = SmdafIcons.Layers,
            title = SettingsCategory.STORAGE.label(),
            summary = "视频缓存、AI 补帧",
            onClick = { onOpenCategory(SettingsCategory.STORAGE) },
        )
        YouTubeCategoryRow(
            icon = SmdafIcons.Network,
            title = SettingsCategory.NETWORK.label(),
            summary = networkSummary,
            onClick = { onOpenCategory(SettingsCategory.NETWORK) },
        )
        YouTubeCategoryRow(
            icon = SmdafIcons.Palette,
            title = SettingsCategory.APPEARANCE.label(),
            summary = "亮度 ${(settings.appBrightness * 100f).roundToInt()}% · ${settings.videoTransitionStyle.label}",
            onClick = { onOpenCategory(SettingsCategory.APPEARANCE) },
        )
        YouTubeCategoryRow(
            icon = SmdafIcons.Discover,
            title = SettingsCategory.DISCOVER.label(),
            summary = "${if (settings.discoverDualColumn) "双列" else "单列"} · " +
                "光效 ${(settings.discoverAmbientStrength * 100f).roundToInt()}%",
            onClick = { onOpenCategory(SettingsCategory.DISCOVER) },
        )
        YouTubeCategoryRow(
            icon = SmdafIcons.Sparkles,
            title = SettingsCategory.AI.label(),
            summary = when {
                state.hasAiKey && settings.aiModel.isNotBlank() -> settings.aiModel
                state.hasAiKey -> "已配置"
                else -> "未配置"
            },
            onClick = { onOpenCategory(SettingsCategory.AI) },
        )
        YouTubeCategoryRow(
            icon = SmdafIcons.Bell,
            title = SettingsCategory.NOTIFICATIONS.label(),
            summary = if (settings.notificationsEnabled) "已开启" else "已关闭",
            onClick = { onOpenCategory(SettingsCategory.NOTIFICATIONS) },
        )
    }
}

@Composable
private fun NetworkSettingsSection(
    preferOfficialUposCdn: Boolean,
    enableWebPlayinfoFallback: Boolean,
    onPreferOfficialUposCdnChange: (Boolean) -> Unit,
    onEnableWebPlayinfoFallbackChange: (Boolean) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        SettingsSectionLabel("线路与画质来源")
        YouTubeSettingsSwitchRow(
            title = "优先官方 CDN 节点",
            subtitle = "避开限速 PCDN，减少高码率缓冲卡顿",
            checked = preferOfficialUposCdn,
            onCheckedChange = onPreferOfficialUposCdnChange,
        )
        YouTubeSettingsSwitchRow(
            title = "高画质网页补取",
            subtitle = "画质受限时从播放页尝试补取更高清晰度",
            checked = enableWebPlayinfoFallback,
            onCheckedChange = onEnableWebPlayinfoFallbackChange,
        )
    }
}

@Composable
private fun DiscoverSettingsSection(
    state: SettingsUiState,
    onToggleDualColumn: (Boolean) -> Unit,
    onAmbientStrengthChange: (Float) -> Unit,
    onToggleAppDiscoverPush: (Boolean) -> Unit,
) {
    val settings = state.settings
    val colors = MaterialTheme.colorScheme
    var sliderStrength by remember { mutableFloatStateOf(settings.discoverAmbientStrength) }
    val setStrengthPreview = LocalDiscoverAmbientStrengthPreview.current
    LaunchedEffect(settings.discoverAmbientStrength) {
        sliderStrength = settings.discoverAmbientStrength
    }
    DisposableEffect(setStrengthPreview) {
        onDispose { setStrengthPreview(null) }
    }
    val strengthPercent = (sliderStrength * 100f).roundToInt()
    val isDefaultStrength = abs(sliderStrength - SettingsStore.DEFAULT_DISCOVER_AMBIENT_STRENGTH) < 0.015f

    Column(modifier = Modifier.fillMaxWidth()) {
        SettingsSectionLabel("卡片与布局")
        YouTubeSettingsSwitchRow(
            title = "发现页双列布局",
            subtitle = null,
            checked = settings.discoverDualColumn,
            onCheckedChange = onToggleDualColumn,
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "卡片光效强度",
                    fontSize = 16.sp,
                    color = colors.onSurface,
                )
                Text(
                    text = if (isDefaultStrength) "$strengthPercent%（默认）" else "$strengthPercent%",
                    fontSize = 14.sp,
                    color = colors.onSurfaceVariant,
                    fontWeight = FontWeight.Medium,
                )
            }
            Text(
                text = "调整封面色彩在卡片上的柔和光效强度",
                fontSize = 13.sp,
                lineHeight = 18.sp,
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
            SmdafSlider(
                value = sliderStrength,
                onValueChange = {
                    sliderStrength = it
                    setStrengthPreview(it)
                },
                onValueChangeFinished = {
                    onAmbientStrengthChange(sliderStrength)
                    setStrengthPreview(null)
                },
                valueRange = SettingsStore.MIN_DISCOVER_AMBIENT_STRENGTH..
                    SettingsStore.MAX_DISCOVER_AMBIENT_STRENGTH,
                modifier = Modifier.padding(top = 6.dp),
            )
        }

        SettingsSectionDivider()
        SettingsSectionLabel("内容来源")
        YouTubeSettingsSwitchRow(
            title = "应用推送",
            subtitle = "开启后切换为应用内置精选推送，关闭则使用 B 站 App 推荐",
            checked = settings.enableAppDiscoverPush,
            onCheckedChange = onToggleAppDiscoverPush,
        )
    }
}

@Composable
private fun YouTubeCategoryRow(
    icon: ImageVector,
    title: String,
    summary: String,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 15.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = colors.onSurface,
            modifier = Modifier.size(22.dp),
        )
        Spacer(Modifier.width(20.dp))
        Text(
            text = title,
            fontSize = 16.sp,
            color = colors.onSurface,
            fontWeight = FontWeight.Normal,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = summary,
            fontSize = 14.sp,
            color = colors.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 12.dp),
        )
        Spacer(Modifier.width(6.dp))
        Icon(
            imageVector = SmdafIcons.ChevronRight,
            contentDescription = null,
            tint = colors.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
    }
}

@Composable
private fun AccountSettingsSection(
    state: SettingsUiState,
    onLogin: () -> Unit,
    onLogout: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(modifier = Modifier.fillMaxWidth()) {
        SettingsSectionLabel("哔哩哔哩账号")
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val isDark = colors.background.luminance() < 0.5f
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(if (isDark) Color.White.copy(alpha = 0.10f) else colors.surfaceVariant),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = SmdafIcons.Profile,
                    contentDescription = null,
                    tint = colors.onSurface,
                    modifier = Modifier.size(20.dp),
                )
            }
            Spacer(Modifier.width(14.dp))
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 12.dp),
            ) {
                Text(
                    text = if (state.loggedIn) state.accountName else "未登录 B 站账号",
                    fontSize = 16.sp,
                    color = colors.onSurface,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    text = if (state.loggedIn) "已同步关注动态与评论权限" else "登录后可查看关注更新和个人动态",
                    fontSize = 13.sp,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            if (state.loggedIn) {
                OutlinedButton(
                    onClick = onLogout,
                    shape = CircleShape,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.onSurface),
                    border = BorderStroke(1.dp, if (isDark) Color.White.copy(alpha = 0.24f) else colors.outline),
                ) {
                    Text("退出登录")
                }
            } else {
                Button(
                    onClick = onLogin,
                    shape = CircleShape,
                    colors = smdafNeutralButtonColors(),
                ) {
                    Text("登录 B 站")
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AppearanceSettingsSection(
    appBrightness: Float,
    autoCollapseBars: Boolean,
    commentsEnabled: Boolean,
    videoTransitionStyle: VideoTransitionStyle,
    animatedDescriptionExpand: Boolean,
    onAppBrightnessChange: (Float) -> Unit,
    onAutoCollapseBarsChange: (Boolean) -> Unit,
    onCommentsEnabledChange: (Boolean) -> Unit,
    onVideoTransitionStyleChange: (VideoTransitionStyle) -> Unit,
    onAnimatedDescriptionExpandChange: (Boolean) -> Unit,
) {
    var sliderBrightness by remember { mutableFloatStateOf(appBrightness) }
    val setBrightnessPreview = LocalAppBrightnessPreview.current
    LaunchedEffect(appBrightness) { sliderBrightness = appBrightness }
    DisposableEffect(setBrightnessPreview) {
        onDispose { setBrightnessPreview(null) }
    }
    val colors = MaterialTheme.colorScheme
    val brightnessPercent = (sliderBrightness * 100f).roundToInt()

    Column(modifier = Modifier.fillMaxWidth()) {
        SettingsSectionLabel("亮度")
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = SmdafIcons.Brightness,
                        contentDescription = null,
                        tint = colors.onSurface,
                        modifier = Modifier.size(19.dp),
                    )
                    Text(
                        text = "全局画面亮度",
                        fontSize = 16.sp,
                        color = colors.onSurface,
                    )
                }
                Text(
                    text = if (abs(sliderBrightness - SettingsStore.DEFAULT_APP_BRIGHTNESS) < 0.015f) {
                        "$brightnessPercent%（默认）"
                    } else {
                        "$brightnessPercent%"
                    },
                    fontSize = 14.sp,
                    color = colors.onSurfaceVariant,
                    fontWeight = FontWeight.Medium,
                )
            }
            Text(
                text = "统一调节应用与播放器画面亮度（默认 100%）",
                fontSize = 13.sp,
                lineHeight = 18.sp,
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
            SmdafSlider(
                value = sliderBrightness,
                onValueChange = {
                    sliderBrightness = it
                    setBrightnessPreview(it)
                },
                onValueChangeFinished = {
                    onAppBrightnessChange(sliderBrightness)
                    setBrightnessPreview(null)
                },
                valueRange = SettingsStore.MIN_APP_BRIGHTNESS..SettingsStore.MAX_APP_BRIGHTNESS,
                modifier = Modifier.padding(top = 6.dp),
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(top = 4.dp),
            ) {
                BRIGHTNESS_PRESETS.forEach { preset ->
                    SmdafChoiceChip(
                        label = "${preset.label} ${(preset.brightness * 100f).roundToInt()}%",
                        selected = abs(sliderBrightness - preset.brightness) < 0.025f,
                        onClick = {
                            sliderBrightness = preset.brightness
                            setBrightnessPreview(null)
                            onAppBrightnessChange(preset.brightness)
                        },
                    )
                }
            }
        }

        SettingsSectionDivider()
        SettingsSectionLabel("界面")
        YouTubeSettingsSwitchRow(
            title = "上下边栏自动收回",
            subtitle = "滑动列表时自动隐藏顶栏与底栏",
            checked = autoCollapseBars,
            onCheckedChange = onAutoCollapseBarsChange,
        )
        YouTubeSettingsSwitchRow(
            title = "显示评论区",
            subtitle = "在视频详情页显示相关推荐与评论切换栏",
            checked = commentsEnabled,
            onCheckedChange = onCommentsEnabledChange,
        )

        SettingsSectionDivider()
        SettingsSectionLabel("过渡动画")
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 10.dp),
        ) {
            Text(
                text = "视频页展开与收起动画",
                fontSize = 16.sp,
                color = colors.onSurface,
            )
            Text(
                text = "切换详情页视频展开、缩小与返回过渡动效",
                fontSize = 13.sp,
                lineHeight = 18.sp,
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(top = 10.dp),
            ) {
                VideoTransitionStyle.entries.forEach { style ->
                    SmdafChoiceChip(
                        label = style.label,
                        selected = videoTransitionStyle == style,
                        onClick = { onVideoTransitionStyleChange(style) },
                    )
                }
            }
        }
        YouTubeSettingsSwitchRow(
            title = "动效简介展开",
            subtitle = "展开简介时以曲线动效延续标题、头像与数据",
            checked = animatedDescriptionExpand,
            onCheckedChange = onAnimatedDescriptionExpandChange,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlaybackSettingsSection(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
) {
    val settings = state.settings
    val colors = MaterialTheme.colorScheme
    var sliderPlayerVolume by remember { mutableFloatStateOf(settings.playerVolume) }
    LaunchedEffect(settings.playerVolume) { sliderPlayerVolume = settings.playerVolume }

    Column(modifier = Modifier.fillMaxWidth()) {
        SettingsSectionLabel("常规")
        YouTubeSettingsSwitchRow(
            title = "进入视频直接播放",
            subtitle = "打开视频页后自动起播",
            checked = settings.autoPlayOnOpen,
            onCheckedChange = viewModel::setAutoPlayOnOpen,
        )
        YouTubeSettingsSwitchRow(
            title = "自动连播所属合集",
            subtitle = "单独打开合集中的视频时，播完后继续播放下一集",
            checked = settings.autoPlayCollection,
            onCheckedChange = viewModel::setAutoPlayCollection,
        )
        YouTubeSettingsSwitchRow(
            title = "应用内小窗播放",
            subtitle = "返回时收起到小窗继续播放",
            checked = settings.miniPlayerOnExit,
            onCheckedChange = viewModel::setMiniPlayerOnExit,
        )
        AnimatedVisibility(visible = settings.miniPlayerOnExit) {
            Column(modifier = Modifier.fillMaxWidth()) {
                YouTubeSettingsSwitchRow(
                    title = "持久小窗",
                    subtitle = "视频页内保持小窗，外层开启直接播放时自动关闭小窗并起播",
                    checked = settings.keepMiniPlayerOnNewVideo,
                    onCheckedChange = viewModel::setKeepMiniPlayerOnNewVideo,
                    indented = true,
                )
                AnimatedVisibility(visible = settings.keepMiniPlayerOnNewVideo) {
                    YouTubeSettingsSwitchRow(
                        title = "绝对持久小窗",
                        subtitle = "无论外层还是视频页内打开新视频都保持小窗，直到手动起播或关闭小窗",
                        checked = settings.absoluteKeepMiniPlayer,
                        onCheckedChange = viewModel::setAbsoluteKeepMiniPlayer,
                        indentLevel = 2,
                    )
                }
            }
        }
        YouTubeSettingsSwitchRow(
            title = "后台播放",
            subtitle = "切出应用或熄屏时继续播放（默认仅音频）",
            checked = settings.backgroundPlayback,
            onCheckedChange = viewModel::setBackgroundPlayback,
        )
        AnimatedVisibility(visible = settings.backgroundPlayback) {
            YouTubeSettingsSwitchRow(
                title = "后台维持视频流",
                subtitle = "后台与熄屏期间保留轻量视频流，回到前台无缝衔接画面无加载感",
                checked = settings.backgroundKeepVideoStream,
                onCheckedChange = viewModel::setBackgroundKeepVideoStream,
                indentLevel = 1,
            )
        }

        SettingsSectionDivider()
        SettingsSectionLabel("循环与画面")
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp),
        ) {
            Text(
                text = "循环模式",
                fontSize = 16.sp,
                color = colors.onSurface,
                modifier = Modifier.padding(bottom = 10.dp),
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SmdafChoiceChip(
                    label = "关闭",
                    selected = !settings.playerSingleLoop && !settings.playerListLoop,
                    onClick = {
                        if (settings.playerSingleLoop) viewModel.setPlayerSingleLoop(false)
                        if (settings.playerListLoop) viewModel.setPlayerListLoop(false)
                    },
                )
                SmdafChoiceChip(
                    label = "单集循环",
                    selected = settings.playerSingleLoop,
                    onClick = { viewModel.setPlayerSingleLoop(true) },
                )
                SmdafChoiceChip(
                    label = "列表循环",
                    selected = settings.playerListLoop,
                    onClick = { viewModel.setPlayerListLoop(true) },
                )
            }
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp),
        ) {
            Text(
                text = "默认画面比例",
                fontSize = 16.sp,
                color = colors.onSurface,
                modifier = Modifier.padding(bottom = 10.dp),
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PlayerAspectMode.entries.forEach { mode ->
                    SmdafChoiceChip(
                        label = mode.label,
                        selected = settings.playerAspectMode == mode,
                        onClick = { viewModel.setPlayerAspectMode(mode) },
                    )
                }
            }
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 12.dp),
        ) {
            Text(
                text = "默认播放速度",
                fontSize = 16.sp,
                color = colors.onSurface,
                modifier = Modifier.padding(bottom = 10.dp),
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PLAYBACK_SPEED_PRESETS.forEach { speed ->
                    val label = com.smdaf.app.ui.formatPlaybackSpeedLabel(speed)
                    SmdafChoiceChip(
                        label = label,
                        selected = abs(settings.playerPlaybackSpeed - speed) < 0.01f,
                        onClick = { viewModel.setPlayerPlaybackSpeed(speed) },
                    )
                }
            }
        }

        SettingsSectionDivider()
        SettingsSectionLabel("音频")
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = SmdafIcons.Volume,
                        contentDescription = null,
                        tint = colors.onSurface,
                        modifier = Modifier.size(19.dp),
                    )
                    Text(
                        text = "播放器音量",
                        fontSize = 16.sp,
                        color = colors.onSurface,
                    )
                }
                Text(
                    text = "${(sliderPlayerVolume * 100f).roundToInt()}%",
                    fontSize = 14.sp,
                    color = colors.onSurfaceVariant,
                    fontWeight = FontWeight.Medium,
                )
            }
            SmdafSlider(
                value = sliderPlayerVolume,
                onValueChange = {
                    sliderPlayerVolume = it
                    viewModel.previewPlayerVolume(it)
                },
                onValueChangeFinished = { viewModel.setPlayerVolume(sliderPlayerVolume) },
                valueRange = 0f..1f,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        YouTubeSettingsSwitchRow(
            title = "音量均衡",
            subtitle = "自动平衡不同视频的音量大小",
            checked = settings.volumeEqualizerEnabled,
            onCheckedChange = viewModel::setVolumeEqualizerEnabled,
        )

        SettingsSectionDivider()
        SettingsSectionLabel("解码与渲染")
        DeviceHardwareDecodeCard(
            report = state.deviceCodecReport,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 10.dp),
        ) {
            Text(
                text = "优先视频编码",
                fontSize = 16.sp,
                color = colors.onSurface,
                modifier = Modifier.padding(bottom = 8.dp),
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                VideoCodecPreference.entries.forEach { codec ->
                    val chipLabel = when (codec) {
                        VideoCodecPreference.AUTO -> codec.label
                        else -> {
                            val hw = state.deviceCodecReport.supportFor(codec)?.hardwareSupported == true
                            "${codec.shortLabel}（${if (hw) "硬解" else "软解"}）"
                        }
                    }
                    SmdafChoiceChip(
                        label = chipLabel,
                        selected = settings.videoCodecPreference == codec,
                        onClick = { viewModel.setVideoCodecPreference(codec) },
                    )
                }
            }
            val codecHint = when (settings.videoCodecPreference) {
                VideoCodecPreference.AUTO -> state.deviceCodecReport.autoRecommendationSummary()
                else -> {
                    val support = state.deviceCodecReport.supportFor(settings.videoCodecPreference)
                    if (support?.hardwareSupported == true) {
                        "同画质优先使用 ${settings.videoCodecPreference.shortLabel} 硬解，无该编码时自动切换"
                    } else {
                        "同画质优先使用 ${settings.videoCodecPreference.shortLabel}（仅软解，高帧率更耗电）"
                    }
                }
            }
            Text(
                text = codecHint,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 10.dp),
        ) {
            Text(
                text = "播放内核",
                fontSize = 16.sp,
                color = colors.onSurface,
                modifier = Modifier.padding(bottom = 8.dp),
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PlayerEngineType.entries.forEach { engine ->
                    SmdafChoiceChip(
                        label = engine.label,
                        selected = settings.playerEngine == engine,
                        onClick = { viewModel.setPlayerEngine(engine) },
                    )
                }
            }
            val engineHint = when (settings.playerEngine) {
                PlayerEngineType.MEDIA3 ->
                    "默认，系统硬解直出更省电，支持后台无缝切集"
                PlayerEngineType.LIBMPV ->
                    "独立渲染管线，支持高质量缩放、去色带与 HDR 色调映射"
            }
            Text(
                text = engineHint,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
        }

        val unsupportedReason by viewModel.frameInterpolationUnsupported.collectAsStateWithLifecycle()
        val memcDisabledReason = if (settings.playerEngine == PlayerEngineType.LIBMPV) {
            "补帧仅支持 Media3 内核"
        } else {
            unsupportedReason
        }
        YouTubeSettingsSwitchRow(
            title = "实时 60 帧补帧（MEMC）",
            subtitle = memcDisabledReason ?: "使用 GPU 双向光流补帧，持续掉帧时自动关闭",
            enabled = memcDisabledReason == null,
            checked = settings.frameInterpolationEnabled && memcDisabledReason == null,
            onCheckedChange = viewModel::setFrameInterpolationEnabled,
        )
        val rifeReason = when {
            settings.playerEngine != PlayerEngineType.MEDIA3 -> "仅支持 Media3 内核"
            viewModel.rifeStorage?.supported != true -> "此设备不支持 Vulkan 补帧"
            else -> null
        }
        YouTubeSettingsSwitchRow(
            title = "RIFE 补帧（实验性）",
            subtitle = rifeReason ?: "在播放器中为单个视频生成补帧版",
            enabled = rifeReason == null,
            checked = settings.rifeEnabled && rifeReason == null,
            onCheckedChange = viewModel::setRifeEnabled,
        )
        if (settings.rifeEnabled && rifeReason == null) {
            Row(
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                RifeModel.entries.forEach { model ->
                    SmdafChoiceChip(
                        label = "RIFE ${model.label}",
                        selected = settings.rifeModel == model,
                        onClick = { viewModel.setRifeModel(model) },
                    )
                }
            }
        }
        YouTubeSettingsSwitchRow(
            title = "显示视频帧率",
            subtitle = if (settings.playerEngine == PlayerEngineType.LIBMPV) {
                "视频左上角显示片源帧率和 libmpv 估算帧率"
            } else {
                "视频左上角显示片源帧率、实时输出帧率和补帧状态"
            },
            checked = settings.showVideoFps,
            onCheckedChange = viewModel::setShowVideoFps,
        )

        SettingsSectionDivider()
        SettingsSectionLabel("空降助手（SponsorBlock）")
        YouTubeSettingsSwitchRow(
            title = "启用空降助手",
            subtitle = "查询众包接口（bsbsb.top）跳过广告与恰饭片段，不含 B 站 Cookie",
            checked = settings.sponsorBlockEnabled,
            onCheckedChange = viewModel::setSponsorBlockEnabled,
        )
        AnimatedVisibility(visible = settings.sponsorBlockEnabled) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 36.dp, end = 20.dp, top = 4.dp, bottom = 12.dp),
            ) {
                Text(
                    text = "跳过策略",
                    fontSize = 15.sp,
                    color = colors.onSurface,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SponsorBlockSkipMode.entries.forEach { mode ->
                        SmdafChoiceChip(
                            label = mode.label,
                            selected = settings.sponsorBlockSkipMode == mode,
                            onClick = { viewModel.setSponsorBlockSkipMode(mode) },
                        )
                    }
                }
                Text(
                    text = when (settings.sponsorBlockSkipMode) {
                        SponsorBlockSkipMode.AUTO -> "进入恰饭/片头片尾区间时自动跳过，同一片段单次播放仅自动跳过一次，支持撤销跳回"
                        SponsorBlockSkipMode.MANUAL -> "进入区间时在播放器右下角弹出「跳过」提示，由你手动点按决定是否跳过"
                    },
                    fontSize = 12.5.sp,
                    lineHeight = 17.5.sp,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun DeviceHardwareDecodeCard(
    report: DeviceCodecReport,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val isDark = colors.background.luminance() < 0.5f
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = if (isDark) Color.White.copy(alpha = 0.07f) else colors.surfaceVariant.copy(alpha = 0.55f),
        shape = RoundedCornerShape(12.dp),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "设备硬解能力检测",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.onSurface,
                )
                val displaySummary = buildList {
                    add("${report.maxDisplayRefreshRate.roundToInt()}Hz")
                    if (report.supportsHdr10Pipeline) add("HDR10")
                    if (report.supportsDolbyVisionPipeline) add("杜比视界")
                }.joinToString(" · ")
                Text(
                    text = displaySummary,
                    fontSize = 12.sp,
                    color = colors.onSurfaceVariant,
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                DeviceCodecStatusRow(label = "AV1", support = report.av1)
                DeviceCodecStatusRow(label = "HEVC (H.265)", support = report.hevc)
                DeviceCodecStatusRow(label = "AVC (H.264)", support = report.avc)
            }
            Text(
                text = "自动推荐：${report.recommendedAutoCodec.shortLabel} 优先",
                fontSize = 12.5.sp,
                color = colors.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun DeviceCodecStatusRow(
    label: String,
    support: CodecDecodeSupport,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            fontSize = 13.5.sp,
            color = colors.onSurface,
        )
        Text(
            text = buildString {
                append(support.statusBadge)
                if (support.supports10BitHardware) append(" · 10bit")
            },
            fontSize = 13.sp,
            fontWeight = if (support.hardwareSupported) FontWeight.Medium else FontWeight.Normal,
            color = if (support.hardwareSupported) colors.onSurface else colors.onSurfaceVariant,
        )
    }
}

@Composable
private fun AiSettingsSection(
    state: SettingsUiState,
    onSaveAi: (String, String, String) -> Unit,
    onClearAiKey: () -> Unit,
) {
    val settings = state.settings
    var endpoint by rememberSaveable { mutableStateOf("") }
    var model by rememberSaveable { mutableStateOf("") }
    var apiKey by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(settings.aiEndpoint, settings.aiModel) {
        endpoint = settings.aiEndpoint
        model = settings.aiModel
    }
    val textFieldColors = smdafNeutralOutlinedTextFieldColors()

    Column(modifier = Modifier.fillMaxWidth()) {
        SettingsSectionLabel("AI 讨论提炼")
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp),
        ) {
            OutlinedTextField(
                value = endpoint,
                onValueChange = { endpoint = it },
                label = { Text("API 地址或 /v1 基址") },
                placeholder = { Text("https://api.example.com/v1") },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                colors = textFieldColors,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = model,
                onValueChange = { model = it },
                label = { Text("模型名") },
                singleLine = true,
                shape = RoundedCornerShape(12.dp),
                colors = textFieldColors,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = apiKey,
                onValueChange = { apiKey = it },
                label = {
                    Text(if (state.hasAiKey) "API Key（已保存，留空则不修改）" else "API Key")
                },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                shape = RoundedCornerShape(12.dp),
                colors = textFieldColors,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                modifier = Modifier.padding(top = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(
                    onClick = {
                        onSaveAi(endpoint, model, apiKey)
                        apiKey = ""
                    },
                    shape = CircleShape,
                    colors = smdafNeutralButtonColors(),
                ) {
                    Text("保存 AI 配置")
                }
                if (state.hasAiKey) {
                    TextButton(
                        onClick = onClearAiKey,
                        colors = smdafNeutralTextButtonColors(),
                    ) {
                        Text("清除密钥")
                    }
                }
            }
        }
    }
}

@Composable
private fun NotificationSettingsSection(
    notificationsEnabled: Boolean,
    onNotificationsEnabledChange: (Boolean) -> Unit,
    onShowMessage: (String) -> Unit,
) {
    val context = LocalContext.current
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            onNotificationsEnabledChange(true)
        } else {
            onNotificationsEnabledChange(false)
            onShowMessage("系统未授予通知权限，可在系统设置中开启")
        }
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        SettingsSectionLabel("消息与通知")
        YouTubeSettingsSwitchRow(
            title = "推送与更新通知",
            subtitle = "允许关注更新与播放状态提醒",
            checked = notificationsEnabled,
            onCheckedChange = { enable ->
                if (!enable) {
                    onNotificationsEnabledChange(false)
                } else if (
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.POST_NOTIFICATIONS,
                    ) != PackageManager.PERMISSION_GRANTED
                ) {
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    onNotificationsEnabledChange(true)
                }
            },
        )
    }
}

@Composable
private fun RifeStorageSection(tasks: RifeStorage) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sources by tasks.sources.collectAsStateWithLifecycle()
    val entries by tasks.entries.collectAsStateWithLifecycle()
    var playbackBytes by remember(tasks) { mutableStateOf<Long?>(null) }
    var clearing by remember { mutableStateOf(false) }
    var deleteSourceKey by remember { mutableStateOf<String?>(null) }
    var deleteKey by remember { mutableStateOf<String?>(null) }
    fun size(bytes: Long) = android.text.format.Formatter.formatFileSize(context, bytes)

    LaunchedEffect(tasks) { playbackBytes = tasks.playbackCacheBytes() }

    val videoBytes = sources.values.sumOf { it.bytes } + (playbackBytes ?: 0L)
    SettingsSectionLabel("视频缓存 · ${size(videoBytes)}")
    StorageRow("普通播放临时缓存", playbackBytes?.let { size(it) }.orEmpty()) {
        TextButton(
            enabled = !clearing && (playbackBytes ?: 0L) > 0L,
            onClick = {
                scope.launch {
                    clearing = true
                    tasks.clearPlaybackCache()
                    playbackBytes = tasks.playbackCacheBytes()
                    clearing = false
                }
            },
        ) { Text("清除") }
    }
    sources.values.forEach { source ->
        StorageRow(
            title = source.title,
            detail = "${source.quality} · ${size(source.bytes)}",
            status = when {
                source.error != null -> source.error
                !source.ready -> "缓存中"
                source.inUse -> "使用中"
                else -> null
            },
        ) {
            TextButton(enabled = !source.inUse, onClick = { deleteSourceKey = source.key }) { Text("删除") }
        }
    }

    SettingsSectionDivider()
    SettingsSectionLabel("AI 补帧 · ${size(entries.values.sumOf { it.bytes })}")
    Text(
        text = tasks.path,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        fontSize = 13.sp,
        modifier = Modifier.padding(horizontal = 20.dp),
    )
    entries.values.forEach { entry ->
        StorageRow(
            title = entry.title,
            detail = "${entry.quality} · RIFE ${entry.model.label} · ${size(entry.bytes)}",
            status = entry.progressLabel.takeIf { !entry.ready || entry.inUse || entry.error != null },
        ) {
            if (entry.error != null && entry.canRetry) {
                TextButton(onClick = { tasks.retry(entry.key) }) { Text("续算") }
            } else if (!entry.ready && entry.error == null) {
                TextButton(onClick = { tasks.pause(entry.key, !entry.paused) }) {
                    Text(if (entry.paused) "继续" else "暂停")
                }
            }
            TextButton(enabled = !entry.inUse, onClick = { deleteKey = entry.key }) { Text("删除") }
        }
    }
    sources[deleteSourceKey]?.let { source ->
        val dismiss = { deleteSourceKey = null }
        AlertDialog(
            onDismissRequest = dismiss,
            title = { Text("删除缓存原片？") },
            text = { Text("${source.title}\n${source.quality} · ${size(source.bytes)}") },
            confirmButton = {
                TextButton(enabled = !source.inUse, onClick = {
                    tasks.removeSource(source.key)
                    dismiss()
                }) { Text("删除") }
            },
            dismissButton = { TextButton(onClick = dismiss) { Text("取消") } },
        )
    }
    entries[deleteKey]?.let { entry ->
        val dismiss = { deleteKey = null }
        val source = sources[entry.sourceKey]
        val shared = entries.values.any { it.key != entry.key && it.sourceKey == entry.sourceKey }
        var includeSource by remember(entry.key, shared, source?.ready) { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = dismiss,
            title = { Text("删除补帧数据？") },
            text = {
                Column {
                    Text("${entry.title}\n${entry.quality} · RIFE ${entry.model.label}")
                    if (source != null && !shared) {
                        Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("同时删除原片", modifier = Modifier.weight(1f))
                            SmdafSwitch(
                                checked = includeSource,
                                onCheckedChange = { includeSource = it },
                                enabled = !entry.inUse,
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = !entry.inUse, onClick = {
                    tasks.remove(entry.key, includeSource = includeSource)
                    dismiss()
                }) { Text(if (includeSource) "删除补帧和原片" else "仅删补帧数据") }
            },
            dismissButton = { TextButton(onClick = dismiss) { Text("取消") } },
        )
    }
}

@Composable
private fun StorageRow(
    title: String,
    detail: String,
    status: String? = null,
    actions: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(detail, fontSize = 13.sp, color = colors.onSurfaceVariant)
            status?.let { Text(it, fontSize = 13.sp, color = colors.onSurfaceVariant) }
        }
        actions()
    }
}

@Composable
private fun SettingsSectionLabel(text: String) {
    Text(
        text = text,
        fontSize = 13.sp,
        fontWeight = FontWeight.Medium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 6.dp),
    )
}

@Composable
private fun SettingsSectionDivider() {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    HorizontalDivider(
        modifier = Modifier.padding(vertical = 8.dp),
        thickness = 0.5.dp,
        color = if (isDark) Color.White.copy(alpha = 0.10f) else MaterialTheme.colorScheme.outline.copy(alpha = 0.45f),
    )
}

@Composable
private fun YouTubeSettingsSwitchRow(
    title: String,
    subtitle: String?,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    indented: Boolean = false,
    indentLevel: Int = if (indented) 1 else 0,
    enabled: Boolean = true,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled) { onCheckedChange(!checked) }
            .padding(
                start = (20 + indentLevel * 16).dp,
                end = 20.dp,
                top = 13.dp,
                bottom = 13.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 16.dp),
        ) {
            Text(
                text = title,
                fontSize = 16.sp,
                color = if (enabled) colors.onSurface else colors.onSurface.copy(alpha = 0.38f),
                fontWeight = FontWeight.Normal,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(top = 3.dp),
                )
            }
        }
        SmdafSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
        )
    }
}

@Composable
private fun SettingsNoticeBanner(
    detail: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val isDark = colors.background.luminance() < 0.5f
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = if (isDark) Color.White.copy(alpha = 0.09f) else colors.surfaceVariant.copy(alpha = 0.72f),
        shape = RoundedCornerShape(12.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = detail,
                fontSize = 13.5.sp,
                color = colors.onSurface,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "关闭",
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Medium,
                color = colors.onSurface,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = onDismiss)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
    }
}
