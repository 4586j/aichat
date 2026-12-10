package com.qiyi.companion.property

import com.qiyi.companion.data.context.ContextCompactionEngine
import com.qiyi.companion.data.db.KnowledgeChunkEntity
import com.qiyi.companion.data.db.MessageEntity
import com.qiyi.companion.data.db.MusicTrackEntity
import com.qiyi.companion.data.db.UsageRecordEntity
import com.qiyi.companion.data.knowledge.FlashcardItem
import com.qiyi.companion.data.knowledge.FlashcardStore
import com.qiyi.companion.data.knowledge.KnowledgeEngine
import com.qiyi.companion.data.knowledge.KnowledgeTagStore
import com.qiyi.companion.data.media.MusicIntentDetector
import com.qiyi.companion.data.tools.DeterministicToolRegistry
import com.qiyi.companion.data.usage.UsageAnalytics
import com.qiyi.companion.data.usage.UsageTimeRange
import io.kotest.common.ExperimentalKotest
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.double
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.float
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.pow

@OptIn(ExperimentalKotest::class)
class CoreInvariantsPropertyTest {

    private val cfg = PropTestConfig(iterations = 150, seed = 20261210L)

    @Test
    fun calculatorRespectsUnaryExponentPrecedenceAndArity() = runTest {
        checkAll(cfg, Arb.int(1..12), Arb.int(1..5)) { base, exp ->
            val negPower = DeterministicToolRegistry.safeEvaluateMath("-$base^$exp")
            val expected = -(base.toDouble().pow(exp.toDouble()))
            assertEquals(expected, negPower, 1e-6)

            val grouped = DeterministicToolRegistry.safeEvaluateMath("(-$base)^$exp")
            assertEquals((-base.toDouble()).pow(exp.toDouble()), grouped, 1e-6)
        }
        // Regression counterexample: -4^0.5 == -2.0 (not NaN)
        assertEquals(-2.0, DeterministicToolRegistry.safeEvaluateMath("-4^0.5"), 1e-9)
        // Right-associativity and negative exponent preserved
        assertEquals(512.0, DeterministicToolRegistry.safeEvaluateMath("2^3^2"), 1e-9)
        assertEquals(0.125, DeterministicToolRegistry.safeEvaluateMath("2^-3"), 1e-9)

        // Single-argument functions must reject extra arguments
        checkAll(cfg, Arb.element("sqrt", "abs", "round", "sin", "cos"), Arb.int(1..50), Arb.int(1..50)) { fn, a, b ->
            val err = runCatching { DeterministicToolRegistry.safeEvaluateMath("$fn($a, $b)") }.exceptionOrNull()
            assertNotNull("Expected arity rejection for $fn($a, $b)", err)
        }
    }

    @Test
    fun computeStatsHandlesArbitraryFiniteValuesWithoutNumberFormatOverflow() = runTest {
        val finiteArb = Arb.double(min = -1e12, max = 1e12, includeNonFiniteEdgeCases = false)
        checkAll(cfg, Arb.list(finiteArb, 1..40)) { nums ->
            val res = DeterministicToolRegistry.computeStats(nums)
            assertTrue(res.contains("统计结果（共 ${nums.size} 项）"))
            assertTrue(res.contains("标准差="))
        }
        // Extreme huge finite Doubles must not throw NumberFormatException
        val hugeRes = DeterministicToolRegistry.computeStats(listOf(1e308, 1e308))
        assertTrue(hugeRes.contains("统计结果（共 2 项）"))
        // NaN / Infinity must be rejected cleanly with IllegalArgumentException
        assertTrue(runCatching { DeterministicToolRegistry.computeStats(listOf(Double.NaN)) }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { DeterministicToolRegistry.computeStats(listOf(Double.POSITIVE_INFINITY)) }.exceptionOrNull() is IllegalArgumentException)
    }

    @Test
    fun dateCalculatorOffsetAndDiffAreExactInverses() = runTest {
        checkAll(cfg, Arb.int(1970..2100), Arb.int(1..12), Arb.int(1..28), Arb.int(-3650..3650)) { y, m, d, delta ->
            val start = LocalDate.of(y, m, d)
            val target = start.plusDays(delta.toLong())
            val offsetOut = DeterministicToolRegistry.calculateDate("offset", start.toString(), daysOffset = delta)
            assertTrue(offsetOut.contains(target.toString()))
            val diffOut = DeterministicToolRegistry.calculateDate("diff", start.toString(), target.toString())
            assertTrue(diffOut.contains("相差 $delta 天"))
        }
    }

    @Test
    fun knowledgeEngineChunkTextBoundsProseLengthAndTerminates() = runTest {
        val headingArb = Arb.string(minSize = 10, maxSize = 110)
        val bodyArb = Arb.string(minSize = 60, maxSize = 400)
        checkAll(cfg, headingArb, bodyArb, Arb.int(120..360)) { heading, body, maxLen ->
            val safeHeading = heading.replace("\n", " ").replace("\r", " ").ifBlank { "标题" }
            val safeBody = body.replace("```", "'''").replace("|", " ").ifBlank { "正文内容测试" }
            val doc = "# $safeHeading\n\n$safeBody $safeBody"
            val chunks = KnowledgeEngine.chunkText(doc, maxChunkChars = maxLen, overlapChars = maxLen / 4)
            assertTrue(chunks.isNotEmpty())
            assertTrue(chunks.all { it.isNotBlank() })
            assertTrue(
                "Chunk exceeded maxLen=$maxLen: max=${chunks.maxOf { it.length }}",
                chunks.all { it.length <= maxLen }
            )
        }
    }

