package com.smdaf.app.feature.video.player

import android.content.Context
import android.view.LayoutInflater
import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.movableContentOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import com.smdaf.app.R
import com.smdaf.app.data.bilibili.PlaybackSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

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
    val isActivelyShowingVideo: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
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
 *   在全屏 `VideoScreen` 与底栏 `MiniPlayerBar` 之间无缝迁移不断播、不黑屏。
 */
@OptIn(UnstableApi::class)
class ActivePlaybackHost(
    context: Context,
    private val runtime: PlaybackRuntime,
) {
    private val appContext = context.applicationContext
    private var sessionInstance: PlaybackSession? = null
    private var loadedBvid: String = ""
    private var loadedSource: PlaybackSource? = null
    private var loadedRevision: Int = -1

    private val mutableSnapshot = MutableStateFlow(ActivePlaybackSnapshot())
    val snapshot: StateFlow<ActivePlaybackSnapshot> = mutableSnapshot.asStateFlow()

    private val syncListener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            syncProgressFromPlayer()
        }
    }

    internal val movablePlayerSurface: @Composable (Modifier, Int) -> Unit =
        movableContentOf { modifier, resizeMode ->
            val session = obtainSession()
            AndroidView(
                factory = { ctx ->
                    val inflated = LayoutInflater.from(ctx)
                        .inflate(R.layout.view_exo_texture_player, null, false) as PlayerView
                    inflated.apply {
                        useController = false
                        artworkDisplayMode = PlayerView.ARTWORK_DISPLAY_MODE_OFF
                        setKeepContentOnPlayerReset(true)
                        this.resizeMode = resizeMode
                        this.player = session.player
                    }
                },
                update = { view ->
                    if (view.player !== session.player) view.player = session.player
                    if (view.resizeMode != resizeMode) view.resizeMode = resizeMode
                },
                modifier = modifier,
            )
        }

    internal fun obtainSession(): PlaybackSession {
        sessionInstance?.let { return it }
        return PlaybackSession(appContext, runtime).also { created ->
            created.player.addListener(syncListener)
            sessionInstance = created
        }
    }

    internal fun sessionOrNull(): PlaybackSession? = sessionInstance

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
        mutableSnapshot.update { current ->
            val sameVideo = current.bvid == cleanBvid
            current.copy(
                bvid = cleanBvid,
                title = title.ifBlank { if (sameVideo) current.title else "" },
                creatorName = creatorName.ifBlank { if (sameVideo) current.creatorName else "" },
                creatorId = creatorId.takeIf { it > 0L } ?: if (sameVideo) current.creatorId else 0L,
                creatorAvatar = creatorAvatar.ifBlank { if (sameVideo) current.creatorAvatar else "" },
                coverUrl = coverUrl.ifBlank { if (sameVideo) current.coverUrl else "" },
                publishedAtEpochSeconds = publishedAtEpochSeconds.takeIf { it > 0L }
                    ?: if (sameVideo) current.publishedAtEpochSeconds else 0L,
                viewCount = viewCount.takeIf { it > 0L } ?: if (sameVideo) current.viewCount else 0L,
            )
        }
    }

    /**
     * 按 `bvid + source + revision` 幂等加载播放流：
     * 若从 MiniPlayer 展开回同一正在播放的视频，直接复用当前解码与进度，不中断播放。
     */
    internal fun ensureSourceLoaded(
        bvid: String,
        source: PlaybackSource,
        revision: Int,
        autoPlay: Boolean,
    ) {
        val session = obtainSession()
        val sameStream = loadedBvid == bvid &&
            loadedRevision == revision &&
            loadedSource == source &&
            session.currentSource == source &&
            session.failure == null
        if (sameStream) {
            if (autoPlay && !session.player.playWhenReady && session.player.playbackState != Player.STATE_ENDED) {
                session.player.play()
            }
            syncProgressFromPlayer()
            return
        }
        val shouldResetPosition = loadedBvid.isNotBlank() && loadedBvid != bvid
        loadedBvid = bvid
        loadedSource = source
        loadedRevision = revision
        session.open(
            source = source,
            resetPosition = shouldResetPosition,
            autoPlay = autoPlay,
        )
        syncProgressFromPlayer()
    }

    fun isCurrentlyPlayingOrReadyFor(bvid: String): Boolean {
        val session = sessionInstance ?: return false
        return loadedBvid == bvid && (session.isActivelyShowingVideo || session.playWhenReadyState)
    }

    fun togglePlayPause() {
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
            if (!current.active) {
                current
            } else {
                current.copy(
                    isPlaying = player.isPlaying,
                    playWhenReady = player.playWhenReady,
                    isActivelyShowingVideo = session.isActivelyShowingVideo,
                    positionMs = player.currentPosition.coerceAtLeast(0L),
                    durationMs = player.duration.coerceAtLeast(0L),
                )
            }
        }
    }

    fun background() {
        sessionInstance?.background()
        syncProgressFromPlayer()
    }

    fun foreground() {
        sessionInstance?.foreground()
        syncProgressFromPlayer()
    }

    fun pauseForCover() {
        sessionInstance?.pauseForCover()
        syncProgressFromPlayer()
    }

    fun stopAndClear() {
        loadedBvid = ""
        loadedSource = null
        loadedRevision = -1
        sessionInstance?.stopAndReset()
        mutableSnapshot.value = ActivePlaybackSnapshot()
    }
}
