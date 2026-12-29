package com.smdaf.app.feature.video.player.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.smdaf.app.domain.RifeBackend
import com.smdaf.app.domain.RifeModel
import com.smdaf.app.feature.video.player.engine.RifeSessionState
import com.smdaf.app.feature.video.player.engine.RifeTaskControls
import com.smdaf.app.feature.video.player.engine.VideoCacheAction
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smdaf.app.domain.PlayerAspectMode
import com.smdaf.app.feature.video.player.SLEEP_TIMER_EXTEND_MINUTES
import com.smdaf.app.feature.video.player.SLEEP_TIMER_PRESET_MINUTES
import com.smdaf.app.feature.video.player.SleepTimerState
import com.smdaf.app.feature.video.player.formatBadgeText
import com.smdaf.app.ui.components.SmdafBottomSheet
import com.smdaf.app.ui.components.SmdafSwitch
import com.smdaf.app.ui.designsystem.SmdafIcons
import com.smdaf.app.ui.theme.NightSurfaceContainerLow
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.math.abs

internal val PLAYBACK_SPEED_OPTIONS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f, 3f)

private val YouTubeDarkPanel = NightSurfaceContainerLow
private val YouTubeDarkText = Color(0xFFF1F1F1)
private val YouTubeDarkMuted = Color(0xFFAAAAAA)
private val YouTubeDarkDivider = Color(0xFF383838)
private var rifeNotificationPermissionRequested = false

@Composable
private fun rememberRifeNotificationRequester(): () -> Unit {
    val context = LocalContext.current
    val hasRegistry = LocalActivityResultRegistryOwner.current != null
    val launcher = if (hasRegistry) {
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    } else null
    return {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !rifeNotificationPermissionRequested &&
            launcher != null &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            rifeNotificationPermissionRequested = true
            launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}

private enum class PlayerSettingsSubPage(val title: String) {
    ASPECT("画面比例"),
    QUALITY("画质"),
    RIFE("AI 补帧"),
    RIFE_GENERATE("生成新版本"),
    SPEED("播放速度"),
    SLEEP_TIMER("定时关闭"),
}

@Immutable
data class PlayerSettingsCallbacks(
    val onAspectModeChange: (PlayerAspectMode) -> Unit = {},
    val onSingleLoopChange: (Boolean) -> Unit = {},
    val onListLoopChange: (Boolean) -> Unit = {},
    val onBackgroundPlaybackChange: (Boolean) -> Unit = {},
    val onSetSleepTimerMinutes: (Int) -> Unit = {},
    val onExtendSleepTimer: () -> Unit = {},
    val onSetSleepTimerEndOfVideo: () -> Unit = {},
    val onCancelSleepTimer: () -> Unit = {},
    val onOpenMorePlaybackSettings: () -> Unit = {},
)

/**
 * YouTube 风格播放器设置底部弹层：
 * - 非全屏态：固定高度至视频简介未展开态卡片底沿，含播放速度选项；
 * - 竖屏全屏态：采用悬浮圆角深色卡片，自底向上高度为屏幕的 1/2，去除倍速选项。
 */
@Composable
fun PlayerSettingsSheet(
    aspectMode: PlayerAspectMode,
    qualities: List<String>,
    preferredQuality: String?,
    activeQualityLabel: String?,
    activeVideoFrameRate: Float = 0f,
    fallbackQualityLabel: String,
    playbackSpeed: Float,
    showAspectMode: Boolean = true,
    showSpeed: Boolean,
    darkSurface: Boolean,
    floating: Boolean,
    singleLoop: Boolean,
    listLoop: Boolean,
    backgroundPlayback: Boolean,
    sleepTimerState: SleepTimerState = SleepTimerState.Off,
    showSleepTimer: Boolean = false,
    onSelectQuality: (String?) -> Unit,
    onSelectSpeed: (Float) -> Unit,
    callbacks: PlayerSettingsCallbacks,
    onDismiss: () -> Unit,
    anchorTopPx: Int? = null,
    heightFraction: Float? = null,
    rifeSession: RifeSessionState? = null,
    videoCache: VideoCacheAction? = null,
    rifeControls: RifeTaskControls? = null,
    onSelectRifeVersion: ((String?) -> Unit)? = null,
    onGenerateRife: ((RifeModel, String) -> Unit)? = null,
    onCompareRife: ((String) -> Unit)? = null,
) {
    SmdafBottomSheet(
        onDismissRequest = onDismiss,
        anchorTopPx = anchorTopPx,
        heightFraction = heightFraction,
        floating = floating,
        darkSurface = darkSurface,
    ) {
        PlayerSettingsMenuContent(
            aspectMode = aspectMode,
            qualities = qualities,
            preferredQuality = preferredQuality,
            activeQualityLabel = activeQualityLabel,
            activeVideoFrameRate = activeVideoFrameRate,
            fallbackQualityLabel = fallbackQualityLabel,
            playbackSpeed = playbackSpeed,
            showAspectMode = showAspectMode,
            showSpeed = showSpeed,
            darkSurface = darkSurface,
            singleLoop = singleLoop,
            listLoop = listLoop,
            backgroundPlayback = backgroundPlayback,
            sleepTimerState = sleepTimerState,
            showSleepTimer = showSleepTimer,
            onSelectQuality = onSelectQuality,
            onSelectSpeed = onSelectSpeed,
            callbacks = callbacks,
            onDismiss = onDismiss,
            rifeSession = rifeSession,
            videoCache = videoCache,
            rifeControls = rifeControls,
            onSelectRifeVersion = onSelectRifeVersion,
            onGenerateRife = onGenerateRife,
            onCompareRife = onCompareRife,
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 10.dp),
        )
    }
}

