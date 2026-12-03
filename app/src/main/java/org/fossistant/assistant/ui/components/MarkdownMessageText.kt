package org.fossistant.assistant.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.ClickableText
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal sealed interface MarkdownBlock {
    data class Paragraph(val text: String) : MarkdownBlock
    data class Heading(val level: Int, val text: String) : MarkdownBlock
    data class CodeBlock(val language: String, val code: String) : MarkdownBlock
    data class BulletList(val items: List<String>) : MarkdownBlock
    data class ChecklistItem(val checked: Boolean, val text: String)
    data class Checklist(val items: List<ChecklistItem>) : MarkdownBlock
    data class Table(val headers: List<String>, val rows: List<List<String>>) : MarkdownBlock
    data class Quote(val text: String) : MarkdownBlock
    data object Rule : MarkdownBlock
}

internal object SimpleMarkdownParser {
    private val FENCE_START = Regex("^```([a-zA-Z0-9_+#.-]*)\\s*$")
    private val HEADING = Regex("^(#{1,4})\\s+(.+)$")
    private val CHECKLIST = Regex("^\\s*[-*•]\\s+\\[([ xX])\\]\\s+(.+)$")
    private val BULLET = Regex("^\\s*(?:[-*•]|(\\d+)\\.)\\s+(.+)$")
    private val RULE = Regex("^\\s*(?:-{3,}|\\*{3,}|_{3,})\\s*$")
    private val TABLE_SEPARATOR = Regex("^\\s*\\|?\\s*:?-{2,}:?\\s*(?:\\|\\s*:?-{2,}:?\\s*)+\\|?\\s*$|^\\s*\\|\\s*:?-{2,}:?\\s*\\|\\s*$")
    private val UNESCAPED_PIPE = Regex("(?<!\\\\)\\|")

    private fun splitTableRow(line: String, expectedCols: Int? = null): List<String> {
        var trimmed = line.trim()
        if (trimmed.startsWith("|")) trimmed = trimmed.substring(1)
        if (trimmed.endsWith("|") && !trimmed.endsWith("\\|")) trimmed = trimmed.dropLast(1)
        val rawCells = trimmed.split(UNESCAPED_PIPE).map { it.replace("\\|", "|").trim() }
        if (expectedCols == null) return rawCells
        return if (rawCells.size >= expectedCols) {
            rawCells.take(expectedCols)
        } else {
            rawCells + List(expectedCols - rawCells.size) { "" }
        }
    }

