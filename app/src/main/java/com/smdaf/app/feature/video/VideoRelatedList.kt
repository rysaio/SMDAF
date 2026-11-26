package com.smdaf.app.feature.video

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smdaf.app.domain.RecommendationBatch
import com.smdaf.app.domain.RecommendationCandidate
import com.smdaf.app.ui.components.SizedAsyncImage
import com.smdaf.app.ui.components.VideoDurationBadge
import com.smdaf.app.ui.designsystem.SmdafShimmerBox
import com.smdaf.app.ui.formatViewCount
import com.smdaf.app.ui.relativePublishedTime

/**
 * 播放页下方竖向相关推荐视频列表：
 * 直接平铺视频条目，无外框、无徽标气泡、无附加说明语。
 */
internal fun LazyListScope.relatedVideoItems(
    batch: RecommendationBatch?,
    loading: Boolean,
    error: String?,
    onRetry: () -> Unit,
    onOpenVideo: (String, String) -> Unit,
) {
    val items = batch?.items.orEmpty()
    when {
        loading && batch == null -> {
            items(count = 4, key = { "related-skeleton-$it" }) { index ->
                RelatedVideoSkeletonRow(showDivider = index < 3)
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
            itemsIndexed(
                items = items,
                key = { _, rec -> "related-${rec.candidate.bvid}" },
            ) { index, rec ->
                RelatedVideoRow(
                    video = rec.candidate,
                    showDivider = index < items.lastIndex,
                    onClick = { onOpenVideo(rec.candidate.bvid, rec.candidate.coverUrl) },
                )
            }
        }
    }
}

@Composable
private fun RelatedVideoRow(
    video: RecommendationCandidate,
    showDivider: Boolean,
    onClick: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onClick)
                .padding(horizontal = 14.dp, vertical = 9.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Box(
                modifier = Modifier
                    .width(144.dp)
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
            ) {
                SizedAsyncImage(
                    url = video.coverUrl,
                    widthDp = 144.dp,
                    heightDp = 81.dp,
                    modifier = Modifier.fillMaxSize(),
                )
                VideoDurationBadge(
                    text = video.durationText,
                    compact = true,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(4.dp),
                )
            }
            Spacer(Modifier.width(11.dp))
            Column(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 81.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = video.title,
                    fontSize = 14.sp,
                    lineHeight = 19.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Column(modifier = Modifier.padding(top = 4.dp)) {
                    if (video.creatorName.isNotBlank()) {
                        Text(
                            text = video.creatorName,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    val meta = formatRelatedVideoMeta(
                        viewCount = video.stat.view,
                        publishedAtEpochSeconds = video.publishedAtEpochSeconds,
                    )
                    if (meta.isNotEmpty()) {
                        Text(
                            text = meta,
                            fontSize = 11.sp,
                            lineHeight = 14.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                }
            }
        }
        if (showDivider) {
            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f),
                modifier = Modifier.padding(horizontal = 14.dp),
            )
        }
    }
}

@Composable
private fun RelatedVideoSkeletonRow(showDivider: Boolean) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 9.dp),
            verticalAlignment = Alignment.Top,
        ) {
            SmdafShimmerBox(
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier
                    .width(144.dp)
                    .aspectRatio(16f / 9f),
            )
            Spacer(Modifier.width(11.dp))
            Column(
                modifier = Modifier
                    .weight(1f)
                    .height(81.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SmdafShimmerBox(
                        shape = RoundedCornerShape(4.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(14.dp),
                    )
                    SmdafShimmerBox(
                        shape = RoundedCornerShape(4.dp),
                        modifier = Modifier
                            .fillMaxWidth(0.72f)
                            .height(14.dp),
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    SmdafShimmerBox(
                        shape = RoundedCornerShape(4.dp),
                        modifier = Modifier
                            .fillMaxWidth(0.42f)
                            .height(11.dp),
                    )
                    SmdafShimmerBox(
                        shape = RoundedCornerShape(4.dp),
                        modifier = Modifier
                            .fillMaxWidth(0.55f)
                            .height(11.dp),
                    )
                }
            }
        }
        if (showDivider) {
            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f),
                modifier = Modifier.padding(horizontal = 14.dp),
            )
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
