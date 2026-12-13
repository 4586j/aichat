package com.qiyi.companion

import com.qiyi.companion.data.chat.MessageVersionLogic
import com.qiyi.companion.data.db.MessageEntity
import com.qiyi.companion.data.db.MessageVersionEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageVersionLogicTest {

    @Test
    fun firstRegenerationArchivesOriginalAsV1AndActivatesV2() {
        val original = MessageEntity(
            id = 42L,
            conversationId = "c1",
            role = "assistant",
            content = "第一版回答",
            reasoning = "第一版思考",
            createdAt = 1000L
        )
        val planned = MessageVersionLogic.planAppendVersion(
            originalMessage = original,
            existingVersions = emptyList(),
            newContent = "第二版回答",
            newReasoning = "第二版思考",
            newStickerId = "tea",
            newCitationsJson = "",
            newToolTrace = "",
            nowMs = 2000L
        )
        assertEquals(2, planned.size)
        assertEquals(1, planned[0].versionIndex)
        assertEquals("第一版回答", planned[0].content)
        assertFalse(planned[0].isActive)
        assertEquals(2, planned[1].versionIndex)
        assertEquals("第二版回答", planned[1].content)
        assertTrue(planned[1].isActive)
    }

    @Test
    fun subsequentRegenerationAppendsNextVersionWithoutDuplicatingV1() {
        val original = MessageEntity(id = 42L, conversationId = "c1", role = "assistant", content = "第二版")
        val existing = listOf(
            MessageVersionEntity(id = 1, messageId = 42L, conversationId = "c1", versionIndex = 1, content = "第一版", isActive = false),
            MessageVersionEntity(id = 2, messageId = 42L, conversationId = "c1", versionIndex = 2, content = "第二版", isActive = true)
        )
        val planned = MessageVersionLogic.planAppendVersion(
            originalMessage = original,
            existingVersions = existing,
            newContent = "第三版",
            newReasoning = "",
            newStickerId = "",
            newCitationsJson = "",
            newToolTrace = ""
        )
        assertEquals(1, planned.size)
        assertEquals(3, planned.single().versionIndex)
        assertEquals("第三版", planned.single().content)
        assertTrue(planned.single().isActive)
    }

    @Test
    fun resolveTargetVersionClampsAtBoundsAndSummarizesCorrectly() {
        val versions = listOf(
            MessageVersionEntity(id = 10, messageId = 7L, conversationId = "c1", versionIndex = 1, content = "v1", isActive = false),
            MessageVersionEntity(id = 11, messageId = 7L, conversationId = "c1", versionIndex = 2, content = "v2", isActive = true),
            MessageVersionEntity(id = 12, messageId = 7L, conversationId = "c1", versionIndex = 3, content = "v3", isActive = false)
        )
        val summary = MessageVersionLogic.summarizeByMessage(versions)
        assertEquals(2, summary[7L]?.activeOrdinal)
        assertEquals(3, summary[7L]?.totalCount)

        assertEquals(10L, MessageVersionLogic.resolveTargetVersion(versions, -1)?.id)
        assertEquals(12L, MessageVersionLogic.resolveTargetVersion(versions, +1)?.id)

        val atFirst = versions.map { it.copy(isActive = it.id == 10L) }
        assertNull(MessageVersionLogic.resolveTargetVersion(atFirst, -1))
        val atLast = versions.map { it.copy(isActive = it.id == 12L) }
        assertNull(MessageVersionLogic.resolveTargetVersion(atLast, +1))
    }
}
