package com.qiyi.companion

import com.qiyi.companion.data.backup.BackupCodec
import com.qiyi.companion.data.backup.BackupPayload
import com.qiyi.companion.data.db.ConversationEntity
import com.qiyi.companion.data.db.KnowledgeChunkEntity
import com.qiyi.companion.data.db.KnowledgeDocumentEntity
import com.qiyi.companion.data.db.MailDraftEntity
import com.qiyi.companion.data.db.MemoryEntity
import com.qiyi.companion.data.db.MemoryTripleEntity
import com.qiyi.companion.data.db.MessageEntity
import com.qiyi.companion.data.db.MusicTrackEntity
import com.qiyi.companion.data.db.PersonaEntity
import com.qiyi.companion.data.db.ScheduledTaskEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupCodecTest {

    @Test
    fun fullBackupRoundTripPreservesAllEntitiesAndExcludesSecrets() {
        val payload = BackupPayload(
            personas = listOf(PersonaEntity(id = "p1", name = "望舒", systemPrompt = "你是望舒", model = "deepseek-chat")),
            conversations = listOf(
                ConversationEntity(
                    id = "c1",
                    personaId = "p1",
                    title = "雅集群聊",
                    isGroup = true,
                    participantIds = "p1,p2",
                    contextSummary = "早期讨论摘要",
                    compactedUpToMessageId = 10L,
                    compactedAt = 1234L
                )
            ),
            messages = listOf(
                MessageEntity(
                    id = 10L,
                    conversationId = "c1",
                    role = "assistant",
                    content = "你好",
                    reasoning = "先想一下",
                    senderPersonaId = "p1",
                    senderName = "望舒",
                    stickerId = "leaf-wave",
                    citationsJson = """[{"index":1,"documentTitle":"茶谱","snippet":"龙井"}]""",
                    toolTrace = "调用 calculator"
                )
            ),
            knowledgeDocuments = listOf(KnowledgeDocumentEntity(id = "d1", title = "茶谱", sourceName = "tea.md", chunkCount = 1, charCount = 20)),
            knowledgeChunks = listOf(
                KnowledgeChunkEntity(
                    id = 1L,
                    documentId = "d1",
                    documentTitle = "茶谱",
                    chunkIndex = 0,
                    content = "龙井茶香气清雅",
                    embeddingJson = "0.10000,0.90000"
                )
            ),
            memories = listOf(MemoryEntity(id = "m1", category = "preference", content = "偏好夜雨主题", importance = 5)),
            memoryTriples = listOf(MemoryTripleEntity(id = "t1", subject = "我", predicate = "喜欢", objectValue = "龙井")),
            scheduledTasks = listOf(ScheduledTaskEntity(id = "s1", personaId = "p1", title = "晚安", prompt = "道晚安")),
            mailDrafts = listOf(MailDraftEntity(id = "md1", recipient = "a@b.com", subject = "问候", body = "近好")),
            musicTracks = listOf(
                MusicTrackEntity(
                    id = "tr1",
                    title = "高山流水",
                    artist = "古琴",
                    source = "local",
                    localPath = "/data/user/0/com.qiyi.companion/files/music_library/x.mp3",
                    isFavorite = true
                )
            )
        )

        val encoded = BackupCodec.encodeBackup(payload)
        assertTrue(encoded.contains("qiyi-android-backup"))
        assertFalse(encoded.contains("apiKey"))
        assertFalse(encoded.contains("/data/user/0/"))

        val decoded = BackupCodec.decodeBackup(encoded)
        assertEquals(1, decoded.personas.size)
        assertEquals("deepseek-chat", decoded.personas.first().model)
        assertEquals(true, decoded.conversations.first().isGroup)
        assertEquals("望舒", decoded.messages.first().senderName)
        assertEquals(10L, decoded.messages.first().id)
        assertEquals("leaf-wave", decoded.messages.first().stickerId)
        assertTrue(decoded.messages.first().citationsJson.contains("茶谱"))
        assertEquals("调用 calculator", decoded.messages.first().toolTrace)
        assertEquals("茶谱", decoded.knowledgeDocuments.first().title)
        assertEquals("0.10000,0.90000", decoded.knowledgeChunks.first().embeddingJson)
        assertEquals("偏好夜雨主题", decoded.memories.first().content)
        assertEquals(1, decoded.memoryTriples.size)
        assertEquals("晚安", decoded.scheduledTasks.first().title)
        assertEquals("问候", decoded.mailDrafts.first().subject)
        assertTrue(decoded.musicTracks.first().isFavorite)
        assertEquals("", decoded.musicTracks.first().localPath)
    }

    @Test
    fun remapConversationMessageReferencesPreservesCompactionAndBranchBoundaries() {
        val conv = ConversationEntity(
            id = "c1",
            personaId = "p1",
            title = "长对话",
            branchedFromMessageId = 15L,
            contextSummary = "摘要",
            compactedUpToMessageId = 20L,
            compactedAt = 999L
        )
        val remappedExact = BackupCodec.remapConversationMessageReferences(
            conv,
            mapOf(15L to 105L, 20L to 110L, 21L to 111L)
        )
        assertEquals(110L, remappedExact.compactedUpToMessageId)
        assertEquals("摘要", remappedExact.contextSummary)
        assertEquals(105L, remappedExact.branchedFromMessageId)

        // When exact boundary message was previously deleted, falls back to nearest earlier message
        val remappedFallback = BackupCodec.remapConversationMessageReferences(
            conv,
            mapOf(12L to 202L, 18L to 208L, 25L to 215L)
        )
        assertEquals(208L, remappedFallback.compactedUpToMessageId)
        assertEquals("摘要", remappedFallback.contextSummary)
        assertEquals(202L, remappedFallback.branchedFromMessageId)

        // When no messages remain <= boundary, clears summary safely
        val remappedEmpty = BackupCodec.remapConversationMessageReferences(conv, mapOf(30L to 300L))
        assertEquals(0L, remappedEmpty.compactedUpToMessageId)
        assertEquals("", remappedEmpty.contextSummary)
        assertNull(remappedEmpty.branchedFromMessageId)
    }

    @Test
    fun decodeSupportsLegacyV1BackupJson() {
        val legacyJson = """
            {
              "format": "qiyi-android-backup",
              "version": 1,
              "exportedAt": "2026-11-26T08:00:00.000Z",
              "personas": [{"id":"p1","name":"望舒","systemPrompt":"你是望舒"}],
              "conversations": [{"id":"c1","personaId":"p1","title":"旧对话"}],
              "messages": [{"id":5,"conversationId":"c1","role":"user","content":"早安"}],
              "knowledgeDocuments": [],
              "knowledgeChunks": [],
              "memories": []
            }
        """.trimIndent()
        val decoded = BackupCodec.decodeBackup(legacyJson)
        assertEquals(1, decoded.personas.size)
        assertEquals("早安", decoded.messages.first().content)
        assertEquals(0, decoded.memoryTriples.size)
    }

    @Test
    fun formatConversationMarkdownIncludesReasoningAndSpeakerNames() {
        val conv = ConversationEntity(id = "c1", personaId = "p1", title = "园林对谈", isGroup = true, participantIds = "p1,p2")
        val msgs = listOf(
            MessageEntity(id = 1, conversationId = "c1", role = "user", content = "今天怎么看？"),
            MessageEntity(id = 2, conversationId = "c1", role = "assistant", content = "循序渐进最好。", reasoning = "梳理节奏", senderName = "青岚")
        )

        val md = BackupCodec.formatConversationMarkdown(conv, msgs, "望舒")
        assertTrue(md.contains("# 园林对谈"))
        assertTrue(md.contains("多角色群聊"))
        assertTrue(md.contains("### 青岚"))
        assertTrue(md.contains("<summary>思考过程</summary>"))
        assertTrue(md.contains("循序渐进最好。"))
    }
}