/** 横屏全屏态共享右侧滑出深色侧边栏壳子，供播放器设置与播放队列复用。 */
@Composable
fun PlayerOverlaySidebar(
    visible: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    widthFraction: Float = 0.42f,
    scrollable: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    BackHandler(enabled = visible, onBack = onDismiss)
    val latestOnDismiss by rememberUpdatedState(onDismiss)
    Box(modifier = modifier.fillMaxSize()) {
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(tween(200)),
            exit = fadeOut(tween(180)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.45f))
                    .then(
                        if (visible) {
                            Modifier.pointerInput(Unit) { detectTapGestures { latestOnDismiss() } }
                        } else {
                            Modifier
                        },
                    ),
            )
        }
        AnimatedVisibility(
            visible = visible,
            enter = slideInHorizontally(tween(240, easing = FastOutSlowInEasing)) { it },
            exit = slideOutHorizontally(tween(180)) { it },
            modifier = Modifier.align(Alignment.CenterEnd),
        ) {
            val panelInsets = WindowInsets.displayCutout
                .union(WindowInsets.navigationBars)
                .only(WindowInsetsSides.End + WindowInsetsSides.Vertical)
            Column(
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(widthFraction)
                    .widthIn(min = 280.dp, max = 380.dp)
                    .padding(vertical = 10.dp, horizontal = 10.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(YouTubeDarkPanel.copy(alpha = 0.96f))
                    .then(
                        if (visible) {
                            Modifier.pointerInput(Unit) { detectTapGestures { } }
                        } else {
                            Modifier
                        },
                    )
                    .windowInsetsPadding(panelInsets)
                    .then(if (scrollable) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                    .padding(vertical = 8.dp),
                content = content,
            )
        }
    }
}

