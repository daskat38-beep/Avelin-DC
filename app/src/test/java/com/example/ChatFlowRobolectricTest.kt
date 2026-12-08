package com.example

import android.content.Context
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ApplicationProvider
import com.example.domain.model.AiProviderType
import com.example.domain.model.AppLanguage
import com.example.domain.model.AppThemeMode
import com.example.domain.model.AttachmentItem
import com.example.domain.model.ChatMessage
import com.example.domain.model.Conversation
import com.example.domain.model.ExecutionJobState
import com.example.domain.model.ProjectFile
import com.example.domain.model.ProjectWorkspace
import com.example.domain.model.ProviderKeyStatus
import com.example.domain.model.StreamEvent
import com.example.domain.model.TokenUsage
import com.example.domain.model.UsageStats
import com.example.domain.model.UserPreferences
import com.example.domain.model.WebSearchResult
import com.example.domain.repository.AiEngineRepository
import com.example.domain.repository.ChatRepository
import com.example.domain.repository.ProjectRepository
import com.example.domain.repository.SettingsRepository
import com.example.domain.repository.WebSearchRepository
import com.example.data.animation.AnimationSceneValidator
import com.example.data.animation.AudioSynthesizer
import com.example.data.animation.StickmanRenderer
import com.example.data.animation.VideoProductionPipeline
import com.example.data.runtime.FfmpegVideoEncoder
import com.example.data.runtime.LocalExecutionManager
import com.example.data.runtime.Mp4Verifier
import com.example.data.runtime.NodeJsSandboxRuntime
import com.example.data.runtime.ResourceMonitor
import com.example.data.runtime.SvgAndCanvasRenderer
import com.example.data.runtime.WebViewCanvasRenderer
import com.example.data.skills.SkillsManager
import com.example.domain.model.SkillMetadata
import com.example.ui.chat.ChatScreen
import com.example.ui.chat.ChatViewModel
import com.example.ui.theme.CodexTheme
import com.example.util.FileAttachmentProcessor
import com.example.util.ProjectZipExporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID
import java.util.concurrent.Executors

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = CodexApplication::class)
class ChatFlowRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var fakeChatRepository: FakeChatRepository
    private lateinit var fakeAiEngine: FakeAiEngineRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        fakeChatRepository = FakeChatRepository()
        fakeAiEngine = FakeAiEngineRepository()
    }

    private fun createViewModel(): ChatViewModel {
        val validator = AnimationSceneValidator()
        val svgRenderer = SvgAndCanvasRenderer()
        val nodeRuntime = NodeJsSandboxRuntime(context)
        val resourceMonitor = ResourceMonitor(context)
        val ffmpeg = FfmpegVideoEncoder()
        val pipeline = VideoProductionPipeline(
            context, validator, StickmanRenderer(svgRenderer), AudioSynthesizer(),
            ffmpeg, Mp4Verifier(), nodeRuntime, resourceMonitor
        )
        val executionManager = LocalExecutionManager(
            context, nodeRuntime, ffmpeg, svgRenderer, WebViewCanvasRenderer(context),
            resourceMonitor, validator, pipeline, FakeProjectRepository()
        )
        val skillsManager = SkillsManager(context, executionManager)
        return ChatViewModel(
            chatRepository = fakeChatRepository,
            projectRepository = FakeProjectRepository(),
            settingsRepository = FakeSettingsRepository(),
            aiEngineRepository = fakeAiEngine,
            webSearchRepository = FakeWebSearchRepository(),
            skillsManager = skillsManager,
            localExecutionManager = executionManager,
            fileProcessor = FileAttachmentProcessor(context),
            zipExporter = ProjectZipExporter(context)
        )
    }

    private fun runWithBackgroundMain(block: suspend (ChatViewModel) -> Unit) {
        val mainExecutor = Executors.newSingleThreadExecutor()
        val mainDispatcher = mainExecutor.asCoroutineDispatcher()
        Dispatchers.setMain(mainDispatcher)
        try {
            val vm = createViewModel()
            runBlocking {
                withTimeout(10_000L) {
                    val uiCollector = launch(Dispatchers.Default) { vm.uiState.collect() }
                    try {
                        vm.uiState.first { it.activeConversationId != null }
                        block(vm)
                    } finally {
                        uiCollector.cancel()
                    }
                }
            }
        } finally {
            Dispatchers.resetMain()
            mainExecutor.shutdownNow()
        }
    }

    @Test
    fun `scenario 1 open new chat screen is clean without welcome dashboard`() {
        val viewModel = createViewModel()
        composeRule.setContent {
            CodexTheme(themeMode = AppThemeMode.DARK) {
                ChatScreen(
                    onOpenWorkspaces = {},
                    onOpenSettings = {},
                    viewModel = viewModel
                )
            }
        }

        composeRule.onNodeWithTag("empty_chat_area").assertIsDisplayed()
        composeRule.onNodeWithTag("model_selector_pill").assertIsDisplayed()
        composeRule.onNodeWithTag("message_input").assertIsDisplayed()
        composeRule.onNodeWithTag("attach_button").assertIsDisplayed()
        composeRule.onNodeWithTag("coding_mode_chip").assertIsDisplayed()
        composeRule.onNodeWithTag("web_search_chip").assertIsDisplayed()
        composeRule.onNodeWithTag("voice_input_button").assertIsDisplayed()
        composeRule.onNodeWithTag("send_button").assertIsDisplayed()

        // Ensure introductory welcome dashboard and starter prompts are completely removed
        composeRule.onAllNodesWithText("What are we engineering today?").assertCountEquals(0)
        composeRule.onAllNodesWithText("Build a complete FastAPI + SQLite REST API with JWT Auth and Dockerfile")
            .assertCountEquals(0)
        assertEquals(0, fakeAiEngine.callCount)
    }

    @Test
    fun `scenario 2 send message streams smoothly and persists assistant response`() =
        runWithBackgroundMain { viewModel ->
            fakeAiEngine.chunks = listOf("Smooth ", "streaming ", "response ", "complete.")
            fakeAiEngine.chunkDelayMs = 15L

            viewModel.updateComposerText("Explain Kotlin flows")
            viewModel.sendMessage()

            val completedState = viewModel.uiState.first { state ->
                !state.isGenerating &&
                    state.messages.size == 2 &&
                    state.messages.last().content == "Smooth streaming response complete."
            }
            assertEquals("Explain Kotlin flows", completedState.messages[0].content)
            assertEquals("Smooth streaming response complete.", completedState.messages[1].content)
            assertEquals("", viewModel.streamingState.value.text)
        }

    @Test
    fun `scenario 3 stop generation halts stream immediately and resets generating flags`() =
        runWithBackgroundMain { viewModel ->
            fakeAiEngine.chunks = listOf("First part ", "second part ")
            fakeAiEngine.hangAfterChunks = true

            viewModel.updateComposerText("Start long answer")
            viewModel.sendMessage()

            viewModel.uiState.first { it.isGenerating && it.streamingMessageId != null }
            viewModel.streamingState.first { it.text.isNotEmpty() }

            viewModel.stopGeneration()

            assertEquals("", viewModel.streamingState.value.text)
            assertFalse(viewModel.streamingState.value.isStreaming)

            val updated = viewModel.uiState.first { !it.isGenerating && it.messages.size == 2 }
            assertFalse(updated.isGenerating)
            assertEquals(null, updated.streamingMessageId)
            assertTrue(updated.messages[1].content.contains("First part "))
        }

    @Test
    fun `scenario 4 and 5 open new chat during generation prevents leak and restores old chat`() =
        runWithBackgroundMain { viewModel ->
            fakeAiEngine.chunks = listOf("Conversation A response chunk ")
            fakeAiEngine.hangAfterChunks = true

            val convAId = viewModel.uiState.value.activeConversationId!!
            viewModel.updateComposerText("Prompt for conversation A")
            viewModel.sendMessage()

            viewModel.uiState.first { it.isGenerating }
            viewModel.streamingState.first { it.text.isNotEmpty() }

            // Open New Chat mid-stream
            viewModel.startNewChat()

            val newChatState = viewModel.uiState.first {
                it.activeConversationId != convAId && it.messages.isEmpty()
            }
            assertNotEquals(convAId, newChatState.activeConversationId)
            assertTrue(newChatState.messages.isEmpty())
            assertFalse(newChatState.isGenerating)
            assertEquals("", viewModel.streamingState.value.text)

            // Wait to confirm no stale chunks leak into the new chat
            delay(80L)
            assertTrue(viewModel.uiState.value.messages.isEmpty())
            assertEquals("", viewModel.streamingState.value.text)

            // Scenario 5: Re-open old conversation A and verify messages are restored
            viewModel.selectConversation(convAId)
            val restored = viewModel.uiState.first {
                it.activeConversationId == convAId && it.messages.size == 2
            }
            assertEquals("Prompt for conversation A", restored.messages[0].content)
            assertTrue(restored.messages[1].content.contains("Conversation A response chunk"))
        }

    @Test
    fun `scenario 6 multiple conversations maintain completely independent histories`() =
        runWithBackgroundMain { viewModel ->
            fakeAiEngine.hangAfterChunks = false

            // Conversation 1
            fakeAiEngine.chunks = listOf("Answer One")
            val conv1Id = viewModel.uiState.value.activeConversationId!!
            viewModel.updateComposerText("Question One")
            viewModel.sendMessage()
            viewModel.uiState.first { !it.isGenerating && it.messages.size == 2 }

            // New Chat -> Conversation 2
            viewModel.startNewChat()
            val conv2Id = viewModel.uiState.first {
                it.activeConversationId != conv1Id && it.messages.isEmpty()
            }.activeConversationId!!
            fakeAiEngine.chunks = listOf("Answer Two")
            viewModel.updateComposerText("Question Two")
            viewModel.sendMessage()
            val conv2State = viewModel.uiState.first {
                !it.isGenerating && it.activeConversationId == conv2Id && it.messages.size == 2
            }
            assertEquals("Question Two", conv2State.messages[0].content)
            assertEquals("Answer Two", conv2State.messages[1].content)

            // Switch back to Conversation 1 and check history isolation
            viewModel.selectConversation(conv1Id)
            val conv1State = viewModel.uiState.first {
                it.activeConversationId == conv1Id && it.messages.size == 2
            }
            assertEquals("Question One", conv1State.messages[0].content)
            assertEquals("Answer One", conv1State.messages[1].content)
            assertEquals(2, conv1State.conversations.size)
        }

    @Test
    fun `scenario 7 thinking indicator switches to progressive markdown and code with blinking cursor and removes cursor when done`() {
        val showStreaming = androidx.compose.runtime.mutableStateOf(true)
        val streamingText = androidx.compose.runtime.mutableStateOf("")

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CodexTheme(themeMode = AppThemeMode.DARK) {
                if (showStreaming.value && streamingText.value.isEmpty()) {
                    com.example.ui.chat.ThinkingDotsIndicator()
                } else {
                    com.example.ui.components.MarkdownMessageView(
                        markdown = streamingText.value,
                        isStreaming = showStreaming.value
                    )
                }
            }
        }
        composeRule.mainClock.advanceTimeByFrame()

        composeRule.onNodeWithTag("thinking_indicator").assertIsDisplayed()

        // First token arrives: ThinkingDotsIndicator disappears, text + blinking cursor "▍" appears
        streamingText.value = "Hello streaming "
        composeRule.mainClock.advanceTimeBy(120L)
        composeRule.onAllNodesWithText("Thinking").assertCountEquals(0)
        composeRule.onAllNodesWithText("Hello streaming ▍", substring = true).assertCountEquals(1)

        // Progressive code block arrives during streaming without losing indentation or syntax highlighting
        streamingText.value = "Hello streaming \n\n```kotlin\nfun greet() {\n    println(\"hi\")\n}"
        composeRule.mainClock.advanceTimeBy(180L)
        composeRule.onAllNodesWithText("    println(\"hi\")", substring = true).assertCountEquals(1)
        composeRule.onAllNodesWithText("▍", substring = true).assertCountEquals(1)

        // Generation completes: blinking cursor disappears cleanly
        streamingText.value = "Hello streaming world.\n\n```kotlin\nfun greet() {\n    println(\"hi\")\n}\n```"
        showStreaming.value = false
        composeRule.mainClock.advanceTimeBy(120L)
        composeRule.onAllNodesWithText("Hello streaming world.").assertCountEquals(1)
        composeRule.onAllNodesWithText("▍", substring = true).assertCountEquals(0)
    }

    @Test
    fun `scenario 8 regenerate replaces previous assistant message using natural streaming`() =
        runWithBackgroundMain { viewModel ->
            fakeAiEngine.chunks = listOf("First draft answer")
            viewModel.updateComposerText("Write a Kotlin greeting")
            viewModel.sendMessage()

            val initial = viewModel.uiState.first { !it.isGenerating && it.messages.size == 2 }
            val assistantMsg = initial.messages[1]
            assertEquals("First draft answer", assistantMsg.content)

            fakeAiEngine.chunks = listOf("Regenerated ", "better answer.")
            viewModel.regenerateLastResponse(assistantMsg)

            val regenerated = viewModel.uiState.first { state ->
                !state.isGenerating &&
                    state.messages.size == 2 &&
                    state.messages[1].content == "Regenerated better answer."
            }
            assertEquals("Write a Kotlin greeting", regenerated.messages[0].content)
            assertEquals("Regenerated better answer.", regenerated.messages[1].content)
            assertFalse(viewModel.streamingState.value.isStreaming)
        }

    @Test
    fun `scenario 9 model selector sheet shows only configured model names without api controls`() {
        val configured = listOf(
            com.example.domain.model.AiModelSpec(
                id = "aragon",
                displayName = "aragon",
                provider = AiProviderType.CUSTOM_OPENAI,
                contextWindow = "",
                bestFor = ""
            ),
            com.example.domain.model.AiModelSpec(
                id = "combo-gratis",
                displayName = "combo-gratis",
                provider = AiProviderType.CUSTOM_OPENAI,
                contextWindow = "",
                bestFor = ""
            )
        )

        composeRule.setContent {
            CodexTheme(themeMode = AppThemeMode.DARK) {
                com.example.ui.components.ModelSelectorSheet(
                    configuredModels = configured,
                    currentProvider = AiProviderType.CUSTOM_OPENAI,
                    currentModelId = "aragon",
                    onSelectModel = { _, _ -> },
                    onDismiss = {}
                )
            }
        }

        composeRule.onNodeWithTag("model_option_aragon").assertIsDisplayed()
        composeRule.onNodeWithTag("model_option_combo-gratis").assertIsDisplayed()
        composeRule.onAllNodesWithText("aragon").assertCountEquals(1)
        composeRule.onAllNodesWithText("combo-gratis").assertCountEquals(1)

        // Ensure API key controls, provider filter chips, Gemini fallback, and custom model input are NOT rendered
        composeRule.onAllNodesWithText("Keys").assertCountEquals(0)
        composeRule.onAllNodesWithText("Google Gemini").assertCountEquals(0)
        composeRule.onAllNodesWithText("Anthropic Claude").assertCountEquals(0)
        composeRule.onAllNodesWithText("Custom Model ID").assertCountEquals(0)
        composeRule.onAllNodesWithText("Gemini 4 Hydrogen").assertCountEquals(0)
    }

    @Test
    fun `scenario 10 gemini model discovery parses generateContent gemini models and skips embeddings`() {
        val sampleJson = """
            {
              "models": [
                {
                  "name": "models/gemini-2.5-flash",
                  "supportedGenerationMethods": ["generateContent", "countTokens"]
                },
                {
                  "name": "models/gemini-2.5-pro",
                  "supportedGenerationMethods": ["generateContent"]
                },
                {
                  "name": "models/gemini-embedding-001",
                  "supportedGenerationMethods": ["embedContent"]
                },
                {
                  "name": "models/text-embedding-004",
                  "supportedGenerationMethods": ["embedContent"]
                }
              ]
            }
        """.trimIndent()
        val provider = com.example.data.ai.GeminiApiProvider(
            okHttpClient = okhttp3.OkHttpClient(),
            sseStreamClient = com.example.data.network.sse.SseStreamClient(okhttp3.OkHttpClient()),
            promptBuilder = com.example.data.ai.CodingPromptBuilder()
        )
        val parsed = provider.parseAvailableGeminiModels(sampleJson)
        assertEquals(listOf("gemini-2.5-flash", "gemini-2.5-pro"), parsed)
    }

    @Test
    fun `scenario 11 renderMessageVideo triggers inline chat video render without leaving chat screen`() = runWithBackgroundMain { vm ->
        val sampleSpecJson = """
            ```json
            {
              "title": "Stickman Wave",
              "fps": 12,
              "width": 640,
              "height": 360,
              "scenes": [
                {
                  "id": "scene_1",
                  "durationSec": 2.0,
                  "backgroundColor": "#111827",
                  "caption": "Hello Stickman",
                  "stickmen": [
                    { "id": "hero", "startX": 0.5, "startY": 0.65, "action": "WAVE" }
                  ]
                }
              ]
            }
            ```
        """.trimIndent()
        vm.renderMessageVideo(messageId = "msg-inline-1", rawContent = sampleSpecJson)
        val inline = vm.inlineRenderState.first { it.activeMessageId == "msg-inline-1" }
        assertEquals("msg-inline-1", inline.activeMessageId)
        assertTrue(
            inline.progress.state in setOf(
                ExecutionJobState.VALIDATING,
                ExecutionJobState.SCRIPTING,
                ExecutionJobState.RENDERING_FRAMES,
                ExecutionJobState.SYNTHESIZING_AUDIO,
                ExecutionJobState.ENCODING_MP4,
                ExecutionJobState.COMPLETED,
                ExecutionJobState.FAILED
            )
        )
        vm.cancelMessageVideoRender()
    }

    @Test
    fun `scenario 12 validator extracts second scenes block with flexible skill fields and skips unrelated code block`() {
        val validator = AnimationSceneValidator()
        val aiResponseWithCodeAndScene = """
            Berikut preview kode pendukung dari skill Anda:
            ```javascript
            const preview = { theme: "cyber" };
            console.log(preview);
            ```
            Dan berikut spesifikasi video untuk dirender:
            ```json
            {
              "title": "Petualangan Si Kancil",
              "duration": 6.0,
              "scenes": [
                {
                  "name": "Hutan Pagi",
                  "durationSec": 3.0,
                  "backgroundColor": "#0F291E",
                  "caption": "Kancil berjalan di hutan",
                  "actors": [
                    { "name": "Kancil", "color": "#F59E0B", "x": 0.25, "action": "walk" }
                  ],
                  "svgOverlays": [
                    { "id": "pohon", "src": "assets/tree.svg", "xNorm": 0.8, "yNorm": 0.5 }
                  ]
                },
                {
                  "name": "Lompat Sungai",
                  "durationSec": 3.0,
                  "backgroundColor": "#102A43",
                  "caption": "Kancil melompat riang!",
                  "actors": [
                    { "name": "Kancil", "color": "#F59E0B", "startX": 0.3, "endX": 0.8, "pose": "jump" }
                  ]
                }
              ]
            }
            ```
        """.trimIndent()

        val spec = validator.parseAndValidate(aiResponseWithCodeAndScene).getOrThrow()
        assertEquals("Petualangan Si Kancil", spec.title)
        assertEquals(6.0f, spec.durationSeconds, 0.05f)
        assertEquals(2, spec.scenes.size)
        assertEquals("Hutan Pagi", spec.scenes[0].name)
        assertEquals(0f, spec.scenes[0].startSec, 0.01f)
        assertEquals(3.0f, spec.scenes[0].endSec, 0.01f)
        assertEquals(3.0f, spec.scenes[1].startSec, 0.01f)
        assertEquals(6.0f, spec.scenes[1].endSec, 0.01f)
        assertEquals("Kancil", spec.scenes[0].stickmen.first().label)
        assertEquals("#F59E0B", spec.scenes[0].stickmen.first().colorHex)
        assertEquals("walk", spec.scenes[0].stickmen.first().poseStart)
        assertEquals("Kancil berjalan di hutan", spec.scenes[0].subtitles.first().text)
        assertEquals("assets/tree.svg", spec.scenes[0].svgOverlays.first().svgMarkup)
    }

    private class FakeChatRepository : ChatRepository {
        private val conversations = MutableStateFlow<List<Conversation>>(emptyList())
        private val messages = MutableStateFlow<List<ChatMessage>>(emptyList())

        override fun observeConversations(query: String, includeArchived: Boolean): Flow<List<Conversation>> =
            conversations.map { list ->
                list.filter { includeArchived || !it.isArchived }
                    .filter { query.isBlank() || it.title.contains(query, ignoreCase = true) }
                    .sortedByDescending { it.updatedAt }
            }

        override fun observeProjectConversations(projectId: String): Flow<List<Conversation>> =
            conversations.map { list -> list.filter { it.projectId == projectId } }

        override fun observeConversation(conversationId: String): Flow<Conversation?> =
            conversations.map { list -> list.firstOrNull { it.id == conversationId } }

        override fun observeMessages(conversationId: String): Flow<List<ChatMessage>> =
            messages.map { list -> list.filter { it.conversationId == conversationId }.sortedBy { it.createdAt } }

        override suspend fun createConversation(
            title: String,
            projectId: String?,
            provider: AiProviderType,
            modelId: String,
            isCodingMode: Boolean,
            id: String?
        ): Conversation {
            val now = System.currentTimeMillis()
            val created = Conversation(
                id = id ?: UUID.randomUUID().toString(),
                title = title.ifBlank { "New Conversation" },
                projectId = projectId,
                provider = provider,
                modelId = modelId,
                isCodingMode = isCodingMode,
                createdAt = now,
                updatedAt = now
            )
            conversations.update { it + created }
            return created
        }

        override suspend fun updateConversationTitle(conversationId: String, title: String) {
            conversations.update { list ->
                list.map { if (it.id == conversationId) it.copy(title = title) else it }
            }
        }

        override suspend fun updateConversationModel(conversationId: String, provider: AiProviderType, modelId: String) = Unit
        override suspend fun updateConversationCodingMode(conversationId: String, enabled: Boolean) = Unit
        override suspend fun togglePin(conversationId: String, pinned: Boolean) = Unit
        override suspend fun toggleArchive(conversationId: String, archived: Boolean) = Unit
        override suspend fun deleteConversation(conversationId: String) {
            conversations.update { list -> list.filterNot { it.id == conversationId } }
            messages.update { list -> list.filterNot { it.conversationId == conversationId } }
        }

        override suspend fun clearAllConversations() {
            conversations.value = emptyList()
            messages.value = emptyList()
        }

        override suspend fun saveMessage(message: ChatMessage) {
            messages.update { list -> list.filterNot { it.id == message.id } + message }
        }

        override suspend fun deleteMessagesAfter(conversationId: String, timestampExclusive: Long) {
            messages.update { list ->
                list.filterNot { it.conversationId == conversationId && it.createdAt > timestampExclusive }
            }
        }

        override suspend fun updateMessage(message: ChatMessage) {
            messages.update { list -> list.map { if (it.id == message.id) message else it } }
        }
    }

    private class FakeAiEngineRepository : AiEngineRepository {
        var chunks: List<String> = listOf("Ok")
        var chunkDelayMs: Long = 5L
        var hangAfterChunks: Boolean = false
        var callCount: Int = 0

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
            callCount++
            val sb = StringBuilder()
            for (chunk in chunks) {
                delay(chunkDelayMs)
                sb.append(chunk)
                emit(StreamEvent.Delta(chunk))
            }
            if (hangAfterChunks) {
                delay(10_000L)
            }
            emit(StreamEvent.Completed(sb.toString(), TokenUsage(12, 8)))
        }
    }

    private class FakeProjectRepository : ProjectRepository {
        override fun observeProjects(): Flow<List<ProjectWorkspace>> = MutableStateFlow(emptyList())
        override fun observeProject(projectId: String): Flow<ProjectWorkspace?> = MutableStateFlow(null)
        override suspend fun createProject(
            name: String,
            description: String,
            primaryLanguage: String,
            systemInstructions: String
        ): ProjectWorkspace = error("Unused in test")
        override suspend fun updateProject(project: ProjectWorkspace) = Unit
        override suspend fun deleteProject(projectId: String) = Unit
        override suspend fun addFilesToProject(projectId: String, files: List<ProjectFile>) = Unit
        override suspend fun removeFileFromProject(fileId: String) = Unit
    }

    private class FakeSettingsRepository : SettingsRepository {
        private val prefs = MutableStateFlow(UserPreferences())
        override val preferences: Flow<UserPreferences> = prefs.asStateFlow()
        override val keyStatus: Flow<ProviderKeyStatus> = MutableStateFlow(ProviderKeyStatus())
        override val usageStats: Flow<UsageStats> = MutableStateFlow(UsageStats())
        override suspend fun setProviderAndModel(provider: AiProviderType, modelId: String) = Unit
        override suspend fun setThemeMode(mode: AppThemeMode) = Unit
        override suspend fun setLanguage(language: AppLanguage) = Unit
        override suspend fun setCodingModeDefault(enabled: Boolean) = Unit
        override suspend fun setWebSearchDefault(enabled: Boolean) = Unit
        override suspend fun setStreamResponses(enabled: Boolean) = Unit
        override suspend fun setShowTokenUsage(enabled: Boolean) = Unit
        override suspend fun setTemperature(temperature: Float) = Unit
        override suspend fun setBackendProxyUrl(url: String) = Unit
        override suspend fun setCustomOpenAiConfig(baseUrl: String, modelId: String) = Unit
        override suspend fun saveApiKey(provider: AiProviderType, apiKey: String) = Unit
        override fun getApiKey(provider: AiProviderType): String? = null
        override suspend fun clearApiKey(provider: AiProviderType) = Unit
        override suspend fun recordUsage(provider: AiProviderType, promptTokens: Int, completionTokens: Int) = Unit
        override suspend fun resetUsageStats() = Unit
    }

    private class FakeWebSearchRepository : WebSearchRepository {
        override suspend fun search(query: String, maxResults: Int): List<WebSearchResult> = emptyList()
    }
}
