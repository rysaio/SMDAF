package com.smdaf.app.data.local

import android.content.Context
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.smdaf.app.domain.LibraryVideo
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json

private val Context.legacyLibraryDataStore by preferencesDataStore(
    name = "smdaf_library",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

interface LegacyLibrarySource {
    suspend fun read(): Preferences
    suspend fun clear()
}

private class DataStoreLegacyLibrarySource(
    private val context: Context,
) : LegacyLibrarySource {
    override suspend fun read(): Preferences = context.legacyLibraryDataStore.data.first()

    override suspend fun clear() {
        context.legacyLibraryDataStore.edit { it.clear() }
    }
}

/** 一次性将旧 `smdaf_library` Preferences DataStore 数据迁移至 Room，并在成功后清空旧存储。 */
class LegacyLibraryMigrator internal constructor(
    private val source: LegacyLibrarySource,
    private val json: Json = DefaultJson,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    constructor(
        context: Context,
        json: Json = DefaultJson,
    ) : this(
        source = DataStoreLegacyLibrarySource(context.applicationContext),
        json = json,
    )

    /** @return 迁移已完成（含无旧数据）返回 true；发生异常返回 false 以便下次重试。 */
    suspend fun migrateIfNeeded(
        target: LibraryLocalDataSource,
        historyMaxCount: Int,
        likedMaxCount: Int?,
        searchMaxCount: Int,
    ): Boolean = runCatching {
        val preferences = source.read()
        val hasAnyLegacyKey = ALL_LEGACY_KEYS.any { key -> preferences[key] != null }
        if (!hasAnyLegacyKey) return@runCatching true

        val baseTime = nowMs()
        val history = decodeVideos(preferences, HISTORY_V2, LEGACY_HISTORY)
            .toEntities(LibraryListType.HISTORY, baseTime)
        val favorites = decodeVideos(preferences, FAVORITES_V2, LEGACY_FAVORITES)
            .toEntities(LibraryListType.FAVORITE, baseTime)
        val liked = decodeVideos(preferences, LIKED_V1, null)
            .toEntities(LibraryListType.LIKED, baseTime)
        val categories = decodeStringList(preferences, FAVORITE_CATEGORIES_V1, null)
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
            .mapIndexed { index, name ->
                FavoriteCategoryEntity(
                    name = name,
                    createdAtEpochMillis = baseTime + index,
                )
            }
        val searches = decodeStringList(preferences, SEARCHES_V2, LEGACY_SEARCHES)
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
            .take(searchMaxCount)
            .mapIndexed { index, query ->
                SearchHistoryEntity(
                    query = query,
                    searchedAtEpochMillis = baseTime - index,
                )
            }

        target.importLegacyData(
            videos = history + favorites + liked,
            categories = categories,
            searches = searches,
            historyMaxCount = historyMaxCount,
            likedMaxCount = likedMaxCount,
            searchMaxCount = searchMaxCount,
        )
        source.clear()
        true
    }.getOrDefault(false)

    private fun List<LibraryVideo>.toEntities(
        listType: String,
        baseTime: Long,
    ): List<LibraryVideoEntity> =
        distinctBy { it.bvid }.mapIndexed { index, video ->
            val timestamp = if (video.viewedAtEpochMillis > 0L) {
                video.viewedAtEpochMillis
            } else {
                baseTime - index
            }
            video.toEntity(listType = listType, viewedAtEpochMillis = timestamp)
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

    companion object {
        private val DefaultJson = Json { ignoreUnknownKeys = true }

        val HISTORY_V2 = stringPreferencesKey("history_v2")
        val FAVORITES_V2 = stringPreferencesKey("favorites_v2")
        val FAVORITE_CATEGORIES_V1 = stringPreferencesKey("favorite_categories_v1")
        val LIKED_V1 = stringPreferencesKey("liked_videos_v1")
        val SEARCHES_V2 = stringPreferencesKey("search_history_v2")

        val LEGACY_HISTORY = stringSetPreferencesKey("history")
        val LEGACY_FAVORITES = stringSetPreferencesKey("favorites")
        val LEGACY_SEARCHES = stringSetPreferencesKey("search_history")

        private val ALL_LEGACY_KEYS: List<Preferences.Key<*>> = listOf(
            HISTORY_V2,
            FAVORITES_V2,
            FAVORITE_CATEGORIES_V1,
            LIKED_V1,
            SEARCHES_V2,
            LEGACY_HISTORY,
            LEGACY_FAVORITES,
            LEGACY_SEARCHES,
        )
    }
}
