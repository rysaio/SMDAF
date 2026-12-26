package com.smdaf.app.feature.author

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.smdaf.app.domain.AuthorCollectionSummary
import com.smdaf.app.domain.PlaybackPlaylist
import com.smdaf.app.domain.normalizeChronologicalOrder
import com.smdaf.app.ui.components.ExpandableText
import com.smdaf.app.ui.components.FadingTitle
import com.smdaf.app.ui.components.MessagePanel
import com.smdaf.app.ui.components.SizedAsyncImage
import com.smdaf.app.ui.designsystem.SmdafIcons
import com.smdaf.app.ui.designsystem.SmdafShimmerBox
import com.smdaf.app.ui.relativePublishedTime

private val COLLECTION_COVER_WIDTH = 152.dp

@Composable
internal fun AuthorCollectionsTab(
    state: AuthorUiState,
    onRetry: () -> Unit,
    onOpenCollection: (AuthorCollectionSummary) -> Unit,
) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 8.dp, bottom = 28.dp)) {
        when {
            state.collectionsLoading && state.collections.isEmpty() -> items(6, key = { "c-sk-$it" }) { AuthorCollectionRowSkeleton() }
            state.collectionsError != null && state.collections.isEmpty() -> item(key = "c-err") {
                MessagePanel("合集列表没有加载出来", state.collectionsError.orEmpty(), Modifier.padding(16.dp), "重试", onRetry)
            }
            state.collectionsLoaded && state.collections.isEmpty() -> Unit
            else -> items(state.collections, key = { AuthorViewModel.collectionKey(it) }, contentType = { "author-collection-card" }) { s ->
                AuthorCollectionCard(s) { onOpenCollection(s) }
            }
        }
    }
}

