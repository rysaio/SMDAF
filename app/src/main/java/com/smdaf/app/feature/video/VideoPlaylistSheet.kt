package com.smdaf.app.feature.video

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smdaf.app.domain.PlaybackPlaylist
import com.smdaf.app.domain.PlaylistItem
import com.smdaf.app.domain.RecommendationBatch
import com.smdaf.app.domain.RecommendedVideo
import com.smdaf.app.domain.VideoSeasonInfo
import com.smdaf.app.ui.components.MessagePanel
import com.smdaf.app.ui.components.SizedAsyncImage
import com.smdaf.app.ui.components.VideoDurationBadge
import com.smdaf.app.ui.designsystem.SmdafFlatCard
import com.smdaf.app.ui.designsystem.SmdafIcons
import com.smdaf.app.ui.designsystem.SmdafShimmerBox
import com.smdaf.app.ui.designsystem.SmdafSquircleShape
import com.smdaf.app.ui.formatViewCount

/** 播放器下方 YouTube 风格紧凑播放列表入口条。 */
@Composable
internal fun VideoPlaylistBar(
    playlist: PlaybackPlaylist,
    onExpand: () -> Unit,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ordered = playlist.orderedItems()
    if (ordered.isEmpty()) return
    val nextTitle = playlist.nextIndex()?.let { ordered[it].title } ?: "已是最后一集"

    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f),
        shape = RoundedCornerShape(14.dp),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onExpand),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = SmdafIcons.ListVideo,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = playlist.sourceType.label,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = "${playlist.currentIndex + 1} / ${ordered.size}",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    text = "${playlist.title} · 下一集：$nextTitle",
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(
                onClick = onPrevious,
                enabled = playlist.previousIndex() != null,
                modifier = Modifier.size(30.dp),
            ) {
                Icon(
                    imageVector = SmdafIcons.SkipPrevious,
                    contentDescription = "上一集",
                    modifier = Modifier.size(16.dp),
                )
            }
            IconButton(
                onClick = onNext,
                enabled = playlist.nextIndex() != null,
                modifier = Modifier.size(30.dp),
            ) {
                Icon(
                    imageVector = SmdafIcons.SkipNext,
                    contentDescription = "下一集",
                    modifier = Modifier.size(16.dp),
                )
            }
            Icon(
                imageVector = SmdafIcons.ChevronUp,
                contentDescription = "展开播放队列",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .padding(end = 4.dp)
                    .size(16.dp),
            )
        }
    }
}

