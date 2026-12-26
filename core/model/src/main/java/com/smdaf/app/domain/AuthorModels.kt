package com.smdaf.app.domain

/** UP 主空间基础资料与关注统计。 */
data class AuthorProfile(
    val mid: Long,
    val name: String,
    val avatarUrl: String,
    val sign: String,
    val level: Int = 0,
    val officialTitle: String = "",
    val topBannerUrl: String = "",
    val topBannerDarkUrl: String = "",
    val isCollectionBanner: Boolean = false,
    val followerCount: Long? = null,
    val followingCount: Long? = null,
    val videoCount: Int? = null,
    val isFollowed: Boolean = false,
)

/** UP 主空间投稿视频分页结果。 */
data class AuthorVideosPage(
    val profile: AuthorProfile,
    val videos: List<SearchVideo>,
    val page: Int = 1,
    val totalCount: Int = 0,
    val hasMore: Boolean = false,
)

/** UP 主动态类型。 */
enum class AuthorDynamicType {
    VIDEO,
    DRAW,
    WORD,
    FORWARD,
    ARTICLE,
    OTHER,
}

/** 动态配图元信息（保留原始尺寸以便准确渲染单图比例、长图角标与全屏原图缩放）。 */
data class AuthorDynamicImage(
    val url: String,
    val width: Int = 0,
    val height: Int = 0,
    val liveUrl: String = "",
) {
    val aspectRatio: Float?
        get() = if (width > 0 && height > 0) width.toFloat() / height.toFloat() else null

    val isLongImage: Boolean
        get() = width > 0 && height > 0 && height.toFloat() / width.toFloat() >= 2.2f

    val isGif: Boolean
        get() = url.substringBefore('?').substringBefore('@').endsWith(".gif", ignoreCase = true)
}

/** UP 主空间单条动态展示模型。 */
data class AuthorDynamicItem(
    val id: String,
    val type: AuthorDynamicType,
    val typeLabel: String,
    val authorName: String,
    val authorAvatar: String,
    val publishedAtEpochSeconds: Long,
    val publishedText: String,
    val text: String,
    val title: String = "",
    val imageUrls: List<String> = emptyList(),
    val images: List<AuthorDynamicImage> = emptyList(),
    val videoBvid: String = "",
    val videoTitle: String = "",
    val videoCoverUrl: String = "",
    val videoDurationText: String = "",
    val videoPlayCountText: String = "",
    val videoDanmakuCountText: String = "",
    val videoBadgeText: String = "",
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val isVerticalVideo: Boolean = false,
    val forwardAuthorName: String = "",
    val forwardText: String = "",
    val forwardImages: List<AuthorDynamicImage> = emptyList(),
    val forwardVideoBvid: String = "",
    val forwardVideoTitle: String = "",
    val forwardCoverUrl: String = "",
    val forwardVideoDurationText: String = "",
    val forwardVideoWidth: Int = 0,
    val forwardVideoHeight: Int = 0,
    val forwardIsVerticalVideo: Boolean = false,
    val likeCount: Long = 0,
    val commentCount: Long = 0,
    val forwardCount: Long = 0,
) {
    val resolvedImages: List<AuthorDynamicImage>
        get() = if (images.isNotEmpty()) images else imageUrls.map { AuthorDynamicImage(url = it) }
}

/** UP 主动态游标分页结果。 */
data class AuthorDynamicsPage(
    val items: List<AuthorDynamicItem>,
    val hasMore: Boolean,
    val nextOffset: String,
)

/** 搜索结果中的 UP 主条目。 */
data class SearchCreator(
    val mid: Long,
    val name: String,
    val avatarUrl: String,
    val sign: String,
    val followerCount: Long,
    val videoCount: Int,
    val officialVerify: String = "",
    val officialType: Int = -1,
    val level: Int = 0,
    val isVip: Boolean = false,
    val isFollowed: Boolean = false,
    val roomId: Long = 0L,
)

/** 已关注的 UP 主基础信息（用于补全近期未更新的长尾作者）。 */
@kotlinx.serialization.Serializable
data class FollowedCreator(
    val mid: Long,
    val name: String,
    val avatarUrl: String,
    val sign: String = "",
)

/** 关注列表分页结果。 */
data class FollowingsPage(
    val creators: List<FollowedCreator>,
    val page: Int,
    val total: Int,
    val hasMore: Boolean,
)
