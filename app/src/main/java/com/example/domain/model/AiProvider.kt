package com.example.domain.model

enum class AiProviderType(
    val displayName: String,
    val subtitle: String,
    val requiresUserKey: Boolean,
    val supportsVision: Boolean
) {
    GEMINI_BUILTIN(
        displayName = "Google Gemini",
        subtitle = "Google Gemini API (SSE)",
        requiresUserKey = true,
        supportsVision = true
    ),
    ANTHROPIC(
        displayName = "Anthropic Claude",
        subtitle = "Direct Claude Messages API (SSE)",
        requiresUserKey = true,
        supportsVision = true
    ),
    OPENAI(
        displayName = "OpenAI",
        subtitle = "OpenAI Chat Completions API (SSE)",
        requiresUserKey = true,
        supportsVision = true
    ),
    OPENROUTER(
        displayName = "OpenRouter",
        subtitle = "Unified multi-model gateway (SSE)",
        requiresUserKey = true,
        supportsVision = true
    ),
    CUSTOM_OPENAI(
        displayName = "Custom LLM / Router",
        subtitle = "9Router, Groq, DeepSeek, LiteLLM & OpenAI-compatible APIs",
        requiresUserKey = true,
        supportsVision = true
    ),
    BACKEND_PROXY(
        displayName = "Codex Backend Proxy",
        subtitle = "Self-hosted secure proxy server",
        requiresUserKey = false,
        supportsVision = true
    )
}

data class CustomRouterPreset(
    val name: String,
    val baseUrl: String,
    val defaultModel: String
)

data class AiModelSpec(
    val id: String,
    val displayName: String,
    val provider: AiProviderType,
    val contextWindow: String,
    val bestFor: String,
    val supportsVision: Boolean = true
)

object ModelCatalog {
    val customRouterPresets: List<CustomRouterPreset> = listOf(
        CustomRouterPreset(
            name = "9Router (Local)",
            baseUrl = "http://localhost:20128/v1",
            defaultModel = ""
        ),
        CustomRouterPreset(
            name = "9Router (Cloud)",
            baseUrl = "https://api.9router.com/v1",
            defaultModel = ""
        ),
        CustomRouterPreset(
            name = "Ollama (Local)",
            baseUrl = "http://localhost:11434/v1",
            defaultModel = ""
        ),
        CustomRouterPreset(
            name = "Groq",
            baseUrl = "https://api.groq.com/openai/v1",
            defaultModel = "llama-3.3-70b-versatile"
        ),
        CustomRouterPreset(
            name = "DeepSeek",
            baseUrl = "https://api.deepseek.com/v1",
            defaultModel = "deepseek-chat"
        ),
        CustomRouterPreset(
            name = "Together AI",
            baseUrl = "https://api.together.xyz/v1",
            defaultModel = "Qwen/Qwen2.5-Coder-32B-Instruct"
        ),
        CustomRouterPreset(
            name = "Mistral",
            baseUrl = "https://api.mistral.ai/v1",
            defaultModel = "codestral-latest"
        )
    )

