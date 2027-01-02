package com.smdaf.app.feature.video

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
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
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import com.smdaf.app.ui.components.AuthorAvatar
import com.smdaf.app.ui.components.FadingTitle
import com.smdaf.app.ui.designsystem.LocalSmdafDesignTokens
import com.smdaf.app.ui.formatViewCount
import com.smdaf.app.ui.relativePublishedTime
import com.smdaf.app.ui.theme.VideoDetailBackgroundDark
import com.smdaf.app.ui.theme.VideoDetailBackgroundLight
import kotlinx.coroutines.launch

/**
 * 简介动效展开的锚点坐标采集器（独立于主业务逻辑）：
 * 采集折叠态与展开态关键元素在根窗口中的真实边界，再统一换算到详情区局部坐标系，
 * 保证不同屏幕宽度、DPI 与字号下的弧线形变精准落位、零跳动。
 */
@Stable
internal class VideoDetailMorphAnchors {
    var detailOriginInRoot by mutableStateOf(Offset.Zero)
    var collapsedTitleRect by mutableStateOf<Rect?>(null)
    var collapsedAvatarRect by mutableStateOf<Rect?>(null)
    var collapsedCreatorNameRect by mutableStateOf<Rect?>(null)
    var collapsedViewsRect by mutableStateOf<Rect?>(null)
    var collapsedTimeRect by mutableStateOf<Rect?>(null)

    var expandedTitleRect by mutableStateOf<Rect?>(null)
    var expandedAvatarRect by mutableStateOf<Rect?>(null)
    var expandedCreatorNameRect by mutableStateOf<Rect?>(null)
    var expandedViewsValueRect by mutableStateOf<Rect?>(null)
    var expandedDateValueRect by mutableStateOf<Rect?>(null)

    fun toLocal(rootRect: Rect?): Rect? = rootRect?.translate(-detailOriginInRoot)
}

/** 二次贝塞尔非线性弧线插值：控制点为起终点中点叠加 `(arcLiftX, arcLiftY)`，t=0 精准命中起点，t=1 精准命中终点。 */
internal fun evaluateQuadraticBezier(
    start: Offset,
    target: Offset,
    arcLiftX: Float,
    arcLiftY: Float,
    t: Float,
): Offset {
    val u = t.coerceIn(0f, 1f)
    val inv = 1f - u
    val control = Offset(
        x = (start.x + target.x) * 0.5f + arcLiftX,
        y = (start.y + target.y) * 0.5f + arcLiftY,
    )
    return Offset(
        x = inv * inv * start.x + 2f * inv * u * control.x + u * u * target.x,
        y = inv * inv * start.y + 2f * inv * u * control.y + u * u * target.y,
    )
}

/** 将全局进度 `[0, 1]` 映射到子区间 `[start, end]` 并输出归一化进度 `[0, 1]`。 */
internal fun intervalProgress(progress: Float, start: Float, end: Float): Float {
    if (end <= start) return if (progress >= end) 1f else 0f
    return ((progress - start) / (end - start)).coerceIn(0f, 1f)
}

internal fun easeOutCubic(t: Float): Float {
    val u = 1f - t.coerceIn(0f, 1f)
    return 1f - u * u * u
}

internal fun easeInOutCubic(t: Float): Float {
    val u = t.coerceIn(0f, 1f)
    return if (u < 0.5f) {
        4f * u * u * u
    } else {
        val k = -2f * u + 2f
        1f - (k * k * k) / 2f
    }
}

/** 底部合集/相关推荐横幅被展开简介顺势「顶」出底部的非线性位移计算。 */
internal fun computeBannerPushTranslationY(progress: Float, containerHeightPx: Float): Float {
    val safeHeight = containerHeightPx.coerceAtLeast(0f)
    return safeHeight * 0.72f * easeInOutCubic(progress.coerceIn(0f, 1f))
}

/** 底部横幅在被顶出过程中的平滑淡出透明度。 */
internal fun computeBannerPushAlpha(progress: Float): Float =
    1f - intervalProgress(progress, 0.06f, 0.62f)

