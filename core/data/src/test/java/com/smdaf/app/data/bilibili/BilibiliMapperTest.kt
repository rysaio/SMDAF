package com.smdaf.app.data.bilibili

import com.smdaf.app.domain.AuthorDynamicType
import com.smdaf.app.domain.AuthorProfile
import com.smdaf.app.domain.RecallSource
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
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
    fun `keeps collaborative union videos and filters ad or malformed search results`() {
        val result = mapSearch(fixture("search-mixed.json"), requestedPage = 1)

        assertEquals(2, result.result.size)
        assertEquals("BV1AAAAAAA1", result.result[0].bvid)
        assertEquals("Compose & state", result.result[0].title)
        assertEquals("https://example.invalid/cover.jpg", result.result[0].pic)
        assertEquals("BV1UNION001", result.result[1].bvid)
        assertEquals("联合投稿大制作", result.result[1].title)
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
                    {"bvid":"BV1A","title":"&lt;测试&gt;","author":"作者甲","mid":10001,"pic":"//example.invalid/p.jpg","length":"05:10","created":1700000100,"play":"--","meta":{"id":8801,"title":"原生合集","cover":"//example.invalid/season.jpg","ep_count":12}}
                  ]},
                  "page":{"pn":1,"ps":20,"count":25}
                }
                """.trimIndent(),
            ).jsonObject,
            profile = AuthorProfile(10001, "作者甲", "", ""),
        )
        assertEquals("<测试>", videosPage.videos.single().title)
        assertEquals(0L, videosPage.videos.single().viewCount)
        assertEquals(8801L, videosPage.videos.single().seasonId)
        assertEquals("原生合集", videosPage.videos.single().seasonTitle)
        assertEquals("https://example.invalid/season.jpg", videosPage.videos.single().seasonCoverUrl)
        assertEquals(12, videosPage.videos.single().seasonEpCount)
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

    @Test
    fun `maps video ugc_season author collections related candidates and tags`() {
        val detail = mapVideoView(
            json.parseToJsonElement(
                """
                {
                  "bvid": "BV1MAIN00001",
                  "aid": 11,
                  "cid": 22,
                  "title": "崩铁 3.0 剧情解析",
                  "tname": "单机游戏",
                  "pubdate": 1700000000,
                  "duration": 620,
                  "pic": "//example.invalid/main.jpg",
                  "owner": {"mid": 1001, "name": "解析UP", "face": "//example.invalid/f.jpg"},
                  "stat": {"view": 120000, "like": 9000, "coin": 3200, "favorite": 4500},
                  "ugc_season": {
                    "id": 88,
                    "mid": 1001,
                    "title": "崩铁剧情合集",
                    "sections": [
                      {
                        "episodes": [
                          {"bvid": "BV1MAIN00001", "title": "第一集", "arc": {"pic": "//example.invalid/e1.jpg", "duration": 620}},
                          {"bvid": "BV1MAIN00002", "title": "第二集", "arc": {"pic": "//example.invalid/e2.jpg", "duration": 700}}
                        ]
                      }
                    ]
                  }
                }
                """.trimIndent(),
            ).jsonObject,
        )
        assertEquals("单机游戏", detail.tname)
        assertEquals(3200L, detail.stat.coin)
        assertEquals("崩铁剧情合集", detail.ugcSeason?.title)
        assertEquals(listOf("BV1MAIN00001", "BV1MAIN00002"), detail.ugcSeason?.episodes?.map { it.bvid })

        val collections = mapAuthorCollections(
            data = json.parseToJsonElement(
                """
                {
                  "items_lists": {
                    "page": {"page_num": 1, "page_size": 20, "total": 2},
                    "seasons_list": [
                      {
                        "meta": {"season_id": 101, "mid": 1001, "name": "合集甲", "cover": "//example.invalid/c1.jpg", "total": 4},
                        "archives": [{"bvid": "BV1S1", "title": "S1", "pic": "//example.invalid/s1.jpg", "duration": 300}]
                      }
                    ],
                    "series_list": [
                      {
                        "meta": {"series_id": 202, "mid": 1001, "name": "系列乙", "cover": "", "total": 2},
                        "archives": [{"bvid": "BV1R1", "title": "R1", "pic": "//example.invalid/r1.jpg", "duration": 420}]
                      }
                    ]
                  }
                }
                """.trimIndent(),
            ).jsonObject,
            fallbackMid = 1001L,
            creatorName = "解析UP",
        )
        assertEquals(2, collections.collections.size)
        assertFalse(collections.collections[0].isSeries)
        assertTrue(collections.collections[1].isSeries)
        assertEquals("https://example.invalid/r1.jpg", collections.collections[1].coverUrl)

        val related = mapRelatedVideos(
            json.parseToJsonElement(
                """
                [
                  {
                    "bvid": "BV1REL00001",
                    "aid": 55,
                    "title": "官方角色PV",
                    "pic": "//example.invalid/rel.jpg",
                    "duration": 160,
                    "pubdate": 1700000300,
                    "tname": "动画",
                    "owner": {"mid": 1340190821, "name": "崩坏星穹铁道", "face": ""},
                    "official_verify": {"type": 1, "desc": "崩坏星穹铁道官方账号"},
                    "stat": {"view": 500000, "like": 60000, "coin": 25000, "favorite": 30000}
                  }
                ]
                """.trimIndent(),
            ).jsonArray,
        )
        assertTrue(related.single().isOfficialAccount)
        assertEquals(25000L, related.single().stat.coin)

        val tags = mapVideoTags(
            json.parseToJsonElement("""[{"tag_name":"崩坏：星穹铁道"},{"tag_name":"剧情解析"}]""").jsonArray,
        )
        assertEquals(listOf("崩坏：星穹铁道", "剧情解析"), tags)

        val searchRecs = mapSearchRecommendationCandidates(
            json.parseToJsonElement(
                """
                {"result":[
                  {"bvid":"BV1SR1","title":"&lt;攻略&gt;","author":"攻略UP","mid":77,"pic":"//example.invalid/sr.jpg","duration":"06:30","play":80000,"favorites":2400,"like":4000,"tag":"星穹铁道,攻略"}
                ]}
                """.trimIndent(),
            ).jsonObject,
            recallSource = RecallSource.TAG_SEARCH,
        )
        assertEquals("<攻略>", searchRecs.single().title)
        assertEquals(390L, searchRecs.single().durationSeconds)
        assertEquals(listOf("星穹铁道", "攻略"), searchRecs.single().tags)
    }

    @Test
    fun `maps search upic avatar author avatar and dynamic play counts`() {
        val search = mapSearch(
            json.parseToJsonElement(
                """{"result":[{"bvid":"BV1UPIC1","title":"带头像搜索","author":"作者A","mid":11,"pic":"//example.invalid/c.jpg","upic":"//example.invalid/u.jpg","duration":"05:00","pubdate":1700000000,"play":8800}]}""",
            ).jsonObject,
            requestedPage = 1,
        )
        assertEquals("https://example.invalid/u.jpg", search.result.single().upic)

        val authorPage = mapAuthorVideos(
            data = json.parseToJsonElement(
                """{"list":{"vlist":[{"bvid":"BV1AV1","title":"投稿","author":"作者A","mid":11,"pic":"//example.invalid/p.jpg","length":"02:00","created":1700000000,"play":420}]},"page":{"pn":1,"ps":20,"count":1}}""",
            ).jsonObject,
            profile = AuthorProfile(11, "作者A", "https://example.invalid/profile.jpg", ""),
        )
        assertEquals("https://example.invalid/profile.jpg", authorPage.videos.single().creatorAvatar)

        val feed = mapFollowingFeed(
            json.parseToJsonElement(
                """
                {
                  "has_more": false,
                  "offset": "",
                  "items": [
                    {
                      "modules": {
                        "module_author": {"mid": 11, "name": "作者A", "face": "//example.invalid/f.jpg", "pub_ts": 1700000100},
                        "module_dynamic": {
                          "major": {
                            "archive": {"bvid": "BV1PLAY1", "title": "万播放", "cover": "//example.invalid/1.jpg", "duration_text": "10:00", "stat": {"play": "1.2万"}}
                          }
                        }
                      }
                    },
                    {
                      "modules": {
                        "module_author": {"mid": 12, "name": "作者B", "face": "", "pub_ts": 1700000050},
                        "module_dynamic": {
                          "major": {
                            "archive": {"bvid": "BV1PLAY2", "title": "纯数字", "cover": "//example.invalid/2.jpg", "duration_text": "03:00", "stat": {"play": "520"}}
                          }
                        }
                      }
                    }
                  ]
                }
                """.trimIndent(),
            ).jsonObject,
        )
        assertEquals(12_000L, feed.videos[0].viewCount)
        assertEquals(520L, feed.videos[1].viewCount)
        assertEquals(0L, parsePlayCount("--"))
        assertEquals(150_000_000L, parsePlayCount("1.5亿"))
    }

    @Test
    fun `normalizes ugc_season and collection or series archives chronologically by publish time`() {
        val detail = mapVideoView(
            json.parseToJsonElement(
                """
                {
                  "bvid": "BV1NEW",
                  "aid": 1,
                  "cid": 2,
                  "title": "最新集",
                  "pubdate": 1700000300,
                  "duration": 120,
                  "pic": "",
                  "owner": {"mid": 1001, "name": "UP", "face": ""},
                  "stat": {"view": 10},
                  "ugc_season": {
                    "id": 99,
                    "mid": 1001,
                    "title": "乱序合集",
                    "sections": [
                      {
                        "episodes": [
                          {"bvid": "BV1NEW", "title": "第三集", "arc": {"pic": "", "duration": 120, "pubdate": 1700000300}},
                          {"bvid": "BV1OLD", "title": "第一集", "arc": {"pic": "", "duration": 100, "pubdate": 1700000100}},
                          {"bvid": "BV1MID", "title": "第二集", "arc": {"pic": "", "duration": 110, "ctime": 1700000200}}
                        ]
                      }
                    ]
                  }
                }
                """.trimIndent(),
            ).jsonObject,
        )
        // 基准序列统一按发布时间正序（旧 -> 新）
        assertEquals(listOf("BV1OLD", "BV1MID", "BV1NEW"), detail.ugcSeason?.episodes?.map { it.bvid })

        val seriesArchives = mapCollectionArchives(
            data = json.parseToJsonElement(
                """
                {
                  "archives": [
                    {"bvid": "BV1S3", "title": "系列3", "pic": "", "duration": 100, "pubdate": 1700000300},
                    {"bvid": "BV1S1", "title": "系列1", "pic": "", "duration": 100, "pubdate": 1700000100},
                    {"bvid": "BV1S2", "title": "系列2", "pic": "", "duration": 100, "ctime": 1700000200}
                  ]
                }
                """.trimIndent(),
            ).jsonObject,
            creatorName = "UP",
            creatorMid = 1001L,
        )
        assertEquals(listOf("BV1S1", "BV1S2", "BV1S3"), seriesArchives.map { it.bvid })
    }

    @Test
    fun `maps multi-P video pages sorted by page number and deduplicated by cid`() {
        val detail = mapVideoView(
            json.parseToJsonElement(
                """
                {
                  "bvid": "BV1MULTIP",
                  "aid": 100,
                  "cid": 0,
                  "title": "合集教程",
                  "desc": "分集简介",
                  "duration": 900,
                  "owner": {"mid": 42, "name": "讲师"},
                  "pages": [
                    {"cid": 2002, "page": 2, "part": "进阶 &amp; 实战", "duration": 420},
                    {"cid": 2001, "page": 1, "part": "开篇导学", "duration": 180},
                    {"cid": 2002, "page": 2, "part": "重复项", "duration": 420},
                    {"cid": 0, "page": 3, "part": "无效分P", "duration": 60},
                    {"cid": 2003, "page": 3, "part": "", "duration": 300}
                  ]
                }
                """.trimIndent(),
            ).jsonObject,
        )

        assertTrue(detail.hasMultiplePages)
        assertEquals(2001L, detail.cid)
        assertEquals(listOf(2001L, 2002L, 2003L), detail.pages.map { it.cid })
        assertEquals(listOf(1, 2, 3), detail.pages.map { it.page })
        assertEquals(listOf("开篇导学", "进阶 & 实战", "P3"), detail.pages.map { it.part })
        assertEquals(listOf(180L, 420L, 300L), detail.pages.map { it.durationSeconds })
        assertEquals(2002L, detail.nextPageAfter(2001L)?.cid)
        assertEquals(2003L, detail.nextPageAfter(2002L)?.cid)
        assertEquals(null, detail.nextPageAfter(2003L))
    }

    @Test
    fun `maps view_points chapters filtering non-chapter points and inferring missing end times`() {
        val chapters = mapVideoChapters(
            json.parseToJsonElement(
                """
                {
                  "view_points": [
                    {"type": 1, "from": 10, "to": 20, "content": "高能看点非章节"},
                    {"type": 2, "from": 120, "to": 0, "content": "实战 &amp; 总结", "imgUrl": "//example.invalid/ch2.jpg"},
                    {"type": 2, "from": 0, "to": 45, "content": "开场导览", "imgUrl": "http://example.invalid/ch1.jpg"},
                    {"type": 2, "from": 45, "to": 0, "content": "核心原理"},
                    {"type": 2, "from": 60, "to": 50, "content": "无效倒挂区间"},
                    {"type": 2, "from": 70, "to": 80, "content": "   "}
                  ]
                }
                """.trimIndent(),
            ).jsonObject,
        )

        assertEquals(3, chapters.size)
        assertEquals("开场导览", chapters[0].title)
        assertEquals(0L, chapters[0].startMs)
        assertEquals(45_000L, chapters[0].endMs)
        assertEquals("https://example.invalid/ch1.jpg", chapters[0].coverUrl)

        assertEquals("核心原理", chapters[1].title)
        assertEquals(45_000L, chapters[1].startMs)
        assertEquals(120_000L, chapters[1].endMs)

        assertEquals("实战 & 总结", chapters[2].title)
        assertEquals(120_000L, chapters[2].startMs)
        assertEquals(0L, chapters[2].endMs)
        assertEquals("https://example.invalid/ch2.jpg", chapters[2].coverUrl)
    }

    @Test
    fun `maps collaborative staff members with roles, normalized avatars, and deduplication`() {
        val detail = mapVideoView(
            json.parseToJsonElement(
                """
                {
                  "bvid": "BV1STAFF0001",
                  "aid": 9001,
                  "cid": 9002,
                  "title": "联合投稿测试",
                  "owner": {"mid": 1001, "name": "主创甲", "face": "http://example.invalid/main.jpg"},
                  "staff": [
                    {"mid": 1001, "title": "UP主", "name": "主创甲", "face": "http://example.invalid/main.jpg", "follower": 52000},
                    {"mid": 1002, "title": "配音 &amp; 后期", "name": "合作乙", "face": "//example.invalid/co1.jpg", "follower": 18000},
                    {"mid": 1003, "title": "", "name": "合作丙", "face": "https://example.invalid/co2.jpg", "follower": -5},
                    {"mid": 1002, "title": "重复成员", "name": "合作乙", "face": ""},
                    {"mid": 0, "title": "无效成员", "name": "跳过"}
                  ]
                }
                """.trimIndent(),
            ).jsonObject,
        )

        assertEquals(3, detail.staff.size)
        assertEquals(1001L, detail.staff[0].mid)
        assertEquals("主创甲", detail.staff[0].name)
        assertEquals("UP主", detail.staff[0].role)
        assertEquals("https://example.invalid/main.jpg", detail.staff[0].avatarUrl)
        assertEquals(52000L, detail.staff[0].followerCount)

        assertEquals(1002L, detail.staff[1].mid)
        assertEquals("合作乙", detail.staff[1].name)
        assertEquals("配音 & 后期", detail.staff[1].role)
        assertEquals("https://example.invalid/co1.jpg", detail.staff[1].avatarUrl)

        assertEquals(1003L, detail.staff[2].mid)
        assertEquals("参演", detail.staff[2].role)
        assertEquals(0L, detail.staff[2].followerCount)
    }

    @Test
    fun `maps wbi comments page and chronological sub-replies`() {
        val page = mapWbiCommentsPage(
            json.parseToJsonElement(
                """{"cursor":{"all_count":328,"is_end":false,"pagination_reply":{"next_offset":"{\"pn\":2}"}},""" +
                    """"top":{"upper":{"rpid":9001,"like":42,"action":1,"rcount":5,"ctime":1700000100,"member":{"mid":"1001","uname":"UP主","avatar":"//example.invalid/up.jpg"},"content":{"message":"置顶"},"reply_control":{"location":"IP属地：上海"}}},""" +
                    """"replies":[{"rpid":9002,"like":15,"hate":3,"action":2,"rcount":7,"ctime":1700000200,"member":{"mid":2002,"uname":"乙","avatar":"http://example.invalid/u2.jpg"},"content":{"message":"带图 [doge]","pictures":[{"img_src":"//example.invalid/p1.jpg","img_width":1200,"img_height":900}],"emote":{"[doge]":{"url":"http://example.invalid/doge.png"}}},"up_action":{"like":true}}]}""",
            ).jsonObject,
            isFirstPage = true,
        )
        assertEquals(328, page.totalCount)
        assertEquals("""{"pn":2}""", page.nextOffset)
        assertTrue(page.hasMore && page.comments[0].isTop && page.comments[0].isLiked && page.comments[0].location == "上海")
        val second = page.comments[1]
        assertEquals(3L to 7, second.hateCount to second.replyCount)
        assertEquals("https://example.invalid/p1.jpg", second.pictures.single().url)
        assertEquals("https://example.invalid/doge.png", second.emoteUrls["[doge]"])

        val page2 = mapWbiCommentsPage(
            json.parseToJsonElement("""{"cursor":{"is_end":true},"replies":[{"rpid":9003,"ctime":1,"member":{"mid":3,"uname":"丙"},"content":{"message":"次页"}}]}""").jsonObject,
            isFirstPage = false,
        )
        assertEquals(0, page2.totalCount)
        assertFalse(page2.hasMore)

        val sub = mapSubRepliesPage(
            json.parseToJsonElement(
                """{"page":{"num":1,"size":20,"count":25},"root":{"rpid":100,"rcount":25,"ctime":10,"member":{"mid":1,"uname":"楼主"},"content":{"message":"原楼"}},""" +
                    """"replies":[{"rpid":102,"root":100,"parent":101,"ctime":30,"member":{"mid":3,"uname":"B"},"content":{"message":"回复 @A :赞同"}},""" +
                    """{"rpid":101,"root":100,"parent":100,"ctime":20,"member":{"mid":2,"uname":"A"},"content":{"message":"直回"}}]}""",
            ).jsonObject,
            requestedPage = 1,
            pageSize = 20,
        )
        assertEquals(listOf(101L, 102L), sub.replies.map { it.id })
        assertEquals(listOf(false, true), sub.replies.map { it.isReplyToSubReply })
        assertTrue(sub.hasMore && sub.root?.id == 100L)
    }

    @Test
    fun `maps video interaction relation and favorite folders cleanly`() {
        val relationBool = mapVideoInteractionState(
            json.parseToJsonElement("""{"like":true,"dislike":false,"favorite":true,"coin":2}""").jsonObject,
        )
        assertTrue(relationBool.isLiked && !relationBool.isDisliked && relationBool.isFavorited)

        val relationInt = mapVideoInteractionState(
            json.parseToJsonElement("""{"like":0,"dislike":1,"fav":0}""").jsonObject,
        )
        assertTrue(!relationInt.isLiked && relationInt.isDisliked && !relationInt.isFavorited)

        val folders = mapFavoriteFolders(
            json.parseToJsonElement(
                """{"count":2,"list":[""" +
                    """{"id":101,"title":"默认收藏夹","attr":0,"fav_state":1,"media_count":12},""" +
                    """{"id":202,"title":"稍后再看精选","attr":2,"fav_state":0,"media_count":4}]}""",
            ).jsonObject,
        )
        assertEquals(2, folders.size)
        assertTrue(folders[0].isDefault && folders[0].isFavorited && folders[0].mediaCount == 12)
        assertTrue(!folders[1].isDefault && !folders[1].isFavorited && folders[1].id == 202L)

        val created = mapCreatedFavoriteFolder(
            json.parseToJsonElement("""{"id":303,"title":"新番合集","media_count":0}""").jsonObject,
            fallbackTitle = "回退名",
        )
        assertEquals(303L, created.id)
        assertEquals("新番合集", created.title)
    }

    @Test
    fun `maps author app space banners dynamic image dimensions vertical videos and collection metadata`() {
        val baseInfo = json.parseToJsonElement(
            """{"mid":2,"name":"bilibili","face":"//example.invalid/f.jpg","top_photo":"bfs/space/old.png","top_photo_v2":{"l_img":"bfs/space/new.png"}}""",
        ).jsonObject
        val stat = json.parseToJsonElement("""{"follower":500,"following":123}""").jsonObject

        val colBanner = mapAuthorProfile(
            info = baseInfo,
            stat = stat,
            appSpace = json.parseToJsonElement(
                """{"images":{"imgUrl":"http://i0.hdslb.com/bfs/space/day.png","collection_top_simple":{"top":{"result":[{"image":"http://i0.hdslb.com/bfs/garb/col.png"}]}}}}""",
            ).jsonObject,
        )
        assertTrue(colBanner.isCollectionBanner)
        assertEquals("https://i0.hdslb.com/bfs/garb/col.png", colBanner.topBannerUrl)
        assertEquals("https://i0.hdslb.com/bfs/garb/col.png", colBanner.topBannerDarkUrl)

        val directBanner = mapAuthorProfile(
            info = baseInfo,
            appSpace = json.parseToJsonElement("""{"images":{"collection_top_simple":{"cover":"/bfs/garb/direct.png"}}}""").jsonObject,
        )
        assertTrue(directBanner.isCollectionBanner)
        assertEquals("https://i0.hdslb.com/bfs/garb/direct.png", directBanner.topBannerUrl)

        val dayNight = mapAuthorProfile(
            info = baseInfo,
            appSpace = json.parseToJsonElement("""{"images":{"imgUrl":"//i0.hdslb.com/bfs/space/day.png","night_imgurl":"bfs/space/night.png"}}""").jsonObject,
        )
        assertFalse(dayNight.isCollectionBanner)
        assertEquals("https://i0.hdslb.com/bfs/space/day.png" to "https://i0.hdslb.com/bfs/space/night.png", dayNight.topBannerUrl to dayNight.topBannerDarkUrl)

        val webV2 = mapAuthorProfile(info = baseInfo, stat = stat)
        assertEquals("https://i0.hdslb.com/bfs/space/new.png", webV2.topBannerUrl)
        assertEquals(123L, webV2.followingCount)
        assertEquals(
            "https://i0.hdslb.com/bfs/space/default.png",
            mapAuthorProfile(json.parseToJsonElement("""{"mid":3,"name":"UP","top_photo":"bfs/space/default.png"}""").jsonObject).topBannerUrl,
        )

        val dynamics = mapAuthorDynamics(
            json.parseToJsonElement(
                """{"has_more":false,"offset":"","items":[""" +
                    """{"id_str":"v1","type":"DYNAMIC_TYPE_AV","modules":{"module_author":{"name":"竖屏UP","pub_ts":1700000600},"module_dynamic":{"major":{"archive":{"bvid":"BV1VERT00001","title":"竖屏演示","cover":"//example.invalid/v.jpg","duration_text":"00:45","type":2,"stat":{"play":"2.4万","danmaku":"66"},"dimension":{"width":1080,"height":1920,"rotate":0}}}}}},""" +
                    """{"id_str":"v2","type":"DYNAMIC_TYPE_AV","modules":{"module_author":{"name":"旋转UP","pub_ts":1700000650},"module_dynamic":{"major":{"archive":{"bvid":"BV1VERT00002","title":"旋转竖屏","cover":"//example.invalid/v2.jpg","dimension":{"width":1920,"height":1080,"rotate":1}}}}}},""" +
                    """{"id_str":"d1","type":"DYNAMIC_TYPE_DRAW","modules":{"module_author":{"name":"图文UP","pub_ts":1700000700},"module_dynamic":{"major":{"opus":{"title":"图集标题","summary":{"text":"图文正文"},"pics":[{"url":"//example.invalid/long.jpg","width":800,"height":2400},{"url":"//example.invalid/anim.gif","width":600,"height":600}]}},"additional":{"ugc":{"bvid":"BV1LINK00001","title":"关联视频","cover":"//example.invalid/link.jpg","duration":"03:20","desc_second":"1.5万观看"}}}}}]}""",
            ).jsonObject,
        )
        val vert = dynamics.items[0]
        assertTrue(vert.isVerticalVideo && vert.typeLabel == "竖屏视频")
        assertEquals(1080 to 1920, vert.videoWidth to vert.videoHeight)
        assertEquals("2.4万" to "66", vert.videoPlayCountText to vert.videoDanmakuCountText)
        assertTrue(dynamics.items[1].isVerticalVideo && dynamics.items[1].videoWidth == 1080 && dynamics.items[1].videoHeight == 1920)

        val draw = dynamics.items[2]
        assertEquals(AuthorDynamicType.DRAW, draw.type)
        assertEquals("图集标题" to "图文正文", draw.title to draw.text)
        assertTrue(draw.images.size == 2 && draw.images[0].isLongImage && draw.images[1].isGif)
        assertEquals("BV1LINK00001" to "03:20", draw.videoBvid to draw.videoDurationText)
        assertEquals("1.5万观看", draw.videoPlayCountText)

        val colPage = mapAuthorCollections(
            data = json.parseToJsonElement(
                """{"items_lists":{"seasons_list":[{"meta":{"season_id":11,"mid":1001,"name":"合集一","cover":"//example.invalid/c.jpg","total":10,"ptime":1700000800},"archives":[{"bvid":"BV1A","title":"视频A","pic":"","duration":90,"pubdate":1700000500,"stat":{"view":54321}}]}]}}""",
            ).jsonObject,
            fallbackMid = 1001L,
            creatorName = "UP",
        )
        assertEquals(1700000800L, colPage.collections.single().updatedAtEpochSeconds)
        assertEquals(54321L, colPage.collections.single().previewVideos.single().viewCount)

        val archives = mapCollectionArchives(
            data = json.parseToJsonElement(
                """{"archives":[{"bvid":"BV1A","title":"A","pic":"","duration":100,"pubdate":1700000100,"stat":{"view":999}},{"bvid":"BV1B","title":"B","pic":"","duration":120,"pubdate":1700000200,"play":777}]}""",
            ).jsonObject,
            creatorName = "UP",
            creatorMid = 1001L,
        )
        assertEquals(listOf(999L, 777L), archives.map { it.viewCount })
    }

    @Test
    fun `falls back from bilibili default placeholder collection cover to newest archive cover and populates secondary cover`() {
        val page = mapAuthorCollections(
            data = json.parseToJsonElement(
                """{"items_lists":{"seasons_list":[{"meta":{"season_id":9884681,"mid":3546,"name":"合集·角色EP","cover":"https://s1.hdslb.com/bfs/templar/york-static/viedeo_material_default.png","total":14,"ptime":1797476400},"archives":[{"bvid":"BV1OLD","title":"旧视频","pic":"http://i0.hdslb.com/bfs/archive/old.jpg","duration":120,"pubdate":1790000000},{"bvid":"BV1MID","title":"次新视频","pic":"http://i1.hdslb.com/bfs/archive/mid.jpg","duration":180,"pubdate":1795000000},{"bvid":"BV1NEW","title":"最新视频","pic":"http://i2.hdslb.com/bfs/archive/new.jpg","duration":200,"pubdate":1797476400}]}]}}""",
            ).jsonObject,
            fallbackMid = 3546L,
            creatorName = "异环",
        )
        val col = page.collections.single()
        assertEquals("https://i2.hdslb.com/bfs/archive/new.jpg", col.coverUrl)
        assertEquals("https://i1.hdslb.com/bfs/archive/mid.jpg", col.secondaryCoverUrl)
    }

    @Test
    fun `maps created collected favorite folders and favorite resource items cleanly`() {
        val (created, createdMore) = mapCreatedFavoriteFoldersPage(
            json.parseToJsonElement(
                """{"has_more":false,"list":[{"id":101,"title":"默认收藏夹","attr":1,"cover":"http://i0.hdslb.com/bfs/archive/a.jpg","media_count":15,"mtime":1700001000},{"id":202,"title":"音乐","attr":2,"cover":"https://s1.hdslb.com/bfs/templar/york-static/viedeo_material_default.png","media_count":3,"mtime":1700002000}]}""",
            ).jsonObject,
        )
        assertFalse(createdMore)
        assertEquals(2, created.size)
        assertTrue(created[0].isDefault && created[0].isPrivate && created[0].coverUrl == "https://i0.hdslb.com/bfs/archive/a.jpg")
        assertTrue(!created[1].isDefault && !created[1].isPrivate && created[1].coverUrl == "")

        val (collected, collectedMore) = mapCollectedFavoriteFoldersPage(
            json.parseToJsonElement(
                """{"has_more":true,"list":[{"id":801,"title":"公开收藏夹","type":11,"cover":"//i0.hdslb.com/bfs/archive/c1.jpg","media_count":8,"upper":{"mid":55,"name":"创建者甲"}},{"id":901,"title":"精选合集","type":21,"cover":"http://i1.hdslb.com/bfs/archive/c2.jpg","media_count":12,"upper":{"mid":66,"name":"创建者乙"}}]}""",
            ).jsonObject,
        )
        assertTrue(collectedMore)
        assertTrue(collected[0].isCollected && !collected[0].isSeason && collected[0].creatorName == "创建者甲")
        assertTrue(collected[1].isCollected && collected[1].isSeason && collected[1].creatorName == "创建者乙")

        val resPage = mapFavoriteResourcesPage(
            json.parseToJsonElement(
                """{"has_more":true,"info":{"id":101,"title":"默认收藏夹","media_count":50},"medias":[{"id":5001,"type":2,"bvid":"BV1TEST0001","title":"妮夏实机","cover":"http://i0.hdslb.com/bfs/archive/v1.jpg","duration":367,"attr":0,"upper":{"mid":77,"name":"异环","face":"//i0.hdslb.com/face.jpg"},"cnt_info":{"play":1376000,"danmaku":2575}},{"id":5002,"type":2,"bvid":"BV1DEAD0001","title":"已失效视频","cover":"","duration":0,"attr":9}]}""",
            ).jsonObject,
            requestedPage = 1,
        )
        assertTrue(resPage.hasMore)
        assertEquals(2, resPage.items.size)
        assertEquals("异环", resPage.items[0].creatorName)
        assertEquals("06:07", resPage.items[0].durationText)
        assertEquals(1376000L to 2575L, resPage.items[0].viewCount to resPage.items[0].danmakuCount)
        assertFalse(resPage.items[0].isInvalid)
        assertTrue(resPage.items[1].isInvalid)

        val (page2, page2More) = mapCreatedFavoriteFoldersPage(
            json.parseToJsonElement(
                """{"has_more":false,"list":[{"id":301,"title":"第21个夹","attr":2,"media_count":4},{"id":302,"title":"第22个夹","attr":3,"media_count":2}]}""",
            ).jsonObject,
            requestedPage = 2,
        )
        assertFalse(page2More)
        assertTrue(page2.none { it.isDefault })
    }

    @Test
    fun `maps web recommend feed filtering ads and non-video items while preserving showlist tokens`() {
        val page = mapWebRecommendFeed(
            json.parseToJsonElement(
                """
                {
                  "item": [
                    {"id": 1001, "bvid": "BV1GOOD0001", "goto": "av", "title": "优质&amp;视频", "pic": "//i0.hdslb.com/1.jpg", "duration": 210, "pubdate": 1700000100, "owner": {"mid": 10, "name": "UP甲", "face": "//i0.hdslb.com/f1.jpg"}, "stat": {"view": 50000, "like": 3200, "danmaku": 120}, "is_followed": 1, "rcmd_reason": {"reason_type": 1, "content": "已关注"}},
                    {"id": 1002, "bvid": "BV1AD000001", "goto": "av", "title": "推广", "business_info": {"is_ad_loc": true}, "owner": {"mid": 20, "name": "广告"}, "stat": {"view": 100}},
                    {"id": 1003, "bvid": "", "goto": "live", "title": "直播间", "room_info": {"room_id": 1}},
                    {"id": 1004, "bvid": "BV1OGV00001", "goto": "ogv", "title": "番剧", "ogv_info": {"season_id": 1}},
                    {"id": 1005, "bvid": "BV1VERT0001", "goto": "vertical_av", "title": "竖屏推荐", "pic": "//i0.hdslb.com/2.jpg", "duration": 45, "owner": {"mid": 11, "name": "UP乙"}, "stat": {"view": 12000, "like": 900}}
                  ]
                }
                """.trimIndent(),
            ).jsonObject,
        )
        assertEquals(listOf("BV1GOOD0001", "BV1VERT0001"), page.items.map { it.bvid })
        assertTrue(page.items[0].isFollowed && page.items[0].title == "优质&视频")
        assertTrue(page.items[1].resolvedIsVertical)
        assertEquals(listOf("av_1001", "av_1002", "live_1003", "ogv_1004", "vertical_av_1005"), page.showlistTokens)
    }

    @Test
    fun `maps video tag entries, tag diffusion archives with rotated vertical dimensions, tag info, and search suggest`() {
        val tags = mapVideoTagEntries(
            json.parseToJsonElement(
                """[
                  {"tag_id": 101, "tag_name": "#编程vlog#", "tag_type": "old_channel"},
                  {"tag_id": 102, "tag_name": "Rust", "tag_type": "topic"},
                  {"tag_id": 103, "tag_name": "rust", "tag_type": "old_channel"},
                  {"tag_id": 0, "tag_name": "BGM曲目", "tag_type": "bgm"}
                ]""",
            ) as kotlinx.serialization.json.JsonArray,
        )
        assertEquals(listOf("编程vlog", "Rust", "BGM曲目"), tags.map { it.name })
        assertEquals(listOf(101L, 102L, 0L), tags.map { it.id })

        val detail = mapVideoView(
            data = json.parseToJsonElement(
                """{"bvid":"BV1TAG00001","aid":1,"cid":2,"title":"竖屏测试","desc":"简介","owner":{"mid":9,"name":"甲"},"dimension":{"width":1920,"height":1080,"rotate":1}}""",
            ).jsonObject,
            tags = tags,
        )
        assertTrue(detail.resolvedIsVertical)
        assertEquals(1080 to 1920, detail.width to detail.height)
        assertEquals(listOf("编程vlog", "Rust", "BGM曲目"), detail.tagNames)

        val topVideos = mapTagTopVideos(
            json.parseToJsonElement(
                """[{"bvid":"BV1TOP00001","aid":77,"title":"标签热门","owner":{"mid":3,"name":"丙"},"stat":{"view":8800,"like":600,"coin":120,"favorite":300},"duration":60,"tnamev2":"动画短片","dimension":{"width":720,"height":1280,"rotate":0}}]""",
            ) as kotlinx.serialization.json.JsonArray,
            seedTag = tags[1],
        )
        assertEquals(1, topVideos.size)
        assertTrue(topVideos[0].resolvedIsVertical && topVideos[0].tname == "动画短片")
        assertEquals(listOf("Rust"), topVideos[0].resolvedTagNames)

        val info = mapTagInfo(
            json.parseToJsonElement("""{"tag_id":2608443,"tag_name":"#Rust#","count":{"use":12345}}""").jsonObject,
        )
        assertEquals(2608443L, info?.first?.id)
        assertEquals("Rust", info?.first?.name)
        assertEquals(12345L, info?.second)

        val suggest = mapSearchSuggestTerms(
            json.parseToJsonElement("""{"code":0,"result":{"tag":[{"value":"rust教程"},{"term":"rust语言"},{"value":"RUST教程"}]}}""").jsonObject,
        )
        assertEquals(listOf("rust教程", "rust语言"), suggest)
    }

    private fun fixture(name: String): JsonObject {
        val content = checkNotNull(javaClass.getResource("/fixtures/bilibili/$name")).readText()
        return json.parseToJsonElement(content).jsonObject
    }
}
