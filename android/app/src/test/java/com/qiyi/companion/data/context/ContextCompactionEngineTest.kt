package com.qiyi.companion.data.context

import com.qiyi.companion.data.db.ConversationEntity
import com.qiyi.companion.data.db.MessageEntity
import com.qiyi.companion.data.db.PersonaEntity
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

class ContextCompactionEngineTest {

    private val testPersona = PersonaEntity(
        id = "p1",
        name = "望舒",
        systemPrompt = "你是望舒，温和简洁的个人伴侣。",
        tone = "温和"
    )

    @Test
    fun `infers context window limits by model family and respects override`() {
        assertEquals(1_000_000, ContextCompactionEngine.inferContextWindowTokens("gemini-2.5-flash"))
        assertEquals(200_000, ContextCompactionEngine.inferContextWindowTokens("claude-3.7-sonnet"))
        assertEquals(128_000, ContextCompactionEngine.inferContextWindowTokens("gpt-4o"))
        assertEquals(64_000, ContextCompactionEngine.inferContextWindowTokens("deepseek-chat"))
        assertEquals(32_000, ContextCompactionEngine.inferContextWindowTokens("gpt-4o", overrideLimit = 32_000))
    }

    @Test
    fun `buildCompactionPlan preserves recent messages and folds older turns`() {
        val msgs = (1L..8L).map { idx ->
            MessageEntity(
                id = idx,
                conversationId = "c1",
                role = if (idx % 2L == 1L) "user" else "assistant",
                content = "第 $idx 条测试消息内容，包含讨论细节。"
            )
        }
        val plan = ContextCompactionEngine.buildCompactionPlan(
            allMessages = msgs,
            currentCompactedUpToId = 0L,
            keepRecentCount = 4
        )
        assertNotNull(plan)
        assertEquals(4, plan!!.messagesToCompact.size)
        assertEquals(4, plan.keptRecentMessages.size)
        assertEquals(4L, plan.newCompactedUpToMessageId)
        assertTrue(plan.tokensBeforeCompact > 0)

        // Too few remaining messages after compaction should return null
        val secondPlan = ContextCompactionEngine.buildCompactionPlan(
            allMessages = msgs,
            currentCompactedUpToId = 6L,
            keepRecentCount = 4
        )
        assertNull(secondPlan)
    }

    @Test
    fun `calculateSnapshot separates compacted summary from active messages`() {
        val msgs = (1L..6L).map { idx ->
            MessageEntity(
                id = idx,
                conversationId = "c1",
                role = if (idx % 2L == 1L) "user" else "assistant",
                content = "这是第 $idx 条较长的对话内容，用来估算上下文占用量。"
            )
        }
        val uncompactedConv = ConversationEntity(id = "c1", personaId = "p1", title = "测试")
        val before = ContextCompactionEngine.calculateSnapshot(
            persona = testPersona,
            conversation = uncompactedConv,
            messages = msgs,
            effectiveModel = "deepseek-chat"
        )
        assertFalse(before.hasCompaction)
        assertEquals(6, before.activeMessageCount)
        assertEquals(0, before.compactedMessageCount)
        assertTrue(before.canCompact)

        val compactedConv = uncompactedConv.copy(
            contextSummary = "- 讨论了前端架构与测试方案。",
            compactedUpToMessageId = 4L,
            compactedAt = 123456L
        )
        val after = ContextCompactionEngine.calculateSnapshot(
            persona = testPersona,
            conversation = compactedConv,
            messages = msgs,
            effectiveModel = "deepseek-chat"
        )
        assertTrue(after.hasCompaction)
        assertEquals(2, after.activeMessageCount)
        assertEquals(4, after.compactedMessageCount)
        assertTrue(after.summaryTokens > 0)
        assertTrue(after.activeHistoryTokens < before.activeHistoryTokens)
    }

    @Test
    fun `local fallback summary redacts raw attachment blocks and merges previous summary`() {
        val msgs = listOf(
            MessageEntity(
                id = 1L,
                conversationId = "c1",
                role = "user",
                content = "帮我看文档\n<user_attachment name=\"a.txt\">\n很长的附件正文内容\n</user_attachment>"
            ),
            MessageEntity(
                id = 2L,
                conversationId = "c1",
                role = "assistant",
                content = "好的，我整理了核心要点。"
            )
        )
        val summary = ContextCompactionEngine.buildLocalFallbackSummary(
            existingSummary = "- 之前已确定采用本地离线方案。",
            messagesToCompact = msgs,
            defaultPersonaName = "望舒"
        )
        assertTrue(summary.contains("之前已确定采用本地离线方案"))
        assertTrue(summary.contains("[附带文本附件]"))
        assertFalse(summary.contains("很长的附件正文内容"))
        assertTrue(summary.contains("望舒"))
    }

