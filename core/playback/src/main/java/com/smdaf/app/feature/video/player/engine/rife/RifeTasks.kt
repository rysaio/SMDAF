package com.smdaf.app.feature.video.player.engine.rife

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import com.smdaf.app.data.bilibili.PlaybackTrack
import com.smdaf.app.domain.PlaybackDebugTrace
import com.smdaf.app.domain.RifeModel
import com.smdaf.app.feature.video.player.engine.RifeStorage
import com.smdaf.app.feature.video.player.engine.RifeTaskState
import com.smdaf.app.feature.video.player.engine.media3.VideoMediaCache
import com.smdaf.app.vfi.RifePreparation
import com.smdaf.app.vfi.RifeProgressUpdate
import com.smdaf.app.vfi.RifeStage
import com.smdaf.app.vfi.RifeStalled
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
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
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

internal const val RESERVE = 256L * 1024 * 1024
internal const val RIFE_MAX_STALL_RETRIES = 3
internal val RIFE_STALL_BACKOFF_MS = longArrayOf(2_000L, 5_000L, 10_000L)
internal const val RIFE_FGS_TIMEOUT_ERROR = "系统后台时长已达上限"
internal const val RIFE_FGS_BLOCKED_ERROR = "需回到前台继续"

internal val RIFE_QUEUE_COMPARATOR = compareByDescending<RifeEntry> { it.pinned }
    .thenByDescending { it.pinOrder }
    .thenBy { it.queueOrder }

private fun String.rifeSourceKey() = substringBeforeLast(':')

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
    val downloading: Boolean = false,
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
            downloading -> "下载中"
            recovering -> "等待恢复"
            queued -> "等待补帧"
            progress == null -> "下载中"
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
    override val sourceKey get() = key.rifeSourceKey()
    val source by lazy { SourceKey.parse(sourceKey) }
    override val partKey get() = source?.partKey.orEmpty()
    internal val original get() = folder.parentFile!!.rifeOriginalFolder(sourceKey).rifeOriginalFile()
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
    val preferSoftwareEncoder: Boolean = false,
)

