package com.smdaf.app.feature.video.player

import android.content.res.Configuration
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.smdaf.app.core.playback.R
import com.smdaf.app.ui.designsystem.SmdafIcons
import com.smdaf.app.ui.theme.SmdafTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.util.Locale

@Composable
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal fun PlayerControls(
    player: ExoPlayer,
    qualityLabel: String,
    qualities: List<String>,
    preferredQuality: String?,
    onQuality: (String?) -> Unit,
    fullscreen: Boolean,
    onToggleFullscreen: () -> Unit,
    failed: Boolean,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    minimizeOnBack: Boolean = false,
    onOpenPlayerSettings: () -> Unit = {},
) {
    var playback by remember(player) { mutableStateOf(player.snapshot()) }
    val lifecycleOwner = LocalLifecycleOwner.current
    val view = LocalView.current
    DisposableEffect(view, playback.playWhenReady, playback.ended, failed) {
        val previous = view.keepScreenOn
        view.keepScreenOn = playback.playWhenReady && !playback.ended && !failed
        onDispose { view.keepScreenOn = previous }
    }

    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                playback = player.snapshot()
            }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }

    LaunchedEffect(player, lifecycleOwner, playback.isPlaying, playback.buffering) {
        if (!playback.isPlaying && !playback.buffering) return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (isActive) {
                playback = player.snapshot()
                delay(250)
            }
        }
    }
    key(player) {
        PlayerControlsContent(
            playback = playback,
            qualityLabel = player.videoFormat?.let { format ->
                format.label ?: format.height.takeIf { it > 0 }?.let { "${it}p" }
            } ?: qualityLabel,
            qualities = qualities,
            preferredQuality = preferredQuality,
            onQuality = onQuality,
            fullscreen = fullscreen,
            onToggleFullscreen = onToggleFullscreen,
            failed = failed,
            onBack = onBack,
            minimizeOnBack = minimizeOnBack,
            onOpenPlayerSettings = onOpenPlayerSettings,
            onTogglePlayback = {
                if (playback.ended) {
                    player.seekTo(0)
                    player.play()
                } else if (playback.playWhenReady) {
                    player.pause()
                } else {
                    player.play()
                }
            },
            onSeek = { target ->
                player.seekTo(target)
                playback = player.snapshot()
            },
            onSetSpeed = player::setPlaybackSpeed,
            modifier = modifier,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PlayerControlsContent(
    playback: PlaybackSnapshot,
    qualityLabel: String,
    failed: Boolean,
    onBack: () -> Unit,
    onTogglePlayback: () -> Unit,
    onSeek: (Long) -> Unit,
    onSetSpeed: (Float) -> Unit,
    modifier: Modifier = Modifier,
    qualities: List<String> = emptyList(),
    preferredQuality: String? = null,
    onQuality: (String?) -> Unit = {},
    fullscreen: Boolean = false,
    onToggleFullscreen: () -> Unit = {},
    minimizeOnBack: Boolean = false,
    onOpenPlayerSettings: () -> Unit = {},
) {
    var controls by remember { mutableStateOf(PlayerControlsState()) }
    var speedMenuExpanded by remember { mutableStateOf(false) }
    var qualityMenuExpanded by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val accent = if (colors.background.luminance() < 0.5f) colors.primary else colors.primaryContainer
    val hideTimeout = LocalAccessibilityManager.current?.calculateRecommendedTimeoutMillis(
        originalTimeoutMillis = 3_000,
        containsIcons = true,
        containsText = true,
        containsControls = true,
    ) ?: 3_000L

    LaunchedEffect(playback.playWhenReady, playback.ended) {
        if (!playback.playWhenReady || playback.ended) controls = controls.show()
    }
    LaunchedEffect(
        controls.visible,
        controls.interactionId,
        playback.isPlaying,
        speedMenuExpanded,
        qualityMenuExpanded,
        hideTimeout,
    ) {
        if (controls.visible && playback.isPlaying && !speedMenuExpanded && !qualityMenuExpanded) {
            delay(hideTimeout)
            controls = controls.hideAfterTimeout(playback.isPlaying)
        }
    }

    val positionMs = controls.seekPositionMs ?: playback.positionMs
    val progress = if (playback.durationMs > 0) {
        (positionMs.toFloat() / playback.durationMs).coerceIn(0f, 1f)
    } else {
        0f
    }
    val buffered = if (playback.durationMs > 0) {
        (playback.bufferedMs.toFloat() / playback.durationMs).coerceIn(0f, 1f)
    } else {
        0f
    }

    Box(modifier) {
        PlayerGestures(
            controlsVisible = controls.visible,
            fullscreen = fullscreen,
            enabled = !failed,
            positionMs = playback.positionMs,
            durationMs = playback.durationMs,
            seekable = playback.seekable,
            onControls = { controls = controls.toggle() },
            onPlayback = onTogglePlayback,
            onPreview = { controls = controls.copy(seekPositionMs = it) },
            onSeek = onSeek,
            onFullscreen = onToggleFullscreen,
        )
        AnimatedVisibility(
            visible = controls.visible || failed,
            enter = fadeIn(tween(160)) + slideInVertically(tween(190)) { -it / 8 },
            exit = fadeOut(tween(130)) + slideOutVertically(tween(150)) { -it / 8 },
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            Surface(
                color = Color.Transparent,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.65f), Color.Transparent))),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 4.dp, end = 10.dp, top = 2.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PlayerBackButton(
                        onBack = onBack,
                        minimize = !fullscreen && minimizeOnBack,
                    )
                    Spacer(Modifier.weight(1f))
                    if (qualities.size > 1 && !failed) Box {
                        TextButton(onClick = { qualityMenuExpanded = true }) {
                            Text(
                                text = if (preferredQuality == null && qualityLabel != "自动") "自动 · $qualityLabel" else qualityLabel,
                                color = Color.White,
                                modifier = Modifier.semantics { contentDescription = "切换画质" },
                            )
                        }
                        DropdownMenu(expanded = qualityMenuExpanded, onDismissRequest = {
                            qualityMenuExpanded = false
                            controls = controls.show()
                        }) {
                            (listOf<String?>(null) + qualities).forEach { quality ->
                                DropdownMenuItem(
                                    text = { Text(quality ?: "自动") },
                                    trailingIcon = {
                                        if (preferredQuality == quality) Icon(SmdafIcons.Check, "已选")
                                    },
                                    onClick = {
                                        onQuality(quality)
                                        qualityMenuExpanded = false
                                        controls = controls.show()
                                    },
                                )
                            }
                        }
                    } else if (qualityLabel.isNotBlank()) Text(
                        text = qualityLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White.copy(alpha = 0.85f),
                    )
                    if (fullscreen && !failed) {
                        IconButton(
                            onClick = {
                                controls = controls.show()
                                onOpenPlayerSettings()
                            },
                            modifier = Modifier.size(40.dp),
                        ) {
                            Icon(
                                imageVector = PlayerSettingsIcon,
                                contentDescription = "播放器设置",
                                tint = Color.White,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
            }
        }
        AnimatedVisibility(
            visible = controls.visible && !failed,
            enter = fadeIn(tween(160)) + slideInVertically(tween(190)) { it / 8 },
            exit = fadeOut(tween(130)) + slideOutVertically(tween(150)) { it / 8 },
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            val sliderHeight = if (fullscreen) 30.dp else 20.dp
            val trackHeight = if (fullscreen) 14.dp else 10.dp
            val strokeDp = if (fullscreen) 3.dp else 2.5.dp
            val thumbDp = if (fullscreen) 5.dp else 4.dp
            val buttonRowHeight = if (fullscreen) 42.dp else 34.dp
            Surface(
                color = Color.Transparent,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.8f)))),
            ) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(
                            start = 8.dp,
                            end = 8.dp,
                            top = if (fullscreen) 6.dp else 2.dp,
                            bottom = if (fullscreen) 4.dp else 2.dp,
                        ),
                ) {
                    Slider(
                        value = progress,
                        onValueChange = { fraction ->
                            controls = controls.scrub((fraction * playback.durationMs).toLong(), playback.durationMs)
                        },
                        onValueChangeFinished = {
                            controls.seekPositionMs?.let(onSeek)
                            controls = controls.finishScrubbing()
                        },
                        enabled = playback.seekable && playback.durationMs > 0,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(sliderHeight)
                            .padding(horizontal = 8.dp)
                            .semantics {
                                contentDescription = "播放进度"
                                stateDescription = "${playerTime(positionMs)} / ${playerTime(playback.durationMs)}"
                            },
                        thumb = {
                            Spacer(Modifier.size(thumbDp * 2))
                        },
                        track = {
                            PlayerProgress(
                                progress = progress,
                                buffered = buffered,
                                accent = accent,
                                modifier = Modifier.fillMaxWidth().height(trackHeight),
                                showThumb = true,
                                strokeDp = strokeDp,
                                thumbRadiusDp = thumbDp,
                            )
                        },
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(buttonRowHeight),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        IconButton(
                            onClick = {
                                onTogglePlayback()
                                controls = controls.show()
                            },
                            modifier = Modifier.size(buttonRowHeight),
                        ) {
                            Icon(
                                imageVector = if (playback.playWhenReady && !playback.ended) SmdafIcons.Pause else SmdafIcons.Play,
                                contentDescription = when {
                                    playback.ended -> "重新播放"
                                    playback.playWhenReady -> "暂停"
                                    else -> "播放"
                                },
                                tint = Color.White,
                                modifier = Modifier.size(if (fullscreen) 22.dp else 20.dp),
                            )
                        }
                        Text(
                            text = "${playerTime(positionMs)} / ${playerTime(playback.durationMs)}",
                            color = Color.White,
                            fontSize = if (fullscreen) 12.sp else 11.sp,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                        )
                        Spacer(Modifier.weight(1f))
                        Box {
                            TextButton(
                                onClick = {
                                    speedMenuExpanded = true
                                    controls = controls.show()
                                },
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                modifier = Modifier.height(buttonRowHeight),
                            ) {
                                Text(
                                    text = "${playback.speed}×",
                                    color = Color.White,
                                    fontSize = if (fullscreen) 13.sp else 12.sp,
                                    modifier = Modifier.semantics { contentDescription = "播放速度 ${playback.speed} 倍" },
                                )
                            }
                            DropdownMenu(
                                expanded = speedMenuExpanded,
                                onDismissRequest = {
                                    speedMenuExpanded = false
                                    controls = controls.show()
                                },
                            ) {
                                listOf(0.75f, 1f, 1.25f, 1.5f, 2f).forEach { speed ->
                                    DropdownMenuItem(
                                        text = { Text("${speed}×") },
                                        onClick = {
                                            onSetSpeed(speed)
                                            speedMenuExpanded = false
                                            controls = controls.show()
                                        },
                                    )
                                }
                            }
                        }
                        IconButton(
                            onClick = {
                                onToggleFullscreen()
                                controls = controls.show()
                            },
                            modifier = Modifier.size(buttonRowHeight),
                        ) {
                            Icon(
                                painterResource(if (fullscreen) R.drawable.ic_fullscreen_exit else R.drawable.ic_fullscreen),
                                contentDescription = if (fullscreen) "退出全屏" else "全屏",
                                tint = Color.White,
                                modifier = Modifier.size(if (fullscreen) 22.dp else 19.dp),
                            )
                        }
                    }
                }
            }
        }
        if (!controls.visible && !failed && !fullscreen) {
            PlayerProgress(
                progress = progress,
                buffered = buffered,
                accent = accent,
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(2.dp),
            )
        }
        if (playback.buffering && playback.playWhenReady && !failed) {
            CircularProgressIndicator(
                modifier = Modifier.align(Alignment.Center).size(24.dp),
                color = Color.White,
                strokeWidth = 2.dp,
            )
        }
    }
}

