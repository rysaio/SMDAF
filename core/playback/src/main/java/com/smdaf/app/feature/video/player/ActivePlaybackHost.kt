package com.smdaf.app.feature.video.player

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.HandlerThread
import android.view.LayoutInflater
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.media3.ui.PlayerView
import com.google.common.util.concurrent.ListenableFuture
import com.smdaf.app.core.playback.R
import com.smdaf.app.data.bilibili.PlaybackSource
import com.smdaf.app.data.local.PlaybackProgressDao
import com.smdaf.app.data.local.PlaybackProgressEntity
import com.smdaf.app.domain.PlaylistItem
import com.smdaf.app.domain.VideoDetail
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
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
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val error: String? = null,
) {
    val active: Boolean
        get() = bvid.isNotBlank()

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
) {
    private val appContext = context.applicationContext
    private var sessionInstance: PlaybackSession? = null
    private var loadedBvid by mutableStateOf("")
    private var loadedCid = 0L
    private val positions = PlaybackPositions(
        scope,
        read = progressDao::get,
        write = progressDao::upsert,
    )
    private var activePlayerView: PlayerView? = null
    private var attachedSurfaceView: SurfaceView? = null
    private var attachedTexture: TextureView? = null
    private val pixelCopyHandler: Handler by lazy {
        val thread = HandlerThread("smdaf-pixel-copy").apply { start() }
        Handler(thread.looper)
    }
    private var miniItem: PlaylistItem? by mutableStateOf(null)
    private var miniLoad: Job? = null
    private var loadedSource: PlaybackSource? = null
    private var loadedRevision: Int? = null
    private var latestQueueItems: List<PlaylistItem> = emptyList()
    private var pendingRouteSyncBvid: String? = null
    private var suppressQueueSync: Boolean = false
    private val resolvedCache = object : LinkedHashMap<String, Pair<VideoDetail, PlaybackSource>>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<VideoDetail, PlaybackSource>>?): Boolean =
            size > MAX_RESOLVED_CACHE
    }
    private var inBackground = false
    val isInBackground: Boolean
        get() = inBackground
    private var backgroundPlaybackEnabled: Boolean = false
    private var singleLoopEnabled: Boolean = false
    private var listLoopEnabled: Boolean = false
    private var playerVolume: Float = 1f
    private var mutedForTransition: Boolean = false
    private var volumeEqualizerEnabled: Boolean = false
    private var defaultPlaybackSpeed: Float = 1f
    private var serviceConnection: ListenableFuture<MediaController>? = null

    private val mutableSnapshot = MutableStateFlow(ActivePlaybackSnapshot())
    val snapshot: StateFlow<ActivePlaybackSnapshot> = mutableSnapshot.asStateFlow()

    /** 当前处于活跃悬浮态的唯一 MiniPlayer 对应 bvid（严格保证同一时刻至多存在一个 MiniPlayer）。 */
    private val mutablePinnedMiniBvid = MutableStateFlow<String?>(null)
    val pinnedMiniBvid: StateFlow<String?> = mutablePinnedMiniBvid.asStateFlow()

    private val syncListener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            syncProgressFromPlayer()
            if ((!player.isPlaying && events.contains(Player.EVENT_IS_PLAYING_CHANGED)) ||
                events.contains(Player.EVENT_POSITION_DISCONTINUITY) || player.playbackState == Player.STATE_ENDED
            ) savePosition()
        }
    }

    /**
     * 主播放与全屏态使用 `SurfaceView` 直连 SurfaceFlinger HWC 视频图层：
     * - 完整保留 BT.709/BT.2020 色彩范围与 10-bit HDR/杜比视界硬件管线，避免 `TextureView` GPU 二次采样导致发灰与对比度下降；
     * - 原生支持 `Surface.setFrameRate()` 60fps 帧同步与更低功耗。
     */
    internal val movableSurfacePlayer: @Composable (Modifier, Int) -> Unit =
        movableContentOf { modifier, resizeMode ->
            val session = obtainSession()
            AndroidView(
                factory = { ctx ->
                    val inflated = LayoutInflater.from(ctx)
                        .inflate(R.layout.view_exo_surface_player, null, false) as PlayerView
                    inflated.apply {
                        useController = false
                        artworkDisplayMode = PlayerView.ARTWORK_DISPLAY_MODE_OFF
                        setKeepContentOnPlayerReset(false)
                        this.resizeMode = resizeMode
                        attachPlayerView(this, session.player)
                    }
                },
                update = { view ->
                    attachPlayerView(view, session.player)
                    if (view.resizeMode != resizeMode) view.resizeMode = resizeMode
                },
                onRelease = { view -> detachPlayerView(view) },
                modifier = modifier,
            )
        }

    /**
     * 悬浮圆角可拖动小窗及收起/展开过渡态专用 `TextureView`，与主 `SurfaceView` 经 `PlayerView.switchTargetView`
     * 无竞态平滑移交输出表面，兼顾高画质硬件直出与圆角小窗自由拖拽体验。
     */
    internal val movableTexturePlayer: @Composable (Modifier, Int) -> Unit =
        movableContentOf { modifier, resizeMode ->
            val session = obtainSession()
            AndroidView(
                factory = { ctx ->
                    val inflated = LayoutInflater.from(ctx)
                        .inflate(R.layout.view_exo_texture_player, null, false) as PlayerView
                    inflated.apply {
                        useController = false
                        artworkDisplayMode = PlayerView.ARTWORK_DISPLAY_MODE_OFF
                        setKeepContentOnPlayerReset(false)
                        this.resizeMode = resizeMode
                        attachPlayerView(this, session.player)
                    }
                },
                update = { view ->
                    attachPlayerView(view, session.player)
                    if (view.resizeMode != resizeMode) view.resizeMode = resizeMode
                },
                onRelease = { view -> detachPlayerView(view) },
                modifier = modifier,
            )
        }

    @Composable
    internal fun RenderPlayerSurface(
        modifier: Modifier,
        resizeMode: Int,
        useTextureView: Boolean = false,
    ) {
        if (useTextureView) {
            movableTexturePlayer(modifier, resizeMode)
        } else {
            movableSurfacePlayer(modifier, resizeMode)
        }
    }

    private fun attachPlayerView(view: PlayerView, player: ExoPlayer) {
        val previous = activePlayerView
        if (previous !== view) {
            if (previous != null) {
                PlayerView.switchTargetView(player, previous, view)
            } else {
                view.player = player
            }
            activePlayerView = view
        } else if (view.player !== player) {
            view.player = player
        }
        attachedSurfaceView = view.videoSurfaceView as? SurfaceView
        attachedTexture = view.videoSurfaceView as? TextureView
    }

    private fun detachPlayerView(view: PlayerView) {
        if (activePlayerView === view) {
            activePlayerView = null
            if (attachedSurfaceView === view.videoSurfaceView) attachedSurfaceView = null
            if (attachedTexture === view.videoSurfaceView) attachedTexture = null
            view.player = null
        }
    }

    fun freezeAndStop(bvid: String): ImageBitmap? {
        if (!ownsSource(bvid)) return null
        pauseForCover()
        val frame = captureCurrentFrame()
        stopAndClear()
        return frame
    }

    private fun captureCurrentFrame(): ImageBitmap? {
        if (sessionInstance?.hasRenderedFirstFrame != true) return null
        attachedTexture?.bitmap?.let { return it.asImageBitmap() }
        val surfaceView = attachedSurfaceView ?: return null
        val surface = surfaceView.holder?.surface ?: return null
        if (!surface.isValid || surfaceView.width <= 0 || surfaceView.height <= 0) return null
        val scale = minOf(1f, MAX_FREEZE_FRAME_EDGE_PX.toFloat() / maxOf(surfaceView.width, surfaceView.height))
        val targetW = (surfaceView.width * scale).toInt().coerceAtLeast(1)
        val targetH = (surfaceView.height * scale).toInt().coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
        val latch = CountDownLatch(1)
        var copyStatus = PixelCopy.ERROR_UNKNOWN
        return try {
            PixelCopy.request(
                surfaceView,
                bitmap,
                { result ->
                    copyStatus = result
                    latch.countDown()
                },
                pixelCopyHandler,
            )
            val completed = latch.await(PIXEL_COPY_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            if (completed && copyStatus == PixelCopy.SUCCESS) {
                bitmap.asImageBitmap()
            } else {
                null
            }
        } catch (_: Throwable) {
            null
        }
    }

    internal fun obtainSession(): PlaybackSession {
        sessionInstance?.let { return it }
        return PlaybackSession(appContext, runtime).also { created ->
            created.allowBackgroundPlayback = backgroundPlaybackEnabled
            created.setLoopMode(singleLoop = singleLoopEnabled, listLoop = listLoopEnabled)
            created.setPlayerVolume(if (mutedForTransition) 0f else playerVolume)
            created.setVolumeEqualizerEnabled(volumeEqualizerEnabled)
            created.setDefaultPlaybackSpeed(defaultPlaybackSpeed, applyImmediately = true)
            created.onPlaybackStarted = ::notifyPlaybackStarted
            created.onPlaybackEnded = { if (loadedBvid.isNotEmpty()) onVideoEnded(loadedBvid) }
            created.onMediaItemTransitioned = ::handleMediaItemTransition
            created.player.addListener(syncListener)
            sessionInstance = created
        }
    }

    fun replayCurrent(bvid: String): Boolean {
        if (!ownsSource(bvid)) return false
        val player = sessionInstance?.player ?: return false
        player.seekTo(0)
        player.play()
        syncProgressFromPlayer()
        return true
    }

    fun setLoopMode(singleLoop: Boolean, listLoop: Boolean) {
        singleLoopEnabled = singleLoop
        listLoopEnabled = listLoop
        sessionInstance?.setLoopMode(singleLoop = singleLoop, listLoop = listLoop)
    }

    /** 将最新播放队列同步至 Media3 原生播放列表，使系统媒体弹窗、锁屏与后台自动续播全部原生衔接。 */
    fun syncPlaybackQueue(items: List<PlaylistItem>) {
        latestQueueItems = items
        if (suppressQueueSync) return
        syncQueueToSession()
    }

    /** 显式导航到新视频或手动点选队列项时清除系统切集待同步标记，允许新页面按常规接管播放器。 */
    fun clearPendingRouteSync() {
        pendingRouteSyncBvid = null
    }

    fun hasPendingRouteSyncFor(bvid: String): Boolean =
        bvid.isNotBlank() && pendingRouteSyncBvid == bvid

    private fun syncQueueToSession() {
        val session = sessionInstance ?: return
        if (loadedBvid.isBlank() || latestQueueItems.isEmpty()) return
        session.syncQueue(latestQueueItems, ::createDeferredMediaSource)
    }

    private fun createDeferredMediaSource(item: PlaylistItem): MediaSource =
        DeferredBilibiliMediaSource(
            bvid = item.bvid,
            initialMediaItem = item.toQueueMediaItem(),
            runtime = runtime,
            resolveScope = scope,
            resolveMedia = { bvid -> loadMiniMedia(bvid, false) },
            onResolved = ::handleDeferredResolved,
        )

    private fun handleDeferredResolved(
        bvid: String,
        detail: VideoDetail,
        source: PlaybackSource,
    ) {
        resolvedCache[bvid] = detail to source
        if (loadedBvid != bvid) return
        loadedCid = detail.cid
        loadedSource = source
        loadedRevision = 1
        sessionInstance?.attachResolvedSource(bvid, source)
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

    private fun handleMediaItemTransition(nextBvid: String, reason: Int) {
        if (nextBvid.isBlank()) return
        val previousBvid = loadedBvid
        if (previousBvid.isNotEmpty() && previousBvid != nextBvid) {
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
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
        val resolved = resolvedCache[nextBvid]
        loadedBvid = nextBvid
        loadedCid = resolved?.first?.cid ?: 0L
        loadedSource = resolved?.second
        loadedRevision = 1
        pendingRouteSyncBvid = if (mutablePinnedMiniBvid.value == null) nextBvid else null
        if (resolved != null) {
            sessionInstance?.attachResolvedSource(nextBvid, resolved.second)
        }
        val queueItem = latestQueueItems.firstOrNull { it.bvid == nextBvid }
        val shouldPlay = when {
            inBackground -> backgroundPlaybackEnabled
            reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO -> shouldAutoPlayAutoTransition(nextBvid)
            else -> true
        }
        val player = sessionInstance?.player
        if (!shouldPlay) {
            sessionInstance?.pauseAwaitingManualStart()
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
            isPlaying = player?.isPlaying == true,
            playWhenReady = shouldPlay && (player?.playWhenReady ?: true),
            positionMs = player?.currentPosition?.coerceAtLeast(0L) ?: 0L,
            durationMs = player?.duration?.coerceAtLeast(0L) ?: 0L,
            error = null,
        )
        sessionInstance?.onExpiredUrlRefresh = {
            val targetItem = latestQueueItems.firstOrNull { it.bvid == nextBvid }
                ?: PlaylistItem(
                    bvid = nextBvid,
                    title = mutableSnapshot.value.title,
                    creatorName = mutableSnapshot.value.creatorName,
                    creatorId = mutableSnapshot.value.creatorId,
                    coverUrl = mutableSnapshot.value.coverUrl,
                    publishedAtEpochSeconds = mutableSnapshot.value.publishedAtEpochSeconds,
                )
            loadMiniItem(targetItem, refresh = true)
        }
        syncProgressFromPlayer()
        suppressQueueSync = true
        try {
            onQueueItemTransition(previousBvid, nextBvid, shouldPlay)
        } finally {
            suppressQueueSync = false
        }
    }

    private fun notifyPlaybackStarted() {
        val bvid = loadedBvid
        if (bvid.isEmpty()) return
        val snap = mutableSnapshot.value.takeIf { it.bvid == bvid }
            ?: ActivePlaybackSnapshot(bvid = bvid)
        onVideoStarted(snap)
        syncQueueToSession()
    }

    internal fun sessionOrNull(): PlaybackSession? = sessionInstance

    fun setPlayerVolume(volume: Float) {
        playerVolume = volume.coerceIn(0f, 1f)
        if (!mutedForTransition) {
            sessionInstance?.setPlayerVolume(playerVolume)
        }
    }

    /** 跳转新视频展开期间先静音旧视频，保留画面持续播放直到新画布完全覆盖。 */
    fun muteForTransition() {
        mutedForTransition = true
        sessionInstance?.setPlayerVolume(0f)
    }

    fun restoreTransitionMute() {
        if (!mutedForTransition) return
        mutedForTransition = false
        sessionInstance?.setPlayerVolume(playerVolume)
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
        sessionInstance?.setVolumeEqualizerEnabled(enabled)
    }

    fun setDefaultPlaybackSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.25f, 3f)
        if (defaultPlaybackSpeed == clamped) return
        defaultPlaybackSpeed = clamped
        sessionInstance?.setDefaultPlaybackSpeed(clamped, applyImmediately = true)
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
        backgroundPlaybackEnabled = enabled
        sessionInstance?.allowBackgroundPlayback = enabled
        if (!enabled) {
            releaseServiceConnection()
        } else if (sessionInstance != null) {
            ensureServiceConnected()
        }
    }

    private fun ensureServiceConnected() {
        if (serviceConnection != null) return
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
    ) {
        val cleanBvid = bvid.trim()
        if (cleanBvid.isBlank()) return
        val pendingSync = pendingRouteSyncBvid
        if (pendingSync != null) {
            if (cleanBvid == pendingSync) {
                pendingRouteSyncBvid = null
            } else if (loadedBvid == pendingSync) {
                // 系统切集刚切至新集且详情页路由正在追齐，忽略即将退场旧页面的延迟元信息回调，防止误清空活跃播放器
                return
            }
        }
        leaveMiniQueue()
        if (loadedBvid.isNotEmpty() && loadedBvid != cleanBvid) clearLoadedSource()
        mutableSnapshot.update { previous ->
            val current = if (previous.bvid == cleanBvid) previous else ActivePlaybackSnapshot()
            current.copy(
                bvid = cleanBvid,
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
            sessionInstance?.updateMediaMetadata(latest.toMediaMetadata(), mediaId = cleanBvid)
        }
    }

    internal suspend fun resumePosition(bvid: String, cid: Long): Long {
        if (ownsSource(bvid) && (loadedCid == cid || loadedCid == 0L)) return obtainSession().player.currentPosition
        return positions.resume(bvid, cid)
    }

    internal fun ensureSourceLoaded(
        bvid: String,
        cid: Long,
        resumePositionMs: Long,
        source: PlaybackSource,
        revision: Int,
        autoPlay: Boolean,
    ) {
        val session = obtainSession()
        if (backgroundPlaybackEnabled) {
            ensureServiceConnected()
        }
        val currentMeta = mutableSnapshot.value.takeIf { it.bvid == bvid }?.toMediaMetadata() ?: MediaMetadata.EMPTY
        val canStartNow = !inBackground || backgroundPlaybackEnabled
        // 若该视频已由 Media3 原生队列切入且 DeferredBilibiliMediaSource 正在播/缓冲，零中断直接承接
        val activeDeferredSameVideo = loadedBvid == bvid &&
            loadedCid == 0L &&
            session.player.currentMediaItem?.mediaId == bvid &&
            session.player.playbackState != Player.STATE_IDLE &&
            session.failure == null &&
            revision <= 1
        if (activeDeferredSameVideo) {
            loadedCid = cid
            loadedSource = source
            loadedRevision = revision
            if (pendingRouteSyncBvid == bvid) pendingRouteSyncBvid = null
            session.attachResolvedSource(bvid, source)
            session.updateMediaMetadata(currentMeta, mediaId = bvid)
            if (autoPlay && canStartNow && !session.player.playWhenReady) {
                session.player.play()
            }
            syncQueueToSession()
            syncProgressFromPlayer()
            return
        }
        val sameVideo = loadedBvid == bvid && loadedCid == cid
        val reuseStream = shouldReuseLoadedStream(
            sameVideo = sameVideo,
            hasCurrentSource = session.currentSource != null,
            hasFailure = session.failure != null,
            revision = revision,
            loadedRevision = loadedRevision,
        )
        if (reuseStream) {
            loadedRevision = revision
            session.updateMediaMetadata(currentMeta, mediaId = bvid)
            if (autoPlay && canStartNow && !session.hasStartedPlayback) {
                session.player.play()
            }
            syncQueueToSession()
            syncProgressFromPlayer()
            return
        }
        val position = if (sameVideo) session.player.currentPosition else {
            prepareForSourceSwitch()
            resumePositionMs
        }
        loadedBvid = bvid
        loadedCid = cid
        loadedSource = source
        loadedRevision = revision
        val shouldPlay = playOnSourceLoad(sameVideo, session.player.playWhenReady, autoPlay) && canStartNow
        session.open(
            source = source,
            startPositionMs = position,
            autoPlay = shouldPlay,
            mediaMetadata = currentMeta,
            resetForNewVideo = !sameVideo,
            mediaId = bvid,
        )
        if (!canStartNow) session.background()
        syncQueueToSession()
        syncProgressFromPlayer()
    }

    fun ownsSource(bvid: String) = bvid.isNotEmpty() && loadedBvid == bvid

    internal fun currentSourceFor(bvid: String): PlaybackSource? =
        if (ownsSource(bvid)) loadedSource ?: sessionInstance?.currentSource else null

    fun hasStartedVideo(bvid: String): Boolean =
        ownsSource(bvid) && sessionInstance?.hasStartedPlayback == true

    fun canShowMini(bvid: String) =
        miniItem?.bvid == bvid || hasStartedVideo(bvid)

    fun isAtEnd(bvid: String) =
        ownsSource(bvid) && sessionInstance?.player?.playbackState == Player.STATE_ENDED

    fun isActivelyPlaying(bvid: String): Boolean {
        if (!ownsSource(bvid)) return false
        val player = sessionInstance?.player ?: return false
        return player.playWhenReady &&
            player.playbackState != Player.STATE_IDLE &&
            player.playbackState != Player.STATE_ENDED
    }

    fun openMiniItem(item: PlaylistItem, autoPlay: Boolean) {
        leaveMiniQueue()
        if (loadedBvid.isNotEmpty() && loadedBvid != item.bvid) {
            savePosition()
        }
        sessionInstance?.onExpiredUrlRefresh = null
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

    private fun loadMiniItem(item: PlaylistItem, refresh: Boolean) {
        miniLoad?.cancel()
        miniLoad = scope.launch {
            try {
                val (detail, source) = loadMiniMedia(item.bvid, refresh)
                val position = resumePosition(detail.bvid, detail.cid)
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
                obtainSession().onExpiredUrlRefresh = { loadMiniItem(item, refresh = true) }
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
        sessionInstance?.onExpiredUrlRefresh = null
    }

    fun togglePlayPause() {
        val item = miniItem
        if (item != null && (snapshot.value.error != null || sessionInstance?.failure != null)) {
            mutableSnapshot.update { it.copy(playWhenReady = true, error = null) }
            loadMiniItem(item, refresh = true)
            return
        }
        if (item != null && !ownsSource(item.bvid)) {
            mutableSnapshot.update { it.copy(playWhenReady = !it.playWhenReady) }
            return
        }
        val session = sessionInstance ?: return
        val player = session.player
        if (player.playbackState == Player.STATE_ENDED) {
            player.seekTo(0)
            player.play()
        } else if (player.playWhenReady) {
            player.pause()
        } else {
            player.play()
        }
        syncProgressFromPlayer()
    }

    fun syncProgressFromPlayer() {
        val session = sessionInstance ?: return
        val player = session.player
        mutableSnapshot.update { current ->
            if (!ownsSource(current.bvid)) {
                current
            } else {
                current.copy(
                    isPlaying = player.isPlaying,
                    playWhenReady = player.playWhenReady && player.playbackState != Player.STATE_ENDED,
                    positionMs = player.currentPosition.coerceAtLeast(0L),
                    durationMs = player.duration.coerceAtLeast(0L),
                    error = session.failure ?: current.error,
                )
            }
        }
    }

    fun background() {
        inBackground = true
        savePosition()
        sessionInstance?.background()
        syncProgressFromPlayer()
    }

    fun foreground() {
        inBackground = false
        sessionInstance?.foreground()
        syncProgressFromPlayer()
    }

    fun pauseForCover() {
        if (miniItem != null) mutableSnapshot.update { it.copy(playWhenReady = false) }
        sessionInstance?.pauseForCover()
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
        val player = sessionInstance?.player ?: return
        if (loadedBvid.isEmpty() || loadedCid <= 0L || player.mediaItemCount == 0) return
        val position = if (player.playbackState == Player.STATE_ENDED) 0L else player.currentPosition
        val progress = PlaybackProgressEntity(
            bvid = loadedBvid, cid = loadedCid, positionMs = position.coerceAtLeast(0L),
            durationMs = player.duration.coerceAtLeast(0L), updatedAtEpochMillis = System.currentTimeMillis(),
        )
        positions.save(progress)
    }

    /** 切换新视频源前的轻量收尾：保存进度并解除过渡静音，但不先停机清空媒体项，避免后台前台服务掉活。 */
    private fun prepareForSourceSwitch() {
        if (loadedBvid.isEmpty()) return
        savePosition()
        loadedBvid = ""
        loadedCid = 0L
        loadedSource = null
        loadedRevision = null
        if (mutedForTransition) {
            mutedForTransition = false
            sessionInstance?.setPlayerVolume(playerVolume)
        }
    }

    private fun clearLoadedSource() {
        if (loadedBvid.isEmpty()) return
        savePosition()
        pendingRouteSyncBvid = null
        loadedBvid = ""
        loadedCid = 0L
        loadedSource = null
        loadedRevision = null
        sessionInstance?.stopAndReset()
        if (mutedForTransition) {
            mutedForTransition = false
            sessionInstance?.setPlayerVolume(playerVolume)
        }
    }

    fun stopAndClear() {
        pendingRouteSyncBvid = null
        mutablePinnedMiniBvid.value = null
        leaveMiniQueue()
        clearLoadedSource()
        restoreTransitionMute()
        sessionInstance?.onExpiredUrlRefresh = null
        releaseServiceConnection()
        mutableSnapshot.value = ActivePlaybackSnapshot()
    }

    companion object {
        private const val MAX_RESOLVED_CACHE = 8
        private const val MAX_FREEZE_FRAME_EDGE_PX = 720
        private const val PIXEL_COPY_TIMEOUT_MS = 60L
    }
}

private fun ActivePlaybackSnapshot.toMediaMetadata(): MediaMetadata =
    MediaMetadata.Builder()
        .apply {
            if (title.isNotBlank()) setTitle(title)
            if (creatorName.isNotBlank()) setArtist(creatorName)
            if (coverUrl.isNotBlank()) setArtworkUri(coverUrl.toUri())
        }
        .build()
