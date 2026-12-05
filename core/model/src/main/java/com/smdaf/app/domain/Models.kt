package com.smdaf.app.domain

@kotlinx.serialization.Serializable
data class SubscriptionVideo(
    val bvid: String,
    val title: String,
    val creatorName: String,
    val creatorId: Long,
    val coverUrl: String,
    val publishedAtEpochSeconds: Long,
    val durationText: String,
    val creatorAvatar: String = "",
    val viewCount: Long = 0L,
    val seasonId: Long = 0L,
    val seasonTitle: String = "",
    val seasonCoverUrl: String = "",
    val seasonEpCount: Int = 0,
)

data class SearchVideo(
    val bvid: String,
    val title: String,
    val creatorName: String,
    val creatorId: Long,
    val coverUrl: String,
    val durationText: String,
    val publishedAtEpochSeconds: Long,
    val viewCount: Long,
    val creatorAvatar: String = "",
    val seasonId: Long = 0L,
    val seasonTitle: String = "",
    val seasonCoverUrl: String = "",
    val seasonEpCount: Int = 0,
)

@kotlinx.serialization.Serializable
data class LibraryVideo(
    val bvid: String,
    val title: String,
    val creatorName: String,
    val creatorId: Long,
    val coverUrl: String,
    val durationText: String = "",
    val viewedAtEpochMillis: Long = 0,
    val category: String = "",
)

data class VideoDetail(
    val bvid: String,
    val aid: Long,
    val cid: Long,
    val title: String,
    val description: String,
    val creatorName: String,
    val creatorId: Long,
    val creatorAvatar: String,
    val publishedAtEpochSeconds: Long,
    val durationSeconds: Long,
    val coverUrl: String,
    val tname: String = "",
    val stat: VideoStat = VideoStat(),
    val ugcSeason: VideoSeasonInfo? = null,
)

data class DiscussionComment(
    val id: Long,
    val author: String,
    val text: String,
    val likeCount: Long,
    val createdAtEpochSeconds: Long,
)

enum class FilterReason {
    EMPTY,
    LOW_INFORMATION,
    PROMOTION,
    HOSTILE,
    REPETITION,
    DUPLICATE,
}

data class DroppedComment(
    val commentId: Long,
    val reason: FilterReason,
)

data class CommentFilterResult(
    val kept: List<DiscussionComment>,
    val dropped: List<DroppedComment>,
) {
    val rawCount: Int get() = kept.size + dropped.size
}

data class CommentSummary(
    val text: String,
    val sourceCount: Int,
    val providerLabel: String,
)

enum class PlayerAspectMode(val label: String) {
    FIT("适应屏幕"),
    FILL("铺满画面"),
    RATIO_16_9("16:9"),
    RATIO_4_3("4:3"),
    STRETCH("拉伸填满"),
}

data class SmdafSettings(
    val aiEndpoint: String = "",
    val aiModel: String = "",
    val fontScale: Float = 1f,
    val appBrightness: Float = 1.00f,
    val notificationsEnabled: Boolean = true,
    val backgroundPlayback: Boolean = false,
    val autoPlayOnOpen: Boolean = false,
    val miniPlayerOnExit: Boolean = false,
    val keepMiniPlayerOnNewVideo: Boolean = false,
    val playerSingleLoop: Boolean = false,
    val playerListLoop: Boolean = false,
    val playerAspectMode: PlayerAspectMode = PlayerAspectMode.FIT,
    val playerPlaybackSpeed: Float = 1f,
    val playerVolume: Float = 1f,
    val volumeEqualizerEnabled: Boolean = false,
    val preferOfficialUposCdn: Boolean = false,
    val enableWebPlayinfoFallback: Boolean = false,
)

data class FeedPage(
    val videos: List<SubscriptionVideo>,
    val hasMore: Boolean,
    val nextOffset: String,
)

data class AppFailure(
    val title: String,
    val detail: String,
    val recoverable: Boolean = true,
)

