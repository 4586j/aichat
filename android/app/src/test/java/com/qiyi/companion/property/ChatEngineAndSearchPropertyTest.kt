@file:OptIn(io.kotest.common.ExperimentalKotest::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)
package com.qiyi.companion.property

import com.qiyi.companion.data.MessageWindow
import com.qiyi.companion.data.chat.ChatDraft
import com.qiyi.companion.data.chat.ChatDraftStore
import com.qiyi.companion.data.chat.MessageVersionLogic
import com.qiyi.companion.data.db.ChatDraftDao
import com.qiyi.companion.data.db.ChatDraftEntity
import com.qiyi.companion.data.db.MessageCounts
import com.qiyi.companion.data.db.MessageEntity
import com.qiyi.companion.data.db.MessageVersionEntity
import com.qiyi.companion.data.search.HistorySearchIndexer
import com.qiyi.companion.ui.theme.GardenMarkdownParser
import com.qiyi.companion.ui.theme.IncrementalMarkdownParser
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Property-based tests locking down every bug fixed across v1.6.2–v1.9.0+ in:
 * - ChatDraftStore (vault zero-disk persistence & scope migration)
 * - MessageVersionLogic (unique active version & boundary clamping)
 * - HistorySearchIndexer (FTS4 operator injection defense & CJK 2-gram coverage)
 * - MessageWindow.withTail (monotonic paging & anchored search preservation)
 * - IncrementalMarkdownParser (equivalence with full GardenMarkdownParser on arbitrary chunk splits)
 */
class ChatEngineAndSearchPropertyTest {

    private val cfg = PropTestConfig(iterations = 60, seed = 20261216L)

    private class FakeChatDraftDao : ChatDraftDao {
        val persisted = linkedMapOf<String, String>()
        override suspend fun listAll(): List<ChatDraftEntity> =
            persisted.entries.map { ChatDraftEntity(it.key, it.value) }
        override suspend fun upsert(draft: ChatDraftEntity) { persisted[draft.scope] = draft.body }
        override suspend fun delete(scope: String) { persisted.remove(scope) }
    }

    @Test
    fun vaultDraftsNeverHitDiskAndPublicDraftsMigrateCleanly() = runTest {
        val opArb = Arb.list(Arb.int(0, 4), 4..18)
        checkAll(cfg, opArb, Arb.string(1..40)) { ops, sampleText ->
            val dispatcher = StandardTestDispatcher(testScheduler)
            val storeScope = TestScope(dispatcher)
            val dao = FakeChatDraftDao()
            val store = ChatDraftStore(
                dao = dao,
                scope = storeScope,
                shouldPersist = { key -> !key.startsWith("vault-") && !key.startsWith("new:vault-") },
                onError = {}
            )
            storeScope.advanceUntilIdle()

            val vaultKey = "new:vault-persona-xly"
            val vaultConv = "vault-conv-1"
            val pubKey = "new:pub-1"
            val pubConv = "pub-conv-1"

            for ((idx, op) in ops.withIndex()) {
                when (op) {
                    0 -> store.update(vaultKey, ChatDraft(text = "密室草稿-$idx-$sampleText"))
                    1 -> store.move(vaultKey, vaultConv)
                    2 -> store.update(pubKey, ChatDraft(text = "公开草稿-$idx"))
                    3 -> store.move(pubKey, pubConv)
                    4 -> store.forgetMatching { it.startsWith("vault-") || it.startsWith("new:vault-") }
                }
            }
            store.flush()
            storeScope.advanceUntilIdle()

            // Invariant 1: ZERO vault draft keys ever persisted into Room DAO
            assertTrue(
                "Vault drafts must NEVER be persisted to Room: ${dao.persisted.keys}",
                dao.persisted.keys.none { it.startsWith("vault-") || it.startsWith("new:vault-") }
            )

            // Invariant 2: After lock forgetMatching, zero vault drafts remain in memory
            store.forgetMatching { it.startsWith("vault-") || it.startsWith("new:vault-") }
            assertEquals("", store[vaultKey].text)
            assertEquals("", store[vaultConv].text)

            // Invariant 3: committed preserves newly typed text while clearing already-sent text
            val sent = ChatDraft(text = "已发正文")
            store.update(pubConv, sent)
            store.committed(pubConv, pubConv, sent)
            assertEquals("", store[pubConv].text)

            store.update(pubConv, ChatDraft(text = "发送期间新打的字"))
            store.committed(pubConv, pubConv, sent)
            assertEquals("发送期间新打的字", store[pubConv].text)
        }
    }

