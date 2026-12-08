package com.example.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.domain.model.AiProviderType
import com.example.domain.model.AppLanguage
import com.example.domain.model.AppThemeMode
import com.example.domain.model.ModelCatalog
import com.example.domain.model.ProviderKeyStatus
import com.example.domain.model.UsageStats
import com.example.domain.model.UserPreferences
import com.example.domain.repository.ChatRepository
import com.example.domain.repository.SettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class SettingsUiState(
    val preferences: UserPreferences = UserPreferences(),
    val keyStatus: ProviderKeyStatus = ProviderKeyStatus(),
    val usageStats: UsageStats = UsageStats()
)

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settingsRepository: SettingsRepository,
    private val chatRepository: ChatRepository
) : ViewModel() {

    private val _events = MutableSharedFlow<String>()
    val events = _events.asSharedFlow()

    val uiState: StateFlow<SettingsUiState> = combine(
        settingsRepository.preferences,
        settingsRepository.keyStatus,
        settingsRepository.usageStats
    ) { prefs, keys, stats ->
        SettingsUiState(
            preferences = prefs,
            keyStatus = keys,
            usageStats = stats
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), SettingsUiState())

    fun selectProvider(provider: AiProviderType) {
        viewModelScope.launch {
            val prefs = settingsRepository.preferences.first()
            val defaultModel = when (provider) {
                AiProviderType.CUSTOM_OPENAI -> {
                    parseModelEntries(prefs.customOpenAiModelId)
                        .firstOrNull()
                        .orEmpty()
                }
                AiProviderType.GEMINI_BUILTIN -> {
                    ModelCatalog.geminiModelsForPreferences(prefs).first().id
                }
                else -> ModelCatalog.modelsForProvider(provider).first().id
            }
            settingsRepository.setProviderAndModel(provider, defaultModel)
        }
    }

    fun selectModel(provider: AiProviderType, modelId: String) {
        viewModelScope.launch {
            settingsRepository.setProviderAndModel(provider, modelId)
        }
    }

    fun setThemeMode(mode: AppThemeMode) {
        viewModelScope.launch { settingsRepository.setThemeMode(mode) }
    }

    fun setLanguage(language: AppLanguage) {
        viewModelScope.launch { settingsRepository.setLanguage(language) }
    }

    fun setCodingModeDefault(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setCodingModeDefault(enabled) }
    }

    fun setWebSearchDefault(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setWebSearchDefault(enabled) }
    }

    fun setStreamResponses(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setStreamResponses(enabled) }
    }

    fun setShowTokenUsage(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setShowTokenUsage(enabled) }
    }

    fun setTemperature(value: Float) {
        viewModelScope.launch { settingsRepository.setTemperature(value) }
    }

    fun saveBackendProxyUrl(url: String) {
        viewModelScope.launch {
            val trimmed = url.trim()
            if (trimmed.isNotEmpty() && !trimmed.startsWith("https://") && !trimmed.startsWith("http://")) {
                _events.emit("Proxy URL must start with https:// or http://")
                return@launch
            }
            val prevKeys = settingsRepository.keyStatus.first()
            settingsRepository.setBackendProxyUrl(trimmed)
            val prefs = settingsRepository.preferences.first()
            if (trimmed.isNotEmpty() && prefs.selectedProvider == AiProviderType.GEMINI_BUILTIN && !prevKeys.geminiConfigured) {
                val proxyModel = ModelCatalog.modelsForProvider(AiProviderType.BACKEND_PROXY).first().id
                settingsRepository.setProviderAndModel(AiProviderType.BACKEND_PROXY, proxyModel)
            } else if (trimmed.isEmpty() && prefs.selectedProvider == AiProviderType.BACKEND_PROXY) {
                val updatedPrefs = settingsRepository.preferences.first()
                val keys = settingsRepository.keyStatus.first()
                val next = ModelCatalog.configuredModels(updatedPrefs, keys).firstOrNull()
                if (next != null) {
                    settingsRepository.setProviderAndModel(next.provider, next.id)
                } else {
                    settingsRepository.setProviderAndModel(AiProviderType.GEMINI_BUILTIN, "gemini-2.5-flash")
                }
            }
            _events.emit("Backend Proxy URL saved.")
        }
    }

    fun saveCustomOpenAiConfig(baseUrl: String, modelId: String) {
        viewModelScope.launch {
            val trimmedUrl = baseUrl.trim()
            if (trimmedUrl.isEmpty() || (!trimmedUrl.startsWith("https://") && !trimmedUrl.startsWith("http://"))) {
                _events.emit("Base URL must start with https:// or http://")
                return@launch
            }
            val entries = parseModelEntries(modelId)
            if (entries.isEmpty()) {
                _events.emit("Enter at least one model or combo name (e.g. aragon, combo-gratis)")
                return@launch
            }
            val normalizedModels = entries.joinToString(", ")
            val primaryModel = entries.first()
            settingsRepository.setCustomOpenAiConfig(trimmedUrl, normalizedModels)
            settingsRepository.setProviderAndModel(AiProviderType.CUSTOM_OPENAI, primaryModel)
            _events.emit("Custom LLM Router saved and activated ($primaryModel).")
        }
    }

    fun saveApiKey(provider: AiProviderType, key: String) {
        viewModelScope.launch {
            val prevPrefs = settingsRepository.preferences.first()
            val prevKeys = settingsRepository.keyStatus.first()
            val noActiveConfiguredBefore = ModelCatalog.configuredModels(prevPrefs, prevKeys).isEmpty()

            settingsRepository.saveApiKey(provider, key)

            if (provider == AiProviderType.GEMINI_BUILTIN) {
                val discovered = settingsRepository.refreshGeminiModels()
                val preferredModel = discovered.firstOrNull { it == "gemini-2.5-flash" }
                    ?: discovered.firstOrNull()
                    ?: ModelCatalog.modelsForProvider(AiProviderType.GEMINI_BUILTIN).first().id
                if (noActiveConfiguredBefore || prevPrefs.selectedProvider == AiProviderType.GEMINI_BUILTIN) {
                    settingsRepository.setProviderAndModel(AiProviderType.GEMINI_BUILTIN, preferredModel)
                }
                val msg = if (discovered.isNotEmpty()) {
                    "Google Gemini API key saved (${discovered.size} models loaded)."
                } else {
                    "Google Gemini API key encrypted and saved."
                }
                _events.emit(msg)
                return@launch
            }

            if (provider == AiProviderType.CUSTOM_OPENAI) {
                val customModels = parseModelEntries(prevPrefs.customOpenAiModelId)
                if (prevPrefs.customOpenAiBaseUrl.isNotBlank() &&
                    customModels.isNotEmpty() &&
                    noActiveConfiguredBefore
                ) {
                    settingsRepository.setProviderAndModel(AiProviderType.CUSTOM_OPENAI, customModels.first())
                }
            } else if (
                provider in listOf(AiProviderType.ANTHROPIC, AiProviderType.OPENAI, AiProviderType.OPENROUTER) &&
                noActiveConfiguredBefore
            ) {
                val firstModel = ModelCatalog.modelsForProvider(provider).first().id
                settingsRepository.setProviderAndModel(provider, firstModel)
            }
            _events.emit("${provider.displayName} credential encrypted and saved.")
        }
    }

    fun clearApiKey(provider: AiProviderType) {
        viewModelScope.launch {
            settingsRepository.clearApiKey(provider)
            val prefs = settingsRepository.preferences.first()
            val keys = settingsRepository.keyStatus.first()
            if (prefs.selectedProvider == provider) {
                val next = ModelCatalog.configuredModels(prefs, keys).firstOrNull()
                if (next != null) {
                    settingsRepository.setProviderAndModel(next.provider, next.id)
                } else {
                    settingsRepository.setProviderAndModel(AiProviderType.GEMINI_BUILTIN, "gemini-2.5-flash")
                }
            }
            _events.emit("${provider.displayName} credential cleared.")
        }
    }

    private fun parseModelEntries(raw: String): List<String> = raw
        .split(',', '\n')
        .map { it.trim() }
        .filter { it.isNotBlank() }
        .distinct()

    fun clearConversationHistory() {
        viewModelScope.launch {
            chatRepository.clearAllConversations()
            _events.emit("All conversations cleared.")
        }
    }

    fun resetUsageStats() {
        viewModelScope.launch {
            settingsRepository.resetUsageStats()
            _events.emit("Usage statistics reset.")
        }
    }
}
