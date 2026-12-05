package com.smdaf.app.feature.video.player

import android.app.PendingIntent
import android.content.Intent
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

/**
 * 后台播放保活服务（标准 Jetpack Media3 `MediaSessionService`）：
 * - 直接复用 `ActivePlaybackHost` 独占的原生 Media3 `ExoPlayer`（含原生多条目播放列表与循环模式）挂载 `MediaSession`；
 * - 播放与后台切集期间由 Media3 原生接管 `mediaPlayback` 前台服务保活、系统媒体弹窗（标题/UP 主/封面/进度/上下集）与线控；
 * - 播放器生命周期归 `ActivePlaybackHost` 所有，此处仅创建与释放会话。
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
