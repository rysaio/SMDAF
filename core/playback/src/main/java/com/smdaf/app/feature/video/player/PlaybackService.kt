package com.smdaf.app.feature.video.player

import android.app.PendingIntent
import android.content.Intent
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

/**
 * 后台播放保活服务（Media3 `MediaSessionService`）：
 * - 复用 `ActivePlaybackHost` 独占的 `ExoPlayer` 挂载 `MediaSession`；
 * - 播放期间由 Media3 自动接管 `mediaPlayback` 前台服务升降级、系统媒体通知卡片（标题/UP 主/封面/进度拖动）与线控；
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
        val player = (application as Host).activePlayback.obtainSession().player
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
