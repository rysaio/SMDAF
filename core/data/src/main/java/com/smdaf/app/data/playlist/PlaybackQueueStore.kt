package com.smdaf.app.data.playlist

import com.smdaf.app.domain.PlaybackPlaylist
import com.smdaf.app.domain.PlaylistItem
import com.smdaf.app.domain.PlaylistSourceType
import com.smdaf.app.domain.mergePlaylistItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 「下一个播放」入队结果。 */
enum class EnqueueNextResult {
    ADDED,
    ALREADY_CURRENT,
    IGNORED,
}

/** 从播放队列删除某条视频后的结果。 */
data class QueueRemoveResult(
    val removedItem: PlaylistItem,
    val removedCurrent: Boolean,
    val replacementCurrent: PlaylistItem?,
)

/** 保持小窗/旧会话期间从外层新开视频或合集时挂起的接管意图，待其真正起播再刷新队列。 */
private data class PendingOuterTakeover(
    val bvids: Set<String>,
    val playlist: PlaybackPlaylist? = null,
)

/**
 * 共享播放队列状态仓库：
 * - [activePlaylist] 为应用实际播放队列，[activeNativeCollection] 仅保留进入时的纯净 B 站原生合集/系列；
 * - 跳转链路仅纳入实际起播过的视频，合集内普通跳转插在当前项之后不改原合集顺序，进新合集顺序时刷新队列；
 * - 保持小窗期间从外层新开视频通过 [PendingOuterTakeover] 挂起，仅在真正起播后刷新，返回小窗保持不变。
 */
class PlaybackQueueStore {
    private val mutableActivePlaylist = MutableStateFlow<PlaybackPlaylist?>(null)
    val activePlaylist: StateFlow<PlaybackPlaylist?> = mutableActivePlaylist.asStateFlow()

    private val mutableActiveNativeCollection = MutableStateFlow<PlaybackPlaylist?>(null)
    val activeNativeCollection: StateFlow<PlaybackPlaylist?> = mutableActiveNativeCollection.asStateFlow()

