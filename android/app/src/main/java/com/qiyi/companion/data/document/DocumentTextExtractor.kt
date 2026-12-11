package com.qiyi.companion.data.document

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import com.qiyi.companion.data.media.AvatarImageHelper
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.StringReader
import java.nio.charset.Charset
import java.util.UUID
import java.util.zip.Inflater
import java.util.zip.ZipInputStream
import javax.xml.parsers.SAXParser
import javax.xml.parsers.SAXParserFactory
import kotlin.math.abs

sealed interface ChatAttachmentResult {
    data class TextDocument(
        val displayName: String,
        val content: String
    ) : ChatAttachmentResult

    data class ScannedPdfImages(
        val displayName: String,
        val totalPages: Int,
        val renderedPages: List<Triple<String, String, String>> // (name, dataUri, localPath)
    ) : ChatAttachmentResult
}

class ScannedPdfNeedsOcrException(
    val displayName: String,
    val pageCount: Int
) : IllegalStateException(
    "「$displayName」似乎是扫描/纯图片版 PDF（共 $pageCount 页，无可选中文字层）。"
)

/**
 * Native, zero-external-dependency parser for Word (.docx), PowerPoint (.pptx), Excel (.xlsx),
 * and PDF (.pdf) documents, converting them into clean structured Markdown for LLM consumption.
 * Also supports Android PdfRenderer image fallback for scanned image-only PDFs in chat.
 */
object DocumentTextExtractor {

    const val MAX_DOCUMENT_BYTES = 25L * 1024L * 1024L
    private const val MAX_ZIP_ENTRIES = 2000
    private const val MAX_ZIP_ENTRY_BYTES = 16 * 1024 * 1024
    private const val MAX_ZIP_TOTAL_BYTES = 48 * 1024 * 1024
    private const val MAX_SCANNED_PDF_PAGES = 4

    val SUPPORTED_OPEN_DOCUMENT_MIMES = arrayOf(
        "text/*",
        "application/pdf",
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "application/msword",
        "application/vnd.ms-powerpoint",
        "application/vnd.ms-excel",
        "application/json",
        "*/*"
    )

    private val OFFICE_PDF_EXTENSIONS = setOf("docx", "pptx", "xlsx", "pdf", "doc", "ppt", "xls")
    private val OLE2_MAGIC = byteArrayOf(
        0xD0.toByte(), 0xCF.toByte(), 0x11.toByte(), 0xE0.toByte(),
        0xA1.toByte(), 0xB1.toByte(), 0x1A.toByte(), 0xE1.toByte()
    )

    fun isOfficeOrPdfFile(fileName: String, mimeType: String?): Boolean {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        if (ext in OFFICE_PDF_EXTENSIONS) return true
        val mime = mimeType?.lowercase().orEmpty()
        return mime == "application/pdf" ||
            mime.contains("wordprocessingml") ||
            mime.contains("presentationml") ||
            mime.contains("spreadsheetml") ||
            mime == "application/msword" ||
            mime == "application/vnd.ms-powerpoint" ||
            mime == "application/vnd.ms-excel"
    }

    fun isLegacyBinaryOffice(fileName: String, bytes: ByteArray): Boolean {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        if (ext in setOf("doc", "ppt", "xls")) return true
        if (bytes.size >= OLE2_MAGIC.size) {
            var match = true
            for (i in OLE2_MAGIC.indices) {
                if (bytes[i] != OLE2_MAGIC[i]) {
                    match = false
                    break
                }
            }
            if (match) return true
        }
        return false
    }

    fun detectFormat(fileName: String, mimeType: String?, bytes: ByteArray): String {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        val mime = mimeType?.lowercase().orEmpty()
        return when {
            ext == "docx" || mime.contains("wordprocessingml") -> "docx"
            ext == "pptx" || mime.contains("presentationml") -> "pptx"
            ext == "xlsx" || mime.contains("spreadsheetml") -> "xlsx"
            ext == "pdf" || mime == "application/pdf" -> "pdf"
            isPdfBytes(bytes) -> "pdf"
            else -> ext
        }
    }

    fun extractFromBytes(
        fileName: String,
        mimeType: String?,
        bytes: ByteArray,
        maxChars: Int = 120_000
    ): String {
        require(bytes.size <= MAX_DOCUMENT_BYTES) {
            "文件「$fileName」超过 ${MAX_DOCUMENT_BYTES / (1024 * 1024)}MB 上限。"
        }
        if (isLegacyBinaryOffice(fileName, bytes)) {
            throw IllegalArgumentException(
                "「$fileName」为旧版 Office 97-2003 二进制格式（.doc/.xls/.ppt），请另存为 .docx / .xlsx / .pptx 或 PDF 后再读取。"
            )
        }
        val format = detectFormat(fileName, mimeType, bytes)
        val raw = when (format) {
            "docx" -> extractDocx(bytes)
            "pptx" -> extractPptx(bytes)
            "xlsx" -> extractXlsx(bytes, maxChars)
            "pdf" -> PdfStreamTextExtractor.extract(bytes, maxChars)
            else -> throw IllegalArgumentException("暂不支持直接解析「$fileName」格式。")
        }.trim()

        return if (raw.length > maxChars) {
            raw.take(maxChars) + "\n...（文档超出读取上限，已截断至前 $maxChars 字符）"
        } else {
            raw
        }
    }

    fun extractTextFromUri(
        context: Context,
        uri: Uri,
        maxChars: Int,
        fallbackName: String = "文档.txt"
    ): Pair<String, String> {
        val displayName = AvatarImageHelper.queryDisplayName(context, uri, fallbackName)
        val mimeType = context.contentResolver.getType(uri)
        if (!isOfficeOrPdfFile(displayName, mimeType)) {
            return AvatarImageHelper.readBoundedUtf8FromUri(context, uri, maxChars, fallbackName)
        }

        val bytes = readBoundedBytes(context, uri, displayName, MAX_DOCUMENT_BYTES)
        val extracted = extractFromBytes(displayName, mimeType, bytes, maxChars)
        if (detectFormat(displayName, mimeType, bytes) == "pdf" &&
            extracted.count { !it.isWhitespace() } < 10
        ) {
            val pageCount = countPdfPagesWithRenderer(context, uri)
            if (pageCount > 0) {
                throw ScannedPdfNeedsOcrException(displayName = displayName, pageCount = pageCount)
            }
            throw IllegalStateException("未能从 PDF「$displayName」中提取出文本内容。")
        }
        require(extracted.isNotBlank()) { "未能从「$displayName」中解析出有效文本内容。" }
        return displayName to extracted
    }

    fun extractForChatAttachment(
        context: Context,
        uri: Uri,
        maxChars: Int = 24_000
    ): ChatAttachmentResult {
        val displayName = AvatarImageHelper.queryDisplayName(context, uri, "附件.txt")
        val mimeType = context.contentResolver.getType(uri)
        if (!isOfficeOrPdfFile(displayName, mimeType)) {
            val (name, text) = AvatarImageHelper.readBoundedUtf8FromUri(context, uri, maxChars, displayName)
            return ChatAttachmentResult.TextDocument(name, text)
        }

        val bytes = readBoundedBytes(context, uri, displayName, MAX_DOCUMENT_BYTES)
        val format = detectFormat(displayName, mimeType, bytes)
        val extracted = extractFromBytes(displayName, mimeType, bytes, maxChars)
        if (format == "pdf" && extracted.count { !it.isWhitespace() } < 10) {
            val rendered = renderScannedPdfPages(context, uri, displayName, MAX_SCANNED_PDF_PAGES)
            if (rendered.second.isNotEmpty()) {
                return ChatAttachmentResult.ScannedPdfImages(
                    displayName = displayName,
                    totalPages = rendered.first,
                    renderedPages = rendered.second
                )
            }
            throw IllegalStateException("未能从 PDF「$displayName」提取文字或渲染页面。")
        }
        require(extracted.isNotBlank()) { "「$displayName」内容为空，未解析出有效文本。" }
        return ChatAttachmentResult.TextDocument(displayName, extracted)
    }

