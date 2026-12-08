package com.example

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.test.core.app.ApplicationProvider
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
import com.example.domain.model.ProjectFile
import com.example.domain.model.ProjectWorkspace
import com.example.domain.model.ProviderKeyStatus
import com.example.domain.model.RenderPreset
import com.example.domain.model.SkillMetadata
import com.example.domain.model.StreamEvent
import com.example.domain.model.TokenUsage
import com.example.domain.model.UsageStats
import com.example.domain.model.UserPreferences
import com.example.domain.model.WebSearchResult
import com.example.domain.repository.AiEngineRepository
import com.example.domain.repository.ProjectRepository
import com.example.domain.repository.SettingsRepository
import com.example.ui.studio.RenderStudioScreen
import com.example.ui.studio.RenderStudioViewModel
import com.example.ui.theme.CodexTheme
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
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
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = CodexApplication::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EmbeddedExecutionWorkstationTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var validator: AnimationSceneValidator
    private lateinit var svgCanvasRenderer: SvgAndCanvasRenderer
    private lateinit var stickmanRenderer: StickmanRenderer
    private lateinit var audioSynthesizer: AudioSynthesizer
    private lateinit var nodeRuntime: NodeJsSandboxRuntime
    private lateinit var resourceMonitor: ResourceMonitor
    private lateinit var mp4Verifier: Mp4Verifier
    private lateinit var executionManager: LocalExecutionManager
    private lateinit var skillsManager: SkillsManager

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        validator = AnimationSceneValidator()
        svgCanvasRenderer = SvgAndCanvasRenderer()
        stickmanRenderer = StickmanRenderer(svgCanvasRenderer)
        audioSynthesizer = AudioSynthesizer()
        nodeRuntime = NodeJsSandboxRuntime(context)
        resourceMonitor = ResourceMonitor(context)
        mp4Verifier = Mp4Verifier()
        val ffmpegEncoder = FfmpegVideoEncoder()
        val webViewCanvasRenderer = WebViewCanvasRenderer(context)
        val fakeProjectRepo = StubProjectRepository()
        val pipeline = VideoProductionPipeline(
            context = context,
            validator = validator,
            stickmanRenderer = stickmanRenderer,
            audioSynthesizer = audioSynthesizer,
            ffmpegEncoder = ffmpegEncoder,
            mp4Verifier = mp4Verifier,
            nodeRuntime = nodeRuntime,
            resourceMonitor = resourceMonitor
        )
        executionManager = LocalExecutionManager(
            context = context,
            nodeRuntime = nodeRuntime,
            ffmpegEncoder = ffmpegEncoder,
            svgAndCanvasRenderer = svgCanvasRenderer,
            webViewCanvasRenderer = webViewCanvasRenderer,
            resourceMonitor = resourceMonitor,
            validator = validator,
            productionPipeline = pipeline,
            projectRepository = fakeProjectRepo
        )
        skillsManager = SkillsManager(context, executionManager)
    }

    @Test
    fun `sandboxed QuickJS runtime executes script safely and blocks traversal and shell commands`() = runBlocking {
        val sandboxDir = File(context.cacheDir, "test_js_sandbox").apply {
            deleteRecursively()
            mkdirs()
        }

        // 1. Valid JS execution writing & reading inside confined workspace
        val okRes = nodeRuntime.executeApprovedScript(
            script = """
                console.log("hello from quickjs");
                fs.writeFileSync("notes/output.txt", "verified-42");
                const v = fs.readFileSync("notes/output.txt");
                return { value: v, ok: true };
            """.trimIndent(),
            workspaceDir = sandboxDir
        )
        assertTrue("Expected QuickJS script to succeed: ${okRes.errorMessage}", okRes.success)
        assertTrue(okRes.stdoutLogs.any { it.contains("hello from quickjs") })
        assertTrue(okRes.returnValue.contains("verified-42"))
        assertEquals("verified-42", File(sandboxDir, "notes/output.txt").readText())

        // 2. Shell command pattern must be blocked cleanly
        val shellBlocked = nodeRuntime.executeApprovedScript(
            script = "const cp = require('child_process'); cp.execSync('rm -rf /');",
            workspaceDir = sandboxDir
        )
        assertFalse(shellBlocked.success)
        assertTrue(shellBlocked.errorMessage.orEmpty().contains("prohibited", ignoreCase = true))

        // 3. Path traversal outside workspace must fail
        val traversalBlocked = nodeRuntime.executeApprovedScript(
            script = "fs.writeFileSync('../../outside.txt', 'bad');",
            workspaceDir = sandboxDir
        )
        assertFalse(traversalBlocked.success)
        assertTrue(traversalBlocked.errorMessage.orEmpty().contains("Path traversal blocked"))
    }

    @Test
    fun `10 second stickman animation workflow validates JSON, runs QuickJS keyframes, renders varied frames, and synthesizes WAV`() = runBlocking {
        val spec = validator.buildDefault10SecondStickmanSpec(
            prompt = "Two stickmen race and celebrate",
            preset = RenderPreset.PREVIEW_360P
        )
        val encodedJson = validator.encodeSpec(spec)
        val reParsed = validator.parseAndValidate(encodedJson).getOrThrow()
        assertEquals(10f, reParsed.durationSeconds, 0.01f)
        assertEquals(3, reParsed.scenes.size)
        assertEquals(0, reParsed.width % 2)
        assertEquals(0, reParsed.height % 2)

        // Execute QuickJS keyframe generator script on the spec
        val jsScript = """
            return __INPUT__;
        """.trimIndent()
        val jsOut = nodeRuntime.executeApprovedScript(
            script = jsScript,
            workspaceDir = File(context.cacheDir, "stickman_js_work"),
            inputJson = encodedJson
        )
        assertTrue("QuickJS keyframe script failed: ${jsOut.errorMessage}", jsOut.success)
        val validatedFromJs = validator.parseAndValidate(jsOut.returnValue).getOrThrow()
        assertEquals(3, validatedFromJs.scenes.size)

        // Render sample keyframes across Scene 1 (0.5s), Scene 2 (4.8s), Scene 3 (8.5s)
        val bmp1 = Bitmap.createBitmap(reParsed.width, reParsed.height, Bitmap.Config.ARGB_8888)
        val bmp2 = Bitmap.createBitmap(reParsed.width, reParsed.height, Bitmap.Config.ARGB_8888)
        val scene1 = stickmanRenderer.renderFrame(bmp1, validatedFromJs, 0.5f)
        val scene2 = stickmanRenderer.renderFrame(bmp2, validatedFromJs, 4.8f)
        assertNotEquals(scene1, scene2)

        val stream1 = ByteArrayOutputStream()
        val stream2 = ByteArrayOutputStream()
        bmp1.compress(Bitmap.CompressFormat.PNG, 90, stream1)
        bmp2.compress(Bitmap.CompressFormat.PNG, 90, stream2)
        assertTrue("Rendered frame PNG should be non-trivial size", stream1.size() > 1_000)
        assertFalse("Keyframes across scenes must visually differ", stream1.toByteArray().contentEquals(stream2.toByteArray()))
        bmp1.recycle()
        bmp2.recycle()

        // Synthesize 10-second 44.1kHz PCM WAV soundtrack + SFX
        val wavFile = File(context.cacheDir, "stickman_test_10s.wav")
        val allSfx = validatedFromJs.scenes.flatMap { it.sfxCues }
        audioSynthesizer.synthesizeSoundtrackWav(
            outputWav = wavFile,
            durationSeconds = validatedFromJs.durationSeconds,
            musicMood = validatedFromJs.musicMood,
            sfxCues = allSfx
        )
        assertTrue(wavFile.exists())
        // 10s * 44100 Hz * 2 bytes/sample + 44-byte RIFF/WAVE header = 882,044 bytes
        assertEquals(882_044L, wavFile.length())
        val header = wavFile.inputStream().use { it.readNBytes(12) }
        assertEquals("RIFF", String(header, 0, 4, Charsets.US_ASCII))
        assertEquals("WAVE", String(header, 8, 4, Charsets.US_ASCII))
    }

    @Test
    fun `skills manager starts completely empty and installs user skill zip with permission gating`() = runBlocking {
        File(context.filesDir, "installed_skills").deleteRecursively()
        val freshManager = SkillsManager(context, executionManager)
        assertTrue("Expected zero preinstalled skills", freshManager.loadAvailableSkills().isEmpty())

        val zipBytes = ByteArrayOutputStream().use { baos ->
            ZipOutputStream(baos).use { zos ->
                fun put(path: String, text: String) {
                    zos.putNextEntry(ZipEntry(path))
                    zos.write(text.toByteArray(Charsets.UTF_8))
                    zos.closeEntry()
                }
                put(
                    "SKILL.md",
                    """
                    ---
                    name: Kinetic Particle Tool
                    description: Builds particle presets
                    version: 1.2.0
                    command: particles
                    tools: [run_approved_js_script]
                    ---
                    # Kinetic Particle Tool
                    Generates 8 particles.
                    """.trimIndent()
                )
                put(
                    "scripts/generate_particles.js",
                    """
                    return { count: 8, status: "ok" };
                    """.trimIndent()
                )
            }
            baos.toByteArray()
        }

        val staged = freshManager.stageSkillZipStream("particles.zip", ByteArrayInputStream(zipBytes)).getOrThrow()
        assertTrue("Staged skill should not be installed until confirmed", freshManager.loadAvailableSkills().isEmpty())

        val installed = freshManager.confirmInstallStagedSkill(staged.stagingId, grantScriptPermission = true).getOrThrow()
        assertEquals("/particles", installed.slashCommand)
        assertEquals("1.2.0", installed.version)

        val toolResult = freshManager.invokeApprovedTool(
            skillId = installed.id,
            toolName = "run_approved_js_script",
            promptOrMarkup = ""
        )
        assertTrue("Expected approved skill script tool to succeed: ${toolResult.exceptionOrNull()}", toolResult.isSuccess)
        assertTrue(toolResult.getOrNull().orEmpty().contains("\"count\":8"))

        val denied = freshManager.invokeApprovedTool(
            skillId = installed.id,
            toolName = "arbitrary_shell_exec",
            promptOrMarkup = ""
        )
        assertTrue(denied.isFailure)
    }

    @Test
    fun `mp4 verifier distinguishes missing or empty files from valid ISO BMFF atom structure`() {
        val missing = mp4Verifier.verify(File(context.cacheDir, "does_not_exist.mp4"))
        assertFalse(missing.valid)

        // Construct minimal valid-structure ISO BMFF boxes (ftyp + moov + mdat > 1024 bytes)
        val syntheticBoxFile = File(context.cacheDir, "atom_structure_check.mp4")
        FileOutputStream(syntheticBoxFile).use { out ->
            fun writeBox(type: String, payloadSize: Int) {
                val total = 8 + payloadSize
                out.write((total ushr 24) and 0xFF)
                out.write((total ushr 16) and 0xFF)
                out.write((total ushr 8) and 0xFF)
                out.write(total and 0xFF)
                out.write(type.toByteArray(Charsets.US_ASCII))
                out.write(ByteArray(payloadSize))
            }
            writeBox("ftyp", 16)
            writeBox("moov", 64)
            writeBox("mdat", 1024)
        }
        val check = mp4Verifier.verify(syntheticBoxFile)
        assertTrue(check.hasFtypBox)
        assertTrue(check.hasMoovBox)
        assertTrue(check.hasMdatBox)
        assertTrue(check.valid)
    }

    @Test
    fun `render studio screen renders all three tabs and device telemetry cleanly`() {
        val fakeRepo = StubProjectRepository()
        val pipeline = VideoProductionPipeline(
            context, validator, stickmanRenderer, audioSynthesizer,
            FfmpegVideoEncoder(), mp4Verifier, nodeRuntime, resourceMonitor
        )
        val viewModel = RenderStudioViewModel(
            executionManager = executionManager,
            skillsManager = skillsManager,
            validator = validator,
            productionPipeline = pipeline,
            aiEngineRepository = StubAiEngine(),
            settingsRepository = StubSettingsRepository(),
            projectRepository = fakeRepo
        )

        composeRule.setContent {
            CodexTheme(themeMode = AppThemeMode.DARK) {
                RenderStudioScreen(onBack = {}, viewModel = viewModel)
            }
        }

        composeRule.onNodeWithTag("studio_prompt_input").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("video_studio_list").performScrollToIndex(1)
        composeRule.onNodeWithTag("render_mp4_button").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag("studio_tab_js").performClick()
        composeRule.onNodeWithTag("js_canvas_list").performScrollToIndex(0)
        composeRule.onNodeWithTag("run_js_sandbox_button").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag("studio_tab_skills").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("skills_runtime_list").assertIsDisplayed()

        val telemetry = resourceMonitor.captureSnapshot()
        assertTrue(telemetry.cpuCores >= 1)
        assertTrue(telemetry.totalStorageMb >= 1L)
    }

    private class StubProjectRepository : ProjectRepository {
        override fun observeProjects(): Flow<List<ProjectWorkspace>> = MutableStateFlow(emptyList())
        override fun observeProject(projectId: String): Flow<ProjectWorkspace?> = MutableStateFlow(null)
        override suspend fun createProject(name: String, description: String, primaryLanguage: String, systemInstructions: String): ProjectWorkspace =
            error("Unused")
        override suspend fun updateProject(project: ProjectWorkspace) = Unit
        override suspend fun deleteProject(projectId: String) = Unit
        override suspend fun addFilesToProject(projectId: String, files: List<ProjectFile>) = Unit
        override suspend fun removeFileFromProject(fileId: String) = Unit
    }

    private class StubAiEngine : AiEngineRepository {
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
            emit(StreamEvent.Completed("", TokenUsage(0, 0)))
        }
    }

    private class StubSettingsRepository : SettingsRepository {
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
}
