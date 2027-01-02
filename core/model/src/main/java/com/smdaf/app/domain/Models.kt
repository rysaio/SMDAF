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
    val danmakuCount: Long = 0L,
    val publishedText: String = "",
    val badges: List<String> = emptyList(),
    val cid: Long = 0L,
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

data class DownloadedVideo(
    val key: String,
    val video: LibraryVideo,
    val partId: Long,
    val quality: String,
    val frameLabel: String?,
    val pageNumber: Int = 0,
    val pageTitle: String = "",
    val bytes: Long = 0L,
)

data class VideoPage(
    val cid: Long,
    val page: Int,
    val part: String,
    val durationSeconds: Long = 0L,
)

/** B 站联合创作（联合投稿）成员信息，对应 `/x/web-interface/view` 的 `staff` 条目。 */
data class VideoStaffMember(
    val mid: Long,
    val name: String,
    val role: String,
    val avatarUrl: String = "",
    val followerCount: Long = 0L,
)

data class VideoChapter(
    val title: String,
    val startMs: Long,
    val endMs: Long = 0L,
    val coverUrl: String = "",
)

enum class SponsorBlockSkipMode(val label: String) {
    AUTO("自动跳过"),
    MANUAL("手动点按跳过"),
}

enum class SponsorBlockCategory(
    val apiName: String,
    val label: String,
) {
    SPONSOR("sponsor", "恰饭广告"),
    SELFPROMO("selfpromo", "推广片段"),
    INTRO("intro", "片头"),
    OUTRO("outro", "片尾"),
    INTERACTION("interaction", "三连提醒"),
    FILLER("filler", "闲聊水时长"),
    PREVIEW("preview", "预告回顾"),
    MUSIC_OFFTOPIC("music_offtopic", "非音乐部分"),
    OTHER("other", "空降片段");

    companion object {
        fun fromApiName(raw: String): SponsorBlockCategory =
            entries.firstOrNull { it.apiName.equals(raw.trim(), ignoreCase = true) } ?: OTHER
    }
}

data class SponsorSegment(
    val uuid: String,
    val startMs: Long,
    val endMs: Long,
    val category: SponsorBlockCategory,
    val actionType: String = "skip",
)

@kotlinx.serialization.Serializable
data class VideoTag(
    val id: Long = 0L,
    val name: String,
    val type: String = "",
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
    val tags: List<VideoTag> = emptyList(),
    val width: Int = 0,
    val height: Int = 0,
    val isVertical: Boolean = false,
    val ugcSeason: VideoSeasonInfo? = null,
    val pages: List<VideoPage> = emptyList(),
    val staff: List<VideoStaffMember> = emptyList(),
) {
    val resolvedIsVertical: Boolean
        get() = isVertical || (width > 0 && height > 0 && height > width)

    val tagNames: List<String>
        get() = tags.mapNotNull { it.name.trim().takeIf(String::isNotEmpty) }.distinctBy { it.lowercase() }

    val hasMultiplePages: Boolean
        get() = pages.size > 1

    fun pageForCid(targetCid: Long = cid): VideoPage? =
        pages.firstOrNull { it.cid == targetCid } ?: pages.firstOrNull()

    fun nextPageAfter(currentCid: Long): VideoPage? {
        if (pages.size <= 1) return null
        val index = pages.indexOfFirst { it.cid == currentCid }
        return if (index >= 0) pages.getOrNull(index + 1) else null
    }
}

data class CommentPicture(
    val url: String,
    val width: Int = 0,
    val height: Int = 0,
)

enum class CommentSortMode(
    val label: String,
    val wbiMode: Int,
    val legacySort: Int,
) {
    HOT("热门", wbiMode = 3, legacySort = 2),
    LATEST("最新", wbiMode = 2, legacySort = 0),
}

