package com.smdaf.app.data.recommend

import android.content.Context
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.smdaf.app.domain.TopicBoostRule
import com.smdaf.app.domain.UserPreferenceConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json

private val Context.recommendPrefsDataStore by preferencesDataStore(
    name = "smdaf_recommend_prefs",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

/** 推荐偏好、喜好主播与测试种子配置持久化仓库。 */
class PreferenceProfileStore(
    private val context: Context,
    private val json: Json = DefaultJson,
) {

    val config: Flow<UserPreferenceConfig> = context.recommendPrefsDataStore.data.map { prefs ->
        val raw = prefs[CONFIG_V1] ?: return@map UserPreferenceConfig()
        runCatching { json.decodeFromString<UserPreferenceConfig>(raw) }
            .getOrDefault(UserPreferenceConfig())
    }

    suspend fun addSeedBvids(bvids: List<String>) {
        val cleaned = bvids.map { it.trim() }.filter { it.isNotBlank() }
        if (cleaned.isEmpty()) return
        updateConfig { current ->
            val merged = (cleaned + current.seedBvids).distinct().take(MAX_SEEDS)
            current.copy(seedBvids = merged)
        }
    }

    suspend fun removeSeedBvid(bvid: String) {
        updateConfig { current ->
            current.copy(seedBvids = current.seedBvids.filterNot { it == bvid })
        }
    }

    suspend fun clearSeedBvids() {
        updateConfig { current -> current.copy(seedBvids = emptyList()) }
    }

    suspend fun toggleFavoriteCreator(mid: Long, name: String) {
        if (mid <= 0L) return
        updateConfig { current ->
            if (mid in current.favoriteCreatorMids) {
                current.copy(
                    favoriteCreatorMids = current.favoriteCreatorMids.filterNot { it == mid },
                    favoriteCreatorNames = current.favoriteCreatorNames - mid,
                )
            } else {
                val updatedNames = if (name.isNotBlank()) {
                    current.favoriteCreatorNames + (mid to name.trim())
                } else {
                    current.favoriteCreatorNames
                }
                current.copy(
                    favoriteCreatorMids = (listOf(mid) + current.favoriteCreatorMids).distinct().take(MAX_FAVORITE_CREATORS),
                    favoriteCreatorNames = updatedNames,
                )
            }
        }
    }

    suspend fun updateRatios(
        preferredCreatorRatio: Float,
        officialAccountRatio: Float,
    ) {
        val safePref = preferredCreatorRatio.coerceIn(0f, 0.8f)
        val safeOfficial = officialAccountRatio.coerceIn(0f, 0.8f - safePref)
        updateConfig { current ->
            current.copy(
                preferredCreatorRatio = safePref,
                officialAccountRatio = safeOfficial,
            )
        }
    }

    suspend fun setFilterShortsAndClips(
        enabled: Boolean,
        minDurationSeconds: Int = 120,
    ) {
        updateConfig { current ->
            current.copy(
                filterShortsAndClips = enabled,
                minDurationSeconds = minDurationSeconds.coerceIn(30, 600),
            )
        }
    }

    suspend fun toggleTopicRule(ruleId: String) {
        updateConfig { current ->
            current.copy(
                topicRules = current.topicRules.map { rule ->
                    if (rule.id == ruleId) rule.copy(enabled = !rule.enabled) else rule
                },
            )
        }
    }

    suspend fun upsertTopicRule(rule: TopicBoostRule) {
        updateConfig { current ->
            val exists = current.topicRules.any { it.id == rule.id }
            val updated = if (exists) {
                current.topicRules.map { if (it.id == rule.id) rule else it }
            } else {
                current.topicRules + rule
            }
            current.copy(topicRules = updated)
        }
    }

    private suspend fun updateConfig(transform: (UserPreferenceConfig) -> UserPreferenceConfig) {
        context.recommendPrefsDataStore.edit { prefs ->
            val current = prefs[CONFIG_V1]?.let { raw ->
                runCatching { json.decodeFromString<UserPreferenceConfig>(raw) }.getOrNull()
            } ?: UserPreferenceConfig()
            val updated = transform(current)
            prefs[CONFIG_V1] = json.encodeToString(updated)
        }
    }

    private companion object {
        const val MAX_SEEDS = 12
        const val MAX_FAVORITE_CREATORS = 30
        val CONFIG_V1 = stringPreferencesKey("recommend_config_v1")
        val DefaultJson = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
    }
}
