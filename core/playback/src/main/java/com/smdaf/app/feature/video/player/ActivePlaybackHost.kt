package com.smdaf.app.feature.video.player

import android.content.ComponentName
import android.content.Context
import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.smdaf.app.data.bilibili.PlaybackResolver
import com.smdaf.app.data.bilibili.PlaybackSource
import com.smdaf.app.data.bilibili.TtlLruCache
import com.smdaf.app.data.local.PlaybackProgressDao
import com.smdaf.app.data.local.PlaybackProgressEntity
import com.smdaf.app.domain.PlayerAspectMode
import com.smdaf.app.domain.PlayerEngineType
import com.smdaf.app.domain.PlaylistItem
import com.smdaf.app.domain.SmdafSettings
import com.smdaf.app.domain.VideoCodecPreference
import com.smdaf.app.domain.VideoDetail
import com.smdaf.app.feature.video.player.engine.EngineMediaMetadata
import com.smdaf.app.feature.video.player.engine.EnginePlaybackState
import com.smdaf.app.feature.video.player.engine.EngineTransitionReason
import com.smdaf.app.feature.video.player.engine.PlaybackEngine
import com.smdaf.app.feature.video.player.engine.STREAM_REFRESH_RETRY_BACKOFFS_MS
import com.smdaf.app.feature.video.player.engine.VideoAspectSessionState
import com.smdaf.app.feature.video.player.engine.computeProactiveRefreshDelayMs
import com.smdaf.app.feature.video.player.engine.media3.Media3PlaybackEngine
import com.smdaf.app.feature.video.player.engine.mpv.MpvPlaybackEngine
import com.smdaf.app.feature.video.player.engine.playOnSourceLoad
import com.smdaf.app.feature.video.player.engine.shouldReuseLoadedStream
import com.smdaf.app.feature.video.player.host.PlaybackPositions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 顶层常驻活跃视频快照：供底栏 MiniPlayer 与复用播放器共享元信息与播放进度。
 */
@Immutable
data class ActivePlaybackSnapshot(
    val bvid: String = "",
    val title: String = "",
    val creatorName: String = "",
    val creatorId: Long = 0L,
    val creatorAvatar: String = "",
    val coverUrl: String = "",
    val publishedAtEpochSeconds: Long = 0L,
    val viewCount: Long = 0L,
    val isPlaying: Boolean = false,
    val playWhenReady: Boolean = false,
    val playbackSuppressed: Boolean = false,
    val hasStartedPlayback: Boolean = false,
    val isMiniItem: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val error: String? = null,
) {
    val active: Boolean
        get() = bvid.isNotBlank()

    val canShowMini: Boolean
        get() = active && (isMiniItem || hasStartedPlayback)

    val showPause: Boolean
        get() = playWhenReady && !playbackSuppressed && error == null

    val progressFraction: Float
        get() = if (durationMs > 0L) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
}

/**
 * 应用级单一可复用播放宿主（标准 Jetpack Media3 原生多条目播放列表架构）：
 * - 懒创建并复用唯一 `PlaybackSession`（及其 Media3 `ExoPlayer`），将应用播放队列同步为原生多条目 `MediaSource`；
 * - 未播队列项通过 [DeferredBilibiliMediaSource] 惰性解析，播完前自动预缓冲，后台无缝切集且不进入 `STATE_ENDED`；
 * - 开启后台播放时以 `MediaController` 绑定 [PlaybackService]，由 Media3 原生接管前台服务保活与系统媒体弹窗上下集控制。
 */
