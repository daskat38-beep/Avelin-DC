package com.example.data.ai

import com.example.data.network.sse.SseStreamClient
import com.example.domain.model.AttachmentItem
import com.example.domain.model.AttachmentKind
import com.example.domain.model.ChatMessage
import com.example.domain.model.MessageRole
import com.example.domain.model.StreamEvent
import com.example.domain.model.TokenUsage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class GeminiApiProvider @Inject constructor(
    private val okHttpClient: OkHttpClient,
    private val sseStreamClient: SseStreamClient,
    private val promptBuilder: CodingPromptBuilder
) {
    companion object {
        private const val BASE_URL = "https://generativelanguage.googleapis.com/v1beta"
    }

    suspend fun fetchAvailableModels(apiKey: String): List<String> = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim()
        if (cleanKey.isBlank()) return@withContext emptyList()
        runCatching {
            val request = Request.Builder()
                .url("$BASE_URL/models")
                .header("x-goog-api-key", cleanKey)
                .get()
                .build()
            okHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@use emptyList()
                val raw = response.body?.string().orEmpty()
                if (raw.isBlank()) return@use emptyList()
                parseAvailableGeminiModels(raw)
            }
        }.getOrDefault(emptyList())
    }

    internal fun parseAvailableGeminiModels(rawJson: String): List<String> {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return emptyList()
        val modelsArray = root.optJSONArray("models") ?: return emptyList()
        val discovered = mutableListOf<String>()
        for (i in 0 until modelsArray.length()) {
            val item = modelsArray.optJSONObject(i) ?: continue
            val rawName = item.optString("name", "")
            val id = rawName.removePrefix("models/").trim()
            if (!id.startsWith("gemini-")) continue
            if (id.contains("embedding") || id.contains("tts") || id.contains("image-generation")) continue
            val methods = item.optJSONArray("supportedGenerationMethods") ?: continue
            var supportsGenerate = false
            for (m in 0 until methods.length()) {
                if (methods.optString(m) == "generateContent") {
                    supportsGenerate = true
                    break
                }
            }
            if (supportsGenerate) {
                discovered.add(id)
            }
        }
        return discovered.distinct()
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
        val contentsArray = JSONArray()

        history
            .filter { it.role == MessageRole.USER || it.role == MessageRole.ASSISTANT }
            .takeLast(20)
            .forEach { msg ->
                contentsArray.put(
                    JSONObject().apply {
                        put("role", if (msg.role == MessageRole.USER) "user" else "model")
                        put(
                            "parts",
                            JSONArray().put(
                                JSONObject().put(
                                    "text",
                                    promptBuilder.formatPromptWithTextAttachments(msg.content, msg.attachments)
                                )
                            )
                        )
                    }
                )
            }

        val currentParts = JSONArray()
        attachments
            .filter { it.kind == AttachmentKind.IMAGE && !it.base64Image.isNullOrBlank() }
            .forEach { img ->
                currentParts.put(
                    JSONObject().put(
                        "inlineData",
                        JSONObject().apply {
                            put("mimeType", img.mimeType.ifBlank { "image/jpeg" })
                            put("data", img.base64Image)
                        }
                    )
                )
            }
        currentParts.put(
            JSONObject().put(
                "text",
                promptBuilder.formatPromptWithTextAttachments(userPrompt, attachments)
            )
        )

        contentsArray.put(
            JSONObject().apply {
                put("role", "user")
                put("parts", currentParts)
            }
        )

        val requestJson = JSONObject().apply {
            put(
                "systemInstruction",
                JSONObject().put(
                    "parts",
                    JSONArray().put(JSONObject().put("text", systemPrompt))
                )
            )
            put("contents", contentsArray)
            put(
                "generationConfig",
                JSONObject().put("temperature", temperature.toDouble())
            )
        }.toString()

        val cleanModel = modelId.removePrefix("models/").trim().ifBlank { "gemini-2.5-flash" }
        val url = "$BASE_URL/models/$cleanModel:streamGenerateContent?alt=sse"
        val headers = mapOf(
            "Content-Type" to "application/json",
            "x-goog-api-key" to apiKey.trim()
        )

        val accumulated = StringBuilder()
        var promptTokens = 0
        var completionTokens = 0

        sseStreamClient.streamPost(url, headers, requestJson).collect { event ->
            val json = runCatching { JSONObject(event.data) }.getOrNull() ?: return@collect
            if (json.has("error")) {
                val errMsg = json.optJSONObject("error")?.optString("message") ?: "Gemini API error"
                emit(StreamEvent.Error(errMsg, isRetryable = true))
                return@collect
            }

            val usage = json.optJSONObject("usageMetadata")
            if (usage != null) {
                promptTokens = usage.optInt("promptTokenCount", promptTokens)
                completionTokens = usage.optInt("candidatesTokenCount", completionTokens)
                emit(StreamEvent.Usage(TokenUsage(promptTokens, completionTokens)))
            }

            val candidates = json.optJSONArray("candidates")
            val parts = candidates?.optJSONObject(0)
                ?.optJSONObject("content")
                ?.optJSONArray("parts")
            if (parts != null) {
                for (i in 0 until parts.length()) {
                    val part = parts.optJSONObject(i) ?: continue
                    if (part.optBoolean("thought", false)) continue
                    val text = if (!part.isNull("text")) part.optString("text", "") else ""
                    if (text.isNotEmpty()) {
                        accumulated.append(text)
                        emit(StreamEvent.Delta(text))
                    }
                }
            }
        }

        val finalText = accumulated.toString()
        if (finalText.isBlank()) {
            emit(StreamEvent.Error("Google Gemini returned an empty response.", isRetryable = true))
        } else {
            val finalUsage = if (promptTokens == 0 && completionTokens == 0) {
                TokenUsage(
                    promptTokens = (userPrompt.length / 4).coerceAtLeast(1),
                    completionTokens = (finalText.length / 4).coerceAtLeast(1)
                )
            } else {
                TokenUsage(promptTokens, completionTokens)
            }
            emit(StreamEvent.Completed(finalText, finalUsage))
        }
    }.catch { e ->
        if (e is CancellationException) throw e
        emit(StreamEvent.Error(e.localizedMessage ?: "Google Gemini connection failed.", isRetryable = true))
    }
        .flowOn(Dispatchers.Default)
        .buffer(Channel.BUFFERED)
}
