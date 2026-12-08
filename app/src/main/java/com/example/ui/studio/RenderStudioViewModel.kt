package com.example.ui.studio

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.animation.AnimationSceneValidator
import com.example.data.animation.VideoProductionPipeline
import com.example.data.runtime.LocalExecutionManager
import com.example.data.skills.SkillsManager
import com.example.domain.model.AppLanguage
import com.example.domain.model.DeviceResourceSnapshot
import com.example.domain.model.ExecutionJobState
import com.example.domain.model.ProjectWorkspace
import com.example.domain.model.RenderPreset
import com.example.domain.model.RenderProgressSnapshot
import com.example.domain.model.RuntimeCapabilityStatus
import com.example.domain.model.SandboxExecutionResult
import com.example.domain.model.SkillMetadata
import com.example.domain.model.StreamEvent
import com.example.domain.repository.AiEngineRepository
import com.example.domain.repository.ProjectRepository
import com.example.domain.repository.SettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject

data class RenderStudioUiState(
    val promptText: String = "A red and cyan stickman meet, sprint, jump together, and celebrate coding locally on Android",
    val selectedPreset: RenderPreset = RenderPreset.PREVIEW_360P,
    val sceneJsonText: String = "",
    val sceneValidationMessage: String? = "Ready (10.0s default stickman scene)",
    val isGeneratingSceneAi: Boolean = false,
    val renderProgress: RenderProgressSnapshot = RenderProgressSnapshot(),
    val resources: DeviceResourceSnapshot? = null,
    val capabilities: List<RuntimeCapabilityStatus> = emptyList(),
    val skills: List<SkillMetadata> = emptyList(),
    val workspaces: List<ProjectWorkspace> = emptyList(),
    val selectedWorkspaceId: String? = null,
    val jsScriptInput: String = """
        // Runs in embedded QuickJS Android sandbox (Node-compat fs, path, console)
        console.log("Running on", process.platform, process.arch);
        fs.writeFileSync("hello_avelin.txt", "Local Android execution verified!");
        const content = fs.readFileSync("hello_avelin.txt");
        return { message: content, files: fs.readdirSync() };
    """.trimIndent(),
    val jsResult: SandboxExecutionResult? = null,
    val previewMode: String = "svg", // "svg" or "html"
    val markupInput: String = "",
    val renderedPreviewBitmap: Bitmap? = null,
    val logs: List<String> = emptyList()
)

sealed interface StudioUiEffect {
    data class ShowMessage(val message: String) : StudioUiEffect
    data class LaunchShareIntent(val intent: Intent) : StudioUiEffect
}

