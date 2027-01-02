package com.smdaf.app.data.bilibili

import com.smdaf.app.domain.AuthorCollectionSummary
import com.smdaf.app.domain.AuthorCollectionsPage
import com.smdaf.app.domain.AuthorDynamicImage
import com.smdaf.app.domain.AuthorDynamicItem
import com.smdaf.app.domain.AuthorDynamicType
import com.smdaf.app.domain.AuthorDynamicsPage
import com.smdaf.app.domain.AuthorProfile
import com.smdaf.app.domain.AuthorVideosPage
import com.smdaf.app.domain.BilibiliFavoriteFolder
import com.smdaf.app.domain.CommentPage
import com.smdaf.app.domain.CommentPicture
import com.smdaf.app.domain.CommentSubRepliesPage
import com.smdaf.app.domain.DiscussionComment
import com.smdaf.app.domain.FavoriteResourceItem
import com.smdaf.app.domain.FavoriteResourcesPage
import com.smdaf.app.domain.FeedPage
import com.smdaf.app.domain.FollowedCreator
import com.smdaf.app.domain.FollowingsPage
import com.smdaf.app.domain.PlaylistItem
import com.smdaf.app.domain.RecallSource
import com.smdaf.app.domain.RecommendationCandidate
import com.smdaf.app.domain.SearchCreator
import com.smdaf.app.domain.SearchVideo
import com.smdaf.app.domain.SubscriptionVideo
import com.smdaf.app.domain.VideoChapter
import com.smdaf.app.domain.VideoDetail
import com.smdaf.app.domain.VideoInteractionState
import com.smdaf.app.domain.VideoPage
import com.smdaf.app.domain.VideoSeasonInfo
import com.smdaf.app.domain.VideoStaffMember
import com.smdaf.app.domain.VideoStat
import com.smdaf.app.domain.VideoTag
import com.smdaf.app.domain.normalizeChronologicalOrder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlin.math.roundToLong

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
                upic = item.creatorAvatar,
                duration = item.durationText,
                pubdate = item.publishedAtEpochSeconds,
                play = item.viewCount,
                danmaku = item.danmakuCount,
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

internal fun mapVideoView(
    data: JsonObject,
    tags: List<VideoTag> = emptyList(),
): VideoDetail {
    val owner = data.obj("owner") ?: JsonObject(emptyMap())
    val creatorName = owner.string("name")
    val creatorId = owner.long("mid")
    val season = data.obj("ugc_season")?.let { seasonObj ->
        mapVideoSeasonInfo(seasonObj, fallbackCreatorName = creatorName, fallbackCreatorId = creatorId)
    }
    val pages = mapVideoPages(data["pages"] as? JsonArray)
    val staff = mapVideoStaff(data["staff"] as? JsonArray)
    val resolvedCid = data.long("cid").takeIf { it > 0L } ?: pages.firstOrNull()?.cid ?: 0L
    val (dimW, dimH) = extractVideoDimensions(data)
    val isStory = data["is_story"]?.jsonPrimitive?.booleanOrNull == true
    val isVertical = isStory || (dimW > 0 && dimH > 0 && dimH > dimW)
    return VideoDetail(
        bvid = data.string("bvid"),
        aid = data.long("aid"),
        cid = resolvedCid,
        title = data.string("title"),
        description = data.string("desc"),
        creatorName = creatorName,
        creatorId = creatorId,
        creatorAvatar = normalizeUrl(owner.string("face")),
        publishedAtEpochSeconds = data.long("pubdate"),
        durationSeconds = data.long("duration"),
        coverUrl = normalizeUrl(data.string("pic")),
        tname = data.string("tname").ifBlank { data.string("tname_v2") },
        stat = mapVideoStat(data.obj("stat")),
        tags = tags,
        width = dimW,
        height = dimH,
        isVertical = isVertical,
        ugcSeason = season,
        pages = pages,
        staff = staff,
    )
}

internal fun mapVideoStaff(array: JsonArray?): List<VideoStaffMember> {
    if (array == null || array.isEmpty()) return emptyList()
    return array.mapNotNull { element ->
        val obj = element as? JsonObject ?: return@mapNotNull null
        val mid = obj.long("mid")
        val name = cleanHtml(obj.string("name")).trim()
        if (mid <= 0L || name.isBlank()) return@mapNotNull null
        val role = cleanHtml(obj.string("title")).trim().ifBlank { "参演" }
        VideoStaffMember(
            mid = mid,
            name = name,
            role = role,
            avatarUrl = normalizeUrl(obj.string("face")),
            followerCount = obj.long("follower").coerceAtLeast(0L),
        )
    }.distinctBy { it.mid }
}

internal fun mapVideoPages(array: JsonArray?): List<VideoPage> {
    if (array == null || array.isEmpty()) return emptyList()
    return array.mapIndexedNotNull { index, element ->
        val obj = element as? JsonObject ?: return@mapIndexedNotNull null
        val cid = obj.long("cid")
        if (cid <= 0L) return@mapIndexedNotNull null
        val pageNum = obj.int("page").takeIf { it > 0 } ?: (index + 1)
        val partTitle = cleanHtml(obj.string("part")).trim().ifBlank { "P$pageNum" }
        VideoPage(
            cid = cid,
            page = pageNum,
            part = partTitle,
            durationSeconds = obj.long("duration").coerceAtLeast(0L),
        )
    }.distinctBy { it.cid }.sortedBy { it.page }
}

/**
 * 映射 `x/player/wbi/v2` 返回的 `view_points` 官方分段章节：
 * 仅保留有效章节（`type == 2` 或未标注 `type`），过滤非章节高能/无效区间并按起始时间升序归一化。
 */
internal fun mapVideoChapters(data: JsonObject): List<VideoChapter> {
    val points = data["view_points"] as? JsonArray ?: return emptyList()
    val raw = points.mapNotNull { element ->
        val obj = element as? JsonObject ?: return@mapNotNull null
        val type = obj["type"]?.jsonPrimitive?.intOrNull
        if (type != null && type != 2 && type != 0) return@mapNotNull null
        val title = cleanHtml(obj.string("content")).trim()
        if (title.isBlank()) return@mapNotNull null
        val fromSec = obj["from"]?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null
        if (!fromSec.isFinite() || fromSec < 0.0) return@mapNotNull null
        val toSec = obj["to"]?.jsonPrimitive?.doubleOrNull?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
        val startMs = (fromSec * 1_000.0).roundToLong().coerceAtLeast(0L)
        val endMs = if (toSec > 0.0) (toSec * 1_000.0).roundToLong() else 0L
        if (endMs > 0L && endMs <= startMs) return@mapNotNull null
        val coverUrl = normalizeUrl(obj.string("imgUrl").ifBlank { obj.string("img_url") })
        VideoChapter(
            title = title,
            startMs = startMs,
            endMs = endMs,
            coverUrl = coverUrl,
        )
    }.sortedBy { it.startMs }.distinctBy { it.startMs }
    if (raw.isEmpty()) return emptyList()
    return raw.mapIndexed { index, chapter ->
        if (chapter.endMs > chapter.startMs) {
            chapter
        } else {
            val nextStart = raw.getOrNull(index + 1)?.startMs ?: 0L
            if (nextStart > chapter.startMs) chapter.copy(endMs = nextStart) else chapter
        }
    }
}

