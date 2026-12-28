package com.smdaf.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

/** 发现页持久化去重账本与本地负反馈 DAO。 */
@Dao
interface DiscoverLedgerDao {
    @Query(
        """
        SELECT * FROM discover_exposure_ledger
        WHERE last_shown_at_sec >= :minShownAtSec OR feedback_state != 0
        ORDER BY last_shown_at_sec DESC
        LIMIT :limit
        """,
    )
    suspend fun recentExposures(minShownAtSec: Long, limit: Int): List<DiscoverExposureEntity>

    @Query("SELECT * FROM discover_exposure_ledger WHERE bvid IN (:bvids)")
    suspend fun getByBvids(bvids: List<String>): List<DiscoverExposureEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertExposures(entries: List<DiscoverExposureEntity>)

    @Query("DELETE FROM discover_exposure_ledger WHERE feedback_state = 0 AND last_shown_at_sec < :cutoffSec")
    suspend fun pruneOrdinaryBefore(cutoffSec: Long)

    @Query(
        """
        DELETE FROM discover_exposure_ledger
        WHERE feedback_state = 0
          AND bvid NOT IN (
              SELECT bvid FROM discover_exposure_ledger
              WHERE feedback_state = 0
              ORDER BY last_shown_at_sec DESC
              LIMIT :maxOrdinaryCount
          )
        """,
    )
    suspend fun trimOrdinaryToLimit(maxOrdinaryCount: Int)

    @Query("DELETE FROM discover_exposure_ledger")
    suspend fun clearExposures()

    @Query("SELECT * FROM discover_blocked_creators ORDER BY blocked_at_sec DESC")
    suspend fun allBlockedCreators(): List<DiscoverBlockedCreatorEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertBlockedCreator(creator: DiscoverBlockedCreatorEntity)

    @Query("DELETE FROM discover_blocked_creators WHERE creator_id = :creatorId")
    suspend fun deleteBlockedCreator(creatorId: Long)

    @Query("DELETE FROM discover_blocked_creators")
    suspend fun clearBlockedCreators()
}
