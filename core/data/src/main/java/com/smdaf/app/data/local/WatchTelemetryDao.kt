package com.smdaf.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

/** 本机观看完播遥测 DAO（仅用于本地推荐画像，不上报远端）。 */
@Dao
interface WatchTelemetryDao {
    @Query("SELECT * FROM watch_telemetry WHERE bvid = :bvid LIMIT 1")
    suspend fun get(bvid: String): WatchTelemetryEntity?

    @Query("SELECT * FROM watch_telemetry ORDER BY updated_at_epoch_millis DESC LIMIT :limit")
    suspend fun recent(limit: Int): List<WatchTelemetryEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: WatchTelemetryEntity)

    @Query(
        """
        DELETE FROM watch_telemetry
        WHERE bvid NOT IN (
            SELECT bvid FROM watch_telemetry
            ORDER BY updated_at_epoch_millis DESC
            LIMIT :maxCount
        )
        """,
    )
    suspend fun trimToLimit(maxCount: Int)

    @Query("DELETE FROM watch_telemetry")
    suspend fun clearAll()
}