    @Test
    fun `shouldAutoCompact triggers on token pressure, provider prompt tokens, or 36-message window boundary`() {
        val lowSnap = ContextUsageSnapshot(
            windowLimitTokens = 10_000,
            systemTokens = 500,
            activeHistoryTokens = 2_000,
            activeMessageCount = 10
        )
        // Disabled returns null even when critical
        assertNull(
            ContextCompactionEngine.shouldAutoCompact(
                snapshot = lowSnap.copy(activeHistoryTokens = 8_500),
                uncompactedMessageCount = 12,
                autoCompactEnabled = false
            )
        )
        // Too few messages (< 8) returns null
        assertNull(
            ContextCompactionEngine.shouldAutoCompact(
                snapshot = lowSnap.copy(activeHistoryTokens = 8_500),
                uncompactedMessageCount = 6,
                autoCompactEnabled = true
            )
        )
        // Normal pressure and < 36 messages returns null
        assertNull(
            ContextCompactionEngine.shouldAutoCompact(
                snapshot = lowSnap,
                uncompactedMessageCount = 12,
                autoCompactEnabled = true
            )
        )
        // Local estimated usage >= 75% triggers TOKEN_THRESHOLD
        val tokDecision = ContextCompactionEngine.shouldAutoCompact(
            snapshot = lowSnap.copy(activeHistoryTokens = 7_200),
            uncompactedMessageCount = 12,
            autoCompactEnabled = true
        )
        assertNotNull(tokDecision)
        assertEquals(AutoCompactReason.TOKEN_THRESHOLD, tokDecision!!.reason)
        assertEquals(ContextCompactionEngine.AUTO_COMPACT_KEEP_RECENT, tokDecision.keepRecentCount)

        // Real provider prompt tokens >= 75% also triggers TOKEN_THRESHOLD
        val providerDecision = ContextCompactionEngine.shouldAutoCompact(
            snapshot = lowSnap.copy(lastProviderPromptTokens = 7_800),
            uncompactedMessageCount = 12,
            autoCompactEnabled = true
        )
        assertNotNull(providerDecision)
        assertEquals(AutoCompactReason.TOKEN_THRESHOLD, providerDecision!!.reason)

        // Reaching 36 uncompacted messages triggers WINDOW_BOUNDARY before sliding window drops old turns
        val windowDecision = ContextCompactionEngine.shouldAutoCompact(
            snapshot = lowSnap,
            uncompactedMessageCount = ContextCompactionEngine.MAX_ACTIVE_HISTORY_MESSAGES,
            autoCompactEnabled = true
        )
        assertNotNull(windowDecision)
        assertEquals(AutoCompactReason.WINDOW_BOUNDARY, windowDecision!!.reason)
    }

    @Test
    fun `maskStaleToolObservations folds bulky old tool outputs while keeping recent 2 rounds and plan tools verbatim`() {
        fun assistantToolCall(callId: String, fnName: String) = buildJsonObject {
            put("role", "assistant")
            put("content", "")
            put("tool_calls", buildJsonArray {
                add(buildJsonObject {
                    put("id", callId)
                    put("type", "function")
                    put("function", buildJsonObject {
                        put("name", fnName)
                        put("arguments", "{}")
                    })
                })
            })
        }

        fun toolResult(callId: String, body: String) = buildJsonObject {
            put("role", "tool")
            put("tool_call_id", callId)
            put("content", body)
        }

        val bigHtml = "<html><body>" + "账单助手源码内容".repeat(150) + "</body></html>"
        val bigPlan = "任务清单：" + "步骤详情".repeat(200)
        val conversation = listOf(
            buildJsonObject { put("role", "system"); put("content", "sys") },
            buildJsonObject { put("role", "user"); put("content", "帮我完善账单助手") },
            // Round 1 (old -> should mask bigHtml, preserve plan_create)
            assistantToolCall("c1", "workshop_get_asset"),
            toolResult("c1", bigHtml),
            assistantToolCall("c2", "plan_create"),
            toolResult("c2", bigPlan),
            // Round 3 (recent #2 -> keep verbatim)
            assistantToolCall("c3", "web_search"),
            toolResult("c3", bigHtml),
            // Round 4 (recent #1 -> keep verbatim)
            assistantToolCall("c4", "workshop_update_miniapp"),
            toolResult("c4", "已更新成功")
        )

        val (masked, count) = ContextCompactionEngine.maskStaleToolObservations(conversation)
        assertEquals(1, count)

        val c1Content = masked[3]["content"]!!.jsonPrimitive.content
        assertTrue(c1Content.startsWith("[早期工具输出已微压缩：workshop_get_asset"))
        assertTrue(c1Content.contains("原长 ${bigHtml.length} 字"))

        // plan_create must NOT be masked even though it is old & long
        assertEquals(bigPlan, masked[5]["content"]!!.jsonPrimitive.content)

        // Recent 2 tool rounds must stay verbatim
        assertEquals(bigHtml, masked[7]["content"]!!.jsonPrimitive.content)
        assertEquals("已更新成功", masked[9]["content"]!!.jsonPrimitive.content)

        // Re-running on already masked list is idempotent (0 newly masked)
        val (_, secondCount) = ContextCompactionEngine.maskStaleToolObservations(masked)
        assertEquals(0, secondCount)
    }

    @Test
    fun `buildCompactionPrompt uses structured handoff sections and redacts raw attachment blobs`() {
        val msgs = listOf(
            MessageEntity(
                id = 1L,
                conversationId = "c1",
                role = "user",
                content = "请修改账单助手\n<user_attachment name=\"spec.md\">\n超长附件原文\n</user_attachment>"
            )
        )
        val prompt = ContextCompactionEngine.buildCompactionPrompt(
            existingSummary = "旧摘要内容",
            messagesToCompact = msgs,
            defaultPersonaName = "望舒"
        )
        assertEquals(2, prompt.size)
        assertTrue(prompt[0].content.contains("核心目标与当前进展"))
        assertTrue(prompt[0].content.contains("用户偏好、约束与避坑项"))
        assertTrue(prompt[1].content.contains("[附带文本附件]"))
        assertFalse(prompt[1].content.contains("超长附件原文"))
    }
}
