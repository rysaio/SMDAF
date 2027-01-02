package com.smdaf.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

/** 本地视频标签与方向元数据及 tag_id 映射 DAO。 */
@Dao
interface VideoMetadataDao {
    @Query("SELECT * FROM video_metadata_cache WHERE bvid = :bvid LIMIT 1")
    suspend fun get(bvid: String): VideoMetadataEntity?

    @Query("SELECT * FROM video_metadata_cache WHERE bvid IN (:bvids)")
    suspend fun getByBvids(bvids: List<String>): List<VideoMetadataEntity>

    @Query("SELECT * FROM video_metadata_cache ORDER BY updated_at_sec DESC LIMIT :limit")
    suspend fun recent(limit: Int): List<VideoMetadataEntity>

    @Query("SELECT * FROM video_metadata_cache WHERE is_vertical = 1 ORDER BY updated_at_sec DESC LIMIT :limit")
    suspend fun recentVertical(limit: Int): List<VideoMetadataEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(entries: List<VideoMetadataEntity>)

    @Query(
        """
        DELETE FROM video_metadata_cache
        WHERE bvid NOT IN (
            SELECT bvid FROM video_metadata_cache
            ORDER BY updated_at_sec DESC
            LIMIT :maxCount
        )
        """,
    )
    suspend fun trimToLimit(maxCount: Int)

    @Query("DELETE FROM video_metadata_cache")
    suspend fun clearMetadata()

    @Query("SELECT * FROM tag_id_cache WHERE tag_name IN (:names)")
    suspend fun getTagIds(names: List<String>): List<TagIdCacheEntity>

    @Query("SELECT * FROM tag_id_cache ORDER BY updated_at_sec DESC LIMIT :limit")
    suspend fun recentTagIds(limit: Int): List<TagIdCacheEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertTagIds(entries: List<TagIdCacheEntity>)

    @Query(
        """
        DELETE FROM tag_id_cache
        WHERE tag_name NOT IN (
            SELECT tag_name FROM tag_id_cache
            ORDER BY updated_at_sec DESC
            LIMIT :maxCount
        )
        """,
    )
    suspend fun trimTagIds(maxCount: Int)
}
