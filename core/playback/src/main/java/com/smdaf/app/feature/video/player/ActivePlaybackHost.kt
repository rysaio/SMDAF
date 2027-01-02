package com.smdaf.app.feature.video.player

import android.content.ComponentName
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.os.SystemClock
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
import com.smdaf.app.data.bilibili.PlaybackSource
import com.smdaf.app.data.local.PlaybackProgressDao
import com.smdaf.app.data.local.PlaybackProgressEntity
import com.smdaf.app.domain.PlaybackDebugTrace
import com.smdaf.app.domain.PlayerAspectMode
import com.smdaf.app.domain.PlayerEngineType
import com.smdaf.app.domain.PlaylistItem
import com.smdaf.app.domain.SponsorBlockSkipMode
import com.smdaf.app.domain.SponsorSegment
import com.smdaf.app.domain.VideoChapter
import com.smdaf.app.domain.VideoCodecPreference
import com.smdaf.app.domain.VideoDetail
import com.smdaf.app.domain.VideoPage
import com.smdaf.app.feature.video.player.engine.EngineMediaMetadata
import com.smdaf.app.feature.video.player.engine.EnginePlaybackState
import com.smdaf.app.feature.video.player.engine.EngineTransitionReason
import com.smdaf.app.feature.video.player.engine.FrameInterpolationCapable
import com.smdaf.app.feature.video.player.engine.PROACTIVE_REFRESH_RETRY_BACKOFFS_MS
import com.smdaf.app.feature.video.player.engine.PlaybackEngine
import com.smdaf.app.feature.video.player.engine.PlaybackWakeLocks
import com.smdaf.app.feature.video.player.engine.STREAM_REFRESH_RETRY_BACKOFFS_MS
import com.smdaf.app.feature.video.player.engine.VideoAspectSessionState
import com.smdaf.app.feature.video.player.engine.computeProactiveRefreshDelayMs
import com.smdaf.app.feature.video.player.engine.computeResolvedCacheExpiryMs
import com.smdaf.app.feature.video.player.engine.inferInitialVideoDimensions
import com.smdaf.app.feature.video.player.engine.media3.Media3PlaybackEngine
import com.smdaf.app.feature.video.player.engine.mpv.MpvPlaybackEngine
import com.smdaf.app.feature.video.player.engine.playOnSourceLoad
import com.smdaf.app.feature.video.player.engine.shouldReuseLoadedStream
import com.smdaf.app.feature.video.player.host.PlaybackPositions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 顶层常驻活跃视频快照：供底栏 MiniPlayer 与复用播放器共享元信息与播放进度。
 */
@Immutable
data class ActivePlaybackSnapshot(
    val bvid: String = "",
    val cid: Long = 0L,
    val loadedCid: Long = 0L,
    val title: String = "",
    val creatorName: String = "",
    val creatorId: Long = 0L,
    val creatorAvatar: String = "",
    val coverUrl: String = "",
    val publishedAtEpochSeconds: Long = 0L,
    val viewCount: Long = 0L,
    val pages: List<VideoPage> = emptyList(),
    val pageIndex: Int = 0,
    val pageTitle: String = "",
    val isPlaying: Boolean = false,
    val playWhenReady: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val pixelWidthHeightRatio: Float = 1f,
    val error: String? = null,
) {
    val active: Boolean
        get() = bvid.isNotBlank()

    val isPortraitVideo: Boolean
        get() = videoWidth > 0 && videoHeight > 0 && videoHeight > videoWidth * pixelWidthHeightRatio

    val hasMultiplePages: Boolean
        get() = pages.size > 1

    val progressFraction: Float
        get() = if (durationMs > 0L) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
}

/**
 * 推导当前视频是否为竖屏视频（详情页与播放器共用单一真值）：
 * - 优先读取同 bvid 的活跃快照尺寸（含流元数据预置与解码实时尺寸）；
 * - 尚未接管但播放源已就绪时直接从 DASH 视频轨推导，首帧解码前即落位正确比例；
 * - 切集空档沿用上一快照方向，消除竖屏全屏换集时的 1 帧横屏闪跳。
 */
fun resolveVideoPortraitState(
    snapshot: ActivePlaybackSnapshot?,
    targetBvid: String,
    source: PlaybackSource?,
): Boolean {
    if (snapshot != null && snapshot.bvid == targetBvid && snapshot.videoWidth > 0 && snapshot.videoHeight > 0) {
        return snapshot.isPortraitVideo
    }
    inferInitialVideoDimensions(source)?.let { (w, h) -> return h > w }
    return snapshot?.isPortraitVideo == true
}

/**
 * 应用级单一可复用播放宿主（标准 Jetpack Media3 原生多条目播放列表架构）：
 * - 懒创建并复用唯一 `PlaybackSession`（及其 Media3 `ExoPlayer`），将应用播放队列同步为原生多条目 `MediaSource`；
 * - 未播队列项通过 [DeferredBilibiliMediaSource] 惰性解析，播完前自动预缓冲，后台无缝切集且不进入 `STATE_ENDED`；
 * - 开启后台播放时以 `MediaController` 绑定 [PlaybackService]，由 Media3 原生接管前台服务保活与系统媒体弹窗上下集控制。
 */
