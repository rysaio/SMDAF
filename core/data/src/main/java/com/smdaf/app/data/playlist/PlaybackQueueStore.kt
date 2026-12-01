package com.smdaf.app.data.playlist

import com.smdaf.app.domain.PlaybackPlaylist
import com.smdaf.app.domain.PlaylistItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** 共享播放队列状态仓库：支撑 UP 主顺序播放、UP 主合集/系列与推荐 Mix 连播。 */
class PlaybackQueueStore {
    private val mutableActivePlaylist = MutableStateFlow<PlaybackPlaylist?>(null)
    val activePlaylist: StateFlow<PlaybackPlaylist?> = mutableActivePlaylist.asStateFlow()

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
        return ordered[safeIndex]
    }

    fun startFromBvid(
        playlist: PlaybackPlaylist,
        bvid: String,
    ): PlaylistItem? {
        val ordered = playlist.orderedItems()
        val index = ordered.indexOfFirst { it.bvid == bvid }.takeIf { it >= 0 } ?: 0
        return startPlaylist(playlist, startIndex = index)
    }

    /** 独立打开某视频时同步队列：若该视频不在当前队列中则退出队列态，避免串台。 */
    fun syncStandaloneOpen(bvid: String) {
        val current = mutableActivePlaylist.value ?: return
        val idx = current.orderedItems().indexOfFirst { it.bvid == bvid }
        if (idx >= 0) {
            if (idx != current.currentIndex) {
                mutableActivePlaylist.value = current.copy(currentIndex = idx)
            }
        } else {
            mutableActivePlaylist.value = null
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
        mutableActivePlaylist.value = current.toggledReverse()
    }

    fun clear() {
        mutableActivePlaylist.value = null
    }
}
