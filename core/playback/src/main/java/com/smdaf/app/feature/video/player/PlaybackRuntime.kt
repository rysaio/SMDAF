package com.smdaf.app.feature.video.player

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import com.smdaf.app.data.bilibili.CdnHealthTracker
import com.smdaf.app.data.bilibili.CdnRouteOptimizer
import com.smdaf.app.data.bilibili.OkHttpCdnUrlProbe
import com.smdaf.app.data.bilibili.buildBilibiliDns
import com.smdaf.app.domain.DeviceCodecReport
import com.smdaf.app.feature.video.player.engine.media3.VideoMediaCache
import com.smdaf.app.feature.video.player.stream.VideoDeviceCapabilities
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

@OptIn(UnstableApi::class)
class PlaybackRuntime(context: Context) {
    private val appContext = context.applicationContext

    internal val mediaHttpClient: OkHttpClient = OkHttpClient.Builder()
        .dns(buildBilibiliDns())
        .connectionPool(ConnectionPool(24, 5, TimeUnit.MINUTES))
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .writeTimeout(12, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .followRedirects(true)
        .followSslRedirects(false)
        .pingInterval(30, TimeUnit.SECONDS)
        .build()

    val backgroundScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val cdnHealth = CdnHealthTracker()

    val cdnOptimizer = CdnRouteOptimizer(
        health = cdnHealth,
        probe = OkHttpCdnUrlProbe(mediaHttpClient),
        probeScope = backgroundScope,
    )

    val mediaCache = VideoMediaCache(appContext)

    init {
        backgroundScope.launch { runCatching { mediaCache.ensureReady() } }
    }

    val deviceCapabilities: VideoDeviceCapabilities by lazy {
        VideoDeviceCapabilities.detect(appContext)
    }

    val deviceCodecReport: DeviceCodecReport by lazy {
        deviceCapabilities.toDeviceCodecReport()
    }

    internal val bandwidthMeter: DefaultBandwidthMeter by lazy {
        // 预留高码率初始带宽估算（50 Mbps），避免冷启动阶段因保守初值将 1080P60/4K/未来高码率外站流压低至低画质
        DefaultBandwidthMeter.Builder(appContext)
            .setInitialBitrateEstimate(INITIAL_BITRATE_ESTIMATE_BPS)
            .build()
    }

    companion object {
        private const val INITIAL_BITRATE_ESTIMATE_BPS = 50_000_000L
    }
}
