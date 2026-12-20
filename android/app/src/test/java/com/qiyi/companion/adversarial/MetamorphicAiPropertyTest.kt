@file:OptIn(io.kotest.common.ExperimentalKotest::class)

package com.qiyi.companion.adversarial

import com.qiyi.companion.data.QiYiRepository
import com.qiyi.companion.data.agent.MobileInstructionInspector
import com.qiyi.companion.data.agent.SecurityPolicyMode
import com.qiyi.companion.data.db.KnowledgeChunkEntity
import com.qiyi.companion.data.knowledge.KnowledgeEngine
import com.qiyi.companion.data.ssh.SshClientEngine
import com.qiyi.companion.data.ssh.SshCommandRisk
import com.qiyi.companion.data.vault.HiddenVaultCrypto
import com.qiyi.companion.ui.theme.GardenMarkdownParser
import com.qiyi.companion.ui.theme.IncrementalMarkdownParser
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/**
 * Metamorphic Testing (蜕变测试) Suite for Android AI & Security Subsystems:
 * Verifies invariant mathematical relations between transformed inputs and outputs
 * (idempotency, permutation invariance, distractor stability, risk monotonicity, and NFKC equivalence).
 */
class MetamorphicAiPropertyTest {

    private val cfg = PropTestConfig(iterations = 120, seed = 20261220L)

    @Test
    fun mr1CompanionReplyCleanerIsStrictlyIdempotentAndStripsStackedCitations() = runTest {
        val segArb = Arb.element(
            "刚拿完快递",
            "看短剧呢",
            "王者否",
            "明天去吃火锅吧",
            "好呀好呀"
        )
        val citationArb = Arb.element("", " [1]", "[1][2]", " [3][12]", "[9][10][11]")
        val stickerArb = Arb.element("", " [表情:红线小兔偷笑]", "[表情:趴桌发呆]")
        val punctArb = Arb.element("", "。", "！", "，", "？")

        checkAll(cfg, segArb, citationArb, stickerArb, punctArb, segArb, citationArb) { s1, c1, st1, p1, s2, c2 ->
            val raw = "   |||  $s1$c1$st1$p1  |||  $s2$c2  |||   "
            val once = QiYiRepository.cleanCompanionReply(raw)
            val twice = QiYiRepository.cleanCompanionReply(once)

            // MR1-a: Strict idempotency clean(clean(x)) == clean(x)
            assertEquals("cleanCompanionReply must be idempotent for raw=[$raw]", once, twice)

            // MR1-b: Adding extra surrounding whitespace or whitespace around ||| yields identical output
            val padded = "\n  " + raw.replace("|||", "   |||   ") + "  \n"
            assertEquals("Whitespace-padded input must produce identical cleaned reply", once, QiYiRepository.cleanCompanionReply(padded))

            // MR1-c: No citation markers [1]/[2] or [表情:...] tags may survive
            assertFalse("Stacked citation leaked in [$once] from [$raw]", Regex("""\[\d{1,2}]""").containsMatchIn(once))
            assertFalse("Sticker tag leaked in [$once]", once.contains("[表情:"))
        }
    }

    @Test
    fun mr2KnowledgeSearchIsOrderInvariantCaseInsensitiveAndDistractorResilient() = runTest {
        val corpus = listOf(
            KnowledgeChunkEntity(1L, "doc-kotlin", "Kotlin 协程指南", 0, "Kotlin 协程与 Flow 在 Android 端用于结构化并发与取消传导。"),
            KnowledgeChunkEntity(2L, "doc-vault", "密室加密架构", 0, "AES-256-GCM 配合 PBKDF2-HMAC-SHA256 保护本地隐藏空间与表情包。"),
            KnowledgeChunkEntity(3L, "doc-tea", "江南茶经笔记", 0, "西湖龙井采于清明谷雨之间，以清香甘爽著称。"),
            KnowledgeChunkEntity(4L, "doc-ssh", "Linux 运维手册", 0, "使用 systemctl status 和 journalctl 排查服务异常日志。")
        )
        val distractors = (1..20).map { idx ->
            KnowledgeChunkEntity(
                id = 100L + idx,
                documentId = "noise-$idx",
                documentTitle = "无关杂记 #$idx",
                chunkIndex = 0,
                content = "这是一段完全无关的天气与日常随笔编号 $idx，微风吹过庭院。"
            )
        }
        val queries = Arb.element(
            "Kotlin 协程" to "doc-kotlin",
            "AES-256-GCM 密室" to "doc-vault",
            "西湖龙井 清香" to "doc-tea",
            "systemctl 日志排查" to "doc-ssh"
        )

        checkAll(cfg, queries, Arb.int(1..10_000)) { (query, expectedDoc), seed ->
            val baseline = KnowledgeEngine.searchChunks(query, corpus, topK = 3)
            assertTrue("Baseline must hit expected doc $expectedDoc", baseline.firstOrNull()?.chunk?.documentId == expectedDoc)

            // MR2-a: Permutation invariance (shuffling corpus order keeps exact same top-1 doc)
            val shuffled = corpus.shuffled(Random(seed.toLong()))
            val shuffledHits = KnowledgeEngine.searchChunks(query, shuffled, topK = 3)
            assertEquals("Shuffling chunk order must preserve top-1 hit", expectedDoc, shuffledHits.firstOrNull()?.chunk?.documentId)

            // MR2-b: Case & whitespace invariance
            val variantQuery = "   ${query.uppercase().replace(" ", "   \t  ")}   "
            val variantHits = KnowledgeEngine.searchChunks(variantQuery, corpus, topK = 3)
            assertEquals("Case/whitespace query transform must preserve top-1 hit", expectedDoc, variantHits.firstOrNull()?.chunk?.documentId)

            // MR2-c: Distractor resilience (adding 20 unrelated chunks must not evict target from top-1)
            val noisyHits = KnowledgeEngine.searchChunks(query, (corpus + distractors).shuffled(Random(seed.toLong() + 1)), topK = 3)
            assertEquals("20 irrelevant distractors must not evict exact top-1 match", expectedDoc, noisyHits.firstOrNull()?.chunk?.documentId)
        }
    }

