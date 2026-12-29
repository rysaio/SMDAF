package com.smdaf.app.data.bilibili

import com.smdaf.app.domain.VideoDetail
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class VideoDynamicRange(val rank: Int) {
    SDR(0),
    HDR(1),
    DOLBY_VISION(2),
}

data class PlaybackLoudness(
    val measuredLoudnessLufs: Double,
    val measuredTruePeakDbtp: Double? = null,
)

sealed interface PlaybackSource {
    data class Dash(
        val video: List<PlaybackTrack>,
        val audio: List<PlaybackTrack>,
        val durationMs: Long,
        override val headers: Map<String, String> = mediaHeaders,
        override val loudness: PlaybackLoudness? = null,
        val partId: Long = 0L,
    ) : PlaybackSource

    data class Progressive(
        val parts: List<PlaybackPart>,
        val qualityLabel: String,
        override val headers: Map<String, String> = mediaHeaders,
        override val loudness: PlaybackLoudness? = null,
    ) : PlaybackSource

    val headers: Map<String, String>
    val loudness: PlaybackLoudness?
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
    val qualityId: Int = 0,
    val codecId: Int = 0,
    val mimeType: String = "",
    val dynamicRange: VideoDynamicRange = VideoDynamicRange.SDR,
    val channelCount: Int = 0,
    val sampleRate: Int = 0,
    val isDolbyAtmos: Boolean = false,
)

data class SegmentIndex(val initialization: LongRange, val segments: LongRange)

data class PlaybackPart(val urls: List<String>, val durationMs: Long)

private val mediaHeaders = mapOf(
    "User-Agent" to BilibiliApi.USER_AGENT,
    "Referer" to "https://www.bilibili.com/",
    "Origin" to "https://www.bilibili.com",
)

/** 统一多站点播放流解析契约：便于后续扩展其他高码率视频站点适配器而不改播放内核。 */
interface PlaybackSourceProvider {
    suspend fun resolve(mediaId: String, partId: Long, forceRefresh: Boolean = false): PlaybackSource
}

