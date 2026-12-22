package com.smdaf.app.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.composables.icons.lucide.Lucide
import com.composables.icons.lucide.Zap
import com.smdaf.app.domain.SearchCreator
import com.smdaf.app.domain.SearchVideo
import com.smdaf.app.ui.designsystem.LocalSmdafShimmer
import com.smdaf.app.ui.designsystem.SmdafIcons
import com.smdaf.app.ui.designsystem.SmdafShimmerBox
import com.smdaf.app.ui.formatViewCount
import com.smdaf.app.ui.relativePublishedTime
import com.smdaf.app.ui.theme.FollowPillContainerDark
import com.smdaf.app.ui.theme.FollowPillContainerLight
import com.smdaf.app.ui.theme.FollowPillContentDark
import com.smdaf.app.ui.theme.FollowPillContentLight
import com.smdaf.app.ui.theme.fixedControlSp
import com.valentinilk.shimmer.ShimmerBounds
import com.valentinilk.shimmer.rememberShimmer

private const val SearchCoverAspectRatio = 16f / 9f
private val SearchCoverShape = RoundedCornerShape(4.dp)
private val SearchAvatarSize = 48.dp
private val SearchFollowWidth = 66.dp
private val SearchFollowHeight = 30.dp
private val SearchCardPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
private val SearchGroupedCardInset = 8.dp
private val SearchGroupedCardPadding = PaddingValues(horizontal = SearchGroupedCardInset, vertical = 13.dp)
private val SearchCardContentGap = 11.dp
private val SearchVideoCardContentGap = 9.dp
private val SearchSkeletonLineShape = RoundedCornerShape(4.dp)
private val SearchWordSeparator = Regex("[\\s\\p{Z}]+")

private fun searchCoverWidth(cardWidth: Dp): Dp = (cardWidth - SearchGroupedCardInset * 2) * 0.47f

fun highlightSearchKeyword(text: String, query: String, highlightColor: Color): AnnotatedString {
    val words = query.split(SearchWordSeparator).filter(String::isNotEmpty).distinct()
    if (words.isEmpty()) return AnnotatedString(text)
    val highlights = BooleanArray(text.length)
    for (word in words) {
        var match = text.indexOf(word, ignoreCase = true)
        while (match >= 0) {
            highlights.fill(true, fromIndex = match, toIndex = match + word.length)
            match = text.indexOf(word, startIndex = match + 1, ignoreCase = true)
        }
    }
    return buildAnnotatedString {
        append(text)
        val style = SpanStyle(color = highlightColor)
        var start = 0
        while (start < highlights.size) {
            if (!highlights[start]) {
                start++
                continue
            }
            var end = start + 1
            while (end < highlights.size && highlights[end]) end++
            addStyle(style, start, end)
            start = end
        }
    }
}