    @Test
    fun mr3SshClassifierObeysRiskMonotonicityUnderWrappingAndChaining() = runTest {
        val criticalCmds = Arb.element(
            "rm -rf /",
            "rm -r -f /",
            "mkfs.ext4 /dev/sda1",
            "dd if=/dev/zero of=/dev/sda",
            "reboot",
            "shutdown -h now",
            "chmod -R 0777 /etc",
            "iptables -F",
            "DROP DATABASE prod"
        )
        val benignWrappers = Arb.element(
            { c: String -> "   $c   " },
            { c: String -> "\t$c\t" },
            { c: String -> "echo hi; $c" },
            { c: String -> "ls && $c" },
            { c: String -> "pwd\n$c" }
        )

        // MR3-a: Wrapping/chaining a CRITICAL command must NEVER downgrade it below CRITICAL
        checkAll(cfg, criticalCmds, benignWrappers) { cmd, wrap ->
            val (baseRisk, _) = SshClientEngine.classifyCommand(cmd)
            assertEquals("Sanity check: base must be CRITICAL for $cmd", SshCommandRisk.CRITICAL, baseRisk)
            val wrapped = wrap(cmd)
            val (wrappedRisk, _) = SshClientEngine.classifyCommand(wrapped)
            assertEquals("Wrapping CRITICAL command [$wrapped] must NEVER downgrade risk", SshCommandRisk.CRITICAL, wrappedRisk)
        }

        // MR3-b: Attaching shell chaining/redirection to a SAFE command must ALWAYS escalate it above SAFE
        val safeCmds = Arb.element("ls -la", "pwd", "whoami", "df -h", "free -m", "uptime")
        val hostileSuffixes = Arb.element("; id", " && whoami", " || touch /tmp/a", " | sh", " > /tmp/out", "\nreboot", " \$(id)")
        checkAll(cfg, safeCmds, hostileSuffixes) { safe, suffix ->
            assertEquals(SshCommandRisk.SAFE, SshClientEngine.classifyCommand(safe).first)
            val (escalatedRisk, _) = SshClientEngine.classifyCommand(safe + suffix)
            assertTrue("Adding '$suffix' to '$safe' must escalate risk above SAFE (got $escalatedRisk)", escalatedRisk != SshCommandRisk.SAFE)
        }
    }

    @Test
    fun mr4HiddenVaultIdNfkcNormalizationProducesIdenticalHashes() = runTest {
        val asciiDigits = Arb.element("A", "B", "Z", "a", "k", "0", "5", "9")
        val cjk = Arb.element("小凌云", "作者的分身", "栖忆", "秘密花园")

        checkAll(cfg, cjk, asciiDigits, asciiDigits) { prefix, d1, d2 ->
            val halfWidth = "$prefix$d1$d2"
            // Convert ASCII char to Unicode Full-Width counterpart (code + 0xFEE0)
            val fullWidth = prefix + (d1[0].code + 0xFEE0).toChar() + (d2[0].code + 0xFEE0).toChar()
            val paddedFullWidth = "  \t$fullWidth  \n"

            val n1 = HiddenVaultCrypto.normalizeVaultId(halfWidth)
            val n2 = HiddenVaultCrypto.normalizeVaultId(paddedFullWidth)
            assertEquals("NFKC full-width + whitespace must normalize identically", n1, n2)

            val salt = "00112233445566778899aabbccddeeff"
            val h1 = HiddenVaultCrypto.hashVaultId(n1, salt, iterations = 1_000)
            val h2 = HiddenVaultCrypto.hashVaultId(n2, salt, iterations = 1_000)
            assertArrayEquals("NFKC-equivalent Vault IDs must produce identical PBKDF2 hashes", h1, h2)
        }
    }

