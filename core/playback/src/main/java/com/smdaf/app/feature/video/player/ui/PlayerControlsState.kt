package com.smdaf.app.feature.video.player.ui

import com.smdaf.app.domain.VideoChapter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.roundToLong

internal const val COMPACT_PROGRESS_REVEAL_DELAY_MS = 260L
internal const val LOCK_HINT_AUTO_HIDE_MS = 2_500L
/** 竖屏下拉隐藏详情后，横屏视频在竖屏中的纵向中心位置比例（略高于正中央 0.50，视觉更舒展并为底部悬浮控件留足空间）。 */
const val PORTRAIT_THEATER_CENTER_Y_FRACTION = 0.455f
internal const val PLAYER_ZOOM_MIN_SCALE = 1f
internal const val PLAYER_ZOOM_MAX_SCALE = 4f
internal const val PLAYER_ZOOM_ACTIVE_THRESHOLD = 1.01f
internal const val PLAYER_ZOOM_SNAP_RESET_THRESHOLD = 1.03f
internal const val PLAYER_ZOOM_MIN_SPREAD_PX = 16f

/** 播放器三指缩放和平移状态（offset 以容器中心为原点，单位 px）。 */
data class PlayerZoomState(
    val scale: Float = PLAYER_ZOOM_MIN_SCALE,
    val offsetX: Float = 0f,
    val offsetY: Float = 0f,
) {
    val isZoomed: Boolean
        get() = scale > PLAYER_ZOOM_ACTIVE_THRESHOLD

    companion object {
        val Identity = PlayerZoomState()
    }
}

internal data class PointerClusterMetrics(
    val centroidX: Float,
    val centroidY: Float,
    val averageSpread: Float,
)

/** 计算多指触控点的质心与平均扩散半径（供三指缩放手势使用）。 */
internal fun computePointerCluster(xs: FloatArray, ys: FloatArray): PointerClusterMetrics? {
    val count = minOf(xs.size, ys.size)
    if (count < 3) return null
    var sumX = 0f
    var sumY = 0f
    for (i in 0 until count) {
        sumX += xs[i]
        sumY += ys[i]
    }
    val cx = sumX / count
    val cy = sumY / count
    var spreadSum = 0f
    for (i in 0 until count) {
        spreadSum += hypot((xs[i] - cx).toDouble(), (ys[i] - cy).toDouble()).toFloat()
    }
    return PointerClusterMetrics(
        centroidX = cx,
        centroidY = cy,
        averageSpread = spreadSum / count,
    )
}

/** 将缩放后的画布平移量限制在可视容器范围内，确保不露黑边越界。 */
internal fun clampZoomState(
    state: PlayerZoomState,
    containerWidthPx: Float,
    containerHeightPx: Float,
): PlayerZoomState {
    val safeScale = state.scale.coerceIn(PLAYER_ZOOM_MIN_SCALE, PLAYER_ZOOM_MAX_SCALE)
    if (safeScale <= PLAYER_ZOOM_ACTIVE_THRESHOLD) return PlayerZoomState.Identity
    val maxOffsetX = (containerWidthPx.coerceAtLeast(0f) * (safeScale - 1f)) / 2f
    val maxOffsetY = (containerHeightPx.coerceAtLeast(0f) * (safeScale - 1f)) / 2f
    return PlayerZoomState(
        scale = safeScale,
        offsetX = state.offsetX.coerceIn(-maxOffsetX, maxOffsetX),
        offsetY = state.offsetY.coerceIn(-maxOffsetY, maxOffsetY),
    )
}

