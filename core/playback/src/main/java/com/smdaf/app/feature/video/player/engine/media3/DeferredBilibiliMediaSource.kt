package com.smdaf.app.feature.video.player.engine.media3

import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.source.CompositeMediaSource
import androidx.media3.exoplayer.source.MediaPeriod
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.upstream.Allocator
import com.smdaf.app.data.bilibili.PlaybackSource
import com.smdaf.app.domain.PlaybackDebugTrace
import com.smdaf.app.domain.VideoCodecPreference
import com.smdaf.app.domain.VideoDetail
import com.smdaf.app.feature.video.player.PlaybackRuntime
import com.smdaf.app.feature.video.player.engine.rife.cacheKey
import com.smdaf.app.feature.video.player.stream.rankedVideoTracks
import com.smdaf.app.feature.video.player.stream.selectTargetVideoTrack
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * 面向 Media3 原生播放列表的懒解析 B 站 `MediaSource`（标准 `CompositeMediaSource`）：
 * - 队列条目加入 Media3 `ExoPlayer` 时仅挂载本轻量源与元信息，不发网络请求；
 * - 仅在 Media3 即将预缓冲下一集或用户经系统播放弹窗/线控切至本集时，由 `MaskingMediaSource` 触发 `prepareSourceInternal`，
 *   在后台 IO 线程按需解析 `VideoDetail + PlaybackSource` 并挂接内部 DASH/Progressive 源；
 * - 解析期间播放器保持 `STATE_BUFFERING` 与 `playWhenReady = true`，不会落入 `STATE_ENDED`，保障后台无缝切集与前台服务保活。
 */