@Composable
internal fun PlayerBackButton(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    minimize: Boolean = false,
) {
    IconButton(onClick = onBack, modifier = modifier.size(44.dp)) {
        Icon(
            imageVector = if (minimize) SmdafIcons.Minimize else SmdafIcons.Back,
            contentDescription = if (minimize) "收起播放器" else "返回",
            tint = Color.White,
        )
    }
}

@Composable
private fun PlayerProgress(
    progress: Float,
    buffered: Float,
    accent: Color,
    modifier: Modifier,
    showThumb: Boolean = false,
    strokeDp: Dp = 3.dp,
    thumbRadiusDp: Dp = 5.dp,
) {
    Canvas(modifier) {
        val thumbRadius = if (showThumb) thumbRadiusDp.toPx() else 0f
        val start = Offset(thumbRadius, size.height / 2)
        val end = Offset(size.width - thumbRadius, size.height / 2)
        val trackWidth = (end.x - start.x).coerceAtLeast(0f)
        val strokeWidth = strokeDp.toPx().coerceAtMost(size.height)
        val progressEnd = start.copy(x = start.x + trackWidth * progress)
        drawLine(Color.White.copy(alpha = 0.2f), start, end, strokeWidth, StrokeCap.Round)
        drawLine(Color.White.copy(alpha = 0.4f), start, start.copy(x = start.x + trackWidth * buffered), strokeWidth, StrokeCap.Round)
        drawLine(accent, start, progressEnd, strokeWidth, StrokeCap.Round)
        if (showThumb) drawCircle(accent, thumbRadius, progressEnd)
    }
}

