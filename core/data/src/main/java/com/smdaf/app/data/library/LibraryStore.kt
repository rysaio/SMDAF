package com.smdaf.app.data.library

import com.smdaf.app.data.local.LegacyLibraryMigrator
import com.smdaf.app.data.local.LibraryListType
import com.smdaf.app.data.local.LibraryLocalDataSource
import com.smdaf.app.data.local.SearchHistoryEntity
import com.smdaf.app.data.local.toDomain
import com.smdaf.app.data.local.toEntity
import com.smdaf.app.domain.LibraryVideo
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal object LibraryListOps {
    fun upsertVideo(
        current: List<LibraryVideo>,
        item: LibraryVideo,
        maxSize: Int = 100,
    ): List<LibraryVideo> =
        (listOf(item) + current.filterNot { it.bvid == item.bvid }).take(maxSize)

    fun removeVideo(
        current: List<LibraryVideo>,
        bvid: String,
    ): List<LibraryVideo> = current.filterNot { it.bvid == bvid }

    fun upsertSearch(
        current: List<String>,
        query: String,
        maxSize: Int = 20,
    ): List<String> {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return current
        return (listOf(trimmed) + current.filterNot { it == trimmed }).take(maxSize)
    }

    fun removeSearch(
        current: List<String>,
        query: String,
    ): List<String> = current.filterNot { it == query }

    fun assignVideoCategory(
        current: List<LibraryVideo>,
        bvid: String,
        category: String,
    ): List<LibraryVideo> {
        val normalized = category.trim()
        return current.map { item ->
            if (item.bvid == bvid) item.copy(category = normalized) else item
        }
    }

    fun upsertCategory(
        current: List<String>,
        name: String,
        maxSize: Int = 24,
    ): List<String> {
        val trimmed = name.trim()
        if (trimmed.isBlank()) return current
        return if (trimmed in current) current else (current + trimmed).take(maxSize)
    }

    fun removeCategoryFromList(
        current: List<String>,
        name: String,
    ): List<String> = current.filterNot { it == name }

    fun clearCategoryFromVideos(
        current: List<LibraryVideo>,
        category: String,
    ): List<LibraryVideo> = current.map { item ->
        if (item.category == category) item.copy(category = "") else item
    }
}

