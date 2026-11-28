package com.smdaf.app.feature.video.player

import androidx.annotation.OptIn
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import coil.compose.AsyncImage
import com.smdaf.app.feature.video.computeDefaultMiniPlayerRect
import com.smdaf.app.navigation.VideoLaunchRect
import com.smdaf.app.ui.components.ROOT_BOTTOM_BAR_HEIGHT
import com.smdaf.app.ui.designsystem.SmdafIcons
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
 * - 默认停靠右下角与视频页关闭动画落位 0px 对齐；
 * - 支持全屏安全区内自由拖动、松手原地停放（不吸边）；
 * - 极简无进度条，单击切换半透控件层（暂停/播放、关闭、展开回详情页）。
 */
@OptIn(UnstableApi::class)
@Composable
fun FloatingMiniPlayerOverlay(
    activePlayback: ActivePlaybackHost,
    visible: Boolean,
    bottomBarVisible: Boolean,
    onExpand: (ActivePlaybackSnapshot, VideoLaunchRect) -> Unit,
    modifier: Modifier = Modifier,
) {
    val snapshot by activePlayback.snapshot.collectAsStateWithLifecycle()
    val shouldShow = visible && snapshot.active
    if (!shouldShow) return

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

        var posX by remember(snapshot.bvid) { mutableFloatStateOf(defaultRect.leftPx) }
        var posY by remember(snapshot.bvid) { mutableFloatStateOf(defaultRect.topPx) }
        var hasCustomPosition by remember(snapshot.bvid) { mutableStateOf(false) }
        var controlsVisible by remember(snapshot.bvid) { mutableStateOf(false) }
        var controlsInteractionId by remember(snapshot.bvid) { mutableIntStateOf(0) }

        val minX = marginPx
        val maxX = (screenWidthPx - defaultRect.widthPx - marginPx).coerceAtLeast(minX)
        val minY = statusBarPx + marginPx
        val maxY = (screenHeightPx - bottomOffsetPx - defaultRect.heightPx - marginPx).coerceAtLeast(minY)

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

        LaunchedEffect(controlsVisible, controlsInteractionId, snapshot.playWhenReady) {
            if (controlsVisible && snapshot.playWhenReady) {
                delay(3_000)
                controlsVisible = false
            }
        }

        val currentRect = VideoLaunchRect(
            leftPx = posX,
            topPx = posY,
            widthPx = defaultRect.widthPx,
            heightPx = defaultRect.heightPx,
        )
        val miniWidthDp = with(density) { defaultRect.widthPx.toDp() }
        val miniHeightDp = with(density) { defaultRect.heightPx.toDp() }
        val shape = RoundedCornerShape(12.dp)

        Surface(
            shape = shape,
            color = Color.Black,
            shadowElevation = 10.dp,
            border = BorderStroke(0.75.dp, Color.White.copy(alpha = 0.14f)),
            modifier = Modifier
                .graphicsLayer {
                    translationX = posX
                    translationY = posY
                }
                .size(width = miniWidthDp, height = miniHeightDp)
                .pointerInput(minX, maxX, minY, maxY) {
                    detectDragGestures { change, dragAmount ->
                        change.consume()
                        hasCustomPosition = true
                        val (nx, ny) = clampMiniPlayerPosition(
                            x = posX + dragAmount.x,
                            y = posY + dragAmount.y,
                            minX = minX,
                            maxX = maxX,
                            minY = minY,
                            maxY = maxY,
                        )
                        posX = nx
                        posY = ny
                    }
                }
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) {
                    if (controlsVisible) {
                        onExpand(snapshot, currentRect)
                    } else {
                        controlsVisible = true
                        controlsInteractionId += 1
                    }
                },
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                if (snapshot.coverUrl.isNotBlank()) {
                    AsyncImage(
                        model = snapshot.coverUrl,
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                if (snapshot.isActivelyShowingVideo) {
                    activePlayback.movablePlayerSurface(
                        Modifier.fillMaxSize(),
                        AspectRatioFrameLayout.RESIZE_MODE_FIT,
                    )
                }

                AnimatedVisibility(
                    visible = controlsVisible || !snapshot.playWhenReady,
                    enter = fadeIn(tween(140)),
                    exit = fadeOut(tween(140)),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.36f)),
                    ) {
                        // 左上角：展开回详情页
                        IconButton(
                            onClick = { onExpand(snapshot, currentRect) },
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .padding(2.dp)
                                .size(32.dp),
                        ) {
                            Icon(
                                imageVector = SmdafIcons.ChevronUp,
                                contentDescription = "展开视频详情",
                                tint = Color.White,
                                modifier = Modifier.size(18.dp),
                            )
                        }

                        // 右上角：关闭迷你播放器
                        IconButton(
                            onClick = activePlayback::stopAndClear,
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(2.dp)
                                .size(32.dp),
                        ) {
                            Icon(
                                imageVector = SmdafIcons.Close,
                                contentDescription = "关闭小窗",
                                tint = Color.White,
                                modifier = Modifier.size(18.dp),
                            )
                        }

                        // 正中央：播放 / 暂停
                        Box(
                            modifier = Modifier
                                .align(Alignment.Center)
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.48f))
                                .clickable {
                                    activePlayback.togglePlayPause()
                                    controlsVisible = true
                                    controlsInteractionId += 1
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = if (snapshot.playWhenReady) SmdafIcons.Pause else SmdafIcons.Play,
                                contentDescription = if (snapshot.playWhenReady) "暂停" else "播放",
                                tint = Color.White,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
