package com.example.data.animation

import com.example.domain.model.AnimatedTextSpec
import com.example.domain.model.AnimationProjectSpec
import com.example.domain.model.AnimationSceneSpec
import com.example.domain.model.CameraKeyframeSpec
import com.example.domain.model.CanvasShapeSpec
import com.example.domain.model.RenderPreset
import com.example.domain.model.SfxCueSpec
import com.example.domain.model.StickmanActorSpec
import com.example.domain.model.SubtitleCueSpec
import com.example.domain.model.SvgElementSpec
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AnimationSceneValidator @Inject constructor() {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        encodeDefaults = true
        prettyPrint = true
    }

    fun encodeSpec(spec: AnimationProjectSpec): String = json.encodeToString(spec)

    fun parseAndValidate(rawInput: String): Result<AnimationProjectSpec> = runCatching {
        val cleanedJson = extractJsonObject(rawInput)
        val normalizedJson = normalizeFlexibleSceneJson(cleanedJson)
        val parsed = json.decodeFromString<AnimationProjectSpec>(normalizedJson)
        validateAndNormalize(parsed)
    }

    fun validateAndNormalize(spec: AnimationProjectSpec): AnimationProjectSpec {
        require(spec.scenes.isNotEmpty()) { "Animation specification must contain at least 1 scene." }

        val evenWidth = (spec.width.coerceIn(320, 1920) / 2) * 2
        val evenHeight = (spec.height.coerceIn(180, 1080) / 2) * 2
        val safeFps = spec.fps.coerceIn(10, 60)
        val safeDuration = spec.durationSeconds.coerceIn(1f, 60f)
        val totalFrames = (safeDuration * safeFps).toInt()
        require(totalFrames in 10..1800) {
            "Frame count $totalFrames exceeds local safety limit (max 1800 frames)."
        }

        val normalizedScenes = spec.scenes
            .sortedBy { it.startSec }
            .mapIndexed { idx, scene ->
                val start = scene.startSec.coerceIn(0f, safeDuration - 0.1f)
                val end = scene.endSec.coerceIn(start + 0.1f, safeDuration)
                scene.copy(
                    id = scene.id.ifBlank { "scene_${idx + 1}" },
                    name = scene.name.ifBlank { "Scene ${idx + 1}" },
                    startSec = start,
                    endSec = end,
                    stickmen = scene.stickmen.map { actor ->
                        actor.copy(
                            scale = actor.scale.coerceIn(0.3f, 2.5f),
                            cyclesPerSecond = actor.cyclesPerSecond.coerceIn(0.2f, 6f)
                        )
                    },
                    subtitles = scene.subtitles.map { sub ->
                        val sStart = sub.startSec.coerceIn(0f, safeDuration)
                        val sEnd = sub.endSec.coerceIn(sStart, safeDuration)
                        sub.copy(startSec = sStart, endSec = sEnd)
                    },
                    sfxCues = scene.sfxCues.map { cue ->
                        cue.copy(
                            atSec = cue.atSec.coerceIn(0f, safeDuration),
                            gain = cue.gain.coerceIn(0f, 1f)
                        )
                    }
                )
            }

        return spec.copy(
            title = spec.title.ifBlank { "Avelin Motion Project" }.take(64),
            width = evenWidth,
            height = evenHeight,
            fps = safeFps,
            durationSeconds = safeDuration,
            scenes = normalizedScenes
        )
    }

    fun buildDefault10SecondStickmanSpec(
        prompt: String,
        preset: RenderPreset = RenderPreset.PREVIEW_360P
    ): AnimationProjectSpec {
        val cleanTitle = prompt.trim().ifBlank { "Stickman Parkour & Finale" }.take(40)
        val badgeSvg = """
            <svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 120 120">
              <circle cx="60" cy="60" r="52" fill="#E4845F" fill-opacity="0.22" stroke="#E4845F" stroke-width="4"/>
              <path d="M60 22 L70 46 L96 48 L76 66 L82 92 L60 78 L38 92 L44 66 L24 48 L50 46 Z" fill="#6DB7C9"/>
            </svg>
        """.trimIndent()

        return AnimationProjectSpec(
            title = cleanTitle,
            width = preset.width,
            height = preset.height,
            fps = preset.fps,
            durationSeconds = 10f,
            backgroundColor = "#111215",
            musicMood = "upbeat_synth",
            scenes = listOf(
                AnimationSceneSpec(
                    id = "scene_arrival",
                    name = "Scene 1: Arrival & Greeting",
                    startSec = 0f,
                    endSec = 3.4f,
                    transition = "fade",
                    backgroundTopColor = "#131722",
                    backgroundBottomColor = "#1D2434",
                    camera = CameraKeyframeSpec(
                        startZoom = 1.0f,
                        endZoom = 1.08f,
                        startPanX = 0f,
                        endPanX = -0.03f
                    ),
                    stickmen = listOf(
                        StickmanActorSpec(
                            id = "alex",
                            label = "Alex",
                            colorHex = "#E4845F",
                            startX = 0.14f,
                            endX = 0.44f,
                            y = 0.72f,
                            scale = 1.05f,
                            poseStart = "walk",
                            poseEnd = "wave",
                            cyclesPerSecond = 1.8f
                        ),
                        StickmanActorSpec(
                            id = "nova",
                            label = "Nova",
                            colorHex = "#6DB7C9",
                            startX = 0.78f,
                            endX = 0.72f,
                            y = 0.72f,
                            scale = 1.0f,
                            poseStart = "idle",
                            poseEnd = "point",
                            cyclesPerSecond = 1.2f
                        )
                    ),
                    svgOverlays = listOf(
                        SvgElementSpec(
                            id = "crest",
                            svgMarkup = badgeSvg,
                            xNorm = 0.86f,
                            yNorm = 0.2f,
                            sizeFraction = 0.16f,
                            rotationDegStart = 0f,
                            rotationDegEnd = 45f
                        )
                    ),
                    canvasShapes = listOf(
                        CanvasShapeSpec("grid", "#2A3245", 0f, 0f, 0f, 0f, 0.08f, 0.35f),
                        CanvasShapeSpec("circle", "#E7BC7E", 0.15f, 0.25f, 0.3f, 0.22f, 0.04f, 0.75f)
                    ),
                    texts = listOf(
                        AnimatedTextSpec(
                            text = cleanTitle,
                            xNorm = 0.5f,
                            yNorm = 0.14f,
                            colorHex = "#ECEAE4",
                            fontSizeSp = 22f,
                            animation = "typewriter"
                        )
                    ),
                    subtitles = listOf(
                        SubtitleCueSpec(cleanTitle, 0.2f, 3.2f)
                    ),
                    sfxCues = listOf(
                        SfxCueSpec("chime", 0.15f, 0.5f),
                        SfxCueSpec("footstep", 0.7f, 0.45f),
                        SfxCueSpec("footstep", 1.3f, 0.45f),
                        SfxCueSpec("pop", 2.4f, 0.55f)
                    )
                ),
                AnimationSceneSpec(
                    id = "scene_action",
                    name = "Scene 2: Sprint & Leap",
                    startSec = 3.4f,
                    endSec = 7.0f,
                    transition = "slide_left",
                    backgroundTopColor = "#181426",
                    backgroundBottomColor = "#2B1E38",
                    camera = CameraKeyframeSpec(
                        startZoom = 1.05f,
                        endZoom = 1.15f,
                        startPanX = 0.02f,
                        endPanX = -0.05f
                    ),
                    stickmen = listOf(
                        StickmanActorSpec(
                            id = "alex",
                            label = "Alex",
                            colorHex = "#E4845F",
                            startX = 0.22f,
                            endX = 0.76f,
                            y = 0.72f,
                            scale = 1.05f,
                            poseStart = "run",
                            poseEnd = "jump",
                            cyclesPerSecond = 2.6f
                        ),
                        StickmanActorSpec(
                            id = "nova",
                            label = "Nova",
                            colorHex = "#6DB7C9",
                            startX = 0.82f,
                            endX = 0.86f,
                            y = 0.72f,
                            scale = 1.0f,
                            poseStart = "wave",
                            poseEnd = "jump",
                            cyclesPerSecond = 2.0f
                        )
                    ),
                    canvasShapes = listOf(
                        CanvasShapeSpec("star", "#E7BC7E", 0.2f, 0.28f, 0.8f, 0.2f, 0.055f, 0.85f),
                        CanvasShapeSpec("rect", "#6DB7C9", 0.5f, 0.75f, 0.5f, 0.75f, 0.09f, 0.65f)
                    ),
                    texts = listOf(
                        AnimatedTextSpec(
                            text = "Kinetic Jump + Camera Pan",
                            xNorm = 0.5f,
                            yNorm = 0.14f,
                            colorHex = "#6DB7C9",
                            fontSizeSp = 20f,
                            animation = "slide_up"
                        )
                    ),
                    subtitles = listOf(
                        SubtitleCueSpec(cleanTitle, 3.6f, 6.8f)
                    ),
                    sfxCues = listOf(
                        SfxCueSpec("whoosh", 3.5f, 0.6f),
                        SfxCueSpec("footstep", 4.4f, 0.5f),
                        SfxCueSpec("impact", 5.8f, 0.65f)
                    )
                ),
                AnimationSceneSpec(
                    id = "scene_finale",
                    name = "Scene 3: Code & Victory Finale",
                    startSec = 7.0f,
                    endSec = 10.0f,
                    transition = "zoom",
                    backgroundTopColor = "#101A1D",
                    backgroundBottomColor = "#1B2E32",
                    camera = CameraKeyframeSpec(
                        startZoom = 1.12f,
                        endZoom = 1.0f,
                        startPanX = -0.02f,
                        endPanX = 0f
                    ),
                    stickmen = listOf(
                        StickmanActorSpec(
                            id = "alex",
                            label = "Alex",
                            colorHex = "#E4845F",
                            startX = 0.36f,
                            endX = 0.38f,
                            y = 0.72f,
                            scale = 1.08f,
                            poseStart = "dance",
                            poseEnd = "wave",
                            cyclesPerSecond = 2.0f
                        ),
                        StickmanActorSpec(
                            id = "nova",
                            label = "Nova",
                            colorHex = "#6DB7C9",
                            startX = 0.64f,
                            endX = 0.62f,
                            y = 0.72f,
                            scale = 1.08f,
                            poseStart = "type",
                            poseEnd = "dance",
                            cyclesPerSecond = 2.0f
                        )
                    ),
                    svgOverlays = listOf(
                        SvgElementSpec(
                            id = "crest_finale",
                            svgMarkup = badgeSvg,
                            xNorm = 0.5f,
                            yNorm = 0.32f,
                            sizeFraction = 0.22f,
                            rotationDegStart = 0f,
                            rotationDegEnd = 360f
                        )
                    ),
                    texts = listOf(
                        AnimatedTextSpec(
                            text = "Rendered Locally on Android",
                            xNorm = 0.5f,
                            yNorm = 0.14f,
                            colorHex = "#8CC88E",
                            fontSizeSp = 22f,
                            animation = "pulse"
                        )
                    ),
                    subtitles = listOf(
                        SubtitleCueSpec("$cleanTitle • Finale", 7.2f, 9.8f)
                    ),
                    sfxCues = listOf(
                        SfxCueSpec("chime", 7.1f, 0.65f),
                        SfxCueSpec("pop", 8.5f, 0.5f),
                        SfxCueSpec("chime", 9.3f, 0.7f)
                    )
                )
            )
        )
    }

    fun buildSceneGeneratorPrompt(userPrompt: String, preset: RenderPreset): String = """
        Generate ONLY a valid JSON object matching AnimationProjectSpec for a ${preset.width}x${preset.height} animation at ${preset.fps} fps lasting 10.0 seconds.
        User creative brief: "$userPrompt"
        Schema fields:
        {
          "title": "string",
          "width": ${preset.width},
          "height": ${preset.height},
          "fps": ${preset.fps},
          "durationSeconds": 10.0,
          "musicMood": "upbeat_synth" | "ambient_pulse" | "cinematic_pad",
          "scenes": [
            {
              "id": "scene_1",
              "name": "string",
              "startSec": 0.0,
              "endSec": 3.5,
              "transition": "fade" | "slide_left" | "zoom",
              "backgroundTopColor": "#141824",
              "backgroundBottomColor": "#1E222E",
              "camera": { "startZoom": 1.0, "endZoom": 1.1, "startPanX": 0.0, "endPanX": -0.04, "startPanY": 0.0, "endPanY": 0.0 },
              "stickmen": [
                { "id": "actor1", "label": "Name", "colorHex": "#E4845F", "startX": 0.2, "endX": 0.7, "y": 0.72, "scale": 1.0, "poseStart": "walk", "poseEnd": "jump", "cyclesPerSecond": 2.0 }
              ],
              "canvasShapes": [ { "shape": "star", "colorHex": "#E7BC7E", "xStart": 0.2, "yStart": 0.25, "xEnd": 0.8, "yEnd": 0.25, "radiusNorm": 0.05, "alpha": 0.8 } ],
              "texts": [ { "text": "Title", "xNorm": 0.5, "yNorm": 0.14, "colorHex": "#ECEAE4", "fontSizeSp": 22, "animation": "typewriter" } ],
              "subtitles": [ { "text": "Caption", "startSec": 0.2, "endSec": 3.0 } ],
              "sfxCues": [ { "type": "footstep" | "whoosh" | "pop" | "chime" | "impact", "atSec": 1.0, "gain": 0.5 } ]
            }
          ]
        }
        Supported stickman poses: idle, walk, run, wave, jump, point, dance, type.
        Return ONLY raw JSON.
    """.trimIndent()

    private fun extractJsonObject(raw: String): String {
        val trimmed = raw.trim()
        val fenceRegex = Regex("```(?:[a-zA-Z0-9_-]*)\\s*([\\s\\S]*?)```")
        val fencedBlocks = fenceRegex.findAll(trimmed)
            .mapNotNull { it.groupValues.getOrNull(1)?.trim() }
            .toList()

        // Prefer a fenced block that explicitly contains "scenes"
        for (block in fencedBlocks) {
            if (block.contains("\"scenes\"")) {
                val sliced = sliceBalancedOrOuterBraces(block)
                if (sliced != null) return sliced
            }
        }
        // Fallback to any fenced block containing a JSON object
        for (block in fencedBlocks) {
            val sliced = sliceBalancedOrOuterBraces(block)
            if (sliced != null && sliced.contains("\"scenes\"")) return sliced
        }

        // Scan raw response around "scenes" when not enclosed in a clean fence
        val scenesIdx = trimmed.indexOf("\"scenes\"")
        if (scenesIdx >= 0) {
            var start = trimmed.lastIndexOf('{', scenesIdx)
            while (start >= 0) {
                val balanced = sliceBalancedObjectFrom(trimmed, start)
                if (balanced != null && balanced.contains("\"scenes\"")) {
                    return balanced
                }
                start = if (start > 0) trimmed.lastIndexOf('{', start - 1) else -1
            }
        }

        val fallback = fencedBlocks.firstNotNullOfOrNull { sliceBalancedOrOuterBraces(it) }
            ?: sliceBalancedOrOuterBraces(trimmed)
        return requireNotNull(fallback) {
            "No JSON object found in scene specification."
        }
    }

    private fun sliceBalancedOrOuterBraces(text: String): String? {
        val firstBrace = text.indexOf('{')
        if (firstBrace < 0) return null
        return sliceBalancedObjectFrom(text, firstBrace) ?: run {
            val lastBrace = text.lastIndexOf('}')
            if (lastBrace > firstBrace) text.substring(firstBrace, lastBrace + 1) else null
        }
    }

    private fun sliceBalancedObjectFrom(text: String, startIdx: Int): String? {
        if (startIdx < 0 || startIdx >= text.length || text[startIdx] != '{') return null
        var depth = 0
        var inString = false
        var escaped = false
        for (i in startIdx until text.length) {
            val ch = text[i]
            if (escaped) {
                escaped = false
                continue
            }
            if (ch == '\\' && inString) {
                escaped = true
                continue
            }
            if (ch == '"') {
                inString = !inString
                continue
            }
            if (!inString) {
                if (ch == '{') depth++
                else if (ch == '}') {
                    depth--
                    if (depth == 0) {
                        return text.substring(startIdx, i + 1)
                    }
                }
            }
        }
        return null
    }

    private fun normalizeFlexibleSceneJson(rawJson: String): String {
        val rootElement = runCatching { json.parseToJsonElement(rawJson) }.getOrNull() as? JsonObject
            ?: return rawJson
        val rawScenes = (rootElement["scenes"] as? JsonArray) ?: return rawJson

        var cursorSec = 0f
        var maxEndSec = 0f
        val normalizedScenes = mutableListOf<JsonElement>()

        for ((idx, el) in rawScenes.withIndex()) {
            val sceneObj = el as? JsonObject ?: continue
            val sceneDuration = sceneObj["durationSec"]?.asFloatOrNull()
                ?: sceneObj["duration"]?.asFloatOrNull()
                ?: sceneObj["durationSeconds"]?.asFloatOrNull()
            val rawStart = sceneObj["startSec"]?.asFloatOrNull() ?: cursorSec
            val rawEnd = sceneObj["endSec"]?.asFloatOrNull()
                ?: (rawStart + (sceneDuration ?: 3.5f))
            val safeEnd = if (rawEnd > rawStart + 0.1f) rawEnd else rawStart + 3.5f
            cursorSec = safeEnd
            if (safeEnd > maxEndSec) maxEndSec = safeEnd

            val bgFlat = sceneObj["backgroundColor"]?.asStringOrNull()
            val bgTop = sceneObj["backgroundTopColor"]?.asStringOrNull() ?: bgFlat
            val bgBottom = sceneObj["backgroundBottomColor"]?.asStringOrNull() ?: bgFlat

            val rawStickmen = (sceneObj["stickmen"] as? JsonArray)
                ?: (sceneObj["actors"] as? JsonArray)
                ?: (sceneObj["characters"] as? JsonArray)

            val normalizedStickmen = rawStickmen?.mapNotNull { actorEl ->
                val a = actorEl as? JsonObject ?: return@mapNotNull null
                val poseFallback = a["pose"]?.asStringOrNull() ?: a["action"]?.asStringOrNull()
                val poseStart = a["poseStart"]?.asStringOrNull() ?: poseFallback
                val poseEnd = a["poseEnd"]?.asStringOrNull() ?: poseFallback ?: poseStart
                val xFallback = a["x"]?.asFloatOrNull()
                val startX = a["startX"]?.asFloatOrNull() ?: xFallback
                val endX = a["endX"]?.asFloatOrNull() ?: xFallback ?: startX
                val colorHex = a["colorHex"]?.asStringOrNull() ?: a["color"]?.asStringOrNull()
                val label = a["label"]?.asStringOrNull() ?: a["name"]?.asStringOrNull()

                buildJsonObject {
                    a.forEach { (k, v) -> put(k, v) }
                    if (!label.isNullOrBlank()) put("label", JsonPrimitive(label))
                    if (!colorHex.isNullOrBlank()) put("colorHex", JsonPrimitive(colorHex))
                    if (startX != null) put("startX", JsonPrimitive(startX))
                    if (endX != null) put("endX", JsonPrimitive(endX))
                    if (!poseStart.isNullOrBlank()) put("poseStart", JsonPrimitive(poseStart))
                    if (!poseEnd.isNullOrBlank()) put("poseEnd", JsonPrimitive(poseEnd))
                }
            }

            val rawOverlays = sceneObj["svgOverlays"] as? JsonArray
            val normalizedOverlays = rawOverlays?.mapNotNull { ovEl ->
                val ov = ovEl as? JsonObject ?: return@mapNotNull null
                val markupOrPath = ov["svgMarkup"]?.asStringOrNull()
                    ?: ov["svg"]?.asStringOrNull()
                    ?: ov["src"]?.asStringOrNull()
                    ?: ov["file"]?.asStringOrNull()
                    ?: ov["asset"]?.asStringOrNull()
                    ?: ov["path"]?.asStringOrNull()
                buildJsonObject {
                    ov.forEach { (k, v) -> put(k, v) }
                    if (!markupOrPath.isNullOrBlank()) put("svgMarkup", JsonPrimitive(markupOrPath))
                }
            }

            val existingSubs = sceneObj["subtitles"] as? JsonArray
            val captionStr = sceneObj["caption"]?.asStringOrNull()
                ?: sceneObj["subtitle"]?.asStringOrNull()
                ?: sceneObj["narration"]?.asStringOrNull()

            val existingTexts = sceneObj["texts"] as? JsonArray
            val sceneTitleStr = sceneObj["title"]?.asStringOrNull()
                ?: sceneObj["headline"]?.asStringOrNull()

            val normalizedScene = buildJsonObject {
                sceneObj.forEach { (k, v) -> put(k, v) }
                if (sceneObj["id"] == null) put("id", JsonPrimitive("scene_${idx + 1}"))
                put("startSec", JsonPrimitive(rawStart))
                put("endSec", JsonPrimitive(safeEnd))
                if (!bgTop.isNullOrBlank()) put("backgroundTopColor", JsonPrimitive(bgTop))
                if (!bgBottom.isNullOrBlank()) put("backgroundBottomColor", JsonPrimitive(bgBottom))
                if (normalizedStickmen != null) {
                    put("stickmen", JsonArray(normalizedStickmen))
                }
                if (normalizedOverlays != null) {
                    put("svgOverlays", JsonArray(normalizedOverlays))
                }
                if ((existingSubs == null || existingSubs.isEmpty()) && !captionStr.isNullOrBlank()) {
                    put(
                        "subtitles",
                        buildJsonArray {
                            add(
                                buildJsonObject {
                                    put("text", JsonPrimitive(captionStr))
                                    put("startSec", JsonPrimitive(rawStart))
                                    put("endSec", JsonPrimitive(safeEnd))
                                }
                            )
                        }
                    )
                }
                if ((existingTexts == null || existingTexts.isEmpty()) && !sceneTitleStr.isNullOrBlank()) {
                    put(
                        "texts",
                        buildJsonArray {
                            add(
                                buildJsonObject {
                                    put("text", JsonPrimitive(sceneTitleStr))
                                    put("xNorm", JsonPrimitive(0.5f))
                                    put("yNorm", JsonPrimitive(0.14f))
                                    put("colorHex", JsonPrimitive("#ECEAE4"))
                                    put("fontSizeSp", JsonPrimitive(20f))
                                    put("animation", JsonPrimitive("typewriter"))
                                }
                            )
                        }
                    )
                }
            }
            normalizedScenes.add(normalizedScene)
        }

        val explicitDuration = rootElement["durationSeconds"]?.asFloatOrNull()
            ?: rootElement["duration"]?.asFloatOrNull()
            ?: rootElement["totalDuration"]?.asFloatOrNull()
        val resolvedDuration = when {
            explicitDuration != null && explicitDuration >= maxEndSec -> explicitDuration
            maxEndSec > 0f -> maxEndSec
            else -> 10f
        }

        val rebuilt = buildJsonObject {
            rootElement.forEach { (k, v) -> put(k, v) }
            put("durationSeconds", JsonPrimitive(resolvedDuration))
            put("scenes", JsonArray(normalizedScenes))
        }
        return json.encodeToString(JsonObject.serializer(), rebuilt)
    }

    private fun JsonElement.asStringOrNull(): String? = runCatching {
        val p = jsonPrimitive
        if (p.isString) p.content else p.content
    }.getOrNull()

    private fun JsonElement.asFloatOrNull(): Float? = runCatching {
        jsonPrimitive.floatOrNull ?: jsonPrimitive.content.toFloatOrNull()
    }.getOrNull()
}
