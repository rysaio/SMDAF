package com.smdaf.app.feature.video.player

import android.app.PendingIntent
import android.content.Intent
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.smdaf.app.domain.PlaybackDebugTrace

/**
 * 后台播放保活服务（标准 Jetpack Media3 `MediaSessionService`）：
 * - 复用 `ActivePlaybackHost` 当前活跃内核的 `Player` 挂载 `MediaSession`（默认 Media3 `ExoPlayer`，
 *   切换 libmpv 内核时自动无缝切换至 `MpvMediaSessionPlayer` 桥接层）；
 * - 播放与后台切集期间由 Media3 原生接管 `mediaPlayback` 前台服务保活、系统媒体弹窗（标题/UP 主/封面/进度/上下集）与线控；
 * - 流刷新/切集/缓冲期间维持通知与前台保活，避免 `onTaskRemoved` 在短暂缓冲或恢复窗口误判为未播放而暂停停机；
 * - 播放器生命周期归 `ActivePlaybackHost` 所有，此处仅创建与释放会话。
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    interface Host {
        val activePlayback: ActivePlaybackHost
    }

    private var mediaSession: MediaSession? = null
    private val onPlayerSwapped: (androidx.media3.common.Player) -> Unit = { mediaSession?.player = it }

    override fun onCreate() {
        super.onCreate()
        setShowNotificationForIdlePlayer(SHOW_NOTIFICATION_FOR_IDLE_PLAYER_AFTER_STOP_OR_ERROR)
        setListener(object : Listener {
            override fun onForegroundServiceStartNotAllowedException() {
                PlaybackDebugTrace.record("Service") { "fgsNotAllowed ${(application as? Host)?.activePlayback?.debugSummary()}" }
            }
        })
        val playbackHost = (application as Host).activePlayback
        val launchIntent = requireNotNull(packageManager.getLaunchIntentForPackage(packageName))
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val openApp = PendingIntent.getActivity(this, 0, launchIntent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        mediaSession = MediaSession.Builder(this, playbackHost.mediaSessionPlayer()).setSessionActivity(openApp).build()
        playbackHost.registerMediaSessionListener(onPlayerSwapped)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onTaskRemoved(rootIntent: Intent?) {
        if ((application as? Host)?.activePlayback?.shouldKeepAliveOnTaskRemoved() != true && !isPlaybackOngoing) {
            pauseAllPlayersAndStopSelf()
        }
    }

    override fun onDestroy() {
        clearListener()
        (application as? Host)?.activePlayback?.unregisterMediaSessionListener(onPlayerSwapped)
        mediaSession?.release()
        mediaSession = null
        super.onDestroy()
    }
}
