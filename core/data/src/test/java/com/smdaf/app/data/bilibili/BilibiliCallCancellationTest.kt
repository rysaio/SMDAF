package com.smdaf.app.data.bilibili

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.asResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.ForwardingSource
import okio.buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class BilibiliCallCancellationTest {
    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        explicitNulls = false
        isLenient = true
    }

    @Test
    fun `coroutine cancellation cancels okhttp call and throws promptly`() = runBlocking {
        val callRef = AtomicReference<Call>()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            callRef.set(chain.call())
            entered.countDown()
            release.await(2, TimeUnit.SECONDS)
            throw IOException("probe-released")
        }.build()
        val api = BilibiliApi(client, json)
        try {
            val deferred = async(Dispatchers.Default) { api.nav() }
            assertTrue(entered.await(2, TimeUnit.SECONDS))
            val start = System.nanoTime()
            deferred.cancel()
            val error = runCatching { deferred.await() }.exceptionOrNull()
            val elapsedMs = (System.nanoTime() - start) / 1_000_000
            assertTrue("expected CancellationException but was $error", error is CancellationException)
            assertTrue("okhttp call was not canceled", callRef.get().isCanceled())
            assertTrue("cancellation took ${elapsedMs}ms", elapsedMs < 500)
        } finally {
            release.countDown()
        }
    }

    @Test
    fun `cancellation interrupts a stalled body after headers arrive`() = runBlocking {
        val reading = CountDownLatch(1)
        val release = CountDownLatch(1)
        val call = AtomicReference<Call>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            call.set(chain.call())
            val source = object : ForwardingSource(Buffer()) {
                override fun read(sink: Buffer, byteCount: Long): Long {
                    reading.countDown()
                    release.await(2, TimeUnit.SECONDS)
                    return -1
                }
            }
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(source.buffer().asResponseBody()).build()
        }.build()
        try {
            val request = async(Dispatchers.Default) { BilibiliApi(client, json).relatedVideos("BV17x411w7KC") }
            assertTrue(reading.await(2, TimeUnit.SECONDS))
            request.cancel()
            assertTrue(call.get().isCanceled())
            assertTrue(withTimeoutOrNull(500) { request.join() } != null)
        } finally {
            release.countDown()
        }
    }

    @Test
    fun `withTimeoutOrNull returns before slow interceptor finishes`() = runBlocking {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            Thread.sleep(800)
            throw IOException("slow-probe")
        }.build()
        val api = BilibiliApi(client, json)
        val start = System.nanoTime()
        val result = withTimeoutOrNull(80) { api.nav() }
        val elapsedMs = (System.nanoTime() - start) / 1_000_000
        assertNull(result)
        assertTrue("timeout took ${elapsedMs}ms", elapsedMs < 600)
    }

    @Test
    fun `normal response still parses through awaitCall`() = runBlocking {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body("""{"code":0,"data":[]}""".toResponseBody("application/json".toMediaType()))
                .build()
        }.build()
        val api = BilibiliApi(client, json)
        assertEquals(emptyList<Any>(), api.relatedVideos("BV17x411w7KC"))
    }
}
