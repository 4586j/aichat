package com.qiyi.companion.property

import com.qiyi.companion.data.backup.BackupCodec
import com.qiyi.companion.data.backup.BackupPayload
import com.qiyi.companion.data.db.ConversationEntity
import com.qiyi.companion.data.db.MessageEntity
import com.qiyi.companion.data.db.PersonaEntity
import com.qiyi.companion.data.extensions.SkillMarkdownCodec
import com.qiyi.companion.data.workshop.QiYiPackCodec
import io.kotest.common.ExperimentalKotest
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@OptIn(ExperimentalKotest::class)
class BackupAndPersistencePropertyTest {

    private val cfg = PropTestConfig(iterations = 40, seed = 20261212L)

    @Test
    fun plaintextBackupMentioningEncryptedFormatIsNeverMisclassified() = runTest {
        checkAll(cfg, Arb.string(minSize = 1, maxSize = 80)) { extra ->
            val payload = BackupPayload(
                personas = listOf(PersonaEntity("p1", "栖忆", systemPrompt = "prompt")),
                conversations = listOf(ConversationEntity("c1", "p1", "关于加密备份")),
                messages = listOf(
                    MessageEntity(
                        id = 1L,
                        conversationId = "c1",
                        role = "user",
                        content = "讨论格式 \"${BackupCodec.ENCRYPTED_FORMAT_NAME}\" $extra"
                    )
                ),
                knowledgeDocuments = emptyList(),
                knowledgeChunks = emptyList(),
                memories = emptyList()
            )
            val plainJson = BackupCodec.encodeBackup(payload)
            assertFalse("Plaintext backup must NOT be classified as encrypted", BackupCodec.isEncryptedBackup(plainJson))
            val decoded = BackupCodec.decodeBackup(plainJson)
            assertEquals(1, decoded.messages.size)
            assertTrue(decoded.messages.first().content.contains(BackupCodec.ENCRYPTED_FORMAT_NAME))
        }
    }

    @Test
    fun encryptedBackupRoundTripsAndMalformedEnvelopesFailCleanly() = runTest {
        val fastCfg = PropTestConfig(iterations = 8, seed = 20261213L)
        checkAll(fastCfg, Arb.string(minSize = 1, maxSize = 120), Arb.string(minSize = 4, maxSize = 20)) { text, rawPass ->
            val pass = rawPass.trim().padEnd(4, 'x')
            val encrypted = BackupCodec.encryptBackupJson(text, pass)
            assertTrue(BackupCodec.isEncryptedBackup(encrypted))
            assertEquals(text, BackupCodec.decryptBackupJson(encrypted, pass))

            val wrongPass = pass + "_wrong"
            val wrongErr = runCatching { BackupCodec.decryptBackupJson(encrypted, wrongPass) }.exceptionOrNull()
            assertTrue(wrongErr is IllegalArgumentException)
        }

        // Corrupted Base64 and empty IV must throw friendly IllegalArgumentException, not raw crypto error
        val badBase64 = """{"format":"${BackupCodec.ENCRYPTED_FORMAT_NAME}","version":1,"kdf":"PBKDF2WithHmacSHA256","iterations":10000,"saltBase64":"!!!bad!!!","ivBase64":"AAAA","cipherTextBase64":"AAAA"}"""
        val emptyIv = """{"format":"${BackupCodec.ENCRYPTED_FORMAT_NAME}","version":1,"kdf":"PBKDF2WithHmacSHA256","iterations":10000,"saltBase64":"AAAAAAAAAAAAAAAAAAAAAA==","ivBase64":"","cipherTextBase64":"AAAAAAAAAAAAAAAAAAAAAA=="}"""
        assertTrue(runCatching { BackupCodec.decryptBackupJson(badBase64, "1234") }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { BackupCodec.decryptBackupJson(emptyIv, "1234") }.exceptionOrNull() is IllegalArgumentException)
    }

    @Test
    fun perConversationRemapNeverLeaksOtherConversationMessageIds() = runTest {
        checkAll(cfg, Arb.int(10..500), Arb.int(1..9)) { otherId, ownOldId ->
            val conv = ConversationEntity(
                id = "c2",
                personaId = "p1",
                title = "会话2",
                contextSummary = "旧摘要",
                compactedUpToMessageId = otherId.toLong(),
                compactedAt = 1234L
            )
            // Only own conversation's ID map is passed (does NOT contain otherId)
            val ownMap = mapOf(ownOldId.toLong() to (ownOldId + 1000).toLong())
            val remapped = BackupCodec.remapConversationMessageReferences(conv, ownMap)
            assertTrue(remapped.compactedUpToMessageId in setOf(0L, (ownOldId + 1000).toLong()))
            // If ownMap is empty, must reset cleanly to 0L and clear stale summary
            val reset = BackupCodec.remapConversationMessageReferences(conv, emptyMap())
            assertEquals(0L, reset.compactedUpToMessageId)
            assertEquals("", reset.contextSummary)
        }
    }

    @Test
    fun zipImportRejectsOversizedSkippedBinaryEntries() {
        fun makeZipWithJunk(junkSizeBytes: Int): ByteArray {
            val baos = ByteArrayOutputStream()
            ZipOutputStream(baos).use { zos ->
                zos.putNextEntry(ZipEntry("junk.bin"))
                val zeros = ByteArray(64 * 1024)
                var remaining = junkSizeBytes
                while (remaining > 0) {
                    val chunk = minOf(zeros.size, remaining)
                    zos.write(zeros, 0, chunk)
                    remaining -= chunk
                }
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("SKILL.md"))
                zos.write("---\nname: demo\n---\nbody".toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
            return baos.toByteArray()
        }

        val skillBomb = makeZipWithJunk(5 * 1024 * 1024) // > 4MB SkillMarkdownCodec limit
        val skillErr = runCatching { SkillMarkdownCodec.parseSkillZip(skillBomb) }.exceptionOrNull()
        assertNotNull("SkillMarkdownCodec must reject >4MB skipped zip entry", skillErr)

        val packBomb = makeZipWithJunk(9 * 1024 * 1024) // > 8MB QiYiPackCodec limit
        val packErr = runCatching { QiYiPackCodec.importPackZip(packBomb) }.exceptionOrNull()
        assertNotNull("QiYiPackCodec must reject >8MB skipped zip entry", packErr)
    }
}
