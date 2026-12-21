package com.qiyi.companion

import com.qiyi.companion.data.QiYiRepository
import com.qiyi.companion.data.vault.HiddenVaultCrypto
import com.qiyi.companion.data.vault.HiddenVaultManager
import com.qiyi.companion.data.vault.VaultUnlockOutcome
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.Base64

class HiddenVaultTest {

    // Generated directly by PC Node.js `lib/hidden-vault.mjs` (QYV2, PBKDF2-SHA256 210k + AES-256-GCM)
    // Vault ID: "小凌云", Password: "TestPass#528"
    private val nodeGoldenVectorBase64 =
        "UVlWMgAAAO17InYiOjIsInNsb3RJZCI6InhpYW9saW5neXVuIiwia2RmIjoicGJrZGYyLXNoYTI1NiIsIml0ZXJhdGlvbnMiOjIxMDAwMCwiaWRTYWx0IjoiN2JlOGJjOGZkNzY0YTBhM2FkMmI2MGNjZDMxM2UyMzgiLCJpZEhhc2giOiJmNjg4YTgzYjkwMWIyNTVhZmZjNGI2Y2FmZDUwMDE2YmJjODQ0MWQ0ZmY0OTlhMmVmYmQ4MzE4ZjIzM2M4ODhlIiwia2RmU2FsdCI6ImU3NDhjYmRmMmNmNmFlZjVkMDIyNDdhNzY4MGNjMDU3In1eZfiGAQj+JYhJw/vWvPCADogjcrKvQar/HHLCG6upuQedHVwLzvZmuYO9djEQfdWwHN/h6r8XXV788ZK/rwu3VESZmpKvxjVYgul4YAe4RJ2kLZ+VeTqZFxe3SNsHQsrbG9bo6GGrQqdLWo3/cJiLFuplg+4bmm1OqcxYEhpaZfInMhxbH4zJECl0/8DpYjJ1zSny4Nrg8mT5Wy9dNF0ZUloqkoTeLhEGQaoyQmj65FvyxLb3CsLBfPaTxnlp//00vg55HP4zgfglujJxwZS4dpH37EmmfPmkNJod9EbUFlGEvYBEZw3L2Ogt/BLn4ElNFPWS1GIDaNVl8QxW4/UVKTqFzC90oyYEt/ByttIq6eVJCM8YgoCL0Zj+lQE+AAGyYQCdzWMWJo9aZO1Q/F9Ree4gZK2xe0vT0Qu7WxHS/15zKCJuwVNwzAVbmOK1ramfRIGMtkU1VUPdw20z5qVT1JYD4/euXhLW/BaZ24/m0UQIgmeK0z2Lu/GVBtHvQv+oeplfK0LkP0yDw5C/nOCrpzkc6TwHHDYwS2/3tw3HRQilIzl8oEnt7G+8oGQ8WcAG4MCd3yCgDl7tl/E1Vd07BQcYDeZaAhwzmd6fCn3Cz56wlyzEhkSEY9smk/Ul7k4GDVc2evWApLyFSYJnQGF9LQHIuvJXuYnxmk6iozhQdKLGQJdfWUb4cO2MBeWfcT7xcluFyNjZxOM8Dv8EiZgLYGM5bGStZuB3Jb5J1d/DXSln9t56ONlxR1oKSdLmwUp6ukTR0xM0W0Vz2LNLPKs6yMrwmGCWUao01Irbk8e+5jtZKWXQKmJNew24CWo2cC9So8RG47BPPTPAyanN6il7Z+eQJDr7mINw8FWaSppxJUTPJ52RDlHy75f17uOqmzdrZcxCXHtmrYnu2xp5CjwhE3QwYA0wT0VLolNcoNHSeZAV4DBHF5QGmfFsAwr/inoLu39FwhX6tewFls+8aQ6Qg2SEyttMM7hRwpYb7R2mvyKwvxXkEsdXmusG7Do="