/** 根据前后两帧三指质心与扩散半径更新缩放和平移（围绕三指质心缩放并跟随平移）。 */
internal fun applyThreeFingerZoomStep(
    current: PlayerZoomState,
    previous: PointerClusterMetrics,
    next: PointerClusterMetrics,
    containerWidthPx: Float,
    containerHeightPx: Float,
): PlayerZoomState {
    if (previous.averageSpread < PLAYER_ZOOM_MIN_SPREAD_PX || next.averageSpread < PLAYER_ZOOM_MIN_SPREAD_PX) {
        return clampZoomState(current, containerWidthPx, containerHeightPx)
    }
    val zoomFactor = (next.averageSpread / previous.averageSpread).coerceIn(0.5f, 2f)
    val nextScale = (current.scale * zoomFactor).coerceIn(PLAYER_ZOOM_MIN_SCALE, PLAYER_ZOOM_MAX_SCALE)
    if (nextScale <= PLAYER_ZOOM_ACTIVE_THRESHOLD) {
        return PlayerZoomState.Identity
    }
    val effectiveRatio = nextScale / current.scale.coerceAtLeast(PLAYER_ZOOM_MIN_SCALE)
    val focalX = previous.centroidX - containerWidthPx / 2f
    val focalY = previous.centroidY - containerHeightPx / 2f
    val panX = next.centroidX - previous.centroidX
    val panY = next.centroidY - previous.centroidY
    val rawOffsetX = (current.offsetX - focalX) * effectiveRatio + focalX + panX
    val rawOffsetY = (current.offsetY - focalY) * effectiveRatio + focalY + panY
    return clampZoomState(
        state = PlayerZoomState(scale = nextScale, offsetX = rawOffsetX, offsetY = rawOffsetY),
        containerWidthPx = containerWidthPx,
        containerHeightPx = containerHeightPx,
    )
}

/** 松手后若缩放接近 1x 则自动吸附还原，避免残留极小倍率触发还原按键。 */
internal fun settleZoomOnGestureEnd(state: PlayerZoomState): PlayerZoomState =
    if (state.scale <= PLAYER_ZOOM_SNAP_RESET_THRESHOLD) PlayerZoomState.Identity else state

/** 判定全屏防误触锁屏是否处于生效态（仅全屏、无报错且未展开侧边栏时生效）。 */
internal fun isPlayerTouchLockActive(
    fullscreen: Boolean,
    screenLocked: Boolean,
    failed: Boolean,
    hideForSidebar: Boolean,
): Boolean = fullscreen && screenLocked && !failed && !hideForSidebar

/** 判定是否应自动解除防误触锁屏（退出全屏或发生播放错误时必解锁，避免困在锁定态）。 */
internal fun shouldResetTouchLock(
    fullscreen: Boolean,
    failed: Boolean,
): Boolean = !fullscreen || failed

/** 判定全屏顶栏是否应展示当前视频标题。 */
internal fun shouldShowFullscreenTitle(
    fullscreen: Boolean,
    videoTitle: String,
): Boolean = fullscreen && videoTitle.isNotBlank()

/** 判定当前是否应采用竖屏全屏悬浮控件布局（顶部按键+标题位于左上箭头下方；底部播放/时间/全屏位于进度条上方）。 */
internal fun shouldUsePortraitFullscreenLayout(
    fullscreen: Boolean,
    fullscreenPortrait: Boolean,
): Boolean = fullscreen && fullscreenPortrait

/** 判定当前全屏底部右侧全屏键是否展示「退出全屏」：横屏全屏与竖屏视频全屏为退出；横屏视频下拉竖屏影院态为进入横向全屏。 */
internal fun portraitFullscreenButtonExits(
    fullscreen: Boolean,
    fullscreenPortrait: Boolean,
    isPortraitVideo: Boolean,
): Boolean = when {
    !fullscreen -> false
    !fullscreenPortrait -> true
    else -> isPortraitVideo
}

/** 计算横屏视频在竖屏下拉隐藏详情后的目标顶边像素位置（接近屏幕中央但略微偏上，不越过状态栏与屏底）。 */
fun computePortraitTheaterVideoTopPx(
    screenHeightPx: Float,
    statusBarPx: Float,
    playerHeightPx: Float,
): Float {
    val minTop = statusBarPx.coerceAtLeast(0f)
    val maxTop = (screenHeightPx - playerHeightPx).coerceAtLeast(minTop)
    val idealTop = screenHeightPx * PORTRAIT_THEATER_CENTER_Y_FRACTION - playerHeightPx * 0.5f
    return idealTop.coerceIn(minTop, maxTop)
}

/** 将毫秒时长格式化为 `MM:SS` 或 `H:MM:SS`（四舍五入到整秒，与播放器时间轴一致）。 */
internal fun formatClockTimeMs(positionMs: Long): String {
    val seconds = (positionMs.coerceAtLeast(0L) / 1_000.0).roundToLong()
    return if (seconds >= 3_600L) {
        String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3_600L, seconds / 60L % 60L, seconds % 60L)
    } else {
        String.format(Locale.ROOT, "%02d:%02d", seconds / 60L, seconds % 60L)
    }
}

