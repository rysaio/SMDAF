package com.smdaf.app.feature.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smdaf.app.domain.PlaylistItem
import com.smdaf.app.ui.components.MessagePanel
import com.smdaf.app.ui.components.SizedAsyncImage
import com.smdaf.app.ui.components.SmdafVerticalFeedList
import com.smdaf.app.ui.components.VideoDurationBadge
import com.smdaf.app.ui.designsystem.SmdafIcons
import com.smdaf.app.ui.relativePublishedTime

/** B 站原生视频合集展开后的大封面纵向浏览层。 */
@Composable
internal fun HomeCollectionOverlay(
    expanded: ExpandedHomeCollection,
    coverWidth: Dp,
    coverHeight: Dp,
    onClose: () -> Unit,
    onLoadMore: () -> Unit,
    onOpenItem: (PlaylistItem) -> Unit,
) {
    val listState = rememberLazyListState()
    val bottomSafeInset = WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)
        .asPaddingValues()
        .calculateBottomPadding()

    Surface(
        color = MaterialTheme.colorScheme.background,
        modifier = Modifier.fillMaxSize(),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .windowInsetsPadding(
                            WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                        ),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 4.dp, end = 16.dp, top = 4.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        IconButton(onClick = onClose) {
                            Icon(
                                imageVector = SmdafIcons.Back,
                                contentDescription = "返回",
                            )
                        }
                        Text(
                            text = expanded.collection.title,
                            fontSize = 17.sp,
                            lineHeight = 22.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        val count = maxOf(expanded.collection.totalCount, expanded.videos.size)
                        if (count > 0) {
                            Text(
                                text = "$count",
                                fontSize = 12.5.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                    }
                    HorizontalDivider(
                        thickness = 0.5.dp,
                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
                    )
                }
            }

            SmdafVerticalFeedList(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 12.dp,
                    bottom = bottomSafeInset + 32.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(24.dp),
                loadMoreEnabled = expanded.hasMore &&
                    !expanded.loading &&
                    !expanded.loadingMore &&
                    expanded.error == null,
                onLoadMore = onLoadMore,
            ) {
                if (expanded.loading && expanded.videos.isEmpty()) {
                    item(key = "collection-loading") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 72.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator(strokeWidth = 2.5.dp)
                        }
                    }
                } else if (expanded.error != null && expanded.videos.isEmpty()) {
                    item(key = "collection-error") {
                        MessagePanel(
                            title = "加载失败",
                            detail = expanded.error,
                            actionLabel = "重试",
                            onAction = onLoadMore,
                        )
                    }
                } else {
                    itemsIndexed(
                        items = expanded.videos,
                        key = { idx, item -> "${expanded.transitionKey}:$idx:${item.bvid}" },
                        contentType = { _, _ -> "collection-large-video" },
                    ) { _, item ->
                        CollectionLargeCoverItem(
                            item = item,
                            coverWidth = coverWidth,
                            coverHeight = coverHeight,
                            onClick = { onOpenItem(item) },
                        )
                    }

                    if (expanded.loadingMore) {
                        item(key = "collection-loading-more") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 8.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CollectionLargeCoverItem(
    item: PlaylistItem,
    coverWidth: Dp,
    coverHeight: Dp,
    onClick: () -> Unit,
) {
    val coverShape = RoundedCornerShape(14.dp)
    val coverModifier = Modifier
        .fillMaxWidth()
        .aspectRatio(16f / 9f)
        .clip(coverShape)
        .background(MaterialTheme.colorScheme.surfaceVariant)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(coverShape)
            .clickable(onClick = onClick),
    ) {
        Box(modifier = coverModifier) {
            SizedAsyncImage(
                url = item.coverUrl,
                widthDp = coverWidth,
                heightDp = coverHeight,
                modifier = Modifier.fillMaxSize(),
            )
            VideoDurationBadge(
                text = item.durationText,
                compact = false,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(8.dp),
            )
        }

        Spacer(Modifier.height(10.dp))

        Text(
            text = item.title,
            fontSize = 15.5.sp,
            lineHeight = 21.5.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )

        if (item.publishedAtEpochSeconds > 0L) {
            Spacer(Modifier.height(4.dp))
            Text(
                text = relativePublishedTime(item.publishedAtEpochSeconds),
                fontSize = 12.sp,
                lineHeight = 16.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
    }
}
