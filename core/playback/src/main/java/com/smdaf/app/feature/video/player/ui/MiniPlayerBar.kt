package com.smdaf.app.feature.video.player.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smdaf.app.domain.PlayerAspectMode
import com.smdaf.app.feature.video.player.ActivePlaybackHost
import com.smdaf.app.feature.video.player.ActivePlaybackSnapshot
import com.smdaf.app.navigation.VideoLaunchRect
import com.smdaf.app.ui.components.ROOT_BOTTOM_BAR_HEIGHT
import com.smdaf.app.ui.components.SizedAsyncImage
import com.smdaf.app.ui.designsystem.SmdafIcons
import com.smdaf.app.ui.theme.LocalAppBrightness
import com.smdaf.app.ui.theme.brightnessDimOverlay
import com.smdaf.app.ui.theme.computeAppDimOverlayAlpha
import kotlinx.coroutines.delay

/** 将悬浮小窗位置限制在屏幕安全区域内（自由停放、不自动吸边）。 */
internal fun clampMiniPlayerPosition(
    x: Float,
    y: Float,
    minX: Float,
    maxX: Float,
    minY: Float,
    maxY: Float,
): Pair<Float, Float> {
    val safeMaxX = maxX.coerceAtLeast(minX)
    val safeMaxY = maxY.coerceAtLeast(minY)
    return x.coerceIn(minX, safeMaxX) to y.coerceIn(minY, safeMaxY)
}

/**
 * YouTube 风格悬浮可自由拖动 MiniPlayer（同一播放容器 `movablePlayerSurface` 无缝承接）：
 * - 默认停靠右下角；
 * - 支持全屏安全区内自由拖动、松手原地停放（不吸边）；
 * - 极简无进度条，单击切换半透控件层（左下角播放/暂停、右上角关闭；再次点击画面展开回详情页）。
 */