    fun readBoundedBytes(
        context: Context,
        uri: Uri,
        displayName: String,
        maxBytes: Long = MAX_DOCUMENT_BYTES
    ): ByteArray {
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (idx >= 0 && !cursor.isNull(idx)) {
                        val size = cursor.getLong(idx)
                        require(size <= maxBytes) {
                            "文件「$displayName」超过 ${maxBytes / (1024 * 1024)}MB 大小上限。"
                        }
                    }
                }
            }
        }.getOrElse { throw it }

        val out = ByteArrayOutputStream()
        context.contentResolver.openInputStream(uri)?.use { input ->
            val buf = ByteArray(16 * 1024)
            var total = 0L
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                total += n
                require(total <= maxBytes) {
                    "文件「$displayName」超过 ${maxBytes / (1024 * 1024)}MB 大小上限。"
                }
                out.write(buf, 0, n)
            }
        } ?: throw IllegalStateException("无法打开文件「$displayName」。")
        return out.toByteArray()
    }

    private fun countPdfPagesWithRenderer(context: Context, uri: Uri): Int {
        return runCatching {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                PdfRenderer(pfd).use { renderer -> renderer.pageCount }
            } ?: 0
        }.getOrDefault(0)
    }

    private inline fun forEachRenderedPdfPage(
        context: Context,
        uri: Uri,
        maxPages: Int,
        jpegQuality: Int,
        onPage: (pageIndex: Int, jpgBytes: ByteArray) -> Unit
    ): Int {
        var totalPages = 0
        context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
            PdfRenderer(pfd).use { renderer ->
                totalPages = renderer.pageCount
                val limit = minOf(totalPages, maxPages)
                for (i in 0 until limit) {
                    renderer.openPage(i).use { page ->
                        val maxSide = 1280f
                        val scale = minOf(2f, maxSide / maxOf(page.width, page.height).coerceAtLeast(1))
                        val w = (page.width * scale).toInt().coerceAtLeast(1)
                        val h = (page.height * scale).toInt().coerceAtLeast(1)
                        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        try {
                            Canvas(bmp).drawColor(android.graphics.Color.WHITE)
                            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            val jpgOut = ByteArrayOutputStream()
                            bmp.compress(Bitmap.CompressFormat.JPEG, jpegQuality, jpgOut)
                            onPage(i, jpgOut.toByteArray())
                        } finally {
                            bmp.recycle()
                        }
                    }
                }
            }
        }
        return totalPages
    }

    private fun renderScannedPdfPages(
        context: Context,
        uri: Uri,
        displayName: String,
        maxPages: Int
    ): Pair<Int, List<Triple<String, String, String>>> {
        val pages = mutableListOf<Triple<String, String, String>>()
        val imgDir = File(context.filesDir, "chat_images").apply { mkdirs() }
        val totalPages = forEachRenderedPdfPage(context, uri, maxPages, jpegQuality = 84) { i, jpgBytes ->
            val destFile = File(imgDir, "pdf_${UUID.randomUUID()}.jpg")
            destFile.writeBytes(jpgBytes)
            val b64 = Base64.encodeToString(jpgBytes, Base64.NO_WRAP)
            pages.add(
                Triple(
                    "${displayName}_第${i + 1}页.jpg",
                    "data:image/jpeg;base64,$b64",
                    destFile.absolutePath
                )
            )
        }
        return totalPages to pages
    }

    /**
     * Renders up to [maxPages] pages of a scanned PDF directly into JPEG data URIs in memory
     * for vision-model OCR ingestion into the knowledge base (does not write temp files to disk).
     */
    fun renderPdfPagesForOcr(
        context: Context,
        uri: Uri,
        maxPages: Int = 12
    ): List<Pair<Int, String>> {
        val outPages = mutableListOf<Pair<Int, String>>()
        forEachRenderedPdfPage(context, uri, maxPages.coerceIn(1, 20), jpegQuality = 82) { i, jpgBytes ->
            val b64 = Base64.encodeToString(jpgBytes, Base64.NO_WRAP)
            outPages.add((i + 1) to "data:image/jpeg;base64,$b64")
        }
        return outPages
    }

    // -------------------------------------------------------------------------
    // OOXML (Word .docx / PowerPoint .pptx / Excel .xlsx)
    // -------------------------------------------------------------------------

    private fun readZipEntriesBounded(bytes: ByteArray, filter: (String) -> Boolean): Map<String, ByteArray> {
        val entries = LinkedHashMap<String, ByteArray>()
        var count = 0
        var totalBytes = 0
        ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                count++
                require(count <= MAX_ZIP_ENTRIES) { "压缩文档条目数过多，已中止解析。" }
                val name = entry.name.trimStart('/')
                if (!entry.isDirectory && filter(name)) {
                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(8192)
                    while (true) {
                        val n = zis.read(buf)
                        if (n <= 0) break
                        require(out.size() + n <= MAX_ZIP_ENTRY_BYTES) { "文档内部条目「$name」过大。" }
                        totalBytes += n
                        require(totalBytes <= MAX_ZIP_TOTAL_BYTES) { "文档解压总大小超出安全限制。" }
                        out.write(buf, 0, n)
                    }
                    entries[name] = out.toByteArray()
                }
                zis.closeEntry()
            }
        }
        return entries
    }

    private fun newSafeSaxParser(): SAXParser {
        val factory = SAXParserFactory.newInstance().apply {
            isNamespaceAware = true
        }
        runCatching { factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        runCatching { factory.setFeature("http://xml.org/sax/features/external-general-entities", false) }
        runCatching { factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
        runCatching { factory.setFeature("http://javax.xml.XMLConstants/feature/secure-processing", true) }
        return factory.newSAXParser()
    }

    private fun parseXml(bytes: ByteArray, handler: DefaultHandler) {
        val reader = newSafeSaxParser().xmlReader
        reader.entityResolver = org.xml.sax.EntityResolver { _, _ -> InputSource(StringReader("")) }
        reader.contentHandler = handler
        reader.parse(InputSource(ByteArrayInputStream(bytes)))
    }

    private fun Attributes.attrLocal(localName: String): String? {
        for (i in 0 until length) {
            val ln = getLocalName(i)
            val qn = getQName(i)
            if (ln == localName || qn == localName || qn.endsWith(":$localName")) {
                return getValue(i)
            }
        }
        return null
    }

    private fun extractDocx(bytes: ByteArray): String {
        val entries = readZipEntriesBounded(bytes) { name ->
            name == "word/document.xml" || name == "word/footnotes.xml" || name == "word/endnotes.xml"
        }
        val docBytes = entries["word/document.xml"]
            ?: throw IllegalArgumentException("无法识别的 Word (.docx) 文件：缺少 word/document.xml。")

        val sb = StringBuilder()
        parseXml(docBytes, DocxXmlHandler(sb))

        entries["word/footnotes.xml"]?.let { fnBytes ->
            val fnSb = StringBuilder()
            parseXml(fnBytes, DocxXmlHandler(fnSb))
            val fnText = fnSb.toString().trim()
            if (fnText.isNotEmpty()) {
                sb.append("\n\n---\n### 脚注\n").append(fnText)
            }
        }
        return sb.toString().trim()
    }

    private class DocxXmlHandler(private val out: StringBuilder) : DefaultHandler() {
        private var inTable = false
        private var tableRows = mutableListOf<List<String>>()
        private var currentRow: MutableList<String>? = null
        private var currentCell: StringBuilder? = null
        private var inParagraph = false
        private val paraText = StringBuilder()
        private var paraStyle = ""
        private var isListItem = false
        private var inTextRun = false

        override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes) {
            val tag = localName?.ifEmpty { null } ?: qName?.substringAfterLast(':') ?: return
            when (tag) {
                "tbl" -> {
                    inTable = true
                    tableRows = mutableListOf()
                }
                "tr" -> if (inTable) currentRow = mutableListOf()
                "tc" -> if (inTable) currentCell = StringBuilder()
                "p" -> {
                    inParagraph = true
                    paraText.setLength(0)
                    paraStyle = ""
                    isListItem = false
                }
                "pStyle" -> if (inParagraph) {
                    paraStyle = attributes.attrLocal("val").orEmpty()
                }
                "numPr" -> if (inParagraph) isListItem = true
                "t", "delText", "instrText" -> {
                    if (tag == "t") inTextRun = true
                }
                "tab" -> appendInline("\t")
                "br", "cr" -> appendInline(if (currentCell != null) " " else "\n")
            }
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            if (inTextRun) {
                appendInline(String(ch, start, length))
            }
        }

        override fun endElement(uri: String?, localName: String?, qName: String?) {
            val tag = localName?.ifEmpty { null } ?: qName?.substringAfterLast(':') ?: return
            when (tag) {
                "t" -> inTextRun = false
                "p" -> {
                    val line = paraText.toString().trim()
                    if (currentCell != null) {
                        if (line.isNotEmpty()) {
                            if (currentCell!!.isNotEmpty()) currentCell!!.append(" ")
                            currentCell!!.append(line.replace("|", "\\|").replace("\n", " "))
                        }
                    } else if (line.isNotEmpty()) {
                        val prefix = headingOrListPrefix(paraStyle, isListItem)
                        if (out.isNotEmpty()) out.append("\n\n")
                        out.append(prefix).append(line)
                    }
                    inParagraph = false
                }
                "tc" -> {
                    currentCell?.let { cell ->
                        currentRow?.add(cell.toString().trim())
                    }
                    currentCell = null
                }
                "tr" -> {
                    currentRow?.let { row ->
                        if (row.any { it.isNotEmpty() }) tableRows.add(row)
                    }
                    currentRow = null
                }
                "tbl" -> {
                    if (tableRows.isNotEmpty()) {
                        if (out.isNotEmpty()) out.append("\n\n")
                        appendMarkdownTable(out, tableRows)
                    }
                    inTable = false
                }
            }
        }

        private fun appendInline(text: String) {
            if (currentCell != null && inParagraph) {
                paraText.append(text)
            } else if (inParagraph) {
                paraText.append(text)
            }
        }

        private fun headingOrListPrefix(style: String, listItem: Boolean): String {
            val s = style.trim().lowercase()
            return when {
                s == "title" -> "# "
                s.contains("heading1") || s == "1" || s.endsWith(" 1") -> "# "
                s.contains("heading2") || s == "2" || s.endsWith(" 2") -> "## "
                s.contains("heading3") || s == "3" || s.endsWith(" 3") -> "### "
                s.contains("heading4") -> "#### "
                listItem -> "- "
                else -> ""
            }
        }
    }

    private fun extractPptx(bytes: ByteArray): String {
        val slideRegex = Regex("""^ppt/slides/slide(\d+)\.xml$""")
        val notesRegex = Regex("""^ppt/notesSlides/notesSlide(\d+)\.xml$""")
        val entries = readZipEntriesBounded(bytes) { name ->
            slideRegex.matches(name) || notesRegex.matches(name)
        }
        val slides = entries.keys
            .mapNotNull { name -> slideRegex.matchEntire(name)?.let { it.groupValues[1].toInt() to name } }
            .sortedBy { it.first }
        require(slides.isNotEmpty()) { "无法识别的 PowerPoint (.pptx) 文件：未找到幻灯片内容。" }

        val out = StringBuilder()
        for ((num, path) in slides) {
            val slideBuf = StringBuilder()
            parseXml(entries[path]!!, PptxXmlHandler(slideBuf))
            val notesPath = "ppt/notesSlides/notesSlide$num.xml"
            val notesText = entries[notesPath]?.let { nb ->
                val nBuf = StringBuilder()
                parseXml(nb, PptxXmlHandler(nBuf))
                nBuf.toString().lines().filter { line ->
                    val t = line.trim()
                    t.isNotEmpty() && t != num.toString()
                }.joinToString(" ").trim()
            }.orEmpty()

            val body = slideBuf.toString().trim()
            if (body.isNotEmpty() || notesText.isNotEmpty()) {
                if (out.isNotEmpty()) out.append("\n\n")
                out.append("## 第 ").append(num).append(" 页\n")
                if (body.isNotEmpty()) out.append(body)
                if (notesText.isNotEmpty()) {
                    if (body.isNotEmpty()) out.append('\n')
                    out.append("> 演讲者备注：").append(notesText)
                }
            }
        }
        return out.toString().trim()
    }

    private class PptxXmlHandler(private val out: StringBuilder) : DefaultHandler() {
        private var inTable = false
        private var tableRows = mutableListOf<List<String>>()
        private var currentRow: MutableList<String>? = null
        private var currentCell: StringBuilder? = null
        private var inParagraph = false
        private val paraBuf = StringBuilder()
        private var isBullet = false
        private var inText = false

        override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes) {
            val tag = localName?.ifEmpty { null } ?: qName?.substringAfterLast(':') ?: return
            when (tag) {
                "tbl" -> {
                    inTable = true
                    tableRows = mutableListOf()
                }
                "tr" -> if (inTable) currentRow = mutableListOf()
                "tc" -> if (inTable) currentCell = StringBuilder()
                "p" -> {
                    inParagraph = true
                    paraBuf.setLength(0)
                    isBullet = false
                }
                "buChar", "buAutoNum" -> if (inParagraph) isBullet = true
                "t" -> if (inParagraph) inText = true
                "br" -> if (inParagraph) paraBuf.append(' ')
            }
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            if (inText) paraBuf.append(ch, start, length)
        }

        override fun endElement(uri: String?, localName: String?, qName: String?) {
            val tag = localName?.ifEmpty { null } ?: qName?.substringAfterLast(':') ?: return
            when (tag) {
                "t" -> inText = false
                "p" -> {
                    val line = paraBuf.toString().trim()
                    if (currentCell != null) {
                        if (line.isNotEmpty()) {
                            if (currentCell!!.isNotEmpty()) currentCell!!.append(" ")
                            currentCell!!.append(line.replace("|", "\\|"))
                        }
                    } else if (line.isNotEmpty()) {
                        if (out.isNotEmpty()) out.append('\n')
                        if (isBullet) out.append("- ")
                        out.append(line)
                    }
                    inParagraph = false
                }
                "tc" -> {
                    currentCell?.let { currentRow?.add(it.toString().trim()) }
                    currentCell = null
                }
                "tr" -> {
                    currentRow?.let { r -> if (r.any { it.isNotEmpty() }) tableRows.add(r) }
                    currentRow = null
                }
                "tbl" -> {
                    if (tableRows.isNotEmpty()) {
                        if (out.isNotEmpty()) out.append("\n\n")
                        appendMarkdownTable(out, tableRows)
                    }
                    inTable = false
                }
            }
        }
    }

    private fun extractXlsx(bytes: ByteArray, maxChars: Int): String {
        val entries = readZipEntriesBounded(bytes) { name ->
            name == "xl/sharedStrings.xml" ||
                name == "xl/workbook.xml" ||
                name == "xl/_rels/workbook.xml.rels" ||
                name.startsWith("xl/worksheets/")
        }

        // 1. Parse sharedStrings
        val sharedStrings = mutableListOf<String>()
        entries["xl/sharedStrings.xml"]?.let { ssBytes ->
            parseXml(ssBytes, object : DefaultHandler() {
                private var inSi = false
                private var inT = false
                private val sb = StringBuilder()

                override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes) {
                    val tag = localName?.ifEmpty { null } ?: qName?.substringAfterLast(':') ?: return
                    when (tag) {
                        "si" -> {
                            inSi = true
                            sb.setLength(0)
                        }
                        "t" -> if (inSi) inT = true
                    }
                }

                override fun characters(ch: CharArray, start: Int, length: Int) {
                    if (inT) sb.append(ch, start, length)
                }

                override fun endElement(uri: String?, localName: String?, qName: String?) {
                    val tag = localName?.ifEmpty { null } ?: qName?.substringAfterLast(':') ?: return
                    when (tag) {
                        "t" -> inT = false
                        "si" -> {
                            sharedStrings.add(sb.toString())
                            inSi = false
                        }
                    }
                }
            })
        }

        // 2. Map sheet rIds -> file paths
        val relMap = mutableMapOf<String, String>()
        entries["xl/_rels/workbook.xml.rels"]?.let { relBytes ->
            parseXml(relBytes, object : DefaultHandler() {
                override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes) {
                    val tag = localName?.ifEmpty { null } ?: qName?.substringAfterLast(':') ?: return
                    if (tag == "Relationship") {
                        val id = attributes.attrLocal("Id") ?: return
                        val target = attributes.attrLocal("Target") ?: return
                        val normalized = target.trimStart('/').let {
                            if (it.startsWith("xl/")) it else "xl/$it"
                        }
                        relMap[id] = normalized
                    }
                }
            })
        }

        val orderedSheets = mutableListOf<Pair<String, String>>() // (sheetName, zipPath)
        entries["xl/workbook.xml"]?.let { wbBytes ->
            parseXml(wbBytes, object : DefaultHandler() {
                override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes) {
                    val tag = localName?.ifEmpty { null } ?: qName?.substringAfterLast(':') ?: return
                    if (tag == "sheet") {
                        val name = attributes.attrLocal("name").orEmpty().ifBlank { "Sheet" }
                        val rid = attributes.attrLocal("id")
                        val path = rid?.let { relMap[it] } ?: "xl/worksheets/sheet${orderedSheets.size + 1}.xml"
                        orderedSheets.add(name to path)
                    }
                }
            })
        }
        if (orderedSheets.isEmpty()) {
            entries.keys.filter { it.startsWith("xl/worksheets/sheet") && it.endsWith(".xml") }
                .sorted()
                .forEachIndexed { idx, p -> orderedSheets.add("Sheet${idx + 1}" to p) }
        }

        val out = StringBuilder()
        for ((sheetName, path) in orderedSheets) {
            if (out.length >= maxChars) break
            val sheetBytes = entries[path] ?: continue
            val rows = mutableListOf<List<String>>()
            var truncatedRows = 0

            parseXml(sheetBytes, object : DefaultHandler() {
                private var currentRowCells = mutableMapOf<Int, String>()
                private var currentColIdx = 0
                private var cellType = ""
                private var inValue = false
                private var inInlineStr = false
                private val valBuf = StringBuilder()

                override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes) {
                    val tag = localName?.ifEmpty { null } ?: qName?.substringAfterLast(':') ?: return
                    when (tag) {
                        "row" -> {
                            currentRowCells = mutableMapOf()
                            currentColIdx = 0
                        }
                        "c" -> {
                            val ref = attributes.attrLocal("r").orEmpty()
                            currentColIdx = if (ref.isNotEmpty()) columnIndexFromRef(ref) else currentColIdx + 1
                            cellType = attributes.attrLocal("t").orEmpty()
                            valBuf.setLength(0)
                        }
                        "v" -> inValue = true
                        "is" -> inInlineStr = true
                        "t" -> if (inInlineStr) inValue = true
                    }
                }

                override fun characters(ch: CharArray, start: Int, length: Int) {
                    if (inValue) valBuf.append(ch, start, length)
                }

                override fun endElement(uri: String?, localName: String?, qName: String?) {
                    val tag = localName?.ifEmpty { null } ?: qName?.substringAfterLast(':') ?: return
                    when (tag) {
                        "v" -> inValue = false
                        "t" -> if (inInlineStr) inValue = false
                        "is" -> inInlineStr = false
                        "c" -> {
                            val rawVal = valBuf.toString().trim()
                            val textVal = when (cellType) {
                                "s" -> rawVal.toIntOrNull()?.let { sharedStrings.getOrNull(it) }.orEmpty()
                                "b" -> if (rawVal == "1") "TRUE" else "FALSE"
                                else -> rawVal
                            }.replace("\n", " ").replace("|", "\\|")
                            if (textVal.isNotEmpty()) {
                                currentRowCells[currentColIdx] = textVal
                            }
                        }
                        "row" -> {
                            if (currentRowCells.isNotEmpty()) {
                                if (rows.size < 400) {
                                    val maxCol = (currentRowCells.keys.maxOrNull() ?: 0).coerceAtMost(40)
                                    val rowList = (0..maxCol).map { currentRowCells[it].orEmpty() }
                                    rows.add(rowList)
                                } else {
                                    truncatedRows++
                                }
                            }
                        }
                    }
                }
            })

            if (rows.isNotEmpty()) {
                if (out.isNotEmpty()) out.append("\n\n")
                out.append("## 工作表：").append(sheetName).append("\n")
                appendMarkdownTable(out, rows)
                if (truncatedRows > 0) {
                    out.append("\n...（该工作表其余 ").append(truncatedRows).append(" 行已省略）")
                }
            }
        }
        return out.toString().trim()
    }

    private fun columnIndexFromRef(ref: String): Int {
        var idx = 0
        for (ch in ref) {
            if (ch in 'A'..'Z') {
                idx = idx * 26 + (ch - 'A' + 1)
            } else if (ch in 'a'..'z') {
                idx = idx * 26 + (ch - 'a' + 1)
            } else {
                break
            }
        }
        return (idx - 1).coerceAtLeast(0)
    }

    private fun appendMarkdownTable(out: StringBuilder, rows: List<List<String>>) {
        val colCount = rows.maxOfOrNull { it.size }?.coerceAtLeast(1) ?: return
        val normalized = rows.map { r ->
            if (r.size == colCount) r else r + List((colCount - r.size).coerceAtLeast(0)) { "" }
        }
        val header = normalized.first()
        out.append("| ").append(header.joinToString(" | ")).append(" |\n")
        out.append("| ").append(List(colCount) { "---" }.joinToString(" | ")).append(" |")
        for (row in normalized.drop(1)) {
            out.append("\n| ").append(row.joinToString(" | ")).append(" |")
        }
    }

    private fun isPdfBytes(bytes: ByteArray): Boolean {
        val header = String(bytes, 0, minOf(bytes.size, 1024), Charsets.ISO_8859_1)
        return header.contains("%PDF-")
    }
}

