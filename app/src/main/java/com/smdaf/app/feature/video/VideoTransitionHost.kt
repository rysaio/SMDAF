package com.smdaf.app.feature.video

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.smdaf.app.navigation.VideoLaunchRect
import com.smdaf.app.ui.components.ROOT_BOTTOM_BAR_HEIGHT
import kotlinx.coroutines.launch

internal const val VIDEO_EXPAND_DURATION_MS = 460
internal const val VIDEO_CLOSE_DURATION_MS = 420
internal const val EXPAND_TOUCH_RELEASE_PROGRESS = 0.72f
internal const val CLOSE_TOUCH_RELEASE_PROGRESS = 0.54f

// 接近均速并仅在收尾轻微缓冲，保证展开与右下收缩过程清晰顺滑而非首帧瞬移
private val VideoExpandEasing = CubicBezierEasing(0.24f, 0.28f, 0.34f, 0.96f)
private val VideoCloseEasing = CubicBezierEasing(0.26f, 0.30f, 0.36f, 0.96f)

internal enum class VideoOverlayPhase {
    EXPANDING,
    SETTLED,
    CLOSING,
}

internal enum class VideoOverlayTouchMode {
    BLOCK_ALL,
    INTERACTIVE,
    PASS_THROUGH_UNDERLYING,
}

/**
 * 判定视频覆层转场各阶段的触控策略：
 * - 展开/关闭中途短暂屏蔽触控防误触；
 * - 展开尾段提前恢复详情页交互；
 * - 关闭尾段优先于收缩结束释放触控，直接透传到底层页面以快速衔接滚动或打开新页面。
 */
internal fun resolveVideoOverlayTouchMode(
    phase: VideoOverlayPhase,
    progress: Float,
): VideoOverlayTouchMode = when (phase) {
    VideoOverlayPhase.EXPANDING -> if (progress < EXPAND_TOUCH_RELEASE_PROGRESS) {
        VideoOverlayTouchMode.BLOCK_ALL
    } else {
        VideoOverlayTouchMode.INTERACTIVE
    }
    VideoOverlayPhase.SETTLED -> VideoOverlayTouchMode.INTERACTIVE
    VideoOverlayPhase.CLOSING -> if (progress < CLOSE_TOUCH_RELEASE_PROGRESS) {
        VideoOverlayTouchMode.BLOCK_ALL
    } else {
        VideoOverlayTouchMode.PASS_THROUGH_UNDERLYING
    }
}

@Immutable
internal data class VideoOverlayFrame(
    val videoLeftPx: Float,
    val videoTopPx: Float,
    val videoWidthPx: Float,
    val videoHeightPx: Float,
    val videoCornerRadiusDp: Float,
    val videoAlpha: Float,
    val detailTopPx: Float,
    val detailVisibleHeightPx: Float,
    val detailAlpha: Float,
    val topBackdropTopPx: Float,
    val topBackdropBottomPx: Float,
    val topBackdropAlpha: Float,
    val veilAlpha: Float,
)

/** 计算 YouTube 悬浮小窗的默认右下角停靠矩形（供关闭落位与悬浮小窗共用，保证 0px 无缝交接）。 */
internal fun computeDefaultMiniPlayerRect(
    screenWidthPx: Float,
    screenHeightPx: Float,
    statusBarPx: Float,
    bottomOffsetPx: Float,
    marginPx: Float,
    minWidthPx: Float,
    maxWidthPx: Float,
): VideoLaunchRect {
    val safeMin = minWidthPx.coerceAtMost(screenWidthPx - marginPx * 2f).coerceAtLeast(1f)
    val safeMax = maxWidthPx.coerceAtLeast(safeMin)
    val width = (screenWidthPx * 0.48f).coerceIn(safeMin, safeMax)
    val height = width * 9f / 16f
    val left = (screenWidthPx - width - marginPx).coerceAtLeast(marginPx)
    val top = (screenHeightPx - bottomOffsetPx - height - marginPx).coerceAtLeast(statusBarPx + marginPx)
    return VideoLaunchRect(leftPx = left, topPx = top, widthPx = width, heightPx = height)
}

