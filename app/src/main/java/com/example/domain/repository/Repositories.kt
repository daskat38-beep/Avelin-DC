package com.example.domain.repository

import com.example.domain.model.AiProviderType
import com.example.domain.model.AppLanguage
import com.example.domain.model.AppThemeMode
import com.example.domain.model.AttachmentItem
import com.example.domain.model.ChatMessage
import com.example.domain.model.Conversation
import com.example.domain.model.ProjectFile
import com.example.domain.model.ProjectWorkspace
import com.example.domain.model.ProviderKeyStatus
import com.example.domain.model.SkillMetadata
import com.example.domain.model.StreamEvent
import com.example.domain.model.UsageStats
import com.example.domain.model.UserPreferences
import com.example.domain.model.WebSearchResult
import kotlinx.coroutines.flow.Flow

interface AiEngineRepository {
    fun streamCompletion(
        provider: AiProviderType,
        modelId: String,
        history: List<ChatMessage>,
        userPrompt: String,
        attachments: List<AttachmentItem>,
        projectContext: ProjectWorkspace?,
        webSearchResults: List<WebSearchResult>,
        isCodingMode: Boolean,
        language: AppLanguage,
        temperature: Float,
        activeSkills: List<SkillMetadata> = emptyList()
    ): Flow<StreamEvent>
}

interface ChatRepository {
    fun observeConversations(query: String, includeArchived: Boolean): Flow<List<Conversation>>
    fun observeProjectConversations(projectId: String): Flow<List<Conversation>>
    fun observeConversation(conversationId: String): Flow<Conversation?>
    fun observeMessages(conversationId: String): Flow<List<ChatMessage>>
    suspend fun createConversation(
        title: String,
        projectId: String?,
        provider: AiProviderType,
        modelId: String,
        isCodingMode: Boolean,
        id: String? = null
    ): Conversation
    suspend fun updateConversationTitle(conversationId: String, title: String)
    suspend fun updateConversationModel(conversationId: String, provider: AiProviderType, modelId: String)
    suspend fun updateConversationCodingMode(conversationId: String, enabled: Boolean)
    suspend fun togglePin(conversationId: String, pinned: Boolean)
    suspend fun toggleArchive(conversationId: String, archived: Boolean)
    suspend fun deleteConversation(conversationId: String)
    suspend fun clearAllConversations()
    suspend fun saveMessage(message: ChatMessage)
    suspend fun deleteMessagesAfter(conversationId: String, timestampExclusive: Long)
    suspend fun updateMessage(message: ChatMessage)
}

interface ProjectRepository {
    fun observeProjects(): Flow<List<ProjectWorkspace>>
    fun observeProject(projectId: String): Flow<ProjectWorkspace?>
    suspend fun createProject(
        name: String,
        description: String,
        primaryLanguage: String,
        systemInstructions: String
    ): ProjectWorkspace
    suspend fun updateProject(project: ProjectWorkspace)
    suspend fun deleteProject(projectId: String)
    suspend fun addFilesToProject(projectId: String, files: List<ProjectFile>)
    suspend fun removeFileFromProject(fileId: String)
}

interface SettingsRepository {
    val preferences: Flow<UserPreferences>
    val keyStatus: Flow<ProviderKeyStatus>
    val usageStats: Flow<UsageStats>
    suspend fun setProviderAndModel(provider: AiProviderType, modelId: String)
    suspend fun setThemeMode(mode: AppThemeMode)
    suspend fun setLanguage(language: AppLanguage)
    suspend fun setCodingModeDefault(enabled: Boolean)
    suspend fun setWebSearchDefault(enabled: Boolean)
    suspend fun setStreamResponses(enabled: Boolean)
    suspend fun setShowTokenUsage(enabled: Boolean)
    suspend fun setTemperature(temperature: Float)
    suspend fun setBackendProxyUrl(url: String)
    suspend fun setCustomOpenAiConfig(baseUrl: String, modelId: String)
    suspend fun saveApiKey(provider: AiProviderType, apiKey: String)
    fun getApiKey(provider: AiProviderType): String?
    suspend fun clearApiKey(provider: AiProviderType)
    suspend fun refreshGeminiModels(): List<String> = emptyList()
    suspend fun recordUsage(provider: AiProviderType, promptTokens: Int, completionTokens: Int)
    suspend fun resetUsageStats()
}

interface WebSearchRepository {
    suspend fun search(query: String, maxResults: Int = 5): List<WebSearchResult>
}
