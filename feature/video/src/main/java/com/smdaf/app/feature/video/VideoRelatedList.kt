package com.smdaf.app.feature.video

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smdaf.app.domain.RecommendationBatch
import com.smdaf.app.domain.RecommendedVideo
import com.smdaf.app.ui.components.AuthorAvatar
import com.smdaf.app.ui.components.FadingTitle
import com.smdaf.app.ui.components.SharedVideoCover
import com.smdaf.app.ui.components.SmdafBottomSheet
import com.smdaf.app.ui.components.SmdafVerticalFeedList
import com.smdaf.app.ui.components.VideoCardOptionsSheet
import com.smdaf.app.ui.components.VideoLaunchRectHolder
import com.smdaf.app.ui.components.YouTubeVideoCard
import com.smdaf.app.ui.components.YouTubeVideoCardSkeleton
import com.smdaf.app.ui.components.rememberFeedListState
import com.smdaf.app.ui.components.rememberVideoCardClick
import com.smdaf.app.ui.designsystem.SmdafIcons
import com.smdaf.app.ui.designsystem.SmdafShimmerBox
import com.smdaf.app.ui.designsystem.withStrokeWidth
import com.smdaf.app.ui.formatViewCount
import com.smdaf.app.ui.relativePublishedTime
import com.smdaf.app.ui.theme.VideoDetailBackgroundDark
import com.smdaf.app.ui.theme.VideoDetailBackgroundLight

internal val VIDEO_DETAIL_RELATED_INFO_TOP_PADDING = 5.5.dp
internal val VIDEO_DETAIL_RELATED_INFO_BOTTOM_PADDING = 16.dp
internal val VIDEO_DETAIL_RELATED_ITEM_EXTRA_SPACING = 12.dp
private val RELATED_COMPACT_COVER_WIDTH = 148.dp
private val RELATED_COMPACT_COVER_HEIGHT = 83.dp

private val RelatedCompactTitleStyle = TextStyle(
    fontFamily = FontFamily.SansSerif,
    fontWeight = FontWeight.Medium,
    fontSize = 14.sp,
    lineHeight = 19.sp,
    letterSpacing = (-0.15).sp,
    platformStyle = PlatformTextStyle(includeFontPadding = false),
    lineHeightStyle = LineHeightStyle(
        alignment = LineHeightStyle.Alignment.Center,
        trim = LineHeightStyle.Trim.Both,
    ),
)

/**
 * 播放页下方「相关推荐」点击弹出横幅：
 * 默认收起不直接展示推荐大卡片（保持零干扰观影体验），点击后从播放器下方弹出推荐视频列表面板。
 */
