package com.smdaf.app.feature.video

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smdaf.app.feature.video.VideoUiState
import com.smdaf.app.feature.video.VideoViewModel
import com.smdaf.app.ui.components.MessagePanel
import com.smdaf.app.feature.video.player.NativeVideoPlayer
import com.smdaf.app.ui.relativePublishedTime

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VideoScreen(
    viewModel: VideoViewModel,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = state.detail?.title ?: "视频",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleSmall,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "返回",
                        )
                    }
                },
            )
        },
    ) { padding ->
        when {
            state.loading && state.detail == null -> Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator()
            }
            state.error != null -> MessagePanel(
                title = "视频没有加载出来",
                detail = state.error.orEmpty(),
                actionLabel = "重试",
                onAction = viewModel::load,
                modifier = Modifier
                    .padding(padding)
                    .padding(20.dp),
            )
            state.detail != null -> VideoContent(
                state = state,
                contentPadding = padding,
                onToggleComments = viewModel::toggleComments,
                onSummarize = viewModel::summarize,
                onOpenSettings = onOpenSettings,
            )
        }
    }
}

@Composable
private fun VideoContent(
    state: VideoUiState,
    contentPadding: PaddingValues,
    onToggleComments: () -> Unit,
    onSummarize: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val detail = state.detail ?: return
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(contentPadding),
        contentPadding = PaddingValues(bottom = 42.dp),
    ) {
        item {
            NativeVideoPlayer(
                source = state.playback,
                fallbackMessage = state.playbackError ?: "正在准备播放",
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f),
            )
        }
        item {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 20.dp)) {
                Text(
                    text = detail.title,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = detail.creatorName,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = "${relativePublishedTime(detail.publishedAtEpochSeconds)} · " +
                        "无弹幕 · 无相关推荐",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
        item { HorizontalDivider(Modifier.padding(horizontal = 20.dp)) }
        item {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 18.dp)) {
                Text(
                    text = "简介",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = detail.description.ifBlank { "UP 主没有填写简介" },
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onToggleComments) {
                    Text(
                        text = if (state.commentsVisible) "收起讨论" else "讨论",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(onClick = onSummarize, enabled = !state.summaryLoading) {
                    if (state.summaryLoading) {
                        CircularProgressIndicator(
                            modifier = Modifier.padding(horizontal = 10.dp),
                            strokeWidth = 2.dp,
                        )
                    } else {
                        Text(
                            text = "提炼讨论",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        }
        if (state.summaryError != null) {
            item {
                MessagePanel(
                    title = "讨论提炼未完成",
                    detail = state.summaryError.orEmpty(),
                    actionLabel = "设置 AI",
                    onAction = onOpenSettings,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                )
            }
        }
        state.summary?.let { summary ->
            item {
                Surface(
                    modifier = Modifier
                        .padding(horizontal = 20.dp, vertical = 8.dp)
                        .fillMaxWidth(),
                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.46f),
                    shape = RoundedCornerShape(16.dp),
                ) {
                    Column(Modifier.padding(17.dp)) {
                        Text(
                            text = "讨论提炼 · ${summary.sourceCount} 条有效评论",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = summary.text,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(top = 10.dp),
                        )
                        Text(
                            text = summary.providerLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 10.dp),
                        )
                    }
                }
            }
        }
        if (state.commentsVisible) {
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "筛选后的原始评论",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    if (!state.commentsLoading) {
                        Text(
                            text = "保留 ${state.comments.size} / 过滤 ${state.filteredCommentCount}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            if (state.commentsLoading) {
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(28.dp),
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        CircularProgressIndicator()
                    }
                }
            } else if (state.commentsError != null) {
                item {
                    MessagePanel(
                        title = "评论没有加载出来",
                        detail = state.commentsError.orEmpty(),
                        modifier = Modifier.padding(horizontal = 20.dp),
                    )
                }
            } else if (state.comments.isEmpty()) {
                item {
                    Text(
                        text = "筛选后没有保留评论。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
                    )
                }
            } else {
                items(state.comments, key = { it.id }) { comment ->
                    Column(
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 11.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = comment.author,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                text = " · ${comment.likeCount} 赞",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Text(
                            text = comment.text,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(top = 5.dp),
                        )
                    }
                }
            }
        }
        item {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 20.dp)) {
                OutlinedButton(onClick = onOpenSettings) {
                    Text(
                        text = "配置 AI Agent",
                        style = MaterialTheme.typography.labelMedium,
                        fontSize = 12.sp,
                    )
                }
                Spacer(Modifier.height(14.dp))
                Text(
                    text = "SMDAF 到此结束。这里不会继续塞入相关视频。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

