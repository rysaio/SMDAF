package com.smdaf.app.data.bilibili

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

sealed interface CdnProbeResult {
    data class Success(val latencyMs: Long) : CdnProbeResult
    data class Failure(val statusCode: Int? = null) : CdnProbeResult
}

fun interface CdnUrlProbe {
    suspend fun probe(url: String, headers: Map<String, String>): CdnProbeResult
}

class OkHttpCdnUrlProbe(
    client: OkHttpClient,
    timeoutMs: Long = DEFAULT_PROBE_TIMEOUT_MS,
) : CdnUrlProbe {
    private val probeClient = client.newBuilder()
        .connectTimeout(timeoutMs, TimeUnit.MILLISECONDS)
        .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
        .writeTimeout(timeoutMs, TimeUnit.MILLISECONDS)
        .callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
        .build()

    override suspend fun probe(url: String, headers: Map<String, String>): CdnProbeResult {
        val headResult = executeProbe(url, headers, rangeFallback = false)
        if (headResult is CdnProbeResult.Failure && headResult.statusCode in HEAD_FALLBACK_STATUSES) {
            return executeProbe(url, headers, rangeFallback = true)
        }
        return headResult
    }

    private suspend fun executeProbe(
        url: String,
        headers: Map<String, String>,
        rangeFallback: Boolean,
    ): CdnProbeResult {
        val builder = Request.Builder().url(url)
        headers.forEach { (key, value) -> builder.header(key, value) }
        if (rangeFallback) {
            builder.get().header("Range", "bytes=0-0")
        } else {
            builder.head()
        }
        val request = builder.build()
        val startNs = System.nanoTime()
        return suspendCancellableCoroutine { continuation ->
            val call = probeClient.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(
                object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        if (continuation.isActive) {
                            continuation.resume(CdnProbeResult.Failure())
                        }
                    }

                    override fun onResponse(call: Call, response: Response) {
                        val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
                        val result = response.use { res ->
                            if (res.isSuccessful) {
                                CdnProbeResult.Success(elapsedMs)
                            } else {
                                CdnProbeResult.Failure(res.code)
                            }
                        }
                        if (continuation.isActive) {
                            continuation.resume(result)
                        }
                    }
                },
            )
        }
    }

    companion object {
        const val DEFAULT_PROBE_TIMEOUT_MS = 1_500L
        private val HEAD_FALLBACK_STATUSES = setOf(403, 405, 501)
    }
}

