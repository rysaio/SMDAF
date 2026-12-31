package com.smdaf.app.feature.update

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.util.Xml
import com.smdaf.app.domain.UpdateChannel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException
import java.io.BufferedOutputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException

private const val RELEASES_PAGE = "https://github.com/rysaio/SMDAF/releases"
private const val CNB_REPO_SLUG = "rysaio/smdaf"
private const val CNB_MANIFEST_URL = "https://cnb.cool/$CNB_REPO_SLUG/-/git/raw/main/latest.json"
private const val CNB_RELEASES_PAGE = "https://cnb.cool/$CNB_REPO_SLUG/-/releases"
private const val GITHUB_PROBE_TIMEOUT_MS = 10_000L
private const val IO_BUFFER_BYTES = 64 * 1024

private val releasesUrl = RELEASES_PAGE.toHttpUrl()
private val cnbReleasesUrl = CNB_RELEASES_PAGE.toHttpUrl()
private val releaseTagPath = releasesUrl.pathSegments + "tag"
private val releaseTagPattern = Regex("""^v(\d+)\.(\d+)\.(\d+)(?:-[0-9A-Za-z.-]+)?$""")
private val sha256Pattern = Regex("""^[0-9a-fA-F]{64}$""")
private val updateJson = Json {
    ignoreUnknownKeys = true
    isLenient = true
}

internal enum class UpdateSource {
    CNB,
    GITHUB,
}

internal data class AppRelease(
    val tag: String,
    val notesHtml: String = "",
    val sizeBytes: Long? = null,
    val notesText: String? = null,
    val sha256: String? = null,
    val pageUrlOverride: HttpUrl? = null,
    val downloadUrlOverride: HttpUrl? = null,
    val source: UpdateSource = UpdateSource.GITHUB,
    val prerelease: Boolean = isPrereleaseVersion(tag),
) {
    val versionName get() = tag.removePrefix("v")
    val pageUrl get() = pageUrlOverride ?: releasesUrl.newBuilder().addPathSegment("tag").addPathSegment(tag).build()
    val downloadUrl get() = downloadUrlOverride ?: releasesUrl.newBuilder()
        .addPathSegment("download")
        .addPathSegment(tag)
        .addPathSegment("smdaf-$tag.apk")
        .build()

    fun matchesChannel(channel: UpdateChannel): Boolean =
        channel == UpdateChannel.BETA || (!prerelease && !isPrereleaseVersion(tag))
}

internal fun pruneUpdateCache(directory: File, currentVersion: String, readVersion: (File) -> String?) {
    directory.listFiles()?.forEach { file ->
        when {
            file.isDirectory -> file.deleteRecursively()
            file.name == "update.apk" -> {
                val version = readVersion(file)
                if (version == null || !isNewerVersion(version, currentVersion)) file.delete()
            }
            else -> file.delete()
        }
    }
}

internal fun clearUpdateCache(directory: File) {
    directory.listFiles()?.forEach { file ->
        if (file.isDirectory) file.deleteRecursively() else file.delete()
    }
}

internal class GitHubAppUpdates(private val application: Context) {
    private val client = OkHttpClient.Builder()
        .followSslRedirects(false)
        .protocols(listOf(Protocol.HTTP_1_1))
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()
    private val noRedirectClient = client.newBuilder().followRedirects(false).build()
    private val directory = application.cacheDir.resolve("app-updates")

    suspend fun clearCache() = withContext(Dispatchers.IO) { clearUpdateCache(directory) }

    suspend fun findDownloadedApk(release: AppRelease): File? = withContext(Dispatchers.IO) {
        directory.resolve("update.apk").takeIf { it.isFile && matchesRelease(it, release) }
    }

