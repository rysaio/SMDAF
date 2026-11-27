package com.smdaf.app.data.local

import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow

/** 纯 Kotlin 本地片库存储契约：生产由 Room 实现，JVM 单测由内存假实现驱动。 */
interface LibraryLocalDataSource {
    fun observeVideos(listType: String): Flow<List<LibraryVideoEntity>>
    fun observeIsVideoInList(listType: String, bvid: String): Flow<Boolean>
    fun observeVideoCategory(listType: String, bvid: String): Flow<String?>
    fun observeCategories(): Flow<List<String>>
    fun observeSearchHistory(): Flow<List<String>>

    suspend fun upsertVideo(entity: LibraryVideoEntity, maxCount: Int?)
    suspend fun deleteVideo(listType: String, bvid: String)
    suspend fun clearVideoList(listType: String)

    suspend fun saveFavorite(
        entity: LibraryVideoEntity,
        normalizedCategory: String,
        maxCategoryCount: Int,
        categoryCreatedAtMs: Long,
    )

    suspend fun assignFavoriteCategory(
        bvid: String,
        normalizedCategory: String,
        maxCategoryCount: Int,
        categoryCreatedAtMs: Long,
    )

    suspend fun ensureCategory(
        name: String,
        maxCategoryCount: Int,
        createdAtMs: Long,
    )

    suspend fun deleteCategory(name: String)

    suspend fun upsertSearch(entity: SearchHistoryEntity, maxCount: Int)
    suspend fun deleteSearch(query: String)
    suspend fun clearSearchHistory()

    suspend fun importLegacyData(
        videos: List<LibraryVideoEntity>,
        categories: List<FavoriteCategoryEntity>,
        searches: List<SearchHistoryEntity>,
        historyMaxCount: Int,
        likedMaxCount: Int?,
        searchMaxCount: Int,
    )
}

class RoomLibraryLocalDataSource(
    private val database: SmdafDatabase,
) : LibraryLocalDataSource {
    private val dao: LibraryDao = database.libraryDao()

    override fun observeVideos(listType: String): Flow<List<LibraryVideoEntity>> =
        dao.observeVideos(listType)

    override fun observeIsVideoInList(listType: String, bvid: String): Flow<Boolean> =
        dao.observeIsVideoInList(listType, bvid)

    override fun observeVideoCategory(listType: String, bvid: String): Flow<String?> =
        dao.observeVideoCategory(listType, bvid)

    override fun observeCategories(): Flow<List<String>> =
        dao.observeCategories()

    override fun observeSearchHistory(): Flow<List<String>> =
        dao.observeSearchHistory()

    override suspend fun upsertVideo(entity: LibraryVideoEntity, maxCount: Int?) {
        database.withTransaction {
            dao.upsertVideo(entity)
            if (maxCount != null && maxCount > 0) {
                dao.trimVideoList(entity.listType, maxCount)
            }
        }
    }

    override suspend fun deleteVideo(listType: String, bvid: String) {
        dao.deleteVideo(listType, bvid)
    }

    override suspend fun clearVideoList(listType: String) {
        dao.clearVideoList(listType)
    }

    override suspend fun saveFavorite(
        entity: LibraryVideoEntity,
        normalizedCategory: String,
        maxCategoryCount: Int,
        categoryCreatedAtMs: Long,
    ) {
        database.withTransaction {
            val existingCategory = dao.getVideo(LibraryListType.FAVORITE, entity.bvid)?.category.orEmpty()
            val targetCategory = normalizedCategory.ifBlank { existingCategory }
            dao.upsertVideo(entity.copy(listType = LibraryListType.FAVORITE, category = targetCategory))
            if (normalizedCategory.isNotBlank()) {
                ensureCategoryInTx(normalizedCategory, maxCategoryCount, categoryCreatedAtMs)
            }
        }
    }

    override suspend fun assignFavoriteCategory(
        bvid: String,
        normalizedCategory: String,
        maxCategoryCount: Int,
        categoryCreatedAtMs: Long,
    ) {
        database.withTransaction {
            dao.updateVideoCategory(LibraryListType.FAVORITE, bvid, normalizedCategory)
            if (normalizedCategory.isNotBlank()) {
                ensureCategoryInTx(normalizedCategory, maxCategoryCount, categoryCreatedAtMs)
            }
        }
    }

    override suspend fun ensureCategory(
        name: String,
        maxCategoryCount: Int,
        createdAtMs: Long,
    ) {
        database.withTransaction {
            ensureCategoryInTx(name, maxCategoryCount, createdAtMs)
        }
    }

    override suspend fun deleteCategory(name: String) {
        database.withTransaction {
            dao.deleteCategory(name)
            dao.clearCategoryFromVideos(LibraryListType.FAVORITE, name)
        }
    }

    override suspend fun upsertSearch(entity: SearchHistoryEntity, maxCount: Int) {
        database.withTransaction {
            dao.upsertSearch(entity)
            if (maxCount > 0) {
                dao.trimSearchHistory(maxCount)
            }
        }
    }

    override suspend fun deleteSearch(query: String) {
        dao.deleteSearch(query)
    }

    override suspend fun clearSearchHistory() {
        dao.clearSearchHistory()
    }

    override suspend fun importLegacyData(
        videos: List<LibraryVideoEntity>,
        categories: List<FavoriteCategoryEntity>,
        searches: List<SearchHistoryEntity>,
        historyMaxCount: Int,
        likedMaxCount: Int?,
        searchMaxCount: Int,
    ) {
        database.withTransaction {
            if (videos.isNotEmpty()) {
                dao.insertVideosIgnore(videos)
                dao.trimVideoList(LibraryListType.HISTORY, historyMaxCount)
                if (likedMaxCount != null && likedMaxCount > 0) {
                    dao.trimVideoList(LibraryListType.LIKED, likedMaxCount)
                }
            }
            if (categories.isNotEmpty()) {
                dao.insertCategoriesIgnore(categories)
            }
            if (searches.isNotEmpty()) {
                dao.insertSearchesIgnore(searches)
                dao.trimSearchHistory(searchMaxCount)
            }
        }
    }

    private suspend fun ensureCategoryInTx(
        name: String,
        maxCategoryCount: Int,
        createdAtMs: Long,
    ) {
        if (dao.hasCategory(name)) return
        if (dao.countCategories() >= maxCategoryCount) return
        dao.insertCategoryIgnore(FavoriteCategoryEntity(name = name, createdAtEpochMillis = createdAtMs))
    }
}
