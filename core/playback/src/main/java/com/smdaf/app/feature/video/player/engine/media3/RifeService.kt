package com.smdaf.app.feature.video.player.engine.media3

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class RifeService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val tasks by lazy { RifeTasks.get(this) }

    override fun onCreate() {
        super.onCreate()
        val notifications = getSystemService(NotificationManager::class.java)
        notifications.createNotificationChannel(
            NotificationChannel("rife", "AI 补帧", NotificationManager.IMPORTANCE_LOW),
        )
        val builder = Notification.Builder(this, "rife")
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("AI 补帧")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
        when {
            Build.VERSION.SDK_INT >= 35 ->
                startForeground(314, builder.build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING)
            Build.VERSION.SDK_INT >= 29 ->
                startForeground(314, builder.build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            else -> startForeground(314, builder.build())
        }
        scope.launch {
            tasks.entries.map { entries ->
                entries.values.filter { !it.ready && it.error == null }
                    .maxByOrNull { if (it.paused) 0 else if (it.progress != null) 2 else 1 }
                    ?.let { it.copy(bytes = 0, frames = if (it.progress == 0) it.frames else 0) }
            }.distinctUntilChanged().collect { task ->
                if (task == null) stopSelf()
                else notifications.notify(
                    314,
                    builder.setContentTitle(task.title)
                        .setContentText("AI 补帧 · ${task.progressLabel}")
                        .setProgress(100, task.progress ?: 0, (task.progress ?: 0) == 0 && !task.paused)
                        .build(),
                )
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int) = START_NOT_STICKY
    override fun onBind(intent: Intent?) = null

    override fun onTimeout(startId: Int, fgsType: Int) {
        tasks.stopAll()
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
