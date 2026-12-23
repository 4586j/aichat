package com.qiyi.companion.ui.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale

enum class TableAlign { LEFT, CENTER, RIGHT }

sealed interface MarkdownBlock {
    data class Heading(val level: Int, val text: String) : MarkdownBlock
    data class Paragraph(val text: String) : MarkdownBlock
    data class Quote(val text: String) : MarkdownBlock
    data class Callout(val kind: String, val title: String, val body: String) : MarkdownBlock
    data class BulletItem(val bullet: String, val text: String) : MarkdownBlock
    data class TaskItem(val checked: Boolean, val text: String) : MarkdownBlock
    data object HorizontalRule : MarkdownBlock
    data class Table(
        val headers: List<String>,
        val alignments: List<TableAlign>,
        val rows: List<List<String>>
    ) : MarkdownBlock
    data class CodeBlock(val language: String, val code: String) : MarkdownBlock
    data class QiYiViewBlock(val rawJson: String, val isClosed: Boolean) : MarkdownBlock
    data class QiYiHtmlBlock(val html: String, val isClosed: Boolean) : MarkdownBlock
    data class QiYiFormBlock(val rawJson: String, val isClosed: Boolean) : MarkdownBlock
    data class QiYiCardBlock(val rawJson: String, val isClosed: Boolean) : MarkdownBlock
    data class QiYiStatusBlock(val rawJson: String, val isClosed: Boolean) : MarkdownBlock
    data class SvgDiagramBlock(val rawSvg: String, val isClosed: Boolean) : MarkdownBlock
    data class AttachmentPill(val name: String) : MarkdownBlock
}

/**
 * Pure-Kotlin Markdown + GFM Table + Callout + `qiyi-view` / `qiyi-html` block parser.
 */