class CdnRouteOptimizer(
    private val health: CdnHealthTracker,
    private val probe: CdnUrlProbe,
    private val settleWindowMs: Long = DEFAULT_SETTLE_WINDOW_MS,
    private val maxWaitMs: Long = DEFAULT_MAX_WAIT_MS,
    private val maxConcurrentProbes: Int = DEFAULT_MAX_CONCURRENT_PROBES,
    private val probeScope: CoroutineScope? = null,
) {
    /** 可选开启：并发扩展并探测同厂商官方 UPOS 镜像节点，降低高码率流回源与 PCDN 卡顿概率。 */
    @Volatile
    var preferOfficialUposMirrors: Boolean = false

    private val probingHosts = mutableSetOf<String>()
    private val probeJobs = mutableSetOf<Job>()

    fun onNetworkChanged() = synchronized(probingHosts) {
        probeJobs.toList().forEach { it.cancel() }
        health.clear()
    }

    suspend fun optimize(source: PlaybackSource): PlaybackSource {
        val prepared = expandMirrorsIfEnabled(source)
        val targets = selectProbeTargets(prepared)
        if (targets.isNotEmpty()) {
            val scope = probeScope
            if (scope == null) {
                probeHosts(targets, prepared.headers)
            } else {
                launchBackgroundProbes(scope, targets, prepared.headers)
            }
        }
        return rankUrls(prepared)
    }

    fun reorderOnly(source: PlaybackSource): PlaybackSource = rankUrls(expandMirrorsIfEnabled(source))

    private fun launchBackgroundProbes(
        scope: CoroutineScope,
        targets: List<Pair<String, String>>,
        headers: Map<String, String>,
    ) {
        synchronized(probingHosts) {
            val claimed = targets.filter { probingHosts.size < maxConcurrentProbes && probingHosts.add(it.first) }
            if (claimed.isEmpty()) return
            val job = scope.launch { probeHosts(claimed, headers) }
            probeJobs.add(job)
            job.invokeOnCompletion {
                synchronized(probingHosts) {
                    claimed.forEach { probingHosts.remove(it.first) }
                    probeJobs.remove(job)
                }
            }
        }
    }

    private fun rankUrls(prepared: PlaybackSource): PlaybackSource {
        return when (prepared) {
            is PlaybackSource.Dash -> prepared.copy(
                video = prepared.video.map { track -> track.copy(urls = health.rankUrls(track.urls)) },
                audio = prepared.audio.map { track -> track.copy(urls = health.rankUrls(track.urls)) },
            )
            is PlaybackSource.Progressive -> prepared.copy(
                parts = prepared.parts.map { part -> part.copy(urls = health.rankUrls(part.urls)) },
            )
        }
    }

    private fun expandMirrorsIfEnabled(source: PlaybackSource): PlaybackSource {
        if (!preferOfficialUposMirrors) return source
        return when (source) {
            is PlaybackSource.Dash -> source.copy(
                video = source.video.map { track ->
                    track.copy(urls = CdnClassifier.expandOfficialUposMirrors(track.urls))
                },
                audio = source.audio.map { track ->
                    track.copy(urls = CdnClassifier.expandOfficialUposMirrors(track.urls))
                },
            )
            is PlaybackSource.Progressive -> source.copy(
                parts = source.parts.map { part ->
                    part.copy(urls = CdnClassifier.expandOfficialUposMirrors(part.urls))
                },
            )
        }
    }

    private fun selectProbeTargets(source: PlaybackSource): List<Pair<String, String>> {
        val byHost = LinkedHashMap<String, String>()
        allUrlGroups(source).forEach { group ->
            // 该轨已有近期可用的优选线路，播放无需等待备用节点测速。
            if (group.any { CdnClassifier.classify(it) == CdnTier.PREFERRED && health.isFresh(CdnClassifier.hostOf(it)) }) {
                return@forEach
            }
            group.forEach { url ->
                val host = CdnClassifier.hostOf(url)
                if (host.isNotEmpty() && !byHost.containsKey(host)) {
                    byHost[host] = url
                }
            }
        }
        if (byHost.size <= 1) return emptyList()

        val allEntries = byHost.entries.toList()
        val nonPcdn = allEntries.filter { CdnClassifier.classify(it.value) != CdnTier.PCDN }
        val pool = nonPcdn.ifEmpty { allEntries }
        val activePool = pool.filterNot { health.isCoolingDown(it.key) }
        val stale = activePool.filterNot { health.isFresh(it.key) }
        return stale
            .sortedBy { CdnClassifier.classify(it.value).rank }
            .take(maxConcurrentProbes)
            .map { it.key to it.value }
    }

    private suspend fun probeHosts(
        targets: List<Pair<String, String>>,
        headers: Map<String, String>,
    ) {
        val results = Channel<Pair<String, CdnProbeResult>>(capacity = targets.size)
        coroutineScope {
            val jobs = targets.map { (host, url) ->
                launch {
                    val result = runCatching { probe.probe(url, headers) }
                        .getOrElse { error ->
                            if (error is CancellationException) throw error
                            CdnProbeResult.Failure()
                        }
                    results.trySend(host to result)
                }
            }
            try {
                collectResults(results, targets.size)
            } finally {
                jobs.forEach { it.cancel() }
                results.close()
            }
        }
    }

    private suspend fun collectResults(
        results: Channel<Pair<String, CdnProbeResult>>,
        total: Int,
    ) {
        var received = 0
        withTimeoutOrNull(maxWaitMs) {
            while (received < total) {
                val (host, result) = results.receive()
                received++
                recordResult(host, result)
                if (result is CdnProbeResult.Success && received < total) {
                    withTimeoutOrNull(settleWindowMs) {
                        while (received < total) {
                            val (nextHost, nextResult) = results.receive()
                            received++
                            recordResult(nextHost, nextResult)
                        }
                    }
                    break
                }
            }
        }
    }

    private suspend fun recordResult(host: String, result: CdnProbeResult) {
        val context = currentCoroutineContext()
        synchronized(probingHosts) {
            context.ensureActive()
            when (result) {
                is CdnProbeResult.Success -> health.recordSuccess(host, result.latencyMs)
                is CdnProbeResult.Failure -> health.recordFailure(host, result.statusCode)
            }
        }
    }

    private fun allUrlGroups(source: PlaybackSource): List<List<String>> = when (source) {
        is PlaybackSource.Dash -> (source.video + source.audio).map { it.urls }
        is PlaybackSource.Progressive -> source.parts.map { it.urls }
    }

    companion object {
        const val DEFAULT_SETTLE_WINDOW_MS = 90L
        const val DEFAULT_MAX_WAIT_MS = 650L
        const val DEFAULT_MAX_CONCURRENT_PROBES = 5
    }
}
