package com.qiyi.companion

import com.qiyi.companion.data.document.DocumentTextExtractor
import com.qiyi.companion.data.document.PdfStreamTextExtractor
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class DocumentTextExtractorTest {

    private fun buildZip(entries: Map<String, String>): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            for ((path, content) in entries) {
                zos.putNextEntry(ZipEntry(path))
                zos.write(content.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
        }
        return baos.toByteArray()
    }

    @Test
    fun extractsDocxHeadingsParagraphsAndTables() {
        val documentXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
              <w:body>
                <w:p>
                  <w:pPr><w:pStyle w:val="Heading1"/></w:pPr>
                  <w:r><w:t>季度工作总结</w:t></w:r>
                </w:p>
                <w:p>
                  <w:r><w:t>本月核心指标稳步提升。</w:t></w:r>
                </w:p>
                <w:tbl>
                  <w:tr>
                    <w:tc><w:p><w:r><w:t>项目</w:t></w:r></w:p></w:tc>
                    <w:tc><w:p><w:r><w:t>进度</w:t></w:r></w:p></w:tc>
                  </w:tr>
                  <w:tr>
                    <w:tc><w:p><w:r><w:t>栖忆移动端</w:t></w:r></w:p></w:tc>
                    <w:tc><w:p><w:r><w:t>已完成</w:t></w:r></w:p></w:tc>
                  </w:tr>
                </w:tbl>
              </w:body>
            </w:document>
        """.trimIndent()

        val bytes = buildZip(mapOf("word/document.xml" to documentXml))
        val out = DocumentTextExtractor.extractFromBytes("总结.docx", null, bytes)
        assertTrue(out.contains("# 季度工作总结"))
        assertTrue(out.contains("本月核心指标稳步提升。"))
        assertTrue(out.contains("| 项目 | 进度 |"))
        assertTrue(out.contains("| 栖忆移动端 | 已完成 |"))
    }

    @Test
    fun extractsPptxSlidesInNumericOrderAndNotes() {
        val slide1 = """
            <?xml version="1.0" encoding="UTF-8"?>
            <p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main" xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
              <p:cSld><p:spTree><p:sp><p:txBody>
                <a:p><a:r><a:t>开篇：架构概览</a:t></a:r></a:p>
              </p:txBody></p:sp></p:spTree></p:cSld>
            </p:sld>
        """.trimIndent()
        val slide2 = """
            <?xml version="1.0" encoding="UTF-8"?>
            <p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main" xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
              <p:cSld><p:spTree><p:sp><p:txBody>
                <a:p><a:pPr><a:buChar char="•"/></a:pPr><a:r><a:t>离线知识库检索</a:t></a:r></a:p>
              </p:txBody></p:sp></p:spTree></p:cSld>
            </p:sld>
        """.trimIndent()
        val notes1 = """
            <?xml version="1.0" encoding="UTF-8"?>
            <p:notes xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main" xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">
              <p:cSld><p:spTree><p:sp><p:txBody>
                <a:p><a:r><a:t>记得强调本地隐私保护</a:t></a:r></a:p>
              </p:txBody></p:sp></p:spTree></p:cSld>
            </p:notes>
        """.trimIndent()

        // Put slide2 before slide1 in zip to verify numeric slide ordering
        val bytes = buildZip(
            mapOf(
                "ppt/slides/slide2.xml" to slide2,
                "ppt/slides/slide1.xml" to slide1,
                "ppt/notesSlides/notesSlide1.xml" to notes1
            )
        )
        val out = DocumentTextExtractor.extractFromBytes("汇报.pptx", null, bytes)
        val idx1 = out.indexOf("## 第 1 页")
        val idx2 = out.indexOf("## 第 2 页")
        assertTrue(idx1 >= 0 && idx2 > idx1)
        assertTrue(out.contains("开篇：架构概览"))
        assertTrue(out.contains("> 演讲者备注：记得强调本地隐私保护"))
        assertTrue(out.contains("- 离线知识库检索"))
    }

    @Test
    fun extractsXlsxSheetsSharedStringsAndSparseCells() {
        val sharedStrings = """
            <?xml version="1.0" encoding="UTF-8"?>
            <sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" count="2" uniqueCount="2">
              <si><t>类别</t></si>
              <si><t>备注</t></si>
            </sst>
        """.trimIndent()
        val workbook = """
            <?xml version="1.0" encoding="UTF-8"?>
            <workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships">
              <sheets>
                <sheet name="预算表" sheetId="1" r:id="rId1"/>
              </sheets>
            </workbook>
        """.trimIndent()
        val rels = """
            <?xml version="1.0" encoding="UTF-8"?>
            <Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
              <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/>
            </Relationships>
        """.trimIndent()
        val sheet1 = """
            <?xml version="1.0" encoding="UTF-8"?>
            <worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">
              <sheetData>
                <row r="1">
                  <c r="A1" t="s"><v>0</v></c>
                  <c r="C1" t="s"><v>1</v></c>
                </row>
                <row r="2">
                  <c r="A2" t="inlineStr"><is><t>餐饮</t></is></c>
                  <c r="B2"><v>350</v></c>
                  <c r="C2" t="inlineStr"><is><t>月度聚餐</t></is></c>
                </row>
              </sheetData>
            </worksheet>
        """.trimIndent()

        val bytes = buildZip(
            mapOf(
                "xl/sharedStrings.xml" to sharedStrings,
                "xl/workbook.xml" to workbook,
                "xl/_rels/workbook.xml.rels" to rels,
                "xl/worksheets/sheet1.xml" to sheet1
            )
        )
        val out = DocumentTextExtractor.extractFromBytes("账单.xlsx", null, bytes)
        assertTrue(out.contains("## 工作表：预算表"))
        assertTrue(out.contains("| 类别 |  | 备注 |"))
        assertTrue(out.contains("| 餐饮 | 350 | 月度聚餐 |"))
    }

    private fun deflate(raw: ByteArray): ByteArray {
        val deflater = Deflater()
        deflater.setInput(raw)
        deflater.finish()
        val out = ByteArrayOutputStream()
        val buf = ByteArray(1024)
        while (!deflater.finished()) {
            val n = deflater.deflate(buf)
            out.write(buf, 0, n)
        }
        deflater.end()
        return out.toByteArray()
    }

    @Test
    fun extractsFlateCompressedPdfWithToUnicodeCjkAndEnglish() {
        val cmapText = """
            /CIDInit /ProcSet findresource begin
            12 dict begin
            begincmap
            2 beginbfchar
            <0001> <4F60>
            <0002> <597D>
            endbfchar
            endcmap
        """.trimIndent()
        val compressedCmap = deflate(cmapText.toByteArray(Charsets.ISO_8859_1))

        val contentStream = "BT /F1 12 Tf 72 720 Td <00010002> Tj 0 -18 Td [(Hello) -250 (QiYi)] TJ ET"
        val compressedContent = deflate(contentStream.toByteArray(Charsets.ISO_8859_1))

        val pdfOut = ByteArrayOutputStream()
        fun w(s: String) = pdfOut.write(s.toByteArray(Charsets.ISO_8859_1))

        w("%PDF-1.4\n")
        w("1 0 obj << /Type /Catalog /Pages 2 0 R >> endobj\n")
        w("2 0 obj << /Type /Pages /Kids [3 0 R] /Count 1 >> endobj\n")
        w("3 0 obj << /Type /Page /Parent 2 0 R /Resources << /Font << /F1 4 0 R >> >> /Contents 6 0 R >> endobj\n")
        w("4 0 obj << /Type /Font /Subtype /Type0 /ToUnicode 5 0 R >> endobj\n")
        w("5 0 obj << /Length ${compressedCmap.size} /Filter /FlateDecode >> stream\n")
        pdfOut.write(compressedCmap)
        w("\nendstream endobj\n")
        w("6 0 obj << /Length ${compressedContent.size} /Filter /FlateDecode >> stream\n")
        pdfOut.write(compressedContent)
        w("\nendstream endobj\n")
        w("%%EOF")

        val out = PdfStreamTextExtractor.extract(pdfOut.toByteArray())
        assertTrue("Expected extracted PDF to contain 你好 but was: $out", out.contains("你好"))
        assertTrue("Expected extracted PDF to contain Hello QiYi but was: $out", out.contains("Hello QiYi"))
    }

    @Test
    fun rejectsLegacyOle2DocWithFriendlyHint() {
        val fakeDoc = byteArrayOf(
            0xD0.toByte(), 0xCF.toByte(), 0x11.toByte(), 0xE0.toByte(),
            0xA1.toByte(), 0xB1.toByte(), 0x1A.toByte(), 0xE1.toByte(),
            0x00, 0x00, 0x00, 0x00
        )
        var msg = ""
        try {
            DocumentTextExtractor.extractFromBytes("老文档.doc", null, fakeDoc)
        } catch (e: IllegalArgumentException) {
            msg = e.message.orEmpty()
        }
        assertTrue(msg.contains("97-2003") && msg.contains(".docx"))
    }
}
