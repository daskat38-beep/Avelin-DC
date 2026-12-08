package com.example

import android.content.Context
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import com.example.data.ai.CodingPromptBuilder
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
import com.example.domain.model.AiProviderType
import com.example.domain.model.AppLanguage
import com.example.domain.model.AppThemeMode
import com.example.domain.model.AttachmentItem
import com.example.domain.model.ChatMessage
import com.example.domain.model.Conversation
import com.example.domain.model.ProjectFile
import com.example.domain.model.ProjectWorkspace
import com.example.domain.model.ProviderKeyStatus
import com.example.domain.model.SkillMetadata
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
import com.example.ui.chat.ChatScreen
import com.example.ui.chat.ChatViewModel
import com.example.ui.skills.SkillsStudioScreen
import com.example.ui.skills.SkillsStudioViewModel
import com.example.ui.theme.CodexTheme
import com.example.util.FileAttachmentProcessor
import com.example.util.ProjectZipExporter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = CodexApplication::class)
class UniversalSkillsEcosystemTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var executionManager: LocalExecutionManager
    private lateinit var skillsManager: SkillsManager

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        File(context.filesDir, "installed_skills").deleteRecursively()
        File(context.filesDir, "staging_skills").deleteRecursively()

        val validator = AnimationSceneValidator()
        val svgRenderer = SvgAndCanvasRenderer()
        val nodeRuntime = NodeJsSandboxRuntime(context)
        val resourceMonitor = ResourceMonitor(context)
        val ffmpeg = FfmpegVideoEncoder()
        val pipeline = VideoProductionPipeline(
            context, validator, StickmanRenderer(svgRenderer), AudioSynthesizer(),
            ffmpeg, Mp4Verifier(), nodeRuntime, resourceMonitor
        )
        executionManager = LocalExecutionManager(
            context, nodeRuntime, ffmpeg, svgRenderer, WebViewCanvasRenderer(context),
            resourceMonitor, validator, pipeline, FakeProjectRepository()
        )
        skillsManager = SkillsManager(context, executionManager)
    }

    private fun buildZipBytes(entries: Map<String, String>): ByteArray =
        ByteArrayOutputStream().use { baos ->
            ZipOutputStream(baos).use { zos ->
                entries.forEach { (path, content) ->
                    zos.putNextEntry(ZipEntry(path))
                    zos.write(content.toByteArray(Charsets.UTF_8))
                    zos.closeEntry()
                }
            }
            baos.toByteArray()
        }

    private fun createChatViewModel(aiRepo: AiEngineRepository): ChatViewModel = ChatViewModel(
        chatRepository = FakeChatRepository(),
        projectRepository = FakeProjectRepository(),
        settingsRepository = FakeSettingsRepository(),
        aiEngineRepository = aiRepo,
        webSearchRepository = FakeWebSearchRepository(),
        skillsManager = skillsManager,
        localExecutionManager = executionManager,
        fileProcessor = FileAttachmentProcessor(context),
        zipExporter = ProjectZipExporter(context)
    )

    @Test
    fun `1 and 2 fresh install plugin manager is completely empty and chat has zero slash commands`() {
        assertTrue(skillsManager.installedSkills.value.isEmpty())

        val skillsVm = SkillsStudioViewModel(skillsManager)
        composeRule.setContent {
            CodexTheme(themeMode = AppThemeMode.DARK) {
                SkillsStudioScreen(onBack = {}, viewModel = skillsVm)
            }
        }
        composeRule.onNodeWithTag("empty_skills_state").assertIsDisplayed()
        composeRule.onNodeWithText("No Skills Installed").assertIsDisplayed()
        composeRule.onNodeWithText("Upload a skill package to extend CODEX AI capabilities.").assertIsDisplayed()
        composeRule.onNodeWithTag("empty_upload_skill_button").assertIsDisplayed()
    }

    @Test
    fun `2b chat slash autocomplete shows nothing when zero skills are installed`() {
        val aiRepo = CapturingAiEngineRepository()
        val chatVm = createChatViewModel(aiRepo)
        chatVm.updateComposerText("/")
        composeRule.setContent {
            CodexTheme(themeMode = AppThemeMode.DARK) {
                ChatScreen(
                    onOpenWorkspaces = {},
                    onOpenSettings = {},
                    viewModel = chatVm
                )
            }
        }
        composeRule.onAllNodesWithText("/animasi").assertCountEquals(0)
        composeRule.onAllNodesWithText("/coding").assertCountEquals(0)
        assertTrue(chatVm.uiState.value.slashAutocompleteMatches.isEmpty())
    }

    @Test
    fun `3 and 4 upload zip stages real metadata without fabrication and registers dynamic slash command`() =
        runBlocking {
            // Minimal SKILL.md without author or version -> must NOT fabricate values
            val minimalMd = """
                # Simple Guide
                Follow clean modular design.
            """.trimIndent()
            val minimalStaged = skillsManager.stageSkillMarkdownText("SKILL.md", minimalMd).getOrThrow()
            assertEquals("Simple Guide", minimalStaged.detectedSkill.name)
            assertEquals("", minimalStaged.detectedSkill.version)
            assertEquals("", minimalStaged.detectedSkill.author)
            skillsManager.discardStagedSkill(minimalStaged.stagingId)

            // Full ZIP package with real metadata, scripts, assets, references, dependencies
            val animZip = buildZipBytes(
                mapOf(
                    "animasi-pack/SKILL.md" to """
                        ---
                        name: Animasi Studio
                        description: Panduan animasi karakter 2D dan keyframe JSON
                        version: 2.4.0
                        author: Studio Nusantara
                        command: animasi
                        runtimes: [quickjs, ffmpeg]
                        dependencies: [ffmpeg-kit]
                        ---
                        # Animasi Studio
                        Gunakan kamera pan dan stickman keyframes.
                    """.trimIndent(),
                    "animasi-pack/references/motion_rules.md" to "Selalu gunakan 24fps dan transisi smooth.",
                    "animasi-pack/scripts/build_motion.js" to "return { ok: true, frames: 240 };",
                    "animasi-pack/assets/logo.svg" to "<svg xmlns='http://www.w3.org/2000/svg'></svg>"
                )
            )

            val staged = skillsManager.stageSkillZipStream("animasi-pack.zip", ByteArrayInputStream(animZip)).getOrThrow()
            // Must NOT appear installed until confirmed
            assertTrue(skillsManager.installedSkills.value.isEmpty())
            assertEquals("Animasi Studio", staged.detectedSkill.name)
            assertEquals("Studio Nusantara", staged.detectedSkill.author)
            assertEquals("2.4.0", staged.detectedSkill.version)
            assertEquals("/animasi", staged.detectedSkill.slashCommand)
            assertTrue(staged.detectedSkill.referenceFiles.contains("motion_rules.md"))
            assertTrue(staged.detectedSkill.scriptFiles.contains("build_motion.js"))
            assertTrue(staged.detectedSkill.assetFiles.contains("logo.svg"))
            assertTrue(staged.detectedSkill.isCompatible)

            // Confirm installation
            val installed = skillsManager.confirmInstallStagedSkill(staged.stagingId, grantScriptPermission = false).getOrThrow()
            assertEquals("/animasi", installed.slashCommand)
            assertEquals(1, skillsManager.installedSkills.value.size)

            // Verify both original ZIP archive copy and extracted SKILL.md exist in persistent storage
            val skillDir = File(context.filesDir, "installed_skills/${installed.id}")
            assertTrue(File(skillDir, "original/animasi-pack.zip").exists())
            assertTrue(File(skillDir, "extracted/SKILL.md").exists())
            assertTrue(File(skillDir, "metadata.json").exists())
        }

    @Test
    fun `5 and 6 chat slash autocomplete attaches active skill instructions and uninstall removes command`() {
        val mainExecutor = Executors.newSingleThreadExecutor()
        val mainDispatcher = mainExecutor.asCoroutineDispatcher()
        Dispatchers.setMain(mainDispatcher)
        try {
            runBlocking {
                withTimeout(10_000L) {
                    val animZip = buildZipBytes(
                        mapOf(
                            "SKILL.md" to """
                                ---
                                name: Animasi
                                description: Membuat skrip dan scene animasi 2D
                                command: animasi
                                ---
                                # Animasi
                                Buat JSON scene stickman terstruktur.
                            """.trimIndent(),
                            "references/poses.txt" to "Supported poses: walk, run, jump, dance."
                        )
                    )
                    val musicZip = buildZipBytes(
                        mapOf(
                            "SKILL.md" to """
                                ---
                                name: Music Synth
                                description: Menambahkan SFX dan mood audio
                                command: music
                                ---
                                # Music Synth
                                Pilih mood ambient_pulse untuk latar musik.
                            """.trimIndent()
                        )
                    )

                    val s1 = skillsManager.stageSkillZipStream("animasi.zip", ByteArrayInputStream(animZip)).getOrThrow()
                    val installedAnim = skillsManager.confirmInstallStagedSkill(s1.stagingId).getOrThrow()
                    val s2 = skillsManager.stageSkillZipStream("music.zip", ByteArrayInputStream(musicZip)).getOrThrow()
                    val installedMusic = skillsManager.confirmInstallStagedSkill(s2.stagingId).getOrThrow()

                    val aiRepo = CapturingAiEngineRepository()
                    val chatVm = createChatViewModel(aiRepo)
                    val collector = launch(Dispatchers.Default) { chatVm.uiState.collect() }

                    try {
                        // Type "/" -> both dynamic skills appear in autocomplete
                        chatVm.updateComposerText("/")
                        val bothState = chatVm.uiState.first { it.slashAutocompleteMatches.size == 2 }
                        assertTrue(bothState.slashAutocompleteMatches.any { it.slashCommand == "/animasi" })
                        assertTrue(bothState.slashAutocompleteMatches.any { it.slashCommand == "/music" })

                        // Type "/ani" -> narrows to /animasi
                        chatVm.updateComposerText("/ani")
                        val filtered = chatVm.uiState.first {
                            it.slashAutocompleteMatches.size == 1 && it.slashAutocompleteMatches.first().slashCommand == "/animasi"
                        }
                        chatVm.selectAutocompleteSkill(filtered.slashAutocompleteMatches.first())

                        // Also add second skill (/music)
                        chatVm.updateComposerText("/mus")
                        val musicMatch = chatVm.uiState.first {
                            it.slashAutocompleteMatches.size == 1 && it.slashAutocompleteMatches.first().slashCommand == "/music"
                        }
                        chatVm.selectAutocompleteSkill(musicMatch.slashAutocompleteMatches.first())

                        val ready = chatVm.uiState.first { it.activeSkills.size == 2 }
                        assertEquals(listOf("Animasi", "Music Synth"), ready.activeSkills.map { it.name })

                        // Send prompt -> AI receives both active skills + CodingPromptBuilder builds SKILL.md & references
                        chatVm.updateComposerText("Buat video pendek dua karakter")
                        chatVm.sendMessage()
                        chatVm.uiState.first { !it.isGenerating && it.messages.size == 2 }

                        assertEquals(2, aiRepo.lastActiveSkills.size)
                        val systemPrompt = CodingPromptBuilder().buildSystemPrompt(
                            isCodingMode = true,
                            language = AppLanguage.INDONESIAN,
                            projectContext = null,
                            webSearchResults = emptyList(),
                            activeSkills = aiRepo.lastActiveSkills,
                            skillReferences = aiRepo.lastActiveSkills.associate { it.id to skillsManager.readSkillReferences(it.id) }
                        )
                        assertTrue(systemPrompt.contains("Buat JSON scene stickman terstruktur."))
                        assertTrue(systemPrompt.contains("Supported poses: walk, run, jump, dance."))
                        assertTrue(systemPrompt.contains("Pilih mood ambient_pulse untuk latar musik."))

                        // Disable /music -> typing "/" should omit /music
                        skillsManager.setSkillEnabled(installedMusic.id, false)
                        chatVm.updateComposerText("/")
                        val afterDisable = chatVm.uiState.first { state ->
                            state.slashAutocompleteMatches.size == 1 &&
                                state.slashAutocompleteMatches.first().id == installedAnim.id
                        }
                        assertEquals("/animasi", afterDisable.slashAutocompleteMatches.first().slashCommand)

                        // Uninstall /animasi -> command disappears completely
                        skillsManager.uninstallSkill(installedAnim.id).getOrThrow()
                        skillsManager.uninstallSkill(installedMusic.id).getOrThrow()
                        chatVm.updateComposerText("/")
                        val afterUninstall = chatVm.uiState.first { it.installedEnabledSkills.isEmpty() }
                        assertTrue(afterUninstall.slashAutocompleteMatches.isEmpty())
                    } finally {
                        collector.cancel()
                    }
                }
            }
        } finally {
            Dispatchers.resetMain()
            mainExecutor.shutdownNow()
        }
    }

    @Test
    fun `7 installed skill persists across SkillsManager restart`() = runBlocking {
        val zip = buildZipBytes(
            mapOf(
                "SKILL.md" to """
                    ---
                    name: Persist Check
                    description: Survives restart
                    version: 3.1.0
                    author: Codex QA
                    command: persist
                    ---
                    # Persist Check
                    Keep working after restart.
                """.trimIndent()
            )
        )
        val staged = skillsManager.stageSkillZipStream("persist.zip", ByteArrayInputStream(zip)).getOrThrow()
        skillsManager.confirmInstallStagedSkill(staged.stagingId, grantScriptPermission = true).getOrThrow()

        // Simulate fresh app process restart by constructing brand new SkillsManager against same context.filesDir
        val restartedManager = SkillsManager(context, executionManager)
        val loaded = restartedManager.installedSkills.value
        assertEquals(1, loaded.size)
        val skill = loaded.first()
        assertEquals("Persist Check", skill.name)
        assertEquals("/persist", skill.slashCommand)
        assertEquals("3.1.0", skill.version)
        assertEquals("Codex QA", skill.author)
        assertTrue(skill.scriptExecutionGranted)
        assertTrue(skill.instructionMarkdown.contains("Keep working after restart."))
    }

    @Test
    fun `8 and 9 security checks reject zip slip, gate script execution, and report missing python runtime honestly`() =
        runBlocking {
            // 1. Zip Slip path traversal MUST be rejected
            val evilZip = buildZipBytes(
                mapOf(
                    "SKILL.md" to "# Test",
                    "../../escape.txt" to "malicious"
                )
            )
            val evilResult = skillsManager.stageSkillZipStream("evil.zip", ByteArrayInputStream(evilZip))
            assertTrue(evilResult.isFailure)
            assertTrue(evilResult.exceptionOrNull() is SecurityException)

            // 2. Python skill MUST detect missing Python runtime honestly and refuse execution
            val pyZip = buildZipBytes(
                mapOf(
                    "SKILL.md" to """
                        ---
                        name: Python Analyzer
                        description: Requires python3
                        command: pycheck
                        runtimes: [python]
                        ---
                        # Python Analyzer
                    """.trimIndent(),
                    "requirements.txt" to "numpy==2.0.0",
                    "scripts/analyze.py" to "print('hello')"
                )
            )
            val pyStaged = skillsManager.stageSkillZipStream("py.zip", ByteArrayInputStream(pyZip)).getOrThrow()
            assertFalse(pyStaged.detectedSkill.isCompatible)
            assertTrue(pyStaged.detectedSkill.missingDependencies.any { it.contains("Python", ignoreCase = true) })
            val pyInstalled = skillsManager.confirmInstallStagedSkill(pyStaged.stagingId, grantScriptPermission = true).getOrThrow()
            val pyRun = skillsManager.runSkillScript(pyInstalled.id, "analyze.py")
            assertTrue(pyRun.isFailure)
            assertTrue(pyRun.exceptionOrNull()?.message.orEmpty().contains("Python", ignoreCase = true))

            // 3. JS script requires explicit user permission grant before running
            val jsZip = buildZipBytes(
                mapOf(
                    "SKILL.md" to """
                        ---
                        name: Safe JS Helper
                        description: Runs sandboxed JS
                        command: jshelp
                        ---
                        # Safe JS Helper
                    """.trimIndent(),
                    "scripts/calc.js" to "return { answer: 42 };"
                )
            )
            val jsStaged = skillsManager.stageSkillZipStream("jshelp.zip", ByteArrayInputStream(jsZip)).getOrThrow()
            val jsInstalled = skillsManager.confirmInstallStagedSkill(jsStaged.stagingId, grantScriptPermission = false).getOrThrow()

            val blockedBeforeGrant = skillsManager.runSkillScript(jsInstalled.id, "calc.js")
            assertTrue(blockedBeforeGrant.isFailure)
            assertTrue(blockedBeforeGrant.exceptionOrNull() is SecurityException)

            skillsManager.setScriptPermissionGranted(jsInstalled.id, true)
            val allowedAfterGrant = skillsManager.runSkillScript(jsInstalled.id, "calc.js")
            assertTrue("Expected JS execution to succeed: ${allowedAfterGrant.exceptionOrNull()}", allowedAfterGrant.isSuccess)
            assertTrue(allowedAfterGrant.getOrNull()?.returnValue.orEmpty().contains("42"))
        }

    private class CapturingAiEngineRepository : AiEngineRepository {
        var lastActiveSkills: List<SkillMetadata> = emptyList()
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
            lastActiveSkills = activeSkills
            emit(StreamEvent.Delta("Done"))
            emit(StreamEvent.Completed("Done", TokenUsage(10, 5)))
        }
    }

    private class FakeChatRepository : ChatRepository {
        private val conversations = MutableStateFlow<List<Conversation>>(emptyList())
        private val messages = MutableStateFlow<List<ChatMessage>>(emptyList())
        override fun observeConversations(query: String, includeArchived: Boolean): Flow<List<Conversation>> = conversations
        override fun observeProjectConversations(projectId: String): Flow<List<Conversation>> = conversations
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
            val c = Conversation(id ?: UUID.randomUUID().toString(), title, projectId, provider, modelId, isCodingMode, false, false, now, now)
            conversations.update { it + c }
            return c
        }
        override suspend fun updateConversationTitle(conversationId: String, title: String) = Unit
        override suspend fun updateConversationModel(conversationId: String, provider: AiProviderType, modelId: String) = Unit
        override suspend fun updateConversationCodingMode(conversationId: String, enabled: Boolean) = Unit
        override suspend fun togglePin(conversationId: String, pinned: Boolean) = Unit
        override suspend fun toggleArchive(conversationId: String, archived: Boolean) = Unit
        override suspend fun deleteConversation(conversationId: String) = Unit
        override suspend fun clearAllConversations() = Unit
        override suspend fun saveMessage(message: ChatMessage) {
            messages.update { it + message }
        }
        override suspend fun deleteMessagesAfter(conversationId: String, timestampExclusive: Long) = Unit
        override suspend fun updateMessage(message: ChatMessage) = Unit
    }

    private class FakeProjectRepository : ProjectRepository {
        override fun observeProjects(): Flow<List<ProjectWorkspace>> = MutableStateFlow(emptyList())
        override fun observeProject(projectId: String): Flow<ProjectWorkspace?> = MutableStateFlow(null)
        override suspend fun createProject(name: String, description: String, primaryLanguage: String, systemInstructions: String): ProjectWorkspace = error("Unused")
        override suspend fun updateProject(project: ProjectWorkspace) = Unit
        override suspend fun deleteProject(projectId: String) = Unit
        override suspend fun addFilesToProject(projectId: String, files: List<ProjectFile>) = Unit
        override suspend fun removeFileFromProject(fileId: String) = Unit
    }

    private class FakeSettingsRepository : SettingsRepository {
        override val preferences: Flow<UserPreferences> = MutableStateFlow(UserPreferences()).asStateFlow()
        override val keyStatus: Flow<ProviderKeyStatus> = MutableStateFlow(ProviderKeyStatus()).asStateFlow()
        override val usageStats: Flow<UsageStats> = MutableStateFlow(UsageStats()).asStateFlow()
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