internal fun mapAuthorCollections(
    data: JsonObject,
    fallbackMid: Long,
    creatorName: String = "",
): AuthorCollectionsPage {
    val itemsLists = data.obj("items_lists") ?: JsonObject(emptyMap())
    val seasons = (itemsLists["seasons_list"] as? JsonArray).orEmpty().mapNotNull { el ->
        mapCollectionEntry(el as? JsonObject ?: return@mapNotNull null, isSeries = false, fallbackMid = fallbackMid, creatorName = creatorName)
    }
    val series = (itemsLists["series_list"] as? JsonArray).orEmpty().mapNotNull { el ->
        mapCollectionEntry(el as? JsonObject ?: return@mapNotNull null, isSeries = true, fallbackMid = fallbackMid, creatorName = creatorName)
    }
    val combined = seasons + series
    val page = itemsLists.obj("page") ?: data.obj("page")
    val total = page?.int("total") ?: 0
    val pageNum = page?.int("page_num")?.takeIf { it > 0 } ?: 1
    val pageSize = page?.int("page_size")?.takeIf { it > 0 } ?: 20
    val hasMore = total > 0 && pageNum * pageSize < total && combined.isNotEmpty()
    return AuthorCollectionsPage(
        collections = combined,
        hasMore = hasMore,
    )
}

internal fun mapCollectionArchives(
    data: JsonObject,
    creatorName: String = "",
    creatorMid: Long = 0L,
): List<PlaylistItem> =
    (data["archives"] as? JsonArray).orEmpty().mapNotNull { el ->
        val item = el as? JsonObject ?: return@mapNotNull null
        val bvid = item.string("bvid").ifBlank { return@mapNotNull null }
        val durationSec = item.long("duration")
        PlaylistItem(
            bvid = bvid,
            title = cleanHtml(item.string("title")),
            creatorName = creatorName,
            creatorId = creatorMid,
            coverUrl = normalizeUrl(item.string("pic")),
            durationText = if (durationSec > 0L) formatDurationText(durationSec) else item.string("duration_text"),
            publishedAtEpochSeconds = item.long("pubdate").takeIf { it > 0L } ?: item.long("ctime"),
            viewCount = item.obj("stat")?.long("view")?.takeIf { it > 0L } ?: item.long("play").coerceAtLeast(0L),
        )
    }.distinctBy { it.bvid }.normalizeChronologicalOrder()

internal fun mapRelatedVideos(items: JsonArray): List<RecommendationCandidate> =
    items.mapNotNull { (it as? JsonObject)?.let { obj -> mapArchiveCandidate(obj, RecallSource.RELATED) } }
        .distinctBy { it.bvid }

internal fun mapTagTopVideos(items: JsonArray, seedTag: VideoTag? = null): List<RecommendationCandidate> =
    items.mapNotNull { (it as? JsonObject)?.let { obj -> mapArchiveCandidate(obj, RecallSource.TAG_DIFFUSION, seedTag) } }
        .distinctBy { it.bvid }

internal fun mapTagDetailVideos(data: JsonObject, seedTag: VideoTag? = null): List<RecommendationCandidate> {
    val archives = (data.obj("news")?.get("archives") as? JsonArray).orEmpty()
    val infoObj = data.obj("info")
    val resolvedTag = seedTag ?: infoObj?.let { info ->
        val name = normalizeBilibiliTagName(info.string("tag_name"))
        val id = info.long("tag_id")
        if (name.isNotEmpty() && id > 0L) VideoTag(id = id, name = name) else null
    }
    return archives.mapNotNull { (it as? JsonObject)?.let { obj -> mapArchiveCandidate(obj, RecallSource.TAG_DIFFUSION, resolvedTag) } }
        .distinctBy { it.bvid }
}

internal fun mapTagInfo(data: JsonObject): Pair<VideoTag, Long>? {
    val id = data.long("tag_id")
    val name = normalizeBilibiliTagName(data.string("tag_name"))
    if (id <= 0L || name.isBlank()) return null
    val useCount = data.obj("count")?.long("use") ?: 0L
    return VideoTag(id = id, name = name) to useCount
}

internal fun mapSearchSuggestTerms(root: JsonObject): List<String> {
    val resultObj = root.obj("result") ?: root.obj("data")?.obj("result") ?: return emptyList()
    val tags = (resultObj["tag"] as? JsonArray).orEmpty()
    return tags.mapNotNull { el ->
        val obj = el as? JsonObject ?: return@mapNotNull null
        cleanHtml(obj.string("value").ifBlank { obj.string("term") }.ifBlank { obj.string("name") })
            .trim()
            .takeIf { it.length >= 2 }
    }.distinctBy { it.lowercase() }
}

/** 映射 B 站标准稿件 JSON（`archive/related`、`tag/top`、`tag/detail` 共用）。 */
private fun mapArchiveCandidate(
    item: JsonObject,
    recallSource: RecallSource = RecallSource.RELATED,
    seedTag: VideoTag? = null,
): RecommendationCandidate? {
    val bvid = item.string("bvid").trim()
    val title = cleanHtml(item.string("title")).trim()
    if (bvid.isBlank()) return null
    if (item["is_ogv"]?.jsonPrimitive?.booleanOrNull == true) return null
    val owner = item.obj("owner") ?: JsonObject(emptyMap())
    val officialVerify = item.obj("official_verify") ?: owner.obj("official_verify")
    val officialTitle = officialVerify?.string("desc").orEmpty()
        .ifBlank { item.obj("owner_official")?.string("title").orEmpty() }
        .trim()
    val officialType = officialVerify?.int("type") ?: -1
    val durationSec = item.long("duration").coerceAtLeast(0L)
    val creatorName = owner.string("name").trim()
    val (dimW, dimH) = extractVideoDimensions(item)
    val statObj = item.obj("stat")
    val tname = item.string("tnamev2").ifBlank { item.string("tname_v2") }.ifBlank { item.string("tname") }.trim()
    val rcmdReason = (item.obj("rcmd_reason")?.string("content")
        ?: item["rcmd_reason"]?.jsonPrimitive?.contentOrNull.orEmpty()).trim()
    val seedTags = if (seedTag != null && seedTag.name.isNotBlank()) listOf(seedTag) else emptyList()
    return RecommendationCandidate(
        bvid = bvid,
        aid = item.long("aid"),
        title = title,
        creatorName = creatorName,
        creatorId = owner.long("mid"),
        creatorAvatar = normalizeUrl(owner.string("face")),
        creatorOfficialTitle = officialTitle,
        isOfficialAccount = officialType == 1 || officialTitle.contains("官方") || officialTitle.contains("机构") || creatorName.contains("官方"),
        coverUrl = normalizeUrl(item.string("pic")),
        durationSeconds = durationSec,
        durationText = formatDurationText(durationSec),
        publishedAtEpochSeconds = item.long("pubdate"),
        tname = tname,
        stat = mapVideoStat(statObj),
        tags = seedTags.map { it.name },
        tagEntries = seedTags,
        recallSource = recallSource,
        width = dimW,
        height = dimH,
        isVertical = dimW > 0 && dimH > 0 && dimH > dimW,
        copyright = item.int("copyright"),
        rcmdReason = rcmdReason,
        hasLikeStat = statObj?.get("like") != null,
        hasSaveStat = statObj?.get("favorite") != null || statObj?.get("coin") != null,
    )
}

internal fun normalizeBilibiliTagName(raw: String): String =
    cleanHtml(raw).trim().trim('#').trim()

internal fun mapVideoTagEntries(items: JsonArray): List<VideoTag> =
    items.mapNotNull { element ->
        val obj = element as? JsonObject ?: return@mapNotNull null
        val name = normalizeBilibiliTagName(obj.string("tag_name"))
        if (name.isBlank()) return@mapNotNull null
        VideoTag(
            id = obj.long("tag_id").coerceAtLeast(0L),
            name = name,
            type = obj.string("tag_type").trim(),
        )
    }.distinctBy { it.name.lowercase() }