@Composable
fun BiliSearchVideoCard(
    video: SearchVideo,
    query: String,
    transitionScene: String,
    onClick: () -> Unit,
    onCreatorClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) = BoxWithConstraints(modifier.fillMaxWidth()) {
    val colors = MaterialTheme.colorScheme
    val coverWidth = searchCoverWidth(maxWidth)
    val coverHeight = coverWidth / SearchCoverAspectRatio
    val coverBounds = remember(video.bvid) { VideoLaunchRectHolder() }
    val openVideo = rememberVideoCardClick(
        bvid = video.bvid,
        transitionScene = transitionScene,
        title = video.title,
        creatorName = video.creatorName,
        creatorId = video.creatorId,
        creatorAvatar = video.creatorAvatar,
        coverUrl = video.coverUrl,
        publishedAtEpochSeconds = video.publishedAtEpochSeconds,
        viewCount = video.viewCount,
        widthDp = coverWidth,
        heightDp = coverHeight,
        resolutionMultiplier = 1f,
        minEdgePx = 0,
        preserveAspectRatio = false,
        launchRectProvider = coverBounds::launchRect,
        preferBottomReveal = true,
        onClick = onClick,
    )
    val title = remember(video.title, query, colors.primary) {
        highlightSearchKeyword(video.title, query, colors.primary)
    }
    val published = remember(video.publishedText, video.publishedAtEpochSeconds) {
        video.publishedText.ifBlank {
            if (video.publishedAtEpochSeconds > 0) relativePublishedTime(video.publishedAtEpochSeconds) else ""
        }
    }
    val views = formatViewCount(video.viewCount)
    val stats = if (published.isBlank()) views else "$views · $published"
    var showOptions by remember(video.bvid) { mutableStateOf(false) }
    val typography = MaterialTheme.typography
    val metaStyle = typography.bodySmall.copy(fontSize = 11.sp, lineHeight = 14.sp)
    SearchCardFrame(
        modifier = Modifier.clickable(onClick = openVideo),
        contentPadding = SearchGroupedCardPadding,
        contentGap = SearchVideoCardContentGap,
    ) {
        SharedVideoCover(
            coverUrl = video.coverUrl,
            widthDp = coverWidth,
            heightDp = coverHeight,
            shape = SearchCoverShape,
            aspectRatio = SearchCoverAspectRatio,
            durationText = video.durationText,
            compactBadge = true,
            modifier = Modifier.width(coverWidth).onPlaced { coverBounds.coordinates = it },
        )
        Column(
            modifier = Modifier.weight(1f).heightIn(min = coverHeight),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                FadingTitle(
                    text = title,
                    style = typography.bodyMedium.copy(fontSize = 13.sp, lineHeight = 17.sp),
                    color = colors.onSurface,
                    maxLines = 2,
                )
                if (video.badges.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        video.badges.forEach { badge -> SearchBadge(badge, colors.primary) }
                    }
                }
            }
            Column(Modifier.padding(top = 3.dp)) {
                val creatorModifier = if (onCreatorClick == null) {
                    Modifier
                } else {
                    Modifier.clip(SearchCoverShape).clickable(onClick = onCreatorClick)
                }
                Text(
                    text = video.creatorName,
                    modifier = creatorModifier,
                    style = metaStyle,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = stats,
                        modifier = Modifier.weight(1f)
                            .clearAndSetSemantics { contentDescription = "播放量 $stats" },
                        style = metaStyle,
                        color = colors.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    IconButton(onClick = { showOptions = true }, modifier = Modifier.size(22.dp, 20.dp)) {
                        Icon(
                            imageVector = SmdafIcons.MoreVertical,
                            contentDescription = "视频选项",
                            tint = colors.onSurfaceVariant.copy(alpha = 0.8f),
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
        }
    }
    if (showOptions) {
        VideoCardOptionsSheet(
            bvid = video.bvid,
            title = video.title,
            creatorName = video.creatorName,
            creatorId = video.creatorId,
            coverUrl = video.coverUrl,
            durationText = video.durationText,
            publishedAtEpochSeconds = video.publishedAtEpochSeconds,
            onCreatorClick = onCreatorClick,
            onDismiss = { showOptions = false },
        )
    }
}

@Composable
fun BiliSearchCreatorCard(
    creator: SearchCreator,
    query: String,
    isFollowing: Boolean,
    isFollowLoading: Boolean,
    onClick: () -> Unit,
    onFollowClick: () -> Unit,
    modifier: Modifier = Modifier,
    inlineResult: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography
    val isDark = colors.background.luminance() < 0.5f
    val name = remember(creator.name, query, colors.primary) {
        highlightSearchKeyword(creator.name, query, colors.primary)
    }
    val verificationColor = when (creator.officialType) {
        0 -> Color(0xFFFFB11B)
        1 -> Color(0xFF4C9BFF)
        else -> null
    }
    SearchCardFrame(
        modifier = modifier.clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
        contentPadding = if (inlineResult) SearchGroupedCardPadding else SearchCardPadding,
    ) {
        Box(Modifier.size(SearchAvatarSize)) {
            AuthorAvatar(creator.avatarUrl, SearchAvatarSize)
            if (verificationColor != null) {
                Box(
                    modifier = Modifier.align(Alignment.BottomEnd).size(16.dp)
                        .clip(CircleShape).background(verificationColor),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Lucide.Zap,
                        contentDescription = if (creator.officialType == 0) "个人认证" else "机构认证",
                        tint = Color.White,
                        modifier = Modifier.size(10.dp),
                    )
                }
            }
        }
        Column(
            modifier = Modifier.weight(1f).heightIn(min = SearchAvatarSize),
            verticalArrangement = Arrangement.Center,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Text(
                    text = name,
                    style = typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = if (creator.isVip) colors.primary else colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (creator.level in 1..6) SearchBadge("Lv${creator.level}", colors.onSurfaceVariant)
            }
            Text(
                text = "${formatViewCount(creator.followerCount)}粉丝 · ${formatViewCount(creator.videoCount.toLong())}个视频",
                style = typography.bodySmall,
                color = colors.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 3.dp),
            )
            val description = creator.officialVerify.ifBlank { creator.sign }
            if (description.isNotBlank()) {
                Text(
                    text = description,
                    style = typography.bodySmall,
                    color = colors.onSurfaceVariant.copy(alpha = 0.82f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        // 与视频详情页关注胶囊一致：未关注为高对比中性实心胶囊（浅色近黑、深色浅白），已关注为描边弱化胶囊。
        val followContainer = when {
            isFollowing -> colors.surfaceVariant.copy(alpha = 0.55f)
            isDark -> FollowPillContainerDark
            else -> FollowPillContainerLight
        }
        val followContentColor = when {
            isFollowing -> colors.onSurfaceVariant
            isDark -> FollowPillContentDark
            else -> FollowPillContentLight
        }
        Surface(
            onClick = onFollowClick,
            enabled = !isFollowLoading,
            shape = CircleShape,
            color = followContainer,
            contentColor = followContentColor,
            border = if (isFollowing) BorderStroke(0.75.dp, colors.outline.copy(alpha = 0.8f)) else null,
            modifier = Modifier.width(SearchFollowWidth).height(SearchFollowHeight),
        ) {
            Box(contentAlignment = Alignment.Center) {
                if (isFollowLoading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(13.dp),
                        color = followContentColor,
                        strokeWidth = 2.dp,
                    )
                } else {
                    Text(
                        text = if (isFollowing) "已关注" else "+ 关注",
                        style = typography.labelMedium.copy(
                            fontSize = fixedControlSp(12f),
                            lineHeight = fixedControlSp(15f),
                        ),
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
        }
    }
}

@Composable
private fun SearchBadge(text: String, color: Color, shape: RoundedCornerShape = RoundedCornerShape(3.dp)) {
    Surface(
        shape = shape,
        color = Color.Transparent,
        contentColor = color,
        border = BorderStroke(0.5.dp, color.copy(alpha = 0.45f)),
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 3.5.dp, vertical = 1.dp),
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = fixedControlSp(9.5f),
                lineHeight = fixedControlSp(11f),
            ),
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun SearchCardFrame(
    modifier: Modifier,
    verticalAlignment: Alignment.Vertical = Alignment.Top,
    contentPadding: PaddingValues = SearchCardPadding,
    contentGap: Dp = SearchCardContentGap,
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(contentPadding),
        horizontalArrangement = Arrangement.spacedBy(contentGap),
        verticalAlignment = verticalAlignment,
        content = content,
    )
}

@Composable
fun BiliSearchSkeletons(content: @Composable () -> Unit) {
    val shimmer = LocalSmdafShimmer.current ?: rememberShimmer(shimmerBounds = ShimmerBounds.Window)
    CompositionLocalProvider(LocalSmdafShimmer provides shimmer, content = content)
}

@Composable
fun BiliSearchVideoCardSkeleton(modifier: Modifier = Modifier) = BoxWithConstraints(modifier.fillMaxWidth()) {
    val coverWidth = searchCoverWidth(maxWidth)
    val coverHeight = coverWidth / SearchCoverAspectRatio
    SearchCardFrame(
        modifier = Modifier,
        contentPadding = SearchGroupedCardPadding,
        contentGap = SearchVideoCardContentGap,
    ) {
        SmdafShimmerBox(Modifier.size(coverWidth, coverHeight), shape = SearchCoverShape)
        Column(
            modifier = Modifier.weight(1f).height(coverHeight).padding(vertical = 2.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                SmdafShimmerBox(Modifier.fillMaxWidth(0.94f).height(12.dp), shape = SearchSkeletonLineShape)
                SmdafShimmerBox(Modifier.fillMaxWidth(0.62f).height(12.dp), shape = SearchSkeletonLineShape)
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SmdafShimmerBox(Modifier.fillMaxWidth(0.42f).height(10.dp), shape = SearchSkeletonLineShape)
                SmdafShimmerBox(Modifier.fillMaxWidth(0.58f).height(10.dp), shape = SearchSkeletonLineShape)
            }
        }
    }
}

@Composable
fun BiliSearchCreatorCardSkeleton(modifier: Modifier = Modifier) {
    SearchCardFrame(modifier, verticalAlignment = Alignment.CenterVertically) {
        SmdafShimmerBox(Modifier.size(SearchAvatarSize), shape = CircleShape)
        Column(
            modifier = Modifier.weight(1f).height(SearchAvatarSize).padding(vertical = 2.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            SmdafShimmerBox(Modifier.fillMaxWidth(0.46f).height(14.dp), shape = SearchSkeletonLineShape)
            SmdafShimmerBox(Modifier.fillMaxWidth(0.62f).height(11.dp), shape = SearchSkeletonLineShape)
            SmdafShimmerBox(Modifier.fillMaxWidth(0.78f).height(11.dp), shape = SearchSkeletonLineShape)
        }
        SmdafShimmerBox(Modifier.size(SearchFollowWidth, SearchFollowHeight), shape = CircleShape)
    }
}
