package com.smdaf.app.data.bilibili

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

class BilibiliDnsTest {
    private fun ip(host: String, last: Byte) = InetAddress.getByAddress(host, byteArrayOf(10, 0, 0, last))

    @Test
    fun `fresh cache hit avoids lookup and stale entry serves transient failure until expiry`() {
        var now = 1_000L
        val cache = BilibiliDnsCache(nowMs = { now })
        val lookups = AtomicInteger(0)
        var fail = false
        val firstIp = ip("api.bilibili.com", 1)
        val dns = buildCachedBilibiliDns(cache) {
            lookups.incrementAndGet()
            if (fail) throw UnknownHostException("offline")
            listOf(firstIp)
        }

        assertEquals(listOf(firstIp), dns.lookup("API.BILIBILI.COM"))
        assertEquals(listOf(firstIp), dns.lookup("api.bilibili.com"))
        assertEquals(1, lookups.get())

        now += BILIBILI_DNS_FRESH_TTL_MS + 1
        fail = true
        assertEquals(listOf(firstIp), dns.lookup("api.bilibili.com"))
        assertEquals(2, lookups.get())

        now += BILIBILI_DNS_STALE_FALLBACK_TTL_MS
        try {
            dns.lookup("api.bilibili.com")
            fail("expected UnknownHostException after stale expiry")
        } catch (_: UnknownHostException) {
        }
    }

    @Test
    fun `network switch isolates in-flight lookup and drops stale write-back`() {
        var now = 1_000L
        val cache = BilibiliDnsCache(nowMs = { now })
        val oldStarted = CountDownLatch(1)
        val allowOldFinish = CountDownLatch(1)
        val lookups = AtomicInteger(0)
        val oldIp = ip("api.bilibili.com", 1)
        val newIp = ip("api.bilibili.com", 2)
        val dns = buildCachedBilibiliDns(cache) {
            when (lookups.incrementAndGet()) {
                1 -> {
                    oldStarted.countDown()
                    assertTrue(allowOldFinish.await(2, TimeUnit.SECONDS))
                    listOf(oldIp)
                }
                else -> listOf(newIp)
            }
        }
        val oldResult = AtomicReference<List<InetAddress>>()
        val oldThread = thread(isDaemon = true) { oldResult.set(dns.lookup("api.bilibili.com")) }
        assertTrue(oldStarted.await(2, TimeUnit.SECONDS))
        cache.clear()

        assertEquals(listOf(newIp), dns.lookup("api.bilibili.com"))
        assertEquals(2, lookups.get())

        allowOldFinish.countDown()
        oldThread.join(2_000)
        assertEquals(listOf(oldIp), oldResult.get())

        now += 1_000L
        assertEquals(listOf(newIp), dns.lookup("api.bilibili.com"))
        assertEquals(2, lookups.get())
    }

    @Test
    fun `concurrent lookups for same host share one system resolution`() {
        val cache = BilibiliDnsCache()
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val lookups = AtomicInteger(0)
        val result = ip("api.bilibili.com", 9)
        val dns = buildCachedBilibiliDns(cache) {
            lookups.incrementAndGet()
            started.countDown()
            release.await(2, TimeUnit.SECONDS)
            listOf(result)
        }
        val first = AtomicReference<List<InetAddress>>()
        val second = AtomicReference<List<InetAddress>>()
        val t1 = thread(isDaemon = true) { first.set(dns.lookup("api.bilibili.com")) }
        assertTrue(started.await(2, TimeUnit.SECONDS))
        val t2 = thread(isDaemon = true) { second.set(dns.lookup("api.bilibili.com")) }
        Thread.sleep(80)
        release.countDown()
        t1.join(2_000)
        t2.join(2_000)
        assertEquals(1, lookups.get())
        assertEquals(listOf(result), first.get())
        assertEquals(listOf(result), second.get())
    }

    @Test
    fun `network dns tracker only reacts to current default network and dns signature changes`() {
        val tracker = BilibiliNetworkDnsTracker()
        val plain = buildNetworkDnsSignature(listOf("1.1.1.1"), false, null)
        val privateDns = buildNetworkDnsSignature(listOf("1.1.1.1"), true, "dns.google")
        assertTrue(tracker.onAvailable("wifi"))
        assertFalse(tracker.onAvailable("wifi"))
        assertTrue(tracker.onAvailable("cell"))
        assertFalse(tracker.onLost("wifi"))
        assertFalse(tracker.onLinkPropertiesChanged("wifi", privateDns))
        assertFalse(tracker.onLinkPropertiesChanged("cell", plain))
        assertTrue(tracker.onLinkPropertiesChanged("cell", privateDns))
        assertTrue(tracker.onLost("cell"))
        assertFalse(tracker.onLost("cell"))
        assertNotEquals(plain, privateDns)
    }
}
