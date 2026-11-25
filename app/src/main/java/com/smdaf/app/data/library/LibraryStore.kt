package com.smdaf.app.data.library

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.smdaf.app.domain.LibraryVideo
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json

private val Context.libraryDataStore by preferencesDataStore(name = "smdaf_library")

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

class LibraryStore(private val context: Context) {
    private val json = Json { ignoreUnknownKeys = true }

    val history: Flow<List<LibraryVideo>> = readVideos(HISTORY_V2, LEGACY_HISTORY)
    val favorites: Flow<List<LibraryVideo>> = readVideos(FAVORITES_V2, LEGACY_FAVORITES)
    val likedVideos: Flow<List<LibraryVideo>> = readVideos(LIKED_V1, null)
    val favoriteCategories: Flow<List<String>> = context.libraryDataStore.data.map { values ->
        decodeStringList(values, FAVORITE_CATEGORIES_V1, null)
    }
    val searchHistory: Flow<List<String>> = context.libraryDataStore.data.map { values ->
        decodeStringList(values, SEARCHES_V2, LEGACY_SEARCHES)
    }

    fun isFavorite(bvid: String): Flow<Boolean> =
        favorites.map { list -> list.any { it.bvid == bvid } }

    fun favoriteCategoryOf(bvid: String): Flow<String?> =
        favorites.map { list -> list.firstOrNull { it.bvid == bvid }?.category }

    fun isLiked(bvid: String): Flow<Boolean> =
        likedVideos.map { list -> list.any { it.bvid == bvid } }

    suspend fun record(video: LibraryVideo) = updateVideos(HISTORY_V2, LEGACY_HISTORY) { current ->
        LibraryListOps.upsertVideo(current, video, MAX_VIDEO_COUNT)
    }

    suspend fun removeHistory(bvid: String) = updateVideos(HISTORY_V2, LEGACY_HISTORY) { current ->
        LibraryListOps.removeVideo(current, bvid)
    }

    suspend fun setFavorite(
        video: LibraryVideo,
        enabled: Boolean,
        category: String = video.category,
    ) {
        val normalized = category.trim()
        context.libraryDataStore.edit { preferences ->
            val current = decodeVideos(preferences, FAVORITES_V2, LEGACY_FAVORITES)
            val updated = if (enabled) {
                val existingCategory = current.firstOrNull { it.bvid == video.bvid }?.category.orEmpty()
                val targetCategory = normalized.ifBlank { existingCategory }
                LibraryListOps.upsertVideo(current, video.copy(category = targetCategory), MAX_VIDEO_COUNT)
            } else {
                LibraryListOps.removeVideo(current, video.bvid)
            }
            preferences[FAVORITES_V2] = json.encodeToString(updated)
            preferences.remove(LEGACY_FAVORITES)
            if (enabled && normalized.isNotBlank()) {
                val categories = LibraryListOps.upsertCategory(
                    decodeStringList(preferences, FAVORITE_CATEGORIES_V1, null),
                    normalized,
                )
                preferences[FAVORITE_CATEGORIES_V1] = json.encodeToString(categories)
            }
        }
    }

    suspend fun assignFavoriteCategory(bvid: String, category: String) {
        val normalized = category.trim()
        context.libraryDataStore.edit { preferences ->
            val current = decodeVideos(preferences, FAVORITES_V2, LEGACY_FAVORITES)
            val updated = LibraryListOps.assignVideoCategory(current, bvid, normalized)
            preferences[FAVORITES_V2] = json.encodeToString(updated)
            preferences.remove(LEGACY_FAVORITES)
            if (normalized.isNotBlank()) {
                val categories = LibraryListOps.upsertCategory(
                    decodeStringList(preferences, FAVORITE_CATEGORIES_V1, null),
                    normalized,
                )
                preferences[FAVORITE_CATEGORIES_V1] = json.encodeToString(categories)
            }
        }
    }

    suspend fun createCategory(name: String) {
        val trimmed = name.trim()
        if (trimmed.isBlank()) return
        context.libraryDataStore.edit { preferences ->
            val updated = LibraryListOps.upsertCategory(
                decodeStringList(preferences, FAVORITE_CATEGORIES_V1, null),
                trimmed,
            )
            preferences[FAVORITE_CATEGORIES_V1] = json.encodeToString(updated)
        }
    }

    suspend fun deleteCategory(name: String) {
        context.libraryDataStore.edit { preferences ->
            val updatedCategories = LibraryListOps.removeCategoryFromList(
                decodeStringList(preferences, FAVORITE_CATEGORIES_V1, null),
                name,
            )
            preferences[FAVORITE_CATEGORIES_V1] = json.encodeToString(updatedCategories)
            val currentVideos = decodeVideos(preferences, FAVORITES_V2, LEGACY_FAVORITES)
            val updatedVideos = LibraryListOps.clearCategoryFromVideos(currentVideos, name)
            preferences[FAVORITES_V2] = json.encodeToString(updatedVideos)
            preferences.remove(LEGACY_FAVORITES)
        }
    }

