package com.example.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import com.example.domain.model.AttachmentItem
import com.example.domain.model.AttachmentKind
import com.example.domain.model.ProjectFile
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.util.UUID
import java.util.zip.InflaterInputStream
import java.util.zip.ZipInputStream
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class FileAttachmentProcessor @Inject constructor(
    @ApplicationContext private val context: Context
) {
    companion object {
        const val MAX_FILE_BYTES = 12L * 1024L * 1024L // 12 MB safety cap
        private val CODE_EXTENSIONS = setOf(
            "kt", "kts", "java", "py", "js", "jsx", "ts", "tsx", "json", "xml", "html", "css",
            "scss", "sql", "sh", "bash", "yml", "yaml", "toml", "md", "txt", "gradle", "properties",
            "c", "cpp", "h", "hpp", "rs", "go", "dart", "rb", "php", "swift", "env", "gitignore", "dockerfile"
        )
    }

    suspend fun processImageUri(uri: Uri): Result<AttachmentItem> = withContext(Dispatchers.IO) {
        runCatching {
            val (name, size) = queryDisplayNameAndSize(uri, "screenshot.jpg")
            if (size > MAX_FILE_BYTES) {
                error("Image '$name' exceeds the 12 MB upload limit.")
            }
            val mime = context.contentResolver.getType(uri) ?: "image/jpeg"
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: error("Unable to read selected image.")
            val compressedBase64 = compressBitmapToBase64(bytes)
                ?: Base64.encodeToString(bytes, Base64.NO_WRAP)

            AttachmentItem(
                id = UUID.randomUUID().toString(),
                fileName = name,
                mimeType = "image/jpeg",
                kind = AttachmentKind.IMAGE,
                sizeBytes = bytes.size.toLong(),
                base64Image = compressedBase64,
                localUri = uri.toString()
            )
        }
    }

    suspend fun processDocumentUri(uri: Uri): Result<AttachmentItem> = withContext(Dispatchers.IO) {
        runCatching {
            val (name, reportedSize) = queryDisplayNameAndSize(uri, "attachment")
            if (reportedSize > MAX_FILE_BYTES) {
                error("File '$name' exceeds the 12 MB upload limit.")
            }
            val mime = context.contentResolver.getType(uri).orEmpty()
            val ext = name.substringAfterLast('.', "").lowercase()

            when {
                mime.startsWith("image/") || ext in setOf("png", "jpg", "jpeg", "webp") -> {
                    return@runCatching processImageUri(uri).getOrThrow()
                }
                mime == "application/pdf" || ext == "pdf" -> {
                    processPdf(uri, name)
                }
                mime == "application/zip" || mime == "application/x-zip-compressed" || ext == "zip" -> {
                    processZip(uri, name)
                }
                else -> {
                    val bytes = context.contentResolver.openInputStream(uri)?.use { readCapped(it, 2 * 1024 * 1024) }
                        ?: error("Unable to open '$name'.")
                    if (isLikelyBinary(bytes) && ext !in CODE_EXTENSIONS) {
                        error("Unsupported binary file '$name'. Upload source code, PDF, ZIP, or image files.")
                    }
                    val text = String(bytes, StandardCharsets.UTF_8)
                    AttachmentItem(
                        id = UUID.randomUUID().toString(),
                        fileName = name,
                        mimeType = mime.ifBlank { "text/plain" },
                        kind = AttachmentKind.CODE,
                        sizeBytes = bytes.size.toLong(),
                        textContent = text,
                        localUri = uri.toString()
                    )
                }
            }
        }
    }

    suspend fun extractProjectFilesFromUri(projectId: String, uri: Uri): Result<List<ProjectFile>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val (name, size) = queryDisplayNameAndSize(uri, "file")
                if (size > MAX_FILE_BYTES) {
                    error("File '$name' exceeds the 12 MB upload limit.")
                }
                val ext = name.substringAfterLast('.', "").lowercase()
                val mime = context.contentResolver.getType(uri).orEmpty()

                if (ext == "zip" || mime == "application/zip") {
                    val extracted = mutableListOf<ProjectFile>()
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        ZipInputStream(stream).use { zis ->
                            var entry = zis.nextEntry
                            var totalBudget = 300_000
                            while (entry != null && extracted.size < 45 && totalBudget > 0) {
                                val entryName = entry.name
                                if (!entry.isDirectory && isSafeZipPath(entryName)) {
                                    val entryExt = entryName.substringAfterLast('.', "").lowercase()
                                    if (entryExt in CODE_EXTENSIONS || entryName.endsWith("Dockerfile", ignoreCase = true)) {
                                        val bytes = readZipEntryCapped(zis, 64_000)
                                        if (!isLikelyBinary(bytes)) {
                                            val content = String(bytes, StandardCharsets.UTF_8)
                                            totalBudget -= content.length
                                            extracted.add(
                                                ProjectFile(
                                                    id = UUID.randomUUID().toString(),
                                                    projectId = projectId,
                                                    fileName = entryName.substringAfterLast('/'),
                                                    relativePath = entryName,
                                                    language = detectLanguage(entryName),
                                                    sizeBytes = bytes.size.toLong(),
                                                    content = content
                                                )
                                            )
                                        }
                                    }
                                }
                                zis.closeEntry()
                                entry = zis.nextEntry
                            }
                        }
                    } ?: error("Cannot read ZIP archive.")
                    if (extracted.isEmpty()) {
                        error("No readable source files found inside '$name'.")
                    }
                    extracted
                } else {
                    val bytes = context.contentResolver.openInputStream(uri)?.use { readCapped(it, 256_000) }
                        ?: error("Cannot read '$name'.")
                    if (isLikelyBinary(bytes) && ext !in CODE_EXTENSIONS) {
                        error("'$name' appears to be a binary file.")
                    }
                    listOf(
                        ProjectFile(
                            id = UUID.randomUUID().toString(),
                            projectId = projectId,
                            fileName = name,
                            relativePath = name,
                            language = detectLanguage(name),
                            sizeBytes = bytes.size.toLong(),
                            content = String(bytes, StandardCharsets.UTF_8)
                        )
                    )
                }
            }
        }

    private fun processZip(uri: Uri, name: String): AttachmentItem {
        val tree = StringBuilder("ZIP Archive: $name\n")
        val contentBuffer = StringBuilder()
        var fileCount = 0
        var totalSize = 0L

        context.contentResolver.openInputStream(uri)?.use { raw ->
            ZipInputStream(raw).use { zis ->
                var entry = zis.nextEntry
                while (entry != null && fileCount < 40) {
                    val entryName = entry.name
                    if (!entry.isDirectory && isSafeZipPath(entryName)) {
                        fileCount++
                        tree.appendLine("├── $entryName")
                        val entryExt = entryName.substringAfterLast('.', "").lowercase()
                        if (entryExt in CODE_EXTENSIONS && contentBuffer.length < 30_000) {
                            val bytes = readZipEntryCapped(zis, 12_000)
                            totalSize += bytes.size
                            if (!isLikelyBinary(bytes)) {
                                contentBuffer.appendLine("--- $entryName ---")
                                contentBuffer.appendLine(String(bytes, StandardCharsets.UTF_8))
                                contentBuffer.appendLine()
                            }
                        }
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
        } ?: error("Unable to open ZIP archive '$name'.")

        val combined = buildString {
            appendLine(tree.toString().trim())
            appendLine()
            append(contentBuffer.toString().trim())
        }

        return AttachmentItem(
            id = UUID.randomUUID().toString(),
            fileName = name,
            mimeType = "application/zip",
            kind = AttachmentKind.ZIP,
            sizeBytes = totalSize.coerceAtLeast(1L),
            textContent = combined,
            localUri = uri.toString()
        )
    }

    private fun processPdf(uri: Uri, name: String): AttachmentItem {
        val rawBytes = context.contentResolver.openInputStream(uri)?.use { readCapped(it, MAX_FILE_BYTES.toInt()) }
            ?: error("Unable to read PDF '$name'.")

        var pageCount = 0
        var previewBase64: String? = null
        runCatching {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    pageCount = renderer.pageCount
                    if (pageCount > 0) {
                        renderer.openPage(0).use { page ->
                            val targetW = 1024
                            val targetH = ((page.height.toFloat() / page.width.coerceAtLeast(1)) * targetW).toInt().coerceIn(256, 1600)
                            val bmp = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
                            bmp.eraseColor(android.graphics.Color.WHITE)
                            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            val out = ByteArrayOutputStream()
                            bmp.compress(Bitmap.CompressFormat.JPEG, 80, out)
                            bmp.recycle()
                            previewBase64 = Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
                        }
                    }
                }
            }
        }

        val extractedText = extractTextFromPdfBytes(rawBytes)
        val summaryText = buildString {
            appendLine("PDF Document: $name ($pageCount pages, ${rawBytes.size} bytes)")
            if (extractedText.isNotBlank()) {
                appendLine()
                appendLine("Extracted Text:")
                append(extractedText.take(24_000))
            } else {
                appendLine()
                append("No selectable text stream found (scanned PDF). Page 1 rendered preview attached if vision is enabled.")
            }
        }

        return AttachmentItem(
            id = UUID.randomUUID().toString(),
            fileName = name,
            mimeType = "application/pdf",
            kind = AttachmentKind.PDF,
            sizeBytes = rawBytes.size.toLong(),
            textContent = summaryText,
            base64Image = previewBase64,
            localUri = uri.toString()
        )
    }

    private fun extractTextFromPdfBytes(bytes: ByteArray): String {
        val raw = String(bytes, StandardCharsets.ISO_8859_1)
        val textBlocks = StringBuilder()

        // Extract text from uncompressed BT...ET blocks and FlateDecode streams
        val streamRegex = Regex("stream\\r?\\n([\\s\\S]*?)\\r?\\nendstream")
        for (match in streamRegex.findAll(raw)) {
            val streamData = match.groupValues[1].toByteArray(StandardCharsets.ISO_8859_1)
            val decoded = runCatching {
                InflaterInputStream(streamData.inputStream()).use {
                    String(readCapped(it, 200_000), StandardCharsets.ISO_8859_1)
                }
            }.getOrElse {
                match.groupValues[1]
            }
            extractPdfTextOperators(decoded, textBlocks)
            if (textBlocks.length > 24_000) break
        }
        if (textBlocks.isEmpty()) {
            extractPdfTextOperators(raw, textBlocks)
        }
        return textBlocks.toString().replace(Regex("\\s{3,}"), "\n").trim()
    }

    private fun extractPdfTextOperators(content: String, out: StringBuilder) {
        val tjRegex = Regex("\\(([^()\\\\]*(?:\\\\.[^()\\\\]*)*)\\)\\s*Tj")
        for (m in tjRegex.findAll(content)) {
            val cleaned = unescapePdfLiteral(m.groupValues[1])
            if (cleaned.isNotBlank()) {
                out.append(cleaned).append(' ')
            }
        }
        val tjArrayRegex = Regex("\\[(.*?)\\]\\s*TJ", RegexOption.DOT_MATCHES_ALL)
        val innerLiteral = Regex("\\(([^()\\\\]*(?:\\\\.[^()\\\\]*)*)\\)")
        for (arrMatch in tjArrayRegex.findAll(content)) {
            val line = StringBuilder()
            for (lit in innerLiteral.findAll(arrMatch.groupValues[1])) {
                line.append(unescapePdfLiteral(lit.groupValues[1]))
            }
            if (line.isNotBlank()) {
                out.appendLine(line.toString())
            }
        }
    }

    private fun unescapePdfLiteral(s: String): String = s
        .replace("\\n", "\n")
        .replace("\\r", "")
        .replace("\\t", " ")
        .replace("\\(", "(")
        .replace("\\)", ")")
        .replace("\\\\", "\\")
        .filter { it == '\n' || (it.code in 32..126) || it.code >= 160 }

    private fun compressBitmapToBase64(bytes: ByteArray): String? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val maxDim = 1280
        var sample = 1
        while (bounds.outWidth / sample > maxDim || bounds.outHeight / sample > maxDim) {
            sample *= 2
        }
        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts) ?: return null
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 82, out)
        bmp.recycle()
        Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }.getOrNull()

    private fun queryDisplayNameAndSize(uri: Uri, fallbackName: String): Pair<String, Long> {
        var name = fallbackName
        var size = 0L
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
            if (cursor.moveToFirst()) {
                if (nameIdx >= 0) name = cursor.getString(nameIdx) ?: fallbackName
                if (sizeIdx >= 0) size = cursor.getLong(sizeIdx)
            }
        }
        return name to size
    }

    private fun readCapped(stream: InputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (total < maxBytes) {
            val read = stream.read(buf, 0, minOf(buf.size, maxBytes - total))
            if (read <= 0) break
            out.write(buf, 0, read)
            total += read
        }
        return out.toByteArray()
    }

    private fun readZipEntryCapped(zis: ZipInputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        var total = 0
        while (total < maxBytes) {
            val read = zis.read(buf, 0, minOf(buf.size, maxBytes - total))
            if (read <= 0) break
            out.write(buf, 0, read)
            total += read
        }
        return out.toByteArray()
    }

    private fun isSafeZipPath(path: String): Boolean {
        if (path.startsWith("/") || path.contains("..")) return false
        val lower = path.lowercase()
        return !lower.contains("__macosx") && !lower.contains(".git/") && !lower.contains("node_modules/")
    }

    private fun isLikelyBinary(bytes: ByteArray): Boolean {
        val sampleSize = minOf(bytes.size, 512)
        var controlCount = 0
        for (i in 0 until sampleSize) {
            val b = bytes[i].toInt() and 0xFF
            if (b == 0) return true
            if (b < 9 || (b in 14..31)) controlCount++
        }
        return sampleSize > 0 && controlCount.toFloat() / sampleSize > 0.15f
    }

    fun detectLanguage(fileName: String): String = when (fileName.substringAfterLast('.', "").lowercase()) {
        "kt", "kts" -> "Kotlin"
        "java" -> "Java"
        "py" -> "Python"
        "js", "jsx" -> "JavaScript"
        "ts", "tsx" -> "TypeScript"
        "json" -> "JSON"
        "xml" -> "XML"
        "html", "htm" -> "HTML"
        "css", "scss" -> "CSS"
        "sql" -> "SQL"
        "sh", "bash" -> "Shell"
        "yml", "yaml" -> "YAML"
        "rs" -> "Rust"
        "go" -> "Go"
        "dart" -> "Dart"
        "md" -> "Markdown"
        else -> "Text"
    }
}
