package com.smdaf.app.data.bilibili

import com.smdaf.app.domain.RecallSource
import com.smdaf.app.domain.RecommendationCandidate
import com.smdaf.app.domain.SearchAllPage
import com.smdaf.app.domain.SearchChannel
import com.smdaf.app.domain.SearchUserSort
import com.smdaf.app.domain.SearchUsersPage
import com.smdaf.app.domain.SearchVideo
import com.smdaf.app.domain.SearchVideoSort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * B 站多通道搜索容灾路由器（带通道熔断、短期 LRU 结果缓存与并发请求合并）：
 * 1. Tier 1 — Web WBI 签名搜索（主流主渠道）；
 * 2. Tier 2 — 原生 App 签名 REST v2（自动兜底，不强依赖 App 授权）；
 * 3. Tier 3 — 原生 App gRPC（默认关闭，仅当显式开启 `enableGrpcFallback` 时参与兜底）。
 *
 * 优化：
 * - 连续失败触发短期熔断，避免每次搜索重复等待风控或阻塞通道；
 * - 相同查询/排序/分页命中 45s 内存 LRU 缓存或合并在途请求，实现 0ms 二次响应与零重复网络消耗。
 */
class BilibiliSearchRepository(
    private val appSearch: BilibiliAppSearchClient,
    private val webApi: BilibiliApi,
    private val onCreatorFollowHint: (mid: Long, isFollowed: Boolean) -> Unit = { _, _ -> },
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val cacheTtlMs: Long = DEFAULT_CACHE_TTL_MS,
    private val recCacheTtlMs: Long = DEFAULT_REC_CACHE_TTL_MS,
    private val circuitFailureThreshold: Int = DEFAULT_FAILURE_THRESHOLD,
    private val circuitCooldownMs: Long = DEFAULT_COOLDOWN_MS,
    private val enableGrpcFallback: Boolean = false,
) {
    private val allCache = TtlLruCache<String, SearchAllPage>(CACHE_MAX_ENTRIES, nowMs)
    private val usersCache = TtlLruCache<String, SearchUsersPage>(CACHE_MAX_ENTRIES, nowMs)
    private val recCandidatesCache = TtlLruCache<String, List<RecommendationCandidate>>(REC_CACHE_MAX_ENTRIES, nowMs)
    private val inFlightAll = ConcurrentHashMap<String, CompletableDeferred<SearchAllPage>>()
    private val inFlightUsers = ConcurrentHashMap<String, CompletableDeferred<SearchUsersPage>>()
    private val inFlightRec = ConcurrentHashMap<String, CompletableDeferred<List<RecommendationCandidate>>>()
    private val recCacheEpoch = AtomicLong(0L)
    private val webHealth = TierCircuit(circuitFailureThreshold, circuitCooldownMs, nowMs)
    private val restHealth = TierCircuit(circuitFailureThreshold, circuitCooldownMs, nowMs)
    private val grpcHealth = TierCircuit(circuitFailureThreshold, circuitCooldownMs, nowMs)

    fun clearCache() {
        allCache.clear()
        usersCache.clear()
        recCacheEpoch.incrementAndGet()
        recCandidatesCache.clear()
        webHealth.reset()
        restHealth.reset()
        grpcHealth.reset()
    }

    suspend fun searchAll(
        query: String,
        page: Int = 1,
        cursor: String = "",
        sort: SearchVideoSort = SearchVideoSort.DEFAULT,
    ): SearchAllPage {
        val keyword = query.trim()
        if (keyword.isEmpty()) return SearchAllPage(videos = emptyList())
        val safePage = page.coerceAtLeast(1)
        val key = "all|$keyword|$safePage|$cursor|${sort.ordinal}"
        allCache.get(key)?.let { return it }
        return coalesce(inFlightAll, key) {
            fetchSearchAll(keyword, safePage, cursor, sort).also {
                if (cacheTtlMs > 0L) allCache.put(key, it, cacheTtlMs)
            }
        }
    }

    suspend fun searchUsers(
        query: String,
        page: Int = 1,
        cursor: String = "",
        sort: SearchUserSort = SearchUserSort.DEFAULT,
    ): SearchUsersPage {
        val keyword = query.trim()
        if (keyword.isEmpty()) return SearchUsersPage(creators = emptyList())
        val safePage = page.coerceAtLeast(1)
        val key = usersKey(keyword, safePage, cursor, sort)
        usersCache.get(key)?.let { return it }
        return coalesce(inFlightUsers, key) {
            fetchSearchUsers(keyword, safePage, cursor, sort).also {
                if (cacheTtlMs > 0L) usersCache.put(key, it, cacheTtlMs)
            }
        }
    }

    suspend fun searchRecommendationCandidates(
        query: String,
        order: String = "totalrank",
        page: Int = 1,
        recallSource: RecallSource = RecallSource.TAG_SEARCH,
        pageSize: Int = 30,
        duration: Int = 0,
    ): List<RecommendationCandidate> {
        val epoch = recCacheEpoch.get()
        val key = "rec|$epoch|${query.trim()}|$order|$page|$pageSize|$duration|${recallSource.ordinal}"
        recCandidatesCache.get(key)?.let { return it }
        return coalesce(inFlightRec, key) {
            fetchRecommendationCandidates(query, order, page, recallSource, pageSize, duration).also {
                if (epoch == recCacheEpoch.get() && cacheTtlMs > 0L && recCacheTtlMs > 0L) {
                    recCandidatesCache.put(key, it, recCacheTtlMs)
                }
            }
        }
    }

    private suspend fun fetchRecommendationCandidates(
        query: String,
        order: String,
        page: Int,
        recallSource: RecallSource,
        pageSize: Int,
        duration: Int,
    ): List<RecommendationCandidate> {
        var triedWeb = false
        var lastError: Throwable? = null
        if (webHealth.isAvailable()) {
            triedWeb = true
            try {
                return webApi.searchRecommendationCandidates(query, order, page, recallSource, pageSize, duration).also {
                    webHealth.onSuccess()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                webHealth.onFailure()
                lastError = error
            }
        }
        if (restHealth.isAvailable()) {
            try {
                return appSearch.searchRecommendationCandidates(query, order, page, recallSource, duration).also {
                    restHealth.onSuccess()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                restHealth.onFailure()
                lastError = error
            }
        }
        if (!triedWeb) {
            return webApi.searchRecommendationCandidates(query, order, page, recallSource, pageSize, duration).also {
                webHealth.onSuccess()
            }
        }
        throw checkNotNull(lastError)
    }

    private suspend fun fetchSearchAll(
        keyword: String,
        safePage: Int,
        cursor: String,
        sort: SearchVideoSort,
    ): SearchAllPage {
        var triedWeb = false
        var lastError: Throwable? = null
        if (webHealth.isAvailable()) {
            triedWeb = true
            try {
                return searchAllViaWeb(keyword, safePage, sort).also {
                    webHealth.onSuccess()
                    publishFollowHints(it.inlineCreators.filter { c -> c.isFollowed }.map { c -> c.mid })
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                webHealth.onFailure()
                lastError = error
            }
        }
        if (restHealth.isAvailable()) {
            try {
                return appSearch.searchAllRest(keyword, safePage, sort).also {
                    restHealth.onSuccess()
                    publishFollowHints(it.inlineCreators.filter { c -> c.isFollowed }.map { c -> c.mid })
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                restHealth.onFailure()
                lastError = error
            }
        }
        if (enableGrpcFallback && (safePage == 1 || cursor.isNotBlank()) && grpcHealth.isAvailable()) {
            try {
                return appSearch.searchAllGrpc(keyword, sort, cursor).copy(nextPage = safePage + 1).also {
                    grpcHealth.onSuccess()
                    publishFollowHints(it.inlineCreators.filter { c -> c.isFollowed }.map { c -> c.mid })
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                grpcHealth.onFailure()
                lastError = error
            }
        }
        if (!triedWeb) {
            return searchAllViaWeb(keyword, safePage, sort).also {
                webHealth.onSuccess()
                publishFollowHints(it.inlineCreators.filter { c -> c.isFollowed }.map { c -> c.mid })
            }
        }
        throw checkNotNull(lastError)
    }

    private suspend fun fetchSearchUsers(
        keyword: String,
        safePage: Int,
        cursor: String,
        sort: SearchUserSort,
    ): SearchUsersPage {
        var triedWeb = false
        var lastError: Throwable? = null
        if (webHealth.isAvailable()) {
            triedWeb = true
            try {
                return searchUsersViaWeb(keyword, safePage, sort).also {
                    webHealth.onSuccess()
                    publishFollowHints(it.creators.filter { c -> c.isFollowed }.map { c -> c.mid })
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                webHealth.onFailure()
                lastError = error
            }
        }
        if (restHealth.isAvailable()) {
            try {
                return appSearch.searchUsersRest(keyword, safePage, sort).also {
                    restHealth.onSuccess()
                    publishFollowHints(it.creators.filter { c -> c.isFollowed }.map { c -> c.mid })
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                restHealth.onFailure()
                lastError = error
            }
        }
        if (enableGrpcFallback && (safePage == 1 || cursor.isNotBlank()) && grpcHealth.isAvailable()) {
            try {
                return appSearch.searchUsersGrpc(keyword, sort, cursor).copy(nextPage = safePage + 1).also {
                    grpcHealth.onSuccess()
                    publishFollowHints(it.creators.filter { c -> c.isFollowed }.map { c -> c.mid })
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                grpcHealth.onFailure()
                lastError = error
            }
        }
        if (!triedWeb) {
            return searchUsersViaWeb(keyword, safePage, sort).also {
                webHealth.onSuccess()
                publishFollowHints(it.creators.filter { c -> c.isFollowed }.map { c -> c.mid })
            }
        }
        throw checkNotNull(lastError)
    }

    private suspend fun searchUsersViaWeb(
        keyword: String,
        safePage: Int,
        sort: SearchUserSort,
    ): SearchUsersPage {
        val creators = webApi.searchCreators(keyword, safePage, sort.webOrder, sort.webOrderSort)
        return SearchUsersPage(
            creators = creators,
            totalCount = creators.size,
            nextPage = safePage + 1,
            hasMore = creators.size >= WEB_USER_PAGE_SIZE_FLOOR,
            channel = SearchChannel.WEB_WBI,
        )
    }

    private suspend fun searchAllViaWeb(keyword: String, page: Int, sort: SearchVideoSort): SearchAllPage = coroutineScope {
        val creatorsDeferred = if (page == 1 && sort == SearchVideoSort.DEFAULT) {
            async {
                val key = usersKey(keyword, 1, "", SearchUserSort.DEFAULT)
                runCatching {
                    usersCache.get(key) ?: searchUsersViaWeb(keyword, 1, SearchUserSort.DEFAULT).also {
                        if (cacheTtlMs > 0L) usersCache.put(key, it, cacheTtlMs)
                    }
                }.getOrElse { if (it is CancellationException) throw it else null }?.creators.orEmpty()
            }
        } else {
            null
        }
        val videoData = webApi.searchVideos(keyword, page, sort.webOrder)
        val videos = videoData.result.map { dto ->
            SearchVideo(
                bvid = dto.bvid, title = dto.title, creatorName = dto.author, creatorId = dto.mid,
                coverUrl = dto.pic, durationText = dto.duration, publishedAtEpochSeconds = dto.pubdate,
                viewCount = dto.play, creatorAvatar = dto.upic, danmakuCount = dto.danmaku,
            )
        }
        val creators = creatorsDeferred?.await().orEmpty()
        SearchAllPage(
            videos = videos,
            inlineCreators = creators.take(3),
            totalUserCount = creators.size,
            nextPage = page + 1,
            hasMore = videos.isNotEmpty() && page < videoData.numberOfPages,
            channel = SearchChannel.WEB_WBI,
        )
    }

    private fun usersKey(keyword: String, page: Int, cursor: String, sort: SearchUserSort) =
        "usr|$keyword|$page|$cursor|${sort.ordinal}"

    private suspend fun <T> coalesce(
        inFlight: ConcurrentHashMap<String, CompletableDeferred<T>>,
        key: String,
        loader: suspend () -> T,
    ): T {
        val created = CompletableDeferred<T>()
        val existing = inFlight.putIfAbsent(key, created)
        if (existing != null) return existing.await()
        return try {
            loader().also { created.complete(it) }
        } catch (t: Throwable) {
            created.completeExceptionally(t)
            throw t
        } finally {
            inFlight.remove(key, created)
        }
    }

    private fun publishFollowHints(followedMids: List<Long>) {
        for (mid in followedMids) if (mid > 0L) onCreatorFollowHint(mid, true)
    }

    private class TierCircuit(
        private val threshold: Int,
        private val cooldownMs: Long,
        private val nowMs: () -> Long,
    ) {
        private val failures = AtomicInteger(0)
        private val openUntilMs = AtomicLong(0L)

        fun isAvailable(): Boolean = nowMs() >= openUntilMs.get()
        fun onSuccess() {
            failures.set(0)
            openUntilMs.set(0L)
        }
        fun onFailure() {
            if (cooldownMs > 0L && failures.incrementAndGet() >= threshold) {
                openUntilMs.set(nowMs() + cooldownMs)
                failures.set(0)
            }
        }
        fun reset() {
            failures.set(0)
            openUntilMs.set(0L)
        }
    }

    private companion object {
        const val WEB_USER_PAGE_SIZE_FLOOR = 15
        const val CACHE_MAX_ENTRIES = 32
        const val REC_CACHE_MAX_ENTRIES = 64
        const val DEFAULT_CACHE_TTL_MS = 45_000L
        const val DEFAULT_REC_CACHE_TTL_MS = 60_000L
        const val DEFAULT_FAILURE_THRESHOLD = 2
        const val DEFAULT_COOLDOWN_MS = 60_000L
    }
}
