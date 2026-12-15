package com.smdaf.app.feature.update

import android.content.Context
import android.util.Xml
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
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
import java.io.BufferedOutputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException

private const val RELEASES_PAGE = "https://github.com/rysaio/SMDAF/releases"
private const val IO_BUFFER_BYTES = 64 * 1024
private val releasesUrl = RELEASES_PAGE.toHttpUrl()
private val releaseTagPath = releasesUrl.pathSegments + "tag"
private val releaseTagPattern = Regex("""^v(\d+)\.(\d+)\.(\d+)(?:-[0-9A-Za-z.-]+)?$""")

internal data class AppRelease(
    val tag: String,
    val notesHtml: String,
    val sizeBytes: Long? = null,
    val directUrl: HttpUrl? = null,
) {
    val versionName get() = tag.removePrefix("v")
    val pageUrl get() = releasesUrl.newBuilder().addPathSegment("tag").addPathSegment(tag).build()
    val downloadUrl get() = releasesUrl.newBuilder()
        .addPathSegment("download")
        .addPathSegment(tag)
        .addPathSegment("smdaf-$tag.apk")
        .build()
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
    private val directory = application.cacheDir.resolve("app-updates")

    suspend fun clearCache() = withContext(Dispatchers.IO) { clearUpdateCache(directory) }

    suspend fun findUpdate(currentVersion: String): AppRelease? {
        withContext(Dispatchers.IO) { pruneUpdateCache(directory, currentVersion, ::archiveVersion) }
        val feed = Request.Builder().url("$RELEASES_PAGE.atom").build()
        val latest = execute(feed) { response ->
            val parser = Xml.newPullParser()
            parser.setInput(response.requireSuccess().byteStream(), null)
            readLatestRelease(parser)
        } ?: return null
        if (!isNewerVersion(latest.versionName, currentVersion)) {
            clearCache()
            return null
        }

        val head = Request.Builder().url(latest.downloadUrl).header("Accept-Encoding", "identity").head().build()
        return execute(head) { response ->
            if (response.code == 404) return@execute null
            response.requireSuccess()
            val size = response.header("Content-Length")?.toLongOrNull()?.takeIf { it > 0 }
            val resolved = response.request.url.takeIf { it.isHttps }
            latest.copy(sizeBytes = size, directUrl = resolved)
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
            val url = release.directUrl ?: release.downloadUrl
            val bytes = try {
                fetchToFile(url, partial)
            } catch (e: IOException) {
                if (release.directUrl != null && url != release.downloadUrl) {
                    fetchToFile(release.downloadUrl, partial)
                } else {
                    throw e
                }
            }
            if (release.sizeBytes?.let { bytes != it } == true || !matchesRelease(partial, release)) {
                throw IOException("APK does not match ${release.tag}")
            }
            if (apk.exists()) apk.delete()
            if (!partial.renameTo(apk)) throw IOException("Could not save downloaded APK")
            succeeded = true
            apk
        } finally {
            if (!succeeded) clearUpdateCache(directory) else partial.delete()
        }
    }

    private suspend fun fetchToFile(url: HttpUrl, target: File): Long {
        val request = Request.Builder().url(url).header("Accept-Encoding", "identity").build()
        return execute(request) { response ->
            val body = response.requireSuccess()
            BufferedOutputStream(target.outputStream(), IO_BUFFER_BYTES).use { out ->
                body.byteStream().copyTo(out, IO_BUFFER_BYTES)
            }
        }
    }

    private fun matchesRelease(apk: File, release: AppRelease): Boolean = archiveVersion(apk) == release.versionName

    @Suppress("DEPRECATION")
    private fun archiveVersion(apk: File): String? = application.packageManager.getPackageArchiveInfo(apk.absolutePath, 0)
        ?.takeIf { it.packageName == application.packageName }?.versionName

    private suspend fun <T> execute(request: Request, read: (Response) -> T): T =
        suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    continuation.resumeWith(runCatching { response.use(read) })
                }
            })
        }
}

private fun Response.requireSuccess() =
    body?.takeIf { isSuccessful } ?: throw IOException("GitHub returned HTTP $code")

internal fun readLatestRelease(parser: XmlPullParser): AppRelease? {
    while (parser.next() != XmlPullParser.END_DOCUMENT) {
        if (parser.eventType == XmlPullParser.START_TAG && parser.depth == 2 && parser.name == "entry") {
            parser.readRelease()?.let { return it }
        }
    }
    return null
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
            "content" -> notes = nextText()
        }
    }
    val releaseTag = tag?.takeIf(releaseTagPattern::matches) ?: return null
    return AppRelease(releaseTag, notes)
}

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