data class DiscussionComment(
    val id: Long,
    val author: String,
    val text: String,
    val likeCount: Long,
    val createdAtEpochSeconds: Long,
    val authorMid: Long = 0L,
    val authorAvatar: String = "",
    val hateCount: Long = 0L,
    val replyCount: Int = 0,
    val rootId: Long = 0L,
    val parentId: Long = 0L,
    val dialogId: Long = 0L,
    val userAction: Int = 0,
    val isTop: Boolean = false,
    val upLiked: Boolean = false,
    val location: String = "",
    val pictures: List<CommentPicture> = emptyList(),
    val emoteUrls: Map<String, String> = emptyMap(),
) {
    val isLiked: Boolean get() = userAction == 1
    val isHated: Boolean get() = userAction == 2
    val isReplyToSubReply: Boolean get() = rootId > 0L && parentId > 0L && parentId != rootId
}

data class CommentPage(
    val comments: List<DiscussionComment>,
    val totalCount: Int = 0,
    val hasMore: Boolean = false,
    val nextOffset: String = "",
    val nextPage: Int = 2,
    val rawCount: Int = comments.size,
    val filteredOutCount: Int = 0,
)

data class CommentSubRepliesPage(
    val root: DiscussionComment? = null,
    val replies: List<DiscussionComment> = emptyList(),
    val totalCount: Int = 0,
    val hasMore: Boolean = false,
    val page: Int = 1,
)

