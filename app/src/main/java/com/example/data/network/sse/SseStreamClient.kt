package com.example.data.network.sse

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

data class SseEventData(
    val event: String?,
    val data: String
)

@Singleton
class SseStreamClient @Inject constructor(
    private val okHttpClient: OkHttpClient
) {
    fun streamPost(
        url: String,
        headers: Map<String, String>,
        jsonBody: String
    ): Flow<SseEventData> = flow {
        val requestBuilder = Request.Builder()
            .url(url)
            .post(jsonBody.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .header("Accept", "text/event-stream")
            .header("Cache-Control", "no-cache")

        headers.forEach { (key, value) ->
            requestBuilder.header(key, value)
        }

        val call: Call = okHttpClient.newCall(requestBuilder.build())
        val cancelHook = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
            if (cause != null && !call.isCanceled()) {
                call.cancel()
            }
        }
        try {
            val response = call.execute()
            response.use { res ->
                if (!res.isSuccessful) {
                    val errorBody = res.body?.string().orEmpty().take(1500)
                    val parsedMsg = extractFriendlyError(res.code, errorBody)
                    throw IOException(parsedMsg)
                }

                val body = res.body ?: throw IOException("Empty response body from server.")
                val contentType = res.header("Content-Type").orEmpty().lowercase()
                if (contentType.contains("application/json") && !contentType.contains("text/event-stream")) {
                    val jsonPayload = body.string().trim()
                    if (jsonPayload.isNotEmpty()) {
                        emit(SseEventData(null, jsonPayload))
                    }
                    return@use
                }

                val source = body.source()
                var currentEvent: String? = null
                val dataBuffer = StringBuilder(256)

                while (currentCoroutineContext().isActive && !source.exhausted()) {
                    val line = source.readUtf8Line() ?: break
                    currentCoroutineContext().ensureActive()
                    when {
                        line.isEmpty() -> {
                            if (dataBuffer.isNotEmpty()) {
                                val payload = dataBuffer.toString().trimEnd('\n')
                                dataBuffer.setLength(0)
                                val evt = currentEvent
                                currentEvent = null
                                if (payload == "[DONE]") break
                                emit(SseEventData(evt, payload))
                            } else {
                                currentEvent = null
                            }
                        }
                        line.startsWith(":") -> Unit // SSE keepalive comment
                        line.startsWith("event:") -> {
                            currentEvent = line.removePrefix("event:").trim()
                        }
                        line.startsWith("data:") -> {
                            val raw = line.removePrefix("data:")
                            val value = if (raw.startsWith(" ")) raw.substring(1) else raw
                            dataBuffer.append(value).append('\n')
                        }
                    }
                }

                if (currentCoroutineContext().isActive && dataBuffer.isNotEmpty()) {
                    val payload = dataBuffer.toString().trimEnd('\n')
                    if (payload != "[DONE]") {
                        emit(SseEventData(currentEvent, payload))
                    }
                }
            }
        } catch (e: IOException) {
            if (!currentCoroutineContext().isActive || call.isCanceled()) {
                throw CancellationException("SSE stream cancelled", e)
            }
            throw e
        } finally {
            cancelHook?.dispose()
            if (!call.isCanceled()) {
                call.cancel()
            }
        }
    }
        .flowOn(Dispatchers.IO)
        .buffer(Channel.BUFFERED)

    private fun extractFriendlyError(code: Int, rawBody: String): String {
        val extracted = runCatching {
            val obj = JSONObject(rawBody)
            when {
                obj.has("error") -> {
                    val err = obj.get("error")
                    if (err is JSONObject) err.optString("message", rawBody) else err.toString()
                }
                obj.has("message") -> obj.optString("message")
                else -> rawBody
            }
        }.getOrDefault(rawBody)
        return "HTTP $code: ${extracted.ifBlank { "Request failed" }}"
    }
}
