package com.smdaf.app.core.settings

import android.content.Context
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.smdaf.app.domain.PlayerAspectMode
import com.smdaf.app.domain.SmdafSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.settingsDataStore by preferencesDataStore(
    name = "smdaf_settings",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

class SettingsStore(private val context: Context) {
    val settings: Flow<SmdafSettings> = context.settingsDataStore.data.map { values ->
        SmdafSettings(
            aiEndpoint = values[AI_ENDPOINT].orEmpty(),
            aiModel = values[AI_MODEL].orEmpty(),
            fontScale = values[FONT_SCALE]?.toFloatOrNull()?.coerceIn(MIN_FONT_SCALE, MAX_FONT_SCALE) ?: 1f,
            notificationsEnabled = values[NOTIFICATIONS] ?: true,
            backgroundPlayback = values[BACKGROUND_PLAYBACK] ?: false,
            autoPlayOnOpen = values[AUTO_PLAY_ON_OPEN] ?: false,
            miniPlayerOnExit = values[MINI_PLAYER_ON_EXIT] ?: false,
            playerSingleLoop = values[PLAYER_SINGLE_LOOP] ?: false,
            autoPlayPlaylistSwitch = values[AUTO_PLAY_PLAYLIST_SWITCH] ?: true,
            playerAspectMode = parseAspectMode(values[PLAYER_ASPECT_MODE]),
            playerVolume = values[PLAYER_VOLUME]?.toFloatOrNull()?.coerceIn(0f, 1f) ?: 1f,
            volumeEqualizerEnabled = values[VOLUME_EQUALIZER_ENABLED] ?: false,
        )
    }

    suspend fun saveAi(endpoint: String, model: String) {
        context.settingsDataStore.edit {
            it[AI_ENDPOINT] = endpoint.trim()
            it[AI_MODEL] = model.trim()
        }
    }

    suspend fun saveAppearance(fontScale: Float, notificationsEnabled: Boolean, backgroundPlayback: Boolean) {
        context.settingsDataStore.edit {
            it[FONT_SCALE] = fontScale.coerceIn(MIN_FONT_SCALE, MAX_FONT_SCALE).toString()
            it[NOTIFICATIONS] = notificationsEnabled
            it[BACKGROUND_PLAYBACK] = backgroundPlayback
        }
    }

    suspend fun setFontScale(fontScale: Float) {
        context.settingsDataStore.edit {
            it[FONT_SCALE] = fontScale.coerceIn(MIN_FONT_SCALE, MAX_FONT_SCALE).toString()
        }
    }

    suspend fun setNotificationsEnabled(enabled: Boolean) {
        context.settingsDataStore.edit {
            it[NOTIFICATIONS] = enabled
        }
    }

    suspend fun setBackgroundPlayback(enabled: Boolean) {
        context.settingsDataStore.edit {
            it[BACKGROUND_PLAYBACK] = enabled
        }
    }

    suspend fun setAutoPlayOnOpen(enabled: Boolean) {
        context.settingsDataStore.edit {
            it[AUTO_PLAY_ON_OPEN] = enabled
        }
    }

    suspend fun setMiniPlayerOnExit(enabled: Boolean) {
        context.settingsDataStore.edit {
            it[MINI_PLAYER_ON_EXIT] = enabled
        }
    }

    suspend fun setPlayerSingleLoop(enabled: Boolean) {
        context.settingsDataStore.edit {
            it[PLAYER_SINGLE_LOOP] = enabled
        }
    }

    suspend fun setAutoPlayPlaylistSwitch(enabled: Boolean) {
        context.settingsDataStore.edit {
            it[AUTO_PLAY_PLAYLIST_SWITCH] = enabled
        }
    }

    suspend fun setPlayerAspectMode(mode: PlayerAspectMode) {
        context.settingsDataStore.edit {
            it[PLAYER_ASPECT_MODE] = mode.name
        }
    }

    suspend fun setPlayerVolume(volume: Float) {
        context.settingsDataStore.edit {
            it[PLAYER_VOLUME] = volume.coerceIn(0f, 1f).toString()
        }
    }

    suspend fun setVolumeEqualizerEnabled(enabled: Boolean) {
        context.settingsDataStore.edit {
            it[VOLUME_EQUALIZER_ENABLED] = enabled
        }
    }

    private fun parseAspectMode(raw: String?): PlayerAspectMode =
        PlayerAspectMode.entries.firstOrNull { it.name == raw } ?: PlayerAspectMode.FIT

    companion object {
        const val MIN_FONT_SCALE = 0.85f
        const val MAX_FONT_SCALE = 1.30f

        private val AI_ENDPOINT = stringPreferencesKey("ai_endpoint")
        private val AI_MODEL = stringPreferencesKey("ai_model")
        private val FONT_SCALE = stringPreferencesKey("font_scale")
        private val NOTIFICATIONS = booleanPreferencesKey("notifications_enabled")
        private val BACKGROUND_PLAYBACK = booleanPreferencesKey("background_playback")
        private val AUTO_PLAY_ON_OPEN = booleanPreferencesKey("auto_play_on_open")
        private val MINI_PLAYER_ON_EXIT = booleanPreferencesKey("mini_player_on_exit")
        private val PLAYER_SINGLE_LOOP = booleanPreferencesKey("player_single_loop")
        private val AUTO_PLAY_PLAYLIST_SWITCH = booleanPreferencesKey("auto_play_playlist_switch")
        private val PLAYER_ASPECT_MODE = stringPreferencesKey("player_aspect_mode")
        private val PLAYER_VOLUME = stringPreferencesKey("player_volume")
        private val VOLUME_EQUALIZER_ENABLED = booleanPreferencesKey("volume_equalizer_enabled")
    }
}