/** 格式化播放器时间文本：支持在「已播 / 总长」与「-剩余 / 总长」之间切换。 */
internal fun formatPlayerTimeLabel(
    positionMs: Long,
    durationMs: Long,
    showRemaining: Boolean,
): String {
    val safePosition = positionMs.coerceAtLeast(0L)
    val safeDuration = durationMs.coerceAtLeast(0L)
    if (!showRemaining || safeDuration <= 0L) {
        return "${formatClockTimeMs(safePosition)} / ${formatClockTimeMs(safeDuration)}"
    }
    val remaining = (safeDuration - safePosition).coerceAtLeast(0L)
    return "-${formatClockTimeMs(remaining)} / ${formatClockTimeMs(safeDuration)}"
}

/** 格式化倍速展示文案：整数倍速去 `.0`（如 `2×`、`3×`），1× 在菜单中可显示 `正常`。 */
internal fun formatPlaybackSpeedLabel(
    speed: Float,
    normalLabel: String? = "正常",
): String = com.smdaf.app.ui.formatPlaybackSpeedLabel(speed = speed, normalLabel = normalLabel)

/** 判定是否显示中下部「还原大小」方框按键：已放大、控件栏（进度条）可见、无报错且未在侧边栏或缩放手势中。 */
internal fun shouldShowResetZoomButton(
    isZoomed: Boolean,
    controlsVisible: Boolean,
    failed: Boolean,
    hideForSidebar: Boolean,
    zooming: Boolean,
): Boolean = isZoomed && controlsVisible && !failed && !hideForSidebar && !zooming

/** 判定缩小详情态底部 2dp 进度条是否应显示：已出首帧、隐藏悬浮控件、无报错、非全屏，且已完成退全屏旋转落定。 */
internal fun shouldShowCompactBottomProgress(
    controlsVisible: Boolean,
    failed: Boolean,
    fullscreen: Boolean,
    compactProgressReady: Boolean,
    isConfigLandscape: Boolean,
    hasRenderedFirstFrame: Boolean = true,
): Boolean = hasRenderedFirstFrame && !controlsVisible && !failed && !fullscreen && compactProgressReady && !isConfigLandscape

internal data class PlayerControlsState(
    val visible: Boolean = true,
    val seekPositionMs: Long? = null,
    val interactionId: Long = 0,
) {
    fun show(): PlayerControlsState = copy(visible = true, interactionId = interactionId + 1)

    fun toggle(): PlayerControlsState = show().copy(visible = !visible)

    fun scrub(positionMs: Long, durationMs: Long): PlayerControlsState =
        if (durationMs > 0) {
            show().copy(seekPositionMs = positionMs.coerceIn(0, durationMs))
        } else {
            this
        }

    fun finishScrubbing(): PlayerControlsState = show().copy(seekPositionMs = null)

    fun hideAfterTimeout(isPlaying: Boolean): PlayerControlsState =
        if (isPlaying && seekPositionMs == null) copy(visible = false) else this
}

internal enum class DragAxis { Horizontal, Vertical }

internal fun dragAxis(dx: Float, dy: Float): DragAxis? = when {
    abs(dx) > abs(dy) * 1.4f -> DragAxis.Horizontal
    abs(dy) > abs(dx) * 1.4f -> DragAxis.Vertical
    else -> null
}

/**
 * 统一判定播放器单指拖动手势意图：
 * - 允许竖屏上滑时，向上且纵向位移大于横向（`-dy > |dx| * 1.05`）即识别为上滑拉回详情；
 * - 允许横向快进退时，横向位移明显大于纵向（`|dx| > |dy| * 1.4`）即识别为进度拖动。
 */
internal fun classifyPlayerDragGesture(
    dx: Float,
    dy: Float,
    allowHorizontalSeek: Boolean,
    allowVerticalSwipeUp: Boolean,
): DragAxis? = when {
    allowVerticalSwipeUp && dy < 0f && -dy > abs(dx) * 1.05f -> DragAxis.Vertical
    allowHorizontalSeek && abs(dx) > abs(dy) * 1.4f -> DragAxis.Horizontal
    else -> null
}

internal fun dragPosition(startMs: Long, durationMs: Long, widthFraction: Float): Long =
    (startMs + (widthFraction * minOf(durationMs, 90_000L)).roundToLong()).coerceIn(0, durationMs)