    val models: List<AiModelSpec> = listOf(
        // Google Gemini API
        AiModelSpec(
            id = "gemini-2.5-flash",
            displayName = "Gemini 2.5 Flash",
            provider = AiProviderType.GEMINI_BUILTIN,
            contextWindow = "1M",
            bestFor = "Fast coding, multimodal & reasoning"
        ),
        AiModelSpec(
            id = "gemini-2.5-pro",
            displayName = "Gemini 2.5 Pro",
            provider = AiProviderType.GEMINI_BUILTIN,
            contextWindow = "1M",
            bestFor = "Complex architecture & deep reasoning"
        ),
        AiModelSpec(
            id = "gemini-2.5-flash-lite",
            displayName = "Gemini 2.5 Flash-Lite",
            provider = AiProviderType.GEMINI_BUILTIN,
            contextWindow = "1M",
            bestFor = "Ultra-low latency edits & Q&A"
        ),
        AiModelSpec(
            id = "gemini-2.0-flash",
            displayName = "Gemini 2.0 Flash",
            provider = AiProviderType.GEMINI_BUILTIN,
            contextWindow = "1M",
            bestFor = "Balanced coding & general tasks"
        ),
        // Anthropic Claude
        AiModelSpec(
            id = "claude-sonnet-4-20250514",
            displayName = "Claude Sonnet 4",
            provider = AiProviderType.ANTHROPIC,
            contextWindow = "200K",
            bestFor = "Full-stack architecture & refactoring"
        ),
        AiModelSpec(
            id = "claude-3-7-sonnet-20250219",
            displayName = "Claude 3.7 Sonnet",
            provider = AiProviderType.ANTHROPIC,
            contextWindow = "200K",
            bestFor = "Complex debugging & multi-file projects"
        ),
        AiModelSpec(
            id = "claude-3-5-haiku-20241022",
            displayName = "Claude 3.5 Haiku",
            provider = AiProviderType.ANTHROPIC,
            contextWindow = "200K",
            bestFor = "Rapid code snippets & reviews"
        ),
        // OpenAI
        AiModelSpec(
            id = "gpt-4.1",
            displayName = "GPT-4.1",
            provider = AiProviderType.OPENAI,
            contextWindow = "1M",
            bestFor = "Production code generation & APIs"
        ),
        AiModelSpec(
            id = "gpt-4o",
            displayName = "GPT-4o",
            provider = AiProviderType.OPENAI,
            contextWindow = "128K",
            bestFor = "Multimodal UI screenshots & code"
        ),
        AiModelSpec(
            id = "o3-mini",
            displayName = "o3-mini",
            provider = AiProviderType.OPENAI,
            contextWindow = "200K",
            bestFor = "Algorithms & deep debugging",
            supportsVision = false
        ),
        // OpenRouter
        AiModelSpec(
            id = "anthropic/claude-sonnet-4",
            displayName = "Claude Sonnet 4 (OpenRouter)",
            provider = AiProviderType.OPENROUTER,
            contextWindow = "200K",
            bestFor = "Architecture via OpenRouter"
        ),
        AiModelSpec(
            id = "deepseek/deepseek-r1",
            displayName = "DeepSeek R1 (OpenRouter)",
            provider = AiProviderType.OPENROUTER,
            contextWindow = "128K",
            bestFor = "Reasoning & algorithmic code",
            supportsVision = false
        ),
        AiModelSpec(
            id = "qwen/qwen-2.5-coder-32b-instruct",
            displayName = "Qwen 2.5 Coder 32B",
            provider = AiProviderType.OPENROUTER,
            contextWindow = "128K",
            bestFor = "Specialized code synthesis",
            supportsVision = false
        ),
        // Custom LLM / Router (9Router, Groq, DeepSeek, LiteLLM, etc.)
        AiModelSpec(
            id = "gpt-4o",
            displayName = "Custom Router Default",
            provider = AiProviderType.CUSTOM_OPENAI,
            contextWindow = "128K+",
            bestFor = "9Router / OpenAI-compatible gateway"
        ),
        AiModelSpec(
            id = "deepseek-chat",
            displayName = "DeepSeek Chat / V3",
            provider = AiProviderType.CUSTOM_OPENAI,
            contextWindow = "128K",
            bestFor = "Coding & reasoning via router"
        ),
        AiModelSpec(
            id = "llama-3.3-70b-versatile",
            displayName = "Llama 3.3 70B",
            provider = AiProviderType.CUSTOM_OPENAI,
            contextWindow = "128K",
            bestFor = "Fast open-weights inference"
        ),
        AiModelSpec(
            id = "codestral-latest",
            displayName = "Codestral Latest",
            provider = AiProviderType.CUSTOM_OPENAI,
            contextWindow = "256K",
            bestFor = "Code completion & architecture"
        ),
        // Backend Proxy
        AiModelSpec(
            id = "proxy-auto",
            displayName = "Proxy Auto (Claude / GPT / Gemini)",
            provider = AiProviderType.BACKEND_PROXY,
            contextWindow = "200K+",
            bestFor = "Routed securely via Codex Backend"
        ),
        AiModelSpec(
            id = "anthropic/claude-sonnet-4-20250514",
            displayName = "Proxy -> Claude Sonnet 4",
            provider = AiProviderType.BACKEND_PROXY,
            contextWindow = "200K",
            bestFor = "Server-side Anthropic key"
        ),
        AiModelSpec(
            id = "openai/gpt-4.1",
            displayName = "Proxy -> GPT-4.1",
            provider = AiProviderType.BACKEND_PROXY,
            contextWindow = "1M",
            bestFor = "Server-side OpenAI key"
        )
    )

    fun modelsForProvider(provider: AiProviderType): List<AiModelSpec> =
        models.filter { it.provider == provider }

    fun geminiModelsForPreferences(preferences: UserPreferences): List<AiModelSpec> {
        val discovered = preferences.geminiDiscoveredModels
            .split(',', '\n')
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
        if (discovered.isEmpty()) return modelsForProvider(AiProviderType.GEMINI_BUILTIN)

        val knownById = modelsForProvider(AiProviderType.GEMINI_BUILTIN).associateBy { it.id }
        return discovered.map { id ->
            knownById[id] ?: AiModelSpec(
                id = id,
                displayName = id,
                provider = AiProviderType.GEMINI_BUILTIN,
                contextWindow = "Gemini API",
                bestFor = "Google Gemini API"
            )
        }
    }

    fun configuredModels(
        preferences: UserPreferences,
        keyStatus: ProviderKeyStatus
    ): List<AiModelSpec> {
        val result = mutableListOf<AiModelSpec>()

        if (keyStatus.geminiConfigured) {
            result.addAll(geminiModelsForPreferences(preferences))
        }

        if (preferences.customOpenAiBaseUrl.isNotBlank() && preferences.customOpenAiModelId.isNotBlank()) {
            val customEntries = preferences.customOpenAiModelId
                .split(',', '\n')
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .distinct()
            customEntries.forEach { entryName ->
                result.add(
                    AiModelSpec(
                        id = entryName,
                        displayName = entryName,
                        provider = AiProviderType.CUSTOM_OPENAI,
                        contextWindow = "",
                        bestFor = ""
                    )
                )
            }
        }

        if (keyStatus.anthropicConfigured) {
            result.addAll(modelsForProvider(AiProviderType.ANTHROPIC))
        }
        if (keyStatus.openAiConfigured) {
            result.addAll(modelsForProvider(AiProviderType.OPENAI))
        }
        if (keyStatus.openRouterConfigured) {
            result.addAll(modelsForProvider(AiProviderType.OPENROUTER))
        }
        if (preferences.backendProxyUrl.isNotBlank()) {
            result.addAll(modelsForProvider(AiProviderType.BACKEND_PROXY))
        }

        return result
    }

    fun findModel(provider: AiProviderType, modelId: String): AiModelSpec =
        models.firstOrNull { it.provider == provider && it.id == modelId }
            ?: if (modelId.isNotBlank()) {
                AiModelSpec(
                    id = modelId,
                    displayName = modelId,
                    provider = provider,
                    contextWindow = "Custom",
                    bestFor = "Custom model ID"
                )
            } else {
                modelsForProvider(provider).first()
            }
}
