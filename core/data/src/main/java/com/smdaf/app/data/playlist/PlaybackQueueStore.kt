package com.smdaf.app.data.playlist

import com.smdaf.app.domain.PlaybackPlaylist
import com.smdaf.app.domain.PlaylistItem
import com.smdaf.app.domain.PlaylistSourceType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 共享播放队列状态仓库：
 * - 支撑 UP 主顺序播放、UP 主合集/系列与推荐 Mix 连播；
 * - 支撑跨视频连续播放时自动沉淀「本次播放列表」，仅纳入真正起播过的视频，退回上级视频页可快速回切已播视频。
 */
class PlaybackQueueStore {
    private val mutableActivePlaylist = MutableStateFlow<PlaybackPlaylist?>(null)
    val activePlaylist: StateFlow<PlaybackPlaylist?> = mutableActivePlaylist.asStateFlow()

    private val sessionTrail = mutableListOf<PlaylistItem>()
    private val knownMetadata = mutableMapOf<String, PlaylistItem>()
    private var sessionTrailReverseOrder = false

    fun startPlaylist(
        playlist: PlaybackPlaylist,
        startIndex: Int = playlist.currentIndex,
    ): PlaylistItem? {
        val ordered = playlist.orderedItems()
        if (ordered.isEmpty()) {
            mutableActivePlaylist.value = null
            return null
        }
        val safeIndex = startIndex.coerceIn(0, ordered.lastIndex)
        val normalized = playlist.copy(currentIndex = safeIndex)
        mutableActivePlaylist.value = normalized
        val picked = ordered[safeIndex]
        cacheMetadata(picked)
        return picked
    }

    fun startFromBvid(
        playlist: PlaybackPlaylist,
        bvid: String,
    ): PlaylistItem? {
        val ordered = playlist.orderedItems()
        val index = ordered.indexOfFirst { it.bvid == bvid }.takeIf { it >= 0 } ?: 0
        return startPlaylist(playlist, startIndex = index)
    }

    /**
     * 记录打开/跳转视频页：
     * - 仅缓存元信息并校准当前队列索引，不把尚未播放的视频放入「本次播放列表」；
     * - 从非视频页独立打开新链路且无存活视频/小窗时清空旧会话链。
     */
    fun recordVideoOpen(
        item: PlaylistItem,
        fromVideo: Boolean,
        preserveSessionTrail: Boolean = false,
    ) {
        if (item.bvid.isBlank()) return
        cacheMetadata(item)
        val current = mutableActivePlaylist.value
        val inCurrentIdx = current?.orderedItems()?.indexOfFirst { it.bvid == item.bvid } ?: -1
        if (current != null && inCurrentIdx >= 0) {
            if (inCurrentIdx != current.currentIndex) {
                mutableActivePlaylist.value = current.copy(currentIndex = inCurrentIdx)
            }
            return
        }
        mutableActivePlaylist.value = null
        if (!fromVideo && !preserveSessionTrail) {
            sessionTrail.clear()
            sessionTrailReverseOrder = false
        }
    }

    /**
     * 记录实际开始播放的视频：
     * - 仅真正起播过的视频才加入「本次播放列表」；
     * - 若当前位于非本次列表的显式合集/顺序队列且包含该视频，仅保留并对齐该队列，同时沉淀进会话链供跨合集续用。
     */
    fun recordVideoPlayed(item: PlaylistItem) {
        if (item.bvid.isBlank()) return
        val merged = cacheMetadata(item)
        upsertTrailItem(merged)
        val current = mutableActivePlaylist.value
        if (current != null && current.sourceType != PlaylistSourceType.SESSION_TRAIL) {
            val idx = current.orderedItems().indexOfFirst { it.bvid == merged.bvid }
            if (idx >= 0) {
                if (idx != current.currentIndex) {
                    mutableActivePlaylist.value = current.copy(currentIndex = idx)
                }
                return
            }
        }
        if (sessionTrail.size >= 2) {
            mutableActivePlaylist.value = buildSessionTrailPlaylist(activeBvid = merged.bvid)
        }
    }

