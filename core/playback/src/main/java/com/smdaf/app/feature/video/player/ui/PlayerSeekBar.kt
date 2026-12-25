package com.smdaf.app.feature.video.player.ui

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smdaf.app.domain.SponsorBlockCategory
import com.smdaf.app.domain.SponsorSegment
import com.smdaf.app.domain.VideoChapter
import kotlin.math.roundToLong

/**
 * 标准播放器手势进度条：
 * - 单击任意位置：直接跳转到点击坐标对应时间点；
 * - 拖动任意位置（即使触控点不在当前滑块处）：按拖动方向与距离从当前进度等量平移，不先跳变到按压点。
 */
@Composable
internal fun PlayerSeekBar(
    progress: Float,
    buffered: Float,
    positionMs: Long,
    durationMs: Long,
    enabled: Boolean,
    accent: Color,
    idleStrokeDp: Dp,
    activeStrokeDp: Dp,
    idleThumbDp: Dp,
    activeThumbDp: Dp,
    onTouchDown: () -> Unit,
    onScrub: (Long) -> Unit,
    onScrubFinish: (Long) -> Unit,
    onScrubCancel: () -> Unit,
    onTapSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
    horizontalInsetDp: Dp = 0.dp,
    chapters: List<VideoChapter> = emptyList(),
    sponsorSegments: List<SponsorSegment> = emptyList(),
) {
    val latestPositionMs by rememberUpdatedState(positionMs)
    val latestDurationMs by rememberUpdatedState(durationMs)
    val latestOnTouchDown by rememberUpdatedState(onTouchDown)
    val latestOnScrub by rememberUpdatedState(onScrub)
    val latestOnScrubFinish by rememberUpdatedState(onScrubFinish)
    val latestOnScrubCancel by rememberUpdatedState(onScrubCancel)
    val latestOnTapSeek by rememberUpdatedState(onTapSeek)
    var dragging by remember { mutableStateOf(false) }

    val strokeDp by animateDpAsState(
        targetValue = if (dragging) activeStrokeDp else idleStrokeDp,
        animationSpec = spring(stiffness = 520f),
        label = "seekbar-stroke",
    )
    val thumbDp by animateDpAsState(
        targetValue = if (dragging) activeThumbDp else idleThumbDp,
        animationSpec = spring(stiffness = 520f),
        label = "seekbar-thumb",
    )

    val totalInsetDp = activeThumbDp + horizontalInsetDp

    Box(
        modifier = modifier
            .progressSemantics(value = progress, valueRange = 0f..1f)
            .semantics {
                contentDescription = "播放进度"
                stateDescription = "${playerTime(positionMs)} / ${playerTime(durationMs)}"
                if (enabled && durationMs > 0L) {
                    setProgress { targetFraction ->
                        val clamped = targetFraction.coerceIn(0f, 1f)
                        latestOnTapSeek((clamped * latestDurationMs).roundToLong())
                        true
                    }
                }
            }
            .pointerInput(enabled, totalInsetDp) {
                if (!enabled) return@pointerInput
                val thumbPadPx = totalInsetDp.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val dur = latestDurationMs
                    if (dur <= 0L || size.width <= 0) return@awaitEachGesture
                    latestOnTouchDown()
                    val trackWidth = (size.width.toFloat() - thumbPadPx * 2f).coerceAtLeast(1f)
                    val originFraction = (latestPositionMs.toFloat() / dur).coerceIn(0f, 1f)
                    var initialDeltaX = 0f
                    val dragStart = awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ ->
                        initialDeltaX = change.position.x - down.position.x
                        change.consume()
                    }
                    if (dragStart == null) {
                        val up = currentEvent.changes.firstOrNull { it.id == down.id }
                        val maxTapDrift = viewConfiguration.touchSlop * 1.5f
                        if (up != null && up.changedToUp() && (up.position - down.position).getDistance() <= maxTapDrift) {
                            up.consume()
                            val tapTargetMs = seekBarTapPositionMs(
                                tapX = down.position.x,
                                widthPx = size.width.toFloat(),
                                thumbRadiusPx = thumbPadPx,
                                durationMs = dur,
                            )
                            latestOnTapSeek(tapTargetMs)
                        }
                        return@awaitEachGesture
                    }
                    var currentFraction = seekBarRelativeDragFraction(originFraction, initialDeltaX, trackWidth)
                    var targetMs = (currentFraction * dur).roundToLong().coerceIn(0L, dur)
                    dragging = true
                    var committed = false
                    try {
                        latestOnScrub(targetMs)
                        val finished = horizontalDrag(dragStart.id) { change ->
                            val dx = change.positionChange().x
                            if (dx != 0f) {
                                change.consume()
                                currentFraction = seekBarRelativeDragFraction(currentFraction, dx, trackWidth)
                                targetMs = (currentFraction * dur).roundToLong().coerceIn(0L, dur)
                                latestOnScrub(targetMs)
                            }
                        }
                        if (finished) {
                            committed = true
                            latestOnScrubFinish(targetMs)
                        }
                    } finally {
                        dragging = false
                        if (!committed) latestOnScrubCancel()
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        PlayerProgress(
            progress = progress,
            buffered = buffered,
            accent = accent,
            modifier = Modifier.fillMaxSize(),
            showThumb = true,
            strokeDp = strokeDp,
            thumbRadiusDp = thumbDp,
            trackInsetDp = totalInsetDp,
            dragging = dragging,
            chapters = chapters,
            sponsorSegments = sponsorSegments,
            durationMs = durationMs,
        )
    }
}

/** 透明晶莹液态玻璃时间药丸：无条纹动效与亮边轮廓，全部画刷在 drawWithCache 内单次缓存以实现零每帧分配；支持同步展示当前章节名。 */
@Composable
internal fun LiquidGlassSeekPill(
    timeText: String,
    fullscreen: Boolean,
    modifier: Modifier = Modifier,
    chapterTitle: String? = null,
) {
    val hasChapter = !chapterTitle.isNullOrBlank()
    val horizontalPad = if (fullscreen) 14.dp else 10.dp
    val verticalPad = when {
        hasChapter && fullscreen -> 5.5.dp
        hasChapter -> 4.dp
        fullscreen -> 3.5.dp
        else -> 2.dp
    }
    val textSize = if (fullscreen) 14.sp else 11.sp
    val lineHeight = if (fullscreen) 16.sp else 13.sp
    val chapterTextSize = if (fullscreen) 12.sp else 10.5.sp
    val chapterLineHeight = if (fullscreen) 14.sp else 12.5.sp
    val shape = if (hasChapter) RoundedCornerShape(14.dp) else CircleShape

    Box(
        modifier = modifier
            .clip(shape)
            .drawWithCache {
                val radiusPx = if (hasChapter) 14.dp.toPx() else size.height / 2f
                val corner = CornerRadius(radiusPx, radiusPx)
                val edgeFeatherPx = (if (fullscreen) 1.6.dp else 1.25.dp).toPx()
                // 1. 透明晶莹底色（中部通透，靠近下缘柔和加深）
                val crystalBase = Brush.verticalGradient(
                    colorStops = arrayOf(
                        0.0f to Color(0xFF14181F).copy(alpha = 0.24f),
                        0.55f to Color(0xFF0C1016).copy(alpha = 0.30f),
                        1.0f to Color(0xFF05070A).copy(alpha = 0.44f),
                    ),
                )
                // 2. 顶部曲面液态玻璃折射光（水滴穹顶透润光效）
                val domeGlow = Brush.radialGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.28f),
                        Color(0xFFDCEEFF).copy(alpha = 0.11f),
                        Color.Transparent,
                    ),
                    center = Offset(size.width * 0.5f, size.height * 0.04f),
                    radius = (size.width * 0.62f).coerceAtLeast(1f),
                )
                // 3. 上半段液面轻柔反光
                val meniscusSheen = Brush.verticalGradient(
                    colorStops = arrayOf(
                        0.0f to Color.White.copy(alpha = 0.16f),
                        0.44f to Color.White.copy(alpha = 0.03f),
                        1.0f to Color.Transparent,
                    ),
                )
                // 4. 下缘内部微弱焦散透光（营造曲面透镜质感）
                val lowerCaustic = Brush.radialGradient(
                    colors = listOf(
                        Color(0xFFD2EBFF).copy(alpha = 0.12f),
                        Color.Transparent,
                    ),
                    center = Offset(size.width * 0.5f, size.height * 0.96f),
                    radius = (size.width * 0.52f).coerceAtLeast(1f),
                )
                // 5. 透明渐黑边沿（无亮白轮廓线，四边柔和暗透收边）
                val darkEdgeBrush = Brush.verticalGradient(
                    colorStops = arrayOf(
                        0.0f to Color.Black.copy(alpha = 0.14f),
                        0.45f to Color.Black.copy(alpha = 0.22f),
                        1.0f to Color.Black.copy(alpha = 0.38f),
                    ),
                )
                val edgeRectTopLeft = Offset(edgeFeatherPx / 2f, edgeFeatherPx / 2f)
                val edgeRectSize = Size(
                    (size.width - edgeFeatherPx).coerceAtLeast(0f),
                    (size.height - edgeFeatherPx).coerceAtLeast(0f),
                )
                val edgeStroke = Stroke(width = edgeFeatherPx)

                onDrawBehind {
                    drawRoundRect(brush = crystalBase, cornerRadius = corner)
                    drawRoundRect(brush = domeGlow, cornerRadius = corner)
                    drawRoundRect(brush = meniscusSheen, cornerRadius = corner)
                    drawRoundRect(brush = lowerCaustic, cornerRadius = corner)
                    drawRoundRect(
                        brush = darkEdgeBrush,
                        topLeft = edgeRectTopLeft,
                        size = edgeRectSize,
                        cornerRadius = corner,
                        style = edgeStroke,
                    )
                }
            }
            .padding(horizontal = horizontalPad, vertical = verticalPad),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            if (hasChapter) {
                Text(
                    text = chapterTitle.orEmpty(),
                    color = Color.White.copy(alpha = 0.92f),
                    fontWeight = FontWeight.Medium,
                    fontSize = chapterTextSize,
                    lineHeight = chapterLineHeight,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .widthIn(max = if (fullscreen) 240.dp else 180.dp)
                        .padding(bottom = 2.dp),
                    style = TextStyle(
                        platformStyle = PlatformTextStyle(includeFontPadding = false),
                        shadow = Shadow(
                            color = Color.Black.copy(alpha = 0.45f),
                            offset = Offset(0f, 1f),
                            blurRadius = 3f,
                        ),
                    ),
                )
            }
            Text(
                text = timeText,
                color = Color.White,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Medium,
                fontSize = textSize,
                lineHeight = lineHeight,
                maxLines = 1,
                style = TextStyle(
                    platformStyle = PlatformTextStyle(includeFontPadding = false),
                    shadow = Shadow(
                        color = Color.Black.copy(alpha = 0.45f),
                        offset = Offset(0f, 1f),
                        blurRadius = 3f,
                    ),
                ),
            )
        }
    }
}