    suspend fun findUpdate(currentVersion: String, channel: UpdateChannel = UpdateChannel.BETA): AppRelease? {
        withContext(Dispatchers.IO) { pruneUpdateCache(directory, currentVersion, ::archiveVersion) }

        var cnbConfirmedCurrent = false
        var lastError: Throwable? = null

        val cnbManifest = runCatching { fetchCnbManifest() }
            .onFailure { if (it is CancellationException) throw it else lastError = it }
            .getOrNull()
        if (cnbManifest != null && cnbManifest.matchesChannel(channel)) {
            if (isNewerVersion(cnbManifest.versionName, currentVersion)) {
                verifyDownloadAsset(cnbManifest, "CNB")?.let { return it }
            } else if (!isNewerVersion(currentVersion, cnbManifest.versionName)) {
                cnbConfirmedCurrent = true
            }
        }

        val githubResult = runCatching {
            withTimeout(GITHUB_PROBE_TIMEOUT_MS) { findGitHubUpdate(currentVersion, channel) }
        }
        githubResult.onSuccess { found ->
            if (found == null) clearCache()
            return found
        }
        val githubError = githubResult.exceptionOrNull()
        if (githubError is CancellationException) throw githubError
        if (cnbConfirmedCurrent) {
            clearCache()
            return null
        }
        throw (githubError as? IOException)
            ?: (lastError as? IOException)
            ?: IOException("Release check failed", githubError ?: lastError)
    }

    private suspend fun fetchCnbManifest(): AppRelease? {
        val request = Request.Builder()
            .url(CNB_MANIFEST_URL)
            .header("Cache-Control", "no-cache")
            .build()
        return execute(client, request) { response ->
            parseCnbLatestManifest(response.requireSuccess("CNB").string())
        }
    }

    private suspend fun findGitHubUpdate(currentVersion: String, channel: UpdateChannel): AppRelease? {
        val feed = Request.Builder().url("$RELEASES_PAGE.atom").build()
        val atomReleases = execute(client, feed) { response ->
            val parser = Xml.newPullParser()
            parser.setInput(response.requireSuccess("GitHub").byteStream(), null)
            readAllReleases(parser)
        }
        val candidates = atomReleases
            .filter { it.matchesChannel(channel) && isNewerVersion(it.versionName, currentVersion) }
            .sortedWith { a, b ->
                when {
                    isNewerVersion(a.versionName, b.versionName) -> -1
                    isNewerVersion(b.versionName, a.versionName) -> 1
                    else -> 0
                }
            }
        for (candidate in candidates) {
            verifyDownloadAsset(candidate, "GitHub")?.let { return it }
        }
        if (channel == UpdateChannel.STABLE && atomReleases.none { it.matchesChannel(UpdateChannel.STABLE) }) {
            val latestStable = resolveLatestStableTag()
                ?.takeIf { !isPrereleaseVersion(it) && isNewerVersion(it.removePrefix("v"), currentVersion) }
                ?.let { AppRelease(tag = it, prerelease = false) }
            if (latestStable != null) {
                return verifyDownloadAsset(latestStable, "GitHub")
            }
        }
        return null
    }

    private suspend fun resolveLatestStableTag(): String? {
        val request = Request.Builder().url("$RELEASES_PAGE/latest").head().build()
        return execute(noRedirectClient, request) { response ->
            val location = response.header("Location")?.toHttpUrlOrNull() ?: response.request.url
            if (location.scheme == releasesUrl.scheme &&
                location.host == releasesUrl.host &&
                location.pathSegments.dropLast(1) == releaseTagPath
            ) {
                location.pathSegments.last().takeIf(releaseTagPattern::matches)
            } else {
                null
            }
        }
    }

    private suspend fun verifyDownloadAsset(release: AppRelease, sourceName: String): AppRelease? {
        val head = Request.Builder().url(release.downloadUrl).header("Accept-Encoding", "identity").head().build()
        return execute(client, head) { response ->
            if (response.code == 404) return@execute null
            response.requireSuccess(sourceName)
            val size = response.header("Content-Length")?.toLongOrNull()?.takeIf { it > 0 }
            release.copy(sizeBytes = release.sizeBytes ?: size)
        }
    }

