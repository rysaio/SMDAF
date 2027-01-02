package com.smdaf.app.feature.video.player.engine

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.media3.common.Player
import com.smdaf.app.data.bilibili.PlaybackSource
import com.smdaf.app.data.bilibili.VideoDynamicRange
import com.smdaf.app.domain.PlayerAspectMode
import com.smdaf.app.domain.PlayerEngineType
import com.smdaf.app.domain.PlaylistItem
import com.smdaf.app.domain.VideoCodecPreference
import com.smdaf.app.domain.VideoDetail
import java.io.File
import java.net.URI
import kotlinx.coroutines.flow.StateFlow

internal const val LONG_PRESS_BOOST_SPEED = 2f
internal const val FIRST_FRAME_HEAL_POSITION_MS = 250L

internal fun resolveLongPressPlaybackSpeed(baseSpeed: Float, boosting: Boolean): Float =
    if (boosting) LONG_PRESS_BOOST_SPEED else baseSpeed.coerceIn(0.25f, 3f)

internal fun shouldShowPlayerControls(
    displayPlayer: Boolean,
    hasRenderedFirstFrame: Boolean,
    hasSource: Boolean,
    isTransitioningMediaItem: Boolean,
    playWhenReady: Boolean,
): Boolean = displayPlayer && (
    (hasRenderedFirstFrame && hasSource) ||
        (isTransitioningMediaItem && (hasSource || playWhenReady))
    )

internal fun shouldSelfHealRenderedFirstFrame(
    hasRenderedFirstFrame: Boolean,
    isReady: Boolean,
    isPlaying: Boolean,
    videoWidth: Int,
    videoHeight: Int,
    currentPositionMs: Long,
): Boolean = !hasRenderedFirstFrame &&
    isReady &&
    isPlaying &&
    videoWidth > 0 &&
    videoHeight > 0 &&
    currentPositionMs >= FIRST_FRAME_HEAL_POSITION_MS

internal fun playOnSourceLoad(sameVideo: Boolean, playWhenReady: Boolean, autoPlay: Boolean): Boolean =
    if (sameVideo) playWhenReady else autoPlay

/** 从已解析的 DASH 轨道元数据提前推断视频宽高，使 Surface 尺寸与竖屏全屏布局在首帧解码前即可精准就位。 */
internal fun inferInitialVideoDimensions(source: PlaybackSource?): Pair<Int, Int>? {
    val dash = source as? PlaybackSource.Dash ?: return null
    val track = dash.video.firstOrNull { it.width > 0 && it.height > 0 } ?: return null
    return track.width to track.height
}

internal fun PlaybackSource?.localDownloadUrl(): String? {
    val dash = this as? PlaybackSource.Dash ?: return null
    if (dash.video.isEmpty()) return null
    val allLocal = dash.video.all { track ->
        track.urls.isNotEmpty() && track.urls.all { it.startsWith("file:", ignoreCase = true) }
    }
    return if (allLocal) dash.video.first().urls.first() else null
}

internal fun PlaybackSource?.isLocalDownload(): Boolean = localDownloadUrl() != null

internal fun PlaybackSource?.localDownloadFile(): File? {
    val url = localDownloadUrl() ?: return null
    val path = runCatching { Uri.parse(url).path }.getOrNull()
        ?.takeIf { it.isNotBlank() }
        ?: runCatching { URI(url).path }.getOrNull()?.takeIf { it.isNotBlank() }
        ?: return null
    return File(path)
}

/**
 * 判断同一 `(bvid, cid)` 是否可直接复用当前健康播放流：
 * - MiniPlayer 展开或后台切集回前台新建 ViewModel（`revision <= 1`）时，只要当前流无错误，一律零中断复用；
 * - 仅在流已失败或显式触发刷新（`revision > 1 && revision != loadedRevision`）时重新 open。
 */
internal fun shouldReuseLoadedStream(
    sameVideo: Boolean,
    hasCurrentSource: Boolean,
    hasFailure: Boolean,
    revision: Int,
    loadedRevision: Int?,
): Boolean {
    if (!sameVideo || !hasCurrentSource || hasFailure) return false
    val explicitRefresh = revision > 1 && revision != loadedRevision
    return !explicitRefresh
}

@Immutable
internal data class VideoSurfaceSize(
    val widthPx: Float,
    val heightPx: Float,
)

/**
 * 纯几何视频画布尺寸计算（单一真值）：
 * 直接由容器尺寸、视频真实显示宽高比与 [PlayerAspectMode] 推导出底层视频表面精确像素矩形，
 * 避免依赖 Android View 层 `AspectRatioFrameLayout` 在 Compose `AndroidView` 中的异步重排。
 */