internal fun mapVideoTags(items: JsonArray): List<String> =
    mapVideoTagEntries(items).map { it.name }

internal fun mapSearchRecommendationCandidates(
    data: JsonObject,
    recallSource: RecallSource,
): List<RecommendationCandidate> =
    (data["result"] as? JsonArray).orEmpty().mapNotNull { element ->
        val item = element as? JsonObject ?: return@mapNotNull null
        val bvid = item.string("bvid")
        if (bvid.isBlank()) return@mapNotNull null
        val rawType = item.string("type")
        if (rawType.isNotEmpty() && rawType != "video") return@mapNotNull null
        if (item["is_ad"]?.jsonPrimitive?.booleanOrNull == true) return@mapNotNull null
        val rawDuration = item.string("duration")
        val durationSec = parseDurationSeconds(rawDuration)
        val rawTags = item.string("tag")
            .split(',', '，')
            .map(::normalizeBilibiliTagName)
            .filter { it.isNotBlank() }
            .distinctBy { it.lowercase() }
        val creatorName = item.string("author")
        val danmaku = item.long("danmaku").takeIf { it > 0L } ?: item.long("video_review")
        RecommendationCandidate(
            bvid = bvid,
            aid = item.long("aid"),
            title = cleanHtml(item.string("title")),
            creatorName = creatorName,
            creatorId = item.long("mid"),
            creatorAvatar = normalizeUrl(item.string("upic")),
            isOfficialAccount = creatorName.contains("官方"),
            coverUrl = normalizeUrl(item.string("pic")),
            durationSeconds = durationSec,
            durationText = rawDuration.ifBlank { formatDurationText(durationSec) },
            publishedAtEpochSeconds = item.long("pubdate"),
            tname = item.string("typename"),
            stat = VideoStat(
                view = item.long("play"),
                like = item.long("like"),
                coin = item.long("coin"),
                favorite = item.long("favorites"),
                danmaku = danmaku,
            ),
            tags = rawTags,
            tagEntries = rawTags.map { VideoTag(name = it) },
            recallSource = recallSource,
            hasLikeStat = item["like"] != null,
            hasSaveStat = item["favorites"] != null || item["coin"] != null,
        )
    }.distinctBy { it.bvid }

internal fun parseDurationSeconds(text: String): Long {
    val trimmed = text.trim()
    if (trimmed.isBlank()) return 0L
    trimmed.toLongOrNull()?.let { return it.coerceAtLeast(0L) }
    val parts = trimmed.split(':').mapNotNull { it.toLongOrNull() }
    return when (parts.size) {
        2 -> (parts[0] * 60L + parts[1]).coerceAtLeast(0L)
        3 -> (parts[0] * 3600L + parts[1] * 60L + parts[2]).coerceAtLeast(0L)
        else -> 0L
    }
}

internal fun formatDurationText(seconds: Long): String {
    if (seconds <= 0L) return ""
    val h = seconds / 3600L
    val m = (seconds % 3600L) / 60L
    val s = seconds % 60L
    return if (h > 0L) "%d:%02d:%02d".format(h, m, s) else "%02d:%02d".format(m, s)
}

private fun mapVideoStat(stat: JsonObject?): VideoStat {
    if (stat == null) return VideoStat()
    return VideoStat(
        view = stat.long("view"),
        like = stat.long("like"),
        coin = stat.long("coin"),
        favorite = stat.long("favorite"),
        danmaku = stat.long("danmaku"),
    )
}

private fun mapVideoSeasonInfo(
    seasonObj: JsonObject,
    fallbackCreatorName: String,
    fallbackCreatorId: Long,
): VideoSeasonInfo? {
    val seasonId = seasonObj.long("id")
    val title = seasonObj.string("title").trim()
    val mid = seasonObj.long("mid").takeIf { it > 0L } ?: fallbackCreatorId
    val episodes = (seasonObj["sections"] as? JsonArray).orEmpty().flatMap { sectionEl ->
        val section = sectionEl as? JsonObject ?: return@flatMap emptyList()
        (section["episodes"] as? JsonArray).orEmpty().mapNotNull { epEl ->
            val ep = epEl as? JsonObject ?: return@mapNotNull null
            val bvid = ep.string("bvid")
            if (bvid.isBlank()) return@mapNotNull null
            val arc = ep.obj("arc")
            val page = ep.obj("page")
            val durationSec = arc?.long("duration")?.takeIf { it > 0L }
                ?: page?.long("duration")
                ?: 0L
            val publishedAt = arc?.long("pubdate")?.takeIf { it > 0L }
                ?: arc?.long("ctime")?.takeIf { it > 0L }
                ?: ep.long("pubdate").takeIf { it > 0L }
                ?: ep.long("ctime")
            PlaylistItem(
                bvid = bvid,
                title = cleanHtml(ep.string("title").ifBlank { arc?.string("title").orEmpty() }),
                creatorName = fallbackCreatorName,
                creatorId = mid,
                coverUrl = normalizeUrl(arc?.string("pic").orEmpty()),
                durationText = formatDurationText(durationSec),
                publishedAtEpochSeconds = publishedAt,
            )
        }
    }.distinctBy { it.bvid }.normalizeChronologicalOrder()
    if (seasonId <= 0L && title.isBlank() && episodes.isEmpty()) return null
    return VideoSeasonInfo(
        seasonId = seasonId,
        mid = mid,
        title = title.ifBlank { "视频合集" },
        intro = seasonObj.string("intro"),
        coverUrl = normalizeUrl(seasonObj.string("cover")),
        episodes = episodes,
    )
}

private fun mapCollectionEntry(
    entry: JsonObject,
    isSeries: Boolean,
    fallbackMid: Long,
    creatorName: String,
): AuthorCollectionSummary? {
    val meta = entry.obj("meta") ?: return null
    val id = if (isSeries) meta.long("series_id") else meta.long("season_id")
    val title = meta.string("name").trim()
    if (id <= 0L || title.isBlank()) return null
    val mid = meta.long("mid").takeIf { it > 0L } ?: fallbackMid
    val previewVideos = mapCollectionArchives(entry, creatorName, mid)
    val newestFirstCovers = previewVideos.asReversed().mapNotNull { item ->
        item.coverUrl.takeIf { it.isNotBlank() && !isDefaultPlaceholderCover(it) }
    }
    val rawMetaCover = normalizeUrl(meta.string("cover"))
        .takeIf { it.isNotBlank() && !isDefaultPlaceholderCover(it) }
    val resolvedCover = rawMetaCover ?: newestFirstCovers.firstOrNull().orEmpty()
    val resolvedSecondary = newestFirstCovers.firstOrNull { it != resolvedCover }
        ?: newestFirstCovers.getOrNull(1).orEmpty()
    return AuthorCollectionSummary(
        id = id,
        mid = mid,
        title = title,
        intro = meta.string("description").trim(),
        coverUrl = resolvedCover,
        secondaryCoverUrl = resolvedSecondary,
        totalCount = meta.int("total").takeIf { it > 0 } ?: previewVideos.size,
        updatedAtEpochSeconds = meta.long("mtime").takeIf { it > 0L }
            ?: meta.long("ptime").takeIf { it > 0L }
            ?: previewVideos.maxOfOrNull { it.publishedAtEpochSeconds }
            ?: 0L,
        isSeries = isSeries,
        previewVideos = previewVideos,
    )
}

private data class SpaceBannerInfo(
    val lightUrl: String = "",
    val darkUrl: String = "",
    val isCollection: Boolean = false,
)

