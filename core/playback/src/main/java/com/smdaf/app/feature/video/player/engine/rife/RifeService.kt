package com.smdaf.app.feature.video.player.engine.rife

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.PowerManager
import android.text.format.Formatter
import com.smdaf.app.feature.video.player.engine.VideoCacheState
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

internal data class RifeServiceNotification(
    val title: String,
    val label: String,
    val progress: Int?,
    val indeterminate: Boolean,
)

internal data class RifeServiceSnapshot(
    val keepServiceAlive: Boolean,
    val holdWakeLock: Boolean,
    val notification: RifeServiceNotification?,
)

/**
 * 独立汇总实际运行中的下载、计算与暂停收尾工作，决定前台服务生命周期与唤醒锁；
 * 展示通知仅作为衍生视图，不再反向决定持锁或停服。
 */
internal fun computeRifeServiceSnapshot(
    entries: Collection<RifeEntry>,
    sources: Collection<VideoCacheState>,
    formatBytes: (Long) -> String = { "${it / (1024 * 1024)} MB" },
): RifeServiceSnapshot {
    val activeDownloads = sources.filter { !it.ready && it.error == null }
    val activeRifeDownloads = entries
        .filter { !it.ready && it.error == null && it.downloading }
        .sortedWith(RIFE_QUEUE_COMPARATOR)
    val activeCompute = entries.firstOrNull { !it.ready && it.error == null && it.computing }
    val waitingTasks = entries
        .filter { !it.ready && it.error == null && !it.paused && !it.computing && !it.downloading }
        .sortedWith(RIFE_QUEUE_COMPARATOR)

    val holdWakeLock = activeDownloads.isNotEmpty() || activeRifeDownloads.isNotEmpty() || activeCompute != null
    val keepServiceAlive = holdWakeLock || waitingTasks.isNotEmpty()
    if (!keepServiceAlive) {
        return RifeServiceSnapshot(
            keepServiceAlive = false,
            holdWakeLock = false,
            notification = null,
        )
    }

    val notification = when {
        activeCompute != null -> {
            val others = waitingTasks.size + activeRifeDownloads.size
            val baseText = if (activeCompute.paused) {
                "保存进度中"
            } else {
                "${activeCompute.model.label} · ${activeCompute.progressLabel}"
            }
            val text = if (!activeCompute.paused && others > 0) "$baseText · 另有 $others 项排队" else baseText
            val progress = if (activeCompute.paused) null else activeCompute.progress
            RifeServiceNotification(
                title = activeCompute.title,
                label = text,
                progress = progress,
                indeterminate = progress !in 1..99,
            )
        }
        activeDownloads.isNotEmpty() -> {
            val download = activeDownloads.first()
            val bytesText = if (download.bytes > 0L) " · ${formatBytes(download.bytes)}" else ""
            val waitingOutsideThisDownload = waitingTasks.size + activeRifeDownloads.size
            val extra = if (waitingOutsideThisDownload > 0) " · 另有 $waitingOutsideThisDownload 项排队" else ""
            RifeServiceNotification(
                title = download.title,
                label = "下载中$bytesText$extra",
                progress = null,
                indeterminate = true,
            )
        }
        activeRifeDownloads.isNotEmpty() -> {
            val task = activeRifeDownloads.first()
            val others = waitingTasks.size + activeRifeDownloads.size - 1
            val baseText = if (task.paused) "${task.model.label} · 暂停中" else "${task.model.label} · 下载中"
            val text = if (others > 0) "$baseText · 另有 $others 项排队" else baseText
            RifeServiceNotification(
                title = task.title,
                label = text,
                progress = null,
                indeterminate = true,
            )
        }
        else -> {
            val task = waitingTasks.first()
            val others = waitingTasks.size - 1
            val baseText = "${task.model.label} · ${task.progressLabel}"
            val text = if (others > 0) "$baseText · 另有 $others 项排队" else baseText
            RifeServiceNotification(
                title = task.title,
                label = text,
                progress = task.progress,
                indeterminate = task.progress !in 1..99,
            )
        }
    }

    return RifeServiceSnapshot(
        keepServiceAlive = true,
        holdWakeLock = holdWakeLock,
        notification = notification,
    )
}

class RifeService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val tasks by lazy { RifeTasks.get(this) }
    private lateinit var notificationBuilder: Notification.Builder

    private fun promoteForeground(notification: Notification) {
        when {
            Build.VERSION.SDK_INT >= 35 ->
                startForeground(314, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING)
            Build.VERSION.SDK_INT >= 29 ->
                startForeground(314, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            else -> startForeground(314, notification)
        }
        isActive = true
    }

    override fun onCreate() {
        super.onCreate()
        val notifications = getSystemService(NotificationManager::class.java)
        notifications.createNotificationChannel(
            NotificationChannel("rife", "视频下载与 AI 补帧", NotificationManager.IMPORTANCE_LOW),
        )
        val contentIntent = packageManager.getLaunchIntentForPackage(packageName)?.apply {
            putExtra(EXTRA_OPEN_RIFE_TASKS, true)
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }?.let { launchIntent ->
            PendingIntent.getActivity(
                this,
                314,
                launchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }
        val builder = Notification.Builder(this, "rife")
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("视频下载与 AI 补帧")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .apply {
                if (contentIntent != null) setContentIntent(contentIntent)
                if (Build.VERSION.SDK_INT >= 31) {
                    setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
                }
            }
        notificationBuilder = builder
        promoteForeground(builder.build())
        val snapshots = combine(tasks.entries, tasks.sources) { entries, sources ->
            computeRifeServiceSnapshot(entries.values, sources.values) { bytes ->
                Formatter.formatFileSize(this@RifeService, bytes)
            }
        }.distinctUntilChanged()

        scope.launch {
            val lock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "smdaf:rife")
                .apply { setReferenceCounted(false) }
            snapshots.map { it.holdWakeLock }.distinctUntilChanged().collectLatest { running ->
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
            snapshots.collect { snapshot ->
                val info = snapshot.notification
                if (!snapshot.keepServiceAlive || info == null) {
                    isActive = false
                    stopSelf()
                } else {
                    notifications.notify(
                        314,
                        builder.setContentTitle(info.title)
                            .setContentText(info.label)
                            .setProgress(100, info.progress ?: 0, info.indeterminate)
                            .build(),
                    )
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!isActive && ::notificationBuilder.isInitialized) {
            promoteForeground(notificationBuilder.build())
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?) = null

    override fun onTimeout(startId: Int, fgsType: Int) {
        isActive = false
        tasks.onForegroundTimeout()
        stopSelf()
    }

    override fun onDestroy() {
        isActive = false
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_OPEN_RIFE_TASKS = "smdaf.open_rife_tasks"
        @Volatile
        internal var isActive: Boolean = false
    }
}