/** 折叠态互动按键行与「更多」文案在展开初段快速退让的透明度与缩放。 */
internal fun computeCollapsedChromeAlpha(progress: Float): Float =
    1f - intervalProgress(progress, 0.0f, 0.32f)

/** 根据起止尺寸计算图形层缩放比例（t=0 时精准还原源尺寸，t=1 时精准还原目标尺寸 1f）。 */
internal fun computeHeroScale(startSizePx: Float, targetSizePx: Float, t: Float): Float {
    if (startSizePx <= 0f || targetSizePx <= 0f) return 1f
    val initialScale = (startSizePx / targetSizePx).coerceIn(0.4f, 2.5f)
    return lerp(initialScale, 1f, t.coerceIn(0f, 1f))
}

/**
 * 独立「动效简介展开」模块（Fluid Shared-Element Morph Overlay）：
 * - 当设置中开启「动效简介展开」后启用，未开启时零介入；
 * - 标题原位呼吸式向下展开，UP 头像、UP 名、观看次数、发布时间沿非线性二次贝塞尔弧线灵动飞入目标位；
 * - 底部合集/相关推荐横幅通过 `onProgressChanged` 同步被「顶」到底部淡出；
 * - 静止终态复用 [VideoDescriptionPanelContent]，与默认下拉面板完全一致，并支持向上拖动实时反向回弹。
 */
