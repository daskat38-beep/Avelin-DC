package com.example.data.skills

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import com.example.data.runtime.LocalExecutionManager
import com.example.domain.model.RenderPreset
import com.example.domain.model.SandboxExecutionResult
import com.example.domain.model.SkillExecutionLogEntry
import com.example.domain.model.SkillMetadata
import com.example.domain.model.StagedSkillPackage
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.util.Locale
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
private data class SkillManifestDto(
    val id: String = "",
    val name: String = "",
    val version: String = "",
    val author: String = "",
    val description: String = "",
    val slashCommand: String = "",
    val command: String = "",
    val approvedTools: List<String> = emptyList(),
    val requiredRuntimes: List<String> = emptyList(),
    val dependencies: List<String> = emptyList(),
    val permissions: List<String> = emptyList()
)

private data class ParsedFrontmatter(
    val fields: Map<String, String> = emptyMap(),
    val lists: Map<String, List<String>> = emptyMap(),
    val body: String = ""
)

/**
 * Universal Empty-by-Default Skills & Plugin Manager.
 *
 * Strictly zero preloaded/sample/fabricated skills:
 * - Fresh install begins completely empty (`installedSkills == emptyList()`).
 * - Imports ZIP packages, standalone SKILL.md files, or SAF skill folders via two-phase staging & inspection.
 * - Persists original package archive, extracted files, parsed metadata, dependencies, and permission grants
 *   under `filesDir/installed_skills/<id>/`.
 * - Enforces Zip-Slip checks, archive size limits, explicit user script permission grants, and honest runtime checks.
 */
