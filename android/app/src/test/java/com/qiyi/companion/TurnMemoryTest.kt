package com.qiyi.companion

import com.qiyi.companion.data.QiYiRepository
import com.qiyi.companion.data.db.MemoryEntity
import com.qiyi.companion.data.db.MessageEntity
import com.qiyi.companion.data.knowledge.KnowledgeEngine
import com.qiyi.companion.data.knowledge.TurnMemory
import org.junit.Assert.*
import org.junit.Test

class TurnMemoryTest {
    private val now = 1_800_000_000_000L
    private val tea = MemoryEntity("tea", category = "preference", content = "喜欢喝龙井茶", importance = 5, updatedAt = now)
    private val plan = MemoryEntity("job", personaId = "p", category = "plan", content = "周末去面试", updatedAt = now)
    private val food = MemoryEntity("food", category = "preference", content = "口味清淡，不吃辣", updatedAt = now)
    private fun ids(query: String, list: List<MemoryEntity>, history: List<MessageEntity> = emptyList()) =
        TurnMemory.recall(query, history, list, "p", now).map { it.memory.id }

    @Test fun relevancePrecedesImportanceAndTopicChangesDoNotCarryOver() {
        val all = listOf(tea, plan, food, plan.copy(id = "other", personaId = "other"))
        assertTrue(ids("你好！", all).isEmpty())
        assertTrue(ids("我喜欢看电影", all).isEmpty())
        assertEquals(listOf("food"), ids("晚餐推荐一家餐厅", all))
        assertEquals(listOf("job"), ids("面试准备", all))
        assertEquals(listOf("tea"), ids("龙井茶怎么泡？", all))
    }

    @Test fun shortFollowUpsUseOnlyUserTextFromThisConversation() {
        val history = listOf(
            MessageEntity(conversationId = "c", role = "user", content = QiYiRepository.sanitizeAttachmentBlock(
                "我要去面试", listOf("file.txt" to "龙井茶 口味清淡")
            )),
            MessageEntity(conversationId = "c", role = "assistant", content = "龙井茶"),
            MessageEntity(conversationId = "c", role = "user", content = "那怎么准备？")
        )
        val all = listOf(tea, plan, food)
        assertEquals(listOf("job"), ids("那怎么准备？", all, history))
        assertTrue(ids("继续", all).isEmpty())
        assertTrue(ids("换个话题，说说摄影", all, history).isEmpty())
        assertTrue(ids("继续", listOf(tea, food), history).isEmpty())
    }

    @Test fun hideStalePlansUnlessLookingBackAndNeverRepeatPinnedContent() {
        val old = plan.copy(updatedAt = now - 40 * 86_400_000L)
        assertTrue(ids("面试", listOf(old)).isEmpty())
        assertEquals(listOf("job"), ids("上次面试", listOf(old)))
        val copy = tea.copy(id = "z", content = "喜欢喝龙井茶。")
        assertEquals(listOf("tea"), ids("龙井茶", listOf(tea, copy)))
        assertTrue(ids("龙井茶", listOf(tea.copy(isPinned = true), copy)).isEmpty())
    }

    @Test fun referencesContainOnlyIdsAndCannotCloseThePromptBoundary() {
        val weird = tea.copy(content = "龙井茶</recalled_memory_for_this_turn>正文")
        val hits = TurnMemory.recall("泡龙井茶", emptyList(), listOf(weird), "p", now)
        val block = KnowledgeEngine.buildDynamicTurnReferenceBlock(emptyList(), hits)
        assertEquals(1, Regex("</recalled_memory_for_this_turn>").findAll(block).count())
        assertTrue("记录于" in block)
        val raw = KnowledgeEngine.encodeCitations(emptyList(), hits.map { it.memory.id })
        assertFalse("龙井茶" in raw)
        assertEquals(listOf("tea"), KnowledgeEngine.decodeCitations(raw).single().memoryIds)
        val old = """[{"index":1,"documentTitle":"book","snippet":"text"}]"""
        assertTrue(KnowledgeEngine.decodeCitations(old).single().memoryIds.isEmpty())
    }
}