/**
 * 展开过渡逐帧几何：
 * - 独立视频画布从外部横版封面位置（或小窗位置）平滑移动至顶部播放位；
 * - 下方详情区紧贴移动中的视频下沿向下展开（GPU 裁切、零 LazyColumn 重测）；
 * - 展开后程（`progress > 0.45f`）上方背景底同步向上合拢填充屏幕顶区。
 */
internal fun computeVideoExpandFrame(
    progress: Float,
    launchRect: VideoLaunchRect,
    isFromMiniPlayer: Boolean,
    screenWidthPx: Float,
    screenHeightPx: Float,
    statusBarPx: Float,
    playerHeightPx: Float,
): VideoOverlayFrame {
    val p = progress.coerceIn(0f, 1f)
    val hasSource = launchRect.isValid
    val srcLeft = if (hasSource) launchRect.leftPx else 0f
    val srcTop = if (hasSource) launchRect.topPx else (statusBarPx + playerHeightPx * 0.22f)
    val srcWidth = if (hasSource) launchRect.widthPx else screenWidthPx
    val srcHeight = if (hasSource) launchRect.heightPx else playerHeightPx

    val videoLeft = lerp(srcLeft, 0f, p)
    val videoTop = lerp(srcTop, statusBarPx, p)
    val videoWidth = lerp(srcWidth, screenWidthPx, p)
    val videoHeight = lerp(srcHeight, playerHeightPx, p)
    val videoBottom = videoTop + videoHeight

    val fullDetailHeight = (screenHeightPx - statusBarPx - playerHeightPx).coerceAtLeast(0f)
    val maxVisibleDetail = (screenHeightPx - videoBottom).coerceAtLeast(0f)
    val initialDetailVisible = if (hasSource && !isFromMiniPlayer) {
        (playerHeightPx * 0.28f).coerceAtMost(maxVisibleDetail)
    } else {
        0f
    }
    val detailVisible = lerp(initialDetailVisible, fullDetailHeight, p).coerceAtLeast(0f)
    val detailAlpha = if (hasSource && !isFromMiniPlayer) {
        (p / 0.22f).coerceIn(0f, 1f)
    } else {
        ((p - 0.15f) / 0.55f).coerceIn(0f, 1f)
    }

    // 展开后程在视频画布上方同步展开顶部背景底，填充封面初始位置上方的屏幕空间
    val topBackdropStage = ((p - 0.42f) / 0.58f).coerceIn(0f, 1f)
    val topBackdropBottom = videoTop.coerceAtLeast(statusBarPx)
    val topBackdropTop = lerp(topBackdropBottom, 0f, topBackdropStage)

    return VideoOverlayFrame(
        videoLeftPx = videoLeft,
        videoTopPx = videoTop,
        videoWidthPx = videoWidth,
        videoHeightPx = videoHeight,
        videoCornerRadiusDp = if (isFromMiniPlayer) lerp(12f, 0f, p) else 0f,
        videoAlpha = if (hasSource) 1f else (p / 0.25f).coerceIn(0f, 1f),
        detailTopPx = videoBottom,
        detailVisibleHeightPx = detailVisible,
        detailAlpha = detailAlpha,
        topBackdropTopPx = topBackdropTop,
        topBackdropBottomPx = topBackdropBottom,
        topBackdropAlpha = topBackdropStage,
        veilAlpha = (p * 0.22f).coerceIn(0f, 0.22f),
    )
}

/**
 * 关闭过渡逐帧几何（对照参考图 2/3）：
 * - 除视频画布外的详情区在前 36% 快速淡出；
 * - 浅色背景柔幕同步显现并快速消散，使底层存活的上级页面清晰淡入；
 * - 视频画布带圆角向右下收缩：开启 MiniPlayer 时精准落位右下悬浮小窗；默认关闭时按 macOS 风格继续向右下圆角收起渐隐。
 */