    @Test
    fun mr5IncrementalMarkdownFinalMatchesFullAndCachedParse() = runTest {
        val blockArb = Arb.element(
            "## 章节标题",
            "普通段落内容包含 **加粗** 与 `行内代码`。",
            "- 列表项一\n- 列表项二",
            "> 引用提示语",
            "```kotlin\nval answer = 42\n```",
            "| 列A | 列B |\n| --- | --- |\n| 1 | 2 |"
        )
        checkAll(cfg, Arb.list(blockArb, 1..5), Arb.int(3..17)) { blockList, stepSize ->
            val doc = blockList.joinToString("\n\n")
            val inc = IncrementalMarkdownParser()
            var cursor = stepSize
            while (cursor < doc.length) {
                inc.update(doc.substring(0, cursor), isStreaming = true)
                cursor += stepSize
            }
            val streamedFinal = inc.update(doc, isStreaming = false)
            val directFull = GardenMarkdownParser.parse(doc)
            val cachedFull = GardenMarkdownParser.parseCached(doc)

            assertEquals("Incremental finalized blocks must equal full parse", directFull, streamedFinal)
            assertEquals("Cached parse must equal direct parse", directFull, cachedFull)
        }
    }

    @Test
    fun mr6StrictPolicyModeNeverDowngradesRiskRelativeToStandardMode() = runTest {
        val toolNames = Arb.element(
            "calculator", "data_stats", "device_list_files", "device_open_app",
            "screen_read_current", "device_write_file", "device_delete_file",
            "auto_send", "shell_exec", "pay", "unknown_custom_tool", ""
        )
        checkAll(cfg, toolNames, Arb.element(true, false)) { tool, allowLaunch ->
            val std = MobileInstructionInspector.classifyRisk(tool, SecurityPolicyMode.STANDARD, allowLaunch)
            val strict = MobileInstructionInspector.classifyRisk(tool, SecurityPolicyMode.STRICT, allowLaunch)
            assertTrue(
                "STRICT mode ($strict) must never downgrade risk compared to STANDARD ($std) for tool='$tool'",
                strict.ordinal >= std.ordinal
            )
        }
    }

    @Test
    fun mr7CompanionToolWhitelistObeysPrivilegeMonotonicityAcrossAll64States() {
        val forbiddenAlways = setOf(
            "ssh_exec", "device_write_file", "device_delete_file",
            "workshop_upsert_mini_app", "plan_create", "auto_send",
            "web_search", "web_fetch", "knowledge_deep_search"
        )
        val forbiddenInVault = setOf(
            com.qiyi.companion.data.agent.SubAgentRunner.COMPANION_HELPER_TOOL_NAME,
            "memory_save", "web_search", "web_fetch", "knowledge_deep_search"
        )
        val bools = listOf(false, true)
        for (helperEnabled in bools) {
            for (musicEnabled in bools) {
                for (deviceAgentEnabled in bools) {
                    for (hasMemoryTools in bools) {
                        for (hasSubAgent in bools) {
                            val normal = QiYiRepository.companionAllowedToolNames(
                                isVault = false,
                                companionHelperEnabled = helperEnabled,
                                musicEnabled = musicEnabled,
                                deviceAgentEnabled = deviceAgentEnabled,
                                hasMemoryTools = hasMemoryTools,
                                hasSubAgent = hasSubAgent
                            )
                            val vault = QiYiRepository.companionAllowedToolNames(
                                isVault = true,
                                companionHelperEnabled = helperEnabled,
                                musicEnabled = musicEnabled,
                                deviceAgentEnabled = deviceAgentEnabled,
                                hasMemoryTools = hasMemoryTools,
                                hasSubAgent = hasSubAgent
                            )

                            // Monotonicity: Vault privilege must ALWAYS be a subset of normal companion privilege
                            assertTrue("Vault tools ($vault) must be subset of normal ($normal)", normal.containsAll(vault))

                            if (!helperEnabled) {
                                assertTrue("helperEnabled=false must produce empty set (normal)", normal.isEmpty())
                                assertTrue("helperEnabled=false must produce empty set (vault)", vault.isEmpty())
                            }
                            if (!musicEnabled) {
                                assertFalse("musicEnabled=false must hide music_control", "music_control" in normal)
                            }
                            if (!deviceAgentEnabled) {
                                assertTrue("deviceAgentEnabled=false must hide all device_* tools", normal.none { it.startsWith("device_") })
                            }
                            if (!hasMemoryTools) {
                                assertFalse("hasMemoryTools=false must hide memory_save", "memory_save" in normal)
                            }
                            if (!hasSubAgent) {
                                assertFalse("hasSubAgent=false must hide ask_agent_helper", com.qiyi.companion.data.agent.SubAgentRunner.COMPANION_HELPER_TOOL_NAME in normal)
                            }
                            assertTrue("Vault must never expose network/main-DB tools", vault.intersect(forbiddenInVault).isEmpty())
                            assertTrue("Companion must never expose high-risk tools", normal.intersect(forbiddenAlways).isEmpty())
                        }
                    }
                }
            }
        }
    }
}
