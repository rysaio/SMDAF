package com.smdaf.app.data.bilibili

import com.smdaf.app.domain.AuthorDynamicItem
import com.smdaf.app.domain.AuthorDynamicType
import com.smdaf.app.domain.AuthorDynamicsPage
import com.smdaf.app.domain.AuthorProfile
import com.smdaf.app.domain.AuthorVideosPage
import com.smdaf.app.domain.DiscussionComment
import com.smdaf.app.domain.FeedPage
import com.smdaf.app.domain.FollowedCreator
import com.smdaf.app.domain.FollowingsPage
import com.smdaf.app.domain.SearchCreator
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

internal fun mapNav(data: JsonObject): NavData {
    val wbiImg = data.obj("wbi_img")
    return NavData(
        isLogin = data["isLogin"]?.jsonPrimitive?.booleanOrNull ?: false,
        uname = data.string("uname"),
        mid = data.long("mid"),
        face = normalizeUrl(data.string("face")),
        wbiImgUrl = normalizeUrl(wbiImg?.string("img_url").orEmpty()),
        wbiSubUrl = normalizeUrl(wbiImg?.string("sub_url").orEmpty()),
    )
}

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

internal fun mapSearchCreators(data: JsonObject): List<SearchCreator> =
    (data["result"] as? JsonArray).orEmpty()
        .mapNotNull(::mapSearchCreatorItem)
        .distinctBy { it.mid }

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

internal fun mapAuthorProfile(info: JsonObject, stat: JsonObject? = null): AuthorProfile {
    val official = info.obj("official")
    val officialTitle = official?.string("title").orEmpty()
        .ifBlank { official?.string("desc").orEmpty() }
    return AuthorProfile(
        mid = info.long("mid"),
        name = info.string("name").ifBlank { "UP 主" },
        avatarUrl = normalizeUrl(info.string("face")),
        sign = info.string("sign"),
        level = info.int("level"),
        officialTitle = officialTitle,
        followerCount = stat?.nullableLong("follower"),
        followingCount = stat?.nullableLong("following"),
        isFollowed = info["is_followed"]?.jsonPrimitive?.booleanOrNull ?: false,
    )
}

internal fun mapRelationFollowed(data: JsonObject): Boolean {
    val attribute = data.int("attribute")
    return attribute == 2 || attribute == 6
}

internal fun mapFollowingsCreators(data: JsonObject): List<FollowedCreator> =
    (data["list"] as? JsonArray).orEmpty().mapNotNull { element ->
        val item = element as? JsonObject ?: return@mapNotNull null
        val mid = item.long("mid")
        val name = item.string("uname").trim()
        if (mid <= 0L || name.isBlank()) return@mapNotNull null
        FollowedCreator(
            mid = mid,
            name = name,
            avatarUrl = normalizeUrl(item.string("face")),
            sign = item.string("sign").trim(),
        )
    }.distinctBy { it.mid }

internal fun mapFollowingsPage(
    data: JsonObject,
    requestedPage: Int,
    pageSize: Int,
): FollowingsPage {
    val creators = mapFollowingsCreators(data)
    val total = data.int("total")
    val hasMore = creators.isNotEmpty() && total > 0 && requestedPage * pageSize < total
    return FollowingsPage(
        creators = creators,
        page = requestedPage,
        total = total,
        hasMore = hasMore,
    )
}