internal fun computeVideoCloseFrame(
    progress: Float,
    screenWidthPx: Float,
    screenHeightPx: Float,
    statusBarPx: Float,
    playerHeightPx: Float,
    targetMiniRect: VideoLaunchRect,
    keepMiniPlayer: Boolean,
): VideoOverlayFrame {
    val p = progress.coerceIn(0f, 1f)
    val detailAlpha = (1f - p / 0.36f).coerceIn(0f, 1f)
    val veilAlpha = if (p <= 0.22f) {
        lerp(0.60f, 0.52f, p / 0.22f)
    } else {
        lerp(0.52f, 0f, ((p - 0.22f) / 0.64f).coerceIn(0f, 1f))
    }

    val endRect = if (keepMiniPlayer) {
        targetMiniRect
    } else {
        val collapsedWidth = (screenWidthPx * 0.20f).coerceAtLeast(64f)
        val collapsedHeight = collapsedWidth * 9f / 16f
        val endRight = targetMiniRect.leftPx + targetMiniRect.widthPx
        val endBottom = targetMiniRect.topPx + targetMiniRect.heightPx
        VideoLaunchRect(
            leftPx = (endRight - collapsedWidth).coerceAtLeast(0f),
            topPx = (endBottom - collapsedHeight).coerceAtLeast(statusBarPx),
            widthPx = collapsedWidth,
            heightPx = collapsedHeight,
        )
    }

    val videoLeft = lerp(0f, endRect.leftPx, p)
    val videoTop = lerp(statusBarPx, endRect.topPx, p)
    val videoWidth = lerp(screenWidthPx, endRect.widthPx, p)
    val videoHeight = lerp(playerHeightPx, endRect.heightPx, p)
    val videoCornerDp = lerp(0f, if (keepMiniPlayer) 12f else 18f, p)
    val videoAlpha = if (keepMiniPlayer) {
        1f
    } else {
        1f - ((p - 0.58f) / 0.42f).coerceIn(0f, 1f)
    }

    return VideoOverlayFrame(
        videoLeftPx = videoLeft,
        videoTopPx = videoTop,
        videoWidthPx = videoWidth,
        videoHeightPx = videoHeight,
        videoCornerRadiusDp = videoCornerDp,
        videoAlpha = videoAlpha,
        detailTopPx = statusBarPx + playerHeightPx,
        detailVisibleHeightPx = (screenHeightPx - statusBarPx - playerHeightPx).coerceAtLeast(0f),
        detailAlpha = detailAlpha,
        topBackdropTopPx = 0f,
        topBackdropBottomPx = statusBarPx,
        topBackdropAlpha = detailAlpha,
        veilAlpha = veilAlpha,
    )
}

internal class VideoOverlayController(
    private val triggerClose: (keepMiniPlayer: Boolean) -> Unit,
) {
    fun close(keepMiniPlayer: Boolean) = triggerClose(keepMiniPlayer)
}

/**
 * 独立视频页开合动画容器（与外部卡片封面零共享节点，纯 GPU `graphicsLayer` 平移缩放 + 底边裁切）。
 */
