package com.smdaf.app.data.playlist

import com.smdaf.app.domain.PlaybackDebugTrace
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

class PlaybackQueueStore {
    private val mutableActivePlaylist = MutableStateFlow<PlaybackPlaylist?>(null)
    val activePlaylist: StateFlow<PlaybackPlaylist?> = mutableActivePlaylist.asStateFlow()

    private val mutableActiveNativeCollection = MutableStateFlow<PlaybackPlaylist?>(null)
    val activeNativeCollection: StateFlow<PlaybackPlaylist?> = mutableActiveNativeCollection.asStateFlow()

    private val metadataCache = object : LinkedHashMap<String, PlaylistItem>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, PlaylistItem>?): Boolean =
            size > MAX_METADATA_CACHE
    }
    private var base: PlaybackPlaylist? = null
    private val playNext = linkedMapOf<String, PlaylistItem>()
    private var playingExtra = false

    val basePlaylist: PlaybackPlaylist?
        get() = base?.takeIf { it.items.isNotEmpty() }

    val hasPlayNext: Boolean
        get() = playNext.isNotEmpty() || playingExtra

    val nextIsPlayNext: Boolean
        get() {
            val current = activePlaylist.value ?: return false
            val next = current.orderedItems().getOrNull(current.currentIndex + 1) ?: return false
            return next.bvid in playNext
        }

    fun beginPlayback(item: PlaylistItem, collection: PlaybackPlaylist? = null) {
        if (item.bvid.isBlank()) return
        if (base != null && activePlaylist.value?.currentItem()?.bvid == item.bvid) {
            updateItemMetadata(item)
            return
        }
        val selected = collection?.takeIf { list -> list.items.any { it.bvid == item.bvid } }
        val merged = cacheMetadata(item)
        activate(selected?.updateItem(merged)?.jumpTo(item.bvid) ?: sessionQueue(listOf(merged)))
        PlaybackDebugTrace.record("Queue") { "beginPlayback(${item.bvid}, col=${selected?.id}) -> ${debugSummary()}" }
    }

    fun startPlaylist(
        playlist: PlaybackPlaylist,
        startIndex: Int = playlist.currentIndex,
    ): PlaylistItem? {
        val ordered = playlist.orderedItems()
        if (ordered.isEmpty()) {
            endPlayback()
            return null
        }
        val normalized = playlist.copy(currentIndex = startIndex.coerceIn(ordered.indices))
        activate(normalized)
        return normalized.currentItem()
    }

    private fun activate(playlist: PlaybackPlaylist) {
        playingExtra = false
        val picked = playlist.currentItem() ?: return
        val ordered = playlist.orderedItems().distinctBy { it.bvid }
        val normalized = playlist.withOrder(ordered, picked.bvid)
        base = normalized
        mutableActiveNativeCollection.value = normalized.takeIf { it.sourceType.isNativeCollectionOrSeries }
        if (playNext.isEmpty()) {
            mutableActivePlaylist.value = normalized
            return
        }
        val visible = ordered.filterNot { it.bvid in playNext && it.bvid != picked.bvid }.toMutableList()
        val index = visible.indexOfFirst { it.bvid == picked.bvid }
        visible.addAll(index + 1, playNext.values.filterNot { it.bvid == picked.bvid })
        edit(normalized.withOrder(visible, picked.bvid))
    }

    fun enqueueNext(item: PlaylistItem): EnqueueNextResult {
        if (item.bvid.isBlank()) return EnqueueNextResult.IGNORED
        val current = activePlaylist.value
        val existing = current?.items?.firstOrNull { it.bvid == item.bvid } ?: playNext[item.bvid]
        val merged = cacheMetadata(existing?.let { mergePlaylistItem(it, item) } ?: item)
        if (base != null && current?.currentItem()?.bvid == item.bvid) {
            updateItemMetadata(merged)
            return EnqueueNextResult.ALREADY_CURRENT
        }
        prependPlayNext(merged)
        if (base == null || current == null) {
            mutableActivePlaylist.value = sessionQueue(playNext.values.toList())
        } else {
            edit(current.insertAfterCurrent(merged))
        }
        PlaybackDebugTrace.record("Queue") { "enqueueNext(${item.bvid}) -> ${debugSummary()}" }
        return EnqueueNextResult.ADDED
    }

    private fun prependPlayNext(item: PlaylistItem) {
        val remaining = playNext.values.filterNot { it.bvid == item.bvid }
        playNext.clear()
        playNext[item.bvid] = item
        remaining.associateByTo(playNext) { it.bvid }
    }

    fun recordVideoPlayed(item: PlaylistItem) {
        if (item.bvid.isBlank()) return
        if (activePlaylist.value?.currentItem()?.bvid != item.bvid) return
        if (base == null) beginPlayback(item)
        if (playNext.remove(item.bvid) != null && base?.items?.none { it.bvid == item.bvid } == true) {
            playingExtra = true
        }
        updateItemMetadata(item)
        PlaybackDebugTrace.record("Queue") { "recordVideoPlayed(${item.bvid}) -> ${debugSummary()}" }
    }

    fun updateItemMetadata(item: PlaylistItem) {
        if (item.bvid.isBlank()) return
        val merged = cacheMetadata(item)
        playNext[item.bvid]?.let { existing ->
            playNext[item.bvid] = mergePlaylistItem(existing, merged)
        }
        base = base?.updateItem(merged)
        mutableActiveNativeCollection.value = activeNativeCollection.value?.updateItem(merged)
        mutableActivePlaylist.value = activePlaylist.value?.updateItem(merged)
    }

    fun jumpTo(bvid: String): PlaylistItem? {
        val current = activePlaylist.value ?: return null
        val picked = current.items.firstOrNull { it.bvid == bvid } ?: return null
        if (base == null) {
            activate(sessionQueue(listOf(picked)))
        } else if (current.currentItem()?.bvid != bvid) {
            val selected = current.jumpTo(bvid)
            val leavingExtra = playingExtra
            playingExtra = false
            base = base?.jumpTo(bvid)
            mutableActivePlaylist.value = if (leavingExtra) {
                selected.removeItemAt(current.currentIndex)
            } else {
                selected
            }
        }
        PlaybackDebugTrace.record("Queue") { "jumpTo($bvid) -> ${debugSummary()}" }
        return picked
    }

    fun advanceNext(wrapAround: Boolean = false): PlaylistItem? {
        val current = activePlaylist.value ?: return null
        val next = current.nextIndex(wrapAround) ?: return null
        return jumpTo(current.orderedItems()[next].bvid)
    }

    fun movePrevious(): PlaylistItem? {
        val current = activePlaylist.value ?: return null
        val previous = current.previousIndex() ?: return null
        return jumpTo(current.orderedItems()[previous].bvid)
    }

    fun moveItem(fromIndex: Int, toIndex: Int) {
        val current = activePlaylist.value ?: return
        val reordered = current.moveItem(fromIndex, toIndex)
        if (reordered !== current) edit(reordered)
    }

    fun removeItemAt(index: Int): QueueRemoveResult? {
        val current = activePlaylist.value ?: return null
        val removed = current.orderedItems().getOrNull(index) ?: return null
        val removedCurrent = index == current.currentIndex
        playNext.remove(removed.bvid)
        if (removedCurrent) playingExtra = false
        val updated = current.removeItemAt(index)
        if (updated == null) {
            base = null
            mutableActivePlaylist.value = null
        } else {
            edit(updated)
        }
        return QueueRemoveResult(removed, removedCurrent, updated?.currentItem())
    }

    fun toggleReverseOrder() {
        activePlaylist.value?.let { edit(it.toggledReverse()) }
    }

    private fun edit(playlist: PlaybackPlaylist) {
        if (!hasPlayNext) {
            base = playlist
            mutableActivePlaylist.value = playlist
            return
        }
        val ordered = playlist.orderedItems()
        val pending = ordered.filter { it.bvid in playNext }
        playNext.clear()
        pending.associateByTo(playNext) { it.bvid }
        base = base?.let { original ->
            val members = original.items.mapTo(mutableSetOf()) { it.bvid }
            val edited = ordered.filter { it.bvid in members }
            val prefixEnd = (playlist.currentIndex + 1).coerceIn(0, ordered.size)
            val anchor = ordered.subList(0, prefixEnd).lastOrNull { it.bvid in members }
            playlist.withOrder(edited, anchor?.bvid)
        }
        mutableActivePlaylist.value = if (basePlaylist == null) playlist.copy(canWrapAround = false) else playlist
    }

    private fun PlaybackPlaylist.withOrder(ordered: List<PlaylistItem>, selected: String?): PlaybackPlaylist = copy(
        items = if (reverseOrder) ordered.asReversed() else ordered,
        currentIndex = ordered.indexOfFirst { it.bvid == selected }.coerceAtLeast(0),
    )

    fun endPlayback() {
        base = null
        playingExtra = false
        mutableActiveNativeCollection.value = null
        mutableActivePlaylist.value = if (playNext.isEmpty()) null else sessionQueue(playNext.values.toList())
        PlaybackDebugTrace.record("Queue") { "endPlayback -> ${debugSummary()}" }
    }

    fun clear() {
        metadataCache.clear()
        playNext.clear()
        endPlayback()
    }

    fun debugSummary(): String {
        val active = activePlaylist.value
        val activeIds = active?.orderedItems()?.map { it.bvid }.orEmpty()
        val baseIds = base?.orderedItems()?.map { it.bvid }.orEmpty()
        return "active=$activeIds@${active?.currentIndex ?: -1} base=$baseIds@${base?.currentIndex ?: -1} " +
            "playNext=${playNext.keys.toList()} playingExtra=$playingExtra"
    }

    private fun sessionQueue(items: List<PlaylistItem>) = PlaybackPlaylist(
        id = SESSION_TRAIL_ID,
        title = PlaylistSourceType.SESSION_TRAIL.label,
        sourceType = PlaylistSourceType.SESSION_TRAIL,
        items = items,
        reverseOrder = false,
        canWrapAround = false,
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