@HiltViewModel
class RenderStudioViewModel @Inject constructor(
    private val executionManager: LocalExecutionManager,
    private val skillsManager: SkillsManager,
    private val validator: AnimationSceneValidator,
    private val productionPipeline: VideoProductionPipeline,
    private val aiEngineRepository: AiEngineRepository,
    private val settingsRepository: SettingsRepository,
    private val projectRepository: ProjectRepository
) : ViewModel() {

    private val _local = MutableStateFlow(
        RenderStudioUiState(
            sceneJsonText = validator.encodeSpec(
                validator.buildDefault10SecondStickmanSpec(
                    "A red and cyan stickman meet, sprint, jump together, and celebrate coding locally on Android",
                    RenderPreset.PREVIEW_360P
                )
            ),
            markupInput = """
                <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 240 240">
                  <rect width="240" height="240" rx="28" fill="#141824"/>
                  <circle cx="120" cy="120" r="78" fill="#E4845F" fill-opacity="0.22" stroke="#E4845F" stroke-width="5"/>
                  <path d="M120 56 L136 98 L182 102 L146 132 L158 178 L120 152 L82 178 L94 132 L58 102 L104 98 Z" fill="#6DB7C9"/>
                </svg>
            """.trimIndent()
        )
    )

    private val _effects = MutableSharedFlow<StudioUiEffect>()
    val effects = _effects.asSharedFlow()

    private var aiSceneJob: Job? = null

    val uiState: StateFlow<RenderStudioUiState> = combine(
        _local,
        executionManager.renderProgress,
        executionManager.executionLogs,
        projectRepository.observeProjects()
    ) { local, progress, logs, projects ->
        local.copy(
            renderProgress = progress,
            logs = logs,
            workspaces = projects
        )
    }.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5000),
        _local.value
    )

    init {
        refreshSystemDiagnostics()
        viewModelScope.launch {
            skillsManager.installedSkills.collect { loadedSkills ->
                _local.update { it.copy(skills = loadedSkills) }
            }
        }
    }

    fun applyInitialContext(initialPrompt: String?, initialJson: String?) {
        if (!initialPrompt.isNullOrBlank()) {
            updatePrompt(initialPrompt)
        }
        if (!initialJson.isNullOrBlank()) {
            val parsed = validator.parseAndValidate(initialJson)
            if (parsed.isSuccess) {
                val spec = parsed.getOrThrow()
                _local.update {
                    it.copy(
                        sceneJsonText = validator.encodeSpec(spec),
                        sceneValidationMessage = "Loaded valid scene '${spec.title}' (${spec.scenes.size} scenes)"
                    )
                }
            }
        }
    }

    fun refreshSystemDiagnostics() {
        val res = executionManager.getDeviceResources()
        val caps = executionManager.getRuntimeCapabilities()
        _local.update { it.copy(resources = res, capabilities = caps) }
    }

    fun updatePrompt(text: String) {
        _local.update { it.copy(promptText = text) }
    }

    fun selectPreset(preset: RenderPreset) {
        _local.update { state ->
            val updatedSpec = validator.parseAndValidate(state.sceneJsonText).getOrNull()?.copy(
                width = preset.width,
                height = preset.height,
                fps = preset.fps
            )
            state.copy(
                selectedPreset = preset,
                sceneJsonText = updatedSpec?.let { validator.encodeSpec(it) } ?: state.sceneJsonText
            )
        }
    }

    fun updateSceneJson(rawJson: String) {
        val res = validator.parseAndValidate(rawJson)
        val msg = res.fold(
            onSuccess = { spec -> "Valid: ${spec.scenes.size} scenes • ${spec.durationSeconds}s @ ${spec.fps}fps" },
            onFailure = { err -> "Validation error: ${err.message}" }
        )
        _local.update { it.copy(sceneJsonText = rawJson, sceneValidationMessage = msg) }
    }

    fun loadDefault10SecondStickman() {
        val state = _local.value
        val spec = validator.buildDefault10SecondStickmanSpec(state.promptText, state.selectedPreset)
        _local.update {
            it.copy(
                sceneJsonText = validator.encodeSpec(spec),
                sceneValidationMessage = "Loaded 10.0s Stickman scene (${spec.scenes.size} scenes, ${spec.fps}fps)"
            )
        }
    }

    fun generateSceneWithAi() {
        val state = _local.value
        if (state.isGeneratingSceneAi) return
        aiSceneJob?.cancel()
        aiSceneJob = viewModelScope.launch {
            _local.update { it.copy(isGeneratingSceneAi = true) }
            try {
                val prefs = settingsRepository.preferences.first()
                val aiPrompt = validator.buildSceneGeneratorPrompt(state.promptText, state.selectedPreset)
                val responseBuilder = StringBuilder()

                aiEngineRepository.streamCompletion(
                    provider = prefs.selectedProvider,
                    modelId = prefs.selectedModelId,
                    history = emptyList(),
                    userPrompt = aiPrompt,
                    attachments = emptyList(),
                    projectContext = null,
                    webSearchResults = emptyList(),
                    isCodingMode = false,
                    language = AppLanguage.ENGLISH,
                    temperature = 0.25f
                ).collect { event ->
                    when (event) {
                        is StreamEvent.Delta -> responseBuilder.append(event.text)
                        is StreamEvent.Completed -> {
                            if (responseBuilder.isEmpty() && event.fullText.isNotEmpty()) {
                                responseBuilder.append(event.fullText)
                            }
                        }
                        is StreamEvent.Error -> {
                            _effects.emit(StudioUiEffect.ShowMessage(event.message))
                        }
                        is StreamEvent.Usage -> Unit
                    }
                }

                val parsed = validator.parseAndValidate(responseBuilder.toString())
                if (parsed.isSuccess) {
                    val spec = parsed.getOrThrow()
                    _local.update {
                        it.copy(
                            sceneJsonText = validator.encodeSpec(spec),
                            sceneValidationMessage = "AI scene valid (${spec.scenes.size} scenes)"
                        )
                    }
                    _effects.emit(StudioUiEffect.ShowMessage("AI scene JSON generated and validated."))
                } else {
                    val fallback = validator.buildDefault10SecondStickmanSpec(state.promptText, state.selectedPreset)
                    _local.update {
                        it.copy(
                            sceneJsonText = validator.encodeSpec(fallback),
                            sceneValidationMessage = "Using structured 10s Stickman template (AI returned non-JSON or preview notice)"
                        )
                    }
                }
            } catch (t: Throwable) {
                _effects.emit(StudioUiEffect.ShowMessage(t.localizedMessage ?: "Failed to generate scene JSON."))
            } finally {
                _local.update { it.copy(isGeneratingSceneAi = false) }
            }
        }
    }

    fun startLocalRender() {
        val state = _local.value
        val parsed = validator.parseAndValidate(state.sceneJsonText)
        if (parsed.isFailure) {
            viewModelScope.launch {
                _effects.emit(StudioUiEffect.ShowMessage("Fix Scene JSON first: ${parsed.exceptionOrNull()?.message}"))
            }
            return
        }
        val spec = parsed.getOrThrow()
        val jsScript = skillsManager.readSkillText("stickman-animator", "scripts/build_scene_keyframes.js")
        executionManager.startAnimationRender(
            spec = spec,
            preset = state.selectedPreset,
            optionalJsScript = jsScript
        )
    }

    fun cancelRender() {
        executionManager.cancelCurrentJob()
    }

    fun saveRenderedMp4(targetUri: Uri) {
        val mp4Path = uiState.value.renderProgress.outputMp4Path ?: return
        viewModelScope.launch {
            productionPipeline.saveMp4ToDocumentUri(File(mp4Path), targetUri)
                .onSuccess { bytes ->
                    _effects.emit(StudioUiEffect.ShowMessage("Saved MP4 (${bytes / 1024} KB)."))
                }
                .onFailure { err ->
                    _effects.emit(StudioUiEffect.ShowMessage(err.localizedMessage ?: "Save MP4 failed."))
                }
        }
    }

    fun shareRenderedMp4() {
        val mp4Path = uiState.value.renderProgress.outputMp4Path ?: return
        viewModelScope.launch {
            productionPipeline.createShareMp4Intent(File(mp4Path))
                .onSuccess { intent -> _effects.emit(StudioUiEffect.LaunchShareIntent(intent)) }
                .onFailure { err ->
                    _effects.emit(StudioUiEffect.ShowMessage(err.localizedMessage ?: "Share MP4 failed."))
                }
        }
    }

    fun selectWorkspace(projectId: String?) {
        _local.update { it.copy(selectedWorkspaceId = projectId) }
    }

    fun updateJsScript(script: String) {
        _local.update { it.copy(jsScriptInput = script) }
    }

    fun runJsScript() {
        val state = _local.value
        viewModelScope.launch {
            val res = executionManager.runWorkspaceNodeScript(state.selectedWorkspaceId, state.jsScriptInput)
            _local.update { it.copy(jsResult = res) }
        }
    }

    fun switchMarkupMode(mode: String) {
        val sample = if (mode == "html") {
            """
            <!DOCTYPE html>
            <html>
            <body style="margin:0;background:#141824;display:flex;align-items:center;justify-content:center;">
            <canvas id="c" width="640" height="360"></canvas>
            <script>
              const ctx = document.getElementById('c').getContext('2d');
              const g = ctx.createLinearGradient(0,0,640,360);
              g.addColorStop(0,'#141824'); g.addColorStop(1,'#1E2638');
              ctx.fillStyle = g; ctx.fillRect(0,0,640,360);
              ctx.strokeStyle = '#6DB7C9'; ctx.lineWidth = 4;
              ctx.beginPath();
              for (let x=0; x<=640; x+=8) {
                const y = 180 + Math.sin(x * 0.025) * 60;
                if (x===0) ctx.moveTo(x,y); else ctx.lineTo(x,y);
              }
              ctx.stroke();
            </script>
            </body>
            </html>
            """.trimIndent()
        } else {
            """
            <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 240 240">
              <rect width="240" height="240" rx="28" fill="#141824"/>
              <circle cx="120" cy="120" r="78" fill="#E4845F" fill-opacity="0.22" stroke="#E4845F" stroke-width="5"/>
              <path d="M120 56 L136 98 L182 102 L146 132 L158 178 L120 152 L82 178 L94 132 L58 102 L104 98 Z" fill="#6DB7C9"/>
            </svg>
            """.trimIndent()
        }
        _local.update { it.copy(previewMode = mode, markupInput = sample) }
    }

    fun updateMarkupInput(text: String) {
        _local.update { it.copy(markupInput = text) }
    }

    fun renderMarkupPreview() {
        val state = _local.value
        viewModelScope.launch {
            val res = if (state.previewMode == "html") {
                executionManager.renderHtmlCanvasPreview(state.markupInput)
            } else {
                executionManager.renderSvgPreviewBitmap(state.markupInput)
            }
            res.onSuccess { bmp ->
                _local.update { it.copy(renderedPreviewBitmap = bmp) }
            }.onFailure { err ->
                _effects.emit(StudioUiEffect.ShowMessage(err.localizedMessage ?: "Preview render failed."))
            }
        }
    }

    fun invokeSkillTool(skillId: String, toolName: String) {
        val state = _local.value
        viewModelScope.launch {
            val input = when (toolName) {
                "render_stickman_mp4", "validate_scene_json" -> state.sceneJsonText
                "render_svg_preview" -> state.markupInput
                "render_html_canvas_preview" -> state.markupInput
                else -> ""
            }
            skillsManager.invokeApprovedTool(skillId, toolName, input, state.selectedPreset)
                .onSuccess { msg -> _effects.emit(StudioUiEffect.ShowMessage(msg)) }
                .onFailure { err -> _effects.emit(StudioUiEffect.ShowMessage(err.localizedMessage ?: "Skill tool failed.")) }
        }
    }
}