internal fun mapAuthorVideos(data: JsonObject, profile: AuthorProfile): AuthorVideosPage {
    val list = data.obj("list") ?: JsonObject(emptyMap())
    val videos = (list["vlist"] as? JsonArray).orEmpty().mapNotNull { element ->
        val item = element as? JsonObject ?: return@mapNotNull null
        val bvid = item.string("bvid")
        if (bvid.isBlank()) return@mapNotNull null
        SearchVideo(
            bvid = bvid,
            title = cleanHtml(item.string("title")),
            creatorName = item.string("author").ifBlank { profile.name },
            creatorId = item.long("mid").takeIf { it > 0 } ?: profile.mid,
            coverUrl = normalizeUrl(item.string("pic")),
            durationText = item.string("length"),
            publishedAtEpochSeconds = item.long("created"),
            viewCount = item.long("play"),
        )
    }
    val page = data.obj("page") ?: JsonObject(emptyMap())
    val count = page.int("count")
    val size = page.int("ps").takeIf { it > 0 } ?: videos.size.coerceAtLeast(1)
    val current = page.int("pn").takeIf { it > 0 } ?: 1
    val updatedProfile = if (count > 0) profile.copy(videoCount = count) else profile
    return AuthorVideosPage(
        profile = updatedProfile,
        videos = videos,
        page = current,
        totalCount = count,
        hasMore = videos.isNotEmpty() && count > 0 && current * size < count,
    )
}