/**
 * Pure-Kotlin PDF stream text extractor:
 * - Parses indirect objects and decompresses PDF 1.5+ /ObjStm object streams.
 * - Decompresses /FlateDecode streams (zlib + raw deflate + PNG row predictors).
 * - Parses /ToUnicode CMap tables (beginbfchar / beginbfrange) for CJK & Unicode fonts.
 * - Traverses /Pages -> /Kids tree in reading order and extracts Tj/TJ/'/" text operators.
 */
object PdfStreamTextExtractor {

    private data class PdfObj(
        val id: Int,
        val headerText: String,
        val streamBytes: ByteArray?
    )

    private class CMapTable {
        val singleByte = HashMap<Int, String>()
        val twoByte = HashMap<Int, String>()
        var usesTwoByteCodes: Boolean = false
    }

    private val WINDOWS_1252: Charset = Charset.forName("windows-1252")
    private val STREAM_END_KEYWORDS = listOf("stream", "endobj")
    private val OBJ_REGEX = Regex("""(\d+)\s+(\d+)\s+obj\b""")
    private val DIRECT_LENGTH_REGEX = Regex("""/Length\s+(\d+)(?!\s+\d+\s+R)""")
    private val TYPE_OBJSTM_REGEX = Regex("""/Type\s*/ObjStm\b""")
    private val OBJSTM_N_REGEX = Regex("""/N\s+(\d+)""")
    private val OBJSTM_FIRST_REGEX = Regex("""/First\s+(\d+)""")
    private val WHITESPACE_SPLIT_REGEX = Regex("""\s+""")
    private val TYPE_CATALOG_REGEX = Regex("""/Type\s*/Catalog\b""")
    private val PAGES_REF_REGEX = Regex("""/Pages\s+(\d+)\s+\d+\s+R""")
    private val RESOURCES_INLINE_OR_REF_REGEX = Regex("""/Resources\s*(<<[\s\S]*?>>|\d+\s+\d+\s+R)""")
    private val KIDS_ARRAY_REGEX = Regex("""/Kids\s*\[([^\]]*)\]""")
    private val INDIRECT_REF_REGEX = Regex("""(\d+)\s+\d+\s+R""")
    private val TYPE_PAGE_REGEX = Regex("""/Type\s*/Page\b""")
    private val TYPE_PAGE_ONLY_REGEX = Regex("""/Type\s*/Page\b(?!s)""")
    private val CONTENTS_ARRAY_REGEX = Regex("""/Contents\s*\[([^\]]*)\]""")
    private val CONTENTS_SINGLE_REGEX = Regex("""/Contents\s+(\d+)\s+\d+\s+R""")
    private val FONT_REF_ENTRY_REGEX = Regex("""/([A-Za-z0-9_+.-]+)\s+(\d+)\s+\d+\s+R""")
    private val TO_UNICODE_REF_REGEX = Regex("""/ToUnicode\s+(\d+)\s+\d+\s+R""")
    private val RESOURCES_REF_REGEX = Regex("""/Resources\s+(\d+)\s+\d+\s+R""")
    private val FONT_DICT_REF_REGEX = Regex("""/Font\s+(\d+)\s+\d+\s+R""")
    private val FONT_DICT_INLINE_REGEX = Regex("""/Font\s*<<""")
    private val PREDICTOR_REGEX = Regex("""/Predictor\s+(\d+)""")
    private val COLUMNS_REGEX = Regex("""/Columns\s+(\d+)""")
    private val BF_CHAR_REGEX = Regex("""beginbfchar\s*([\s\S]*?)\s*endbfchar""")
    private val HEX_PAIR_REGEX = Regex("""<([0-9A-Fa-f]+)>\s*<([0-9A-Fa-f]+)>""")
    private val BF_RANGE_REGEX = Regex("""beginbfrange\s*([\s\S]*?)\s*endbfrange""")
    private val ARR_RANGE_REGEX = Regex("""<([0-9A-Fa-f]+)>\s*<([0-9A-Fa-f]+)>\s*\[([^\]]*)\]""")
    private val HEX_TOKEN_REGEX = Regex("""<([0-9A-Fa-f]+)>""")
    private val SEQ_RANGE_REGEX = Regex("""<([0-9A-Fa-f]+)>\s*<([0-9A-Fa-f]+)>\s*<([0-9A-Fa-f]+)>""")
    private val MULTI_NEWLINE_REGEX = Regex("""\n{3,}""")

