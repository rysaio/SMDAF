package com.smdaf.app.ui.components

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import coil.imageLoader
import coil.size.Scale
import com.smdaf.app.domain.SubscriptionVideo

const val FEED_COVERS_AHEAD = 6
internal const val VIDEO_COVER_RESOLUTION_MULTIPLIER = 1.25f
internal const val VIDEO_COVER_MIN_EDGE_PX = 720

@Composable
internal fun videoCardCoverWidth(): Dp = with(LocalDensity.current) {
    videoCoverContainerWidthPx().toDp()
}

@Composable
fun PrefetchFeedCovers(state: LazyListState, videos: List<SubscriptionVideo>, headerCount: Int) {
    val context = LocalContext.current
    val widthPx = videoCoverContainerWidthPx()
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
    LaunchedEffect(indices, videos, widthPx, headerCount) {
        val visibleIndices = state.layoutInfo.visibleItemsInfo.mapTo(HashSet()) { it.index }
        val order = if (state.lastScrolledBackward) indices.reversed() else indices
        val loader = context.imageLoader
        for (index in order) {
            if (index !in videos.indices) continue
            if (index + headerCount in visibleIndices) continue
            val url = videos[index].coverUrl
            if (url.isBlank()) continue
            val spec = resolveVideoCoverSpec(url, widthPx)
            loader.enqueue(smdafImageRequest(context, spec, scale = Scale.FIT))
        }
    }
}