object GardenMarkdownParser {
    private val ATTACHMENT_REGEX = Regex(
        """<user_attachment\s+name="([^"]*)">[\s\S]*?</user_attachment>""",
        setOf(RegexOption.MULTILINE)
    )
    private val HEADING_REGEX = Regex("""^(#{1,4})\s+(.+)$""")
    private val TASK_REGEX = Regex("""^\s*[-*•]\s+\[([ xX])\]\s+(.+)$""")
    private val BULLET_REGEX = Regex("""^(\s*[-*•]|\s*\d+\.)\s+(.+)$""")
    private val HR_REGEX = Regex("""^\s*([-*_])\s*\1\s*\1[\s\-*_]*$""")
    private val CALLOUT_HEADER_REGEX = Regex("""^>\s*\[!(NOTE|TIP|WARNING|IMPORTANT|CAUTION)\]\s*(.*)$""", RegexOption.IGNORE_CASE)
    private val TABLE_SEP_CELL_REGEX = Regex("""^:?-{2,}:?$""")
    private const val PARSE_CACHE_MAX_ENTRIES = 96
    private const val PARSE_CACHE_MAX_CHARS = 24_000
    private val parseCacheLock = Any()
    private val parseCache = object : LinkedHashMap<String, List<MarkdownBlock>>(PARSE_CACHE_MAX_ENTRIES, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<MarkdownBlock>>?): Boolean =
            size > PARSE_CACHE_MAX_ENTRIES
    }

    /**
     * Thread-safe bounded LRU wrapper around [parse] for finalized (non-streaming) chat bubbles,
     * avoiding redundant regex/table parsing when messages recycle during LazyColumn scrolling.
     */
    fun parseCached(raw: String): List<MarkdownBlock> {
        if (raw.length > PARSE_CACHE_MAX_CHARS) return parse(raw)
        synchronized(parseCacheLock) {
            parseCache[raw]?.let { return it }
        }
        val parsed = parse(raw)
        synchronized(parseCacheLock) {
            parseCache[raw] = parsed
        }
        return parsed
    }

    fun clearParseCache() {
        synchronized(parseCacheLock) {
            parseCache.clear()
        }
    }

    fun parse(raw: String): List<MarkdownBlock> {
        val attachments = mutableListOf<String>()
        val cleaned = ATTACHMENT_REGEX.replace(raw) { match ->
            attachments.add(match.groupValues[1].ifBlank { "附件" })
            ""
        }.trim()

        val blocks = mutableListOf<MarkdownBlock>()
        val lines = cleaned.replace("\r\n", "\n").split("\n")
        var i = 0
        val paragraphBuf = StringBuilder()

        fun flushParagraph() {
            val text = paragraphBuf.toString().trim()
            if (text.isNotEmpty()) blocks.add(MarkdownBlock.Paragraph(text))
            paragraphBuf.clear()
        }

        while (i < lines.size) {
            val line = lines[i]
            val trimmed = line.trim()

            // 1. Fenced code / qiyi-view / qiyi-html blocks
            if (trimmed.startsWith("```")) {
                flushParagraph()
                val lang = trimmed.removePrefix("```").trim()
                val langLow = lang.lowercase(Locale.US)
                val codeBuf = StringBuilder()
                i++
                var closed = false
                while (i < lines.size) {
                    if (lines[i].trim().startsWith("```")) {
                        closed = true
                        i++
                        break
                    }
                    if (codeBuf.isNotEmpty()) codeBuf.append('\n')
                    codeBuf.append(lines[i])
                    i++
                }
                val body = codeBuf.toString()
                when (langLow) {
                    "qiyi-view", "qiyiview" -> blocks.add(MarkdownBlock.QiYiViewBlock(body, closed))
                    "qiyi-html", "qiyihtml" -> blocks.add(MarkdownBlock.QiYiHtmlBlock(body, closed))
                    "qiyi-form" -> blocks.add(MarkdownBlock.QiYiFormBlock(body, closed))
                    "qiyi-card" -> blocks.add(MarkdownBlock.QiYiCardBlock(body, closed))
                    "qiyi-status" -> blocks.add(MarkdownBlock.QiYiStatusBlock(body, closed))
                    "svg", "xml+svg", "image/svg+xml" -> blocks.add(MarkdownBlock.SvgDiagramBlock(body, closed))
                    else -> blocks.add(MarkdownBlock.CodeBlock(lang, body))
                }
                continue
            }

            if (trimmed.isEmpty()) {
                flushParagraph()
                i++
                continue
            }

            // 2. Horizontal rule
            if (HR_REGEX.matches(trimmed)) {
                flushParagraph()
                blocks.add(MarkdownBlock.HorizontalRule)
                i++
                continue
            }

            // 3. GFM Table (header row + separator row + 0..N data rows)
            if (i + 1 < lines.size && trimmed.contains('|')) {
                val nextTrimmed = lines[i + 1].trim()
                if (isTableSeparatorRow(nextTrimmed)) {
                    val headers = splitTableRow(trimmed)
                    if (headers.size >= 2) {
                        flushParagraph()
                        val alignments = parseTableAlignments(nextTrimmed, headers.size)
                        i += 2
                        val rows = mutableListOf<List<String>>()
                        while (i < lines.size) {
                            val rowTrim = lines[i].trim()
                            if (!rowTrim.contains('|')) break
                            val cells = splitTableRow(rowTrim)
                            if (cells.size < 2) break
                            rows.add(cells)
                            i++
                        }
                        blocks.add(MarkdownBlock.Table(headers, alignments, rows))
                        continue
                    }
                }
            }

            // 4. Headings (#..####)
            val headingMatch = HEADING_REGEX.matchEntire(trimmed)
            if (headingMatch != null) {
                flushParagraph()
                blocks.add(MarkdownBlock.Heading(headingMatch.groupValues[1].length, headingMatch.groupValues[2].trim()))
                i++
                continue
            }

            // 5. Callout (> [!TIP] / [!NOTE] / [!WARNING] / [!IMPORTANT])
            val calloutMatch = CALLOUT_HEADER_REGEX.matchEntire(trimmed)
            if (calloutMatch != null) {
                flushParagraph()
                val kind = calloutMatch.groupValues[1].uppercase(Locale.US)
                val customTitle = calloutMatch.groupValues[2].trim()
                val bodyLines = mutableListOf<String>()
                i++
                while (i < lines.size && lines[i].trim().startsWith(">")) {
                    bodyLines.add(lines[i].trim().removePrefix(">").trim())
                    i++
                }
                val title = customTitle.ifEmpty {
                    when (kind) {
                        "TIP" -> "提示"
                        "WARNING", "CAUTION" -> "注意"
                        "IMPORTANT" -> "重点"
                        else -> "说明"
                    }
                }
                blocks.add(MarkdownBlock.Callout(kind, title, bodyLines.joinToString("\n").trim()))
                continue
            }

            // 6. Standard quote
            if (trimmed.startsWith("> ")) {
                flushParagraph()
                blocks.add(MarkdownBlock.Quote(trimmed.removePrefix("> ").trim()))
                i++
                continue
            }

            // 7. Task checklist item
            val taskMatch = TASK_REGEX.matchEntire(line)
            if (taskMatch != null) {
                flushParagraph()
                val checked = taskMatch.groupValues[1].equals("x", ignoreCase = true)
                blocks.add(MarkdownBlock.TaskItem(checked, taskMatch.groupValues[2].trim()))
                i++
                continue
            }

            // 8. Bullet / numbered list
            val bulletMatch = BULLET_REGEX.matchEntire(line)
            if (bulletMatch != null) {
                flushParagraph()
                blocks.add(MarkdownBlock.BulletItem(bulletMatch.groupValues[1].trim(), bulletMatch.groupValues[2].trim()))
                i++
                continue
            }

            if (paragraphBuf.isNotEmpty()) paragraphBuf.append('\n')
            paragraphBuf.append(line)
            i++
        }
        flushParagraph()

        attachments.forEach { name ->
            blocks.add(MarkdownBlock.AttachmentPill(name))
        }
        return blocks
    }

    private fun isTableSeparatorRow(trimmed: String): Boolean {
        if (!trimmed.contains('|') || !trimmed.contains('-')) return false
        val cells = splitTableRow(trimmed)
        return cells.size >= 2 && cells.all { TABLE_SEP_CELL_REGEX.matches(it.trim()) }
    }

    private fun splitTableRow(trimmed: String): List<String> {
        val stripped = trimmed.removePrefix("|").removeSuffix("|")
        return stripped.split('|').map { it.trim() }
    }

    private fun parseTableAlignments(sepLine: String, colCount: Int): List<TableAlign> {
        val cells = splitTableRow(sepLine)
        return (0 until colCount).map { idx ->
            val c = cells.getOrNull(idx)?.trim().orEmpty()
            when {
                c.startsWith(":") && c.endsWith(":") -> TableAlign.CENTER
                c.endsWith(":") -> TableAlign.RIGHT
                else -> TableAlign.LEFT
            }
        }
    }

    fun formatTableAsMarkdown(headers: List<String>, rows: List<List<String>>): String {
        val cols = maxOf(headers.size, rows.maxOfOrNull { it.size } ?: 0)
        if (cols == 0) return ""
        val sb = StringBuilder()
        if (headers.isNotEmpty()) {
            sb.append("| ").append((0 until cols).joinToString(" | ") { headers.getOrElse(it) { "" } }).append(" |\n")
            sb.append("| ").append((0 until cols).joinToString(" | ") { "---" }).append(" |\n")
        }
        for (row in rows) {
            sb.append("| ").append((0 until cols).joinToString(" | ") { row.getOrElse(it) { "" } }).append(" |\n")
        }
        return sb.toString().trimEnd()
    }

    fun formatTableAsCsv(headers: List<String>, rows: List<List<String>>): String {
        fun esc(cell: String): String {
            val clean = cell.replace("\r\n", " ").replace("\n", " ")
            return if (clean.contains(',') || clean.contains('"')) "\"${clean.replace("\"", "\"\"")}\"" else clean
        }
        val sb = StringBuilder()
        if (headers.isNotEmpty()) sb.append(headers.joinToString(",") { esc(it) }).append('\n')
        for (row in rows) sb.append(row.joinToString(",") { esc(it) }).append('\n')
        return sb.toString().trimEnd()
    }

    fun parseInline(
        text: String,
        codeBg: Color,
        codeFg: Color,
        linkColor: Color = codeFg
    ): AnnotatedString = buildAnnotatedString {
        var idx = 0
        while (idx < text.length) {
            when {
                text.startsWith("**", idx) -> {
                    val end = text.indexOf("**", idx + 2)
                    if (end > idx + 2) {
                        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                            append(text.substring(idx + 2, end))
                        }
                        idx = end + 2
                    } else {
                        append("**")
                        idx += 2
                    }
                }
                text.startsWith("~~", idx) -> {
                    val end = text.indexOf("~~", idx + 2)
                    if (end > idx + 2) {
                        withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) {
                            append(text.substring(idx + 2, end))
                        }
                        idx = end + 2
                    } else {
                        append("~~")
                        idx += 2
                    }
                }
                text[idx] == '[' -> {
                    val closeBracket = text.indexOf(']', idx + 1)
                    if (closeBracket > idx + 1 && closeBracket + 1 < text.length && text[closeBracket + 1] == '(') {
                        val closeParen = text.indexOf(')', closeBracket + 2)
                        if (closeParen > closeBracket + 2) {
                            val label = text.substring(idx + 1, closeBracket)
                            val url = text.substring(closeBracket + 2, closeParen).trim()
                            if (url.startsWith("https://", true) || url.startsWith("http://", true)) {
                                withLink(
                                    LinkAnnotation.Url(
                                        url = url,
                                        styles = TextLinkStyles(
                                            style = SpanStyle(
                                                color = linkColor,
                                                textDecoration = TextDecoration.Underline,
                                                fontWeight = FontWeight.Medium
                                            )
                                        )
                                    )
                                ) {
                                    append(label)
                                }
                                idx = closeParen + 1
                                continue
                            }
                        }
                    }
                    append('[')
                    idx++
                }
                text[idx] == '`' -> {
                    val end = text.indexOf('`', idx + 1)
                    if (end > idx + 1) {
                        withStyle(
                            SpanStyle(
                                fontFamily = FontFamily.Monospace,
                                background = codeBg,
                                color = codeFg,
                                fontSize = 13.sp
                            )
                        ) {
                            append(" ${text.substring(idx + 1, end)} ")
                        }
                        idx = end + 1
                    } else {
                        append('`')
                        idx++
                    }
                }
                text[idx] == '*' && !text.startsWith("**", idx) -> {
                    val end = text.indexOf('*', idx + 1)
                    if (end > idx + 1) {
                        withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                            append(text.substring(idx + 1, end))
                        }
                        idx = end + 1
                    } else {
                        append('*')
                        idx++
                    }
                }
                else -> {
                    append(text[idx])
                    idx++
                }
            }
        }
    }
}