    fun extract(bytes: ByteArray, maxChars: Int = 120_000): String {
        val latin = String(bytes, Charsets.ISO_8859_1)
        val pdfIdx = latin.indexOf("%PDF-")
        require(pdfIdx in 0..1024) { "无效的 PDF 文件头。" }

        val objects = parseIndirectObjects(bytes, latin)
        unpackObjectStreams(objects)

        val pageRefs = resolvePageOrder(objects)
        val cmaps = HashMap<Int, CMapTable>()
        val sb = StringBuilder()

        pageRefs.forEachIndexed { idx, pageObj ->
            if (sb.length >= maxChars) return@forEachIndexed
            val fontCmaps = resolvePageFonts(pageObj, objects, cmaps)
            val contentIds = extractContentStreamRefs(pageObj.headerText)
            if (contentIds.isEmpty()) return@forEachIndexed

            val combined = ByteArrayOutputStream()
            for (cid in contentIds) {
                val cObj = objects[cid] ?: continue
                val raw = cObj.streamBytes ?: continue
                val decoded = decodeStream(raw, cObj.headerText)
                combined.write(decoded)
                combined.write('\n'.code)
            }
            val pageText = parseContentStreamText(combined.toByteArray(), fontCmaps).trim()
            if (pageText.isNotEmpty()) {
                if (sb.isNotEmpty()) sb.append("\n\n")
                sb.append("## 第 ").append(idx + 1).append(" 页\n").append(pageText)
            }
        }

        // Fallback if page tree references failed: scan unattached content streams directly
        if (sb.isEmpty() && pageRefs.isEmpty()) {
            val fallbackCmap = HashMap<String, CMapTable>()
            objects.values.forEach { obj ->
                if (obj.headerText.contains("beginbfchar") || obj.headerText.contains("beginbfrange")) return@forEach
                val raw = obj.streamBytes ?: return@forEach
                val dec = runCatching { decodeStream(raw, obj.headerText) }.getOrNull() ?: return@forEach
                val decStr = String(dec, Charsets.ISO_8859_1)
                if (decStr.contains("BT") && (decStr.contains("Tj") || decStr.contains("TJ"))) {
                    val txt = parseContentStreamText(dec, fallbackCmap).trim()
                    if (txt.isNotEmpty()) {
                        if (sb.isNotEmpty()) sb.append("\n\n")
                        sb.append(txt)
                    }
                }
            }
        }

        if (sb.isEmpty() && latin.contains("/Encrypt")) {
            throw IllegalStateException("该 PDF 受密码加密保护，请先解除密码后再读取。")
        }
        return sb.toString().trim()
    }

