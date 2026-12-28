package com.smdaf.app.feature.video.player.engine.media3

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.PowerManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class RifeService : Service() {
    private data class Work(val title: String, val label: String, val progress: Int?, val active: Boolean)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val tasks by lazy { RifeTasks.get(this) }

    override fun onCreate() {
        super.onCreate()
        val notifications = getSystemService(NotificationManager::class.java)
        notifications.createNotificationChannel(
            NotificationChannel("rife", "视频缓存与 AI 补帧", NotificationManager.IMPORTANCE_LOW),
        )
        val builder = Notification.Builder(this, "rife")
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("视频缓存与 AI 补帧")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
        when {
            Build.VERSION.SDK_INT >= 35 ->
                startForeground(314, builder.build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING)
            Build.VERSION.SDK_INT >= 29 ->
                startForeground(314, builder.build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            else -> startForeground(314, builder.build())
        }
        val work = combine(tasks.entries, tasks.sources) { entries, sources ->
            val download = sources.values.firstOrNull { !it.ready && it.error == null }
            val task = entries.values.filter { !it.ready && it.error == null }
                .maxByOrNull { if (it.paused) 0 else if (it.recovering) 1 else if (it.queued) 2 else if (it.progress == null) 3 else 4 }
            when {
                download != null && (task?.progress == null || task.paused) ->
                    Work(download.title, "视频缓存中", null, true)
                task != null -> Work(task.title, "AI 补帧 · ${task.progressLabel}", task.progress, !task.paused && !task.queued)
                else -> null
            }
        }.distinctUntilChanged()
        scope.launch {
            val lock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "smdaf:rife")
                .apply { setReferenceCounted(false) }
            work.map { it?.active == true }.distinctUntilChanged().collectLatest { running ->
                if (!running) return@collectLatest
                try {
                    while (true) {
                        lock.acquire(10 * 60_000L)
                        delay(5 * 60_000L)
                    }
                } finally {
                    if (lock.isHeld) lock.release()
                }
            }
        }
        scope.launch {
            work.collect { task ->
                if (task == null) stopSelf()
                else notifications.notify(
                    314,
                    builder.setContentTitle(task.title)
                        .setContentText(task.label)
                        .setProgress(100, task.progress ?: 0, task.progress !in 1..99 && task.active)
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
