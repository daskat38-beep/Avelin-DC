package com.example.data.repository

import com.example.data.ai.GeminiApiProvider
import com.example.data.local.datastore.PreferencesManager
import com.example.data.local.db.ConversationDao
import com.example.data.local.db.ProjectDao
import com.example.data.local.db.UsageDao
import com.example.data.local.security.EncryptedKeyVault
import com.example.domain.model.AiProviderType
import com.example.domain.model.AppLanguage
import com.example.domain.model.AppThemeMode
import com.example.domain.model.ProviderKeyStatus
import com.example.domain.model.UsageStats
import com.example.domain.model.UserPreferences
import com.example.domain.repository.SettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SettingsRepositoryImpl @Inject constructor(
    private val preferencesManager: PreferencesManager,
    private val keyVault: EncryptedKeyVault,
    private val geminiApiProvider: GeminiApiProvider,
    private val usageDao: UsageDao,
    private val conversationDao: ConversationDao,
    private val projectDao: ProjectDao
) : SettingsRepository {

    override val preferences: Flow<UserPreferences> = preferencesManager.preferencesFlow

    override val keyStatus: Flow<ProviderKeyStatus> = keyVault.keyStatus

    override val usageStats: Flow<UsageStats> = combine(
        usageDao.observeUsage(),
        conversationDao.observeConversationCount(),
        projectDao.observeProjectCount()
    ) { usage, convCount, projCount ->
        UsageStats(
            totalRequests = usage?.totalRequests ?: 0,
            totalPromptTokens = usage?.totalPromptTokens ?: 0L,
            totalCompletionTokens = usage?.totalCompletionTokens ?: 0L,
            totalConversations = convCount,
            totalProjects = projCount
        )
    }

    override suspend fun setProviderAndModel(provider: AiProviderType, modelId: String) {
        preferencesManager.setProviderAndModel(provider, modelId)
    }

    override suspend fun setThemeMode(mode: AppThemeMode) {
        preferencesManager.setThemeMode(mode)
    }

    override suspend fun setLanguage(language: AppLanguage) {
        preferencesManager.setLanguage(language)
    }

    override suspend fun setCodingModeDefault(enabled: Boolean) {
        preferencesManager.setCodingModeDefault(enabled)
    }

    override suspend fun setWebSearchDefault(enabled: Boolean) {
        preferencesManager.setWebSearchDefault(enabled)
    }

    override suspend fun setStreamResponses(enabled: Boolean) {
        preferencesManager.setStreamResponses(enabled)
    }

    override suspend fun setShowTokenUsage(enabled: Boolean) {
        preferencesManager.setShowTokenUsage(enabled)
    }

    override suspend fun setTemperature(temperature: Float) {
        preferencesManager.setTemperature(temperature)
    }

    override suspend fun setBackendProxyUrl(url: String) {
        preferencesManager.setBackendProxyUrl(url)
    }

    override suspend fun setCustomOpenAiConfig(baseUrl: String, modelId: String) {
        preferencesManager.setCustomOpenAiConfig(baseUrl, modelId)
    }

    override suspend fun saveApiKey(provider: AiProviderType, apiKey: String) {
        keyVault.saveApiKey(provider, apiKey)
    }

    override fun getApiKey(provider: AiProviderType): String? = keyVault.getApiKey(provider)

    override suspend fun clearApiKey(provider: AiProviderType) {
        keyVault.clearApiKey(provider)
        if (provider == AiProviderType.GEMINI_BUILTIN) {
            preferencesManager.setGeminiDiscoveredModels("")
        }
    }

    override suspend fun refreshGeminiModels(): List<String> {
        val apiKey = keyVault.getApiKey(AiProviderType.GEMINI_BUILTIN).orEmpty()
        if (apiKey.isBlank()) return emptyList()
        val models = geminiApiProvider.fetchAvailableModels(apiKey)
        if (models.isNotEmpty()) {
            preferencesManager.setGeminiDiscoveredModels(models.joinToString(", "))
        }
        return models
    }

    override suspend fun recordUsage(provider: AiProviderType, promptTokens: Int, completionTokens: Int) {
        usageDao.incrementUsage(promptTokens, completionTokens)
    }

    override suspend fun resetUsageStats() {
        usageDao.clearUsage()
    }
}