    private fun parseIndirectObjects(bytes: ByteArray, latin: String): MutableMap<Int, PdfObj> {
        val objects = LinkedHashMap<Int, PdfObj>()
        var pos = 0

        while (pos < latin.length) {
            val match = OBJ_REGEX.find(latin, pos) ?: break
            val objId = match.groupValues[1].toIntOrNull()
            if (objId == null) {
                pos = match.range.last + 1
                continue
            }
            var cursor = match.range.last + 1

            // Scan header dictionary and check whether a `stream` precedes `endobj`
            val streamWord = findNextKeywordOutsideLiterals(latin, cursor, STREAM_END_KEYWORDS)
            if (streamWord == null) {
                pos = cursor
                continue
            }
            if (streamWord.first == "endobj") {
                val header = latin.substring(cursor, streamWord.second).trim()
                objects[objId] = PdfObj(objId, header, null)
                pos = streamWord.second + 6
                continue
            }

            // Stream object!
            val header = latin.substring(cursor, streamWord.second).trim()
            var streamStart = streamWord.second + 6
            if (streamStart < latin.length && latin[streamStart] == '\r') streamStart++
            if (streamStart < latin.length && latin[streamStart] == '\n') streamStart++

            val directLen = DIRECT_LENGTH_REGEX.find(header)?.groupValues?.get(1)?.toIntOrNull()
            val endStreamIdx = if (directLen != null && directLen >= 0 && streamStart + directLen <= bytes.size) {
                val probe = latin.indexOf("endstream", streamStart + directLen)
                if (probe >= 0 && probe - (streamStart + directLen) <= 16) probe
                else latin.indexOf("endstream", streamStart)
            } else {
                latin.indexOf("endstream", streamStart)
            }

            if (endStreamIdx < 0) {
                pos = streamStart
                continue
            }
            var streamEnd = endStreamIdx
            while (streamEnd > streamStart && (bytes[streamEnd - 1] == '\n'.code.toByte() || bytes[streamEnd - 1] == '\r'.code.toByte())) {
                streamEnd--
            }
            val streamSlice = bytes.copyOfRange(streamStart, streamEnd.coerceAtLeast(streamStart))
            objects[objId] = PdfObj(objId, header, streamSlice)
            val endObjIdx = latin.indexOf("endobj", endStreamIdx + 9)
            pos = if (endObjIdx >= 0) endObjIdx + 6 else endStreamIdx + 9
        }
        return objects
    }

