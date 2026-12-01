package com.smdaf.app.data.bilibili

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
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
    private val cache = TtlLruCache<Pair<String, Long>, PlaybackSource>(
        maxEntries = MAX_CACHED_SOURCES,
        nowMs = nowMs,
    )

    suspend fun resolve(
        bvid: String,
        cid: Long,
        forceRefresh: Boolean = false,
    ): PlaybackSource = withContext(Dispatchers.Default) {
        val key = bvid to cid
        if (forceRefresh) {
            cache.remove(key)
        } else {
            cache.get(key)?.let { cached ->
                return@withContext cdnOptimizer?.reorderOnly(cached) ?: cached
            }
        }

        val rawData = coroutineScope {
            if (onPrepareCache != null) {
                launch(Dispatchers.IO) { runCatching { onPrepareCache.invoke() } }
            }
            api.playUrl(bvid, cid)
        }
        val selected = PlaybackSelector.select(rawData)
        val optimized = cdnOptimizer?.optimize(selected) ?: selected
        cache.putUntil(key, optimized, computeExpiryMs(optimized, nowMs()))
        optimized
    }

    fun invalidate(bvid: String, cid: Long) {
        cache.remove(bvid to cid)
    }

    fun clearCache() {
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
        private const val MAX_CACHED_SOURCES = 32
        private const val MAX_CACHE_TTL_MS = 10 * 60_000L
        private const val FALLBACK_CACHE_TTL_MS = 5 * 60_000L
        private const val DEADLINE_SAFETY_MARGIN_MS = 120_000L
    }
}
