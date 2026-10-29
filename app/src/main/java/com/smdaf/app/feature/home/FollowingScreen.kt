package com.smdaf.app.feature.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
                    title = "登录后查看关注更新",
                    actionLabel = "登录 B 站",
                    onAction = onLogin,
                )
            }
            state.videos.isEmpty() && !state.refreshing -> item {
                EmptyCanvas(
                    title = "暂无关注更新",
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
                    text = "关注更新",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.SemiBold,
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
    }
}

