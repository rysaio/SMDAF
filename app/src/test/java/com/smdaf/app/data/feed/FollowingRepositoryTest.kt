package com.smdaf.app.data.feed

import com.smdaf.app.data.bilibili.BilibiliApi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FollowingRepositoryTest {
    @Test
    fun `first videos are visible before pagination is ready`() = runTest {
        val mid = CompletableDeferred<Long>()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val body = if ("feed/all" in chain.request().url.encodedPath) {
                dynamicPage("next", true, """{"bvid":"BV1A","title":"A1","mid":10,"name":"作者A","ts":500}""")
            } else {
                """{"code":0,"data":{"list":[],"total":0}}"""
            }
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200)
                .message("OK").body(body.toResponseBody("application/json".toMediaType())).build()
        }.build()
        val repo = FollowingRepository(BilibiliApi(client, Json { ignoreUnknownKeys = true }))
        val refresh = async { repo.refresh(userMidProvider = { mid.await() }) }
        val firstPage = repo.state.first { it.videos.isNotEmpty() }
        mid.complete(999L)
        refresh.await()

        assertFalse(firstPage.loading)
        assertFalse(firstPage.hasMore)
        assertFalse(firstPage.dynamicHasMore)
        assertTrue(repo.state.value.dynamicHasMore)
    }

    @Test
    fun `loadMore coalesces pages until a new author appears without looping`() = runTest {
        var requests = 0
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                requests += 1
                val body = when (requests) {
                    1 -> dynamicPage(
                        offset = "off-2",
                        hasMore = true,
                        items = """{"bvid":"BV1A","title":"A1","mid":10,"name":"作者A","ts":500}""",
                    )
                    2 -> dynamicPage(
                        offset = "off-3",
                        hasMore = true,
                        items = """{"bvid":"BV1A2","title":"A2","mid":10,"name":"作者A","ts":400}""",
                    )
                    else -> dynamicPage(
                        offset = "off-4",
                        hasMore = false,
                        items = """{"bvid":"BV1B","title":"B1","mid":20,"name":"作者B","ts":300}""",
                    )
                }
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val repo = FollowingRepository(BilibiliApi(client, Json { ignoreUnknownKeys = true }))
        repo.refresh()
        assertEquals(listOf("BV1A"), repo.state.value.videos.map { it.bvid })
        assertTrue(repo.state.value.hasMore)

        // 单次 loadMore 内自动跨过只包含已有作者A的第2页，拿到包含新作者B的第3页后才结束
        repo.loadMore()
        assertEquals(3, requests)
        assertEquals(listOf("BV1A", "BV1A2", "BV1B"), repo.state.value.videos.map { it.bvid })
        assertFalse(repo.state.value.loadingMore)
        assertFalse(repo.state.value.hasMore)
    }

    @Test
    fun `stops immediately when followings fit first page even if dynamic feed reports more`() = runTest {
        var dynamicCalls = 0
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val url = chain.request().url.toString()
                val body = when {
                    "web-dynamic" in url -> {
                        dynamicCalls += 1
                        dynamicPage(
                            offset = "off-2",
                            hasMore = true,
                            items = """{"bvid":"BV1A","title":"A1","mid":10,"name":"近期UP","ts":500}""",
                        )
                    }
                    "relation/followings" in url -> """
                        {
                          "code":0,
                          "data":{
                            "total":3,
                            "list":[
                              {"mid":999,"uname":"自己","face":""},
                              {"mid":10,"uname":"近期UP","face":""},
                              {"mid":30,"uname":"长期未更UP","face":"//example.invalid/30.jpg","sign":"年更"}
                            ]
                          }
                        }
                    """.trimIndent()
                    "relation/whispers" in url -> """
                        {
                          "code":0,
                          "data":{
                            "list":[
                              {"mid":50,"uname":"悄悄关注UP","face":"//example.invalid/50.jpg"}
                            ]
                          }
                        }
                    """.trimIndent()
                    else -> """{"code":0,"data":{}}"""
                }
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val repo = FollowingRepository(BilibiliApi(client, Json { ignoreUnknownKeys = true }))
        repo.refresh(currentUserMid = 999L)

        // 首屏已涵盖全部作者，即使 dynamic 返回 has_more=true，也不会再翻历史动态
        assertEquals(listOf(30L, 50L), repo.state.value.followedCreators.map { it.mid })
        assertFalse(repo.state.value.hasMore)
        assertEquals(1, dynamicCalls)

        repo.loadMore(excludedCreatorId = 999L)
        assertEquals(1, dynamicCalls)
    }

    @Test
    fun `batches pending followings in memory without network calls before fetching page 2`() = runTest {
        var followingsNetworkCalls = 0
        val page1List = (101L..145L).joinToString(",") { mid ->
            """{"mid":$mid,"uname":"作者$mid","face":""}"""
        }
        val page2List = (146L..155L).joinToString(",") { mid ->
            """{"mid":$mid,"uname":"作者$mid","face":""}"""
        }
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val url = chain.request().url.toString()
                val body = when {
                    "web-dynamic" in url -> dynamicPage(
                        offset = "off-2",
                        hasMore = true,
                        items = """{"bvid":"BV1A","title":"A1","mid":10,"name":"近期UP","ts":500}""",
                    )
                    "relation/followings" in url -> {
                        followingsNetworkCalls += 1
                        if ("pn=1" in url) {
                            """{"code":0,"data":{"total":55,"list":[$page1List]}}"""
                        } else {
                            """{"code":0,"data":{"total":55,"list":[$page2List]}}"""
                        }
                    }
                    else -> """{"code":0,"data":{"list":[]}}"""
                }
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val repo = FollowingRepository(BilibiliApi(client, Json { ignoreUnknownKeys = true }))
        repo.refresh(currentUserMid = 999L)

        // 首屏仅先释放 19 位补齐作者（共 20 位包含 10L），其余缓存在 pendingCreators
        assertEquals(19, repo.state.value.followedCreators.size)
        assertEquals(1, followingsNetworkCalls)
        assertTrue(repo.state.value.hasMore)

        // 第二批从内存直接吐出 20 位，0 次网络请求
        repo.loadMore(excludedCreatorId = 999L)
        assertEquals(39, repo.state.value.followedCreators.size)
        assertEquals(1, followingsNetworkCalls)
        assertTrue(repo.state.value.hasMore)

        // 内存只剩 6 位不足 20 位且远端还有第 2 页，触发第 2 页拉取并合入
        repo.loadMore(excludedCreatorId = 999L)
        assertEquals(2, followingsNetworkCalls)
        assertEquals(55, repo.state.value.followedCreators.size)
        assertFalse(repo.state.value.hasMore)
    }

    @Test
    fun `loadMoreDynamicFeed paginates dynamic stream even when followings list is authoritative`() = runTest {
        var dynamicCalls = 0
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val url = chain.request().url.toString()
                val body = when {
                    "web-dynamic" in url -> {
                        dynamicCalls += 1
                        if (dynamicCalls == 1) {
                            dynamicPage(
                                offset = "dyn-off-2",
                                hasMore = true,
                                items = """{"bvid":"BV1DYN1","title":"动态1","mid":10,"name":"UP甲","ts":500}""",
                            )
                        } else {
                            dynamicPage(
                                offset = "dyn-off-3",
                                hasMore = false,
                                items = """{"bvid":"BV1DYN2","title":"动态2","mid":20,"name":"UP乙","ts":400}""",
                            )
                        }
                    }
                    "relation/followings" in url -> """{"code":0,"data":{"total":2,"list":[{"mid":10,"uname":"UP甲","face":""},{"mid":20,"uname":"UP乙","face":""}]}}"""
                    else -> """{"code":0,"data":{"list":[]}}"""
                }
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val repo = FollowingRepository(BilibiliApi(client, Json { ignoreUnknownKeys = true }))
        repo.refresh(currentUserMid = 999L)

        assertFalse(repo.state.value.hasMore)
        assertTrue(repo.state.value.dynamicHasMore)
        assertEquals(listOf("BV1DYN1"), repo.state.value.videos.map { it.bvid })

        repo.loadMoreDynamicFeed()
        assertEquals(2, dynamicCalls)
        assertEquals(listOf("BV1DYN1", "BV1DYN2"), repo.state.value.videos.map { it.bvid })
        assertFalse(repo.state.value.dynamicHasMore)
        assertFalse(repo.state.value.loadingMoreDynamic)
    }

    private fun dynamicPage(offset: String, hasMore: Boolean, items: String): String {
        val entries = items.split(";").joinToString(",") { raw ->
            val parts = raw.removePrefix("{").removeSuffix("}")
            val bvid = Regex(""""bvid":"([^"]+)"""").find(parts)!!.groupValues[1]
            val title = Regex(""""title":"([^"]+)"""").find(parts)!!.groupValues[1]
            val mid = Regex(""""mid":(\d+)""").find(parts)!!.groupValues[1]
            val name = Regex(""""name":"([^"]+)"""").find(parts)!!.groupValues[1]
            val ts = Regex(""""ts":(\d+)""").find(parts)!!.groupValues[1]
            """
            {
              "modules": {
                "module_author": { "mid": $mid, "name": "$name", "pub_ts": $ts },
                "module_dynamic": {
                  "major": {
                    "archive": { "bvid": "$bvid", "title": "$title", "cover": "//example.invalid/$bvid.jpg", "duration_text": "03:00" }
                  }
                }
              }
            }
            """.trimIndent()
        }
        return """{"code":0,"data":{"has_more":$hasMore,"offset":"$offset","items":[$entries]}}"""
    }
}