/** 将进度条点击横坐标换算为目标播放位置（毫秒），轨道有效范围为 `[thumbRadiusPx, widthPx - thumbRadiusPx]`。 */
internal fun seekBarTapPositionMs(
    tapX: Float,
    widthPx: Float,
    thumbRadiusPx: Float,
    durationMs: Long,
): Long {
    if (durationMs <= 0L || widthPx <= 0f) return 0L
    val trackWidth = (widthPx - thumbRadiusPx * 2f).coerceAtLeast(1f)
    val fraction = ((tapX - thumbRadiusPx) / trackWidth).coerceIn(0f, 1f)
    return (fraction * durationMs).roundToLong().coerceIn(0L, durationMs)
}

/** 按水平拖动位移量从当前进度比例等量平移，触控点远离滑块时也不产生跳变。 */
internal fun seekBarRelativeDragFraction(
    currentFraction: Float,
    deltaX: Float,
    trackWidthPx: Float,
): Float {
    if (trackWidthPx <= 0f) return currentFraction.coerceIn(0f, 1f)
    return (currentFraction.coerceIn(0f, 1f) + deltaX / trackWidthPx).coerceIn(0f, 1f)
}

internal enum class SeekPillVerticalAnchor { Top, Bottom }

internal data class SeekPillAnchorSpec(
    val fraction: Float,
    val anchor: SeekPillVerticalAnchor,
)

/**
 * 进度拖动时间药丸纵向定位规范（自视频画幅顶部向下计量）：
 * - 竖屏全屏：顶边对齐 1/16；
 * - 横向全屏：底边对齐 3/16；
 * - 缩小态：底边对齐 1/4。
 */
internal fun seekPillAnchorSpec(
    fullscreen: Boolean,
    fullscreenPortrait: Boolean,
): SeekPillAnchorSpec = when {
    fullscreen && fullscreenPortrait -> SeekPillAnchorSpec(1f / 16f, SeekPillVerticalAnchor.Top)
    fullscreen -> SeekPillAnchorSpec(3f / 16f, SeekPillVerticalAnchor.Bottom)
    else -> SeekPillAnchorSpec(1f / 4f, SeekPillVerticalAnchor.Bottom)
}

/** 计算时间药丸顶边相对画幅顶部的像素偏移，保证不超出画幅上边界。 */
internal fun computeSeekPillTopOffsetPx(
    containerHeightPx: Int,
    pillHeightPx: Int,
    fullscreen: Boolean,
    fullscreenPortrait: Boolean,
): Int {
    val spec = seekPillAnchorSpec(fullscreen, fullscreenPortrait)
    val anchorY = (containerHeightPx * spec.fraction).roundToInt()
    val rawTop = when (spec.anchor) {
        SeekPillVerticalAnchor.Top -> anchorY
        SeekPillVerticalAnchor.Bottom -> anchorY - pillHeightPx
    }
    return rawTop.coerceIn(0, (containerHeightPx - pillHeightPx).coerceAtLeast(0))
}

/** 根据播放位置（毫秒）定位当前所处官方分段章节；无匹配时返回 null。 */
internal fun findChapterAtPosition(
    chapters: List<VideoChapter>,
    positionMs: Long,
): VideoChapter? {
    if (chapters.isEmpty() || positionMs < 0L) return null
    val exact = chapters.firstOrNull { chapter ->
        if (chapter.endMs > chapter.startMs) {
            positionMs in chapter.startMs until chapter.endMs
        } else {
            false
        }
    }
    if (exact != null) return exact
    val last = chapters.last()
    if (last.endMs > last.startMs && positionMs == last.endMs) {
        return last
    }
    return chapters.lastOrNull { chapter ->
        chapter.startMs <= positionMs && (chapter.endMs <= chapter.startMs || positionMs < chapter.endMs)
    }
}

/** 计算进度条上需要绘制的章节断点归一化位置（跳过 0 起点与紧贴两端的极近断点）。 */
internal fun computeChapterMarkerFractions(
    chapters: List<VideoChapter>,
    durationMs: Long,
): List<Float> {
    if (chapters.isEmpty() || durationMs <= 0L) return emptyList()
    return chapters.mapNotNull { chapter ->
        if (chapter.startMs <= 0L || chapter.startMs >= durationMs) {
            null
        } else {
            val fraction = chapter.startMs.toFloat() / durationMs.toFloat()
            fraction.takeIf { it in 0.005f..0.995f }
        }
    }.distinct()
}