@OptIn(UnstableApi::class)
class ActivePlaybackHost internal constructor(
    private val positions: PlaybackPositions,
    private val engineFactory: (PlayerEngineType) -> PlaybackEngine,
    private val connectService: () -> ListenableFuture<MediaController>,
    private val scope: CoroutineScope,
    private val loadMiniMedia: suspend (String, Boolean) -> Pair<VideoDetail, PlaybackSource>,
    private val onVideoEnded: (String) -> Unit,
    private val onVideoStarted: (ActivePlaybackSnapshot) -> Unit = {},
    private val onQueueItemTransition: (previousBvid: String, nextBvid: String, autoPlay: Boolean) -> Unit = { _, _, _ -> },
    private val shouldAutoPlayAutoTransition: (nextBvid: String) -> Boolean = { true },
) {
    constructor(
        context: Context,
        runtime: PlaybackRuntime,
        progressDao: PlaybackProgressDao,
        scope: CoroutineScope,
        loadMiniMedia: suspend (String, Boolean) -> Pair<VideoDetail, PlaybackSource>,
        onVideoEnded: (String) -> Unit,
        onVideoStarted: (ActivePlaybackSnapshot) -> Unit = {},
        onQueueItemTransition: (String, String, Boolean) -> Unit = { _, _, _ -> },
        shouldAutoPlayAutoTransition: (String) -> Boolean = { true },
    ) : this(
        positions = PlaybackPositions(scope, read = progressDao::get, write = progressDao::upsert),
        engineFactory = { type ->
            when (type) {
                PlayerEngineType.MEDIA3 -> Media3PlaybackEngine(context.applicationContext, runtime, scope)
                PlayerEngineType.LIBMPV -> MpvPlaybackEngine(context.applicationContext, runtime)
            }
        },
        connectService = {
            val app = context.applicationContext
            val token = SessionToken(app, ComponentName(app, PlaybackService::class.java))
            MediaController.Builder(app, token).buildAsync()
        },
        scope = scope,
        loadMiniMedia = loadMiniMedia,
        onVideoEnded = onVideoEnded,
        onVideoStarted = onVideoStarted,
        onQueueItemTransition = onQueueItemTransition,
        shouldAutoPlayAutoTransition = shouldAutoPlayAutoTransition,
    )

    private var engineInstance: PlaybackEngine? = null
    private var activeEngineVersion by mutableIntStateOf(0)
    private var activeSurfaceRenderEpoch by mutableIntStateOf(0)
    private var selectedEngineType: PlayerEngineType = PlayerEngineType.MEDIA3
    private var videoCodecPreference: VideoCodecPreference = VideoCodecPreference.AUTO
    private val mediaSessionListeners = LinkedHashSet<(Player) -> Unit>()
    private var loadedBvid by mutableStateOf("")
    private var loadedCid = 0L
    private var miniItem: PlaylistItem? by mutableStateOf(null)
    private var miniLoad: Job? = null
    private var streamRefreshJob: Job? = null
    private var refreshingBvid: String? = null
    private var proactiveRefreshJob: Job? = null
    private var loadedSource: PlaybackSource? = null
    private var loadedRevision: Int? = null
    private var latestQueueItems: List<PlaylistItem> = emptyList()
    private var pendingRouteSyncBvid: String? = null
    private var suppressQueueSync: Boolean = false
    private val resolvedCache = TtlLruCache<String, Pair<VideoDetail, PlaybackSource>>(MAX_RESOLVED_CACHE)
    private var sourceGeneration = 0L
    private val mutableSettings = MutableStateFlow<SmdafSettings?>(null)
    val appliedSettings = mutableSettings.asStateFlow()
    private var inBackground = false
    val isInBackground: Boolean
        get() = inBackground
    private var backgroundPlaybackEnabled: Boolean = false
    private var backgroundKeepVideoStreamEnabled: Boolean = false
    private var singleLoopEnabled: Boolean = false
    private var listLoopEnabled: Boolean = false
    private var playerVolume: Float = 1f
    private var mutedForTransition: Boolean = false
    private var volumeEqualizerEnabled: Boolean = true
    private var defaultPlaybackSpeed: Float = 1f
    private var aspectSession by mutableStateOf(VideoAspectSessionState())
    private var serviceConnection: ListenableFuture<MediaController>? = null

    private val mutableSnapshot = MutableStateFlow(ActivePlaybackSnapshot())
    val snapshot: StateFlow<ActivePlaybackSnapshot> = mutableSnapshot.asStateFlow()

    /** 当前处于活跃悬浮态的唯一 MiniPlayer 对应 bvid（严格保证同一时刻至多存在一个 MiniPlayer）。 */
    private val mutablePinnedMiniBvid = MutableStateFlow<String?>(null)
    val pinnedMiniBvid: StateFlow<String?> = mutablePinnedMiniBvid.asStateFlow()

    val engineVersion: Int
        get() = activeEngineVersion

    /** 底层视频表面完成新一帧渲染时自增，供根舞台在 TextureView/SurfaceView 交接期间精准移除桥接冻结帧。 */
    val surfaceRenderEpoch: Int
        get() = activeSurfaceRenderEpoch

    @Composable
    internal fun RenderPlayerSurface(
        modifier: Modifier,
        aspectMode: PlayerAspectMode,
        useTextureView: Boolean = false,
    ) {
        key(activeEngineVersion) {
            obtainEngine().RenderSurface(
                modifier = modifier,
                aspectMode = aspectMode,
                useTextureView = useTextureView,
            )
        }
    }

    fun captureCurrentFrame(bvid: String): ImageBitmap? =
        if (ownsSource(bvid)) engineInstance?.captureCurrentFrame() else null

    fun freezeAndStop(bvid: String): ImageBitmap? {
        if (!ownsSource(bvid)) return null
        pauseForCover()
        val frame = engineInstance?.captureCurrentFrame()
        stopAndClear()
        return frame
    }

    internal fun obtainEngine(): PlaybackEngine {
        engineInstance?.let { return it }
        return createEngine(selectedEngineType).also { created ->
            engineInstance = created
            activeEngineVersion += 1
            mediaSessionListeners.forEach { it(created.mediaSessionPlayer()) }
        }
    }

    private fun createEngine(type: PlayerEngineType): PlaybackEngine {
        val created = engineFactory(type)
        created.allowBackgroundPlayback = backgroundPlaybackEnabled
        created.backgroundKeepVideoStream = backgroundKeepVideoStreamEnabled
        created.setLoopMode(singleLoop = singleLoopEnabled, listLoop = listLoopEnabled)
        created.setPlayerVolume(if (mutedForTransition) 0f else playerVolume)
        created.setVolumeEqualizerEnabled(volumeEqualizerEnabled)
        created.setDefaultPlaybackSpeed(defaultPlaybackSpeed, applyImmediately = true)
        created.setVideoCodecPreference(videoCodecPreference)
        created.callbacks.onPlaybackStarted = { if (created === engineInstance) notifyPlaybackStarted() }
        created.callbacks.onPlaybackEnded = {
            if (created === engineInstance && loadedBvid.isNotEmpty()) onVideoEnded(loadedBvid)
        }
        created.callbacks.onMediaItemTransitioned = { id, reason ->
            if (created === engineInstance) handleMediaItemTransition(id, reason)
        }
        created.callbacks.onSavePositionRequested = { if (created === engineInstance) savePosition() }
        created.callbacks.onStateChanged = { state ->
            if (created === engineInstance && state == created.state.value) syncSnapshotFromEngineState(state)
        }
        created.callbacks.onExpiredUrlRefresh = { if (created === engineInstance) refreshActiveStream() }
        return created
    }

    internal fun mediaSessionPlayer(): Player = obtainEngine().mediaSessionPlayer()

    internal fun registerMediaSessionListener(listener: (Player) -> Unit) {
        mediaSessionListeners.add(listener)
    }

    internal fun unregisterMediaSessionListener(listener: (Player) -> Unit) {
        mediaSessionListeners.remove(listener)
    }

    fun applySettings(next: SmdafSettings) {
        val previous = mutableSettings.value
        setBackgroundPlayback(next.backgroundPlayback)
        setBackgroundKeepVideoStream(next.backgroundKeepVideoStream)
        setLoopMode(next.playerSingleLoop, next.playerListLoop)
        setPlayerVolume(next.playerVolume)
        setVolumeEqualizerEnabled(next.volumeEqualizerEnabled)
        setDefaultPlaybackSpeed(next.playerPlaybackSpeed)
        setDefaultAspectMode(next.playerAspectMode)
        setVideoCodecPreference(next.videoCodecPreference)
        setPlayerEngine(next.playerEngine)
        if (previous != null && (previous.preferOfficialUposCdn != next.preferOfficialUposCdn ||
                previous.enableWebPlayinfoFallback != next.enableWebPlayinfoFallback)
        ) {
            invalidateSources()
            val pending = miniItem
            if (pending != null && miniLoad?.isActive == true) {
                loadMiniItem(pending, refresh = true)
            } else if (loadedBvid.isNotEmpty()) {
                syncQueueToEngine()
                refreshActiveStream(forSettings = true)
            }
        }
        mutableSettings.value = next
    }

    private fun invalidateSources() {
        sourceGeneration++
        cancelStreamRefreshJobs()
        resolvedCache.clear()
        engineInstance?.invalidateSourceCache()
    }

    private fun cacheResolved(detail: VideoDetail, source: PlaybackSource) {
        resolvedCache.putUntil(detail.bvid, detail to source, PlaybackResolver.computeExpiryMs(source, System.currentTimeMillis()))
    }

    fun setDefaultAspectMode(mode: PlayerAspectMode) {
        aspectSession = aspectSession.withDefault(mode)
    }

    fun selectVideoAspectMode(bvid: String, mode: PlayerAspectMode) {
        val targetBvid = bvid.trim().ifBlank { loadedBvid.ifBlank { mutableSnapshot.value.bvid } }
        aspectSession = aspectSession.withOverride(targetBvid, mode)
    }

    fun aspectModeFor(bvid: String): PlayerAspectMode =
        aspectSession.resolve(bvid.trim().ifBlank { loadedBvid.ifBlank { mutableSnapshot.value.bvid } })

    fun setVideoCodecPreference(preference: VideoCodecPreference) {
        if (videoCodecPreference == preference) return
        videoCodecPreference = preference
        engineInstance?.setVideoCodecPreference(preference)
    }

    /** 切换播放内核（默认 Media3 / 进阶 libmpv）：释放旧内核并保留当前视频进度无感迁移至新内核。 */
    fun setPlayerEngine(engineType: PlayerEngineType) {
        if (selectedEngineType == engineType) return
        selectedEngineType = engineType
        val previous = engineInstance ?: return
        val currentBvid = loadedBvid
        val currentCid = loadedCid
        val currentSource = currentSourceFor(currentBvid)
        val prevState = previous.refreshPositionSnapshot()
        val savedPosition = prevState.positionMs.coerceAtLeast(0L)
        val shouldResume = prevState.playWhenReady && !prevState.isEnded && (!inBackground || backgroundPlaybackEnabled)
        if (currentBvid.isNotEmpty()) {
            savePosition()
        }
        previous.callbacks.onExpiredUrlRefresh = null
        engineInstance = null

        val next = obtainEngine()
        previous.release()
        if (currentBvid.isNotEmpty() && currentSource != null) {
            loadedBvid = currentBvid
            loadedCid = currentCid
            loadedSource = currentSource
            val meta = mutableSnapshot.value.takeIf { it.bvid == currentBvid }?.toEngineMetadata()
                ?: EngineMediaMetadata.EMPTY
            next.open(
                source = currentSource,
                startPositionMs = savedPosition,
                autoPlay = shouldResume,
                metadata = meta,
                resetForNewVideo = false,
                mediaId = currentBvid,
            )
            if (inBackground) next.background()
            syncQueueToEngine()
            syncProgressFromPlayer()
        } else if (currentBvid.isNotEmpty() && miniLoad?.isActive != true) {
            latestQueueItems.firstOrNull { it.bvid == currentBvid }?.let { item ->
                miniItem = item
                mutableSnapshot.update { it.copy(isMiniItem = true) }
                loadMiniItem(item, refresh = false)
            }
        }
    }

    fun replayCurrent(bvid: String): Boolean {
        if (!ownsSource(bvid)) return false
        val engine = engineInstance ?: return false
        engine.seekTo(0L)
        engine.play()
        syncProgressFromPlayer()
        return true
    }

    fun setLoopMode(singleLoop: Boolean, listLoop: Boolean) {
        singleLoopEnabled = singleLoop
        listLoopEnabled = listLoop
        engineInstance?.setLoopMode(singleLoop = singleLoop, listLoop = listLoop)
    }

    /** 将最新播放队列同步至当前活跃内核，使系统媒体弹窗、锁屏与后台自动续播顺畅衔接。 */
    fun syncPlaybackQueue(items: List<PlaylistItem>) {
        latestQueueItems = items
        if (suppressQueueSync) return
        syncQueueToEngine()
    }

    /** 显式导航到新视频或手动点选队列项时清除系统切集待同步标记，允许新页面按常规接管播放器。 */
    fun clearPendingRouteSync() {
        pendingRouteSyncBvid = null
    }

    fun hasPendingRouteSyncFor(bvid: String): Boolean =
        bvid.isNotBlank() && pendingRouteSyncBvid == bvid

    private fun syncQueueToEngine() {
        val engine = engineInstance ?: return
        if (loadedBvid.isBlank()) return
        val generation = sourceGeneration
        engine.syncQueue(
            items = latestQueueItems,
            resolveMedia = { bvid -> loadMiniMedia(bvid, false) },
            onDeferredResolved = { id, detail, source ->
                if (engine === engineInstance && generation == sourceGeneration) handleDeferredResolved(id, detail, source)
            },
        )
    }

    private fun handleDeferredResolved(
        bvid: String,
        detail: VideoDetail,
        source: PlaybackSource,
    ) {
        cacheResolved(detail, source)
        if (loadedBvid != bvid) return
        loadedCid = detail.cid
        loadedSource = source
        loadedRevision = 1
        engineInstance?.attachResolvedSource(bvid, source)
        scheduleProactiveRefresh(bvid, source)
        mutableSnapshot.update { current ->
            val base = if (current.bvid == bvid) current else ActivePlaybackSnapshot(bvid = bvid)
            base.copy(
                title = detail.title.ifBlank { base.title },
                creatorName = detail.creatorName.ifBlank { base.creatorName },
                creatorId = detail.creatorId.takeIf { it > 0L } ?: base.creatorId,
                creatorAvatar = detail.creatorAvatar.ifBlank { base.creatorAvatar },
                coverUrl = detail.coverUrl.ifBlank { base.coverUrl },
                viewCount = detail.stat.view.takeIf { it > 0L } ?: base.viewCount,
                publishedAtEpochSeconds = detail.publishedAtEpochSeconds.takeIf { it > 0L }
                    ?: base.publishedAtEpochSeconds,
                error = null,
            )
        }
        syncProgressFromPlayer()
    }

    private fun handleMediaItemTransition(nextBvid: String, reason: EngineTransitionReason) {
        if (nextBvid.isBlank()) return
        val previousBvid = loadedBvid
        if (previousBvid.isNotEmpty() && previousBvid != nextBvid) {
            if (reason == EngineTransitionReason.AUTO) {
                saveEndedPosition(previousBvid, loadedCid)
            } else {
                val prevSnap = mutableSnapshot.value.takeIf { it.bvid == previousBvid }
                saveSnapshotPosition(
                    bvid = previousBvid,
                    cid = loadedCid,
                    positionMs = prevSnap?.positionMs ?: 0L,
                    durationMs = prevSnap?.durationMs ?: 0L,
                )
            }
        }
        leaveMiniQueue()
        cancelStreamRefreshJobs()
        val resolved = resolvedCache.get(nextBvid)
        loadedBvid = nextBvid
        loadedCid = resolved?.first?.cid ?: 0L
        loadedSource = resolved?.second
        loadedRevision = 1
        aspectSession = aspectSession.clearIfNotMatching(nextBvid)
        pendingRouteSyncBvid = if (mutablePinnedMiniBvid.value == null) nextBvid else null
        if (resolved != null) {
            engineInstance?.attachResolvedSource(nextBvid, resolved.second)
        }
        val queueItem = latestQueueItems.firstOrNull { it.bvid == nextBvid }
        val shouldPlay = when {
            inBackground -> backgroundPlaybackEnabled
            reason == EngineTransitionReason.AUTO -> shouldAutoPlayAutoTransition(nextBvid)
            else -> true
        }
        val engineState = engineInstance?.takeIf { it.currentMediaId == nextBvid }?.state?.value
        if (!shouldPlay) {
            engineInstance?.pauseAwaitingManualStart()
        }
        if (mutablePinnedMiniBvid.value != null) {
            mutablePinnedMiniBvid.value = nextBvid
        }
        val detail = resolved?.first
        mutableSnapshot.value = ActivePlaybackSnapshot(
            bvid = nextBvid,
            title = detail?.title ?: queueItem?.title.orEmpty(),
            creatorName = detail?.creatorName ?: queueItem?.creatorName.orEmpty(),
            creatorId = detail?.creatorId ?: queueItem?.creatorId ?: 0L,
            creatorAvatar = detail?.creatorAvatar.orEmpty(),
            coverUrl = detail?.coverUrl ?: queueItem?.coverUrl.orEmpty(),
            publishedAtEpochSeconds = detail?.publishedAtEpochSeconds ?: queueItem?.publishedAtEpochSeconds ?: 0L,
            viewCount = detail?.stat?.view ?: 0L,
            isPlaying = engineState?.isPlaying == true,
            playWhenReady = shouldPlay && (engineState?.playWhenReady ?: true),
            positionMs = engineState?.positionMs?.coerceAtLeast(0L) ?: 0L,
            durationMs = engineState?.durationMs?.coerceAtLeast(0L) ?: 0L,
            error = null,
        )
        val activeEngine = engineInstance
        if (activeEngine != null && !activeEngine.canReuseDeferredItem(nextBvid)) {
            if (resolved != null) {
                val nextMeta = mutableSnapshot.value.toEngineMetadata()
                activeEngine.open(
                    source = resolved.second,
                    startPositionMs = 0L,
                    autoPlay = shouldPlay,
                    metadata = nextMeta,
                    resetForNewVideo = true,
                    mediaId = nextBvid,
                )
            } else if (queueItem != null) {
                miniItem = queueItem
                mutableSnapshot.update { it.copy(isMiniItem = true, playWhenReady = shouldPlay) }
                loadMiniItem(queueItem, refresh = false)
            }
        }
        if (resolved != null) {
            scheduleProactiveRefresh(nextBvid, resolved.second)
        }
        engineInstance?.let(::applyAudioPreferences)
        syncProgressFromPlayer()
        suppressQueueSync = true
        try {
            onQueueItemTransition(previousBvid, nextBvid, shouldPlay)
        } finally {
            suppressQueueSync = false
        }
        syncQueueToEngine()
    }

    private fun notifyPlaybackStarted() {
        val bvid = loadedBvid
        if (bvid.isEmpty()) return
        val snap = mutableSnapshot.value.takeIf { it.bvid == bvid }
            ?: ActivePlaybackSnapshot(bvid = bvid)
        onVideoStarted(snap)
        syncQueueToEngine()
    }

    internal fun engineOrNull(): PlaybackEngine? = engineInstance

    fun setPlayerVolume(volume: Float) {
        playerVolume = volume.coerceIn(0f, 1f)
        if (!mutedForTransition) {
            engineInstance?.setPlayerVolume(playerVolume)
        }
    }

    /** 新视频或队列新条目接管时重新下发全局音量与均衡设置，保证设置穿透到每一集。 */
    private fun applyAudioPreferences(engine: PlaybackEngine) {
        engine.setPlayerVolume(if (mutedForTransition) 0f else playerVolume)
        engine.setVolumeEqualizerEnabled(volumeEqualizerEnabled)
    }

    /** 跳转新视频展开期间先静音旧视频，保留画面持续播放直到新画布完全覆盖。 */
    fun muteForTransition() {
        mutedForTransition = true
        engineInstance?.setPlayerVolume(0f)
    }

    fun restoreTransitionMute() {
        if (!mutedForTransition) return
        mutedForTransition = false
        engineInstance?.setPlayerVolume(playerVolume)
    }

    /** 新画布覆盖到位后先在静音态停掉旧视频再恢复音量，避免尾音泄漏。 */
    fun finishTransitionHandoff(nextBvid: String) {
        val clean = nextBvid.trim()
        if (loadedBvid.isNotEmpty() && loadedBvid != clean) {
            clearLoadedSource()
        }
        restoreTransitionMute()
    }

    fun setVolumeEqualizerEnabled(enabled: Boolean) {
        volumeEqualizerEnabled = enabled
        engineInstance?.setVolumeEqualizerEnabled(enabled)
    }

    fun setDefaultPlaybackSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.25f, 3f)
        if (defaultPlaybackSpeed == clamped) return
        defaultPlaybackSpeed = clamped
        engineInstance?.setDefaultPlaybackSpeed(clamped, applyImmediately = true)
    }

    fun pinMiniPlayer(bvid: String): Boolean {
        val clean = bvid.trim()
        if (clean.isEmpty() || !canShowMini(clean)) return false
        val current = mutablePinnedMiniBvid.value
        if (current != null && current != clean) return false
        mutablePinnedMiniBvid.value = clean
        return true
    }

    fun unpinMiniPlayer() {
        mutablePinnedMiniBvid.value = null
    }

    fun dismissMiniPlayer() {
        mutablePinnedMiniBvid.value = null
        stopAndClear()
    }

    /**
     * 开启后台播放时以 `MediaController` 绑定 [PlaybackService]（须在前台调用），
     * 播放期间由 Media3 提升为前台服务保活；关闭时解绑，回到「退后台即暂停」。
     */
    fun setBackgroundPlayback(enabled: Boolean) {
        if (backgroundPlaybackEnabled == enabled) return
        backgroundPlaybackEnabled = enabled
        engineInstance?.allowBackgroundPlayback = enabled
        if (!enabled) {
            if (inBackground) engineInstance?.background()
            releaseServiceConnection()
        } else if (engineInstance != null) {
            ensureServiceConnected()
        }
    }

    /** 后台播放期间是否维持轻量视频流（默认关闭 = 仅音频；开启后回到前台零加载无缝衔接画面）。 */
    fun setBackgroundKeepVideoStream(enabled: Boolean) {
        if (backgroundKeepVideoStreamEnabled == enabled) return
        backgroundKeepVideoStreamEnabled = enabled
        engineInstance?.backgroundKeepVideoStream = enabled
        if (inBackground && backgroundPlaybackEnabled) {
            engineInstance?.background()
        }
    }

    private fun ensureServiceConnected() {
        val existing = serviceConnection
        if (existing != null) {
            if (!existing.isDone) return
            val stillConnected = runCatching {
                !existing.isCancelled && existing.get().isConnected
            }.getOrDefault(false)
            if (stillConnected) return
            releaseServiceConnection()
        }
        serviceConnection = connectService()
    }

    private fun releaseServiceConnection() {
        serviceConnection?.let(MediaController::releaseFuture)
        serviceConnection = null
    }

    fun updateMetadata(
        bvid: String,
        title: String = "",
        creatorName: String = "",
        creatorId: Long = 0L,
        creatorAvatar: String = "",
        coverUrl: String = "",
        publishedAtEpochSeconds: Long = 0L,
        viewCount: Long = 0L,
    ) {
        val cleanBvid = bvid.trim()
        if (cleanBvid.isBlank()) return
        val pendingSync = pendingRouteSyncBvid
        if (pendingSync != null) {
            if (cleanBvid == pendingSync) {
                pendingRouteSyncBvid = null
            } else {
                // 系统或全屏播放层刚切至新集且详情页路由尚未追齐，忽略旧详情页的延迟元信息回调，防止误清空活跃播放器
                return
            }
        }
        leaveMiniQueue()
        aspectSession = aspectSession.clearIfNotMatching(cleanBvid)
        if (loadedBvid.isNotEmpty() && loadedBvid != cleanBvid) clearLoadedSource()
        mutableSnapshot.update { previous ->
            val current = if (previous.bvid == cleanBvid) previous else ActivePlaybackSnapshot()
            current.copy(
                bvid = cleanBvid,
                isMiniItem = false,
                error = null,
                title = title.ifBlank { current.title },
                creatorName = creatorName.ifBlank { current.creatorName },
                creatorId = creatorId.takeIf { it > 0L } ?: current.creatorId,
                creatorAvatar = creatorAvatar.ifBlank { current.creatorAvatar },
                coverUrl = coverUrl.ifBlank { current.coverUrl },
                publishedAtEpochSeconds = publishedAtEpochSeconds.takeIf { it > 0L }
                    ?: current.publishedAtEpochSeconds,
                viewCount = viewCount.takeIf { it > 0L } ?: current.viewCount,
            )
        }
        val latest = mutableSnapshot.value
        if (loadedBvid == cleanBvid && latest.bvid == cleanBvid) {
            engineInstance?.updateMediaMetadata(latest.toEngineMetadata(), mediaId = cleanBvid)
        }
    }

    internal suspend fun resumePosition(bvid: String, cid: Long): Long {
        if (ownsSource(bvid) && (loadedCid == cid || loadedCid == 0L)) {
            return obtainEngine().refreshPositionSnapshot().positionMs
        }
        return positions.resume(bvid, cid)
    }

    internal fun ensureSourceLoaded(
        bvid: String,
        cid: Long,
        resumePositionMs: Long,
        source: PlaybackSource,
        revision: Int,
        autoPlay: Boolean,
        reloadForSettings: Boolean = false,
    ) {
        val pendingSync = pendingRouteSyncBvid
        if (pendingSync != null && bvid != pendingSync) {
            return
        }
        val engine = obtainEngine()
        if (backgroundPlaybackEnabled) {
            ensureServiceConnected()
        }
        val currentMeta = mutableSnapshot.value.takeIf { it.bvid == bvid }?.toEngineMetadata()
            ?: EngineMediaMetadata.EMPTY
        val canStartNow = !inBackground || backgroundPlaybackEnabled
        // 若该视频已由 Media3 原生队列切入且 DeferredBilibiliMediaSource 正在播/缓冲，零中断直接承接
        val activeDeferredSameVideo = loadedBvid == bvid &&
            loadedCid == 0L &&
            engine.canReuseDeferredItem(bvid) &&
            revision <= 1
        if (activeDeferredSameVideo && !reloadForSettings) {
            loadedCid = cid
            loadedSource = source
            loadedRevision = revision
            if (pendingRouteSyncBvid == bvid) pendingRouteSyncBvid = null
            engine.attachResolvedSource(bvid, source)
            engine.updateMediaMetadata(currentMeta, mediaId = bvid)
            if (autoPlay && canStartNow && !hasStartedVideo(bvid) && !engine.state.value.playWhenReady) {
                engine.play()
            }
            scheduleProactiveRefresh(bvid, source)
            syncQueueToEngine()
            syncProgressFromPlayer()
            return
        }
        val sameVideo = loadedBvid == bvid && loadedCid == cid
        val currentState = engine.state.value
        val reuseStream = shouldReuseLoadedStream(
            sameVideo = sameVideo,
            hasCurrentSource = engine.currentSource != null,
            hasFailure = currentState.failure != null,
            revision = revision,
            loadedRevision = loadedRevision,
        )
        if (reuseStream && !reloadForSettings) {
            loadedRevision = revision
            engine.updateMediaMetadata(currentMeta, mediaId = bvid)
            if (autoPlay && canStartNow && !hasStartedVideo(bvid)) {
                engine.play()
            }
            if (proactiveRefreshJob?.isActive != true) {
                scheduleProactiveRefresh(bvid, loadedSource ?: source)
            }
            syncQueueToEngine()
            syncProgressFromPlayer()
            return
        }
        val position = if (sameVideo) {
            val livePos = engine.refreshPositionSnapshot().positionMs
            if (reloadForSettings || livePos > 0L) livePos else resumePositionMs
        } else {
            prepareForSourceSwitch(bvid)
            resumePositionMs
        }
        val isRefreshRecovery = sameVideo && (currentState.failure != null || (revision > 1 && revision != loadedRevision))
        loadedBvid = bvid
        loadedCid = cid
        loadedSource = source
        loadedRevision = revision
        val shouldPlay = if (reloadForSettings) {
            currentState.playWhenReady && !currentState.isEnded && canStartNow
        } else if (isRefreshRecovery) {
            (autoPlay || currentState.playWhenReady) && canStartNow
        } else {
            playOnSourceLoad(sameVideo, currentState.playWhenReady, autoPlay) && canStartNow
        }
        applyAudioPreferences(engine)
        engine.open(
            source = source,
            startPositionMs = position,
            autoPlay = shouldPlay,
            metadata = currentMeta,
            resetForNewVideo = !sameVideo,
            mediaId = bvid,
        )
        if (inBackground && (!sameVideo || backgroundPlaybackEnabled)) engine.background()
        scheduleProactiveRefresh(bvid, source)
        syncQueueToEngine()
        syncProgressFromPlayer()
    }

    fun ownsSource(bvid: String) = bvid.isNotEmpty() && loadedBvid == bvid && engineInstance?.currentMediaId == bvid

    internal fun currentSourceFor(bvid: String): PlaybackSource? =
        if (ownsSource(bvid)) loadedSource ?: engineInstance?.currentSource else null

    fun hasStartedVideo(bvid: String): Boolean =
        ownsSource(bvid) && snapshot.value.let { it.bvid == bvid && it.hasStartedPlayback }

    fun canShowMini(bvid: String) =
        snapshot.value.let { it.bvid == bvid && it.canShowMini }

    fun isAtEnd(bvid: String) =
        ownsSource(bvid) && engineInstance?.state?.value?.isEnded == true

    fun isActivelyPlaying(bvid: String): Boolean {
        if (!ownsSource(bvid)) return false
        return engineInstance?.state?.value?.isActivelyPlaying == true
    }

    fun openMiniItem(item: PlaylistItem, autoPlay: Boolean) {
        leaveMiniQueue()
        cancelStreamRefreshJobs()
        if (loadedBvid.isNotEmpty() && loadedBvid != item.bvid) {
            savePosition()
        }
        miniItem = item
        if (mutablePinnedMiniBvid.value != null) {
            mutablePinnedMiniBvid.value = item.bvid
        }
        mutableSnapshot.value = ActivePlaybackSnapshot(
            bvid = item.bvid, title = item.title, creatorName = item.creatorName, creatorId = item.creatorId,
            isMiniItem = true,
            publishedAtEpochSeconds = item.publishedAtEpochSeconds, coverUrl = item.coverUrl,
            playWhenReady = autoPlay,
        )
        loadMiniItem(item, refresh = false)
    }

    /**
     * 播放层原生切集（供全屏独立播放层直接切视频，零路由/详情页重建与零 SurfaceView 销毁）：
     * - Media3 队列已含目标条目时直接 `seekToDefaultPosition` 零重建跳转（复用预缓冲流）；
     * - libmpv 或队列未命中时直接走后台异步解析与原地切源，同时标记 `pendingRouteSyncBvid` 供退全屏时一次追齐路由。
     */
    fun switchToQueueItem(item: PlaylistItem, autoPlay: Boolean = true) {
        val targetBvid = item.bvid.trim()
        if (targetBvid.isBlank()) return
        if (ownsSource(targetBvid) &&
            mutableSnapshot.value.error == null &&
            engineInstance?.state?.value?.failure == null
        ) {
            if (autoPlay) {
                val engine = obtainEngine()
                if (engine.state.value.isEnded) engine.seekTo(0L)
                engine.play()
                syncProgressFromPlayer()
            }
            return
        }
        val engine = engineInstance
        if (engine != null && engine.seekToQueueItem(targetBvid, autoPlay = autoPlay)) {
            if (mutablePinnedMiniBvid.value == null) {
                pendingRouteSyncBvid = targetBvid
            }
            return
        }
        leaveMiniQueue()
        cancelStreamRefreshJobs()
        if (loadedBvid.isNotEmpty() && loadedBvid != targetBvid) {
            savePosition()
        }
        if (mutablePinnedMiniBvid.value == null) {
            pendingRouteSyncBvid = targetBvid
        }
        miniItem = item
        mutableSnapshot.value = ActivePlaybackSnapshot(
            bvid = targetBvid,
            isMiniItem = true,
            title = item.title,
            creatorName = item.creatorName,
            creatorId = item.creatorId,
            coverUrl = item.coverUrl,
            publishedAtEpochSeconds = item.publishedAtEpochSeconds,
            playWhenReady = autoPlay,
            error = null,
        )
        loadMiniItem(item, refresh = false)
    }

    /** 全屏态未起播封面点按播放，或恢复当前活跃视频。 */
    fun startOrLoadCurrent(fallbackItem: PlaylistItem? = null) {
        val snap = mutableSnapshot.value
        val targetBvid = snap.bvid.ifBlank { fallbackItem?.bvid.orEmpty() }.trim()
        if (targetBvid.isBlank()) return
        if (ownsSource(targetBvid)) {
            val engine = obtainEngine()
            if (engine.state.value.isEnded) engine.seekTo(0L)
            engine.play()
            syncProgressFromPlayer()
            return
        }
        val target = latestQueueItems.firstOrNull { it.bvid == targetBvid }
            ?: fallbackItem?.takeIf { it.bvid == targetBvid }
            ?: PlaylistItem(
                bvid = targetBvid,
                title = snap.title,
                creatorName = snap.creatorName,
                creatorId = snap.creatorId,
                coverUrl = snap.coverUrl,
                publishedAtEpochSeconds = snap.publishedAtEpochSeconds,
            )
        switchToQueueItem(target, autoPlay = true)
    }

    /** 全屏态出错时强制刷新拉流重试当前视频。 */
    fun retryActiveVideo(fallbackItem: PlaylistItem? = null) {
        val snap = mutableSnapshot.value
        val targetBvid = snap.bvid.ifBlank { fallbackItem?.bvid.orEmpty() }.trim()
        if (targetBvid.isBlank()) return
        val target = latestQueueItems.firstOrNull { it.bvid == targetBvid }
            ?: fallbackItem?.takeIf { it.bvid == targetBvid }
            ?: PlaylistItem(
                bvid = targetBvid,
                title = snap.title,
                creatorName = snap.creatorName,
                creatorId = snap.creatorId,
                coverUrl = snap.coverUrl,
                publishedAtEpochSeconds = snap.publishedAtEpochSeconds,
            )
        leaveMiniQueue()
        miniItem = target
        mutableSnapshot.update { it.copy(bvid = targetBvid, playWhenReady = true, error = null) }
        loadMiniItem(target, refresh = true)
    }

    private fun loadMiniItem(item: PlaylistItem, refresh: Boolean) {
        miniLoad?.cancel()
        miniLoad = scope.launch {
            try {
                val (detail, source) = loadMiniMedia(item.bvid, refresh)
                val position = resumePosition(detail.bvid, detail.cid)
                ensureActive()
                mutableSnapshot.update {
                    it.copy(
                        title = detail.title,
                        creatorName = detail.creatorName,
                        creatorId = detail.creatorId,
                        creatorAvatar = detail.creatorAvatar,
                        coverUrl = detail.coverUrl,
                        viewCount = detail.stat.view,
                        publishedAtEpochSeconds = detail.publishedAtEpochSeconds,
                        error = null,
                    )
                }
                ensureSourceLoaded(
                    bvid = detail.bvid,
                    cid = detail.cid,
                    resumePositionMs = position,
                    source = source,
                    revision = if (refresh) (loadedRevision ?: 1) + 1 else 1,
                    autoPlay = snapshot.value.playWhenReady,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                mutableSnapshot.update { it.copy(playWhenReady = false, error = error.message ?: "下一集加载失败") }
            }
        }
    }

    private fun leaveMiniQueue() {
        if (miniItem == null) return
        miniLoad?.cancel()
        miniLoad = null
        miniItem = null
        loadedRevision = null
    }

    /**
     * 应用级流刷新（脱离 Activity / Compose 生命周期）：
     * 后台期间 `VideoScreen` 的 `collectAsStateWithLifecycle` 与 Compose 重组处于暂停态，
     * 由宿主直接拉取最新签名流并原位续播，防止后台播放因 URL 过期或切网断流而卡死。
     */
    private fun refreshActiveStream(forSettings: Boolean = false) {
        val targetBvid = loadedBvid.takeIf { it.isNotBlank() }
            ?: mutableSnapshot.value.bvid.trim()
        if (targetBvid.isBlank()) return
        if (streamRefreshJob?.isActive == true && refreshingBvid == targetBvid) return

        val savedPositionMs = maxOf(
            engineInstance?.refreshPositionSnapshot()?.positionMs ?: 0L,
            mutableSnapshot.value.positionMs,
        )
        val engineState = engineInstance?.state?.value
        val shouldResume = (!inBackground || backgroundPlaybackEnabled) && (
            engineState?.let { it.playWhenReady || it.isPlaying || it.failure != null }
                ?: mutableSnapshot.value.playWhenReady
            )

        streamRefreshJob?.cancel()
        refreshingBvid = targetBvid
        streamRefreshJob = scope.launch {
            var lastError: Exception? = null
            val maxAttempts = 1 + STREAM_REFRESH_RETRY_BACKOFFS_MS.size
            try {
                for (attempt in 0 until maxAttempts) {
                    if (attempt > 0) {
                        delay(STREAM_REFRESH_RETRY_BACKOFFS_MS[attempt - 1])
                    }
                    if (loadedBvid.isNotEmpty() && loadedBvid != targetBvid) return@launch
                    if (!forSettings && inBackground && !backgroundPlaybackEnabled) return@launch
                    try {
                        val (detail, source) = loadMiniMedia(targetBvid, true)
                        ensureActive()
                        if (loadedBvid.isNotEmpty() && loadedBvid != targetBvid) return@launch
                        cacheResolved(detail, source)
                        mutableSnapshot.update { current ->
                            if (current.bvid != targetBvid) current else current.copy(
                                title = detail.title.ifBlank { current.title },
                                creatorName = detail.creatorName.ifBlank { current.creatorName },
                                creatorId = detail.creatorId.takeIf { it > 0L } ?: current.creatorId,
                                creatorAvatar = detail.creatorAvatar.ifBlank { current.creatorAvatar },
                                coverUrl = detail.coverUrl.ifBlank { current.coverUrl },
                                viewCount = detail.stat.view.takeIf { it > 0L } ?: current.viewCount,
                                publishedAtEpochSeconds = detail.publishedAtEpochSeconds.takeIf { it > 0L }
                                    ?: current.publishedAtEpochSeconds,
                                error = null,
                            )
                        }
                        val resumePos = maxOf(
                            engineInstance?.refreshPositionSnapshot()?.positionMs ?: 0L,
                            savedPositionMs,
                        )
                        ensureSourceLoaded(
                            bvid = detail.bvid,
                            cid = detail.cid,
                            resumePositionMs = resumePos,
                            source = source,
                            revision = if (forSettings) loadedRevision ?: 1 else (loadedRevision ?: 1) + 1,
                            autoPlay = shouldResume,
                            reloadForSettings = forSettings,
                        )
                        return@launch
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        lastError = error
                    }
                }
                if (loadedBvid == targetBvid) {
                    mutableSnapshot.update { current ->
                        if (current.bvid != targetBvid) current else current.copy(
                            error = lastError?.message ?: current.error ?: "播放地址刷新失败，请重试",
                        )
                    }
                }
            } finally {
                if (refreshingBvid == targetBvid) {
                    refreshingBvid = null
                }
            }
        }
    }

    /**
     * 在流 URL 签名到期前提前静默续期：
     * - 优先走 `engine.refreshStreamUrlsInPlace` 零中断原位热替换签名 URL（不重建 MediaSource、不中断音频/视频缓冲），
     *   并立即串联调度下一周期续期，保障后台/熄屏下长时间持续稳定拉流；
     * - 若当前内核不支持原位热替换（如 libmpv）或轨道结构变化，再兜底走 `refreshActiveStream`。
     */
    private fun scheduleProactiveRefresh(bvid: String, source: PlaybackSource) {
        proactiveRefreshJob?.cancel()
        proactiveRefreshJob = null
        if (bvid.isBlank()) return
        val delayMs = computeProactiveRefreshDelayMs(source, System.currentTimeMillis()) ?: return
        proactiveRefreshJob = scope.launch {
            delay(delayMs)
            if (loadedBvid != bvid) return@launch
            val engine = engineInstance ?: return@launch
            val state = engine.state.value
            val active = !state.isEnded && (state.isPlaying || state.playWhenReady)
            if (!active || (inBackground && !backgroundPlaybackEnabled)) return@launch

            try {
                val (detail, freshSource) = loadMiniMedia(bvid, true)
                ensureActive()
                if (loadedBvid != bvid || engine !== engineInstance) return@launch
                cacheResolved(detail, freshSource)
                if (engine.refreshStreamUrlsInPlace(bvid, freshSource)) {
                    loadedSource = freshSource
                    scheduleProactiveRefresh(bvid, freshSource)
                    return@launch
                }
                val resumePos = maxOf(
                    engine.refreshPositionSnapshot().positionMs,
                    mutableSnapshot.value.positionMs,
                )
                ensureSourceLoaded(
                    bvid = detail.bvid,
                    cid = detail.cid,
                    resumePositionMs = resumePos,
                    source = freshSource,
                    revision = (loadedRevision ?: 1) + 1,
                    autoPlay = engine.state.value.playWhenReady && !engine.state.value.isEnded,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // 静默续期失败不打断当前仍在播放的缓冲，交由下一次错误兜底恢复
            }
        }
    }

    private fun cancelStreamRefreshJobs() {
        streamRefreshJob?.cancel()
        streamRefreshJob = null
        refreshingBvid = null
        proactiveRefreshJob?.cancel()
        proactiveRefreshJob = null
    }

    fun togglePlayPause() {
        val item = miniItem
        if (item != null && (snapshot.value.error != null || (ownsSource(item.bvid) && engineInstance?.state?.value?.failure != null))) {
            mutableSnapshot.update { it.copy(playWhenReady = true, error = null) }
            loadMiniItem(item, refresh = true)
            return
        }
        if (item != null && !ownsSource(item.bvid)) {
            mutableSnapshot.update { it.copy(playWhenReady = !it.playWhenReady) }
            return
        }
        val engine = engineInstance ?: return
        val current = snapshot.value
        if (!ownsSource(current.bvid)) return
        if (engine.state.value.failure != null) {
            retryActiveVideo()
        } else if (engine.state.value.isEnded) {
            engine.seekTo(0L)
            engine.play()
        } else if (current.showPause) {
            engine.pause()
        } else {
            engine.play()
        }
        syncProgressFromPlayer()
    }

    fun syncProgressFromPlayer() {
        val engine = engineInstance ?: return
        syncSnapshotFromEngineState(engine.state.value)
    }

    private fun syncSnapshotFromEngineState(engineState: EnginePlaybackState) {
        if (engineInstance?.currentMediaId != loadedBvid) return
        if (activeSurfaceRenderEpoch != engineState.surfaceRenderEpoch) {
            activeSurfaceRenderEpoch = engineState.surfaceRenderEpoch
        }
        mutableSnapshot.update { current ->
            if (!ownsSource(current.bvid)) {
                current
            } else {
                current.copy(
                    isPlaying = engineState.isPlaying,
                    playWhenReady = engineState.playWhenReady && !engineState.isEnded,
                    playbackSuppressed = engineState.playbackSuppressed,
                    hasStartedPlayback = current.hasStartedPlayback || engineState.hasStartedPlayback,
                    positionMs = engineState.positionMs.coerceAtLeast(0L),
                    durationMs = engineState.durationMs.coerceAtLeast(0L),
                    error = engineState.failure ?: current.error?.takeUnless { engineState.isPlaying },
                )
            }
        }
    }

    fun background() {
        inBackground = true
        savePosition()
        if (backgroundPlaybackEnabled && loadedBvid.isNotEmpty()) {
            ensureServiceConnected()
        }
        engineInstance?.background()
        syncProgressFromPlayer()
    }

    fun foreground() {
        inBackground = false
        engineInstance?.foreground()
        syncProgressFromPlayer()
    }

    fun pauseForCover() {
        if (miniItem != null) mutableSnapshot.update { it.copy(playWhenReady = false) }
        engineInstance?.pauseForCover()
        syncProgressFromPlayer()
    }

    private fun saveEndedPosition(bvid: String, cid: Long) {
        if (bvid.isEmpty() || cid <= 0L) return
        positions.save(
            PlaybackProgressEntity(
                bvid = bvid,
                cid = cid,
                positionMs = 0L,
                durationMs = 0L,
                updatedAtEpochMillis = System.currentTimeMillis(),
            ),
        )
    }

    private fun saveSnapshotPosition(bvid: String, cid: Long, positionMs: Long, durationMs: Long) {
        if (bvid.isEmpty() || cid <= 0L) return
        positions.save(
            PlaybackProgressEntity(
                bvid = bvid,
                cid = cid,
                positionMs = positionMs.coerceAtLeast(0L),
                durationMs = durationMs.coerceAtLeast(0L),
                updatedAtEpochMillis = System.currentTimeMillis(),
            ),
        )
    }

    private fun savePosition() {
        val engine = engineInstance ?: return
        if (loadedBvid.isEmpty() || loadedCid <= 0L || engine.currentSource == null) return
        val s = engine.state.value
        val position = if (s.isEnded) 0L else s.positionMs
        val progress = PlaybackProgressEntity(
            bvid = loadedBvid, cid = loadedCid, positionMs = position.coerceAtLeast(0L),
            durationMs = s.durationMs.coerceAtLeast(0L), updatedAtEpochMillis = System.currentTimeMillis(),
        )
        positions.save(progress)
    }

    /** 切换新视频源前的轻量收尾：保存进度并解除过渡静音，但不先停机清空媒体项，避免后台前台服务掉活。 */
    private fun prepareForSourceSwitch(nextBvid: String = "") {
        cancelStreamRefreshJobs()
        aspectSession = aspectSession.clearIfNotMatching(nextBvid)
        if (loadedBvid.isEmpty()) return
        savePosition()
        loadedBvid = ""
        loadedCid = 0L
        loadedSource = null
        loadedRevision = null
        if (mutedForTransition) {
            mutedForTransition = false
            engineInstance?.setPlayerVolume(playerVolume)
        }
    }

    private fun clearLoadedSource() {
        cancelStreamRefreshJobs()
        if (loadedBvid.isEmpty()) return
        savePosition()
        pendingRouteSyncBvid = null
        loadedBvid = ""
        loadedCid = 0L
        loadedSource = null
        loadedRevision = null
        engineInstance?.stopAndReset()
        if (mutedForTransition) {
            mutedForTransition = false
            engineInstance?.setPlayerVolume(playerVolume)
        }
    }

    fun stopAndClear() {
        pendingRouteSyncBvid = null
        mutablePinnedMiniBvid.value = null
        aspectSession = aspectSession.clearOverride()
        leaveMiniQueue()
        clearLoadedSource()
        invalidateSources()
        restoreTransitionMute()
        releaseServiceConnection()
        mutableSnapshot.value = ActivePlaybackSnapshot()
    }

    companion object {
        private const val MAX_RESOLVED_CACHE = 8
    }
}

private fun ActivePlaybackSnapshot.toEngineMetadata(): EngineMediaMetadata =
    EngineMediaMetadata(
        title = title,
        creatorName = creatorName,
        coverUrl = coverUrl,
    )
