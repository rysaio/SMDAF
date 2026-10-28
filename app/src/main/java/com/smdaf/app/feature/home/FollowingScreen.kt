package com.smdaf.app.feature.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.smdaf.app.feature.home.HomeUiState
import com.smdaf.app.feature.home.HomeViewModel
import com.smdaf.app.ui.components.EmptyCanvas
import com.smdaf.app.ui.components.MessagePanel
import com.smdaf.app.ui.components.SubscribeVideoCard

@Composable
fun FollowingScreen(
    viewModel: HomeViewModel,
    contentPadding: PaddingValues,
    onOpenVideo: (String) -> Unit,
    onLogin: () -> Unit,
    onSettings: () -> Unit,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(contentPadding),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(26.dp),
    ) {
        item {
            FollowingHeader(
                state = state,
                onRefresh = viewModel::refresh,
                onSettings = onSettings,
            )
        }

        if (state.error != null) {
            item {
                MessagePanel(
                    title = "暂时没有同步成功",
                    detail = state.error.orEmpty(),
                    actionLabel = "重试",
                    onAction = viewModel::refresh,
                )
            }
        }

        when {
            state.checkingAccount -> item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 44.dp),
                    horizontalArrangement = Arrangement.Center,
                ) {
                    CircularProgressIndicator()
                }
            }
            !state.loggedIn -> item {
                EmptyCanvas(
                    eyebrow = "Subscription only",
                    title = "把首页还给关注的人",
                    detail = "登录后，这里只出现你关注账号发布的视频。没有算法推荐，没有热榜，也没有广告位。",
                    actionLabel = "登录 B 站",
                    onAction = onLogin,
                )
            }
            state.videos.isEmpty() && !state.refreshing -> item {
                EmptyCanvas(
                    eyebrow = "Inbox zero",
                    title = "关注更新已经看完",
                    detail = "关注的人发布了新视频后，它会出现在这里。你也可以主动搜索想看的内容。",
                )
            }
            else -> items(state.videos, key = { it.bvid }) { video ->
                SubscribeVideoCard(
                    video = video,
                    onClick = { onOpenVideo(video.bvid) },
                )
            }
        }
    }
}

@Composable
private fun FollowingHeader(
    state: HomeUiState,
    onRefresh: () -> Unit,
    onSettings: () -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = "SMDAF",
                    style = MaterialTheme.typography.labelSmall,
                    letterSpacing = 2.sp,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = "关注更新",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            IconButton(onClick = onRefresh, enabled = !state.refreshing) {
                if (state.refreshing) {
                    CircularProgressIndicator(
                        modifier = Modifier.padding(11.dp),
                        strokeWidth = 2.dp,
                    )
                } else {
                    Icon(Icons.Default.Refresh, contentDescription = "刷新关注更新")
                }
            }
            IconButton(onClick = onSettings) {
                Icon(Icons.Default.Settings, contentDescription = "设置")
            }
        }
        Spacer(Modifier.height(9.dp))
        Text(
            text = if (state.loggedIn) {
                "${state.accountName} · 只显示订阅更新"
            } else {
                "没有推荐流，也没有热搜"
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