    suspend fun removeFavorite(bvid: String) = updateVideos(FAVORITES_V2, LEGACY_FAVORITES) { current ->
        LibraryListOps.removeVideo(current, bvid)
    }

    suspend fun setLiked(video: LibraryVideo, enabled: Boolean) = updateVideos(LIKED_V1, null) { current ->
        if (enabled) LibraryListOps.upsertVideo(current, video, MAX_VIDEO_COUNT)
        else LibraryListOps.removeVideo(current, video.bvid)
    }

    suspend fun removeLiked(bvid: String) = updateVideos(LIKED_V1, null) { current ->
        LibraryListOps.removeVideo(current, bvid)
    }

    suspend fun recordSearch(query: String) {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return
        context.libraryDataStore.edit { preferences ->
            val updated = LibraryListOps.upsertSearch(
                decodeStringList(preferences, SEARCHES_V2, LEGACY_SEARCHES),
                trimmed,
                MAX_SEARCH_COUNT,
            )
            preferences[SEARCHES_V2] = json.encodeToString(updated)
            preferences.remove(LEGACY_SEARCHES)
        }
    }

    suspend fun removeSearch(query: String) {
        context.libraryDataStore.edit { preferences ->
            val updated = LibraryListOps.removeSearch(
                decodeStringList(preferences, SEARCHES_V2, LEGACY_SEARCHES),
                query,
            )
            preferences[SEARCHES_V2] = json.encodeToString(updated)
            preferences.remove(LEGACY_SEARCHES)
        }
    }

    suspend fun clearHistory() = clear(HISTORY_V2, LEGACY_HISTORY)
    suspend fun clearFavorites() = clear(FAVORITES_V2, LEGACY_FAVORITES)
    suspend fun clearLiked() = clear(LIKED_V1, null)
    suspend fun clearSearchHistory() = clear(SEARCHES_V2, LEGACY_SEARCHES)

    private fun readVideos(
        v2Key: Preferences.Key<String>,
        legacyKey: Preferences.Key<Set<String>>?,
    ): Flow<List<LibraryVideo>> = context.libraryDataStore.data.map { values ->
        decodeVideos(values, v2Key, legacyKey)
    }

    private fun decodeVideos(
        values: Preferences,
        v2Key: Preferences.Key<String>,
        legacyKey: Preferences.Key<Set<String>>?,
    ): List<LibraryVideo> {
        val raw = values[v2Key]
        if (raw != null) {
            return runCatching { json.decodeFromString<List<LibraryVideo>>(raw) }
                .getOrDefault(emptyList())
        }
        if (legacyKey == null) return emptyList()
        return values[legacyKey].orEmpty()
            .mapNotNull { encoded -> runCatching { json.decodeFromString<LibraryVideo>(encoded) }.getOrNull() }
            .sortedByDescending { it.viewedAtEpochMillis }
    }

    private fun decodeStringList(
        values: Preferences,
        v2Key: Preferences.Key<String>,
        legacyKey: Preferences.Key<Set<String>>?,
    ): List<String> {
        val raw = values[v2Key]
        if (raw != null) {
            return runCatching { json.decodeFromString<List<String>>(raw) }
                .getOrDefault(emptyList())
        }
        return if (legacyKey != null) values[legacyKey].orEmpty().toList() else emptyList()
    }

    private suspend fun updateVideos(
        v2Key: Preferences.Key<String>,
        legacyKey: Preferences.Key<Set<String>>?,
        transform: (List<LibraryVideo>) -> List<LibraryVideo>,
    ) {
        context.libraryDataStore.edit { preferences ->
            val current = decodeVideos(preferences, v2Key, legacyKey)
            val updated = transform(current)
            preferences[v2Key] = json.encodeToString(updated)
            if (legacyKey != null) preferences.remove(legacyKey)
        }
    }

    private suspend fun clear(
        v2Key: Preferences.Key<String>,
        legacyKey: Preferences.Key<Set<String>>?,
    ) {
        context.libraryDataStore.edit {
            it.remove(v2Key)
            if (legacyKey != null) it.remove(legacyKey)
        }
    }

    private companion object {
        const val MAX_VIDEO_COUNT = 100
        const val MAX_SEARCH_COUNT = 20

        val HISTORY_V2 = stringPreferencesKey("history_v2")
        val FAVORITES_V2 = stringPreferencesKey("favorites_v2")
        val FAVORITE_CATEGORIES_V1 = stringPreferencesKey("favorite_categories_v1")
        val LIKED_V1 = stringPreferencesKey("liked_videos_v1")
        val SEARCHES_V2 = stringPreferencesKey("search_history_v2")

        val LEGACY_HISTORY = stringSetPreferencesKey("history")
        val LEGACY_FAVORITES = stringSetPreferencesKey("favorites")
        val LEGACY_SEARCHES = stringSetPreferencesKey("search_history")
    }
}