    private fun findNextKeywordOutsideLiterals(text: String, start: Int, keywords: List<String>): Pair<String, Int>? {
        var i = start
        var parenDepth = 0
        while (i < text.length) {
            val c = text[i]
            if (c == '\\' && parenDepth > 0) {
                i += 2
                continue
            }
            if (c == '(') {
                parenDepth++
                i++
                continue
            }
            if (c == ')' && parenDepth > 0) {
                parenDepth--
                i++
                continue
            }
            if (parenDepth == 0) {
                for (kw in keywords) {
                    if (text.regionMatches(i, kw, 0, kw.length)) {
                        val beforeOk = i == 0 || text[i - 1].isWhitespace() || text[i - 1] in ">]/%"
                        val afterIdx = i + kw.length
                        val afterOk = afterIdx >= text.length || text[afterIdx].isWhitespace() || text[afterIdx] in "</[%"
                        if (beforeOk && afterOk) return kw to i
                    }
                }
            }
            i++
        }
        return null
    }

    private fun unpackObjectStreams(objects: MutableMap<Int, PdfObj>) {
        val objStmList = objects.values.filter {
            it.streamBytes != null && TYPE_OBJSTM_REGEX.containsMatchIn(it.headerText)
        }
        for (stm in objStmList) {
            val n = OBJSTM_N_REGEX.find(stm.headerText)?.groupValues?.get(1)?.toIntOrNull() ?: continue
            val first = OBJSTM_FIRST_REGEX.find(stm.headerText)?.groupValues?.get(1)?.toIntOrNull() ?: continue
            val decoded = runCatching { decodeStream(stm.streamBytes!!, stm.headerText) }.getOrNull() ?: continue
            if (first > decoded.size) continue

            val indexPart = String(decoded, 0, first, Charsets.ISO_8859_1).trim().split(WHITESPACE_SPLIT_REGEX)
            val bodyStr = String(decoded, first, decoded.size - first, Charsets.ISO_8859_1)
            val entries = mutableListOf<Pair<Int, Int>>()
            var idx = 0
            while (idx + 1 < indexPart.size && entries.size < n) {
                val id = indexPart[idx].toIntOrNull()
                val off = indexPart[idx + 1].toIntOrNull()
                if (id != null && off != null) entries.add(id to off)
                idx += 2
            }
            for (k in entries.indices) {
                val (id, startOff) = entries[k]
                val endOff = if (k + 1 < entries.size) entries[k + 1].second else bodyStr.length
                if (startOff in 0..endOff && endOff <= bodyStr.length) {
                    objects.putIfAbsent(id, PdfObj(id, bodyStr.substring(startOff, endOff).trim(), null))
                }
            }
        }
    }

    private fun resolvePageOrder(objects: Map<Int, PdfObj>): List<PdfObj> {
        val catalog = objects.values.firstOrNull { TYPE_CATALOG_REGEX.containsMatchIn(it.headerText) }
        val rootPagesId = catalog?.let {
            PAGES_REF_REGEX.find(it.headerText)?.groupValues?.get(1)?.toIntOrNull()
        }
        val visited = HashSet<Int>()
        val result = mutableListOf<PdfObj>()

        fun walkPages(nodeId: Int, inheritedResources: String) {
            if (!visited.add(nodeId)) return
            val obj = objects[nodeId] ?: return
            val resMatch = RESOURCES_INLINE_OR_REF_REGEX.find(obj.headerText)
            val currentRes = resMatch?.groupValues?.get(1) ?: inheritedResources

            val kidsMatch = KIDS_ARRAY_REGEX.find(obj.headerText)
            if (kidsMatch != null) {
                val kidIds = INDIRECT_REF_REGEX.findAll(kidsMatch.groupValues[1])
                    .mapNotNull { it.groupValues[1].toIntOrNull() }
                    .toList()
                for (kid in kidIds) {
                    walkPages(kid, currentRes)
                }
            } else if (TYPE_PAGE_REGEX.containsMatchIn(obj.headerText)) {
                val mergedHeader = if (!obj.headerText.contains("/Resources") && currentRes.isNotEmpty()) {
                    "${obj.headerText} /Resources $currentRes"
                } else {
                    obj.headerText
                }
                result.add(obj.copy(headerText = mergedHeader))
            }
        }

        if (rootPagesId != null) {
            walkPages(rootPagesId, "")
        }
        if (result.isEmpty()) {
            objects.values
                .filter { TYPE_PAGE_ONLY_REGEX.containsMatchIn(it.headerText) }
                .sortedBy { it.id }
                .forEach { result.add(it) }
        }
        return result
    }

    private fun extractContentStreamRefs(pageHeader: String): List<Int> {
        val arrMatch = CONTENTS_ARRAY_REGEX.find(pageHeader)
        if (arrMatch != null) {
            return INDIRECT_REF_REGEX.findAll(arrMatch.groupValues[1])
                .mapNotNull { it.groupValues[1].toIntOrNull() }
                .toList()
        }
        val singleMatch = CONTENTS_SINGLE_REGEX.find(pageHeader) ?: return emptyList()
        return listOfNotNull(singleMatch.groupValues[1].toIntOrNull())
    }

    private fun resolvePageFonts(
        pageObj: PdfObj,
        objects: Map<Int, PdfObj>,
        cmapCache: MutableMap<Int, CMapTable>
    ): Map<String, CMapTable> {
        val result = HashMap<String, CMapTable>()
        val resText = resolveResourceText(pageObj.headerText, objects)
        val fontDictText = extractFontDictText(resText, objects)
        if (fontDictText.isEmpty()) return result

        val fontRefs = FONT_REF_ENTRY_REGEX.findAll(fontDictText)
        for (m in fontRefs) {
            val fontAlias = m.groupValues[1]
            val fontObjId = m.groupValues[2].toIntOrNull() ?: continue
            val fontObj = objects[fontObjId] ?: continue
            val toUniId = TO_UNICODE_REF_REGEX
                .find(fontObj.headerText)?.groupValues?.get(1)?.toIntOrNull()
            if (toUniId != null) {
                val cmap = cmapCache.getOrPut(toUniId) {
                    val cObj = objects[toUniId]
                    val bytes = cObj?.streamBytes?.let { runCatching { decodeStream(it, cObj.headerText) }.getOrNull() }
                    if (bytes != null) parseToUnicodeCMap(String(bytes, Charsets.ISO_8859_1)) else CMapTable()
                }
                result[fontAlias] = cmap
            }
        }
        return result
    }

    private fun resolveResourceText(pageHeader: String, objects: Map<Int, PdfObj>): String {
        val resRef = RESOURCES_REF_REGEX.find(pageHeader)?.groupValues?.get(1)?.toIntOrNull()
        if (resRef != null) {
            return objects[resRef]?.headerText.orEmpty()
        }
        return pageHeader
    }

    private fun extractFontDictText(resText: String, objects: Map<Int, PdfObj>): String {
        val directRef = FONT_DICT_REF_REGEX.find(resText)?.groupValues?.get(1)?.toIntOrNull()
        if (directRef != null) {
            return objects[directRef]?.headerText.orEmpty()
        }
        val inlineStart = FONT_DICT_INLINE_REGEX.find(resText)?.range?.last ?: return ""
        var depth = 1
        var i = inlineStart + 1
        while (i < resText.length - 1 && depth > 0) {
            if (resText[i] == '<' && resText[i + 1] == '<') {
                depth++; i += 2; continue
            }
            if (resText[i] == '>' && resText[i + 1] == '>') {
                depth--; i += 2; continue
            }
            i++
        }
        return resText.substring(inlineStart + 1, (i - 2).coerceAtLeast(inlineStart + 1))
    }

    private fun decodeStream(raw: ByteArray, header: String): ByteArray {
        val isFlate = header.contains("/FlateDecode")
        val decoded = if (isFlate) inflateBytes(raw) else raw
        val predictor = PREDICTOR_REGEX.find(header)?.groupValues?.get(1)?.toIntOrNull() ?: 1
        val columns = COLUMNS_REGEX.find(header)?.groupValues?.get(1)?.toIntOrNull() ?: 1
        return if (predictor >= 10 && columns > 0) applyPngPredictor(decoded, columns) else decoded
    }

