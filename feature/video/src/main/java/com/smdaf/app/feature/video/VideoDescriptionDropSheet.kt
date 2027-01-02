package com.smdaf.app.feature.video

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import com.smdaf.app.ui.components.AuthorAvatar
import com.smdaf.app.ui.designsystem.LocalSmdafDesignTokens
import com.smdaf.app.ui.designsystem.SmdafIcons
import com.smdaf.app.ui.designsystem.withStrokeWidth
import com.smdaf.app.ui.formatViewCount
import com.smdaf.app.ui.theme.VideoDetailBackgroundDark
import com.smdaf.app.ui.theme.VideoDetailBackgroundLight
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.Year
import java.time.ZoneId

internal val DESCRIPTION_TITLE_START_PADDING = 12.dp
internal val DESCRIPTION_TITLE_TOP_PADDING = VIDEO_DETAIL_HEADER_TOP_PADDING
internal val DESCRIPTION_TITLE_END_PADDING = 40.dp
internal val DESCRIPTION_AVATAR_SIZE = 32.dp
internal val DESCRIPTION_CREATOR_NAME_FONT_SIZE = 17.sp
internal val DESCRIPTION_CREATOR_NAME_LINE_HEIGHT = 22.sp
internal val DESCRIPTION_STAT_VALUE_FONT_SIZE = 20.sp
internal val DESCRIPTION_STAT_VALUE_LINE_HEIGHT = 24.sp
internal val DESCRIPTION_STAT_LABEL_FONT_SIZE = 13.sp
internal val DESCRIPTION_STAT_LABEL_LINE_HEIGHT = 17.sp
internal val DESCRIPTION_STAT_VALUE_LABEL_SPACING = 1.5.dp
internal val DESCRIPTION_CLOSE_BUTTON_TOUCH_SIZE = 36.dp
internal val DESCRIPTION_CLOSE_TOP_OFFSET = 4.dp
internal val DESCRIPTION_CLOSE_END_OFFSET = 4.dp
internal val DROP_SHEET_MOTION_BOTTOM_CORNER = 16.dp
internal val DROP_SHEET_EDGE_SHADOW_HEIGHT = 22.dp
/** 折叠态首行标题底沿保护高度（12dp 顶距 + 26.5sp 行高 + 余量）：底缘圆角与投影仅在此高度以下渐显，避免扫过标题造成闪烁。 */
internal val DROP_SHEET_TITLE_CLEARANCE = 46.dp
internal val DROP_SHEET_EDGE_RAMP_SPAN = 52.dp

/** 计算顶部下拉面板当前从视频底沿向下延伸的可见高度（像素），严格满足 [0, containerHeightPx]。 */
internal fun computeDropSheetShownHeightPx(containerHeightPx: Int, progress: Float): Int {
    val safeHeight = containerHeightPx.coerceAtLeast(0)
    return (safeHeight * progress.coerceIn(0f, 1f)).roundToInt().coerceIn(0, safeHeight)
}

/**
 * 计算下拉面板延伸底缘圆角、高光线与投影的动态权重：
 * - 当延伸底缘尚未越过首行标题保护区（`clipBottomPx <= titleClearancePx`）时恒为 `0f`，避免阴影或底边线扫过标题引发闪烁；
 * - 越过标题区后在 `[titleClearancePx, titleClearancePx + rampSpanPx]` 内平滑渐显，临近满屏落位（`progress >= 0.90f`）时自然归零。
 */
internal fun computeDropSheetEdgeWeight(
    clipBottomPx: Float,
    progress: Float,
    titleClearancePx: Float,
    rampSpanPx: Float,
): Float {
    val p = progress.coerceIn(0f, 1f)
    val safeClearance = titleClearancePx.coerceAtLeast(0f)
    val safeRamp = rampSpanPx.coerceAtLeast(1f)
    val enter = ((clipBottomPx - safeClearance) / safeRamp).coerceIn(0f, 1f)
    val settle = 1f - intervalProgress(p, 0.90f, 1f)
    return (enter * settle).coerceIn(0f, 1f)
}

