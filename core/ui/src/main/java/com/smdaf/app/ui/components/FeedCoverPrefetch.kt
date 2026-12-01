package com.smdaf.app.ui.components

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.imageLoader
import coil.size.Scale
import com.smdaf.app.domain.SubscriptionVideo
import com.smdaf.app.ui.biliFitThumbnailUrl
import com.smdaf.app.ui.computeHighResThumbnailSizePx
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

const val FEED_COVERS_AHEAD = 6
internal const val VIDEO_COVER_RESOLUTION_MULTIPLIER = 1.15f
internal const val VIDEO_COVER_MIN_EDGE_PX = 720

@Composable
internal fun videoCardCoverWidth(): Dp = with(LocalDensity.current) {
    LocalWindowInfo.current.containerSize.width.toDp().coerceAtLeast(320.dp)
}

@Composable
fun PrefetchFeedCovers(state: LazyListState, videos: List<SubscriptionVideo>, headerCount: Int) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val width = videoCardCoverWidth()
    val (widthPx, heightPx) = remember(width, density) {
        with(density) {
            computeHighResThumbnailSizePx(
                width.roundToPx(), (width / YOUTUBE_CARD_COVER_ASPECT_RATIO).roundToPx(),
                VIDEO_COVER_RESOLUTION_MULTIPLIER, VIDEO_COVER_MIN_EDGE_PX,
            )
        }
    }
    val permits = remember { Semaphore(2) }
    val indices by remember(state, videos.size, headerCount) {
        derivedStateOf {
            val visible = state.layoutInfo.visibleItemsInfo
            if (visible.isEmpty()) return@derivedStateOf IntRange.EMPTY
            val first = visible.first().index - headerCount
            val last = visible.last().index - headerCount
            val start = if (state.lastScrolledBackward) first - FEED_COVERS_AHEAD else first
            val end = if (state.lastScrolledBackward) last else last + FEED_COVERS_AHEAD
            start.coerceAtLeast(0)..end.coerceAtMost(videos.lastIndex)
        }
    }
    val order = if (state.lastScrolledBackward) indices.reversed() else indices
    for (index in order) {
        val url = videos[index].coverUrl
        if (url.isBlank()) continue
        key(index, url) {
            LaunchedEffect(state, context, widthPx, heightPx, headerCount) {
                val itemIndex = index + headerCount
                if (state.layoutInfo.visibleItemsInfo.any { it.index == itemIndex }) return@LaunchedEffect
                permits.withPermit {
                    val thumbnail = biliFitThumbnailUrl(url, widthPx)
                    val request = thumbnailRequest(context, thumbnail, widthPx, heightPx).scale(Scale.FIT).build()
                    context.imageLoader.execute(request)
                }
            }
        }
    }
}
