package com.smdaf.app.data.bilibili

import com.smdaf.app.domain.AuthorDynamicType
import com.smdaf.app.domain.AuthorProfile
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BilibiliMapperTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `maps logged in nav from fixture`() {
        val nav = mapNav(fixture("nav-logged-in.json"))

        assertTrue(nav.isLogin)
        assertEquals("测试用户", nav.uname)
        assertEquals("https://example.invalid/avatar.png", nav.face)
    }

    @Test
    fun `filters union and malformed search results`() {
        val result = mapSearch(fixture("search-mixed.json"), requestedPage = 1)

        assertEquals(1, result.result.size)
        assertEquals("BV1AAAAAAA1", result.result.single().bvid)
        assertEquals("Compose & state", result.result.single().title)
        assertEquals("https://example.invalid/cover.jpg", result.result.single().pic)
        assertEquals(2, result.numberOfPages)
    }

    @Test
    fun `keeps only unique videos in current and legacy following shapes`() {
        val current = mapFollowingFeed(fixture("following-items.json"))
        val legacy = mapFollowingFeed(fixture("following-cards.json"))

        assertEquals(listOf("BV1AAAAAAA1"), current.videos.map { it.bvid })
        assertTrue(current.hasMore)
        assertEquals("next-offset", current.nextOffset)
        assertEquals("BV1BBBBBBB2", legacy.videos.single().bvid)
        assertEquals("https://example.invalid/legacy.jpg", legacy.videos.single().coverUrl)
        assertFalse(legacy.hasMore)
    }

    @Test
    fun `maps video detail and comments from fixtures`() {
        val video = mapVideoView(fixture("video-view.json"))
        val comments = mapReplies(fixture("replies-mixed.json"))

        assertEquals(80001L, video.cid)
        assertEquals("作者甲", video.creatorName)
        assertEquals("https://example.invalid/view.jpg", video.coverUrl)
        assertEquals(1, comments.size)
        assertEquals("03:20 的操作步骤可以复现", comments.single().text)
        assertEquals(9L, comments.single().likeCount)
    }

    @Test
    fun `null result lists map to empty content`() {
        val search = mapSearch(
            json.parseToJsonElement("""{"result":null}""").jsonObject,
            requestedPage = 2,
        )
        val comments = mapReplies(
            json.parseToJsonElement("""{"replies":null}""").jsonObject,
        )

        assertTrue(search.result.isEmpty())
        assertEquals(2, search.page)
        assertTrue(comments.isEmpty())
    }

    @Test
    fun `maps author profile videos dynamics and creator search`() {
        val profile = mapAuthorProfile(
            info = json.parseToJsonElement(
                """{"mid":10001,"name":"作者甲","face":"//example.invalid/face.jpg","sign":"简介","level":6,"official":{"title":"认证UP"}}""",
            ).jsonObject,
            stat = json.parseToJsonElement("""{"follower":12000,"following":8}""").jsonObject,
        )
        assertEquals("https://example.invalid/face.jpg", profile.avatarUrl)
        assertEquals(6, profile.level)
        assertEquals("认证UP", profile.officialTitle)
        assertEquals(12000L, profile.followerCount)

        val videosPage = mapAuthorVideos(
            data = json.parseToJsonElement(
                """
                {
                  "list":{"vlist":[
                    {"bvid":"BV1A","title":"&lt;测试&gt;","author":"作者甲","mid":10001,"pic":"//example.invalid/p.jpg","length":"05:10","created":1700000100,"play":"--"}
                  ]},
                  "page":{"pn":1,"ps":20,"count":25}
                }
                """.trimIndent(),
            ).jsonObject,
            profile = AuthorProfile(10001, "作者甲", "", ""),
        )
        assertEquals("<测试>", videosPage.videos.single().title)
        assertEquals(0L, videosPage.videos.single().viewCount)
        assertTrue(videosPage.hasMore)
        assertEquals(25, videosPage.profile.videoCount)

        val dynamicsPage = mapAuthorDynamics(
            json.parseToJsonElement(
                """
                {
                  "has_more":true,
                  "offset":"dyn-off-2",
                  "items":[
                    {
                      "id_str":"d1",
                      "type":"DYNAMIC_TYPE_DRAW",
                      "modules":{
                        "module_author":{"name":"作者甲","face":"//example.invalid/a.jpg","pub_ts":1700000200,"pub_time":"2小时前"},
                        "module_dynamic":{"major":{"opus":{"summary":{"text":"图文动态正文"},"pics":[{"url":"//example.invalid/img1.jpg"}]}}},
                        "module_stat":{"like":{"count":10},"comment":{"count":2},"forward":{"count":1}}
                      }
                    },
                    {
                      "id_str":"d2",
                      "type":"DYNAMIC_TYPE_FORWARD",
                      "modules":{
                        "module_author":{"name":"作者甲","pub_ts":1700000100},
                        "module_dynamic":{"desc":{"text":"转发语"}}
                      },
                      "orig":{
                        "modules":{
                          "module_author":{"name":"原作者"},
                          "module_dynamic":{"major":{"archive":{"bvid":"BV1ORIG","title":"原视频","cover":"//example.invalid/o.jpg"}}}
                        }
                      }
                    }
                  ]
                }
                """.trimIndent(),
            ).jsonObject,
        )
        assertEquals(2, dynamicsPage.items.size)
        assertEquals(AuthorDynamicType.DRAW, dynamicsPage.items[0].type)
        assertEquals("https://example.invalid/img1.jpg", dynamicsPage.items[0].imageUrls.single())
        assertEquals(AuthorDynamicType.FORWARD, dynamicsPage.items[1].type)
        assertEquals("BV1ORIG", dynamicsPage.items[1].forwardVideoBvid)
        assertTrue(dynamicsPage.hasMore)
        assertEquals("dyn-off-2", dynamicsPage.nextOffset)

        val creators = mapSearchCreators(
            json.parseToJsonElement(
                """{"result":[{"mid":10001,"uname":"<em class=\"keyword\">作者</em>甲","upic":"//example.invalid/u.jpg","usign":"签名","fans":500,"videos":12}]}""",
            ).jsonObject,
        )
        assertEquals("作者甲", creators.single().name)
        assertEquals("https://example.invalid/u.jpg", creators.single().avatarUrl)

        assertTrue(mapRelationFollowed(json.parseToJsonElement("""{"attribute":2}""").jsonObject))
        assertTrue(mapRelationFollowed(json.parseToJsonElement("""{"attribute":6}""").jsonObject))
        assertFalse(mapRelationFollowed(json.parseToJsonElement("""{"attribute":0}""").jsonObject))
        assertFalse(mapRelationFollowed(json.parseToJsonElement("""{"attribute":128}""").jsonObject))

        val followings = mapFollowingsPage(
            data = json.parseToJsonElement(
                """{"total":60,"list":[{"mid":300,"uname":"长尾UP","face":"//example.invalid/longtail.jpg","sign":"好久不更"}]}""",
            ).jsonObject,
            requestedPage = 1,
            pageSize = 50,
        )
        assertEquals(1, followings.creators.size)
        assertEquals(300L, followings.creators.single().mid)
        assertEquals("https://example.invalid/longtail.jpg", followings.creators.single().avatarUrl)
        assertTrue(followings.hasMore)
    }

    @Test
    fun `maps ugc season collection dynamic videos in following feed and author dynamics`() {
        val feedPage = mapFollowingFeed(
            json.parseToJsonElement(
                """
                {
                  "has_more": false,
                  "offset": "",
                  "items": [
                    {
                      "id_str": "dyn-season-1",
                      "type": "DYNAMIC_TYPE_UGC_SEASON",
                      "modules": {
                        "module_author": {"mid": 555, "name": "合集作者", "face": "//example.invalid/555.jpg", "pub_ts": 1700000500},
                        "module_dynamic": {
                          "major": {
                            "type": "MAJOR_TYPE_UGC_SEASON",
                            "ugc_season": {
                              "title": "合集第一集",
                              "cover": "//example.invalid/season.jpg",
                              "duration_text": "12:34",
                              "jump_url": "//www.bilibili.com/video/BV1SEASON123/"
                            }
                          }
                        }
                      }
                    }
                  ]
                }
                """.trimIndent(),
            ).jsonObject,
        )
        assertEquals(1, feedPage.videos.size)
        val item = feedPage.videos.single()
        assertEquals("BV1SEASON123", item.bvid)
        assertEquals("合集第一集", item.title)
        assertEquals(555L, item.creatorId)
        assertEquals("https://example.invalid/season.jpg", item.coverUrl)

        val authorDynamics = mapAuthorDynamics(
            json.parseToJsonElement(
                """
                {
                  "has_more": false,
                  "offset": "",
                  "items": [
                    {
                      "id_str": "dyn-season-2",
                      "type": "DYNAMIC_TYPE_UGC_SEASON",
                      "modules": {
                        "module_author": {"name": "合集作者", "pub_ts": 1700000500},
                        "module_dynamic": {
                          "major": {
                            "ugc_season": {
                              "title": "合集投稿",
                              "cover": "//example.invalid/s2.jpg",
                              "duration_text": "08:00",
                              "jump_url": "https://www.bilibili.com/video/BV1SEASON999"
                            }
                          }
                        }
                      }
                    }
                  ]
                }
                """.trimIndent(),
            ).jsonObject,
        )
        assertEquals(AuthorDynamicType.VIDEO, authorDynamics.items.single().type)
        assertEquals("BV1SEASON999", authorDynamics.items.single().videoBvid)
    }

    private fun fixture(name: String): JsonObject {
        val content = checkNotNull(javaClass.getResource("/fixtures/bilibili/$name")).readText()
        return json.parseToJsonElement(content).jsonObject
    }
}
