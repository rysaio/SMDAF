package com.smdaf.app.feature.video.player.engine.mpv

import android.os.Looper
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.smdaf.app.domain.PlaylistItem
import com.smdaf.app.feature.video.player.engine.EngineMediaMetadata
import com.smdaf.app.feature.video.player.engine.EnginePlaybackState

internal data class MpvQueueNavigation(val index: Int, val size: Int, val repeatAll: Boolean) {
    val hasPrevious = index in 0 until size && (index > 0 || repeatAll && size > 1)
    val hasNext = index in 0 until size && (index < size - 1 || repeatAll && size > 1)
}

/**
 * 面向系统媒体通知与线控（`PlaybackService` / `MediaSession`）的轻量 libmpv 适配层：
 * - 仅依赖 `media3-common` 的 `SimpleBasePlayer` 契约，不触碰 `engine/media3` 或 ExoPlayer；
 * - 将锁屏/通知栏的播放、暂停、进度拖动与上下集指令转发给 `MpvPlaybackEngine`。
 */
@OptIn(UnstableApi::class)
internal class MpvMediaSessionPlayer(
    looper: Looper,
    private val readState: () -> EnginePlaybackState,
    private val readMetadata: () -> EngineMediaMetadata,
    private val readCurrentMediaId: () -> String,
    private val readQueue: () -> List<PlaylistItem>,
    private val readRepeatMode: () -> Int,
    private val onPlay: () -> Unit,
    private val onPause: () -> Unit,
    private val onSeekTo: (Long) -> Unit,
    private val onJumpToQueueItem: (String) -> Unit,
) : SimpleBasePlayer(looper) {

    fun notifyStateUpdated() {
        invalidateState()
    }

    override fun getState(): State {
        val s = readState()
        val meta = readMetadata()
        val currentId = readCurrentMediaId()
        val queue = readQueue()
        val playbackState = when {
            s.failure != null -> Player.STATE_IDLE
            s.isEnded -> Player.STATE_ENDED
            s.isBuffering -> Player.STATE_BUFFERING
            s.hasStartedPlayback || s.durationMs > 0L -> Player.STATE_READY
            else -> Player.STATE_IDLE
        }

        val repeatMode = readRepeatMode()
        val navigation = MpvQueueNavigation(
            index = queue.indexOfFirst { it.itemKey == currentId && currentId.isNotBlank() },
            size = queue.size,
            repeatAll = repeatMode == Player.REPEAT_MODE_ALL,
        )
        val items = if (navigation.index >= 0) {
            queue.map { item ->
                val isCurrent = item.itemKey == currentId
                MediaItemData.Builder(item.itemKey)
                    .setMediaItem(
                        MediaItem.Builder()
                            .setMediaId(item.itemKey)
                            .setMediaMetadata(
                                MediaMetadata.Builder()
                                    .apply {
                                        val title = if (isCurrent && meta.title.isNotBlank()) meta.title else item.title
                                        val artist = if (isCurrent && meta.creatorName.isNotBlank()) meta.creatorName else item.creatorName
                                        val cover = if (isCurrent && meta.coverUrl.isNotBlank()) meta.coverUrl else item.coverUrl
                                        if (title.isNotBlank()) setTitle(title)
                                        if (artist.isNotBlank()) setArtist(artist)
                                        if (cover.isNotBlank()) setArtworkUri(cover.toUri())
                                    }
                                    .build(),
                            )
                            .build(),
                    )
                    .setIsSeekable(isCurrent && s.isSeekable)
                    .setDurationUs(if (isCurrent && s.durationMs > 0L) s.durationMs * 1_000L else C.TIME_UNSET)
                    .build()
            }
        } else if (currentId.isNotBlank()) {
            listOf(
                MediaItemData.Builder(currentId)
                    .setMediaItem(
                        MediaItem.Builder()
                            .setMediaId(currentId)
                            .setMediaMetadata(
                                MediaMetadata.Builder()
                                    .apply {
                                        if (meta.title.isNotBlank()) setTitle(meta.title)
                                        if (meta.creatorName.isNotBlank()) setArtist(meta.creatorName)
                                        if (meta.coverUrl.isNotBlank()) setArtworkUri(meta.coverUrl.toUri())
                                    }
                                    .build(),
                            )
                            .build(),
                    )
                    .setIsSeekable(s.isSeekable)
                    .setDurationUs(if (s.durationMs > 0L) s.durationMs * 1_000L else C.TIME_UNSET)
                    .build(),
            )
        } else {
            emptyList()
        }

        val currentIdx = if (items.isEmpty()) C.INDEX_UNSET else navigation.index.coerceAtLeast(0)

        val commands = Player.Commands.Builder()
            .addAll(
                Player.COMMAND_PLAY_PAUSE,
                Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
                Player.COMMAND_SEEK_BACK,
                Player.COMMAND_SEEK_FORWARD,
                Player.COMMAND_GET_CURRENT_MEDIA_ITEM,
                Player.COMMAND_GET_TIMELINE,
                Player.COMMAND_GET_METADATA,
            )
            .apply {
                if (items.isNotEmpty()) add(Player.COMMAND_SEEK_TO_PREVIOUS)
                if (items.size > 1) add(Player.COMMAND_SEEK_TO_MEDIA_ITEM)
                if (navigation.hasPrevious) add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                if (navigation.hasNext) {
                    add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                    add(Player.COMMAND_SEEK_TO_NEXT)
                }
            }
            .build()

        return State.Builder()
            .setAvailableCommands(commands)
            .setPlayWhenReady(s.playWhenReady, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            .setPlaybackState(playbackState)
            .setRepeatMode(repeatMode)
            .setPlaybackParameters(PlaybackParameters(s.playbackSpeed.coerceIn(0.25f, 3f)))
            .setPlaylist(items)
            .apply {
                if (currentIdx != C.INDEX_UNSET) {
                    setCurrentMediaItemIndex(currentIdx)
                    setContentPositionMs(s.positionMs.coerceAtLeast(0L))
                    setContentBufferedPositionMs { s.bufferedMs.coerceAtLeast(s.positionMs) }
                }
            }
            .build()
    }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        if (playWhenReady) onPlay() else onPause()
        return Futures.immediateVoidFuture()
    }

    override fun handleSeek(
        mediaItemIndex: Int,
        positionMs: Long,
        seekCommand: Int,
    ): ListenableFuture<*> {
        val queue = readQueue()
        val currentId = readCurrentMediaId()
        val targetId = if (queue.any { it.itemKey == currentId }) {
            queue.getOrNull(mediaItemIndex)?.itemKey
        } else {
            currentId.takeIf { it.isNotBlank() && mediaItemIndex == 0 }
        } ?: return Futures.immediateVoidFuture()
        if (targetId != currentId) {
            onJumpToQueueItem(targetId)
        } else {
            val targetPos = if (positionMs == C.TIME_UNSET) 0L else positionMs.coerceAtLeast(0L)
            onSeekTo(targetPos)
        }
        return Futures.immediateVoidFuture()
    }
}