@Composable
internal fun VideoDescriptionMorphOverlay(
    visible: Boolean,
    data: VideoDescriptionDisplayData,
    anchors: VideoDetailMorphAnchors,
    enabledBackHandler: Boolean,
    onProgressChanged: (Float) -> Unit,
    onOpenAuthor: () -> Unit,
    onSeekToTimestamp: (Long) -> Unit,
    onOpenUrl: (String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenTag: (String) -> Unit = {},
) {
    val morph = remember { Animatable(if (visible) 1f else 0f) }
    var containerHeightPx by remember { mutableIntStateOf(0) }
    var dismissVelocityPx by remember { mutableFloatStateOf(0f) }
    val scope = rememberCoroutineScope()
    val motion = LocalSmdafDesignTokens.current.motion
    val density = LocalDensity.current
    val dismissVelocityThresholdPx = with(density) { 900.dp.toPx() }
    val dragDistancePx = (containerHeightPx * 0.42f).coerceAtLeast(with(density) { 180.dp.toPx() })
    val latestOnDismiss by rememberUpdatedState(onDismiss)
    val latestOnProgress by rememberUpdatedState(onProgressChanged)

    LaunchedEffect(visible, motion) {
        if (visible) {
            dismissVelocityPx = 0f
            morph.animateTo(
                targetValue = 1f,
                animationSpec = motion.sheetEnterSpring(),
            )
        } else {
            val initialMorphVelocity = if (dismissVelocityPx < 0f) {
                (dismissVelocityPx / dragDistancePx).coerceIn(-12f, 0f)
            } else {
                0f
            }
            dismissVelocityPx = 0f
            morph.animateTo(
                targetValue = 0f,
                animationSpec = motion.sheetExitSpring(),
                initialVelocity = initialMorphVelocity,
            )
        }
    }

    val rawProgress = morph.value
    val t = rawProgress.coerceIn(0f, 1f)
    val activeOut = visible || t > 0.002f
    LaunchedEffect(t, activeOut) {
        latestOnProgress(if (activeOut) t else 0f)
    }
    DisposableEffect(Unit) {
        onDispose { latestOnProgress(0f) }
    }

    if (!activeOut) return

    BackHandler(enabled = visible && enabledBackHandler) { latestOnDismiss() }

    val scrollState = rememberScrollState()
    val settleInteractiveDrag: (Float) -> Unit = { velocityY ->
        if (morph.value < 0.78f || velocityY < -dismissVelocityThresholdPx) {
            dismissVelocityPx = velocityY.coerceAtMost(0f)
            latestOnDismiss()
        } else {
            scope.launch {
                morph.animateTo(
                    targetValue = 1f,
                    animationSpec = motion.sheetEnterSpring(),
                )
            }
        }
    }

    val nestedConnection = remember(scrollState, dragDistancePx) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (available.y > 0f && morph.value < 0.999f) {
                    val deltaProgress = available.y / dragDistancePx
                    val next = (morph.value + deltaProgress).coerceIn(0f, 1f)
                    val consumed = (next - morph.value) * dragDistancePx
                    scope.launch { morph.snapTo(next) }
                    return Offset(0f, consumed)
                }
                return Offset.Zero
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && available.y < 0f && scrollState.value == scrollState.maxValue) {
                    val deltaProgress = available.y / dragDistancePx
                    val next = (morph.value + deltaProgress).coerceIn(0f, 1f)
                    val consumedY = (next - morph.value) * dragDistancePx
                    scope.launch { morph.snapTo(next) }
                    return Offset(0f, consumedY)
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (morph.value >= 0.999f) return Velocity.Zero
                settleInteractiveDrag(available.y)
                return available
            }
        }
    }

    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val sheetBg = if (isDark) VideoDetailBackgroundDark else VideoDetailBackgroundLight
    val isFlying = t > 0.002f && t < 0.994f

    val likeT = easeOutCubic(intervalProgress(t, 0.24f, 0.88f))
    val labelT = easeOutCubic(intervalProgress(t, 0.44f, 0.94f))
    val cardT = easeOutCubic(intervalProgress(t, 0.22f, 0.92f))
    val closeT = easeOutCubic(intervalProgress(t, 0.28f, 0.86f))
    val bgAlpha = easeOutCubic(intervalProgress(t, 0.0f, 0.48f))

    val hasAvatarArc = anchors.collapsedAvatarRect != null && anchors.expandedAvatarRect != null
    val hasCreatorArc = anchors.collapsedCreatorNameRect != null && anchors.expandedCreatorNameRect != null
    val hasViewsArc = anchors.collapsedViewsRect != null && anchors.expandedViewsValueRect != null
    val hasTimeArc = anchors.collapsedTimeRect != null && anchors.expandedDateValueRect != null
    val hasTitleMorph = anchors.collapsedTitleRect != null && anchors.expandedTitleRect != null

    val slotMotion = VideoDescriptionSlotMotion(
        titleAlpha = if (isFlying && hasTitleMorph) 0f else if (isFlying) easeOutCubic(intervalProgress(t, 0.1f, 0.6f)) else 1f,
        avatarAlpha = if (isFlying && hasAvatarArc) 0f else if (isFlying) likeT else 1f,
        creatorNameAlpha = if (isFlying && hasCreatorArc) 0f else if (isFlying) likeT else 1f,
        likeStatAlpha = likeT,
        likeStatTranslationYPx = with(density) { 18.dp.toPx() } * (1f - likeT),
        likeStatScale = lerp(0.86f, 1f, likeT),
        viewsValueAlpha = if (isFlying && hasViewsArc) 0f else if (isFlying) likeT else 1f,
        viewsLabelAlpha = labelT,
        viewsLabelTranslationYPx = with(density) { 8.dp.toPx() } * (1f - labelT),
        dateValueAlpha = if (isFlying && hasTimeArc) 0f else if (isFlying) likeT else 1f,
        dateLabelAlpha = labelT,
        dateLabelTranslationYPx = with(density) { 8.dp.toPx() } * (1f - labelT),
        descriptionCardAlpha = cardT,
        descriptionCardTranslationYPx = with(density) { 30.dp.toPx() } * (1f - cardT),
        descriptionCardScale = lerp(0.97f, 1f, cardT),
        closeButtonAlpha = closeT,
        closeButtonScale = lerp(0.68f, 1f, closeT),
    )

    val targetCallbacks = remember(anchors) {
        VideoDescriptionTargetCallbacks(
            onTitleBounds = { anchors.expandedTitleRect = it },
            onAvatarBounds = { anchors.expandedAvatarRect = it },
            onCreatorNameBounds = { anchors.expandedCreatorNameRect = it },
            onViewsValueBounds = { anchors.expandedViewsValueRect = it },
            onDateValueBounds = { anchors.expandedDateValueRect = it },
        )
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { containerHeightPx = it.height }
            .onGloballyPositioned { coords ->
                if (coords.isAttached) {
                    anchors.detailOriginInRoot = coords.positionInRoot()
                }
            }
            .clipToBounds()
            .nestedScroll(nestedConnection)
            .draggable(
                orientation = Orientation.Vertical,
                state = rememberDraggableState { delta ->
                    if (delta < 0f || morph.value < 0.999f) {
                        val next = (morph.value + delta / dragDistancePx).coerceIn(0f, 1f)
                        scope.launch { morph.snapTo(next) }
                    }
                },
                onDragStopped = { velocity ->
                    if (morph.value < 0.999f) settleInteractiveDrag(velocity)
                },
            ),
    ) {
        // 渐显中性炭黑/纯白底层，平滑承接展开态（视频画面完全不受遮罩干扰）
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = bgAlpha }
                .background(sheetBg),
        )

        // 真实终态布局（用于首帧采集精准落点，静止态零额外开销）
        VideoDescriptionPanelContent(
            data = data,
            scrollState = scrollState,
            onOpenAuthor = onOpenAuthor,
            onSeekToTimestamp = onSeekToTimestamp,
            onOpenUrl = onOpenUrl,
            onOpenTag = onOpenTag,
            onDismiss = latestOnDismiss,
            slotMotion = slotMotion,
            targetCallbacks = targetCallbacks,
            modifier = Modifier.fillMaxSize(),
        )

        // 飞行中的连续共享元素层（仅在过渡过程 0 < t < 1 绘制，纯 graphicsLayer 零重排）
        if (isFlying) {
            MorphFlyingHeroesLayer(
                data = data,
                anchors = anchors,
                progress = t,
            )
        }
    }
}

