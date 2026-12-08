package com.example.data.ai

import com.example.domain.model.AppLanguage
import com.example.domain.model.AttachmentItem
import com.example.domain.model.ProjectWorkspace
import com.example.domain.model.StreamEvent
import com.example.domain.model.TokenUsage
import com.example.domain.model.WebSearchResult
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Fallback placeholder provider used for built-in Google Gemini when Firebase setup was declined.
 * Never makes direct Gemini REST calls or embeds a Gemini API key.
 */
@Singleton
class FirebaseDeclinedGeminiProvider @Inject constructor() {

    fun streamPlaceholder(
        modelId: String,
        userPrompt: String,
        attachments: List<AttachmentItem>,
        projectContext: ProjectWorkspace?,
        webSearchResults: List<WebSearchResult>,
        isCodingMode: Boolean,
        language: AppLanguage
    ): Flow<StreamEvent> = flow {
        val sampleResponse = buildSampleResponse(
            modelId = modelId,
            userPrompt = userPrompt,
            attachments = attachments,
            projectContext = projectContext,
            webSearchResults = webSearchResults,
            isCodingMode = isCodingMode,
            language = language
        )

        // Stream chunks smoothly so the streaming UI, stop button, and markdown renderer remain testable
        val chunkSize = 28
        var index = 0
        val buffer = StringBuilder()
        while (index < sampleResponse.length) {
            val next = (index + chunkSize).coerceAtMost(sampleResponse.length)
            val piece = sampleResponse.substring(index, next)
            buffer.append(piece)
            emit(StreamEvent.Delta(piece))
            index = next
            delay(18)
        }

        val promptEst = (userPrompt.length / 4).coerceAtLeast(12)
        val completionEst = (sampleResponse.length / 4).coerceAtLeast(40)
        emit(
            StreamEvent.Completed(
                fullText = buffer.toString(),
                usage = TokenUsage(promptTokens = promptEst, completionTokens = completionEst),
                isPlaceholderNotice = true
            )
        )
    }