private fun resolveSpaceBanner(info: JsonObject, appSpace: JsonObject?): SpaceBannerInfo {
    val appImages = appSpace?.obj("images")
    val collectionTop = appImages?.obj("collection_top_simple")
    if (collectionTop != null) {
        val firstResult = (collectionTop.obj("top")?.get("result") as? JsonArray)
            ?.firstOrNull() as? JsonObject
        val rawCollectionUrl = firstResult?.firstNonBlank("image", "cover", "img_url", "imgUrl").orEmpty()
            .ifBlank { collectionTop.firstNonBlank("cover", "imgUrl", "img_url", "image") }
        val collectionUrl = normalizeSpacePhotoUrl(rawCollectionUrl)
        if (collectionUrl.isNotBlank()) {
            return SpaceBannerInfo(
                lightUrl = collectionUrl,
                darkUrl = collectionUrl,
                isCollection = true,
            )
        }
    }

    val appLight = normalizeSpacePhotoUrl(appImages?.firstNonBlank("imgUrl", "img_url").orEmpty())
    val appDark = normalizeSpacePhotoUrl(
        appImages?.firstNonBlank("night_imgurl", "night_img_url", "nightImgUrl").orEmpty(),
    )
    val topPhotoV2 = info.obj("top_photo_v2")
    val webBanner = normalizeSpacePhotoUrl(
        topPhotoV2?.firstNonBlank("l_img", "l_200h_img").orEmpty()
            .ifBlank { info.string("top_photo") },
    )
    val resolvedLight = appLight.ifBlank { webBanner }.ifBlank { appDark }
    return SpaceBannerInfo(
        lightUrl = resolvedLight,
        darkUrl = appDark,
        isCollection = false,
    )
}