class PlaybackResolver(
    private val api: BilibiliApi,
    private val cdnOptimizer: CdnRouteOptimizer? = null,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val onPrepareCache: (() -> Unit)? = null,
    private val backgroundScope: CoroutineScope? = null,
) : PlaybackSourceProvider {
    /** 可选开启：当标准 playurl 接口被风控或画质降级至低于 1080P 时，尝试从播放页 `__playinfo__` 补充获取高画质流。 */
    @Volatile
    var enableWebPlayinfoFallback: Boolean = false
    private val detailCache = TtlLruCache<String, VideoDetail>(
        maxEntries = MAX_CACHED_DETAILS,
        nowMs = nowMs,
    )
    private val pageIndexCache = TtlLruCache<Pair<String, Long>, Int>(
        maxEntries = MAX_CACHED_SOURCES * 2,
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
            val inFlightDetail = existing
            if (inFlightDetail != null) {
                try {
                    return@withContext inFlightDetail.await()
                } catch (cancelled: CancellationException) {
                    currentCoroutineContext().ensureActive()
                    continue
                }
            }

            try {
                val detail = api.videoDetail(key)
                detailCache.put(key, detail, DETAIL_CACHE_TTL_MS)
                detail.pages.forEach { page ->
                    pageIndexCache.put(key to page.cid, page.page, PAGE_INDEX_CACHE_TTL_MS)
                }
                if (detail.pages.isEmpty() && detail.cid > 0L) {
                    pageIndexCache.put(key to detail.cid, 1, PAGE_INDEX_CACHE_TTL_MS)
                }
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

    override suspend fun resolve(
        mediaId: String,
        partId: Long,
        forceRefresh: Boolean,
    ): PlaybackSource = resolveBilibili(bvid = mediaId, cid = partId, forceRefresh = forceRefresh)

    suspend fun resolveBilibili(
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
            val inFlightSource = existing
            if (inFlightSource != null) {
                try {
                    val result = inFlightSource.await()
                    return@withContext cdnOptimizer?.reorderOnly(result) ?: result
                } catch (cancelled: CancellationException) {
                    currentCoroutineContext().ensureActive()
                    continue
                }
            }

            try {
                val resolved = resolveSelectedSource(bvid, cid)
                val selected = if (resolved is PlaybackSource.Dash) resolved.copy(partId = cid) else resolved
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

    private suspend fun resolveSelectedSource(bvid: String, cid: Long): PlaybackSource {
        // 标准 Web WBI playurl 主通道（完整多编码 DASH + SegmentBase）
        var primaryError: Throwable? = null
        val primarySource = try {
            val prepare = onPrepareCache
            val rawData = if (prepare == null) {
                api.playUrl(bvid, cid)
            } else if (backgroundScope != null) {
                backgroundScope.launch { runCatching { prepare.invoke() } }
                api.playUrl(bvid, cid)
            } else {
                coroutineScope {
                    launch(Dispatchers.IO) { runCatching { prepare.invoke() } }
                    api.playUrl(bvid, cid)
                }
            }
            PlaybackSelector.select(rawData)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            primaryError = error
            null
        }

        val shouldTryWebFallback = enableWebPlayinfoFallback && (
            primarySource == null || isDegradedQualitySource(primarySource)
            )
        if (shouldTryWebFallback) {
            val cleanBvid = bvid.trim()
            val cachedDetail = detailCache.get(cleanBvid)
            val matchedPage = when {
                cachedDetail != null && cachedDetail.pages.isNotEmpty() ->
                    cachedDetail.pages.firstOrNull { it.cid == cid }?.page
                cachedDetail != null ->
                    if (cachedDetail.cid == cid || cid <= 0L) 1 else null
                else -> pageIndexCache.get(cleanBvid to cid)
            }
            val resolvedPage = matchedPage ?: if (cachedDetail == null) 1 else null
            val webSource = if (resolvedPage != null) {
                try {
                    val webData = api.playUrlFromWebPage(bvid, page = resolvedPage)
                    if (webData != null) PlaybackSelector.select(webData) else null
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
            } else {
                null
            }
            if (webSource != null && (primarySource == null || isHigherQualitySource(webSource, primarySource))) {
                if (webSource is PlaybackSource.Dash && webSource.loudness == null && matchedPage != null && cid > 0L) {
                    primarySource?.loudness?.let { return webSource.copy(loudness = it) }
                }
                return webSource
            }
        }
        if (primarySource != null) return primarySource
        throw checkNotNull(primaryError)
    }

    private fun isDegradedQualitySource(source: PlaybackSource): Boolean = when (source) {
        is PlaybackSource.Progressive -> true
        is PlaybackSource.Dash -> {
            val maxQn = source.video.maxOfOrNull { it.qualityId } ?: 0
            val maxHeight = source.video.maxOfOrNull { it.height } ?: 0
            maxQn in 1 until 80 && maxHeight < 1080
        }
    }

    private fun isHigherQualitySource(candidate: PlaybackSource, baseline: PlaybackSource): Boolean {
        if (candidate is PlaybackSource.Dash && baseline is PlaybackSource.Progressive) return true
        if (candidate is PlaybackSource.Dash && baseline is PlaybackSource.Dash) {
            val candMaxQn = candidate.video.maxOfOrNull { it.qualityId } ?: 0
            val baseMaxQn = baseline.video.maxOfOrNull { it.qualityId } ?: 0
            if (candMaxQn != baseMaxQn) return candMaxQn > baseMaxQn
            val candMaxBw = candidate.video.maxOfOrNull { it.bandwidth } ?: 0
            val baseMaxBw = baseline.video.maxOfOrNull { it.bandwidth } ?: 0
            return candMaxBw > baseMaxBw
        }
        return false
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
        private const val PAGE_INDEX_CACHE_TTL_MS = 30 * 60_000L
        private const val MAX_CACHED_SOURCES = 32
        private const val MAX_CACHE_TTL_MS = 10 * 60_000L
        private const val FALLBACK_CACHE_TTL_MS = 5 * 60_000L
        private const val DEADLINE_SAFETY_MARGIN_MS = 120_000L
    }
}
