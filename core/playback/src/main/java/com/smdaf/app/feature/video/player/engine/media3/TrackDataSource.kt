package com.smdaf.app.feature.video.player.engine.media3

import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceInputStream
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import com.smdaf.app.data.bilibili.PlaybackSource
import com.smdaf.app.feature.video.player.PlaybackRuntime
import com.smdaf.app.feature.video.player.engine.EngineMediaMetadata
import com.smdaf.app.feature.video.player.engine.rife.TrackInput
import com.smdaf.app.feature.video.player.stream.CdnRoutes
import com.smdaf.app.feature.video.player.stream.StreamMimeTypes
import com.smdaf.app.feature.video.player.stream.audioMimeType

/** 播放与原片下载共用请求头和磁盘缓存，独立下载只读取已有的缓存片段。 */
@OptIn(UnstableApi::class)
internal class TrackDataSource(
    source: PlaybackSource,
    private val runtime: PlaybackRuntime? = null,
    routes: CdnRoutes? = null,
    override val metadata: EngineMediaMetadata = EngineMediaMetadata(),
) : TrackInput {
    override val audio = (source as? PlaybackSource.Dash)?.audio
        ?.filter { it.urls.isNotEmpty() }
        ?.maxWithOrNull(compareBy({ it.audioMimeType == StreamMimeTypes.AUDIO_AAC }, { it.bandwidth }))

    private val http: DataSource.Factory = if (runtime != null) {
        OkHttpMediaDataSource.Factory(
            callFactory = runtime.mediaHttpClient,
            onHostSuccess = runtime.cdnHealth::recordSuccess,
            onHostFailure = runtime.cdnHealth::recordFailure,
        ).setDefaultRequestProperties(source.headers)
    } else {
        DefaultHttpDataSource.Factory()
            .setDefaultRequestProperties(source.headers)
            .setConnectTimeoutMs(5_000)
            .setReadTimeoutMs(12_000)
    }
    private val upstream = if (routes == null) http else ResolvingDataSource.Factory(http) { spec ->
        val primary = spec.uri.toString()
        val current = routes.current(primary)
        if (current == primary) spec else spec.withUri(current.toUri())
    }

    fun data(write: Boolean = true) = runtime?.mediaCache?.wrapUpstream(upstream, write) ?: upstream

    override fun openTrack(url: String) =
        DataSourceInputStream(data(write = false).createDataSource(), DataSpec(url.toUri()))
}
