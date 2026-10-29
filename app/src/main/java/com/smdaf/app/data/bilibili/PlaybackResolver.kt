/*
 * 负责取得 playurl 原始响应；媒体源选择由 PlaybackSelector 完成。
 */
package com.smdaf.app.data.bilibili

import kotlinx.serialization.json.JsonObject

data class PlaybackSource(
    val videoUrl: String,
    val audioUrl: String? = null,
    val fallbackVideoUrls: List<String> = emptyList(),
    val qualityLabel: String,
    val headers: Map<String, String>,
)

class PlaybackResolver(private val api: BilibiliApi) {
    suspend fun resolve(bvid: String, cid: Long): PlaybackSource =
        PlaybackSelector.select(api.playUrl(bvid, cid))
}