internal data class VideoDescriptionDisplayData(
    val bvid: String,
    val title: String,
    val creatorName: String,
    val creatorId: Long,
    val creatorAvatar: String,
    val hasMultiStaff: Boolean,
    val blockedAuthorMid: Long?,
    val likeCount: Long,
    val viewCount: Long,
    val publishedAtEpochSeconds: Long,
    val description: String,
    val durationSeconds: Long,
    val tags: List<String> = emptyList(),
)

/**
 * 格式化简介三列统计中的发布日期：
 * - 今年发布的视频：大字展示「M月d日」，下方展示「YYYY年」；
 * - 非今年发布的视频（如 2025）：大字展示年份「YYYY」，下方展示「M月d日」。
 */
internal fun formatDescriptionDateParts(
    publishedAtEpochSeconds: Long,
    zoneId: ZoneId = ZoneId.systemDefault(),
    currentYear: Int = Year.now(zoneId).value,
): Pair<String, String>? {
    if (publishedAtEpochSeconds <= 0L) return null
    val zoned = Instant.ofEpochSecond(publishedAtEpochSeconds).atZone(zoneId)
    val monthDay = "${zoned.monthValue}月${zoned.dayOfMonth}日"
    return if (zoned.year == currentYear) {
        monthDay to "${zoned.year}年"
    } else {
        "${zoned.year}" to monthDay
    }
}

/**
 * 顶部锚定下拉简介面板（Top-Anchored DropSheet）：
 * - 锚定于视频画面底沿（`y = 0`），展开时从上往下直接向下延伸铺展，收回时向上缩回视频底沿；
 * - 全程保持实色不透明（`alpha = 1f`，无淡入淡出消失效果），且内容原位锚定（零纵向偏移），保证展开与收回时首行标题与外层未展开标题严格重合、零上下跳动与闪烁；
 * - 使用 GPU `clipPath` 按当前进度精确裁切可见区域，运动过程中零子项重排、零重组；
 * - 支持右上角关闭叉叉键、系统返回键或向上拖动/轻甩即时收回。
 */
