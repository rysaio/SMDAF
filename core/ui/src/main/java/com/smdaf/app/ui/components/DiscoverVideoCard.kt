package com.smdaf.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smdaf.app.ui.designsystem.LocalSmdafShimmer
import com.smdaf.app.ui.designsystem.SmdafIcons
import com.smdaf.app.ui.designsystem.SmdafShimmerBox
import com.smdaf.app.ui.formatViewCount
import com.smdaf.app.ui.relativePublishedTime
import com.smdaf.app.ui.theme.DiscoverCardMetaDark
import com.smdaf.app.ui.theme.DiscoverCardMetaLight
import com.smdaf.app.ui.theme.DiscoverCardSurfaceDark
import com.smdaf.app.ui.theme.DiscoverCardSurfaceLight
import com.smdaf.app.ui.theme.DiscoverCardTitleDark
import com.smdaf.app.ui.theme.DiscoverCardTitleLight
import com.smdaf.app.ui.theme.DiscoverFeedBackgroundDark
import com.smdaf.app.ui.theme.DiscoverFeedBackgroundLight
import com.valentinilk.shimmer.ShimmerBounds
import com.valentinilk.shimmer.rememberShimmer

private val DiscoverCardShape = RoundedCornerShape(
    topStart = 0.dp,
    topEnd = 0.dp,
    bottomStart = 16.dp,
    bottomEnd = 16.dp,
)

private val DISCOVER_AVATAR_SIZE = 38.dp
private val DISCOVER_HORIZONTAL_PADDING = 16.dp
private val DISCOVER_COVER_TO_TITLE_SPACING = 15.dp
private val DISCOVER_TITLE_TO_META_SPACING = 13.dp
private val DISCOVER_BOTTOM_PADDING = 18.dp
private val DISCOVER_AVATAR_TO_META_SPACING = 10.dp
private val DISCOVER_META_LINE_SPACING = 4.dp

private val DiscoverPlatformTextStyle = PlatformTextStyle(includeFontPadding = false)
private val DiscoverLineHeightStyle = LineHeightStyle(
    alignment = LineHeightStyle.Alignment.Center,
    trim = LineHeightStyle.Trim.Both,
)

private val DiscoverTitleTextStyle = TextStyle(
    fontFamily = FontFamily.SansSerif,
    fontWeight = FontWeight.SemiBold,
    fontSize = 16.sp,
    lineHeight = 22.sp,
    letterSpacing = 0.sp,
    platformStyle = DiscoverPlatformTextStyle,
    lineHeightStyle = DiscoverLineHeightStyle,
)

private val DiscoverCreatorTextStyle = TextStyle(
    fontFamily = FontFamily.SansSerif,
    fontWeight = FontWeight.Normal,
    fontSize = 13.5.sp,
    lineHeight = 17.sp,
    letterSpacing = 0.sp,
    platformStyle = DiscoverPlatformTextStyle,
    lineHeightStyle = DiscoverLineHeightStyle,
)

private val DiscoverStatsTextStyle = TextStyle(
    fontFamily = FontFamily.SansSerif,
    fontWeight = FontWeight.Normal,
    fontSize = 13.sp,
    lineHeight = 17.sp,
    letterSpacing = 0.sp,
    platformStyle = DiscoverPlatformTextStyle,
    lineHeightStyle = DiscoverLineHeightStyle,
)

/** 发现页画布底色（深色模式 `#0F0F0F`，浅色模式 `#F2F2F4`）。 */
@Composable
fun discoverFeedBackgroundColor(): Color {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    return if (isDark) DiscoverFeedBackgroundDark else DiscoverFeedBackgroundLight
}

/** 发现页视频卡片容器底色（深色模式 `#212121`，浅色模式 `#FFFFFF`）。 */
@Composable
fun discoverVideoCardContainerColor(): Color {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    return if (isDark) DiscoverCardSurfaceDark else DiscoverCardSurfaceLight
}

/**
 * 发现页专用全宽视频卡片：
 * - 上部：全宽 `16:9` 封面 + 右下角半透胶囊时长角标；
 * - 下部：整行标题置顶 -> 宽松留白 -> 左下 38dp 圆形 UP 头像 + 双行元信息（UP 名称 / 空心播放三角、播放量与发布时间）+ 右侧横向三点菜单；
 * - 容器：底部双圆角 `16.dp` 浮于发现页画布之上，不含点赞/评论/收藏操作按钮。
 */