internal fun computeVideoSurfaceSize(
    containerWidthPx: Float,
    containerHeightPx: Float,
    videoAspectRatio: Float,
    aspectMode: PlayerAspectMode,
): VideoSurfaceSize {
    val cw = containerWidthPx.coerceAtLeast(1f)
    val ch = containerHeightPx.coerceAtLeast(1f)
    val containerRatio = cw / ch
    val sourceRatio = videoAspectRatio.takeIf { it.isFinite() && it > 0.01f } ?: containerRatio

    fun fitRatio(targetRatio: Float): VideoSurfaceSize = if (containerRatio > targetRatio) {
        VideoSurfaceSize(widthPx = ch * targetRatio, heightPx = ch)
    } else {
        VideoSurfaceSize(widthPx = cw, heightPx = cw / targetRatio)
    }

    fun coverRatio(targetRatio: Float): VideoSurfaceSize = if (containerRatio > targetRatio) {
        VideoSurfaceSize(widthPx = cw, heightPx = cw / targetRatio)
    } else {
        VideoSurfaceSize(widthPx = ch * targetRatio, heightPx = ch)
    }

    return when (aspectMode) {
        PlayerAspectMode.FIT -> fitRatio(sourceRatio)
        PlayerAspectMode.FILL -> coverRatio(sourceRatio)
        PlayerAspectMode.RATIO_16_9 -> fitRatio(16f / 9f)
        PlayerAspectMode.RATIO_4_3 -> fitRatio(4f / 3f)
        PlayerAspectMode.STRETCH -> VideoSurfaceSize(widthPx = cw, heightPx = ch)
    }
}

/**
 * 全屏画面比例会话真值：
 * - 全局「默认画面比例」变更时立即生效并清除单视频覆盖；无关设置变动不干扰当前覆盖；
 * - 单视频在全屏内切换比例时按 bvid 绑定，退出再进全屏仍保留，切到其他视频自动回退全局默认。
 */
@Immutable
internal data class VideoAspectSessionState(
    val defaultMode: PlayerAspectMode = PlayerAspectMode.FIT,
    val overrideBvid: String = "",
    val overrideMode: PlayerAspectMode? = null,
) {
    fun resolve(activeBvid: String): PlayerAspectMode =
        if (overrideMode != null && activeBvid.isNotBlank() && activeBvid == overrideBvid) {
            overrideMode
        } else {
            defaultMode
        }

    fun withDefault(mode: PlayerAspectMode): VideoAspectSessionState =
        if (defaultMode == mode) this else VideoAspectSessionState(defaultMode = mode)

    fun withOverride(bvid: String, mode: PlayerAspectMode): VideoAspectSessionState =
        if (bvid.isBlank()) this else copy(overrideBvid = bvid, overrideMode = mode)

    fun clearOverride(): VideoAspectSessionState =
        if (overrideMode == null && overrideBvid.isEmpty()) this else VideoAspectSessionState(defaultMode = defaultMode)

    fun clearIfNotMatching(activeBvid: String): VideoAspectSessionState =
        if (overrideMode != null && activeBvid.isNotBlank() && overrideBvid != activeBvid) {
            clearOverride()
        } else {
            this
        }
}

@Immutable
internal data class EngineMediaMetadata(
    val title: String = "",
    val creatorName: String = "",
    val coverUrl: String = "",
    val pageNumber: Int = 0,
    val pageTitle: String = "",
) {
    companion object {
        val EMPTY = EngineMediaMetadata()
    }
}

internal enum class EngineTransitionReason {
    AUTO,
    SEEK,
}

/**
 * 内核无关的只读播放状态快照：
 * 供 `ActivePlaybackHost`、`NativeVideoPlayer` 与 `ui/PlayerControls` 统一消费，彻底切断 UI 对具体内核实现的依赖。
 */
@Immutable
internal data class EnginePlaybackState(
    val engineType: PlayerEngineType = PlayerEngineType.MEDIA3,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val bufferedMs: Long = 0L,
    val isPlaying: Boolean = false,
    val playWhenReady: Boolean = false,
    val isBuffering: Boolean = false,
    val isEnded: Boolean = false,
    val isSeekable: Boolean = false,
    val playbackSpeed: Float = 1f,
    val isLongPressBoosting: Boolean = false,
    val hasRenderedFirstFrame: Boolean = false,
    val surfaceRenderEpoch: Int = 0,
    val isTransitioningMediaItem: Boolean = false,
    val hasStartedPlayback: Boolean = false,
    val qualities: List<String> = emptyList(),
    val preferredQuality: String? = null,
    val currentQualityLabel: String? = null,
    val activeVideoCodecLabel: String? = null,
    val activeVideoDynamicRange: VideoDynamicRange = VideoDynamicRange.SDR,
    val activeVideoFrameRate: Float = 0f,
    val outputFrameRate: Float = 0f,
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val pixelWidthHeightRatio: Float = 1f,
    val failure: String? = null,
) {
    /** 用于协商屏幕刷新率的目标帧率。 */
    val effectiveOutputFrameRate: Float
        get() = outputFrameRate.takeIf { it.isFinite() && it > 0f } ?: activeVideoFrameRate

    val displayAspectRatio: Float
        get() {
            if (videoWidth <= 0 || videoHeight <= 0) return 0f
            val par = pixelWidthHeightRatio.takeIf { it.isFinite() && it > 0f } ?: 1f
            return (videoWidth.toFloat() * par) / videoHeight.toFloat()
        }

    val isPortraitVideo: Boolean
        get() = videoHeight > videoWidth * pixelWidthHeightRatio

    val isActivelyPlaying: Boolean
        get() = playWhenReady && !isEnded && (isPlaying || isBuffering || hasStartedPlayback)
}

