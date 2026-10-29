package com.smdaf.app.core.settings

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.smdaf.app.domain.SmdafSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.settingsDataStore by preferencesDataStore(name = "smdaf_settings")

class SettingsStore(private val context: Context) {
    val settings: Flow<SmdafSettings> = context.settingsDataStore.data.map { values ->
        SmdafSettings(
            aiEndpoint = values[AI_ENDPOINT].orEmpty(),
            aiModel = values[AI_MODEL].orEmpty(),
        )
    }

    suspend fun saveAi(endpoint: String, model: String) {
        context.settingsDataStore.edit {
            it[AI_ENDPOINT] = endpoint.trim()
            it[AI_MODEL] = model.trim()
        }
    }

    companion object {
        private val AI_ENDPOINT = stringPreferencesKey("ai_endpoint")
        private val AI_MODEL = stringPreferencesKey("ai_model")
    }
}

