package com.example.data.animation

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.core.content.FileProvider
import com.example.data.runtime.FfmpegVideoEncoder
import com.example.data.runtime.Mp4Verifier
import com.example.data.runtime.NodeJsSandboxRuntime
import com.example.data.runtime.ResourceMonitor
import com.example.domain.model.AnimationProjectSpec
import com.example.domain.model.ExecutionJobState
import com.example.domain.model.ExecutionJobType
import com.example.domain.model.Mp4VerificationResult
import com.example.domain.model.RenderPreset
import com.example.domain.model.RenderProgressSnapshot
import com.example.service.RenderForegroundService
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class VideoProductionPipeline @Inject constructor(
    @ApplicationContext private val context: Context,
    private val validator: AnimationSceneValidator,
    private val stickmanRenderer: StickmanRenderer,
    private val audioSynthesizer: AudioSynthesizer,
    private val ffmpegEncoder: FfmpegVideoEncoder,
    private val mp4Verifier: Mp4Verifier,
    private val nodeRuntime: NodeJsSandboxRuntime,
    private val resourceMonitor: ResourceMonitor
) {

    fun cancelActiveEncode() {
        ffmpegEncoder.cancelActiveEncode()
    }

    suspend fun renderAnimationToMp4(
        rawSpec: AnimationProjectSpec,
        requestedPreset: RenderPreset,
        optionalJsSceneScript: String? = null,
        useForegroundService: Boolean = true,
        onProgress: (RenderProgressSnapshot) -> Unit
    ): RenderProgressSnapshot = withContext(Dispatchers.Default) {
        val jobId = "render_${UUID.randomUUID().toString().take(8)}"
        val logs = mutableListOf<String>()

        fun emitState(
            state: ExecutionJobState,
            progress: Float = 0f,
            frame: Int = 0,
            totalFrames: Int = 0,
            sceneName: String = "",
            fps: Int = requestedPreset.fps,
            resLabel: String = "${requestedPreset.width}x${requestedPreset.height}",
            mp4Path: String? = null,
            mp4Size: Long = 0L,
            durationMs: Long = 0L,
            error: String? = null,
            logLine: String? = null
        ): RenderProgressSnapshot {
            if (!logLine.isNullOrBlank()) logs.add(logLine)
            val snap = RenderProgressSnapshot(
                jobId = jobId,
                jobType = ExecutionJobType.ANIMATION_RENDER,
                state = state,
                progressFraction = progress.coerceIn(0f, 1f),
                currentFrame = frame,
                totalFrames = totalFrames,
                currentSceneName = sceneName,
                fps = fps,
                resolutionLabel = resLabel,
                outputMp4Path = mp4Path,
                outputMp4SizeBytes = mp4Size,
                verifiedDurationMs = durationMs,
                logs = logs.takeLast(80),
                errorMessage = error
            )
            onProgress(snap)
            return snap
        }

        val rendersRoot = File(context.filesDir, "renders").apply { mkdirs() }
        val jobDir = File(rendersRoot, jobId).apply { mkdirs() }
        val framesDir = File(jobDir, "frames").apply { mkdirs() }
        val audioWav = File(jobDir, "soundtrack.wav")
        val outputMp4 = File(rendersRoot, "${jobId}.mp4")

        try {
            // 1. Resource check & safe preset selection
            val resSnap = resourceMonitor.captureSnapshot()
            val safePreset = resourceMonitor.recommendSafePreset(requestedPreset)
            emitState(
                state = ExecutionJobState.VALIDATING,
                progress = 0.04f,
                logLine = "[Resources] Free storage: ${resSnap.availableStorageMb}MB, MaxHeap: ${resSnap.maxHeapMb}MB, ABIs: ${resSnap.supportedAbis.joinToString()}"
            )
            if (safePreset != requestedPreset) {
                emitState(
                    state = ExecutionJobState.VALIDATING,
                    progress = 0.05f,
                    logLine = "[Resources] Auto-adjusted preset from ${requestedPreset.label} to ${safePreset.label} for device safety"
                )
            }

            // 2. Optional approved QuickJS scene compilation step
            var workingSpec = rawSpec.copy(
                width = safePreset.width,
                height = safePreset.height,
                fps = safePreset.fps
            )
            if (!optionalJsSceneScript.isNullOrBlank()) {
                emitState(
                    state = ExecutionJobState.SCRIPTING,
                    progress = 0.08f,
                    logLine = "[QuickJS] Executing approved animation generator script..."
                )
                val jsResult = nodeRuntime.executeApprovedScript(
                    script = optionalJsSceneScript,
                    workspaceDir = jobDir,
                    inputJson = validator.encodeSpec(workingSpec)
                )
                jsResult.stdoutLogs.forEach { logs.add(it) }
                if (jsResult.success && jsResult.returnValue.contains("\"scenes\"")) {
                    validator.parseAndValidate(jsResult.returnValue).onSuccess { jsSpec ->
                        workingSpec = jsSpec.copy(
                            width = safePreset.width,
                            height = safePreset.height,
                            fps = safePreset.fps
                        )
                        logs.add("[QuickJS] Scene JSON generated cleanly via QuickJS (${jsResult.durationMs}ms)")
                    }
                } else {
                    logs.add("[QuickJS] ${jsResult.errorMessage ?: "Using validated Kotlin scene specification directly."}")
                }
            }

            // 3. Validate normalized Scene JSON
            val spec = validator.validateAndNormalize(workingSpec)
            val totalFrames = (spec.durationSeconds * spec.fps).toInt().coerceAtLeast(1)
            val resLabel = "${spec.width}x${spec.height}"
            emitState(
                state = ExecutionJobState.VALIDATING,
                progress = 0.1f,
                totalFrames = totalFrames,
                fps = spec.fps,
                resLabel = resLabel,
                logLine = "[Validator] Validated '${spec.title}': ${spec.scenes.size} scenes, $totalFrames frames (${spec.durationSeconds}s @ ${spec.fps}fps)"
            )

            if (useForegroundService) {
                RenderForegroundService.startOrUpdate(
                    context = context,
                    title = "Rendering ${spec.title}",
                    detail = "Starting local frame renderer ($totalFrames frames)",
                    progress = 0,
                    max = totalFrames
                )
            }

            // 4. Render frames locally using a single reused ARGB_8888 Bitmap (prevents OOM)
            val frameBitmap = Bitmap.createBitmap(spec.width, spec.height, Bitmap.Config.ARGB_8888)
            try {
                for (frameIdx in 0 until totalFrames) {
                    currentCoroutineContext().ensureActive()
                    if (RenderForegroundService.cancelRequested.value) {
                        throw CancellationException("Cancelled from notification")
                    }

                    val timeSec = frameIdx.toFloat() / spec.fps.toFloat()
                    val sceneName = stickmanRenderer.renderFrame(frameBitmap, spec, timeSec)
                    val frameFile = File(framesDir, String.format(Locale.US, "frame_%05d.png", frameIdx))
                    withContext(Dispatchers.IO) {
                        BufferedOutputStream(FileOutputStream(frameFile)).use { bos ->
                            frameBitmap.compress(Bitmap.CompressFormat.PNG, 90, bos)
                        }
                    }

                    val isMilestone = frameIdx == 0 || frameIdx == totalFrames - 1 || frameIdx % 4 == 0
                    if (isMilestone) {
                        val frac = 0.1f + (frameIdx.toFloat() / totalFrames) * 0.6f
                        val logMsg = if (frameIdx % (spec.fps * 2).coerceAtLeast(1) == 0) {
                            "[Renderer] Frame ${frameIdx + 1}/$totalFrames — $sceneName"
                        } else null
                        emitState(
                            state = ExecutionJobState.RENDERING_FRAMES,
                            progress = frac,
                            frame = frameIdx + 1,
                            totalFrames = totalFrames,
                            sceneName = sceneName,
                            fps = spec.fps,
                            resLabel = resLabel,
                            logLine = logMsg
                        )
                        if (useForegroundService && frameIdx % spec.fps == 0) {
                            RenderForegroundService.startOrUpdate(
                                context = context,
                                title = "Rendering ${spec.title}",
                                detail = "Frame ${frameIdx + 1}/$totalFrames • $sceneName",
                                progress = frameIdx + 1,
                                max = totalFrames
                            )
                        }
                    }
                }
            } finally {
                frameBitmap.recycle()
            }

            // 5. Synthesize synchronized WAV audio track + SFX cues
            currentCoroutineContext().ensureActive()
            emitState(
                state = ExecutionJobState.SYNTHESIZING_AUDIO,
                progress = 0.75f,
                frame = totalFrames,
                totalFrames = totalFrames,
                fps = spec.fps,
                resLabel = resLabel,
                logLine = "[Audio] Synthesizing ${spec.durationSeconds}s WAV soundtrack (${spec.musicMood}) + ${spec.scenes.sumOf { it.sfxCues.size }} SFX cues"
            )
            val allSfx = spec.scenes.flatMap { it.sfxCues }
            audioSynthesizer.synthesizeSoundtrackWav(
                outputWav = audioWav,
                durationSeconds = spec.durationSeconds,
                musicMood = spec.musicMood,
                sfxCues = allSfx
            )

            // 6. Encode PNG sequence + WAV audio -> MP4 via FFmpegKit (MediaCodec fallback)
            currentCoroutineContext().ensureActive()
            emitState(
                state = ExecutionJobState.ENCODING_MP4,
                progress = 0.84f,
                frame = totalFrames,
                totalFrames = totalFrames,
                fps = spec.fps,
                resLabel = resLabel,
                logLine = "[Muxer] Starting FFmpeg MP4 encoding ($resLabel @ ${spec.fps}fps)..."
            )
            if (useForegroundService) {
                RenderForegroundService.startOrUpdate(
                    context = context,
                    title = "Encoding MP4",
                    detail = "Running FFmpeg on $totalFrames frames + audio",
                    progress = totalFrames,
                    max = totalFrames
                )
            }

            val encodeResult = ffmpegEncoder.encodeFramesAndAudioToMp4(
                framesDir = framesDir,
                fps = spec.fps,
                width = spec.width,
                height = spec.height,
                audioWavFile = audioWav,
                outputMp4 = outputMp4,
                onLog = { line ->
                    logs.add(line)
                }
            )

            if (!encodeResult.success) {
                return@withContext emitState(
                    state = ExecutionJobState.FAILED,
                    progress = 0.85f,
                    frame = totalFrames,
                    totalFrames = totalFrames,
                    fps = spec.fps,
                    resLabel = resLabel,
                    error = encodeResult.errorMessage ?: "Video encoding failed.",
                    logLine = "[ERROR] ${encodeResult.errorMessage}"
                )
            }

            // 7. Strictly verify real generated MP4 file before claiming success
            val verification: Mp4VerificationResult = mp4Verifier.verify(outputMp4)
            if (!verification.valid) {
                return@withContext emitState(
                    state = ExecutionJobState.FAILED,
                    progress = 0.95f,
                    frame = totalFrames,
                    totalFrames = totalFrames,
                    fps = spec.fps,
                    resLabel = resLabel,
                    error = "MP4 verification failed: ${verification.summary}",
                    logLine = "[Verifier] ${verification.summary}"
                )
            }

            emitState(
                state = ExecutionJobState.COMPLETED,
                progress = 1.0f,
                frame = totalFrames,
                totalFrames = totalFrames,
                sceneName = spec.scenes.last().name,
                fps = spec.fps,
                resLabel = resLabel,
                mp4Path = outputMp4.absolutePath,
                mp4Size = verification.sizeBytes,
                durationMs = verification.durationMs,
                logLine = "[Verifier] ${verification.summary} via ${encodeResult.encoderUsed}"
            )
        } catch (e: CancellationException) {
            ffmpegEncoder.cancelActiveEncode()
            emitState(
                state = ExecutionJobState.CANCELLED,
                logLine = "[Job] Cancelled cleanly by user."
            )
            throw e
        } catch (t: Throwable) {
            emitState(
                state = ExecutionJobState.FAILED,
                error = t.message ?: t.javaClass.simpleName,
                logLine = "[ERROR] ${t.javaClass.simpleName}: ${t.message}"
            )
        } finally {
            // Clean up intermediate raw PNG frames so storage stays lean
            withContext(Dispatchers.IO) {
                runCatching { jobDir.deleteRecursively() }
            }
            if (useForegroundService) {
                RenderForegroundService.stop(context)
            }
        }
    }

    suspend fun saveMp4ToDocumentUri(mp4File: File, targetUri: Uri): Result<Long> = withContext(Dispatchers.IO) {
        runCatching {
            require(mp4File.exists() && mp4File.length() > 0L) { "Rendered MP4 does not exist." }
            context.contentResolver.openOutputStream(targetUri)?.use { out ->
                mp4File.inputStream().use { input ->
                    input.copyTo(out)
                }
            } ?: error("Unable to open destination URI for saving MP4.")
            mp4File.length()
        }
    }

    fun createShareMp4Intent(mp4File: File): Result<Intent> = runCatching {
        require(mp4File.exists() && mp4File.length() > 0L) { "Rendered MP4 does not exist." }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", mp4File)
        Intent(Intent.ACTION_SEND).apply {
            type = "video/mp4"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "Rendered MP4 — ${mp4File.name}")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
}