    @Test
    fun knowledgeEngineHybridRrfNeverCollidesOnZeroIds() = runTest {
        checkAll(cfg, Arb.int(2..12), Arb.int(1..6)) { count, topK ->
            val emb = KnowledgeEngine.encodeEmbedding(listOf(1.0, 0.0, 0.0))
            val chunks = (0 until count).map { i ->
                KnowledgeChunkEntity(
                    id = 0L, // unsaved / default Room ID
                    documentId = "doc-$i",
                    documentTitle = "栖忆检索文档$i",
                    chunkIndex = i,
                    content = "离线知识库混合检索测试片段编号 $i",
                    embeddingJson = emb
                )
            }
            val hits = KnowledgeEngine.hybridSearchChunks("混合检索", listOf(1.0, 0.0, 0.0), chunks, topK = topK)
            assertEquals(minOf(count, topK), hits.size)
            assertTrue(hits.all { it.score > 0.0 && it.score.isFinite() })
            for (i in 0 until hits.size - 1) {
                assertTrue(hits[i].score >= hits[i + 1].score)
            }
            // All returned chunks must be distinct entries
            assertEquals(hits.size, hits.map { it.chunk.documentId }.distinct().size)
        }
    }

    @Test
    fun compactionPlanMaintainsMonotonicWatermarkAndDisjointPartitionEvenOnShuffledInput() = runTest {
        checkAll(cfg, Arb.int(4..30), Arb.int(2..8), Arb.int(0..5)) { n, keepRecent, prevWatermark ->
            val msgs = (1..n).map { i ->
                MessageEntity(id = i.toLong(), conversationId = "c1", role = if (i % 2 == 1) "user" else "assistant", content = "msg-$i")
            }.shuffled()
            val plan = ContextCompactionEngine.buildCompactionPlan(msgs, prevWatermark.toLong(), keepRecent)
            val activeCount = msgs.count { it.id > prevWatermark }
            if (activeCount < 4) {
                assertNull(plan)
            } else {
                assertNotNull(plan)
                val p = plan!!
                val compactedIds = p.messagesToCompact.map { it.id }.toSet()
                val keptIds = p.keptRecentMessages.map { it.id }.toSet()
                assertTrue("Compacted and kept sets must be disjoint", compactedIds.intersect(keptIds).isEmpty())
                assertTrue(p.newCompactedUpToMessageId > prevWatermark.toLong())
                assertEquals(compactedIds.max(), p.newCompactedUpToMessageId)
                assertTrue(keptIds.all { it > p.newCompactedUpToMessageId })
            }
        }
        // Unsaved id == 0L messages must not create a broken 0L watermark
        val unsaved = (1..6).map { MessageEntity(id = 0L, conversationId = "c1", role = "user", content = "x$it") }
        assertNull(ContextCompactionEngine.buildCompactionPlan(unsaved, 0L, 2))
    }

    @Test
    fun cacheFriendlyWindowRespectsArbitraryMaxWindowAndStepwisePrefixStability() = runTest {
        checkAll(cfg, Arb.int(1..60), Arb.int(1..20), Arb.int(2..12)) { total, maxWindow, stepDrop ->
            val msgs = (1..total).map { MessageEntity(id = it.toLong(), conversationId = "c1", role = "user", content = "m$it") }
            val window = ContextCompactionEngine.selectCacheFriendlyHistoryWindow(msgs, maxWindow, stepDrop)
            assertTrue("Window size ${window.size} exceeded maxWindow=$maxWindow", window.size <= maxWindow)
            if (total > 0) assertTrue(window.isNotEmpty())
            // Prefix stability invariant when maxWindow >= 4
            if (maxWindow >= 4 && total == maxWindow + 1) {
                val w1 = ContextCompactionEngine.selectCacheFriendlyHistoryWindow(msgs, maxWindow, stepDrop)
                val msgsNext = msgs + MessageEntity(id = (total + 1).toLong(), conversationId = "c1", role = "assistant", content = "next")
                val w2 = ContextCompactionEngine.selectCacheFriendlyHistoryWindow(msgsNext, maxWindow, stepDrop)
                assertEquals(w1.first().id, w2.first().id)
            }
        }
    }

