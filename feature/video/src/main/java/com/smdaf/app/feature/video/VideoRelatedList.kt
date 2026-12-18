package com.smdaf.app.feature.video

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smdaf.app.domain.RecommendationBatch
import com.smdaf.app.ui.components.YouTubeVideoCard
import com.smdaf.app.ui.components.YouTubeVideoCardSkeleton
import com.smdaf.app.ui.formatViewCount
import com.smdaf.app.ui.relativePublishedTime
import com.smdaf.app.ui.theme.VideoDetailBackgroundDark
import com.smdaf.app.ui.theme.VideoDetailBackgroundLight

internal val VIDEO_DETAIL_RELATED_INFO_TOP_PADDING = 5.5.dp
internal val VIDEO_DETAIL_RELATED_INFO_BOTTOM_PADDING = 16.dp
internal val VIDEO_DETAIL_RELATED_ITEM_EXTRA_SPACING = 12.dp

/**
 * 播放页下方竖向相关推荐视频列表：
 * 与视频详情页统一底色、平铺无圆角卡片边框，直接衔接详情信息流。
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
                    // 推荐标题/元信息与上方详情区共用同一套中性黑灰（#0F0F0F / #606060），避免标题比主标题浅一档发灰。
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