data class CommentReplyTarget(
    val rootId: Long,
    val parentId: Long,
    val targetAuthor: String,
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

enum class VideoCodecPreference(
    val label: String,
    val shortLabel: String,
) {
    AUTO("智能自动", "自动"),
    AV1("AV1", "AV1"),
    HEVC("HEVC / H.265", "HEVC"),
    AVC("AVC / H.264", "AVC"),
}

enum class RifeBackend(val label: String) {
    VULKAN("Vulkan"),
    QNN("QNN"),
}

class RifeModel private constructor(
    val name: String,
    val version: String,
    val family: String,
    val backend: RifeBackend,
) {
    val label: String get() = if (backend == RifeBackend.QNN) "$family QNN" else family
    val displayLabel: String get() = "$family · ${backend.label}"

    val preferredGenerationQuality: String?
        get() = if (backend == RifeBackend.QNN) "720P" else null

    fun supportsGenerationSize(width: Int, height: Int): Boolean = when (backend) {
        RifeBackend.QNN -> height in 1..768 && width in height..1280
        RifeBackend.VULKAN -> minOf(width, height) in 1..1080 && maxOf(width, height) <= 1920
    }

    companion object {
        val V4_25_LITE = RifeModel("V4_25_LITE", "4.25-lite", "4.25 Lite", RifeBackend.VULKAN)
        val V4_25_LITE_QNN = RifeModel("V4_25_LITE_QNN", "4.25-lite-qnn", "4.25 Lite", RifeBackend.QNN)
        val generationModels = listOf(V4_25_LITE, V4_25_LITE_QNN)
        private val storedModels = generationModels + RifeModel("V4_6", "4.6", "4.6", RifeBackend.VULKAN)

        fun fromStorage(raw: String?): RifeModel? =
            storedModels.firstOrNull { it.name == raw || it.version == raw }
    }
}

enum class PlayerEngineType(
    val label: String,
    val shortLabel: String,
) {
    MEDIA3("Media3 内核（默认）", "Media3"),
    LIBMPV("libmpv 内核（高画质）", "libmpv"),
}

enum class VideoTransitionStyle(
    val label: String,
    val shortLabel: String,
) {
    DEFAULT("默认", "默认"),
    CUPERTINO("Cupertino", "Cupertino"),
}

enum class MiniPlayerMode(
    val label: String,
    val description: String?,
) {
    OFF("关闭", null),
    NORMAL("普通", "返回时收起到小窗，打开新视频后关闭小窗"),
    PERSISTENT("持久", "视频页内保持小窗，从列表自动播放时关闭"),
    ABSOLUTE("绝对", "打开新视频始终保持小窗，直到手动播放或关闭"),
}

enum class UpdateChannel(
    val label: String,
    val description: String,
) {
    STABLE("正式版", "仅获取正式发布版本"),
    BETA("测试版", "获取所有版本中的最新版本"),
}

enum class LogExportScope(
    val label: String,
    val description: String,
) {
    CRASH_SUMMARY("崩溃摘要", "仅导出设备信息与近期崩溃摘要"),
    DETAILED_LOGS("崩溃摘要与详细日志", "包含崩溃摘要、详细运行日志与播放器状态"),
}

data class PlayerDiagnosticsReport(
    val engineLabel: String = "",
    val playbackState: String = "",
    val resolution: String = "",
    val positionLabel: String = "",
    val surfaceAndMode: String = "",
    val queueAndCacheSummary: String = "",
    val lastError: String? = null,
    val recentEvents: List<String> = emptyList(),
)

data class CodecDecodeSupport(
    val codec: VideoCodecPreference,
    val hardwareSupported: Boolean,
    val softwareSupported: Boolean = true,
    val hardwareDecoderName: String = "",
    val maxHardwareResolutionLabel: String = "",
    val supports10BitHardware: Boolean = false,
) {
    val statusBadge: String
        get() = when {
            hardwareSupported && maxHardwareResolutionLabel.isNotBlank() -> "硬解 · $maxHardwareResolutionLabel"
            hardwareSupported -> "支持硬解"
            softwareSupported -> "仅软解"
            else -> "不支持"
        }
}

data class DeviceCodecReport(
    val av1: CodecDecodeSupport,
    val hevc: CodecDecodeSupport,
    val avc: CodecDecodeSupport,
    val supportsHdr10Display: Boolean = false,
    val supportsHdr10HardwareDecode: Boolean = false,
    val supportsDolbyVisionDisplay: Boolean = false,
    val supportsDolbyVisionHardwareDecode: Boolean = false,
    val maxDisplayRefreshRate: Float = 60f,
) {
    val recommendedAutoCodec: VideoCodecPreference
        get() = when {
            av1.hardwareSupported -> VideoCodecPreference.AV1
            hevc.hardwareSupported -> VideoCodecPreference.HEVC
            else -> VideoCodecPreference.AVC
        }

    val supportsHdr10Pipeline: Boolean
        get() = supportsHdr10HardwareDecode && supportsHdr10Display

    val supportsDolbyVisionPipeline: Boolean
        get() = supportsDolbyVisionHardwareDecode && supportsDolbyVisionDisplay

    fun supportFor(preference: VideoCodecPreference): CodecDecodeSupport? = when (preference) {
        VideoCodecPreference.AUTO -> supportFor(recommendedAutoCodec)
        VideoCodecPreference.AV1 -> av1
        VideoCodecPreference.HEVC -> hevc
        VideoCodecPreference.AVC -> avc
    }

    fun autoRecommendationSummary(): String = when (recommendedAutoCodec) {
        VideoCodecPreference.AV1 -> "当前设备支持 AV1 硬解，自动模式优先选用 AV1"
        VideoCodecPreference.HEVC -> "当前设备支持 HEVC 硬解，自动模式优先选用 HEVC"
        else -> "当前设备优先支持 AVC 硬解，自动模式优先选用 AVC"
    }

    companion object {
        val Fallback = DeviceCodecReport(
            av1 = CodecDecodeSupport(VideoCodecPreference.AV1, hardwareSupported = false, softwareSupported = true),
            hevc = CodecDecodeSupport(VideoCodecPreference.HEVC, hardwareSupported = true, softwareSupported = true),
            avc = CodecDecodeSupport(VideoCodecPreference.AVC, hardwareSupported = true, softwareSupported = true),
        )
    }
}

data class SmdafSettings(
    val aiEndpoint: String = "",
    val aiModel: String = "",
    val appBrightness: Float = 1.00f,
    val autoCollapseBars: Boolean = false,
    val notificationsEnabled: Boolean = true,
    val backgroundPlayback: Boolean = false,
    val backgroundKeepVideoStream: Boolean = false,
    val autoPlayOnOpen: Boolean = true,
    val autoPlayCollection: Boolean = false,
    val miniPlayerOnExit: Boolean = true,
    val keepMiniPlayerOnNewVideo: Boolean = true,
    val absoluteKeepMiniPlayer: Boolean = false,
    val playerSingleLoop: Boolean = false,
    val playerListLoop: Boolean = false,
    val playerAspectMode: PlayerAspectMode = PlayerAspectMode.FIT,
    val playerPlaybackSpeed: Float = 1f,
    val playerVolume: Float = 1f,
    val volumeEqualizerEnabled: Boolean = true,
    val videoCodecPreference: VideoCodecPreference = VideoCodecPreference.AUTO,
    val playerEngine: PlayerEngineType = PlayerEngineType.MEDIA3,
    val frameInterpolationEnabled: Boolean = false,
    val rifeEnabled: Boolean = false,
    val rifeModel: RifeModel = RifeModel.V4_25_LITE,
    val showVideoFps: Boolean = false,
    val preferOfficialUposCdn: Boolean = false,
    val enableWebPlayinfoFallback: Boolean = false,
    val discoverDualColumn: Boolean = false,
    val discoverAmbientStrength: Float = 1.00f,
    val enableInAppRecommend: Boolean = true,
    val sponsorBlockEnabled: Boolean = false,
    val sponsorBlockSkipMode: SponsorBlockSkipMode = SponsorBlockSkipMode.AUTO,
    val videoTransitionStyle: VideoTransitionStyle = VideoTransitionStyle.DEFAULT,
    val animatedDescriptionExpand: Boolean = false,
    val commentsEnabled: Boolean = true,
    val detailedLoggingEnabled: Boolean = false,
    val updateChannel: UpdateChannel = UpdateChannel.BETA,
) {
    val miniPlayerMode: MiniPlayerMode
        get() = when {
            !miniPlayerOnExit -> MiniPlayerMode.OFF
            !keepMiniPlayerOnNewVideo -> MiniPlayerMode.NORMAL
            !absoluteKeepMiniPlayer -> MiniPlayerMode.PERSISTENT
            else -> MiniPlayerMode.ABSOLUTE
        }
}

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

/** B 站视频稿件当前账号的互动关系状态（来自 `x/web-interface/archive/relation`）。 */
data class VideoInteractionState(
    val isLiked: Boolean = false,
    val isDisliked: Boolean = false,
    val isFavorited: Boolean = false,
)

/** B 站用户创建或收藏的收藏夹/合集条目。 */
data class BilibiliFavoriteFolder(
    val id: Long,
    val title: String,
    val mediaCount: Int = 0,
    val isFavorited: Boolean = false,
    val isDefault: Boolean = false,
    val coverUrl: String = "",
    val secondaryCoverUrl: String = "",
    val intro: String = "",
    val updatedAtEpochSeconds: Long = 0L,
    val isPrivate: Boolean = false,
    val isCollected: Boolean = false,
    val isSeason: Boolean = false,
    val creatorName: String = "",
    val creatorMid: Long = 0L,
)

enum class FavoriteFolderSortOrder(val apiValue: String, val label: String) {
    MTIME("mtime", "默认排序"),
    VIEW("view", "最多播放"),
    PUBTIME("pubtime", "最新投稿"),
}

data class FavoriteResourceItem(
    val id: Long,
    val type: Int = 2,
    val bvid: String,
    val title: String,
    val creatorName: String,
    val creatorId: Long,
    val creatorAvatar: String = "",
    val coverUrl: String,
    val durationText: String = "",
    val viewCount: Long = 0L,
    val danmakuCount: Long = 0L,
    val publishedAtEpochSeconds: Long = 0L,
    val favoritedAtEpochSeconds: Long = 0L,
    val isInvalid: Boolean = false,
)

data class FavoriteResourcesPage(
    val folder: BilibiliFavoriteFolder? = null,
    val items: List<FavoriteResourceItem>,
    val hasMore: Boolean = false,
    val page: Int = 1,
)