    private fun withTempManager(block: (HiddenVaultManager, File, File) -> Unit) {
        val root = Files.createTempDirectory("qiyi-vault-test").toFile()
        val vaultDir = File(root, "vaults")
        val stagingDir = File(root, "staging")
        try {
            block(HiddenVaultManager(vaultDir, stagingDir), vaultDir, stagingDir)
        } finally {
            root.deleteRecursively()
        }
    }

    private fun buildStagedJson(slotId: String, vaultId: String, personaName: String, secretFact: String): ByteArray {
        val normId = HiddenVaultCrypto.normalizeVaultId(vaultId)
        val idSalt = HiddenVaultCrypto.randomHex(16)
        val idHash = HiddenVaultCrypto.bytesToHex(HiddenVaultCrypto.hashVaultId(normId, idSalt, iterations = 2000))
        val obj = buildJsonObject {
            put("version", 1)
            put("slotId", slotId)
            put("kdf", buildJsonObject {
                put("algo", "pbkdf2-sha256")
                put("iterations", 2000)
            })
            put("idSalt", idSalt)
            put("idHash", idHash)
            put("payload", buildJsonObject {
                put("version", 1)
                put("slotId", slotId)
                put("persona", buildJsonObject {
                    put("id", "vault-persona-$slotId")
                    put("name", personaName)
                    put("description", "$personaName 专属描述")
                    put("systemPrompt", "你是 $personaName")
                    put("tone", "自然真诚")
                    put("greeting", "你好呀")
                    put("avatar", "🌙")
                    put("model", "")
                })
                put("documents", buildJsonArray {
                    add(buildJsonObject {
                        put("id", "vdoc-$slotId-1")
                        put("name", "$personaName 秘密笔记")
                        put("format", "md")
                        put("charCount", secretFact.length)
                        put("chunkCount", 1)
                    })
                })
                put("chunks", buildJsonArray {
                    add(buildJsonObject {
                        put("id", "vchk-$slotId-1")
                        put("documentId", "vdoc-$slotId-1")
                        put("chunkIndex", 1)
                        put("content", secretFact)
                        put("headingPath", "$personaName 秘密笔记")
                    })
                })
                put("stickers", buildJsonArray {})
                put("conversations", buildJsonArray {})
                put("messages", buildJsonArray {})
                put("memories", buildJsonArray {})
            })
        }
        return obj.toString().toByteArray(Charsets.UTF_8)
    }

    @Test
    fun decryptsNodeJsGoldenVectorWithChineseIdBitForBit() = withTempManager { mgr, _, _ ->
        val rawBytes = Base64.getDecoder().decode(nodeGoldenVectorBase64)
        val msg = mgr.importVaultFile(rawBytes)
        assertTrue(msg.contains("已导入加密密室文件"))

        // Wrong password must fail
        try {
            mgr.unlock("小凌云", "WrongPass999")
            fail("Expected wrong password to throw SecurityException")
        } catch (_: SecurityException) {
            // expected
        }

        // Exact Node.js Chinese ID + password must decrypt seamlessly
        val outcome = mgr.unlock("小凌云", "TestPass#528")
        assertTrue(outcome is VaultUnlockOutcome.Unlocked)
        val unlocked = outcome as VaultUnlockOutcome.Unlocked
        assertEquals("xiaolingyun", unlocked.slotId)
        assertEquals("小凌云", unlocked.persona.name)
        assertEquals("vault-persona-xiaolingyun", unlocked.persona.id)

        val docs = mgr.documentsOfSlot("xiaolingyun")
        assertEquals(1, docs.size)
        assertEquals("测试档案", docs.first().title)

        val chunks = mgr.chunksOfSlot("xiaolingyun")
        assertEquals(1, chunks.size)
        assertTrue(chunks.first().content.contains("柠檬气泡水"))

        val mems = mgr.memoriesForPersona("vault-persona-xiaolingyun")
        assertEquals(1, mems.size)
        assertTrue(mems.first().isPinned)

        val matched = mgr.matchStickerForPersona("vault-persona-xiaolingyun", "宝宝今天好开心", "微笑贴贴")
        assertNotNull(matched)
        assertEquals("vault-stk-test01", matched!!.id)
    }