private data class PlaybackSnapshot(
    val positionMs: Long,
    val durationMs: Long,
    val bufferedMs: Long,
    val playWhenReady: Boolean,
    val isPlaying: Boolean,
    val buffering: Boolean,
    val ended: Boolean,
    val seekable: Boolean,
    val speed: Float,
)

private fun Player.snapshot() = PlaybackSnapshot(
    positionMs = currentPosition.coerceAtLeast(0),
    durationMs = duration.coerceAtLeast(0),
    bufferedMs = bufferedPosition.coerceAtLeast(0),
    playWhenReady = playWhenReady,
    isPlaying = isPlaying,
    buffering = playbackState == Player.STATE_BUFFERING,
    ended = playbackState == Player.STATE_ENDED,
    seekable = isCurrentMediaItemSeekable,
    speed = playbackParameters.speed,
)

fun playerTime(positionMs: Long): String {
    val seconds = positionMs / 1_000
    return if (seconds >= 3_600) {
        String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3_600, seconds / 60 % 60, seconds % 60)
    } else {
        String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60)
    }
}

@Preview(name = "FlatPlayerLight", widthDp = 412, heightDp = 232, showBackground = true, backgroundColor = 0xFF202623)
@Composable
private fun FlatPlayerPreview() {
    PlayerControlsPreviewContent(PreviewPlayback, darkTheme = false)
}