@Composable
fun DiscoverVideoCard(
    bvid: String,
    title: String,
    creatorName: String,
    creatorId: Long,
    creatorAvatar: String,
    coverUrl: String,
    durationText: String,
    publishedAtEpochSeconds: Long,
    viewCount: Long,
    transitionScene: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onCreatorClick: (() -> Unit)? = null,
    containerColor: Color = discoverVideoCardContainerColor(),
) {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val titleColor = if (isDark) DiscoverCardTitleDark else DiscoverCardTitleLight
    val metaColor = if (isDark) DiscoverCardMetaDark else DiscoverCardMetaLight
    val moreIconTint = if (isDark) Color(0xFFEAEAEA) else Color(0xFF1A1A1A)

    val containerWidthPx = videoCoverContainerWidthPx()
    val screenWidth = videoCardCoverWidth()
    val coverHeight = screenWidth / YOUTUBE_CARD_COVER_ASPECT_RATIO
    val coverSpec = remember(coverUrl, containerWidthPx) {
        resolveVideoCoverSpec(url = coverUrl, containerWidthPx = containerWidthPx)
    }
    val coverBoundsRef = remember(bvid) { VideoLaunchRectHolder() }
    val handleCardClick = rememberVideoCardClick(
        bvid = bvid,
        transitionScene = transitionScene,
        title = title,
        creatorName = creatorName,
        creatorId = creatorId,
        creatorAvatar = creatorAvatar,
        coverUrl = coverUrl,
        publishedAtEpochSeconds = publishedAtEpochSeconds,
        viewCount = viewCount,
        widthDp = screenWidth,
        heightDp = coverHeight,
        resolutionMultiplier = VIDEO_COVER_RESOLUTION_MULTIPLIER,
        minEdgePx = VIDEO_COVER_MIN_EDGE_PX,
        preserveAspectRatio = true,
        coverCacheKeyOverride = coverSpec.url,
        launchRectProvider = coverBoundsRef::launchRect,
        onClick = onClick,
    )
    var optionsSheetVisible by remember(bvid) { mutableStateOf(false) }
    val formattedViews = remember(viewCount) {
        if (viewCount > 0L) formatViewCount(viewCount) else ""
    }
    val formattedTime = remember(publishedAtEpochSeconds) {
        if (publishedAtEpochSeconds > 0L) relativePublishedTime(publishedAtEpochSeconds) else ""
    }
    val cleanCreator = remember(creatorName) { creatorName.trim() }

    Surface(
        onClick = handleCardClick,
        color = containerColor,
        shape = DiscoverCardShape,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            SharedVideoCover(
                coverUrl = coverUrl,
                widthDp = screenWidth,
                heightDp = coverHeight,
                shape = RectangleShape,
                aspectRatio = YOUTUBE_CARD_COVER_ASPECT_RATIO,
                contentScale = ContentScale.Fit,
                containerColor = Color.Black,
                resolutionMultiplier = VIDEO_COVER_RESOLUTION_MULTIPLIER,
                minEdgePx = VIDEO_COVER_MIN_EDGE_PX,
                durationText = "",
                imageSpecOverride = coverSpec,
                overlayContent = if (durationText.isNotBlank()) {
                    {
                        DiscoverDurationBadge(
                            text = durationText,
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(10.dp),
                        )
                    }
                } else {
                    null
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .onPlaced { coverBoundsRef.coordinates = it },
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = DISCOVER_HORIZONTAL_PADDING,
                        end = DISCOVER_HORIZONTAL_PADDING,
                        top = DISCOVER_COVER_TO_TITLE_SPACING,
                        bottom = DISCOVER_BOTTOM_PADDING,
                    ),
            ) {
                Text(
                    text = title,
                    style = DiscoverTitleTextStyle,
                    color = titleColor,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth(),
                )

                Spacer(Modifier.height(DISCOVER_TITLE_TO_META_SPACING))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .then(
                                if (onCreatorClick != null && creatorId > 0L) {
                                    Modifier.clickable(onClick = onCreatorClick)
                                } else {
                                    Modifier
                                },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        AuthorAvatar(
                            avatarUrl = creatorAvatar,
                            size = DISCOVER_AVATAR_SIZE,
                        )
                    }

                    Spacer(Modifier.width(DISCOVER_AVATAR_TO_META_SPACING))

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(DISCOVER_META_LINE_SPACING),
                    ) {
                        if (cleanCreator.isNotEmpty()) {
                            Text(
                                text = cleanCreator,
                                style = DiscoverCreatorTextStyle,
                                color = metaColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (formattedViews.isNotEmpty() || formattedTime.isNotEmpty()) {
                            DiscoverVideoStatsRow(
                                formattedViews = formattedViews,
                                formattedTime = formattedTime,
                                metaColor = metaColor,
                            )
                        }
                    }

                    IconButton(
                        onClick = { optionsSheetVisible = true },
                        modifier = Modifier.size(34.dp),
                    ) {
                        Icon(
                            imageVector = SmdafIcons.MoreHorizontal,
                            contentDescription = "更多选项",
                            tint = moreIconTint,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }
    }

    if (optionsSheetVisible) {
        VideoCardOptionsSheet(
            bvid = bvid,
            title = title,
            creatorName = creatorName,
            creatorId = creatorId,
            coverUrl = coverUrl,
            durationText = durationText,
            publishedAtEpochSeconds = publishedAtEpochSeconds,
            onCreatorClick = onCreatorClick,
            onDismiss = { optionsSheetVisible = false },
        )
    }
}

@Composable
private fun DiscoverDurationBadge(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = text,
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(Color.Black.copy(alpha = 0.72f))
            .padding(horizontal = 7.dp, vertical = 3.dp),
        color = Color.White,
        fontSize = 11.5.sp,
        lineHeight = 13.5.sp,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        softWrap = false,
    )
}

@Composable
private fun DiscoverVideoStatsRow(
    formattedViews: String,
    formattedTime: String,
    metaColor: Color,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (formattedViews.isNotEmpty()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                DiscoverPlayOutlineIcon(
                    color = metaColor,
                    modifier = Modifier.size(10.dp),
                )
                Text(
                    text = formattedViews,
                    style = DiscoverStatsTextStyle,
                    color = metaColor,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
        if (formattedTime.isNotEmpty()) {
            Text(
                text = formattedTime,
                style = DiscoverStatsTextStyle,
                color = metaColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun DiscoverPlayOutlineIcon(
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

/** 与 [DiscoverVideoCard] 等比例的发现页加载骨架卡片。 */
@Composable
fun DiscoverVideoCardSkeleton(
    modifier: Modifier = Modifier,
    containerColor: Color = discoverVideoCardContainerColor(),
) {
    val sharedShimmer = LocalSmdafShimmer.current ?: rememberShimmer(shimmerBounds = ShimmerBounds.Window)
    CompositionLocalProvider(LocalSmdafShimmer provides sharedShimmer) {
        Surface(
            color = containerColor,
            shape = DiscoverCardShape,
            modifier = modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                SmdafShimmerBox(
                    shape = RectangleShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(YOUTUBE_CARD_COVER_ASPECT_RATIO),
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(
                            start = DISCOVER_HORIZONTAL_PADDING,
                            end = DISCOVER_HORIZONTAL_PADDING,
                            top = DISCOVER_COVER_TO_TITLE_SPACING,
                            bottom = DISCOVER_BOTTOM_PADDING,
                        ),
                ) {
                    SmdafShimmerBox(
                        shape = RoundedCornerShape(4.dp),
                        modifier = Modifier
                            .fillMaxWidth(0.84f)
                            .height(17.dp),
                    )
                    Spacer(Modifier.height(DISCOVER_TITLE_TO_META_SPACING))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SmdafShimmerBox(
                            shape = CircleShape,
                            modifier = Modifier.size(DISCOVER_AVATAR_SIZE),
                        )
                        Spacer(Modifier.width(DISCOVER_AVATAR_TO_META_SPACING))
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            SmdafShimmerBox(
                                shape = RoundedCornerShape(4.dp),
                                modifier = Modifier
                                    .fillMaxWidth(0.36f)
                                    .height(13.dp),
                            )
                            SmdafShimmerBox(
                                shape = RoundedCornerShape(4.dp),
                                modifier = Modifier
                                    .fillMaxWidth(0.46f)
                                    .height(12.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