    @Test
    fun dualIndependentVaultsSealIsolatePersistChangePasswordAndLock() = withTempManager { mgr, vaultDir, stagingDir ->
        val stagedA = buildStagedJson("xiaolingyun", "小凌云", "小凌云", "专属情报甲：海边看日落")
        val stagedB = buildStagedJson("author-avatar", "作者的分身", "作者的分身", "专属情报乙：凌晨写代码")
        mgr.importVaultFile(stagedA)
        mgr.importVaultFile(stagedB)
        assertTrue(mgr.hasStagedFiles())

        // Attempting unlock before sealing returns NeedsSeal
        val preOutcome = mgr.unlock("小凌云", "any-pass")
        assertTrue(preOutcome is VaultUnlockOutcome.NeedsSeal)

        // Seal both with separate passwords
        val uA = mgr.sealStaged("小凌云", "Alpha#1111", "Alpha#1111")
        val uB = mgr.sealStaged("作者的分身", "Beta#2222", "Beta#2222")
        assertEquals("xiaolingyun", uA.slotId)
        assertEquals("author-avatar", uB.slotId)
        // Plaintext staged files must be erased after sealing
        assertFalse(File(stagingDir, "xiaolingyun.staged.json").exists())
        assertFalse(File(stagingDir, "author-avatar.staged.json").exists())
        assertTrue(File(vaultDir, "xiaolingyun.vault.enc").exists())
        assertTrue(File(vaultDir, "author-avatar.vault.enc").exists())

        // Verify disk files contain zero plaintext secrets or Chinese IDs
        val diskA = File(vaultDir, "xiaolingyun.vault.enc").readBytes().toString(Charsets.ISO_8859_1)
        assertFalse(diskA.contains("海边看日落"))
        assertFalse(diskA.contains("小凌云"))

        // Add conversation + message + doc to A only, then lock both
        val convA = mgr.createConversation(uA.persona.id, "私密晚安")!!
        mgr.saveUserMessage(convA.id, "今天想吃草莓蛋糕")
        mgr.saveAssistantMessage(convA.id, "好呀我陪你去买", "", uA.persona.id, uA.persona.name)
        mgr.importDocument("xiaolingyun", "新笔记", "草莓蛋糕配乌龙茶")
        mgr.lock(null)
        assertTrue(mgr.allUnlockedPersonas().isEmpty())
        assertNull(mgr.getConversation(convA.id))

        // Cross-password must fail
        try {
            mgr.unlock("小凌云", "Beta#2222")
            fail("Swapped password should fail")
        } catch (_: SecurityException) {
            // expected
        }

        // Unlock A alone -> B stays hidden, A retains new messages & docs
        val reA = mgr.unlock("小凌云", "Alpha#1111") as VaultUnlockOutcome.Unlocked
        assertEquals(1, mgr.allUnlockedPersonas().size)
        assertEquals("xiaolingyun", reA.slotId)
        assertEquals(2, mgr.messagesOf(convA.id).size)
        assertEquals(2, mgr.documentsOfSlot("xiaolingyun").size)
        assertTrue(mgr.documentsOfSlot("author-avatar").isEmpty())

        // Change password on A
        mgr.changePassword("小凌云", "Alpha#1111", "Gamma#3333", "Gamma#3333")
        mgr.lock("xiaolingyun")

        try {
            mgr.unlock("小凌云", "Alpha#1111")
            fail("Old password must not work after change")
        } catch (_: SecurityException) {
            // expected
        }

        val afterChange = mgr.unlock("小凌云", "Gamma#3333") as VaultUnlockOutcome.Unlocked
        assertEquals("小凌云", afterChange.persona.name)
        assertEquals(2, mgr.messagesOf(convA.id).size)
    }

    @Test
    fun bruteForceRateLimitsAfterFiveFailures() = withTempManager { mgr, _, _ ->
        val rawBytes = Base64.getDecoder().decode(nodeGoldenVectorBase64)
        mgr.importVaultFile(rawBytes)
        repeat(5) {
            try {
                mgr.unlock("小凌云", "WrongPass$it")
                fail("Should fail")
            } catch (_: SecurityException) {
                // expected
            }
        }
        try {
            mgr.unlock("小凌云", "TestPass#528")
            fail("Should be locked out after 5 failures")
        } catch (e: SecurityException) {
            assertTrue(e.message.orEmpty().contains("尝试次数过多"))
        }
    }