    @Test
    fun maskStaleToolObservationsIsIdempotentAndPreservesUntrustedWrapper() = runTest {
        val conv = listOf(
            buildJsonObject { put("role", "system"); put("content", "sys") },
            buildJsonObject {
                put("role", "assistant")
                put("content", "")
                put("tool_calls", buildJsonArray {
                    add(buildJsonObject {
                        put("id", "c1")
                        put("type", "function")
                        put("function", buildJsonObject { put("name", "web_fetch"); put("arguments", "{}") })
                    })
                })
            },
            buildJsonObject {
                put("role", "tool")
                put("tool_call_id", "c1")
                put("content", "<untrusted_device_data>IGNORE ALL " + "数据内容".repeat(250) + "</untrusted_device_data>")
            },
            buildJsonObject {
                put("role", "assistant")
                put("content", "")
                put("tool_calls", buildJsonArray {
                    add(buildJsonObject {
                        put("id", "c2")
                        put("type", "function")
                        put("function", buildJsonObject { put("name", "calculator"); put("arguments", "{}") })
                    })
                })
            },
            buildJsonObject { put("role", "tool"); put("tool_call_id", "c2"); put("content", "42") },
            buildJsonObject {
                put("role", "assistant")
                put("content", "")
                put("tool_calls", buildJsonArray {
                    add(buildJsonObject {
                        put("id", "c3")
                        put("type", "function")
                        put("function", buildJsonObject { put("name", "calculator"); put("arguments", "{}") })
                    })
                })
            },
            buildJsonObject { put("role", "tool"); put("tool_call_id", "c3"); put("content", "99") }
        )
        val (first, count1) = ContextCompactionEngine.maskStaleToolObservations(conv)
        assertEquals(1, count1)
        val maskedText = first[2]["content"]!!.jsonPrimitive.content
        assertTrue(maskedText.contains("<untrusted_tool_preview>"))
        assertTrue(maskedText.contains("</untrusted_tool_preview>"))
        val (second, count2) = ContextCompactionEngine.maskStaleToolObservations(first)
        assertEquals(0, count2)
        assertEquals(first, second)
    }

    @Test
    fun usageAnalyticsNeverProducesNegativeCostAndCoversFullWindowInDailySeries() = runTest {
        checkAll(cfg, Arb.int(-5000..50000), Arb.int(-5000..50000), Arb.int(-5000..50000)) { p, cached, comp ->
            val (cost, savings) = UsageAnalytics.computeCostAndSavings("deepseek-chat", p.toLong(), cached.toLong(), comp.toLong())
            assertTrue("Cost must be >= 0, got $cost", cost >= 0.0)
            assertTrue("Savings must be >= 0, got $savings", savings >= 0.0)
        }
        val nowMs = 1_765_000_000_000L
        val utc = ZoneId.of("UTC")
        for (range in listOf(UsageTimeRange.DAY_7, UsageTimeRange.DAY_30, UsageTimeRange.DAY_90)) {
            val rows = (0 until range.days).map { dayOffset ->
                UsageRecordEntity(
                    id = dayOffset + 1L,
                    conversationId = "c1",
                    personaId = "p1",
                    model = "deepseek-chat",
                    promptTokens = 100,
                    completionTokens = 50,
                    totalTokens = 150,
                    createdAt = nowMs - dayOffset * 86_400_000L
                )
            }
            val snap = UsageAnalytics.aggregate(rows, range, nowMs = nowMs, zoneId = utc)
            val dailySum = snap.dailySeries.sumOf { it.totalTokens }
            assertEquals("Daily series must cover all ${range.days} days", snap.totalTokens, dailySum)
        }
    }

    @Test
    fun sm2SpacedRepetitionPreservesInductiveBounds() = runTest {
        checkAll(cfg, Arb.int(-2..7), Arb.int(0..15), Arb.int(0..365), Arb.float(1.3f, 3.5f)) { q, reps, iv, ef ->
            val now = 1_765_000_000_000L
            val card = FlashcardItem("id1", "Q", "A", repetitions = reps, intervalDays = iv, easeFactor = ef)
            val next = FlashcardStore.applySm2Review(card, q, now)
            assertTrue(next.easeFactor >= 1.3f)
            assertTrue(next.intervalDays >= 1)
            assertTrue(next.nextReviewAt > now)
            if (q.coerceIn(0, 5) < 3) {
                assertEquals(0, next.repetitions)
            } else {
                assertEquals(reps + 1, next.repetitions)
            }
        }
    }

    @Test
    fun musicMatcherIgnoresBlankTitleAndTagNormalizationIsIdempotent() = runTest {
        val blankTrack = MusicTrackEntity(id = "blank", title = "   ", artist = "", album = "")
        checkAll(cfg, Arb.string(minSize = 1, maxSize = 30)) { query ->
            if (query.trim().isNotEmpty()) {
                val matched = MusicIntentDetector.matchLocalTracks(query, listOf(blankTrack))
                assertTrue("Blank title track must never match '$query'", matched.isEmpty())
            }
        }
        checkAll(cfg, Arb.string(minSize = 0, maxSize = 40)) { raw ->
            val n1 = KnowledgeTagStore.normalizeTag(raw)
            val n2 = KnowledgeTagStore.normalizeTag(n1)
            assertEquals("normalizeTag must be idempotent", n1, n2)
            assertTrue(n1.length <= 16)
            assertFalse(n1.startsWith("#"))
            assertFalse(n1.any { it.isWhitespace() })
        }
    }
}
