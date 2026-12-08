package com.smdaf.app.domain

/** 播放列表来源类型。 */
enum class PlaylistSourceType(val label: String) {
    AUTHOR_UPLOADS("UP 主顺序播放"),
    AUTHOR_COLLECTION("UP 主合集"),
    AUTHOR_SERIES("UP 主系列"),
    RECOMMENDED_MIX("推荐播放合集"),
    SESSION_TRAIL("播放队列");

    /** 是否属于 B 站原生合集或系列（非临时播放列表/推荐混播）。 */
    val isNativeCollectionOrSeries: Boolean
        get() = this == AUTHOR_COLLECTION || this == AUTHOR_SERIES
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

/**
 * 将合集/系列条目按发布时间（`publishedAtEpochSeconds`）统一规整为「正序（从旧到新）」基准序列：
 * - 只要条目包含有效发布时间，则按发布时间升序排列（相同时间戳保持原相对顺序，缺失时间戳的条目排在末尾）；
 * - 若全部条目均无发布时间，则保持原始顺序。
 */
fun List<PlaylistItem>.normalizeChronologicalOrder(): List<PlaylistItem> {
    if (size <= 1) return this
    if (none { it.publishedAtEpochSeconds > 0L }) return this
    return withIndex()
        .sortedWith(
            compareBy<IndexedValue<PlaylistItem>>(
                { if (it.value.publishedAtEpochSeconds > 0L) 0 else 1 },
                { it.value.publishedAtEpochSeconds },
                { it.index },
            ),
        )
        .map { it.value }
}

/** 合并同 `bvid` 条目的非空元信息，避免详情回填或缓存命中时覆盖已有字段。 */
fun mergePlaylistItem(existing: PlaylistItem, incoming: PlaylistItem): PlaylistItem =
    existing.copy(
        title = incoming.title.ifBlank { existing.title },
        creatorName = incoming.creatorName.ifBlank { existing.creatorName },
        creatorId = incoming.creatorId.takeIf { it > 0L } ?: existing.creatorId,
        coverUrl = incoming.coverUrl.ifBlank { existing.coverUrl },
        durationText = incoming.durationText.ifBlank { existing.durationText },
        publishedAtEpochSeconds = incoming.publishedAtEpochSeconds.takeIf { it > 0L }
            ?: existing.publishedAtEpochSeconds,
    )

/** YouTube 风格的顺序/合集播放队列（默认倒序，即最新发布在前）。 */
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

