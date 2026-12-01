package com.smdaf.app.feature.video.player

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import com.smdaf.app.data.bilibili.CdnHealthTracker
import com.smdaf.app.data.bilibili.CdnRouteOptimizer
import com.smdaf.app.data.bilibili.OkHttpCdnUrlProbe
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

@OptIn(UnstableApi::class)
class PlaybackRuntime(context: Context) {
    private val appContext = context.applicationContext

    internal val mediaHttpClient: OkHttpClient = OkHttpClient.Builder()
        .connectionPool(ConnectionPool(8, 2, TimeUnit.MINUTES))
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .writeTimeout(8, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .followRedirects(true)
        .followSslRedirects(false)
        .build()

    val cdnHealth = CdnHealthTracker()

    val cdnOptimizer = CdnRouteOptimizer(
        health = cdnHealth,
        probe = OkHttpCdnUrlProbe(mediaHttpClient),
    )

    val mediaCache = VideoMediaCache(appContext)

    internal val bandwidthMeter: DefaultBandwidthMeter by lazy {
        DefaultBandwidthMeter.Builder(appContext).build()
    }
}