internal class RifeTasks internal constructor(
    private val app: Context,
    private val directory: File,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val supportedModelsOverride: List<RifeModel>? = null,
    private val prepareFn: (suspend (RifePrepareRequest, Flow<Boolean>, (RifeProgressUpdate) -> Unit) -> Boolean)? = null,
    private val requestForegroundFn: (() -> Boolean)? = null,
    private val delayFn: suspend (Long) -> Unit = ::delay,
    private val usableSpaceFn: (File) -> Long = File::getUsableSpace,
    private val autoResumeOnRestore: Boolean = true,
    private val downloadStore: VideoDownloadStore = VideoDownloadStore(app),
    legacyRoot: File? = null,
) : RifeStorage {
    internal val playbackCache by lazy { VideoMediaCache(app) }
    override suspend fun playbackCacheBytes() = playbackCache.sizeBytes()
    override suspend fun clearPlaybackCache() = playbackCache.clear()

    private val preparation by lazy { RifePreparation(app) }
    override val supportedModels: List<RifeModel> =
        supportedModelsOverride ?: RifeModel.generationModels.filter(preparation::supports)
    override val path get() = directory.path
    private val items = MutableStateFlow<Map<String, RifeEntry>>(emptyMap())
    override val entries = items.asStateFlow()
    internal val enabled = MutableStateFlow(false)
    internal val defaultModel = MutableStateFlow(RifeModel.V4_25_LITE)
    internal val model = combine(enabled, defaultModel) { on, selected ->
        selected.takeIf { on && it in supportedModels }
    }.stateIn(scope, SharingStarted.Eagerly, null)

    private data class StartRequest(
        val key: String,
        val title: String,
        val video: PlaybackTrack,
        val durationMs: Long,
        val selected: RifeModel,
        val factory: TrackInput,
    )

    private val jobs = ConcurrentHashMap<String, Job>()
    private val metaLocks = ConcurrentHashMap<String, Mutex>()
    private val originalLocks = ConcurrentHashMap<String, Mutex>()
    private val schedulerMutex = Mutex()
    private val activeComputeKey = MutableStateFlow<String?>(null)
    private val computeWaiters = MutableStateFlow<Set<String>>(emptySet())
    private val nextQueueOrder = AtomicLong(0L)
    private val nextPinOrder = AtomicLong(0L)
    private val timedOutKeys: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val startRequests = Channel<StartRequest>(Channel.UNLIMITED)

    private fun metaLock(key: String) = metaLocks.computeIfAbsent(key) { Mutex() }

    private fun originalLock(sourceKey: String) = originalLocks.computeIfAbsent(sourceKey) { Mutex() }

    private val sourceReaders = mutableMapOf<String, Int>()
    private val originalDownloadsLock = Any()
    private val originalDownloads = HashMap<String, Deferred<Unit>>()
    private val originalDownloadSlots = Semaphore(2)
    private val videos = VideoSources(directory, downloadStore, scope, ::ensureForeground, ioDispatcher)
    override val sources = videos.states

    internal val restored = scope.launch {
        val saved = withContext(ioDispatcher) {
            runCatching {
                if (directory.isDirectory || directory.mkdirs()) {
                    directory.resolve(".nomedia").createNewFile()
                }
            }
            if (legacyRoot?.isDirectory == true) {
                migrateRifeTasks(legacyRoot, directory)
                videos.importSources(legacyRoot)
            }
            val entryFolders = directory.listFiles().orEmpty().filter { it.resolve("info").isFile }
            migrateLegacyRifeOriginals(directory, entryFolders, downloadStore)
            directory.resolve("originals").listFiles { file -> file.isDirectory && file.name.startsWith("v-") }
                .orEmpty()
                .forEach { it.resolve("source.mp4.pending").delete() }
            entryFolders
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
            val sourceReady = entry.original.length() > 0L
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

    init {
        scope.launch {
            restored.join()
            for (req in startRequests) {
                val existing = items.value[req.key]
                if (existing?.ready == true) continue
                if (existing?.error != null) jobs[req.key]?.join()
                val latestExisting = items.value[req.key]
                if (latestExisting?.ready == true || jobs[req.key]?.isActive == true) continue
                val source = SourceKey.parse(req.key.rifeSourceKey()) ?: continue
                val folder = latestExisting?.folder ?: directory.resolve(
                    "${videoName(req.title, source, req.video.qualityLabel)} ${req.selected.version}",
                )
                val order = latestExisting?.queueOrder?.takeIf { it > 0L } ?: nextQueueOrder.incrementAndGet()
                val entry = RifeEntry(
                    key = req.key,
                    title = req.title,
                    quality = req.video.qualityLabel,
                    model = req.selected,
                    folder = folder,
                    durationMs = req.durationMs,
                    queueOrder = order,
                    pinned = latestExisting?.pinned == true,
                    pinOrder = latestExisting?.pinOrder ?: 0L,
                    committedFrames = latestExisting?.committedFrames ?: 0,
                )
                val registered = CompletableDeferred<Unit>()
                scope.launch {
                    try {
                        runTask(entry, preRegistered = registered) {
                            obtainRifeOriginal(entry.sourceKey, req.video, req.durationMs, req.factory)
                        }
                    } finally {
                        registered.complete(Unit)
                    }
                }
                registered.await()
            }
        }
    }

    private fun ensureForeground(): Boolean {
        val custom = requestForegroundFn
        if (custom != null) return custom()
        if (RifeService.isActive) return true
        return try {
            app.startForegroundService(Intent(app, RifeService::class.java))
            true
        } catch (error: RuntimeException) {
            Log.w("RifeTasks", "无法启动补帧前台服务", error)
            PlaybackDebugTrace.record("Rife") {
                "ensureForeground failed: ${error::class.java.simpleName}: ${error.message}"
            }
            false
        }
    }

    internal fun cachedFile(key: String): File? = videos.file(key)

    override suspend fun refreshDownloads() = withContext(ioDispatcher) {
        sources.value.keys.forEach(videos::invalidateIfMissing)
    }

    internal fun acquireSource(key: String): File? {
        if (sources.value[key]?.ready != true) return null
        updateSourceUsage(key, 1)
        val file = cachedFile(key)
        if (file == null) releaseSource(key)
        return file
    }

    internal fun releaseSource(key: String) = updateSourceUsage(key, -1)

    internal fun cache(key: String, title: String, video: PlaybackTrack, durationMs: Long, factory: TrackInput) {
        scope.launch {
            restored.join()
            videos.obtain(key, title, video, durationMs, factory)
        }
    }

    private suspend fun obtainRifeOriginal(
        sourceKey: String,
        video: PlaybackTrack,
        durationMs: Long,
        factory: TrackInput,
    ) {
        val folder = directory.rifeOriginalFolder(sourceKey)
        val target = folder.rifeOriginalFile()
        val alreadyReady = originalLock(sourceKey).withLock { target.isFile && target.length() > 0L }
        if (alreadyReady) return
        val deferred = synchronized(originalDownloadsLock) {
            originalDownloads[sourceKey]?.takeIf { it.isActive } ?: scope.async(ioDispatcher) {
                originalDownloadSlots.withPermit {
                    originalLock(sourceKey).withLock {
                        if (target.isFile && target.length() > 0L) return@withLock
                        folder.mkdirs()
                        val needed = 2L * video.bandwidth.toLong() / 8L * durationMs / 1000L + RESERVE
                        if (usableSpaceFn(folder) < needed) {
                            throw IOException("空间不足")
                        }
                        val pending = folder.resolve("source.mp4.pending")
                        try {
                            downloadTrackToFile(factory, video, pending)
                            Files.move(pending.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
                        } finally {
                            pending.delete()
                        }
                    }
                }
            }.also { job ->
                originalDownloads[sourceKey] = job
                job.invokeOnCompletion {
                    synchronized(originalDownloadsLock) {
                        if (originalDownloads[sourceKey] === job) originalDownloads.remove(sourceKey)
                    }
                }
            }
        }
        deferred.await()
    }

    private suspend fun deleteRifeOriginalIfUnused(sourceKey: String) {
        if (items.value.values.any { it.sourceKey == sourceKey }) return
        val activeDownload = synchronized(originalDownloadsLock) {
            if (items.value.values.any { it.sourceKey == sourceKey }) null
            else originalDownloads.remove(sourceKey)
        }
        activeDownload?.cancelAndJoin()
        originalLock(sourceKey).withLock {
            if (items.value.values.any { it.sourceKey == sourceKey }) return@withLock
            withContext(ioDispatcher) {
                directory.rifeOriginalFolder(sourceKey).deleteRecursively()
            }
        }
    }

    private fun migrateLegacyRifeOriginals(
        directory: File,
        entryFolders: List<File>,
        store: VideoDownloadStore,
    ) {
        val referenced = entryFolders.mapNotNullTo(HashSet()) { folder ->
            runCatching {
                java.util.Properties().apply { folder.resolve("info").inputStream().use { load(it) } }
                    .getProperty("key")
                    ?.rifeSourceKey()
            }.getOrNull()
        }
        val legacySources = directory.resolve("sources")
            .listFiles { file -> file.isDirectory && file.name.startsWith("v-") }
            .orEmpty()
        for (folder in legacySources) {
            if (!folder.isLegacySilentRifeSource()) continue
            val source = restoreVideoSource(folder) ?: continue
            val oldFile = source.file
            if (source.key in referenced && oldFile != null && oldFile.isFile && oldFile.length() > 0L) {
                val target = directory.rifeOriginalFolder(source.key).rifeOriginalFile()
                if (!moveOrCopyFileAtomically(oldFile, target)) continue
            }
            if (oldFile != null && oldFile.isFile && oldFile.parentFile != folder) {
                store.delete(oldFile)
            }
            folder.deleteRecursively()
        }
    }

    private fun updateSourceUsage(key: String, delta: Int = 0) = synchronized(sourceReaders) {
        val readers = (sourceReaders[key] ?: 0) + delta
        if (readers > 0) sourceReaders[key] = readers else sourceReaders.remove(key)
        videos.markInUse(key, readers > 0)
    }

    fun configure(enabled: Boolean, selected: RifeModel) {
        this.enabled.value = enabled
        this.defaultModel.value = selected
    }

    private fun change(key: String, transform: (RifeEntry) -> RifeEntry) {
        items.update { map -> map[key]?.let { map + (key to transform(it)) } ?: map }
    }

    private fun intentOf(entry: RifeEntry): RifeTaskIntent = when {
        entry.ready || entry.prepared.length() > 0L -> RifeTaskIntent.READY
        entry.paused && entry.error == null -> RifeTaskIntent.PAUSED
        entry.error != null -> RifeTaskIntent.FAILED
        else -> RifeTaskIntent.RUNNING
    }

    private suspend fun writeLatestEntryMeta(key: String) {
        metaLock(key).withLock {
            val current = items.value[key] ?: return@withLock
            val intent = intentOf(current)
            val failed = intent == RifeTaskIntent.FAILED
            runCatching {
                current.folder.saveInfo(
                    key = current.key,
                    title = current.title,
                    quality = current.quality,
                    model = current.model,
                    durationMs = current.durationMs,
                    order = current.queueOrder,
                    pinned = current.pinned,
                    pinOrder = current.pinOrder,
                    intent = intent,
                    failedStage = if (failed) current.failedStage else null,
                    lastError = if (failed) current.error else null,
                )
            }
        }
    }

    private suspend fun saveLatestEntryMeta(key: String) {
        withContext(ioDispatcher) { writeLatestEntryMeta(key) }
    }

    private fun persistEntryMeta(key: String) {
        scope.launch(ioDispatcher) { writeLatestEntryMeta(key) }
    }

    internal fun markInUse(key: String, used: Boolean) {
        change(key) { it.copy(inUse = used) }
    }

    override fun pause(key: String, paused: Boolean) {
        val current = items.value[key] ?: return
        if (current.ready) return
        if (paused) {
            if (jobs[key]?.isActive != true) return
            change(key) { it.copy(paused = true, recovering = false) }
            persistEntryMeta(key)
            return
        }
        timedOutKeys.remove(key)
        if (current.original.length() == 0L && !current.downloading && jobs[key]?.isActive != true) {
            if (current.paused || current.error == null) {
                change(key) { it.copy(paused = false, canRetry = false, error = "原片已移除") }
                persistEntryMeta(key)
            }
            return
        }
        if (!ensureForeground()) {
            change(key) { it.copy(paused = false, error = RIFE_FGS_BLOCKED_ERROR, canRetry = true) }
            persistEntryMeta(key)
            return
        }
        if (jobs[key]?.isActive == true && current.error == null) {
            change(key) { it.copy(paused = false, error = null) }
            persistEntryMeta(key)
        } else if ((current.paused || current.canRetry) && current.model in supportedModels) {
            scope.launch {
                restored.join()
                if (items.value[key]?.error != null) jobs[key]?.join()
                val latest = items.value[key]?.takeIf { !it.ready && (it.paused || it.canRetry) } ?: return@launch
                runTask(
                    latest.copy(paused = false, error = null, canRetry = false, failedStage = null),
                    alreadyEnsuredForeground = true,
                )
            }
        }
    }

    override fun pin(key: String) {
        val target = items.value[key] ?: return
        if (target.ready || target.error != null) return
        val order = nextPinOrder.incrementAndGet()
        change(key) { it.copy(pinned = true, pinOrder = order) }
        persistEntryMeta(key)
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
        if (jobs.containsKey(key) || (!entry.ready && !entry.inUse)) {
            removeTask(key, includeSource = false)
        }
    }

    override fun removeSource(key: String) = videos.remove(key)

    override fun remove(key: String, includeSource: Boolean) = removeTask(key, includeSource)

    private fun removeTask(key: String, includeSource: Boolean) {
        val entry = items.value[key] ?: return
        if (entry.inUse) return
        val task = jobs[key]
        timedOutKeys.remove(key)
        items.update { it - key }
        scope.launch {
            if (task != null) {
                task.cancelAndJoin()
            } else {
                val deleted = withContext(ioDispatcher) {
                    metaLock(key).withLock { entry.folder.deleteRecursively() }
                }
                if (!deleted) {
                    items.update { mapOf(key to entry.copy(error = "删除失败")) + it }
                } else {
                    metaLocks.remove(key)
                }
            }
            deleteRifeOriginalIfUnused(entry.sourceKey)
            if (includeSource && items.value.values.none { it.sourceKey == entry.sourceKey }) {
                videos.remove(entry.sourceKey)
            }
        }
    }

    internal fun onForegroundTimeout() {
        val activeJobs = jobs.entries.filter { it.value.isActive }
        val interrupted = activeJobs.filter { (key, _) -> items.value[key]?.paused != true }
        val finalizingPaused = activeJobs.filter { (key, _) ->
            items.value[key]?.let { it.paused && it.computing } == true
        }
        PlaybackDebugTrace.record("Rife") {
            "onForegroundTimeout interrupted=${interrupted.size} finalizingPaused=${finalizingPaused.size}"
        }
        Log.w("RifeTasks", "收到系统前台服务时长限制回调，停止运行中任务")
        interrupted.forEach { (key, job) ->
            timedOutKeys.add(key)
            job.cancel()
        }
        finalizingPaused.forEach { (_, job) ->
            job.cancel()
        }
        synchronized(originalDownloadsLock) { originalDownloads.values.toList() }.forEach { it.cancel() }
        videos.stopAll(RIFE_FGS_TIMEOUT_ERROR)
    }

    internal fun stopAll() {
        timedOutKeys.clear()
        jobs.values.toList().forEach { it.cancel() }
        synchronized(originalDownloadsLock) { originalDownloads.values.toList() }.forEach { it.cancel() }
        videos.stopAll()
    }

    internal fun start(
        key: String, title: String, video: PlaybackTrack, durationMs: Long,
        selected: RifeModel, factory: TrackInput,
    ) {
        timedOutKeys.remove(key)
        startRequests.trySend(StartRequest(key, title, video, durationMs, selected, factory))
    }

    override fun retry(key: String) {
        timedOutKeys.remove(key)
        scope.launch {
            restored.join()
            if (items.value[key]?.error != null) jobs[key]?.join()
            val saved = items.value[key]?.takeIf { it.canRetry && !it.ready } ?: return@launch
            runTask(saved.copy(error = null, canRetry = false, failedStage = null, paused = false))
        }
    }

    internal suspend fun runTaskForTest(entry: RifeEntry, obtain: suspend () -> Unit = {}) {
        runTask(entry, obtain = obtain)
    }

    private suspend fun runTask(
        entry: RifeEntry,
        alreadyEnsuredForeground: Boolean = false,
        preRegistered: CompletableDeferred<Unit>? = null,
        obtain: suspend () -> Unit = {},
    ) {
        val key = entry.key
        val folder = entry.folder
        if (jobs[key]?.isActive == true || items.value[key]?.ready == true) {
            preRegistered?.complete(Unit)
            return
        }
        timedOutKeys.remove(key)
        val ordered = if (entry.queueOrder > 0L) entry else entry.copy(queueOrder = nextQueueOrder.incrementAndGet())
        jobs[key] = currentCoroutineContext().job
        items.update { it + (key to ordered) }
        var failure = "补帧中断"
        var failedStage: String? = null
        var timedOut = false
        try {
            saveLatestEntryMeta(key)
            preRegistered?.complete(Unit)
            if (!alreadyEnsuredForeground && !ensureForeground()) throw IOException(RIFE_FGS_BLOCKED_ERROR)
            val needsDownload = ordered.original.length() == 0L
            if (needsDownload) change(key) { it.copy(downloading = true) }
            try {
                obtain()
            } finally {
                if (needsDownload) change(key) { it.copy(downloading = false) }
            }
            items.value[key]?.error?.let { throw IOException(it) }
            if (ordered.original.length() == 0L) {
                throw IOException("原片已移除")
            }
            saveLatestEntryMeta(key)
            withContext(ioDispatcher) {
                val source = ordered.source ?: throw IOException("补帧原片标识无效")
                compute(ordered, source)
                if (ordered.prepared.length() == 0L) throw IOException("补帧失败")
            }
            withContext(ioDispatcher) {
                metaLock(key).withLock {
                    val latest = items.value[key] ?: ordered
                    folder.saveInfo(
                        key = key,
                        title = latest.title,
                        quality = latest.quality,
                        model = latest.model,
                        durationMs = latest.durationMs,
                        order = latest.queueOrder,
                        intent = RifeTaskIntent.READY,
                    )
                    change(key) { it.copy(ready = true, paused = false, error = null, progress = 100) }
                }
            }
        } catch (cancel: CancellationException) {
            if (timedOutKeys.remove(key)) {
                timedOut = true
                failure = RIFE_FGS_TIMEOUT_ERROR
            }
            throw cancel
        } catch (cause: Throwable) {
            if (cause !is Exception && cause !is LinkageError) throw cause
            if (timedOutKeys.remove(key) || cause.message == RIFE_FGS_TIMEOUT_ERROR) timedOut = true
            Log.w("RifeTasks", "补帧失败", cause)
            PlaybackDebugTrace.record("Rife") {
                "fail key=$key cause=${cause::class.java.simpleName}: ${cause.message}"
            }
            if (cause is RifeStalled) failedStage = cause.stage.label
            failure = if (timedOut) {
                RIFE_FGS_TIMEOUT_ERROR
            } else {
                when (val message = cause.message.orEmpty()) {
                    "空间不足",
                    "补帧超时",
                    "绑定补帧进程超时",
                    "模型初始化超时",
                    "模型初始化失败",
                    "暂停保存超时",
                    "封装超时",
                    "封装失败",
                    "编码超时",
                    "编码中断",
                    "渲染中断",
                    "QNN 推理中断",
                    "补帧进程已退出",
                    "下载失败",
                    "下载中断",
                    "原片已移除",
                    "QNN 模型初始化失败",
                    "QNN 补帧失败",
                    RIFE_FGS_TIMEOUT_ERROR,
                    RIFE_FGS_BLOCKED_ERROR -> message
                    else -> "补帧失败"
                }
            }
        } finally {
            preRegistered?.complete(Unit)
            if (timedOutKeys.remove(key)) {
                timedOut = true
                failure = RIFE_FGS_TIMEOUT_ERROR
            }
            withContext(NonCancellable) {
                computeWaiters.update { it - key }
                releaseComputeSlot(key)
                withContext(ioDispatcher) {
                    metaLock(key).withLock {
                        val latest = items.value[key]
                        if (latest == null) {
                            folder.deleteRecursively()
                        } else {
                            val finished = ordered.prepared.length() > 0L
                            if (!finished && folder.resolve("info").isFile) {
                                val keepPaused = latest.paused && latest.error == null && !timedOut
                                val intent = if (keepPaused) RifeTaskIntent.PAUSED else RifeTaskIntent.FAILED
                                val finalError = if (keepPaused) null else (latest.error ?: failure)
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
                                        lastError = finalError,
                                    )
                                }
                            }
                            val saved = restoreRifeEntry(folder, latest.error ?: failure)
                            val hasSource = ordered.original.length() > 0L
                            change(key) {
                                (saved ?: latest.copy(error = latest.error ?: failure, failedStage = failedStage)).copy(
                                    downloading = false,
                                    computing = false,
                                    queued = false,
                                    recovering = false,
                                    preempted = false,
                                    canRetry = (saved?.ready != true) &&
                                        !(saved?.paused == true) &&
                                        ordered.model in supportedModels &&
                                        hasSource,
                                )
                            }
                        }
                    }
                }
                if (key !in items.value) metaLocks.remove(key)
                jobs.remove(key, currentCoroutineContext().job)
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
                if (current.paused || current.error != null) return false
                val acquired = schedulerMutex.withLock {
                    val latest = items.value[key]
                    if (activeComputeKey.value == null &&
                        latest != null &&
                        !latest.paused &&
                        latest.error == null &&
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
                    entry == null || entry.paused || entry.error != null ||
                        (active == null && key in waiters && isHighestPriorityWaiter(key))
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

    private suspend fun compute(entry: RifeEntry, source: SourceKey) {
        val key = entry.key
        var consecutiveStalls = 0
        var preferSoftwareEncoder = false
        var lastCommitted = entry.folder.committedCheckpoint()
        while (!entry.prepared.isFile) {
            if (key in timedOutKeys) throw IOException(RIFE_FGS_TIMEOUT_ERROR)
            items.value[key]?.error?.let { throw IOException(it) }
            val bytes = entry.folder.cacheBytes()
            change(key) { it.copy(queued = true, recovering = false, computing = false, preempted = false, bytes = bytes) }
            awaitRunning(key)
            if (key in timedOutKeys) throw IOException(RIFE_FGS_TIMEOUT_ERROR)
            if (!acquireComputeSlot(key)) continue
            val before = entry.folder.committedCheckpoint()
            if (before.advancedBeyond(lastCommitted)) {
                lastCommitted = before
                consecutiveStalls = 0
            }
            val finished = try {
                val latest = items.value[key]
                if (latest == null || latest.paused || latest.error != null) {
                    false
                } else {
                    prepareSegment(entry, source, preferSoftwareEncoder)
                }
            } catch (stalled: RifeStalled) {
                change(key) { it.copy(computing = false, preempted = false) }
                releaseComputeSlot(key)
                if (entry.prepared.isFile) return
                if (items.value[key]?.paused == true) continue
                if (key in timedOutKeys) throw IOException(RIFE_FGS_TIMEOUT_ERROR)
                items.value[key]?.error?.let { throw IOException(it) }

                if (stalled.stage == RifeStage.ENCODING) {
                    preferSoftwareEncoder = true
                }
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
                    "${stalled.message} stage=${stalled.stage.label} sw=$preferSoftwareEncoder progressed=$progressed consecutive=$consecutiveStalls/$RIFE_MAX_STALL_RETRIES frames=${items.value[key]?.frames} committed=${after.segments}段/${after.durationMs}ms",
                )
                PlaybackDebugTrace.record("Rife") {
                    "stall key=$key stage=${stalled.stage.label} sw=$preferSoftwareEncoder progressed=$progressed attempt=$consecutiveStalls/$RIFE_MAX_STALL_RETRIES segments=${after.segments}"
                }
                if (consecutiveStalls > RIFE_MAX_STALL_RETRIES) {
                    throw stalled
                }
                val backoffMs = RIFE_STALL_BACKOFF_MS[(consecutiveStalls - 1).coerceIn(0, RIFE_STALL_BACKOFF_MS.lastIndex)]
                change(key) { it.copy(queued = true, recovering = true, computing = false, bytes = entry.folder.cacheBytes()) }
                delayFn(backoffMs)
                if (items.value[key]?.paused == true) continue
                if (key in timedOutKeys) throw IOException(RIFE_FGS_TIMEOUT_ERROR)
                items.value[key]?.error?.let { throw IOException(it) }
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

    private suspend fun prepareSegment(
        entry: RifeEntry,
        source: SourceKey,
        preferSoftwareEncoder: Boolean,
    ): Boolean {
        val key = entry.key
        val folder = entry.folder
        folder.resolve("prepared.mp4.pending").delete()
        folder.resolve("prepared.mp4.merging").delete()
        if (usableSpaceFn(folder) < entry.requiredBytes(source.pixels) + RESERVE) {
            throw IOException("空间不足")
        }
        change(key) { it.copy(queued = false, recovering = false, computing = true, progress = it.progress ?: 0) }
        val divisor = if (maxOf(source.width, source.height) <= 1280) 3 else 4
        val shouldYield = entries.map { map ->
            val current = map[key]
            current?.paused == true || current?.preempted == true || current?.error != null
        }.distinctUntilChanged()
        var nextScan = 0L
        var bytes = folder.cacheBytes()
        val request = RifePrepareRequest(
            entry.original,
            entry.prepared,
            entry.model,
            divisor,
            entry.durationMs,
            preferSoftwareEncoder,
        )
        val runner = prepareFn ?: { req, paused, onProgress ->
            preparation.prepare(
                req.input,
                req.output,
                req.model,
                req.divisor,
                req.durationMs,
                paused,
                req.preferSoftwareEncoder,
                onProgress,
            )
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
        if (items.value[key]?.let { it.paused && it.error == null } == true) {
            items.first { it[key]?.let { e -> !e.paused || e.error != null } ?: true }
        }
        items.value[key]?.error?.let { throw IOException(it) }
    }

    companion object {
        private var instance: RifeTasks? = null

        @Synchronized
        fun get(context: Context): RifeTasks {
            val app = context.applicationContext
            return instance?.takeIf { it.app === app } ?: RifeTasks(
                app, app.videoDirectory().resolve("RIFE"),
                legacyRoot = app.cacheDir.resolve("rife"),
            ).also { instance = it }
        }
    }
}