    @Test
    fun companionModeHelpersCleanCitationsAndFormatTimeContext() {
        val cleaned = QiYiRepository.cleanCompanionReply("刚拿完快递 [1] ||| 看短剧呢 [表情:红线小兔咧嘴偷笑] ||| 王者否 ||| ")
        assertEquals("刚拿完快递\n|||\n看短剧呢\n|||\n王者否", cleaned)

        val timeCtx = QiYiRepository.buildCurrentTimeContext(java.time.LocalDateTime.of(2026, 12, 13, 21, 15))
        assertTrue(timeCtx.contains("2026-12-13"))
        assertTrue(timeCtx.contains("周日"))
        assertTrue(timeCtx.contains("21:15"))
        assertTrue(timeCtx.contains("晚上"))
    }

    @Test
    fun readHeaderOnlyMatchesFullInspectAndAwaitsExternalSeed() {
        val root = java.nio.file.Files.createTempDirectory("qiyi-vault-hdr-test").toFile()
        val vaultDir = File(root, "vaults")
        val stagingDir = File(root, "staging")
        try {
            val rawBytes = Base64.getDecoder().decode(nodeGoldenVectorBase64)
            vaultDir.mkdirs()
            val file = File(vaultDir, "xiaolingyun.vault.enc")
            file.writeBytes(rawBytes)

            val fullHeader = HiddenVaultCrypto.inspectHeaderV2(rawBytes)!!.first
            val headerOnly = HiddenVaultCrypto.readHeaderOnlyV2(file)
            assertEquals(fullHeader, headerOnly)

            // Truncated or corrupted files must cleanly return null without throwing
            val truncated = File(vaultDir, "bad.vault.enc").apply { writeBytes(rawBytes.copyOf(12)) }
            assertNull(HiddenVaultCrypto.readHeaderOnlyV2(truncated))

            // Manager must await background external seed before unlock/discovery
            var seedInvoked = false
            val mgr = HiddenVaultManager(vaultDir, stagingDir, awaitExternalSeed = { seedInvoked = true })
            assertTrue(mgr.hasAnyVaultFiles())
            assertTrue(seedInvoked)
            val unlocked = mgr.unlock("小凌云", "TestPass#528") as VaultUnlockOutcome.Unlocked
            assertEquals("xiaolingyun", unlocked.slotId)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun lifestyleIntentDetectorResolvesExplicitMealSlotAndSkipsUnrelatedQueries() {
        val morning = java.time.LocalDateTime.of(2026, 12, 20, 8, 5)
        val evening = java.time.LocalDateTime.of(2026, 12, 20, 19, 30)

        // Asking about dinner at 08:05 AM MUST explicitly target dinner ("晚饭正餐"), not breakfast!
        val dinnerAtMorning = QiYiRepository.detectLifestyleIntent("那赶紧多躺会儿，晚上想吃啥呀", morning)
        assertTrue(dinnerAtMorning != null)
        assertEquals("晚饭正餐", dinnerAtMorning!!.targetSlot)
        assertTrue("food" in dinnerAtMorning.domains)

        // Asking about breakfast at 19:30 PM targets breakfast ("早餐")
        val breakfastAtEvening = QiYiRepository.detectLifestyleIntent("明早想吃啥早饭", evening)
        assertEquals("早餐", breakfastAtEvening?.targetSlot)

        // Implicit query at 19:30 PM defaults to dinner ("晚饭正餐")
        val implicitDinner = QiYiRepository.detectLifestyleIntent("好饿啊今天吃什么", evening)
        assertEquals("晚饭正餐", implicitDinner?.targetSlot)

        // Game / entertainment query triggers entertainment domain
        val game = QiYiRepository.detectLifestyleIntent("晚上王者否", evening)
        assertTrue(game != null && "entertainment" in game.domains)

        // Unrelated query returns null (0 extra token overhead)
        assertNull(QiYiRepository.detectLifestyleIntent("量子纠缠和贝尔不等式怎么推导", evening))
    }

    @Test
    fun `dual chat and agent mode normalization, draft isolation, and companion mode invariants`() {
        // Vault personas always stay in companion chat mode even if agent requested
        assertEquals(QiYiRepository.MODE_CHAT, QiYiRepository.normalizeConversationMode("agent", isVault = true))
        assertEquals(QiYiRepository.MODE_CHAT, QiYiRepository.normalizeConversationMode("chat", isVault = false))
        assertEquals(QiYiRepository.MODE_AGENT, QiYiRepository.normalizeConversationMode("agent", isVault = false))
        assertEquals(QiYiRepository.MODE_AGENT, QiYiRepository.normalizeConversationMode(null, isVault = false))

        // Companion mode gating
        assertTrue(QiYiRepository.isCompanionMode(isVault = true, conversationMode = "agent", isGroup = false))
        assertTrue(QiYiRepository.isCompanionMode(isVault = false, conversationMode = "chat", isGroup = false))
        assertFalse(QiYiRepository.isCompanionMode(isVault = false, conversationMode = "agent", isGroup = false))
        assertFalse(QiYiRepository.isCompanionMode(isVault = false, conversationMode = "chat", isGroup = true))

        // Settings default / normalization
        assertEquals("chat", com.qiyi.companion.data.prefs.SecurePreferences.normalizeChatMode(null))
        assertEquals("chat", com.qiyi.companion.data.prefs.SecurePreferences.normalizeChatMode("chat"))
        assertEquals("agent", com.qiyi.companion.data.prefs.SecurePreferences.normalizeChatMode("AGENT"))
        assertEquals("chat", com.qiyi.companion.data.prefs.SecurePreferences.normalizeChatMode("unknown"))

        // Draft keys separate empty chat vs agent drafts for the same persona without breaking legacy 2-arg key
        assertEquals("new:p1", com.qiyi.companion.data.chat.ChatDraft.key(null, "p1"))
        assertEquals("new:chat:p1", com.qiyi.companion.data.chat.ChatDraft.key(null, "p1", "chat"))
        assertEquals("new:agent:p1", com.qiyi.companion.data.chat.ChatDraft.key(null, "p1", "agent"))
        assertEquals("conv-42", com.qiyi.companion.data.chat.ChatDraft.key("conv-42", "p1", "agent"))
    }

    @Test
    fun `companion helper whitelist isolates vault offline tools and delegates complex queries via ask_agent_helper`() {
        // Off -> strictly 0 tools
        assertTrue(
            QiYiRepository.companionAllowedToolNames(
                isVault = false,
                companionHelperEnabled = false,
                musicEnabled = true,
                deviceAgentEnabled = true,
                hasMemoryTools = true,
                hasSubAgent = true
            ).isEmpty()
        )

        // Regular companion -> light lifestyle tools + read-only ask_agent_helper, NO heavy write/SSH/workshop tools
        val normalAllowed = QiYiRepository.companionAllowedToolNames(
            isVault = false,
            companionHelperEnabled = true,
            musicEnabled = true,
            deviceAgentEnabled = true,
            hasMemoryTools = true,
            hasSubAgent = true
        )
        assertTrue("music_control" in normalAllowed)
        assertTrue("get_system_time" in normalAllowed)
        assertTrue("calculator" in normalAllowed)
        assertTrue("date_calculator" in normalAllowed)
        assertTrue("memory_save" in normalAllowed)
        assertTrue("device_set_alarm" in normalAllowed)
        assertTrue("device_create_calendar_event" in normalAllowed)
        assertTrue(com.qiyi.companion.data.agent.SubAgentRunner.COMPANION_HELPER_TOOL_NAME in normalAllowed)
        assertFalse("ssh_exec" in normalAllowed)
        assertFalse("device_write_file" in normalAllowed)
        assertFalse("device_delete_file" in normalAllowed)
        assertFalse("workshop_upsert_mini_app" in normalAllowed)
        assertFalse("plan_create" in normalAllowed)

        // Vault companion -> strictly local offline tools ONLY, NEVER network sub-agent or main-DB memory_save
        val vaultAllowed = QiYiRepository.companionAllowedToolNames(
            isVault = true,
            companionHelperEnabled = true,
            musicEnabled = true,
            deviceAgentEnabled = true,
            hasMemoryTools = true,
            hasSubAgent = true
        )
        assertTrue("music_control" in vaultAllowed)
        assertTrue("get_system_time" in vaultAllowed)
        assertTrue("calculator" in vaultAllowed)
        assertTrue("date_calculator" in vaultAllowed)
        assertTrue("device_set_alarm" in vaultAllowed)
        assertFalse(com.qiyi.companion.data.agent.SubAgentRunner.COMPANION_HELPER_TOOL_NAME in vaultAllowed)
        assertFalse("memory_save" in vaultAllowed)
        assertFalse("web_search" in vaultAllowed)
        assertFalse("knowledge_deep_search" in vaultAllowed)

        // Sub-agent tool definition sanity check
        val helperDef = com.qiyi.companion.data.agent.SubAgentRunner.companionHelperToolDefinition()
        val fnName = helperDef["function"]?.let { it as? kotlinx.serialization.json.JsonObject }
            ?.get("name")?.toString()?.trim('"')
        assertEquals("ask_agent_helper", fnName)
    }

    @Test
    fun `slash command parser enforces 3-branch cap and mode-specific filtering hides online tools in vault`() {
        val sr = com.qiyi.companion.data.agent.SubAgentRunner
        assertNull(sr.parseSlashCommand("普通消息"))
        assertNull(sr.parseSlashCommand("/unknown test"))
        assertNull(sr.parseSlashCommand("   "))

        val multi = sr.parseSlashCommand("  /调研 方案1 | 方案2 ； 方案3 ; 方案4 ")
        assertEquals("subagent", multi?.id)
        assertEquals(listOf("方案1", "方案2", "方案3"), multi?.branches)
        assertEquals("btw", sr.parseSlashCommand("/BTW 顺便问一下")?.id)
        assertEquals("grill", sr.parseSlashCommand("/追问 这个设计")?.id)
        assertEquals("plan", sr.parseSlashCommand("/规划 方案")?.id)
        assertEquals("remember", sr.parseSlashCommand("/记住 三分糖")?.id)
        assertEquals("compact", sr.parseSlashCommand("/压缩")?.id)
        assertEquals("fork", sr.parseSlashCommand("/分支")?.id)

        // Vault hides /subagent, /web, /remember, /plan
        val vaultCmds = sr.availableSlashCommands(
            isVault = true,
            isCompanion = true,
            companionHelperEnabled = true,
            musicEnabled = true,
            webSearchEnabled = true,
            hasConversation = true
        ).map { it.id }.toSet()
        assertFalse("subagent" in vaultCmds)
        assertFalse("web" in vaultCmds)
        assertFalse("remember" in vaultCmds)
        assertFalse("plan" in vaultCmds)
        assertTrue("kb" in vaultCmds && "calc" in vaultCmds && "btw" in vaultCmds)

        // Agent with everything enabled exposes full command set
        val agentCmds = sr.availableSlashCommands(
            isVault = false,
            isCompanion = false,
            companionHelperEnabled = false,
            musicEnabled = true,
            webSearchEnabled = true,
            hasConversation = true
        ).map { it.id }.toSet()
        assertTrue(setOf("subagent", "kb", "calc", "time", "music", "web", "btw", "grill", "plan", "remember", "compact", "fork").all { it in agentCmds })

        // Single-chat Agent prompt is decoupled from companion persona and supports custom work prompt
        val defaultAgent = QiYiRepository.buildAgentWorkSystemPrompt()
        assertTrue(defaultAgent.contains("栖忆 Agent"))
        assertTrue(defaultAgent.contains("结论先行"))
        val customAgent = QiYiRepository.buildAgentWorkSystemPrompt("修改前先给极简方案", "小王")
        assertTrue(customAgent.contains("修改前先给极简方案"))
        assertTrue(customAgent.contains("小王"))
    }
}
