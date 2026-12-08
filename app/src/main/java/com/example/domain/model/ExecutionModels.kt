package com.example.domain.model

import kotlinx.serialization.Serializable

@Serializable
data class RuntimeCapabilityStatus(
    val id: String,
    val name: String,
    val backend: String,
    val available: Boolean,
    val supportedAbis: List<String>,
    val licenseNote: String,
    val details: String
)

@Serializable
data class DeviceResourceSnapshot(
    val availableStorageMb: Long,
    val totalStorageMb: Long,
    val usedRamMb: Long,
    val maxHeapMb: Long,
    val deviceAvailableRamMb: Long,
    val cpuCores: Int,
    val supportedAbis: List<String>,
    val isLowMemory: Boolean
)

enum class RenderPreset(
    val width: Int,
    val height: Int,
    val fps: Int,
    val label: String
) {
    PREVIEW_360P(640, 360, 15, "360p Preview (15 FPS)"),
    STANDARD_720P(1280, 720, 24, "720p HD (24 FPS)"),
    SMOOTH_720P_30(1280, 720, 30, "720p Smooth (30 FPS)"),
    FULL_HD_1080P(1920, 1080, 30, "1080p FHD (30 FPS)")
}

enum class ExecutionJobType {
    NODE_SCRIPT,
    ANIMATION_RENDER,
    HTML_CANVAS,
    SVG_RENDER,
    SKILL_TOOL
}

enum class ExecutionJobState {
    IDLE,
    VALIDATING,
    SCRIPTING,
    RENDERING_FRAMES,
    SYNTHESIZING_AUDIO,
    ENCODING_MP4,
    COMPLETED,
    CANCELLED,
    FAILED
}

data class RenderProgressSnapshot(
    val jobId: String = "",
    val jobType: ExecutionJobType = ExecutionJobType.ANIMATION_RENDER,
    val state: ExecutionJobState = ExecutionJobState.IDLE,
    val progressFraction: Float = 0f,
    val currentFrame: Int = 0,
    val totalFrames: Int = 0,
    val currentSceneName: String = "",
    val fps: Int = 24,
    val resolutionLabel: String = "640x360",
    val outputMp4Path: String? = null,
    val outputMp4SizeBytes: Long = 0L,
    val verifiedDurationMs: Long = 0L,
    val logs: List<String> = emptyList(),
    val errorMessage: String? = null
)

@Serializable
data class AnimationProjectSpec(
    val title: String = "Stickman Motion",
    val width: Int = 640,
    val height: Int = 360,
    val fps: Int = 24,
    val durationSeconds: Float = 10f,
    val backgroundColor: String = "#111215",
    val musicMood: String = "ambient_pulse",
    val scenes: List<AnimationSceneSpec> = emptyList()
)

@Serializable
data class AnimationSceneSpec(
    val id: String = "scene_1",
    val name: String = "Opening",
    val startSec: Float = 0f,
    val endSec: Float = 10f,
    val transition: String = "fade",
    val backgroundTopColor: String = "#141824",
    val backgroundBottomColor: String = "#1E222E",
    val camera: CameraKeyframeSpec = CameraKeyframeSpec(),
    val stickmen: List<StickmanActorSpec> = emptyList(),
    val svgOverlays: List<SvgElementSpec> = emptyList(),
    val canvasShapes: List<CanvasShapeSpec> = emptyList(),
    val texts: List<AnimatedTextSpec> = emptyList(),
    val subtitles: List<SubtitleCueSpec> = emptyList(),
    val sfxCues: List<SfxCueSpec> = emptyList()
)

@Serializable
data class CameraKeyframeSpec(
    val startZoom: Float = 1.0f,
    val endZoom: Float = 1.0f,
    val startPanX: Float = 0f,
    val endPanX: Float = 0f,
    val startPanY: Float = 0f,
    val endPanY: Float = 0f
)

