package com.smdaf.app.feature.search

import com.smdaf.app.domain.BilibiliIdCodec
import java.util.Locale
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private val bvidPattern = Regex("BV[0-9A-Za-z]{10}")
private val avidPattern = Regex("av([0-9]+)", RegexOption.IGNORE_CASE)
private val numericIdPattern = Regex("\\d+")
private val uidInputPattern = Regex("^(?:uid|mid):\\s*(\\d+)$", RegexOption.IGNORE_CASE)

private val videoHosts = setOf("www.bilibili.com", "m.bilibili.com", "bilibili.com")
private val spaceHosts = setOf("space.bilibili.com", "m.bilibili.com")

/**
 * 匹配分享文案中内嵌的 B 站网页/移动端链接（支持省略协议头），
 * 并通过前置否定断言阻止伪造域名（如 `evil-bilibili.com`）或外站路径参数中的子串误匹配。
 */
private val embeddedBilibiliUrlPattern = Regex(
    """(?<![A-Za-z0-9._/@=?&-])(?:https?://)?(?:(?:www|m|space)\.)?bilibili\.com/[^\s<>'"()\[\]{}【】（）《》，。！？、；：]+""",
    RegexOption.IGNORE_CASE,
)

/** 匹配 B 站客户端深链：`bilibili://video/<aid|av|BV>`。 */
private val deepLinkVideoPattern = Regex(
    """(?<![A-Za-z0-9._/@=?&-])bilibili://video/([0-9A-Za-z]+)(?=$|[/\s?#&<>'"()\[\]{}【】（）《》，。！？、；：.,!?;:])""",
    RegexOption.IGNORE_CASE,
)

/** 匹配 B 站客户端空间深链：`bilibili://space/<mid>` 或 `bilibili://author/<mid>`。 */
private val deepLinkAuthorPattern = Regex(
    """(?<![A-Za-z0-9._/@=?&-])bilibili://(?:space|author)/(\d+)(?=$|[/\s?#&<>'"()\[\]{}【】（）《》，。！？、；：.,!?;:])""",
    RegexOption.IGNORE_CASE,
)

private val trailingUrlPunctuation = charArrayOf('.', ',', ';', '!', '?', ':')

/**
 * 解析搜索输入中的视频直达标识，返回规范 `BV` 号；非视频直达输入返回 `null`。
 * 支持裸 `BV`/`AV` 号、完整/无协议头 B 站视频链接、带标题的分享文案以及 `bilibili://video/...` 深链；
 * 不对包含裸 BV/AV 的普通关键词（如 `"Kotlin BV..."`）做激进抢跳。
 */
internal fun videoBvid(input: String): String? {
    val query = input.trim()
    if (query.isEmpty()) return null
    videoIdToBvid(query)?.let { return it }

    extractVideoFromUrl(parseStandaloneHttpUrl(query))?.let { return it }

    for (match in embeddedBilibiliUrlPattern.findAll(query)) {
        extractVideoFromUrl(parseCandidateHttpUrl(match.value))?.let { return it }
    }

    for (match in deepLinkVideoPattern.findAll(query)) {
        deepLinkVideoIdToBvid(match.groupValues[1])?.let { return it }
    }

    return null
}

/**
 * 解析搜索输入中的 UP 主直达标识，返回正整数 `mid`；非空间直达输入返回 `null`。
 * 支持 `uid:`/`mid:` 前缀、完整/无协议头 `space.bilibili.com` 与 `m.bilibili.com/space` 链接、
 * 带文案的分享链接以及 `bilibili://space/<mid>`、`bilibili://author/<mid>` 深链。
 */
internal fun authorMid(input: String): Long? {
    val query = input.trim()
    if (query.isEmpty()) return null
    uidInputPattern.matchEntire(query)?.let { match ->
        return match.groupValues[1].toLongOrNull()?.takeIf { it > 0L }
    }

    extractAuthorFromUrl(parseStandaloneHttpUrl(query))?.let { return it }

    for (match in embeddedBilibiliUrlPattern.findAll(query)) {
        extractAuthorFromUrl(parseCandidateHttpUrl(match.value))?.let { return it }
    }

    for (match in deepLinkAuthorPattern.findAll(query)) {
        match.groupValues[1].toLongOrNull()?.takeIf { it > 0L }?.let { return it }
    }

    return null
}

/**
 * 规范化直达跳转写入搜索历史的展示词：
 * 裸 BV/AV/uid 输入保留原词，整段分享文案或带长参链接则收敛为简洁可复用的规范标识。
 */
internal fun directSearchHistoryToken(rawInput: String, canonicalTarget: String): String {
    val trimmed = rawInput.trim()
    if (trimmed.isEmpty()) return canonicalTarget
    val isBareId = videoIdToBvid(trimmed) != null || uidInputPattern.matches(trimmed)
    return if (isBareId) trimmed else canonicalTarget
}

private fun parseStandaloneHttpUrl(query: String): HttpUrl? {
    if (query.any(Char::isWhitespace)) return null
    return parseCandidateHttpUrl(query)
}

private fun parseCandidateHttpUrl(raw: String): HttpUrl? {
    val cleaned = raw.trimEnd(*trailingUrlPunctuation)
    if (cleaned.isEmpty()) return null
    return cleaned.toHttpUrlOrNull() ?: "https://$cleaned".toHttpUrlOrNull()
}

private fun extractVideoFromUrl(url: HttpUrl?): String? {
    if (url == null) return null
    if (url.host.lowercase(Locale.ROOT) !in videoHosts) return null
    val segments = url.pathSegments
    val idSegment = when {
        segments.firstOrNull()?.equals("video", ignoreCase = true) == true -> segments.getOrNull(1)
        segments.firstOrNull()?.equals("s", ignoreCase = true) == true &&
            segments.getOrNull(1)?.equals("video", ignoreCase = true) == true -> segments.getOrNull(2)
        else -> null
    } ?: return null
    return videoIdToBvid(idSegment)
}

private fun extractAuthorFromUrl(url: HttpUrl?): Long? {
    if (url == null) return null
    val host = url.host.lowercase(Locale.ROOT)
    if (host !in spaceHosts) return null
    val midSegment = when (host) {
        "space.bilibili.com" -> url.pathSegments.firstOrNull()
        "m.bilibili.com" -> if (url.pathSegments.firstOrNull()?.equals("space", ignoreCase = true) == true) {
            url.pathSegments.getOrNull(1)
        } else {
            null
        }
        else -> null
    }
    return midSegment?.toLongOrNull()?.takeIf { it > 0L }
}

private fun videoIdToBvid(id: String): String? {
    if (bvidPattern.matches(id)) return id
    val aid = avidPattern.matchEntire(id)?.groupValues?.get(1)?.toLongOrNull() ?: return null
    return BilibiliIdCodec.aidToBvid(aid).takeIf(String::isNotEmpty)
}

private fun deepLinkVideoIdToBvid(id: String): String? {
    videoIdToBvid(id)?.let { return it }
    if (!numericIdPattern.matches(id)) return null
    val aid = id.toLongOrNull()?.takeIf { it > 0L } ?: return null
    return BilibiliIdCodec.aidToBvid(aid).takeIf(String::isNotEmpty)
}
