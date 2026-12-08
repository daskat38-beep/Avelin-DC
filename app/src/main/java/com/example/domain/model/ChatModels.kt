package com.example.domain.model

enum class MessageRole {
    USER,
    ASSISTANT,
    SYSTEM
}

enum class AttachmentKind {
    IMAGE,
    PDF,
    CODE,
    ZIP
}

data class AttachmentItem(
    val id: String,
    val fileName: String,
    val mimeType: String,
    val kind: AttachmentKind,
    val sizeBytes: Long,
    val textContent: String? = null,
    val base64Image: String? = null,
    val localUri: String? = null
)

data class TokenUsage(
    val promptTokens: Int = 0,
    val completionTokens: Int = 0,
    val totalTokens: Int = promptTokens + completionTokens
)

data class ChatMessage(
    val id: String,
    val conversationId: String,
    val role: MessageRole,
    val content: String,
    val attachments: List<AttachmentItem> = emptyList(),
    val providerUsed: AiProviderType? = null,
    val modelUsed: String? = null,
    val tokenUsage: TokenUsage? = null,
    val webSources: List<WebSearchResult> = emptyList(),
    val isCodingMode: Boolean = false,
    val isPlaceholderNotice: Boolean = false,
    val isError: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
)

data class Conversation(
    val id: String,
    val title: String,
    val projectId: String? = null,
    val provider: AiProviderType = AiProviderType.GEMINI_BUILTIN,
    val modelId: String = "gemini-2.5-flash",
    val isCodingMode: Boolean = true,
    val isPinned: Boolean = false,
    val isArchived: Boolean = false,
    val updatedAt: Long = System.currentTimeMillis(),
    val createdAt: Long = System.currentTimeMillis()
)

sealed interface StreamEvent {
    data class Delta(val text: String) : StreamEvent
    data class Usage(val usage: TokenUsage) : StreamEvent
    data class Completed(
        val fullText: String,
        val usage: TokenUsage,
        val isPlaceholderNotice: Boolean = false
    ) : StreamEvent
    data class Error(val message: String, val isRetryable: Boolean = true) : StreamEvent
}
