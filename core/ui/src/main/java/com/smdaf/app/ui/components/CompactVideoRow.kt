package com.smdaf.app.ui.components

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smdaf.app.ui.designsystem.SmdafIcons
import com.smdaf.app.ui.designsystem.SmdafShimmerBox
import com.smdaf.app.ui.formatViewCount

private val COMPACT_VIDEO_COVER_W = 148.dp
private val COMPACT_VIDEO_COVER_H = 83.dp
private val COMPACT_VIDEO_COVER_SHAPE = RoundedCornerShape(8.dp)

/**
 * 全应用统一的紧凑横版视频卡片（供 UP 主投稿、合集详情、收藏夹视频列表、批量管理与历史浏览共用）。
 */
@Composable
fun CompactVideoRow(
    bvid: String,
    title: String,
    creatorName: String,
    creatorId: Long,
    creatorAvatar: String,
    coverUrl: String,
    durationText: String,
    publishedAtEpochSeconds: Long,
    viewCount: Long,
    middleLineText: String,
    transitionScene: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    danmakuCount: Long = 0L,
    bottomLineText: String? = null,
    coverWidthDp: Dp = COMPACT_VIDEO_COVER_W,
    rowAlignment: Alignment.Vertical = Alignment.Top,
    enableVideoTransition: Boolean = true,
    onCreatorClick: (() -> Unit)? = null,
    removeActionLabel: String? = null,
    onRemove: (() -> Unit)? = null,
    showFavoriteAction: Boolean = removeActionLabel == null,
    showMoreButton: Boolean = true,
    titleColor: Color = MaterialTheme.colorScheme.onSurface,
    coverOverlay: (@Composable BoxScope.() -> Unit)? = null,
    leadingContent: (@Composable RowScope.() -> Unit)? = null,
    trailingContent: (@Composable RowScope.() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val coverHeightDp = coverWidthDp * 9f / 16f
    val boundsRef = remember(bvid) { VideoLaunchRectHolder() }
    val transitionClick = rememberVideoCardClick(
        bvid = bvid,
        transitionScene = transitionScene,
        title = title,
        creatorName = creatorName,
        creatorId = creatorId,
        creatorAvatar = creatorAvatar,
        coverUrl = coverUrl,
        publishedAtEpochSeconds = publishedAtEpochSeconds,
        viewCount = viewCount,
        widthDp = coverWidthDp,
        heightDp = coverHeightDp,
        resolutionMultiplier = 1.25f,
        minEdgePx = 360,
        preserveAspectRatio = false,
        launchRectProvider = boundsRef::launchRect,
        preferBottomReveal = true,
        onClick = onClick,
    )
    val effectiveClick = if (enableVideoTransition) transitionClick else onClick
    var showOptions by remember(bvid) { mutableStateOf(false) }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = effectiveClick)
            .padding(start = 14.dp, end = 6.dp, top = 7.dp, bottom = 7.dp),
        verticalAlignment = rowAlignment,
    ) {
        if (leadingContent != null) {
            leadingContent()
            Spacer(Modifier.width(12.dp))
        }
        SharedVideoCover(
            coverUrl = coverUrl,
            widthDp = coverWidthDp,
            heightDp = coverHeightDp,
            shape = COMPACT_VIDEO_COVER_SHAPE,
            resolutionMultiplier = 1.25f,
            minEdgePx = 360,
            durationText = durationText,
            compactBadge = true,
            overlayContent = coverOverlay,
            modifier = Modifier
                .width(coverWidthDp)
                .border(0.5.dp, colors.outline.copy(alpha = 0.25f), COMPACT_VIDEO_COVER_SHAPE)
                .then(if (enableVideoTransition) Modifier.onPlaced { boundsRef.coordinates = it } else Modifier),
        )
        Spacer(Modifier.width(11.dp))
        Column(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = coverHeightDp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            FadingTitle(
                text = title,
                maxLines = 2,
                fontSize = 14.sp,
                lineHeight = 19.sp,
                fontWeight = FontWeight.Medium,
                color = titleColor,
                modifier = Modifier.padding(end = if (trailingContent == null) 8.dp else 4.dp),
            )
            Column(Modifier.padding(top = 4.dp)) {
                if (middleLineText.isNotBlank()) {
                    Text(
                        text = middleLineText,
                        fontSize = 11.5.sp,
                        lineHeight = 15.sp,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (!bottomLineText.isNullOrBlank()) {
                            Text(
                                text = bottomLineText,
                                fontSize = 11.5.sp,
                                lineHeight = 15.sp,
                                color = colors.onSurfaceVariant.copy(alpha = 0.85f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        } else {
                            if (viewCount > 0L) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    CompactPlayOutlineIcon(
                                        color = colors.onSurfaceVariant.copy(alpha = 0.85f),
                                        modifier = Modifier.size(9.5.dp),
                                    )
                                    Text(
                                        text = formatViewCount(viewCount),
                                        fontSize = 11.5.sp,
                                        lineHeight = 15.sp,
                                        color = colors.onSurfaceVariant,
                                        maxLines = 1,
                                        softWrap = false,
                                    )
                                }
                            }
                            if (danmakuCount > 0L) {
                                Text(
                                    text = "${formatViewCount(danmakuCount)} 弹幕",
                                    fontSize = 11.5.sp,
                                    lineHeight = 15.sp,
                                    color = colors.onSurfaceVariant,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                    if (showMoreButton && trailingContent == null) {
                        IconButton(
                            onClick = { showOptions = true },
                            modifier = Modifier.size(28.dp),
                        ) {
                            Icon(
                                imageVector = SmdafIcons.MoreVertical,
                                contentDescription = "视频选项",
                                modifier = Modifier.size(17.dp),
                                tint = colors.onSurfaceVariant.copy(alpha = 0.78f),
                            )
                        }
                    }
                }
            }
        }
        if (trailingContent != null) {
            trailingContent()
        }
    }

    if (showOptions) {
        VideoCardOptionsSheet(
            bvid = bvid,
            title = title,
            creatorName = creatorName,
            creatorId = creatorId,
            coverUrl = coverUrl,
            durationText = durationText,
            publishedAtEpochSeconds = publishedAtEpochSeconds,
            onCreatorClick = onCreatorClick,
            onDismiss = { showOptions = false },
            dangerActionLabel = removeActionLabel,
            onDangerAction = onRemove,
            showFavoriteAction = showFavoriteAction,
        )
    }
}

@Composable
fun CompactVideoRowSkeleton(modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 7.dp),
        verticalAlignment = Alignment.Top,
    ) {
        SmdafShimmerBox(Modifier.size(COMPACT_VIDEO_COVER_W, COMPACT_VIDEO_COVER_H), COMPACT_VIDEO_COVER_SHAPE)
        Spacer(Modifier.width(11.dp))
        Column(
            modifier = Modifier
                .weight(1f)
                .height(COMPACT_VIDEO_COVER_H)
                .padding(vertical = 2.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                SmdafShimmerBox(Modifier.fillMaxWidth(0.92f).height(13.dp), RoundedCornerShape(4.dp))
                SmdafShimmerBox(Modifier.fillMaxWidth(0.64f).height(13.dp), RoundedCornerShape(4.dp))
            }
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                SmdafShimmerBox(Modifier.fillMaxWidth(0.36f).height(10.dp), RoundedCornerShape(4.dp))
                SmdafShimmerBox(Modifier.fillMaxWidth(0.52f).height(10.dp), RoundedCornerShape(4.dp))
            }
        }
    }
}

@Composable
fun CompactPlayOutlineIcon(color: Color, modifier: Modifier = Modifier) {
    Spacer(
        modifier = modifier.drawWithCache {
            val path = Path().apply {
                moveTo(size.width * 0.22f, size.height * 0.14f)
                lineTo(size.width * 0.86f, size.height * 0.50f)
                lineTo(size.width * 0.22f, size.height * 0.86f)
                close()
            }
            val stroke = Stroke(
                width = (size.width * 0.13f).coerceAtLeast(1.1f),
                join = StrokeJoin.Round,
                cap = StrokeCap.Round,
            )
            onDrawBehind { drawPath(path = path, color = color, style = stroke) }
        },
    )
}
