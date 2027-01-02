package com.smdaf.app.feature.video.player.engine

import com.smdaf.app.data.bilibili.VideoDynamicRange
import com.smdaf.app.domain.RifeModel
import com.smdaf.app.feature.video.player.engine.rife.SourceKey
import java.io.File
import kotlinx.coroutines.flow.StateFlow

data class VideoCacheState(
    val key: String,
    val title: String,
    val quality: String,
    val bytes: Long = 0,
    val ready: Boolean = false,
    val error: String? = null,
    val inUse: Boolean = false,
    val file: File? = null,
    val hasAudio: Boolean = false,
    val coverUrl: String = "",
    val creatorName: String = "",
    val durationMs: Long = 0,
    val frameRate: Float = 0f,
    val completedAt: Long = 0,
    val pageNumber: Int = 0,
    val pageTitle: String = "",
    val dynamicRange: VideoDynamicRange = VideoDynamicRange.SDR,
) {
    internal val sourceKey by lazy { SourceKey.parse(key) }
    val bvid get() = sourceKey?.bvid.orEmpty()
    val partId get() = sourceKey?.partId ?: 0L
}

interface RifeTaskState {
    val key: String
    val sourceKey: String
    val partKey: String
    val canRetry: Boolean
    val title: String
    val quality: String
    val model: RifeModel
    val progress: Int?
    val paused: Boolean
    val computing: Boolean
    val pinned: Boolean
    val queueOrder: Long
    val committedFrames: Int
    val failedStage: String?
    val ready: Boolean
    val error: String?
    val bytes: Long
    val inUse: Boolean
    val status: String
    val progressLabel: String
        get() = progress?.takeIf { it > 0 }?.let { "$status $it%" } ?: status
}

interface RifeTaskControls {
    fun pause(key: String, paused: Boolean)
    fun cancel(key: String)
    fun retry(key: String)
    fun pin(key: String)
}

interface RifeStorage : RifeTaskControls {
    val supportedModels: List<RifeModel>
    val path: String
    val entries: StateFlow<Map<String, RifeTaskState>>
    val sources: StateFlow<Map<String, VideoCacheState>>
    fun removeSource(key: String)
    fun remove(key: String, includeSource: Boolean = false)
    suspend fun refreshDownloads()
    suspend fun playbackCacheBytes(): Long
    suspend fun clearPlaybackCache()
}
