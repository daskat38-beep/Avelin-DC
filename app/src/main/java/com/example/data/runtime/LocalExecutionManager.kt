package com.example.data.runtime

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import com.example.data.animation.AnimationSceneValidator
import com.example.data.animation.VideoProductionPipeline
import com.example.domain.model.AnimationProjectSpec
import com.example.domain.model.DeviceResourceSnapshot
import com.example.domain.model.ExecutionJobType
import com.example.domain.model.RenderPreset
import com.example.domain.model.RenderProgressSnapshot
import com.example.domain.model.RuntimeCapabilityStatus
import com.example.domain.model.SandboxExecutionResult
import com.example.domain.repository.ProjectRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Central approved local execution orchestrator for:
 * - QuickJS Node-compatible scripts (confined per workspace)
 * - Local 2D / Stickman / SVG / Audio / FFmpeg video renders
 * - HTML5 WebView Canvas snapshots
 * - Workspace code extraction & safe dependency inspection
 */
@Singleton
class LocalExecutionManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val nodeRuntime: NodeJsSandboxRuntime,
    private val ffmpegEncoder: FfmpegVideoEncoder,
    private val svgAndCanvasRenderer: SvgAndCanvasRenderer,
    private val webViewCanvasRenderer: WebViewCanvasRenderer,
    private val resourceMonitor: ResourceMonitor,
    private val validator: AnimationSceneValidator,
    private val productionPipeline: VideoProductionPipeline,
    private val projectRepository: ProjectRepository
) {
    private val managerScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var activeJob: Job? = null

    private val _renderProgress = MutableStateFlow(RenderProgressSnapshot())
    val renderProgress: StateFlow<RenderProgressSnapshot> = _renderProgress.asStateFlow()

    private val _executionLogs = MutableStateFlow<List<String>>(emptyList())
    val executionLogs: StateFlow<List<String>> = _executionLogs.asStateFlow()

    fun getDeviceResources(): DeviceResourceSnapshot = resourceMonitor.captureSnapshot()

    fun getRuntimeCapabilities(): List<RuntimeCapabilityStatus> =
        resourceMonitor.inspectRuntimeCapabilities(
            isQuickJsAvailable = nodeRuntime.isNativeRuntimeAvailable(),
            isFfmpegNativeAvailable = ffmpegEncoder.isFfmpegNativeAvailable()
        )

    fun startAnimationRender(
        spec: AnimationProjectSpec,
        preset: RenderPreset,
        optionalJsScript: String? = null,
        useForegroundService: Boolean = true
    ) {
        activeJob?.cancel()
        activeJob = managerScope.launch {
            try {
                productionPipeline.renderAnimationToMp4(
                    rawSpec = spec,
                    requestedPreset = preset,
                    optionalJsSceneScript = optionalJsScript,
                    useForegroundService = useForegroundService
                ) { snap ->
                    _renderProgress.value = snap
                    _executionLogs.value = snap.logs
                }
            } catch (_: CancellationException) {
                // Already emitted CANCELLED snapshot
            }
        }
    }

    fun cancelCurrentJob() {
        productionPipeline.cancelActiveEncode()
        activeJob?.cancel()
        activeJob = null
    }

    suspend fun saveMp4ToDocumentUri(sourceMp4: File, targetUri: Uri): Result<Long> =
        productionPipeline.saveMp4ToDocumentUri(sourceMp4, targetUri)

    fun createShareMp4Intent(mp4File: File): Result<Intent> =
        productionPipeline.createShareMp4Intent(mp4File)

    suspend fun runWorkspaceNodeScript(
        workspaceId: String?,
        script: String,
        inputJson: String = "{}"
    ): SandboxExecutionResult {
        val workspaceDir = resolveWorkspaceSandboxDir(workspaceId)
        // Sync attached workspace files cleanly into sandbox dir before running script
        if (!workspaceId.isNullOrBlank()) {
            val project = projectRepository.observeProject(workspaceId).firstOrNull()
            project?.files?.forEach { file ->
                val rel = file.relativePath.trimStart('/', '\\')
                val dst = File(workspaceDir, rel).canonicalFile
                if (dst.path.startsWith(workspaceDir.canonicalPath + File.separator)) {
                    dst.parentFile?.mkdirs()
                    dst.writeText(file.content)
                }
            }
        }

        val result = nodeRuntime.executeApprovedScript(
            script = script,
            workspaceDir = workspaceDir,
            inputJson = inputJson
        )
        appendLogs(
            listOf("[${ExecutionJobType.NODE_SCRIPT.name}] Engine: ${result.engineUsed} (${result.durationMs}ms)") +
                result.stdoutLogs +
                listOf("[Result] ${result.returnValue.ifBlank { result.errorMessage ?: "done" }}")
        )
        return result
    }

    suspend fun renderSvgPreviewBitmap(svgMarkup: String, width: Int = 512, height: Int = 512): Result<Bitmap> =
        runCatching {
            val bmp = svgAndCanvasRenderer.renderStandaloneSvgToBitmap(svgMarkup, width, height)
            val previewFile = File(File(context.cacheDir, "studio_previews").apply { mkdirs() }, "svg_preview.png")
            FileOutputStream(previewFile).use { out ->
                bmp.compress(Bitmap.CompressFormat.PNG, 95, out)
            }
            appendLogs(listOf("[SVG Engine] Rendered SVG preview ${width}x${height} to ${previewFile.name}"))
            bmp
        }

    suspend fun renderHtmlCanvasPreview(html: String, width: Int = 640, height: Int = 360): Result<Bitmap> {
        val out = webViewCanvasRenderer.renderHtmlToBitmap(html, width, height)
        appendLogs(out.consoleLogs + listOf("[WebView Canvas] Render ${if (out.success) "succeeded" else "failed: ${out.errorMessage}"}"))
        return if (out.success && out.bitmap != null) {
            Result.success(out.bitmap)
        } else {
            Result.failure(IllegalStateException(out.errorMessage ?: "HTML5 Canvas render failed"))
        }
    }

    fun buildDefaultStickmanSpec(prompt: String, preset: RenderPreset): AnimationProjectSpec =
        validator.buildDefault10SecondStickmanSpec(prompt, preset)

    fun parseSceneJson(raw: String): Result<AnimationProjectSpec> =
        validator.parseAndValidate(raw)

    fun encodeSceneJson(spec: AnimationProjectSpec): String =
        validator.encodeSpec(spec)

    private fun resolveWorkspaceSandboxDir(workspaceId: String?): File {
        val safeId = (workspaceId ?: "scratch").replace(Regex("[^a-zA-Z0-9_-]"), "_").ifBlank { "scratch" }
        return File(File(context.filesDir, "workspaces"), safeId).apply { mkdirs() }
    }

    private fun appendLogs(newLines: List<String>) {
        if (newLines.isEmpty()) return
        _executionLogs.value = (_executionLogs.value + newLines).takeLast(120)
    }
}
