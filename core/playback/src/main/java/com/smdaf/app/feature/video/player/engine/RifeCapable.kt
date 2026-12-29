package com.smdaf.app.feature.video.player.engine

import com.smdaf.app.domain.RifeModel
import kotlinx.coroutines.flow.StateFlow

data class RifeVersionItem(
    val key: String,
    val sourceKey: String,
    val model: RifeModel,
    val quality: String,
    val entry: RifeTaskState,
    val playing: Boolean,
)

data class RifeGenerateOption(
    val key: String,
    val sourceKey: String,
    val model: RifeModel,
    val quality: String,
    val width: Int,
    val height: Int,
    val existing: RifeTaskState?,
)

data class RifeSessionState(
    val playingKey: String?,
    val versions: List<RifeVersionItem>,
    val supportedModels: List<RifeModel>,
    val defaultModel: RifeModel?,
    val defaultGenerate: RifeGenerateOption?,
    val generateOptions: List<RifeGenerateOption>,
) {
    val activeVersion: RifeVersionItem?
        get() = playingKey?.let { id -> versions.firstOrNull { it.key == id } }
    val canGenerate: Boolean get() = generateOptions.isNotEmpty()
    val visible: Boolean get() = versions.isNotEmpty() || canGenerate
}

data class VideoCacheAction(val quality: String, val entry: VideoCacheState?, val cache: () -> Unit)

internal interface RifeCapable {
    val videoCacheAction: StateFlow<VideoCacheAction?>
    val rifeControls: RifeTaskControls
    val rifeSession: StateFlow<RifeSessionState?>
    fun selectRifeVersion(key: String?)
    fun generateRife(model: RifeModel, quality: String)
}
