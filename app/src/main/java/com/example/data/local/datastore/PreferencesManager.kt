package com.example.data.local.datastore

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.domain.model.AiProviderType
import com.example.domain.model.AppLanguage
import com.example.domain.model.AppThemeMode
import com.example.domain.model.UserPreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.codexDataStore: DataStore<Preferences> by preferencesDataStore(name = "codex_preferences")

@Singleton
class PreferencesManager @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private object Keys {
        val SELECTED_PROVIDER = stringPreferencesKey("selected_provider")
        val SELECTED_MODEL = stringPreferencesKey("selected_model")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val LANGUAGE = stringPreferencesKey("language")
        val CODING_MODE_DEFAULT = booleanPreferencesKey("coding_mode_default")
        val WEB_SEARCH_DEFAULT = booleanPreferencesKey("web_search_default")
        val STREAM_RESPONSES = booleanPreferencesKey("stream_responses")
        val SHOW_TOKEN_USAGE = booleanPreferencesKey("show_token_usage")
        val TEMPERATURE = floatPreferencesKey("temperature")
        val BACKEND_PROXY_URL = stringPreferencesKey("backend_proxy_url")
        val CUSTOM_OPENAI_BASE_URL = stringPreferencesKey("custom_openai_base_url")
        val CUSTOM_OPENAI_MODEL_ID = stringPreferencesKey("custom_openai_model_id")
        val GEMINI_DISCOVERED_MODELS = stringPreferencesKey("gemini_discovered_models")
    }

    val preferencesFlow: Flow<UserPreferences> = context.codexDataStore.data.map { prefs ->
        val provider = prefs[Keys.SELECTED_PROVIDER]
            ?.let { runCatching { AiProviderType.valueOf(it) }.getOrNull() }
            ?: AiProviderType.GEMINI_BUILTIN

        val modelId = prefs[Keys.SELECTED_MODEL] ?: "gemini-2.5-flash"

        val themeMode = prefs[Keys.THEME_MODE]
            ?.let { runCatching { AppThemeMode.valueOf(it) }.getOrNull() }
            ?: AppThemeMode.SYSTEM

        val language = prefs[Keys.LANGUAGE]
            ?.let { code -> AppLanguage.entries.firstOrNull { it.code == code } }
            ?: AppLanguage.ENGLISH

        UserPreferences(
            selectedProvider = provider,
            selectedModelId = modelId,
            themeMode = themeMode,
            language = language,
            codingModeDefault = prefs[Keys.CODING_MODE_DEFAULT] ?: true,
            webSearchDefault = prefs[Keys.WEB_SEARCH_DEFAULT] ?: false,
            streamResponses = prefs[Keys.STREAM_RESPONSES] ?: true,
            showTokenUsage = prefs[Keys.SHOW_TOKEN_USAGE] ?: true,
            temperature = prefs[Keys.TEMPERATURE] ?: 0.25f,
            backendProxyUrl = prefs[Keys.BACKEND_PROXY_URL] ?: "",
            customOpenAiBaseUrl = prefs[Keys.CUSTOM_OPENAI_BASE_URL] ?: "",
            customOpenAiModelId = prefs[Keys.CUSTOM_OPENAI_MODEL_ID] ?: "",
            geminiDiscoveredModels = prefs[Keys.GEMINI_DISCOVERED_MODELS] ?: ""
        )
    }

    suspend fun setProviderAndModel(provider: AiProviderType, modelId: String) {
        context.codexDataStore.edit { prefs ->
            prefs[Keys.SELECTED_PROVIDER] = provider.name
            prefs[Keys.SELECTED_MODEL] = modelId
        }
    }

    suspend fun setThemeMode(mode: AppThemeMode) {
        context.codexDataStore.edit { prefs -> prefs[Keys.THEME_MODE] = mode.name }
    }

    suspend fun setLanguage(language: AppLanguage) {
        context.codexDataStore.edit { prefs -> prefs[Keys.LANGUAGE] = language.code }
    }

    suspend fun setCodingModeDefault(enabled: Boolean) {
        context.codexDataStore.edit { prefs -> prefs[Keys.CODING_MODE_DEFAULT] = enabled }
    }

    suspend fun setWebSearchDefault(enabled: Boolean) {
        context.codexDataStore.edit { prefs -> prefs[Keys.WEB_SEARCH_DEFAULT] = enabled }
    }

    suspend fun setStreamResponses(enabled: Boolean) {
        context.codexDataStore.edit { prefs -> prefs[Keys.STREAM_RESPONSES] = enabled }
    }

    suspend fun setShowTokenUsage(enabled: Boolean) {
        context.codexDataStore.edit { prefs -> prefs[Keys.SHOW_TOKEN_USAGE] = enabled }
    }

    suspend fun setTemperature(temperature: Float) {
        context.codexDataStore.edit { prefs -> prefs[Keys.TEMPERATURE] = temperature.coerceIn(0f, 1f) }
    }

    suspend fun setBackendProxyUrl(url: String) {
        context.codexDataStore.edit { prefs -> prefs[Keys.BACKEND_PROXY_URL] = url.trim() }
    }

    suspend fun setCustomOpenAiConfig(baseUrl: String, modelId: String) {
        context.codexDataStore.edit { prefs ->
            prefs[Keys.CUSTOM_OPENAI_BASE_URL] = baseUrl.trim()
            if (modelId.isNotBlank()) {
                prefs[Keys.CUSTOM_OPENAI_MODEL_ID] = modelId.trim()
            }
        }
    }

    suspend fun setGeminiDiscoveredModels(models: String) {
        context.codexDataStore.edit { prefs ->
            prefs[Keys.GEMINI_DISCOVERED_MODELS] = models.trim()
        }
    }
}
