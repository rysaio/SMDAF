package com.smdaf.app.data.bilibili

import okhttp3.Dns
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicLong

internal const val BILIBILI_DNS_FRESH_TTL_MS = 60_000L
internal const val BILIBILI_DNS_STALE_FALLBACK_TTL_MS = 300_000L
private const val BILIBILI_DNS_CACHE_MAX_HOSTS = 128

fun buildNetworkDnsSignature(
    dnsServerAddresses: List<String>,
    isPrivateDnsActive: Boolean,
    privateDnsServerName: String?,
): String = "${dnsServerAddresses.joinToString(",")}|private=$isPrivateDnsActive|host=${privateDnsServerName?.trim().orEmpty()}"

class BilibiliNetworkDnsTracker {
    private var activeNetworkId: String? = null
    private var lastDnsSignature: String? = null

    fun onAvailable(networkId: String): Boolean {
        if (activeNetworkId == networkId) return false
        activeNetworkId = networkId
        lastDnsSignature = null
        return true
    }

    fun onLost(networkId: String): Boolean {
        if (activeNetworkId != networkId) return false
        activeNetworkId = null
        lastDnsSignature = null
        return true
    }

    fun onLinkPropertiesChanged(networkId: String, dnsSignature: String): Boolean {
        if (activeNetworkId != networkId) return false
        val previous = lastDnsSignature
        lastDnsSignature = dnsSignature
        return previous != null && previous != dnsSignature
    }
}

internal class BilibiliDnsCache(
    private val freshTtlMs: Long = BILIBILI_DNS_FRESH_TTL_MS,
    private val staleFallbackTtlMs: Long = BILIBILI_DNS_STALE_FALLBACK_TTL_MS,
    private val maxHosts: Int = BILIBILI_DNS_CACHE_MAX_HOSTS,
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    private data class Entry(val addresses: List<InetAddress>, val resolvedAtMs: Long)

    private val generation = AtomicLong(0L)
    private val entries = object : LinkedHashMap<String, Entry>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?): Boolean = size > maxHosts
    }

    fun currentGeneration(): Long = generation.get()

    @Synchronized
    fun getFresh(hostname: String, expectedGeneration: Long = generation.get()): List<InetAddress>? {
        if (expectedGeneration != generation.get()) return null
        val entry = entries[hostname.lowercase()] ?: return null
        val ageMs = nowMs() - entry.resolvedAtMs
        return if (ageMs in 0L..freshTtlMs) entry.addresses else null
    }

    @Synchronized
    fun getStaleFallback(hostname: String, expectedGeneration: Long = generation.get()): List<InetAddress>? {
        if (expectedGeneration != generation.get()) return null
        val entry = entries[hostname.lowercase()] ?: return null
        val ageMs = nowMs() - entry.resolvedAtMs
        return if (ageMs in 0L..staleFallbackTtlMs) entry.addresses else null
    }

    @Synchronized
    fun put(hostname: String, addresses: List<InetAddress>, expectedGeneration: Long = generation.get()): Boolean {
        if (addresses.isEmpty() || expectedGeneration != generation.get()) return false
        entries[hostname.lowercase()] = Entry(addresses, nowMs())
        return true
    }

    @Synchronized
    fun clear() {
        generation.incrementAndGet()
        entries.clear()
    }
}

private val sharedBilibiliDnsCache = BilibiliDnsCache()

fun clearBilibiliDnsCache() {
    sharedBilibiliDnsCache.clear()
}

private val sharedBilibiliDns: Dns by lazy { buildCachedBilibiliDns(sharedBilibiliDnsCache) }

fun buildBilibiliDns(): Dns = sharedBilibiliDns

internal fun buildCachedBilibiliDns(
    cache: BilibiliDnsCache,
    systemLookup: (String) -> List<InetAddress> = { Dns.SYSTEM.lookup(it) },
): Dns {
    data class InFlightKey(val generation: Long, val host: String)

    val inFlight = ConcurrentHashMap<InFlightKey, CompletableFuture<List<InetAddress>>>()
    return object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val normalized = hostname.trim().lowercase()
            val generation = cache.currentGeneration()
            cache.getFresh(normalized, generation)?.let { return it }
            val key = InFlightKey(generation, normalized)
            val created = CompletableFuture<List<InetAddress>>()
            val existing = inFlight.putIfAbsent(key, created)
            if (existing != null) {
                return try {
                    existing.get(5_000L, TimeUnit.MILLISECONDS)
                } catch (error: ExecutionException) {
                    throw (error.cause as? UnknownHostException)
                        ?: UnknownHostException("DNS lookup failed for $hostname").apply { initCause(error.cause) }
                } catch (timedOut: TimeoutException) {
                    throw UnknownHostException("DNS lookup timed out for $hostname").apply { initCause(timedOut) }
                } catch (interrupted: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw UnknownHostException("DNS lookup interrupted for $hostname").apply { initCause(interrupted) }
                }
            }
            try {
                val resolved = try {
                    systemLookup(hostname).also { cache.put(normalized, it, generation) }
                } catch (error: UnknownHostException) {
                    cache.getStaleFallback(normalized, generation) ?: throw error
                }
                created.complete(resolved)
                return resolved
            } catch (error: Throwable) {
                created.completeExceptionally(error)
                throw error
            } finally {
                inFlight.remove(key, created)
            }
        }
    }
}