    @Test
    fun messageVersionLogicPreservesUniqueActiveVersionAndMonotonicIndices() = runTest {
        val deltasArb = Arb.list(Arb.int(-4, 4), 1..15)
        checkAll(cfg, Arb.int(1, 6), deltasArb) { regenerations, deltas ->
            val original = MessageEntity(
                id = 100L,
                conversationId = "conv-1",
                role = "assistant",
                content = "初版回复",
                createdAt = 1_000L
            )
            var versions = mutableListOf<MessageVersionEntity>()
            var nextRowId = 1L

            repeat(regenerations) { r ->
                val toInsert = MessageVersionLogic.planAppendVersion(
                    originalMessage = original,
                    existingVersions = versions,
                    newContent = "第 ${r + 2} 版回复",
                    newReasoning = "",
                    newStickerId = "",
                    newCitationsJson = "",
                    newToolTrace = "",
                    nowMs = 2_000L + r
                )
                // Simulate DB clearing previous isActive before inserting new active row
                versions = versions.map { it.copy(isActive = false) }.toMutableList()
                toInsert.forEach { row ->
                    versions.add(row.copy(id = nextRowId++))
                }
                val indices = versions.map { it.versionIndex }
                assertEquals("versionIndex must be strictly increasing", indices.sorted().distinct(), indices)
                assertEquals("Exactly one version must be active", 1, versions.count { it.isActive })
            }

            // Total versions = 1 (original) + regenerations
            assertEquals(regenerations + 1, versions.size)
            val summary = MessageVersionLogic.summarizeByMessage(versions)[original.id]
            assertNotNull(summary)
            assertEquals(versions.size, summary!!.totalCount)
            assertEquals(versions.size, summary.activeOrdinal)

            // Apply arbitrary navigation deltas
            for (delta in deltas) {
                val beforeIdx = versions.indexOfFirst { it.isActive }
                val target = MessageVersionLogic.resolveTargetVersion(versions, delta)
                if (target == null) {
                    val expectedIdx = (beforeIdx + delta).coerceIn(0, versions.lastIndex)
                    assertEquals(beforeIdx, expectedIdx)
                } else {
                    versions = versions.map { it.copy(isActive = it.id == target.id) }.toMutableList()
                    assertEquals(1, versions.count { it.isActive })
                    val curSummary = MessageVersionLogic.summarizeByMessage(versions)[original.id]!!
                    assertTrue(curSummary.activeOrdinal in 1..curSummary.totalCount)
                }
            }
        }
    }

    @Test
    fun fts4IndexerSanitizesOperatorsAndCoversAllCjkBigrams() = runTest {
        val hostileArb = arbitrary {
            val pieces = listOf(
                "AND", "OR", "NOT", "NEAR", "\"quoted\"", "(paren)", "*wild*", "^caret",
                "DROP TABLE;", "海边烟花", "草莓蛋糕", "Kotlin_2026", "单", "  ", "---"
            )
            buildString {
                repeat(it.random.nextInt(1, 10)) { _ ->
                    append(pieces.random(it.random)).append(' ')
                }
            }
        }
        checkAll(cfg, hostileArb) { raw ->
            val matchQuery = HistorySearchIndexer.buildFtsMatchQuery(raw)
            if (matchQuery != null) {
                val parts = matchQuery.split(' ')
                assertTrue("Query tokens capped at 8", parts.size <= 8)
                for (tok in parts) {
                    assertFalse("No quotes in FTS query", tok.contains('"') || tok.contains('\''))
                    assertFalse("No parens in FTS query", tok.contains('(') || tok.contains(')'))
                    assertFalse("No reserved standalone keywords", tok.lowercase() in setOf("and", "or", "not", "near"))
                }
            }
            val snippet = HistorySearchIndexer.buildSnippet(raw, raw, maxChars = 40)
            assertTrue("Snippet bounded", snippet.length <= 44)
        }

        // CJK bigram coverage invariant
        val cjkPool = listOf('海', '边', '烟', '花', '草', '莓', '蛋', '糕', '栖', '忆', '晚', '安')
        val cjkTextArb = arbitrary {
            buildString { repeat(it.random.nextInt(2, 16)) { _ -> append(cjkPool.random(it.random)) } }
        }
        checkAll(cfg, cjkTextArb) { text ->
            val indexed = HistorySearchIndexer.buildIndexTokens(text).split(' ').toSet()
            for (i in 0 until text.length - 1) {
                val bigram = text.substring(i, i + 2)
                assertTrue("Indexed tokens must contain CJK bigram '$bigram'", bigram in indexed)
            }
        }
    }