internal fun mapAuthorDynamics(data: JsonObject): AuthorDynamicsPage {
    val items = (data["items"] as? JsonArray).orEmpty()
        .mapNotNull(::mapAuthorDynamicItem)
        .distinctBy { it.id }
    return AuthorDynamicsPage(
        items = items,
        hasMore = data["has_more"]?.jsonPrimitive?.booleanOrNull ?: false,
        nextOffset = data.string("offset"),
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

private fun mapSearchCreatorItem(element: JsonElement): SearchCreator? {
    val item = element as? JsonObject ?: return null
    val mid = item.long("mid")
    val name = cleanHtml(item.string("uname")).trim()
    if (mid <= 0 || name.isBlank()) return null
    val official = item.obj("official_verify")
    return SearchCreator(
        mid = mid,
        name = name,
        avatarUrl = normalizeUrl(item.string("upic")),
        sign = item.string("usign").trim(),
        followerCount = item.long("fans"),
        videoCount = item.int("videos"),
        officialVerify = official?.string("desc").orEmpty().trim(),
    )
}

private val dynamicBvidPattern = Regex("BV[0-9A-Za-z]{10}")

private fun extractBvidFromDynamicNodes(
    archive: JsonObject?,
    ugcSeason: JsonObject?,
    basic: JsonObject?,
): String {
    archive?.string("bvid")?.takeIf { it.isNotBlank() }?.let { return it }
    ugcSeason?.string("bvid")?.takeIf { it.isNotBlank() }?.let { return it }
    val jumpUrls = listOfNotNull(
        ugcSeason?.string("jump_url"),
        archive?.string("jump_url"),
        basic?.string("jump_url"),
    )
    jumpUrls.forEach { url ->
        dynamicBvidPattern.find(url)?.value?.let { return it }
    }
    return ""
}

private fun mapDynamicVideo(element: JsonElement): SubscriptionVideo? {
    val item = element as? JsonObject ?: return null
    val modules = item.obj("modules")
    val author = modules?.obj("module_author") ?: item.obj("module_author")
    val dynamic = modules?.obj("module_dynamic")
    val major = dynamic?.obj("major") ?: item.obj("major")
    val ugcSeason = major?.obj("ugc_season")
    val archive = major?.obj("archive") ?: ugcSeason?.obj("archive")
    val bvid = extractBvidFromDynamicNodes(archive, ugcSeason, item.obj("basic"))
    if (bvid.isBlank()) return null

    val title = archive?.string("title").orEmpty()
        .ifBlank { ugcSeason?.string("title").orEmpty() }
        .ifBlank { ugcSeason?.string("intro").orEmpty() }
        .ifBlank { "未命名视频" }
    val cover = archive?.string("cover").orEmpty()
        .ifBlank { ugcSeason?.string("cover").orEmpty() }
    val duration = archive?.string("duration_text").orEmpty()
        .ifBlank { ugcSeason?.string("duration_text").orEmpty() }

    return SubscriptionVideo(
        bvid = bvid,
        title = title,
        creatorName = author?.string("name").orEmpty(),
        creatorId = author?.long("mid") ?: 0L,
        coverUrl = normalizeUrl(cover),
        publishedAtEpochSeconds = author?.long("pub_ts") ?: 0L,
        durationText = duration,
        creatorAvatar = normalizeUrl(author?.string("face").orEmpty()),
    )
}

private fun mapAuthorDynamicItem(element: JsonElement): AuthorDynamicItem? {
    val item = element as? JsonObject ?: return null
    val id = item.string("id_str").ifBlank { item.string("id") }
    if (id.isBlank()) return null

    val rawType = item.string("type")
    val modules = item.obj("modules") ?: JsonObject(emptyMap())
    val author = modules.obj("module_author") ?: JsonObject(emptyMap())
    val dynamic = modules.obj("module_dynamic") ?: JsonObject(emptyMap())
    val major = dynamic.obj("major")
    val opus = major?.obj("opus")
    val ugcSeason = major?.obj("ugc_season")
    val archive = major?.obj("archive") ?: ugcSeason?.obj("archive")
    val draw = major?.obj("draw")
    val article = major?.obj("article")
    val stat = modules.obj("module_stat")

    val images = extractDynamicImages(opus, draw, article)
    val type = resolveDynamicType(rawType, archive != null || ugcSeason != null, images.isNotEmpty(), article != null)
    val text = extractDynamicText(dynamic, opus, archive ?: ugcSeason, article, rawType)
    val videoBvid = extractBvidFromDynamicNodes(archive, ugcSeason, item.obj("basic"))
    val videoTitle = archive?.string("title").orEmpty()
        .ifBlank { ugcSeason?.string("title").orEmpty() }
    val videoCover = normalizeUrl(
        archive?.string("cover").orEmpty()
            .ifBlank { ugcSeason?.string("cover").orEmpty() },
    )
    val videoDuration = archive?.string("duration_text").orEmpty()
        .ifBlank { ugcSeason?.string("duration_text").orEmpty() }

    val orig = item.obj("orig")
    val origModules = orig?.obj("modules")
    val origAuthor = origModules?.obj("module_author")
    val origDynamic = origModules?.obj("module_dynamic")
    val origMajor = origDynamic?.obj("major")
    val origArchive = origMajor?.obj("archive")
    val origOpus = origMajor?.obj("opus")
    val forwardAuthorName = origAuthor?.string("name").orEmpty()
    val forwardText = origDynamic?.obj("desc")?.string("text").orEmpty()
        .ifBlank { origOpus?.obj("summary")?.string("text").orEmpty() }
        .ifBlank { origMajor?.obj("article")?.string("title").orEmpty() }
    val forwardVideoBvid = origArchive?.string("bvid").orEmpty()
    val forwardVideoTitle = origArchive?.string("title").orEmpty()
    val forwardCover = normalizeUrl(
        origArchive?.string("cover").orEmpty()
            .ifBlank { extractDynamicImages(origOpus, origMajor?.obj("draw"), origMajor?.obj("article")).firstOrNull().orEmpty() },
    )

    val typeLabel = when (type) {
        AuthorDynamicType.VIDEO -> "视频投稿"
        AuthorDynamicType.DRAW -> "图文动态"
        AuthorDynamicType.WORD -> "文字动态"
        AuthorDynamicType.FORWARD -> "转发动态"
        AuthorDynamicType.ARTICLE -> "专栏文章"
        AuthorDynamicType.OTHER -> author.string("pub_action").ifBlank { "动态" }
    }

    return AuthorDynamicItem(
        id = id,
        type = type,
        typeLabel = typeLabel,
        authorName = author.string("name"),
        authorAvatar = normalizeUrl(author.string("face")),
        publishedAtEpochSeconds = author.long("pub_ts"),
        publishedText = author.string("pub_time"),
        text = text,
        imageUrls = images,
        videoBvid = videoBvid,
        videoTitle = videoTitle,
        videoCoverUrl = videoCover,
        videoDurationText = videoDuration,
        forwardAuthorName = forwardAuthorName,
        forwardText = forwardText,
        forwardVideoBvid = forwardVideoBvid,
        forwardVideoTitle = forwardVideoTitle,
        forwardCoverUrl = forwardCover,
        likeCount = stat?.obj("like")?.long("count") ?: 0L,
        commentCount = stat?.obj("comment")?.long("count") ?: 0L,
        forwardCount = stat?.obj("forward")?.long("count") ?: 0L,
    )
}

private fun resolveDynamicType(
    rawType: String,
    hasArchive: Boolean,
    hasImages: Boolean,
    hasArticle: Boolean,
): AuthorDynamicType = when {
    rawType == "DYNAMIC_TYPE_AV" || hasArchive -> AuthorDynamicType.VIDEO
    rawType == "DYNAMIC_TYPE_FORWARD" -> AuthorDynamicType.FORWARD
    rawType == "DYNAMIC_TYPE_ARTICLE" || hasArticle -> AuthorDynamicType.ARTICLE
    rawType == "DYNAMIC_TYPE_DRAW" || hasImages -> AuthorDynamicType.DRAW
    rawType == "DYNAMIC_TYPE_WORD" -> AuthorDynamicType.WORD
    else -> AuthorDynamicType.OTHER
}

private fun extractDynamicText(
    dynamic: JsonObject,
    opus: JsonObject?,
    archive: JsonObject?,
    article: JsonObject?,
    rawType: String,
): String {
    val opusTitle = opus?.string("title").orEmpty().trim()
    val opusSummary = opus?.obj("summary")?.string("text").orEmpty().trim()
    val opusText = listOf(opusTitle, opusSummary).filter { it.isNotBlank() }.joinToString("\n")
    if (opusText.isNotBlank()) return opusText

    val descText = dynamic.obj("desc")?.string("text").orEmpty().trim()
    if (descText.isNotBlank()) return descText

    val articleTitle = article?.string("title").orEmpty().trim()
    val articleSummary = article?.string("summary").orEmpty().trim()
    val articleText = listOf(articleTitle, articleSummary).filter { it.isNotBlank() }.joinToString("\n")
    if (articleText.isNotBlank()) return articleText

    val archiveDesc = archive?.string("desc").orEmpty().trim()
    if (archiveDesc.isNotBlank()) return archiveDesc

    return if (rawType == "DYNAMIC_TYPE_FORWARD") "转发动态" else ""
}

private fun extractDynamicImages(
    opus: JsonObject?,
    draw: JsonObject?,
    article: JsonObject?,
): List<String> {
    val opusPics = (opus?.get("pics") as? JsonArray).orEmpty().mapNotNull { pic ->
        (pic as? JsonObject)?.string("url")?.let(::normalizeUrl)?.takeIf { it.isNotBlank() }
    }
    if (opusPics.isNotEmpty()) return opusPics

    val drawPics = (draw?.get("items") as? JsonArray).orEmpty().mapNotNull { item ->
        (item as? JsonObject)?.string("src")?.let(::normalizeUrl)?.takeIf { it.isNotBlank() }
    }
    if (drawPics.isNotEmpty()) return drawPics

    return (article?.get("covers") as? JsonArray).orEmpty().mapNotNull { cover ->
        cover.jsonPrimitive.contentOrNull?.let(::normalizeUrl)?.takeIf { it.isNotBlank() }
    }
}

private fun JsonObject.string(key: String): String =
    this[key]?.jsonPrimitive?.contentOrNull.orEmpty()

private fun JsonObject.long(key: String): Long =
    this[key]?.jsonPrimitive?.longOrNull ?: 0L

private fun JsonObject.nullableLong(key: String): Long? =
    this[key]?.jsonPrimitive?.longOrNull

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