    private fun buildSampleResponse(
        modelId: String,
        userPrompt: String,
        attachments: List<AttachmentItem>,
        projectContext: ProjectWorkspace?,
        webSearchResults: List<WebSearchResult>,
        isCodingMode: Boolean,
        language: AppLanguage
    ): String {
        val attachmentLine = if (attachments.isEmpty()) {
            ""
        } else {
            "\n- **Attached inputs detected**: ${attachments.joinToString { "${it.fileName} (${it.kind.name})" }}"
        }
        val projectLine = if (projectContext != null) {
            "\n- **Active workspace**: `${projectContext.name}` (${projectContext.primaryLanguage}, ${projectContext.files.size} files)"
        } else ""
        val searchLine = if (webSearchResults.isNotEmpty()) {
            "\n- **Web search grounded**: ${webSearchResults.size} live results retrieved"
        } else ""

        return if (language == AppLanguage.INDONESIAN) {
            buildString {
                appendLine("> **[Pratinjau Sampel — Firebase AI Logic Belum Aktif]**")
                appendLine("> Model Gemini bawaan (`$modelId`) memerlukan pengaktifan Firebase AI Logic. Untuk respons AI langsung secara real-time, buka **Pengaturan** dan konfigurasikan **Anthropic Claude**, **OpenAI**, **OpenRouter**, atau **Codex Backend Proxy**.$attachmentLine$projectLine$searchLine")
                appendLine()
                if (isCodingMode) {
                    appendLine("### 1. Project overview")
                    appendLine("Pratinjau struktur respons Mode Coding untuk permintaan: *\"${userPrompt.take(120)}\"*.")
                    appendLine()
                    appendLine("### 2. Technology stack")
                    appendLine("- Kotlin + Coroutines + Jetpack Compose\n- Retrofit + OkHttp SSE Streaming")
                    appendLine()
                    appendLine("### 3. Folder structure")
                    appendLine("```text")
                    appendLine("src/\n├── main.kt\n└── config.json")
                    appendLine("```")
                    appendLine()
                    appendLine("### 4. Complete source code")
                    appendLine("```kotlin // src/Main.kt")
                    appendLine("fun main() {")
                    appendLine("    println(\"Avelin Code Sample Output — Aktifkan Firebase atau API key provider untuk kode lengkap.\")")
                    appendLine("}")
                    appendLine("```")
                    appendLine()
                    appendLine("### 5. Configuration files")
                    appendLine("```json // config.json")
                    appendLine("{\n  \"service\": \"codex-sample\",\n  \"model\": \"$modelId\"\n}")
                    appendLine("```")
                    appendLine()
                    appendLine("### 6. Installation instructions")
                    appendLine("Buka **Pengaturan -> Kunci API** untuk menambahkan kunci Anthropic, OpenAI, atau OpenRouter, atau hubungkan ke **Codex Backend Proxy**.")
                    appendLine()
                    appendLine("### 7. Execution instructions")
                    appendLine("Pilih provider aktif dari pemilih model di bilah atas lalu kirim ulang prompt Anda.")
                    appendLine()
                    appendLine("### 8. Testing and troubleshooting")
                    appendLine("Pastikan koneksi internet aktif dan kunci API terenkripsi telah tersimpan di brankas lokal.")
                } else {
                    appendLine("Ini adalah pratinjau respons sampel untuk `$modelId`. Silakan pilih provider dengan kunci API Anda di **Pengaturan** untuk respons AI langsung.")
                }
            }
        } else {
            buildString {
                appendLine("> **[Sample Preview — Firebase AI Logic Not Enabled]**")
                appendLine("> Built-in Google Gemini (`$modelId`) requires enabling Firebase AI Logic. To stream live AI responses immediately, open **Settings** and configure **Anthropic Claude**, **OpenAI**, **OpenRouter**, or your **Codex Backend Proxy**.$attachmentLine$projectLine$searchLine")
                appendLine()
                if (isCodingMode) {
                    appendLine("### 1. Project overview")
                    appendLine("Sample Coding Mode output preview for your request: *\"${userPrompt.take(120)}\"*.")
                    appendLine()
                    appendLine("### 2. Technology stack")
                    appendLine("- Kotlin / Python / TypeScript\n- SSE Streaming & Clean Architecture")
                    appendLine()
                    appendLine("### 3. Folder structure")
                    appendLine("```text")
                    appendLine("src/\n├── main.py\n└── requirements.txt")
                    appendLine("```")
                    appendLine()
                    appendLine("### 4. Complete source code")
                    appendLine("```python // src/main.py")
                    appendLine("def run_service() -> None:")
                    appendLine("    print(\"Avelin Code Sample Preview — configure a provider key in Settings or enable Firebase AI Logic for live generation.\")")
                    appendLine("")
                    appendLine("if __name__ == \"__main__\":")
                    appendLine("    run_service()")
                    appendLine("```")
                    appendLine()
                    appendLine("### 5. Configuration files")
                    appendLine("```json // package.json")
                    appendLine("{\n  \"name\": \"codex-sample-preview\",\n  \"version\": \"1.0.0\"\n}")
                    appendLine("```")
                    appendLine()
                    appendLine("### 6. Installation instructions")
                    appendLine("Open **Settings -> Encrypted API Vault** to add an Anthropic, OpenAI, or OpenRouter key, or connect your **Codex Backend Proxy**.")
                    appendLine()
                    appendLine("### 7. Execution instructions")
                    appendLine("Select the configured provider in the top model selector and tap **Regenerate**.")
                    appendLine()
                    appendLine("### 8. Testing and troubleshooting")
                    appendLine("Verify network connectivity and check **Settings -> Usage & Diagnostics** if a provider returns an HTTP error.")
                } else {
                    appendLine("This is a labeled sample preview for `$modelId`. Configure Anthropic, OpenAI, OpenRouter, or a Backend Proxy in **Settings** for live streaming AI output.")
                }
            }
        }
    }
}
