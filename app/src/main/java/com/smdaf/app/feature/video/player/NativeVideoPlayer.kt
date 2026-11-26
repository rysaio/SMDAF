package com.smdaf.app.feature.video.player

import android.view.LayoutInflater
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import com.smdaf.app.R
import com.smdaf.app.data.bilibili.PlaybackSource
import com.smdaf.app.domain.PlayerAspectMode
import com.smdaf.app.ui.components.LocalIsTopRoute

@OptIn(UnstableApi::class)
@Composable
fun NativeVideoPlayer(
    source: PlaybackSource?,
    revision: Int,
    fallbackMessage: String?,
    onBack: () -> Unit,
    fullscreen: Boolean,
    onToggleFullscreen: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    coverUrl: String = "",
    singleLoop: Boolean = false,
    aspectMode: PlayerAspectMode = PlayerAspectMode.FIT,
    backgroundPlayback: Boolean = false,
    onOpenPlayerSettings: () -> Unit = {},
    isLoading: Boolean = false,
    onRetry: (() -> Unit)? = null,
    playbackRuntime: PlaybackRuntime? = null,
    resetPositionKey: Any = Unit,
    onPlaybackEnded: (() -> Unit)? = null,
) {
    val context = LocalContext.current.applicationContext
    val session = remember(context, playbackRuntime) { PlaybackSession(context, playbackRuntime) }
    val player = session.player
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val isTopRoute = LocalIsTopRoute.current
    DisposableEffect(session) { onDispose(session::release) }
    LaunchedEffect(session, isTopRoute) {
        if (!isTopRoute) {
            session.pauseForCover()
        }
    }
    DisposableEffect(session, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> session.background()
                Lifecycle.Event.ON_START -> session.foreground()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(session, singleLoop) {
        session.setSingleLoop(singleLoop)
    }
    LaunchedEffect(session, backgroundPlayback) {
        session.allowBackgroundPlayback = backgroundPlayback
    }
    LaunchedEffect(session, onRetry) {
        session.onExpiredUrlRefresh = onRetry
    }
    LaunchedEffect(session, onPlaybackEnded) {
        session.onPlaybackEnded = onPlaybackEnded
    }
    var lastResetKey by remember(session) { mutableStateOf<Any?>(null) }
    LaunchedEffect(session, source, revision, resetPositionKey) {
        if (source != null) {
            val shouldReset = lastResetKey != null && lastResetKey != resetPositionKey
            lastResetKey = resetPositionKey
            session.open(source, resetPosition = shouldReset)
        }
    }

    val resizeMode = when (aspectMode) {
        PlayerAspectMode.FIT -> AspectRatioFrameLayout.RESIZE_MODE_FIT
        PlayerAspectMode.FILL -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
        PlayerAspectMode.RATIO_16_9,
        PlayerAspectMode.RATIO_4_3,
        PlayerAspectMode.STRETCH -> AspectRatioFrameLayout.RESIZE_MODE_FILL
    }

    Box(modifier.background(Color.Black)) {
        val safeControls = if (fullscreen) Modifier.windowInsetsPadding(
            WindowInsets.displayCutout.union(WindowInsets.navigationBars),
        ) else Modifier

        BoxWithConstraints(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            val fixedRatio = when (aspectMode) {
                PlayerAspectMode.RATIO_16_9 -> 16f / 9f
                PlayerAspectMode.RATIO_4_3 -> 4f / 3f
                else -> null
            }
            val playerFrameModifier = if (fixedRatio != null && maxWidth > 0.dp && maxHeight > 0.dp) {
                val containerRatio = maxWidth.value / maxHeight.value
                if (containerRatio > fixedRatio) {
                    Modifier.size(width = maxHeight * fixedRatio, height = maxHeight)
                } else {
                    Modifier.size(width = maxWidth, height = maxWidth / fixedRatio)
                }
            } else {
                Modifier.fillMaxSize()
            }

            AndroidView(
                factory = { ctx ->
                    val inflated = LayoutInflater.from(ctx)
                        .inflate(R.layout.view_exo_texture_player, null, false) as PlayerView
                    inflated.apply {
                        useController = false
                        artworkDisplayMode = PlayerView.ARTWORK_DISPLAY_MODE_OFF
                        setKeepContentOnPlayerReset(true)
                        this.resizeMode = resizeMode
                        this.player = player
                    }
                },
                update = { view ->
                    if (view.resizeMode != resizeMode) {
                        view.resizeMode = resizeMode
                    }
                },
                onRelease = { it.player = null },
                modifier = playerFrameModifier,
            )
        }

        AnimatedVisibility(
            visible = !session.isActivelyShowingVideo && coverUrl.isNotBlank(),
            enter = fadeIn(tween(150)),
            exit = fadeOut(tween(180)),
            modifier = Modifier.fillMaxSize(),
        ) {
            AsyncImage(
                model = coverUrl,
                contentDescription = "视频封面",
                contentScale = if (fullscreen) ContentScale.Fit else ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }

        if (source != null) {
            PlayerControls(
                player = player,
                qualityLabel = when (source) {
                    is PlaybackSource.Dash -> "自动"
                    is PlaybackSource.Progressive -> source.qualityLabel
                },
                qualities = session.qualities,
                preferredQuality = session.preferredQuality,
                onQuality = session::selectQuality,
                fullscreen = fullscreen,
                onToggleFullscreen = {
                    val size = player.videoSize
                    onToggleFullscreen(size.height > size.width * size.pixelWidthHeightRatio)
                },
                failed = session.failure != null,
                onBack = onBack,
                modifier = Modifier.fillMaxSize().then(safeControls),
                onOpenPlayerSettings = onOpenPlayerSettings,
            )
            if (!session.isActivelyShowingVideo && session.failure == null && !isLoading) {
                Box(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .size(54.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.56f))
                        .clickable {
                            if (player.playbackState == androidx.media3.common.Player.STATE_ENDED) {
                                player.seekTo(0)
                            }
                            player.play()
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Default.PlayArrow,
                        contentDescription = "播放视频",
                        tint = Color.White,
                        modifier = Modifier.size(30.dp),
                    )
                }
            }
        }
        if (source == null || session.failure != null) {
            Column(
                modifier = Modifier.align(Alignment.Center)
                    .background(Color.Black.copy(alpha = 0.72f)).padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (isLoading) CircularProgressIndicator(
                    modifier = Modifier.padding(bottom = 8.dp).size(24.dp),
                    color = Color.White,
                    strokeWidth = 2.dp,
                )
                (if (source == null) fallbackMessage else session.failure)?.let { message ->
                    Text(message, color = Color.White, style = MaterialTheme.typography.bodySmall)
                }
                onRetry?.let { retry ->
                    TextButton(onClick = retry) { Text("重试播放", color = Color.White) }
                }
            }
            if (source == null) PlayerBackButton(onBack, Modifier.align(Alignment.TopStart).then(safeControls).padding(4.dp))
        }
    }
}
