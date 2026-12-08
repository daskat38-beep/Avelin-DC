package com.example.data.ai

import com.example.data.local.datastore.PreferencesManager
import com.example.data.local.security.EncryptedKeyVault
import com.example.data.skills.SkillsManager
import com.example.domain.model.AiProviderType
import com.example.domain.model.AppLanguage
import com.example.domain.model.AttachmentItem
import com.example.domain.model.ChatMessage
import com.example.domain.model.ProjectWorkspace
import com.example.domain.model.SkillMetadata
import com.example.domain.model.StreamEvent
import com.example.domain.model.WebSearchResult
import com.example.domain.repository.AiEngineRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AiEngineRepositoryImpl @Inject constructor(
    private val keyVault: EncryptedKeyVault,
    private val preferencesManager: PreferencesManager,
    private val promptBuilder: CodingPromptBuilder,
    private val skillsManager: SkillsManager,
    private val anthropicProvider: AnthropicProvider,
    private val openAiCompatibleProvider: OpenAiCompatibleProvider,
    private val geminiApiProvider: GeminiApiProvider
) : AiEngineRepository {

    override fun streamCompletion(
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
        activeSkills: List<SkillMetadata>
    ): Flow<StreamEvent> = flow {
        val skillRefs = activeSkills.associate { skill ->
            skill.id to skillsManager.readSkillReferences(skill.id)
        }
        val systemPrompt = promptBuilder.buildSystemPrompt(
            isCodingMode = isCodingMode,
            language = language,
            projectContext = projectContext,
            webSearchResults = webSearchResults,
            activeSkills = activeSkills,
            skillReferences = skillRefs
        )

        when (provider) {
            AiProviderType.GEMINI_BUILTIN -> {
                val apiKey = keyVault.getApiKey(AiProviderType.GEMINI_BUILTIN)
                if (apiKey.isNullOrBlank()) {
                    emit(
                        StreamEvent.Error(
                            "Google Gemini API key is not configured. Open Settings -> Encrypted API Vault to add your Gemini API key.",
                            isRetryable = false
                        )
                    )
                    return@flow
                }
                geminiApiProvider.stream(
                    apiKey = apiKey,
                    modelId = modelId,
                    systemPrompt = systemPrompt,
                    history = history,
                    userPrompt = userPrompt,
                    attachments = attachments,
                    temperature = temperature
                ).collect { emit(it) }
            }
            AiProviderType.ANTHROPIC -> {
                val apiKey = keyVault.getApiKey(AiProviderType.ANTHROPIC)
                if (apiKey.isNullOrBlank()) {
                    emit(
                        StreamEvent.Error(
                            "Anthropic API key is not configured. Open Settings -> Encrypted API Vault to add your Claude key.",
                            isRetryable = false
                        )
                    )
                    return@flow
                }
                anthropicProvider.stream(
                    apiKey = apiKey,
                    modelId = modelId,
                    systemPrompt = systemPrompt,
                    history = history,
                    userPrompt = userPrompt,
                    attachments = attachments,
                    temperature = temperature
                ).collect { emit(it) }
            }
            AiProviderType.OPENAI -> {
                val apiKey = keyVault.getApiKey(AiProviderType.OPENAI)
                if (apiKey.isNullOrBlank()) {
                    emit(
                        StreamEvent.Error(
                            "OpenAI API key is not configured. Open Settings -> Encrypted API Vault to add your OpenAI key.",
                            isRetryable = false
                        )
                    )
                    return@flow
                }
                openAiCompatibleProvider.stream(
                    provider = provider,
                    endpointUrl = "https://api.openai.com/v1/chat/completions",
                    apiKey = apiKey,
                    modelId = modelId,
                    systemPrompt = systemPrompt,
                    history = history,
                    userPrompt = userPrompt,
                    attachments = attachments,
                    temperature = temperature,
                    isCodingMode = isCodingMode
                ).collect { emit(it) }
            }
            AiProviderType.OPENROUTER -> {
                val apiKey = keyVault.getApiKey(AiProviderType.OPENROUTER)
                if (apiKey.isNullOrBlank()) {
                    emit(
                        StreamEvent.Error(
                            "OpenRouter API key is not configured. Open Settings -> Encrypted API Vault to add your OpenRouter key.",
                            isRetryable = false
                        )
                    )
                    return@flow
                }
                openAiCompatibleProvider.stream(
                    provider = provider,
                    endpointUrl = "https://openrouter.ai/api/v1/chat/completions",
                    apiKey = apiKey,
                    modelId = modelId,
                    systemPrompt = systemPrompt,
                    history = history,
                    userPrompt = userPrompt,
                    attachments = attachments,
                    temperature = temperature,
                    isCodingMode = isCodingMode
                ).collect { emit(it) }
            }
            AiProviderType.CUSTOM_OPENAI -> {
                val prefs = preferencesManager.preferencesFlow.first()
                val rawBase = prefs.customOpenAiBaseUrl.trim().trimEnd('/')
                if (rawBase.isBlank() || (!rawBase.startsWith("https://") && !rawBase.startsWith("http://"))) {
                    emit(
                        StreamEvent.Error(
                            "Custom LLM / Router Base URL is not configured. Open Settings -> Custom LLM / Router (9Router, Groq, etc.) to set your endpoint.",
                            isRetryable = false
                        )
                    )
                    return@flow
                }
                val endpoint = when {
                    rawBase.endsWith("/chat/completions") -> rawBase
                    rawBase.endsWith("/v1") -> "$rawBase/chat/completions"
                    else -> "$rawBase/v1/chat/completions"
                }
                val apiKey = keyVault.getApiKey(AiProviderType.CUSTOM_OPENAI)
                val fallbackModel = prefs.customOpenAiModelId
                    .split(',', '\n')
                    .map { it.trim() }
                    .firstOrNull { it.isNotBlank() }
                    .orEmpty()
                val resolvedModel = when {
                    modelId.contains(',') -> modelId.split(',').firstOrNull()?.trim().orEmpty()
                    modelId.isNotBlank() -> modelId
                    else -> fallbackModel
                }
                if (resolvedModel.isBlank()) {
                    emit(
                        StreamEvent.Error(
                            "Custom model or combo name is not configured. Open Settings -> Custom LLM / Router to add your model or combo name.",
                            isRetryable = false
                        )
                    )
                    return@flow
                }
                openAiCompatibleProvider.stream(
                    provider = provider,
                    endpointUrl = endpoint,
                    apiKey = apiKey,
                    modelId = resolvedModel,
                    systemPrompt = systemPrompt,
                    history = history,
                    userPrompt = userPrompt,
                    attachments = attachments,
                    temperature = temperature,
                    isCodingMode = isCodingMode
                ).collect { emit(it) }
            }
            AiProviderType.BACKEND_PROXY -> {
                val prefs = preferencesManager.preferencesFlow.first()
                val baseUrl = prefs.backendProxyUrl.trim().trimEnd('/')
                if (baseUrl.isBlank() || (!baseUrl.startsWith("https://") && !baseUrl.startsWith("http://"))) {
                    emit(
                        StreamEvent.Error(
                            "Backend Proxy URL is not configured. Enter your Codex Backend Proxy URL in Settings.",
                            isRetryable = false
                        )
                    )
                    return@flow
                }
                val token = keyVault.getApiKey(AiProviderType.BACKEND_PROXY)
                openAiCompatibleProvider.stream(
                    provider = provider,
                    endpointUrl = "$baseUrl/v1/chat/stream",
                    apiKey = token,
                    modelId = modelId,
                    systemPrompt = systemPrompt,
                    history = history,
                    userPrompt = userPrompt,
                    attachments = attachments,
                    temperature = temperature,
                    isCodingMode = isCodingMode
                ).collect { emit(it) }
            }
        }
    }.flowOn(Dispatchers.Default)
}
