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
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * 面向 Media3 原生播放列表的懒解析 `MediaSource`（标准 `CompositeMediaSource`）：
 * - 队列条目加入 Media3 `ExoPlayer` 时仅挂载本轻量源与元信息，不发网络请求；
 * - 仅在 Media3 即将预缓冲下一集或用户经系统播放弹窗/线控切至本集时，由 `MaskingMediaSource` 触发 `prepareSourceInternal`，
 *   在后台 IO 线程按需解析 `VideoDetail + PlaybackSource` 并挂接内部 DASH/Progressive 源；
 * - 解析期间播放器保持 `STATE_BUFFERING` 与 `playWhenReady = true`，不会落入 `STATE_ENDED`，保障后台无缝切集与前台服务保活。
 */
@OptIn(UnstableApi::class)
internal class DeferredBilibiliMediaSource(
    val mediaId: String,
    initialMediaItem: MediaItem,
    private val runtime: PlaybackRuntime?,
    private val codecPreferenceProvider: () -> VideoCodecPreference,
    private val resolveScope: CoroutineScope,
    private val resolveMedia: suspend (String) -> Pair<VideoDetail, PlaybackSource>,
    private val onResolved: (String, VideoDetail, PlaybackSource, Media3SourceFactory) -> Unit,
) : CompositeMediaSource<Void>() {
    @Volatile
    private var currentMediaItem: MediaItem = initialMediaItem
    private var childSource: MediaSource? = null
    private var resolveJob: Job? = null
    private var resolveError: IOException? = null
    @Volatile
    private var released: Boolean = false

    override fun getMediaItem(): MediaItem = currentMediaItem

    override fun canUpdateMediaItem(mediaItem: MediaItem): Boolean =
        mediaItem.mediaId == mediaId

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
            PlaybackDebugTrace.record("Deferred") { "prepareStart mediaId=$mediaId" }
            try {
                val (detail, source) = resolveMedia(mediaId)
                val fullMetadata = detail.toMedia3Metadata()
                val factory = Media3SourceFactory(source, runtime)
                val child = factory.create(
                    excludedVideoMimeTypes = emptySet(),
                    codecPreference = codecPreferenceProvider(),
                    mediaMetadata = fullMetadata,
                    mediaId = mediaId,
                )
                PlaybackDebugTrace.record("Deferred") {
                    "prepareResolved mediaId=$mediaId elapsedMs=${System.currentTimeMillis() - startMs}"
                }
                val handoffPosted = playbackHandler.post {
                    if (released || childSource != null) return@post
                    currentMediaItem = currentMediaItem.buildUpon()
                        .setMediaMetadata(fullMetadata)
                        .setTag(source.loudness)
                        .build()
                    childSource = child
                    prepareChildSource(null, child)
                }
                if (!handoffPosted) return@launch
                resolveScope.launch(Dispatchers.Main.immediate) {
                    if (!released) {
                        onResolved(mediaId, detail, source, factory)
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                PlaybackDebugTrace.record("Deferred") {
                    "prepareFailed mediaId=$mediaId elapsedMs=${System.currentTimeMillis() - startMs} err=${error.message}"
                }
                playbackHandler.post {
                    if (released) return@post
                    resolveError = IOException(error.message ?: "下一集加载失败", error)
                }
            }
        }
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
        super.releaseSourceInternal()
    }
}