internal fun mapAuthorProfile(
    info: JsonObject,
    stat: JsonObject? = null,
    appSpace: JsonObject? = null,
): AuthorProfile {
    val official = info.obj("official")
    val banner = resolveSpaceBanner(info = info, appSpace = appSpace)
    return AuthorProfile(
        mid = info.long("mid"),
        name = info.string("name").ifBlank { "UP 主" },
        avatarUrl = normalizeUrl(info.string("face")),
        sign = info.string("sign"),
        level = info.int("level"),
        officialTitle = official?.firstNonBlank("title", "desc").orEmpty(),
        topBannerUrl = banner.lightUrl,
        topBannerDarkUrl = banner.darkUrl,
        isCollectionBanner = banner.isCollection,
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
        val meta = item.obj("meta")
        SearchVideo(
            bvid = bvid,
            title = cleanHtml(item.string("title")),
            creatorName = item.string("author").ifBlank { profile.name },
            creatorId = item.long("mid").takeIf { it > 0 } ?: profile.mid,
            coverUrl = normalizeUrl(item.string("pic")),
            durationText = item.string("length"),
            publishedAtEpochSeconds = item.long("created"),
            viewCount = item.long("play"),
            creatorAvatar = profile.avatarUrl,
            danmakuCount = item.long("video_review"),
            seasonId = meta?.long("id")?.takeIf { it > 0L } ?: 0L,
            seasonTitle = meta?.string("title").orEmpty().trim(),
            seasonCoverUrl = meta?.string("cover").orEmpty().let(::normalizeUrl),
            seasonEpCount = meta?.int("ep_count")?.takeIf { it > 0 } ?: 0,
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

internal fun mapSingleReply(reply: JsonObject, isTop: Boolean = false): DiscussionComment? {
    val rpid = reply.long("rpid")
    val member = reply.obj("member") ?: return null
    val content = reply.obj("content") ?: return null
    if (rpid <= 0L) return null
    val pictures = (content["pictures"] as? JsonArray).orEmpty().mapNotNull { el ->
        val pic = el as? JsonObject ?: return@mapNotNull null
        val url = normalizeUrl(pic.string("img_src").ifBlank { pic.string("url") }).trim()
        if (url.isBlank()) null else CommentPicture(url, pic.int("img_width").coerceAtLeast(0), pic.int("img_height").coerceAtLeast(0))
    }
    val emoteUrls = (content["emote"] as? JsonObject).orEmpty().mapNotNull { (k, v) ->
        val url = (v as? JsonObject)?.string("url")?.let(::normalizeUrl).orEmpty()
        if (k.isNotBlank() && url.isNotBlank()) k to url else null
    }.toMap()
    val loc = reply.obj("reply_control")?.string("location").orEmpty().trim()
        .removePrefix("IP属地：").removePrefix("IP属地:").trim()
    return DiscussionComment(
        id = rpid,
        author = member.string("uname").trim(),
        text = content.string("message"),
        likeCount = reply.long("like").coerceAtLeast(0L),
        createdAtEpochSeconds = reply.long("ctime").coerceAtLeast(0L),
        authorMid = member["mid"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 0L,
        authorAvatar = normalizeUrl(member.string("avatar")),
        hateCount = reply.long("hate").coerceAtLeast(0L),
        replyCount = reply.int("rcount").takeIf { it > 0 } ?: reply.int("count").coerceAtLeast(0),
        rootId = reply.long("root").coerceAtLeast(0L),
        parentId = reply.long("parent").coerceAtLeast(0L),
        dialogId = reply.long("dialog").coerceAtLeast(0L),
        userAction = reply.int("action").coerceIn(0, 2),
        isTop = isTop,
        upLiked = reply.obj("up_action")?.get("like")?.jsonPrimitive?.booleanOrNull == true,
        location = loc,
        pictures = pictures,
        emoteUrls = emoteUrls,
    )
}

internal fun mapReplies(data: JsonObject): List<DiscussionComment> =
    (data["replies"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.let(::mapSingleReply) }

internal fun mapWbiCommentsPage(data: JsonObject, isFirstPage: Boolean): CommentPage {
    val regular = mapReplies(data)
    val merged = (if (isFirstPage) extractTopReplies(data) + regular else regular).distinctBy { it.id }
    val cursor = data.obj("cursor")
    val isEnd = cursor?.get("is_end")?.jsonPrimitive?.booleanOrNull ?: regular.isEmpty()
    val nextOffset = cursor?.obj("pagination_reply")?.string("next_offset").orEmpty()
    val totalCount = cursor?.int("all_count")?.takeIf { it > 0 } ?: if (isFirstPage) merged.size else 0
    return CommentPage(merged, totalCount, !isEnd && nextOffset.isNotBlank() && regular.isNotEmpty(), nextOffset, if (isFirstPage) 2 else 0, merged.size)
}

internal fun mapLegacyCommentsPage(data: JsonObject, requestedPage: Int, pageSize: Int): CommentPage {
    val regular = mapReplies(data)
    val merged = (if (requestedPage <= 1) extractTopReplies(data) + regular else regular).distinctBy { it.id }
    val p = data.obj("page")
    val count = p?.int("count") ?: 0
    val size = p?.int("size")?.takeIf { it > 0 } ?: pageSize.coerceAtLeast(1)
    val num = p?.int("num")?.takeIf { it > 0 } ?: requestedPage
    val totalCount = p?.int("acount")?.takeIf { it > 0 } ?: count.takeIf { it > 0 } ?: if (requestedPage <= 1) merged.size else 0
    return CommentPage(merged, totalCount, regular.isNotEmpty() && count > 0 && num * size < count, "", num + 1, merged.size)
}

internal fun mapSubRepliesPage(data: JsonObject, requestedPage: Int, pageSize: Int): CommentSubRepliesPage {
    val replies = mapReplies(data).distinctBy { it.id }.sortedWith(compareBy({ it.createdAtEpochSeconds }, { it.id }))
    val p = data.obj("page")
    val count = p?.int("count") ?: replies.size
    val size = p?.int("size")?.takeIf { it > 0 } ?: pageSize.coerceAtLeast(1)
    val num = p?.int("num")?.takeIf { it > 0 } ?: requestedPage
    return CommentSubRepliesPage(
        root = data.obj("root")?.let(::mapSingleReply),
        replies = replies,
        totalCount = count.coerceAtLeast(replies.size),
        hasMore = replies.isNotEmpty() && count > 0 && num * size < count,
        page = num,
    )
}

private fun extractTopReplies(data: JsonObject): List<DiscussionComment> = buildList {
    (data["top_replies"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.let { o -> mapSingleReply(o, true) } }.let(::addAll)
    listOfNotNull(data.obj("top")?.obj("upper"), data.obj("top")?.obj("admin"), data.obj("upper")?.obj("top"))
        .mapNotNull { mapSingleReply(it, true) }.let(::addAll)
}.distinctBy { it.id }

private fun mapSearchItem(element: JsonElement): SearchVideo? {
    val item = element as? JsonObject ?: return null
    val bvid = item.string("bvid")
    if (bvid.isBlank()) return null
    val rawType = item.string("type")
    if (rawType.isNotEmpty() && rawType != "video") return null
    if (item["is_ad"]?.jsonPrimitive?.booleanOrNull == true) return null
    return SearchVideo(
        bvid = bvid,
        title = cleanHtml(item.string("title")),
        creatorName = item.string("author"),
        creatorId = item.long("mid"),
        coverUrl = normalizeUrl(item.string("pic")),
        durationText = item.string("duration"),
        publishedAtEpochSeconds = item.long("pubdate"),
        viewCount = item.long("play"),
        creatorAvatar = normalizeUrl(item.string("upic")),
        danmakuCount = item.long("danmaku").takeIf { it > 0L } ?: item.long("video_review"),
    )
}

private fun mapSearchCreatorItem(element: JsonElement): SearchCreator? {
    val item = element as? JsonObject ?: return null
    val mid = item.long("mid")
    val name = cleanHtml(item.string("uname")).trim()
    if (mid <= 0 || name.isBlank()) return null
    val official = item.obj("official_verify")
    val rawOfficialType = official?.int("type") ?: -1
    return SearchCreator(
        mid = mid,
        name = name,
        avatarUrl = normalizeUrl(item.string("upic")),
        sign = item.string("usign").trim(),
        followerCount = item.long("fans"),
        videoCount = item.int("videos"),
        officialVerify = official?.string("desc").orEmpty().trim(),
        officialType = if (rawOfficialType == 0 || rawOfficialType == 1) rawOfficialType else -1,
        level = item.int("level").coerceIn(0, 6),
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
    val statObj = archive?.obj("stat") ?: ugcSeason?.obj("stat")
    val viewCount = parsePlayCount(statObj?.string("play").orEmpty())

    return SubscriptionVideo(
        bvid = bvid,
        title = title,
        creatorName = author?.string("name").orEmpty(),
        creatorId = author?.long("mid") ?: 0L,
        coverUrl = normalizeUrl(cover),
        publishedAtEpochSeconds = author?.long("pub_ts") ?: 0L,
        durationText = duration,
        creatorAvatar = normalizeUrl(author?.string("face").orEmpty()),
        viewCount = viewCount,
    )
}

internal fun parsePlayCount(raw: String): Long {
    val cleaned = raw.trim().replace(",", "")
    if (cleaned.isBlank() || cleaned == "--" || cleaned == "-") return 0L
    cleaned.toLongOrNull()?.let { return it.coerceAtLeast(0L) }
    val multiplier = when {
        cleaned.endsWith("亿") -> 100_000_000.0
        cleaned.endsWith("万") -> 10_000.0
        else -> return 0L
    }
    val num = cleaned.dropLast(1).trim().toDoubleOrNull() ?: return 0L
    return (num * multiplier).toLong().coerceAtLeast(0L)
}

private data class DynamicVideoMeta(
    val bvid: String = "",
    val title: String = "",
    val coverUrl: String = "",
    val durationText: String = "",
    val playCountText: String = "",
    val danmakuCountText: String = "",
    val badgeText: String = "",
    val width: Int = 0,
    val height: Int = 0,
    val isVertical: Boolean = false,
    val isPrimary: Boolean = false,
)

private fun extractVideoDimensions(vararg nodes: JsonObject?): Pair<Int, Int> {
    for (node in nodes) {
        if (node == null) continue
        val dimension = node.obj("dimension")
        val rawWidth = dimension?.int("width")?.takeIf { it > 0 }
            ?: node.int("width").takeIf { it > 0 }
            ?: node.int("cover_width")
        val rawHeight = dimension?.int("height")?.takeIf { it > 0 }
            ?: node.int("height").takeIf { it > 0 }
            ?: node.int("cover_height")
        if (rawWidth > 0 && rawHeight > 0) {
            return if (dimension?.int("rotate") == 1) {
                rawHeight to rawWidth
            } else {
                rawWidth to rawHeight
            }
        }
    }
    return 0 to 0
}

private fun extractDynamicVideoMeta(
    dynamic: JsonObject?,
    basic: JsonObject?,
    rawType: String,
): DynamicVideoMeta {
    val major = dynamic?.obj("major")
    val ugcSeason = major?.obj("ugc_season")
    val archive = major?.obj("archive") ?: ugcSeason?.obj("archive")
    if (archive != null || ugcSeason != null) {
        val (width, height) = extractVideoDimensions(archive, ugcSeason)
        val badge = archive?.obj("badge")?.string("text").orEmpty()
            .ifBlank { ugcSeason?.obj("badge")?.string("text").orEmpty() }
            .trim()
        val jumpUrl = archive?.string("jump_url").orEmpty()
            .ifBlank { ugcSeason?.string("jump_url").orEmpty() }
            .ifBlank { basic?.string("jump_url").orEmpty() }
        val stat = archive?.obj("stat") ?: ugcSeason?.obj("stat")
        val isVertical = if (width > 0 && height > 0) {
            height > width
        } else {
            rawType == "DYNAMIC_TYPE_COMMON_VERTICAL" ||
                archive?.int("type") == 2 ||
                badge.contains("竖屏") ||
                badge.contains("动态视频") ||
                jumpUrl.contains("story", ignoreCase = true) ||
                jumpUrl.contains("vertical", ignoreCase = true)
        }
        return DynamicVideoMeta(
            bvid = extractBvidFromDynamicNodes(archive, ugcSeason, basic),
            title = archive?.string("title").orEmpty().ifBlank { ugcSeason?.string("title").orEmpty() },
            coverUrl = normalizeUrl(
                archive?.string("cover").orEmpty().ifBlank { ugcSeason?.string("cover").orEmpty() },
            ),
            durationText = archive?.string("duration_text").orEmpty()
                .ifBlank { ugcSeason?.string("duration_text").orEmpty() },
            playCountText = stat?.string("play").orEmpty().trim(),
            danmakuCountText = stat?.string("danmaku").orEmpty().trim(),
            badgeText = badge,
            width = width,
            height = height,
            isVertical = isVertical,
            isPrimary = true,
        )
    }

    val common = major?.obj("common")
    if (common != null) {
        val jumpUrl = common.string("jump_url").ifBlank { basic?.string("jump_url").orEmpty() }
        val bvid = dynamicBvidPattern.find(jumpUrl)?.value.orEmpty()
        if (bvid.isNotBlank()) {
            val (width, height) = extractVideoDimensions(common)
            val badge = common.obj("badge")?.string("text").orEmpty().trim()
            val isVertical = if (width > 0 && height > 0) {
                height > width
            } else {
                rawType == "DYNAMIC_TYPE_COMMON_VERTICAL" ||
                    common.int("style") == 2 ||
                    badge.contains("竖屏") ||
                    badge.contains("动态视频") ||
                    jumpUrl.contains("story", ignoreCase = true) ||
                    jumpUrl.contains("vertical", ignoreCase = true)
            }
            return DynamicVideoMeta(
                bvid = bvid,
                title = common.string("title").trim(),
                coverUrl = normalizeUrl(common.string("cover")),
                badgeText = badge,
                width = width,
                height = height,
                isVertical = isVertical,
                isPrimary = true,
            )
        }
    }

    val linkedUgc = dynamic?.obj("additional")?.obj("ugc")
    if (linkedUgc != null) {
        val jumpUrl = linkedUgc.string("jump_url")
        val bvid = linkedUgc.string("bvid")
            .ifBlank { dynamicBvidPattern.find(jumpUrl)?.value.orEmpty() }
        if (bvid.isNotBlank()) {
            return DynamicVideoMeta(
                bvid = bvid,
                title = linkedUgc.string("title").trim(),
                coverUrl = normalizeUrl(linkedUgc.string("cover")),
                durationText = linkedUgc.string("duration").ifBlank { linkedUgc.string("duration_text") },
                playCountText = linkedUgc.string("desc_second").trim(),
                isVertical = jumpUrl.contains("story", ignoreCase = true) ||
                    jumpUrl.contains("vertical", ignoreCase = true),
            )
        }
    }

    val basicJumpUrl = basic?.string("jump_url").orEmpty()
    val basicBvid = dynamicBvidPattern.find(basicJumpUrl)?.value.orEmpty()
    if (basicBvid.isNotBlank()) {
        val isVertical = rawType == "DYNAMIC_TYPE_COMMON_VERTICAL" ||
            basicJumpUrl.contains("story", ignoreCase = true) ||
            basicJumpUrl.contains("vertical", ignoreCase = true)
        return DynamicVideoMeta(
            bvid = basicBvid,
            isVertical = isVertical,
        )
    }
    return DynamicVideoMeta()
}

private fun mapAuthorDynamicItem(element: JsonElement): AuthorDynamicItem? {
    val item = element as? JsonObject ?: return null
    val id = item.firstNonBlank("id_str", "id").ifBlank { return null }
    val rawType = item.string("type")
    val modules = item.obj("modules") ?: JsonObject(emptyMap())
    val author = modules.obj("module_author") ?: JsonObject(emptyMap())
    val dynamic = modules.obj("module_dynamic") ?: JsonObject(emptyMap())
    val major = dynamic.obj("major")
    val opus = major?.obj("opus")
    val ugcSeason = major?.obj("ugc_season")
    val archive = major?.obj("archive") ?: ugcSeason?.obj("archive")
    val article = major?.obj("article")
    val stat = modules.obj("module_stat")

    val images = extractDynamicImageItems(opus = opus, draw = major?.obj("draw"), article = article)
    val video = extractDynamicVideoMeta(dynamic = dynamic, basic = item.obj("basic"), rawType = rawType)
    val type = when {
        rawType == "DYNAMIC_TYPE_AV" || video.isPrimary -> AuthorDynamicType.VIDEO
        rawType == "DYNAMIC_TYPE_FORWARD" -> AuthorDynamicType.FORWARD
        rawType == "DYNAMIC_TYPE_ARTICLE" || article != null -> AuthorDynamicType.ARTICLE
        rawType == "DYNAMIC_TYPE_DRAW" || images.isNotEmpty() -> AuthorDynamicType.DRAW
        rawType == "DYNAMIC_TYPE_WORD" -> AuthorDynamicType.WORD
        else -> AuthorDynamicType.OTHER
    }

    val opusTitle = opus?.string("title").orEmpty().trim()
    val text = extractDynamicText(
        dynamic = dynamic,
        opus = opus,
        archive = archive ?: ugcSeason,
        article = article,
        rawType = rawType,
        excludeOpusTitle = opusTitle.isNotBlank(),
    )

    val orig = item.obj("orig")
    val origModules = orig?.obj("modules")
    val origDynamic = origModules?.obj("module_dynamic")
    val origMajor = origDynamic?.obj("major")
    val origOpus = origMajor?.obj("opus")
    val origImages = extractDynamicImageItems(
        opus = origOpus,
        draw = origMajor?.obj("draw"),
        article = origMajor?.obj("article"),
    )
    val origVideo = extractDynamicVideoMeta(
        dynamic = origDynamic,
        basic = orig?.obj("basic"),
        rawType = orig?.string("type").orEmpty(),
    )
    val forwardText = origDynamic?.obj("desc")?.string("text").orEmpty()
        .ifBlank { origOpus?.obj("summary")?.string("text").orEmpty() }
        .ifBlank { origOpus?.string("title").orEmpty() }
        .ifBlank { origMajor?.obj("article")?.string("title").orEmpty() }

    val typeLabel = when (type) {
        AuthorDynamicType.VIDEO -> if (video.isVertical) "竖屏视频" else "视频投稿"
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
        title = opusTitle,
        imageUrls = images.map { it.url },
        images = images,
        videoBvid = video.bvid,
        videoTitle = video.title,
        videoCoverUrl = video.coverUrl,
        videoDurationText = video.durationText,
        videoPlayCountText = video.playCountText,
        videoDanmakuCountText = video.danmakuCountText,
        videoBadgeText = video.badgeText,
        videoWidth = video.width,
        videoHeight = video.height,
        isVerticalVideo = video.isVertical,
        forwardAuthorName = origModules?.obj("module_author")?.string("name").orEmpty(),
        forwardText = forwardText,
        forwardImages = origImages,
        forwardVideoBvid = origVideo.bvid,
        forwardVideoTitle = origVideo.title,
        forwardCoverUrl = origVideo.coverUrl.ifBlank { origImages.firstOrNull()?.url.orEmpty() },
        forwardVideoDurationText = origVideo.durationText,
        forwardVideoWidth = origVideo.width,
        forwardVideoHeight = origVideo.height,
        forwardIsVerticalVideo = origVideo.isVertical,
        likeCount = stat?.obj("like")?.long("count") ?: 0L,
        commentCount = stat?.obj("comment")?.long("count") ?: 0L,
        forwardCount = stat?.obj("forward")?.long("count") ?: 0L,
    )
}

private fun extractDynamicText(
    dynamic: JsonObject,
    opus: JsonObject?,
    archive: JsonObject?,
    article: JsonObject?,
    rawType: String,
    excludeOpusTitle: Boolean = false,
): String {
    val opusParts = buildList {
        if (!excludeOpusTitle) {
            opus?.string("title").orEmpty().trim().takeIf { it.isNotBlank() }?.let(::add)
        }
        opus?.obj("summary")?.string("text").orEmpty().trim().takeIf { it.isNotBlank() }?.let(::add)
    }
    if (opusParts.isNotEmpty()) return opusParts.joinToString("\n")

    val descText = dynamic.obj("desc")?.string("text").orEmpty().trim()
    if (descText.isNotBlank()) return descText

    val articleParts = listOf(
        article?.string("title").orEmpty().trim(),
        article?.string("summary").orEmpty().trim(),
    ).filter { it.isNotBlank() }
    if (articleParts.isNotEmpty()) return articleParts.joinToString("\n")

    val archiveDesc = archive?.string("desc").orEmpty().trim()
    if (archiveDesc.isNotBlank()) return archiveDesc

    return if (rawType == "DYNAMIC_TYPE_FORWARD") "转发动态" else ""
}

private fun extractDynamicImageItems(
    opus: JsonObject?,
    draw: JsonObject?,
    article: JsonObject?,
): List<AuthorDynamicImage> {
    fun parsePicArray(array: JsonArray?, urlKey: String): List<AuthorDynamicImage> =
        array.orEmpty().mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val url = normalizeUrl(obj.string(urlKey))
            if (url.isBlank()) return@mapNotNull null
            AuthorDynamicImage(
                url = url,
                width = obj.int("width").coerceAtLeast(0),
                height = obj.int("height").coerceAtLeast(0),
                liveUrl = normalizeUrl(obj.string("live_url")),
            )
        }

    val opusPics = parsePicArray(opus?.get("pics") as? JsonArray, urlKey = "url")
    if (opusPics.isNotEmpty()) return opusPics

    val drawItems = parsePicArray(draw?.get("items") as? JsonArray, urlKey = "src")
    if (drawItems.isNotEmpty()) return drawItems

    return (article?.get("covers") as? JsonArray).orEmpty().mapNotNull { element ->
        val url = element.jsonPrimitive.contentOrNull?.let(::normalizeUrl).orEmpty()
        if (url.isBlank()) null else AuthorDynamicImage(url = url)
    }
}

private fun JsonObject.firstNonBlank(vararg keys: String): String {
    for (key in keys) {
        val value = string(key).trim()
        if (value.isNotBlank()) return value
    }
    return ""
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

private val HTML_TAG_REGEX = Regex("<[^>]+>")

internal fun mapWebRecommendFeed(data: JsonObject): WebRecommendPage {
    val items = (data["item"] as? JsonArray).orEmpty()
    val out = ArrayList<RecommendationCandidate>(items.size)
    val showlist = ArrayList<String>(items.size)
    for (el in items) {
        val obj = el as? JsonObject ?: continue
        val goto = obj.string("goto")
        val id = obj.long("id")
        if (goto.isNotEmpty() && id > 0L) {
            showlist += "${goto}_$id"
        }
        if (goto.isNotEmpty() && goto != "av" && goto != "vertical_av") continue
        if (obj["is_ad"]?.jsonPrimitive?.booleanOrNull == true) continue
        if ((obj["business_info"] as? JsonObject)?.isNotEmpty() == true) continue
        if ((obj["ad_info"] as? JsonObject)?.isNotEmpty() == true) continue
        if ((obj["room_info"] as? JsonObject)?.isNotEmpty() == true) continue
        if ((obj["ogv_info"] as? JsonObject)?.isNotEmpty() == true) continue
        val owner = obj.obj("owner") ?: continue
        val stat = obj.obj("stat") ?: continue
        val bvid = obj.string("bvid").trim()
        val title = cleanHtml(obj.string("title")).trim()
        if (bvid.isBlank() || title.isBlank()) continue
        val durationSec = obj.long("duration").coerceAtLeast(0L)
        val (dimW, dimH) = extractVideoDimensions(obj)
        val rcmdReasonObj = obj.obj("rcmd_reason")
        val rcmdReason = (rcmdReasonObj?.string("content")
            ?: obj["rcmd_reason"]?.jsonPrimitive?.contentOrNull.orEmpty()).trim()
        val reasonType = rcmdReasonObj?.int("reason_type") ?: 0
        val isFollowed = obj.int("is_followed") == 1 || reasonType == 1 || rcmdReason.contains("已关注")
        val uri = obj.string("uri")
        val isVertical = goto == "vertical_av" ||
            (dimW > 0 && dimH > 0 && dimH > dimW) ||
            uri.contains("story", ignoreCase = true) ||
            rcmdReason.contains("竖屏")
        val tname = obj.string("tname").trim()
        val creatorName = owner.string("name").trim()
        out += RecommendationCandidate(
            bvid = bvid,
            aid = id,
            title = title,
            creatorName = creatorName,
            creatorId = owner.long("mid"),
            creatorAvatar = normalizeUrl(owner.string("face")),
            isOfficialAccount = creatorName.contains("官方"),
            coverUrl = normalizeUrl(obj.string("pic")),
            durationSeconds = durationSec,
            durationText = formatDurationText(durationSec),
            publishedAtEpochSeconds = obj.long("pubdate"),
            tname = tname,
            stat = VideoStat(
                view = stat.long("view"),
                like = stat.long("like"),
                coin = stat.long("coin"),
                favorite = stat.long("favorite"),
                danmaku = stat.long("danmaku"),
            ),
            tags = if (tname.isNotEmpty()) listOf(tname) else emptyList(),
            recallSource = RecallSource.WEB_FEED,
            width = dimW,
            height = dimH,
            isVertical = isVertical,
            copyright = obj.int("copyright"),
            rcmdReason = rcmdReason,
            isFollowed = isFollowed,
            hasLikeStat = stat["like"] != null,
            hasSaveStat = stat["favorite"] != null || stat["coin"] != null,
        )
    }
    return WebRecommendPage(
        items = out.distinctBy { it.bvid },
        showlistTokens = showlist.distinct(),
    )
}

internal fun cleanHtml(input: String): String =
    input
        .replace(HTML_TAG_REGEX, "")
        .replace("&amp;", "&")
        .replace("&quot;", "\"")
        .replace("&#39;", "'")
        .replace("&lt;", "<")
        .replace("&gt;", ">")

internal fun normalizeUrl(value: String): String = when {
    value.startsWith("//") -> "https:$value"
    value.startsWith("http://") -> value.replaceFirst("http://", "https://")
    else -> value
}

internal fun normalizeSpacePhotoUrl(value: String): String {
    val trimmed = value.trim()
    return when {
        trimmed.isBlank() -> ""
        trimmed.startsWith("bfs/", ignoreCase = true) -> "https://i0.hdslb.com/$trimmed"
        trimmed.startsWith("/bfs/", ignoreCase = true) -> "https://i0.hdslb.com$trimmed"
        else -> normalizeUrl(trimmed)
    }
}

internal fun mapVideoInteractionState(data: JsonObject): VideoInteractionState {
    fun flag(vararg keys: String): Boolean {
        for (key in keys) {
            val primitive = data[key]?.jsonPrimitive ?: continue
            primitive.booleanOrNull?.let { return it }
            primitive.intOrNull?.let { return it != 0 }
        }
        return false
    }
    return VideoInteractionState(
        isLiked = flag("like"),
        isDisliked = flag("dislike"),
        isFavorited = flag("favorite", "fav"),
    )
}

internal fun isDefaultPlaceholderCover(url: String): Boolean {
    val lower = url.trim().lowercase()
    if (lower.isEmpty()) return true
    return "viedeo_material_default" in lower ||
        "video_material_default" in lower ||
        "/bfs/templar/" in lower
}

internal fun mapFavoriteFolders(data: JsonObject): List<BilibiliFavoriteFolder> {
    val items = (data["list"] as? JsonArray).orEmpty()
    val mapped = items.mapNotNull { el ->
        mapSingleFavoriteFolder(el as? JsonObject ?: return@mapNotNull null, isCollected = false)
    }
    if (mapped.isNotEmpty() && mapped.none { it.isDefault }) {
        return mapped.mapIndexed { idx, folder ->
            if (idx == 0) folder.copy(isDefault = true) else folder
        }
    }
    return mapped
}

internal fun mapCreatedFavoriteFoldersPage(
    data: JsonObject,
    requestedPage: Int = 1,
): Pair<List<BilibiliFavoriteFolder>, Boolean> {
    val items = (data["list"] as? JsonArray).orEmpty()
    val raw = items.mapNotNull { el ->
        mapSingleFavoriteFolder(el as? JsonObject ?: return@mapNotNull null, isCollected = false)
    }
    val mapped = if (requestedPage == 1 && raw.isNotEmpty() && raw.none { it.isDefault }) {
        raw.mapIndexed { idx, folder -> if (idx == 0) folder.copy(isDefault = true) else folder }
    } else {
        raw
    }
    val hasMore = data["has_more"]?.jsonPrimitive?.booleanOrNull ?: false
    return mapped to (hasMore && mapped.isNotEmpty())
}

internal fun mapCollectedFavoriteFoldersPage(data: JsonObject): Pair<List<BilibiliFavoriteFolder>, Boolean> {
    val items = (data["list"] as? JsonArray).orEmpty()
    val mapped = items.mapNotNull { el ->
        mapSingleFavoriteFolder(el as? JsonObject ?: return@mapNotNull null, isCollected = true)
    }
    val hasMore = data["has_more"]?.jsonPrimitive?.booleanOrNull ?: false
    return mapped to (hasMore && mapped.isNotEmpty())
}

private fun mapSingleFavoriteFolder(
    obj: JsonObject,
    isCollected: Boolean,
): BilibiliFavoriteFolder? {
    val id = obj.long("id")
    val title = obj.string("title").trim()
    if (id <= 0L || title.isEmpty()) return null
    val attr = obj.int("attr")
    val upper = obj.obj("upper")
    val rawCover = normalizeUrl(obj.string("cover"))
        .takeIf { it.isNotBlank() && !isDefaultPlaceholderCover(it) }
        .orEmpty()
    val type = obj.int("type")
    val isSeason = isCollected && type == 21
    val updated = obj.long("mtime").takeIf { it > 0L } ?: obj.long("ctime")
    return BilibiliFavoriteFolder(
        id = id,
        title = title,
        mediaCount = obj.int("media_count").coerceAtLeast(0),
        isFavorited = obj.int("fav_state") == 1,
        // B 站自建收藏夹 attr bit 1：0 表示默认收藏夹，1 表示自建收藏夹；bit 0：1 表示私密
        isDefault = !isCollected && (attr and 2) == 0,
        coverUrl = rawCover,
        intro = obj.string("intro").trim(),
        updatedAtEpochSeconds = updated,
        isPrivate = !isCollected && (attr and 1) == 1,
        isCollected = isCollected,
        isSeason = isSeason,
        creatorName = upper?.string("name").orEmpty().trim(),
        creatorMid = upper?.long("mid")?.takeIf { it > 0L } ?: obj.long("mid"),
    )
}

internal fun mapFavoriteResourcesPage(
    data: JsonObject,
    requestedPage: Int,
    isCollected: Boolean = false,
): FavoriteResourcesPage {
    val folderInfo = data.obj("info")?.let { mapSingleFavoriteFolder(it, isCollected = isCollected) }
    val medias = (data["medias"] as? JsonArray).orEmpty().mapNotNull { el ->
        val obj = el as? JsonObject ?: return@mapNotNull null
        val id = obj.long("id")
        val bvid = obj.string("bvid").trim()
        if (id <= 0L && bvid.isBlank()) return@mapNotNull null
        val type = obj.int("type").takeIf { it > 0 } ?: 2
        val attr = obj.int("attr")
        val rawTitle = cleanHtml(obj.string("title")).trim()
        val isInvalid = (attr and 1) != 0 || rawTitle == "已失效视频"
        val upper = obj.obj("upper")
        val cntInfo = obj.obj("cnt_info")
        val durationSec = obj.long("duration").coerceAtLeast(0L)
        FavoriteResourceItem(
            id = id,
            type = type,
            bvid = bvid,
            title = rawTitle.ifBlank { "未命名视频" },
            creatorName = upper?.string("name").orEmpty().trim(),
            creatorId = upper?.long("mid") ?: 0L,
            creatorAvatar = normalizeUrl(upper?.string("face").orEmpty()),
            coverUrl = normalizeUrl(obj.string("cover"))
                .takeIf { it.isNotBlank() && !isDefaultPlaceholderCover(it) }
                .orEmpty(),
            durationText = formatDurationText(durationSec),
            viewCount = cntInfo?.long("play")?.coerceAtLeast(0L) ?: 0L,
            danmakuCount = cntInfo?.long("danmaku")?.coerceAtLeast(0L) ?: 0L,
            publishedAtEpochSeconds = obj.long("pubtime").takeIf { it > 0L } ?: obj.long("ctime"),
            favoritedAtEpochSeconds = obj.long("fav_time"),
            isInvalid = isInvalid,
        )
    }
    val hasMore = data["has_more"]?.jsonPrimitive?.booleanOrNull ?: false
    return FavoriteResourcesPage(
        folder = folderInfo,
        items = medias,
        hasMore = hasMore && medias.isNotEmpty(),
        page = requestedPage,
    )
}

internal fun mapCollectedSeasonResourcesPage(
    data: JsonObject,
    requestedPage: Int,
): FavoriteResourcesPage {
    val infoObj = data.obj("info")
    val upper = infoObj?.obj("upper")
    val fallbackCreatorName = upper?.string("name").orEmpty().trim()
    val fallbackCreatorMid = upper?.long("mid") ?: 0L
    val folderInfo = infoObj?.let { mapSingleFavoriteFolder(it, isCollected = true)?.copy(isSeason = true) }
    val medias = (data["medias"] as? JsonArray).orEmpty().mapNotNull { el ->
        val obj = el as? JsonObject ?: return@mapNotNull null
        val id = obj.long("id")
        val bvid = obj.string("bvid").trim()
        if (bvid.isBlank()) return@mapNotNull null
        val cntInfo = obj.obj("cnt_info")
        val itemUpper = obj.obj("upper")
        val durationSec = obj.long("duration").coerceAtLeast(0L)
        FavoriteResourceItem(
            id = id,
            type = 2,
            bvid = bvid,
            title = cleanHtml(obj.string("title")).trim().ifBlank { "未命名视频" },
            creatorName = itemUpper?.string("name").orEmpty().trim().ifBlank { fallbackCreatorName },
            creatorId = itemUpper?.long("mid")?.takeIf { it > 0L } ?: fallbackCreatorMid,
            creatorAvatar = normalizeUrl(itemUpper?.string("face").orEmpty()),
            coverUrl = normalizeUrl(obj.string("cover"))
                .takeIf { it.isNotBlank() && !isDefaultPlaceholderCover(it) }
                .orEmpty(),
            durationText = formatDurationText(durationSec),
            viewCount = cntInfo?.long("play")?.coerceAtLeast(0L) ?: 0L,
            danmakuCount = cntInfo?.long("danmaku")?.coerceAtLeast(0L) ?: 0L,
            publishedAtEpochSeconds = obj.long("pubtime").takeIf { it > 0L } ?: obj.long("ctime"),
        )
    }
    val totalCount = folderInfo?.mediaCount ?: 0
    val hasMore = data["has_more"]?.jsonPrimitive?.booleanOrNull
        ?: (totalCount > 0 && requestedPage * 20 < totalCount && medias.isNotEmpty())
    return FavoriteResourcesPage(
        folder = folderInfo,
        items = medias,
        hasMore = hasMore,
        page = requestedPage,
    )
}

internal fun mapCreatedFavoriteFolder(data: JsonObject, fallbackTitle: String): BilibiliFavoriteFolder {
    val id = data.long("id")
    val title = data.string("title").trim().ifBlank { fallbackTitle.trim() }
    return BilibiliFavoriteFolder(
        id = id,
        title = title,
        mediaCount = data.int("media_count").coerceAtLeast(0),
        isFavorited = false,
        isDefault = false,
    )
}
