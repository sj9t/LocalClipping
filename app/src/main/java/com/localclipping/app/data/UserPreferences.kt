package com.localclipping.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "local_clipping_prefs")

enum class ThemePreference(val label: String) {
    SYSTEM("System"),
    DARK("Dark"),
    LIGHT("Light")
}

class UserPreferences(private val context: Context) {
    companion object {
        private val KEY_ACTIVE_SPEECH_MODEL = stringPreferencesKey("active_speech_model")
        private val KEY_THEME = stringPreferencesKey("theme_preference")
        private val KEY_DEFAULT_ASPECT = stringPreferencesKey("default_aspect_mode")
        private val KEY_DEFAULT_RESOLUTION = stringPreferencesKey("default_resolution")
        private val KEY_DEFAULT_COMPRESSION = stringPreferencesKey("default_compression")
        private val KEY_REMOVE_SILENCE = booleanPreferencesKey("default_remove_silence")
        private val KEY_AUTO_CAPTIONS = booleanPreferencesKey("default_auto_captions")
    }

    val activeSpeechModelFlow: Flow<String> = context.dataStore.data.map {
        it[KEY_ACTIVE_SPEECH_MODEL] ?: "vosk_en_us"
    }

    val themeFlow: Flow<ThemePreference> = context.dataStore.data.map { prefs ->
        prefs[KEY_THEME]?.let { name ->
            runCatching { ThemePreference.valueOf(name) }.getOrNull()
        } ?: ThemePreference.SYSTEM
    }

    val defaultAspectFlow: Flow<AspectRatioMode> = context.dataStore.data.map { prefs ->
        prefs[KEY_DEFAULT_ASPECT]?.let { name ->
            runCatching { AspectRatioMode.valueOf(name) }.getOrNull()
        } ?: AspectRatioMode.VERTICAL_9_16_BLUR
    }

    val defaultResolutionFlow: Flow<ExportResolution> = context.dataStore.data.map { prefs ->
        prefs[KEY_DEFAULT_RESOLUTION]?.let { name ->
            runCatching { ExportResolution.valueOf(name) }.getOrNull()
        } ?: ExportResolution.FHD_1080P
    }

    val defaultCompressionFlow: Flow<CompressionPreset> = context.dataStore.data.map { prefs ->
        prefs[KEY_DEFAULT_COMPRESSION]?.let { name ->
            runCatching { CompressionPreset.valueOf(name) }.getOrNull()
        } ?: CompressionPreset.BALANCED
    }

    val removeSilenceDefaultFlow: Flow<Boolean> = context.dataStore.data.map {
        it[KEY_REMOVE_SILENCE] ?: false
    }

    val autoCaptionsDefaultFlow: Flow<Boolean> = context.dataStore.data.map {
        it[KEY_AUTO_CAPTIONS] ?: true
    }

    suspend fun setActiveSpeechModel(modelId: String) {
        context.dataStore.edit { it[KEY_ACTIVE_SPEECH_MODEL] = modelId }
    }

    suspend fun setTheme(theme: ThemePreference) {
        context.dataStore.edit { it[KEY_THEME] = theme.name }
    }

    suspend fun setDefaultAspect(mode: AspectRatioMode) {
        context.dataStore.edit { it[KEY_DEFAULT_ASPECT] = mode.name }
    }

    suspend fun setDefaultResolution(res: ExportResolution) {
        context.dataStore.edit { it[KEY_DEFAULT_RESOLUTION] = res.name }
    }

    suspend fun setDefaultCompression(preset: CompressionPreset) {
        context.dataStore.edit { it[KEY_DEFAULT_COMPRESSION] = preset.name }
    }

    suspend fun setRemoveSilenceDefault(enabled: Boolean) {
        context.dataStore.edit { it[KEY_REMOVE_SILENCE] = enabled }
    }

    suspend fun setAutoCaptionsDefault(enabled: Boolean) {
        context.dataStore.edit { it[KEY_AUTO_CAPTIONS] = enabled }
    }
}