@Preview(name = "FlatPlayerDark", widthDp = 412, heightDp = 232, showBackground = true, backgroundColor = 0xFF202623, uiMode = Configuration.UI_MODE_NIGHT_YES)
@Composable
private fun DarkPlayerPreview() {
    PlayerControlsPreviewContent(PreviewPlayback, darkTheme = true)
}

@Preview(name = "FlatPlayerBuffering", widthDp = 412, heightDp = 232, showBackground = true, backgroundColor = 0xFF202623)
@Composable
private fun BufferingPlayerPreview() {
    PlayerControlsPreviewContent(PreviewPlayback.copy(playWhenReady = true, buffering = true))
}

@Composable
private fun PlayerControlsPreviewContent(playback: PlaybackSnapshot, darkTheme: Boolean = false) {
    SmdafTheme(darkTheme = darkTheme) {
        Column(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.statusBars)) {
            Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Color(0xFF202623))) {
                PlayerControlsContent(
                    playback = playback,
                    qualityLabel = "480p",
                    failed = false,
                    onBack = {},
                    onTogglePlayback = {},
                    onSeek = {},
                    onSetSpeed = {},
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}

private val PreviewPlayback = PlaybackSnapshot(
    positionMs = 83_000,
    durationMs = 304_000,
    bufferedMs = 124_000,
    playWhenReady = false,
    isPlaying = false,
    buffering = false,
    ended = false,
    seekable = true,
    speed = 1f,
)
