package com.example.domain.model

enum class AppThemeMode(val label: String) {
    SYSTEM("System"),
    LIGHT("Light"),
    DARK("Dark")
}

enum class AppLanguage(val code: String, val displayName: String) {
    ENGLISH("en", "English"),
    INDONESIAN("in", "Bahasa Indonesia")
}

data class UserPreferences(
    val selectedProvider: AiProviderType = AiProviderType.GEMINI_BUILTIN,
    val selectedModelId: String = "gemini-2.5-flash",
    val themeMode: AppThemeMode = AppThemeMode.SYSTEM,
    val language: AppLanguage = AppLanguage.ENGLISH,
    val codingModeDefault: Boolean = true,
    val webSearchDefault: Boolean = false,
    val streamResponses: Boolean = true,
    val showTokenUsage: Boolean = true,
    val temperature: Float = 0.25f,
    val backendProxyUrl: String = "",
    val customOpenAiBaseUrl: String = "",
    val customOpenAiModelId: String = "",
    val geminiDiscoveredModels: String = ""
)

data class ProviderKeyStatus(
    val geminiConfigured: Boolean = false,
    val anthropicConfigured: Boolean = false,
    val openAiConfigured: Boolean = false,
    val openRouterConfigured: Boolean = false,
    val customOpenAiConfigured: Boolean = false,
    val backendAuthConfigured: Boolean = false
)

data class UsageStats(
    val totalRequests: Int = 0,
    val totalPromptTokens: Long = 0L,
    val totalCompletionTokens: Long = 0L,
    val totalConversations: Int = 0,
    val totalProjects: Int = 0
)

data class WebSearchResult(
    val title: String,
    val url: String,
    val snippet: String,
    val source: String
)
