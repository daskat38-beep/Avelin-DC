package com.example.util

sealed interface MarkdownBlock {
    data class Heading(val level: Int, val text: String) : MarkdownBlock
    data class CodeBlock(
        val language: String,
        val filePath: String?,
        val code: String
    ) : MarkdownBlock
    data class BulletItem(val text: String, val indentLevel: Int = 0) : MarkdownBlock
    data class NumberedItem(val number: String, val text: String) : MarkdownBlock
    data class BlockQuote(val text: String) : MarkdownBlock
    data class Paragraph(val text: String) : MarkdownBlock
    data class Table(val headers: List<String>, val rows: List<List<String>>) : MarkdownBlock
    data object Divider : MarkdownBlock
}

object MarkdownParser {
    private val HEADING_REGEX = Regex("^(#{1,4})\\s+(.+)$")
    private val BULLET_REGEX = Regex("^(\\s*)[-*+]\\s+(.+)$")
    private val NUMBERED_REGEX = Regex("^\\s*(\\d+\\.)\\s+(.+)$")
    private val FENCE_META_PATH_REGEX = Regex("^(?:[a-zA-Z0-9_+-]+)\\s*(?://|#|<!--)?\\s*([\\w./-]+\\.[a-zA-Z0-9]+).*$")
    private val TABLE_SEPARATOR_REGEX = Regex("^\\s*\\|?\\s*:?-{2,}:?\\s*(?:\\|\\s*:?-{2,}:?\\s*)*\\|?\\s*$")

    fun parse(markdown: String): List<MarkdownBlock> {
        if (markdown.isBlank()) return emptyList()
        val normalized = if (markdown.indexOf('\r') >= 0) markdown.replace("\r\n", "\n") else markdown
        val lines = normalized.split('\n')
        val blocks = mutableListOf<MarkdownBlock>()
        var i = 0
        val paragraphBuffer = mutableListOf<String>()

        fun flushParagraph() {
            if (paragraphBuffer.isNotEmpty()) {
                val joined = paragraphBuffer.joinToString("\n").trim()
                if (joined.isNotEmpty()) {
                    blocks.add(MarkdownBlock.Paragraph(joined))
                }
                paragraphBuffer.clear()
            }
        }

        while (i < lines.size) {
            val line = lines[i]
            val trimmed = line.trim()

            // Fenced code block ```lang // path/file.ext
            if (trimmed.startsWith("```")) {
                flushParagraph()
                val header = trimmed.removePrefix("```").trim()
                val lang = header.substringBefore(' ').ifBlank { "text" }
                val filePath = extractFilePathFromFence(header)
                val codeLines = mutableListOf<String>()
                i++
                while (i < lines.size && !lines[i].trim().startsWith("```")) {
                    codeLines.add(lines[i])
                    i++
                }
                blocks.add(
                    MarkdownBlock.CodeBlock(
                        language = lang,
                        filePath = filePath,
                        code = codeLines.joinToString("\n")
                    )
                )
                i++
                continue
            }

            if (trimmed.isEmpty()) {
                flushParagraph()
                i++
                continue
            }

            if (trimmed == "---" || trimmed == "***" || trimmed == "___") {
                flushParagraph()
                blocks.add(MarkdownBlock.Divider)
                i++
                continue
            }

            // Markdown table: header line with '|' followed by separator line with dashes
            if (trimmed.contains('|') && i + 1 < lines.size && isTableSeparatorLine(lines[i + 1])) {
                val headers = parseTableRow(trimmed)
                if (headers.isNotEmpty()) {
                    flushParagraph()
                    i += 2
                    val rows = mutableListOf<List<String>>()
                    while (i < lines.size) {
                        val rowTrimmed = lines[i].trim()
                        if (rowTrimmed.isEmpty() || !rowTrimmed.contains('|') || rowTrimmed.startsWith("```")) {
                            break
                        }
                        val cells = parseTableRow(rowTrimmed)
                        val normalizedRow = List(headers.size) { colIdx -> cells.getOrElse(colIdx) { "" } }
                        rows.add(normalizedRow)
                        i++
                    }
                    blocks.add(MarkdownBlock.Table(headers = headers, rows = rows))
                    continue
                }
            }

            val headingMatch = HEADING_REGEX.matchEntire(trimmed)
            if (headingMatch != null) {
                flushParagraph()
                blocks.add(
                    MarkdownBlock.Heading(
                        level = headingMatch.groupValues[1].length,
                        text = headingMatch.groupValues[2].trim()
                    )
                )
                i++
                continue
            }

            if (trimmed.startsWith(">")) {
                flushParagraph()
                val quoteLines = mutableListOf<String>()
                while (i < lines.size && lines[i].trim().startsWith(">")) {
                    quoteLines.add(lines[i].trim().removePrefix(">").trim())
                    i++
                }
                blocks.add(MarkdownBlock.BlockQuote(quoteLines.joinToString("\n")))
                continue
            }

            val bulletMatch = BULLET_REGEX.matchEntire(line)
            if (bulletMatch != null) {
                flushParagraph()
                val indent = (bulletMatch.groupValues[1].length / 2).coerceAtMost(2)
                blocks.add(MarkdownBlock.BulletItem(bulletMatch.groupValues[2].trim(), indent))
                i++
                continue
            }

            val numMatch = NUMBERED_REGEX.matchEntire(line)
            if (numMatch != null) {
                flushParagraph()
                blocks.add(MarkdownBlock.NumberedItem(numMatch.groupValues[1], numMatch.groupValues[2].trim()))
                i++
                continue
            }

            paragraphBuffer.add(line)
            i++
        }
        flushParagraph()
        return blocks
    }

