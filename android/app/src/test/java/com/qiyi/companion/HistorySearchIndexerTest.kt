package com.qiyi.companion

import com.qiyi.companion.data.search.HistorySearchIndexer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HistorySearchIndexerTest {

    @Test
    fun buildsChinese2GramAndAsciiTokensReliably() {
        val tokens = HistorySearchIndexer.buildIndexTokens("今天去西湖喝龙井茶 Kotlin2026")
        val set = tokens.split(' ').toSet()
        assertTrue("龙井" in set)
        assertTrue("井茶" in set)
        assertTrue("西湖" in set)
        assertTrue("茶" in set)
        assertTrue("kotlin2026" in set)
    }

    @Test
    fun sanitizesFtsOperatorsAndReservedKeywordsInQueries() {
        assertEquals("西湖 湖龙 龙井", HistorySearchIndexer.buildFtsMatchQuery("西湖龙井"))
        assertEquals("茶", HistorySearchIndexer.buildFtsMatchQuery("茶"))
        assertEquals("kot* coroutines* quoted* foo* bar*", HistorySearchIndexer.buildFtsMatchQuery("Kot AND coroutines OR \"quoted\" -foo:bar"))
        assertNull(HistorySearchIndexer.buildFtsMatchQuery("   --- ::: \"\"\"   "))
        assertNull(HistorySearchIndexer.buildFtsMatchQuery("AND OR NOT NEAR"))
    }

    @Test
    fun snippetCentersAroundMatchedKeyword() {
        val text = "前面有很多铺垫文字用来模拟一条非常长的聊天记录内容，中间终于出现了目标关键词「夜雨芭蕉主题」，后面还有不少收尾补充文字。"
        val snippet = HistorySearchIndexer.buildSnippet(text, "夜雨芭蕉", maxChars = 36)
        assertTrue(snippet.contains("夜雨芭蕉"))
        assertTrue(snippet.startsWith("…"))
        assertFalse(snippet.contains("\n"))
    }

    @Test
    fun highlightTermsSplitCleanly() {
        val terms = HistorySearchIndexer.extractHighlightTerms("西湖 龙井，茶馆")
        assertEquals(listOf("西湖", "龙井", "茶馆"), terms)
        assertNotNull(HistorySearchIndexer.buildFtsMatchQuery("西湖 龙井"))
    }
}
