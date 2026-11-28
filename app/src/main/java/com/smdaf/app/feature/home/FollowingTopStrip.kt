package com.smdaf.app.feature.home

import android.os.SystemClock
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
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
import com.smdaf.app.ui.designsystem.LocalSmdafDesignTokens
import com.smdaf.app.ui.designsystem.SmdafIcons
import com.smdaf.app.ui.designsystem.smdafTranslucentBar
import dev.chrisbanes.haze.HazeState

internal val TOP_STRIP_EXPANDED_HEIGHT: Dp = 74.dp
internal val TOP_STRIP_COLLAPSED_HEIGHT: Dp = 44.dp
private val TOP_STRIP_AVATAR_OUTER_SIZE: Dp = 50.dp
private val TOP_STRIP_AVATAR_DECODE_SIZE: Dp = 44.dp
private val TOP_STRIP_ITEM_WIDTH: Dp = 64.dp
private val TOP_STRIP_AVATAR_SHIFT: Dp = 22.dp
private val TOP_STRIP_ALL_LABEL_SHIFT: Dp = 15.dp
private const val TOP_STRIP_AVATAR_COLLAPSED_SCALE: Float = 0.68f

/**
 * 关注页顶部微透模糊头像栏（对照 YouTube 参考图）：
 * - 深色模式下为基本纯黑微透模糊，底层滑过的视频封面隐约透色；
 * - 布局尺寸全程恒定（`statusBars + 74.dp`），仅在离散布尔 `collapsed` 翻转时触发一次 180ms 动画，
 *   所有位移、缩放与淡出均严格延后至 `Modifier.graphicsLayer` 绘制阶段读取，零重排且零 Haze 缓冲重建；
 * - 右侧渐变遮罩承接 YouTube 风格「全部」入口，零延迟双击任意头像或空白处回顶刷新。
 */
@Composable
internal fun FollowingTopStrip(
    authors: List<FollowingAuthorSection>,
    selectedKey: String?,
    listState: LazyListState,
    loadingMore: Boolean,
    collapsed: Boolean,
    hazeState: HazeState?,
    onSelect: (FollowingAuthorSection) -> Unit,
    onDoubleTapSection: (FollowingAuthorSection) -> Unit,
    onDoubleTapEmpty: () -> Unit,
    onOpenAllSubscriptions: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val collapseProgressState = animateFloatAsState(
        targetValue = if (collapsed) 1f else 0f,
        animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
        label = "top-strip-collapse",
    )
    val collapseProgress: () -> Float = remember(collapseProgressState) {
        { collapseProgressState.value }
    }
    val density = LocalDensity.current
    val collapseDeltaPx = remember(density) {
        with(density) { (TOP_STRIP_EXPANDED_HEIGHT - TOP_STRIP_COLLAPSED_HEIGHT).toPx() }
    }
    val avatarShiftPx = remember(density) {
        with(density) { TOP_STRIP_AVATAR_SHIFT.toPx() }
    }
    val allShiftPx = remember(density) {
        with(density) { TOP_STRIP_ALL_LABEL_SHIFT.toPx() }
    }
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val edgeFadeColor = if (isDark) Color(0xFF0A0A0C) else Color(0xFFFAFAFC)
    val doubleTapTracker = remember { DoubleTapTracker() }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer {
                translationY = -collapseDeltaPx * collapseProgress()
            }
            .smdafTranslucentBar(hazeState = hazeState)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) {
                if (doubleTapTracker.registerTap("top-bar-blank", SystemClock.uptimeMillis())) {
                    onDoubleTapEmpty()
                }
            }
            .windowInsetsPadding(
                WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
            ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(TOP_STRIP_EXPANDED_HEIGHT),
        ) {
            LazyRow(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 8.dp, end = 56.dp),
                horizontalArrangement = Arrangement.Start,
                verticalAlignment = Alignment.CenterVertically,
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
                        collapseProgress = collapseProgress,
                        avatarShiftPx = avatarShiftPx,
                        onClick = {
                            val now = SystemClock.uptimeMillis()
                            val isDoubleTap = doubleTapTracker.registerTap(author.sectionKey, now)
                            if (!selected) {
                                onSelect(author)
                            }
                            if (isDoubleTap) {
                                onDoubleTapSection(author)
                            }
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
                                    translationY = allShiftPx * collapseProgress()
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
                            translationY = allShiftPx * collapseProgress()
                        },
                )
            }
        }
        HorizontalDivider(
            thickness = 0.5.dp,
            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.22f),
        )
    }
}

@Composable
private fun FollowingAvatarItem(
    section: FollowingAuthorSection,
    selected: Boolean,
    collapseProgress: () -> Float,
    avatarShiftPx: Float,
    onClick: () -> Unit,
) {
    val motion = LocalSmdafDesignTokens.current.motion
    val selectionScaleState = animateFloatAsState(
        targetValue = if (selected) 1.04f else 0.98f,
        animationSpec = motion.quickSpatialSpring(),
        label = "avatar-scale",
    )
    val contentAlphaState = animateFloatAsState(
        targetValue = if (selected) 1f else UNSELECTED_AUTHOR_ALPHA,
        animationSpec = tween(durationMillis = motion.quickFadeMillis),
        label = "avatar-alpha",
    )
    val ringColor = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent

    Column(
        modifier = Modifier
            .fillMaxHeight()
            .width(TOP_STRIP_ITEM_WIDTH)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick,
            )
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
                    val progress = collapseProgress()
                    val avatarScale = 1f - (1f - TOP_STRIP_AVATAR_COLLAPSED_SCALE) * progress
                    scaleX = avatarScale
                    scaleY = avatarScale
                    translationY = avatarShiftPx * progress
                }
                .border(width = 1.8.dp, color = ringColor, shape = CircleShape)
                .padding(2.5.dp),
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
                        modifier = Modifier.size(20.dp),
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
                    alpha = (1f - collapseProgress() * 2f).coerceIn(0f, 1f)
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