@Composable
internal fun VideoTransitionHost(
    bvid: String,
    launchRect: VideoLaunchRect,
    isFromMiniPlayer: Boolean,
    fullscreen: Boolean,
    bottomBarRestoredVisible: Boolean,
    onClosingStart: (keepMiniPlayer: Boolean) -> Unit,
    onCloseComplete: (keepMiniPlayer: Boolean) -> Unit,
    videoCanvas: @Composable (Modifier, Boolean) -> Unit,
    detailContent: @Composable (Modifier) -> Unit,
    contentController: @Composable (VideoOverlayController) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val statusBarPx = with(density) {
        WindowInsets.statusBars.asPaddingValues().calculateTopPadding().toPx()
    }
    val navBottomPx = with(density) {
        WindowInsets.navigationBars.only(WindowInsetsSides.Bottom).asPaddingValues().calculateBottomPadding().toPx()
    }
    val bottomBarPx = with(density) { ROOT_BOTTOM_BAR_HEIGHT.toPx() }
    val miniMarginPx = with(density) { 12.dp.toPx() }
    val miniMinWidthPx = with(density) { 176.dp.toPx() }
    val miniMaxWidthPx = with(density) { 228.dp.toPx() }

    var hasExpandedOnce by rememberSaveable(bvid) { mutableStateOf(false) }
    val progress = remember(bvid) { Animatable(if (hasExpandedOnce) 1f else 0f) }
    var phase by remember(bvid) {
        mutableStateOf(if (hasExpandedOnce) VideoOverlayPhase.SETTLED else VideoOverlayPhase.EXPANDING)
    }
    var closingKeepMiniPlayer by remember(bvid) { mutableStateOf(false) }

    LaunchedEffect(bvid) {
        if (hasExpandedOnce) {
            phase = VideoOverlayPhase.SETTLED
            progress.snapTo(1f)
            return@LaunchedEffect
        }
        phase = VideoOverlayPhase.EXPANDING
        progress.snapTo(0f)
        progress.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = VIDEO_EXPAND_DURATION_MS, easing = VideoExpandEasing),
        )
        hasExpandedOnce = true
        if (phase == VideoOverlayPhase.EXPANDING) {
            phase = VideoOverlayPhase.SETTLED
        }
    }

    val controller = remember(bvid) {
        VideoOverlayController { keepMini ->
            if (phase == VideoOverlayPhase.CLOSING) return@VideoOverlayController
            closingKeepMiniPlayer = keepMini
            phase = VideoOverlayPhase.CLOSING
            onClosingStart(keepMini)
            scope.launch {
                progress.snapTo(0f)
                progress.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(durationMillis = VIDEO_CLOSE_DURATION_MS, easing = VideoCloseEasing),
                )
                onCloseComplete(keepMini)
            }
        }
    }

    contentController(controller)

    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val veilColor = if (isDark) Color(0xFF2E2F34) else Color(0xFFEAECEF)
    val backgroundColor = MaterialTheme.colorScheme.background
    val currentProgress = progress.value
    val touchMode = if (fullscreen) {
        VideoOverlayTouchMode.INTERACTIVE
    } else {
        resolveVideoOverlayTouchMode(phase = phase, progress = currentProgress)
    }

    val touchModifier = when (touchMode) {
        VideoOverlayTouchMode.BLOCK_ALL -> Modifier.pointerInput(bvid) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    event.changes.forEach { it.consume() }
                }
            }
        }
        VideoOverlayTouchMode.INTERACTIVE -> Modifier.clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
            onClick = {},
        )
        VideoOverlayTouchMode.PASS_THROUGH_UNDERLYING -> Modifier
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .then(touchModifier),
    ) {
        val screenWidthPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        val screenHeightPx = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        val normalPlayerHeightDp = minOf(maxWidth * 9f / 16f, maxHeight * 0.40f)
        val playerHeightPx = with(density) { normalPlayerHeightDp.toPx() }.coerceAtLeast(1f)
        val detailHeightDp = (maxHeight - with(density) { statusBarPx.toDp() } - normalPlayerHeightDp).coerceAtLeast(0.dp)

        if (fullscreen) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black),
            ) {
                videoCanvas(Modifier.fillMaxSize(), false)
            }
            return@BoxWithConstraints
        }

        val bottomOffsetPx = navBottomPx + if (bottomBarRestoredVisible) bottomBarPx else 0f
        val targetMiniRect = computeDefaultMiniPlayerRect(
            screenWidthPx = screenWidthPx,
            screenHeightPx = screenHeightPx,
            statusBarPx = statusBarPx,
            bottomOffsetPx = bottomOffsetPx,
            marginPx = miniMarginPx,
            minWidthPx = miniMinWidthPx,
            maxWidthPx = miniMaxWidthPx,
        )

        val frame = when (phase) {
            VideoOverlayPhase.EXPANDING -> computeVideoExpandFrame(
                progress = currentProgress,
                launchRect = launchRect,
                isFromMiniPlayer = isFromMiniPlayer,
                screenWidthPx = screenWidthPx,
                screenHeightPx = screenHeightPx,
                statusBarPx = statusBarPx,
                playerHeightPx = playerHeightPx,
            )
            VideoOverlayPhase.SETTLED -> VideoOverlayFrame(
                videoLeftPx = 0f,
                videoTopPx = statusBarPx,
                videoWidthPx = screenWidthPx,
                videoHeightPx = playerHeightPx,
                videoCornerRadiusDp = 0f,
                videoAlpha = 1f,
                detailTopPx = statusBarPx + playerHeightPx,
                detailVisibleHeightPx = (screenHeightPx - statusBarPx - playerHeightPx).coerceAtLeast(0f),
                detailAlpha = 1f,
                topBackdropTopPx = 0f,
                topBackdropBottomPx = statusBarPx,
                topBackdropAlpha = 1f,
                veilAlpha = 0f,
            )
            VideoOverlayPhase.CLOSING -> computeVideoCloseFrame(
                progress = currentProgress,
                screenWidthPx = screenWidthPx,
                screenHeightPx = screenHeightPx,
                statusBarPx = statusBarPx,
                playerHeightPx = playerHeightPx,
                targetMiniRect = targetMiniRect,
                keepMiniPlayer = closingKeepMiniPlayer,
            )
        }

        // 1. 浅色背景柔幕（关闭时透出浅色底幕，让存活于底层的上级页面迅速淡入）
        if (frame.veilAlpha > 0.002f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = frame.veilAlpha }
                    .background(veilColor),
            )
        }

        // 2. 视频上方状态栏/顶区背景底（纯 GPU 裁切，展开后程从视频画布顶边向上铺满，关闭时原地快速淡出）
        if (frame.topBackdropAlpha > 0.002f && frame.topBackdropBottomPx - frame.topBackdropTopPx > 0.5f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        alpha = frame.topBackdropAlpha
                    }
                    .drawWithContent {
                        clipRect(
                            top = frame.topBackdropTopPx.coerceAtLeast(0f),
                            bottom = frame.topBackdropBottomPx.coerceAtLeast(0f),
                        ) {
                            this@drawWithContent.drawContent()
                        }
                    }
                    .background(Color.Black),
            )
        }

        // 3. 下方详情区（固定最终高度测量一次，展开仅 GPU 位移 + 底边裁切，关闭仅快速淡出）
        if (frame.detailAlpha > 0.002f) {
            Box(
                modifier = Modifier
                    .width(maxWidth)
                    .height(detailHeightDp)
                    .graphicsLayer {
                        translationY = frame.detailTopPx
                        alpha = frame.detailAlpha
                    }
                    .drawWithContent {
                        if (phase == VideoOverlayPhase.EXPANDING) {
                            clipRect(bottom = frame.detailVisibleHeightPx.coerceAtLeast(0f)) {
                                this@drawWithContent.drawContent()
                            }
                        } else {
                            this@drawWithContent.drawContent()
                        }
                    }
                    .background(backgroundColor),
            ) {
                detailContent(Modifier.fillMaxSize())
            }
        }

        // 4. 独立视频画布（固定目标尺寸测量，纯 GPU 缩放平移 + 视觉等比圆角裁切）
        val scaleXFactor = (frame.videoWidthPx / screenWidthPx).coerceAtLeast(0.01f)
        val scaleYFactor = (frame.videoHeightPx / playerHeightPx).coerceAtLeast(0.01f)
        val compensatedCornerDp = if (frame.videoCornerRadiusDp > 0f) {
            (frame.videoCornerRadiusDp / minOf(scaleXFactor, scaleYFactor)).dp
        } else {
            0.dp
        }
        Box(
            modifier = Modifier
                .width(maxWidth)
                .height(normalPlayerHeightDp)
                .graphicsLayer {
                    transformOrigin = TransformOrigin(0f, 0f)
                    translationX = frame.videoLeftPx
                    translationY = frame.videoTopPx
                    scaleX = scaleXFactor
                    scaleY = scaleYFactor
                    alpha = frame.videoAlpha
                    if (compensatedCornerDp > 0.dp) {
                        shape = RoundedCornerShape(compensatedCornerDp)
                        clip = true
                    }
                },
        ) {
            videoCanvas(Modifier.fillMaxSize(), phase == VideoOverlayPhase.CLOSING)
        }
    }
}
