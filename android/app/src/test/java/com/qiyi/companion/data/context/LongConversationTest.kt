package com.qiyi.companion.data.context

import com.qiyi.companion.data.MessageWindow
import com.qiyi.companion.data.db.ConversationEntity
import com.qiyi.companion.data.db.MessageCounts
import com.qiyi.companion.data.db.MessageEntity
import org.junit.Assert.*
import org.junit.Test

class LongConversationTest {
    @Test fun tenThousandMessagesKeepTheSameContextOnEveryPage() {
        val all = (1L..10000L).map {
            MessageEntity(id = it, conversationId = "c", role = "user", content = "第 $it 条消息")
        }
        for (boundary in listOf(0, 7001, 9951, 9963, 9964, 9998, 10000)) {
            val conv = ConversationEntity("c", "p", "聊天", compactedUpToMessageId = boundary.toLong(),
                contextSummary = if (boundary > 0) "摘要" else "")
            val reference = ContextCompactionEngine.calculateSnapshot(null, conv, all, "test")
            for (limit in listOf(50, 100, 500)) {
                val page = MessageWindow("c", all.takeLast(limit), MessageCounts(all.size, boundary))
                assertTrue(page.hasEarlier)
                assertEquals(reference, ContextCompactionEngine.calculateSnapshot(
                    null, conv, page.messages.takeLast(36), "test",
                    totalCount = page.counts.total, compactedTotal = page.counts.compacted
                ))
            }
        }
    }

    @Test fun prependedPagesStayInPlaceWhenAnotherMessageArrives() {
        val rows = (1L..151L).map { MessageEntity(id = it, conversationId = "c", role = "user", content = "m$it") }
        val history = MessageWindow("c", rows.subList(50, 150), MessageCounts(150, 0))
        val tail = MessageWindow("c", rows.takeLast(50), MessageCounts(151, 0))
        assertEquals(rows.drop(50), history.withTail(tail).messages)
        val other = tail.copy(conversationId = "other")
        assertEquals(other, history.withTail(other))
        val edited = MessageWindow("c", rows.take(10), MessageCounts(10, 0))
        assertEquals(edited, history.withTail(edited))
    }

    @Test fun queryLimitPreservesStepwisePrefixBoundaries() {
        for (n in 0..10000) {
            val dropped = if (n <= 36) 0 else ((n - 36 + 11) / 12) * 12
            assertEquals(n - dropped, ContextCompactionEngine.historyWindowSize(n))
        }
    }

    @Test fun jumpedHistoricalWindowStaysAnchoredWhenNewTailMessagesArrive() {
        val rows = (1L..500L).map { MessageEntity(id = it, conversationId = "c", role = "user", content = "m$it") }
        val jumped = MessageWindow(
            conversationId = "c",
            messages = rows.subList(99, 150),
            counts = MessageCounts(500, 0),
            anchoredToLatest = false,
            hasEarlierOverride = true
        )
        assertTrue(jumped.hasEarlier)
        assertTrue(jumped.hasNewer)

        val liveTail = MessageWindow(
            conversationId = "c",
            messages = rows.takeLast(50),
            counts = MessageCounts(501, 0)
        )
        val merged = jumped.withTail(liveTail)
        assertEquals(jumped.messages, merged.messages)
        assertEquals(501, merged.counts.total)
        assertTrue(merged.hasNewer)
    }
}