class LibraryStore(
    private val local: LibraryLocalDataSource,
    private val legacyMigrator: LegacyLibraryMigrator? = null,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    private val migrationMutex = Mutex()

    @Volatile
    private var migrated = legacyMigrator == null

    val history: Flow<List<LibraryVideo>> = observeVideoList(LibraryListType.HISTORY)
    val favorites: Flow<List<LibraryVideo>> = observeVideoList(LibraryListType.FAVORITE)
    val likedVideos: Flow<List<LibraryVideo>> = observeVideoList(LibraryListType.LIKED)
    val favoriteCategories: Flow<List<String>> = local.observeCategories().withMigration()
    val searchHistory: Flow<List<String>> = local.observeSearchHistory().withMigration()

    fun isFavorite(bvid: String): Flow<Boolean> =
        local.observeIsVideoInList(LibraryListType.FAVORITE, bvid).withMigration()

    fun favoriteCategoryOf(bvid: String): Flow<String?> =
        local.observeVideoCategory(LibraryListType.FAVORITE, bvid).withMigration()

    fun isLiked(bvid: String): Flow<Boolean> =
        local.observeIsVideoInList(LibraryListType.LIKED, bvid).withMigration()

    suspend fun record(video: LibraryVideo) {
        ensureMigrated()
        local.upsertVideo(
            entity = video.toEntity(
                listType = LibraryListType.HISTORY,
                viewedAtEpochMillis = resolveTimestamp(video.viewedAtEpochMillis),
            ),
            maxCount = HISTORY_MAX_COUNT,
        )
    }

    suspend fun removeHistory(bvid: String) {
        ensureMigrated()
        local.deleteVideo(LibraryListType.HISTORY, bvid)
    }

    suspend fun setFavorite(
        video: LibraryVideo,
        enabled: Boolean,
        category: String = video.category,
    ) {
        ensureMigrated()
        if (!enabled) {
            local.deleteVideo(LibraryListType.FAVORITE, video.bvid)
            return
        }
        val normalized = category.trim()
        local.saveFavorite(
            entity = video.toEntity(
                listType = LibraryListType.FAVORITE,
                viewedAtEpochMillis = resolveTimestamp(video.viewedAtEpochMillis),
                category = normalized,
            ),
            normalizedCategory = normalized,
            maxCategoryCount = MAX_CATEGORY_COUNT,
            categoryCreatedAtMs = nowMs(),
        )
    }

    suspend fun assignFavoriteCategory(bvid: String, category: String) {
        ensureMigrated()
        local.assignFavoriteCategory(
            bvid = bvid,
            normalizedCategory = category.trim(),
            maxCategoryCount = MAX_CATEGORY_COUNT,
            categoryCreatedAtMs = nowMs(),
        )
    }

    suspend fun createCategory(name: String) {
        val trimmed = name.trim()
        if (trimmed.isBlank()) return
        ensureMigrated()
        local.ensureCategory(
            name = trimmed,
            maxCategoryCount = MAX_CATEGORY_COUNT,
            createdAtMs = nowMs(),
        )
    }

    suspend fun deleteCategory(name: String) {
        ensureMigrated()
        local.deleteCategory(name)
    }

    suspend fun removeFavorite(bvid: String) {
        ensureMigrated()
        local.deleteVideo(LibraryListType.FAVORITE, bvid)
    }

    suspend fun setLiked(video: LibraryVideo, enabled: Boolean) {
        ensureMigrated()
        if (enabled) {
            local.upsertVideo(
                entity = video.toEntity(
                    listType = LibraryListType.LIKED,
                    viewedAtEpochMillis = resolveTimestamp(video.viewedAtEpochMillis),
                ),
                maxCount = LIKED_MAX_COUNT,
            )
        } else {
            local.deleteVideo(LibraryListType.LIKED, video.bvid)
        }
    }

    suspend fun removeLiked(bvid: String) {
        ensureMigrated()
        local.deleteVideo(LibraryListType.LIKED, bvid)
    }

    suspend fun recordSearch(query: String) {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return
        ensureMigrated()
        local.upsertSearch(
            entity = SearchHistoryEntity(
                query = trimmed,
                searchedAtEpochMillis = nowMs(),
            ),
            maxCount = MAX_SEARCH_COUNT,
        )
    }

    suspend fun removeSearch(query: String) {
        ensureMigrated()
        local.deleteSearch(query)
    }

    suspend fun clearHistory() {
        ensureMigrated()
        local.clearVideoList(LibraryListType.HISTORY)
    }

    suspend fun clearFavorites() {
        ensureMigrated()
        local.clearVideoList(LibraryListType.FAVORITE)
    }

    suspend fun clearLiked() {
        ensureMigrated()
        local.clearVideoList(LibraryListType.LIKED)
    }

    suspend fun clearSearchHistory() {
        ensureMigrated()
        local.clearSearchHistory()
    }

    private fun observeVideoList(listType: String): Flow<List<LibraryVideo>> =
        local.observeVideos(listType)
            .map { entities -> entities.map { it.toDomain() } }
            .withMigration()

    private fun <T> Flow<T>.withMigration(): Flow<T> =
        if (legacyMigrator == null) {
            distinctUntilChanged()
        } else {
            onStart { ensureMigrated() }.distinctUntilChanged()
        }

    private suspend fun ensureMigrated() {
        if (migrated) return
        val migrator = legacyMigrator ?: return
        migrationMutex.withLock {
            if (migrated) return
            val completed = migrator.migrateIfNeeded(
                target = local,
                historyMaxCount = HISTORY_MAX_COUNT,
                likedMaxCount = LIKED_MAX_COUNT,
                searchMaxCount = MAX_SEARCH_COUNT,
            )
            if (completed) {
                migrated = true
            }
        }
    }

    private fun resolveTimestamp(explicitEpochMillis: Long): Long =
        if (explicitEpochMillis > 0L) explicitEpochMillis else nowMs()

    internal companion object {
        const val HISTORY_MAX_COUNT = 200
        const val LIKED_MAX_COUNT = 500
        const val MAX_SEARCH_COUNT = 20
        const val MAX_CATEGORY_COUNT = 64
    }
}