@OptIn(UnstableApi::class)
internal class DeferredBilibiliMediaSource(
    val bvid: String,
    initialMediaItem: MediaItem,
    private val runtime: PlaybackRuntime?,
    private val codecPreferenceProvider: () -> VideoCodecPreference,
    private val resolveScope: CoroutineScope,
    private val resolveMedia: suspend (String) -> Pair<VideoDetail, PlaybackSource>,
    private val onResolved: (String, VideoDetail, PlaybackSource, Media3SourceFactory, String?) -> Unit,
) : CompositeMediaSource<Void>() {
    @Volatile
    private var currentMediaItem: MediaItem = initialMediaItem
    private var childSource: MediaSource? = null
    private var acquiredDownloadKey: String? = null
    private var resolveJob: Job? = null
    private var resolveError: IOException? = null
    @Volatile
    private var released: Boolean = false

    override fun getMediaItem(): MediaItem = currentMediaItem

    override fun canUpdateMediaItem(mediaItem: MediaItem): Boolean =
        mediaItem.mediaId == bvid

    override fun updateMediaItem(mediaItem: MediaItem) {
        currentMediaItem = mediaItem.buildUpon().setTag(currentMediaItem.localConfiguration?.tag).build()
        childSource?.let { child ->
            if (child.canUpdateMediaItem(currentMediaItem)) {
                child.updateMediaItem(currentMediaItem)
            }
        }
    }

    override fun prepareSourceInternal(mediaTransferListener: TransferListener?) {
        super.prepareSourceInternal(mediaTransferListener)
        released = false
        resolveError = null
        val playbackHandler = Handler(checkNotNull(Looper.myLooper()))
        resolveJob?.cancel()
        resolveJob = resolveScope.launch(Dispatchers.IO) {
            val startMs = System.currentTimeMillis()
            PlaybackDebugTrace.record("Deferred") { "prepareStart bvid=$bvid" }
            var acquiredKey: String? = null
            var handoffPosted = false
            try {
                val (detail, source) = resolveMedia(bvid)
                val fullMetadata = detail.toMedia3Metadata()
                val factory = Media3SourceFactory(source, runtime)
                val codecPreference = codecPreferenceProvider()
                val matchedLocal = resolveLocalDownload(source, codecPreference)
                acquiredKey = matchedLocal?.first
                val child = if (matchedLocal != null) {
                    factory.download(matchedLocal.second, fullMetadata, bvid)
                } else {
                    factory.create(
                        excludedVideoMimeTypes = emptySet(),
                        codecPreference = codecPreference,
                        mediaMetadata = fullMetadata,
                        mediaId = bvid,
                    )
                }
                PlaybackDebugTrace.record("Deferred") {
                    "prepareResolved bvid=$bvid local=${acquiredKey != null} elapsedMs=${System.currentTimeMillis() - startMs}"
                }
                val keyForMain = acquiredKey
                handoffPosted = playbackHandler.post {
                    if (released || childSource != null) {
                        keyForMain?.let { runtime?.rifeTasks?.releaseSource(it) }
                        return@post
                    }
                    acquiredDownloadKey = keyForMain
                    currentMediaItem = currentMediaItem.buildUpon()
                        .setMediaMetadata(fullMetadata)
                        .setTag(source.loudness)
                        .build()
                    childSource = child
                    prepareChildSource(null, child)
                }
                if (!handoffPosted) {
                    keyForMain?.let { runtime?.rifeTasks?.releaseSource(it) }
                    return@launch
                }
                resolveScope.launch(Dispatchers.Main.immediate) {
                    if (!released) {
                        onResolved(bvid, detail, source, factory, keyForMain)
                    }
                }
            } catch (cancelled: CancellationException) {
                if (!handoffPosted) acquiredKey?.let { runtime?.rifeTasks?.releaseSource(it) }
                throw cancelled
            } catch (error: Exception) {
                if (!handoffPosted) acquiredKey?.let { runtime?.rifeTasks?.releaseSource(it) }
                PlaybackDebugTrace.record("Deferred") {
                    "prepareFailed bvid=$bvid elapsedMs=${System.currentTimeMillis() - startMs} err=${error.message}"
                }
                playbackHandler.post {
                    if (released) return@post
                    resolveError = IOException(error.message ?: "下一集加载失败", error)
                }
            }
        }
    }

    private fun resolveLocalDownload(
        source: PlaybackSource,
        codecPreference: VideoCodecPreference,
    ): Pair<String, File>? {
        val rt = runtime ?: return null
        val sources = rt.rifeTasks.sources.value
        if (sources.isEmpty()) return null
        val dash = source as? PlaybackSource.Dash ?: return null
        val target = dash.rankedVideoTracks(rt.deviceCapabilities, codecPreference)
            .selectTargetVideoTrack(null, rt.deviceCapabilities, codecPreference)
            ?: return null
        val key = target.cacheKey("$bvid:${dash.partId}")
        if (sources[key]?.let { it.ready && it.hasAudio } != true) return null
        val file = rt.rifeTasks.acquireSource(key) ?: return null
        return key to file
    }

    override fun maybeThrowSourceInfoRefreshError() {
        resolveError?.let { throw it }
        super.maybeThrowSourceInfoRefreshError()
    }

    override fun onChildSourceInfoRefreshed(
        childSourceId: Void?,
        mediaSource: MediaSource,
        newTimeline: Timeline,
    ) {
        refreshSourceInfo(newTimeline)
    }

    override fun createPeriod(
        id: MediaSource.MediaPeriodId,
        allocator: Allocator,
        startPositionUs: Long,
    ): MediaPeriod = checkNotNull(childSource).createPeriod(id, allocator, startPositionUs)

    override fun releasePeriod(mediaPeriod: MediaPeriod) {
        childSource?.releasePeriod(mediaPeriod)
    }

    override fun releaseSourceInternal() {
        released = true
        resolveJob?.cancel()
        resolveJob = null
        resolveError = null
        childSource = null
        acquiredDownloadKey?.let { runtime?.rifeTasks?.releaseSource(it) }
        acquiredDownloadKey = null
        super.releaseSourceInternal()
    }
}