@Composable
private fun MorphFlyingHeroesLayer(
    data: VideoDescriptionDisplayData,
    anchors: VideoDetailMorphAnchors,
    progress: Float,
) {
    val density = LocalDensity.current
    val titleColor = videoDetailTitleColor()
    val secondaryText = videoDetailSecondaryContentColor()

    val startTitle = anchors.toLocal(anchors.collapsedTitleRect)
    val endTitle = anchors.toLocal(anchors.expandedTitleRect)
    val startAvatar = anchors.toLocal(anchors.collapsedAvatarRect)
    val endAvatar = anchors.toLocal(anchors.expandedAvatarRect)
    val startCreator = anchors.toLocal(anchors.collapsedCreatorNameRect)
    val endCreator = anchors.toLocal(anchors.expandedCreatorNameRect)
    val startViews = anchors.toLocal(anchors.collapsedViewsRect)
    val endViews = anchors.toLocal(anchors.expandedViewsValueRect)
    val startTime = anchors.toLocal(anchors.collapsedTimeRect)
    val endDate = anchors.toLocal(anchors.expandedDateValueRect)

    val dateParts = remember(data.publishedAtEpochSeconds) {
        formatDescriptionDateParts(data.publishedAtEpochSeconds)
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // 1. 标题：原位呼吸式向下展开（单行渐隐无缝过渡至多行完整标题）
        if (startTitle != null && endTitle != null) {
            val titleT = easeOutCubic(progress)
            val styledTitle = remember(data.title) { buildVideoDetailTitleAnnotatedString(data.title) }
            val currentHeightDp = with(density) {
                lerp(startTitle.height, endTitle.height, titleT).coerceAtLeast(startTitle.height).toDp()
            }
            val currentEndPad = lerp(12f, DESCRIPTION_TITLE_END_PADDING.value, titleT).dp
            val singleLineAlpha = 1f - intervalProgress(progress, 0.05f, 0.36f)
            val multiLineAlpha = intervalProgress(progress, 0.08f, 0.42f)

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = DESCRIPTION_TITLE_START_PADDING,
                        end = currentEndPad,
                        top = DESCRIPTION_TITLE_TOP_PADDING,
                    )
                    .height(currentHeightDp)
                    .clipToBounds(),
            ) {
                if (singleLineAlpha > 0.01f) {
                    FadingTitle(
                        text = styledTitle,
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontSize = VIDEO_DETAIL_TITLE_FONT_SIZE,
                            lineHeight = VIDEO_DETAIL_TITLE_LINE_HEIGHT,
                            fontWeight = VIDEO_DETAIL_TITLE_FONT_WEIGHT,
                            letterSpacing = VIDEO_DETAIL_TITLE_LETTER_SPACING,
                        ),
                        color = titleColor,
                        maxLines = 1,
                        fadeWidth = VIDEO_DETAIL_TITLE_FADE_WIDTH,
                        modifier = Modifier
                            .fillMaxWidth()
                            .graphicsLayer { alpha = singleLineAlpha },
                    )
                }
                if (multiLineAlpha > 0.01f) {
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
                            .graphicsLayer { alpha = multiLineAlpha },
                    )
                }
            }
        }

        // 2. UP 主头像：沿向左外凸的非线性二次贝塞尔弧线从互动行优雅飞升并缩放到简介作者行
        if (startAvatar != null && endAvatar != null) {
            val avatarT = easeInOutCubic(progress)
            val arcLiftX = with(density) { (-18).dp.toPx() }
            val arcLiftY = with(density) { (-10).dp.toPx() }
            val pos = evaluateQuadraticBezier(
                start = startAvatar.center,
                target = endAvatar.center,
                arcLiftX = arcLiftX,
                arcLiftY = arcLiftY,
                t = avatarT,
            )
            val scale = computeHeroScale(startAvatar.width, endAvatar.width, avatarT)
            val halfTarget = endAvatar.width * 0.5f

            Box(
                modifier = Modifier.graphicsLayer {
                    translationX = pos.x - halfTarget
                    translationY = pos.y - halfTarget
                    scaleX = scale
                    scaleY = scale
                    transformOrigin = TransformOrigin.Center
                },
            ) {
                AuthorAvatar(avatarUrl = data.creatorAvatar, size = DESCRIPTION_AVATAR_SIZE)
            }
        }

        // 3. UP 主名字：沿轻柔向右弧线滑入头像右侧，同时 `@` 前缀优雅淡去并缩放至展开态字号
        if (startCreator != null && endCreator != null && data.creatorName.isNotBlank()) {
            val creatorT = easeInOutCubic(intervalProgress(progress, 0.02f, 0.94f))
            val arcLiftX = with(density) { 16.dp.toPx() }
            val arcLiftY = with(density) { 8.dp.toPx() }
            val pos = evaluateQuadraticBezier(
                start = startCreator.topLeft,
                target = endCreator.topLeft,
                arcLiftX = arcLiftX,
                arcLiftY = arcLiftY,
                t = creatorT,
            )
            val scale = computeHeroScale(startCreator.height, endCreator.height, creatorT)
            val collapsedNameAlpha = 1f - intervalProgress(progress, 0.04f, 0.42f)
            val expandedNameAlpha = intervalProgress(progress, 0.14f, 0.62f)

            Box(
                modifier = Modifier.graphicsLayer {
                    translationX = pos.x
                    translationY = pos.y
                    scaleX = scale
                    scaleY = scale
                    transformOrigin = TransformOrigin(0f, 0f)
                },
            ) {
                if (collapsedNameAlpha > 0.01f) {
                    Text(
                        text = "@${data.creatorName}",
                        fontSize = DESCRIPTION_CREATOR_NAME_FONT_SIZE,
                        lineHeight = DESCRIPTION_CREATOR_NAME_LINE_HEIGHT,
                        fontWeight = FontWeight.Medium,
                        color = titleColor,
                        maxLines = 1,
                        modifier = Modifier.graphicsLayer { alpha = collapsedNameAlpha },
                    )
                }
                if (expandedNameAlpha > 0.01f) {
                    Text(
                        text = data.creatorName,
                        fontSize = DESCRIPTION_CREATOR_NAME_FONT_SIZE,
                        lineHeight = DESCRIPTION_CREATOR_NAME_LINE_HEIGHT,
                        fontWeight = FontWeight.Medium,
                        color = titleColor,
                        maxLines = 1,
                        modifier = Modifier.graphicsLayer { alpha = expandedNameAlpha },
                    )
                }
            }
        }

        // 4. 观看次数：沿灵动下抛弧线从元信息行落入统计列，并由「X次观看」转化为醒目粗体数字
        if (startViews != null && endViews != null && data.viewCount > 0L) {
            val viewsT = easeInOutCubic(intervalProgress(progress, 0.04f, 0.94f))
            val pos = evaluateQuadraticBezier(
                start = startViews.center,
                target = endViews.center,
                arcLiftX = with(density) { 14.dp.toPx() },
                arcLiftY = with(density) { 22.dp.toPx() },
                t = viewsT,
            )
            val compactAlpha = 1f - intervalProgress(progress, 0.08f, 0.48f)
            val statAlpha = intervalProgress(progress, 0.22f, 0.72f)
            val statScale = lerp(0.76f, 1f, easeOutCubic(intervalProgress(progress, 0.18f, 0.85f)))

            MorphCrossfadeCenterText(
                centerPos = pos,
                sourceText = "${formatViewCount(data.viewCount)}次观看",
                sourceColor = secondaryText,
                sourceAlpha = compactAlpha,
                targetText = formatViewCount(data.viewCount),
                targetColor = titleColor,
                targetAlpha = statAlpha,
                targetScale = statScale,
            )
        }

        // 5. 发布时间：错峰沿更舒展的下抛弧线滑落，由相对时间转化为大号粗体日期（今年为月日，非今年为年份）
        if (startTime != null && endDate != null && dateParts != null && data.publishedAtEpochSeconds > 0L) {
            val timeT = easeInOutCubic(intervalProgress(progress, 0.08f, 0.98f))
            val pos = evaluateQuadraticBezier(
                start = startTime.center,
                target = endDate.center,
                arcLiftX = with(density) { 22.dp.toPx() },
                arcLiftY = with(density) { 26.dp.toPx() },
                t = timeT,
            )
            val compactAlpha = 1f - intervalProgress(progress, 0.10f, 0.50f)
            val statAlpha = intervalProgress(progress, 0.24f, 0.76f)
            val statScale = lerp(0.76f, 1f, easeOutCubic(intervalProgress(progress, 0.20f, 0.88f)))

            MorphCrossfadeCenterText(
                centerPos = pos,
                sourceText = relativePublishedTime(data.publishedAtEpochSeconds),
                sourceColor = secondaryText,
                sourceAlpha = compactAlpha,
                targetText = dateParts.first,
                targetColor = titleColor,
                targetAlpha = statAlpha,
                targetScale = statScale,
            )
        }
    }
}