    private val metadataCache = object : LinkedHashMap<String, PlaylistItem>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, PlaylistItem>?): Boolean =
            size > MAX_METADATA_CACHE
    }
    private var pendingOuter: PendingOuterTakeover? = null
    private var queueStarted = false
    private var insertHeadBvid: String? = null

    fun startPlaylist(
        playlist: PlaybackPlaylist,
        startIndex: Int = playlist.currentIndex,
        deferUntilPlayed: Boolean = false,
    ): PlaylistItem? {
        val ordered = playlist.orderedItems()
        if (ordered.isEmpty()) {
            if (!deferUntilPlayed) clearActiveState()
            return null
        }
        val normalized = playlist.copy(currentIndex = startIndex.coerceIn(0, ordered.lastIndex))
        normalized.items.forEach(::cacheMetadata)
        val picked = ordered[normalized.currentIndex]
        if (deferUntilPlayed && queueStarted && mutableActivePlaylist.value != null) {
            pendingOuter = PendingOuterTakeover(bvids = setOf(picked.bvid), playlist = normalized)
            return picked
        }
        applyActivePlaylist(normalized)
        return picked
    }

    fun startFromBvid(playlist: PlaybackPlaylist, bvid: String): PlaylistItem? {
        val index = playlist.orderedItems().indexOfFirst { it.bvid == bvid }.takeIf { it >= 0 } ?: 0
        return startPlaylist(playlist, startIndex = index)
    }

    /** 将视频插入当前播放队列下一位；空队列时先建预备队列，待首个视频起播自动排在其后。 */
    fun enqueueNext(item: PlaylistItem): EnqueueNextResult {
        if (item.bvid.isBlank()) return EnqueueNextResult.IGNORED
        val merged = cacheMetadata(item)
        val current = mutableActivePlaylist.value
        if (current == null || current.items.isEmpty()) {
            queueStarted = false
            mutableActivePlaylist.value = singleItemQueue(merged)
            return EnqueueNextResult.ADDED
        }
        if (!queueStarted) {
            val next = if (current.items.any { it.bvid == merged.bvid }) {
                current.updateItem(merged)
            } else {
                current.copy(items = current.items + merged, currentIndex = 0)
            }
            mutableActivePlaylist.value = next
            return EnqueueNextResult.ADDED
        }
        if (current.currentItem()?.bvid == merged.bvid) {
            mutableActivePlaylist.value = current.updateItem(merged)
            return EnqueueNextResult.ALREADY_CURRENT
        }
        mutableActivePlaylist.value = current.insertAfterCurrent(merged, selectInserted = false)
        return EnqueueNextResult.ADDED
    }

    /** 记录打开/跳转视频页：仅缓存元信息，不把未播视频入队；外层新入口在旧队列存活时仅挂起刷新。 */
    fun recordVideoOpen(
        item: PlaylistItem,
        fromVideo: Boolean,
        fromBvid: String? = null,
        activeMiniBvid: String? = null,
    ) {
        if (item.bvid.isBlank()) return
        cacheMetadata(item)
        insertHeadBvid = null
        if (fromVideo) {
            pendingOuter?.takeIf { fromBvid != null && fromBvid in it.bvids }?.let { pending ->
                pendingOuter = pending.copy(bvids = pending.bvids + item.bvid)
            }
            return
        }
        if (activeMiniBvid != null && activeMiniBvid == item.bvid) {
            pendingOuter = null
            return
        }
        if (queueStarted && mutableActivePlaylist.value != null) {
            pendingOuter = PendingOuterTakeover(bvids = setOf(item.bvid))
        }
    }

    /** 从悬浮小窗返回原视频页：撤销挂起的外层刷新并保持既有播放队列。 */
    fun onReturnToMiniPlayer(bvid: String) {
        pendingOuter = null
        insertHeadBvid = null
        alignCurrentTo(bvid)
    }

    /** 退回上级视频页时按视频返回栈校准当前指针与下次起播插入锚点；有其他小窗在播时保持小窗为当前项。 */
    fun syncVideoStack(videoStackBvids: List<String>, pinnedMiniBvid: String?) {
        val current = mutableActivePlaylist.value ?: return
        if (!queueStarted) return
        val topBvid = videoStackBvids.lastOrNull() ?: return
        if (pinnedMiniBvid != null && pinnedMiniBvid != topBvid) {
            alignCurrentTo(pinnedMiniBvid)
            return
        }
        if (pendingOuter?.let { topBvid in it.bvids } == true) return
        val ordered = current.orderedItems()
        for (i in videoStackBvids.lastIndex downTo 0) {
            val idx = ordered.indexOfFirst { it.bvid == videoStackBvids[i] }
            if (idx >= 0) {
                insertHeadBvid = null
                if (idx != current.currentIndex) mutableActivePlaylist.value = current.copy(currentIndex = idx)
                return
            }
        }
        insertHeadBvid = topBvid
    }

    /** 记录实际开始播放的视频：处理外层接管刷新、预备队列衔接、已有项对齐或当前项后插入。 */
    fun recordVideoPlayed(item: PlaylistItem) {
        if (item.bvid.isBlank()) return
        val merged = cacheMetadata(item)
        val pending = pendingOuter
        if (pending != null && merged.bvid in pending.bvids) {
            val deferred = pending.playlist?.takeIf { it.orderedItems().any { ep -> ep.bvid == merged.bvid } }
            val next = deferred?.updateItem(merged)?.jumpTo(merged.bvid) ?: singleItemQueue(merged)
            applyActivePlaylist(next)
            return
        }
        val current = mutableActivePlaylist.value
        if (current == null || current.items.isEmpty()) {
            applyActivePlaylist(singleItemQueue(merged))
            return
        }
        val existingIdx = current.orderedItems().indexOfFirst { it.bvid == merged.bvid }
        if (!queueStarted) {
            queueStarted = true
            insertHeadBvid = null
            mutableActivePlaylist.value = if (existingIdx >= 0) {
                current.updateItem(merged).copy(currentIndex = existingIdx)
            } else {
                current.insertAtHead(merged, selectInserted = true)
            }
            return
        }
        if (existingIdx >= 0) {
            insertHeadBvid = null
            mutableActivePlaylist.value = current.updateItem(merged).copy(currentIndex = existingIdx)
            return
        }
        val insertHead = insertHeadBvid == merged.bvid
        insertHeadBvid = null
        mutableActivePlaylist.value = if (insertHead) {
            current.insertAtHead(merged, selectInserted = true)
        } else {
            current.insertAfterCurrent(merged, selectInserted = true)
        }
    }

    /** 视频详情加载完成后，补全缓存及当前队列/原生合集里对应条目的元信息。 */
    fun updateItemMetadata(item: PlaylistItem) {
        if (item.bvid.isBlank()) return
        val merged = cacheMetadata(item)
        mutableActivePlaylist.value?.let { current ->
            val updated = current.updateItem(merged)
            if (updated != current) mutableActivePlaylist.value = updated
        }
        mutableActiveNativeCollection.value?.let { native ->
            val updated = native.updateItem(merged)
            if (updated != native) mutableActiveNativeCollection.value = updated
        }
    }

    fun jumpTo(bvid: String): PlaylistItem? {
        val current = mutableActivePlaylist.value ?: return null
        pendingOuter = null
        insertHeadBvid = null
        queueStarted = true
        val updated = current.jumpTo(bvid)
        mutableActivePlaylist.value = updated
        return updated.currentItem()
    }

    fun advanceNext(wrapAround: Boolean = false): PlaylistItem? {
        val current = mutableActivePlaylist.value ?: return null
        val next = current.nextIndex(wrapAround = wrapAround) ?: return null
        val updated = current.copy(currentIndex = next)
        mutableActivePlaylist.value = updated
        return updated.currentItem()
    }

    fun movePrevious(): PlaylistItem? {
        val current = mutableActivePlaylist.value ?: return null
        val prev = current.previousIndex() ?: return null
        val updated = current.copy(currentIndex = prev)
        mutableActivePlaylist.value = updated
        return updated.currentItem()
    }

    fun moveItem(fromIndex: Int, toIndex: Int) {
        val current = mutableActivePlaylist.value ?: return
        val reordered = current.moveItem(fromIndex, toIndex)
        if (reordered != current) {
            mutableActivePlaylist.value = reordered
        }
    }

    /** 从当前播放队列删除展示顺序位于 [index] 的视频，返回删除详情供调用方决定是否切播。 */
    fun removeItemAt(index: Int): QueueRemoveResult? {
        val current = mutableActivePlaylist.value ?: return null
        val ordered = current.orderedItems()
        if (index !in ordered.indices) return null
        val safeCurrent = current.currentIndex.coerceIn(0, ordered.lastIndex)
        val removedItem = ordered[index]
        val removedCurrent = index == safeCurrent
        val updated = current.removeItemAt(index)
        if (updated == null) {
            insertHeadBvid = null
            queueStarted = false
            mutableActivePlaylist.value = null
            return QueueRemoveResult(
                removedItem = removedItem,
                removedCurrent = true,
                replacementCurrent = null,
            )
        }
        mutableActivePlaylist.value = updated
        return QueueRemoveResult(
            removedItem = removedItem,
            removedCurrent = removedCurrent,
            replacementCurrent = updated.currentItem(),
        )
    }

    fun toggleReverseOrder() {
        mutableActivePlaylist.value = mutableActivePlaylist.value?.toggledReverse()
    }

    fun clear() {
        metadataCache.clear()
        clearActiveState()
    }

    private fun clearActiveState() {
        pendingOuter = null
        insertHeadBvid = null
        queueStarted = false
        mutableActiveNativeCollection.value = null
        mutableActivePlaylist.value = null
    }

    private fun applyActivePlaylist(playlist: PlaybackPlaylist) {
        pendingOuter = null
        insertHeadBvid = null
        queueStarted = true
        mutableActivePlaylist.value = playlist
        mutableActiveNativeCollection.value = if (playlist.sourceType.isNativeCollectionOrSeries) playlist else null
    }

    private fun alignCurrentTo(bvid: String) {
        val current = mutableActivePlaylist.value ?: return
        val idx = current.orderedItems().indexOfFirst { it.bvid == bvid }
        if (idx >= 0 && idx != current.currentIndex) {
            mutableActivePlaylist.value = current.copy(currentIndex = idx)
        }
    }

    private fun singleItemQueue(item: PlaylistItem) = PlaybackPlaylist(
        id = SESSION_TRAIL_ID,
        title = PlaylistSourceType.SESSION_TRAIL.label,
        sourceType = PlaylistSourceType.SESSION_TRAIL,
        items = listOf(item),
        currentIndex = 0,
        reverseOrder = false,
    )

    private fun cacheMetadata(item: PlaylistItem): PlaylistItem {
        val merged = metadataCache[item.bvid]?.let { mergePlaylistItem(it, item) } ?: item
        metadataCache[item.bvid] = merged
        return merged
    }

    companion object {
        const val SESSION_TRAIL_ID = "session-trail"
        private const val MAX_METADATA_CACHE = 32
    }
}