@Composable
internal fun RelatedRecommendationsBanner(
    batch: RecommendationBatch?,
    loading: Boolean,
    error: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val primaryText = videoDetailPrimaryContentColor()
    val secondaryText = videoDetailSecondaryContentColor()
    val cardBg = videoDetailPageCardColor()
    val chipBg = videoDetailChipColor()
    val itemCount = batch?.items?.size ?: 0
    val bannerShape = RoundedCornerShape(12.dp)

    Surface(
        color = cardBg,
        shape = bannerShape,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .clip(bannerShape)
            .clickable(onClick = onClick),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = SmdafIcons.ListVideo.withStrokeWidth(VIDEO_DETAIL_ICON_STROKE),
                    contentDescription = null,
                    tint = primaryText.copy(alpha = 0.88f),
                    modifier = Modifier.size(17.dp),
                )
                Text(
                    text = "相关推荐",
                    fontSize = 14.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = primaryText,
                    maxLines = 1,
                )
                if (itemCount > 0) {
                    Surface(
                        color = chipBg,
                        shape = CircleShape,
                    ) {
                        Text(
                            text = "$itemCount",
                            fontSize = 11.sp,
                            lineHeight = 14.sp,
                            fontWeight = FontWeight.Medium,
                            color = secondaryText,
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                        )
                    }
                }
                Spacer(Modifier.weight(1f))
                Text(
                    text = if (error != null && batch == null) "重试" else "展开",
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    fontWeight = FontWeight.Medium,
                    color = secondaryText,
                    maxLines = 1,
                )
                Icon(
                    imageVector = SmdafIcons.ChevronRight.withStrokeWidth(VIDEO_DETAIL_ICON_STROKE),
                    contentDescription = "展开相关推荐",
                    tint = secondaryText,
                    modifier = Modifier.size(16.dp),
                )
            }
            Spacer(Modifier.height(6.dp))
            when {
                loading && batch == null -> {
                    SmdafShimmerBox(
                        shape = RoundedCornerShape(4.dp),
                        modifier = Modifier
                            .fillMaxWidth(0.52f)
                            .height(12.dp),
                    )
                }
                error != null && batch == null -> {
                    Text(
                        text = "加载失败，点击弹出并重试",
                        fontSize = 12.5.sp,
                        lineHeight = 17.sp,
                        color = secondaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                itemCount > 0 -> {
                    Text(
                        text = "点击弹出推荐视频列表",
                        fontSize = 12.5.sp,
                        lineHeight = 17.sp,
                        color = secondaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                else -> {
                    Text(
                        text = "暂无相关推荐",
                        fontSize = 12.5.sp,
                        lineHeight = 17.sp,
                        color = secondaryText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * 从播放器底部弹出的「相关推荐」面板（对齐 YouTube 底部弹层风格）：
 * 顶部带刷新与关闭操作，内容采用紧凑横向视频卡片以便在播放器下方快速浏览与选片。
 */
@Composable
internal fun RelatedRecommendationsSheet(
    parentBvid: String,
    batch: RecommendationBatch?,
    loading: Boolean,
    error: String?,
    anchorTopPx: Int?,
    onRetry: () -> Unit,
    onOpenVideo: (String, String) -> Unit,
    onOpenAuthor: ((Long, String, String) -> Unit)?,
    onDismiss: () -> Unit,
) {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val sheetBg = if (isDark) VideoDetailBackgroundDark else VideoDetailBackgroundLight
    val primaryText = videoDetailPrimaryContentColor()
    val secondaryText = videoDetailSecondaryContentColor()
    val dividerColor = videoDetailDividerColor()
    val items = batch?.items.orEmpty()
    val itemCount = items.size
    val listState = rememberFeedListState()

    SmdafBottomSheet(
        onDismissRequest = onDismiss,
        anchorTopPx = anchorTopPx,
        containerColor = sheetBg,
        scrollable = false,
    ) {
        Column(modifier = Modifier.fillMaxWidth().weight(1f, fill = true)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 8.dp, top = 2.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "相关推荐",
                    fontSize = 17.sp,
                    lineHeight = 22.sp,
                    fontWeight = FontWeight.Bold,
                    color = primaryText,
                    maxLines = 1,
                )
                if (itemCount > 0) {
                    Text(
                        text = "$itemCount",
                        fontSize = 13.sp,
                        lineHeight = 17.sp,
                        color = secondaryText,
                        maxLines = 1,
                    )
                }
                Spacer(Modifier.weight(1f))
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .clickable(enabled = !loading, onClick = onRetry),
                    contentAlignment = Alignment.Center,
                ) {
                    if (loading && batch != null) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = secondaryText,
                        )
                    } else {
                        Icon(
                            imageVector = SmdafIcons.Refresh.withStrokeWidth(VIDEO_DETAIL_ICON_STROKE),
                            contentDescription = "刷新相关推荐",
                            tint = secondaryText,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onDismiss),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = SmdafIcons.Close.withStrokeWidth(VIDEO_DETAIL_ICON_STROKE),
                        contentDescription = "关闭相关推荐",
                        tint = primaryText,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            HorizontalDivider(thickness = 0.5.dp, color = dividerColor)
            SmdafVerticalFeedList(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = true),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                blockHorizontalDragClick = false,
            ) {
                when {
                    loading && batch == null -> {
                        items(count = 6, key = { "related-compact-skeleton-$it" }) {
                            RelatedCompactVideoCardSkeleton()
                        }
                    }
                    error != null && batch == null -> {
                        item(key = "related-compact-error") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 32.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                TextButton(onClick = onRetry) {
                                    Text(
                                        text = "加载失败，点击重试",
                                        fontSize = 13.5.sp,
                                        color = secondaryText,
                                    )
                                }
                            }
                        }
                    }
                    items.isNotEmpty() -> {
                        items(
                            items = items,
                            key = { rec -> "related-compact-${rec.candidate.bvid}" },
                            contentType = { "related-compact-card" },
                        ) { rec ->
                            RelatedCompactVideoCard(
                                parentBvid = parentBvid,
                                rec = rec,
                                onOpenVideo = { videoBvid, coverUrl ->
                                    onDismiss()
                                    onOpenVideo(videoBvid, coverUrl)
                                },
                                onOpenAuthor = onOpenAuthor?.let { handler ->
                                    { mid, name, avatar ->
                                        onDismiss()
                                        handler(mid, name, avatar)
                                    }
                                },
                            )
                        }
                    }
                    else -> {
                        item(key = "related-empty") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 36.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "暂无相关推荐",
                                    fontSize = 13.5.sp,
                                    color = secondaryText,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RelatedCompactVideoCard(
    parentBvid: String,
    rec: RecommendedVideo,
    onOpenVideo: (String, String) -> Unit,
    onOpenAuthor: ((Long, String, String) -> Unit)?,
) {
    val video = rec.candidate
    val titleColor = videoDetailTitleColor()
    val metaColor = videoDetailSecondaryContentColor()
    val borderColor = videoDetailDividerColor().copy(alpha = 0.65f)
    val coverBoundsRef = remember(video.bvid) { VideoLaunchRectHolder() }
    val handleCardClick = rememberVideoCardClick(
        bvid = video.bvid,
        transitionScene = "related:$parentBvid",
        title = video.title,
        creatorName = video.creatorName,
        creatorId = video.creatorId,
        creatorAvatar = video.creatorAvatar,
        coverUrl = video.coverUrl,
        publishedAtEpochSeconds = video.publishedAtEpochSeconds,
        viewCount = video.stat.view,
        widthDp = RELATED_COMPACT_COVER_WIDTH,
        heightDp = RELATED_COMPACT_COVER_HEIGHT,
        resolutionMultiplier = 1.25f,
        minEdgePx = 360,
        preserveAspectRatio = false,
        launchRectProvider = coverBoundsRef::launchRect,
        preferBottomReveal = true,
        onClick = { onOpenVideo(video.bvid, video.coverUrl) },
    )
    var optionsVisible by remember(video.bvid) { mutableStateOf(false) }
    val formattedViews = remember(video.stat.view) {
        if (video.stat.view > 0L) formatViewCount(video.stat.view) else ""
    }
    val formattedTime = remember(video.publishedAtEpochSeconds) {
        if (video.publishedAtEpochSeconds > 0L) relativePublishedTime(video.publishedAtEpochSeconds) else ""
    }
    val creatorClick = if (video.creatorId > 0L && onOpenAuthor != null) {
        { onOpenAuthor(video.creatorId, video.creatorName, video.creatorAvatar) }
    } else {
        null
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = handleCardClick)
            .padding(start = 2.dp, end = 0.dp, top = 5.dp, bottom = 5.dp),
        verticalAlignment = Alignment.Top,
    ) {
        SharedVideoCover(
            coverUrl = video.coverUrl,
            widthDp = RELATED_COMPACT_COVER_WIDTH,
            heightDp = RELATED_COMPACT_COVER_HEIGHT,
            shape = RoundedCornerShape(8.dp),
            durationText = video.durationText,
            compactBadge = true,
            badgePadding = 5.dp,
            modifier = Modifier
                .width(RELATED_COMPACT_COVER_WIDTH)
                .border(0.5.dp, borderColor, RoundedCornerShape(8.dp))
                .onPlaced { coverBoundsRef.coordinates = it },
        )
        Spacer(Modifier.width(11.dp))
        Column(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = RELATED_COMPACT_COVER_HEIGHT),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            FadingTitle(
                text = video.title,
                style = RelatedCompactTitleStyle,
                color = titleColor,
                maxLines = 2,
            )
            Column(
                modifier = Modifier.padding(top = 5.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                if (video.creatorName.isNotBlank()) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .then(if (creatorClick != null) Modifier.clickable(onClick = creatorClick) else Modifier),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        if (video.creatorAvatar.isNotBlank()) {
                            AuthorAvatar(avatarUrl = video.creatorAvatar, size = 16.dp)
                        }
                        Text(
                            text = video.creatorName,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            color = metaColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (formattedViews.isNotEmpty() || formattedTime.isNotEmpty()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (formattedViews.isNotEmpty()) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                RelatedPlayOutlineIcon(
                                    color = metaColor.copy(alpha = 0.88f),
                                    modifier = Modifier.size(9.dp),
                                )
                                Text(
                                    text = formattedViews,
                                    fontSize = 11.5.sp,
                                    lineHeight = 15.sp,
                                    color = metaColor,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                        if (formattedTime.isNotEmpty()) {
                            Text(
                                text = formattedTime,
                                fontSize = 11.5.sp,
                                lineHeight = 15.sp,
                                color = metaColor,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }
        }
        IconButton(
            onClick = { optionsVisible = true },
            modifier = Modifier.size(30.dp),
        ) {
            Icon(
                imageVector = SmdafIcons.MoreVertical,
                contentDescription = "更多选项",
                tint = metaColor,
                modifier = Modifier.size(17.dp),
            )
        }
    }

    if (optionsVisible) {
        VideoCardOptionsSheet(
            bvid = video.bvid,
            title = video.title,
            creatorName = video.creatorName,
            creatorId = video.creatorId,
            coverUrl = video.coverUrl,
            durationText = video.durationText,
            publishedAtEpochSeconds = video.publishedAtEpochSeconds,
            onCreatorClick = creatorClick,
            onDismiss = { optionsVisible = false },
        )
    }
}

@Composable
private fun RelatedPlayOutlineIcon(
    color: Color,
    modifier: Modifier = Modifier,
) {
    Spacer(
        modifier = modifier.drawWithCache {
            val w = size.width
            val h = size.height
            val path = Path().apply {
                moveTo(w * 0.22f, h * 0.14f)
                lineTo(w * 0.86f, h * 0.50f)
                lineTo(w * 0.22f, h * 0.86f)
                close()
            }
            val stroke = Stroke(
                width = (w * 0.13f).coerceAtLeast(1.1f),
                join = StrokeJoin.Round,
                cap = StrokeCap.Round,
            )
            onDrawBehind {
                drawPath(path = path, color = color, style = stroke)
            }
        },
    )
}

@Composable
private fun RelatedCompactVideoCardSkeleton() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp, vertical = 5.dp),
        verticalAlignment = Alignment.Top,
    ) {
        SmdafShimmerBox(
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier.size(RELATED_COMPACT_COVER_WIDTH, RELATED_COMPACT_COVER_HEIGHT),
        )
        Spacer(Modifier.width(11.dp))
        Column(
            modifier = Modifier
                .weight(1f)
                .height(RELATED_COMPACT_COVER_HEIGHT)
                .padding(vertical = 2.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                SmdafShimmerBox(shape = RoundedCornerShape(4.dp), modifier = Modifier.fillMaxWidth(0.92f).height(13.dp))
                SmdafShimmerBox(shape = RoundedCornerShape(4.dp), modifier = Modifier.fillMaxWidth(0.64f).height(13.dp))
            }
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                SmdafShimmerBox(shape = RoundedCornerShape(4.dp), modifier = Modifier.fillMaxWidth(0.42f).height(11.dp))
                SmdafShimmerBox(shape = RoundedCornerShape(4.dp), modifier = Modifier.fillMaxWidth(0.55f).height(10.dp))
            }
        }
    }
}

/**
 * 播放页下方竖向相关推荐视频列表（保留通用全宽流式扩展供复用）。
 */
internal fun LazyListScope.relatedVideoItems(
    parentBvid: String = "",
    batch: RecommendationBatch?,
    loading: Boolean,
    error: String?,
    onRetry: () -> Unit,
    onOpenVideo: (String, String) -> Unit,
    onOpenAuthor: ((Long, String, String) -> Unit)? = null,
) {
    val items = batch?.items.orEmpty()
    when {
        loading && batch == null -> {
            items(count = 3, key = { "related-skeleton-$it" }) {
                val relatedBackgroundColor = if (MaterialTheme.colorScheme.background.luminance() < 0.5f) {
                    VideoDetailBackgroundDark
                } else {
                    VideoDetailBackgroundLight
                }
                YouTubeVideoCardSkeleton(
                    containerColor = relatedBackgroundColor,
                    shape = RectangleShape,
                    infoTopPadding = VIDEO_DETAIL_RELATED_INFO_TOP_PADDING,
                    infoBottomPadding = VIDEO_DETAIL_RELATED_INFO_BOTTOM_PADDING,
                    modifier = Modifier.padding(bottom = VIDEO_DETAIL_RELATED_ITEM_EXTRA_SPACING),
                )
            }
        }
        error != null && batch == null -> {
            item(key = "related-error") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 18.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    TextButton(onClick = onRetry) {
                        Text(
                            text = "加载失败，点击重试",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        items.isNotEmpty() -> {
            items(
                items = items,
                key = { rec -> "related-${rec.candidate.bvid}" },
                contentType = { "youtube-video-card" },
            ) { rec ->
                val video = rec.candidate
                val relatedBackgroundColor = if (MaterialTheme.colorScheme.background.luminance() < 0.5f) {
                    VideoDetailBackgroundDark
                } else {
                    VideoDetailBackgroundLight
                }
                YouTubeVideoCard(
                    bvid = video.bvid,
                    title = video.title,
                    creatorName = video.creatorName,
                    creatorId = video.creatorId,
                    creatorAvatar = video.creatorAvatar,
                    coverUrl = video.coverUrl,
                    durationText = video.durationText,
                    publishedAtEpochSeconds = video.publishedAtEpochSeconds,
                    viewCount = video.stat.view,
                    transitionScene = "related:$parentBvid",
                    onClick = { onOpenVideo(video.bvid, video.coverUrl) },
                    onCreatorClick = if (video.creatorId > 0L && onOpenAuthor != null) {
                        { onOpenAuthor(video.creatorId, video.creatorName, video.creatorAvatar) }
                    } else {
                        null
                    },
                    containerColor = relatedBackgroundColor,
                    shape = RectangleShape,
                    infoTopPadding = VIDEO_DETAIL_RELATED_INFO_TOP_PADDING,
                    infoBottomPadding = VIDEO_DETAIL_RELATED_INFO_BOTTOM_PADDING,
                    titleColor = videoDetailTitleColor(),
                    metaColor = videoDetailSecondaryContentColor(),
                    modifier = Modifier.padding(bottom = VIDEO_DETAIL_RELATED_ITEM_EXTRA_SPACING),
                )
            }
        }
    }
}

internal fun formatRelatedVideoMeta(
    viewCount: Long,
    publishedAtEpochSeconds: Long,
): String = buildString {
    if (viewCount > 0L) {
        append("${formatViewCount(viewCount)} 播放")
    }
    if (publishedAtEpochSeconds > 0L) {
        if (isNotEmpty()) append(" · ")
        append(relativePublishedTime(publishedAtEpochSeconds))
    }
}
