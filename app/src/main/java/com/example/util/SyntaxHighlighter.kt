package com.example.util

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import com.example.ui.theme.CodePlainText
import com.example.ui.theme.SyntaxAnnotation
import com.example.ui.theme.SyntaxComment
import com.example.ui.theme.SyntaxFunction
import com.example.ui.theme.SyntaxKeyword
import com.example.ui.theme.SyntaxNumber
import com.example.ui.theme.SyntaxString
import com.example.ui.theme.SyntaxType

object SyntaxHighlighter {
    private val KEYWORDS = setOf(
        "fun", "val", "var", "class", "interface", "object", "enum", "sealed", "data",
        "override", "suspend", "private", "public", "internal", "protected", "return",
        "if", "else", "when", "for", "while", "try", "catch", "finally", "throw",
        "import", "package", "def", "async", "await", "from", "as", "with", "yield",
        "lambda", "function", "const", "let", "export", "default", "switch", "case",
        "break", "continue", "new", "this", "super", "extends", "implements", "struct",
        "impl", "fn", "pub", "mod", "use", "match", "SELECT", "FROM", "WHERE", "INSERT",
        "UPDATE", "DELETE", "CREATE", "TABLE", "JOIN", "ORDER", "BY", "true", "false",
        "null", "None", "True", "False", "nil"
    )

    private val TOKEN_REGEX = Regex(
        """(//[^\n]*|#[^\n]*|/\*[\s\S]*?\*/|\"\"\"[\s\S]*?\"\"\"|"(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*'|@[A-Za-z_][A-Za-z0-9_]*|\b\d+(?:\.\d+)?[fFlL]?\b|\b[A-Z][A-Za-z0-9_]*\b|\b[a-z_][A-Za-z0-9_]*(?=\s*\()|\b[A-Za-z_][A-Za-z0-9_]*\b)"""
    )

    private const val MAX_CACHE_ENTRIES = 48
    private const val MAX_HIGHLIGHT_LENGTH = 25_000

    private data class HighlightKey(val language: String, val code: String)

    private val cacheLock = Any()
    private val highlightCache = object : LinkedHashMap<HighlightKey, AnnotatedString>(MAX_CACHE_ENTRIES + 1, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<HighlightKey, AnnotatedString>): Boolean {
            return size > MAX_CACHE_ENTRIES
        }
    }

    fun highlight(code: String, language: String): AnnotatedString {
        if (code.isEmpty()) return AnnotatedString("")
        if (code.length > MAX_HIGHLIGHT_LENGTH) {
            return AnnotatedString(code, listOf(AnnotatedString.Range(SpanStyle(color = CodePlainText), 0, code.length)))
        }

        val normalizedLang = language.lowercase()
        val key = HighlightKey(normalizedLang, code)
        synchronized(cacheLock) {
            highlightCache[key]?.let { return it }
        }

        val ignoreHashComment = normalizedLang == "html" || normalizedLang == "css" || normalizedLang == "markdown"
        val result = buildAnnotatedString {
            append(code)
            addStyle(SpanStyle(color = CodePlainText), 0, code.length)

            for (match in TOKEN_REGEX.findAll(code)) {
                val token = match.value
                val start = match.range.first
                val end = match.range.last + 1
                val style = when {
                    token.startsWith("//") || token.startsWith("/*") ||
                        (token.startsWith("#") && !ignoreHashComment) ->
                        SpanStyle(color = SyntaxComment)
                    token.startsWith("\"") || token.startsWith("'") ->
                        SpanStyle(color = SyntaxString)
                    token.startsWith("@") ->
                        SpanStyle(color = SyntaxAnnotation)
                    token.first().isDigit() ->
                        SpanStyle(color = SyntaxNumber)
                    token in KEYWORDS ->
                        SpanStyle(color = SyntaxKeyword, fontWeight = FontWeight.Medium)
                    token.first().isUpperCase() ->
                        SpanStyle(color = SyntaxType)
                    isFollowedByOpenParen(code, end) ->
                        SpanStyle(color = SyntaxFunction)
                    else -> null
                }
                if (style != null) {
                    addStyle(style, start, end)
                }
            }
        }

        synchronized(cacheLock) {
            highlightCache[key] = result
        }
        return result
    }

    private fun isFollowedByOpenParen(code: String, startIndex: Int): Boolean {
        var idx = startIndex
        while (idx < code.length) {
            val ch = code[idx]
            if (ch == '(') return true
            if (!ch.isWhitespace()) return false
            idx++
        }
        return false
    }
}