    fun nextIndex(wrapAround: Boolean = false): Int? {
        val ordered = orderedItems()
        if (ordered.isEmpty()) return null
        val candidate = currentIndex + 1
        return when {
            candidate in ordered.indices -> candidate
            wrapAround -> 0
            else -> null
        }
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

    fun updateItem(item: PlaylistItem): PlaybackPlaylist {
        val idx = items.indexOfFirst { it.bvid == item.bvid }
        if (idx < 0) return this
        val updated = mergePlaylistItem(items[idx], item)
        if (updated == items[idx]) return this
        val nextItems = items.toMutableList().apply { this[idx] = updated }
        return copy(items = nextItems)
    }

    /**
     * 将 [item] 插入到当前播放项的下一个位置（若队列中已存在同 `bvid` 则先移出再插入）：
     * - 若 `item.bvid` 正是当前播放项，仅合并元信息；
     * - [selectInserted] 为 true 时将当前指针切到新插入项（合集内普通跳转），为 false 时保持原当前项（「下一个播放」）。
     */
    fun insertAfterCurrent(
        item: PlaylistItem,
        selectInserted: Boolean = false,
    ): PlaybackPlaylist {
        val ordered = orderedItems().toMutableList()
        if (ordered.isEmpty()) {
            return copy(items = listOf(item), currentIndex = 0)
        }
        val safeCurrent = currentIndex.coerceIn(0, ordered.lastIndex)
        if (ordered[safeCurrent].bvid == item.bvid) {
            ordered[safeCurrent] = mergePlaylistItem(ordered[safeCurrent], item)
            return copy(
                items = if (reverseOrder) ordered.asReversed() else ordered,
                currentIndex = safeCurrent,
            )
        }
        var adjustedCurrent = safeCurrent
        val existingIdx = ordered.indexOfFirst { it.bvid == item.bvid }
        val resolvedItem = if (existingIdx >= 0) {
            val existing = ordered.removeAt(existingIdx)
            if (existingIdx < adjustedCurrent) adjustedCurrent -= 1
            mergePlaylistItem(existing, item)
        } else {
            item
        }
        val insertPos = (adjustedCurrent + 1).coerceIn(0, ordered.size)
        ordered.add(insertPos, resolvedItem)
        val nextIndex = if (selectInserted) insertPos else adjustedCurrent
        return copy(
            items = if (reverseOrder) ordered.asReversed() else ordered,
            currentIndex = nextIndex,
        )
    }

    /** 将 [item] 插入到当前播放顺序队首（如返回未播过的根视频并起播，或在预加入队列前起播首视频）。 */
    fun insertAtHead(
        item: PlaylistItem,
        selectInserted: Boolean = true,
    ): PlaybackPlaylist {
        val ordered = orderedItems().toMutableList()
        val existingIdx = ordered.indexOfFirst { it.bvid == item.bvid }
        var adjustedCurrent = currentIndex.coerceIn(0, (ordered.size - 1).coerceAtLeast(0))
        val resolvedItem = if (existingIdx >= 0) {
            val existing = ordered.removeAt(existingIdx)
            if (existingIdx < adjustedCurrent) adjustedCurrent -= 1
            mergePlaylistItem(existing, item)
        } else {
            item
        }
        ordered.add(0, resolvedItem)
        val nextIndex = if (selectInserted) 0 else (adjustedCurrent + 1).coerceIn(0, ordered.lastIndex)
        return copy(
            items = if (reverseOrder) ordered.asReversed() else ordered,
            currentIndex = nextIndex,
        )
    }

    /** 在当前展示顺序下将 [fromIndex] 条目移动至 [toIndex]，同步校准 [currentIndex] 以持续指向原当前视频。 */
    fun moveItem(fromIndex: Int, toIndex: Int): PlaybackPlaylist {
        val ordered = orderedItems().toMutableList()
        if (fromIndex !in ordered.indices || toIndex !in ordered.indices || fromIndex == toIndex) {
            return this
        }
        val safeCurrent = currentIndex.coerceIn(0, ordered.lastIndex)
        val moved = ordered.removeAt(fromIndex)
        ordered.add(toIndex, moved)
        val nextCurrent = when {
            fromIndex == safeCurrent -> toIndex
            fromIndex < safeCurrent && toIndex >= safeCurrent -> safeCurrent - 1
            fromIndex > safeCurrent && toIndex <= safeCurrent -> safeCurrent + 1
            else -> safeCurrent
        }
        return copy(
            items = if (reverseOrder) ordered.asReversed() else ordered,
            currentIndex = nextCurrent,
        )
    }

    /**
     * 从当前展示顺序中删除位于 [index] 的条目，并同步校准 [currentIndex]：
     * - 删除唯一条目时返回 `null`（队列清空）；
     * - 删除非当前条目时继续指向原当前播放项；
     * - 删除当前条目时指向后继条目（若为末项则回退至新末项）。
     */
    fun removeItemAt(index: Int): PlaybackPlaylist? {
        val ordered = orderedItems().toMutableList()
        if (index !in ordered.indices) return this
        if (ordered.size == 1) return null
        val safeCurrent = currentIndex.coerceIn(0, ordered.lastIndex)
        ordered.removeAt(index)
        val nextCurrent = when {
            index < safeCurrent -> safeCurrent - 1
            index == safeCurrent -> safeCurrent.coerceAtMost(ordered.lastIndex)
            else -> safeCurrent
        }
        return copy(
            items = if (reverseOrder) ordered.asReversed() else ordered,
            currentIndex = nextCurrent,
        )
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