@OptIn(UnstableApi::class)
class ActivePlaybackHost(
    context: Context,
    private val runtime: PlaybackRuntime,
    progressDao: PlaybackProgressDao,
    private val scope: CoroutineScope,
    private val loadMiniMedia: suspend (String, Boolean) -> Pair<VideoDetail, PlaybackSource>,
    private val onVideoEnded: (String) -> Unit,
    private val onVideoStarted: (ActivePlaybackSnapshot) -> Unit = {},
    private val onQueueItemTransition: (previousBvid: String, nextBvid: String, autoPlay: Boolean) -> Unit = { _, _, _ -> },
    private val shouldAutoPlayAutoTransition: (nextBvid: String) -> Boolean = { true },
    private val onPlaybackConfirmed: (ActivePlaybackSnapshot) -> Unit = {},
    private val prefetchMedia: (suspend (String) -> Pair<VideoDetail, PlaybackSource>)? = null,
    private val loadPartMedia: (suspend (bvid: String, cid: Long, refresh: Boolean) -> Pair<VideoDetail, PlaybackSource>)? = null,
    private val loadChapters: (suspend (bvid: String, cid: Long) -> List<VideoChapter>)? = null,
    private val loadSponsorSegments: (suspend (bvid: String, cid: Long) -> List<SponsorSegment>)? = null,
    private val onWatchProgress: (bvid: String, creatorId: Long, title: String, positionMs: Long, durationMs: Long, completed: Boolean) -> Unit = { _, _, _, _, _, _ -> },
) {
    private val appContext = context.applicationContext
    internal var testEngineFactory: ((PlayerEngineType) -> PlaybackEngine)? = null
    internal var serviceConnector: (() -> ListenableFuture<MediaController>?)? = null
    internal var ioDispatcher: CoroutineDispatcher = Dispatchers.IO
    private var engineInstance: PlaybackEngine? = null
    private var activeEngineVersion by mutableIntStateOf(0)
    private var activeSurfaceRenderEpoch by mutableIntStateOf(0)
    internal var selectedEngineType by mutableStateOf(PlayerEngineType.MEDIA3)
        private set
    private var videoCodecPreference: VideoCodecPreference = VideoCodecPreference.AUTO
    private var frameInterpolationEnabled = false
    private val mediaSessionListeners = LinkedHashSet<(Player) -> Unit>()
    private var loadedBvid by mutableStateOf("")
    private var loadedCid = 0L
    private var hasStartedLoadedVideo by mutableStateOf(false)
    private var sessionEpoch: Long = 0L
    private var confirmedEpoch: Long = -1L
    private val positions = PlaybackPositions(
        scope,
        read = progressDao::get,
        write = progressDao::upsert,
    )
    private var miniItem: PlaylistItem? by mutableStateOf(null)
    private var miniLoad: Job? = null
    private var pageSwitchJob: Job? = null
    private var activePages: List<VideoPage> = emptyList()
    private data class CachedResolvedMedia(val detail: VideoDetail, val source: PlaybackSource, val expiresAtEpochMs: Long)

    private var streamRefreshJob: Job? = null
    private var refreshingBvid: String? = null
    private var proactiveRefreshJob: Job? = null
    private var proactiveRefreshTargetEpochMs: Long = 0L
    private var loadedSource: PlaybackSource? = null
    private var loadedRevision: Int? = null
    private var pendingSeekTarget: Pair<String, Long>? = null
    private var latestQueueItems: List<PlaylistItem> = emptyList()
    private var pendingRouteSyncBvid: String? = null
    private var suppressQueueSync: Boolean = false
    private val resolveCacheLock = Any()
    private val resolvedCache = object : LinkedHashMap<Pair<String, Long>, CachedResolvedMedia>(12, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Pair<String, Long>, CachedResolvedMedia>?): Boolean =
            size > MAX_RESOLVED_CACHE
    }
    private val inFlightDeferredResolves = HashMap<Pair<String, Long>, Deferred<Pair<VideoDetail, PlaybackSource>>>()
    private var pendingNetRecovery: Pair<String, Long>? = null // bvid to epoch
    private var networkRecoveryCallback: ConnectivityManager.NetworkCallback? = null
    private val bgNetWakeLocks = PlaybackWakeLocks(appContext, "smdaf:bg_stream_recovery")
    internal var wallClockMs: () -> Long = System::currentTimeMillis
    private var nextPrefetchBvid: String? = null
    private var nextPrefetchJob: Job? = null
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
    internal var sleepTimerClockMs: () -> Long = SystemClock::elapsedRealtime
    private var sleepTimerJob: Job? = null
    private val mutableSleepTimer = MutableStateFlow<SleepTimerState>(SleepTimerState.Off)
    val sleepTimer: StateFlow<SleepTimerState> = mutableSleepTimer.asStateFlow()

    private var chaptersJob: Job? = null
    private var chaptersRequestedFor: Pair<String, Long>? = null
    private val mutableChapters = MutableStateFlow<List<VideoChapter>>(emptyList())
    val chapters: StateFlow<List<VideoChapter>> = mutableChapters.asStateFlow()

    private var sponsorBlockEnabled: Boolean = false
    private var sponsorBlockSkipMode: SponsorBlockSkipMode = SponsorBlockSkipMode.AUTO
    private val sponsorBlockController = SponsorBlockController()
    private var sponsorBlockJob: Job? = null
    private var sponsorUndoExpireJob: Job? = null
    private var scheduledUndoExpiresAtMs: Long = 0L
    private var sponsorRequestedFor: Pair<String, Long>? = null
    private val mutableSponsorBlockState = MutableStateFlow(SponsorBlockUiState())
    val sponsorBlockState: StateFlow<SponsorBlockUiState> = mutableSponsorBlockState.asStateFlow()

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
        engineInstance?.let { existing ->
            if (backgroundPlaybackEnabled) ensureServiceConnected()
            return existing
        }
        return createEngine(selectedEngineType).also { created ->
            engineInstance = created
            activeEngineVersion += 1
            if (backgroundPlaybackEnabled) ensureServiceConnected()
            if (mediaSessionListeners.isNotEmpty()) {
                val sessionPlayer = created.mediaSessionPlayer()
                mediaSessionListeners.forEach { it(sessionPlayer) }
            }
        }
    }

    private fun createEngine(type: PlayerEngineType): PlaybackEngine {
        val created: PlaybackEngine = testEngineFactory?.invoke(type) ?: when (type) {
            PlayerEngineType.MEDIA3 -> Media3PlaybackEngine(appContext, runtime, scope)
            PlayerEngineType.LIBMPV -> MpvPlaybackEngine(appContext, runtime)
        }
        created.allowBackgroundPlayback = backgroundPlaybackEnabled
        created.backgroundKeepVideoStream = backgroundKeepVideoStreamEnabled
        created.setLoopMode(
            singleLoop = effectiveSingleLoopForSleepTimer(singleLoopEnabled, mutableSleepTimer.value),
            listLoop = effectiveListLoopForSleepTimer(listLoopEnabled, mutableSleepTimer.value) && nextPageAfterLoaded() == null,
        )
        created.setPlayerVolume(if (mutedForTransition) 0f else playerVolume)
        created.setVolumeEqualizerEnabled(volumeEqualizerEnabled)
        created.setDefaultPlaybackSpeed(defaultPlaybackSpeed, applyImmediately = true)
        created.setVideoCodecPreference(videoCodecPreference)
        (created as? FrameInterpolationCapable)?.setFrameInterpolationEnabled(frameInterpolationEnabled)
        fun isCurrent() = created === engineInstance && ownsSource(created.currentMediaId)
        created.callbacks.onPlaybackStarted = { if (isCurrent()) notifyPlaybackStarted() }
        created.callbacks.onPlaybackConfirmed = {
            val current = mutableSnapshot.value
            if (isCurrent() && current.bvid == loadedBvid && current.isPlaying && confirmedEpoch != sessionEpoch) {
                confirmedEpoch = sessionEpoch
                PlaybackDebugTrace.record("Host") { "playbackConfirmed bvid=${current.bvid} pos=${current.positionMs}" }
                onPlaybackConfirmed(current)
            }
        }
        created.callbacks.onPlaybackEnded = {
            if (isCurrent() && created.state.value.isEnded && (!inBackground || backgroundPlaybackEnabled)) {
                if (mutableSleepTimer.value is SleepTimerState.EndOfVideo) {
                    created.pause()
                    clearSleepTimerInternal()
                    syncProgressFromPlayer()
                    PlaybackDebugTrace.record("Host") { "sleepTimerStoppedEndOfVideo bvid=$loadedBvid cid=$loadedCid" }
                } else {
                    val nextPage = if (!singleLoopEnabled) nextPageAfterLoaded() else null
                    if (nextPage != null) {
                        val endedBvid = loadedBvid
                        val endedCid = loadedCid
                        saveEndedPosition(endedBvid, endedCid)
                        PlaybackDebugTrace.record("Host") { "autoAdvanceNextPage bvid=$endedBvid fromCid=$endedCid toCid=${nextPage.cid}" }
                        switchPage(nextPage.cid, autoPlay = true)
                    } else {
                        PlaybackDebugTrace.record("Host") { "playbackEnded bvid=$loadedBvid cid=$loadedCid" }
                        onVideoEnded(loadedBvid)
                    }
                }
            }
        }
        created.callbacks.onMediaItemTransitioned = { id, reason ->
            if (created === engineInstance) handleMediaItemTransition(id, reason)
        }
        created.callbacks.onSavePositionRequested = { if (isCurrent()) savePosition() }
        created.callbacks.onNearEndSeek = { if (isCurrent()) scheduleNextItemPrefetch(immediate = true) }
        created.callbacks.onStateChanged = { state ->
            if (created === engineInstance) syncSnapshotFromEngineState(state)
        }
        created.callbacks.onExpiredUrlRefresh = {
            if (created === engineInstance) {
                val engineMediaId = created.currentMediaId
                if (ownsSource(engineMediaId)) {
                    refreshActiveStream()
                } else if (engineMediaId.isNotBlank() && latestQueueItems.any { it.bvid == engineMediaId }) {
                    // 捕获 Media3 onMediaItemTransition 尚未 post 落位前即抛出的切集首错，先同步接管目标条目再刷新流，避免静默丢弃错误导致卡死
                    PlaybackDebugTrace.record("Host") {
                        "recoverTransitionError prev=$loadedBvid next=$engineMediaId"
                    }
                    handleMediaItemTransition(engineMediaId, EngineTransitionReason.AUTO)
                    refreshActiveStream()
                }
            }
        }
        return created
    }

    internal fun mediaSessionPlayer(): Player = obtainEngine().mediaSessionPlayer()

    internal fun registerMediaSessionListener(listener: (Player) -> Unit) {
        mediaSessionListeners.add(listener)
    }

    internal fun unregisterMediaSessionListener(listener: (Player) -> Unit) {
        mediaSessionListeners.remove(listener)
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

    fun setFrameInterpolationEnabled(enabled: Boolean) {
        if (frameInterpolationEnabled == enabled) return
        frameInterpolationEnabled = enabled
        (engineInstance as? FrameInterpolationCapable)?.setFrameInterpolationEnabled(enabled)
    }

    /** 配置空降助手（默认关闭，未开启时绝不发出任何第三方请求）。 */
    fun setSponsorBlockConfig(enabled: Boolean, skipMode: SponsorBlockSkipMode) {
        val wasEnabled = sponsorBlockEnabled
        val modeChanged = sponsorBlockSkipMode != skipMode
        sponsorBlockEnabled = enabled
        sponsorBlockSkipMode = skipMode
        if (!enabled) {
            clearSponsorBlockState()
            return
        }
        if (!wasEnabled && loadedBvid.isNotEmpty() && loadedCid > 0L) {
            scheduleLoadSponsorSegments(loadedBvid, loadedCid)
        } else if (wasEnabled && modeChanged) {
            engineInstance?.state?.value?.let(::evaluateSponsorBlock)
        }
    }

    /** 用户在手动模式下点按跳过片段。 */
    fun skipSponsorSegment(segment: SponsorSegment) {
        val engine = engineInstance ?: return
        val state = engine.state.value
        val targetMs = sponsorBlockController.manualSkip(
            segment = segment,
            currentPositionMs = state.positionMs,
            durationMs = state.durationMs,
            nowElapsedMs = sleepTimerClockMs(),
        )
        publishSponsorBlockState()
        engine.seekTo(targetMs)
        syncProgressFromPlayer()
    }

    /** 用户点按「撤销」跳回原播放位置（并保留已跳过标记，防止回到区间后死循环重跳）。 */
    fun undoSponsorSkip() {
        val returnMs = sponsorBlockController.undoSkip() ?: return
        publishSponsorBlockState()
        engineInstance?.seekTo(returnMs)
        syncProgressFromPlayer()
    }

    fun dismissSponsorPrompt(uuid: String) {
        sponsorBlockController.dismissManualPrompt(uuid)
        publishSponsorBlockState()
    }

    fun dismissSponsorUndo() {
        sponsorBlockController.dismissUndoPrompt()
        publishSponsorBlockState()
    }

    /** 切换播放内核（默认 Media3 / 进阶 libmpv）：释放旧内核并保留当前视频进度无感迁移至新内核。 */
    fun setPlayerEngine(engineType: PlayerEngineType) {
        if (selectedEngineType == engineType) return
        selectedEngineType = engineType
        val previous = engineInstance ?: return
        val currentBvid = previous.currentMediaId.takeIf(::ownsSource).orEmpty()
        val currentSource = previous.currentSource ?: loadedSource
        val selection = previous.selection
        val prevState = previous.refreshPositionSnapshot()
        val savedPosition = prevState.positionMs.coerceAtLeast(0L)
        val shouldResume = prevState.playWhenReady && !prevState.isEnded && (!inBackground || backgroundPlaybackEnabled)
        if (currentBvid.isNotEmpty()) savePosition()
        previous.callbacks.onExpiredUrlRefresh = null
        engineInstance = null

        val next = obtainEngine()
        previous.release()
        if (currentBvid.isEmpty()) return
        if (currentSource == null) {
            val preservedCid = loadedCid.takeIf { it > 0L } ?: mutableSnapshot.value.cid
            val item = latestQueueItems.firstOrNull { it.bvid == currentBvid }
                ?: mutableSnapshot.value.toPlaylistItem()
            loadedBvid = ""
            loadedCid = 0L
            miniItem = item
            loadMiniItem(item, refresh = false, startPositionMs = savedPosition, targetCid = preservedCid)
        } else {
            loadedSource = currentSource
            val meta = mutableSnapshot.value.takeIf { it.bvid == currentBvid }?.toEngineMetadata()
                ?: EngineMediaMetadata.EMPTY
            applyAudioPreferences(next)
            next.selectPlaybackSpeed(prevState.playbackSpeed)
            next.open(
                source = currentSource,
                startPositionMs = savedPosition,
                autoPlay = shouldResume,
                metadata = meta,
                resetForNewVideo = false,
                mediaId = currentBvid,
                selection = selection,
            )
            if (inBackground) next.background()
            syncQueueToEngine()
            syncProgressFromPlayer()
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

    /** 跳转到指定视频的目标时间点（如简介时间戳跳转）；未加载时暂存目标位点待首播接管。 */
    fun seekVideo(bvid: String, positionMs: Long, autoPlay: Boolean = true): Boolean {
        val clean = bvid.trim()
        if (clean.isBlank()) return false
        val targetMs = positionMs.coerceAtLeast(0L)
        if (!ownsSource(clean)) {
            pendingSeekTarget = clean to targetMs
            return false
        }
        pendingSeekTarget = null
        val engine = engineInstance ?: return false
        engine.seekTo(targetMs)
        if (autoPlay && (!inBackground || backgroundPlaybackEnabled)) {
            engine.play()
        }
        syncProgressFromPlayer()
        return true
    }

    fun setLoopMode(singleLoop: Boolean, listLoop: Boolean) {
        singleLoopEnabled = singleLoop
        listLoopEnabled = listLoop
        applyEffectiveLoopMode()
        if (effectiveListLoopForSleepTimer(listLoop, mutableSleepTimer.value) &&
            !effectiveSingleLoopForSleepTimer(singleLoop, mutableSleepTimer.value) &&
            loadedBvid.isNotEmpty()
        ) {
            scheduleNextItemPrefetch(immediate = false)
        }
    }

    /** 设置按分钟倒计时的睡眠定时关闭（到点自动暂停，前景/全屏/小窗/后台音频均生效）。 */
    fun setSleepTimerMinutes(minutes: Int) {
        if (minutes <= 0) {
            cancelSleepTimer()
            return
        }
        val (planned, delayMs) = planCountdownSleepTimer(minutes, sleepTimerClockMs())
        scheduleSleepTimerCountdown(planned, delayMs)
    }

    /** 在当前倒计时基础上顺延指定分钟数；未开启倒计时时直接按该分钟数启动定时。 */
    fun extendSleepTimerMinutes(extraMinutes: Int = SLEEP_TIMER_EXTEND_MINUTES) {
        val (planned, delayMs) = extendCountdownSleepTimer(
            current = mutableSleepTimer.value,
            extraMinutes = extraMinutes,
            nowElapsedMs = sleepTimerClockMs(),
        )
        scheduleSleepTimerCountdown(planned, delayMs)
    }

    /** 设置「播完当前视频后自动暂停」；临时压制循环与后续队列同步，确保双内核一致停在当前视频结尾。 */
    fun setSleepTimerEndOfVideo() {
        sleepTimerJob?.cancel()
        sleepTimerJob = null
        mutableSleepTimer.value = SleepTimerState.EndOfVideo
        cancelNextItemPrefetch()
        applyEffectiveLoopMode()
        syncQueueToEngine()
    }

    /** 取消睡眠定时关闭并恢复原有循环设置。 */
    fun cancelSleepTimer() {
        clearSleepTimerInternal()
    }

    private fun scheduleSleepTimerCountdown(state: SleepTimerState.Countdown, delayMs: Long) {
        val wasEndOfVideo = mutableSleepTimer.value is SleepTimerState.EndOfVideo
        sleepTimerJob?.cancel()
        mutableSleepTimer.value = state
        applyEffectiveLoopMode()
        if (wasEndOfVideo) {
            syncQueueToEngine()
        }
        val expectedEndAt = state.endAtElapsedMs
        sleepTimerJob = scope.launch {
            delay(delayMs)
            onSleepTimerExpired(expectedEndAt)
        }
    }

    private fun onSleepTimerExpired(expectedEndAtMs: Long) {
        val current = mutableSleepTimer.value
        if (current !is SleepTimerState.Countdown || current.endAtElapsedMs != expectedEndAtMs) return
        clearSleepTimerInternal()
        clearPendingNetworkRecovery()
        if (miniItem != null) {
            mutableSnapshot.update { it.copy(playWhenReady = false) }
        }
        engineInstance?.pause()
        syncProgressFromPlayer()
        PlaybackDebugTrace.record("Host") { "sleepTimerExpired bvid=$loadedBvid" }
    }

    private fun clearSleepTimerInternal() {
        val wasEndOfVideo = mutableSleepTimer.value is SleepTimerState.EndOfVideo
        sleepTimerJob?.cancel()
        sleepTimerJob = null
        if (mutableSleepTimer.value != SleepTimerState.Off) {
            mutableSleepTimer.value = SleepTimerState.Off
            applyEffectiveLoopMode()
            if (wasEndOfVideo) {
                syncQueueToEngine()
            }
        }
    }

    private fun applyEffectiveLoopMode() {
        val timer = mutableSleepTimer.value
        engineInstance?.setLoopMode(
            singleLoop = effectiveSingleLoopForSleepTimer(singleLoopEnabled, timer),
            listLoop = effectiveListLoopForSleepTimer(listLoopEnabled, timer) && nextPageAfterLoaded() == null,
        )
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

    private fun getCachedResolved(bvid: String, cid: Long = 0L): Pair<VideoDetail, PlaybackSource>? {
        val now = wallClockMs()
        return synchronized(resolveCacheLock) {
            val matchedKey = if (cid > 0L) {
                (bvid to cid).takeIf { it in resolvedCache }
            } else {
                when {
                    (bvid to 0L) in resolvedCache -> bvid to 0L
                    else -> resolvedCache.entries.firstOrNull { (k, v) ->
                        k.first == bvid && (k.second == v.detail.cid || v.detail.cid <= 0L)
                    }?.key
                }
            } ?: return@synchronized null
            val entry = resolvedCache[matchedKey] ?: return@synchronized null
            if (entry.expiresAtEpochMs <= now) {
                resolvedCache.remove(matchedKey)
                return@synchronized null
            }
            entry.detail to entry.source
        }
    }

    private fun putCachedResolved(bvid: String, cid: Long, value: Pair<VideoDetail, PlaybackSource>) {
        val now = wallClockMs()
        val expiresAt = computeResolvedCacheExpiryMs(value.second, now)
        synchronized(resolveCacheLock) {
            val effectiveCid = cid.takeIf { it > 0L } ?: value.first.cid
            val key = bvid to effectiveCid.coerceAtLeast(0L)
            if (expiresAt <= now) {
                resolvedCache.remove(key)
            } else {
                resolvedCache[key] = CachedResolvedMedia(
                    detail = value.first,
                    source = value.second,
                    expiresAtEpochMs = expiresAt,
                )
            }
        }
    }

    private suspend fun resolvePartMedia(
        bvid: String,
        cid: Long,
        refresh: Boolean,
    ): Pair<VideoDetail, PlaybackSource> =
        loadPartMedia?.invoke(bvid, cid, refresh) ?: loadMiniMedia(bvid, refresh)

    private fun nextPageAfterLoaded(): VideoPage? {
        if (activePages.size <= 1 || loadedCid <= 0L) return null
        val index = activePages.indexOfFirst { it.cid == loadedCid }
        return if (index >= 0) activePages.getOrNull(index + 1) else null
    }

    private fun resolvePageDisplay(pages: List<VideoPage>, cid: Long): Pair<Int, String> {
        if (pages.isEmpty()) return 0 to ""
        val idx = pages.indexOfFirst { it.cid == cid }.takeIf { it >= 0 } ?: 0
        return idx to pages[idx].part
    }

    private fun clearCachedResolved() {
        cancelNextItemPrefetch()
        val activeJobs = synchronized(resolveCacheLock) {
            resolvedCache.clear()
            inFlightDeferredResolves.values.toList().also { inFlightDeferredResolves.clear() }
        }
        activeJobs.forEach { it.cancel() }
    }

    private suspend fun resolveDeferredMedia(
        bvid: String,
        onMiss: suspend (String) -> Pair<VideoDetail, PlaybackSource> = prefetchMedia ?: { loadMiniMedia(it, false) },
    ): Pair<VideoDetail, PlaybackSource> {
        val key = bvid to 0L
        val deferred = synchronized(resolveCacheLock) {
            getCachedResolved(bvid)?.let { return it }
            inFlightDeferredResolves[key]?.takeIf { it.isActive }
                ?: scope.async(ioDispatcher) {
                    val result = onMiss(bvid)
                    putCachedResolved(bvid, result.first.cid, result)
                    result
                }.also { job ->
                    inFlightDeferredResolves[key] = job
                    job.invokeOnCompletion {
                        synchronized(resolveCacheLock) {
                            if (inFlightDeferredResolves[key] === job) {
                                inFlightDeferredResolves.remove(key)
                            }
                        }
                    }
                }
        }
        return deferred.await()
    }

    private fun cancelNextItemPrefetch() {
        nextPrefetchJob?.cancel()
        nextPrefetchJob = null
        nextPrefetchBvid = null
    }

    private fun scheduleNextItemPrefetch(immediate: Boolean = false) {
        if (prefetchMedia == null || loadedBvid.isEmpty()) return
        if (mutableSleepTimer.value is SleepTimerState.EndOfVideo || nextPageAfterLoaded() != null) return
        if (inBackground && !backgroundPlaybackEnabled) return
        val currentIdx = latestQueueItems.indexOfFirst { it.bvid == loadedBvid }
        if (currentIdx < 0) {
            cancelNextItemPrefetch()
            return
        }
        val nextItem = latestQueueItems.getOrNull(currentIdx + 1)
            ?: if (listLoopEnabled && !singleLoopEnabled && latestQueueItems.size > 1) {
                latestQueueItems.firstOrNull()
            } else {
                null
            }
        val nextBvid = nextItem?.bvid?.takeIf { it.isNotBlank() && it != loadedBvid }
        if (nextBvid == null) {
            cancelNextItemPrefetch()
            return
        }
        if (getCachedResolved(nextBvid, 0L) != null) {
            nextPrefetchBvid = nextBvid
            return
        }
        if (!immediate && nextPrefetchBvid == nextBvid && nextPrefetchJob?.isActive == true) return
        nextPrefetchJob?.cancel()
        nextPrefetchBvid = nextBvid
        val epoch = sessionEpoch
        nextPrefetchJob = scope.launch {
            if (!immediate) {
                delay(NEXT_PREFETCH_DELAY_MS)
            }
            if (!isActive || epoch != sessionEpoch || loadedBvid.isEmpty() || nextPrefetchBvid != nextBvid) return@launch
            if (inBackground && !backgroundPlaybackEnabled) return@launch
            PlaybackDebugTrace.record("Host") { "prefetchStart next=$nextBvid immediate=$immediate" }
            val startMs = System.currentTimeMillis()
            runCatching { resolveDeferredMedia(nextBvid) }
                .onSuccess {
                    PlaybackDebugTrace.record("Host") {
                        "prefetchReady next=$nextBvid elapsedMs=${System.currentTimeMillis() - startMs}"
                    }
                }
                .onFailure { error ->
                    PlaybackDebugTrace.record("Host") {
                        "prefetchFailed next=$nextBvid err=${error.message}"
                    }
                }
        }
    }

    private fun syncQueueToEngine() {
        val engine = engineInstance ?: return
        if (!ownsSource(engine.currentMediaId)) return
        applyEffectiveLoopMode()
        val truncateForPageOrTimer = mutableSleepTimer.value is SleepTimerState.EndOfVideo || nextPageAfterLoaded() != null
        val syncedItems = filterQueueForEngineSync(
            items = latestQueueItems,
            loadedBvid = loadedBvid,
            truncateAfterCurrent = truncateForPageOrTimer,
        )
        engine.syncQueue(
            items = syncedItems,
            resolveMedia = { resolveDeferredMedia(it) },
            onDeferredResolved = { id, detail, source ->
                if (engine === engineInstance) handleDeferredResolved(id, detail, source)
            },
        )
        scheduleNextItemPrefetch(immediate = false)
    }

    private fun handleDeferredResolved(
        bvid: String,
        detail: VideoDetail,
        source: PlaybackSource,
    ) {
        putCachedResolved(bvid, detail.cid, detail to source)
        if (loadedBvid != bvid) return
        loadedCid = detail.cid
        activePages = detail.pages
        loadedSource = source
        loadedRevision = 1
        engineInstance?.attachResolvedSource(bvid, source)
        scheduleProactiveRefresh(bvid, detail.cid, source)
        scheduleLoadChapters(bvid, detail.cid)
        scheduleLoadSponsorSegments(bvid, detail.cid)
        applyResolvedDetailToSnapshot(bvid, detail, detail.cid, detail.pages, createIfMissing = true)
        syncProgressFromPlayer()
        syncQueueToEngine()
    }

    private fun applyResolvedDetailToSnapshot(
        bvid: String,
        detail: VideoDetail,
        effectiveCid: Long,
        pages: List<VideoPage>,
        createIfMissing: Boolean = false,
    ) {
        val (pageIdx, pageTitle) = resolvePageDisplay(pages, effectiveCid)
        mutableSnapshot.update { current ->
            val base = when {
                current.bvid == bvid -> current
                createIfMissing -> ActivePlaybackSnapshot(bvid = bvid)
                else -> return@update current
            }
            base.copy(
                cid = effectiveCid,
                loadedCid = loadedCid.takeIf { loadedBvid == bvid } ?: 0L,
                title = detail.title.ifBlank { base.title },
                creatorName = detail.creatorName.ifBlank { base.creatorName },
                creatorId = detail.creatorId.takeIf { it > 0L } ?: base.creatorId,
                creatorAvatar = detail.creatorAvatar.ifBlank { base.creatorAvatar },
                coverUrl = detail.coverUrl.ifBlank { base.coverUrl },
                viewCount = detail.stat.view.takeIf { it > 0L } ?: base.viewCount,
                publishedAtEpochSeconds = detail.publishedAtEpochSeconds.takeIf { it > 0L } ?: base.publishedAtEpochSeconds,
                pages = pages.ifEmpty { base.pages },
                pageIndex = pageIdx,
                pageTitle = pageTitle,
                error = null,
            )
        }
    }

    private fun handleMediaItemTransition(nextBvid: String, reason: EngineTransitionReason) {
        val engine = engineInstance ?: return
        val previousBvid = loadedBvid
        if (previousBvid.isEmpty() || nextBvid.isBlank() || previousBvid == nextBvid) return
        val queueItem = latestQueueItems.firstOrNull { it.bvid == nextBvid } ?: return
        val nativeTransition = engine.currentMediaId == nextBvid
        if (!nativeTransition && (engine.engineType != PlayerEngineType.LIBMPV || !ownsSource(engine.currentMediaId))) return
        val engineState = engine.state.value
        val stoppedBySleepTimer = reason == EngineTransitionReason.AUTO &&
            mutableSleepTimer.value is SleepTimerState.EndOfVideo
        if (stoppedBySleepTimer) {
            clearSleepTimerInternal()
        }
        val shouldPlay = !stoppedBySleepTimer && engineState.playWhenReady && when {
            inBackground -> backgroundPlaybackEnabled
            reason == EngineTransitionReason.AUTO -> shouldAutoPlayAutoTransition(nextBvid)
            else -> true
        }
        PlaybackDebugTrace.record("Host") {
            "mediaTransition prev=$previousBvid next=$nextBvid reason=$reason native=$nativeTransition " +
                "shouldPlay=$shouldPlay cached=${getCachedResolved(nextBvid) != null}"
        }
        leaveMiniQueue()
        if (nativeTransition) {
            sessionEpoch += 1
            cancelStreamRefreshJobs()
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
        } else {
            // 非原生切集（如 libmpv 队列切换）不得先 stopAndReset/clearMediaItems，防止后台前台服务因空时间线被立刻降级
            prepareForSourceSwitch(nextBvid)
            activePages = emptyList()
            miniItem = queueItem
        }
        val epoch = sessionEpoch
        val resolved = getCachedResolved(nextBvid, 0L)
        val nextPages = resolved?.first?.pages.orEmpty()
        val nextCid = resolved?.first?.cid ?: 0L
        val (nextPageIdx, nextPageTitle) = resolvePageDisplay(nextPages, nextCid)
        activePages = nextPages
        if (nativeTransition) {
            loadedBvid = nextBvid
            loadedCid = nextCid
            loadedSource = resolved?.second
            loadedRevision = 1
        }
        aspectSession = aspectSession.clearIfNotMatching(nextBvid)
        pendingRouteSyncBvid = if (mutablePinnedMiniBvid.value == null) nextBvid else null
        if (mutablePinnedMiniBvid.value != null) {
            mutablePinnedMiniBvid.value = nextBvid
        }
        val detail = resolved?.first
        val initialDims = inferInitialVideoDimensions(resolved?.second)
        val prevSnap = mutableSnapshot.value
        val nextW = initialDims?.first ?: prevSnap.videoWidth
        val nextH = initialDims?.second ?: prevSnap.videoHeight
        val nextPar = if (initialDims != null) 1f else prevSnap.pixelWidthHeightRatio
        mutableSnapshot.value = ActivePlaybackSnapshot(
            bvid = nextBvid,
            cid = nextCid,
            loadedCid = if (nativeTransition) nextCid else 0L,
            title = detail?.title ?: queueItem.title,
            creatorName = detail?.creatorName ?: queueItem.creatorName,
            creatorId = detail?.creatorId ?: queueItem.creatorId,
            creatorAvatar = detail?.creatorAvatar.orEmpty(),
            coverUrl = detail?.coverUrl ?: queueItem.coverUrl,
            publishedAtEpochSeconds = detail?.publishedAtEpochSeconds ?: queueItem.publishedAtEpochSeconds,
            viewCount = detail?.stat?.view ?: 0L,
            pages = nextPages,
            pageIndex = nextPageIdx,
            pageTitle = nextPageTitle,
            isPlaying = nativeTransition && shouldPlay && engineState.isPlaying,
            playWhenReady = shouldPlay,
            positionMs = if (nativeTransition) engineState.positionMs else 0L,
            durationMs = if (nativeTransition) engineState.durationMs else 0L,
            videoWidth = nextW,
            videoHeight = nextH,
            pixelWidthHeightRatio = nextPar,
        )
        suppressQueueSync = true
        try {
            onQueueItemTransition(previousBvid, nextBvid, shouldPlay)
        } finally {
            suppressQueueSync = false
        }
        if (epoch != sessionEpoch || mutableSnapshot.value.bvid != nextBvid) return
        if (!nativeTransition) {
            if (resolved == null) {
                loadMiniItem(queueItem, refresh = false, startPositionMs = 0L)
            } else {
                ensureSourceLoaded(nextBvid, resolved.first.cid, 0L, resolved.second, 1, shouldPlay)
            }
            return
        }
        if (engine !== engineInstance) return
        if (!shouldPlay) engine.pauseAwaitingManualStart()
        if (resolved != null) {
            engine.attachResolvedSource(nextBvid, resolved.second)
            scheduleProactiveRefresh(nextBvid, resolved.first.cid, resolved.second)
            scheduleLoadChapters(nextBvid, resolved.first.cid)
            scheduleLoadSponsorSegments(nextBvid, resolved.first.cid)
        }
        applyAudioPreferences(engine)
        syncProgressFromPlayer()
        syncQueueToEngine()
        // 若懒解析源在切集落位前已失败导致播放器处于 STATE_IDLE，立即走流刷新兜底恢复，避免后台静默停播
        if (shouldPlay && !engine.canReuseDeferredItem(nextBvid)) {
            PlaybackDebugTrace.record("Host") { "transitionedIdleRecover bvid=$nextBvid" }
            refreshActiveStream()
        }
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
    fun clearResolvedCache() {
        clearCachedResolved()
    }

    /** 路由/补取播放设置变更后清理内存解析缓存，并对当前已加载视频做原位短暂重载（保留播放/暂停态与进度）。 */
    fun reloadForRouteSettingsChange() {
        clearCachedResolved()
        proactiveRefreshJob?.cancel()
        proactiveRefreshJob = null
        val pending = miniItem
        if (pending != null && miniLoad?.isActive == true) {
            loadMiniItem(pending, refresh = true)
        } else if (loadedBvid.isNotEmpty()) {
            refreshActiveStream(reloadForSettings = true)
        }
    }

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
        val customConnector = serviceConnector
        if (customConnector != null) {
            serviceConnection = customConnector()
            return
        }
        val token = SessionToken(appContext, ComponentName(appContext, PlaybackService::class.java))
        serviceConnection = MediaController.Builder(appContext, token).buildAsync()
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
        cid: Long = 0L,
        pages: List<VideoPage> = emptyList(),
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
        if (miniItem?.bvid != cleanBvid || miniLoad?.isActive != true) leaveMiniQueue()
        aspectSession = aspectSession.clearIfNotMatching(cleanBvid)
        if (loadedBvid.isNotEmpty() && loadedBvid != cleanBvid) clearLoadedSource()
        val hadNextPage = nextPageAfterLoaded() != null
        val effectivePages = when {
            pages.isNotEmpty() -> pages
            mutableSnapshot.value.bvid == cleanBvid -> activePages
            else -> emptyList()
        }
        activePages = effectivePages
        mutableSnapshot.update { previous ->
            val current = if (previous.bvid == cleanBvid) {
                previous
            } else {
                ActivePlaybackSnapshot(
                    videoWidth = previous.videoWidth,
                    videoHeight = previous.videoHeight,
                    pixelWidthHeightRatio = previous.pixelWidthHeightRatio,
                )
            }
            val effectiveCid = cid.takeIf { it > 0L }
                ?: current.cid.takeIf { it > 0L }
                ?: loadedCid.takeIf { loadedBvid == cleanBvid && it > 0L }
                ?: effectivePages.firstOrNull()?.cid
                ?: 0L
            val (pageIdx, pageTitle) = resolvePageDisplay(effectivePages, effectiveCid)
            current.copy(
                bvid = cleanBvid,
                cid = effectiveCid,
                loadedCid = loadedCid.takeIf { loadedBvid == cleanBvid } ?: 0L,
                error = null,
                title = title.ifBlank { current.title },
                creatorName = creatorName.ifBlank { current.creatorName },
                creatorId = creatorId.takeIf { it > 0L } ?: current.creatorId,
                creatorAvatar = creatorAvatar.ifBlank { current.creatorAvatar },
                coverUrl = coverUrl.ifBlank { current.coverUrl },
                publishedAtEpochSeconds = publishedAtEpochSeconds.takeIf { it > 0L }
                    ?: current.publishedAtEpochSeconds,
                viewCount = viewCount.takeIf { it > 0L } ?: current.viewCount,
                pages = effectivePages,
                pageIndex = pageIdx,
                pageTitle = pageTitle,
            )
        }
        val latest = mutableSnapshot.value
        if (loadedBvid == cleanBvid && latest.bvid == cleanBvid) {
            engineInstance?.updateMediaMetadata(latest.toEngineMetadata(), mediaId = cleanBvid)
            if (hadNextPage != (nextPageAfterLoaded() != null)) {
                syncQueueToEngine()
            }
        }
    }

    internal suspend fun resumePosition(bvid: String, cid: Long): Long {
        if (ownsSource(bvid) && cid > 0L && loadedCid == cid) {
            return obtainEngine().refreshPositionSnapshot().positionMs
        }
        if (ownsSource(bvid) && loadedCid == 0L && (activePages.isEmpty() || activePages.firstOrNull()?.cid == cid)) {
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
        if ((pendingSync != null && bvid != pendingSync) || miniItem?.let { it.bvid != bvid } == true) {
            return
        }
        val engine = obtainEngine()
        if (backgroundPlaybackEnabled) {
            ensureServiceConnected()
        }
        val currentMeta = mutableSnapshot.value.takeIf { it.bvid == bvid }?.toEngineMetadata()
            ?: EngineMediaMetadata.EMPTY
        val canStartNow = !inBackground || backgroundPlaybackEnabled
        // 若该视频已由 Media3 原生队列切入且 DeferredBilibiliMediaSource 正在播/缓冲，且目标分 P 与默认首 P 一致，零中断直接承接
        val deferredMatchesPart = activePages.isEmpty() || cid <= 0L || activePages.firstOrNull()?.cid == cid
        val activeDeferredSameVideo = loadedBvid == bvid &&
            loadedCid == 0L &&
            deferredMatchesPart &&
            engine.canReuseDeferredItem(bvid) &&
            revision <= 1
        if (activeDeferredSameVideo && !reloadForSettings) {
            val pendingSeekMs = pendingSeekTarget?.takeIf { it.first == bvid }?.second
            if (pendingSeekMs != null) {
                pendingSeekTarget = null
                engine.seekTo(pendingSeekMs)
            }
            loadedCid = cid
            loadedSource = source
            loadedRevision = revision
            val (pageIdx, pageTitle) = resolvePageDisplay(activePages, cid)
            mutableSnapshot.update { current ->
                if (current.bvid != bvid) current else current.copy(
                    cid = cid,
                    loadedCid = cid,
                    pageIndex = pageIdx,
                    pageTitle = pageTitle,
                    error = null,
                )
            }
            if (pendingRouteSyncBvid == bvid) pendingRouteSyncBvid = null
            engine.attachResolvedSource(bvid, source)
            engine.updateMediaMetadata(currentMeta, mediaId = bvid)
            applyAudioPreferences(engine)
            if (autoPlay && canStartNow && !engine.state.value.playWhenReady) {
                engine.play()
            }
            scheduleProactiveRefresh(bvid, cid, source)
            scheduleLoadChapters(bvid, cid)
            scheduleLoadSponsorSegments(bvid, cid)
            syncQueueToEngine()
            syncProgressFromPlayer()
            return
        }
        val sameVideo = loadedBvid == bvid && loadedCid == cid
        val currentState = engine.state.value
        val switchingToLocalDownload = sameVideo && source.isLocalDownload() && !loadedSource.isLocalDownload()
        val reuseStream = !switchingToLocalDownload && shouldReuseLoadedStream(
            sameVideo = sameVideo,
            hasCurrentSource = engine.currentSource != null,
            hasFailure = currentState.failure != null,
            revision = revision,
            loadedRevision = loadedRevision,
        )
        if (reuseStream && !reloadForSettings) {
            val pendingSeekMs = pendingSeekTarget?.takeIf { it.first == bvid }?.second
            if (pendingSeekMs != null) {
                pendingSeekTarget = null
                engine.seekTo(pendingSeekMs)
            }
            loadedRevision = revision
            engine.updateMediaMetadata(currentMeta, mediaId = bvid)
            applyAudioPreferences(engine)
            if (autoPlay && canStartNow && !currentState.hasStartedPlayback) {
                engine.play()
            }
            if (proactiveRefreshJob?.isActive != true) {
                scheduleProactiveRefresh(bvid, cid, loadedSource ?: source)
            }
            scheduleLoadChapters(bvid, cid)
            scheduleLoadSponsorSegments(bvid, cid)
            syncQueueToEngine()
            syncProgressFromPlayer()
            return
        }
        val pendingSeekMs = pendingSeekTarget?.takeIf { it.first == bvid }?.second
        if (pendingSeekMs != null) {
            pendingSeekTarget = null
        }
        val position = when {
            pendingSeekMs != null -> {
                if (!sameVideo) prepareForSourceSwitch(bvid)
                pendingSeekMs
            }
            sameVideo -> {
                val livePos = engine.refreshPositionSnapshot().positionMs
                if (reloadForSettings || livePos > 0L) livePos else resumePositionMs
            }
            else -> {
                prepareForSourceSwitch(bvid)
                resumePositionMs
            }
        }
        val isRefreshRecovery = sameVideo && (currentState.failure != null || (revision > 1 && revision != loadedRevision))
        loadedBvid = bvid
        loadedCid = cid
        loadedSource = source
        loadedRevision = revision
        val (pageIdx, pageTitle) = resolvePageDisplay(activePages, cid)
        val initialDims = inferInitialVideoDimensions(source)
        mutableSnapshot.update { current ->
            val base = if (current.bvid == bvid) {
                current
            } else {
                ActivePlaybackSnapshot(
                    bvid = bvid,
                    videoWidth = current.videoWidth,
                    videoHeight = current.videoHeight,
                    pixelWidthHeightRatio = current.pixelWidthHeightRatio,
                )
            }
            base.copy(
                cid = cid,
                loadedCid = cid,
                pages = activePages.ifEmpty { base.pages },
                pageIndex = pageIdx,
                pageTitle = pageTitle,
                videoWidth = initialDims?.first ?: base.videoWidth,
                videoHeight = initialDims?.second ?: base.videoHeight,
                pixelWidthHeightRatio = if (initialDims != null) 1f else base.pixelWidthHeightRatio,
                error = null,
            )
        }
        val shouldPlay = when {
            reloadForSettings -> currentState.playWhenReady && !currentState.isEnded && canStartNow
            isRefreshRecovery -> (autoPlay || currentState.playWhenReady) && canStartNow
            else -> playOnSourceLoad(sameVideo, currentState.playWhenReady, autoPlay) && canStartNow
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
        if (!canStartNow) engine.background()
        scheduleProactiveRefresh(bvid, cid, source)
        scheduleLoadChapters(bvid, cid)
        scheduleLoadSponsorSegments(bvid, cid)
        syncQueueToEngine()
        syncProgressFromPlayer()
    }

    fun ownsSource(bvid: String) = bvid.isNotEmpty() && loadedBvid == bvid

    fun ownsSource(bvid: String, cid: Long): Boolean =
        ownsSource(bvid) && (cid <= 0L || loadedCid == cid)

    val currentCid: Long
        get() = loadedCid

    /** 切换当前多 P 视频的目标分 P（支持详情页、全屏选集面板及播完自动连播下一 P）。 */
    fun switchPage(targetCid: Long, autoPlay: Boolean = true): Boolean {
        val targetBvid = loadedBvid.ifBlank { mutableSnapshot.value.bvid }.trim()
        if (targetBvid.isBlank() || targetCid <= 0L) return false
        val targetIndex = activePages.indexOfFirst { it.cid == targetCid }
        if (activePages.isNotEmpty() && targetIndex < 0) return false
        if (ownsSource(targetBvid, targetCid) &&
            mutableSnapshot.value.error == null &&
            engineInstance?.state?.value?.failure == null
        ) {
            if (autoPlay) {
                val engine = obtainEngine()
                if (engine.state.value.isEnded) engine.seekTo(0L)
                engine.play()
                syncProgressFromPlayer()
            }
            return true
        }
        pageSwitchJob?.cancel()
        if (loadedBvid == targetBvid && loadedCid > 0L && loadedCid != targetCid) {
            savePosition()
        }
        val (pageIdx, pageTitle) = resolvePageDisplay(activePages, targetCid)
        mutableSnapshot.update { current ->
            if (current.bvid != targetBvid) current else current.copy(
                cid = targetCid,
                pageIndex = pageIdx,
                pageTitle = pageTitle,
                playWhenReady = autoPlay,
                error = null,
            )
        }
        val epoch = sessionEpoch
        pageSwitchJob = scope.launch {
            val backoffs = if (inBackground && backgroundPlaybackEnabled && autoPlay) {
                STREAM_REFRESH_RETRY_BACKOFFS_MS.copyOf(2)
            } else {
                LongArray(0)
            }
            val result = retryWithBackoff(
                backoffsMs = backoffs,
                shouldContinue = { isActive && (loadedBvid.isEmpty() || loadedBvid == targetBvid) && epoch == sessionEpoch },
            ) { attempt ->
                (if (attempt == 0) getCachedResolved(targetBvid, targetCid) else null)
                    ?: fetchWithBgLock { resolvePartMedia(targetBvid, targetCid, attempt > 0) }
                        .also { putCachedResolved(targetBvid, targetCid, it) }
            }
            if (!isActive || (loadedBvid.isNotEmpty() && loadedBvid != targetBvid) || epoch != sessionEpoch) return@launch
            result.onSuccess { (detail, source) ->
                if (detail.pages.isNotEmpty()) activePages = detail.pages
                val resumePos = positions.resume(targetBvid, targetCid)
                if (!isActive || (loadedBvid.isNotEmpty() && loadedBvid != targetBvid) || epoch != sessionEpoch) return@launch
                pageSwitchJob = null
                ensureSourceLoaded(targetBvid, targetCid, resumePos, source, revision = 1, autoPlay = autoPlay)
            }.onFailure { error ->
                mutableSnapshot.update { if (it.bvid != targetBvid) it else it.copy(playWhenReady = false, error = error.message ?: "分集加载失败") }
            }
        }
        return true
    }

    internal fun currentSourceFor(bvid: String): PlaybackSource? =
        if (ownsSource(bvid)) loadedSource ?: engineInstance?.currentSource else null

    fun hasStartedVideo(bvid: String): Boolean =
        ownsSource(bvid) && (hasStartedLoadedVideo || engineInstance?.state?.value?.hasStartedPlayback == true)

    fun canShowMini(bvid: String) =
        miniItem?.bvid == bvid || hasStartedVideo(bvid)

    fun isAtEnd(bvid: String) =
        ownsSource(bvid) && engineInstance?.state?.value?.isEnded == true

    fun isActivelyPlaying(bvid: String): Boolean {
        if (!ownsSource(bvid)) return false
        return engineInstance?.state?.value?.isActivelyPlaying == true
    }

    fun openMiniItem(item: PlaylistItem, autoPlay: Boolean) {
        leaveMiniQueue()
        if (pendingRouteSyncBvid != item.bvid) pendingRouteSyncBvid = null
        cancelStreamRefreshJobs()
        if (loadedBvid.isNotEmpty() && loadedBvid != item.bvid) {
            // 保留播放器现有时间线直至新流 open() 原子替换，禁止在后台先 clearMediaItems() 导致前台服务掉活被系统拦截重拉
            prepareForSourceSwitch(item.bvid)
            activePages = emptyList()
            if (!inBackground && engineInstance?.state?.value?.isPlaying == true) {
                engineInstance?.pause()
            }
        }
        miniItem = item
        if (mutablePinnedMiniBvid.value != null) {
            mutablePinnedMiniBvid.value = item.bvid
        }
        mutableSnapshot.value = ActivePlaybackSnapshot(
            bvid = item.bvid, title = item.title, creatorName = item.creatorName, creatorId = item.creatorId,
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
        openMiniItem(item, autoPlay)
        if (mutablePinnedMiniBvid.value == null) {
            pendingRouteSyncBvid = targetBvid
        }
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
        val preservedCid = loadedCid.takeIf { it > 0L && loadedBvid == targetBvid } ?: snap.cid
        miniItem = target
        mutableSnapshot.update { it.copy(bvid = targetBvid, playWhenReady = true, error = null) }
        loadMiniItem(target, refresh = true, targetCid = preservedCid)
    }

    private fun loadMiniItem(
        item: PlaylistItem,
        refresh: Boolean,
        startPositionMs: Long? = null,
        targetCid: Long = 0L,
    ) {
        miniLoad?.cancel()
        val epoch = sessionEpoch
        miniLoad = scope.launch {
            try {
                val (detail, source) = fetchWithBgLock {
                    when {
                        targetCid > 0L -> resolvePartMedia(item.bvid, targetCid, refresh)
                        refresh -> loadMiniMedia(item.bvid, true)
                        else -> resolveDeferredMedia(item.bvid) { loadMiniMedia(it, false) }
                    }
                }
                if (!isActive || epoch != sessionEpoch || miniItem?.bvid != item.bvid) return@launch
                activePages = detail.pages
                val effectiveCid = targetCid
                    .takeIf { cid -> cid > 0L && (detail.pages.isEmpty() || detail.pages.any { it.cid == cid }) }
                    ?: detail.cid
                val position = startPositionMs ?: resumePosition(detail.bvid, effectiveCid)
                if (!isActive || epoch != sessionEpoch || miniItem?.bvid != item.bvid) return@launch
                applyResolvedDetailToSnapshot(detail.bvid, detail, effectiveCid, detail.pages)
                ensureSourceLoaded(
                    bvid = detail.bvid,
                    cid = effectiveCid,
                    resumePositionMs = position,
                    source = source,
                    revision = if (refresh) (loadedRevision ?: 1) + 1 else 1,
                    autoPlay = snapshot.value.playWhenReady,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (!isActive || epoch != sessionEpoch || miniItem?.bvid != item.bvid) return@launch
                mutableSnapshot.update { it.copy(playWhenReady = false, error = error.message ?: "下一集加载失败") }
            }
        }
    }

    private fun leaveMiniQueue() {
        miniLoad?.cancel()
        miniLoad = null
        if (miniItem == null) return
        miniItem = null
        loadedRevision = null
    }

    /**
     * 应用级流刷新（脱离 Activity / Compose 生命周期）：
     * 后台期间 `VideoScreen` 的 `collectAsStateWithLifecycle` 与 Compose 重组处于暂停态，
     * 由宿主直接拉取最新签名流并原位续播，防止后台播放因 URL 过期或切网断流而卡死。
     */
    private fun refreshActiveStream(reloadForSettings: Boolean = false) {
        val targetBvid = loadedBvid.takeIf { it.isNotBlank() }
            ?: mutableSnapshot.value.bvid.trim()
        if (targetBvid.isBlank()) return
        val targetCid = loadedCid.takeIf { it > 0L } ?: mutableSnapshot.value.cid
        if (!reloadForSettings && streamRefreshJob?.isActive == true && refreshingBvid == targetBvid) return

        val savedPositionMs = maxOf(
            engineInstance?.refreshPositionSnapshot()?.positionMs ?: 0L,
            mutableSnapshot.value.positionMs,
        )
        val engineState = engineInstance?.state?.value
        val shouldResume = (!inBackground || backgroundPlaybackEnabled) && (
            engineState?.let {
                if (reloadForSettings) it.playWhenReady && !it.isEnded
                else it.playWhenReady || it.isPlaying || it.failure != null
            } ?: mutableSnapshot.value.playWhenReady
            )

        val epoch = sessionEpoch
        clearPendingNetworkRecovery()
        streamRefreshJob?.cancel()
        refreshingBvid = targetBvid
        streamRefreshJob = scope.launch {
            try {
                val result = retryWithBackoff(
                    backoffsMs = STREAM_REFRESH_RETRY_BACKOFFS_MS,
                    shouldContinue = {
                        epoch == sessionEpoch &&
                            (loadedBvid.isEmpty() || loadedBvid == targetBvid) &&
                            (reloadForSettings || !inBackground || backgroundPlaybackEnabled)
                    },
                    onFailure = { attempt, error ->
                        PlaybackDebugTrace.record("Host") { "refreshFailed bvid=$targetBvid attempt=$attempt err=${error.message}" }
                    },
                ) {
                    fetchWithBgLock { resolvePartMedia(targetBvid, targetCid, true) }
                }
                if (epoch != sessionEpoch || (loadedBvid.isNotEmpty() && loadedBvid != targetBvid)) return@launch
                result.onSuccess { (detail, source) ->
                    val effectiveCid = targetCid.takeIf { it > 0L } ?: detail.cid
                    if (detail.pages.isNotEmpty()) activePages = detail.pages
                    putCachedResolved(targetBvid, effectiveCid, detail to source)
                    applyResolvedDetailToSnapshot(targetBvid, detail, effectiveCid, activePages)
                    val resumePos = maxOf(engineInstance?.refreshPositionSnapshot()?.positionMs ?: 0L, savedPositionMs)
                    ensureSourceLoaded(
                        bvid = detail.bvid,
                        cid = effectiveCid,
                        resumePositionMs = resumePos,
                        source = source,
                        revision = if (reloadForSettings) (loadedRevision ?: 1) else (loadedRevision ?: 1) + 1,
                        autoPlay = shouldResume,
                        reloadForSettings = reloadForSettings,
                    )
                }.onFailure { error ->
                    if (loadedBvid == targetBvid) {
                        mutableSnapshot.update {
                            if (it.bvid != targetBvid) it else it.copy(error = error.message ?: it.error ?: "播放地址刷新失败，请重试")
                        }
                        if (!reloadForSettings && shouldResume && (!inBackground || backgroundPlaybackEnabled)) {
                            armNetworkRecovery(targetBvid, epoch)
                        }
                    }
                }
            } finally {
                if (refreshingBvid == targetBvid) refreshingBvid = null
            }
        }
    }

    /** 签名到期前静默续期：优先零中断原位热替换，瞬态失败按退避自动重试，熄屏休眠后通过墙钟补偿。 */
    private fun scheduleProactiveRefresh(bvid: String, cid: Long, source: PlaybackSource) {
        proactiveRefreshJob?.cancel()
        proactiveRefreshJob = null
        proactiveRefreshTargetEpochMs = 0L
        if (bvid.isBlank()) return
        val nowMs = wallClockMs()
        val delayMs = computeProactiveRefreshDelayMs(source, nowMs) ?: return
        proactiveRefreshTargetEpochMs = nowMs + delayMs
        val epoch = sessionEpoch
        proactiveRefreshJob = scope.launch {
            delay(delayMs)
            executeProactiveRefresh(bvid, cid, epoch)
        }
    }

    private suspend fun executeProactiveRefresh(bvid: String, cid: Long, epoch: Long) {
        fun isStillActive(): Boolean {
            if (epoch != sessionEpoch || loadedBvid != bvid || (cid > 0L && loadedCid != cid)) return false
            if (inBackground && !backgroundPlaybackEnabled) return false
            val st = engineInstance?.state?.value ?: return false
            return !st.isEnded && (st.isPlaying || st.playWhenReady)
        }
        val fetched = retryWithBackoff(
            backoffsMs = PROACTIVE_REFRESH_RETRY_BACKOFFS_MS,
            shouldContinue = ::isStillActive,
            onFailure = { attempt, err ->
                PlaybackDebugTrace.record("Host") { "proactiveFailed bvid=$bvid attempt=$attempt err=${err.message}" }
            },
        ) {
            fetchWithBgLock { resolvePartMedia(bvid, cid, true) }
        }.getOrNull() ?: return
        if (!isStillActive()) return
        val engine = engineInstance ?: return
        val (detail, freshSource) = fetched
        val effectiveCid = cid.takeIf { it > 0L } ?: detail.cid
        putCachedResolved(bvid, effectiveCid, detail to freshSource)
        if (engine.refreshStreamUrlsInPlace(bvid, freshSource)) {
            loadedSource = freshSource
            scheduleProactiveRefresh(bvid, effectiveCid, freshSource)
            return
        }
        val resumePos = maxOf(engine.refreshPositionSnapshot().positionMs, mutableSnapshot.value.positionMs)
        ensureSourceLoaded(detail.bvid, effectiveCid, resumePos, freshSource, (loadedRevision ?: 1) + 1, autoPlay = true)
    }

    private fun reconcileProactiveRefreshOnActive() {
        val targetMs = proactiveRefreshTargetEpochMs
        val source = loadedSource ?: return
        if (targetMs <= 0L || loadedBvid.isBlank() || (inBackground && !backgroundPlaybackEnabled)) return
        val st = engineInstance?.state?.value ?: return
        if (st.isEnded || (!st.isPlaying && !st.playWhenReady)) return
        val nowMs = wallClockMs()
        if (nowMs >= targetMs) {
            proactiveRefreshJob?.cancel()
            val bvid = loadedBvid
            val cid = loadedCid
            val epoch = sessionEpoch
            proactiveRefreshTargetEpochMs = nowMs + PROACTIVE_REFRESH_RETRY_BACKOFFS_MS.first()
            proactiveRefreshJob = scope.launch { executeProactiveRefresh(bvid, cid, epoch) }
        } else if (proactiveRefreshJob?.isActive != true) {
            scheduleProactiveRefresh(loadedBvid, loadedCid, source)
        }
    }

    private suspend inline fun <T> fetchWithBgLock(block: () -> T): T =
        bgNetWakeLocks.holdWhile(inBackground && backgroundPlaybackEnabled, BG_RECOVERY_WAKELOCK_TIMEOUT_MS, block)

    private suspend inline fun <T> retryWithBackoff(
        backoffsMs: LongArray,
        shouldContinue: () -> Boolean,
        onFailure: (attempt: Int, error: Exception) -> Unit = { _, _ -> },
        block: (attempt: Int) -> T,
    ): Result<T> {
        var lastError: Exception? = null
        for (attempt in 0..backoffsMs.size) {
            if (attempt > 0) delay(backoffsMs[attempt - 1])
            if (!shouldContinue()) return Result.failure(CancellationException("cancelled"))
            try {
                return Result.success(block(attempt))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                lastError = error
                onFailure(attempt, error)
            }
        }
        return Result.failure(lastError ?: IllegalStateException("retry exhausted"))
    }

    private fun armNetworkRecovery(bvid: String, epoch: Long) {
        clearPendingNetworkRecovery()
        pendingNetRecovery = bvid to epoch
        val cm = runCatching { appContext.getSystemService(ConnectivityManager::class.java) }.getOrNull() ?: return
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                scope.launch {
                    val (targetBvid, targetEpoch) = pendingNetRecovery ?: return@launch
                    if (targetEpoch != sessionEpoch || loadedBvid != targetBvid) {
                        clearPendingNetworkRecovery()
                        return@launch
                    }
                    if (inBackground && !backgroundPlaybackEnabled) return@launch
                    clearPendingNetworkRecovery()
                    refreshActiveStream()
                }
            }
        }
        if (runCatching { cm.registerDefaultNetworkCallback(callback); true }.getOrDefault(false)) {
            networkRecoveryCallback = callback
        }
    }

    private fun clearPendingNetworkRecovery() {
        pendingNetRecovery = null
        val cb = networkRecoveryCallback ?: return
        networkRecoveryCallback = null
        runCatching { appContext.getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(cb) }
    }

    internal fun shouldKeepAliveOnTaskRemoved(): Boolean {
        if (!backgroundPlaybackEnabled || (loadedBvid.isBlank() && miniItem == null)) return false
        val st = engineInstance?.state?.value
        return (st != null && !st.isEnded && (st.isPlaying || st.playWhenReady || st.isBuffering)) ||
            streamRefreshJob?.isActive == true || pageSwitchJob?.isActive == true ||
            miniLoad?.isActive == true || pendingNetRecovery != null
    }

    /** 异步拉取当前 `(bvid, cid)` 官方分段章节；仅网络调用切至 IO，状态读写严格留在主线程，失败或超时静默降级为空。 */
    private fun scheduleLoadChapters(bvid: String, cid: Long) {
        val loader = loadChapters
        if (loader == null || bvid.isBlank() || cid <= 0L) {
            clearChaptersState()
            return
        }
        val key = bvid to cid
        if (chaptersRequestedFor == key) return
        chaptersJob?.cancel()
        chaptersRequestedFor = key
        mutableChapters.value = emptyList()
        chaptersJob = scope.launch {
            val fetched = runCatching {
                withContext(ioDispatcher) {
                    withTimeoutOrNull(CHAPTERS_LOAD_TIMEOUT_MS) { loader(bvid, cid) }
                }
            }.getOrNull().orEmpty()
            if (!isActive || loadedBvid != bvid || loadedCid != cid) return@launch
            mutableChapters.value = fetched
        }
    }

    private fun clearChaptersState() {
        chaptersJob?.cancel()
        chaptersJob = null
        chaptersRequestedFor = null
        if (mutableChapters.value.isNotEmpty()) {
            mutableChapters.value = emptyList()
        }
    }

    /** 仅在用户主动启用空降助手后异步拉取第三方众包片段；网络在 IO 执行，状态机与引擎 seek 严格在主线程执行。 */
    private fun scheduleLoadSponsorSegments(bvid: String, cid: Long) {
        if (!sponsorBlockEnabled) {
            clearSponsorBlockState()
            return
        }
        val loader = loadSponsorSegments
        if (loader == null || bvid.isBlank() || cid <= 0L) {
            clearSponsorBlockState()
            return
        }
        val key = bvid to cid
        if (sponsorRequestedFor == key) return
        sponsorBlockJob?.cancel()
        sponsorUndoExpireJob?.cancel()
        sponsorUndoExpireJob = null
        scheduledUndoExpiresAtMs = 0L
        sponsorRequestedFor = key
        sponsorBlockController.reset()
        publishSponsorBlockState()
        sponsorBlockJob = scope.launch {
            val fetched = runCatching {
                withContext(ioDispatcher) {
                    withTimeoutOrNull(SPONSOR_BLOCK_LOAD_TIMEOUT_MS) { loader(bvid, cid) }
                }
            }.getOrNull().orEmpty()
            if (!isActive || !sponsorBlockEnabled || loadedBvid != bvid || loadedCid != cid) return@launch
            sponsorBlockController.setSegments(fetched)
            publishSponsorBlockState()
            engineInstance?.state?.value?.let { evaluateSponsorBlock(it) }
        }
    }

    private fun clearSponsorBlockState() {
        sponsorBlockJob?.cancel()
        sponsorBlockJob = null
        sponsorUndoExpireJob?.cancel()
        sponsorUndoExpireJob = null
        scheduledUndoExpiresAtMs = 0L
        sponsorRequestedFor = null
        sponsorBlockController.reset()
        if (mutableSponsorBlockState.value != SponsorBlockUiState()) {
            mutableSponsorBlockState.value = SponsorBlockUiState()
        }
    }

    private fun publishSponsorBlockState() {
        val next = sponsorBlockController.snapshot()
        if (mutableSponsorBlockState.value != next) {
            mutableSponsorBlockState.value = next
        }
        val undo = next.undoPrompt
        if (undo == null) {
            sponsorUndoExpireJob?.cancel()
            sponsorUndoExpireJob = null
            scheduledUndoExpiresAtMs = 0L
        } else if (sponsorUndoExpireJob?.isActive != true || scheduledUndoExpiresAtMs != undo.expiresAtElapsedMs) {
            sponsorUndoExpireJob?.cancel()
            scheduledUndoExpiresAtMs = undo.expiresAtElapsedMs
            val remainingMs = (undo.expiresAtElapsedMs - sleepTimerClockMs()).coerceAtLeast(1L)
            sponsorUndoExpireJob = scope.launch {
                delay(remainingMs)
                if (sponsorBlockController.expireUndoIfNeeded(sleepTimerClockMs())) {
                    publishSponsorBlockState()
                }
            }
        }
    }

    private fun evaluateSponsorBlock(engineState: EnginePlaybackState) {
        if (!sponsorBlockEnabled) return
        val action = sponsorBlockController.onPositionUpdate(
            positionMs = engineState.positionMs,
            durationMs = engineState.durationMs,
            isPlaying = engineState.isPlaying,
            enabled = sponsorBlockEnabled,
            skipMode = sponsorBlockSkipMode,
            nowElapsedMs = sleepTimerClockMs(),
        )
        publishSponsorBlockState()
        if (action is SponsorBlockAction.SeekTo) {
            PlaybackDebugTrace.record("Host") {
                "sponsorAutoSkip bvid=$loadedBvid cid=$loadedCid cat=${action.segment.category.apiName} to=${action.targetMs}"
            }
            engineInstance?.seekTo(action.targetMs)
        }
    }

    private fun cancelStreamRefreshJobs() {
        cancelNextItemPrefetch()
        clearPendingNetworkRecovery()
        pageSwitchJob?.cancel()
        pageSwitchJob = null
        streamRefreshJob?.cancel()
        streamRefreshJob = null
        refreshingBvid = null
        proactiveRefreshJob?.cancel()
        proactiveRefreshJob = null
        proactiveRefreshTargetEpochMs = 0L
    }

    fun togglePlayPause() {
        val item = miniItem
        if (item != null && (snapshot.value.error != null || engineInstance?.state?.value?.failure != null)) {
            val preservedCid = loadedCid.takeIf { it > 0L && loadedBvid == item.bvid } ?: snapshot.value.cid
            mutableSnapshot.update { it.copy(playWhenReady = true, error = null) }
            loadMiniItem(item, refresh = true, targetCid = preservedCid)
            return
        }
        if (item != null && !ownsSource(item.bvid)) {
            mutableSnapshot.update { it.copy(playWhenReady = !it.playWhenReady) }
            return
        }
        val engine = engineInstance ?: return
        val state = engine.state.value
        if (state.isEnded) {
            if (backgroundPlaybackEnabled) ensureServiceConnected()
            engine.seekTo(0L)
            engine.play()
        } else if (state.playWhenReady) {
            clearPendingNetworkRecovery()
            engine.pause()
        } else {
            if (backgroundPlaybackEnabled) ensureServiceConnected()
            engine.play()
        }
        syncProgressFromPlayer()
        val updated = engine.state.value
        val resolvedPlayWhenReady = updated.playWhenReady && !updated.isEnded
        mutableSnapshot.update { current ->
            if (current.active && current.playWhenReady != resolvedPlayWhenReady) {
                current.copy(
                    isPlaying = updated.isPlaying,
                    playWhenReady = resolvedPlayWhenReady,
                )
            } else {
                current
            }
        }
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
        val startedNow = loadedBvid.isNotEmpty() && engineState.hasStartedPlayback
        if (hasStartedLoadedVideo != startedNow) {
            hasStartedLoadedVideo = startedNow
        }
        mutableSnapshot.update { current ->
            if (!ownsSource(current.bvid)) {
                current
            } else {
                current.copy(
                    isPlaying = engineState.isPlaying,
                    playWhenReady = engineState.playWhenReady && !engineState.isEnded,
                    positionMs = engineState.positionMs.coerceAtLeast(0L),
                    durationMs = engineState.durationMs.coerceAtLeast(0L),
                    videoWidth = engineState.videoWidth.takeIf { it > 0 && engineState.videoHeight > 0 } ?: current.videoWidth,
                    videoHeight = engineState.videoHeight.takeIf { it > 0 && engineState.videoWidth > 0 } ?: current.videoHeight,
                    pixelWidthHeightRatio = if (engineState.videoWidth > 0 && engineState.videoHeight > 0) {
                        engineState.pixelWidthHeightRatio
                    } else {
                        current.pixelWidthHeightRatio
                    },
                    error = engineState.failure ?: current.error,
                )
            }
        }
        evaluateSponsorBlock(engineState)
        if (!engineState.isEnded && (engineState.isPlaying || engineState.playWhenReady)) {
            reconcileProactiveRefreshOnActive()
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
        if (backgroundPlaybackEnabled && loadedBvid.isNotEmpty()) {
            ensureServiceConnected()
        }
        val timer = mutableSleepTimer.value
        if (timer is SleepTimerState.Countdown) {
            val remainingMs = timer.remainingMillis(sleepTimerClockMs()) ?: 0L
            if (remainingMs <= 0L) {
                onSleepTimerExpired(timer.endAtElapsedMs)
            } else {
                scheduleSleepTimerCountdown(timer, remainingMs)
            }
        }
        engineInstance?.foreground()
        val pendingNet = pendingNetRecovery
        if (pendingNet != null && pendingNet.second == sessionEpoch && loadedBvid == pendingNet.first) {
            clearPendingNetworkRecovery()
            refreshActiveStream()
        } else {
            reconcileProactiveRefreshOnActive()
        }
        syncProgressFromPlayer()
    }

    fun pauseForCover() {
        clearPendingNetworkRecovery()
        if (miniItem != null) mutableSnapshot.update { it.copy(playWhenReady = false) }
        engineInstance?.pauseForCover()
        syncProgressFromPlayer()
    }

    private fun reportWatchProgress(bvid: String, positionMs: Long, durationMs: Long, completed: Boolean) {
        val snap = mutableSnapshot.value.takeIf { it.bvid == bvid }
        val safeDur = durationMs.coerceAtLeast(0L).takeIf { it > 0L } ?: snap?.durationMs?.coerceAtLeast(0L) ?: 0L
        val safePos = if (completed && safeDur > 0L) safeDur else positionMs.coerceAtLeast(0L)
        onWatchProgress(bvid, snap?.creatorId ?: 0L, snap?.title.orEmpty(), safePos, safeDur, completed || (safeDur > 0L && safePos >= (safeDur * 0.88).toLong()))
    }

    private fun saveEndedPosition(bvid: String, cid: Long) {
        if (bvid.isEmpty() || cid <= 0L) return
        reportWatchProgress(bvid, 0L, 0L, completed = true)
        positions.save(PlaybackProgressEntity(bvid, cid, 0L, 0L, System.currentTimeMillis()))
    }

    private fun saveSnapshotPosition(bvid: String, cid: Long, positionMs: Long, durationMs: Long) {
        if (bvid.isEmpty() || cid <= 0L) return
        val safePos = positionMs.coerceAtLeast(0L); val safeDur = durationMs.coerceAtLeast(0L)
        reportWatchProgress(bvid, safePos, safeDur, completed = false)
        positions.save(PlaybackProgressEntity(bvid, cid, safePos, safeDur, System.currentTimeMillis()))
    }

    private fun PlaybackSource?.isLocalDownload(): Boolean {
        val dash = this as? PlaybackSource.Dash ?: return false
        return dash.video.isNotEmpty() && dash.video.all { track ->
            track.urls.isNotEmpty() && track.urls.all { it.startsWith("file:", ignoreCase = true) }
        }
    }

    private fun savePosition() {
        val engine = engineInstance ?: return
        if (!ownsSource(engine.currentMediaId) || loadedCid <= 0L || engine.currentSource == null) return
        val s = engine.refreshPositionSnapshot()
        val safeDur = s.durationMs.coerceAtLeast(0L)
        reportWatchProgress(loadedBvid, s.positionMs, safeDur, completed = s.isEnded)
        positions.save(PlaybackProgressEntity(loadedBvid, loadedCid, (if (s.isEnded) 0L else s.positionMs).coerceAtLeast(0L), safeDur, System.currentTimeMillis()))
    }

    /** 切换新视频源前的轻量收尾：保存进度并解除过渡静音，但不先停机清空媒体项，避免后台前台服务掉活。 */
    private fun prepareForSourceSwitch(nextBvid: String = "") {
        sessionEpoch += 1
        cancelStreamRefreshJobs()
        clearChaptersState()
        clearSponsorBlockState()
        if (pendingSeekTarget?.first != nextBvid) {
            pendingSeekTarget = null
        }
        aspectSession = aspectSession.clearIfNotMatching(nextBvid)
        hasStartedLoadedVideo = false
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
        sessionEpoch += 1
        cancelStreamRefreshJobs()
        clearChaptersState()
        clearSponsorBlockState()
        hasStartedLoadedVideo = false
        activePages = emptyList()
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
        sessionEpoch += 1
        pendingRouteSyncBvid = null
        pendingSeekTarget = null
        mutablePinnedMiniBvid.value = null
        clearSleepTimerInternal()
        aspectSession = aspectSession.clearOverride()
        leaveMiniQueue()
        cancelStreamRefreshJobs()
        clearChaptersState()
        clearSponsorBlockState()
        if (loadedBvid.isNotEmpty()) {
            savePosition()
        }
        loadedBvid = ""
        loadedCid = 0L
        activePages = emptyList()
        loadedSource = null
        loadedRevision = null
        hasStartedLoadedVideo = false
        clearCachedResolved()
        engineInstance?.stopAndReset()
        restoreTransitionMute()
        releaseServiceConnection()
        mutableSnapshot.value = ActivePlaybackSnapshot()
    }

    fun debugSeekNearEnd(offsetMs: Long = 500L): Boolean {
        val engine = engineInstance ?: return false
        val state = engine.refreshPositionSnapshot()
        if (state.durationMs <= 0L) return false
        val target = (state.durationMs - offsetMs.coerceAtLeast(0L)).coerceAtLeast(0L)
        engine.seekTo(target)
        return true
    }

    fun playerDiagnosticsReport(): com.smdaf.app.domain.PlayerDiagnosticsReport {
        val snap = mutableSnapshot.value
        val engine = engineInstance
        val st = engine?.state?.value
        val cachedCount = synchronized(resolveCacheLock) { resolvedCache.size }
        val activeEngine = engine?.engineType ?: selectedEngineType
        val playbackState = when {
            !snap.active && engine == null -> "空闲"
            !st?.failure.isNullOrBlank() || !snap.error.isNullOrBlank() -> "异常"
            st?.isEnded == true -> "已结束"
            st?.isBuffering == true -> "缓冲中"
            st?.isPlaying == true || snap.isPlaying -> "播放中"
            snap.playWhenReady -> "准备起播"
            else -> "已暂停"
        }
        val resolution = if (snap.videoWidth > 0 && snap.videoHeight > 0) {
            "${snap.videoWidth}×${snap.videoHeight}"
        } else {
            ""
        }
        val posMs = st?.positionMs ?: snap.positionMs
        val durMs = st?.durationMs ?: snap.durationMs
        val positionLabel = if (durMs > 0L) {
            "${com.smdaf.app.feature.video.player.ui.playerTime(posMs)} / ${com.smdaf.app.feature.video.player.ui.playerTime(durMs)}"
        } else {
            ""
        }
        val modes = buildList {
            add(if (inBackground) "后台" else "前台")
            if (mutablePinnedMiniBvid.value != null) add("小窗活跃")
            if (frameInterpolationEnabled && activeEngine == PlayerEngineType.MEDIA3) add("60fps补帧")
        }.joinToString(" · ")
        val queueAndCache = "队列 ${latestQueueItems.size} 项 · 解析缓存 $cachedCount 项"
        val err = st?.failure?.takeIf { it.isNotBlank() } ?: snap.error?.takeIf { it.isNotBlank() }
        return com.smdaf.app.domain.PlayerDiagnosticsReport(
            engineLabel = activeEngine.shortLabel,
            playbackState = playbackState,
            resolution = resolution,
            positionLabel = positionLabel,
            surfaceAndMode = modes,
            queueAndCacheSummary = queueAndCache,
            lastError = err,
            recentEvents = PlaybackDebugTrace.recentEvents(80),
        )
    }

    fun debugSummary(): String {
        val snap = mutableSnapshot.value
        val engine = engineInstance
        val st = engine?.state?.value
        val cachedKeys = synchronized(resolveCacheLock) { resolvedCache.keys.toList() }
        return "engine=${engine?.engineType ?: selectedEngineType} loaded=$loadedBvid(cid=$loadedCid) " +
            "pinnedMini=${mutablePinnedMiniBvid.value} inBg=$inBackground " +
            "snap=[bvid=${snap.bvid} playing=${snap.isPlaying} pwr=${snap.playWhenReady} pos=${snap.positionMs}/${snap.durationMs} err=${snap.error}] " +
            "state=[playing=${st?.isPlaying} buf=${st?.isBuffering} ended=${st?.isEnded} pos=${st?.positionMs}/${st?.durationMs} fail=${st?.failure}] " +
            "queue=${latestQueueItems.map { it.bvid }} cached=$cachedKeys prefetch=$nextPrefetchBvid"
    }

    companion object {
        private const val MAX_RESOLVED_CACHE = 8
        private const val NEXT_PREFETCH_DELAY_MS = 1_000L
        private const val CHAPTERS_LOAD_TIMEOUT_MS = 6_000L
        private const val SPONSOR_BLOCK_LOAD_TIMEOUT_MS = 6_000L
        private const val BG_RECOVERY_WAKELOCK_TIMEOUT_MS = 90_000L
    }
}

private fun ActivePlaybackSnapshot.toPlaylistItem() = PlaylistItem(
    bvid = bvid,
    title = title,
    creatorName = creatorName,
    creatorId = creatorId,
    coverUrl = coverUrl,
    publishedAtEpochSeconds = publishedAtEpochSeconds,
)

private fun ActivePlaybackSnapshot.toEngineMetadata(): EngineMediaMetadata =
    EngineMediaMetadata(
        title = title,
        creatorName = creatorName,
        coverUrl = coverUrl,
    )

/**
 * 计算同步给播放内核的队列条目：
 * - 若当前播放视频不在队列中，返回空列表（只播放当前单视频）；
 * - 当开启「播完当前视频」定时或当前视频仍有后续分 P 时，截断当前项之后的队列条目，
 *   防止 Media3 原生队列提前自动切到下一视频，保证 Media3 与 libmpv 双内核行为完全一致。
 */
internal fun filterQueueForEngineSync(
    items: List<PlaylistItem>,
    loadedBvid: String,
    truncateAfterCurrent: Boolean,
): List<PlaylistItem> {
    if (loadedBvid.isBlank()) return emptyList()
    val currentIdx = items.indexOfFirst { it.bvid == loadedBvid }
    if (currentIdx < 0) return emptyList()
    return if (truncateAfterCurrent) items.subList(0, currentIdx + 1) else items
}
