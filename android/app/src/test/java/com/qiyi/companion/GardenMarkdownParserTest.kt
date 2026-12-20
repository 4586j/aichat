package com.qiyi.companion

import com.qiyi.companion.ui.theme.GardenMarkdownParser
import com.qiyi.companion.ui.theme.MarkdownBlock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GardenMarkdownParserTest {

    @Test
    fun parsesHeadingsCodeBlocksBulletsAndAttachmentPills() {
        val sample = """
            ## 架构要点
            - 纯离线存储
            > 凭据绝不入库

            ```kotlin
            val x = 42
            ```

            <user_attachment name="notes.md">
            hidden raw body
            </user_attachment>
        """.trimIndent()

        val blocks = GardenMarkdownParser.parse(sample)
        assertTrue(blocks[0] is MarkdownBlock.Heading)
        assertEquals("架构要点", (blocks[0] as MarkdownBlock.Heading).text)
        assertTrue(blocks.any { it is MarkdownBlock.BulletItem && it.text == "纯离线存储" })
        assertTrue(blocks.any { it is MarkdownBlock.Quote && it.text == "凭据绝不入库" })
        val code = blocks.filterIsInstance<MarkdownBlock.CodeBlock>().first()
        assertEquals("kotlin", code.language)
        assertEquals("val x = 42", code.code)
        val att = blocks.filterIsInstance<MarkdownBlock.AttachmentPill>().first()
        assertEquals("notes.md", att.name)
    }

    @Test
    fun parseCachedReusesResultClearsCleanlyAndSkipsHugePayloads() {
        GardenMarkdownParser.clearParseCache()
        val md = "## 标题\n- 条目 A\n- 条目 B"
        val first = GardenMarkdownParser.parseCached(md)
        val second = GardenMarkdownParser.parseCached(md)
        assertTrue("Cached parse should return identical list reference", first === second)
        assertEquals(GardenMarkdownParser.parse(md), first)

        GardenMarkdownParser.clearParseCache()
        val afterClear = GardenMarkdownParser.parseCached(md)
        assertTrue("Cache clear should force fresh parse", first !== afterClear)
        assertEquals(first, afterClear)

        val huge = "a".repeat(25_000)
        val h1 = GardenMarkdownParser.parseCached(huge)
        val h2 = GardenMarkdownParser.parseCached(huge)
        assertTrue("Oversized strings must bypass LRU cache", h1 !== h2)
        assertEquals(h1, h2)
    }

    @Test
    fun sharedQiYiHttpReusesConnectionPoolAndDispatcherAcrossClients() {
        val c1 = com.qiyi.companion.data.network.QiYiHttp.newBuilder()
            .readTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
            .build()
        val c2 = com.qiyi.companion.data.network.QiYiHttp.newBuilder()
            .readTimeout(90, java.util.concurrent.TimeUnit.SECONDS)
            .build()
        assertTrue(c1.connectionPool === c2.connectionPool)
        assertTrue(c1.dispatcher === c2.dispatcher)
        assertEquals(15_000, c1.readTimeoutMillis)
        assertEquals(90_000, c2.readTimeoutMillis)
    }
}
