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
import com.smdaf.app.domain.AuthorCollectionSummary
import com.smdaf.app.domain.PlaylistItem
import com.smdaf.app.domain.SubscriptionVideo
import com.smdaf.app.ui.theme.SmdafTheme

@Preview(
    name = "首页关注 · 浅色（可交互）",
    showSystemUi = true,
    uiMode = Configuration.UI_MODE_NIGHT_NO,
)
@Composable
private fun HomeFeedLightPreview() {
    HomeInteractivePreviewHost(darkTheme = false, startExpanded = false)
}

@Preview(
    name = "首页关注 · 深色（可交互）",
    showSystemUi = true,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun HomeFeedDarkPreview() {
    HomeInteractivePreviewHost(darkTheme = true, startExpanded = false)
}

@Preview(
    name = "合集大封面展开 · 浅色",
    showSystemUi = true,
    uiMode = Configuration.UI_MODE_NIGHT_NO,
)
@Composable
private fun HomeCollectionExpandedLightPreview() {
    HomeInteractivePreviewHost(darkTheme = false, startExpanded = true)
}

@Preview(
    name = "合集大封面展开 · 深色",
    showSystemUi = true,
    uiMode = Configuration.UI_MODE_NIGHT_YES,
)
@Composable
private fun HomeCollectionExpandedDarkPreview() {
    HomeInteractivePreviewHost(darkTheme = true, startExpanded = true)
}

@Composable
private fun HomeInteractivePreviewHost(
    darkTheme: Boolean,
    startExpanded: Boolean,
) {
    val sampleData = remember { previewHomeSampleData() }
    var selectedKey by remember { mutableStateOf(sampleData.authors.first().sectionKey) }
    var expanded by remember {
        mutableStateOf(if (startExpanded) sampleData.defaultExpanded else null)
    }

    val selectedAuthor = sampleData.authors.firstOrNull { it.sectionKey == selectedKey }
        ?: sampleData.authors.first()
    val entries = sampleData.entriesByAuthorKey[selectedAuthor.sectionKey].orEmpty()
    val uiState = HomeUiState(
        checkingAccount = false,
        loggedIn = true,
        currentUserMid = 999L,
        accountName = "预览用户",
        authorSections = sampleData.authors,
        selectedAuthorKey = selectedAuthor.sectionKey,
        selectedAuthorEntries = entries,
        entriesByAuthorKey = sampleData.entriesByAuthorKey,
        expandedCollection = expanded,
    )

    SmdafTheme(darkTheme = darkTheme) {
        FollowingScreenContent(
            state = uiState,
            contentPadding = PaddingValues(bottom = 55.dp),
            onRefresh = {},
            onSelectAuthor = { key ->
                selectedKey = key
                expanded = null
            },
            onLoadMoreFollowing = {},
            onLoadMoreAuthorVideos = {},
            onOpenVideo = { _, _ -> },
            onOpenCollection = { video, collection ->
                expanded = ExpandedHomeCollection(
                    transitionKey = HomeViewModel.transitionKey(video.bvid, collection),
                    authorMid = selectedAuthor.mid,
                    authorName = selectedAuthor.creatorName,
                    authorAvatar = selectedAuthor.creatorAvatar,
                    collection = collection,
                    anchorBvid = video.bvid,
                    videos = collection.previewVideos,
                )
            },
            onCloseCollection = { expanded = null },
            onLoadMoreExpandedCollection = {},
            onOpenExpandedItem = { _, _ -> },
            onLogin = {},
        )
    }
}

private data class PreviewHomeSampleData(
    val authors: List<FollowingAuthorSection>,
    val entriesByAuthorKey: Map<String, List<HomeVideoEntry>>,
    val defaultExpanded: ExpandedHomeCollection,
)

private fun previewHomeSampleData(): PreviewHomeSampleData {
    val nowSec = System.currentTimeMillis() / 1000L
    val seasonItems = listOf(
        PlaylistItem(
            bvid = "BV1PREVIEW01",
            title = "从零构建极简视觉语言：留白、层级与动效节奏",
            creatorName = "林岚设计",
            creatorId = 101L,
            coverUrl = "",
            durationText = "14:28",
            publishedAtEpochSeconds = nowSec - 3600L * 2,
        ),
        PlaylistItem(
            bvid = "BV1PREVIEW02",
            title = "无框排版实录：为什么去掉卡片之后界面更耐看",
            creatorName = "林岚设计",
            creatorId = 101L,
            coverUrl = "",
            durationText = "11:05",
            publishedAtEpochSeconds = nowSec - 86400L * 3,
        ),
        PlaylistItem(
            bvid = "BV1PREVIEW03",
            title = "移动端弹簧曲线与共享元素转场拆解",
            creatorName = "林岚设计",
            creatorId = 101L,
            coverUrl = "",
            durationText = "18:40",
            publishedAtEpochSeconds = nowSec - 86400L * 9,
        ),
        PlaylistItem(
            bvid = "BV1PREVIEW04",
            title = "深色模式下的对比度与渐进毛玻璃材质",
            creatorName = "林岚设计",
            creatorId = 101L,
            coverUrl = "",
            durationText = "09:52",
            publishedAtEpochSeconds = nowSec - 86400L * 15,
        ),
    )
    val seasonCollection = AuthorCollectionSummary(
        id = 7001L,
        mid = 101L,
        title = "移动端界面重塑笔记",
        totalCount = 12,
        isSeries = false,
        previewVideos = seasonItems,
    )

    val v1 = SubscriptionVideo(
        bvid = "BV1PREVIEW01",
        title = "从零构建极简视觉语言：留白、层级与动效节奏",
        creatorName = "林岚设计",
        creatorId = 101L,
        coverUrl = "",
        publishedAtEpochSeconds = nowSec - 3600L * 2,
        durationText = "14:28",
        seasonId = 7001L,
        seasonTitle = seasonCollection.title,
        seasonEpCount = 12,
    )
    val v2 = SubscriptionVideo(
        bvid = "BV1SOLO0001",
        title = "独立单集：2026 桌面与便携设备极简工作流分享",
        creatorName = "林岚设计",
        creatorId = 101L,
        coverUrl = "",
        publishedAtEpochSeconds = nowSec - 86400L * 2,
        durationText = "08:16",
    )
    val v3 = SubscriptionVideo(
        bvid = "BV1TECH0001",
        title = "自研解码与高刷渲染管线性能剖析",
        creatorName = "硬核极客社",
        creatorId = 202L,
        coverUrl = "",
        publishedAtEpochSeconds = nowSec - 3600L * 5,
        durationText = "22:14",
    )

    val authors = listOf(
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
        FollowingAuthorSection(
            mid = 303L,
            sectionKey = "mid:303",
            creatorName = "声景电台",
            creatorAvatar = "",
            latestPublishedAtEpochSeconds = nowSec - 86400L,
            videos = emptyList(),
            hasMore = false,
        ),
        FollowingAuthorSection(
            mid = 404L,
            sectionKey = "mid:404",
            creatorName = "胶片旅记",
            creatorAvatar = "",
            latestPublishedAtEpochSeconds = nowSec - 86400L * 2,
            videos = emptyList(),
            hasMore = false,
        ),
        FollowingAuthorSection(
            mid = 505L,
            sectionKey = "mid:505",
            creatorName = "建筑观察",
            creatorAvatar = "",
            latestPublishedAtEpochSeconds = nowSec - 86400L * 4,
            videos = emptyList(),
            hasMore = false,
        ),
    )

    val entriesByAuthorKey = mapOf(
        "mid:101" to listOf(
            HomeVideoEntry(
                video = v1,
                collection = seasonCollection,
                collectionPreviewVideos = seasonItems,
            ),
            HomeVideoEntry(video = v2),
        ),
        "mid:202" to listOf(
            HomeVideoEntry(video = v3),
        ),
    )

    val defaultExpanded = ExpandedHomeCollection(
        transitionKey = HomeViewModel.transitionKey(v1.bvid, seasonCollection),
        authorMid = 101L,
        authorName = "林岚设计",
        authorAvatar = "",
        collection = seasonCollection,
        anchorBvid = v1.bvid,
        videos = seasonItems,
    )

    return PreviewHomeSampleData(
        authors = authors,
        entriesByAuthorKey = entriesByAuthorKey,
        defaultExpanded = defaultExpanded,
    )
}
