package com.smdaf.app.feature.video.player

import android.app.PendingIntent
import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.FlagSet
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import java.util.concurrent.ConcurrentHashMap

internal fun isQueueNextCommand(command: Int): Boolean =
    command == Player.COMMAND_SEEK_TO_NEXT || command == Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM

internal fun resolveSessionCommandAvailability(
    command: Int,
    baseAvailable: Boolean,
    canSkipNext: Boolean,
): Boolean = if (isQueueNextCommand(command)) canSkipNext else baseAvailable

/** 按播放队列是否含下一视频动态增删系统媒体会话的「播放下一个」指令。 */
@OptIn(UnstableApi::class)
internal fun mergeQueueNextCommands(
    base: Player.Commands,
    canSkipNext: Boolean,
): Player.Commands = base.buildUpon().apply {
    if (canSkipNext) {
        add(Player.COMMAND_SEEK_TO_NEXT)
        add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
    } else {
        remove(Player.COMMAND_SEEK_TO_NEXT)
        remove(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
    }
}.build()

/**
 * 面向 Media3 `MediaSession` 的播放队列转发播放器：
 * - 单条流按需解析时 `ExoPlayer` 本身无多条目 Timeline，通过本包装向系统播放弹窗暴露「播放下一个」能力；
 * - 当播放队列或列表循环状态变化时主动通知 `MediaSession` 刷新系统媒体卡片按钮。
 */
@OptIn(UnstableApi::class)
internal class QueueAwareMediaSessionPlayer(
    player: Player,
    private val canSkipNext: () -> Boolean,
    private val onSkipNext: () -> Unit,
) : ForwardingPlayer(player) {
    private val listenerWrappers = ConcurrentHashMap<Player.Listener, Player.Listener>()
    private var lastCanSkipNext: Boolean? = null

    override fun getAvailableCommands(): Player.Commands =
        mergeQueueNextCommands(super.getAvailableCommands(), canSkipNext())

    override fun isCommandAvailable(command: Int): Boolean =
        resolveSessionCommandAvailability(
            command = command,
            baseAvailable = super.isCommandAvailable(command),
            canSkipNext = canSkipNext(),
        )

    override fun hasNextMediaItem(): Boolean = canSkipNext()

    override fun seekToNext() {
        if (canSkipNext()) {
            onSkipNext()
        } else {
            super.seekToNext()
        }
    }

    override fun seekToNextMediaItem() {
        if (canSkipNext()) {
            onSkipNext()
        } else {
            super.seekToNextMediaItem()
        }
    }

    override fun addListener(listener: Player.Listener) {
        if (lastCanSkipNext == null) {
            lastCanSkipNext = canSkipNext()
        }
        val wrapper = QueueCommandForwardingListener(this, listener)
        val previous = listenerWrappers.put(listener, wrapper)
        if (previous != null) {
            wrappedPlayer.removeListener(previous)
        }
        wrappedPlayer.addListener(wrapper)
    }

    override fun removeListener(listener: Player.Listener) {
        listenerWrappers.remove(listener)?.let(wrappedPlayer::removeListener)
    }

    fun notifyAvailableCommandsChanged() {
        val looper = applicationLooper
        if (Looper.myLooper() != looper) {
            Handler(looper).post(::dispatchAvailableCommandsChanged)
        } else {
            dispatchAvailableCommandsChanged()
        }
    }

    private fun dispatchAvailableCommandsChanged() {
        val canSkip = canSkipNext()
        if (lastCanSkipNext == canSkip) return
        lastCanSkipNext = canSkip
        val updated = availableCommands
        val events = Player.Events(
            FlagSet.Builder().add(Player.EVENT_AVAILABLE_COMMANDS_CHANGED).build(),
        )
        listenerWrappers.keys.forEach { listener ->
            listener.onAvailableCommandsChanged(updated)
            listener.onEvents(this, events)
        }
    }

    private class QueueCommandForwardingListener(
        private val forwardingPlayer: QueueAwareMediaSessionPlayer,
        private val delegate: Player.Listener,
    ) : Player.Listener by delegate {
        override fun onEvents(player: Player, events: Player.Events) {
            delegate.onEvents(forwardingPlayer, events)
        }

        override fun onAvailableCommandsChanged(availableCommands: Player.Commands) {
            delegate.onAvailableCommandsChanged(forwardingPlayer.availableCommands)
        }
    }
}

/**
 * 后台播放保活服务（Media3 `MediaSessionService`）：
 * - 复用 `ActivePlaybackHost` 独占的 `ExoPlayer` 经 [QueueAwareMediaSessionPlayer] 挂载 `MediaSession`；
 * - 播放期间由 Media3 自动接管 `mediaPlayback` 前台服务升降级、系统媒体通知卡片（标题/UP 主/封面/进度拖动/下一集）与线控；
 * - 播放器生命周期仍归 `ActivePlaybackHost` 所有，此处仅创建与释放会话。
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    interface Host {
        val activePlayback: ActivePlaybackHost
    }

    private var mediaSession: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        val player = (application as Host).activePlayback.obtainMediaSessionPlayer()
        val launchIntent = requireNotNull(packageManager.getLaunchIntentForPackage(packageName))
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val openApp = PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        mediaSession = MediaSession.Builder(this, player)
            .setSessionActivity(openApp)
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onDestroy() {
        mediaSession?.release()
        mediaSession = null
        super.onDestroy()
    }
}