@Composable
internal fun VideoDescriptionDropSheet(
    visible: Boolean,
    data: VideoDescriptionDisplayData,
    enabledBackHandler: Boolean,
    onOpenAuthor: () -> Unit,
    onSeekToTimestamp: (Long) -> Unit,
    onOpenUrl: (String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenTag: (String) -> Unit = {},
) {
    var mounted by remember { mutableStateOf(visible) }
    if (visible && !mounted) {
        mounted = true
    }

    val reveal = remember { Animatable(if (visible) 1f else 0f) }
    var dragOffsetPx by remember { mutableFloatStateOf(0f) }
    var dismissVelocityPx by remember { mutableFloatStateOf(0f) }
    var containerHeightPx by remember { mutableIntStateOf(0) }
    var settleJob by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()
    val motion = LocalSmdafDesignTokens.current.motion
    val density = LocalDensity.current
    val dismissVelocityThresholdPx = with(density) { 950.dp.toPx() }
    val titleClearancePx = with(density) { DROP_SHEET_TITLE_CLEARANCE.toPx() }
    val edgeRampSpanPx = with(density) { DROP_SHEET_EDGE_RAMP_SPAN.toPx() }
    val maxCornerPx = with(density) { DROP_SHEET_MOTION_BOTTOM_CORNER.toPx() }
    val edgeShadowHeightPx = with(density) { DROP_SHEET_EDGE_SHADOW_HEIGHT.toPx() }
    val rimStrokeWidthPx = with(density) { 0.75.dp.toPx() }
    val latestOnDismiss by rememberUpdatedState(onDismiss)

    val readEffectiveProgress: () -> Float = {
        val h = containerHeightPx
        if (h > 0) {
            (reveal.value + dragOffsetPx / h.toFloat()).coerceIn(0f, 1f)
        } else {
            reveal.value.coerceIn(0f, 1f)
        }
    }

    LaunchedEffect(visible, motion) {
        settleJob?.cancel()
        settleJob = null
        dragOffsetPx = 0f
        if (visible) {
            mounted = true
            dismissVelocityPx = 0f
            reveal.animateTo(
                targetValue = 1f,
                animationSpec = motion.sheetEnterSpring(),
            )
        } else if (mounted) {
            val initialRevealVelocity = if (containerHeightPx > 0 && dismissVelocityPx < 0f) {
                (dismissVelocityPx / containerHeightPx.toFloat()).coerceIn(-12f, 0f)
            } else {
                0f
            }
            dismissVelocityPx = 0f
            reveal.animateTo(
                targetValue = 0f,
                animationSpec = motion.sheetExitSpring(),
                initialVelocity = initialRevealVelocity,
            )
            mounted = false
        } else {
            reveal.snapTo(0f)
        }
    }

    if (!mounted) return

    BackHandler(enabled = visible && enabledBackHandler) { latestOnDismiss() }

    val settleUpwardDrag: (Float) -> Unit = { velocityY ->
        val pulledUp = -dragOffsetPx
        val threshold = (containerHeightPx * 0.16f).coerceAtLeast(with(density) { 56.dp.toPx() })
        settleJob?.cancel()
        if (pulledUp > threshold || velocityY < -dismissVelocityThresholdPx) {
            val snappedProgress = readEffectiveProgress()
            settleJob = scope.launch {
                dismissVelocityPx = velocityY.coerceAtMost(0f)
                reveal.snapTo(snappedProgress)
                dragOffsetPx = 0f
                latestOnDismiss()
            }
        } else {
            val start = dragOffsetPx
            settleJob = scope.launch {
                val anim = Animatable(start)
                anim.animateTo(
                    targetValue = 0f,
                    animationSpec = motion.spatialSpring(visibilityThreshold = 0.5f),
                ) {
                    dragOffsetPx = value
                }
            }
        }
    }

    val scrollState = rememberScrollState()
    val nestedConnection = remember(scrollState) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (available.y > 0f && dragOffsetPx < 0f) {
                    settleJob?.cancel()
                    val prev = dragOffsetPx
                    dragOffsetPx = (dragOffsetPx + available.y).coerceAtMost(0f)
                    return Offset(0f, dragOffsetPx - prev)
                }
                return Offset.Zero
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && available.y < 0f && scrollState.value == scrollState.maxValue) {
                    settleJob?.cancel()
                    val prev = dragOffsetPx
                    dragOffsetPx = (dragOffsetPx + available.y).coerceAtMost(0f)
                    return Offset(0f, dragOffsetPx - prev)
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (dragOffsetPx >= 0f) return Velocity.Zero
                settleUpwardDrag(available.y)
                return available
            }
        }
    }

    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val sheetBg = if (isDark) VideoDetailBackgroundDark else VideoDetailBackgroundLight
    val sheetPath = remember { Path() }
    val bottomRimPath = remember { Path() }

    Box(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { containerHeightPx = it.height }
            .clipToBounds(),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawWithContent {
                    val progress = readEffectiveProgress()
                    if (progress >= 0.999f) {
                        drawContent()
                        return@drawWithContent
                    }
                    val clipBottom = (size.height * progress).coerceIn(0f, size.height)
                    if (clipBottom <= 0.5f) return@drawWithContent

                    val edgeWeight = computeDropSheetEdgeWeight(
                        clipBottomPx = clipBottom,
                        progress = progress,
                        titleClearancePx = titleClearancePx,
                        rampSpanPx = edgeRampSpanPx,
                    )
                    val corner = (maxCornerPx * edgeWeight).coerceAtMost(minOf(clipBottom * 0.5f, size.width * 0.5f))

                    // 1. 延伸底缘正下方的柔和投影（绘制在裁切区之外下方，随面板下沿 1:1 向下延伸/向上收回）
                    if (edgeWeight > 0.005f && clipBottom < size.height) {
                        val shadowAlpha = (if (isDark) 0.50f else 0.18f) * edgeWeight
                        val shadowTop = (clipBottom - corner * 0.65f).coerceAtLeast(0f)
                        drawRect(
                            brush = Brush.verticalGradient(
                                colors = listOf(
                                    Color.Black.copy(alpha = shadowAlpha),
                                    Color.Transparent,
                                ),
                                startY = shadowTop,
                                endY = shadowTop + edgeShadowHeightPx,
                            ),
                            topLeft = Offset(0f, shadowTop),
                            size = Size(size.width, edgeShadowHeightPx),
                        )
                    }

                    // 2. 顶部锚定实体区域 [0 .. clipBottom] GPU 裁切，背景与全部内容全程 alpha = 1f 实色延伸
                    sheetPath.rewind()
                    sheetPath.addRoundRect(
                        RoundRect(
                            left = 0f,
                            top = 0f,
                            right = size.width,
                            bottom = clipBottom,
                            topLeftCornerRadius = CornerRadius.Zero,
                            topRightCornerRadius = CornerRadius.Zero,
                            bottomLeftCornerRadius = CornerRadius(corner, corner),
                            bottomRightCornerRadius = CornerRadius(corner, corner),
                        ),
                    )
                    clipPath(sheetPath) {
                        this@drawWithContent.drawContent()

                        // 3. 延伸底缘内侧极细微高光线，仅勾勒底边与底圆角，落位后自然归零
                        if (edgeWeight > 0.005f) {
                            val rimColor = if (isDark) {
                                Color.White.copy(alpha = 0.14f * edgeWeight)
                            } else {
                                Color.Black.copy(alpha = 0.10f * edgeWeight)
                            }
                            val halfStroke = rimStrokeWidthPx * 0.5f
                            val rimBottom = (clipBottom - halfStroke).coerceAtLeast(0f)
                            val rimRadius = (corner - halfStroke).coerceAtLeast(0f)
                            if (rimRadius > 0.5f) {
                                bottomRimPath.rewind()
                                bottomRimPath.moveTo(halfStroke, rimBottom - rimRadius)
                                bottomRimPath.arcTo(
                                    rect = Rect(
                                        left = halfStroke,
                                        top = rimBottom - rimRadius * 2f,
                                        right = halfStroke + rimRadius * 2f,
                                        bottom = rimBottom,
                                    ),
                                    startAngleDegrees = 180f,
                                    sweepAngleDegrees = -90f,
                                    forceMoveTo = false,
                                )
                                bottomRimPath.lineTo(size.width - halfStroke - rimRadius, rimBottom)
                                bottomRimPath.arcTo(
                                    rect = Rect(
                                        left = size.width - halfStroke - rimRadius * 2f,
                                        top = rimBottom - rimRadius * 2f,
                                        right = size.width - halfStroke,
                                        bottom = rimBottom,
                                    ),
                                    startAngleDegrees = 90f,
                                    sweepAngleDegrees = -90f,
                                    forceMoveTo = false,
                                )
                                drawPath(
                                    path = bottomRimPath,
                                    color = rimColor,
                                    style = Stroke(width = rimStrokeWidthPx),
                                )
                            } else {
                                drawLine(
                                    color = rimColor,
                                    start = Offset(0f, rimBottom),
                                    end = Offset(size.width, rimBottom),
                                    strokeWidth = rimStrokeWidthPx,
                                )
                            }
                        }
                    }
                }
                .background(sheetBg)
                .then(
                    if (visible) {
                        Modifier
                            .pointerInput(Unit) { detectTapGestures { } }
                            .nestedScroll(nestedConnection)
                            .draggable(
                                orientation = Orientation.Vertical,
                                state = rememberDraggableState { delta ->
                                    if (delta < 0f || dragOffsetPx < 0f) {
                                        settleJob?.cancel()
                                        dragOffsetPx = (dragOffsetPx + delta).coerceAtMost(0f)
                                    }
                                },
                                onDragStopped = { velocity ->
                                    if (dragOffsetPx < 0f) settleUpwardDrag(velocity)
                                },
                            )
                    } else {
                        Modifier
                    },
                ),
        ) {
            VideoDescriptionPanelContent(
                data = data,
                scrollState = scrollState,
                onOpenAuthor = onOpenAuthor,
                onSeekToTimestamp = onSeekToTimestamp,
                onOpenUrl = onOpenUrl,
                onOpenTag = onOpenTag,
                onDismiss = latestOnDismiss,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/**
 * 供「动效简介展开」模块复用的各槽位显隐与定位钩子；
 * 默认全为 1f、无位移，保证关闭/开启开关的最终静止画面完全一致。
 */
internal data class VideoDescriptionSlotMotion(
    val titleAlpha: Float = 1f,
    val avatarAlpha: Float = 1f,
    val creatorNameAlpha: Float = 1f,
    val likeStatAlpha: Float = 1f,
    val likeStatTranslationYPx: Float = 0f,
    val likeStatScale: Float = 1f,
    val viewsValueAlpha: Float = 1f,
    val viewsLabelAlpha: Float = 1f,
    val viewsLabelTranslationYPx: Float = 0f,
    val dateValueAlpha: Float = 1f,
    val dateLabelAlpha: Float = 1f,
    val dateLabelTranslationYPx: Float = 0f,
    val descriptionCardAlpha: Float = 1f,
    val descriptionCardTranslationYPx: Float = 0f,
    val descriptionCardScale: Float = 1f,
    val closeButtonAlpha: Float = 1f,
    val closeButtonScale: Float = 1f,
)

internal data class VideoDescriptionTargetCallbacks(
    val onTitleBounds: (Rect) -> Unit = {},
    val onAvatarBounds: (Rect) -> Unit = {},
    val onCreatorNameBounds: (Rect) -> Unit = {},
    val onViewsValueBounds: (Rect) -> Unit = {},
    val onDateValueBounds: (Rect) -> Unit = {},
)

/**
 * 简介详情统一内容主体（默认下拉面板与动效展开最终态共用同一份布局，确保终态像素级一致）：
 * - 右上角无外圈圆环的纯叉叉 `×` 贴右上角放置，释放更多标题横向空间；
 * - 标题左上角与折叠态标题严格对齐（12dp, 12dp）；
 * - 无简介内容时不展示任何说明占位文字，仅保留简洁 BV 号复制胶囊。
 */
@Composable
internal fun VideoDescriptionPanelContent(
    data: VideoDescriptionDisplayData,
    scrollState: androidx.compose.foundation.ScrollState,
    onOpenAuthor: () -> Unit,
    onSeekToTimestamp: (Long) -> Unit,
    onOpenUrl: (String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenTag: (String) -> Unit = {},
    slotMotion: VideoDescriptionSlotMotion = VideoDescriptionSlotMotion(),
    targetCallbacks: VideoDescriptionTargetCallbacks = VideoDescriptionTargetCallbacks(),
) {
    val context = LocalContext.current
    val titleColor = videoDetailTitleColor()
    val primaryText = videoDetailPrimaryContentColor()
    val secondaryText = videoDetailSecondaryContentColor()
    val cardBg = videoDetailPageCardColor()
    val cardBorder = videoDetailCardBorderColor()
    val dividerColor = videoDetailDividerColor()
    val timestampColor = MaterialTheme.colorScheme.primary
    val urlLinkColor = videoDetailLinkBlueColor()
    val latestOnSeek by rememberUpdatedState(onSeekToTimestamp)
    val latestOnOpenUrl by rememberUpdatedState(onOpenUrl)
    val latestOnOpenTag by rememberUpdatedState(onOpenTag)
    val normalizedTags = remember(data.tags) { normalizeVideoDescriptionTags(data.tags) }
    val canOpenAuthor = data.hasMultiStaff || (data.creatorId > 0L && data.creatorId != data.blockedAuthorMid)
    val dateParts = remember(data.publishedAtEpochSeconds) {
        formatDescriptionDateParts(data.publishedAtEpochSeconds)
    }

    Box(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scrollState)
                .padding(bottom = 32.dp),
        ) {
            // 1. 完整多行标题：左上与折叠标题同原点，右侧仅避让紧凑右上角关闭键；点击标题与叉叉键同样收起简介，且无触控高亮
            val styledTitle = remember(data.title) { buildVideoDetailTitleAnnotatedString(data.title) }
            Text(
                text = styledTitle,
                style = MaterialTheme.typography.titleLarge.copy(
                    fontSize = VIDEO_DETAIL_TITLE_FONT_SIZE,
                    lineHeight = VIDEO_DETAIL_TITLE_LINE_HEIGHT,
                    fontWeight = VIDEO_DETAIL_TITLE_FONT_WEIGHT,
                    letterSpacing = VIDEO_DETAIL_TITLE_LETTER_SPACING,
                ),
                color = titleColor,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = DESCRIPTION_TITLE_START_PADDING,
                        end = DESCRIPTION_TITLE_END_PADDING,
                        top = DESCRIPTION_TITLE_TOP_PADDING,
                    )
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onDismiss,
                    )
                    .onGloballyPositioned { coords ->
                        if (coords.isAttached) targetCallbacks.onTitleBounds(coords.boundsInRoot())
                    }
                    .graphicsLayer { alpha = slotMotion.titleAlpha },
            )

            // 2. UP 主头像与昵称行
            if (data.creatorName.isNotBlank() || data.creatorAvatar.isNotBlank()) {
                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier
                        .padding(horizontal = 12.dp)
                        .then(
                            if (canOpenAuthor) {
                                Modifier.clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                    onClick = onOpenAuthor,
                                )
                            } else {
                                Modifier
                            },
                        )
                        .padding(vertical = 2.dp, horizontal = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .onGloballyPositioned { coords ->
                                if (coords.isAttached) targetCallbacks.onAvatarBounds(coords.boundsInRoot())
                            }
                            .graphicsLayer { alpha = slotMotion.avatarAlpha },
                    ) {
                        AuthorAvatar(avatarUrl = data.creatorAvatar, size = DESCRIPTION_AVATAR_SIZE)
                    }
                    if (data.creatorName.isNotBlank()) {
                        Text(
                            text = data.creatorName,
                            fontSize = DESCRIPTION_CREATOR_NAME_FONT_SIZE,
                            lineHeight = DESCRIPTION_CREATOR_NAME_LINE_HEIGHT,
                            fontWeight = FontWeight.Medium,
                            color = titleColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .onGloballyPositioned { coords ->
                                    if (coords.isAttached) targetCallbacks.onCreatorNameBounds(coords.boundsInRoot())
                                }
                                .graphicsLayer { alpha = slotMotion.creatorNameAlpha },
                        )
                    }
                }
            }

            // 3. 赞 / 观看次数 / 发布日期三列统计
            if (data.likeCount > 0L || data.viewCount > 0L || dateParts != null) {
                Spacer(Modifier.height(18.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (data.likeCount > 0L) {
                        DescriptionStatColumn(
                            value = formatViewCount(data.likeCount),
                            label = "赞",
                            primaryColor = titleColor,
                            secondaryColor = secondaryText,
                            valueAlpha = slotMotion.likeStatAlpha,
                            labelAlpha = slotMotion.likeStatAlpha,
                            modifier = Modifier
                                .weight(1f)
                                .graphicsLayer {
                                    translationY = slotMotion.likeStatTranslationYPx
                                    scaleX = slotMotion.likeStatScale
                                    scaleY = slotMotion.likeStatScale
                                },
                        )
                    }
                    if (data.viewCount > 0L) {
                        DescriptionStatColumn(
                            value = formatViewCount(data.viewCount),
                            label = "观看次数",
                            primaryColor = titleColor,
                            secondaryColor = secondaryText,
                            valueAlpha = slotMotion.viewsValueAlpha,
                            labelAlpha = slotMotion.viewsLabelAlpha,
                            labelTranslationYPx = slotMotion.viewsLabelTranslationYPx,
                            onValueBounds = targetCallbacks.onViewsValueBounds,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (dateParts != null) {
                        DescriptionStatColumn(
                            value = dateParts.first,
                            label = dateParts.second,
                            primaryColor = titleColor,
                            secondaryColor = secondaryText,
                            valueAlpha = slotMotion.dateValueAlpha,
                            labelAlpha = slotMotion.dateLabelAlpha,
                            labelTranslationYPx = slotMotion.dateLabelTranslationYPx,
                            onValueBounds = targetCallbacks.onDateValueBounds,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            // 4. 简介正文卡与 BV 号（无简介时绝不显示任何说明文字，保持干净留白 + 轻巧 BV 复制胶囊）
            Spacer(Modifier.height(16.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp)
                    .graphicsLayer {
                        alpha = slotMotion.descriptionCardAlpha
                        translationY = slotMotion.descriptionCardTranslationYPx
                        scaleX = slotMotion.descriptionCardScale
                        scaleY = slotMotion.descriptionCardScale
                    },
            ) {
                val copyBvid = {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    clipboard?.setPrimaryClip(ClipData.newPlainText("BV号", data.bvid))
                    Toast.makeText(context, "已复制 ${data.bvid}", Toast.LENGTH_SHORT).show()
                }
                if (data.description.isNotBlank() || normalizedTags.isNotEmpty()) {
                    Surface(
                        color = cardBg,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(0.5.dp, cardBorder),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            val annotatedDesc = remember(
                                data.description,
                                normalizedTags,
                                data.durationSeconds,
                                timestampColor,
                                urlLinkColor,
                            ) {
                                buildDescriptionAnnotatedString(
                                    description = data.description,
                                    durationSeconds = data.durationSeconds,
                                    timestampLinkColor = timestampColor,
                                    urlLinkColor = urlLinkColor,
                                    onSeekToTimestamp = { targetMs -> latestOnSeek(targetMs) },
                                    onOpenUrl = { url -> latestOnOpenUrl(url) },
                                    tags = normalizedTags,
                                    onOpenTag = { tag -> latestOnOpenTag(tag) },
                                )
                            }
                            Text(
                                text = annotatedDesc,
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontSize = VIDEO_DETAIL_DESCRIPTION_FONT_SIZE,
                                    lineHeight = VIDEO_DETAIL_DESCRIPTION_LINE_HEIGHT,
                                ),
                                color = primaryText,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            HorizontalDivider(thickness = 0.5.dp, color = dividerColor)
                            BvidCopyRow(
                                bvid = data.bvid,
                                tint = secondaryText,
                                onClick = copyBvid,
                            )
                        }
                    }
                } else {
                    Surface(
                        color = cardBg,
                        shape = CircleShape,
                        border = BorderStroke(0.5.dp, cardBorder),
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable(onClick = copyBvid),
                    ) {
                        Box(modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)) {
                            BvidCopyRow(
                                bvid = data.bvid,
                                tint = secondaryText,
                                onClick = null,
                            )
                        }
                    }
                }
            }
        }

        // 右上角关闭叉叉（仅保留叉叉图标，无外圈圆环，释放标题横向空间）
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = DESCRIPTION_CLOSE_TOP_OFFSET, end = DESCRIPTION_CLOSE_END_OFFSET)
                .size(DESCRIPTION_CLOSE_BUTTON_TOUCH_SIZE)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    role = Role.Button,
                    onClick = onDismiss,
                )
                .graphicsLayer {
                    alpha = slotMotion.closeButtonAlpha
                    scaleX = slotMotion.closeButtonScale
                    scaleY = slotMotion.closeButtonScale
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = SmdafIcons.Close.withStrokeWidth(VIDEO_DETAIL_ICON_STROKE),
                contentDescription = "关闭简介",
                tint = titleColor,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun BvidCopyRow(
    bvid: String,
    tint: Color,
    onClick: (() -> Unit)?,
) {
    Row(
        modifier = Modifier
            .then(
                if (onClick != null) {
                    Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onClick)
                        .padding(vertical = 2.dp)
                } else {
                    Modifier
                },
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            imageVector = SmdafIcons.Copy,
            contentDescription = "复制 BV 号",
            tint = tint,
            modifier = Modifier.size(14.5.dp),
        )
        Text(
            text = bvid,
            fontSize = 13.sp,
            lineHeight = 17.sp,
            letterSpacing = 0.2.sp,
            color = tint,
        )
    }
}

@Composable
private fun DescriptionStatColumn(
    value: String,
    label: String,
    primaryColor: Color,
    secondaryColor: Color,
    modifier: Modifier = Modifier,
    valueAlpha: Float = 1f,
    labelAlpha: Float = 1f,
    labelTranslationYPx: Float = 0f,
    onValueBounds: ((Rect) -> Unit)? = null,
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(DESCRIPTION_STAT_VALUE_LABEL_SPACING),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = value,
                fontSize = DESCRIPTION_STAT_VALUE_FONT_SIZE,
                lineHeight = DESCRIPTION_STAT_VALUE_LINE_HEIGHT,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.2).sp,
                color = primaryColor,
                maxLines = 1,
                modifier = Modifier
                    .then(
                        if (onValueBounds != null) {
                            Modifier.onGloballyPositioned { coords ->
                                if (coords.isAttached) onValueBounds(coords.boundsInRoot())
                            }
                        } else {
                            Modifier
                        },
                    )
                    .graphicsLayer { alpha = valueAlpha },
            )
        }
        Text(
            text = label,
            fontSize = DESCRIPTION_STAT_LABEL_FONT_SIZE,
            lineHeight = DESCRIPTION_STAT_LABEL_LINE_HEIGHT,
            color = secondaryColor,
            maxLines = 1,
            modifier = Modifier.graphicsLayer {
                alpha = labelAlpha
                translationY = labelTranslationYPx
            },
        )
    }
}