/** 当前视频属于 UP 主原生合集但未入队时的轻量进入条。 */
@Composable
internal fun VideoSeasonEntryBar(
    season: VideoSeasonInfo,
    currentBvid: String,
    onStartSeasonPlaylist: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (season.episodes.isEmpty()) return
    val currentPos = season.episodes.indexOfFirst { it.bvid == currentBvid }.takeIf { it >= 0 } ?: 0
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
        shape = RoundedCornerShape(14.dp),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onStartSeasonPlaylist),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = SmdafIcons.ListVideo,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(17.dp),
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "合集 · ${season.title}",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "第 ${currentPos + 1} / ${season.episodes.size} 集",
                    fontSize = 11.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Icon(
                imageVector = SmdafIcons.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

/** YouTube 风格展开式播放队列抽屉。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun VideoPlaylistModalSheet(
    playlist: PlaybackPlaylist,
    onSelectItem: (PlaylistItem) -> Unit,
    onToggleReverse: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val ordered = playlist.orderedItems()

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 24.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = playlist.title,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${playlist.sourceType.label} · ${playlist.currentIndex + 1}/${ordered.size}",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(onClick = onToggleReverse) {
                    Icon(
                        imageVector = SmdafIcons.ArrowUpDown,
                        contentDescription = null,
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = if (playlist.reverseOrder) "已倒序" else "正序",
                        fontSize = 12.5.sp,
                    )
                }
            }
            HorizontalDivider(
                thickness = 0.5.dp,
                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
            )
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(360.dp),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                itemsIndexed(
                    items = ordered,
                    key = { idx, item -> "${playlist.id}-$idx-${item.bvid}" },
                ) { index, item ->
                    val isPlaying = index == playlist.currentIndex
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                if (isPlaying) {
                                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                                } else {
                                    MaterialTheme.colorScheme.surface
                                },
                            )
                            .clickable {
                                onSelectItem(item)
                                onDismiss()
                            }
                            .padding(horizontal = 8.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = if (isPlaying) "▶" else "${index + 1}",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isPlaying) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.width(22.dp),
                        )
                        Box(
                            modifier = Modifier
                                .width(84.dp)
                                .aspectRatio(16f / 9f)
                                .clip(RoundedCornerShape(7.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant),
                        ) {
                            SizedAsyncImage(
                                url = item.coverUrl,
                                widthDp = 84.dp,
                                heightDp = 47.dp,
                                modifier = Modifier.fillMaxSize(),
                            )
                            VideoDurationBadge(
                                text = item.durationText,
                                compact = true,
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .padding(3.dp),
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = item.title,
                                fontSize = 13.sp,
                                lineHeight = 17.sp,
                                fontWeight = if (isPlaying) FontWeight.SemiBold else FontWeight.Medium,
                                color = if (isPlaying) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (item.creatorName.isNotBlank()) {
                                Text(
                                    text = item.creatorName,
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/** 视频简介页下方个性化相关推荐与 Mix 合集连播区块。 */
@Composable
internal fun VideoRelatedRecommendSection(
    batch: RecommendationBatch?,
    loading: Boolean,
    error: String?,
    onRetry: () -> Unit,
    onPlayMix: () -> Unit,
    onOpenVideo: (String, String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = SmdafIcons.Sparkles,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = "相关推荐",
                fontSize = 14.5.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            if (batch != null && batch.items.isNotEmpty()) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable(onClick = onPlayMix),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = SmdafIcons.ListVideo,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(13.dp),
                        )
                        Text(
                            text = "合集连播",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        }

        when {
            loading && batch == null -> repeat(3) {
                SmdafShimmerBox(
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(74.dp),
                )
            }
            error != null && batch == null -> MessagePanel(
                title = "相关推荐加载未完成",
                detail = error,
                actionLabel = "重试",
                onAction = onRetry,
            )
            batch != null && batch.items.isEmpty() -> Text(
                text = "暂无符合高质量条件的差异化推荐",
                fontSize = 12.5.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            batch != null -> batch.items.forEach { rec ->
                RecommendedVideoCard(
                    item = rec,
                    onClick = { onOpenVideo(rec.candidate.bvid, rec.candidate.coverUrl) },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RecommendedVideoCard(
    item: RecommendedVideo,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val video = item.candidate
    SmdafFlatCard(
        shape = SmdafSquircleShape(14.dp),
        cornerRadius = 14.dp,
        modifier = modifier.clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Box(
                modifier = Modifier
                    .width(128.dp)
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(9.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
            ) {
                SizedAsyncImage(
                    url = video.coverUrl,
                    widthDp = 128.dp,
                    heightDp = 72.dp,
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
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = video.title,
                    fontSize = 13.5.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                val meta = buildString {
                    if (video.creatorName.isNotBlank()) append(video.creatorName)
                    if (video.stat.view > 0L) {
                        if (isNotEmpty()) append(" · ")
                        append("${formatViewCount(video.stat.view)}播放")
                    }
                }
                if (meta.isNotEmpty()) {
                    Text(
                        text = meta,
                        fontSize = 11.5.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (item.badges.isNotEmpty()) {
                    Spacer(Modifier.height(5.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        item.badges.forEach { badge ->
                            val highlight = badge == "官方账号" || badge == "喜好主播"
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = if (highlight) {
                                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f)
                                } else {
                                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.75f)
                                },
                            ) {
                                Text(
                                    text = badge,
                                    fontSize = 10.sp,
                                    fontWeight = if (highlight) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (highlight) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