    /**
     * Finds the greatest safe character index in [markdown] where all preceding content
     * forms complete, immutable Markdown blocks (ending on a blank line outside an open code fence).
     * Concatenating parse(markdown.substring(0, cutoff)) + parse(markdown.substring(cutoff))
     * produces the exact same block sequence as parse(markdown).
     */
    fun splitStablePrefixCutoff(markdown: String): Int {
        if (markdown.length < 400) return 0
        var inCodeFence = false
        var lastSafeCutoff = 0
        var lineStart = 0
        val len = markdown.length

        while (lineStart < len) {
            var lineEnd = markdown.indexOf('\n', lineStart)
            if (lineEnd < 0) lineEnd = len

            // Trim whitespace on the current line slice without allocating
            var trimStart = lineStart
            while (trimStart < lineEnd && markdown[trimStart].isWhitespace()) trimStart++
            var trimEnd = lineEnd
            while (trimEnd > trimStart && markdown[trimEnd - 1].isWhitespace()) trimEnd--

            val isBlankLine = trimStart == trimEnd
            val isFenceToggle = !isBlankLine &&
                trimEnd - trimStart >= 3 &&
                markdown[trimStart] == '`' &&
                markdown[trimStart + 1] == '`' &&
                markdown[trimStart + 2] == '`'

            if (isFenceToggle) {
                inCodeFence = !inCodeFence
            } else if (!inCodeFence && isBlankLine && lineEnd < len) {
                // Safe boundary strictly after the blank line's '\n'
                lastSafeCutoff = lineEnd + 1
            }

            if (lineEnd >= len) break
            lineStart = lineEnd + 1
        }
        return if (lastSafeCutoff in 1 until len) lastSafeCutoff else 0
    }

    private fun isTableSeparatorLine(line: String): Boolean {
        val trimmed = line.trim()
        return trimmed.contains('|') && trimmed.contains("--") && TABLE_SEPARATOR_REGEX.matches(trimmed)
    }

    private fun parseTableRow(line: String): List<String> {
        var working = line.trim()
        if (working.startsWith('|')) working = working.substring(1)
        if (working.endsWith('|')) working = working.substring(0, working.length - 1)
        if (working.isBlank()) return emptyList()
        return working.split('|').map { it.trim() }
    }

    private fun extractFilePathFromFence(header: String): String? {
        if (header.isBlank()) return null
        val match = FENCE_META_PATH_REGEX.matchEntire(header)
        if (match != null) return match.groupValues[1]
        val tokens = header.split(' ', '\t')
        return tokens.drop(1).firstOrNull { it.contains('.') && !it.startsWith("//") && !it.startsWith("#") }
    }
}
