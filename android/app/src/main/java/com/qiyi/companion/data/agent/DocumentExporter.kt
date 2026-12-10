package com.qiyi.companion.data.agent

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

data class ExportedDocumentResult(
    val file: File,
    val safeFilename: String,
    val format: String,
    val byteSize: Int
)

/**
 * Pure-Kotlin Agent document deliverable exporter (`export_document`) supporting
 * `.md`, `.csv`, `.txt`, `.html`, and native OOXML `.docx` (zero Apache POI dependency!).
 */
object DocumentExporter {
    private const val MAX_EXPORT_BYTES = 2 * 1024 * 1024
    const val TOOL_NAME = "export_document"
    const val LIST_TOOL_NAME = "list_exported_documents"

    fun listToolDefinition(): JsonObject = buildJsonObject {
        put("type", "function")
        put("function", buildJsonObject {
            put("name", LIST_TOOL_NAME)
            put("description", "列出栖忆应用导出区中此前已生成并保存的所有文件（含文件名、体积与修改时间，只读）。如需再次提供给用户下载，可在回复末尾附 `[export:文件名]`。")
            put("parameters", buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {})
            })
        })
    }

    fun formatExportedFilesForAgent(appFilesDir: File): String {
        val files = listExportedFiles(appFilesDir)
        if (files.isEmpty()) return "栖忆应用导出区当前暂无已导出的文件。"
        val fmt = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
        return buildString {
            append("栖忆应用导出区共有 ${files.size} 个已导出文件（最新在前）：\n")
            files.take(20).forEachIndexed { idx, f ->
                val sizeStr = if (f.length() >= 1024L) "${"%.1f".format(Locale.US, f.length() / 1024.0)} KB" else "${f.length()} B"
                append("${idx + 1}. `${f.name}`（$sizeStr，更新于 ${fmt.format(java.util.Date(f.lastModified()))}）\n")
            }
            append("如需让用户直接另存或分享其中某份文件，请在回复正文末尾单独另起一行附上 `[export:文件名]`。")
        }
    }

    fun toolDefinition(): JsonObject = buildJsonObject {
        put("type", "function")
        put("function", buildJsonObject {
            put("name", TOOL_NAME)
            put("description", "将整理好的研究报告、表格或方案导出为本地交付文件（支持 md / csv / html / txt / docx），并在回复正文结尾附上 `[export:文件名]` 供用户一键分享或保存。")
            put("parameters", buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {
                    put("filename", buildJsonObject { put("type", "string"); put("description", "文件名，例如 weekly-report.docx 或 expenses.csv") })
                    put("format", buildJsonObject {
                        put("type", "string")
                        put("enum", buildJsonArray {
                            add(JsonPrimitive("md"))
                            add(JsonPrimitive("csv"))
                            add(JsonPrimitive("docx"))
                            add(JsonPrimitive("html"))
                            add(JsonPrimitive("txt"))
                        })
                        put("description", "导出格式：md / csv / docx / html / txt")
                    })
                    put("content", buildJsonObject { put("type", "string"); put("description", "完整导出正文内容（docx 可直接传 Markdown，支持 # 标题、列表与 | 表格 |）") })
                    put("title", buildJsonObject { put("type", "string"); put("description", "可选，文档主标题") })
                })
                put("required", buildJsonArray { add(JsonPrimitive("filename")); add(JsonPrimitive("format")); add(JsonPrimitive("content")) })
            })
        })
    }

    fun exportToDir(
        appFilesDir: File,
        rawFilename: String,
        rawFormat: String,
        content: String,
        title: String = ""
    ): ExportedDocumentResult {
        val cleanFormat = normalizeFormat(rawFormat, rawFilename)
        val cleanContent = content.trim()
        require(cleanContent.isNotEmpty()) { "导出文件内容不能为空。" }

        val exportsDir = File(appFilesDir, "exports").apply { mkdirs() }
        val baseName = rawFilename.trim()
            .substringBeforeLast('.')
            .replace(Regex("""[^\p{L}\p{N}_-]+"""), "_")
            .trim('_')
            .ifEmpty { "qiyi_export_${System.currentTimeMillis() / 1000}" }
            .take(56)
        val safeFilename = "$baseName.$cleanFormat"
        val outFile = File(exportsDir, safeFilename)

        val bytes: ByteArray = when (cleanFormat) {
            "docx" -> buildDocxBytes(title.trim().ifEmpty { baseName }, cleanContent)
            "csv" -> {
                // Prepend UTF-8 BOM so Excel opens Chinese CSV cleanly without mojibake
                val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
                bom + cleanContent.toByteArray(Charsets.UTF_8)
            }
            "html" -> buildStandaloneHtml(title.trim().ifEmpty { baseName }, cleanContent).toByteArray(Charsets.UTF_8)
            else -> cleanContent.toByteArray(Charsets.UTF_8)
        }
        require(bytes.size <= MAX_EXPORT_BYTES) { "导出文件超出 2MB 安全上限。" }
        outFile.writeBytes(bytes)
        return ExportedDocumentResult(outFile, safeFilename, cleanFormat, bytes.size)
    }

    fun resolveExportedFile(appFilesDir: File, rawSafeFilename: String): File? {
        val cleanName = rawSafeFilename.trim().replace('/', '_').replace('\\', '_').replace("..", "")
        if (cleanName.isEmpty()) return null
        val exportsDir = File(appFilesDir, "exports")
        val target = File(exportsDir, cleanName)
        return if (target.exists() && target.isFile) target else null
    }

    val EXPORT_TAG_REGEX = Regex("""\[export:([^\]\r\n/\\]{1,120})\]""")
    val MINIAPP_TAG_REGEX = Regex("""\[miniapp:([\p{L}\p{N}_-]{1,64})\]""")
    val MUSIC_LIST_TAG_REGEX = Regex("""\[music_list:([a-zA-Z0-9_-]{4,48})\]""")

    fun extractExportFilenames(content: String): List<String> {
        if (content.isBlank()) return emptyList()
        return EXPORT_TAG_REGEX.findAll(content)
            .map { it.groupValues[1].trim() }
            .filter { it.isNotEmpty() && !it.contains("..") }
            .distinct()
            .toList()
    }

    fun extractMiniAppSlugs(content: String): List<String> {
        if (content.isBlank()) return emptyList()
        return MINIAPP_TAG_REGEX.findAll(content)
            .map { it.groupValues[1].trim().lowercase(Locale.ROOT) }
            .filter { it.isNotEmpty() }
            .distinct()
            .toList()
    }

    fun extractMusicListBatchIds(content: String): List<String> {
        if (content.isBlank()) return emptyList()
        return MUSIC_LIST_TAG_REGEX.findAll(content)
            .map { it.groupValues[1].trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .toList()
    }

    fun stripActionTagsForDisplay(content: String): String {
        if (content.isBlank()) return ""
        val withoutTags = MUSIC_LIST_TAG_REGEX.replace(
            MINIAPP_TAG_REGEX.replace(EXPORT_TAG_REGEX.replace(content, ""), ""),
            ""
        )
        return withoutTags.replace(Regex("""\n{3,}"""), "\n\n").trim()
    }

    fun listExportedFiles(appFilesDir: File): List<File> {
        val exportsDir = File(appFilesDir, "exports")
        return exportsDir.listFiles()?.filter { it.isFile }?.sortedByDescending { it.lastModified() }.orEmpty()
    }

    fun deleteExportedFile(appFilesDir: File, rawSafeFilename: String): Boolean {
        return resolveExportedFile(appFilesDir, rawSafeFilename)?.delete() == true
    }

    fun mimeTypeForFilename(filename: String): String {
        return when (filename.substringAfterLast('.', "").lowercase(Locale.US)) {
            "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
            "csv" -> "text/csv"
            "html" -> "text/html"
            "md" -> "text/markdown"
            else -> "text/plain"
        }
    }

    fun buildShareIntent(context: Context, file: File): Intent {
        val uri: Uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val mime = mimeTypeForFilename(file.name)
        return Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, file.name)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    fun normalizeFormat(rawFormat: String, rawFilename: String): String {
        val fromArg = rawFormat.trim().lowercase(Locale.US).trimStart('.')
        val fromExt = rawFilename.substringAfterLast('.', "").trim().lowercase(Locale.US)
        val candidate = if (fromArg.isNotEmpty()) fromArg else fromExt
        return when (candidate) {
            "docx", "csv", "html", "txt", "md" -> candidate
            else -> "md"
        }
    }

    /**
     * Generates a valid OOXML `.docx` ZIP package with headings, bullet lines, paragraphs,
     * and Markdown pipe tables (`| col1 | col2 |`).
     */
    fun buildDocxBytes(title: String, markdownContent: String): ByteArray {
        val contentTypes = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
              <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
              <Default Extension="xml" ContentType="application/xml"/>
              <Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
            </Types>
        """.trimIndent()

        val rootRels = """
            <?xml version="1.0" encoding="UTF-8" standalone="yes"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>
            </Relationships>
        """.trimIndent()

        val docXml = buildWordDocumentXml(title, markdownContent)
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            writeZip(zos, "[Content_Types].xml", contentTypes)
            writeZip(zos, "_rels/.rels", rootRels)
            writeZip(zos, "word/document.xml", docXml)
        }
        return baos.toByteArray()
    }

    private fun buildWordDocumentXml(title: String, markdownContent: String): String {
        val sb = StringBuilder()
        sb.append("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>""")
        sb.append("""<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>""")

        val lines = markdownContent.replace("\r\n", "\n").lines()
        val firstHeadingMissing = lines.firstOrNull { it.isNotBlank() }?.trimStart()?.startsWith("#") != true
        if (title.isNotBlank() && firstHeadingMissing) {
            appendParagraph(sb, title, headingStyle = "Heading1")
        }

        var idx = 0
        while (idx < lines.size) {
            val line = lines[idx]
            val trimmed = line.trim()
            if (trimmed.isEmpty()) {
                idx++
                continue
            }
            // Markdown table detection
            if (trimmed.startsWith("|") && trimmed.endsWith("|")) {
                val tableRows = mutableListOf<List<String>>()
                while (idx < lines.size) {
                    val rowLine = lines[idx].trim()
                    if (!rowLine.startsWith("|") || !rowLine.endsWith("|")) break
                    val cells = rowLine.trim('|').split('|').map { it.trim() }
                    val isSeparator = cells.all { cell -> cell.all { ch -> ch == '-' || ch == ':' || ch == ' ' } }
                    if (!isSeparator) tableRows.add(cells)
                    idx++
                }
                if (tableRows.isNotEmpty()) appendTable(sb, tableRows)
                continue
            }
            when {
                trimmed.startsWith("### ") -> appendParagraph(sb, trimmed.removePrefix("### ").trim(), "Heading3")
                trimmed.startsWith("## ") -> appendParagraph(sb, trimmed.removePrefix("## ").trim(), "Heading2")
                trimmed.startsWith("# ") -> appendParagraph(sb, trimmed.removePrefix("# ").trim(), "Heading1")
                trimmed.startsWith("- ") || trimmed.startsWith("* ") ->
                    appendParagraph(sb, "• ${trimmed.drop(2).trim()}", null)
                else -> appendParagraph(sb, trimmed, null)
            }
            idx++
        }

        sb.append("""<w:sectPr/></w:body></w:document>""")
        return sb.toString()
    }

    private fun appendParagraph(sb: StringBuilder, text: String, headingStyle: String?) {
        val clean = text.replace("**", "").replace("`", "")
        sb.append("<w:p>")
        if (headingStyle != null) {
            sb.append("""<w:pPr><w:pStyle w:val="$headingStyle"/></w:pPr>""")
        }
        sb.append("<w:r><w:t xml:space=\"preserve\">").append(escapeXml(clean)).append("</w:t></w:r></w:p>")
    }

    private fun appendTable(sb: StringBuilder, rows: List<List<String>>) {
        sb.append("<w:tbl>")
        for (row in rows) {
            sb.append("<w:tr>")
            for (cell in row) {
                sb.append("<w:tc><w:p><w:r><w:t xml:space=\"preserve\">")
                sb.append(escapeXml(cell.replace("**", "").replace("`", "")))
                sb.append("</w:t></w:r></w:p></w:tc>")
            }
            sb.append("</w:tr>")
        }
        sb.append("</w:tbl>")
    }

    private fun buildStandaloneHtml(title: String, body: String): String {
        val t = escapeXml(title)
        val trimmed = body.trim()
        if (trimmed.contains("<html", ignoreCase = true)) return trimmed
        val escapedBody = escapeXml(trimmed).replace("\n", "<br/>\n")
        return """
            <!DOCTYPE html>
            <html lang="zh-CN">
            <head>
              <meta charset="utf-8" />
              <title>$t</title>
              <style>
                body { font-family: "Noto Serif SC", Georgia, serif; max-width: 780px; margin: 32px auto; padding: 0 18px; line-height: 1.75; background: #F4F1E8; color: #22302B; }
                h1 { color: #17221E; border-bottom: 1px solid #CABFA9; padding-bottom: 8px; }
              </style>
            </head>
            <body>
              <h1>$t</h1>
              <div>$escapedBody</div>
            </body>
            </html>
        """.trimIndent()
    }

    private fun writeZip(zos: ZipOutputStream, path: String, content: String) {
        zos.putNextEntry(ZipEntry(path))
        zos.write(content.toByteArray(Charsets.UTF_8))
        zos.closeEntry()
    }

    private fun escapeXml(raw: String): String = buildString(raw.length) {
        for (ch in raw) {
            when (ch) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                else -> append(ch)
            }
        }
    }
}