@Composable
fun FloatingMiniPlayerOverlay(
    activePlayback: ActivePlaybackHost,
    visible: Boolean,
    bottomBarVisible: Boolean,
    onExpand: (ActivePlaybackSnapshot, VideoLaunchRect) -> Unit,
    modifier: Modifier = Modifier,
) {
    val snapshot by activePlayback.snapshot.collectAsStateWithLifecycle()
    val shouldShow = visible && snapshot.active && activePlayback.canShowMini(snapshot.activeMediaKey)
    if (!shouldShow) return
    val activeEngine = remember(activePlayback, activePlayback.engineVersion) {
        activePlayback.engineOrNull()
    }
    val engineState = activeEngine?.state?.collectAsStateWithLifecycle()?.value
    val isPlayingControl = if (engineState != null && activePlayback.ownsSource(snapshot.activeMediaKey)) {
        engineState.playWhenReady && !engineState.isEnded
    } else {
        snapshot.playWhenReady
    }

    val density = LocalDensity.current
    val statusBarPx = with(density) {
        WindowInsets.statusBars.asPaddingValues().calculateTopPadding().toPx()
    }
    val navBottomPx = with(density) {
        WindowInsets.navigationBars.only(WindowInsetsSides.Bottom).asPaddingValues().calculateBottomPadding().toPx()
    }
    val bottomBarPx = with(density) { ROOT_BOTTOM_BAR_HEIGHT.toPx() }
    val marginPx = with(density) { 12.dp.toPx() }
    val minWidthPx = with(density) { 176.dp.toPx() }
    val maxWidthPx = with(density) { 228.dp.toPx() }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val screenWidthPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val screenHeightPx = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        val bottomOffsetPx = navBottomPx + if (bottomBarVisible) bottomBarPx else 0f
        val defaultRect = computeDefaultMiniPlayerRect(
            screenWidthPx = screenWidthPx,
            screenHeightPx = screenHeightPx,
            statusBarPx = statusBarPx,
            bottomOffsetPx = bottomOffsetPx,
            marginPx = marginPx,
            minWidthPx = minWidthPx,
            maxWidthPx = maxWidthPx,
        )

        var posX by remember { mutableFloatStateOf(defaultRect.leftPx) }
        var posY by remember { mutableFloatStateOf(defaultRect.topPx) }
        var coordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
        var hasCustomPosition by remember { mutableStateOf(false) }
        var controlsVisible by remember { mutableStateOf(false) }
        var controlsInteractionId by remember { mutableIntStateOf(0) }
        var lastMiniBvid by remember { mutableStateOf(snapshot.activeMediaKey) }
        if (lastMiniBvid != snapshot.activeMediaKey) {
            lastMiniBvid = snapshot.activeMediaKey
            controlsVisible = false
            controlsInteractionId = 0
        }

        val minX = marginPx
        val maxX = (screenWidthPx - defaultRect.widthPx - marginPx).coerceAtLeast(minX)
        val minY = statusBarPx + marginPx
        val maxY = (screenHeightPx - bottomOffsetPx - defaultRect.heightPx - marginPx).coerceAtLeast(minY)
        val latestMinX by rememberUpdatedState(minX)
        val latestMaxX by rememberUpdatedState(maxX)
        val latestMinY by rememberUpdatedState(minY)
        val latestMaxY by rememberUpdatedState(maxY)

        LaunchedEffect(defaultRect.leftPx, defaultRect.topPx, minX, maxX, minY, maxY, hasCustomPosition) {
            if (!hasCustomPosition) {
                posX = defaultRect.leftPx
                posY = defaultRect.topPx
            } else {
                val (cx, cy) = clampMiniPlayerPosition(posX, posY, minX, maxX, minY, maxY)
                posX = cx
                posY = cy
            }
        }

        LaunchedEffect(controlsVisible, controlsInteractionId, isPlayingControl) {
            if (controlsVisible && isPlayingControl) {
                delay(3_000)
                controlsVisible = false
            }
        }

        val size = with(density) { DpSize(defaultRect.widthPx.toDp(), defaultRect.heightPx.toDp()) }
        val shape = RoundedCornerShape(12.dp)
        val appDimAlpha = computeAppDimOverlayAlpha(LocalAppBrightness.current)
        val stage = LocalPlayerSurfaceStage.current
        val hasStartedVideo = activePlayback.hasStartedVideo(snapshot.activeMediaKey)
        val useSharedStage = stage != null && hasStartedVideo
        val miniSlot = remember(size, defaultRect, appDimAlpha) {
            MiniPlayerStageSlot(size, appDimAlpha) {
                PlayerSurfaceViewportFrame(posX, posY, defaultRect.widthPx, defaultRect.heightPx, cornerRadiusDp = 12f)
            }
        }
        if (stage != null && useSharedStage) {
            DisposableEffect(stage, miniSlot) {
                stage.miniSlot = miniSlot
                onDispose { if (stage.miniSlot === miniSlot) stage.miniSlot = null }
            }
        } else {
            MiniPlayerDropShadow(miniSlot)
        }

        Surface(
            shape = shape,
            color = if (useSharedStage) Color.Transparent else Color.Black,
            border = BorderStroke(0.75.dp, Color.White.copy(alpha = 0.14f)),
            modifier = Modifier
                .graphicsLayer {
                    translationX = posX
                    translationY = posY
                }
                .size(size)
                .onPlaced { coordinates = it }
                .pointerInput(Unit) {
                    val window = checkNotNull(coordinates)
                    var grab = Offset.Zero
                    fun moveTo(point: Offset) {
                        val target = window.localToRoot(point) - grab
                        val (nx, ny) = clampMiniPlayerPosition(
                            x = target.x,
                            y = target.y,
                            minX = latestMinX,
                            maxX = latestMaxX,
                            minY = latestMinY,
                            maxY = latestMaxY,
                        )
                        posX = nx
                        posY = ny
                    }
                    detectDragGestures(
                        orientationLock = null,
                        onDragStart = { down, _, _ ->
                            grab = window.localToRoot(down.position) - Offset(posX, posY)
                            hasCustomPosition = true
                        },
                        onDragEnd = { moveTo(it.position) },
                        onDrag = { change, _ -> moveTo(change.position) },
                    )
                }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) {
                    if (controlsVisible) {
                        onExpand(snapshot, defaultRect.copy(leftPx = posX, topPx = posY))
                    } else {
                        controlsVisible = true
                        controlsInteractionId += 1
                    }
                },
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .then(if (useSharedStage) Modifier else Modifier.brightnessDimOverlay(appDimAlpha)),
            ) {
                if (!useSharedStage) {
                    if (hasStartedVideo) {
                        activePlayback.RenderPlayerSurface(
                            modifier = Modifier.fillMaxSize(),
                            aspectMode = PlayerAspectMode.FIT,
                            useTextureView = true,
                        )
                    } else if (!isPlayingControl) {
                        SizedAsyncImage(
                            url = snapshot.coverUrl,
                            widthDp = 228.dp,
                            heightDp = 128.dp,
                            contentScale = ContentScale.Fit,
                            resolutionMultiplier = 1.25f,
                            minEdgePx = 480,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
                snapshot.error?.let { message ->
                    Text(
                        text = message,
                        color = Color.White,
                        maxLines = 1,
                        modifier = Modifier.align(Alignment.BottomCenter).padding(4.dp),
                    )
                }

                AnimatedVisibility(
                    visible = controlsVisible || !isPlayingControl,
                    enter = fadeIn(tween(140)),
                    exit = fadeOut(tween(140)),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.36f)),
                    ) {
                        // 右上角：关闭迷你播放器（触控区严格限定在叉叉图标自身 18dp 方形区域内，避免误触小窗画面）
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(top = 11.dp, end = 11.dp)
                                .size(18.dp)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    role = Role.Button,
                                ) {
                                    controlsVisible = false
                                    activePlayback.dismissMiniPlayer()
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = SmdafIcons.Close,
                                contentDescription = "关闭小窗",
                                tint = Color.White,
                                modifier = Modifier.size(18.dp),
                            )
                        }

                        // 左下角：播放 / 暂停（尺寸与右上角关闭键对应）
                        IconButton(
                            onClick = {
                                activePlayback.togglePlayPause()
                                controlsVisible = true
                                controlsInteractionId += 1
                            },
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .padding(2.dp)
                                .size(36.dp),
                        ) {
                            Icon(
                                imageVector = if (isPlayingControl) SmdafIcons.Pause else SmdafIcons.Play,
                                contentDescription = if (isPlayingControl) "暂停" else "播放",
                                tint = Color.White,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