/**
 * Incremental streaming Markdown parser that freezes already-closed prefix blocks
 * (outside code fences, at blank-line or fence-close boundaries) so long streamed replies
 * only re-parse the active trailing block instead of O(N^2) full-document reparsing.
 */
internal class IncrementalMarkdownParser {
    private var lastRaw: String? = null
    private var lastWasStreaming: Boolean = false
    private var normalizedSource: String = ""
    private var frozenPrefixLen: Int = 0
    private var frozenBlocks: List<MarkdownBlock> = emptyList()
    private var lastBlocks: List<MarkdownBlock> = emptyList()

    /** Diagnostic counter for tests verifying sub-quadratic incremental work. */
    var totalCharsParsed: Long = 0L
        private set

    fun update(markdown: String, isStreaming: Boolean): List<MarkdownBlock> {
        if (markdown == lastRaw && isStreaming == lastWasStreaming) {
            return lastBlocks
        }
        val normalized = if (markdown.indexOf('\r') >= 0) markdown.replace("\r\n", "\n") else markdown

        // Finalize pass, attachment tags, or non-append edits always fall back to exact full parse
        if (!isStreaming ||
            normalized.contains("<user_attachment") ||
            frozenPrefixLen > normalized.length ||
            !normalized.regionMatches(0, normalizedSource, 0, frozenPrefixLen)
        ) {
            val full = GardenMarkdownParser.parse(markdown)
            totalCharsParsed += normalized.length
            lastRaw = markdown
            lastWasStreaming = isStreaming
            normalizedSource = normalized
            frozenPrefixLen = 0
            frozenBlocks = emptyList()
            lastBlocks = full
            return full
        }

        val tail = normalized.substring(frozenPrefixLen)
        val stableCut = findLastStableBoundary(tail)
        if (stableCut > 0) {
            val newlyFrozenText = tail.substring(0, stableCut)
            val newlyFrozenBlocks = GardenMarkdownParser.parse(newlyFrozenText)
            totalCharsParsed += newlyFrozenText.length
            frozenBlocks = if (newlyFrozenBlocks.isEmpty()) frozenBlocks else (frozenBlocks + newlyFrozenBlocks)
            frozenPrefixLen += stableCut
        }

        val activeTail = normalized.substring(frozenPrefixLen)
        val activeBlocks = if (activeTail.isBlank()) {
            emptyList()
        } else {
            totalCharsParsed += activeTail.length
            GardenMarkdownParser.parse(activeTail)
        }

        val combined = if (activeBlocks.isEmpty()) frozenBlocks else (frozenBlocks + activeBlocks)
        lastRaw = markdown
        lastWasStreaming = true
        normalizedSource = normalized
        lastBlocks = combined
        return combined
    }

