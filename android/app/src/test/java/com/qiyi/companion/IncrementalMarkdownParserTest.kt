package com.qiyi.companion

import com.qiyi.companion.ui.theme.GardenMarkdownParser
import com.qiyi.companion.ui.theme.IncrementalMarkdownParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class IncrementalMarkdownParserTest {

    @Test
    fun streamedIncrementalParsingMatchesFullParseAtEveryStep() {
        val document = """
            # 园林架构漫谈

            这是一段包含 **加粗**、`行内代码` 与普通文字的开场段落，用来验证增量解析。

            > [!TIP] 性能要点
            > 已闭合的段落、代码块与表格不应重复解析。
            > 只需聚焦当前活跃的末尾块。

            ```kotlin
            fun greet(name: String): String {
                // 空行位于代码块内部，绝不能错误切分

                return "Hello, ${'$'}name"
            }
            ```

            | 模块 | 策略 | 收益 |
            | :--- | :---: | ---: |
            | 图片 | 异步 LruCache | 流畅滑动 |
            | Markdown | 增量分块冻结 | 降 CPU |

            - [x] 异步图片缓存
            - [ ] 中文全文搜索
            - 尾段总结收官

            ---

            最后一段收尾文字。
        """.trimIndent()

        val incremental = IncrementalMarkdownParser()
        // Stream in 7-char steps covering mid-line, mid-fence, mid-table, and mid-callout boundaries
        var cursor = 7
        while (cursor < document.length) {
            val prefix = document.substring(0, cursor)
            val incBlocks = incremental.update(prefix, isStreaming = true)
            val fullBlocks = GardenMarkdownParser.parse(prefix)
            assertEquals("Mismatch at streamed length=$cursor", fullBlocks, incBlocks)
            cursor += 7
        }

        // Finalize pass must also match exact full parse
        val finalBlocks = incremental.update(document, isStreaming = false)
        assertEquals(GardenMarkdownParser.parse(document), finalBlocks)
    }

    @Test
    fun longStreamedArticleParsesSignificantlyFewerCharsThanQuadraticFullReparse() {
        val sb = StringBuilder()
        repeat(40) { idx ->
            sb.append("## 第 ").append(idx + 1).append(" 节\n\n")
            sb.append("这是一段用于测试长文流式性能的稳定段落内容，重复生成多段以确保前缀冻结机制生效。编号=").append(idx).append("\n\n")
        }
        val fullDoc = sb.toString()

        val incremental = IncrementalMarkdownParser()
        var quadraticCost = 0L
        var pos = 40
        while (pos <= fullDoc.length) {
            val prefix = fullDoc.substring(0, pos)
            incremental.update(prefix, isStreaming = true)
            quadraticCost += prefix.length
            pos += 40
        }
        val finalBlocks = incremental.update(fullDoc, isStreaming = false)
        assertEquals(GardenMarkdownParser.parse(fullDoc), finalBlocks)

        // Incremental work should be less than 15% of quadratic full-reparse char count
        assertTrue(
            "Expected incremental parsed chars (${incremental.totalCharsParsed}) << quadratic ($quadraticCost)",
            incremental.totalCharsParsed * 6 < quadraticCost
        )
    }

    @Test
    fun handlesContentResetAndAttachmentsGracefully() {
        val incremental = IncrementalMarkdownParser()
        incremental.update("第一条消息\n\n第二段", isStreaming = true)
        val switched = incremental.update("完全不同的另一条消息", isStreaming = true)
        assertEquals(GardenMarkdownParser.parse("完全不同的另一条消息"), switched)

        val withAtt = "请总结\n\n<user_attachment name=\"spec.md\">\nhello\n</user_attachment>"
        val attBlocks = incremental.update(withAtt, isStreaming = true)
        assertEquals(GardenMarkdownParser.parse(withAtt), attBlocks)
    }
}