@Singleton
class SkillsManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val executionManager: LocalExecutionManager
) {
    companion object {
        private const val MAX_ARCHIVE_UNCOMPRESSED_BYTES = 50L * 1024L * 1024L
        private const val MAX_ARCHIVE_ENTRY_COUNT = 500
    }

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        prettyPrint = true
    }

    private val installedSkillsDir: File
        get() = File(context.filesDir, "installed_skills").apply { mkdirs() }

    private val stagingSkillsDir: File
        get() = File(context.filesDir, "staging_skills").apply { mkdirs() }

    private val _installedSkills = MutableStateFlow<List<SkillMetadata>>(emptyList())
    val installedSkills: StateFlow<List<SkillMetadata>> = _installedSkills.asStateFlow()

    private val _executionLogs = MutableStateFlow<List<SkillExecutionLogEntry>>(emptyList())
    val executionLogs: StateFlow<List<SkillExecutionLogEntry>> = _executionLogs.asStateFlow()

    init {
        refreshInstalledSkillsSync()
    }

    fun refreshInstalledSkillsSync(): List<SkillMetadata> {
        val loaded = loadPersistedSkillsFromDisk()
        _installedSkills.value = loaded
        return loaded
    }

    suspend fun loadAvailableSkills(): List<SkillMetadata> = withContext(Dispatchers.IO) {
        refreshInstalledSkillsSync()
    }

    private fun loadPersistedSkillsFromDisk(): List<SkillMetadata> {
        val dirs = installedSkillsDir.listFiles()
            ?.filter { it.isDirectory && !it.name.startsWith("temp_") }
            .orEmpty()

        return dirs.mapNotNull { skillDir ->
            val metadataFile = File(skillDir, "metadata.json")
            val extractedDir = File(skillDir, "extracted")
            if (metadataFile.exists()) {
                runCatching {
                    val saved = json.decodeFromString<SkillMetadata>(metadataFile.readText(Charsets.UTF_8))
                    val liveMd = File(extractedDir, "SKILL.md")
                        .takeIf { it.exists() }
                        ?.readText(Charsets.UTF_8)
                        ?: saved.instructionMarkdown
                    saved.copy(
                        instructionMarkdown = liveMd,
                        isInstalledUserSkill = true,
                        storagePath = skillDir.absolutePath
                    )
                }.getOrNull()
            } else if (File(extractedDir, "SKILL.md").exists() || File(skillDir, "SKILL.md").exists()) {
                // Legacy folder fallback if metadata.json absent
                val root = if (File(extractedDir, "SKILL.md").exists()) extractedDir else skillDir
                runCatching {
                    inspectExtractedDir(
                        extractedDir = root,
                        originalPackageName = skillDir.name,
                        sourceFormat = "ZIP",
                        storagePath = skillDir.absolutePath
                    ).first
                }.getOrNull()
            } else {
                null
            }
        }.sortedByDescending { it.installedAtMillis }
    }

    suspend fun stageSkillFromUri(uri: Uri): Result<StagedSkillPackage> = withContext(Dispatchers.IO) {
        runCatching {
            val displayName = queryDisplayName(uri) ?: uri.lastPathSegment?.substringAfterLast('/') ?: "uploaded_skill"
            val mimeType = context.contentResolver.getType(uri).orEmpty().lowercase(Locale.US)
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: throw IllegalArgumentException("Unable to read selected file from Android storage.")

            if (bytes.isEmpty()) {
                throw IllegalArgumentException("Selected file '$displayName' is empty.")
            }

            val looksLikeZip = (bytes.size >= 2 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()) ||
                displayName.endsWith(".zip", ignoreCase = true) ||
                mimeType.contains("zip")

            if (looksLikeZip) {
                stageSkillZipStreamInternal(displayName, ByteArrayInputStream(bytes), bytes)
            } else if (displayName.endsWith(".md", ignoreCase = true) ||
                displayName.endsWith(".markdown", ignoreCase = true) ||
                mimeType.startsWith("text/")
            ) {
                stageSkillMarkdownInternal(displayName, bytes)
            } else {
                throw IllegalArgumentException("Unsupported format for '$displayName'. Upload a .zip skill package, SKILL.md, or a skill folder.")
            }
        }
    }

    suspend fun stageSkillZipStream(displayName: String, inputStream: InputStream): Result<StagedSkillPackage> =
        withContext(Dispatchers.IO) {
            runCatching {
                val rawBytes = inputStream.readBytes()
                if (rawBytes.isEmpty()) {
                    throw IllegalArgumentException("Skill ZIP archive '$displayName' is empty.")
                }
                stageSkillZipStreamInternal(displayName, ByteArrayInputStream(rawBytes), rawBytes)
            }
        }

    suspend fun stageSkillMarkdownText(displayName: String, markdownContent: String): Result<StagedSkillPackage> =
        withContext(Dispatchers.IO) {
            runCatching {
                val bytes = markdownContent.toByteArray(Charsets.UTF_8)
                stageSkillMarkdownInternal(displayName, bytes)
            }
        }

    suspend fun stageSkillFolderUri(treeUri: Uri): Result<StagedSkillPackage> = withContext(Dispatchers.IO) {
        runCatching {
            val rootDocId = DocumentsContract.getTreeDocumentId(treeUri)
            val stagingId = UUID.randomUUID().toString()
            val stagingRoot = File(stagingSkillsDir, stagingId).apply { mkdirs() }
            val extractedDir = File(stagingRoot, "extracted").apply { mkdirs() }
            val originalDir = File(stagingRoot, "original").apply { mkdirs() }

            var folderDisplayName = rootDocId.substringAfterLast('/').substringAfterLast(':').ifBlank { "skill-folder" }
            val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootDocId)
            context.contentResolver.query(
                docUri,
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    cursor.getString(0)?.takeIf { it.isNotBlank() }?.let { folderDisplayName = it }
                }
            }

            var totalBytes = 0L
            var fileCount = 0

            fun copyTree(parentDocId: String, targetDir: File) {
                val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
                context.contentResolver.query(
                    childrenUri,
                    arrayOf(
                        DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                        DocumentsContract.Document.COLUMN_MIME_TYPE
                    ),
                    null,
                    null,
                    null
                )?.use { cursor ->
                    val idIdx = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                    val nameIdx = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                    val mimeIdx = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
                    while (cursor.moveToNext()) {
                        val childId = cursor.getString(idIdx)
                        val childName = sanitizeRelativeSegment(cursor.getString(nameIdx).orEmpty())
                        if (childName.isBlank()) continue
                        val childMime = cursor.getString(mimeIdx).orEmpty()
                        val outTarget = File(targetDir, childName)
                        if (!outTarget.canonicalPath.startsWith(extractedDir.canonicalPath + File.separator)) {
                            throw SecurityException("Invalid folder entry path traversal: $childName")
                        }

                        if (childMime == DocumentsContract.Document.MIME_TYPE_DIR) {
                            outTarget.mkdirs()
                            copyTree(childId, outTarget)
                        } else {
                            fileCount++
                            if (fileCount > MAX_ARCHIVE_ENTRY_COUNT) {
                                throw IllegalArgumentException("Skill folder exceeds $MAX_ARCHIVE_ENTRY_COUNT files limit.")
                            }
                            val fileUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childId)
                            context.contentResolver.openInputStream(fileUri)?.use { input ->
                                outTarget.parentFile?.mkdirs()
                                FileOutputStream(outTarget).use { out ->
                                    val buffer = ByteArray(8192)
                                    while (true) {
                                        val read = input.read(buffer)
                                        if (read <= 0) break
                                        totalBytes += read
                                        if (totalBytes > MAX_ARCHIVE_UNCOMPRESSED_BYTES) {
                                            throw IllegalArgumentException("Skill folder exceeds 50 MB size limit.")
                                        }
                                        out.write(buffer, 0, read)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            copyTree(rootDocId, extractedDir)
            normalizeSkillRootIfWrapped(extractedDir)

            if (!File(extractedDir, "SKILL.md").exists()) {
                stagingRoot.deleteRecursively()
                throw IllegalArgumentException("Selected folder '$folderDisplayName' does not contain a SKILL.md file.")
            }

            // Persist a ZIP archive backup of the imported folder in original/
            val backupZip = File(originalDir, "${slugify(folderDisplayName).ifBlank { "skill" }}.zip")
            zipDirectory(extractedDir, backupZip)

            buildStagedPackage(
                stagingId = stagingId,
                extractedDir = extractedDir,
                originalPackageName = folderDisplayName,
                sourceFormat = "FOLDER"
            )
        }
    }

    private fun stageSkillMarkdownInternal(displayName: String, bytes: ByteArray): StagedSkillPackage {
        val text = bytes.toString(Charsets.UTF_8)
        if (text.isBlank()) {
            throw IllegalArgumentException("Uploaded SKILL.md is empty.")
        }

        val stagingId = UUID.randomUUID().toString()
        val stagingRoot = File(stagingSkillsDir, stagingId).apply { mkdirs() }
        val extractedDir = File(stagingRoot, "extracted").apply { mkdirs() }
        val originalDir = File(stagingRoot, "original").apply { mkdirs() }

        val safeOriginalName = sanitizeRelativeSegment(displayName).ifBlank { "SKILL.md" }
        File(originalDir, safeOriginalName).writeBytes(bytes)
        File(extractedDir, "SKILL.md").writeBytes(bytes)

        return buildStagedPackage(
            stagingId = stagingId,
            extractedDir = extractedDir,
            originalPackageName = safeOriginalName,
            sourceFormat = "SKILL_MD"
        )
    }

    private fun stageSkillZipStreamInternal(
        displayName: String,
        inputStream: InputStream,
        rawBytes: ByteArray
    ): StagedSkillPackage {
        val stagingId = UUID.randomUUID().toString()
        val stagingRoot = File(stagingSkillsDir, stagingId).apply { mkdirs() }
        val extractedDir = File(stagingRoot, "extracted").apply { mkdirs() }
        val originalDir = File(stagingRoot, "original").apply { mkdirs() }

        val safeZipName = sanitizeRelativeSegment(displayName).ifBlank { "skill.zip" }
        File(originalDir, safeZipName).writeBytes(rawBytes)

        var totalBytes = 0L
        var entryCount = 0

        try {
            val extractedRootCanonical = extractedDir.canonicalPath
            ZipInputStream(inputStream).use { zis ->
                var entry: ZipEntry? = zis.nextEntry
                while (entry != null) {
                    val rawEntryName = entry.name
                    if (rawEntryName.isBlank()) {
                        entry = zis.nextEntry
                        continue
                    }
                    // Strict Zip-Slip prevention
                    if (rawEntryName.contains("..") ||
                        rawEntryName.startsWith("/") ||
                        rawEntryName.startsWith("\\") ||
                        rawEntryName.contains(":")
                    ) {
                        throw SecurityException("Security blocked unsafe ZIP entry path: $rawEntryName")
                    }

                    entryCount++
                    if (entryCount > MAX_ARCHIVE_ENTRY_COUNT) {
                        throw IllegalArgumentException("ZIP archive exceeds maximum $MAX_ARCHIVE_ENTRY_COUNT entries.")
                    }

                    val outFile = File(extractedDir, rawEntryName)
                    val outCanonical = outFile.canonicalPath
                    if (!outCanonical.startsWith(extractedRootCanonical + File.separator) &&
                        outCanonical != extractedRootCanonical
                    ) {
                        throw SecurityException("Security blocked ZIP path traversal outside sandbox: $rawEntryName")
                    }

                    if (entry.isDirectory) {
                        outFile.mkdirs()
                    } else {
                        outFile.parentFile?.mkdirs()
                        FileOutputStream(outFile).use { fos ->
                            val buffer = ByteArray(8192)
                            while (true) {
                                val read = zis.read(buffer)
                                if (read <= 0) break
                                totalBytes += read
                                if (totalBytes > MAX_ARCHIVE_UNCOMPRESSED_BYTES) {
                                    throw IllegalArgumentException("ZIP archive exceeds 50 MB uncompressed limit.")
                                }
                                fos.write(buffer, 0, read)
                            }
                        }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }

            if (entryCount == 0) {
                throw IllegalArgumentException("Uploaded file '$safeZipName' is not a valid or non-empty ZIP package.")
            }

            normalizeSkillRootIfWrapped(extractedDir)

            if (!File(extractedDir, "SKILL.md").exists()) {
                throw IllegalArgumentException("Uploaded ZIP package '$safeZipName' does not contain a SKILL.md file.")
            }

            return buildStagedPackage(
                stagingId = stagingId,
                extractedDir = extractedDir,
                originalPackageName = safeZipName,
                sourceFormat = "ZIP"
            )
        } catch (t: Throwable) {
            stagingRoot.deleteRecursively()
            throw t
        }
    }

    private fun buildStagedPackage(
        stagingId: String,
        extractedDir: File,
        originalPackageName: String,
        sourceFormat: String
    ): StagedSkillPackage {
        val stagingRoot = File(stagingSkillsDir, stagingId)
        File(stagingRoot, "staging_source.txt").writeText("$sourceFormat\n$originalPackageName", Charsets.UTF_8)
        val (skill, warnings) = inspectExtractedDir(
            extractedDir = extractedDir,
            originalPackageName = originalPackageName,
            sourceFormat = sourceFormat,
            storagePath = ""
        )
        val detectedFiles = extractedDir.walkTopDown()
            .filter { it.isFile }
            .map { it.relativeTo(extractedDir).path.replace('\\', '/') }
            .sorted()
            .toList()

        return StagedSkillPackage(
            stagingId = stagingId,
            detectedSkill = skill,
            detectedFiles = detectedFiles,
            warnings = warnings
        )
    }

    suspend fun confirmInstallStagedSkill(
        stagingId: String,
        grantScriptPermission: Boolean = false
    ): Result<SkillMetadata> = withContext(Dispatchers.IO) {
        runCatching {
            val stagingRoot = File(stagingSkillsDir, stagingId)
            val stagedExtracted = File(stagingRoot, "extracted")
            val stagedOriginal = File(stagingRoot, "original")
            if (!stagedExtracted.exists() || !File(stagedExtracted, "SKILL.md").exists()) {
                throw IllegalStateException("Staged skill package is no longer available. Please upload again.")
            }

            val metaLines = File(stagingRoot, "staging_source.txt")
                .takeIf { it.exists() }
                ?.readLines(Charsets.UTF_8)
                .orEmpty()
            val sourceFormat = metaLines.getOrNull(0).orEmpty().ifBlank { "ZIP" }
            val originalName = metaLines.getOrNull(1).orEmpty()
                .ifBlank { stagedOriginal.listFiles()?.firstOrNull()?.name ?: stagingId }

            val (inspected, _) = inspectExtractedDir(
                extractedDir = stagedExtracted,
                originalPackageName = originalName,
                sourceFormat = sourceFormat,
                storagePath = ""
            )

            // Ensure slash command does not collide with another already installed skill ID
            val uniqueSlash = ensureUniqueSlashCommand(inspected.slashCommand, inspected.id)

            val finalDir = File(installedSkillsDir, inspected.id)
            if (finalDir.exists()) {
                finalDir.deleteRecursively()
            }
            finalDir.mkdirs()

            val finalExtracted = File(finalDir, "extracted").apply { mkdirs() }
            val finalOriginal = File(finalDir, "original").apply { mkdirs() }

            stagedExtracted.copyRecursively(finalExtracted, overwrite = true)
            if (stagedOriginal.exists()) {
                stagedOriginal.copyRecursively(finalOriginal, overwrite = true)
            }

            val finalMeta = inspected.copy(
                slashCommand = uniqueSlash,
                enabled = true,
                isInstalledUserSkill = true,
                scriptExecutionGranted = grantScriptPermission,
                storagePath = finalDir.absolutePath,
                installedAtMillis = System.currentTimeMillis()
            )
            File(finalDir, "metadata.json").writeText(json.encodeToString(finalMeta), Charsets.UTF_8)

            stagingRoot.deleteRecursively()
            refreshInstalledSkillsSync()
            appendLog(
                skillId = finalMeta.id,
                action = "INSTALL",
                success = true,
                details = "Installed '${finalMeta.name}' (${finalMeta.slashCommand}) • scripts=${finalMeta.scriptFiles.size}, refs=${finalMeta.referenceFiles.size}, scriptPerm=${finalMeta.scriptExecutionGranted}"
            )
            finalMeta
        }
    }

    suspend fun discardStagedSkill(stagingId: String) = withContext(Dispatchers.IO) {
        runCatching {
            File(stagingSkillsDir, stagingId).deleteRecursively()
        }
        Unit
    }

    suspend fun setSkillEnabled(skillId: String, enabled: Boolean) = withContext(Dispatchers.IO) {
        updatePersistedMetadata(skillId) { it.copy(enabled = enabled) }
        appendLog(
            skillId = skillId,
            action = if (enabled) "ENABLE" else "DISABLE",
            success = true,
            details = if (enabled) "Skill enabled." else "Skill disabled."
        )
    }

    suspend fun setScriptPermissionGranted(skillId: String, granted: Boolean) = withContext(Dispatchers.IO) {
        updatePersistedMetadata(skillId) { it.copy(scriptExecutionGranted = granted) }
        appendLog(
            skillId = skillId,
            action = if (granted) "GRANT_SCRIPT_PERMISSION" else "REVOKE_SCRIPT_PERMISSION",
            success = true,
            details = if (granted) "User granted QuickJS script execution permission." else "User revoked script execution permission."
        )
    }

    suspend fun uninstallSkill(skillId: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val safeId = sanitizeIdSegment(skillId)
            val dir = File(installedSkillsDir, safeId)
            if (!dir.exists()) {
                throw IllegalArgumentException("Skill '$skillId' is not installed.")
            }
            if (!dir.deleteRecursively()) {
                throw IllegalStateException("Failed to remove skill files from storage.")
            }
            refreshInstalledSkillsSync()
            appendLog(
                skillId = safeId,
                action = "UNINSTALL",
                success = true,
                details = "Removed extracted files, original package, and registered slash command."
            )
        }
    }

    fun readSkillMarkdown(skillId: String): String? = readSkillText(skillId, "SKILL.md")

    fun readSkillReferences(skillId: String, maxTotalChars: Int = 22_000): List<Pair<String, String>> {
        val safeId = sanitizeIdSegment(skillId)
        val extractedDir = File(File(installedSkillsDir, safeId), "extracted")
        if (!extractedDir.exists()) return emptyList()

        val collected = mutableListOf<Pair<String, String>>()
        val seenPaths = mutableSetOf<String>()
        var remaining = maxTotalChars
        val candidateSubdirs = listOf("references", "assets", "examples", "config", "configuration", "scripts", "engine")
        for (sub in candidateSubdirs) {
            val subDir = File(extractedDir, sub)
            if (!subDir.exists() || !subDir.isDirectory) continue
            subDir.walkTopDown()
                .filter { it.isFile && isReadableTextFile(it.name) }
                .sortedBy { it.name }
                .forEach { file ->
                    if (remaining <= 0) return@forEach
                    val rel = file.relativeTo(extractedDir).path.replace('\\', '/')
                    if (!seenPaths.add(rel)) return@forEach
                    val text = runCatching { file.readText(Charsets.UTF_8) }.getOrNull() ?: return@forEach
                    val trimmed = text.take(remaining.coerceAtMost(5_000))
                    remaining -= trimmed.length
                    collected.add(rel to trimmed)
                }
        }
        // Also include any extra readable files directly inside the skill root (besides SKILL.md)
        extractedDir.listFiles()
            ?.filter { it.isFile && !it.name.equals("SKILL.md", ignoreCase = true) && isReadableTextFile(it.name) }
            ?.sortedBy { it.name }
            ?.forEach { file ->
                if (remaining <= 0) return@forEach
                val rel = file.relativeTo(extractedDir).path.replace('\\', '/')
                if (!seenPaths.add(rel)) return@forEach
                val text = runCatching { file.readText(Charsets.UTF_8) }.getOrNull() ?: return@forEach
                val trimmed = text.take(remaining.coerceAtMost(4_000))
                remaining -= trimmed.length
                collected.add(rel to trimmed)
            }
        return collected
    }

    fun resolveSkillAssetMarkup(skillIds: List<String>, rawReference: String): String? {
        val cleanRef = rawReference.trim().trimStart('/', '\\')
        if (cleanRef.isBlank() || cleanRef.contains("..")) return null
        if (cleanRef.contains("<svg", ignoreCase = true)) return cleanRef
        val candidates = listOf(cleanRef, "assets/$cleanRef", "examples/$cleanRef", "references/$cleanRef")
        for (skillId in skillIds) {
            for (path in candidates) {
                val text = readSkillText(skillId, path)
                if (!text.isNullOrBlank() && text.contains("<svg", ignoreCase = true)) {
                    return text
                }
            }
        }
        return null
    }

    fun readSkillText(skillId: String, relativeSubPath: String): String? {
        val safeSkill = sanitizeIdSegment(skillId)
        if (safeSkill.isBlank()) return null
        val extractedDir = File(File(installedSkillsDir, safeSkill), "extracted")
        if (!extractedDir.exists()) return null

        val cleanSub = relativeSubPath.trimStart('/', '\\')
        if (cleanSub.contains("..")) return null
        val target = File(extractedDir, cleanSub)
        val rootCanonical = extractedDir.canonicalPath
        val targetCanonical = runCatching { target.canonicalPath }.getOrNull() ?: return null
        if (!targetCanonical.startsWith(rootCanonical + File.separator) || !target.exists() || !target.isFile) {
            return null
        }
        return runCatching { target.readText(Charsets.UTF_8) }.getOrNull()
    }

    fun readSkillAssetText(skillId: String, relativeSubPath: String): String? =
        readSkillText(skillId, relativeSubPath)

    suspend fun runSkillScript(
        skillId: String,
        scriptFileName: String,
        inputJson: String = "{}"
    ): Result<SandboxExecutionResult> = withContext(Dispatchers.IO) {
        val skill = _installedSkills.value.firstOrNull { it.id == skillId }
            ?: return@withContext Result.failure(IllegalArgumentException("Skill '$skillId' is not installed."))

        if (!skill.enabled) {
            val msg = "Skill '${skill.name}' is currently disabled."
            appendLog(skillId, "RUN_SCRIPT", false, msg)
            return@withContext Result.failure(IllegalStateException(msg))
        }

        if (!skill.scriptExecutionGranted) {
            val msg = "Script execution permission not granted for '${skill.name}'. Enable script permission in Plugin Manager first."
            appendLog(skillId, "RUN_SCRIPT", false, msg)
            return@withContext Result.failure(SecurityException(msg))
        }

        val cleanScript = scriptFileName.trimStart('/', '\\')
        if (cleanScript.contains("..") || !skill.scriptFiles.contains(cleanScript)) {
            val msg = "Script '$scriptFileName' was not found in skill package '${skill.name}'."
            appendLog(skillId, "RUN_SCRIPT", false, msg)
            return@withContext Result.failure(SecurityException(msg))
        }

        val lower = cleanScript.lowercase(Locale.US)
        if (lower.endsWith(".py")) {
            val msg = "Missing runtime dependency: Python is not bundled on Android, so '$cleanScript' cannot run natively."
            appendLog(skillId, "RUN_SCRIPT", false, msg)
            return@withContext Result.failure(UnsupportedOperationException(msg))
        }
        if (lower.endsWith(".sh") || lower.endsWith(".bash")) {
            val msg = "Unsupported runtime: POSIX shell scripts ('$cleanScript') are blocked by the Android execution sandbox."
            appendLog(skillId, "RUN_SCRIPT", false, msg)
            return@withContext Result.failure(SecurityException(msg))
        }
        if (!lower.endsWith(".js") && !lower.endsWith(".mjs")) {
            val msg = "Unsupported script format '$cleanScript'. Only sandboxed JavaScript (.js/.mjs) is runnable locally."
            appendLog(skillId, "RUN_SCRIPT", false, msg)
            return@withContext Result.failure(UnsupportedOperationException(msg))
        }

        val scriptContent = readSkillText(skill.id, "scripts/$cleanScript")
            ?: return@withContext Result.failure(IllegalStateException("Unable to read script '$cleanScript'."))

        val res = executionManager.runWorkspaceNodeScript(
            workspaceId = "skill_${skill.id}",
            script = scriptContent,
            inputJson = inputJson
        )
        appendLog(
            skillId = skillId,
            action = "RUN_SCRIPT:$cleanScript",
            success = res.success,
            details = if (res.success) "Executed in ${res.durationMs}ms -> ${res.returnValue.take(120)}"
            else (res.errorMessage ?: "Execution failed")
        )
        if (res.success) Result.success(res) else Result.failure(IllegalStateException(res.errorMessage ?: "Script failed"))
    }

    suspend fun invokeApprovedTool(
        skillId: String,
        toolName: String,
        promptOrMarkup: String,
        preset: RenderPreset = RenderPreset.PREVIEW_360P
    ): Result<String> {
        val skill = _installedSkills.value.firstOrNull { it.id == skillId }
            ?: return Result.failure(IllegalArgumentException("Unknown skill package: $skillId"))

        if (!skill.enabled) {
            return Result.failure(IllegalStateException("Skill '${skill.name}' is currently disabled."))
        }

        if (!skill.approvedTools.contains(toolName)) {
            return Result.failure(SecurityException("Tool '$toolName' is not declared in '${skill.name}'."))
        }

        return when (toolName) {
            "render_stickman_mp4" -> {
                val spec = executionManager.parseSceneJson(promptOrMarkup)
                    .getOrElse { executionManager.buildDefaultStickmanSpec(promptOrMarkup, preset) }
                val script = if (skill.scriptExecutionGranted) {
                    readSkillText(skill.id, "scripts/build_scene_keyframes.js")
                } else null
                executionManager.startAnimationRender(spec, preset, optionalJsScript = script)
                appendLog(skillId, "TOOL:$toolName", true, "Started local MP4 render for '${spec.title}'.")
                Result.success("Started local MP4 render for '${spec.title}'.")
            }
            "validate_scene_json" -> {
                executionManager.parseSceneJson(promptOrMarkup)
                    .map { validated ->
                        "Validated '${validated.title}': ${validated.scenes.size} scenes, ${validated.durationSeconds}s @ ${validated.fps}fps"
                    }
            }
            "run_approved_js_script", "generate_code" -> {
                val firstJs = skill.scriptFiles.firstOrNull {
                    it.endsWith(".js", true) || it.endsWith(".mjs", true)
                } ?: skill.scriptFiles.firstOrNull()
                    ?: return Result.failure(IllegalStateException("No scripts in skill '${skill.name}'."))
                val defaultSpec = executionManager.buildDefaultStickmanSpec("Skill Execution", RenderPreset.PREVIEW_360P)
                runSkillScript(skill.id, firstJs, executionManager.encodeSceneJson(defaultSpec))
                    .map { it.returnValue.ifBlank { "Executed '$firstJs' (${it.durationMs}ms)" } }
            }
            "render_svg_preview" -> {
                val svg = promptOrMarkup.ifBlank {
                    readSkillText(skill.id, "assets/${skill.assetFiles.firstOrNull().orEmpty()}")
                        ?: return Result.failure(IllegalStateException("No SVG asset provided."))
                }
                executionManager.renderSvgPreviewBitmap(svg).map { bmp: Bitmap ->
                    "Rendered SVG bitmap ${bmp.width}x${bmp.height}"
                }
            }
            "render_html_canvas_preview" -> {
                val html = promptOrMarkup.ifBlank {
                    readSkillText(skill.id, "examples/${skill.exampleFiles.firstOrNull().orEmpty()}")
                        ?: return Result.failure(IllegalStateException("No HTML canvas file provided."))
                }
                executionManager.renderHtmlCanvasPreview(html).map { bmp: Bitmap ->
                    "Rendered HTML5 Canvas bitmap ${bmp.width}x${bmp.height}"
                }
            }
            else -> Result.failure(SecurityException("Unsupported tool '$toolName'."))
        }
    }

    private fun inspectExtractedDir(
        extractedDir: File,
        originalPackageName: String,
        sourceFormat: String,
        storagePath: String
    ): Pair<SkillMetadata, List<String>> {
        val warnings = mutableListOf<String>()
        val skillMdFile = File(extractedDir, "SKILL.md")
        val rawSkillMd = skillMdFile.readText(Charsets.UTF_8)
        val frontmatter = parseYamlFrontmatter(rawSkillMd)

        val manifestFile = listOf(
            File(extractedDir, "configuration/manifest.json"),
            File(extractedDir, "config/manifest.json"),
            File(extractedDir, "manifest.json")
        ).firstOrNull { it.exists() && it.isFile }
        val manifestRaw = manifestFile?.readText(Charsets.UTF_8).orEmpty()
        val manifest = if (manifestRaw.isNotBlank()) {
            runCatching { json.decodeFromString<SkillManifestDto>(manifestRaw) }.getOrNull()
        } else null

        val packageJsonFile = File(extractedDir, "package.json").takeIf { it.exists() && it.isFile }
        val packageJsonObj = packageJsonFile?.let { file ->
            runCatching { json.parseToJsonElement(file.readText(Charsets.UTF_8)).jsonObject }.getOrNull()
        }

        val requirementsFile = File(extractedDir, "requirements.txt").takeIf { it.exists() && it.isFile }
        val pipRequirements = requirementsFile?.readLines(Charsets.UTF_8)
            ?.map { it.substringBefore('#').trim() }
            ?.filter { it.isNotBlank() }
            .orEmpty()

        val scripts = listRelativeFilesInSubdir(extractedDir, "scripts")
        val assets = listRelativeFilesInSubdir(extractedDir, "assets")
        val examples = listRelativeFilesInSubdir(extractedDir, "examples")
        val references = listRelativeFilesInSubdir(extractedDir, "references")
        val engines = listRelativeFilesInSubdir(extractedDir, "engine")
        val configs = (listRelativeFilesInSubdir(extractedDir, "config") +
            listRelativeFilesInSubdir(extractedDir, "configuration") +
            listOf("manifest.json", "package.json", "requirements.txt").filter { File(extractedDir, it).exists() })
            .distinct()
        val dependencyDirFiles = listRelativeFilesInSubdir(extractedDir, "dependencies")

        // Real name (Manifest -> Frontmatter -> Markdown H1 -> Original package stem)
        val fallbackStem = originalPackageName
            .substringBeforeLast('.')
            .takeIf { it.isNotBlank() && !it.equals("SKILL", ignoreCase = true) }
            ?: "imported-skill"

        val realName = listOf(
            manifest?.name.orEmpty(),
            frontmatter.fields["name"].orEmpty(),
            packageJsonString(packageJsonObj, "name"),
            extractFirstMarkdownHeading(frontmatter.body),
            fallbackStem
        ).firstOrNull { it.isNotBlank() }?.trim() ?: fallbackStem

        // Real description (Manifest -> Frontmatter -> Package.json -> First Markdown paragraph -> empty)
        val realDescription = listOf(
            manifest?.description.orEmpty(),
            frontmatter.fields["description"].orEmpty(),
            packageJsonString(packageJsonObj, "description"),
            extractFirstMarkdownParagraph(frontmatter.body)
        ).firstOrNull { it.isNotBlank() }?.trim().orEmpty()

        // Real version (empty if omitted — NEVER fabricated)
        val realVersion = listOf(
            manifest?.version.orEmpty(),
            frontmatter.fields["version"].orEmpty(),
            packageJsonString(packageJsonObj, "version")
        ).firstOrNull { it.isNotBlank() }?.trim().orEmpty()

        // Real author (empty if omitted — NEVER fabricated)
        val realAuthor = listOf(
            manifest?.author.orEmpty(),
            frontmatter.fields["author"].orEmpty(),
            packageJsonString(packageJsonObj, "author")
        ).firstOrNull { it.isNotBlank() }?.trim().orEmpty()

        val rawId = listOf(
            manifest?.id.orEmpty(),
            frontmatter.fields["id"].orEmpty(),
            slugify(realName)
        ).firstOrNull { it.isNotBlank() } ?: slugify(fallbackStem)
        val skillId = sanitizeIdSegment(rawId).ifBlank { "skill_${System.currentTimeMillis()}" }

        val rawCmd = listOf(
            manifest?.slashCommand.orEmpty(),
            manifest?.command.orEmpty(),
            frontmatter.fields["slash_command"].orEmpty(),
            frontmatter.fields["slashCommand"].orEmpty(),
            frontmatter.fields["command"].orEmpty(),
            slugify(realName)
        ).firstOrNull { it.isNotBlank() } ?: skillId
        val slashCommand = normalizeSlashCommand(rawCmd)

        val declaredTools = (manifest?.approvedTools.orEmpty() +
            frontmatter.lists["approved_tools"].orEmpty() +
            frontmatter.lists["approvedTools"].orEmpty() +
            frontmatter.lists["tools"].orEmpty())
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()

        val npmDeps = packageJsonObj?.get("dependencies")
            ?.let { el -> runCatching { el.jsonObject.keys.toList() }.getOrDefault(emptyList()) }
            .orEmpty()

        val declaredDeps = (manifest?.dependencies.orEmpty() +
            frontmatter.lists["dependencies"].orEmpty() +
            npmDeps +
            pipRequirements +
            dependencyDirFiles)
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()

        val declaredRuntimes = (manifest?.requiredRuntimes.orEmpty() +
            frontmatter.lists["required_runtimes"].orEmpty() +
            frontmatter.lists["requiredRuntimes"].orEmpty() +
            frontmatter.lists["runtimes"].orEmpty() +
            frontmatter.lists["runtime"].orEmpty())
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()

        val declaredPermissions = (manifest?.permissions.orEmpty() +
            frontmatter.lists["permissions"].orEmpty())
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .toMutableList()

        if (scripts.isNotEmpty() && declaredPermissions.none { it.contains("script", ignoreCase = true) }) {
            declaredPermissions.add("Execute JavaScript inside QuickJS sandbox (requires explicit permission grant)")
        }

        // Honest compatibility & missing dependency analysis
        val capabilities = executionManager.getRuntimeCapabilities()
        val hasQuickJs = capabilities.any { it.id == "quickjs" && it.available }
        val hasFfmpeg = capabilities.any { it.id == "ffmpeg" && it.available }
        val hasSvg = capabilities.any { it.id == "svg" && it.available }
        val hasWebView = capabilities.any { it.id == "webview_canvas" && it.available }

        val missingDeps = mutableListOf<String>()
        val compatNotes = mutableListOf<String>()

        val hasPythonScripts = scripts.any { it.endsWith(".py", true) }
        val hasShellScripts = scripts.any { it.endsWith(".sh", true) || it.endsWith(".bash", true) }
        val hasJsScripts = scripts.any { it.endsWith(".js", true) || it.endsWith(".mjs", true) }
        val hasUnsupportedBinaries = scripts.any {
            !it.endsWith(".js", true) &&
                !it.endsWith(".mjs", true) &&
                !it.endsWith(".py", true) &&
                !it.endsWith(".sh", true) &&
                !it.endsWith(".bash", true)
        }

        if (hasPythonScripts || pipRequirements.isNotEmpty() || declaredRuntimes.any { it.contains("python", true) }) {
            missingDeps.add("Python runtime${if (pipRequirements.isNotEmpty()) " & pip packages (${pipRequirements.joinToString()})" else ""} — not bundled on Android")
        }
        if (hasShellScripts || declaredRuntimes.any { it.equals("bash", true) || it.equals("sh", true) || it.contains("shell", true) }) {
            missingDeps.add("POSIX Shell / Bash runtime — blocked by Android execution sandbox")
        }
        if (hasUnsupportedBinaries) {
            val unsupportedList = scripts.filter {
                !it.endsWith(".js", true) && !it.endsWith(".mjs", true) &&
                    !it.endsWith(".py", true) && !it.endsWith(".sh", true) && !it.endsWith(".bash", true)
            }
            missingDeps.add("Unsupported script runtime(s): ${unsupportedList.joinToString()}")
        }
        val externalNpmDeps = npmDeps.filterNot { it in setOf("fs", "path") }
        if (externalNpmDeps.isNotEmpty()) {
            missingDeps.add("External npm packages not in QuickJS sandbox: ${externalNpmDeps.joinToString()}")
        }
        declaredDeps.forEach { dep ->
            val lowerDep = dep.lowercase(Locale.US)
            if (lowerDep.contains("playwright") || lowerDep.contains("puppeteer") || lowerDep.contains("docker") || lowerDep.contains("cuda")) {
                missingDeps.add("Unavailable host dependency: $dep")
            }
        }

        if (hasJsScripts || declaredRuntimes.any { it.contains("quickjs", true) || it.contains("node", true) || it.contains("js", true) }) {
            compatNotes.add(
                if (hasQuickJs) "QuickJS ES2023 Sandbox ready (supports Node-compat fs/path/console)."
                else "QuickJS runtime unavailable."
            )
        }
        if (hasFfmpeg && (declaredRuntimes.any { it.contains("ffmpeg", true) } || declaredDeps.any { it.contains("ffmpeg", true) })) {
            compatNotes.add("FFmpegKit LTS 6.1.5 available locally.")
        }
        if (hasSvg && assets.any { it.endsWith(".svg", true) }) {
            compatNotes.add("AndroidSVG asset rendering supported.")
        }
        if (hasWebView && (examples.any { it.endsWith(".html", true) } || assets.any { it.endsWith(".html", true) })) {
            compatNotes.add("HTML5 WebView Canvas rendering supported.")
        }
        if (compatNotes.isEmpty() && missingDeps.isEmpty()) {
            compatNotes.add("Instruction/reference skill — fully compatible with CODEX AI chat context.")
        }

        if (realDescription.isBlank()) {
            warnings.add("SKILL.md / manifest did not provide a description.")
        }
        if (scripts.isNotEmpty()) {
            warnings.add("Contains ${scripts.size} script file(s). Script execution remains disabled until you grant permission.")
        }
        if (missingDeps.isNotEmpty()) {
            warnings.add("Detected ${missingDeps.size} missing or unsupported runtime dependency item(s).")
        }

        val metadata = SkillMetadata(
            id = skillId,
            name = realName,
            description = realDescription,
            version = realVersion,
            author = realAuthor,
            approvedTools = declaredTools,
            instructionMarkdown = rawSkillMd,
            scriptFiles = scripts,
            assetFiles = assets,
            exampleFiles = examples,
            referenceFiles = references,
            engineFiles = engines,
            configFiles = configs,
            dependencyFiles = dependencyDirFiles,
            configJson = manifestRaw,
            slashCommand = slashCommand,
            enabled = true,
            isInstalledUserSkill = true,
            requiredRuntimes = declaredRuntimes,
            dependencies = declaredDeps,
            missingDependencies = missingDeps.distinct(),
            compatibilityNotes = compatNotes.distinct(),
            isCompatible = missingDeps.isEmpty(),
            permissions = declaredPermissions.distinct(),
            scriptExecutionGranted = false,
            sourceFormat = sourceFormat,
            originalPackageName = originalPackageName,
            storagePath = storagePath
        )
        return metadata to warnings
    }

    private fun parseYamlFrontmatter(markdown: String): ParsedFrontmatter {
        val normalized = markdown.removePrefix("\uFEFF").replace("\r\n", "\n")
        val lines = normalized.lines()
        if (lines.isEmpty() || lines.first().trim() != "---") {
            return ParsedFrontmatter(body = normalized)
        }
        val closingIdx = lines.drop(1).indexOfFirst { it.trim() == "---" }
        if (closingIdx == -1) {
            return ParsedFrontmatter(body = normalized)
        }

        val yamlLines = lines.subList(1, closingIdx + 1)
        val body = lines.drop(closingIdx + 2).joinToString("\n").trimStart()

        val fields = mutableMapOf<String, String>()
        val lists = mutableMapOf<String, MutableList<String>>()
        var activeListKey: String? = null

        for (rawLine in yamlLines) {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
            if (trimmed.startsWith("- ") && activeListKey != null) {
                val item = trimmed.removePrefix("- ").trim().trim('"', '\'')
                if (item.isNotBlank()) {
                    lists.getOrPut(activeListKey) { mutableListOf() }.add(item)
                }
                continue
            }

            val colonIdx = rawLine.indexOf(':')
            if (colonIdx > 0) {
                val key = rawLine.substring(0, colonIdx).trim()
                val rawVal = rawLine.substring(colonIdx + 1).trim()
                if (rawVal.isEmpty()) {
                    activeListKey = key
                    lists.getOrPut(key) { mutableListOf() }
                } else if (rawVal.startsWith("[") && rawVal.endsWith("]")) {
                    activeListKey = null
                    val items = rawVal.removePrefix("[").removeSuffix("]")
                        .split(',')
                        .map { it.trim().trim('"', '\'') }
                        .filter { it.isNotBlank() }
                    lists[key] = items.toMutableList()
                } else {
                    activeListKey = null
                    val cleanVal = rawVal.trim().trim('"', '\'')
                    fields[key] = cleanVal
                    if (key in setOf("dependencies", "permissions", "tools", "approved_tools", "approvedTools", "runtimes", "required_runtimes", "requiredRuntimes")) {
                        val splitItems = cleanVal.split(',').map { it.trim() }.filter { it.isNotBlank() }
                        if (splitItems.isNotEmpty()) {
                            lists[key] = splitItems.toMutableList()
                        }
                    }
                }
            }
        }
        return ParsedFrontmatter(fields = fields, lists = lists, body = body)
    }

    private fun extractFirstMarkdownHeading(body: String): String {
        val h1 = body.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.startsWith("# ") }
            ?: return ""
        return h1.removePrefix("# ").trim()
    }

    private fun extractFirstMarkdownParagraph(body: String): String {
        val paragraphs = body.replace("\r\n", "\n")
            .split(Regex("\n\\s*\n"))
            .map { it.trim() }
        for (block in paragraphs) {
            if (block.isBlank()) continue
            if (block.startsWith("#") || block.startsWith("```") || block.startsWith("---")) continue
            val clean = block.replace('\n', ' ').replace(Regex("\\s+"), " ").trim()
            if (clean.isNotBlank()) return clean.take(260)
        }
        return ""
    }

    private fun packageJsonString(obj: JsonObject?, key: String): String {
        val element = obj?.get(key) ?: return ""
        return runCatching {
            val primitive = element.jsonPrimitive
            if (primitive.isString) primitive.content else ""
        }.getOrDefault("")
    }

    private fun listRelativeFilesInSubdir(rootDir: File, subdirName: String): List<String> {
        val subdir = File(rootDir, subdirName)
        if (!subdir.exists() || !subdir.isDirectory) return emptyList()
        return subdir.walkTopDown()
            .filter { it.isFile }
            .map { it.relativeTo(subdir).path.replace('\\', '/') }
            .sorted()
            .toList()
    }

    private fun normalizeSkillRootIfWrapped(extractedDir: File) {
        if (File(extractedDir, "SKILL.md").exists()) return
        val skillMdCandidate = extractedDir.walkTopDown()
            .filter { it.isFile && it.name.equals("SKILL.md", ignoreCase = true) }
            .sortedBy { it.relativeTo(extractedDir).path.length }
            .firstOrNull() ?: return

        val actualSkillRoot = skillMdCandidate.parentFile ?: return
        if (actualSkillRoot == extractedDir) {
            // Ensure canonical filename SKILL.md
            if (skillMdCandidate.name != "SKILL.md") {
                skillMdCandidate.renameTo(File(extractedDir, "SKILL.md"))
            }
            return
        }

        val tempHolder = File(extractedDir.parentFile, "promote_${UUID.randomUUID()}")
        actualSkillRoot.copyRecursively(tempHolder, overwrite = true)
        val canonicalMd = tempHolder.listFiles()?.firstOrNull { it.name.equals("SKILL.md", ignoreCase = true) }
        if (canonicalMd != null && canonicalMd.name != "SKILL.md") {
            canonicalMd.renameTo(File(tempHolder, "SKILL.md"))
        }
        extractedDir.deleteRecursively()
        extractedDir.mkdirs()
        tempHolder.copyRecursively(extractedDir, overwrite = true)
        tempHolder.deleteRecursively()
    }

    private fun ensureUniqueSlashCommand(desiredSlash: String, currentSkillId: String): String {
        val existingCommands = _installedSkills.value
            .filter { it.id != currentSkillId }
            .map { it.slashCommand.lowercase(Locale.US) }
            .toSet()

        if (!existingCommands.contains(desiredSlash.lowercase(Locale.US))) {
            return desiredSlash
        }
        var suffix = 2
        while (existingCommands.contains("${desiredSlash.lowercase(Locale.US)}-$suffix")) {
            suffix++
        }
        return "$desiredSlash-$suffix"
    }

    private fun updatePersistedMetadata(skillId: String, transform: (SkillMetadata) -> SkillMetadata) {
        val safeId = sanitizeIdSegment(skillId)
        val skillDir = File(installedSkillsDir, safeId)
        val metaFile = File(skillDir, "metadata.json")
        if (!metaFile.exists()) return
        runCatching {
            val current = json.decodeFromString<SkillMetadata>(metaFile.readText(Charsets.UTF_8))
            val updated = transform(current)
            metaFile.writeText(json.encodeToString(updated), Charsets.UTF_8)
            refreshInstalledSkillsSync()
        }
    }

    private fun appendLog(skillId: String, action: String, success: Boolean, details: String) {
        val entry = SkillExecutionLogEntry(
            timestampMillis = System.currentTimeMillis(),
            skillId = skillId,
            action = action,
            success = success,
            details = details
        )
        _executionLogs.update { (listOf(entry) + it).take(100) }
    }

    private fun queryDisplayName(uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull()
    }

    private fun zipDirectory(sourceDir: File, targetZip: File) {
        ZipOutputStream(FileOutputStream(targetZip)).use { zos ->
            sourceDir.walkTopDown().filter { it.isFile }.forEach { file ->
                val rel = file.relativeTo(sourceDir).path.replace('\\', '/')
                zos.putNextEntry(ZipEntry(rel))
                FileInputStream(file).use { it.copyTo(zos) }
                zos.closeEntry()
            }
        }
    }

    private fun isReadableTextFile(name: String): Boolean {
        val lower = name.lowercase(Locale.US)
        return lower.endsWith(".md") || lower.endsWith(".txt") || lower.endsWith(".json") ||
            lower.endsWith(".yaml") || lower.endsWith(".yml") || lower.endsWith(".js") ||
            lower.endsWith(".mjs") || lower.endsWith(".cjs") || lower.endsWith(".ts") ||
            lower.endsWith(".kt") || lower.endsWith(".py") || lower.endsWith(".svg") ||
            lower.endsWith(".html") || lower.endsWith(".css") || lower.endsWith(".xml") ||
            lower.endsWith(".csv")
    }

    private fun sanitizeIdSegment(raw: String): String =
        raw.lowercase(Locale.US)
            .replace(Regex("[^a-z0-9_-]"), "-")
            .replace(Regex("-+"), "-")
            .trim('-')

    private fun sanitizeRelativeSegment(raw: String): String =
        raw.replace("..", "").replace('/', '_').replace('\\', '_').trim()

    private fun slugify(raw: String): String =
        raw.lowercase(Locale.US)
            .removePrefix("/")
            .replace(Regex("[^a-z0-9_-]+"), "-")
            .replace(Regex("-+"), "-")
            .trim('-')

    private fun normalizeSlashCommand(raw: String): String {
        val slug = slugify(raw).ifBlank { "skill" }
        return "/$slug"
    }
}
