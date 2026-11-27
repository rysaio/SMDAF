package com.smdaf.app.feature.video.player

import android.view.LayoutInflater
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.smdaf.app.R
import com.smdaf.app.data.bilibili.PlaybackSource
import com.smdaf.app.domain.PlayerAspectMode
import com.smdaf.app.ui.components.LocalIsTopRoute
import com.smdaf.app.ui.designsystem.SmdafIcons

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
    autoPlay: Boolean = false,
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
    var playRequested by remember(session, resetPositionKey) { mutableStateOf(autoPlay) }

    LaunchedEffect(autoPlay, resetPositionKey) {
        if (autoPlay) playRequested = true
    }
    DisposableEffect(session) { onDispose(session::release) }
    LaunchedEffect(session, isTopRoute) {
        if (!isTopRoute) session.pauseForCover()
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
    LaunchedEffect(session, singleLoop) { session.setSingleLoop(singleLoop) }
    LaunchedEffect(session, backgroundPlayback) { session.allowBackgroundPlayback = backgroundPlayback }
    LaunchedEffect(session, onRetry) { session.onExpiredUrlRefresh = onRetry }
    LaunchedEffect(session, onPlaybackEnded) { session.onPlaybackEnded = onPlaybackEnded }

    var lastResetKey by remember(session) { mutableStateOf<Any?>(null) }
    LaunchedEffect(session, source, revision, resetPositionKey) {
        if (source != null) {
            val shouldReset = lastResetKey != null && lastResetKey != resetPositionKey
            lastResetKey = resetPositionKey
            session.open(
                source = source,
                resetPosition = shouldReset,
                autoPlay = playRequested,
            )
        }
    }

    val resizeMode = when (aspectMode) {
        PlayerAspectMode.FIT -> AspectRatioFrameLayout.RESIZE_MODE_FIT
        PlayerAspectMode.FILL -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
        PlayerAspectMode.RATIO_16_9,
        PlayerAspectMode.RATIO_4_3,
        PlayerAspectMode.STRETCH -> AspectRatioFrameLayout.RESIZE_MODE_FILL
    }
    val hasError = session.failure != null || (source == null && !isLoading && !fallbackMessage.isNullOrBlank())
    val startPlayback: () -> Unit = {
        playRequested = true
        if (source != null) {
            if (player.playbackState == Player.STATE_ENDED) {
                player.seekTo(0)
            }
            player.play()
        }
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
                    if (view.resizeMode != resizeMode) view.resizeMode = resizeMode
                },
                onRelease = { it.player = null },
                modifier = playerFrameModifier,
            )
        }

        // 封面层：进入即通过 Coil crossfade 自然呈现并保持稳态，直至首帧出图后柔和退场
        val coverRequest = remember(context, coverUrl) {
            if (coverUrl.isBlank()) null
            else ImageRequest.Builder(context)
                .data(coverUrl)
                .crossfade(140)
                .build()
        }
        AnimatedVisibility(
            visible = !session.isActivelyShowingVideo && coverRequest != null,
            enter = fadeIn(tween(140)),
            exit = fadeOut(tween(180)),
            modifier = Modifier.fillMaxSize(),
        ) {
            AsyncImage(
                model = coverRequest,
                contentDescription = "视频封面",
                contentScale = if (fullscreen) ContentScale.Fit else ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }

        // 按组件状态组合切换：播前封面层 / 播放中控制层 / 失败重试层，避免布尔标记渗透子组件
        when {
            hasError -> PlayerErrorOverlay(
                message = if (source == null) fallbackMessage else session.failure,
                onBack = onBack,
                onRetry = onRetry,
                modifier = Modifier.fillMaxSize().then(safeControls),
            )
            session.isActivelyShowingVideo && source != null -> PlayerControls(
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
                failed = false,
                onBack = onBack,
                modifier = Modifier.fillMaxSize().then(safeControls),
                onOpenPlayerSettings = onOpenPlayerSettings,
            )
            else -> PlayerCoverOverlay(
                showPlayIcon = !playRequested,
                onBack = onBack,
                onPlay = startPlayback,
                modifier = Modifier.fillMaxSize().then(safeControls),
            )
        }
    }
}

/** 播前稳态封面覆盖层：单击除进度条/返回键外的任意区域直接起播，无任何二次切换或加载转圈。 */
@Composable
private fun PlayerCoverOverlay(
    showPlayIcon: Boolean,
    onBack: () -> Unit,
    onPlay: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            onClick = onPlay,
        ),
    ) {
        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.55f), Color.Transparent)))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                )
                .padding(start = 4.dp, end = 10.dp, top = 2.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PlayerBackButton(onBack)
            Spacer(Modifier.weight(1f))
        }

        AnimatedVisibility(
            visible = showPlayIcon,
            enter = fadeIn(tween(140)),
            exit = fadeOut(tween(140)),
            modifier = Modifier.align(Alignment.Center),
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.56f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = SmdafIcons.Play,
                    contentDescription = "播放视频",
                    tint = Color.White,
                    modifier = Modifier.size(32.dp),
                )
            }
        }

        // 底部静默进度条占位区域：通过标准无涟漪 clickable 拦截点击，点击进度条区域不触发起播
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(34.dp)
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.55f))))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                )
                .padding(horizontal = 16.dp, vertical = 12.dp),
            contentAlignment = Alignment.BottomCenter,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.5.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.28f)),
            )
        }
    }
}

@Composable
private fun PlayerErrorOverlay(
    message: String?,
    onBack: () -> Unit,
    onRetry: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier) {
        PlayerBackButton(
            onBack = onBack,
            modifier = Modifier.align(Alignment.TopStart).padding(4.dp),
        )
        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .background(Color.Black.copy(alpha = 0.72f))
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            message?.let { text ->
                Text(text, color = Color.White, style = MaterialTheme.typography.bodySmall)
            }
            onRetry?.let { retry ->
                TextButton(onClick = retry) { Text("重试播放", color = Color.White) }
            }
        }
    }
}
