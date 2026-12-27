package com.smdaf.app.feature.video.player.engine

import com.smdaf.app.domain.RifeModel
import kotlinx.coroutines.flow.StateFlow

interface RifeTaskState {
    val key: String
    val title: String
    val quality: String
    val model: RifeModel
    val progress: Int?
    val paused: Boolean
    val ready: Boolean
    val error: String?
    val bytes: Long
    val inUse: Boolean
    val status: String
}

interface RifeTaskControls {
    fun pause(key: String, paused: Boolean)
    fun cancel(key: String)
}

interface RifeStorage : RifeTaskControls {
    val supported: Boolean
    val path: String
    val entries: StateFlow<Map<String, RifeTaskState>>
    fun remove(key: String)
}
