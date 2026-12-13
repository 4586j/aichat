package com.qiyi.companion

import com.qiyi.companion.data.backup.BackupArchiveEngine
import com.qiyi.companion.data.backup.BackupCodec
import com.qiyi.companion.data.backup.BackupImportFormat
import com.qiyi.companion.data.backup.BackupPayload
import com.qiyi.companion.data.db.ConversationEntity
import com.qiyi.companion.data.db.CustomThemeEntity
import com.qiyi.companion.data.db.ExtensionRevisionEntity
import com.qiyi.companion.data.db.KnowledgeChunkEntity
import com.qiyi.companion.data.db.KnowledgeDocumentEntity
import com.qiyi.companion.data.db.MemoryEntity
import com.qiyi.companion.data.db.MessageEntity
import com.qiyi.companion.data.db.PersonaEntity
import com.qiyi.companion.data.diary.DiaryEntry
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class BackupArchiveEngineTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun createSampleDevicePayload(deviceDir: File): Pair<BackupPayload, Map<String, ByteArray>> {
        val chatImgDir = File(deviceDir, "chat_images").apply { mkdirs() }
        val avatarDir = File(deviceDir, "avatars").apply { mkdirs() }
        val bgDir = File(deviceDir, "theme_backgrounds").apply { mkdirs() }

        val chatImgBytes = ByteArray(150_000).also { java.util.Random(20261213L).nextBytes(it) } // > 2 AES-GCM 64KB chunks
        val personaAvatarBytes = "AVATAR_JPEG_BYTES_001".toByteArray()
        val userAvatarBytes = "USER_AVATAR_BYTES_002".toByteArray()
        val themeBgBytes = "THEME_BG_PNG_BYTES_003".toByteArray()

        val chatImgFile = File(chatImgDir, "img_demo.jpg").apply { writeBytes(chatImgBytes) }
        val personaAvatarFile = File(avatarDir, "wangshu.jpg").apply { writeBytes(personaAvatarBytes) }
        val userAvatarFile = File(avatarDir, "user_avatar.jpg").apply { writeBytes(userAvatarBytes) }
        val themeBgFile = File(bgDir, "rain_garden.png").apply { writeBytes(themeBgBytes) }

        val imgListJson = Json.encodeToString(
            ListSerializer(String.serializer()),
            listOf(chatImgFile.absolutePath)
        )

        val payload = BackupPayload(
            personas = listOf(
                PersonaEntity(
                    id = "p1",
                    name = "望舒",
                    systemPrompt = "你是望舒",
                    avatar = personaAvatarFile.absolutePath
                )
            ),
            conversations = listOf(
                ConversationEntity(id = "c1", personaId = "p1", title = "雨夜长谈")
            ),
            messages = listOf(
                MessageEntity(
                    id = 1L,
                    conversationId = "c1",
                    role = "user",
                    content = "看看这张园林照片",
                    imagePathsJson = imgListJson
                )
            ),
            knowledgeDocuments = listOf(
                KnowledgeDocumentEntity(id = "d1", title = "茶经", sourceName = "tea.md", chunkCount = 1, charCount = 12)
            ),
            knowledgeChunks = listOf(
                KnowledgeChunkEntity(id = 1L, documentId = "d1", documentTitle = "茶经", chunkIndex = 0, content = "茶者南方之嘉木也")
            ),
            memories = listOf(
                MemoryEntity(id = "m1", personaId = null, category = "preference", content = "喜欢龙井茶", importance = 4)
            ),
            customThemes = listOf(
                CustomThemeEntity(
                    id = "th1",
                    slug = "night-rain",
                    name = "夜雨芭蕉",
                    isDark = true,
                    chatBackgroundPath = themeBgFile.absolutePath,
                    chatBackgroundAlpha = 0.25f
                )
            ),
            extensionRevisions = listOf(
                ExtensionRevisionEntity(
                    id = "rev1",
                    assetKey = "theme:th1",
                    assetType = "theme",
                    assetId = "th1",
                    assetSlug = "night-rain",
                    summary = "初版",
                    snapshotJson = "{}"
                )
            ),
            diaries = listOf(
                DiaryEntry(
                    dateKey = "2026-12-13",
                    title = "冬日晴窗",
                    mood = "宁静",
                    summary = "整理了栖忆的备份机制。",
                    highlights = listOf("完整备份归档")
                )
            ),
            knowledgeDocTags = mapOf("d1" to listOf("茶道", "典籍")),
            conversationScopeTags = mapOf("c1" to listOf("茶道")),
            userAvatar = userAvatarFile.absolutePath
        )

        return payload to mapOf(
            "chat" to chatImgBytes,
            "persona" to personaAvatarBytes,
            "user" to userAvatarBytes,
            "bg" to themeBgBytes
        )
    }

    @Test
    fun plainArchiveRoundTripsAllMediaDiariesAndTagsToCleanDevice() {
        val oldDevice = tempFolder.newFolder("old_device")
        val newDevice = tempFolder.newFolder("new_device")
        val archiveFile = File(tempFolder.root, "backup-plain.qiyi")

        val (payload, expectedBytes) = createSampleDevicePayload(oldDevice)
        val writeStats = FileOutputStream(archiveFile).use { fos ->
            BackupArchiveEngine.writeArchive(payload, fos, passphrase = null)
        }
        assertEquals(4, writeStats.mediaCount)
        assertEquals(0, writeStats.missingMediaCount)
        assertTrue(writeStats.totalBytes > 150_000L)

        // Ensure archive database.json never leaks source device paths
        var dbJsonText = ""
        ZipInputStream(FileInputStream(archiveFile)).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                if (entry.name == "database.json") {
                    dbJsonText = zis.readBytes().toString(Charsets.UTF_8)
                }
                zis.closeEntry()
            }
        }
        assertTrue(dbJsonText.isNotBlank())
        assertFalse(dbJsonText.contains(oldDevice.absolutePath))
        assertTrue(dbJsonText.contains("media/chat_images/"))
        assertTrue(dbJsonText.contains("media/avatars/"))
        assertTrue(dbJsonText.contains("media/backgrounds/"))

        val inspection = BackupArchiveEngine.inspectBackupFile(archiveFile)
        assertEquals(BackupImportFormat.PLAIN_ARCHIVE, inspection.format)
        assertEquals(4, inspection.manifest?.counts?.mediaFiles)
        assertEquals(1, inspection.manifest?.counts?.diaries)

        val restored = BackupArchiveEngine.readArchive(archiveFile, newDevice)
        assertEquals(4, restored.restoredMediaCount)
        assertEquals(0, restored.skippedMissingMediaCount)

        // Verify remapped chat image
        val restoredImgPaths = Json.decodeFromString(
            ListSerializer(String.serializer()),
            restored.payload.messages.single().imagePathsJson
        )
        assertEquals(1, restoredImgPaths.size)
        val restoredImgFile = File(restoredImgPaths.single())
        assertTrue(restoredImgFile.exists())
        assertTrue(restoredImgFile.canonicalPath.startsWith(File(newDevice, "chat_images").canonicalPath))
        assertNotEquals(oldDevice.canonicalPath, restoredImgFile.parentFile?.parentFile?.canonicalPath)
        assertArrayEquals(expectedBytes["chat"], restoredImgFile.readBytes())

        // Verify avatars & background
        val restoredPersonaAvatar = File(restored.payload.personas.single().avatar)
        assertArrayEquals(expectedBytes["persona"], restoredPersonaAvatar.readBytes())
        val restoredUserAvatar = File(restored.payload.userAvatar)
        assertArrayEquals(expectedBytes["user"], restoredUserAvatar.readBytes())
        val restoredThemeBg = File(restored.payload.customThemes.single().chatBackgroundPath)
        assertArrayEquals(expectedBytes["bg"], restoredThemeBg.readBytes())

        // Verify diaries, tags & extension revisions
        assertEquals(1, restored.payload.diaries.size)
        assertEquals("冬日晴窗", restored.payload.diaries.single().title)
        assertEquals(listOf("茶道", "典籍"), restored.payload.knowledgeDocTags["d1"])
        assertEquals(listOf("茶道"), restored.payload.conversationScopeTags["c1"])
        assertEquals(1, restored.payload.extensionRevisions.size)
    }

    @Test
    fun encryptedArchiveSupportsMultiChunkStreamingAndRejectsWrongPassphrase() {
        val oldDevice = tempFolder.newFolder("enc_old")
        val newDevice = tempFolder.newFolder("enc_new")
        val archiveFile = File(tempFolder.root, "backup-encrypted.qiyi")

        val (payload, expectedBytes) = createSampleDevicePayload(oldDevice)
        FileOutputStream(archiveFile).use { fos ->
            BackupArchiveEngine.writeArchive(payload, fos, passphrase = "garden-secret-2026")
        }

        val inspection = BackupArchiveEngine.inspectBackupFile(archiveFile)
        assertEquals(BackupImportFormat.ENCRYPTED_ARCHIVE, inspection.format)
        assertEquals(true, inspection.manifest?.encrypted)
        assertEquals(4, inspection.manifest?.counts?.mediaFiles)

        // Wrong passphrase must fail cleanly with friendly IllegalArgumentException
        val wrongErr = runCatching {
            BackupArchiveEngine.readArchive(archiveFile, newDevice, passphrase = "wrong-password")
        }.exceptionOrNull()
        assertTrue(wrongErr is IllegalArgumentException)
        assertTrue(File(newDevice, "chat_images").listFiles().orEmpty().isEmpty())

        // Correct passphrase restores multi-chunk binary identically
        val restored = BackupArchiveEngine.readArchive(archiveFile, newDevice, passphrase = "garden-secret-2026")
        val restoredImgPaths = Json.decodeFromString(
            ListSerializer(String.serializer()),
            restored.payload.messages.single().imagePathsJson
        )
        assertArrayEquals(expectedBytes["chat"], File(restoredImgPaths.single()).readBytes())
        assertEquals("冬日晴窗", restored.payload.diaries.single().title)
    }

    @Test
    fun tamperedMediaEntryFailsSha256VerificationAndLeavesTargetClean() {
        val oldDevice = tempFolder.newFolder("tamper_old")
        val newDevice = tempFolder.newFolder("tamper_new")
        val cleanArchive = File(tempFolder.root, "clean.qiyi")
        val tamperedArchive = File(tempFolder.root, "tampered.qiyi")

        val (payload, _) = createSampleDevicePayload(oldDevice)
        FileOutputStream(cleanArchive).use { BackupArchiveEngine.writeArchive(payload, it) }

        // Rewrite archive flipping 1 byte inside media/chat_images/*
        ZipInputStream(FileInputStream(cleanArchive)).use { zis ->
            ZipOutputStream(FileOutputStream(tamperedArchive)).use { zos ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    val bytes = zis.readBytes()
                    if (entry.name.startsWith("media/chat_images/") && bytes.isNotEmpty()) {
                        bytes[0] = (bytes[0].toInt() xor 0xFF).toByte()
                    }
                    zos.putNextEntry(ZipEntry(entry.name))
                    zos.write(bytes)
                    zos.closeEntry()
                    zis.closeEntry()
                }
            }
        }

        val err = runCatching {
            BackupArchiveEngine.readArchive(tamperedArchive, newDevice)
        }.exceptionOrNull()
        assertTrue("Tampered entry must fail SHA-256 verification", err is IllegalArgumentException)
        assertTrue(err!!.message.orEmpty().contains("完整性校验失败"))
        assertTrue(File(newDevice, "chat_images").listFiles().orEmpty().isEmpty())
    }

    @Test
    fun zipSlipArchiveIsRejectedCleanly() {
        val newDevice = tempFolder.newFolder("slip_target")
        val evilZip = File(tempFolder.root, "evil.qiyi")
        ZipOutputStream(FileOutputStream(evilZip)).use { zos ->
            zos.putNextEntry(ZipEntry("manifest.json"))
            zos.write("""{"format":"qiyi-android-archive","version":1,"encrypted":false}""".toByteArray())
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("media/chat_images/../../escaped.txt"))
            zos.write("pwned".toByteArray())
            zos.closeEntry()
        }

        val err = runCatching { BackupArchiveEngine.readArchive(evilZip, newDevice) }.exceptionOrNull()
        assertTrue(err is IllegalArgumentException)
        assertFalse(File(newDevice, "escaped.txt").exists())
    }

    @Test
    fun inspectDistinguishesPlainAndEncryptedJsonWithoutBeingFooledByMessageText() {
        val plainFile = File(tempFolder.root, "plain.json")
        val payload = BackupPayload(
            personas = listOf(PersonaEntity("p1", "望舒", systemPrompt = "prompt")),
            conversations = listOf(ConversationEntity("c1", "p1", "测试")),
            messages = listOf(
                MessageEntity(1L, "c1", "user", "正文中包含 \"format\":\"${BackupCodec.ENCRYPTED_FORMAT_NAME}\" 字样")
            ),
            knowledgeDocuments = emptyList(),
            knowledgeChunks = emptyList(),
            memories = emptyList()
        )
        val plainJson = BackupCodec.encodeBackup(payload)
        plainFile.writeText(plainJson, Charsets.UTF_8)
        assertEquals(BackupImportFormat.PLAIN_JSON, BackupArchiveEngine.inspectBackupFile(plainFile).format)
        assertEquals(1, BackupArchiveEngine.readJsonBackupFile(plainFile).messages.size)

        val encFile = File(tempFolder.root, "enc.json")
        encFile.writeText(BackupCodec.encryptBackupJson(plainJson, "pass1234"), Charsets.UTF_8)
        assertEquals(BackupImportFormat.ENCRYPTED_JSON, BackupArchiveEngine.inspectBackupFile(encFile).format)
        assertEquals(1, BackupArchiveEngine.readJsonBackupFile(encFile, "pass1234").messages.size)
    }
}
