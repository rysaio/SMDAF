package com.smdaf.app.data.bilibili

import com.smdaf.app.domain.VideoDetail
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface PlaybackSource {
    data class Dash(
        val video: List<PlaybackTrack>,
        val audio: List<PlaybackTrack>,
        val durationMs: Long,
    ) : PlaybackSource

    data class Progressive(val parts: List<PlaybackPart>, val qualityLabel: String) : PlaybackSource

    val headers: Map<String, String> get() = mediaHeaders
}

data class PlaybackTrack(
    val urls: List<String>,
    val qualityLabel: String,
    val codec: String,
    val bandwidth: Int,
    val width: Int,
    val height: Int,
    val frameRate: Float,
    val index: SegmentIndex?,
)

data class SegmentIndex(val initialization: LongRange, val segments: LongRange)

data class PlaybackPart(val urls: List<String>, val durationMs: Long)

private val mediaHeaders = mapOf(
    "User-Agent" to BilibiliApi.USER_AGENT,
    "Referer" to "https://www.bilibili.com/",
    "Origin" to "https://www.bilibili.com",
)

class PlaybackResolver(
    private val api: BilibiliApi,
    private val cdnOptimizer: CdnRouteOptimizer? = null,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val onPrepareCache: (() -> Unit)? = null,
) {
    private val detailCache = TtlLruCache<String, VideoDetail>(
        maxEntries = MAX_CACHED_DETAILS,
        nowMs = nowMs,
    )
    private val detailInFlightLock = Any()
    private val detailInFlight = HashMap<String, CompletableDeferred<VideoDetail>>()
    private val cache = TtlLruCache<Pair<String, Long>, PlaybackSource>(
        maxEntries = MAX_CACHED_SOURCES,
        nowMs = nowMs,
    )
    private val inFlightLock = Any()
    private val inFlight = HashMap<Pair<String, Long>, CompletableDeferred<PlaybackSource>>()

    /**
     * 单飞（single-flight）视频详情解析与短时缓存：
     * 让 Media3 懒解析源预缓冲/系统切集与前台 `VideoViewModel` 共享同一请求与结果，
     * 消除切集瞬间重复请求 B 站接口并让详情页零延迟承接。
     */
    suspend fun resolveDetail(
        bvid: String,
        forceRefresh: Boolean = false,
    ): VideoDetail = withContext(Dispatchers.Default) {
        val key = bvid.trim()
        while (true) {
            if (forceRefresh) {
                detailCache.remove(key)
            } else {
                detailCache.get(key)?.let { return@withContext it }
            }

            var existing: CompletableDeferred<VideoDetail>? = null
            var owned: CompletableDeferred<VideoDetail>? = null
            if (!forceRefresh) {
                synchronized(detailInFlightLock) {
                    existing = detailInFlight[key]
                    if (existing == null) {
                        owned = CompletableDeferred<VideoDetail>().also { detailInFlight[key] = it }
                    }
                }
            }
            if (existing != null) {
                try {
                    return@withContext existing!!.await()
                } catch (cancelled: CancellationException) {
                    currentCoroutineContext().ensureActive()
                    continue
                }
            }

            try {
                val detail = api.videoDetail(key)
                detailCache.put(key, detail, DETAIL_CACHE_TTL_MS)
                owned?.complete(detail)
                return@withContext detail
            } catch (error: Throwable) {
                owned?.completeExceptionally(error)
                throw error
            } finally {
                if (owned != null) {
                    synchronized(detailInFlightLock) {
                        if (detailInFlight[key] === owned) detailInFlight.remove(key)
                    }
                }
            }
        }
        @Suppress("UNREACHABLE_CODE")
        error("Unreachable")
    }

    suspend fun resolve(
        bvid: String,
        cid: Long,
        forceRefresh: Boolean = false,
    ): PlaybackSource = withContext(Dispatchers.Default) {
        val key = bvid to cid
        while (true) {
            if (forceRefresh) {
                cache.remove(key)
            } else {
                cache.get(key)?.let { cached ->
                    return@withContext cdnOptimizer?.reorderOnly(cached) ?: cached
                }
            }

            var existing: CompletableDeferred<PlaybackSource>? = null
            var owned: CompletableDeferred<PlaybackSource>? = null
            if (!forceRefresh) {
                synchronized(inFlightLock) {
                    existing = inFlight[key]
                    if (existing == null) {
                        owned = CompletableDeferred<PlaybackSource>().also { inFlight[key] = it }
                    }
                }
            }
            if (existing != null) {
                try {
                    val result = existing!!.await()
                    return@withContext cdnOptimizer?.reorderOnly(result) ?: result
                } catch (cancelled: CancellationException) {
                    currentCoroutineContext().ensureActive()
                    continue
                }
            }

            try {
                val rawData = coroutineScope {
                    if (onPrepareCache != null) {
                        launch(Dispatchers.IO) { runCatching { onPrepareCache.invoke() } }
                    }
                    api.playUrl(bvid, cid)
                }
                val selected = PlaybackSelector.select(rawData)
                val optimized = cdnOptimizer?.optimize(selected) ?: selected
                cache.putUntil(key, optimized, computeExpiryMs(optimized, nowMs()))
                owned?.complete(optimized)
                return@withContext optimized
            } catch (error: Throwable) {
                owned?.completeExceptionally(error)
                throw error
            } finally {
                if (owned != null) {
                    synchronized(inFlightLock) {
                        if (inFlight[key] === owned) inFlight.remove(key)
                    }
                }
            }
        }
        @Suppress("UNREACHABLE_CODE")
        error("Unreachable")
    }

    fun invalidate(bvid: String, cid: Long) {
        cache.remove(bvid to cid)
    }

    fun clearCache() {
        detailCache.clear()
        cache.clear()
    }

    private fun computeExpiryMs(source: PlaybackSource, now: Long): Long {
        val sampleUrls = when (source) {
            is PlaybackSource.Dash -> source.video.mapNotNull { it.urls.firstOrNull() } +
                source.audio.mapNotNull { it.urls.firstOrNull() }
            is PlaybackSource.Progressive -> source.parts.mapNotNull { it.urls.firstOrNull() }
        }
        val earliestDeadlineSeconds = sampleUrls
            .mapNotNull(CdnClassifier::extractDeadlineEpochSeconds)
            .minOrNull()
        return if (earliestDeadlineSeconds != null) {
            minOf(now + MAX_CACHE_TTL_MS, earliestDeadlineSeconds * 1_000L - DEADLINE_SAFETY_MARGIN_MS)
        } else {
            now + FALLBACK_CACHE_TTL_MS
        }
    }

    companion object {
        private const val MAX_CACHED_DETAILS = 16
        private const val DETAIL_CACHE_TTL_MS = 2 * 60_000L
        private const val MAX_CACHED_SOURCES = 32
        private const val MAX_CACHE_TTL_MS = 10 * 60_000L
        private const val FALLBACK_CACHE_TTL_MS = 5 * 60_000L
        private const val DEADLINE_SAFETY_MARGIN_MS = 120_000L
    }
}
