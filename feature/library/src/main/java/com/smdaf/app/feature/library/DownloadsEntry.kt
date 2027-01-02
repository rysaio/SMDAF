package com.smdaf.app.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.smdaf.app.domain.DownloadedVideo
import com.smdaf.app.domain.PlaybackPlaylist
import com.smdaf.app.domain.PlaylistItem
import com.smdaf.app.domain.PlaylistSourceType
import com.smdaf.app.ui.components.CollectionVideoPage
import com.smdaf.app.ui.components.CompactVideoRow
import com.smdaf.app.ui.components.DownloadPartCountBadge
import com.smdaf.app.ui.components.DownloadPartsGrid
import com.smdaf.app.ui.components.VideoDurationBadge
import com.smdaf.app.ui.designsystem.SmdafIcons
import java.util.Locale

fun buildLocalDownloadsPlaylist(downloads: List<DownloadedVideo>): PlaybackPlaylist =
    PlaybackPlaylist(
        id = "local-downloads",
        title = "本地下载",
        sourceType = PlaylistSourceType.LOCAL_DOWNLOADS,
        items = downloads.groupBy { it.video.bvid }.values.map { group ->
            val parts = group.distinctBy { it.partId }.sortedBy { it.pageNumber }
            val video = parts.first().video
            PlaylistItem(
                bvid = video.bvid,
                title = video.title,
                creatorName = video.creatorName,
                creatorId = video.creatorId,
                coverUrl = video.coverUrl,
                durationText = video.durationText,
                downloadKey = parts.first().key,
                downloadParts = parts,
            )
        },
        reverseOrder = false,
        canWrapAround = true,
    )

@Composable
fun DownloadsEntry(
    downloads: List<DownloadedVideo>,
    onBack: () -> Unit,
    onOpenPlaylist: (PlaybackPlaylist, Int) -> Unit,
    currentDownloadKey: String? = null,
) {
    val playlist = remember(downloads) { buildLocalDownloadsPlaylist(downloads) }
    val colors = MaterialTheme.colorScheme
    CollectionVideoPage(
        title = "下载",
        subtitle = if (playlist.items.isEmpty()) "" else "共 ${playlist.items.size} 个视频",
        onBack = onBack,
    ) {
        itemsIndexed(playlist.items, key = { _, item -> item.bvid }) { index, item ->
            val parts = item.downloadParts
            val active = parts.any { it.key == currentDownloadKey }
            var expanded by rememberSaveable(active) { mutableStateOf(active) }
            val showCount = parts.size > 1
            val size = remember(parts) {
                String.format(Locale.ROOT, "%.1f MB", parts.sumOf { it.bytes } / 1048576.0)
            }
            Column {
                CompactVideoRow(
                    bvid = item.bvid,
                    title = item.title,
                    titleColor = if (active) colors.primary else colors.onSurface,
                    creatorName = item.creatorName,
                    creatorId = item.creatorId,
                    creatorAvatar = "",
                    coverUrl = item.coverUrl,
                    durationText = if (showCount) "" else item.durationText,
                    publishedAtEpochSeconds = item.publishedAtEpochSeconds,
                    viewCount = item.viewCount,
                    middleLineText = item.creatorName,
                    bottomLineText = size,
                    transitionScene = "library-download:${item.bvid}",
                    enableVideoTransition = !item.hasDownloadParts,
                    onClick = {
                        if (item.hasDownloadParts) expanded = !expanded else onOpenPlaylist(playlist, index)
                    },
                    modifier = Modifier.background(if (active) colors.primary.copy(alpha = 0.09f) else Color.Transparent),
                    showMoreButton = false,
                    coverOverlay = {
                        if (showCount) {
                            DownloadPartCountBadge(parts.size, Modifier.align(Alignment.BottomEnd).padding(4.dp))
                        }
                        parts.singleOrNull()?.frameLabel?.let { label ->
                            VideoDurationBadge(
                                text = label,
                                modifier = Modifier.align(Alignment.TopEnd),
                                compact = true,
                                shape = RoundedCornerShape(bottomStart = 4.dp),
                            )
                        }
                    },
                    trailingContent = {
                        if (item.hasDownloadParts) {
                            Icon(
                                imageVector = if (expanded) SmdafIcons.ChevronUp else SmdafIcons.ChevronDown,
                                contentDescription = if (expanded) "收起分 P" else "展开分 P",
                                modifier = Modifier.align(Alignment.CenterVertically).padding(horizontal = 8.dp).size(18.dp),
                                tint = if (active) colors.primary else colors.onSurfaceVariant,
                            )
                        }
                    },
                )
                if (item.hasDownloadParts && expanded) {
                    DownloadPartsGrid(
                        parts = parts,
                        currentDownloadKey = currentDownloadKey,
                        onSelect = { part -> onOpenPlaylist(playlist.jumpTo(part.key), index) },
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                    )
                }
            }
        }
    }
}