internal class PlaybackProgress {
    private var lastPositionMs: Long? = null
    var confirmed = false
        private set

    fun reset() {
        lastPositionMs = null
        confirmed = false
    }

    fun observe(positionMs: Long, playing: Boolean): Boolean {
        if (confirmed) return false
        val previous = lastPositionMs
        lastPositionMs = positionMs.takeIf { playing }
        confirmed = playing && previous != null && positionMs > previous
        return confirmed
    }
}

internal class EngineCallbacks {
    var onExpiredUrlRefresh: (() -> Unit)? = null
    var onPlaybackStarted: (() -> Unit)? = null
    var onPlaybackConfirmed: (() -> Unit)? = null
    var onPlaybackEnded: (() -> Unit)? = null
    var onMediaItemTransitioned: ((mediaId: String, reason: EngineTransitionReason) -> Unit)? = null
    var onSavePositionRequested: (() -> Unit)? = null
    var onNearEndSeek: (() -> Unit)? = null
    var onStateChanged: ((EnginePlaybackState) -> Unit)? = null
}

internal interface FrameInterpolationCapable {
    fun setFrameInterpolationEnabled(enabled: Boolean)
}

internal data class PlaybackSelection(
    val quality: String? = null,
    val audioQualityId: Int? = null,
    val rifeKey: String? = null,
)

internal interface PlaybackEngine {
    val rife: RifeCapable? get() = null
    val selection: PlaybackSelection
    val engineType: PlayerEngineType
    val state: StateFlow<EnginePlaybackState>
    val currentSource: PlaybackSource?
    val currentMediaId: String
    var allowBackgroundPlayback: Boolean
    var backgroundKeepVideoStream: Boolean
    val callbacks: EngineCallbacks

    fun open(
        source: PlaybackSource,
        startPositionMs: Long = 0L,
        autoPlay: Boolean = false,
        metadata: EngineMediaMetadata = EngineMediaMetadata.EMPTY,
        resetForNewVideo: Boolean = false,
        mediaId: String = "",
        selection: PlaybackSelection? = null,
    )

    fun attachResolvedSource(mediaId: String, source: PlaybackSource)

    /** 零中断原位热替换当前活跃流的签名 URL；返回 true 表示已完成无感续期，无需重建或重载播放器。 */
    fun refreshStreamUrlsInPlace(mediaId: String, source: PlaybackSource): Boolean = false

    fun updateMediaMetadata(metadata: EngineMediaMetadata, mediaId: String = currentMediaId)

    fun syncQueue(
        items: List<PlaylistItem>,
        resolveMedia: suspend (String) -> Pair<VideoDetail, PlaybackSource>,
        onDeferredResolved: (String, VideoDetail, PlaybackSource) -> Unit,
    )

    fun canReuseDeferredItem(mediaId: String): Boolean

    /** 在引擎原生播放列表中直接定位并切至指定条目（成功时零重建无缝切集）；不支持时返回 false 回退异步加载。 */
    fun seekToQueueItem(mediaId: String, autoPlay: Boolean = true): Boolean = false

    fun play()
    fun pause()
    fun seekTo(positionMs: Long)
    fun refreshPositionSnapshot(): EnginePlaybackState

    fun selectQuality(label: String?)
    fun setVideoCodecPreference(preference: VideoCodecPreference)
    fun setDefaultPlaybackSpeed(speed: Float, applyImmediately: Boolean = false)
    fun selectPlaybackSpeed(speed: Float)
    fun setLongPressBoost(active: Boolean)
    fun setLoopMode(singleLoop: Boolean, listLoop: Boolean)
    fun setPlayerVolume(volume: Float)
    fun setVolumeEqualizerEnabled(enabled: Boolean)

    fun background()
    fun foreground()
    fun pauseForCover()
    fun pauseAwaitingManualStart()
    fun stopAndReset()
    fun release()

    @Composable
    fun RenderSurface(
        modifier: Modifier,
        aspectMode: PlayerAspectMode,
        useTextureView: Boolean,
    )

    fun captureCurrentFrame(): ImageBitmap?

    fun mediaSessionPlayer(): Player
}
