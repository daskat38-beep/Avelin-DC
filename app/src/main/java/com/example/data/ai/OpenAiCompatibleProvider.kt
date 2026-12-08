package com.example.data.ai

import com.example.data.network.sse.SseStreamClient
import com.example.domain.model.AiProviderType
import com.example.domain.model.AttachmentItem
import com.example.domain.model.AttachmentKind
import com.example.domain.model.ChatMessage
import com.example.domain.model.MessageRole
import com.example.domain.model.StreamEvent
import com.example.domain.model.TokenUsage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import org.json.JSONArray
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class OpenAiCompatibleProvider @Inject constructor(
    private val sseStreamClient: SseStreamClient,
    private val promptBuilder: CodingPromptBuilder
) {
    fun stream(
        provider: AiProviderType,
        endpointUrl: String,
        apiKey: String?,
        modelId: String,
        systemPrompt: String,
        history: List<ChatMessage>,
        userPrompt: String,
        attachments: List<AttachmentItem>,
        temperature: Float,
        isCodingMode: Boolean
    ): Flow<StreamEvent> = flow {
        val messagesArray = JSONArray().apply {
            put(
                JSONObject().apply {
                    put("role", "system")
                    put("content", systemPrompt)
                }
            )
            history
                .filter { it.role == MessageRole.USER || it.role == MessageRole.ASSISTANT }
                .takeLast(20)
                .forEach { msg ->
                    put(
                        JSONObject().apply {
                            put("role", if (msg.role == MessageRole.USER) "user" else "assistant")
                            put("content", promptBuilder.formatPromptWithTextAttachments(msg.content, msg.attachments))
                        }
                    )
                }
        }

        val imageAttachments = attachments.filter { it.kind == AttachmentKind.IMAGE && !it.base64Image.isNullOrBlank() }
        val formattedText = promptBuilder.formatPromptWithTextAttachments(userPrompt, attachments)

        val userMessageJson = JSONObject().apply {
            put("role", "user")
            if (imageAttachments.isEmpty()) {
                put("content", formattedText)
            } else {
                val parts = JSONArray()
                parts.put(JSONObject().apply {
                    put("type", "text")
                    put("text", formattedText)
                })
                imageAttachments.forEach { img ->
                    parts.put(JSONObject().apply {
                        put("type", "image_url")
                        put("image_url", JSONObject().apply {
                            put("url", "data:${img.mimeType.ifBlank { "image/jpeg" }};base64,${img.base64Image}")
                        })
                    })
                }
                put("content", parts)
            }
        }
        messagesArray.put(userMessageJson)

        val requestBody = JSONObject().apply {
            put("model", modelId)
            put("messages", messagesArray)
            put("stream", true)
            if (provider == AiProviderType.OPENAI) {
                put("stream_options", JSONObject().apply { put("include_usage", true) })
            }
            if (!modelId.startsWith("o3") && !modelId.startsWith("o1")) {
                put("temperature", temperature.toDouble())
            }
            if (provider == AiProviderType.BACKEND_PROXY) {
                put("codingMode", isCodingMode)
            }
        }.toString()

        val headers = buildMap {
            put("Content-Type", "application/json")
            if (!apiKey.isNullOrBlank()) {
                put("Authorization", "Bearer $apiKey")
            }
            if (provider == AiProviderType.OPENROUTER) {
                put("HTTP-Referer", "https://codex-ai.local")
                put("X-Title", "Avelin Code Android")
            }
        }

        val accumulated = StringBuilder()
        var promptTokens = 0
        var completionTokens = 0

        sseStreamClient.streamPost(endpointUrl, headers, requestBody).collect { event ->
            val json = runCatching { JSONObject(event.data) }.getOrNull() ?: return@collect
            if (json.has("error")) {
                val err = json.optJSONObject("error")?.optString("message") ?: json.optString("error")
                emit(StreamEvent.Error(err.ifBlank { "Provider error" }, isRetryable = true))
                return@collect
            }

            val usage = json.optJSONObject("usage")
            if (usage != null) {
                promptTokens = usage.optInt("prompt_tokens", promptTokens)
                completionTokens = usage.optInt("completion_tokens", completionTokens)
                emit(StreamEvent.Usage(TokenUsage(promptTokens, completionTokens)))
            }

            val choices = json.optJSONArray("choices")
            if (choices != null && choices.length() > 0) {
                val firstChoice = choices.optJSONObject(0)
                val delta = firstChoice?.optJSONObject("delta")
                val message = firstChoice?.optJSONObject("message")
                val text = when {
                    delta != null && !delta.isNull("content") -> delta.optString("content", "")
                    message != null && !message.isNull("content") -> message.optString("content", "")
                    else -> ""
                }
                if (text.isNotEmpty()) {
                    accumulated.append(text)
                    emit(StreamEvent.Delta(text))
                }
            }
        }

        val finalText = accumulated.toString()
        if (finalText.isBlank()) {
            emit(StreamEvent.Error("${provider.displayName} returned an empty response.", isRetryable = true))
        } else {
            val finalUsage = if (promptTokens == 0 && completionTokens == 0) {
                TokenUsage(
                    promptTokens = (formattedText.length / 4).coerceAtLeast(1),
                    completionTokens = (finalText.length / 4).coerceAtLeast(1)
                )
            } else {
                TokenUsage(promptTokens, completionTokens)
            }
            emit(StreamEvent.Completed(finalText, finalUsage))
        }
    }.catch { e ->
        if (e is kotlinx.coroutines.CancellationException) throw e
        emit(StreamEvent.Error(e.localizedMessage ?: "${provider.displayName} connection failed.", isRetryable = true))
    }
        .flowOn(Dispatchers.Default)
        .buffer(Channel.BUFFERED)
}