    private fun inflateBytes(raw: ByteArray): ByteArray {
        return runCatching { runInflater(raw, nowrap = false) }
            .getOrElse { runCatching { runInflater(raw, nowrap = true) }.getOrDefault(raw) }
    }

    private fun runInflater(raw: ByteArray, nowrap: Boolean): ByteArray {
        val inflater = Inflater(nowrap)
        inflater.setInput(raw)
        val out = ByteArrayOutputStream(raw.size * 2)
        val buf = ByteArray(8192)
        try {
            while (!inflater.finished()) {
                val n = inflater.inflate(buf)
                if (n > 0) {
                    out.write(buf, 0, n)
                    if (out.size() > 32 * 1024 * 1024) break
                } else if (inflater.needsInput() || inflater.needsDictionary()) {
                    break
                }
            }
        } finally {
            inflater.end()
        }
        return out.toByteArray()
    }

    private fun applyPngPredictor(data: ByteArray, columns: Int): ByteArray {
        val rowBytes = columns + 1
        if (rowBytes <= 1 || data.size < rowBytes) return data
        val out = ByteArrayOutputStream()
        var prev = ByteArray(columns)
        var off = 0
        while (off + rowBytes <= data.size) {
            val filter = data[off].toInt() and 0xFF
            val cur = ByteArray(columns)
            for (i in 0 until columns) {
                val x = data[off + 1 + i].toInt() and 0xFF
                val a = if (i > 0) cur[i - 1].toInt() and 0xFF else 0
                val b = prev[i].toInt() and 0xFF
                val c = if (i > 0) prev[i - 1].toInt() and 0xFF else 0
                val recon = when (filter) {
                    0 -> x
                    1 -> (x + a) and 0xFF
                    2 -> (x + b) and 0xFF
                    3 -> (x + ((a + b) ushr 1)) and 0xFF
                    4 -> (x + paeth(a, b, c)) and 0xFF
                    else -> x
                }
                cur[i] = recon.toByte()
            }
            out.write(cur)
            prev = cur
            off += rowBytes
        }
        return out.toByteArray()
    }

    private fun paeth(a: Int, b: Int, c: Int): Int {
        val p = a + b - c
        val pa = abs(p - a)
        val pb = abs(p - b)
        val pc = abs(p - c)
        return when {
            pa <= pb && pa <= pc -> a
            pb <= pc -> b
            else -> c
        }
    }

    private fun parseToUnicodeCMap(cmapText: String): CMapTable {
        val table = CMapTable()
        for (block in BF_CHAR_REGEX.findAll(cmapText)) {
            val pairs = HEX_PAIR_REGEX.findAll(block.groupValues[1])
            for (p in pairs) {
                val srcHex = p.groupValues[1]
                val dstHex = p.groupValues[2]
                val code = srcHex.toIntOrNull(16) ?: continue
                val str = decodeUtf16BeHex(dstHex)
                if (srcHex.length <= 2) {
                    table.singleByte[code] = str
                } else {
                    table.twoByte[code] = str
                    table.usesTwoByteCodes = true
                }
            }
        }

        for (block in BF_RANGE_REGEX.findAll(cmapText)) {
            val body = block.groupValues[1]
            // Array form: <start> <end> [<d1> <d2> ...]
            for (m in ARR_RANGE_REGEX.findAll(body)) {
                val sHex = m.groupValues[1]
                val startCode = sHex.toIntOrNull(16) ?: continue
                val endCode = m.groupValues[2].toIntOrNull(16) ?: continue
                val dests = HEX_TOKEN_REGEX.findAll(m.groupValues[3]).map { it.groupValues[1] }.toList()
                val twoByte = sHex.length > 2
                if (twoByte) table.usesTwoByteCodes = true
                for (i in 0..(endCode - startCode).coerceAtMost(dests.lastIndex)) {
                    val str = decodeUtf16BeHex(dests[i])
                    if (twoByte) table.twoByte[startCode + i] = str else table.singleByte[startCode + i] = str
                }
            }
            // Sequential form: <start> <end> <dstStart>
            for (m in SEQ_RANGE_REGEX.findAll(body)) {
                val sHex = m.groupValues[1]
                val startCode = sHex.toIntOrNull(16) ?: continue
                val endCode = m.groupValues[2].toIntOrNull(16) ?: continue
                var dstVal = m.groupValues[3].toIntOrNull(16) ?: continue
                val twoByte = sHex.length > 2
                if (twoByte) table.usesTwoByteCodes = true
                val span = (endCode - startCode).coerceIn(0, 4096)
                for (i in 0..span) {
                    val hexLen = m.groupValues[3].length.coerceAtLeast(4)
                    val dstHex = dstVal.toString(16).padStart(hexLen, '0')
                    val str = decodeUtf16BeHex(dstHex)
                    if (twoByte) table.twoByte[startCode + i] = str else table.singleByte[startCode + i] = str
                    dstVal++
                }
            }
        }
        return table
    }