    private fun findLastStableBoundary(tail: String): Int {
        var idx = 0
        val len = tail.length
        var inFence = false
        var lastStable = 0
        while (idx < len) {
            val nl = tail.indexOf('\n', idx)
            val lineEnd = if (nl >= 0) nl else len
            val nextStart = if (nl >= 0) nl + 1 else len
            val trimmed = tail.substring(idx, lineEnd).trim()
            if (trimmed.startsWith("```")) {
                if (inFence) {
                    inFence = false
                    if (nl >= 0) {
                        lastStable = nextStart
                    }
                } else {
                    inFence = true
                }
            } else if (!inFence && trimmed.isEmpty() && nl >= 0) {
                lastStable = nextStart
            }
            idx = nextStart
        }
        return lastStable
    }
}

@Composable
fun GardenMarkdownText(
    markdown: String,
    textColor: Color,
    isOnDarkBubble: Boolean = false,
    onCopyCode: ((String) -> Unit)? = null,
    onCopyText: ((text: String, notice: String) -> Unit)? = null,
    onSaveHtmlAsMiniApp: ((title: String, html: String) -> Unit)? = null,
    onSubmitForm: ((String) -> Unit)? = null,
    isStreaming: Boolean = false,
    modifier: Modifier = Modifier
) {
    val garden = LocalGardenColors.current
    val incrementalParser = if (isStreaming) remember { IncrementalMarkdownParser() } else null
    val blocks = remember(markdown, isStreaming) {
        if (isStreaming && incrementalParser != null) {
            incrementalParser.update(markdown, isStreaming = true)
        } else {
            GardenMarkdownParser.parseCached(markdown)
        }
    }
    val inlineCodeBg = if (isOnDarkBubble) garden.bamboo else garden.paperDeep
    val inlineCodeFg = if (isOnDarkBubble) garden.paperCard else garden.bambooDark
    val linkColor = if (isOnDarkBubble) garden.gold else garden.bamboo

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(9.dp)
    ) {
        blocks.forEach { block ->
            when (block) {
                is MarkdownBlock.Heading -> {
                    val annotated = remember(block.text, inlineCodeBg, inlineCodeFg, linkColor) {
                        GardenMarkdownParser.parseInline(block.text, inlineCodeBg, inlineCodeFg, linkColor)
                    }
                    Text(
                        text = annotated,
                        fontFamily = FontFamily.Serif,
                        fontWeight = FontWeight.Bold,
                        fontSize = when (block.level) {
                            1 -> 19.sp
                            2 -> 17.sp
                            3 -> 15.5.sp
                            else -> 14.5.sp
                        },
                        lineHeight = when (block.level) {
                            1 -> 27.sp
                            2 -> 24.sp
                            else -> 22.sp
                        },
                        color = textColor,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }

                is MarkdownBlock.Paragraph -> {
                    val annotated = remember(block.text, inlineCodeBg, inlineCodeFg, linkColor) {
                        GardenMarkdownParser.parseInline(block.text, inlineCodeBg, inlineCodeFg, linkColor)
                    }
                    Text(
                        text = annotated,
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontSize = 15.sp,
                            lineHeight = 24.sp
                        ),
                        color = textColor
                    )
                }

                is MarkdownBlock.HorizontalRule -> {
                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 4.dp),
                        color = garden.lineSoft,
                        thickness = 0.8.dp
                    )
                }

                is MarkdownBlock.Callout -> {
                    val (bg, accent, icon) = when (block.kind) {
                        "TIP" -> Triple(garden.bambooSoft.copy(alpha = 0.65f), garden.bambooDark, Icons.Default.Lightbulb)
                        "WARNING", "CAUTION" -> Triple(garden.cinnabarSoft.copy(alpha = 0.65f), garden.cinnabar, Icons.Default.Warning)
                        "IMPORTANT" -> Triple(garden.goldSoft.copy(alpha = 0.7f), garden.ink, Icons.Default.AutoAwesome)
                        else -> Triple(garden.paperDeep.copy(alpha = 0.65f), garden.ink, Icons.Default.Info)
                    }
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = bg,
                        border = BorderStroke(0.75.dp, accent.copy(alpha = 0.35f))
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(icon, contentDescription = null, modifier = Modifier.size(14.dp), tint = accent)
                                Text(
                                    text = block.title,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = accent
                                )
                            }
                            if (block.body.isNotBlank()) {
                                val annotatedBody = remember(block.body, inlineCodeBg, inlineCodeFg, linkColor) {
                                    GardenMarkdownParser.parseInline(block.body, inlineCodeBg, inlineCodeFg, linkColor)
                                }
                                Text(
                                    text = annotatedBody,
                                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 14.sp, lineHeight = 21.sp),
                                    color = garden.ink
                                )
                            }
                        }
                    }
                }

                is MarkdownBlock.Quote -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Min)
                            .padding(vertical = 2.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .width(3.dp)
                                .fillMaxHeight()
                                .background(
                                    (if (isOnDarkBubble) garden.gold else garden.bamboo).copy(alpha = 0.7f),
                                    RoundedCornerShape(999.dp)
                                )
                        )
                        Spacer(Modifier.width(10.dp))
                        val annotatedQuote = remember(block.text, inlineCodeBg, inlineCodeFg, linkColor) {
                            GardenMarkdownParser.parseInline(block.text, inlineCodeBg, inlineCodeFg, linkColor)
                        }
                        Text(
                            text = annotatedQuote,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontSize = 14.sp,
                                lineHeight = 22.sp
                            ),
                            color = textColor.copy(alpha = 0.82f)
                        )
                    }
                }

                is MarkdownBlock.TaskItem -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 2.dp),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        Icon(
                            imageVector = if (block.checked) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank,
                            contentDescription = null,
                            modifier = Modifier.padding(top = 3.dp).size(16.dp),
                            tint = if (block.checked) garden.bamboo else garden.muted
                        )
                        val annotatedTask = remember(block.text, inlineCodeBg, inlineCodeFg, linkColor) {
                            GardenMarkdownParser.parseInline(block.text, inlineCodeBg, inlineCodeFg, linkColor)
                        }
                        Text(
                            text = annotatedTask,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontSize = 15.sp,
                                lineHeight = 24.sp,
                                textDecoration = if (block.checked) TextDecoration.LineThrough else TextDecoration.None
                            ),
                            color = if (block.checked) textColor.copy(alpha = 0.6f) else textColor,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                is MarkdownBlock.BulletItem -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 4.dp)
                    ) {
                        Text(
                            text = if (block.bullet in listOf("-", "*", "•")) "•" else block.bullet,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontSize = 15.sp,
                                lineHeight = 24.sp
                            ),
                            fontWeight = FontWeight.SemiBold,
                            color = if (isOnDarkBubble) garden.gold else garden.bamboo
                        )
                        Spacer(Modifier.width(8.dp))
                        val annotatedBullet = remember(block.text, inlineCodeBg, inlineCodeFg, linkColor) {
                            GardenMarkdownParser.parseInline(block.text, inlineCodeBg, inlineCodeFg, linkColor)
                        }
                        Text(
                            text = annotatedBullet,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontSize = 15.sp,
                                lineHeight = 24.sp
                            ),
                            color = textColor,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                is MarkdownBlock.Table -> {
                    GardenMarkdownTableBlock(
                        table = block,
                        inlineCodeBg = inlineCodeBg,
                        inlineCodeFg = inlineCodeFg,
                        linkColor = linkColor,
                        onCopyText = onCopyText,
                        onCopyCode = onCopyCode
                    )
                }

                is MarkdownBlock.QiYiViewBlock -> {
                    if (!block.isClosed && isStreaming) {
                        StreamingViewPlaceholder("正在绘制数据图表 / 对比视图…")
                    } else {
                        val spec = remember(block.rawJson) { QiYiViewSpecParser.parse(block.rawJson) }
                        if (spec != null) {
                            QiYiRichViewCard(spec = spec, onCopyText = onCopyText)
                        } else {
                            // Graceful fallback if model emitted malformed JSON
                            Text(
                                text = block.rawJson,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp,
                                color = garden.muted
                            )
                        }
                    }
                }

                is MarkdownBlock.QiYiHtmlBlock -> {
                    if (!block.isClosed && isStreaming) {
                        StreamingViewPlaceholder("正在绘制自定义视觉卡片…")
                    } else if (block.html.isNotBlank()) {
                        QiYiHtmlInlineCard(
                            rawHtml = block.html,
                            onSaveAsMiniApp = onSaveHtmlAsMiniApp
                        )
                    }
                }

                is MarkdownBlock.QiYiFormBlock -> {
                    if (!block.isClosed && isStreaming) {
                        StreamingViewPlaceholder("正在生成交互选项…")
                    } else {
                        val spec = remember(block.rawJson) { QiYiRichWidgetsParser.parseForm(block.rawJson) }
                        if (spec != null) {
                            QiYiFormCard(spec = spec, onSubmitForm = onSubmitForm)
                        } else {
                            Text(text = block.rawJson, fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = garden.muted)
                        }
                    }
                }

                is MarkdownBlock.QiYiCardBlock -> {
                    if (!block.isClosed && isStreaming) {
                        StreamingViewPlaceholder("正在生成摘要卡片…")
                    } else {
                        val spec = remember(block.rawJson) { QiYiRichWidgetsParser.parseCard(block.rawJson) }
                        if (spec != null) {
                            QiYiSummaryCard(spec = spec)
                        } else {
                            Text(text = block.rawJson, fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = garden.muted)
                        }
                    }
                }

                is MarkdownBlock.QiYiStatusBlock -> {
                    if (!block.isClosed && isStreaming) {
                        StreamingViewPlaceholder("正在生成状态卡片…")
                    } else {
                        val spec = remember(block.rawJson) { QiYiRichWidgetsParser.parseStatus(block.rawJson) }
                        if (spec != null) {
                            QiYiStatusCard(spec = spec)
                        } else {
                            Text(text = block.rawJson, fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = garden.muted)
                        }
                    }
                }

                is MarkdownBlock.SvgDiagramBlock -> {
                    if (!block.isClosed && isStreaming) {
                        StreamingViewPlaceholder("正在绘制架构图…")
                    } else {
                        val safeSvg = remember(block.rawSvg) { QiYiRichWidgetsParser.sanitizeInlineSvg(block.rawSvg) }
                        if (safeSvg != null) {
                            val wrappedDoc = remember(safeSvg) { QiYiRichWidgetsParser.wrapSvgAsHtmlDocument(safeSvg) }
                            QiYiHtmlInlineCard(rawHtml = wrappedDoc, onSaveAsMiniApp = onSaveHtmlAsMiniApp)
                        } else {
                            Text(text = block.rawSvg, fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = garden.muted)
                        }
                    }
                }

                is MarkdownBlock.CodeBlock -> {
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = IosSquircleShape(16.dp),
                        color = if (isOnDarkBubble) garden.ink.copy(alpha = 0.35f) else garden.paperCard,
                        border = BorderStroke(0.75.dp, garden.lineSoft)
                    ) {
                        Column {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(if (isOnDarkBubble) garden.ink.copy(alpha = 0.25f) else garden.paperDeep.copy(alpha = 0.75f))
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = block.language.ifBlank { "code" },
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = if (isOnDarkBubble) garden.gold else garden.muted
                                )
                                if (onCopyCode != null) {
                                    Row(
                                        modifier = Modifier
                                            .clickable { onCopyCode(block.code) }
                                            .padding(horizontal = 6.dp, vertical = 2.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.ContentCopy,
                                            contentDescription = "复制代码",
                                            modifier = Modifier.size(13.dp),
                                            tint = if (isOnDarkBubble) garden.paperCard else garden.muted
                                        )
                                        Spacer(Modifier.width(4.dp))
                                        Text(
                                            text = "复制代码",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (isOnDarkBubble) garden.paperCard else garden.muted
                                        )
                                    }
                                }
                            }
                            Text(
                                text = block.code,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.5.sp,
                                lineHeight = 19.sp,
                                color = textColor,
                                modifier = Modifier
                                    .horizontalScroll(rememberScrollState())
                                    .padding(horizontal = 12.dp, vertical = 10.dp)
                            )
                        }
                    }
                }

                is MarkdownBlock.AttachmentPill -> {
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = if (isOnDarkBubble) garden.bamboo else garden.bambooSoft,
                        border = BorderStroke(0.6.dp, garden.gold.copy(alpha = 0.45f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.AttachFile,
                                contentDescription = null,
                                modifier = Modifier.size(13.dp),
                                tint = if (isOnDarkBubble) garden.gold else garden.bamboo
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = "附件：${block.name}",
                                style = MaterialTheme.typography.labelSmall,
                                color = textColor
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StreamingViewPlaceholder(label: String) {
    val garden = LocalGardenColors.current
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = garden.bambooSoft.copy(alpha = 0.55f),
        border = BorderStroke(0.75.dp, garden.bamboo.copy(alpha = 0.35f))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(15.dp), tint = garden.bamboo)
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                color = garden.bambooDark
            )
        }
    }
}