    @Test
    fun messageWindowWithTailPreservesAnchoredSearchAndMonotonicIds() = runTest {
        checkAll(cfg, Arb.int(5, 30), Arb.int(0, 10), Arb.boolean()) { existingCount, addedCount, anchoredToLatest ->
            fun msg(id: Long) = MessageEntity(id = id, conversationId = "c1", role = "user", content = "m$id")

            val baseMessages = (1L..existingCount.toLong()).map(::msg)
            val baseWindow = MessageWindow(
                conversationId = "c1",
                messages = baseMessages,
                counts = MessageCounts(total = existingCount, compacted = 0),
                anchoredToLatest = anchoredToLatest
            )
            val tailStart = (existingCount - 3).coerceAtLeast(1)
            val newTotal = existingCount + addedCount
            val tailMessages = (tailStart.toLong()..newTotal.toLong()).map(::msg)
            val tailWindow = MessageWindow(
                conversationId = "c1",
                messages = tailMessages,
                counts = MessageCounts(total = newTotal, compacted = 0),
                anchoredToLatest = true
            )

            val merged = baseWindow.withTail(tailWindow)
            val ids = merged.messages.map { it.id }
            assertEquals("Merged message IDs must be strictly sorted & deduplicated", ids.sorted().distinct(), ids)
            assertEquals(newTotal, merged.counts.total)
            if (!anchoredToLatest) {
                assertEquals("Anchored search window must NOT jump away on tail refresh", baseMessages, merged.messages)
                assertFalse(merged.anchoredToLatest)
            } else {
                assertEquals((1L..newTotal.toLong()).toList(), ids)
            }
        }
    }

    @Test
    fun incrementalMarkdownParserMatchesFullParseForArbitraryStreamSplits() = runTest {
        val blockPool = listOf(
            "# 一级标题",
            "## 二级标题",
            "普通中文段落，含 **粗体** 与 `code`。",
            "> [!TIP] 提示\n> 第一行提示\n> 第二行提示",
            "```kotlin\nval a = 1\n\nval b = 2\n```",
            "| 列A | 列B |\n| :--- | ---: |\n| 1 | 2 |\n| 3 | 4 |",
            "- [x] 已完成\n- [ ] 待办",
            "---"
        )
        val docArb = Arb.list(Arb.element(blockPool), 2..7).let { listArb ->
            arbitrary { listArb.bind().joinToString("\n\n") }
        }
        val stepArb = Arb.int(3, 29)

        checkAll(cfg, docArb, stepArb) { fullDoc, step ->
            val inc = IncrementalMarkdownParser()
            var cursor = step
            while (cursor < fullDoc.length) {
                val prefix = fullDoc.substring(0, cursor)
                val streamed = inc.update(prefix, isStreaming = true)
                val expected = GardenMarkdownParser.parse(prefix)
                assertEquals("Mismatch at cursor=$cursor step=$step", expected, streamed)
                cursor += step
            }
            val finalBlocks = inc.update(fullDoc, isStreaming = false)
            assertEquals(GardenMarkdownParser.parse(fullDoc), finalBlocks)
        }
    }
}