/** 横屏全屏态 YouTube 风格右侧滑出侧边栏（去除倍速设置）。 */
@Composable
internal fun PlayerSettingsSidebar(
    visible: Boolean,
    aspectMode: PlayerAspectMode,
    qualities: List<String>,
    preferredQuality: String?,
    activeQualityLabel: String?,
    fallbackQualityLabel: String,
    singleLoop: Boolean,
    listLoop: Boolean,
    backgroundPlayback: Boolean,
    onSelectQuality: (String?) -> Unit,
    callbacks: PlayerSettingsCallbacks,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    activeVideoFrameRate: Float = 0f,
    sleepTimerState: SleepTimerState = SleepTimerState.Off,
    showSleepTimer: Boolean = false,
    rifeSession: RifeSessionState? = null,
    videoCache: VideoCacheAction? = null,
    rifeControls: RifeTaskControls? = null,
    onSelectRifeVersion: ((String?) -> Unit)? = null,
    onGenerateRife: ((RifeModel, String) -> Unit)? = null,
    onCompareRife: ((String) -> Unit)? = null,
) {
    PlayerOverlaySidebar(
        visible = visible,
        onDismiss = onDismiss,
        modifier = modifier,
        widthFraction = 0.42f,
        scrollable = true,
    ) {
        PlayerSettingsMenuContent(
            aspectMode = aspectMode,
            qualities = qualities,
            preferredQuality = preferredQuality,
            activeQualityLabel = activeQualityLabel,
            activeVideoFrameRate = activeVideoFrameRate,
            fallbackQualityLabel = fallbackQualityLabel,
            playbackSpeed = 1f,
            showAspectMode = true,
            showSpeed = false,
            darkSurface = true,
            singleLoop = singleLoop,
            listLoop = listLoop,
            backgroundPlayback = backgroundPlayback,
            sleepTimerState = sleepTimerState,
            showSleepTimer = showSleepTimer,
            onSelectQuality = onSelectQuality,
            onSelectSpeed = {},
            callbacks = callbacks,
            onDismiss = onDismiss,
            rifeSession = rifeSession,
            videoCache = videoCache,
            rifeControls = rifeControls,
            onSelectRifeVersion = onSelectRifeVersion,
            onGenerateRife = onGenerateRife,
            onCompareRife = onCompareRife,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun PlayerSettingsMenuContent(
    aspectMode: PlayerAspectMode,
    qualities: List<String>,
    preferredQuality: String?,
    activeQualityLabel: String?,
    fallbackQualityLabel: String,
    playbackSpeed: Float,
    showAspectMode: Boolean,
    showSpeed: Boolean,
    darkSurface: Boolean,
    singleLoop: Boolean,
    listLoop: Boolean,
    backgroundPlayback: Boolean,
    sleepTimerState: SleepTimerState,
    showSleepTimer: Boolean,
    onSelectQuality: (String?) -> Unit,
    onSelectSpeed: (Float) -> Unit,
    callbacks: PlayerSettingsCallbacks,
    onDismiss: () -> Unit,
    rifeSession: RifeSessionState?,
    videoCache: VideoCacheAction?,
    rifeControls: RifeTaskControls?,
    onSelectRifeVersion: ((String?) -> Unit)?,
    onGenerateRife: ((RifeModel, String) -> Unit)?,
    onCompareRife: ((String) -> Unit)?,
    modifier: Modifier = Modifier,
    activeVideoFrameRate: Float = 0f,
) {
    var subPage by remember { mutableStateOf<PlayerSettingsSubPage?>(null) }
    var progressTaskKey by remember { mutableStateOf<String?>(null) }
    var nowElapsedMs by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(showAspectMode, showSleepTimer, rifeSession?.visible) {
        if (!showAspectMode && subPage == PlayerSettingsSubPage.ASPECT) {
            subPage = null
        }
        if (!showSleepTimer && subPage == PlayerSettingsSubPage.SLEEP_TIMER) {
            subPage = null
        }
        if (rifeSession?.visible != true && (subPage == PlayerSettingsSubPage.RIFE || subPage == PlayerSettingsSubPage.RIFE_GENERATE)) {
            subPage = null
        }
    }
    LaunchedEffect(sleepTimerState) {
        nowElapsedMs = SystemClock.elapsedRealtime()
        if (sleepTimerState is SleepTimerState.Countdown) {
            while (isActive) {
                delay(1_000L)
                nowElapsedMs = SystemClock.elapsedRealtime()
            }
        }
    }
    BackHandler(enabled = subPage != null) {
        subPage = if (subPage == PlayerSettingsSubPage.RIFE_GENERATE) PlayerSettingsSubPage.RIFE else null
    }

    val colors = MaterialTheme.colorScheme
    val primaryText = if (darkSurface) YouTubeDarkText else colors.onSurface
    val mutedText = if (darkSurface) YouTubeDarkMuted else colors.onSurfaceVariant
    val dividerColor = if (darkSurface) YouTubeDarkDivider else colors.outline.copy(alpha = 0.45f)
    val requestRifeNotification = rememberRifeNotificationRequester()

    val canSelectQuality = qualities.size > 1
    val activeQualityDisplay = activeQualityLabel
        ?.takeIf { it.isNotBlank() && it != "自动" }
        ?.let { formatQualityDisplayLabel(it, activeVideoFrameRate) }
    val qualityValue = when {
        preferredQuality != null -> formatQualityDisplayLabel(preferredQuality, activeVideoFrameRate)
        activeQualityDisplay != null -> "自动 ($activeQualityDisplay)"
        qualities.size == 1 -> formatQualityDisplayLabel(qualities.first(), activeVideoFrameRate)
        fallbackQualityLabel.isNotBlank() && fallbackQualityLabel != "自动" ->
            "自动 (${formatQualityDisplayLabel(fallbackQualityLabel, activeVideoFrameRate)})"
        else -> "自动"
    }
    val speedValue = formatSpeedDisplay(playbackSpeed)

    val progressItem = progressTaskKey?.let { key ->
        rifeSession?.versions?.firstOrNull { it.key == key }
    }
    val progressEntry = progressItem?.entry
    val progressRunning = progressEntry != null && !progressEntry.ready && progressEntry.error == null
    if (progressRunning && rifeControls != null) {
        AlertDialog(
            onDismissRequest = { progressTaskKey = null },
            title = { Text("AI 补帧") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("${progressEntry.quality} · RIFE ${progressEntry.model.displayLabel}")
                    val sourceBytes = videoCache?.entry?.takeIf { it.key == progressEntry.sourceKey }?.bytes ?: 0L
                    val downloaded = android.text.format.Formatter.formatFileSize(LocalContext.current, sourceBytes)
                    Text(
                        if (progressEntry.progress == null && sourceBytes > 0) "${progressEntry.status} · $downloaded"
                        else progressEntry.progressLabel,
                    )
                    val percent = progressEntry.progress?.takeIf { it in 1..99 }
                    if (percent != null) {
                        LinearProgressIndicator(progress = { percent / 100f }, modifier = Modifier.fillMaxWidth())
                    } else if (!progressEntry.paused || progressEntry.computing) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }
            },
            confirmButton = {
                Row {
                    if (!progressEntry.computing && !progressEntry.paused && !progressEntry.pinned) {
                        TextButton(onClick = { rifeControls.pin(progressEntry.key) }) { Text("置顶") }
                    }
                    TextButton(onClick = {
                        if (progressEntry.paused) {
                            requestRifeNotification()
                            rifeControls.pause(progressEntry.key, false)
                        }
                        progressTaskKey = null
                    }) { Text(if (progressEntry.paused) "继续" else "关闭") }
                }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        progressTaskKey = null
                        rifeControls.cancel(progressEntry.key)
                    }) { Text("放弃") }
                    if (!progressEntry.paused) {
                        TextButton(onClick = { rifeControls.pause(progressEntry.key, true) }) {
                            Text("暂停")
                        }
                    }
                }
            },
        )
    }
    LaunchedEffect(progressRunning) { if (!progressRunning) progressTaskKey = null }

    AnimatedContent(
        targetState = subPage,
        transitionSpec = {
            if (targetState != null) {
                (slideInHorizontally(tween(200)) { it / 4 } + fadeIn(tween(180))) togetherWith
                    (slideOutHorizontally(tween(160)) { -it / 6 } + fadeOut(tween(140)))
            } else {
                (slideInHorizontally(tween(200)) { -it / 4 } + fadeIn(tween(180))) togetherWith
                    (slideOutHorizontally(tween(160)) { it / 6 } + fadeOut(tween(140)))
            }
        },
        label = "player-settings-drilldown",
        modifier = modifier,
    ) { page ->
        when (page) {
            null -> Column(modifier = Modifier.fillMaxWidth()) {
                // 1. 画面比例（仅全屏展示）
                if (showAspectMode) {
                    YouTubeActionRow(
                        icon = SmdafIcons.Maximize,
                        title = "画面比例",
                        trailingValue = aspectMode.label,
                        showChevron = true,
                        primaryText = primaryText,
                        mutedText = mutedText,
                        onClick = { subPage = PlayerSettingsSubPage.ASPECT },
                    )
                }
                // 2. 画质
                YouTubeActionRow(
                    icon = SmdafIcons.Settings,
                    title = "画质",
                    trailingValue = qualityValue,
                    showChevron = canSelectQuality,
                    enabled = canSelectQuality,
                    primaryText = primaryText,
                    mutedText = mutedText,
                    onClick = { if (canSelectQuality) subPage = PlayerSettingsSubPage.QUALITY },
                )
                if (videoCache != null) {
                    val cached = videoCache.entry
                    YouTubeActionRow(
                        icon = SmdafIcons.Download,
                        title = when {
                            cached == null -> "缓存视频"
                            cached.ready -> "视频已缓存"
                            cached.error != null -> "重新缓存视频"
                            else -> "视频缓存中"
                        },
                        trailingValue = videoCache.quality,
                        showChevron = false,
                        enabled = cached == null || cached.error != null,
                        primaryText = primaryText,
                        mutedText = mutedText,
                        onClick = videoCache.cache,
                    )
                }
                if (rifeSession?.visible == true) {
                    val active = rifeSession.activeVersion
                    val runningVersion = rifeSession.versions.firstOrNull { !it.entry.ready && it.entry.error == null }
                    val readyVersions = rifeSession.versions.filter { it.entry.ready }
                    val trailing = when {
                        active != null -> "${active.quality} · ${active.model.displayLabel}"
                        runningVersion != null -> "${runningVersion.quality} · ${runningVersion.entry.progressLabel}"
                        readyVersions.size == 1 -> "${readyVersions.first().quality} · ${readyVersions.first().model.displayLabel}"
                        readyVersions.size > 1 -> "${readyVersions.size} 个版本"
                        rifeSession.defaultGenerate != null ->
                            "${rifeSession.defaultGenerate.quality} · ${rifeSession.defaultGenerate.model.displayLabel}"
                        else -> null
                    }
                    YouTubeActionRow(
                        icon = SmdafIcons.Sparkles,
                        title = "AI 补帧",
                        trailingValue = trailing,
                        showChevron = true,
                        primaryText = primaryText,
                        mutedText = mutedText,
                        onClick = { subPage = PlayerSettingsSubPage.RIFE },
                    )
                }
                // 3. 播放速度（仅非全屏展示）
                if (showSpeed) {
                    YouTubeActionRow(
                        icon = SmdafIcons.Speed,
                        title = "播放速度",
                        trailingValue = speedValue,
                        showChevron = true,
                        primaryText = primaryText,
                        mutedText = mutedText,
                        onClick = { subPage = PlayerSettingsSubPage.SPEED },
                    )
                }
                // 4. 单集循环 / 列表循环 / 后台播放
                YouTubeSwitchRow(
                    icon = SmdafIcons.Repeat1,
                    title = "单集循环",
                    checked = singleLoop,
                    onCheckedChange = callbacks.onSingleLoopChange,
                    primaryText = primaryText,
                    darkSurface = darkSurface,
                )
                YouTubeSwitchRow(
                    icon = SmdafIcons.Repeat,
                    title = "列表循环",
                    checked = listLoop,
                    onCheckedChange = callbacks.onListLoopChange,
                    primaryText = primaryText,
                    darkSurface = darkSurface,
                )
                YouTubeSwitchRow(
                    icon = SmdafIcons.Headphones,
                    title = "后台播放",
                    checked = backgroundPlayback,
                    onCheckedChange = callbacks.onBackgroundPlaybackChange,
                    primaryText = primaryText,
                    darkSurface = darkSurface,
                )
                // 4.5 定时关闭
                if (showSleepTimer) {
                    YouTubeActionRow(
                        icon = SmdafIcons.SleepTimer,
                        title = "定时关闭",
                        trailingValue = sleepTimerState.formatBadgeText(nowElapsedMs),
                        showChevron = true,
                        primaryText = primaryText,
                        mutedText = mutedText,
                        onClick = { subPage = PlayerSettingsSubPage.SLEEP_TIMER },
                    )
                }
                // 5. 更多播放设置
                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 4.dp),
                    thickness = 0.5.dp,
                    color = dividerColor,
                )
                YouTubeActionRow(
                    icon = SmdafIcons.Sliders,
                    title = "更多播放设置",
                    trailingValue = null,
                    showChevron = true,
                    primaryText = primaryText,
                    mutedText = mutedText,
                    onClick = {
                        onDismiss()
                        callbacks.onOpenMorePlaybackSettings()
                    },
                )
            }

            PlayerSettingsSubPage.ASPECT -> SubPageContainer(
                title = page.title,
                headerColor = mutedText,
                dividerColor = dividerColor,
                onBack = { subPage = null },
            ) {
                PlayerAspectMode.entries.forEach { mode ->
                    YouTubeRadioOptionRow(
                        label = mode.label,
                        selected = aspectMode == mode,
                        primaryText = primaryText,
                        onClick = {
                            callbacks.onAspectModeChange(mode)
                            subPage = null
                        },
                    )
                }
            }

            PlayerSettingsSubPage.QUALITY -> SubPageContainer(
                title = page.title,
                headerColor = mutedText,
                dividerColor = dividerColor,
                onBack = { subPage = null },
            ) {
                val autoLabel = if (activeQualityDisplay != null) {
                    "自动 ($activeQualityDisplay)"
                } else {
                    "自动"
                }
                YouTubeRadioOptionRow(
                    label = autoLabel,
                    selected = preferredQuality == null,
                    primaryText = primaryText,
                    onClick = {
                        onSelectQuality(null)
                        subPage = null
                    },
                )
                qualities.forEach { quality ->
                    YouTubeRadioOptionRow(
                        label = formatQualityDisplayLabel(quality),
                        selected = preferredQuality == quality,
                        primaryText = primaryText,
                        onClick = {
                            onSelectQuality(quality)
                            subPage = null
                        },
                    )
                }
            }

            PlayerSettingsSubPage.RIFE -> SubPageContainer(
                title = page.title,
                headerColor = mutedText,
                dividerColor = dividerColor,
                onBack = { subPage = null },
            ) {
                val state = rifeSession
                if (state != null) {
                    YouTubeRadioOptionRow(
                        label = "原片",
                        selected = state.playingKey == null,
                        primaryText = primaryText,
                        onClick = { onSelectRifeVersion?.invoke(null) },
                    )
                    state.versions.forEach { item ->
                        val itemEntry = item.entry
                        val isRunning = !itemEntry.ready && itemEntry.error == null
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = itemEntry.ready || isRunning) {
                                    when {
                                        itemEntry.ready && !item.playing -> onSelectRifeVersion?.invoke(item.key)
                                        isRunning -> progressTaskKey = item.key
                                    }
                                }
                                .padding(horizontal = 20.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier.size(22.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (item.playing) {
                                    Icon(
                                        imageVector = SmdafIcons.Check,
                                        contentDescription = "已选",
                                        tint = primaryText,
                                        modifier = Modifier.size(19.dp),
                                    )
                                }
                            }
                            Spacer(Modifier.width(16.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${item.quality} · ${item.model.displayLabel}",
                                    fontSize = 15.5.sp,
                                    color = primaryText,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                when {
                                    itemEntry.error != null -> {
                                        val detail = itemEntry.failedStage
                                            ?.takeIf { it.isNotBlank() && !itemEntry.error.orEmpty().contains(it) }
                                            ?.let { "$it · ${itemEntry.error}" }
                                            ?: itemEntry.error.orEmpty()
                                        Text(detail, fontSize = 13.sp, color = mutedText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    isRunning -> {
                                        val label = itemEntry.progress
                                            ?.takeIf { it in 1..99 && itemEntry.computing && !itemEntry.paused }
                                            ?.let { "$it%" }
                                            ?: itemEntry.progressLabel
                                        Text(label, fontSize = 13.sp, color = mutedText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                            when {
                                itemEntry.ready -> {
                                    if (!item.playing && onSelectRifeVersion != null) {
                                        TextButton(onClick = { onSelectRifeVersion(item.key) }) {
                                            Text("播放", color = primaryText)
                                        }
                                    }
                                    if (item.canCompare && onCompareRife != null) {
                                        TextButton(onClick = { onCompareRife(item.key) }) {
                                            Text("对比", color = mutedText)
                                        }
                                    }
                                }
                                isRunning && rifeControls != null -> {
                                    TextButton(onClick = {
                                        if (itemEntry.paused) requestRifeNotification()
                                        rifeControls.pause(item.key, !itemEntry.paused)
                                    }) {
                                        Text(if (itemEntry.paused) "继续" else "暂停", color = primaryText)
                                    }
                                }
                                itemEntry.error != null -> {
                                    if (itemEntry.canRetry && rifeControls != null) {
                                        TextButton(onClick = {
                                            requestRifeNotification()
                                            rifeControls.retry(item.key)
                                        }) {
                                            Text("续算", color = primaryText)
                                        }
                                    } else if (onGenerateRife != null && state.generateOptions.any { it.key == item.key }) {
                                        TextButton(onClick = {
                                            requestRifeNotification()
                                            onGenerateRife(item.model, item.quality)
                                        }) {
                                            Text("重试", color = primaryText)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (state.canGenerate) {
                        HorizontalDivider(
                            modifier = Modifier.padding(vertical = 4.dp),
                            thickness = 0.5.dp,
                            color = dividerColor,
                        )
                        YouTubeActionRow(
                            icon = SmdafIcons.Plus,
                            title = "生成新版本",
                            trailingValue = null,
                            showChevron = true,
                            primaryText = primaryText,
                            mutedText = mutedText,
                            onClick = { subPage = PlayerSettingsSubPage.RIFE_GENERATE },
                        )
                    }
                }
            }

            PlayerSettingsSubPage.RIFE_GENERATE -> SubPageContainer(
                title = page.title,
                headerColor = mutedText,
                dividerColor = dividerColor,
                onBack = { subPage = PlayerSettingsSubPage.RIFE },
            ) {
                val options = rifeSession?.generateOptions.orEmpty()
                if (options.isNotEmpty()) {
                    val initial = rifeSession?.defaultGenerate ?: options.first()
                    val families = remember(options) { options.map { it.model.family }.distinct() }
                    var selectedFamily by remember(initial.key) { mutableStateOf(initial.model.family) }
                    if (selectedFamily !in families) selectedFamily = families.first()

                    val backends = remember(options, selectedFamily) {
                        options.filter { it.model.family == selectedFamily }.map { it.model.backend }.distinct()
                    }
                    var selectedBackend by remember(initial.key) { mutableStateOf(initial.model.backend) }
                    if (selectedBackend !in backends) selectedBackend = backends.first()

                    val qualityOptions = remember(options, selectedFamily, selectedBackend) {
                        options.filter { it.model.family == selectedFamily && it.model.backend == selectedBackend }
                    }
                    var selectedQuality by remember(initial.key) { mutableStateOf(initial.quality) }
                    val chosen = qualityOptions.firstOrNull { it.quality == selectedQuality } ?: qualityOptions.first()
                    if (selectedQuality != chosen.quality) selectedQuality = chosen.quality

                    var expandedField by remember { mutableStateOf<String?>(null) }

                    YouTubeActionRow(
                        icon = SmdafIcons.Sparkles,
                        title = "模型",
                        trailingValue = "RIFE $selectedFamily",
                        showChevron = families.size > 1,
                        enabled = families.size > 1,
                        primaryText = primaryText,
                        mutedText = mutedText,
                        onClick = { expandedField = if (expandedField == "model") null else "model" },
                    )
                    if (expandedField == "model" && families.size > 1) {
                        families.forEach { family ->
                            YouTubeRadioOptionRow(
                                label = "RIFE $family",
                                selected = family == selectedFamily,
                                primaryText = primaryText,
                                onClick = {
                                    selectedFamily = family
                                    expandedField = null
                                },
                            )
                        }
                    }

                    YouTubeActionRow(
                        icon = SmdafIcons.Sliders,
                        title = "计算后端",
                        trailingValue = selectedBackend.label,
                        showChevron = backends.size > 1,
                        enabled = backends.size > 1,
                        primaryText = primaryText,
                        mutedText = mutedText,
                        onClick = { expandedField = if (expandedField == "backend") null else "backend" },
                    )
                    if (expandedField == "backend" && backends.size > 1) {
                        backends.forEach { backend ->
                            YouTubeRadioOptionRow(
                                label = backend.label,
                                selected = backend == selectedBackend,
                                primaryText = primaryText,
                                onClick = {
                                    selectedBackend = backend
                                    expandedField = null
                                },
                            )
                        }
                    }

                    YouTubeActionRow(
                        icon = SmdafIcons.Settings,
                        title = "输入画质",
                        trailingValue = "${chosen.quality} · H.264 SDR",
                        showChevron = qualityOptions.size > 1,
                        enabled = qualityOptions.size > 1,
                        primaryText = primaryText,
                        mutedText = mutedText,
                        onClick = { expandedField = if (expandedField == "quality") null else "quality" },
                    )
                    if (expandedField == "quality" && qualityOptions.size > 1) {
                        qualityOptions.forEach { opt ->
                            YouTubeRadioOptionRow(
                                label = "${opt.quality} · H.264 SDR",
                                selected = opt.quality == chosen.quality,
                                primaryText = primaryText,
                                onClick = {
                                    selectedQuality = opt.quality
                                    expandedField = null
                                },
                            )
                        }
                    }

                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 4.dp),
                        thickness = 0.5.dp,
                        color = dividerColor,
                    )
                    val existing = chosen.existing
                    val existingRunning = existing != null && !existing.ready && existing.error == null
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        when {
                            existing?.ready == true -> TextButton(onClick = {
                                onSelectRifeVersion?.invoke(chosen.key)
                                subPage = PlayerSettingsSubPage.RIFE
                            }) { Text("播放", color = primaryText, fontWeight = FontWeight.Bold) }
                            existingRunning -> TextButton(onClick = {
                                progressTaskKey = chosen.key
                                subPage = PlayerSettingsSubPage.RIFE
                            }) { Text("查看进度", color = primaryText, fontWeight = FontWeight.Bold) }
                            existing?.canRetry == true && rifeControls != null -> TextButton(onClick = {
                                requestRifeNotification()
                                rifeControls.retry(chosen.key)
                                subPage = PlayerSettingsSubPage.RIFE
                            }) { Text("续算", color = primaryText, fontWeight = FontWeight.Bold) }
                            else -> TextButton(onClick = {
                                requestRifeNotification()
                                onGenerateRife?.invoke(chosen.model, chosen.quality)
                                subPage = PlayerSettingsSubPage.RIFE
                            }) { Text(if (existing?.error != null) "重试" else "加入队列", color = primaryText, fontWeight = FontWeight.Bold) }
                        }
                    }
                }
            }

            PlayerSettingsSubPage.SPEED -> SubPageContainer(
                title = page.title,
                headerColor = mutedText,
                dividerColor = dividerColor,
                onBack = { subPage = null },
            ) {
                PLAYBACK_SPEED_OPTIONS.forEach { speed ->
                    YouTubeRadioOptionRow(
                        label = formatSpeedDisplay(speed),
                        selected = abs(playbackSpeed - speed) < 0.01f,
                        primaryText = primaryText,
                        onClick = {
                            onSelectSpeed(speed)
                            subPage = null
                        },
                    )
                }
            }

            PlayerSettingsSubPage.SLEEP_TIMER -> SubPageContainer(
                title = page.title,
                headerColor = mutedText,
                dividerColor = dividerColor,
                onBack = { subPage = null },
            ) {
                YouTubeRadioOptionRow(
                    label = "关闭",
                    selected = sleepTimerState is SleepTimerState.Off,
                    primaryText = primaryText,
                    onClick = {
                        callbacks.onCancelSleepTimer()
                        subPage = null
                    },
                )
                if (sleepTimerState is SleepTimerState.Countdown) {
                    YouTubeActionRow(
                        icon = SmdafIcons.Plus,
                        title = "延长 $SLEEP_TIMER_EXTEND_MINUTES 分钟",
                        trailingValue = sleepTimerState.formatBadgeText(nowElapsedMs),
                        showChevron = false,
                        primaryText = primaryText,
                        mutedText = mutedText,
                        onClick = callbacks.onExtendSleepTimer,
                    )
                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 4.dp),
                        thickness = 0.5.dp,
                        color = dividerColor,
                    )
                }
                SLEEP_TIMER_PRESET_MINUTES.forEach { minutes ->
                    val selected = (sleepTimerState as? SleepTimerState.Countdown)?.durationMinutes == minutes
                    YouTubeRadioOptionRow(
                        label = "$minutes 分钟",
                        selected = selected,
                        primaryText = primaryText,
                        onClick = {
                            callbacks.onSetSleepTimerMinutes(minutes)
                            subPage = null
                        },
                    )
                }
                YouTubeRadioOptionRow(
                    label = "播完当前视频",
                    selected = sleepTimerState is SleepTimerState.EndOfVideo,
                    primaryText = primaryText,
                    onClick = {
                        callbacks.onSetSleepTimerEndOfVideo()
                        subPage = null
                    },
                )
            }
        }
    }
}

@Composable
private fun SubPageContainer(
    title: String,
    headerColor: Color,
    dividerColor: Color,
    onBack: () -> Unit,
    content: @Composable () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onBack)
                .padding(horizontal = 18.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Icon(
                imageVector = SmdafIcons.Back,
                contentDescription = "返回",
                tint = headerColor,
                modifier = Modifier.size(20.dp),
            )
            Text(
                text = title,
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
                color = headerColor,
            )
        }
        HorizontalDivider(thickness = 0.5.dp, color = dividerColor)
        content()
    }
}

@Composable
private fun YouTubeActionRow(
    icon: ImageVector,
    title: String,
    trailingValue: String?,
    showChevron: Boolean,
    primaryText: Color,
    mutedText: Color,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = primaryText,
            modifier = Modifier.size(22.dp),
        )
        Spacer(Modifier.width(18.dp))
        Text(
            text = title,
            fontSize = 17.5.sp,
            color = primaryText,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (!trailingValue.isNullOrBlank()) {
            Text(
                text = trailingValue,
                fontSize = 14.sp,
                color = mutedText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 12.dp),
            )
        }
        if (showChevron) {
            Spacer(Modifier.width(4.dp))
            Icon(
                imageVector = SmdafIcons.ChevronRight,
                contentDescription = null,
                tint = mutedText,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun YouTubeSwitchRow(
    icon: ImageVector,
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    primaryText: Color,
    darkSurface: Boolean,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 20.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = primaryText,
            modifier = Modifier.size(22.dp),
        )
        Spacer(Modifier.width(18.dp))
        Text(
            text = title,
            fontSize = 17.5.sp,
            color = primaryText,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1f),
        )
        SmdafSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            darkSurface = if (darkSurface) true else null,
        )
    }
}