    fun parse(raw: String): List<MarkdownBlock> {
        if (raw.isEmpty()) return emptyList()
        val lines = raw.replace("\r\n", "\n").split('\n')
        val out = mutableListOf<MarkdownBlock>()
        var i = 0
        val paragraphBuf = mutableListOf<String>()

        fun flushParagraph() {
            if (paragraphBuf.isNotEmpty()) {
                out.add(MarkdownBlock.Paragraph(paragraphBuf.joinToString("\n")))
                paragraphBuf.clear()
            }
        }

        while (i < lines.size) {
            val line = lines[i]
            val fenceMatch = FENCE_START.matchEntire(line.trimEnd())
            if (fenceMatch != null) {
                flushParagraph()
                val lang = fenceMatch.groupValues[1]
                val codeLines = mutableListOf<String>()
                i++
                while (i < lines.size && !lines[i].trimEnd().startsWith("```")) {
                    codeLines.add(lines[i])
                    i++
                }
                if (i < lines.size) i++
                out.add(MarkdownBlock.CodeBlock(lang, codeLines.joinToString("\n")))
                continue
            }
            if (line.isBlank()) {
                flushParagraph()
                i++
                continue
            }
            if (RULE.matches(line)) {
                flushParagraph()
                out.add(MarkdownBlock.Rule)
                i++
                continue
            }
            if (line.contains('|') && i + 1 < lines.size && TABLE_SEPARATOR.matches(lines[i + 1])) {
                val headers = splitTableRow(line)
                if (headers.isNotEmpty()) {
                    flushParagraph()
                    i += 2
                    val rows = mutableListOf<List<String>>()
                    while (i < lines.size && lines[i].isNotBlank() && lines[i].contains('|')) {
                        rows.add(splitTableRow(lines[i], headers.size))
                        i++
                    }
                    out.add(MarkdownBlock.Table(headers, rows))
                    continue
                }
            }
            val headMatch = HEADING.matchEntire(line.trimStart())
            if (headMatch != null) {
                flushParagraph()
                out.add(MarkdownBlock.Heading(headMatch.groupValues[1].length, headMatch.groupValues[2].trim()))
                i++
                continue
            }
            if (line.trimStart().startsWith("> ")) {
                flushParagraph()
                val quoteLines = mutableListOf<String>()
                while (i < lines.size && lines[i].trimStart().startsWith("> ")) {
                    quoteLines.add(lines[i].trimStart().removePrefix("> ").trim())
                    i++
                }
                out.add(MarkdownBlock.Quote(quoteLines.joinToString("\n")))
                continue
            }
            if (CHECKLIST.matches(line)) {
                flushParagraph()
                val checkItems = mutableListOf<MarkdownBlock.ChecklistItem>()
                while (i < lines.size) {
                    val m = CHECKLIST.matchEntire(lines[i]) ?: break
                    checkItems.add(
                        MarkdownBlock.ChecklistItem(
                            checked = m.groupValues[1].equals("x", ignoreCase = true),
                            text = m.groupValues[2]
                        )
                    )
                    i++
                }
                out.add(MarkdownBlock.Checklist(checkItems))
                continue
            }
            val bulletFirst = BULLET.matchEntire(line)
            if (bulletFirst != null) {
                flushParagraph()
                val listItems = mutableListOf<String>()
                while (i < lines.size) {
                    val m = BULLET.matchEntire(lines[i]) ?: break
                    if (CHECKLIST.matches(lines[i])) break
                    val num = m.groupValues[1]
                    val itemText = m.groupValues[2]
                    listItems.add(if (num.isNotEmpty()) "$num. $itemText" else "• $itemText")
                    i++
                }
                out.add(MarkdownBlock.BulletList(listItems))
                continue
            }
            paragraphBuf.add(line)
            i++
        }
        flushParagraph()
        return out
    }
}

private val INLINE_TOKEN_REGEX = Regex(
    "(\\[([^\\]]+)\\]\\((https?://[^)\\s]+)\\))|(https?://[^\\s)\\]>\"']+)|(`([^`]+)`)|(~~([^~\\n]+)~~)|(\\*\\*([^*]+)\\*\\*)|(__([^_]+)__)|(\\*([^*\\n]+)\\*)"
)

internal fun buildInlineMarkdownString(
    text: String,
    accent: Color,
    codeBg: Color
): AnnotatedString = buildAnnotatedString {
    var cursor = 0
    for (m in INLINE_TOKEN_REGEX.findAll(text)) {
        if (m.range.first > cursor) {
            append(text.substring(cursor, m.range.first))
        }
        when {
            m.groupValues[1].isNotEmpty() -> {
                val label = m.groupValues[2]
                val url = m.groupValues[3]
                pushStringAnnotation(tag = "URL", annotation = url)
                pushStyle(SpanStyle(color = accent, textDecoration = TextDecoration.Underline))
                append(label)
                pop()
                pop()
            }
            m.groupValues[4].isNotEmpty() -> {
                val url = m.groupValues[4]
                pushStringAnnotation(tag = "URL", annotation = url)
                pushStyle(SpanStyle(color = accent, textDecoration = TextDecoration.Underline))
                append(url)
                pop()
                pop()
            }
            m.groupValues[5].isNotEmpty() -> {
                pushStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = codeBg, color = accent))
                append(" ${m.groupValues[6]} ")
                pop()
            }
            m.groupValues[7].isNotEmpty() -> {
                pushStyle(SpanStyle(textDecoration = TextDecoration.LineThrough))
                append(m.groupValues[8])
                pop()
            }
            m.groupValues[9].isNotEmpty() -> {
                pushStyle(SpanStyle(fontWeight = FontWeight.Bold))
                append(m.groupValues[10])
                pop()
            }
            m.groupValues[11].isNotEmpty() -> {
                pushStyle(SpanStyle(fontWeight = FontWeight.Bold))
                append(m.groupValues[12])
                pop()
            }
            m.groupValues[13].isNotEmpty() -> {
                pushStyle(SpanStyle(fontStyle = FontStyle.Italic))
                append(m.groupValues[14])
                pop()
            }
        }
        cursor = m.range.last + 1
    }
    if (cursor < text.length) {
        append(text.substring(cursor))
    }
}

