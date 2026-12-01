package com.smdaf.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface LibraryDao {
    @Query(
        """
        SELECT * FROM library_videos
        WHERE list_type = :listType
        ORDER BY viewed_at_epoch_millis DESC, rowid DESC
        """,
    )
    fun observeVideos(listType: String): Flow<List<LibraryVideoEntity>>

    @Query(
        """
        SELECT EXISTS(
            SELECT 1 FROM library_videos
            WHERE list_type = :listType AND bvid = :bvid
        )
        """,
    )
    fun observeIsVideoInList(listType: String, bvid: String): Flow<Boolean>

    @Query(
        """
        SELECT category FROM library_videos
        WHERE list_type = :listType AND bvid = :bvid
        LIMIT 1
        """,
    )
    fun observeVideoCategory(listType: String, bvid: String): Flow<String?>

    @Query(
        """
        SELECT * FROM library_videos
        WHERE list_type = :listType AND bvid = :bvid
        LIMIT 1
        """,
    )
    suspend fun getVideo(listType: String, bvid: String): LibraryVideoEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertVideo(entity: LibraryVideoEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertVideosIgnore(entities: List<LibraryVideoEntity>)

    @Query(
        """
        DELETE FROM library_videos
        WHERE list_type = :listType
          AND bvid NOT IN (
              SELECT bvid FROM library_videos
              WHERE list_type = :listType
              ORDER BY viewed_at_epoch_millis DESC, rowid DESC
              LIMIT :keepCount
          )
        """,
    )
    suspend fun trimVideoList(listType: String, keepCount: Int)

    @Query("DELETE FROM library_videos WHERE list_type = :listType AND bvid = :bvid")
    suspend fun deleteVideo(listType: String, bvid: String)

    @Query("DELETE FROM library_videos WHERE list_type = :listType")
    suspend fun clearVideoList(listType: String)

    @Query(
        """
        UPDATE library_videos
        SET category = :category
        WHERE list_type = :listType AND bvid = :bvid
        """,
    )
    suspend fun updateVideoCategory(listType: String, bvid: String, category: String)

    @Query(
        """
        UPDATE library_videos
        SET category = ''
        WHERE list_type = :listType AND category = :category
        """,
    )
    suspend fun clearCategoryFromVideos(listType: String, category: String)

    @Query("SELECT name FROM favorite_categories ORDER BY created_at_epoch_millis ASC, rowid ASC")
    fun observeCategories(): Flow<List<String>>

    @Query("SELECT COUNT(*) FROM favorite_categories")
    suspend fun countCategories(): Int

    @Query("SELECT EXISTS(SELECT 1 FROM favorite_categories WHERE name = :name)")
    suspend fun hasCategory(name: String): Boolean

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertCategoryIgnore(entity: FavoriteCategoryEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertCategoriesIgnore(entities: List<FavoriteCategoryEntity>)

    @Query("DELETE FROM favorite_categories WHERE name = :name")
    suspend fun deleteCategory(name: String)

    @Query("SELECT query FROM search_history ORDER BY searched_at_epoch_millis DESC, rowid DESC")
    fun observeSearchHistory(): Flow<List<String>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSearch(entity: SearchHistoryEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertSearchesIgnore(entities: List<SearchHistoryEntity>)

    @Query(
        """
        DELETE FROM search_history
        WHERE query NOT IN (
            SELECT query FROM search_history
            ORDER BY searched_at_epoch_millis DESC, rowid DESC
            LIMIT :keepCount
        )
        """,
    )
    suspend fun trimSearchHistory(keepCount: Int)

    @Query("DELETE FROM search_history WHERE query = :query")
    suspend fun deleteSearch(query: String)

    @Query("DELETE FROM search_history")
    suspend fun clearSearchHistory()
}
