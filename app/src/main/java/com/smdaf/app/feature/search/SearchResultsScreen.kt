package com.smdaf.app.feature.search

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smdaf.app.ui.components.EmptyCanvas
import com.smdaf.app.ui.components.FEED_CARD_SPACING
import com.smdaf.app.ui.components.MessagePanel
import com.smdaf.app.ui.components.SearchCreatorRow
import com.smdaf.app.ui.components.SmdafVerticalFeedList
import com.smdaf.app.ui.components.YouTubeVideoCard
import com.smdaf.app.ui.components.rememberFeedListState
import com.smdaf.app.ui.designsystem.SmdafIcons

@Composable
internal fun SearchResultsScreen(
    viewModel: SearchViewModel,
    query: String,
    onBack: () -> Unit,
    onUpdateQueryRoute: (String) -> Unit,
    onOpenVideo: (String, String) -> Unit,
    onOpenAuthor: (Long, String, String) -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val listState = rememberFeedListState()
    val bottomSafeInset = WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom)
        .asPaddingValues()
        .calculateBottomPadding()

    LaunchedEffect(query) {
        val trimmed = query.trim()
        if (trimmed.isNotBlank() && state.submittedQuery != trimmed && !state.loading) {
            viewModel.searchFromHistory(trimmed)
        }
    }

    val resubmit = { rawQuery: String ->
        val trimmed = rawQuery.trim()
        if (trimmed.isNotBlank()) {
            focusManager.clearFocus()
            keyboardController?.hide()
            val bvid = videoBvid(trimmed)
            val mid = authorMid(trimmed)
            when {
                bvid != null -> {
                    viewModel.recordDirectSearch(trimmed)
                    onOpenVideo(bvid, "")
                }
                mid != null -> {
                    viewModel.recordDirectSearch(trimmed)
                    onOpenAuthor(mid, "", "")
                }
                else -> {
                    viewModel.searchFromHistory(trimmed)
                    onUpdateQueryRoute(trimmed)
                }
            }
        }
    }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background,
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
                            .padding(start = 6.dp, end = 14.dp, top = 6.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        IconButton(
                            onClick = {
                                focusManager.clearFocus()
                                keyboardController?.hide()
                                onBack()
                            },
                            modifier = Modifier.size(38.dp),
                        ) {
                            Icon(
                                imageVector = SmdafIcons.Back,
                                contentDescription = "返回发现页",
                            )
                        }
                        CompactSearchBar(
                            value = state.query,
                            onValueChange = viewModel::onQueryChange,
                            placeholder = "搜索视频、UP 主或 BV 号",
                            onClear = { viewModel.onQueryChange("") },
                            onSubmit = { resubmit(state.query) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    HorizontalDivider(
                        thickness = 0.5.dp,
                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
                    )
                }
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
            ) {
                when {
                    state.error != null -> Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(start = 14.dp, end = 14.dp, top = 16.dp),
                    ) {
                        MessagePanel(
                            title = "搜索没有完成",
                            detail = state.error.orEmpty(),
                            actionLabel = if (state.query.isNotBlank()) "再试一次" else null,
                            onAction = if (state.query.isNotBlank()) {
                                { resubmit(state.query) }
                            } else {
                                null
                            },
                        )
                    }
                    state.loading -> Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(top = 48.dp),
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        CircularProgressIndicator()
                    }
                    state.results.isEmpty() && state.creatorResults.isEmpty() -> Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(top = 16.dp),
                    ) {
                        EmptyCanvas(
                            title = "没有找到相关内容",
                        )
                    }
                    else -> SmdafVerticalFeedList(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(
                            top = 6.dp,
                            bottom = bottomSafeInset + 24.dp,
                        ),
                        verticalArrangement = Arrangement.spacedBy(FEED_CARD_SPACING),
                        blockHorizontalDragClick = true,
                    ) {
                        val topCreators = state.creatorResults.take(3)
                        if (topCreators.isNotEmpty()) {
                            items(
                                items = topCreators,
                                key = { "creator-${it.mid}" },
                                contentType = { "creator-row" },
                            ) { creator ->
                                SearchCreatorRow(
                                    creator = creator,
                                    onClick = {
                                        onOpenAuthor(creator.mid, creator.name, creator.avatarUrl)
                                    },
                                    modifier = Modifier.padding(horizontal = 14.dp),
                                )
                            }
                            if (state.results.isNotEmpty()) {
                                item(key = "creators-videos-divider", contentType = "divider") {
                                    HorizontalDivider(
                                        thickness = 0.5.dp,
                                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f),
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 2.dp),
                                    )
                                }
                            }
                        }
                        items(
                            items = state.results,
                            key = { "video-${it.bvid}" },
                            contentType = { "youtube-video-card" },
                        ) { video ->
                            YouTubeVideoCard(
                                bvid = video.bvid,
                                title = video.title,
                                creatorName = video.creatorName,
                                creatorId = video.creatorId,
                                creatorAvatar = video.creatorAvatar,
                                coverUrl = video.coverUrl,
                                durationText = video.durationText,
                                publishedAtEpochSeconds = video.publishedAtEpochSeconds,
                                viewCount = video.viewCount,
                                transitionScene = "search-results",
                                onClick = { onOpenVideo(video.bvid, video.coverUrl) },
                                onCreatorClick = if (video.creatorId > 0L) {
                                    { onOpenAuthor(video.creatorId, video.creatorName, video.creatorAvatar) }
                                } else {
                                    null
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}