/**
 * Renders Markdown chat replies cleanly (headings, bold/italic/strikethrough, bullet/numbered lists, checklists,
 * GFM tables, scrollable copyable code blocks, blockquotes, and clickable URLs) inside a [SelectionContainer].
 */
@Composable
fun MarkdownMessageText(
    text: String,
    textColor: Color,
    accentColor: Color,
    isLightSurface: Boolean = false,
    modifier: Modifier = Modifier
) {
    val blocks = remember(text) { SimpleMarkdownParser.parse(text) }
    val uriHandler = LocalUriHandler.current
    val clipboard = LocalClipboardManager.current
    val inlineCodeBg = if (isLightSurface) Color(0x180F172A) else Color(0x55000000)
    val codeCardBg = if (isLightSurface) Color(0xFFF1F5F9) else Color(0xCC060912)
    val codeHeaderBg = if (isLightSurface) Color(0xFFE2E8F0) else Color(0xFF141B2D)
    val codeBorder = if (isLightSurface) Color(0xFFCBD5E1) else Color(0xFF28354E)

    SelectionContainer(modifier = modifier) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            blocks.forEach { block ->
                when (block) {
                    is MarkdownBlock.Heading -> {
                        val size = when (block.level) {
                            1 -> 18.sp
                            2 -> 17.sp
                            3 -> 16.sp
                            else -> 15.sp
                        }
                        StyledInlineText(
                            raw = block.text,
                            style = TextStyle(
                                color = textColor,
                                fontSize = size,
                                fontWeight = FontWeight.Bold,
                                lineHeight = 22.sp
                            ),
                            accent = accentColor,
                            inlineCodeBg = inlineCodeBg,
                            onOpenUrl = { uri -> runCatching { uriHandler.openUri(uri) } }
                        )
                    }

                    is MarkdownBlock.Paragraph -> {
                        StyledInlineText(
                            raw = block.text,
                            style = TextStyle(color = textColor, fontSize = 15.sp, lineHeight = 21.sp),
                            accent = accentColor,
                            inlineCodeBg = inlineCodeBg,
                            onOpenUrl = { uri -> runCatching { uriHandler.openUri(uri) } }
                        )
                    }

                    is MarkdownBlock.BulletList -> {
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            block.items.forEach { item ->
                                StyledInlineText(
                                    raw = item,
                                    style = TextStyle(color = textColor, fontSize = 15.sp, lineHeight = 21.sp),
                                    accent = accentColor,
                                    inlineCodeBg = inlineCodeBg,
                                    onOpenUrl = { uri -> runCatching { uriHandler.openUri(uri) } },
                                    modifier = Modifier.padding(start = 4.dp)
                                )
                            }
                        }
                    }

                    is MarkdownBlock.Checklist -> {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            block.items.forEach { item ->
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.padding(start = 2.dp)
                                ) {
                                    Icon(
                                        imageVector = if (item.checked) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank,
                                        contentDescription = if (item.checked) "Checked" else "Unchecked",
                                        tint = if (item.checked) accentColor else textColor.copy(alpha = 0.55f),
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    StyledInlineText(
                                        raw = item.text,
                                        style = TextStyle(
                                            color = if (item.checked) textColor.copy(alpha = 0.6f) else textColor,
                                            fontSize = 15.sp,
                                            lineHeight = 21.sp,
                                            textDecoration = if (item.checked) TextDecoration.LineThrough else null
                                        ),
                                        accent = accentColor,
                                        inlineCodeBg = inlineCodeBg,
                                        onOpenUrl = { uri -> runCatching { uriHandler.openUri(uri) } }
                                    )
                                }
                            }
                        }
                    }

                    is MarkdownBlock.Table -> {
                        val altRowBg = if (isLightSurface) Color(0x0A0F172A) else Color(0x22FFFFFF)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(codeCardBg)
                                .border(1.dp, codeBorder, RoundedCornerShape(10.dp))
                                .horizontalScroll(rememberScrollState())
                        ) {
                            Row(
                                modifier = Modifier
                                    .width(IntrinsicSize.Max)
                                    .background(codeHeaderBg)
                            ) {
                                block.headers.forEach { header ->
                                    StyledInlineText(
                                        raw = header,
                                        style = TextStyle(
                                            color = textColor,
                                            fontSize = 13.sp,
                                            lineHeight = 18.sp,
                                            fontWeight = FontWeight.Bold
                                        ),
                                        accent = accentColor,
                                        inlineCodeBg = inlineCodeBg,
                                        onOpenUrl = { uri -> runCatching { uriHandler.openUri(uri) } },
                                        modifier = Modifier
                                            .widthIn(min = 76.dp, max = 210.dp)
                                            .padding(horizontal = 10.dp, vertical = 7.dp)
                                    )
                                }
                            }
                            block.rows.forEachIndexed { rowIdx, row ->
                                HorizontalDivider(color = codeBorder.copy(alpha = 0.7f))
                                Row(
                                    modifier = Modifier
                                        .width(IntrinsicSize.Max)
                                        .background(if (rowIdx % 2 == 1) altRowBg else Color.Transparent)
                                ) {
                                    row.forEach { cell ->
                                        StyledInlineText(
                                            raw = cell,
                                            style = TextStyle(
                                                color = textColor,
                                                fontSize = 13.sp,
                                                lineHeight = 18.sp
                                            ),
                                            accent = accentColor,
                                            inlineCodeBg = inlineCodeBg,
                                            onOpenUrl = { uri -> runCatching { uriHandler.openUri(uri) } },
                                            modifier = Modifier
                                                .widthIn(min = 76.dp, max = 210.dp)
                                                .padding(horizontal = 10.dp, vertical = 6.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    is MarkdownBlock.Quote -> {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(inlineCodeBg, RoundedCornerShape(8.dp))
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            StyledInlineText(
                                raw = block.text,
                                style = TextStyle(
                                    color = textColor.copy(alpha = 0.85f),
                                    fontSize = 14.sp,
                                    lineHeight = 20.sp,
                                    fontStyle = FontStyle.Italic
                                ),
                                accent = accentColor,
                                inlineCodeBg = inlineCodeBg,
                                onOpenUrl = { uri -> runCatching { uriHandler.openUri(uri) } }
                            )
                        }
                    }

                    is MarkdownBlock.CodeBlock -> {
                        var copied by remember(block.code) { mutableStateOf(false) }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(codeCardBg)
                                .border(1.dp, codeBorder, RoundedCornerShape(12.dp))
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(codeHeaderBg)
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = block.language.ifBlank { "code" },
                                    color = if (isLightSurface) Color(0xFF475569) else Color(0xFF94A3B8),
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                                Row(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .clickable {
                                            clipboard.setText(AnnotatedString(block.code))
                                            copied = true
                                        }
                                        .padding(horizontal = 6.dp, vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.ContentCopy,
                                        contentDescription = "Copy code",
                                        tint = accentColor,
                                        modifier = Modifier.size(13.dp)
                                    )
                                    Text(
                                        text = if (copied) "Copied" else "Copy",
                                        color = accentColor,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                }
                            }
                            Text(
                                text = block.code,
                                color = if (isLightSurface) Color(0xFF0F172A) else Color(0xFFE2E8F0),
                                fontSize = 12.5.sp,
                                lineHeight = 18.sp,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState())
                                    .padding(10.dp)
                            )
                        }
                    }

                    MarkdownBlock.Rule -> {
                        HorizontalDivider(
                            color = textColor.copy(alpha = 0.18f),
                            modifier = Modifier.padding(vertical = 2.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StyledInlineText(
    raw: String,
    style: TextStyle,
    accent: Color,
    inlineCodeBg: Color,
    onOpenUrl: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val annotated = remember(raw, accent, inlineCodeBg) {
        buildInlineMarkdownString(raw, accent, inlineCodeBg)
    }
    @Suppress("DEPRECATION")
    ClickableText(
        text = annotated,
        style = style,
        modifier = modifier,
        onClick = { offset ->
            annotated.getStringAnnotations(tag = "URL", start = offset, end = offset)
                .firstOrNull()
                ?.let { onOpenUrl(it.item) }
        }
    )
}
