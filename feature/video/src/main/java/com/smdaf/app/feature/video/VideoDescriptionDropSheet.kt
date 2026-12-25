package com.smdaf.app.feature.video

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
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
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId

internal val DESCRIPTION_TITLE_START_PADDING = 12.dp
internal val DESCRIPTION_TITLE_TOP_PADDING = VIDEO_DETAIL_HEADER_TOP_PADDING
internal val DESCRIPTION_TITLE_END_PADDING = 40.dp
internal val DESCRIPTION_AVATAR_SIZE = 30.dp
internal val DESCRIPTION_CLOSE_BUTTON_VISUAL_SIZE = 28.dp
internal val DESCRIPTION_CLOSE_BUTTON_TOUCH_SIZE = 36.dp
internal val DESCRIPTION_CLOSE_TOP_OFFSET = 4.dp
internal val DESCRIPTION_CLOSE_END_OFFSET = 4.dp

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
)

internal fun formatDescriptionDateParts(publishedAtEpochSeconds: Long): Pair<String, String>? {
    if (publishedAtEpochSeconds <= 0L) return null
    val zoned = Instant.ofEpochSecond(publishedAtEpochSeconds).atZone(ZoneId.systemDefault())
    return "${zoned.monthValue}月${zoned.dayOfMonth}日" to "${zoned.year}年"
}