@Composable
private fun YouTubeRadioOptionRow(
    label: String,
    selected: Boolean,
    primaryText: Color,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.size(22.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) {
                Icon(
                    imageVector = SmdafIcons.Check,
                    contentDescription = "已选",
                    tint = primaryText,
                    modifier = Modifier.size(19.dp),
                )
            }
        }
        Spacer(Modifier.width(16.dp))
        Text(
            text = label,
            fontSize = 17.sp,
            color = primaryText,
            fontWeight = FontWeight.Bold,
        )
    }
}

private fun formatSpeedDisplay(speed: Float): String =
    formatPlaybackSpeedLabel(speed)

private val ATTACHED_FPS_REGEX = Regex("(?<=[PK])(?=(?:60|120)\\b)")
private val STANDALONE_FPS_REGEX = Regex("\\b(?:60|120)\\b")

/**
 * 格式化画质菜单展示文案：只展示清晰度与高帧率（如 `1080P60` -> `1080P 60`、`4K` + 60fps -> `4K 60`），
 * 不混入视频编码名称（AV1/HEVC/AVC）。
 */
internal fun formatQualityDisplayLabel(rawLabel: String, frameRate: Float = 0f): String {
    val trimmed = rawLabel.trim()
    if (trimmed.isEmpty() || trimmed == "自动") return trimmed
    val spaced = ATTACHED_FPS_REGEX.replace(trimmed, " ")
    if (frameRate >= 50f && !STANDALONE_FPS_REGEX.containsMatchIn(spaced)) {
        val fpsLabel = if (frameRate >= 100f) 120 else 60
        return "$spaced $fpsLabel"
    }
    return spaced
}
