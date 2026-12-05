package com.smdaf.app.feature.video.player

import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.source.CompositeMediaSource
import androidx.media3.exoplayer.source.MediaPeriod
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.upstream.Allocator
import com.smdaf.app.data.bilibili.PlaybackSource
import com.smdaf.app.domain.PlaylistItem
import com.smdaf.app.domain.VideoDetail
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal const val CANONICAL_VIDEO_URI_PREFIX = "smdaf://video/"

internal fun PlaylistItem.toMediaMetadata(): MediaMetadata =
    MediaMetadata.Builder()
        .apply {
            if (title.isNotBlank()) setTitle(title)
            if (creatorName.isNotBlank()) setArtist(creatorName)
            if (coverUrl.isNotBlank()) setArtworkUri(coverUrl.toUri())
        }
        .build()

internal fun PlaylistItem.toQueueMediaItem(): MediaItem =
    MediaItem.Builder()
        .setMediaId(bvid)
        .setUri("$CANONICAL_VIDEO_URI_PREFIX$bvid")
        .setMediaMetadata(toMediaMetadata())
        .build()

internal fun VideoDetail.toMediaMetadata(): MediaMetadata =
    MediaMetadata.Builder()
        .apply {
            if (title.isNotBlank()) setTitle(title)
            if (creatorName.isNotBlank()) setArtist(creatorName)
            if (coverUrl.isNotBlank()) setArtworkUri(coverUrl.toUri())
        }
        .build()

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
    private val resolveScope: CoroutineScope,
    private val resolveMedia: suspend (String) -> Pair<VideoDetail, PlaybackSource>,
    private val onResolved: (String, VideoDetail, PlaybackSource) -> Unit,
) : CompositeMediaSource<Void>() {
    @Volatile
    private var currentMediaItem: MediaItem = initialMediaItem
    private var childSource: MediaSource? = null
    private var resolveJob: Job? = null
    private var resolveError: IOException? = null
    private var released: Boolean = false

    override fun getMediaItem(): MediaItem = currentMediaItem

    override fun canUpdateMediaItem(mediaItem: MediaItem): Boolean =
        mediaItem.mediaId == bvid

    override fun updateMediaItem(mediaItem: MediaItem) {
        currentMediaItem = mediaItem
        childSource?.let { child ->
            if (child.canUpdateMediaItem(mediaItem)) {
                child.updateMediaItem(mediaItem)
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
            try {
                val (detail, source) = resolveMedia(bvid)
                val fullMetadata = detail.toMediaMetadata()
                val child = PlaybackMediaSource(source, runtime).create(
                    excludedVideoMimeTypes = emptySet(),
                    mediaMetadata = fullMetadata,
                    mediaId = bvid,
                )
                resolveScope.launch(Dispatchers.Main.immediate) {
                    onResolved(bvid, detail, source)
                }
                playbackHandler.post {
                    if (released || childSource != null) return@post
                    currentMediaItem = currentMediaItem.buildUpon()
                        .setMediaMetadata(fullMetadata)
                        .build()
                    childSource = child
                    prepareChildSource(null, child)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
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
