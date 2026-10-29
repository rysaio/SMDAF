package com.smdaf.app.data.bilibili

import com.smdaf.app.domain.DiscussionComment
import com.smdaf.app.domain.FeedPage
import com.smdaf.app.domain.SearchVideo
import com.smdaf.app.domain.SubscriptionVideo
import com.smdaf.app.domain.VideoDetail
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

internal fun mapNav(data: JsonObject): NavData = NavData(
    isLogin = data["isLogin"]?.jsonPrimitive?.booleanOrNull ?: false,
    uname = data.string("uname"),
    mid = data.long("mid"),
    face = normalizeUrl(data.string("face")),
)

internal fun mapSearch(data: JsonObject, requestedPage: Int): SearchData {
    val videos = (data["result"] as? JsonArray).orEmpty().mapNotNull(::mapSearchItem)
    return SearchData(
        result = videos.map { item ->
            SearchItemDto(
                type = "video",
                aid = 0,
                bvid = item.bvid,
                title = item.title,
                author = item.creatorName,
                mid = item.creatorId,
                pic = item.coverUrl,
                duration = item.durationText,
                pubdate = item.publishedAtEpochSeconds,
                play = item.viewCount,
            )
        },
        page = data.int("page").takeIf { it > 0 } ?: requestedPage,
        numberOfPages = data.int("numPages").takeIf { it > 0 } ?: 1,
        numberOfResults = data.int("numResults").takeIf { it > 0 } ?: videos.size,
    )
}

internal fun mapFollowingFeed(data: JsonObject): FeedPage {
    val items = (data["items"] ?: data["cards"])
        ?.takeIf { it is JsonArray }
        ?.jsonArray
        .orEmpty()
    return FeedPage(
        videos = items.mapNotNull(::mapDynamicVideo).distinctBy { it.bvid },
        hasMore = data["has_more"]?.jsonPrimitive?.booleanOrNull ?: false,
        nextOffset = data.string("offset"),
    )
}

internal fun mapVideoView(data: JsonObject): VideoDetail {
    val owner = data.obj("owner") ?: JsonObject(emptyMap())
    return VideoDetail(
        bvid = data.string("bvid"),
        aid = data.long("aid"),
        cid = data.long("cid"),
        title = data.string("title"),
        description = data.string("desc"),
        creatorName = owner.string("name"),
        creatorId = owner.long("mid"),
        creatorAvatar = normalizeUrl(owner.string("face")),
        publishedAtEpochSeconds = data.long("pubdate"),
        durationSeconds = data.long("duration"),
        coverUrl = normalizeUrl(data.string("pic")),
    )
}

internal fun mapReplies(data: JsonObject): List<DiscussionComment> =
    (data["replies"] as? JsonArray).orEmpty().mapNotNull { element ->
        val reply = element as? JsonObject ?: return@mapNotNull null
        val member = reply.obj("member") ?: return@mapNotNull null
        val content = reply.obj("content") ?: return@mapNotNull null
        DiscussionComment(
            id = reply.long("rpid"),
            author = member.string("uname"),
            text = content.string("message"),
            likeCount = reply.long("like"),
            createdAtEpochSeconds = reply.long("ctime"),
        )
    }

private fun mapSearchItem(element: JsonElement): SearchVideo? {
    val item = element as? JsonObject ?: return null
    val bvid = item.string("bvid")
    if (bvid.isBlank()) return null
    if (item.int("is_union_video") == 1) return null
    return SearchVideo(
        bvid = bvid,
        title = cleanHtml(item.string("title")),
        creatorName = item.string("author"),
        creatorId = item.long("mid"),
        coverUrl = normalizeUrl(item.string("pic")),
        durationText = item.string("duration"),
        publishedAtEpochSeconds = item.long("pubdate"),
        viewCount = item.long("play"),
    )
}

private fun mapDynamicVideo(element: JsonElement): SubscriptionVideo? {
    val item = element as? JsonObject ?: return null
    val modules = item.obj("modules")
    val author = modules?.obj("module_author") ?: item.obj("module_author")
    val dynamic = modules?.obj("module_dynamic")
    val archive = dynamic?.obj("major")?.obj("archive")
        ?: item.obj("major")?.obj("archive")
    val bvid = archive?.string("bvid").orEmpty()
    if (bvid.isBlank()) return null

    return SubscriptionVideo(
        bvid = bvid,
        title = archive?.string("title").orEmpty().ifBlank { "未命名视频" },
        creatorName = author?.string("name").orEmpty(),
        creatorId = author?.long("mid") ?: 0L,
        coverUrl = normalizeUrl(archive?.string("cover").orEmpty()),
        publishedAtEpochSeconds = author?.long("pub_ts") ?: 0L,
        durationText = archive?.string("duration_text").orEmpty(),
    )
}

private fun JsonObject.string(key: String): String =
    this[key]?.jsonPrimitive?.contentOrNull.orEmpty()

private fun JsonObject.long(key: String): Long =
    this[key]?.jsonPrimitive?.longOrNull ?: 0L

private fun JsonObject.int(key: String): Int =
    this[key]?.jsonPrimitive?.intOrNull ?: 0

private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

private fun cleanHtml(input: String): String =
    input
        .replace(Regex("<[^>]+>"), "")
        .replace("&amp;", "&")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&lt;", "<")
        .replace("&gt;", ">")

private fun normalizeUrl(value: String): String = when {
    value.startsWith("//") -> "https:$value"
    value.startsWith("http://") -> value.replaceFirst("http://", "https://")
    else -> value
}
