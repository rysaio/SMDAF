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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smdaf.app.core.settings.SettingsStore
import com.smdaf.app.domain.DiscoverPreferencePreset
import com.smdaf.app.domain.MiniPlayerMode
import com.smdaf.app.domain.PlayerAspectMode
import com.smdaf.app.domain.PlayerEngineType
import com.smdaf.app.domain.RifeBackend
import com.smdaf.app.domain.RifeModel
import com.smdaf.app.domain.SponsorBlockSkipMode
import com.smdaf.app.domain.UpdateChannel
import com.smdaf.app.domain.VideoCodecPreference
import com.smdaf.app.domain.VideoTransitionStyle
import com.smdaf.app.feature.feedback.FeedbackDialog
import com.smdaf.app.feature.video.player.engine.RifeStorage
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

private enum class PlaybackLoopMode(val label: String) {
    OFF("关闭"),
    SINGLE("单集循环"),
    LIST("列表循环"),
}

private enum class PlaybackPickerDialog {
    MINI_PLAYER,
    LOOP_MODE,
    ASPECT_MODE,
    SPEED,
    CODEC,
    ENGINE,
    RIFE_MODEL,
    SPONSOR_BLOCK_MODE,
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onBack: () -> Unit,
    onLogin: () -> Unit,
    category: SettingsCategory? = null,
    onOpenCategory: (SettingsCategory) -> Unit = {},
    isCheckingUpdate: Boolean = false,
    onCheckForUpdate: () -> Unit = {},
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val colors = MaterialTheme.colorScheme
    val isDark = colors.background.luminance() < 0.5f
    val isIndexPage = category == null
    val pageBackground = when {
        isIndexPage && isDark -> SettingsBackgroundDark
        isIndexPage -> SettingsBackgroundLight
        isDark -> SettingsSubPageBackgroundDark
        else -> SettingsSubPageBackgroundLight
    }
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
                if (isIndexPage) {
                    HorizontalDivider(
                        thickness = 0.5.dp,
                        color = hairlineColor,
                    )
                }
            }
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(top = 6.dp, bottom = 32.dp),
        ) {
            state.message?.let { message ->
                item(key = "settings-notice") {
                    SettingsNoticeBanner(
                        detail = message,
                        onDismiss = viewModel::clearMessage,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
            }
            if (category == null) {
                item(key = "settings-categories") {
                    SettingsCategoryIndex(onOpenCategory = onOpenCategory)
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
                            onToggleInAppRecommend = viewModel::setEnableInAppRecommend,
                            onTogglePreset = viewModel::toggleRecommendPreset,
                            onAddKeyword = viewModel::addRecommendKeyword,
                            onRemoveKeyword = viewModel::removeRecommendKeyword,
                            onAddExcludedKeyword = viewModel::addExcludedKeyword,
                            onRemoveExcludedKeyword = viewModel::removeExcludedKeyword,
                            onToggleDualColumn = viewModel::setDiscoverDualColumn,
                            onAmbientStrengthChange = viewModel::setDiscoverAmbientStrength,
                        )
                        SettingsCategory.DIAGNOSTICS -> DiagnosticsSettingsSection(
                            state = state,
                            viewModel = viewModel,
                            onOpenPlayerDiagnostics = { onOpenCategory(SettingsCategory.PLAYER_DIAGNOSTICS) },
                        )
                        SettingsCategory.PLAYER_DIAGNOSTICS -> PlayerDiagnosticsSection(
                            state = state,
                            viewModel = viewModel,
                        )
                        SettingsCategory.ABOUT -> AboutSettingsSection(
                            appVersionName = viewModel.appVersionName,
                            updateChannel = state.settings.updateChannel,
                            isCheckingUpdate = isCheckingUpdate,
                            onCheckForUpdate = onCheckForUpdate,
                            onUpdateChannelChange = viewModel::setUpdateChannel,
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
    SettingsCategory.DIAGNOSTICS -> "问题排查"
    SettingsCategory.PLAYER_DIAGNOSTICS -> "播放器诊断"
    SettingsCategory.ABOUT -> "关于"
}

@Composable
private fun SettingsCategoryIndex(
    onOpenCategory: (SettingsCategory) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        SettingsIndexGroupLabel("账号")
        SettingsIndexRow(
            title = SettingsCategory.ACCOUNT.label(),
            onClick = { onOpenCategory(SettingsCategory.ACCOUNT) },
        )
        SettingsIndexDivider()
        SettingsIndexGroupLabel("应用设置")
        listOf(
            SettingsCategory.PLAYBACK,
            SettingsCategory.STORAGE,
            SettingsCategory.NETWORK,
            SettingsCategory.APPEARANCE,
            SettingsCategory.DISCOVER,
            SettingsCategory.AI,
            SettingsCategory.NOTIFICATIONS,
            SettingsCategory.DIAGNOSTICS,
            SettingsCategory.ABOUT,
        ).forEach { target ->
            SettingsIndexRow(
                title = target.label(),
                onClick = { onOpenCategory(target) },
            )
        }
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
        SettingsGroupCard(title = "线路与画质来源") {
            SettingsCardSwitchRow(
                title = "优先官方 CDN 节点",
                subtitle = "避开 PCDN，减少高码率缓冲卡顿",
                checked = preferOfficialUposCdn,
                onCheckedChange = onPreferOfficialUposCdnChange,
            )
            SettingsCardDivider()
            SettingsCardSwitchRow(
                title = "高画质网页补取",
                subtitle = "受限时尝试从网页端获取更高画质",
                checked = enableWebPlayinfoFallback,
                onCheckedChange = onEnableWebPlayinfoFallbackChange,
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DiscoverSettingsSection(
    state: SettingsUiState,
    onToggleInAppRecommend: (Boolean) -> Unit,
    onTogglePreset: (DiscoverPreferencePreset) -> Unit,
    onAddKeyword: (String) -> Unit,
    onRemoveKeyword: (String) -> Unit,
    onAddExcludedKeyword: (String) -> Unit,
    onRemoveExcludedKeyword: (String) -> Unit,
    onToggleDualColumn: (Boolean) -> Unit,
    onAmbientStrengthChange: (Float) -> Unit,
) {
    val settings = state.settings
    val config = state.recommendConfig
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
        SettingsGroupCard(title = "推送") {
            SettingsCardSwitchRow(
                title = "应用内推送",
                subtitle = "开启使用本地智能推送，关闭则展示 B 站网页端登录推送（不增加播放回传）",
                checked = settings.enableInAppRecommend,
                onCheckedChange = onToggleInAppRecommend,
            )
        }

        AnimatedVisibility(visible = settings.enableInAppRecommend) {
            SettingsGroupCard(title = "推送偏好") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                ) {
                    Text(
                        text = "偏好方向",
                        fontSize = 16.sp,
                        color = colors.onSurface,
                    )
                    Text(
                        text = "可多选，不选则仅按浏览与互动习惯学习",
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.padding(top = 3.dp, bottom = 10.dp),
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        DiscoverPreferencePreset.entries.forEach { preset ->
                            val selected = config.selectedPresets.any { it.equals(preset.id, ignoreCase = true) }
                            SmdafChoiceChip(
                                label = preset.label,
                                selected = selected,
                                onClick = { onTogglePreset(preset) },
                            )
                        }
                    }
                }
                SettingsCardDivider()
                DiscoverKeywordPreferenceBlock(
                    title = "偏好关键词",
                    placeholder = "添加关键词，支持逗号分隔",
                    keywords = config.customKeywords,
                    onAdd = onAddKeyword,
                    onRemove = onRemoveKeyword,
                )
                SettingsCardDivider()
                DiscoverKeywordPreferenceBlock(
                    title = "屏蔽关键词",
                    placeholder = "添加屏蔽词，支持逗号分隔",
                    keywords = config.excludedKeywords,
                    onAdd = onAddExcludedKeyword,
                    onRemove = onRemoveExcludedKeyword,
                )
            }
        }

        SettingsGroupCard(title = "卡片与布局") {
            SettingsCardSwitchRow(
                title = "发现页双列布局",
                checked = settings.discoverDualColumn,
                onCheckedChange = onToggleDualColumn,
            )
            SettingsCardDivider()
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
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
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DiscoverKeywordPreferenceBlock(
    title: String,
    placeholder: String,
    keywords: List<String>,
    onAdd: (String) -> Unit,
    onRemove: (String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val isDark = colors.background.luminance() < 0.5f
    var draft by rememberSaveable(title) { mutableStateOf("") }
    val canSubmit = remember(draft) { normalizeRecommendKeywords(draft).isNotEmpty() }
    val submit = {
        if (canSubmit) {
            onAdd(draft)
            draft = ""
        }
    }
    val inputBg = if (isDark) Color.White.copy(alpha = 0.06f) else Color.Black.copy(alpha = 0.04f)
    val inputBorder = if (isDark) Color.White.copy(alpha = 0.12f) else Color.Black.copy(alpha = 0.08f)
    val chipBg = if (isDark) Color.White.copy(alpha = 0.09f) else colors.surfaceVariant.copy(alpha = 0.72f)
    val chipBorder = if (isDark) Color.White.copy(alpha = 0.15f) else colors.outline.copy(alpha = 0.75f)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Text(
            text = title,
            fontSize = 16.sp,
            color = colors.onSurface,
        )
        Spacer(Modifier.height(10.dp))
        Surface(
            color = inputBg,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(0.5.dp, inputBorder),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .padding(vertical = 5.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (draft.isEmpty()) {
                        Text(
                            text = placeholder,
                            fontSize = 14.sp,
                            lineHeight = 19.sp,
                            color = colors.onSurfaceVariant.copy(alpha = 0.65f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    BasicTextField(
                        value = draft,
                        onValueChange = { draft = it },
                        maxLines = 2,
                        textStyle = TextStyle(
                            fontSize = 14.sp,
                            lineHeight = 19.sp,
                            color = colors.onSurface,
                        ),
                        cursorBrush = SolidColor(colors.onSurface),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { submit() }),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Surface(
                    color = if (canSubmit) colors.onSurface else colors.onSurface.copy(alpha = 0.08f),
                    contentColor = if (canSubmit) colors.surface else colors.onSurfaceVariant.copy(alpha = 0.45f),
                    shape = CircleShape,
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable(enabled = canSubmit, onClick = submit),
                ) {
                    Text(
                        text = "添加",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }
        }
        if (keywords.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                keywords.forEach { keyword ->
                    Surface(
                        color = chipBg,
                        contentColor = colors.onSurface,
                        shape = CircleShape,
                        border = BorderStroke(0.5.dp, chipBorder),
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable { onRemove(keyword) },
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 11.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Text(
                                text = keyword,
                                fontSize = 13.sp,
                                lineHeight = 17.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Icon(
                                imageVector = SmdafIcons.Close,
                                contentDescription = "移除 $keyword",
                                tint = colors.onSurfaceVariant,
                                modifier = Modifier.size(13.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AccountSettingsSection(
    state: SettingsUiState,
    onLogin: () -> Unit,
    onLogout: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val isDark = colors.background.luminance() < 0.5f
    Column(modifier = Modifier.fillMaxWidth()) {
        SettingsGroupCard(title = "哔哩哔哩账号") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 12.dp),
                ) {
                    Text(
                        text = if (state.loggedIn) state.accountName else "未登录 B 站账号",
                        fontSize = 16.5.sp,
                        color = colors.onSurface,
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        text = if (state.loggedIn) "已同步关注动态与评论权限" else "登录后可查看关注更新和个人动态",
                        fontSize = 13.sp,
                        color = colors.onSurfaceVariant,
                        modifier = Modifier.padding(top = 3.dp),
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
    var showTransitionPicker by remember { mutableStateOf(false) }
    val setBrightnessPreview = LocalAppBrightnessPreview.current
    LaunchedEffect(appBrightness) { sliderBrightness = appBrightness }
    DisposableEffect(setBrightnessPreview) {
        onDispose { setBrightnessPreview(null) }
    }
    val colors = MaterialTheme.colorScheme
    val brightnessPercent = (sliderBrightness * 100f).roundToInt()

    Column(modifier = Modifier.fillMaxWidth()) {
        SettingsGroupCard(title = "亮度") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "全局画面亮度",
                        fontSize = 16.sp,
                        color = colors.onSurface,
                    )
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
                    text = "统一调节应用与播放器画面亮度",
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
        }

        SettingsGroupCard(title = "界面") {
            SettingsCardSwitchRow(
                title = "上下边栏自动收回",
                subtitle = "滑动列表时自动隐藏顶栏与底栏",
                checked = autoCollapseBars,
                onCheckedChange = onAutoCollapseBarsChange,
            )
            SettingsCardDivider()
            SettingsCardSwitchRow(
                title = "显示评论区",
                subtitle = "在视频详情页显示相关推荐与评论切换栏",
                checked = commentsEnabled,
                onCheckedChange = onCommentsEnabledChange,
            )
        }

        SettingsGroupCard(title = "过渡动画") {
            SettingsCardValueRow(
                title = "视频页展开与收起动画",
                value = videoTransitionStyle.label,
                onClick = { showTransitionPicker = true },
            )
            SettingsCardDivider()
            SettingsCardSwitchRow(
                title = "动效简介展开",
                subtitle = "展开简介时以曲线动效延续标题、头像与数据",
                checked = animatedDescriptionExpand,
                onCheckedChange = onAnimatedDescriptionExpandChange,
            )
        }
    }

    if (showTransitionPicker) {
        SettingsSingleChoiceSheet(
            title = "视频页展开与收起动画",
            options = VideoTransitionStyle.entries.map { style ->
                SettingsChoiceOption(value = style, label = style.label)
            },
            selected = videoTransitionStyle,
            onSelect = onVideoTransitionStyleChange,
            onDismiss = { showTransitionPicker = false },
        )
    }
}

@Composable
private fun PlaybackSettingsSection(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
) {
    val settings = state.settings
    val colors = MaterialTheme.colorScheme
    var sliderPlayerVolume by remember { mutableFloatStateOf(settings.playerVolume) }
    var activePicker by remember { mutableStateOf<PlaybackPickerDialog?>(null) }
    LaunchedEffect(settings.playerVolume) { sliderPlayerVolume = settings.playerVolume }

    val currentLoopMode = when {
        settings.playerSingleLoop -> PlaybackLoopMode.SINGLE
        settings.playerListLoop -> PlaybackLoopMode.LIST
        else -> PlaybackLoopMode.OFF
    }
    val unsupportedReason by viewModel.frameInterpolationUnsupported.collectAsStateWithLifecycle()
    val memcDisabledReason = if (settings.playerEngine == PlayerEngineType.LIBMPV) {
        "实时补帧仅支持 Media3 内核"
    } else {
        unsupportedReason
    }
    val rifeModels = viewModel.rifeStorage?.supportedModels.orEmpty()
    val rifeReason = if (rifeModels.isEmpty()) "此设备不支持 RIFE 补帧" else null

    Column(modifier = Modifier.fillMaxWidth()) {
        SettingsGroupCard(title = "常规") {
            SettingsCardSwitchRow(
                title = "进入视频直接播放",
                checked = settings.autoPlayOnOpen,
                onCheckedChange = viewModel::setAutoPlayOnOpen,
            )
            SettingsCardDivider()
            SettingsCardSwitchRow(
                title = "合集内自动连播",
                checked = settings.autoPlayCollection,
                onCheckedChange = viewModel::setAutoPlayCollection,
            )
            SettingsCardDivider()
            SettingsCardValueRow(
                title = "应用内小窗播放",
                value = settings.miniPlayerMode.label,
                onClick = { activePicker = PlaybackPickerDialog.MINI_PLAYER },
            )
            SettingsCardDivider()
            SettingsCardSwitchRow(
                title = "后台播放",
                checked = settings.backgroundPlayback,
                onCheckedChange = viewModel::setBackgroundPlayback,
            )
            AnimatedVisibility(visible = settings.backgroundPlayback) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    SettingsCardDivider()
                    SettingsCardSwitchRow(
                        title = "后台维持视频流",
                        subtitle = "后台保留视频画面，切回前台无需重新加载",
                        checked = settings.backgroundKeepVideoStream,
                        onCheckedChange = viewModel::setBackgroundKeepVideoStream,
                    )
                }
            }
        }

        SettingsGroupCard(title = "循环与画面") {
            SettingsCardValueRow(
                title = "循环模式",
                value = currentLoopMode.label,
                onClick = { activePicker = PlaybackPickerDialog.LOOP_MODE },
            )
            SettingsCardDivider()
            SettingsCardValueRow(
                title = "默认画面比例",
                value = settings.playerAspectMode.label,
                onClick = { activePicker = PlaybackPickerDialog.ASPECT_MODE },
            )
            SettingsCardDivider()
            SettingsCardValueRow(
                title = "默认播放速度",
                value = com.smdaf.app.ui.formatPlaybackSpeedLabel(settings.playerPlaybackSpeed),
                onClick = { activePicker = PlaybackPickerDialog.SPEED },
            )
        }

        SettingsGroupCard(title = "音频") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "播放器音量",
                        fontSize = 16.sp,
                        color = colors.onSurface,
                    )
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
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
            SettingsCardDivider()
            SettingsCardSwitchRow(
                title = "音量均衡",
                subtitle = "自动平衡不同视频的音量",
                checked = settings.volumeEqualizerEnabled,
                onCheckedChange = viewModel::setVolumeEqualizerEnabled,
            )
        }

        SettingsGroupCard(title = "设备硬解能力检测") {
            val report = state.deviceCodecReport
            val displaySummary = buildList {
                add("${report.maxDisplayRefreshRate.roundToInt()}Hz")
                if (report.supportsHdr10Pipeline) add("HDR10")
                if (report.supportsDolbyVisionPipeline) add("杜比视界")
            }.joinToString(" · ")
            SettingsKeyValueRow(label = "显示能力", value = displaySummary)
            SettingsCardDivider()
            SettingsKeyValueRow(
                label = "AV1",
                value = buildString {
                    append(report.av1.statusBadge)
                    if (report.av1.supports10BitHardware) append(" · 10bit")
                },
                emphasizeValue = report.av1.hardwareSupported,
            )
            SettingsCardDivider()
            SettingsKeyValueRow(
                label = "HEVC (H.265)",
                value = buildString {
                    append(report.hevc.statusBadge)
                    if (report.hevc.supports10BitHardware) append(" · 10bit")
                },
                emphasizeValue = report.hevc.hardwareSupported,
            )
            SettingsCardDivider()
            SettingsKeyValueRow(
                label = "AVC (H.264)",
                value = buildString {
                    append(report.avc.statusBadge)
                    if (report.avc.supports10BitHardware) append(" · 10bit")
                },
                emphasizeValue = report.avc.hardwareSupported,
            )
            SettingsCardDivider()
            SettingsKeyValueRow(
                label = "自动推荐",
                value = "${report.recommendedAutoCodec.shortLabel} 优先",
            )
        }

        SettingsGroupCard(title = "解码与渲染") {
            SettingsCardValueRow(
                title = "优先视频编码",
                value = settings.videoCodecPreference.shortLabel,
                onClick = { activePicker = PlaybackPickerDialog.CODEC },
            )
            SettingsCardDivider()
            SettingsCardValueRow(
                title = "播放内核",
                value = settings.playerEngine.shortLabel,
                onClick = { activePicker = PlaybackPickerDialog.ENGINE },
            )
            SettingsCardDivider()
            SettingsCardSwitchRow(
                title = "实时 60 帧补帧（MEMC）",
                subtitle = memcDisabledReason ?: "使用 GPU 双向光流补帧，持续掉帧时自动关闭",
                enabled = memcDisabledReason == null,
                checked = settings.frameInterpolationEnabled && memcDisabledReason == null,
                onCheckedChange = viewModel::setFrameInterpolationEnabled,
            )
            SettingsCardDivider()
            SettingsCardSwitchRow(
                title = "RIFE 补帧（实验性）",
                subtitle = rifeReason ?: when {
                    settings.rifeEnabled && settings.rifeModel !in rifeModels -> "${settings.rifeModel.label} 不可用，请选择其他模型"
                    settings.rifeEnabled && settings.rifeModel.backend == RifeBackend.QNN ->
                        "Hexagon 与 Adreno 协同补帧，支持最高 1080P 的 H.264 SDR 片源"
                    else -> "使用 H.264 SDR 片源生成补帧版，可用当前内核播放"
                },
                enabled = rifeReason == null,
                checked = settings.rifeEnabled && rifeReason == null,
                onCheckedChange = viewModel::setRifeEnabled,
            )
            AnimatedVisibility(visible = settings.rifeEnabled && rifeReason == null) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    SettingsCardDivider()
                    SettingsCardValueRow(
                        title = "RIFE 补帧模型",
                        value = "RIFE ${settings.rifeModel.label}",
                        onClick = { activePicker = PlaybackPickerDialog.RIFE_MODEL },
                    )
                }
            }
            SettingsCardDivider()
            SettingsCardSwitchRow(
                title = "显示视频帧率",
                subtitle = if (settings.playerEngine == PlayerEngineType.LIBMPV) {
                    "视频左上角显示片源帧率和 libmpv 估算帧率"
                } else {
                    "视频左上角显示片源帧率、实时输出帧率和补帧状态"
                },
                checked = settings.showVideoFps,
                onCheckedChange = viewModel::setShowVideoFps,
            )
        }

        SettingsGroupCard(title = "空降助手（SponsorBlock）") {
            SettingsCardSwitchRow(
                title = "启用空降助手",
                subtitle = "查询众包接口（bsbsb.top）跳过广告与恰饭片段，不含 B 站 Cookie",
                checked = settings.sponsorBlockEnabled,
                onCheckedChange = viewModel::setSponsorBlockEnabled,
            )
            AnimatedVisibility(visible = settings.sponsorBlockEnabled) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    SettingsCardDivider()
                    SettingsCardValueRow(
                        title = "跳过策略",
                        value = settings.sponsorBlockSkipMode.label,
                        onClick = { activePicker = PlaybackPickerDialog.SPONSOR_BLOCK_MODE },
                    )
                }
            }
        }
    }

    when (activePicker) {
        PlaybackPickerDialog.MINI_PLAYER -> SettingsSingleChoiceSheet(
            title = "应用内小窗播放",
            options = MiniPlayerMode.entries.map { mode ->
                SettingsChoiceOption(
                    value = mode,
                    label = mode.label,
                    description = mode.description,
                )
            },
            selected = settings.miniPlayerMode,
            onSelect = viewModel::setMiniPlayerMode,
            onDismiss = { activePicker = null },
        )
        PlaybackPickerDialog.LOOP_MODE -> SettingsSingleChoiceSheet(
            title = "循环模式",
            options = PlaybackLoopMode.entries.map { mode ->
                SettingsChoiceOption(value = mode, label = mode.label)
            },
            selected = currentLoopMode,
            onSelect = { mode ->
                when (mode) {
                    PlaybackLoopMode.OFF -> {
                        if (settings.playerSingleLoop) viewModel.setPlayerSingleLoop(false)
                        if (settings.playerListLoop) viewModel.setPlayerListLoop(false)
                    }
                    PlaybackLoopMode.SINGLE -> viewModel.setPlayerSingleLoop(true)
                    PlaybackLoopMode.LIST -> viewModel.setPlayerListLoop(true)
                }
            },
            onDismiss = { activePicker = null },
        )
        PlaybackPickerDialog.ASPECT_MODE -> SettingsSingleChoiceSheet(
            title = "默认画面比例",
            options = PlayerAspectMode.entries.map { mode ->
                SettingsChoiceOption(value = mode, label = mode.label)
            },
            selected = settings.playerAspectMode,
            onSelect = viewModel::setPlayerAspectMode,
            onDismiss = { activePicker = null },
        )
        PlaybackPickerDialog.SPEED -> SettingsSingleChoiceSheet(
            title = "默认播放速度",
            options = PLAYBACK_SPEED_PRESETS.map { speed ->
                SettingsChoiceOption(
                    value = speed,
                    label = com.smdaf.app.ui.formatPlaybackSpeedLabel(speed),
                )
            },
            selected = PLAYBACK_SPEED_PRESETS.minByOrNull { abs(it - settings.playerPlaybackSpeed) },
            onSelect = viewModel::setPlayerPlaybackSpeed,
            onDismiss = { activePicker = null },
        )
        PlaybackPickerDialog.CODEC -> SettingsSingleChoiceSheet(
            title = "优先视频编码",
            options = VideoCodecPreference.entries.map { codec ->
                val desc = when (codec) {
                    VideoCodecPreference.AUTO -> state.deviceCodecReport.autoRecommendationSummary()
                    else -> {
                        val hw = state.deviceCodecReport.supportFor(codec)?.hardwareSupported == true
                        if (hw) "支持硬解，同画质优先选用" else "仅软解，高帧率更耗电"
                    }
                }
                val label = when (codec) {
                    VideoCodecPreference.AUTO -> codec.label
                    else -> {
                        val hw = state.deviceCodecReport.supportFor(codec)?.hardwareSupported == true
                        "${codec.shortLabel}（${if (hw) "硬解" else "软解"}）"
                    }
                }
                SettingsChoiceOption(value = codec, label = label, description = desc)
            },
            selected = settings.videoCodecPreference,
            onSelect = viewModel::setVideoCodecPreference,
            onDismiss = { activePicker = null },
        )
        PlaybackPickerDialog.ENGINE -> SettingsSingleChoiceSheet(
            title = "播放内核",
            options = PlayerEngineType.entries.map { engine ->
                val desc = when (engine) {
                    PlayerEngineType.MEDIA3 -> "系统硬解直出更省电，支持后台无缝切集"
                    PlayerEngineType.LIBMPV -> "独立渲染管线，支持高质量缩放与 HDR 色调映射"
                }
                SettingsChoiceOption(value = engine, label = engine.label, description = desc)
            },
            selected = settings.playerEngine,
            onSelect = viewModel::setPlayerEngine,
            onDismiss = { activePicker = null },
        )
        PlaybackPickerDialog.RIFE_MODEL -> SettingsSingleChoiceSheet(
            title = "RIFE 补帧模型",
            options = rifeModels.map { model ->
                SettingsChoiceOption(value = model, label = "RIFE ${model.label}")
            },
            selected = settings.rifeModel,
            onSelect = viewModel::setRifeModel,
            onDismiss = { activePicker = null },
        )
        PlaybackPickerDialog.SPONSOR_BLOCK_MODE -> SettingsSingleChoiceSheet(
            title = "跳过策略",
            options = SponsorBlockSkipMode.entries.map { mode ->
                val desc = when (mode) {
                    SponsorBlockSkipMode.AUTO -> "进入广告或片头片尾区间时自动跳过，支持撤销跳回"
                    SponsorBlockSkipMode.MANUAL -> "进入区间时在播放器右下角提示，手动点按跳过"
                }
                SettingsChoiceOption(value = mode, label = mode.label, description = desc)
            },
            selected = settings.sponsorBlockSkipMode,
            onSelect = viewModel::setSponsorBlockSkipMode,
            onDismiss = { activePicker = null },
        )
        null -> Unit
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
        SettingsGroupCard(title = "AI 讨论提炼") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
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
        SettingsGroupCard(title = "消息与通知") {
            SettingsCardSwitchRow(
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
}

private var storageRifeNotificationRequested = false

@Composable
private fun RifeStorageSection(tasks: RifeStorage) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val hasRegistry = androidx.activity.compose.LocalActivityResultRegistryOwner.current != null
    val notificationLauncher = if (hasRegistry) {
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    } else null
    fun requestRifeNotification() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !storageRifeNotificationRequested &&
            notificationLauncher != null &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            storageRifeNotificationRequested = true
            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    val sources by tasks.sources.collectAsStateWithLifecycle()
    val entries by tasks.entries.collectAsStateWithLifecycle()
    var playbackBytes by remember(tasks) { mutableStateOf<Long?>(null) }
    var clearing by remember { mutableStateOf(false) }
    var deleteSourceKey by remember { mutableStateOf<String?>(null) }
    var deleteKey by remember { mutableStateOf<String?>(null) }
    fun size(bytes: Long) = android.text.format.Formatter.formatFileSize(context, bytes)

    LaunchedEffect(tasks) {
        tasks.refreshDownloads()
        playbackBytes = tasks.playbackCacheBytes()
    }

    SettingsGroupCard(title = "播放缓存") {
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
    }
    if (sources.isNotEmpty()) {
        SettingsGroupCard(title = "下载 · ${size(sources.values.sumOf { it.bytes })}") {
            sources.values.forEachIndexed { index, source ->
                if (index > 0) SettingsCardDivider()
                StorageRow(
                    title = source.title,
                    detail = "${source.quality} · ${size(source.bytes)}",
                    status = when {
                        source.error != null -> source.error
                        !source.ready -> "下载中"
                        source.inUse -> "使用中"
                        else -> null
                    },
                ) {
                    TextButton(enabled = !source.inUse, onClick = { deleteSourceKey = source.key }) { Text("删除") }
                }
            }
        }
    }

    val entryGroups = remember(entries) {
        entries.values.groupBy { it.partKey }.values.toList()
    }
    val hasMultipleIncomplete = remember(entries) {
        entries.values.count { !it.ready && it.error == null && !it.paused } > 1
    }
    SettingsGroupCard(title = "AI 补帧 · ${size(entries.values.sumOf { it.bytes })}") {
        Text(
            text = tasks.path,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 13.sp,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
        )
        entryGroups.forEach { group ->
            val groupSources = group.map { it.sourceKey }.distinct().mapNotNull { sources[it] }
            val sourceSummary = if (groupSources.isNotEmpty()) {
                val totalSourceBytes = groupSources.sumOf { it.bytes }
                "原片 ${size(totalSourceBytes)}"
            } else {
                null
            }
            if (group.size > 1) {
                SettingsCardDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = group.first().title,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (sourceSummary != null) {
                        Text(
                            text = sourceSummary,
                            fontSize = 12.5.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            group.forEach { entry ->
                SettingsCardDivider()
                val statusText = when {
                    entry.error != null -> entry.failedStage
                        ?.takeIf { it.isNotBlank() && !entry.error.orEmpty().contains(it) }
                        ?.let { "$it · ${entry.error}" }
                        ?: entry.error
                    !entry.ready || entry.inUse -> entry.progressLabel
                    else -> null
                }
                StorageRow(
                    title = if (group.size > 1) "${entry.quality} · RIFE ${entry.model.displayLabel}" else entry.title,
                    detail = if (group.size > 1) {
                        size(entry.bytes)
                    } else {
                        "${entry.quality} · RIFE ${entry.model.displayLabel} · ${size(entry.bytes)}"
                    },
                    status = statusText,
                ) {
                    if (entry.error != null && entry.canRetry) {
                        TextButton(onClick = {
                            requestRifeNotification()
                            tasks.retry(entry.key)
                        }) { Text("续算") }
                    } else if (!entry.ready && entry.error == null) {
                        if (!entry.computing && !entry.paused && !entry.pinned && hasMultipleIncomplete) {
                            TextButton(onClick = { tasks.pin(entry.key) }) { Text("置顶") }
                        }
                        TextButton(onClick = {
                            if (entry.paused) requestRifeNotification()
                            tasks.pause(entry.key, !entry.paused)
                        }) {
                            Text(if (entry.paused) "继续" else "暂停")
                        }
                    }
                    TextButton(enabled = !entry.inUse, onClick = { deleteKey = entry.key }) { Text("删除") }
                }
            }
        }
    }

    sources[deleteSourceKey]?.let { source ->
        val dismiss = { deleteSourceKey = null }
        AlertDialog(
            onDismissRequest = dismiss,
            title = { Text(if (source.ready) "删除已下载的原片？" else "删除下载任务？") },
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
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.5.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(detail, fontSize = 13.sp, color = colors.onSurfaceVariant)
            status?.let { Text(it, fontSize = 13.sp, color = colors.onSurfaceVariant) }
        }
        actions()
    }
}

@Composable
private fun AboutSettingsSection(
    appVersionName: String,
    updateChannel: UpdateChannel,
    isCheckingUpdate: Boolean,
    onCheckForUpdate: () -> Unit,
    onUpdateChannelChange: (UpdateChannel) -> Unit,
) {
    var showChannelPicker by remember { mutableStateOf(false) }
    var showFeedback by remember { mutableStateOf(false) }
    val versionDisplay = appVersionName.trim().takeIf { it.isNotEmpty() }?.let { version ->
        if (version.startsWith("v", ignoreCase = true)) version else "v$version"
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        SettingsGroupCard(title = "应用更新") {
            SettingsCardValueRow(
                title = "检查更新",
                value = if (isCheckingUpdate) "检查中…" else versionDisplay,
                enabled = !isCheckingUpdate,
                onClick = onCheckForUpdate,
            )
            SettingsCardDivider()
            SettingsCardValueRow(
                title = "更新渠道",
                value = updateChannel.label,
                onClick = { showChannelPicker = true },
            )
        }
        SettingsGroupCard(title = "反馈") {
            SettingsCardValueRow(
                title = "应用内反馈",
                value = null,
                onClick = { showFeedback = true },
            )
        }
    }

    if (showChannelPicker) {
        SettingsSingleChoiceSheet(
            title = "更新渠道",
            options = UpdateChannel.entries.map { channel ->
                SettingsChoiceOption(
                    value = channel,
                    label = channel.label,
                    description = channel.description,
                )
            },
            selected = updateChannel,
            onSelect = onUpdateChannelChange,
            onDismiss = { showChannelPicker = false },
        )
    }

    if (showFeedback) {
        FeedbackDialog(onDismiss = { showFeedback = false })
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
        color = if (isDark) SettingsGroupCardDark else colors.surfaceVariant.copy(alpha = 0.72f),
        shape = RoundedCornerShape(14.dp),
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