    suspend fun download(release: AppRelease): File = withContext(Dispatchers.IO) {
        val apk = directory.resolve("update.apk")
        if (apk.isFile && matchesRelease(apk, release)) return@withContext apk

        directory.mkdirs()
        if (apk.exists()) apk.delete()
        val partial = File.createTempFile("download-", ".apk", directory)
        var succeeded = false
        try {
            val result = fetchToFileWithSha256(release.downloadUrl, partial)
            val sizeMatches = release.sizeBytes?.let { result.bytes == it } != false
            val hashMatches = release.sha256?.let { result.sha256Hex.equals(it, ignoreCase = true) } != false
            if (!sizeMatches || !hashMatches || !matchesRelease(partial, release)) {
                throw IOException("APK verification failed for ${release.tag}")
            }
            if (apk.exists()) apk.delete()
            if (!partial.renameTo(apk)) throw IOException("Could not save downloaded APK")
            succeeded = true
            apk
        } finally {
            withContext(NonCancellable) {
                if (!succeeded) clearUpdateCache(directory) else partial.delete()
            }
        }
    }

    private data class DownloadResult(val bytes: Long, val sha256Hex: String)

    private suspend fun fetchToFileWithSha256(url: HttpUrl, target: File): DownloadResult {
        val request = Request.Builder().url(url).header("Accept-Encoding", "identity").build()
        val coroutineCtx = currentCoroutineContext()
        return execute(client, request) { response ->
            val body = response.requireSuccess(url.host)
            val digest = MessageDigest.getInstance("SHA-256")
            var total = 0L
            val buffer = ByteArray(IO_BUFFER_BYTES)
            BufferedOutputStream(target.outputStream(), IO_BUFFER_BYTES).use { out ->
                body.byteStream().use { input ->
                    while (true) {
                        coroutineCtx.ensureActive()
                        val read = input.read(buffer)
                        if (read <= 0) break
                        out.write(buffer, 0, read)
                        digest.update(buffer, 0, read)
                        total += read
                    }
                }
            }
            DownloadResult(total, digest.digest().toHexString())
        }
    }

    private fun matchesRelease(apk: File, release: AppRelease): Boolean {
        if (archiveVersion(apk) != release.versionName) return false
        return hasMatchingSigningCertificate(apk)
    }

    @Suppress("DEPRECATION")
    private fun archiveVersion(apk: File): String? = application.packageManager.getPackageArchiveInfo(apk.absolutePath, 0)
        ?.takeIf { it.packageName == application.packageName }?.versionName

    @Suppress("DEPRECATION")
    private fun hasMatchingSigningCertificate(apk: File): Boolean {
        val pm = application.packageManager
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            PackageManager.GET_SIGNATURES
        }
        val installedInfo = runCatching { pm.getPackageInfo(application.packageName, flags) }.getOrNull() ?: return true
        val installedDigests = extractSigningCertDigests(installedInfo)
        if (installedDigests.isEmpty()) return true
        val apkInfo = pm.getPackageArchiveInfo(apk.absolutePath, flags)
            ?.takeIf { it.packageName == application.packageName }
            ?: return false
        val apkDigests = extractSigningCertDigests(apkInfo)
        return apkDigests.isNotEmpty() && apkDigests == installedDigests
    }

    @Suppress("DEPRECATION")
    private fun extractSigningCertDigests(info: PackageInfo): Set<String> {
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val signingInfo = info.signingInfo ?: return emptySet()
            if (signingInfo.hasMultipleSigners()) signingInfo.apkContentsSigners else signingInfo.signingCertificateHistory
        } else {
            info.signatures
        } ?: return emptySet()
        return signatures.mapTo(LinkedHashSet()) { sig ->
            MessageDigest.getInstance("SHA-256").digest(sig.toByteArray()).toHexString()
        }
    }

    private suspend fun <T> execute(httpClient: OkHttpClient, request: Request, read: (Response) -> T): T =
        suspendCancellableCoroutine { continuation ->
            val call = httpClient.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    if (!continuation.isActive) {
                        response.close()
                        return
                    }
                    continuation.resumeWith(runCatching { response.use(read) })
                }
            })
        }
}

private fun ByteArray.toHexString(): String = buildString(size * 2) {
    for (byte in this@toHexString) {
        val v = byte.toInt() and 0xFF
        append("0123456789abcdef"[v ushr 4])
        append("0123456789abcdef"[v and 0x0F])
    }
}

private fun Response.requireSuccess(sourceName: String) =
    body?.takeIf { isSuccessful } ?: throw IOException("$sourceName returned HTTP $code")

