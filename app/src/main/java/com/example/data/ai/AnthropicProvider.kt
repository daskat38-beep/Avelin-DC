package com.example.data.ai

import com.example.data.network.sse.SseStreamClient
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
class AnthropicProvider @Inject constructor(
    private val sseStreamClient: SseStreamClient,
    private val promptBuilder: CodingPromptBuilder
) {
    companion object {
        private const val ANTHROPIC_URL = "https://api.anthropic.com/v1/messages"
        private const val ANTHROPIC_VERSION = "2023-06-01"
    }

    fun stream(
        apiKey: String,
        modelId: String,
        systemPrompt: String,
        history: List<ChatMessage>,
        userPrompt: String,
        attachments: List<AttachmentItem>,
        temperature: Float
    ): Flow<StreamEvent> = flow {
        val messagesArray = JSONArray()

        history
            .filter { it.role == MessageRole.USER || it.role == MessageRole.ASSISTANT }
            .takeLast(20)
            .forEach { msg ->
                messagesArray.put(
                    JSONObject().apply {
                        put("role", if (msg.role == MessageRole.USER) "user" else "assistant")
                        put("content", promptBuilder.formatPromptWithTextAttachments(msg.content, msg.attachments))
                    }
                )
            }

        val currentContentArray = JSONArray()
        attachments.filter { it.kind == AttachmentKind.IMAGE && !it.base64Image.isNullOrBlank() }
            .forEach { img ->
                currentContentArray.put(
                    JSONObject().apply {
                        put("type", "image")
                        put("source", JSONObject().apply {
                            put("type", "base64")
                            put("media_type", img.mimeType.ifBlank { "image/jpeg" })
                            put("data", img.base64Image)
                        })
                    }
                )
            }
        currentContentArray.put(
            JSONObject().apply {
                put("type", "text")
                put("text", promptBuilder.formatPromptWithTextAttachments(userPrompt, attachments))
            }
        )

        messagesArray.put(
            JSONObject().apply {
                put("role", "user")
                put("content", currentContentArray)
            }
        )

        val requestJson = JSONObject().apply {
            put("model", modelId)
            put("max_tokens", 8192)
            put("temperature", temperature.toDouble())
            put("system", systemPrompt)
            put("messages", messagesArray)
            put("stream", true)
        }.toString()

        val headers = mapOf(
            "x-api-key" to apiKey,
            "anthropic-version" to ANTHROPIC_VERSION,
            "content-type" to "application/json"
        )

        val accumulated = StringBuilder()
        var promptTokens = 0
        var completionTokens = 0

        sseStreamClient.streamPost(ANTHROPIC_URL, headers, requestJson).collect { event ->
            val json = runCatching { JSONObject(event.data) }.getOrNull() ?: return@collect
            when (json.optString("type")) {
                "message_start" -> {
                    val usage = json.optJSONObject("message")?.optJSONObject("usage")
                    if (usage != null) {
                        promptTokens = usage.optInt("input_tokens", promptTokens)
                    }
                }
                "content_block_delta" -> {
                    val delta = json.optJSONObject("delta")
                    if (delta?.optString("type") == "text_delta" && !delta.isNull("text")) {
                        val text = delta.optString("text", "")
                        if (text.isNotEmpty()) {
                            accumulated.append(text)
                            emit(StreamEvent.Delta(text))
                        }
                    }
                }
                "message_delta" -> {
                    val usage = json.optJSONObject("usage")
                    if (usage != null) {
                        completionTokens = usage.optInt("output_tokens", completionTokens)
                        emit(StreamEvent.Usage(TokenUsage(promptTokens, completionTokens)))
                    }
                }
                "error" -> {
                    val errMsg = json.optJSONObject("error")?.optString("message") ?: "Anthropic stream error"
                    emit(StreamEvent.Error(errMsg, isRetryable = true))
                    return@collect
                }
            }
        }

        val finalText = accumulated.toString()
        if (finalText.isBlank()) {
            emit(StreamEvent.Error("Anthropic returned an empty response.", isRetryable = true))
        } else {
            emit(StreamEvent.Completed(finalText, TokenUsage(promptTokens, completionTokens)))
        }
    }.catch { e ->
        if (e is kotlinx.coroutines.CancellationException) throw e
        emit(StreamEvent.Error(e.localizedMessage ?: "Anthropic connection failed.", isRetryable = true))
    }
        .flowOn(Dispatchers.Default)
        .buffer(Channel.BUFFERED)
}