@Serializable
data class StickmanActorSpec(
    val id: String = "hero",
    val label: String = "",
    val colorHex: String = "#E4845F",
    val startX: Float = 0.2f,
    val endX: Float = 0.8f,
    val y: Float = 0.72f,
    val scale: Float = 1.0f,
    val poseStart: String = "walk",
    val poseEnd: String = "wave",
    val cyclesPerSecond: Float = 1.6f
)

@Serializable
data class SvgElementSpec(
    val id: String = "svg_1",
    val svgMarkup: String = "",
    val xNorm: Float = 0.5f,
    val yNorm: Float = 0.25f,
    val sizeFraction: Float = 0.18f,
    val rotationDegStart: Float = 0f,
    val rotationDegEnd: Float = 0f
)

@Serializable
data class CanvasShapeSpec(
    val shape: String = "circle",
    val colorHex: String = "#6DB7C9",
    val xStart: Float = 0.2f,
    val yStart: Float = 0.3f,
    val xEnd: Float = 0.8f,
    val yEnd: Float = 0.3f,
    val radiusNorm: Float = 0.05f,
    val alpha: Float = 0.8f
)

@Serializable
data class AnimatedTextSpec(
    val text: String = "",
    val xNorm: Float = 0.5f,
    val yNorm: Float = 0.16f,
    val colorHex: String = "#ECEAE4",
    val fontSizeSp: Float = 24f,
    val animation: String = "typewriter"
)

@Serializable
data class SubtitleCueSpec(
    val text: String = "",
    val startSec: Float = 0f,
    val endSec: Float = 3f
)

@Serializable
data class SfxCueSpec(
    val type: String = "whoosh",
    val atSec: Float = 0.5f,
    val gain: Float = 0.45f
)

@Serializable
data class SkillMetadata(
    val id: String,
    val name: String,
    val description: String,
    val version: String = "",
    val author: String = "",
    val approvedTools: List<String> = emptyList(),
    val instructionMarkdown: String,
    val scriptFiles: List<String> = emptyList(),
    val assetFiles: List<String> = emptyList(),
    val exampleFiles: List<String> = emptyList(),
    val referenceFiles: List<String> = emptyList(),
    val engineFiles: List<String> = emptyList(),
    val configFiles: List<String> = emptyList(),
    val dependencyFiles: List<String> = emptyList(),
    val configJson: String = "",
    val slashCommand: String = "",
    val enabled: Boolean = true,
    val isInstalledUserSkill: Boolean = true,
    val requiredRuntimes: List<String> = emptyList(),
    val dependencies: List<String> = emptyList(),
    val missingDependencies: List<String> = emptyList(),
    val compatibilityNotes: List<String> = emptyList(),
    val isCompatible: Boolean = true,
    val permissions: List<String> = emptyList(),
    val scriptExecutionGranted: Boolean = false,
    val sourceFormat: String = "ZIP",
    val originalPackageName: String = "",
    val storagePath: String = "",
    val installedAtMillis: Long = 0L
)

@Serializable
data class StagedSkillPackage(
    val stagingId: String,
    val detectedSkill: SkillMetadata,
    val detectedFiles: List<String>,
    val warnings: List<String> = emptyList()
)

@Serializable
data class SkillExecutionLogEntry(
    val timestampMillis: Long,
    val skillId: String,
    val action: String,
    val success: Boolean,
    val details: String
)

data class SandboxExecutionResult(
    val success: Boolean,
    val engineUsed: String,
    val returnValue: String,
    val stdoutLogs: List<String>,
    val durationMs: Long,
    val errorMessage: String? = null
)

data class Mp4VerificationResult(
    val valid: Boolean,
    val filePath: String,
    val sizeBytes: Long,
    val hasFtypBox: Boolean,
    val hasMoovBox: Boolean,
    val hasMdatBox: Boolean,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val hasVideoTrack: Boolean,
    val hasAudioTrack: Boolean,
    val summary: String
)
