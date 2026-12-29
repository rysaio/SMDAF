package com.smdaf.app.feature.video.player.engine.media3

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import androidx.media3.common.util.UnstableApi
import com.smdaf.app.data.bilibili.PlaybackTrack
import com.smdaf.app.domain.PlaybackDebugTrace
import com.smdaf.app.domain.RifeModel
import com.smdaf.app.feature.video.player.engine.RifeStorage
import com.smdaf.app.feature.video.player.engine.RifeTaskState
import com.smdaf.app.vfi.RifePreparation
import com.smdaf.app.vfi.RifeProgressUpdate
import com.smdaf.app.vfi.RifeStalled
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal const val RESERVE = 256L * 1024 * 1024
internal const val RIFE_MAX_STALL_RETRIES = 3
internal val RIFE_STALL_BACKOFF_MS = longArrayOf(2_000L, 5_000L, 10_000L)
internal const val RIFE_FGS_TIMEOUT_ERROR = "系统后台时长已达上限"
internal const val RIFE_FGS_BLOCKED_ERROR = "需回到前台继续"

internal val RIFE_QUEUE_COMPARATOR = compareByDescending<RifeEntry> { it.pinned }
    .thenByDescending { it.pinOrder }
    .thenBy { it.queueOrder }

internal data class RifeEntry(
    override val key: String,
    override val title: String,
    override val quality: String,
    override val model: RifeModel,
    internal val folder: File,
    val durationMs: Long = 0,
    override val canRetry: Boolean = false,
    override val progress: Int? = null,
    override val paused: Boolean = false,
    override val computing: Boolean = false,
    val queued: Boolean = false,
    val recovering: Boolean = false,
    val preempted: Boolean = false,
    override val pinned: Boolean = false,
    val pinOrder: Long = 0,
    override val queueOrder: Long = 0,
    val frames: Int = 0,
    override val committedFrames: Int = 0,
    override val failedStage: String? = null,
    internal val restoredIntent: RifeTaskIntent? = null,
    override val ready: Boolean = false,
    override val error: String? = null,
    override val bytes: Long = 0,
    override val inUse: Boolean = false,
) : RifeTaskState {
    override val status
        get() = when {
            error != null -> error
            ready -> if (inUse) "播放中" else "已完成"
            paused && computing -> "保存进度中"
            paused -> "已暂停"
            recovering -> "等待恢复"
            queued -> "等待补帧"
            progress == null -> "缓存中"
            progress == 100 -> "封装中"
            frames == 0 -> "初始化中"
            progress == 0 -> "已处理 $frames 帧"
            else -> "补帧中"
        }
    override val progressLabel
        get() = when {
            progress == 100 -> status
            paused && computing -> status
            else -> super.progressLabel
        }
    override val sourceKey get() = key.substringBeforeLast(':')
    override val partKey get() = extractPartKey(sourceKey)
    internal val original get() = folder.parentFile!!.sourceFolder(sourceKey).resolve("source.mp4")
    internal val prepared get() = folder.resolve("prepared.mp4")

    internal fun belongsToPart(targetPartKey: String): Boolean =
        targetPartKey.isNotEmpty() && partKey == targetPartKey
}

internal data class RifePrepareRequest(
    val input: File,
    val output: File,
    val model: RifeModel,
    val divisor: Int,
    val durationMs: Long,
)

