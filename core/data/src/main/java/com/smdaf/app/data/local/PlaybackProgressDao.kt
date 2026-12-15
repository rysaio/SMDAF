package com.smdaf.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/** 视频断点续播进度存取与裁剪。 */
@Dao
interface PlaybackProgressDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(progress: PlaybackProgressEntity)

    @Query("SELECT * FROM playback_progress WHERE bvid = :bvid ORDER BY updated_at_epoch_millis DESC LIMIT 1")
    suspend fun get(bvid: String): PlaybackProgressEntity?

    @Query("SELECT * FROM playback_progress WHERE bvid = :bvid AND cid = :cid LIMIT 1")
    suspend fun get(bvid: String, cid: Long): PlaybackProgressEntity?

    @Query("SELECT * FROM playback_progress WHERE bvid = :bvid ORDER BY updated_at_epoch_millis DESC LIMIT 1")
    fun observe(bvid: String): Flow<PlaybackProgressEntity?>

    @Query("DELETE FROM playback_progress WHERE bvid = :bvid")
    suspend fun delete(bvid: String)

    @Query("DELETE FROM playback_progress WHERE updated_at_epoch_millis < :cutoffEpochMillis")
    suspend fun pruneOlderThan(cutoffEpochMillis: Long)

    @Query(
        """
        DELETE FROM playback_progress
        WHERE rowid NOT IN (
            SELECT rowid FROM playback_progress
            ORDER BY updated_at_epoch_millis DESC, rowid DESC
            LIMIT :maxCount
        )
        """,
    )
    suspend fun trimToLimit(maxCount: Int)

    @Query("DELETE FROM playback_progress")
    suspend fun clearAll()
}
