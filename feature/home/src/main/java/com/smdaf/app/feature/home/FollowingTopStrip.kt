package com.smdaf.app.feature.home

import android.os.SystemClock
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smdaf.app.ui.components.AuthorAvatar
import com.smdaf.app.ui.components.DoubleTapTracker
import com.smdaf.app.ui.components.SizedAsyncImage
import com.smdaf.app.ui.designsystem.FollowingFeedHazeKey
import com.smdaf.app.ui.designsystem.SmdafIcons
import dev.chrisbanes.haze.ExperimentalHazeApi
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect

private val TOP_STRIP_AVATAR_OUTER_SIZE: Dp = 58.dp
private val TOP_STRIP_AVATAR_DECODE_SIZE: Dp = 50.dp
private val TOP_STRIP_RING_WIDTH: Dp = 2.dp * (10f / 7f)
private val TOP_STRIP_RING_GAP: Dp = 2.dp
private val TOP_STRIP_RING_OUTER_SIZE: Dp =
    TOP_STRIP_AVATAR_DECODE_SIZE + (TOP_STRIP_RING_GAP + TOP_STRIP_RING_WIDTH) * 2
private val TOP_STRIP_ITEM_WIDTH: Dp = 65.dp
private val TOP_STRIP_COMPACT_ITEM_WIDTH: Dp = 43.dp
private val TOP_STRIP_AVATAR_SHIFT: Dp = 18.dp
private val TOP_STRIP_ALL_LABEL_SHIFT: Dp = 15.dp
private const val TOP_STRIP_AVATAR_COMPACT_SCALE: Float = 0.62f
private const val TOP_STRIP_MODE_MILLIS: Int = 200
private const val TOP_STRIP_RING_FADE_MILLIS: Int = 220

/** 关注页顶部头像栏三态：顶部展开 / 越过首个视频后隐藏 / 回滑弹出的紧凑版。 */
internal enum class TopStripMode {
    EXPANDED,
    HIDDEN,
    COMPACT,
}

/**
 * 依据「首个视频顶部是否越过屏幕顶部」、手动展开开关与回滑显隐信号解析头像栏形态：
 * - 未越过或手动点击「关注」展开时呈初始展开态；
 * - 越过后且未手动展开时，若允许紧凑弹出则随回滑信号在隐藏与紧凑间切换，否则直接隐藏。
 */
internal fun resolveTopStripMode(
    pastFirstVideo: Boolean,
    revealed: Boolean,
    compactRevealEnabled: Boolean = true,
    manualExpanded: Boolean = false,
): TopStripMode = when {
    !pastFirstVideo || manualExpanded -> TopStripMode.EXPANDED
    revealed && compactRevealEnabled -> TopStripMode.COMPACT
    else -> TopStripMode.HIDDEN
}

/**
 * 关注页顶部微透模糊头像栏（对照 YouTube 参考图）：
 * - 布局高度恒定（`statusBars + 86.dp`），三态切换仅在离散 `mode` 翻转时触发一次动画；
 *   槽位按目标形态测量，横移由列表位置动画处理，上移、缩放与淡出由图层处理；
 * - 隐藏态整体上移至仅保留状态栏模糊带，紧凑态收窄头像间距以展示更多右侧头像；
 * - 选中圈在深色模式为柔白圆环，浅色模式为微透毛玻璃磨砂圈，环与头像间留出透明缝隙透出底层磨砂，选中切换时渐隐渐显；
 * - 右侧渐变遮罩承接 YouTube 风格「全部」入口，单击当前头像回顶，双击其他头像切换并回顶。
 */