    /** 视频详情加载完成后，补全缓存及当前队列里对应条目的真实标题、封面与时长。 */
    fun updateItemMetadata(item: PlaylistItem) {
        if (item.bvid.isBlank()) return
        val merged = cacheMetadata(item)
        upsertTrailItem(merged, appendIfMissing = false)
        val current = mutableActivePlaylist.value ?: return
        val idx = current.items.indexOfFirst { it.bvid == merged.bvid }
        if (idx >= 0) {
            val updatedItem = mergePlaylistItem(current.items[idx], merged)
            if (updatedItem != current.items[idx]) {
                val updatedItems = current.items.toMutableList().apply { this[idx] = updatedItem }
                mutableActivePlaylist.value = current.copy(items = updatedItems)
            }
        }
    }

    /** 独立打开或退回某视频时同步队列：若在当前队列中则对齐；否则若属于已播会话链则恢复，否则清掉无关队列。 */
    fun syncStandaloneOpen(bvid: String) {
        val current = mutableActivePlaylist.value
        if (current != null) {
            val idx = current.orderedItems().indexOfFirst { it.bvid == bvid }
            if (idx >= 0) {
                if (idx != current.currentIndex) {
                    mutableActivePlaylist.value = current.copy(currentIndex = idx)
                }
                return
            }
            mutableActivePlaylist.value = null
        }
        if (sessionTrail.size >= 2 && sessionTrail.any { it.bvid == bvid }) {
            mutableActivePlaylist.value = buildSessionTrailPlaylist(activeBvid = bvid)
        }
    }

    fun jumpTo(bvid: String): PlaylistItem? {
        val current = mutableActivePlaylist.value ?: return null
        val updated = current.jumpTo(bvid)
        mutableActivePlaylist.value = updated
        return updated.currentItem()
    }

    fun advanceNext(): PlaylistItem? {
        val current = mutableActivePlaylist.value ?: return null
        val next = current.nextIndex() ?: return null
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

    fun toggleReverseOrder() {
        val current = mutableActivePlaylist.value ?: return
        val toggled = current.toggledReverse()
        if (toggled.sourceType == PlaylistSourceType.SESSION_TRAIL) {
            sessionTrailReverseOrder = toggled.reverseOrder
        }
        mutableActivePlaylist.value = toggled
    }

    fun clearSessionTrail() {
        sessionTrail.clear()
        sessionTrailReverseOrder = false
        if (mutableActivePlaylist.value?.sourceType == PlaylistSourceType.SESSION_TRAIL) {
            mutableActivePlaylist.value = null
        }
    }

    fun clear() {
        sessionTrail.clear()
        knownMetadata.clear()
        sessionTrailReverseOrder = false
        mutableActivePlaylist.value = null
    }

    private fun buildSessionTrailPlaylist(activeBvid: String): PlaybackPlaylist =
        PlaybackPlaylist(
            id = SESSION_TRAIL_ID,
            title = PlaylistSourceType.SESSION_TRAIL.label,
            sourceType = PlaylistSourceType.SESSION_TRAIL,
            items = sessionTrail.toList(),
            reverseOrder = sessionTrailReverseOrder,
        ).jumpTo(activeBvid)

    private fun cacheMetadata(item: PlaylistItem): PlaylistItem {
        val existing = knownMetadata[item.bvid]
        val merged = if (existing != null) mergePlaylistItem(existing, item) else item
        knownMetadata[item.bvid] = merged
        return merged
    }

    private fun upsertTrailItem(item: PlaylistItem, appendIfMissing: Boolean = true) {
        val existingIdx = sessionTrail.indexOfFirst { it.bvid == item.bvid }
        if (existingIdx >= 0) {
            sessionTrail[existingIdx] = mergePlaylistItem(sessionTrail[existingIdx], item)
        } else if (appendIfMissing) {
            sessionTrail += item
        }
    }

    private fun mergePlaylistItem(existing: PlaylistItem, incoming: PlaylistItem): PlaylistItem =
        existing.copy(
            title = incoming.title.ifBlank { existing.title },
            creatorName = incoming.creatorName.ifBlank { existing.creatorName },
            creatorId = incoming.creatorId.takeIf { it > 0L } ?: existing.creatorId,
            coverUrl = incoming.coverUrl.ifBlank { existing.coverUrl },
            durationText = incoming.durationText.ifBlank { existing.durationText },
            publishedAtEpochSeconds = incoming.publishedAtEpochSeconds.takeIf { it > 0L }
                ?: existing.publishedAtEpochSeconds,
        )

    companion object {
        const val SESSION_TRAIL_ID = "session-trail"
    }
}
