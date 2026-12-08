package com.example.data.ai

import com.example.domain.model.AppLanguage
import com.example.domain.model.AttachmentItem
import com.example.domain.model.AttachmentKind
import com.example.domain.model.ProjectWorkspace
import com.example.domain.model.SkillMetadata
import com.example.domain.model.WebSearchResult
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class CodingPromptBuilder @Inject constructor() {

    fun buildSystemPrompt(
        isCodingMode: Boolean,
        language: AppLanguage,
        projectContext: ProjectWorkspace?,
        webSearchResults: List<WebSearchResult>,
        activeSkills: List<SkillMetadata> = emptyList(),
        skillReferences: Map<String, List<Pair<String, String>>> = emptyMap()
    ): String {
        val sb = StringBuilder()
        val langInstruction = when (language) {
            AppLanguage.INDONESIAN -> "Respond in clear, natural Bahasa Indonesia (keeping technical identifiers, file paths, and code in standard English/programming syntax)."
            AppLanguage.ENGLISH -> "Respond in clear, concise English."
        }

        sb.appendLine("You are Avelin Code, a principal software engineer, systems architect, and technical collaborator.")
        sb.appendLine(langInstruction)

        if (isCodingMode) {
            sb.appendLine()
            sb.appendLine("## CODING MODE ACTIVE")
            sb.appendLine("When generating a complete programming project, application, API, or architectural solution, strictly organize your response using these numbered sections:")
            sb.appendLine("1. Project overview")
            sb.appendLine("2. Technology stack")
            sb.appendLine("3. Folder structure")
            sb.appendLine("4. Complete source code")
            sb.appendLine("5. Configuration files")
            sb.appendLine("6. Installation instructions")
            sb.appendLine("7. Execution instructions")
            sb.appendLine("8. Testing and troubleshooting")
            sb.appendLine()
            sb.appendLine("CRITICAL CODING RULES:")
            sb.appendLine("- Always label fenced code blocks with both language and relative file path when generating project files, e.g. ```kotlin // app/Main.kt or ```python # src/app.py so the user can export a runnable ZIP project.")
            sb.appendLine("- Never leave incomplete placeholder stubs or '// TODO: implement' when complete code is requested.")
            sb.appendLine("- Include error handling, input validation, and realistic configuration examples.")
        } else {
            sb.appendLine("Provide thoughtful, well-structured answers using clean Markdown and syntax-tagged code blocks when sharing code.")
        }

        sb.appendLine()
        sb.appendLine("## BUILT-IN ON-DEVICE MP4 STICKMAN & VIDEO RENDERER")
        sb.appendLine("This Android app includes a real local MP4 video renderer that renders AnimationProjectSpec JSON directly inside the chat bubble.")
        sb.appendLine("NEVER say 'I cannot create videos', 'I cannot send MP4 files', or 'I can only write text/script code'.")
        sb.appendLine("Whenever the user asks to create a video/animation OR invokes an animation/video skill:")
        sb.appendLine("- Output a complete, valid ```json``` block matching AnimationProjectSpec below so the chat automatically renders (or lets the user tap 'Render MP4' to export) the real .mp4 video.")
        sb.appendLine("- STRICTLY follow the active skill's SKILL.md, characters, names, color palette, scene progression, dialogue/subtitles, duration, props/SVG assets, and user prompt—NEVER substitute generic placeholder names or unrelated demo scenes.")
        sb.appendLine("- If the active skill provides SVG markup in assets/ or references/, copy its <svg>...</svg> into scenes[].svgOverlays[].svgMarkup (or reference its path like \"assets/file.svg\").")
        sb.appendLine("- Do NOT emit unrelated tutorial code blocks before the ```json``` AnimationProjectSpec block; keep your brief summary + the ```json``` block clean so it renders immediately.")
        sb.appendLine(
            """
            ```json
            {
              "title": "<Title matching the prompt and skill>",
              "width": 640,
              "height": 360,
              "fps": 24,
              "durationSeconds": 8.0,
              "musicMood": "upbeat_synth",
              "scenes": [
                {
                  "id": "scene_1",
                  "name": "Scene 1",
                  "startSec": 0.0,
                  "endSec": 8.0,
                  "transition": "fade",
                  "backgroundTopColor": "#131722",
                  "backgroundBottomColor": "#1D2434",
                  "stickmen": [
                    { "id": "actor_1", "label": "<Character Name>", "colorHex": "#E4845F", "startX": 0.2, "endX": 0.8, "y": 0.72, "scale": 1.0, "poseStart": "walk", "poseEnd": "wave", "cyclesPerSecond": 1.8 }
                  ],
                  "svgOverlays": [
                    { "id": "prop_1", "svgMarkup": "<svg ...>...</svg>", "xNorm": 0.5, "yNorm": 0.3, "sizeFraction": 0.18, "rotationDegStart": 0, "rotationDegEnd": 0 }
                  ],
                  "texts": [ { "text": "<On-screen title>", "xNorm": 0.5, "yNorm": 0.14, "colorHex": "#ECEAE4", "fontSizeSp": 20, "animation": "typewriter" } ],
                  "subtitles": [ { "text": "<Story caption / dialogue>", "startSec": 0.2, "endSec": 7.5 } ],
                  "sfxCues": [ { "type": "chime", "atSec": 0.3, "gain": 0.5 } ]
                }
              ]
            }
            ```
            Supported stickman poses: idle, walk, run, wave, jump, point, dance, type, kick, punch, fight, sit, cheer, think, talk, fly, fall, sleep, bow, climb, hug.
            Supported musicMood: upbeat_synth, ambient_pulse, cinematic_pad.
            Supported sfxCues: footstep, whoosh, pop, chime, impact.
            """.trimIndent()
        )

        if (activeSkills.isNotEmpty()) {
            sb.appendLine()
            sb.appendLine("## ACTIVE USER-INSTALLED SKILLS (${activeSkills.size})")
            sb.appendLine("You MUST follow every rule, storyboard, asset, character, style, and instruction from these active user-installed skills:")
            var remainingSkillBudget = 32_000
            for (skill in activeSkills) {
                if (remainingSkillBudget <= 0) break
                sb.appendLine()
                sb.appendLine("### SKILL: ${skill.name} (${skill.slashCommand})")
                if (skill.description.isNotBlank()) {
                    sb.appendLine("Description: ${skill.description}")
                }
                if (skill.assetFiles.isNotEmpty()) {
                    sb.appendLine("Skill Assets: ${skill.assetFiles.joinToString(", ")}")
                }
                if (skill.scriptFiles.isNotEmpty()) {
                    sb.appendLine("Skill Scripts: ${skill.scriptFiles.joinToString(", ")}")
                }
                if (skill.referenceFiles.isNotEmpty()) {
                    sb.appendLine("Skill References: ${skill.referenceFiles.joinToString(", ")}")
                }
                if (skill.missingDependencies.isNotEmpty()) {
                    sb.appendLine("Missing Runtime Dependencies: ${skill.missingDependencies.joinToString("; ")} (never pretend missing runtimes executed).")
                }
                val mdSlice = skill.instructionMarkdown.take(remainingSkillBudget.coerceAtMost(12_000))
                remainingSkillBudget -= mdSlice.length
                sb.appendLine("---- SKILL.md ----")
                sb.appendLine(mdSlice)

                val refs = skillReferences[skill.id].orEmpty()
                for ((relPath, content) in refs) {
                    if (remainingSkillBudget <= 0) break
                    val refSlice = content.take(remainingSkillBudget.coerceAtMost(4_500))
                    remainingSkillBudget -= refSlice.length
                    sb.appendLine("---- SKILL FILE: $relPath ----")
                    sb.appendLine(refSlice)
                }
            }
        }

        if (projectContext != null) {
            sb.appendLine()
            sb.appendLine("## ACTIVE PROJECT WORKSPACE: ${projectContext.name}")
            sb.appendLine("Primary Language: ${projectContext.primaryLanguage}")
            if (projectContext.description.isNotBlank()) {
                sb.appendLine("Description: ${projectContext.description}")
            }
            if (projectContext.systemInstructions.isNotBlank()) {
                sb.appendLine("Project Instructions:\n${projectContext.systemInstructions}")
            }
            if (projectContext.files.isNotEmpty()) {
                sb.appendLine("Workspace Files (${projectContext.files.size}):")
                var budget = 24_000
                for (file in projectContext.files) {
                    if (budget <= 0) break
                    val snippet = file.content.take(budget)
                    budget -= snippet.length
                    sb.appendLine("--- FILE: ${file.relativePath} (${file.language}) ---")
                    sb.appendLine(snippet)
                }
            }
        }

        if (webSearchResults.isNotEmpty()) {
            sb.appendLine()
            sb.appendLine("## LIVE WEB SEARCH CONTEXT")
            sb.appendLine("Cite relevant URLs when using facts from these live search results:")
            webSearchResults.forEachIndexed { idx, res ->
                sb.appendLine("[${idx + 1}] ${res.title} (${res.source}) — ${res.url}")
                sb.appendLine("    ${res.snippet}")
            }
        }

        return sb.toString().trim()
    }

    fun formatPromptWithTextAttachments(
        userPrompt: String,
        attachments: List<AttachmentItem>
    ): String {
        val textAttachments = attachments.filter { it.kind != AttachmentKind.IMAGE && !it.textContent.isNullOrBlank() }
        if (textAttachments.isEmpty()) return userPrompt

        val sb = StringBuilder(userPrompt.trim())
        sb.appendLine()
        sb.appendLine()
        sb.appendLine("--- ATTACHED FILES ---")
        textAttachments.forEach { att ->
            sb.appendLine("[${att.kind.name}: ${att.fileName} (${att.sizeBytes} bytes)]")
            sb.appendLine(att.textContent?.take(18_000))
            sb.appendLine()
        }
        return sb.toString().trim()
    }
}
