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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.smdaf.app.feature.video.player.ui.LocalVideoViewportFrameReader
import com.smdaf.app.feature.video.player.ui.PlayerSurfaceViewportFrame
import com.smdaf.app.feature.video.player.ui.computeDefaultMiniPlayerRect
import com.smdaf.app.navigation.VideoLaunchRect
import com.smdaf.app.ui.components.ROOT_BOTTOM_BAR_HEIGHT
import com.smdaf.app.ui.theme.LocalAppBrightness
import com.smdaf.app.ui.theme.VideoDetailBackgroundDark
import com.smdaf.app.ui.theme.VideoDetailBackgroundLight
import com.smdaf.app.ui.theme.brightnessDimOverlay
import com.smdaf.app.ui.theme.computeAppDimOverlayAlpha
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

internal const val VIDEO_EXPAND_DURATION_MS = 400
internal const val VIDEO_EXPAND_REVEAL_LEAD_MS = 50
internal const val VIDEO_EXPAND_REVEAL_DELAY_MS = VIDEO_EXPAND_DURATION_MS - VIDEO_EXPAND_REVEAL_LEAD_MS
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
 * 判定播放器封面与控件层显现时机（对齐 v0.1.1 / 2151993 节拍）：
 * - 小窗展开时第 0 帧即显现；
 * - 常规展开在落位前 [VIDEO_EXPAND_REVEAL_LEAD_MS]（350ms，位移已完成 98%+）提前柔和浮现并唤醒 Media3 预热流，
 *   配合根舞台稳定驻留（零双树迁移），既消除停顿黑屏感又杜绝闪烁与层重建。
 */
internal fun resolveVideoRevealReady(
    phase: VideoOverlayPhase,
    expandRevealReached: Boolean,
    isFromMiniPlayer: Boolean,
): Boolean = phase != VideoOverlayPhase.EXPANDING || expandRevealReached || isFromMiniPlayer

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