@androidx.annotation.OptIn(UnstableApi::class)
internal class RifeTasks internal constructor(
    private val app: Context,
    private val directory: File = File(app.cacheDir, "rife"),
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val supportedModelsOverride: List<RifeModel>? = null,
    private val prepareFn: (suspend (RifePrepareRequest, Flow<Boolean>, (RifeProgressUpdate) -> Unit) -> Boolean)? = null,
    private val requestForegroundFn: (() -> Boolean)? = null,
    private val delayFn: suspend (Long) -> Unit = ::delay,
    private val usableSpaceFn: (File) -> Long = File::getUsableSpace,
    private val autoResumeOnRestore: Boolean = true,
) : RifeStorage {
    internal val playbackCache by lazy { VideoMediaCache(app) }
    override suspend fun playbackCacheBytes() = playbackCache.sizeBytes()
    override suspend fun clearPlaybackCache() = playbackCache.clear()

    private val preparation by lazy { RifePreparation(app) }
    override val supportedModels: List<RifeModel> =
        supportedModelsOverride ?: RifeModel.entries.filter(preparation::supports)
    override val path get() = directory.path
    private val items = MutableStateFlow<Map<String, RifeEntry>>(emptyMap())
    override val entries = items.asStateFlow()
    internal val enabled = MutableStateFlow(false)
    internal val defaultModel = MutableStateFlow(RifeModel.V4_25_LITE)
    internal val model = combine(enabled, defaultModel) { on, selected ->
        selected.takeIf { on && it in supportedModels }
    }.stateIn(scope, SharingStarted.Eagerly, null)

    private val jobs = mutableMapOf<String, Job>()
    private val schedulerMutex = Mutex()
    private val activeComputeKey = MutableStateFlow<String?>(null)
    private val computeWaiters = MutableStateFlow<Set<String>>(emptySet())
    private val nextQueueOrder = AtomicLong(0L)
    private val nextPinOrder = AtomicLong(0L)
    private val foregroundTimedOut = AtomicBoolean(false)

    private val videos = VideoSources(directory, scope, ::ensureForeground, ::syncSource, ioDispatcher)
    override val sources = videos.states

    internal val restored = scope.launch {
        val saved = withContext(ioDispatcher) {
            directory.listFiles().orEmpty().filterNot { it.name == "sources" }
                .mapNotNull { restoreRifeEntry(it) }
                .sortedWith(RIFE_QUEUE_COMPARATOR)
        }
        videos.restore()
        var maxOrder = 0L
        var maxPin = 0L
        val restoredMap = LinkedHashMap<String, RifeEntry>(saved.size)
        for (entry in saved) {
            maxOrder = maxOf(maxOrder, entry.queueOrder)
            maxPin = maxOf(maxPin, entry.pinOrder)
            val sourceReady = sources.value[entry.sourceKey]?.ready == true
            val canRun = !entry.ready && entry.model in supportedModels && sourceReady
            restoredMap[entry.key] = when {
                entry.ready -> entry
                entry.paused && sourceReady -> entry.copy(canRetry = false, error = null)
                entry.paused -> entry.copy(paused = false, canRetry = false, error = "原片已移除")
                else -> entry.copy(canRetry = canRun)
            }
        }
        nextQueueOrder.set(maxOrder)
        nextPinOrder.set(maxPin)
        items.value = restoredMap

        if (autoResumeOnRestore) {
            val toResume = restoredMap.values.filter {
                !it.ready && !it.paused && it.restoredIntent == RifeTaskIntent.RUNNING &&
                    it.canRetry && it.model in supportedModels
            }
            if (toResume.isNotEmpty() && ensureForeground()) {
                computeWaiters.update { it + toResume.map(RifeEntry::key) }
                for (entry in toResume) {
                    scope.launch { runTask(entry.copy(error = null, canRetry = false, restoredIntent = null)) }
                }
            }
        }
    }

    private fun ensureForeground(): Boolean {
        val custom = requestForegroundFn
        if (custom != null) return custom()
        return try {
            app.startForegroundService(Intent(app, RifeService::class.java))
            true
        } catch (error: RuntimeException) {
            Log.w("RifeTasks", "无法启动补帧前台服务", error)
            false
        }
    }

    internal fun cachedFile(key: String): File? = videos.file(key)

    internal fun cache(key: String, title: String, video: PlaybackTrack, durationMs: Long, factory: Media3SourceFactory) {
        scope.launch {
            restored.join()
            videos.obtain(key, title, video, durationMs, factory, independent = true)
        }
    }

    private fun syncSource(key: String) {
        val available = sources.value[key]?.ready == true
        items.update { map ->
            map.mapValues { (_, entry) ->
                if (entry.sourceKey == key && entry.error != null && !entry.ready) {
                    entry.copy(canRetry = available && entry.model in supportedModels)
                } else entry
            }
        }
        videos.markInUse(key, items.value.values.any { it.sourceKey == key && (it.inUse || it.key in jobs) })
    }

    fun configure(enabled: Boolean, selected: RifeModel) {
        this.enabled.value = enabled
        this.defaultModel.value = selected
    }

    private fun change(key: String, transform: (RifeEntry) -> RifeEntry) {
        items.update { map -> map[key]?.let { map + (key to transform(it)) } ?: map }
    }

    private fun persistEntryMeta(entry: RifeEntry, intent: RifeTaskIntent, error: String? = entry.error) {
        scope.launch(ioDispatcher) {
            if (entry.key !in items.value && intent != RifeTaskIntent.READY) return@launch
            runCatching {
                entry.folder.saveInfo(
                    key = entry.key,
                    title = entry.title,
                    quality = entry.quality,
                    model = entry.model,
                    durationMs = entry.durationMs,
                    order = entry.queueOrder,
                    pinned = entry.pinned,
                    pinOrder = entry.pinOrder,
                    intent = intent,
                    failedStage = entry.failedStage,
                    lastError = error,
                )
            }
        }
    }

    internal fun markInUse(key: String, used: Boolean) {
        change(key) { it.copy(inUse = used) }
        items.value[key]?.let { syncSource(it.sourceKey) }
    }

    override fun pause(key: String, paused: Boolean) {
        val current = items.value[key] ?: return
        if (current.ready) return
        if (paused) {
            if (jobs[key]?.isActive != true) return
            change(key) { it.copy(paused = true, recovering = false) }
            items.value[key]?.let { persistEntryMeta(it, RifeTaskIntent.PAUSED, error = null) }
            return
        }
        foregroundTimedOut.set(false)
        if (!ensureForeground()) {
            change(key) { it.copy(paused = false, error = RIFE_FGS_BLOCKED_ERROR, canRetry = cachedFile(it.sourceKey) != null) }
            items.value[key]?.let { persistEntryMeta(it, RifeTaskIntent.FAILED, RIFE_FGS_BLOCKED_ERROR) }
            return
        }
        if (jobs[key]?.isActive == true) {
            change(key) { it.copy(paused = false, error = null) }
            items.value[key]?.let { persistEntryMeta(it, RifeTaskIntent.RUNNING, error = null) }
        } else if (current.paused && current.model in supportedModels && cachedFile(current.sourceKey) != null) {
            scope.launch {
                restored.join()
                val latest = items.value[key] ?: return@launch
                runTask(latest.copy(paused = false, error = null, canRetry = false, failedStage = null))
            }
        }
    }

    override fun pin(key: String) {
        val target = items.value[key] ?: return
        if (target.ready || target.error != null) return
        val order = nextPinOrder.incrementAndGet()
        change(key) { it.copy(pinned = true, pinOrder = order) }
        items.value[key]?.let {
            persistEntryMeta(it, if (it.paused) RifeTaskIntent.PAUSED else RifeTaskIntent.RUNNING, error = null)
        }
        if (!target.paused && key in computeWaiters.value) {
            requestPreemptionIfNeeded(key)
        }
    }

    private fun requestPreemptionIfNeeded(candidateKey: String) {
        val active = activeComputeKey.value ?: return
        if (active == candidateKey) return
        val activeEntry = items.value[active] ?: return
        val candidateEntry = items.value[candidateKey] ?: return
        if (RIFE_QUEUE_COMPARATOR.compare(candidateEntry, activeEntry) < 0) {
            change(active) { it.copy(preempted = true) }
        }
    }

    override fun cancel(key: String) {
        val entry = items.value[key] ?: return
        if (key in jobs || (!entry.ready && !entry.inUse)) {
            removeTask(key, includeSource = false, cancelDownload = true)
        }
    }

    override fun removeSource(key: String) = videos.remove(key)

    override fun remove(key: String, includeSource: Boolean) = removeTask(key, includeSource, cancelDownload = false)

    private fun removeTask(key: String, includeSource: Boolean, cancelDownload: Boolean) {
        val entry = items.value[key] ?: return
        if (entry.inUse) return
        val task = jobs[key]
        items.update { it - key }
        scope.launch {
            if (task != null) task.cancelAndJoin()
            else if (!withContext(ioDispatcher) { entry.folder.deleteRecursively() }) {
                items.update { mapOf(key to entry.copy(error = "删除失败")) + it }
            }
            syncSource(entry.sourceKey)
            if (includeSource && items.value.values.none { it.sourceKey == entry.sourceKey }) {
                videos.remove(entry.sourceKey)
            } else if (cancelDownload) videos.remove(entry.sourceKey, onlyAutomatic = true)
        }
    }

    internal fun onForegroundTimeout() {
        foregroundTimedOut.set(true)
        PlaybackDebugTrace.record("Rife") { "onForegroundTimeout activeJobs=${jobs.size}" }
        Log.w("RifeTasks", "收到系统前台服务时长限制回调，停止运行中任务")
        jobs.values.toList().forEach { it.cancel() }
        videos.stopAll(RIFE_FGS_TIMEOUT_ERROR)
    }

    internal fun stopAll() {
        jobs.values.toList().forEach { it.cancel() }
        videos.stopAll()
    }

    internal fun start(
        key: String, title: String, video: PlaybackTrack, durationMs: Long,
        selected: RifeModel, factory: Media3SourceFactory,
    ) {
        foregroundTimedOut.set(false)
        scope.launch {
            restored.join()
            val existing = items.value[key]
            if (existing?.ready == true || key in jobs) return@launch
            val folder = existing?.folder ?: directory.resolve(UUID.randomUUID().toString())
            val order = existing?.queueOrder?.takeIf { it > 0L } ?: nextQueueOrder.incrementAndGet()
            val entry = RifeEntry(
                key = key,
                title = title,
                quality = video.qualityLabel,
                model = selected,
                folder = folder,
                durationMs = durationMs,
                queueOrder = order,
                pinned = existing?.pinned == true,
                pinOrder = existing?.pinOrder ?: 0L,
            )
            runTask(entry) {
                videos.obtain(entry.sourceKey, title, video, durationMs, factory, independent = false)
            }
        }
    }

    override fun retry(key: String) {
        foregroundTimedOut.set(false)
        scope.launch {
            restored.join()
            val saved = items.value[key]?.takeIf { it.canRetry && !it.ready } ?: return@launch
            runTask(saved.copy(error = null, canRetry = false, failedStage = null, paused = false))
        }
    }

    internal suspend fun runTaskForTest(entry: RifeEntry, obtain: suspend () -> Unit = {}) {
        runTask(entry, obtain)
    }

    private suspend fun runTask(entry: RifeEntry, obtain: suspend () -> Unit = {}) {
        val key = entry.key
        val folder = entry.folder
        if (key in jobs || items.value[key]?.ready == true) return
        val ordered = if (entry.queueOrder > 0L) entry else entry.copy(queueOrder = nextQueueOrder.incrementAndGet())
        jobs[key] = currentCoroutineContext().job
        items.update { it + (key to ordered) }
        syncSource(ordered.sourceKey)
        var failure = "补帧中断"
        var failedStage: String? = null
        try {
            if (!ensureForeground()) throw IOException(RIFE_FGS_BLOCKED_ERROR)
            obtain()
            if (cachedFile(ordered.sourceKey) == null) {
                throw IOException(sources.value[ordered.sourceKey]?.error ?: "原片已移除")
            }
            withContext(ioDispatcher) {
                val latest = items.value[key] ?: ordered
                folder.saveInfo(
                    key = key,
                    title = latest.title,
                    quality = latest.quality,
                    model = latest.model,
                    durationMs = latest.durationMs,
                    order = latest.queueOrder,
                    pinned = latest.pinned,
                    pinOrder = latest.pinOrder,
                    intent = if (latest.paused) RifeTaskIntent.PAUSED else RifeTaskIntent.RUNNING,
                )
                val dims = ordered.sourceKey.substringAfter("${ordered.partKey}:").substringBefore(':')
                val (width, height) = dims.split('x').map { it.toInt() }
                compute(ordered, width, height)
                if (ordered.prepared.length() == 0L) throw IOException("补帧失败")
                folder.saveInfo(
                    key = key,
                    title = latest.title,
                    quality = latest.quality,
                    model = latest.model,
                    durationMs = latest.durationMs,
                    order = latest.queueOrder,
                    intent = RifeTaskIntent.READY,
                )
            }
        } catch (cancel: CancellationException) {
            if (foregroundTimedOut.get()) failure = RIFE_FGS_TIMEOUT_ERROR
            throw cancel
        } catch (cause: Throwable) {
            if (cause !is Exception && cause !is LinkageError) throw cause
            Log.w("RifeTasks", "补帧失败", cause)
            if (cause is RifeStalled) failedStage = cause.stage.label
            failure = when (val message = cause.message.orEmpty()) {
                "空间不足",
                "补帧超时",
                "绑定补帧进程超时",
                "模型初始化超时",
                "暂停保存超时",
                "封装超时",
                "编码超时",
                "补帧进程已退出",
                "缓存失败",
                "原片已移除",
                "QNN 模型初始化失败",
                "QNN 补帧失败",
                RIFE_FGS_TIMEOUT_ERROR,
                RIFE_FGS_BLOCKED_ERROR -> message
                else -> "补帧失败"
            }
        } finally {
            withContext(NonCancellable) {
                computeWaiters.update { it - key }
                releaseComputeSlot(key)
                if (key !in items.value) {
                    withContext(ioDispatcher) { folder.deleteRecursively() }
                } else {
                    val latest = items.value[key] ?: ordered
                    val finished = withContext(ioDispatcher) { ordered.prepared.length() > 0L }
                    if (!finished && folder.resolve("info").isFile) {
                        val intent = if (latest.paused && !foregroundTimedOut.get()) {
                            RifeTaskIntent.PAUSED
                        } else {
                            RifeTaskIntent.FAILED
                        }
                        withContext(ioDispatcher) {
                            runCatching {
                                folder.saveInfo(
                                    key = key,
                                    title = latest.title,
                                    quality = latest.quality,
                                    model = latest.model,
                                    durationMs = latest.durationMs,
                                    order = latest.queueOrder,
                                    pinned = latest.pinned,
                                    pinOrder = latest.pinOrder,
                                    intent = intent,
                                    failedStage = failedStage,
                                    lastError = if (intent == RifeTaskIntent.PAUSED) null else failure,
                                )
                            }
                        }
                    }
                    val saved = withContext(ioDispatcher) { restoreRifeEntry(folder, failure) }
                    change(key) {
                        (saved ?: latest.copy(error = failure, failedStage = failedStage)).copy(
                            computing = false,
                            queued = false,
                            recovering = false,
                            preempted = false,
                            canRetry = (saved?.ready != true) &&
                                !(saved?.paused == true) &&
                                ordered.model in supportedModels &&
                                cachedFile(ordered.sourceKey) != null,
                        )
                    }
                }
                jobs.remove(key)
                syncSource(ordered.sourceKey)
            }
        }
    }

    private fun isHighestPriorityWaiter(key: String): Boolean {
        val best = computeWaiters.value
            .mapNotNull { items.value[it] }
            .filter { !it.paused && !it.ready && it.error == null }
            .minWithOrNull(RIFE_QUEUE_COMPARATOR)
        return best?.key == key
    }

    private suspend fun acquireComputeSlot(key: String): Boolean {
        computeWaiters.update { it + key }
        requestPreemptionIfNeeded(key)
        try {
            while (true) {
                currentCoroutineContext().ensureActive()
                val current = items.value[key] ?: return false
                if (current.paused) return false
                val acquired = schedulerMutex.withLock {
                    val latest = items.value[key]
                    if (activeComputeKey.value == null &&
                        latest != null &&
                        !latest.paused &&
                        isHighestPriorityWaiter(key)
                    ) {
                        activeComputeKey.value = key
                        true
                    } else {
                        false
                    }
                }
                if (acquired) return true
                combine(activeComputeKey, items, computeWaiters) { active, map, waiters ->
                    val entry = map[key]
                    entry == null || entry.paused || (active == null && key in waiters && isHighestPriorityWaiter(key))
                }.first { it }
            }
        } finally {
            computeWaiters.update { it - key }
        }
    }

    private suspend fun releaseComputeSlot(key: String) {
        schedulerMutex.withLock {
            if (activeComputeKey.value == key) activeComputeKey.value = null
        }
    }

    private suspend fun compute(entry: RifeEntry, width: Int, height: Int) {
        val key = entry.key
        var consecutiveStalls = 0
        var lastCommitted = entry.folder.committedCheckpoint()
        while (!entry.prepared.isFile) {
            if (foregroundTimedOut.get()) throw IOException(RIFE_FGS_TIMEOUT_ERROR)
            val bytes = entry.folder.cacheBytes()
            change(key) { it.copy(queued = true, recovering = false, computing = false, preempted = false, bytes = bytes) }
            awaitRunning(key)
            if (foregroundTimedOut.get()) throw IOException(RIFE_FGS_TIMEOUT_ERROR)
            if (!acquireComputeSlot(key)) continue
            val before = entry.folder.committedCheckpoint()
            if (before.advancedBeyond(lastCommitted)) {
                lastCommitted = before
                consecutiveStalls = 0
            }
            val finished = try {
                if (items.value[key]?.paused != false) {
                    false
                } else {
                    prepareSegment(entry, width, height)
                }
            } catch (stalled: RifeStalled) {
                change(key) { it.copy(computing = false, preempted = false) }
                releaseComputeSlot(key)
                if (entry.prepared.isFile) return
                if (items.value[key]?.paused == true) continue
                if (foregroundTimedOut.get()) throw IOException(RIFE_FGS_TIMEOUT_ERROR)

                val after = entry.folder.committedCheckpoint()
                val progressed = after.advancedBeyond(lastCommitted) || after.advancedBeyond(before)
                if (progressed) {
                    lastCommitted = after
                    consecutiveStalls = 1
                } else {
                    consecutiveStalls += 1
                }
                Log.w(
                    "RifeTasks",
                    "${stalled.message} stage=${stalled.stage.label} progressed=$progressed consecutive=$consecutiveStalls/$RIFE_MAX_STALL_RETRIES frames=${items.value[key]?.frames} committed=${after.segments}段/${after.durationMs}ms",
                )
                PlaybackDebugTrace.record("Rife") {
                    "stall key=$key stage=${stalled.stage.label} progressed=$progressed attempt=$consecutiveStalls/$RIFE_MAX_STALL_RETRIES segments=${after.segments}"
                }
                if (consecutiveStalls > RIFE_MAX_STALL_RETRIES) {
                    throw stalled
                }
                val backoffMs = RIFE_STALL_BACKOFF_MS[(consecutiveStalls - 1).coerceIn(0, RIFE_STALL_BACKOFF_MS.lastIndex)]
                change(key) { it.copy(queued = true, recovering = true, computing = false, bytes = entry.folder.cacheBytes()) }
                delayFn(backoffMs)
                if (items.value[key]?.paused == true) continue
                if (foregroundTimedOut.get()) throw IOException(RIFE_FGS_TIMEOUT_ERROR)
                if (!ensureForeground()) throw IOException(RIFE_FGS_BLOCKED_ERROR)
                continue
            } finally {
                change(key) { it.copy(computing = false, preempted = false) }
                releaseComputeSlot(key)
            }
            if (finished) return
            val afterYield = entry.folder.committedCheckpoint()
            if (afterYield.advancedBeyond(lastCommitted)) {
                lastCommitted = afterYield
                consecutiveStalls = 0
            }
        }
    }

    private suspend fun prepareSegment(entry: RifeEntry, width: Int, height: Int): Boolean {
        val key = entry.key
        val folder = entry.folder
        folder.resolve("prepared.mp4.pending").delete()
        folder.resolve("prepared.mp4.merging").delete()
        if (usableSpaceFn(folder) < entry.requiredBytes(width.toLong() * height) + RESERVE) {
            throw IOException("空间不足")
        }
        change(key) { it.copy(queued = false, recovering = false, computing = true, progress = it.progress ?: 0) }
        val divisor = if (maxOf(width, height) <= 1280) 3 else 4
        val shouldYield = entries.map { map ->
            val current = map[key]
            current?.paused == true || current?.preempted == true
        }.distinctUntilChanged()
        var nextScan = 0L
        var bytes = folder.cacheBytes()
        val request = RifePrepareRequest(entry.original, entry.prepared, entry.model, divisor, entry.durationMs)
        val runner = prepareFn ?: { req, paused, onProgress ->
            preparation.prepare(req.input, req.output, req.model, req.divisor, req.durationMs, paused, onProgress)
        }
        return runner(request, shouldYield) { update ->
            if (usableSpaceFn(folder) < RESERVE) throw IOException("空间不足")
            val now = SystemClock.elapsedRealtime()
            if (now >= nextScan) {
                bytes = folder.cacheBytes()
                nextScan = now + 5_000
            }
            change(key) {
                it.copy(
                    progress = update.percent,
                    frames = update.frames,
                    committedFrames = maxOf(it.committedFrames, update.committedFrames),
                    bytes = bytes,
                )
            }
        }
    }

    private suspend fun awaitRunning(key: String) {
        currentCoroutineContext().ensureActive()
        if (items.value[key]?.paused == true) items.first { it[key]?.paused != true }
    }

    companion object {
        private var instance: RifeTasks? = null

        @Synchronized
        fun get(context: Context): RifeTasks =
            instance ?: RifeTasks(context.applicationContext).also { instance = it }
    }
}