/**
 * 顶部锚定下拉简介面板（Top-Anchored Drop-Down Sheet）的默认呈现模式：
 * 从视频画面底沿（原未展开标题位置）向下平滑展开，不遮挡视频画面；
 * 支持点击右上角轻玻璃关闭键、系统返回键或向上拖动收回。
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
) {
    val reveal = remember { Animatable(if (visible) 1f else 0f) }
    var dragOffsetPx by remember { mutableFloatStateOf(0f) }
    var dismissVelocityPx by remember { mutableFloatStateOf(0f) }
    var containerHeightPx by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val motion = LocalSmdafDesignTokens.current.motion
    val density = LocalDensity.current
    val dismissVelocityThresholdPx = with(density) { 950.dp.toPx() }
    val latestOnDismiss by rememberUpdatedState(onDismiss)

    LaunchedEffect(visible, motion) {
        dragOffsetPx = 0f
        if (visible) {
            dismissVelocityPx = 0f
            reveal.animateTo(
                targetValue = 1f,
                animationSpec = motion.sheetEnterSpring(),
            )
        } else {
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
        }
    }

    if (!visible && reveal.value <= 0.002f) return

    BackHandler(enabled = visible && enabledBackHandler) { latestOnDismiss() }

    val effectiveProgress = if (containerHeightPx > 0) {
        (reveal.value + dragOffsetPx / containerHeightPx.toFloat()).coerceIn(0f, 1f)
    } else {
        reveal.value.coerceIn(0f, 1f)
    }

    val settleUpwardDrag: (Float) -> Unit = { velocityY ->
        val pulledUp = -dragOffsetPx
        val threshold = (containerHeightPx * 0.16f).coerceAtLeast(with(density) { 56.dp.toPx() })
        if (pulledUp > threshold || velocityY < -dismissVelocityThresholdPx) {
            scope.launch {
                dismissVelocityPx = velocityY.coerceAtMost(0f)
                reveal.snapTo(effectiveProgress)
                dragOffsetPx = 0f
                latestOnDismiss()
            }
        } else {
            scope.launch {
                val start = dragOffsetPx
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
                    val prev = dragOffsetPx
                    dragOffsetPx = (dragOffsetPx + available.y).coerceAtMost(0f)
                    return Offset(0f, dragOffsetPx - prev)
                }
                return Offset.Zero
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && available.y < 0f && scrollState.value == scrollState.maxValue) {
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
    val slideOffsetPx = with(density) { 18.dp.toPx() }

    Box(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { containerHeightPx = it.height }
            .clipToBounds(),
    ) {
        val revealedFraction = effectiveProgress
        Box(
            modifier = Modifier
                .fillMaxSize()
                .layout { measurable, constraints ->
                    val placeable = measurable.measure(constraints)
                    val shownHeight = (placeable.height * revealedFraction).roundToInt().coerceIn(0, placeable.height)
                    layout(placeable.width, shownHeight) {
                        placeable.placeRelative(0, 0)
                    }
                }
                .clipToBounds()
                .background(sheetBg)
                .nestedScroll(nestedConnection)
                .draggable(
                    orientation = Orientation.Vertical,
                    state = rememberDraggableState { delta ->
                        if (delta < 0f || dragOffsetPx < 0f) {
                            dragOffsetPx = (dragOffsetPx + delta).coerceAtMost(0f)
                        }
                    },
                    onDragStopped = { velocity ->
                        if (dragOffsetPx < 0f) settleUpwardDrag(velocity)
                    },
                ),
        ) {
            VideoDescriptionPanelContent(
                data = data,
                scrollState = scrollState,
                onOpenAuthor = onOpenAuthor,
                onSeekToTimestamp = onSeekToTimestamp,
                onOpenUrl = onOpenUrl,
                onDismiss = latestOnDismiss,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        alpha = (effectiveProgress / 0.35f).coerceIn(0f, 1f)
                        translationY = -slideOffsetPx * (1f - revealedFraction)
                    },
            )

            // 展开或收回过程中在底缘叠加轻柔阴影层次
            if (effectiveProgress in 0.01f..0.99f) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .height(14.dp)
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    Color.Transparent,
                                    Color.Black.copy(alpha = (if (isDark) 0.32f else 0.10f) * (1f - effectiveProgress)),
                                ),
                            ),
                        ),
                )
            }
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
 * - 右上角轻玻璃圆形 `×` 贴右上角放置，释放更多标题横向空间；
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
    slotMotion: VideoDescriptionSlotMotion = VideoDescriptionSlotMotion(),
    targetCallbacks: VideoDescriptionTargetCallbacks = VideoDescriptionTargetCallbacks(),
) {
    val context = LocalContext.current
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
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
            // 1. 完整多行标题：左上与折叠标题同原点，右侧仅避让紧凑右上角关闭键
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
                        .clip(RoundedCornerShape(18.dp))
                        .then(if (canOpenAuthor) Modifier.clickable(onClick = onOpenAuthor) else Modifier)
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
                            fontSize = 15.sp,
                            lineHeight = 20.sp,
                            fontWeight = FontWeight.Medium,
                            color = primaryText,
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
                            modifier = Modifier.graphicsLayer {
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
                if (data.description.isNotBlank()) {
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
                                )
                            }
                            Text(
                                text = annotatedDesc,
                                style = MaterialTheme.typography.bodyMedium.copy(
                                    fontSize = VIDEO_DETAIL_DESCRIPTION_FONT_SIZE,
                                    lineHeight = VIDEO_DETAIL_DESCRIPTION_LINE_HEIGHT,
                                ),
                                color = primaryText.copy(alpha = 0.90f),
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

        // 右上角轻玻璃关闭键（向右上收拢，为标题释放更宽横向阅读空间）
        val glassFill = if (isDark) Color.White.copy(alpha = 0.10f) else Color.Black.copy(alpha = 0.06f)
        val glassRim = if (isDark) Color.White.copy(alpha = 0.14f) else Color.Black.copy(alpha = 0.08f)
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = DESCRIPTION_CLOSE_TOP_OFFSET, end = DESCRIPTION_CLOSE_END_OFFSET)
                .size(DESCRIPTION_CLOSE_BUTTON_TOUCH_SIZE)
                .clip(CircleShape)
                .clickable(onClick = onDismiss)
                .graphicsLayer {
                    alpha = slotMotion.closeButtonAlpha
                    scaleX = slotMotion.closeButtonScale
                    scaleY = slotMotion.closeButtonScale
                },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(DESCRIPTION_CLOSE_BUTTON_VISUAL_SIZE)
                    .clip(CircleShape)
                    .background(glassFill)
                    .border(0.5.dp, glassRim, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = SmdafIcons.Close.withStrokeWidth(2.2f),
                    contentDescription = "关闭简介",
                    tint = primaryText.copy(alpha = 0.90f),
                    modifier = Modifier.size(14.5.dp),
                )
            }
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
            modifier = Modifier.size(13.5.dp),
        )
        Text(
            text = bvid,
            fontSize = 12.sp,
            lineHeight = 16.sp,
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
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text(
            text = value,
            fontSize = 18.sp,
            lineHeight = 22.sp,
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
        Text(
            text = label,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            color = secondaryColor,
            maxLines = 1,
            modifier = Modifier.graphicsLayer {
                alpha = labelAlpha
                translationY = labelTranslationYPx
            },
        )
    }
}
