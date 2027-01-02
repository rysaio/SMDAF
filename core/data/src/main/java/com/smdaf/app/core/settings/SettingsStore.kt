package com.smdaf.app.core.settings

import android.content.Context
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.smdaf.app.domain.PlayerAspectMode
import com.smdaf.app.domain.PlayerEngineType
import com.smdaf.app.domain.RifeModel
import com.smdaf.app.domain.SmdafSettings
import com.smdaf.app.domain.SponsorBlockSkipMode
import com.smdaf.app.domain.UpdateChannel
import com.smdaf.app.domain.VideoCodecPreference
import com.smdaf.app.domain.VideoTransitionStyle
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.settingsDataStore by preferencesDataStore(
    name = "smdaf_settings",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

class SettingsStore(private val context: Context, defaultRifeModel: RifeModel = RifeModel.V4_25_LITE) {
    val settings: Flow<SmdafSettings> = context.settingsDataStore.data.map { values ->
        SmdafSettings(
            aiEndpoint = values[AI_ENDPOINT].orEmpty(),
            aiModel = values[AI_MODEL].orEmpty(),
            appBrightness = values[APP_BRIGHTNESS]?.toFloatOrNull()
                ?.coerceIn(MIN_APP_BRIGHTNESS, MAX_APP_BRIGHTNESS)
                ?: DEFAULT_APP_BRIGHTNESS,
            autoCollapseBars = values[AUTO_COLLAPSE_BARS] ?: false,
            notificationsEnabled = values[NOTIFICATIONS] ?: true,
            backgroundPlayback = values[BACKGROUND_PLAYBACK] ?: false,
            backgroundKeepVideoStream = values[BACKGROUND_KEEP_VIDEO_STREAM] ?: false,
            autoPlayOnOpen = values[AUTO_PLAY_ON_OPEN] ?: true,
            autoPlayCollection = values[AUTO_PLAY_COLLECTION] ?: false,
            miniPlayerOnExit = values[MINI_PLAYER_ON_EXIT] ?: true,
            keepMiniPlayerOnNewVideo = values[KEEP_MINI_PLAYER_ON_NEW_VIDEO] ?: true,
            absoluteKeepMiniPlayer = values[ABSOLUTE_KEEP_MINI_PLAYER] ?: false,
            playerSingleLoop = values[PLAYER_SINGLE_LOOP] ?: false,
            playerListLoop = if (values[PLAYER_SINGLE_LOOP] == true) false else (values[PLAYER_LIST_LOOP] ?: false),
            playerAspectMode = parseAspectMode(values[PLAYER_ASPECT_MODE]),
            playerPlaybackSpeed = values[PLAYER_PLAYBACK_SPEED]?.toFloatOrNull()
                ?.coerceIn(MIN_PLAYBACK_SPEED, MAX_PLAYBACK_SPEED)
                ?: DEFAULT_PLAYBACK_SPEED,
            playerVolume = values[PLAYER_VOLUME]?.toFloatOrNull()?.coerceIn(0f, 1f) ?: 1f,
            volumeEqualizerEnabled = values[VOLUME_EQUALIZER_ENABLED] ?: true,
            videoCodecPreference = parseVideoCodecPreference(values[VIDEO_CODEC_PREFERENCE]),
            playerEngine = parsePlayerEngine(values[PLAYER_ENGINE]),
            frameInterpolationEnabled = values[FRAME_INTERPOLATION_ENABLED] ?: false,
            rifeEnabled = values[RIFE_ENABLED] ?: false,
            rifeModel = RifeModel.generationModels.firstOrNull { it.version == values[RIFE_MODEL] } ?: defaultRifeModel,
            showVideoFps = values[SHOW_VIDEO_FPS] ?: false,
            preferOfficialUposCdn = values[PREFER_OFFICIAL_UPOS_CDN] ?: false,
            enableWebPlayinfoFallback = values[ENABLE_WEB_PLAYINFO_FALLBACK] ?: false,
            discoverDualColumn = values[DISCOVER_DUAL_COLUMN] ?: false,
            discoverAmbientStrength = values[DISCOVER_AMBIENT_STRENGTH]?.toFloatOrNull()
                ?.coerceIn(MIN_DISCOVER_AMBIENT_STRENGTH, MAX_DISCOVER_AMBIENT_STRENGTH)
                ?: DEFAULT_DISCOVER_AMBIENT_STRENGTH,
            enableInAppRecommend = values[ENABLE_IN_APP_RECOMMEND] ?: true,
            sponsorBlockEnabled = values[SPONSOR_BLOCK_ENABLED] ?: false,
            sponsorBlockSkipMode = parseSponsorBlockSkipMode(values[SPONSOR_BLOCK_SKIP_MODE]),
            videoTransitionStyle = parseVideoTransitionStyle(values[VIDEO_TRANSITION_STYLE]),
            animatedDescriptionExpand = values[ANIMATED_DESCRIPTION_EXPAND] ?: false,
            commentsEnabled = values[COMMENTS_ENABLED] ?: true,
            detailedLoggingEnabled = values[DETAILED_LOGGING_ENABLED] ?: false,
            updateChannel = parseUpdateChannel(values[UPDATE_CHANNEL]),
        )
    }

    suspend fun saveAi(endpoint: String, model: String) {
        context.settingsDataStore.edit {
            it[AI_ENDPOINT] = endpoint.trim()
            it[AI_MODEL] = model.trim()
        }
    }

    suspend fun setAppBrightness(brightness: Float) {
        context.settingsDataStore.edit {
            it[APP_BRIGHTNESS] = brightness.coerceIn(MIN_APP_BRIGHTNESS, MAX_APP_BRIGHTNESS).toString()
        }
    }

    suspend fun setAutoCollapseBars(enabled: Boolean) {
        context.settingsDataStore.edit {
            it[AUTO_COLLAPSE_BARS] = enabled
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

    suspend fun setBackgroundKeepVideoStream(enabled: Boolean) {
        context.settingsDataStore.edit {
            it[BACKGROUND_KEEP_VIDEO_STREAM] = enabled
        }
    }

    suspend fun setAutoPlayOnOpen(enabled: Boolean) {
        context.settingsDataStore.edit {
            it[AUTO_PLAY_ON_OPEN] = enabled
        }
    }

    suspend fun setAutoPlayCollection(enabled: Boolean) {
        context.settingsDataStore.edit { it[AUTO_PLAY_COLLECTION] = enabled }
    }

    suspend fun setMiniPlayerMode(mode: com.smdaf.app.domain.MiniPlayerMode) {
        context.settingsDataStore.edit {
            it[MINI_PLAYER_ON_EXIT] = mode != com.smdaf.app.domain.MiniPlayerMode.OFF
            it[KEEP_MINI_PLAYER_ON_NEW_VIDEO] = mode == com.smdaf.app.domain.MiniPlayerMode.PERSISTENT ||
                mode == com.smdaf.app.domain.MiniPlayerMode.ABSOLUTE
            it[ABSOLUTE_KEEP_MINI_PLAYER] = mode == com.smdaf.app.domain.MiniPlayerMode.ABSOLUTE
        }
    }

    suspend fun setMiniPlayerOnExit(enabled: Boolean) {
        context.settingsDataStore.edit {
            it[MINI_PLAYER_ON_EXIT] = enabled
        }
    }

    suspend fun setKeepMiniPlayerOnNewVideo(enabled: Boolean) {
        context.settingsDataStore.edit {
            it[KEEP_MINI_PLAYER_ON_NEW_VIDEO] = enabled
        }
    }

    suspend fun setAbsoluteKeepMiniPlayer(enabled: Boolean) {
        context.settingsDataStore.edit {
            it[ABSOLUTE_KEEP_MINI_PLAYER] = enabled
        }
    }

    suspend fun setPlayerSingleLoop(enabled: Boolean) {
        context.settingsDataStore.edit {
            it[PLAYER_SINGLE_LOOP] = enabled
            if (enabled) it[PLAYER_LIST_LOOP] = false
        }
    }

    suspend fun setPlayerListLoop(enabled: Boolean) {
        context.settingsDataStore.edit {
            it[PLAYER_LIST_LOOP] = enabled
            if (enabled) it[PLAYER_SINGLE_LOOP] = false
        }
    }

    suspend fun setPlayerAspectMode(mode: PlayerAspectMode) {
        context.settingsDataStore.edit {
            it[PLAYER_ASPECT_MODE] = mode.name
        }
    }

    suspend fun setPlayerPlaybackSpeed(speed: Float) {
        context.settingsDataStore.edit {
            it[PLAYER_PLAYBACK_SPEED] = speed.coerceIn(MIN_PLAYBACK_SPEED, MAX_PLAYBACK_SPEED).toString()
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

    suspend fun setVideoCodecPreference(preference: VideoCodecPreference) {
        context.settingsDataStore.edit {
            it[VIDEO_CODEC_PREFERENCE] = preference.name
        }
    }

    suspend fun setPlayerEngine(engine: PlayerEngineType) {
        context.settingsDataStore.edit {
            it[PLAYER_ENGINE] = engine.name
        }
    }

    suspend fun setFrameInterpolationEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { it[FRAME_INTERPOLATION_ENABLED] = enabled }
    }

    suspend fun setRifeEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { it[RIFE_ENABLED] = enabled }
    }

    suspend fun setRifeModel(model: RifeModel) {
        context.settingsDataStore.edit { it[RIFE_MODEL] = model.version }
    }

    suspend fun setShowVideoFps(enabled: Boolean) {
        context.settingsDataStore.edit { it[SHOW_VIDEO_FPS] = enabled }
    }

    suspend fun setPreferOfficialUposCdn(enabled: Boolean) {
        context.settingsDataStore.edit {
            it[PREFER_OFFICIAL_UPOS_CDN] = enabled
        }
    }

    suspend fun setEnableWebPlayinfoFallback(enabled: Boolean) {
        context.settingsDataStore.edit {
            it[ENABLE_WEB_PLAYINFO_FALLBACK] = enabled
        }
    }

    suspend fun setDiscoverDualColumn(enabled: Boolean) {
        context.settingsDataStore.edit { it[DISCOVER_DUAL_COLUMN] = enabled }
    }

    suspend fun setDiscoverAmbientStrength(strength: Float) {
        context.settingsDataStore.edit {
            it[DISCOVER_AMBIENT_STRENGTH] =
                strength.coerceIn(MIN_DISCOVER_AMBIENT_STRENGTH, MAX_DISCOVER_AMBIENT_STRENGTH).toString()
        }
    }

    suspend fun setEnableInAppRecommend(enabled: Boolean) {
        context.settingsDataStore.edit { it[ENABLE_IN_APP_RECOMMEND] = enabled }
    }

    suspend fun setSponsorBlockEnabled(enabled: Boolean) {
        context.settingsDataStore.edit {
            it[SPONSOR_BLOCK_ENABLED] = enabled
        }
    }

    suspend fun setSponsorBlockSkipMode(mode: SponsorBlockSkipMode) {
        context.settingsDataStore.edit {
            it[SPONSOR_BLOCK_SKIP_MODE] = mode.name
        }
    }

    suspend fun setVideoTransitionStyle(style: VideoTransitionStyle) {
        context.settingsDataStore.edit {
            it[VIDEO_TRANSITION_STYLE] = style.name
        }
    }

    suspend fun setAnimatedDescriptionExpand(enabled: Boolean) {
        context.settingsDataStore.edit {
            it[ANIMATED_DESCRIPTION_EXPAND] = enabled
        }
    }

    suspend fun setCommentsEnabled(enabled: Boolean) {
        context.settingsDataStore.edit {
            it[COMMENTS_ENABLED] = enabled
        }
    }

    suspend fun setDetailedLoggingEnabled(enabled: Boolean) {
        context.settingsDataStore.edit {
            it[DETAILED_LOGGING_ENABLED] = enabled
        }
    }

    suspend fun setUpdateChannel(channel: UpdateChannel) {
        context.settingsDataStore.edit {
            it[UPDATE_CHANNEL] = channel.name
        }
    }

    private fun parseUpdateChannel(raw: String?): UpdateChannel =
        UpdateChannel.entries.firstOrNull { it.name == raw } ?: UpdateChannel.BETA

    private fun parseVideoTransitionStyle(raw: String?): VideoTransitionStyle =
        VideoTransitionStyle.entries.firstOrNull { it.name == raw } ?: VideoTransitionStyle.DEFAULT

    private fun parseSponsorBlockSkipMode(raw: String?): SponsorBlockSkipMode =
        SponsorBlockSkipMode.entries.firstOrNull { it.name == raw } ?: SponsorBlockSkipMode.AUTO

    private fun parseAspectMode(raw: String?): PlayerAspectMode =
        PlayerAspectMode.entries.firstOrNull { it.name == raw } ?: PlayerAspectMode.FIT

    private fun parseVideoCodecPreference(raw: String?): VideoCodecPreference =
        VideoCodecPreference.entries.firstOrNull { it.name == raw } ?: VideoCodecPreference.AUTO

    private fun parsePlayerEngine(raw: String?): PlayerEngineType =
        PlayerEngineType.entries.firstOrNull { it.name == raw } ?: PlayerEngineType.MEDIA3

    companion object {
        const val MIN_APP_BRIGHTNESS = 0.30f
        const val MAX_APP_BRIGHTNESS = 1.00f
        const val DEFAULT_APP_BRIGHTNESS = 1.00f
        const val MIN_DISCOVER_AMBIENT_STRENGTH = 0.00f
        const val MAX_DISCOVER_AMBIENT_STRENGTH = 1.50f
        const val DEFAULT_DISCOVER_AMBIENT_STRENGTH = 1.00f
        const val MIN_PLAYBACK_SPEED = 0.25f
        const val MAX_PLAYBACK_SPEED = 3.00f
        const val DEFAULT_PLAYBACK_SPEED = 1.00f

        private val AI_ENDPOINT = stringPreferencesKey("ai_endpoint")
        private val AI_MODEL = stringPreferencesKey("ai_model")
        private val APP_BRIGHTNESS = stringPreferencesKey("app_brightness")
        private val AUTO_COLLAPSE_BARS = booleanPreferencesKey("auto_collapse_bars")
        private val NOTIFICATIONS = booleanPreferencesKey("notifications_enabled")
        private val BACKGROUND_PLAYBACK = booleanPreferencesKey("background_playback")
        private val BACKGROUND_KEEP_VIDEO_STREAM = booleanPreferencesKey("background_keep_video_stream")
        private val AUTO_PLAY_ON_OPEN = booleanPreferencesKey("auto_play_on_open")
        private val AUTO_PLAY_COLLECTION = booleanPreferencesKey("auto_play_collection")
        private val MINI_PLAYER_ON_EXIT = booleanPreferencesKey("mini_player_on_exit")
        private val KEEP_MINI_PLAYER_ON_NEW_VIDEO = booleanPreferencesKey("keep_mini_player_on_new_video")
        private val ABSOLUTE_KEEP_MINI_PLAYER = booleanPreferencesKey("absolute_keep_mini_player")
        private val PLAYER_SINGLE_LOOP = booleanPreferencesKey("player_single_loop")
        private val PLAYER_LIST_LOOP = booleanPreferencesKey("player_list_loop")
        private val PLAYER_ASPECT_MODE = stringPreferencesKey("player_aspect_mode")
        private val PLAYER_PLAYBACK_SPEED = stringPreferencesKey("player_playback_speed")
        private val PLAYER_VOLUME = stringPreferencesKey("player_volume")
        private val VOLUME_EQUALIZER_ENABLED = booleanPreferencesKey("volume_equalizer_enabled")
        private val VIDEO_CODEC_PREFERENCE = stringPreferencesKey("video_codec_preference")
        private val PLAYER_ENGINE = stringPreferencesKey("player_engine")
        private val FRAME_INTERPOLATION_ENABLED = booleanPreferencesKey("frame_interpolation_enabled")
        private val RIFE_ENABLED = booleanPreferencesKey("rife_enabled")
        private val RIFE_MODEL = stringPreferencesKey("rife_model")
        private val SHOW_VIDEO_FPS = booleanPreferencesKey("show_video_fps")
        private val PREFER_OFFICIAL_UPOS_CDN = booleanPreferencesKey("prefer_official_upos_cdn")
        private val ENABLE_WEB_PLAYINFO_FALLBACK = booleanPreferencesKey("enable_web_playinfo_fallback")
        private val DISCOVER_DUAL_COLUMN = booleanPreferencesKey("discover_dual_column")
        private val DISCOVER_AMBIENT_STRENGTH = stringPreferencesKey("discover_ambient_strength")
        private val ENABLE_IN_APP_RECOMMEND = booleanPreferencesKey("enable_in_app_recommend")
        private val SPONSOR_BLOCK_ENABLED = booleanPreferencesKey("sponsor_block_enabled")
        private val SPONSOR_BLOCK_SKIP_MODE = stringPreferencesKey("sponsor_block_skip_mode")
        private val VIDEO_TRANSITION_STYLE = stringPreferencesKey("video_transition_style")
        private val ANIMATED_DESCRIPTION_EXPAND = booleanPreferencesKey("animated_description_expand")
        private val COMMENTS_ENABLED = booleanPreferencesKey("comments_enabled")
        private val DETAILED_LOGGING_ENABLED = booleanPreferencesKey("detailed_logging_enabled")
        private val UPDATE_CHANNEL = stringPreferencesKey("update_channel")
    }
}