@Composable
private fun GardenMarkdownTableBlock(
    table: MarkdownBlock.Table,
    inlineCodeBg: Color,
    inlineCodeFg: Color,
    linkColor: Color,
    onCopyText: ((String, String) -> Unit)?,
    onCopyCode: ((String) -> Unit)?
) {
    val garden = LocalGardenColors.current
    val colCount = maxOf(table.headers.size, table.rows.maxOfOrNull { it.size } ?: 0)
    if (colCount == 0) return

    val colWidths = remember(table.headers, table.rows) {
        (0 until colCount).map { col ->
            val maxChars = maxOf(
                table.headers.getOrNull(col)?.length ?: 0,
                table.rows.maxOfOrNull { it.getOrNull(col)?.length ?: 0 } ?: 0
            )
            when {
                maxChars <= 5 -> 74.dp
                maxChars <= 10 -> 108.dp
                maxChars <= 18 -> 146.dp
                else -> 184.dp
            }
        }
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = IosSquircleShape(14.dp),
        color = garden.paperCard,
        border = BorderStroke(0.75.dp, garden.lineSoft)
    ) {
        Column {
            if (onCopyText != null || onCopyCode != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(garden.paperDeep.copy(alpha = 0.5f))
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "数据表格 · ${table.rows.size} 行",
                        style = MaterialTheme.typography.labelSmall,
                        color = garden.muted
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TableCopyChip("Markdown") {
                            val md = GardenMarkdownParser.formatTableAsMarkdown(table.headers, table.rows)
                            if (onCopyText != null) onCopyText(md, "已复制 Markdown 表格") else onCopyCode?.invoke(md)
                        }
                        TableCopyChip("CSV") {
                            val csv = GardenMarkdownParser.formatTableAsCsv(table.headers, table.rows)
                            if (onCopyText != null) onCopyText(csv, "已复制 CSV 表格") else onCopyCode?.invoke(csv)
                        }
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
            ) {
                if (table.headers.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .background(garden.paperDeep.copy(alpha = 0.8f))
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        for (c in 0 until colCount) {
                            val align = when (table.alignments.getOrElse(c) { TableAlign.LEFT }) {
                                TableAlign.CENTER -> TextAlign.Center
                                TableAlign.RIGHT -> TextAlign.End
                                TableAlign.LEFT -> TextAlign.Start
                            }
                            val headerText = table.headers.getOrElse(c) { "" }
                            val annotatedHeader = remember(headerText, inlineCodeBg, inlineCodeFg, linkColor) {
                                GardenMarkdownParser.parseInline(headerText, inlineCodeBg, inlineCodeFg, linkColor)
                            }
                            Text(
                                text = annotatedHeader,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                textAlign = align,
                                color = garden.ink,
                                modifier = Modifier
                                    .width(colWidths[c])
                                    .padding(horizontal = 6.dp)
                            )
                        }
                    }
                    HorizontalDivider(color = garden.lineSoft, thickness = 0.7.dp)
                }

                table.rows.forEachIndexed { rIdx, row ->
                    val bg = if (rIdx % 2 == 1) garden.paperDeep.copy(alpha = 0.3f) else Color.Transparent
                    Row(
                        modifier = Modifier
                            .background(bg)
                            .padding(horizontal = 8.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        for (c in 0 until colCount) {
                            val align = when (table.alignments.getOrElse(c) { TableAlign.LEFT }) {
                                TableAlign.CENTER -> TextAlign.Center
                                TableAlign.RIGHT -> TextAlign.End
                                TableAlign.LEFT -> TextAlign.Start
                            }
                            val cellText = row.getOrElse(c) { "" }
                            val annotatedCell = remember(cellText, inlineCodeBg, inlineCodeFg, linkColor) {
                                GardenMarkdownParser.parseInline(cellText, inlineCodeBg, inlineCodeFg, linkColor)
                            }
                            Text(
                                text = annotatedCell,
                                style = MaterialTheme.typography.bodySmall.copy(lineHeight = 19.sp),
                                fontWeight = if (c == 0) FontWeight.SemiBold else FontWeight.Normal,
                                textAlign = align,
                                color = garden.text,
                                modifier = Modifier
                                    .width(colWidths[c])
                                    .padding(horizontal = 6.dp)
                            )
                        }
                    }
                    if (rIdx < table.rows.lastIndex) {
                        HorizontalDivider(color = garden.lineSoft.copy(alpha = 0.5f), thickness = 0.5.dp)
                    }
                }
            }
        }
    }
}

@Composable
private fun TableCopyChip(label: String, onClick: () -> Unit) {
    val garden = LocalGardenColors.current
    Surface(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(999.dp),
        color = garden.paperCard,
        border = BorderStroke(0.6.dp, garden.lineSoft)
    ) {
        Text(
            text = "复制 $label",
            style = MaterialTheme.typography.labelSmall,
            color = garden.muted,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
        )
    }
}