    private fun decodeUtf16BeHex(hex: String): String {
        val clean = if (hex.length % 2 == 1) "0$hex" else hex
        val bytes = ByteArray(clean.length / 2)
        for (i in bytes.indices) {
            bytes[i] = clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
        return if (bytes.size >= 2) {
            String(bytes, Charsets.UTF_16BE)
        } else {
            String(bytes, WINDOWS_1252)
        }
    }

    private sealed interface PdfToken {
        data class Op(val name: String) : PdfToken
        data class Name(val value: String) : PdfToken
        data class Num(val value: Double) : PdfToken
        data class LiteralStr(val bytes: ByteArray) : PdfToken
        data class HexStr(val hex: String) : PdfToken
        data class ArrayToken(val items: List<PdfToken>) : PdfToken
    }

    private fun parseContentStreamText(bytes: ByteArray, fonts: Map<String, CMapTable>): String {
        val text = String(bytes, Charsets.ISO_8859_1)
        val out = StringBuilder()
        var currentFont: CMapTable? = null
        var lastY: Double? = null
        val stack = mutableListOf<PdfToken>()

        fun emitTokenText(tok: PdfToken) {
            when (tok) {
                is PdfToken.LiteralStr -> out.append(decodeLiteralBytes(tok.bytes, currentFont))
                is PdfToken.HexStr -> out.append(decodeHexString(tok.hex, currentFont))
                is PdfToken.ArrayToken -> {
                    for (item in tok.items) {
                        when (item) {
                            is PdfToken.LiteralStr -> out.append(decodeLiteralBytes(item.bytes, currentFont))
                            is PdfToken.HexStr -> out.append(decodeHexString(item.hex, currentFont))
                            is PdfToken.Num -> if (item.value < -180.0 && out.isNotEmpty() && !out.last().isWhitespace()) {
                                out.append(' ')
                            }
                            else -> Unit
                        }
                    }
                }
                else -> Unit
            }
        }

        val tokens = tokenizeContentStream(text)
        for (tok in tokens) {
            if (tok !is PdfToken.Op) {
                stack.add(tok)
                if (stack.size > 32) stack.removeAt(0)
                continue
            }

            when (tok.name) {
                "Tf" -> {
                    val nameTok = (if (stack.size >= 2) stack[stack.size - 2] else null) as? PdfToken.Name
                    if (nameTok != null) currentFont = fonts[nameTok.value]
                }
                "BT" -> Unit
                "ET" -> {
                    if (out.isNotEmpty() && !out.endsWith("\n")) out.append('\n')
                    lastY = null
                }
                "Td", "TD" -> {
                    val ty = (stack.lastOrNull() as? PdfToken.Num)?.value ?: 0.0
                    val tx = ((if (stack.size >= 2) stack[stack.size - 2] else null) as? PdfToken.Num)?.value ?: 0.0
                    if (abs(ty) > 1.5) {
                        if (out.isNotEmpty() && !out.endsWith("\n")) out.append('\n')
                    } else if (abs(tx) > 4.0 && out.isNotEmpty() && !out.last().isWhitespace()) {
                        out.append(' ')
                    }
                }
                "Tm" -> {
                    val ty = (stack.lastOrNull() as? PdfToken.Num)?.value
                    if (ty != null) {
                        val prev = lastY
                        if (prev != null && abs(ty - prev) > 2.0) {
                            if (out.isNotEmpty() && !out.endsWith("\n")) out.append('\n')
                        } else if (prev != null && out.isNotEmpty() && !out.last().isWhitespace()) {
                            out.append(' ')
                        }
                        lastY = ty
                    }
                }
                "T*" -> {
                    if (out.isNotEmpty() && !out.endsWith("\n")) out.append('\n')
                }
                "Tj" -> stack.lastOrNull()?.let { emitTokenText(it) }
                "TJ" -> stack.lastOrNull()?.let { emitTokenText(it) }
                "'" -> {
                    if (out.isNotEmpty() && !out.endsWith("\n")) out.append('\n')
                    stack.lastOrNull()?.let { emitTokenText(it) }
                }
                "\"" -> {
                    if (out.isNotEmpty() && !out.endsWith("\n")) out.append('\n')
                    stack.lastOrNull()?.let { emitTokenText(it) }
                }
            }
            stack.clear()
        }
        return out.toString()
            .replace(MULTI_NEWLINE_REGEX, "\n\n")
            .trim()
    }

    private fun tokenizeContentStream(src: String): List<PdfToken> {
        val list = mutableListOf<PdfToken>()
        var i = 0
        val n = src.length

        fun readLiteral(): PdfToken.LiteralStr {
            i++ // skip '('
            val out = ByteArrayOutputStream()
            var depth = 1
            while (i < n && depth > 0) {
                val c = src[i]
                if (c == '\\' && i + 1 < n) {
                    val next = src[i + 1]
                    when (next) {
                        'n' -> { out.write('\n'.code); i += 2 }
                        'r' -> { out.write('\r'.code); i += 2 }
                        't' -> { out.write('\t'.code); i += 2 }
                        'b' -> { out.write('\b'.code); i += 2 }
                        'f' -> { out.write(12); i += 2 }
                        '(', ')', '\\' -> { out.write(next.code); i += 2 }
                        '\r', '\n' -> {
                            i += 2
                            if (next == '\r' && i < n && src[i] == '\n') i++
                        }
                        in '0'..'7' -> {
                            var oct = next.toString()
                            var k = i + 2
                            while (k < n && oct.length < 3 && src[k] in '0'..'7') {
                                oct += src[k]; k++
                            }
                            out.write(oct.toInt(8))
                            i = k
                        }
                        else -> { out.write(next.code); i += 2 }
                    }
                    continue
                }
                when (c) {
                    '(' -> { depth++; out.write(c.code); i++ }
                    ')' -> {
                        depth--
                        if (depth > 0) out.write(c.code)
                        i++
                    }
                    else -> { out.write(c.code); i++ }
                }
            }
            return PdfToken.LiteralStr(out.toByteArray())
        }

        fun readHex(): PdfToken.HexStr {
            i++ // skip '<'
            val sb = StringBuilder()
            while (i < n && src[i] != '>') {
                val c = src[i]
                if (!c.isWhitespace()) sb.append(c)
                i++
            }
            if (i < n && src[i] == '>') i++
            return PdfToken.HexStr(sb.toString())
        }

        fun readArray(): PdfToken.ArrayToken {
            i++ // skip '['
            val items = mutableListOf<PdfToken>()
            while (i < n) {
                while (i < n && src[i].isWhitespace()) i++
                if (i >= n || src[i] == ']') {
                    if (i < n) i++
                    break
                }
                when (src[i]) {
                    '(' -> items.add(readLiteral())
                    '<' -> if (i + 1 < n && src[i + 1] == '<') { i += 2 } else items.add(readHex())
                    else -> {
                        val start = i
                        while (i < n && !src[i].isWhitespace() && src[i] !in "[]()<>") i++
                        val word = src.substring(start, i)
                        word.toDoubleOrNull()?.let { items.add(PdfToken.Num(it)) }
                    }
                }
            }
            return PdfToken.ArrayToken(items)
        }

        while (i < n) {
            val c = src[i]
            when {
                c.isWhitespace() -> i++
                c == '%' -> {
                    while (i < n && src[i] != '\n' && src[i] != '\r') i++
                }
                c == '(' -> list.add(readLiteral())
                c == '<' -> {
                    if (i + 1 < n && src[i + 1] == '<') {
                        i += 2
                    } else {
                        list.add(readHex())
                    }
                }
                c == '>' -> {
                    if (i + 1 < n && src[i + 1] == '>') i += 2 else i++
                }
                c == '[' -> list.add(readArray())
                c == '/' -> {
                    i++
                    val start = i
                    while (i < n && !src[i].isWhitespace() && src[i] !in "()<>[]{}/%") i++
                    list.add(PdfToken.Name(src.substring(start, i)))
                }
                else -> {
                    val start = i
                    while (i < n && !src[i].isWhitespace() && src[i] !in "()<>[]{}/%") i++
                    val word = src.substring(start, i)
                    val num = word.toDoubleOrNull()
                    if (num != null) {
                        list.add(PdfToken.Num(num))
                    } else if (word.isNotEmpty()) {
                        list.add(PdfToken.Op(word))
                    }
                }
            }
        }
        return list
    }

    private fun decodeLiteralBytes(bytes: ByteArray, cmap: CMapTable?): String {
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        }
        if (cmap != null && (cmap.singleByte.isNotEmpty() || cmap.twoByte.isNotEmpty())) {
            if (cmap.usesTwoByteCodes && bytes.size >= 2 && bytes.size % 2 == 0) {
                val sb = StringBuilder()
                var idx = 0
                while (idx + 1 < bytes.size) {
                    val code = ((bytes[idx].toInt() and 0xFF) shl 8) or (bytes[idx + 1].toInt() and 0xFF)
                    sb.append(cmap.twoByte[code] ?: "")
                    idx += 2
                }
                if (sb.isNotEmpty()) return sb.toString()
            }
            if (cmap.singleByte.isNotEmpty()) {
                val sb = StringBuilder()
                for (b in bytes) {
                    val code = b.toInt() and 0xFF
                    sb.append(cmap.singleByte[code] ?: Char(code).toString())
                }
                return sb.toString()
            }
        }
        return String(bytes, WINDOWS_1252)
    }

    private fun decodeHexString(hex: String, cmap: CMapTable?): String {
        val clean = if (hex.length % 2 == 1) "${hex}0" else hex
        if (clean.isEmpty()) return ""
        val bytes = ByteArray(clean.length / 2)
        for (i in bytes.indices) {
            bytes[i] = clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
        if (bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) {
            return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
        }
        if (cmap != null) {
            if (cmap.usesTwoByteCodes || (cmap.twoByte.isNotEmpty() && bytes.size % 2 == 0)) {
                val sb = StringBuilder()
                var i = 0
                while (i + 1 < bytes.size) {
                    val code = ((bytes[i].toInt() and 0xFF) shl 8) or (bytes[i + 1].toInt() and 0xFF)
                    val mapped = cmap.twoByte[code]
                    if (mapped != null) {
                        sb.append(mapped)
                    } else if (code in 32..126) {
                        sb.append(code.toChar())
                    }
                    i += 2
                }
                if (sb.isNotEmpty()) return sb.toString()
            }
            if (cmap.singleByte.isNotEmpty()) {
                val sb = StringBuilder()
                for (b in bytes) {
                    val code = b.toInt() and 0xFF
                    sb.append(cmap.singleByte[code] ?: if (code in 32..126) code.toChar().toString() else "")
                }
                return sb.toString()
            }
        }
        return String(bytes, WINDOWS_1252)
            .filter { it.code >= 32 || it == '\n' || it == '\t' }
    }
}