@Composable
private fun MorphCrossfadeCenterText(
    centerPos: Offset,
    sourceText: String,
    sourceColor: Color,
    sourceAlpha: Float,
    targetText: String,
    targetColor: Color,
    targetAlpha: Float,
    targetScale: Float,
) {
    var boxWidthPx by remember { mutableIntStateOf(0) }
    var boxHeightPx by remember { mutableIntStateOf(0) }
    Box(
        modifier = Modifier
            .onSizeChanged {
                boxWidthPx = it.width
                boxHeightPx = it.height
            }
            .graphicsLayer {
                translationX = centerPos.x - boxWidthPx * 0.5f
                translationY = centerPos.y - boxHeightPx * 0.5f
            },
        contentAlignment = Alignment.Center,
    ) {
        if (sourceAlpha > 0.01f) {
            Text(
                text = sourceText,
                fontSize = VIDEO_DETAIL_META_FONT_SIZE,
                lineHeight = VIDEO_DETAIL_META_LINE_HEIGHT,
                color = sourceColor,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.graphicsLayer { alpha = sourceAlpha },
            )
        }
        if (targetAlpha > 0.01f) {
            Text(
                text = targetText,
                fontSize = DESCRIPTION_STAT_VALUE_FONT_SIZE,
                lineHeight = DESCRIPTION_STAT_VALUE_LINE_HEIGHT,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.2).sp,
                color = targetColor,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.graphicsLayer {
                    alpha = targetAlpha
                    scaleX = targetScale
                    scaleY = targetScale
                },
            )
        }
    }
}
