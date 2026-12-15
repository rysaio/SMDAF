package com.smdaf.app.feature.video.player.host

import com.smdaf.app.data.local.PlaybackProgressEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** 离开页面或切分 P 后继续保存断点，重新进入或切回对应分 P 时等上次写入完成再按 `(bvid, cid)` 读取。 */
internal class PlaybackPositions(
    private val scope: CoroutineScope,
    private val read: suspend (String, Long) -> PlaybackProgressEntity?,
    private val write: suspend (PlaybackProgressEntity) -> Unit,
) {
    private var pendingWrite: Job? = null

    fun save(progress: PlaybackProgressEntity) {
        val previous = pendingWrite
        pendingWrite = scope.launch {
            previous?.join()
            write(progress)
        }
    }

    suspend fun resume(bvid: String, cid: Long): Long {
        pendingWrite?.join()
        return read(bvid, cid)?.takeIf { it.cid == cid }?.positionMs ?: 0L
    }
}
