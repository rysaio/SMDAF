package com.smdaf.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/** 预留 DAO：页面状态暂存与首屏冷启动快照存取。 */
@Dao
interface PageStateSnapshotDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(snapshot: PageStateSnapshotEntity)

    @Query("SELECT * FROM page_state_snapshots WHERE snapshot_key = :key LIMIT 1")
    suspend fun get(key: String): PageStateSnapshotEntity?

    @Query("SELECT * FROM page_state_snapshots WHERE snapshot_key = :key LIMIT 1")
    fun observe(key: String): Flow<PageStateSnapshotEntity?>

    @Query("DELETE FROM page_state_snapshots WHERE snapshot_key = :key")
    suspend fun delete(key: String)

    @Query(
        """
        DELETE FROM page_state_snapshots
        WHERE expires_at_epoch_millis IS NOT NULL
          AND expires_at_epoch_millis <= :nowMs
        """,
    )
    suspend fun deleteExpired(nowMs: Long)

    @Query("DELETE FROM page_state_snapshots")
    suspend fun clearAll()
}
