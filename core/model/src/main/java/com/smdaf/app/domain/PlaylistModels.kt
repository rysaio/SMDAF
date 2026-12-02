package com.smdaf.app.domain

/** 播放列表来源类型。 */
enum class PlaylistSourceType(val label: String) {
    AUTHOR_UPLOADS("UP 主顺序播放"),
    AUTHOR_COLLECTION("UP 主合集"),
    AUTHOR_SERIES("UP 主系列"),
    RECOMMENDED_MIX("推荐播放合集"),
    SESSION_TRAIL("本次播放列表"),
}

/** 播放列表中的单条视频项。 */
data class PlaylistItem(
    val bvid: String,
    val title: String,
    val creatorName: String,
    val creatorId: Long,
    val coverUrl: String,
    val durationText: String = "",
    val publishedAtEpochSeconds: Long = 0L,
)

/** YouTube 风格的顺序/合集播放队列（默认倒序）。 */
data class PlaybackPlaylist(
    val id: String,
    val title: String,
    val subtitle: String = "",
    val sourceType: PlaylistSourceType,
    val items: List<PlaylistItem>,
    val currentIndex: Int = 0,
    val reverseOrder: Boolean = true,
) {
    fun orderedItems(): List<PlaylistItem> =
        if (reverseOrder) items.asReversed() else items

    fun currentItem(): PlaylistItem? {
        val ordered = orderedItems()
        return ordered.getOrNull(currentIndex)
    }

    fun nextIndex(): Int? {
        val ordered = orderedItems()
        val candidate = currentIndex + 1
        return candidate.takeIf { it in ordered.indices }
    }

    fun previousIndex(): Int? {
        val ordered = orderedItems()
        val candidate = currentIndex - 1
        return candidate.takeIf { it in ordered.indices }
    }

    fun jumpTo(bvid: String): PlaybackPlaylist {
        val idx = orderedItems().indexOfFirst { it.bvid == bvid }
        return if (idx >= 0) copy(currentIndex = idx) else this
    }

    fun toggledReverse(): PlaybackPlaylist {
        val activeBvid = currentItem()?.bvid
        val nextReverse = !reverseOrder
        val nextOrdered = if (nextReverse) items.asReversed() else items
        val alignedIndex = activeBvid?.let { bvid ->
            nextOrdered.indexOfFirst { it.bvid == bvid }.takeIf { it >= 0 }
        } ?: currentIndex.coerceIn(0, (nextOrdered.size - 1).coerceAtLeast(0))
        return copy(reverseOrder = nextReverse, currentIndex = alignedIndex)
    }
}

/** UP 主空间合集/系列摘要。 */
data class AuthorCollectionSummary(
    val id: Long,
    val mid: Long,
    val title: String,
    val intro: String = "",
    val coverUrl: String = "",
    val totalCount: Int = 0,
    val isSeries: Boolean = false,
    val previewVideos: List<PlaylistItem> = emptyList(),
)

/** UP 主空间合集/系列分页结果。 */
data class AuthorCollectionsPage(
    val collections: List<AuthorCollectionSummary>,
    val hasMore: Boolean = false,
)

/** 视频详情自带的原生 UP 主合集信息（ugc_season）。 */
data class VideoSeasonInfo(
    val seasonId: Long,
    val mid: Long,
    val title: String,
    val intro: String = "",
    val coverUrl: String = "",
    val episodes: List<PlaylistItem> = emptyList(),
)
