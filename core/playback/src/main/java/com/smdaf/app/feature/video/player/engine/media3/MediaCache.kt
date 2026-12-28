package com.smdaf.app.feature.video.player.engine.media3

import android.content.Context
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.cache.CacheDataSink
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheKeyFactory
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val BILIBILI_STREAM_FILE_REGEX =
    Regex("^[0-9]{4,}(?:_[a-zA-Z0-9]+)?-[0-9]+-[0-9]+\\.(?:m4s|mp4|flv)$", RegexOption.IGNORE_CASE)

private val EPHEMERAL_QUERY_PARAMS = setOf(
    "e",
    "deadline",
    "sign",
    "upsig",
    "uparams",
    "trid",
    "os",
    "oi",
    "uipk",
    "nbs",
    "gen",
    "mid",
    "mcdnid",
    "bvc",
    "nettype",
    "orderid",
    "buvid",
    "build",
    "f",
    "agrr",
    "bw",
    "logo",
    "platform",
    "og",
    "s",
)

internal fun canonicalMediaCacheKey(uri: String): String {
    val parsed = uri.toHttpUrlOrNull() ?: return uri
    val fileName = parsed.pathSegments.lastOrNull().orEmpty()
    if (BILIBILI_STREAM_FILE_REGEX.matches(fileName)) {
        return "bili-stream:${fileName.lowercase()}"
    }
    val stableParams = parsed.queryParameterNames
        .filterNot { it.lowercase() in EPHEMERAL_QUERY_PARAMS }
        .sorted()
        .flatMap { name ->
            parsed.queryParameterValues(name)
                .map { value -> if (value == null) name else "$name=$value" }
        }
    val querySuffix = if (stableParams.isEmpty()) "" else "?${stableParams.joinToString("&")}"
    return "${parsed.host.trimEnd('.').lowercase()}${parsed.encodedPath}$querySuffix"
}

@OptIn(UnstableApi::class)
internal object BilibiliCacheKeyFactory : CacheKeyFactory {
    override fun buildCacheKey(dataSpec: DataSpec): String =
        dataSpec.key ?: canonicalMediaCacheKey(dataSpec.uri.toString())
}

@OptIn(UnstableApi::class)
class VideoMediaCache(
    context: Context,
    private val maxCacheBytes: Long = DEFAULT_MAX_CACHE_BYTES,
) {
    private val appContext = context.applicationContext

    @Volatile
    private var initialized = false
    private var simpleCache: SimpleCache? = null

    fun ensureReady() {
        getOrCreate()
    }

    internal suspend fun sizeBytes() = withContext(Dispatchers.IO) { getOrCreate()?.cacheSpace ?: 0L }

    internal suspend fun clear() = withContext(Dispatchers.IO) {
        val cache = getOrCreate() ?: return@withContext
        cache.keys.forEach(cache::removeResource)
    }

    internal fun withLocalFiles(upstream: DataSource.Factory) = DefaultDataSource.Factory(appContext, upstream)

    fun wrapUpstream(upstream: DataSource.Factory, write: Boolean = true): DataSource.Factory {
        val cache = getOrCreate() ?: return upstream
        val sinkFactory = CacheDataSink.Factory()
            .setCache(cache)
            .setFragmentSize(CACHE_FRAGMENT_BYTES)
        return CacheDataSource.Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory(upstream)
            .setCacheKeyFactory(BilibiliCacheKeyFactory)
            .setCacheWriteDataSinkFactory(sinkFactory.takeIf { write })
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
    }

    @Synchronized
    private fun getOrCreate(): SimpleCache? {
        if (initialized) return simpleCache
        initialized = true
        simpleCache = runCatching {
            val dir = appContext.cacheDir.resolve(CACHE_DIR_NAME).apply { mkdirs() }
            val evictor = LeastRecentlyUsedCacheEvictor(maxCacheBytes)
            val database = StandaloneDatabaseProvider(appContext)
            SimpleCache(dir, evictor, database)
        }.getOrNull()
        return simpleCache
    }

    companion object {
        private const val CACHE_DIR_NAME = "video_media_cache"
        // 为 1080P60 / 4K / 未来高码率外站流预留充足磁盘缓冲容量与分片粒度
        const val DEFAULT_MAX_CACHE_BYTES = 512L * 1024L * 1024L
        private const val CACHE_FRAGMENT_BYTES = 4L * 1024L * 1024L
    }
}