@Composable
internal fun FollowingTopStrip(
    authors: List<FollowingAuthorSection>,
    selectedKey: String?,
    listState: LazyListState,
    loadingMore: Boolean,
    mode: TopStripMode,
    hazeState: HazeState?,
    topChromeHeight: Dp = 0.dp,
    onSelect: (FollowingAuthorSection) -> Unit,
    onScrollToTop: (FollowingAuthorSection) -> Unit,
    onOpenAllSubscriptions: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val modeSpec = remember { tween<Float>(durationMillis = TOP_STRIP_MODE_MILLIS, easing = FastOutSlowInEasing) }
    val compactState = animateFloatAsState(
        targetValue = if (mode == TopStripMode.EXPANDED) 0f else 1f,
        animationSpec = modeSpec,
        label = "top-strip-compact",
    )
    val hiddenState = animateFloatAsState(
        targetValue = if (mode == TopStripMode.HIDDEN) 1f else 0f,
        animationSpec = modeSpec,
        label = "top-strip-hidden",
    )
    val compactProgress: () -> Float = remember(compactState) { { compactState.value } }
    val slotWidth = if (mode == TopStripMode.EXPANDED) TOP_STRIP_ITEM_WIDTH else TOP_STRIP_COMPACT_ITEM_WIDTH
    val placementSpec = remember { tween<IntOffset>(TOP_STRIP_MODE_MILLIS, easing = FastOutSlowInEasing) }
    val density = LocalDensity.current
    val avatarShiftPx = remember(density) { with(density) { TOP_STRIP_AVATAR_SHIFT.toPx() } }
    val allShiftPx = remember(density) { with(density) { TOP_STRIP_ALL_LABEL_SHIFT.toPx() } }
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val ringColor = Color.White.copy(alpha = 0.94f)
    val interactive = mode != TopStripMode.HIDDEN
    val doubleTapTracker = remember { DoubleTapTracker() }
    var lastTapSwitched by remember { mutableStateOf(false) }

    FollowSelectedAuthor(authors, selectedKey, listState, mode, compactProgress)

    FollowingTopStripFrame(
        hazeState = hazeState,
        compactProgress = compactProgress,
        hiddenProgress = { hiddenState.value },
        topOffset = topChromeHeight,
        interactive = interactive,
        modifier = modifier,
    ) {
        LazyRow(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                .drawWithCache {
                    val fadeStart = size.width - TOP_STRIP_ALL_WIDTH.toPx()
                    val trailingMask = Brush.horizontalGradient(
                        0.0f to Color.Black,
                        0.36f to Color.Black.copy(alpha = 0.12f),
                        1.0f to Color.Black.copy(alpha = 0.04f),
                        startX = fadeStart,
                        endX = size.width,
                    )
                    onDrawWithContent {
                        drawContent()
                        clipRect(left = fadeStart.coerceAtLeast(0f)) {
                            drawRect(brush = trailingMask, blendMode = BlendMode.DstIn)
                        }
                    }
                },
            contentPadding = PaddingValues(start = 8.dp, end = TOP_STRIP_ALL_WIDTH),
            horizontalArrangement = Arrangement.Start,
            verticalAlignment = Alignment.CenterVertically,
            userScrollEnabled = interactive,
        ) {
            itemsIndexed(
                items = authors,
                key = { _, author -> author.sectionKey },
                contentType = { _, author -> author.kind.name },
            ) { _, author ->
                val selected = author.sectionKey == selectedKey
                FollowingAvatarItem(
                    section = author,
                    selected = selected,
                    enabled = interactive,
                    isDark = isDark,
                    hazeState = hazeState,
                    ringColor = ringColor,
                    slotWidth = slotWidth,
                    modifier = Modifier.animateItem(fadeInSpec = null, placementSpec = placementSpec, fadeOutSpec = null),
                    compactProgress = compactProgress,
                    avatarShiftPx = avatarShiftPx,
                    onClick = {
                        val now = SystemClock.uptimeMillis()
                        val isDoubleTap = doubleTapTracker.registerTap(author.sectionKey, now)
                        if (isDoubleTap && lastTapSwitched || selected && !isDoubleTap) {
                            onScrollToTop(author)
                        } else if (!selected) {
                            onSelect(author)
                        }
                        lastTapSwitched = !selected && !isDoubleTap
                    },
                )
            }
            if (loadingMore) {
                item(key = "authors-loading-more") {
                    Box(
                        modifier = Modifier
                            .animateItem(fadeInSpec = null, placementSpec = placementSpec, fadeOutSpec = null)
                            .size(TOP_STRIP_AVATAR_OUTER_SIZE)
                            .padding(horizontal = 8.dp)
                            .graphicsLayer {
                                translationY = allShiftPx * compactProgress()
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 1.8.dp,
                        )
                    }
                }
            }
        }

        // 头像在右侧渐隐，「全部」与头像栏共用整条磨砂背景。
        Box(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .fillMaxHeight()
                .width(TOP_STRIP_ALL_WIDTH)
                .clickable(
                    enabled = interactive,
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onOpenAllSubscriptions,
                ),
            contentAlignment = Alignment.CenterEnd,
        ) {
            Text(
                text = "全部",
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                modifier = Modifier
                    .padding(end = 13.dp)
                    .graphicsLayer {
                        translationY = allShiftPx * compactProgress()
                    },
            )
        }
    }
}

