package com.smdaf.app.feature.video

/** 视频简介中解析出的可点击时间戳片段。 */
internal data class DescriptionTimestamp(
    val start: Int,
    val end: Int,
    val rawText: String,
    val positionMs: Long,
)

/** 视频简介中解析出的可点击网址片段。 */
internal data class DescriptionUrl(
    val start: Int,
    val end: Int,
    val rawText: String,
    val url: String,
)

private const val MAX_UNKNOWN_DURATION_SECONDS = 36_000L

/**
 * 匹配 `http://`、`https://` 或裸 `www.` 开头的网址，
 * 遇到空白、中文全角标点、尖括号或引号自动截断，随后再剥离句末非配对标点。
 */
private val DESCRIPTION_URL_REGEX = Regex(
    """(?<![\w/])(?:https?://|www\.)[^\s<>"'\u3000-\u303F\uFF00-\uFFEF\u4E00-\u9FFF]+""",
    RegexOption.IGNORE_CASE,
)

private val TRAILING_URL_PUNCTUATION = charArrayOf('.', ',', ';', ':', '!', '?', '\'', '"')

/**
 * 从视频简介中提取可跳转网址：
 * - 支持 `http://`、`https://` 以及 `www.xxx.yy`（自动补全 `https://`）；
 * - 自动裁剪句尾常见标点与未配对右括号 `)` / `]` / `}`，保留合法成对括号（如百科词条链接）。
 */
internal fun parseDescriptionUrls(description: String): List<DescriptionUrl> {
    if (description.isBlank()) return emptyList()
    val results = ArrayList<DescriptionUrl>()
    for (match in DESCRIPTION_URL_REGEX.findAll(description)) {
        val rawStart = match.range.first
        var rawEnd = match.range.last + 1
        while (rawEnd > rawStart) {
            val ch = description[rawEnd - 1]
            val current = description.substring(rawStart, rawEnd)
            val shouldTrim = when {
                ch in TRAILING_URL_PUNCTUATION -> true
                ch == ')' -> current.count { it == ')' } > current.count { it == '(' }
                ch == ']' -> current.count { it == ']' } > current.count { it == '[' }
                ch == '}' -> current.count { it == '}' } > current.count { it == '{' }
                else -> false
            }
            if (shouldTrim) {
                rawEnd -= 1
            } else {
                break
            }
        }
        val rawText = description.substring(rawStart, rawEnd)
        val normalized = if (rawText.startsWith("http://", ignoreCase = true) ||
            rawText.startsWith("https://", ignoreCase = true)
        ) {
            rawText
        } else {
            "https://$rawText"
        }
        val hostPart = normalized
            .substringAfter("://", "")
            .substringBefore('/')
            .substringBefore('?')
            .substringBefore('#')
            .substringBefore(':')
        if (hostPart.isBlank() || '.' !in hostPart || hostPart.startsWith('.') || hostPart.endsWith('.')) {
            continue
        }
        results.add(
            DescriptionUrl(
                start = rawStart,
                end = rawEnd,
                rawText = rawText,
                url = normalized,
            ),
        )
    }
    return results
}

/**
 * 匹配 `MM:SS`、`H:MM:SS`、`HH:MM:SS`（同时兼容 ASCII `:` 与中文全角 `：`），
 * 通过前后零宽断言排除 URL 端口、日期或连续数字粘连等误匹配。
 */
private val DESCRIPTION_TIMESTAMP_REGEX = Regex(
    """(?<![\dA-Za-z:/._])(?:(\d{1,2})[:：])?(\d{1,2})[:：](\d{2})(?![\dA-Za-z:/_])""",
)

/**
 * 从视频简介中提取合法时间戳，供详情页渲染高亮跳转链接：
 * - 秒数严格限定 `0..59`；存在小时位时分钟严格限定 `0..59`；
 * - 已知视频总时长（`durationSeconds > 0`）时，丢弃超出视频时长的时间点，避免把直播预告（如 `22:30`）误判为章节。
 */
internal fun parseDescriptionTimestamps(
    description: String,
    durationSeconds: Long = 0L,
): List<DescriptionTimestamp> {
    if (description.isBlank()) return emptyList()
    val maxSeconds = if (durationSeconds > 0L) durationSeconds else MAX_UNKNOWN_DURATION_SECONDS
    val results = ArrayList<DescriptionTimestamp>()
    for (match in DESCRIPTION_TIMESTAMP_REGEX.findAll(description)) {
        val hoursGroup = match.groupValues[1]
        val minutes = match.groupValues[2].toLongOrNull() ?: continue
        val seconds = match.groupValues[3].toLongOrNull() ?: continue
        if (seconds !in 0L..59L) continue
        val totalSeconds = if (hoursGroup.isNotEmpty()) {
            val hours = hoursGroup.toLongOrNull() ?: continue
            if (minutes !in 0L..59L) continue
            hours * 3_600L + minutes * 60L + seconds
        } else {
            minutes * 60L + seconds
        }
        if (totalSeconds > maxSeconds) continue
        results.add(
            DescriptionTimestamp(
                start = match.range.first,
                end = match.range.last + 1,
                rawText = match.value,
                positionMs = totalSeconds * 1_000L,
            ),
        )
    }
    return results
}

internal fun buildBilibiliVideoUrl(bvid: String): String =
    "https://www.bilibili.com/video/${bvid.trim()}"

internal fun buildBilibiliShareText(title: String, bvid: String): String {
    val cleanTitle = title.trim()
    val url = buildBilibiliVideoUrl(bvid)
    return if (cleanTitle.isNotEmpty()) "$cleanTitle $url" else url
}

/** 规范化视频简介内嵌标签：裁剪首尾空白与外层 `#`，去空并按忽略大小写保序去重。 */
internal fun normalizeVideoDescriptionTags(tags: List<String>): List<String> =
    tags.asSequence()
        .map { it.trim { ch -> ch.isWhitespace() || ch == '#' } }
        .filter { it.isNotEmpty() }
        .distinctBy { it.lowercase() }
        .toList()
