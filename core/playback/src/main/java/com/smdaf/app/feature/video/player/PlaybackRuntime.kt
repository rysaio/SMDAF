package com.smdaf.app.feature.video.player

import android.app.ActivityManager
import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import com.smdaf.app.data.bilibili.CdnHealthTracker
import com.smdaf.app.data.bilibili.CdnRouteOptimizer
import com.smdaf.app.data.bilibili.OkHttpCdnUrlProbe
import com.smdaf.app.data.bilibili.PlaybackSource
import com.smdaf.app.data.bilibili.buildBilibiliDns
import com.smdaf.app.domain.DeviceCodecReport
import com.smdaf.app.domain.RifeModel
import com.smdaf.app.domain.VideoDetail
import com.smdaf.app.feature.video.player.engine.RifeStorage
import com.smdaf.app.feature.video.player.engine.rife.RifeTasks
import com.smdaf.app.feature.video.player.engine.rife.downloads
import com.smdaf.app.feature.video.player.engine.rife.loadDownload
import com.smdaf.app.feature.video.player.stream.VideoDeviceCapabilities
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

data class DownloadedPlayback(
    val detail: VideoDetail,
    val source: PlaybackSource.Dash,
)

@OptIn(UnstableApi::class)
class PlaybackRuntime(context: Context, private val onFrameInterpolationDisabled: () -> Unit = {}) {
    private val appContext = context.applicationContext

    private val unsupportedReason = MutableStateFlow(
        appContext.getSystemService(ActivityManager::class.java)?.deviceConfigurationInfo?.reqGlEsVersion
            ?.takeIf { it in 1 until 0x30001 }?.let { "设备不支持 OpenGL ES 3.1" },
    )
    val frameInterpolationUnsupported = unsupportedReason.asStateFlow()

    internal fun disableFrameInterpolation(reason: String?) {
        if (reason != null) unsupportedReason.value = reason
        onFrameInterpolationDisabled()
    }

    internal val mediaHttpClient: OkHttpClient = OkHttpClient.Builder()
        .dns(buildBilibiliDns())
        .connectionPool(ConnectionPool(12, 2, TimeUnit.MINUTES))
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .writeTimeout(12, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .followRedirects(true)
        .followSslRedirects(false)
        .build()

    val backgroundScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val cdnHealth = CdnHealthTracker()

    val cdnOptimizer = CdnRouteOptimizer(
        health = cdnHealth,
        probe = OkHttpCdnUrlProbe(mediaHttpClient),
        probeScope = backgroundScope,
    )

    internal val rifeTasks = RifeTasks.get(appContext)
    val mediaCache = rifeTasks.playbackCache
    val rifeStorage: RifeStorage get() = rifeTasks
    val downloads = rifeTasks.downloads()

    suspend fun loadDownload(key: String): DownloadedPlayback? = rifeTasks.loadDownload(key)

    fun configureRife(enabled: Boolean, model: RifeModel) = rifeTasks.configure(enabled, model)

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
