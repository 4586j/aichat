package com.qiyi.companion

import com.qiyi.companion.data.QiYiRepository
import com.qiyi.companion.data.backup.BackupCodec
import com.qiyi.companion.data.db.KnowledgeChunkEntity
import com.qiyi.companion.data.knowledge.KnowledgeTagStore
import com.qiyi.companion.data.media.GardenCardImageExporter
import com.qiyi.companion.data.media.VoiceAssistantEngine
import com.qiyi.companion.data.prefs.ModelProfile
import com.qiyi.companion.data.prefs.PromptSnippet
import com.qiyi.companion.data.workshop.MiniAppManager
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class RoadmapFeaturesTest {

    @Test
    fun miniAppSandboxedHtmlInjectsErrorCaptureAndFormatsAiFixPrompt() {
        val wrapped = MiniAppManager.buildSandboxedHtml(
            rawHtml = "<html><body><h1>账单助手</h1></body></html>",
            themeCssVars = ":root { --paper: #faf7f0; }",
            appSlug = "bill-helper"
        )
        assertTrue(wrapped.contains("window.addEventListener('error'"))
        assertTrue(wrapped.contains("window.addEventListener('unhandledrejection'"))
        assertTrue(wrapped.contains("QiYiNative.reportError"))

        val fixPrompt = MiniAppManager.formatRuntimeErrorsForAiFix(
            appName = "账单助手",
            appSlug = "bill-helper",
            errors = listOf("TypeError: x is null (行 42)", "TypeError: x is null (行 42)", "ReferenceError: chart is not defined")
        )
        assertTrue(fixPrompt.contains("bill-helper"))
        assertTrue(fixPrompt.contains("workshop_get_asset"))
        assertTrue(fixPrompt.contains("1. TypeError: x is null (行 42)"))
        assertTrue(fixPrompt.contains("2. ReferenceError: chart is not defined"))
    }

    @Test
    fun modelProfileRoundTripsViaJsonSerialization() {
        val p = ModelProfile(
            id = "deepseek",
            name = "DeepSeek 生产",
            baseUrl = "https://api.deepseek.com/v1",
            defaultModel = "deepseek-chat",
            embeddingModel = "bge-m3",
            hasApiKey = false
        )
        val encoded = Json.encodeToString(ModelProfile.serializer(), p)
        val decoded = Json.decodeFromString(ModelProfile.serializer(), encoded)
        assertEquals(p, decoded)
    }

    @Test
    fun voiceAssistantSanitizesMarkdownAndSplitsSpeechChunksCleanly() {
        val raw = """
            ## 今日总结
            已完成**账单助手**升级，详情见[文档](https://example.com)。
            ```kotlin
            val ignored = 123
            ```
            [miniapp:bill-helper]
            [export:report.md]
        """.trimIndent()
        val clean = VoiceAssistantEngine.sanitizeForSpeech(raw)
        assertTrue(clean.contains("今日总结"))
        assertTrue(clean.contains("已完成账单助手升级"))
        assertFalse(clean.contains("val ignored"))
        assertFalse(clean.contains("[miniapp:"))
        assertFalse(clean.contains("[export:"))

        val longSpeech = "这是第一句测试朗读内容。这是第二句测试朗读内容。".repeat(30)
        val chunks = VoiceAssistantEngine.splitIntoSpeechChunks(longSpeech, maxChunkChars = 160)
        assertTrue(chunks.size >= 4)
        assertTrue(chunks.all { it.length <= 160 })
        assertTrue(chunks.dropLast(1).all { it.endsWith("。") })
    }

    @Test
    fun encryptedBackupRoundTripAndWrongPassphraseRejection() {
        val sampleJson = """{"format":"qiyi-companion-backup","version":1,"personas":[{"id":"p1","name":"望舒"}]}"""
        val enc1 = BackupCodec.encryptBackupJson(sampleJson, "QiYi2026!")
        val enc2 = BackupCodec.encryptBackupJson(sampleJson, "QiYi2026!")

        assertTrue(BackupCodec.isEncryptedBackup(enc1))
        assertFalse(BackupCodec.isEncryptedBackup(sampleJson))
        // Random salt & IV ensure distinct ciphertexts
        assertNotEquals(enc1, enc2)
        assertFalse(enc1.contains("望舒"))

        val decrypted = BackupCodec.decryptBackupJson(enc1, "QiYi2026!")
        assertEquals(sampleJson, decrypted)

        try {
            BackupCodec.decryptBackupJson(enc1, "WrongPass!")
            fail("Expected wrong passphrase to throw")
        } catch (err: IllegalArgumentException) {
            assertTrue(err.message.orEmpty().contains("解密失败"))
        }
    }

    @Test
    fun extractFirstHttpUrlFindsCleanLinkFromSharedText() {
        val shared = "看看这篇文章很有启发 https://example.com/articles/qiyi?id=42，推荐一读！"
        assertEquals("https://example.com/articles/qiyi?id=42", MainActivity.extractFirstHttpUrl(shared))
        assertEquals(null, MainActivity.extractFirstHttpUrl("这是一段没有链接的纯文本"))
    }

    @Test
    fun knowledgeTagStoreFiltersChunksStrictlyByConversationScope() {
        val store = KnowledgeTagStore(storeFile = null)
        store.addTagToDocument("doc_work", "#工作")
        store.addTagToDocument("doc_work", "技术")
        store.addTagToDocument("doc_finance", "财务")

        assertEquals(listOf("工作", "技术"), store.tagsForDocument("doc_work"))
        assertEquals(listOf("工作", "技术", "财务"), store.allTags())

        val chunks = listOf(
            KnowledgeChunkEntity(id = 1L, documentId = "doc_work", documentTitle = "架构", chunkIndex = 0, content = "Kotlin 架构"),
            KnowledgeChunkEntity(id = 2L, documentId = "doc_finance", documentTitle = "账单", chunkIndex = 0, content = "一月餐饮支出")
        )
        // Empty scope returns all chunks
        assertEquals(2, store.filterChunksByScope(chunks, emptySet()).size)
        // Scoped to 财务 returns only finance doc chunks
        val financeOnly = store.filterChunksByScope(chunks, setOf("财务"))
        assertEquals(1, financeOnly.size)
        assertEquals("doc_finance", financeOnly.first().documentId)

        store.setConversationScopeTags("conv1", setOf("财务"))
        assertEquals(setOf("财务"), store.scopeTagsForConversation("conv1"))
    }

    @Test
    fun parseMemoryCandidatesJsonDeduplicatesAndSanitizes() {
        val raw = """
            ```json
            [
              {"content": "用户偏好夜间深色主题阅读", "category": "preference", "importance": 4},
              {"content": "用户已记住的旧偏好", "category": "preference", "importance": 3},
              {"content": "每周五晚需要复盘本周账单", "category": "invalid_cat", "importance": 9}
            ]
            ```
        """.trimIndent()
        val parsed = QiYiRepository.parseMemoryCandidatesJson(
            rawOutput = raw,
            existingLowerContents = setOf("用户已记住的旧偏好")
        )
        assertEquals(2, parsed.size)
        assertEquals("preference", parsed[0].category)
        assertEquals(4, parsed[0].importance)
        assertEquals("fact", parsed[1].category)
        assertEquals(5, parsed[1].importance)
    }

    @Test
    fun gardenCardImageExporterFormatsMarkdownAndStripsActionTags() {
        val raw = "## 今日复盘\n- **完成** 账单优化\n`code()`\n[miniapp:bill-helper]\n[export:a.md]"
        val formatted = GardenCardImageExporter.formatTextForCard(raw)
        assertTrue(formatted.contains("▌ 今日复盘"))
        assertTrue(formatted.contains("• 完成 账单优化"))
        assertTrue(formatted.contains("「code()」"))
        assertFalse(formatted.contains("[miniapp:"))
        assertFalse(formatted.contains("[export:"))
    }

    @Test
    fun promptSnippetSerializesCleanly() {
        val s = PromptSnippet("s1", "提炼要点", "请用3条要点总结：")
        val raw = Json.encodeToString(PromptSnippet.serializer(), s)
        assertEquals(s, Json.decodeFromString(PromptSnippet.serializer(), raw))
    }

    @Test
    fun openAiClientParsesAudioTranscriptionJsonAndPlainText() {
        val jsonResp = """{"text": "帮我把今天的午饭账单记一下，花了三十五元。"}"""
        assertEquals(
            "帮我把今天的午饭账单记一下，花了三十五元。",
            com.qiyi.companion.data.network.OpenAiClient.parseTranscriptionResponse(jsonResp)
        )
        assertEquals(
            "纯文本转写结果",
            com.qiyi.companion.data.network.OpenAiClient.parseTranscriptionResponse("  纯文本转写结果  ")
        )
    }

    @Test
    fun composerSeasonResolvesByMonthAndExplicitOverrides() {
        assertEquals(com.qiyi.companion.ui.theme.ComposerSeason.SPRING, com.qiyi.companion.ui.theme.ComposerSeason.resolve("auto", month1Based = 4))
        assertEquals(com.qiyi.companion.ui.theme.ComposerSeason.SUMMER, com.qiyi.companion.ui.theme.ComposerSeason.resolve("auto", month1Based = 7))
        assertEquals(com.qiyi.companion.ui.theme.ComposerSeason.AUTUMN, com.qiyi.companion.ui.theme.ComposerSeason.resolve("auto", month1Based = 10))
        assertEquals(com.qiyi.companion.ui.theme.ComposerSeason.WINTER, com.qiyi.companion.ui.theme.ComposerSeason.resolve("auto", month1Based = 12))
        assertEquals(com.qiyi.companion.ui.theme.ComposerSeason.SPRING, com.qiyi.companion.ui.theme.ComposerSeason.resolve("spring", month1Based = 12))
        assertEquals(null, com.qiyi.companion.ui.theme.ComposerSeason.resolve("off", month1Based = 12))
    }

    @Test
    fun starGraphEngineBuildsUnifiedConstellationWithDeterministicLayoutAndHitTest() {
        val triples = listOf(
            com.qiyi.companion.data.db.MemoryTripleEntity(
                id = "t1", subject = "栖忆", predicate = "运行于", objectValue = "Android", createdAt = 1L
            ),
            com.qiyi.companion.data.db.MemoryTripleEntity(
                id = "t2", subject = "我", predicate = "喜欢", objectValue = "龙井", createdAt = 2L
            )
        )
        val docs = listOf(
            com.qiyi.companion.data.db.KnowledgeDocumentEntity(
                id = "d1", title = "栖忆使用指南", sourceName = "guide.md", charCount = 500, chunkCount = 3, createdAt = 1L
            ),
            com.qiyi.companion.data.db.KnowledgeDocumentEntity(
                id = "d2", title = "茶道笔记", sourceName = "tea.md", charCount = 320, chunkCount = 2, createdAt = 2L
            )
        )
        val memories = listOf(
            com.qiyi.companion.data.db.MemoryEntity(
                id = "m1", category = "preference", content = "午后喜欢喝一杯明前龙井", importance = 4, isPinned = true, createdAt = 1L, updatedAt = 1L
            )
        )
        val model = com.qiyi.companion.data.knowledge.StarGraphEngine.buildGraph(
            triples = triples,
            documents = docs,
            memories = memories,
            docTagsMap = mapOf("d1" to listOf("生活"), "d2" to listOf("生活"))
        )

        // 4 entity stars + 2 doc stars + 1 memory star = 7 stars
        assertEquals(7, model.nodes.size)
        // Cross-links: 栖忆 -> d1, 龙井 -> m1, plus d1 -> d2 (#生活), plus 2 triple edges
        assertTrue(model.edges.any { it.fromId == "ent:栖忆" && it.toId == "doc:d1" })
        assertTrue(model.edges.any { it.fromId == "ent:龙井" && it.toId == "mem:m1" })
        assertTrue(model.edges.any { it.label == "#生活" })

        // Coordinates bounded and deterministic
        for (n in model.nodes) {
            assertTrue(n.x in -450f..450f)
            assertTrue(n.y in -450f..450f)
        }
        val first = model.nodes.first()
        val hit = com.qiyi.companion.data.knowledge.StarGraphEngine.findNearestNode(
            nodes = model.nodes,
            worldX = first.x + 5f,
            worldY = first.y - 5f,
            hitRadiusWorld = 24f
        )
        assertEquals(first.id, hit?.id)

        // Kind filter only returns matching star kind
        val docOnly = com.qiyi.companion.data.knowledge.StarGraphEngine.buildGraph(
            triples = triples,
            documents = docs,
            memories = memories,
            filterKind = com.qiyi.companion.data.knowledge.StarNodeKind.DOCUMENT
        )
        assertEquals(2, docOnly.nodes.size)
        assertTrue(docOnly.nodes.all { it.kind == com.qiyi.companion.data.knowledge.StarNodeKind.DOCUMENT })
    }

    @Test
    fun sshEngineClassifiesSafeSensitiveCriticalCommandsAndParsesHints() {
        // Safe read-only commands
        assertEquals(
            com.qiyi.companion.data.ssh.SshCommandRisk.SAFE,
            com.qiyi.companion.data.ssh.SshClientEngine.classifyCommand("df -h").first
        )
        assertEquals(
            com.qiyi.companion.data.ssh.SshCommandRisk.SAFE,
            com.qiyi.companion.data.ssh.SshClientEngine.classifyCommand("docker ps | grep nginx | head -n 5").first
        )
        assertEquals(
            com.qiyi.companion.data.ssh.SshCommandRisk.SAFE,
            com.qiyi.companion.data.ssh.SshClientEngine.classifyCommand("systemctl status nginx").first
        )

        // Sensitive commands (mutating, chained, redirected)
        assertEquals(
            com.qiyi.companion.data.ssh.SshCommandRisk.SENSITIVE,
            com.qiyi.companion.data.ssh.SshClientEngine.classifyCommand("systemctl restart nginx").first
        )
        assertEquals(
            com.qiyi.companion.data.ssh.SshCommandRisk.SENSITIVE,
            com.qiyi.companion.data.ssh.SshClientEngine.classifyCommand("ls -la && touch /tmp/x").first
        )
        assertEquals(
            com.qiyi.companion.data.ssh.SshCommandRisk.SENSITIVE,
            com.qiyi.companion.data.ssh.SshClientEngine.classifyCommand("cat /etc/hosts > /tmp/copy").first
        )

        // Critical destructive commands
        assertEquals(
            com.qiyi.companion.data.ssh.SshCommandRisk.CRITICAL,
            com.qiyi.companion.data.ssh.SshClientEngine.classifyCommand("rm -rf /var/log/*").first
        )
        assertEquals(
            com.qiyi.companion.data.ssh.SshCommandRisk.CRITICAL,
            com.qiyi.companion.data.ssh.SshClientEngine.classifyCommand("reboot").first
        )
        assertEquals(
            com.qiyi.companion.data.ssh.SshCommandRisk.CRITICAL,
            com.qiyi.companion.data.ssh.SshClientEngine.classifyCommand("dd if=/dev/zero of=/dev/sda").first
        )

        // ANSI stripping & output truncation
        val stripped = com.qiyi.companion.data.ssh.SshClientEngine.stripAnsi("\u001B[32mOK\u001B[0m")
        assertEquals("OK", stripped)
        val longText = "A".repeat(8000)
        val truncated = com.qiyi.companion.data.ssh.SshClientEngine.truncateOutput(longText, maxChars = 1000)
        assertTrue(truncated.contains("已省略中间"))
        assertTrue(truncated.length < 1100)

        // SSH command hint parser
        val h1 = com.qiyi.companion.data.ssh.SshHostStore.parseSshCommandHint("ssh ubuntu@192.168.1.50 -p 2222")
        assertEquals("ubuntu", h1?.username)
        assertEquals("192.168.1.50", h1?.host)
        assertEquals(2222, h1?.port)

        val h2 = com.qiyi.companion.data.ssh.SshHostStore.parseSshCommandHint("root@nas.local:2200")
        assertEquals("root", h2?.username)
        assertEquals("nas.local", h2?.host)
        assertEquals(2200, h2?.port)

        // Live server metrics parser
        val sampleProbe = """
            HOST=my-nas
            OS=Ubuntu 24.04.1 LTS
            CORES=4
            LOAD=0.45 0.38 0.30
            UPSEC=93780
            MEM=8192000 4096000
            DISK=18G 50G 36%
            CPU1=1000 800
            CPU2=1100 870
        """.trimIndent()
        val m = com.qiyi.companion.data.ssh.SshClientEngine.parseHostMetrics(sampleProbe)
        assertEquals("my-nas", m.hostname)
        assertEquals("Ubuntu 24.04.1 LTS", m.osName)
        assertEquals(4, m.cpuCores)
        assertEquals("0.45 / 0.38 / 0.30", m.loadAvg)
        assertEquals("1天2小时3分", m.uptimeText)
        assertEquals(50, m.memPercent.toInt())
        assertEquals(36, m.diskPercent.toInt())
        assertEquals(30, m.cpuPercent.toInt())
    }

    @Test
    fun diaryJournalParsesAiJsonAndBuilds35DayHeatmap() {
        val raw = """{"title":"冬夜煮茶记","mood":"沉思","summary":"今晚完成了星图与远程运维工具的设计。","highlights":["搭建星图","接入SSH"]}"""
        val entry = com.qiyi.companion.data.diary.DiaryJournalStore.parseAiDiaryJson(
            rawOutput = raw,
            dateKey = "2026-12-05",
            messageCount = 8,
            memoryCount = 2,
            docCount = 1
        )
        assertEquals("冬夜煮茶记", entry.title)
        assertEquals("沉思", entry.mood)
        assertEquals(2, entry.highlights.size)

        val heatmap = com.qiyi.companion.data.diary.DiaryJournalStore.buildHeatmapDays(listOf(entry), days = 35)
        assertEquals(35, heatmap.size)
    }

    @Test
    fun flashcardSm2ProgressionAndParsersWorkCorrectly() {
        val card = com.qiyi.companion.data.knowledge.FlashcardItem(
            id = "fc1",
            front = "什么是 SM-2 算法？",
            back = "间隔重复记忆算法，根据回忆质量动态延长复习间隔。"
        )
        val r1 = com.qiyi.companion.data.knowledge.FlashcardStore.applySm2Review(card, quality = 4, nowMs = 1_000_000L)
        assertEquals(1, r1.repetitions)
        assertEquals(1, r1.intervalDays)

        val r2 = com.qiyi.companion.data.knowledge.FlashcardStore.applySm2Review(r1, quality = 5, nowMs = 2_000_000L)
        assertEquals(2, r2.repetitions)
        assertEquals(6, r2.intervalDays)

        val lapse = com.qiyi.companion.data.knowledge.FlashcardStore.applySm2Review(r2, quality = 1, nowMs = 3_000_000L)
        assertEquals(0, lapse.repetitions)
        assertEquals(1, lapse.intervalDays)

        val parsed = com.qiyi.companion.data.knowledge.FlashcardStore.parseAiFlashcardsJson(
            """[{"front":"Kotlin 协程的作用？","back":"轻量级异步并发编排。"}]""",
            docId = "d1",
            docTitle = "Kotlin笔记"
        )
        assertEquals(1, parsed.size)
        assertEquals("Kotlin 协程的作用？", parsed.first().front)

        val offline = com.qiyi.companion.data.knowledge.FlashcardStore.extractOfflineCardsFromChunks(
            docId = "d1",
            docTitle = "系统手册",
            chunkContents = listOf("[章节: 快速上手]\n打开设置填入模型地址与密钥即可开始对话。")
        )
        assertEquals(1, offline.size)
        assertTrue(offline.first().front.contains("快速上手"))
    }

    @Test
    fun lanSyncNormalizesUrlAndParsesPcBackupSnapshot() {
        assertEquals(
            "http://192.168.1.8:4317",
            com.qiyi.companion.data.sync.LanSyncEngine.normalizeLanBaseUrl("192.168.1.8")
        )
        assertEquals(
            "http://10.0.0.2:8080",
            com.qiyi.companion.data.sync.LanSyncEngine.normalizeLanBaseUrl("http://10.0.0.2:8080/")
        )

        val sampleBackup = """
            {
              "format": "qiyi-workspace-backup",
              "data": {
                "documents": [{"id": "doc1", "title": "架构说明"}],
                "chunks": [
                  {"documentId": "doc1", "chunkIndex": 0, "content": "第一段内容"},
                  {"documentId": "doc1", "chunkIndex": 1, "content": "第二段内容"}
                ],
                "memories": [{"content": "偏爱龙井茶", "kind": "preference", "weight": 4}],
                "journals": [{"date": "2026-12-05", "title": "冬日记", "mood": "宁静", "summary": "今日安好"}]
              }
            }
        """.trimIndent()
        val snap = com.qiyi.companion.data.sync.LanSyncEngine.parsePcBackupJson(sampleBackup)
        assertEquals(1, snap.documents.size)
        assertEquals("架构说明", snap.documents.first().first)
        assertTrue(snap.documents.first().second.contains("第一段内容"))
        assertTrue(snap.documents.first().second.contains("第二段内容"))
        assertEquals(1, snap.memories.size)
        assertEquals("preference", snap.memories.first().second)
        assertEquals(1, snap.journals.size)
        assertEquals("2026-12-05", snap.journals.first().dateKey)
    }

    @Test
    fun sshCommandHistoryMasksSecretsAndBuildsMarkdownArchive() {
        val masked1 = com.qiyi.companion.data.ssh.SshCommandHistoryStore.maskSecretsInCommand(
            "curl -H 'Authorization: Bearer eyJhbGciOiJIUzI1NiJ9.secret' https://api.local"
        )
        assertTrue(masked1.contains("Bearer ***"))
        assertFalse(masked1.contains("eyJhbGci"))

        val masked2 = com.qiyi.companion.data.ssh.SshCommandHistoryStore.maskSecretsInCommand(
            "mysqldump -u root -pSuperSecret123 mydb"
        )
        assertTrue(masked2.contains("-p***"))
        assertFalse(masked2.contains("SuperSecret123"))

        val recs = listOf(
            com.qiyi.companion.data.ssh.SshCommandRecord(
                id = "r1",
                hostId = "h1",
                hostAlias = "家里NAS",
                command = "docker ps",
                source = "ai",
                risk = "SAFE",
                exitCode = 0,
                durationMs = 120L,
                stdoutSnippet = "nginx Up 3 days"
            ),
            com.qiyi.companion.data.ssh.SshCommandRecord(
                id = "r2",
                hostId = "h1",
                hostAlias = "家里NAS",
                command = "nginx -t",
                source = "manual",
                risk = "SAFE",
                exitCode = 1,
                durationMs = 80L,
                stderrSnippet = "emerg: unknown directive"
            )
        )
        val md = com.qiyi.companion.data.ssh.SshCommandHistoryStore.buildMarkdownArchive(
            hostAlias = "家里NAS",
            hostEndpoint = "root@192.168.1.10:22",
            records = recs
        )
        assertTrue(md.contains("# SSH 运维执行复盘 · 家里NAS"))
        assertTrue(md.contains("AI 执行 1 条"))
        assertTrue(md.contains("异常退出 1 条"))
        assertTrue(md.contains("nginx -t"))
    }
}
