package com.smdaf.app.feature.video.player

import android.content.ComponentName
import android.content.Context
import android.view.LayoutInflater
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
 * 应用级单一可复用播放宿主：
 * - 懒创建并复用唯一 `PlaybackSession`（及其 `ExoPlayer`），消除点视频卡进播放页首帧构造耗时；
 * - 使用 Jetpack Compose 官方 `movableContentOf` 托管 `TextureView` `PlayerView`，
 *   在全屏 `VideoScreen` 与底栏 `MiniPlayerBar` 之间无缝迁移不断播、不黑屏；
 * - 开启后台播放时通过 `MediaController` 绑定 [PlaybackService]，由 Media3 接管前台服务保活与系统媒体卡片。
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
    private val hasNextInQueue: () -> Boolean = { false },
    private val onPlayNextInQueue: () -> Boolean = { false },
) {
    private val appContext = context.applicationContext
    private var sessionInstance: PlaybackSession? = null
    private var sessionPlayerInstance: QueueAwareMediaSessionPlayer? = null
    private var loadedBvid by mutableStateOf("")
    private var loadedCid = 0L
    private val positions = PlaybackPositions(
        scope,
        read = progressDao::get,
        write = progressDao::upsert,
    )
    private var attachedTexture: TextureView? = null
    private var miniItem: PlaylistItem? by mutableStateOf(null)
    private var miniLoad: Job? = null
    private var loadedSource: PlaybackSource? = null
    private var loadedRevision: Int? = null
    private var inBackground = false
    val isInBackground: Boolean
        get() = inBackground
    private var backgroundPlaybackEnabled: Boolean = false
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

    internal val movablePlayerSurface: @Composable (Modifier, Int) -> Unit =
        movableContentOf { modifier, resizeMode ->
            val session = obtainSession()
            key(loadedBvid) {
                AndroidView(
                    factory = { ctx ->
                        val inflated = LayoutInflater.from(ctx)
                            .inflate(R.layout.view_exo_texture_player, null, false) as PlayerView
                        inflated.apply {
                            useController = false
                            artworkDisplayMode = PlayerView.ARTWORK_DISPLAY_MODE_OFF
                            setKeepContentOnPlayerReset(false)
                            this.resizeMode = resizeMode
                            this.player = session.player
                        }
                    },
                    update = { view ->
                        attachedTexture = view.videoSurfaceView as? TextureView
                        if (view.player !== session.player) view.player = session.player
                        if (view.resizeMode != resizeMode) view.resizeMode = resizeMode
                    },
                    onRelease = { view ->
                        if (attachedTexture === view.videoSurfaceView) attachedTexture = null
                        view.player = null
                    },
                    modifier = modifier,
                )
            }
        }

    fun freezeAndStop(bvid: String): ImageBitmap? {
        if (!ownsSource(bvid)) return null
        pauseForCover()
        val frame = if (sessionInstance?.hasRenderedFirstFrame == true) {
            attachedTexture?.bitmap?.asImageBitmap()
        } else null
        stopAndClear()
        return frame
    }

    internal fun obtainSession(): PlaybackSession {
        sessionInstance?.let { return it }
        return PlaybackSession(appContext, runtime).also { created ->
            created.allowBackgroundPlayback = backgroundPlaybackEnabled
            created.setPlayerVolume(if (mutedForTransition) 0f else playerVolume)
            created.setVolumeEqualizerEnabled(volumeEqualizerEnabled)
            created.setDefaultPlaybackSpeed(defaultPlaybackSpeed, applyImmediately = true)
            created.onPlaybackStarted = ::notifyPlaybackStarted
            created.onPlaybackEnded = { if (loadedBvid.isNotEmpty()) onVideoEnded(loadedBvid) }
            created.player.addListener(syncListener)
            sessionInstance = created
        }
    }

    internal fun obtainMediaSessionPlayer(): Player {
        sessionPlayerInstance?.let { return it }
        return QueueAwareMediaSessionPlayer(
            player = obtainSession().player,
            canSkipNext = hasNextInQueue,
            onSkipNext = { onPlayNextInQueue() },
        ).also { sessionPlayerInstance = it }
    }

    fun currentMediaBvid(): String = mutableSnapshot.value.bvid.ifBlank { loadedBvid }

    fun canPlayNextInQueue(): Boolean = hasNextInQueue()

    fun playNextInQueue(): Boolean = onPlayNextInQueue()

    fun notifyQueueCommandsChanged() {
        sessionPlayerInstance?.notifyAvailableCommandsChanged()
    }

    fun replayCurrent(bvid: String): Boolean {
        if (!ownsSource(bvid)) return false
        val player = sessionInstance?.player ?: return false
        player.seekTo(0)
        player.play()
        syncProgressFromPlayer()
        return true
    }

    private fun notifyPlaybackStarted() {
        val bvid = loadedBvid
        if (bvid.isEmpty()) return
        val snap = mutableSnapshot.value.takeIf { it.bvid == bvid }
            ?: ActivePlaybackSnapshot(bvid = bvid)
        onVideoStarted(snap)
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
            sessionInstance?.updateMediaMetadata(latest.toMediaMetadata())
        }
    }

    internal suspend fun resumePosition(bvid: String, cid: Long): Long {
        if (ownsSource(bvid) && loadedCid == cid) return obtainSession().player.currentPosition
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
            session.updateMediaMetadata(currentMeta)
            if (autoPlay && canStartNow && !session.hasStartedPlayback) {
                session.player.play()
            }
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
        )
        if (!canStartNow) session.background()
        syncProgressFromPlayer()
        notifyQueueCommandsChanged()
    }

    internal fun ownsSource(bvid: String) = bvid.isNotEmpty() && loadedBvid == bvid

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
        // 切集加载网络流期间保持 ExoPlayer 与前台服务会话不断开，待新媒体源就绪后直接无缝替换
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
        notifyQueueCommandsChanged()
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

    private fun savePosition() {
        val player = sessionInstance?.player ?: return
        if (loadedBvid.isEmpty() || player.mediaItemCount == 0) return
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
        loadedBvid = ""
        loadedSource = null
        loadedRevision = null
        sessionInstance?.stopAndReset()
        if (mutedForTransition) {
            mutedForTransition = false
            sessionInstance?.setPlayerVolume(playerVolume)
        }
    }

    fun stopAndClear() {
        mutablePinnedMiniBvid.value = null
        leaveMiniQueue()
        clearLoadedSource()
        restoreTransitionMute()
        sessionInstance?.onExpiredUrlRefresh = null
        releaseServiceConnection()
        mutableSnapshot.value = ActivePlaybackSnapshot()
        notifyQueueCommandsChanged()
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