@Composable
internal fun PlayerProgress(
    progress: Float,
    buffered: Float,
    accent: Color,
    modifier: Modifier,
    showThumb: Boolean = false,
    strokeDp: Dp = 3.dp,
    thumbRadiusDp: Dp = 5.dp,
    trackInsetDp: Dp = thumbRadiusDp,
    dragging: Boolean = false,
    chapters: List<VideoChapter> = emptyList(),
    sponsorSegments: List<SponsorSegment> = emptyList(),
    durationMs: Long = 0L,
) {
    val chapterMarkers = remember(chapters, durationMs) {
        computeChapterMarkerFractions(chapters, durationMs)
    }
    Canvas(modifier) {
        val trackInset = if (showThumb) trackInsetDp.toPx() else 0f
        val thumbRadius = if (showThumb) thumbRadiusDp.toPx() else 0f
        val start = Offset(trackInset, size.height / 2)
        val end = Offset(size.width - trackInset, size.height / 2)
        val trackWidth = (end.x - start.x).coerceAtLeast(0f)
        val strokeWidth = strokeDp.toPx().coerceAtMost(size.height)
        val progressEnd = start.copy(x = start.x + trackWidth * progress)
        drawLine(Color.White.copy(alpha = 0.2f), start, end, strokeWidth, StrokeCap.Round)
        drawLine(Color.White.copy(alpha = 0.4f), start, start.copy(x = start.x + trackWidth * buffered), strokeWidth, StrokeCap.Round)
        drawLine(accent, start, progressEnd, strokeWidth, StrokeCap.Round)
        if (sponsorSegments.isNotEmpty() && durationMs > 0L && trackWidth > 0f) {
            val centerY = size.height / 2f
            sponsorSegments.forEach { seg ->
                val segStartFrac = (seg.startMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                val segEndFrac = (seg.endMs.toFloat() / durationMs.toFloat()).coerceIn(segStartFrac, 1f)
                if (segEndFrac > segStartFrac) {
                    val segStartX = start.x + trackWidth * segStartFrac
                    val segEndX = (start.x + trackWidth * segEndFrac).coerceAtLeast(segStartX + 2.dp.toPx())
                    drawLine(
                        color = sponsorSegmentColor(seg.category),
                        start = Offset(segStartX, centerY),
                        end = Offset(segEndX.coerceAtMost(end.x), centerY),
                        strokeWidth = strokeWidth,
                        cap = StrokeCap.Butt,
                    )
                }
            }
        }
        if (chapterMarkers.isNotEmpty() && trackWidth > 0f) {
            val markerWidth = 1.6.dp.toPx()
            val halfH = (strokeWidth * 0.72f).coerceAtLeast(2.dp.toPx())
            val centerY = size.height / 2f
            val markerColor = Color.Black.copy(alpha = 0.78f)
            chapterMarkers.forEach { fraction ->
                val x = start.x + trackWidth * fraction
                drawLine(
                    color = markerColor,
                    start = Offset(x, centerY - halfH),
                    end = Offset(x, centerY + halfH),
                    strokeWidth = markerWidth,
                    cap = StrokeCap.Butt,
                )
            }
        }
        if (showThumb) {
            if (dragging) {
                drawCircle(Color.White.copy(alpha = 0.24f), thumbRadius * 1.45f, progressEnd)
            }
            drawCircle(accent, thumbRadius, progressEnd)
        }
    }
}

private fun sponsorSegmentColor(category: SponsorBlockCategory): Color = when (category) {
    SponsorBlockCategory.SPONSOR -> Color(0xFF22C55E).copy(alpha = 0.88f)
    SponsorBlockCategory.SELFPROMO -> Color(0xFFEAB308).copy(alpha = 0.88f)
    SponsorBlockCategory.INTRO, SponsorBlockCategory.OUTRO -> Color(0xFF06B6D4).copy(alpha = 0.86f)
    SponsorBlockCategory.INTERACTION -> Color(0xFFD946EF).copy(alpha = 0.86f)
    else -> Color(0xFF34D399).copy(alpha = 0.84f)
}
