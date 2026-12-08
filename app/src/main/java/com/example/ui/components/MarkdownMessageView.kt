package com.example.ui.components

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.theme.CodeBorder
import com.example.ui.theme.CodeHeaderBg
import com.example.ui.theme.CodeLineNumber
import com.example.ui.theme.CodePlainText
import com.example.ui.theme.CodeSurfaceBg
import com.example.ui.theme.CodexMonoFont
import com.example.util.MarkdownBlock
import com.example.util.MarkdownParser
import com.example.util.SyntaxHighlighter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

@Composable
fun MarkdownMessageView(
    markdown: String,
    isStreaming: Boolean = false,
    onSaveCodeFile: ((language: String, filePath: String?, code: String) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    // Incremental prefix cache: completed blocks preceding a blank line outside a code fence
    // are parsed once and never re-parsed or re-highlighted as streaming continues.
    var stablePrefix by remember { mutableStateOf("") }
    var stableBlocks by remember { mutableStateOf<List<MarkdownBlock>>(emptyList()) }

    val effectiveMarkdown = if (isStreaming) sanitizeStreamingFenceTail(markdown) else markdown

    val (prefixBlocks, tailBlocks) = if (isStreaming) {
        if (!effectiveMarkdown.startsWith(stablePrefix)) {
            stablePrefix = ""
            stableBlocks = emptyList()
        }
        val cutoff = MarkdownParser.splitStablePrefixCutoff(effectiveMarkdown)
        if (cutoff > stablePrefix.length) {
            val newlyClosedSlice = effectiveMarkdown.substring(stablePrefix.length, cutoff)
            val newBlocks = MarkdownParser.parse(newlyClosedSlice)
            stablePrefix = effectiveMarkdown.substring(0, cutoff)
            stableBlocks = stableBlocks + newBlocks
        }
        val tailSlice = effectiveMarkdown.substring(stablePrefix.length)
        val parsedTail = remember(tailSlice) { MarkdownParser.parse(tailSlice) }
        stableBlocks to parsedTail
    } else {
        if (stablePrefix.isNotEmpty()) {
            stablePrefix = ""
            stableBlocks = emptyList()
        }
        val fullBlocks = remember(effectiveMarkdown) { MarkdownParser.parse(effectiveMarkdown) }
        fullBlocks to emptyList()
    }

    val totalCount = prefixBlocks.size + tailBlocks.size
    val codeBg = MaterialTheme.colorScheme.surfaceContainerHigh
    val codeColor = MaterialTheme.colorScheme.primary

    SelectionContainer {
        Column(
            modifier = modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            prefixBlocks.forEachIndexed { index, block ->
                val isLastOverall = index == totalCount - 1
                key(index, block) {
                    MarkdownBlockItem(
                        block = block,
                        isFirst = index == 0,
                        isStreamingTail = isStreaming && isLastOverall,
                        codeBg = codeBg,
                        codeColor = codeColor,
                        onSaveCodeFile = onSaveCodeFile
                    )
                }
            }
            tailBlocks.forEachIndexed { tailIdx, block ->
                val overallIdx = prefixBlocks.size + tailIdx
                val isLastOverall = overallIdx == totalCount - 1
                key(overallIdx) {
                    MarkdownBlockItem(
                        block = block,
                        isFirst = overallIdx == 0,
                        isStreamingTail = isStreaming && isLastOverall,
                        codeBg = codeBg,
                        codeColor = codeColor,
                        onSaveCodeFile = onSaveCodeFile
                    )
                }
            }
        }
    }
}

@Composable
private fun MarkdownBlockItem(
    block: MarkdownBlock,
    isFirst: Boolean,
    isStreamingTail: Boolean,
    codeBg: Color,
    codeColor: Color,
    onSaveCodeFile: ((language: String, filePath: String?, code: String) -> Unit)?
) {
    val cursorAlpha = if (isStreamingTail) rememberBlinkingCursorAlpha() else 0f
    val cursorColor = MaterialTheme.colorScheme.primary

    when (block) {
        is MarkdownBlock.Heading -> {
            val style = when (block.level) {
                1 -> MaterialTheme.typography.headlineSmall
                2 -> MaterialTheme.typography.titleLarge
                3 -> MaterialTheme.typography.titleMedium
                else -> MaterialTheme.typography.titleSmall
            }
            val base = remember(block.text, codeBg, codeColor) {
                parseInlineMarkdown(block.text, codeBg, codeColor)
            }
            val display = if (isStreamingTail) appendCursor(base, cursorColor, cursorAlpha) else base
            Text(
                text = display,
                style = style.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(top = if (!isFirst) 6.dp else 0.dp)
            )
        }
        is MarkdownBlock.Paragraph -> {
            val base = remember(block.text, codeBg, codeColor) {
                parseInlineMarkdown(block.text, codeBg, codeColor)
            }
            val display = if (isStreamingTail) appendCursor(base, cursorColor, cursorAlpha) else base
            Text(
                text = display,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
        is MarkdownBlock.BulletItem -> {
            val base = remember(block.text, codeBg, codeColor) {
                parseInlineMarkdown(block.text, codeBg, codeColor)
            }
            val display = if (isStreamingTail) appendCursor(base, cursorColor, cursorAlpha) else base
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = (block.indentLevel * 14 + 4).dp),
                verticalAlignment = Alignment.Top
            ) {
                Text(
                    text = "•",
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(end = 8.dp)
                )
                Text(
                    text = display,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
        is MarkdownBlock.NumberedItem -> {
            val base = remember(block.text, codeBg, codeColor) {
                parseInlineMarkdown(block.text, codeBg, codeColor)
            }
            val display = if (isStreamingTail) appendCursor(base, cursorColor, cursorAlpha) else base
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 4.dp),
                verticalAlignment = Alignment.Top
            ) {
                Text(
                    text = block.number,
                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(end = 8.dp)
                )
                Text(
                    text = display,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
        is MarkdownBlock.BlockQuote -> {
            val base = remember(block.text, codeBg, codeColor) {
                parseInlineMarkdown(block.text, codeBg, codeColor)
            }
            val display = if (isStreamingTail) appendCursor(base, cursorColor, cursorAlpha) else base
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                    .padding(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .width(3.dp)
                        .height(22.dp)
                        .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(2.dp))
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = display,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        is MarkdownBlock.CodeBlock -> {
            SyntaxHighlightedCodeCard(
                language = block.language,
                filePath = block.filePath,
                code = block.code,
                isStreamingCode = isStreamingTail,
                cursorAlpha = cursorAlpha,
                onSaveCodeFile = onSaveCodeFile
            )
        }
        is MarkdownBlock.Table -> {
            MarkdownTableView(
                table = block,
                codeBg = codeBg,
                codeColor = codeColor
            )
        }
        MarkdownBlock.Divider -> {
            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant,
                modifier = Modifier.padding(vertical = 4.dp)
            )
        }
    }
}

@Composable
private fun MarkdownTableView(
    table: MarkdownBlock.Table,
    codeBg: Color,
    codeColor: Color
) {
    val columnWidths = remember(table) {
        table.headers.indices.map { col ->
            val headerLen = table.headers[col].length
            val maxRowLen = table.rows.maxOfOrNull { row -> row.getOrNull(col)?.length ?: 0 } ?: 0
            val maxChars = maxOf(headerLen, maxRowLen).coerceIn(6, 26)
            (maxChars * 8 + 24).dp.coerceIn(88.dp, 220.dp)
        }
    }

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
        ) {
            // Table header
            Row(
                modifier = Modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh)
            ) {
                table.headers.forEachIndexed { colIdx, header ->
                    val annotated = remember(header, codeBg, codeColor) {
                        parseInlineMarkdown(header, codeBg, codeColor)
                    }
                    Text(
                        text = annotated,
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier
                            .width(columnWidths[colIdx])
                            .padding(horizontal = 12.dp, vertical = 9.dp)
                    )
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            table.rows.forEachIndexed { rowIdx, row ->
                Row(
                    modifier = Modifier.background(
                        if (rowIdx % 2 == 1) MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.55f)
                        else Color.Transparent
                    )
                ) {
                    row.forEachIndexed { colIdx, cell ->
                        val annotated = remember(cell, codeBg, codeColor) {
                            parseInlineMarkdown(cell, codeBg, codeColor)
                        }
                        Text(
                            text = annotated,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier
                                .width(columnWidths.getOrElse(colIdx) { 120.dp })
                                .padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                }
                if (rowIdx < table.rows.lastIndex) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
                }
            }
        }
    }
}

@Composable
fun SyntaxHighlightedCodeCard(
    language: String,
    filePath: String?,
    code: String,
    isStreamingCode: Boolean = false,
    cursorAlpha: Float = 1f,
    onSaveCodeFile: ((language: String, filePath: String?, code: String) -> Unit)?
) {
    val clipboard = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1800)
            copied = false
        }
    }

    // While actively streaming a code block, throttle full regex syntax highlighting to ~7 Hz
    // on Dispatchers.Default and append newly arrived tail characters in CodePlainText immediately
    // so there is zero frame drop and zero flicker.
    val latestCode by rememberUpdatedState(code)
    var asyncBaseCode by remember(language) { mutableStateOf("") }
    var asyncBaseHighlighted by remember(language) { mutableStateOf(AnnotatedString("")) }

    LaunchedEffect(isStreamingCode, language) {
        if (isStreamingCode) {
            while (isActive) {
                val snapshot = latestCode
                if (snapshot != asyncBaseCode) {
                    val result = withContext(Dispatchers.Default) {
                        SyntaxHighlighter.highlight(snapshot, language)
                    }
                    asyncBaseCode = snapshot
                    asyncBaseHighlighted = result
                }
                delay(140L)
            }
        }
    }

    val baseHighlighted = if (isStreamingCode) {
        remember(code, asyncBaseCode, asyncBaseHighlighted) {
            when {
                code == asyncBaseCode -> asyncBaseHighlighted
                asyncBaseCode.isNotEmpty() && code.startsWith(asyncBaseCode) -> buildAnnotatedString {
                    append(asyncBaseHighlighted)
                    pushStyle(SpanStyle(color = CodePlainText))
                    append(code.substring(asyncBaseCode.length))
                    pop()
                }
                else -> buildAnnotatedString {
                    pushStyle(SpanStyle(color = CodePlainText))
                    append(code)
                    pop()
                }
            }
        }
    } else {
        remember(code, language) {
            SyntaxHighlighter.highlight(code, language)
        }
    }

    val highlighted = if (isStreamingCode) {
        appendCursor(baseHighlighted, Color(0xFFE4845F), cursorAlpha)
    } else {
        baseHighlighted
    }

    val lineCount = remember(code) { code.count { it == '\n' } + 1 }
    val gutterWidth = when {
        lineCount >= 1000 -> 42.dp
        lineCount >= 100 -> 34.dp
        else -> 26.dp
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = CodeSurfaceBg,
        border = BorderStroke(1.dp, CodeBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column {
            // Header bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(CodeHeaderBg)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = language.uppercase(),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFFE4845F)
                    )
                    if (!filePath.isNullOrBlank()) {
                        Text(
                            text = "  •  $filePath",
                            style = MaterialTheme.typography.labelSmall,
                            color = CodePlainText.copy(alpha = 0.8f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (onSaveCodeFile != null) {
                        IconButton(
                            onClick = { onSaveCodeFile(language, filePath, code) },
                            modifier = Modifier.size(36.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Download,
                                contentDescription = "Save source file",
                                tint = CodePlainText.copy(alpha = 0.8f),
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                    IconButton(
                        onClick = {
                            clipboard.setText(AnnotatedString(code))
                            copied = true
                        },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = if (copied) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                            contentDescription = "Copy code",
                            tint = if (copied) Color(0xFF8CC88E) else CodePlainText.copy(alpha = 0.8f),
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            // Code body with fixed-width line numbers and horizontal scroll
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 12.dp)
            ) {
                val numbers = remember(lineCount) { (1..lineCount).joinToString("\n") }
                Text(
                    text = numbers,
                    fontFamily = CodexMonoFont,
                    fontSize = 12.5.sp,
                    lineHeight = 19.sp,
                    color = CodeLineNumber,
                    softWrap = false,
                    textAlign = TextAlign.End,
                    modifier = Modifier
                        .width(gutterWidth)
                        .padding(end = 10.dp)
                )
                Text(
                    text = highlighted,
                    fontFamily = CodexMonoFont,
                    fontSize = 12.5.sp,
                    lineHeight = 19.sp,
                    softWrap = false
                )
            }
        }
    }
}

@Composable
private fun rememberBlinkingCursorAlpha(): Float {
    val transition = rememberInfiniteTransition(label = "streaming_cursor")
    val alpha by transition.animateFloat(
        initialValue = 0.2f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 520),
            repeatMode = RepeatMode.Reverse
        ),
        label = "cursor_alpha"
    )
    return alpha
}

private fun appendCursor(
    base: AnnotatedString,
    cursorColor: Color,
    cursorAlpha: Float
): AnnotatedString = buildAnnotatedString {
    append(base)
    pushStyle(SpanStyle(color = cursorColor.copy(alpha = cursorAlpha)))
    append(" ▍")
    pop()
}

internal fun sanitizeStreamingFenceTail(markdown: String): String {
    if (markdown.isEmpty()) return markdown
    val lastNewline = markdown.lastIndexOf('\n')
    val trailingLine = if (lastNewline >= 0) markdown.substring(lastNewline + 1) else markdown
    val trimmed = trailingLine.trimStart()
    return if (trimmed == "`" || trimmed == "``") {
        if (lastNewline >= 0) markdown.substring(0, lastNewline + 1) else ""
    } else {
        markdown
    }
}

private val INLINE_TOKEN_REGEX = Regex("(\\*\\*[^*]+\\*\\*|`[^`]+`|\\*[^*]+\\*)")

fun parseInlineMarkdown(
    text: String,
    codeBg: Color,
    codeColor: Color
): AnnotatedString = buildAnnotatedString {
    var cursor = 0
    for (match in INLINE_TOKEN_REGEX.findAll(text)) {
        if (match.range.first > cursor) {
            append(text.substring(cursor, match.range.first))
        }
        val token = match.value
        when {
            token.startsWith("**") && token.endsWith("**") && token.length > 4 -> {
                pushStyle(SpanStyle(fontWeight = FontWeight.SemiBold))
                append(token.substring(2, token.length - 2))
                pop()
            }
            token.startsWith("`") && token.endsWith("`") && token.length > 2 -> {
                pushStyle(
                    SpanStyle(
                        fontFamily = CodexMonoFont,
                        fontSize = 13.5.sp,
                        background = codeBg,
                        color = codeColor
                    )
                )
                append(" ${token.substring(1, token.length - 1)} ")
                pop()
            }
            token.startsWith("*") && token.endsWith("*") && token.length > 2 -> {
                pushStyle(SpanStyle(fontStyle = FontStyle.Italic))
                append(token.substring(1, token.length - 1))
                pop()
            }
            else -> append(token)
        }
        cursor = match.range.last + 1
    }
    if (cursor < text.length) {
        append(text.substring(cursor))
    }
}
