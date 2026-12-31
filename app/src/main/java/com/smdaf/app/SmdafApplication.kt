package com.smdaf.app

import android.app.ActivityManager
import android.app.Application
import android.os.Build
import android.os.Process
import android.util.Log
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import com.smdaf.app.di.AppContainer
import com.smdaf.app.domain.PlaybackDebugTrace
import com.smdaf.app.feature.video.player.ActivePlaybackHost
import com.smdaf.app.feature.video.player.PlaybackService
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import java.util.concurrent.TimeUnit

class SmdafApplication : Application(), ImageLoaderFactory, PlaybackService.Host {
    lateinit var container: AppContainer
        private set

    override val activePlayback: ActivePlaybackHost
        get() = container.activePlayback

    override fun onCreate() {
        super.onCreate()
        val process = if (Build.VERSION.SDK_INT >= 28) Application.getProcessName() else {
            getSystemService(ActivityManager::class.java).runningAppProcesses
                ?.firstOrNull { it.pid == Process.myPid() }?.processName
        }
        if (process == "$packageName:rife") return
        if (BuildConfig.DEBUG) {
            PlaybackDebugTrace.install { tag, message -> Log.d(tag, message) }
        }
        container = AppContainer(
            context = this,
            isDebugBuild = BuildConfig.DEBUG,
            appVersionName = BuildConfig.VERSION_NAME,
        )
        installCrashTraceDump()
    }

    private fun installCrashTraceDump() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                val playbackSummary = if (::container.isInitialized) {
                    "queue=${container.playbackQueue.debugSummary()} | host=${container.activePlayback.debugSummary()}"
                } else {
                    null
                }
                val events = PlaybackDebugTrace.recentEvents(40)
                if (::container.isInitialized) {
                    container.diagnosticsLog.recordCrash(
                        threadName = thread.name,
                        throwable = throwable,
                        playbackSummary = playbackSummary,
                        recentTrace = events,
                    )
                }
                if (BuildConfig.DEBUG) {
                    val dump = buildString {
                        appendLine("=== SMDAF DEBUG CRASH SNAPSHOT (thread=${thread.name}) ===")
                        appendLine("exception: ${throwable::class.java.name}: ${throwable.message}")
                        if (playbackSummary != null) appendLine(playbackSummary)
                        appendLine("recentTrace(${events.size}):")
                        events.forEach { appendLine("  $it") }
                    }
                    Log.e(PlaybackDebugTrace.TAG, dump)
                }
            }
            previous?.uncaughtException(thread, throwable)
        }
    }

    override fun newImageLoader(): ImageLoader {
        // 独立无 Cookie 图片客户端：消除每张图触发 WebView CookieManager IPC，复用 HTTP/2 连接池并统一 CDN 容错
        val imageHttpClient = OkHttpClient.Builder()
            .dispatcher(
                Dispatcher().apply {
                    maxRequests = 64
                    maxRequestsPerHost = 24
                },
            )
            .connectionPool(ConnectionPool(16, 3, TimeUnit.MINUTES))
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .addInterceptor(BilibiliImageCdnInterceptor())
            .build()
        return ImageLoader.Builder(this)
            .okHttpClient(imageHttpClient)
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(0.25)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("image_cache"))
                    .maxSizeBytes(200L * 1024L * 1024L)
                    .build()
            }
            .allowHardware(true)
            .allowRgb565(false)
            .bitmapFactoryMaxParallelism(4)
            .crossfade(false)
            .respectCacheHeaders(false)
            .build()
    }
}

/**
 * 统一图床拦截器：
 * 1. 将 hdslb / biliimg 明文 http 自动升格为 https 以复用 HTTP/2 连接；
 * 2. 若 `archive.biliimg.com/bfs/...` 出现网络异常或非 2xx，自动回退 `i0.hdslb.com` 同路径重试一次；
 * 3. 若带 `@...webp` 缩放后缀的请求偶发 400/404，自动剥离后缀回退原图重试一次，免去业务层重复容错代码。
 */
private class BilibiliImageCdnInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val original = chain.request()
        val url = original.url
        val normalized = if (url.scheme == "http" &&
            (url.host.endsWith(".hdslb.com") || url.host.endsWith(".biliimg.com"))
        ) {
            original.newBuilder().url(url.newBuilder().scheme("https").build()).build()
        } else {
            original
        }
        val normalizedUrl = normalized.url
        val isBiliImgBfs = normalizedUrl.host.equals("archive.biliimg.com", ignoreCase = true) &&
            normalizedUrl.encodedPath.startsWith("/bfs/")
        val response = try {
            chain.proceed(normalized)
        } catch (error: java.io.IOException) {
            if (isBiliImgBfs) {
                val mirrorUrl = normalizedUrl.newBuilder().scheme("https").host("i0.hdslb.com").build()
                return chain.proceed(normalized.newBuilder().url(mirrorUrl).build())
            }
            throw error
        }
        if (isBiliImgBfs && !response.isSuccessful) {
            val mirrorUrl = normalizedUrl.newBuilder().scheme("https").host("i0.hdslb.com").build()
            response.close()
            return chain.proceed(normalized.newBuilder().url(mirrorUrl).build())
        }
        val rawUrl = normalizedUrl.toString()
        if ((response.code == 400 || response.code == 404) && ".hdslb.com/" in rawUrl && '@' in rawUrl) {
            val fallbackUrl = rawUrl.substringBefore('@')
            response.close()
            return chain.proceed(normalized.newBuilder().url(fallbackUrl).build())
        }
        return response
    }
}
