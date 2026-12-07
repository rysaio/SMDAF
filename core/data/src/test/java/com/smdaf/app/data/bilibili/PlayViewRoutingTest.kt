package com.smdaf.app.data.bilibili

import com.smdaf.app.core.security.BilibiliAppSession
import com.smdaf.app.core.security.BilibiliAppSessionStorage
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Base64

class PlayViewRoutingTest {
    @Test
    fun `public PlayView response retains video audio and backup URLs`() {
        val source = BilibiliGrpcPlayViewClient.decodePlayViewReplyToDash(publicReply())
        val video = source.video.single()
        val audio = source.audio.single()
        assertEquals(199_400L, source.durationMs)
        assertEquals(listOf(16, 512, 288, 226_528), listOf(video.qualityId, video.width, video.height, video.bandwidth))
        assertEquals("avc1", video.codec)
        assertEquals(15.152f, video.frameRate, 0.0001f)
        assertEquals(listOf("https://fixture.invalid/primary/30016.m4s", "https://fixture.invalid/backup/30016.m4s"), video.urls)
        assertEquals(listOf(30216, 50_806), listOf(audio.qualityId, audio.bandwidth))
        assertEquals("mp4a.40.2", audio.codec)
        assertEquals(listOf("https://fixture.invalid/primary/30216.m4s", "https://fixture.invalid/backup/30216.m4s"), audio.urls)
    }

    @Test
    fun `valid session uses App and unavailable App uses Web`() = runBlocking {
        suspend fun replay(session: BilibiliAppSession?, grpcStatus: String): Pair<List<String>, PlaybackSource> {
            val calls = mutableListOf<String>()
            val sessionStore = object : BilibiliAppSessionStorage {
                override fun read() = session
                override fun save(session: BilibiliAppSession?) = Unit
            }
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                val request = chain.request()
                val path = request.url.encodedPath
                val response = Response.Builder().request(request).protocol(Protocol.HTTP_2).code(200).message("OK")
                val body = when {
                    path.endsWith("/PlayView") -> {
                        assertEquals("identify_v1 fixture", request.header("authorization"))
                        calls += "App"
                        response.header("grpc-status", grpcStatus)
                        BilibiliGrpcPlayViewClient.wrapGrpcFrame(publicReply()).toResponseBody()
                    }
                    path.endsWith("/nav") -> javaClass.getResource("/fixtures/bilibili/nav-logged-in.json")!!.readText().toResponseBody()
                    path.endsWith("/playurl") -> {
                        calls += "Web"
                        """{"code":0,"data":{"quality":16,"durl":[{"url":"https://example.org/web.mp4","length":5000}]}}""".toResponseBody()
                    }
                    else -> """{"code":0,"data":{}}""".toResponseBody()
                }
                response.body(body).build()
            }.build()
            val resolver = PlaybackResolver(BilibiliApi(client, Json), appGrpcPlayView = BilibiliGrpcPlayViewClient(client, sessionStore))
            val source = resolver.resolve("BV17x411w7KC", 279786L)
            return calls to source
        }
        val session = BilibiliAppSession(accessKey = "fixture")
        val (appCalls, app) = replay(session, "0")
        assertEquals(listOf("App"), appCalls)
        assertEquals(226_528, (app as PlaybackSource.Dash).video.single().bandwidth)
        for ((credentials, expected) in listOf(null to listOf("Web"), session to listOf("App", "Web"))) {
            val (calls, web) = replay(credentials, "14")
            assertEquals(expected, calls)
            assertEquals("https://example.org/web.mp4", (web as PlaybackSource.Progressive).parts.single().urls.single())
        }
    }

    private fun publicReply() = Base64.getMimeDecoder().decode(
        javaClass.getResource("/fixtures/bilibili/playview-BV17x411w7KC.b64")!!.readText(),
    )
}