/** 合集/系列列表行：无外框横条，左侧叠层封面与右下角「合集 N个视频」角标，右侧标题与更新时间。 */
@Composable
private fun AuthorCollectionCard(summary: AuthorCollectionSummary, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val isDark = colors.background.luminance() < 0.5f
    val stackColor = if (isDark) Color(0xFFD6D6DC).copy(alpha = 0.82f) else Color(0xFFC4C4CC)
    val updated = remember(summary.updatedAtEpochSeconds) {
        if (summary.updatedAtEpochSeconds > 0L) relativePublishedTime(summary.updatedAtEpochSeconds) else ""
    }

    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Column(Modifier.width(COLLECTION_COVER_WIDTH), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.fillMaxWidth(0.88f).height(4.5.dp).clip(RoundedCornerShape(topStart = 5.dp, topEnd = 5.dp)).background(stackColor))
            Spacer(Modifier.height(1.dp))
            Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(8.dp)).background(colors.surfaceVariant)) {
                if (summary.coverUrl.isNotBlank()) {
                    SizedAsyncImage(
                        url = summary.coverUrl, widthDp = COLLECTION_COVER_WIDTH, heightDp = 86.dp,
                        resolutionMultiplier = 1.3f, minEdgePx = 360, modifier = Modifier.fillMaxSize(),
                    )
                }
                Surface(
                    color = Color.Black.copy(alpha = 0.58f), shape = RoundedCornerShape(5.dp),
                    modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp),
                ) {
                    Text(
                        "${if (summary.isSeries) "系列" else "合集"} ${summary.totalCount}个视频",
                        Modifier.padding(horizontal = 6.dp, vertical = 2.5.dp), color = Color.White, fontSize = 10.5.sp,
                        lineHeight = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, softWrap = false,
                    )
                }
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f).padding(top = 5.dp)) {
            FadingTitle(summary.title, maxLines = 2, fontSize = 15.5.sp, lineHeight = 21.sp, fontWeight = FontWeight.Medium, color = colors.onSurface)
            if (updated.isNotEmpty()) {
                Text(updated, Modifier.padding(top = 10.dp), color = colors.onSurfaceVariant, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun AuthorCollectionRowSkeleton() {
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.Top) {
        Column(Modifier.width(COLLECTION_COVER_WIDTH), horizontalAlignment = Alignment.CenterHorizontally) {
            SmdafShimmerBox(Modifier.fillMaxWidth(0.88f).height(4.5.dp), RoundedCornerShape(topStart = 5.dp, topEnd = 5.dp))
            Spacer(Modifier.height(1.dp))
            SmdafShimmerBox(Modifier.fillMaxWidth().aspectRatio(16f / 9f), RoundedCornerShape(8.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f).padding(top = 6.dp), Arrangement.spacedBy(10.dp)) {
            SmdafShimmerBox(Modifier.fillMaxWidth(0.75f).height(15.dp), RoundedCornerShape(4.dp))
            SmdafShimmerBox(Modifier.fillMaxWidth(0.32f).height(12.dp), RoundedCornerShape(4.dp))
        }
    }
}

/** 合集/系列全屏详情视图：叠加在 UP 主页之上，保留主页面滚动与 Tab 状态。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AuthorCollectionDetailView(
    summary: AuthorCollectionSummary,
    state: AuthorUiState,
    viewModel: AuthorViewModel,
    onBack: () -> Unit,
    onOpenVideo: (String, String) -> Unit,
    onOpenPlaylist: ((PlaybackPlaylist, Int) -> Unit)?,
) {
    val colors = MaterialTheme.colorScheme
    val key = AuthorViewModel.collectionKey(summary)
    val isReversed = state.collectionReverseOrderByKey[key] ?: true
    val loaded = state.collectionVideosByKey[key]
    val isLoading = state.loadingCollectionKey == key && loaded.isNullOrEmpty()
    val baseEpisodes = loaded ?: if (isLoading) emptyList() else summary.previewVideos.normalizeChronologicalOrder()
    val orderedEpisodes = remember(baseEpisodes, isReversed) { if (isReversed) baseEpisodes.asReversed() else baseEpisodes }
    val displayCount = loaded?.size?.takeIf { it > 0 } ?: summary.totalCount
    val kind = if (summary.isSeries) "系列" else "合集"
    val subtitle = if (state.profile.name.isNotBlank()) "${state.profile.name} · $kind" else kind

    Scaffold(
        containerColor = colors.background,
        topBar = {
            Column(Modifier.fillMaxWidth()) {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = colors.surface, scrolledContainerColor = colors.surface),
                    navigationIcon = {
                        IconButton(onClick = onBack) { Icon(SmdafIcons.Back, "返回", Modifier.size(20.dp), colors.onSurface) }
                    },
                    title = {
                        Column {
                            Text(summary.title, fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold, color = colors.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(subtitle, fontSize = 11.5.sp, lineHeight = 14.sp, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    },
                )
                HorizontalDivider(thickness = 0.5.dp, color = colors.outline.copy(alpha = 0.45f))
            }
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(innerPadding),
            contentPadding = PaddingValues(top = 6.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            val cleanIntro = summary.intro.trim()
            if (cleanIntro.isNotEmpty()) {
                item(key = "col-intro") {
                    ExpandableText(
                        text = cleanIntro, modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
                        collapseCharLimit = 90, collapsedMaxLines = 3,
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp, lineHeight = 18.5.sp),
                        color = colors.onSurfaceVariant,
                    )
                }
            }
            if (displayCount > 0 || orderedEpisodes.isNotEmpty()) {
                item(key = "col-controls") {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
                        Arrangement.SpaceBetween, Alignment.CenterVertically,
                    ) {
                        Text("共 $displayCount 个视频", fontSize = 12.5.sp, color = colors.onSurfaceVariant)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            AuthorActionPill(
                                label = if (isReversed) "倒序" else "正序", icon = SmdafIcons.ArrowUpDown,
                                containerColor = colors.surfaceVariant.copy(alpha = 0.72f), contentColor = colors.onSurfaceVariant,
                            ) { viewModel.toggleCollectionReverse(summary) }
                            if (orderedEpisodes.isNotEmpty()) {
                                AuthorActionPill(
                                    label = "顺序播放全部", icon = SmdafIcons.ListVideo,
                                    containerColor = colors.primaryContainer.copy(alpha = 0.7f), contentColor = colors.primary,
                                ) {
                                    val pl = viewModel.buildCollectionPlaylist(summary, reverseOrder = isReversed)
                                    if (pl != null && onOpenPlaylist != null) onOpenPlaylist(pl, pl.currentIndex)
                                    else orderedEpisodes.firstOrNull()?.let { onOpenVideo(it.bvid, it.coverUrl) }
                                }
                            }
                        }
                    }
                }
            }
            when {
                isLoading -> items(6, key = { "col-sk-$it" }) { AuthorVideoRowSkeleton() }
                orderedEpisodes.isEmpty() -> Unit
                else -> items(orderedEpisodes, key = { "col-ep-${it.bvid}" }, contentType = { "author-video-row" }) { ep ->
                    AuthorVideoRow(
                        bvid = ep.bvid, title = ep.title,
                        creatorName = ep.creatorName.ifBlank { state.profile.name },
                        creatorId = ep.creatorId.takeIf { it > 0L } ?: state.mid,
                        creatorAvatar = state.profile.avatarUrl, coverUrl = ep.coverUrl,
                        durationText = ep.durationText, publishedAtEpochSeconds = ep.publishedAtEpochSeconds,
                        viewCount = ep.viewCount, transitionScene = "author-collection:$key",
                        onClick = {
                            val pl = viewModel.buildCollectionPlaylist(summary, ep.bvid, reverseOrder = isReversed)
                            if (pl != null && onOpenPlaylist != null) onOpenPlaylist(pl, pl.currentIndex)
                            else onOpenVideo(ep.bvid, ep.coverUrl)
                        },
                    )
                }
            }
        }
    }
}
