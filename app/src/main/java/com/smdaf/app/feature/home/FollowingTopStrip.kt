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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smdaf.app.ui.components.AuthorAvatar
import com.smdaf.app.ui.components.DoubleTapTracker
import com.smdaf.app.ui.components.SizedAsyncImage
import com.smdaf.app.ui.designsystem.SmdafIcons
import com.smdaf.app.ui.designsystem.smdafTranslucentBar
import dev.chrisbanes.haze.HazeState
import kotlin.math.roundToInt

internal val TOP_STRIP_EXPANDED_HEIGHT: Dp = 82.dp
internal val TOP_STRIP_COMPACT_HEIGHT: Dp = 52.dp

/** 顶部展开态下头像栏与首个视频顶部之间的留白。 */
internal val TOP_STRIP_CONTENT_GAP: Dp = 8.dp
private val TOP_STRIP_AVATAR_OUTER_SIZE: Dp = 58.dp
private val TOP_STRIP_AVATAR_DECODE_SIZE: Dp = 50.dp
private val TOP_STRIP_RING_WIDTH: Dp = 2.dp
private val TOP_STRIP_ITEM_WIDTH: Dp = 60.dp
private val TOP_STRIP_COMPACT_ITEM_WIDTH: Dp = 39.dp
private val TOP_STRIP_AVATAR_SHIFT: Dp = 22.dp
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
 * 依据「首个视频顶部是否越过屏幕顶部」与上下栏回滑显隐信号解析头像栏形态：
 * - 未越过时恒为展开态（即便处于紧凑弹出态回到顶部，也复原默认尺寸）；
 * - 越过后随回滑信号在隐藏与紧凑之间切换。
 */
internal fun resolveTopStripMode(pastFirstVideo: Boolean, revealed: Boolean): TopStripMode = when {
    !pastFirstVideo -> TopStripMode.EXPANDED
    revealed -> TopStripMode.COMPACT
    else -> TopStripMode.HIDDEN
}

/**
 * 关注页顶部微透模糊头像栏（对照 YouTube 参考图）：
 * - 布局高度恒定（`statusBars + 82.dp`），三态切换仅在离散 `mode` 翻转时触发一次动画；
 *   上移、缩放、淡出在 `graphicsLayer` 绘制阶段完成，仅紧凑态的头像间距收窄在布局阶段读取动画值；
 * - 隐藏态整体上移至仅保留状态栏模糊带，紧凑态收窄头像间距以展示更多右侧头像；
 * - 选中圈为黑（深色模式为白）细环，环与头像间留出透明缝隙透出底层 Haze 模糊，选中切换时渐隐渐显；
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
    onSelect: (FollowingAuthorSection) -> Unit,
    onScrollToTop: (FollowingAuthorSection) -> Unit,
    onOpenAllSubscriptions: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val modeSpec = tween<Float>(durationMillis = TOP_STRIP_MODE_MILLIS, easing = FastOutSlowInEasing)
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
    val density = LocalDensity.current
    val compactDeltaPx = remember(density) {
        with(density) { (TOP_STRIP_EXPANDED_HEIGHT - TOP_STRIP_COMPACT_HEIGHT).toPx() }
    }
    val compactHeightPx = remember(density) { with(density) { TOP_STRIP_COMPACT_HEIGHT.toPx() } }
    val avatarShiftPx = remember(density) { with(density) { TOP_STRIP_AVATAR_SHIFT.toPx() } }
    val allShiftPx = remember(density) { with(density) { TOP_STRIP_ALL_LABEL_SHIFT.toPx() } }
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val edgeMask = remember { Brush.verticalGradient(0.0f to Color.Black, 0.90f to Color.Black, 1f to Color.Transparent) }
    val edgeFadeColor = if (isDark) Color(0xFF0A0A0C) else Color(0xFFFAFAFC)
    val ringColor = if (isDark) Color.White.copy(alpha = 0.94f) else Color.Black.copy(alpha = 0.88f)
    val interactive = mode != TopStripMode.HIDDEN
    val doubleTapTracker = remember { DoubleTapTracker() }
    var lastTapSwitched by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer {
                translationY = -(compactDeltaPx * compactState.value + compactHeightPx * hiddenState.value)
            }
            .smdafTranslucentBar(hazeState = hazeState, mask = edgeMask)
            .windowInsetsPadding(
                WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
            ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(TOP_STRIP_EXPANDED_HEIGHT)
                .graphicsLayer { alpha = 1f - hiddenState.value },
        ) {
            LazyRow(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 8.dp, end = 56.dp),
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
                        ringColor = ringColor,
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

            // 右侧 YouTube 风格渐隐「全部」边栏入口
            Box(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight()
                    .width(62.dp)
                    .background(
                        Brush.horizontalGradient(
                            0.0f to Color.Transparent,
                            0.36f to edgeFadeColor.copy(alpha = 0.88f),
                            1.0f to edgeFadeColor.copy(alpha = 0.96f),
                        ),
                    )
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
}

@Composable
private fun FollowingAvatarItem(
    section: FollowingAuthorSection,
    selected: Boolean,
    enabled: Boolean,
    ringColor: Color,
    compactProgress: () -> Float,
    avatarShiftPx: Float,
    onClick: () -> Unit,
) {
    val selectionScaleState = animateFloatAsState(
        targetValue = if (selected) 1.015f else 1f,
        animationSpec = tween(durationMillis = TOP_STRIP_RING_FADE_MILLIS, easing = FastOutSlowInEasing),
        label = "avatar-scale",
    )
    val ringAlphaState = animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = tween(durationMillis = TOP_STRIP_RING_FADE_MILLIS, easing = FastOutSlowInEasing),
        label = "avatar-ring-alpha",
    )
    val contentAlphaState = animateFloatAsState(
        targetValue = if (selected) 1f else UNSELECTED_AUTHOR_ALPHA,
        animationSpec = tween(durationMillis = TOP_STRIP_RING_FADE_MILLIS),
        label = "avatar-alpha",
    )

    Column(
        modifier = Modifier
            .fillMaxHeight()
            .clickable(
                enabled = enabled,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
            // 紧凑态收窄槽位宽度：内容按展开宽度测量并居中摆放，点击区域随槽位收窄
            .layout { measurable, constraints ->
                val fullWidth = TOP_STRIP_ITEM_WIDTH.roundToPx()
                val compactWidth = TOP_STRIP_COMPACT_ITEM_WIDTH.toPx()
                val slotWidth = (fullWidth + (compactWidth - fullWidth) * compactProgress()).roundToInt()
                val placeable = measurable.measure(constraints.copy(minWidth = fullWidth, maxWidth = fullWidth))
                layout(slotWidth, placeable.height) {
                    placeable.place((slotWidth - fullWidth) / 2, 0)
                }
            }
            .padding(start = 2.dp, end = 2.dp, top = 5.dp, bottom = 3.dp)
            .graphicsLayer {
                val s = selectionScaleState.value
                scaleX = s
                scaleY = s
                alpha = contentAlphaState.value
            },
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
                    val ringAlpha = ringAlphaState.value
                    if (ringAlpha > 0f) {
                        val strokePx = TOP_STRIP_RING_WIDTH.toPx()
                        drawCircle(
                            color = ringColor,
                            radius = (size.minDimension - strokePx) / 2f,
                            alpha = ringAlpha,
                            style = Stroke(width = strokePx),
                        )
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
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
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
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