private fun JsonObject.stringOrNull(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull

/**
 * 解析 CNB 国内同步仓库根目录的 `latest.json` 清单：
 * 校验标签符合 SemVer 格式，且下载地址/详情页归属 `https://cnb.cool/rysaio/smdaf/-/releases/...`。
 */
internal fun parseCnbLatestManifest(rawJson: String): AppRelease? {
    val obj = runCatching { updateJson.parseToJsonElement(rawJson) as? JsonObject }.getOrNull() ?: return null
    val tag = obj.stringOrNull("tag")?.trim()
        ?.takeIf(releaseTagPattern::matches)
        ?: return null
    val apkName = obj.stringOrNull("apkName")?.trim()
        ?.takeIf { it.endsWith(".apk") && '/' !in it && '\\' !in it }
        ?: "smdaf-$tag.apk"
    val defaultDownloadUrl = cnbReleasesUrl.newBuilder()
        .addPathSegment("download")
        .addPathSegment(tag)
        .addPathSegment(apkName)
        .build()
    val rawDownloadUrl = obj.stringOrNull("downloadUrl")?.trim()
    val downloadUrl = if (rawDownloadUrl.isNullOrEmpty()) {
        defaultDownloadUrl
    } else {
        val parsed = rawDownloadUrl.toHttpUrlOrNull() ?: return null
        if (!isTrustedCnbDownloadUrl(parsed, tag)) return null
        parsed
    }
    val defaultPageUrl = cnbReleasesUrl.newBuilder()
        .addPathSegment("tag")
        .addPathSegment(tag)
        .build()
    val rawPageUrl = obj.stringOrNull("pageUrl")?.trim()
    val pageUrl = rawPageUrl?.toHttpUrlOrNull()
        ?.takeIf { it.isHttps && it.host == cnbReleasesUrl.host && it.encodedPath.startsWith("/$CNB_REPO_SLUG/-/releases/") }
        ?: defaultPageUrl

    val prerelease = (obj["prerelease"] as? JsonPrimitive)?.booleanOrNull ?: isPrereleaseVersion(tag)
    val sizeBytes = (obj["sizeBytes"] as? JsonPrimitive)?.longOrNull?.takeIf { it > 0L }
    val sha256 = obj.stringOrNull("sha256")?.trim()
        ?.takeIf(sha256Pattern::matches)
        ?.lowercase()
    val notesMarkdown = obj.stringOrNull("notesMarkdown") ?: obj.stringOrNull("body").orEmpty()

    return AppRelease(
        tag = tag,
        notesHtml = "",
        sizeBytes = sizeBytes,
        notesText = formatMarkdownNotes(notesMarkdown),
        sha256 = sha256,
        pageUrlOverride = pageUrl,
        downloadUrlOverride = downloadUrl,
        source = UpdateSource.CNB,
        prerelease = prerelease,
    )
}

private fun isTrustedCnbDownloadUrl(url: HttpUrl, tag: String): Boolean {
    if (!url.isHttps || url.host != cnbReleasesUrl.host) return false
    val expectedPrefix = cnbReleasesUrl.pathSegments + listOf("download", tag)
    val segments = url.pathSegments
    return segments.size == expectedPrefix.size + 1 &&
        segments.dropLast(1) == expectedPrefix &&
        segments.last().endsWith(".apk")
}

private val MARKDOWN_HEADING_REGEX = Regex("""^#{1,6}\s+""", RegexOption.MULTILINE)
private val MARKDOWN_BULLET_REGEX = Regex("""^([ \t]*)[*+-]\s+""", RegexOption.MULTILINE)
private val MARKDOWN_BOLD_REGEX = Regex("""\*\*(.+?)\*\*""")
private val MARKDOWN_CODE_REGEX = Regex("""`([^`]+)`""")
private val MULTI_BLANK_LINE_REGEX = Regex("""\n{3,}""")

/** 将更新说明整理为适配弹窗展示的纯文本，不对原文格式做硬性限制。 */
internal fun formatMarkdownNotes(markdown: String): String {
    if (markdown.isBlank()) return ""
    return markdown
        .replace("\r\n", "\n")
        .replace('\r', '\n')
        .replace(MARKDOWN_HEADING_REGEX, "")
        .replace(MARKDOWN_BULLET_REGEX, "$1• ")
        .replace(MARKDOWN_BOLD_REGEX, "$1")
        .replace(MARKDOWN_CODE_REGEX, "$1")
        .replace(MULTI_BLANK_LINE_REGEX, "\n\n")
        .trim()
}

internal fun readLatestRelease(
    parser: XmlPullParser,
    channel: UpdateChannel = UpdateChannel.BETA,
): AppRelease? = readAllReleases(parser)
    .filter { it.matchesChannel(channel) }
    .reduceOrNull { best, next -> if (isNewerVersion(next.versionName, best.versionName)) next else best }

internal fun readAllReleases(parser: XmlPullParser): List<AppRelease> {
    val releases = mutableListOf<AppRelease>()
    while (parser.next() != XmlPullParser.END_DOCUMENT) {
        if (parser.eventType == XmlPullParser.START_TAG && parser.depth == 2 && parser.name == "entry") {
            parser.readRelease()?.let { releases += it }
        }
    }
    return releases
}

private fun XmlPullParser.readRelease(): AppRelease? {
    var tag: String? = null
    var notes = ""
    while (next() != XmlPullParser.END_DOCUMENT) {
        if (eventType == XmlPullParser.END_TAG && depth == 2) break
        if (eventType != XmlPullParser.START_TAG || depth != 3) continue
        when (name) {
            "link" -> if (getAttributeValue(null, "rel") == "alternate") {
                val url = getAttributeValue(null, "href")?.toHttpUrlOrNull() ?: continue
                if (url.scheme == releasesUrl.scheme && url.host == releasesUrl.host &&
                    url.pathSegments.dropLast(1) == releaseTagPath
                ) {
                    tag = url.pathSegments.last()
                }
            }
            "content" -> notes = readContentText()
        }
    }
    val releaseTag = tag?.takeIf(releaseTagPattern::matches) ?: return null
    return AppRelease(releaseTag, notes)
}

/** 宽松读取 `<content>` 内部文本（即使包含嵌套标签也不抛出异常）。 */
private fun XmlPullParser.readContentText(): String {
    val targetDepth = depth
    val out = StringBuilder()
    return try {
        while (next() != XmlPullParser.END_DOCUMENT) {
            if (eventType == XmlPullParser.END_TAG && depth == targetDepth) break
            if (eventType == XmlPullParser.TEXT || eventType == XmlPullParser.CDSECT) {
                out.append(text.orEmpty())
            }
        }
        out.toString()
    } catch (_: XmlPullParserException) {
        out.toString()
    }
}

internal fun isPrereleaseVersion(raw: String): Boolean =
    parseVersion(raw)?.preRelease?.isNotEmpty() == true

// 仅比较版本号本身，与安装包 versionCode 编码无关。
internal fun isNewerVersion(candidate: String, current: String): Boolean {
    val next = parseVersion(candidate) ?: return false
    val installed = parseVersion(current) ?: return false
    for (index in 0..2) {
        val order = next.numbers[index].compareTo(installed.numbers[index])
        if (order != 0) return order > 0
    }
    if (next.preRelease.isEmpty() || installed.preRelease.isEmpty()) {
        return next.preRelease.isEmpty() && installed.preRelease.isNotEmpty()
    }
    for (index in 0 until minOf(next.preRelease.size, installed.preRelease.size)) {
        val order = compareIdentifier(next.preRelease[index], installed.preRelease[index])
        if (order != 0) return order > 0
    }
    return next.preRelease.size > installed.preRelease.size
}

private data class Version(val numbers: List<Int>, val preRelease: List<String>)

private fun parseVersion(raw: String): Version? {
    val text = raw.removePrefix("v").substringBefore('+')
    val numbers = text.substringBefore('-').split('.').map { it.toIntOrNull() ?: return null }
    if (numbers.size != 3) return null
    val preRelease = text.substringAfter('-', "").takeIf { it.isNotEmpty() }?.split('.') ?: emptyList()
    return Version(numbers, preRelease)
}

private fun compareIdentifier(a: String, b: String): Int {
    val numberA = a.toIntOrNull()
    val numberB = b.toIntOrNull()
    return when {
        numberA != null && numberB != null -> numberA.compareTo(numberB)
        numberA != null -> -1
        numberB != null -> 1
        else -> a.compareTo(b)
    }
}
