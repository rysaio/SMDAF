package com.smdaf.app.core.settings

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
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
            agentEnabled = values[AGENT_ENABLED] ?: false,
            agentPort = values[AGENT_PORT] ?: DEFAULT_AGENT_PORT,
        )
    }

    suspend fun saveAi(endpoint: String, model: String) {
        context.settingsDataStore.edit {
            it[AI_ENDPOINT] = endpoint.trim()
            it[AI_MODEL] = model.trim()
        }
    }

    suspend fun setAgentEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { it[AGENT_ENABLED] = enabled }
    }

    suspend fun setAgentPort(port: Int) {
        context.settingsDataStore.edit { it[AGENT_PORT] = port }
    }

    companion object {
        const val DEFAULT_AGENT_PORT = 8747
        private val AI_ENDPOINT = stringPreferencesKey("ai_endpoint")
        private val AI_MODEL = stringPreferencesKey("ai_model")
        private val AGENT_ENABLED = booleanPreferencesKey("agent_enabled")
        private val AGENT_PORT = intPreferencesKey("agent_port")
    }
}

