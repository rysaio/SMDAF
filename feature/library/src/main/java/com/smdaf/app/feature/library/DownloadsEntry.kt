package com.smdaf.app.feature.library

import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.smdaf.app.domain.DownloadedVideo
import com.smdaf.app.domain.PlaybackPlaylist
import com.smdaf.app.domain.PlaylistItem
import com.smdaf.app.domain.PlaylistSourceType
import com.smdaf.app.ui.components.CollectionVideoPage
import com.smdaf.app.ui.components.CompactVideoRow
import com.smdaf.app.ui.components.VideoDurationBadge

fun buildLocalDownloadsPlaylist(downloads: List<DownloadedVideo>): PlaybackPlaylist =
    PlaybackPlaylist(
        id = "local-downloads",
        title = "本地下载",
        sourceType = PlaylistSourceType.LOCAL_DOWNLOADS,
        items = downloads.map { download ->
            val video = download.video
            val displayTitle = if (download.pageNumber > 0) {
                if (video.title.isBlank()) "P${download.pageNumber}" else "${video.title} · P${download.pageNumber}"
            } else {
                video.title
            }
            PlaylistItem(
                bvid = video.bvid,
                title = displayTitle,
                creatorName = video.creatorName,
                creatorId = video.creatorId,
                coverUrl = video.coverUrl,
                durationText = video.durationText,
                downloadKey = download.key,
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
) {
    CollectionVideoPage(
        title = "下载",
        subtitle = if (downloads.isEmpty()) "" else "共 ${downloads.size} 个视频",
        onBack = onBack,
    ) {
        itemsIndexed(downloads, key = { _, it -> it.key }, contentType = { _, _ -> "download" }) { index, download ->
            val video = download.video
            val bottomLine = if (download.pageNumber > 0) {
                "P${download.pageNumber} · ${download.quality}"
            } else {
                download.quality
            }
            CompactVideoRow(
                bvid = video.bvid,
                title = video.title,
                creatorName = video.creatorName,
                creatorId = video.creatorId,
                creatorAvatar = "",
                coverUrl = video.coverUrl,
                durationText = video.durationText,
                publishedAtEpochSeconds = 0L,
                viewCount = 0L,
                middleLineText = video.creatorName,
                bottomLineText = bottomLine,
                transitionScene = "library-download:${download.key}",
                onClick = { onOpenPlaylist(buildLocalDownloadsPlaylist(downloads), index) },
                showMoreButton = false,
                coverOverlay = {
                    download.frameLabel?.let { label ->
                        VideoDurationBadge(
                            text = label,
                            modifier = Modifier.align(Alignment.TopEnd),
                            compact = true,
                            shape = RoundedCornerShape(bottomStart = 4.dp),
                        )
                    }
                },
            )
        }
    }
}