/**
 * 展开过渡逐帧几何：
 * - 独立视频画布从外部横版封面位置（或小窗位置）平滑移动至顶部播放位；
 * - 下方详情区紧贴移动中的视频下沿向下展开（GPU 裁切、零 LazyColumn 重测）；
 * - 顶部状态栏边框保持纯黑不延伸、无渐变动画，底层背景随展开进度柔和渐消。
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
        topBackdropTopPx = 0f,
        topBackdropBottomPx = statusBarPx,
        topBackdropAlpha = 1f,
        veilAlpha = (p * 0.72f).coerceIn(0f, 0.72f),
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
    startRect: VideoLaunchRect? = null,
    startCornerRadiusDp: Float = 0f,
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

    val hasCustomStart = startRect != null && startRect.isValid
    val srcLeft = if (hasCustomStart) startRect.leftPx else 0f
    val srcTop = if (hasCustomStart) startRect.topPx else statusBarPx
    val srcWidth = if (hasCustomStart) startRect.widthPx else screenWidthPx
    val srcHeight = if (hasCustomStart) startRect.heightPx else playerHeightPx

    val videoLeft = lerp(srcLeft, endRect.leftPx, p)
    val videoTop = lerp(srcTop, endRect.topPx, p)
    val videoWidth = lerp(srcWidth, endRect.widthPx, p)
    val videoHeight = lerp(srcHeight, endRect.heightPx, p)
    val videoCornerDp = lerp(startCornerRadiusDp.coerceAtLeast(0f), if (keepMiniPlayer) 12f else 18f, p)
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
    skipExpandAnimation: Boolean = false,
    fullscreen: Boolean,
    bottomBarRestoredVisible: Boolean,
    onExpandSettled: () -> Unit = {},
    onClosingStart: (keepMiniPlayer: Boolean) -> Unit,
    onCloseComplete: (keepMiniPlayer: Boolean) -> Unit,
    videoCanvas: @Composable (Modifier, Boolean, Boolean, Boolean, Boolean, Boolean) -> Unit,
    detailContent: @Composable (Modifier) -> Unit,
    contentController: @Composable (VideoOverlayController) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val latestOnExpandSettled by rememberUpdatedState(onExpandSettled)
    val latestOnClosingStart by rememberUpdatedState(onClosingStart)
    val latestOnCloseComplete by rememberUpdatedState(onCloseComplete)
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

    var hasExpandedOnce by rememberSaveable(bvid) { mutableStateOf(skipExpandAnimation || fullscreen) }
    val progress = remember(bvid) { Animatable(if (hasExpandedOnce) 1f else 0f) }
    var phase by remember(bvid) {
        mutableStateOf(if (hasExpandedOnce) VideoOverlayPhase.SETTLED else VideoOverlayPhase.EXPANDING)
    }
    var expandRevealReached by remember(bvid) { mutableStateOf(hasExpandedOnce) }
    var closingKeepMiniPlayer by remember(bvid) { mutableStateOf(false) }
    var closeStartRect by remember(bvid) { mutableStateOf<VideoLaunchRect?>(null) }
    var closeStartCornerDp by remember(bvid) { mutableFloatStateOf(0f) }
    val liveFrameReader = remember(bvid) {
        object {
            var read: () -> VideoOverlayFrame? = { null }
        }
    }

    LaunchedEffect(bvid, fullscreen) {
        if (hasExpandedOnce || fullscreen) {
            hasExpandedOnce = true
            phase = VideoOverlayPhase.SETTLED
            expandRevealReached = true
            progress.snapTo(1f)
            latestOnExpandSettled()
            return@LaunchedEffect
        }
        phase = VideoOverlayPhase.EXPANDING
        expandRevealReached = false
        progress.snapTo(0f)
        val revealJob = launch {
            delay(VIDEO_EXPAND_REVEAL_DELAY_MS.toLong())
            if (phase == VideoOverlayPhase.EXPANDING) {
                expandRevealReached = true
            }
        }
        try {
            progress.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = VIDEO_EXPAND_DURATION_MS, easing = VideoExpandEasing),
            )
        } finally {
            revealJob.cancel()
        }
        hasExpandedOnce = true
        expandRevealReached = true
        if (phase == VideoOverlayPhase.EXPANDING) {
            phase = VideoOverlayPhase.SETTLED
            latestOnExpandSettled()
        }
    }

    val controller = remember(bvid) {
        VideoOverlayController { keepMini ->
            if (phase == VideoOverlayPhase.CLOSING) return@VideoOverlayController
            if (phase == VideoOverlayPhase.EXPANDING) {
                val snapshot = liveFrameReader.read()
                if (snapshot != null && snapshot.videoWidthPx > 0.5f && snapshot.videoHeightPx > 0.5f) {
                    closeStartRect = VideoLaunchRect(
                        leftPx = snapshot.videoLeftPx,
                        topPx = snapshot.videoTopPx,
                        widthPx = snapshot.videoWidthPx,
                        heightPx = snapshot.videoHeightPx,
                    )
                    closeStartCornerDp = snapshot.videoCornerRadiusDp
                }
            } else {
                closeStartRect = null
                closeStartCornerDp = 0f
            }
            closingKeepMiniPlayer = keepMini
            phase = VideoOverlayPhase.CLOSING
            latestOnClosingStart(keepMini)
            scope.launch {
                progress.snapTo(0f)
                progress.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(durationMillis = VIDEO_CLOSE_DURATION_MS, easing = VideoCloseEasing),
                )
                latestOnCloseComplete(keepMini)
            }
        }
    }

    contentController(controller)

    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val closeVeilColor = if (isDark) Color(0xFF2E2F34) else Color(0xFFEAECEF)
    val backgroundColor = if (isDark) VideoDetailBackgroundDark else VideoDetailBackgroundLight
    val veilColor = if (phase == VideoOverlayPhase.EXPANDING) backgroundColor else closeVeilColor
    val appBrightness = LocalAppBrightness.current
    val appDimAlpha = computeAppDimOverlayAlpha(appBrightness)
    val revealReady = resolveVideoRevealReady(
        phase = phase,
        expandRevealReached = expandRevealReached,
        isFromMiniPlayer = isFromMiniPlayer,
    )
    val isSettledOrFullscreen = fullscreen || phase == VideoOverlayPhase.SETTLED
    val surfaceRevealReady = isSettledOrFullscreen || isFromMiniPlayer || (phase == VideoOverlayPhase.CLOSING && closingKeepMiniPlayer)
    val useTextureSurface = !isSettledOrFullscreen && (isFromMiniPlayer || closingKeepMiniPlayer)
    // 仅在跨过触控释放阈值时触发一次重组，避免动画每帧在 Composition 阶段读取 progress.value
    val touchMode by remember(fullscreen, phase, progress) {
        derivedStateOf {
            if (fullscreen) {
                VideoOverlayTouchMode.INTERACTIVE
            } else {
                resolveVideoOverlayTouchMode(phase = phase, progress = progress.value)
            }
        }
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

        val bottomOffsetPx = navBottomPx + if (bottomBarRestoredVisible) bottomBarPx else 0f
        val targetMiniRect = remember(
            screenWidthPx,
            screenHeightPx,
            statusBarPx,
            bottomOffsetPx,
            miniMarginPx,
            miniMinWidthPx,
            miniMaxWidthPx,
        ) {
            computeDefaultMiniPlayerRect(
                screenWidthPx = screenWidthPx,
                screenHeightPx = screenHeightPx,
                statusBarPx = statusBarPx,
                bottomOffsetPx = bottomOffsetPx,
                marginPx = miniMarginPx,
                minWidthPx = miniMinWidthPx,
                maxWidthPx = miniMaxWidthPx,
            )
        }
        val settledFrame = remember(screenWidthPx, screenHeightPx, statusBarPx, playerHeightPx) {
            VideoOverlayFrame(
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
        }
        val cornerShapeCache = remember { HashMap<Int, RoundedCornerShape>() }

        // 将每帧几何计算延迟至 Draw / Layer 阶段执行，过渡期间零整树重组
        val resolveFrame: () -> VideoOverlayFrame = {
            when (phase) {
                VideoOverlayPhase.EXPANDING -> computeVideoExpandFrame(
                    progress = progress.value,
                    launchRect = launchRect,
                    isFromMiniPlayer = isFromMiniPlayer,
                    screenWidthPx = screenWidthPx,
                    screenHeightPx = screenHeightPx,
                    statusBarPx = statusBarPx,
                    playerHeightPx = playerHeightPx,
                )
                VideoOverlayPhase.SETTLED -> settledFrame
                VideoOverlayPhase.CLOSING -> computeVideoCloseFrame(
                    progress = progress.value,
                    screenWidthPx = screenWidthPx,
                    screenHeightPx = screenHeightPx,
                    statusBarPx = statusBarPx,
                    playerHeightPx = playerHeightPx,
                    targetMiniRect = targetMiniRect,
                    keepMiniPlayer = closingKeepMiniPlayer,
                    startRect = closeStartRect,
                    startCornerRadiusDp = closeStartCornerDp,
                )
            }
        }
        liveFrameReader.read = resolveFrame

        if (fullscreen) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black),
            )
        } else {
            // 1. 过渡背景渐消层（展开/关闭期平滑衔接，稳态用实底兜底防止底层上级页面透过播放器/接缝闪出）
            if (phase == VideoOverlayPhase.SETTLED) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .brightnessDimOverlay(appDimAlpha)
                        .background(backgroundColor),
                )
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer { alpha = resolveFrame().veilAlpha }
                        .brightnessDimOverlay(appDimAlpha)
                        .background(veilColor),
                )
            }

            // 2. 顶部状态栏纯黑边框（展开与稳态直接保持纯黑无渐变动画，关闭时随详情淡出）
            if (statusBarPx > 0.5f) {
                Box(
                    modifier = Modifier
                        .width(maxWidth)
                        .height(with(density) { statusBarPx.toDp() })
                        .graphicsLayer { alpha = resolveFrame().topBackdropAlpha }
                        .background(Color.Black),
                )
            }

            // 3. 下方详情区（全程常驻挂载，固定最终高度测量一次，消除展开第 1 帧突变挂载卡顿；纯 GPU 位移 + 底边裁切）
            Box(
                modifier = Modifier
                    .width(maxWidth)
                    .height(detailHeightDp)
                    .graphicsLayer {
                        val frame = resolveFrame()
                        translationY = frame.detailTopPx
                        alpha = frame.detailAlpha
                    }
                    .drawWithContent {
                        val frame = resolveFrame()
                        if (frame.detailAlpha <= 0.002f) return@drawWithContent
                        if (phase == VideoOverlayPhase.EXPANDING) {
                            clipRect(bottom = frame.detailVisibleHeightPx.coerceAtLeast(0f)) {
                                this@drawWithContent.drawContent()
                            }
                        } else {
                            this@drawWithContent.drawContent()
                        }
                    }
                    .brightnessDimOverlay(appDimAlpha)
                    .background(backgroundColor),
            ) {
                detailContent(Modifier.fillMaxSize())
            }
        }

        // 4. 独立视频画布（全屏与稳态像素对齐，过渡态纯 GPU 平移缩放；与根舞台 SharedPlayerSurfaceHost 严格共享同一几何帧）
        val canvasContainerModifier = when {
            fullscreen -> Modifier.fillMaxSize()
            phase == VideoOverlayPhase.SETTLED -> Modifier
                .offset { IntOffset(0, statusBarPx.roundToInt()) }
                .width(maxWidth)
                .height(normalPlayerHeightDp)
            else -> Modifier
                .width(maxWidth)
                .height(normalPlayerHeightDp)
                .graphicsLayer {
                    val frame = resolveFrame()
                    val scaleXFactor = (frame.videoWidthPx / screenWidthPx).coerceAtLeast(0.01f)
                    val scaleYFactor = (frame.videoHeightPx / playerHeightPx).coerceAtLeast(0.01f)
                    val compensatedCornerDp = if (frame.videoCornerRadiusDp > 0f) {
                        frame.videoCornerRadiusDp / minOf(scaleXFactor, scaleYFactor)
                    } else {
                        0f
                    }
                    transformOrigin = TransformOrigin(0f, 0f)
                    translationX = frame.videoLeftPx
                    translationY = frame.videoTopPx
                    scaleX = scaleXFactor
                    scaleY = scaleYFactor
                    alpha = frame.videoAlpha
                    shape = if (compensatedCornerDp > 0.25f) {
                        val halfDpBucket = (compensatedCornerDp * 2f).roundToInt().coerceAtLeast(1)
                        cornerShapeCache.getOrPut(halfDpBucket) { RoundedCornerShape((halfDpBucket / 2f).dp) }
                    } else {
                        RectangleShape
                    }
                    clip = true
                }
        }
        val readViewportFrame: () -> PlayerSurfaceViewportFrame = {
            if (fullscreen) {
                PlayerSurfaceViewportFrame(
                    leftPx = 0f,
                    topPx = 0f,
                    widthPx = screenWidthPx,
                    heightPx = screenHeightPx,
                    cornerRadiusDp = 0f,
                    alpha = 1f,
                )
            } else {
                val frame = resolveFrame()
                PlayerSurfaceViewportFrame(
                    leftPx = frame.videoLeftPx,
                    topPx = frame.videoTopPx,
                    widthPx = frame.videoWidthPx,
                    heightPx = frame.videoHeightPx,
                    cornerRadiusDp = frame.videoCornerRadiusDp,
                    alpha = frame.videoAlpha,
                )
            }
        }
        val blockStageTouches = !fullscreen && touchMode == VideoOverlayTouchMode.BLOCK_ALL
        CompositionLocalProvider(LocalVideoViewportFrameReader provides readViewportFrame) {
            // 播放器槽位常驻纯黑底色，杜绝 SharedPlayerSurfaceHost 挂载/切换或封面加载间隙透出上级页面
            Box(
                modifier = canvasContainerModifier
                    .background(Color.Black)
                    .brightnessDimOverlay(appDimAlpha),
            ) {
                videoCanvas(
                    Modifier.fillMaxSize(),
                    !fullscreen && phase == VideoOverlayPhase.CLOSING,
                    fullscreen || revealReady,
                    surfaceRevealReady,
                    useTextureSurface,
                    blockStageTouches,
                )
            }
        }
    }
}
