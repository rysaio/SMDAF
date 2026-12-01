package com.smdaf.app.feature.home

import android.content.res.Configuration
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.smdaf.app.domain.SubscriptionVideo
import com.smdaf.app.ui.theme.SmdafTheme

@Preview(
    name = "首页关注 · 浅色（可交互）",
    showSystemUi = true,
    uiMode = Configuration.UI_MODE_NIGHT_NO,
)
@Composable
private fun HomeFeedLightPreview() {
    HomeInteractivePreviewHost(darkTheme = false)
}

@Preview(
    name = "首页关注 · 深色（可交互）",
    showSystemUi = true,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun HomeFeedDarkPreview() {
    HomeInteractivePreviewHost(darkTheme = true)
}

@Composable
private fun HomeInteractivePreviewHost(darkTheme: Boolean) {
    val sampleAuthors = remember { previewHomeSections() }
    var selectedKey by remember { mutableStateOf(sampleAuthors.first().sectionKey) }

    val uiState = HomeUiState(
        checkingAccount = false,
        loggedIn = true,
        currentUserMid = 999L,
        accountName = "预览用户",
        authorSections = sampleAuthors,
        selectedAuthorKey = selectedKey,
    )

    SmdafTheme(darkTheme = darkTheme) {
        FollowingScreenContent(
            state = uiState,
            contentPadding = PaddingValues(bottom = 55.dp),
            onRefresh = {},
            onSelectAuthor = { key -> selectedKey = key },
            onLoadMoreFollowing = {},
            onLoadMoreDynamicFeed = {},
            onLoadMoreAuthorVideos = {},
            onOpenVideo = { _, _ -> },
            onOpenAuthor = { _, _, _ -> },
            onOpenGroupManager = {},
            onLogin = {},
        )
    }
}

private fun previewHomeSections(): List<FollowingAuthorSection> {
    val nowSec = System.currentTimeMillis() / 1000L
    val v1 = SubscriptionVideo(
        bvid = "BV1PREVIEW01",
        title = "从零构建极简视觉语言：留白、层级与动效节奏",
        creatorName = "林岚设计",
        creatorId = 101L,
        coverUrl = "",
        publishedAtEpochSeconds = nowSec - 3600L * 2,
        durationText = "14:28",
        viewCount = 128_000L,
    )
    val v2 = SubscriptionVideo(
        bvid = "BV1SOLO0001",
        title = "独立单集：2026 桌面与便携设备极简工作流分享",
        creatorName = "林岚设计",
        creatorId = 101L,
        coverUrl = "",
        publishedAtEpochSeconds = nowSec - 86400L * 2,
        durationText = "08:16",
        viewCount = 46_000L,
    )
    val v3 = SubscriptionVideo(
        bvid = "BV1TECH0001",
        title = "自研解码与高刷渲染管线性能剖析",
        creatorName = "硬核极客社",
        creatorId = 202L,
        coverUrl = "",
        publishedAtEpochSeconds = nowSec - 3600L * 5,
        durationText = "22:14",
        viewCount = 312_000L,
    )

    return listOf(
        FollowingAuthorSection(
            mid = 0L,
            sectionKey = HomeViewModel.ALL_SECTION_KEY,
            creatorName = "所有",
            creatorAvatar = "",
            latestPublishedAtEpochSeconds = v1.publishedAtEpochSeconds,
            videos = listOf(v1, v3, v2),
            kind = FollowingTabKind.ALL,
            hasMore = false,
        ),
        FollowingAuthorSection(
            mid = 0L,
            sectionKey = HomeViewModel.groupSectionKey(1L),
            creatorName = "科技设计",
            creatorAvatar = "",
            latestPublishedAtEpochSeconds = v1.publishedAtEpochSeconds,
            videos = listOf(v1, v3),
            kind = FollowingTabKind.GROUP,
            groupId = 1L,
            memberMids = listOf(101L, 202L),
            hasMore = false,
        ),
        FollowingAuthorSection(
            mid = 101L,
            sectionKey = "mid:101",
            creatorName = "林岚设计",
            creatorAvatar = "",
            latestPublishedAtEpochSeconds = v1.publishedAtEpochSeconds,
            videos = listOf(v1, v2),
            hasMore = false,
        ),
        FollowingAuthorSection(
            mid = 202L,
            sectionKey = "mid:202",
            creatorName = "硬核极客社",
            creatorAvatar = "",
            latestPublishedAtEpochSeconds = v3.publishedAtEpochSeconds,
            videos = listOf(v3),
            hasMore = false,
        ),
    )
}