@Composable
private fun FollowingAvatarItem(
    section: FollowingAuthorSection,
    selected: Boolean,
    enabled: Boolean,
    isDark: Boolean,
    hazeState: HazeState?,
    ringColor: Color,
    slotWidth: Dp,
    modifier: Modifier,
    compactProgress: () -> Float,
    avatarShiftPx: Float,
    onClick: () -> Unit,
) {
    val selectionProgress = animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = tween(durationMillis = TOP_STRIP_RING_FADE_MILLIS, easing = FastOutSlowInEasing),
        label = "avatar-selection",
    )

    Column(
        modifier = modifier
            .fillMaxHeight()
            .width(slotWidth)
            .clickable(
                enabled = enabled,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            .requiredWidth(TOP_STRIP_ITEM_WIDTH)
            .graphicsLayer {
                val widthDelta = TOP_STRIP_ITEM_WIDTH.toPx() - TOP_STRIP_COMPACT_ITEM_WIDTH.toPx()
                val targetDelta = TOP_STRIP_ITEM_WIDTH.toPx() - slotWidth.toPx()
                translationX = (targetDelta - widthDelta * compactProgress()) / 2f
                alpha = UNSELECTED_AUTHOR_ALPHA + (1f - UNSELECTED_AUTHOR_ALPHA) * selectionProgress.value
                val scale = 1f + 0.015f * selectionProgress.value
                scaleX = scale
                scaleY = scale
            }
            .padding(start = 2.dp, end = 2.dp, top = 5.dp, bottom = 3.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier = Modifier
                .size(TOP_STRIP_AVATAR_OUTER_SIZE)
                .graphicsLayer {
                    val progress = compactProgress()
                    val avatarScale = 1f - (1f - TOP_STRIP_AVATAR_COMPACT_SCALE) * progress
                    scaleX = avatarScale
                    scaleY = avatarScale
                    translationY = avatarShiftPx * progress
                }
                .drawBehind {
                    if (isDark) {
                        val ringAlpha = selectionProgress.value
                        if (ringAlpha > 0f) {
                            val strokePx = TOP_STRIP_RING_WIDTH.toPx()
                            drawCircle(
                                color = ringColor,
                                radius = TOP_STRIP_AVATAR_DECODE_SIZE.toPx() / 2f +
                                    TOP_STRIP_RING_GAP.toPx() + strokePx / 2f,
                                alpha = ringAlpha,
                                style = Stroke(width = strokePx),
                            )
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            if (!isDark && selectionProgress.value > 0.005f) {
                LightFrostedSelectionRing(
                    hazeState = hazeState,
                    alphaProvider = { selectionProgress.value },
                )
            }
            when (section.kind) {
                FollowingTabKind.ALL -> Box(
                    modifier = Modifier
                        .size(TOP_STRIP_AVATAR_DECODE_SIZE)
                        .clip(CircleShape)
                        .background(
                            if (selected) MaterialTheme.colorScheme.primaryContainer
                            else MaterialTheme.colorScheme.surfaceVariant,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = SmdafIcons.Layers,
                        contentDescription = "所有关注",
                        tint = if (selected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.size(22.dp),
                    )
                }
                FollowingTabKind.GROUP -> GroupAvatarCollage(
                    name = section.creatorName,
                    memberAvatars = section.memberAvatars,
                    avatarSize = TOP_STRIP_AVATAR_DECODE_SIZE,
                    selected = selected,
                )
                FollowingTabKind.AUTHOR -> AuthorAvatar(
                    avatarUrl = section.creatorAvatar,
                    size = TOP_STRIP_AVATAR_DECODE_SIZE,
                    decodeSize = TOP_STRIP_AVATAR_DECODE_SIZE,
                )
            }
        }
        Box(
            modifier = Modifier
                .height(16.dp)
                .graphicsLayer {
                    alpha = (1f - compactProgress() * 2f).coerceIn(0f, 1f)
                },
            contentAlignment = Alignment.BottomCenter,
        ) {
            Text(
                text = section.creatorName,
                fontSize = 10.5.sp,
                lineHeight = 13.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (selected) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    lerp(MaterialTheme.colorScheme.onSurfaceVariant, Color.White, 0.15f)
                },
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@OptIn(ExperimentalHazeApi::class)
@Composable
private fun LightFrostedSelectionRing(
    hazeState: HazeState?,
    alphaProvider: () -> Float,
) {
    val ringShape = remember {
        val innerFraction =
            (TOP_STRIP_AVATAR_DECODE_SIZE + TOP_STRIP_RING_GAP * 2) / TOP_STRIP_RING_OUTER_SIZE
        GenericShape { size, _ ->
            val outer = Path().apply { addOval(Rect(0f, 0f, size.width, size.height)) }
            val insetX = size.width * (1f - innerFraction) * 0.5f
            val insetY = size.height * (1f - innerFraction) * 0.5f
            val inner = Path().apply {
                addOval(Rect(insetX, insetY, size.width - insetX, size.height - insetY))
            }
            op(outer, inner, PathOperation.Difference)
        }
    }
    val hazeStyle = remember {
        HazeStyle(
            backgroundColor = Color(0xFFE7EAF0),
            tint = HazeTint(color = Color(0xFFBCC4D3).copy(alpha = 0.42f)),
            blurRadius = 18.dp,
            noiseFactor = 0.045f,
            fallbackTint = HazeTint(color = Color(0xFFBCC4D3).copy(alpha = 0.52f)),
        )
    }
    val blurModifier = if (hazeState != null) {
        Modifier.hazeEffect(state = hazeState, style = hazeStyle) {
            canDrawArea = { it.key == FollowingFeedHazeKey }
        }
    } else {
        Modifier.background(Color(0xFFBCC4D3).copy(alpha = 0.52f))
    }
    Box(
        modifier = Modifier
            .requiredSize(TOP_STRIP_RING_OUTER_SIZE)
            .graphicsLayer { alpha = alphaProvider() }
            .clip(ringShape)
            .then(blurModifier)
            .background(Color.White.copy(alpha = 0.14f)),
    )
}

@Composable
private fun GroupAvatarCollage(
    name: String,
    memberAvatars: List<String>,
    avatarSize: Dp,
    selected: Boolean,
) {
    when {
        memberAvatars.size >= 2 -> {
            val grid = memberAvatars.take(4)
            Box(
                modifier = Modifier
                    .size(avatarSize)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceVariant),
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        CollageCell(grid.getOrNull(0).orEmpty(), Modifier.weight(1f).fillMaxSize())
                        CollageCell(grid.getOrNull(1).orEmpty(), Modifier.weight(1f).fillMaxSize())
                    }
                    if (grid.size > 2) {
                        Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                            CollageCell(grid.getOrNull(2).orEmpty(), Modifier.weight(1f).fillMaxSize())
                            CollageCell(
                                grid.getOrNull(3).orEmpty().ifBlank { grid.first() },
                                Modifier.weight(1f).fillMaxSize(),
                            )
                        }
                    }
                }
            }
        }
        memberAvatars.size == 1 -> AuthorAvatar(
            avatarUrl = memberAvatars.first(),
            size = avatarSize,
            decodeSize = TOP_STRIP_AVATAR_DECODE_SIZE,
        )
        else -> Box(
            modifier = Modifier
                .size(avatarSize)
                .clip(CircleShape)
                .background(
                    if (selected) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.surfaceVariant,
                ),
            contentAlignment = Alignment.Center,
        ) {
            val initial = name.trim().firstOrNull()?.toString()
            if (initial != null) {
                Text(
                    text = initial,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = if (selected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            } else {
                Icon(
                    imageVector = SmdafIcons.Layers,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

@Composable
private fun CollageCell(url: String, modifier: Modifier) {
    if (url.isBlank()) {
        Box(modifier = modifier.background(MaterialTheme.colorScheme.surfaceVariant))
    } else {
        SizedAsyncImage(
            url = url,
            widthDp = 24.dp,
            heightDp = 24.dp,
            resolutionMultiplier = 2f,
            minEdgePx = 160,
            modifier = modifier,
        )
    }
}
