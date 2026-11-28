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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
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
import com.smdaf.app.ui.biliFitThumbnailUrl
import com.smdaf.app.ui.components.LocalIsTopRoute
import com.smdaf.app.ui.computeHighResThumbnailSizePx
import com.smdaf.app.ui.designsystem.SmdafIcons
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/** 不自动播放时的短延迟预缓冲时间：优先让展开动画、封面与详情接口先跑完，但不等到用户点击播放。 */
internal const val DEFERRED_PREBUFFER_DELAY_MS = 480L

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
    videoBvid: String = "",
    coverUrl: String = "",
    coverPlaceholderKey: String = "",
    autoPlay: Boolean = false,
    blankInitialCanvas: Boolean = false,
    interactive: Boolean = true,
    minimizeOnBack: Boolean = false,
    singleLoop: Boolean = false,
    aspectMode: PlayerAspectMode = PlayerAspectMode.FIT,
    backgroundPlayback: Boolean = false,
    onOpenPlayerSettings: () -> Unit = {},
    isLoading: Boolean = false,
    onRetry: (() -> Unit)? = null,
    playbackRuntime: PlaybackRuntime? = null,
    activePlayback: ActivePlaybackHost? = null,
    resetPositionKey: Any = Unit,
    onPlaybackEnded: (() -> Unit)? = null,
) {
    val context = LocalContext.current.applicationContext
    val isTopRoute = LocalIsTopRoute.current

    // 生产路径优先复用顶层 ActivePlaybackHost 中的单一 ExoPlayer，消除进播放页首帧构造耗时并支撑 MiniPlayer 不断播
    val ownedSession = if (activePlayback == null) {
        remember(context, playbackRuntime) { PlaybackSession(context, playbackRuntime) }
    } else {
        null
    }
    val session = activePlayback?.obtainSession() ?: checkNotNull(ownedSession)
    val player = session.player

    val alreadyPlayingThis = activePlayback != null &&
        videoBvid.isNotBlank() &&
        activePlayback.isCurrentlyPlayingOrReadyFor(videoBvid)
    var playRequested by remember(session, resetPositionKey) {
        mutableStateOf(autoPlay || alreadyPlayingThis)
    }

    LaunchedEffect(autoPlay, alreadyPlayingThis, resetPositionKey) {
        if (autoPlay || alreadyPlayingThis) playRequested = true
    }

    if (ownedSession != null) {
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        DisposableEffect(ownedSession) { onDispose(ownedSession::release) }
        LaunchedEffect(ownedSession, isTopRoute) {
            if (!isTopRoute) ownedSession.pauseForCover()
        }
        DisposableEffect(ownedSession, lifecycle) {
            val observer = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_STOP -> ownedSession.background()
                    Lifecycle.Event.ON_START -> ownedSession.foreground()
                    else -> Unit
                }
            }
            lifecycle.addObserver(observer)
            onDispose { lifecycle.removeObserver(observer) }
        }
    }

    LaunchedEffect(session, singleLoop, isTopRoute) {
        if (isTopRoute) session.setSingleLoop(singleLoop)
    }
    LaunchedEffect(session, backgroundPlayback, isTopRoute) {
        if (isTopRoute) session.allowBackgroundPlayback = backgroundPlayback
    }
    LaunchedEffect(session, onRetry, isTopRoute) {
        if (isTopRoute) session.onExpiredUrlRefresh = onRetry
    }
    LaunchedEffect(session, onPlaybackEnded, isTopRoute) {
        if (isTopRoute) session.onPlaybackEnded = onPlaybackEnded
    }

    var lastResetKey by remember(session) { mutableStateOf<Any?>(null) }
    LaunchedEffect(session, activePlayback, videoBvid, source, revision, resetPositionKey, isTopRoute, playRequested) {
        if (source != null && isTopRoute) {
            // 不自动播放时稍作延后（约 480ms）再启动 ExoPlayer 预缓冲，优先保障展开动效、封面与详情首屏加载
            if (!playRequested && !alreadyPlayingThis) {
                delay(DEFERRED_PREBUFFER_DELAY_MS)
            }
            if (activePlayback != null && videoBvid.isNotBlank()) {
                activePlayback.ensureSourceLoaded(
                    bvid = videoBvid,
                    source = source,
                    revision = revision,
                    autoPlay = playRequested,
                )
            } else {
                val shouldReset = lastResetKey != null && lastResetKey != resetPositionKey
                lastResetKey = resetPositionKey
                session.open(
                    source = source,
                    resetPosition = shouldReset,
                    autoPlay = playRequested,
                )
            }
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
            if (activePlayback != null && videoBvid.isNotBlank()) {
                activePlayback.ensureSourceLoaded(
                    bvid = videoBvid,
                    source = source,
                    revision = revision,
                    autoPlay = true,
                )
            }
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

            if (activePlayback != null) {
                if (isTopRoute) {
                    activePlayback.movablePlayerSurface(playerFrameModifier, resizeMode)
                }
            } else {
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
        }

        // 封面层：优先复用与列表同口径的高清不裁切 WebP 缩略图（兼顾高清晰度与磁盘/内存缓存命中），避免重拉数 MB 原图
        val density = LocalDensity.current
        val containerWidthPx = LocalWindowInfo.current.containerSize.width
            .coerceAtLeast(with(density) { 360.dp.toPx() }.roundToInt())
        val resolvedCoverUrl = remember(coverUrl, coverPlaceholderKey, containerWidthPx) {
            when {
                coverUrl.isBlank() -> ""
                coverPlaceholderKey.startsWith(coverUrl) && coverPlaceholderKey.endsWith(".webp") ->
                    coverPlaceholderKey
                else -> {
                    val (w, _) = computeHighResThumbnailSizePx(
                        widthPx = containerWidthPx,
                        heightPx = (containerWidthPx * 9f / 16f).roundToInt(),
                        resolutionMultiplier = 1.15f,
                        minEdgePx = 720,
                    )
                    biliFitThumbnailUrl(coverUrl, w)
                }
            }
        }
        var coverRevealed by remember(videoBvid, blankInitialCanvas) {
            mutableStateOf(!blankInitialCanvas)
        }
        LaunchedEffect(videoBvid, blankInitialCanvas) {
            if (blankInitialCanvas) {
                delay(90)
                coverRevealed = true
            }
        }
        val coverRequest = remember(context, resolvedCoverUrl, coverPlaceholderKey, blankInitialCanvas) {
            if (resolvedCoverUrl.isBlank()) null
            else ImageRequest.Builder(context)
                .data(resolvedCoverUrl)
                .apply {
                    if (!blankInitialCanvas && coverPlaceholderKey.isNotBlank()) {
                        placeholderMemoryCacheKey(coverPlaceholderKey)
                        crossfade(false)
                    } else {
                        crossfade(160)
                    }
                }
                .build()
        }
        val showVideoLive = isTopRoute && session.isActivelyShowingVideo
        AnimatedVisibility(
            visible = !showVideoLive && coverRequest != null && coverRevealed,
            enter = fadeIn(tween(180)),
            exit = fadeOut(tween(180)),
            modifier = Modifier.fillMaxSize(),
        ) {
            AsyncImage(
                model = coverRequest,
                contentDescription = "视频封面",
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
        }

        if (interactive) {
            when {
                hasError -> PlayerErrorOverlay(
                    message = if (source == null) fallbackMessage else session.failure,
                    onBack = onBack,
                    onRetry = onRetry,
                    fullscreen = fullscreen,
                    minimizeOnBack = minimizeOnBack,
                    modifier = Modifier.fillMaxSize().then(safeControls),
                )
                showVideoLive && source != null -> PlayerControls(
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
                    minimizeOnBack = minimizeOnBack,
                    modifier = Modifier.fillMaxSize().then(safeControls),
                    onOpenPlayerSettings = onOpenPlayerSettings,
                )
                else -> PlayerCoverOverlay(
                    showPlayIcon = !playRequested,
                    fullscreen = fullscreen,
                    minimizeOnBack = minimizeOnBack,
                    onBack = onBack,
                    onPlay = startPlayback,
                    modifier = Modifier.fillMaxSize().then(safeControls),
                )
            }
        }
    }
}

/** 播前稳态封面覆盖层：单击除进度条/收起键外的任意区域直接起播。 */
@Composable
private fun PlayerCoverOverlay(
    showPlayIcon: Boolean,
    fullscreen: Boolean,
    minimizeOnBack: Boolean,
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
            PlayerBackButton(onBack = onBack, minimize = !fullscreen && minimizeOnBack)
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

        if (!fullscreen) {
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
}

@Composable
private fun PlayerErrorOverlay(
    message: String?,
    onBack: () -> Unit,
    onRetry: (() -> Unit)?,
    fullscreen: Boolean,
    minimizeOnBack: Boolean,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier) {
        PlayerBackButton(
            onBack = onBack,
            minimize = !fullscreen && minimizeOnBack,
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
