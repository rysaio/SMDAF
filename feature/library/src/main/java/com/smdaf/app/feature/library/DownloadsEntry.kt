package com.smdaf.app.feature.library

import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.smdaf.app.domain.DownloadedVideo
import com.smdaf.app.ui.components.CollectionVideoPage
import com.smdaf.app.ui.components.CompactVideoRow
import com.smdaf.app.ui.components.VideoDurationBadge

@Composable
fun DownloadsEntry(
    downloads: List<DownloadedVideo>,
    onBack: () -> Unit,
    onOpenDownload: (DownloadedVideo) -> Unit,
) {
    CollectionVideoPage(
        title = "下载",
        subtitle = if (downloads.isEmpty()) "" else "共 ${downloads.size} 个视频",
        onBack = onBack,
    ) {
        items(downloads, key = { it.key }, contentType = { "download" }) { download ->
            val video = download.video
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
                bottomLineText = download.quality,
                transitionScene = "library-download:${download.key}",
                onClick = { onOpenDownload(download) },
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
