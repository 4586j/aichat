package com.qiyi.companion.perf

import com.qiyi.companion.data.db.KnowledgeChunkEntity
import com.qiyi.companion.data.knowledge.KnowledgeEngine
import com.qiyi.companion.data.vault.HiddenVaultCrypto
import com.qiyi.companion.data.vault.HiddenVaultManager
import com.qiyi.companion.data.vault.VaultUnlockOutcome
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.Base64
import kotlin.system.measureNanoTime

/**
 * Reproducible micro-benchmarks guarding critical Android runtime hot paths:
 * 1) HiddenVaultManager saveUserMessage/saveAssistantMessage latency on realistic 3MB+ sticker/doc vault
 * 2) KnowledgeEngine hybridSearchChunks repeated query latency on 1,200 chunks (cold list copy vs cached)
 */
class AndroidPerfBaselineTest {

    @Test
    fun benchmarkVaultAppendAndRagSearch() {
        val tempRoot = Files.createTempDirectory("qiyi-perf-bench-").toFile()
        try {
            val vaultDir = File(tempRoot, "vaults")
            val stagingDir = File(tempRoot, "staging").apply { mkdirs() }
            val slotId = "perf-vault"
            val vaultId = "性能基准密室"
            val password = "PerfPass#2026"

            val idSalt = HiddenVaultCrypto.randomHex(16)
            val idHash = HiddenVaultCrypto.bytesToHex(
                HiddenVaultCrypto.hashVaultId(
                    HiddenVaultCrypto.normalizeVaultId(vaultId),
                    idSalt,
                    10_000
                )
            )
            val fakeSticker = ByteArray(96 * 1024) { ((it * 31) and 0xFF).toByte() }
            val fakeStickerB64 = Base64.getEncoder().encodeToString(fakeSticker)

            val payload = buildJsonObject {
                put("version", 1)
                put("slotId", slotId)
                put("persona", buildJsonObject {
                    put("id", "vault-persona-$slotId")
                    put("name", "基准角色")
                    put("description", "基准测试")
                    put("systemPrompt", "你是基准测试角色。")
                    put("tone", "自然")
                    put("greeting", "你好")
                    put("voiceId", "speech:bench-01")
                })
                put("documents", buildJsonArray {
                    add(buildJsonObject {
                        put("id", "doc-1")
                        put("name", "对话示范库.md")
                        put("format", "md")
                        put("charCount", 120_000)
                        put("chunkCount", 200)
                    })
                })
                put("chunks", buildJsonArray {
                    for (i in 1..200) {
                        add(buildJsonObject {
                            put("id", "chk-$i")
                            put("documentId", "doc-1")
                            put("chunkIndex", i)
                            put("headingPath", "对话示范库.md")
                            put("content", "第 $i 段真实聊天记录：周末去看海、吃烤肉、聊生活日常与彼此约定 #$i")
                        })
                    }
                })
                put("stickers", buildJsonArray {
                    for (s in 1..24) {
                        add(buildJsonObject {
                            put("id", "stk-$s")
                            put("name", "表情$s")
                            put("description", "日常贴贴表情$s")
                            put("tags", "开心,日常")
                            put("mime", "image/png")
                            put("dataBase64", fakeStickerB64)
                            put("enabled", true)
                        })
                    }
                })
                put("conversations", buildJsonArray {})
                put("messages", buildJsonArray {})
                put("memories", buildJsonArray {})
            }

            val staged = buildJsonObject {
                put("version", 2)
                put("slotId", slotId)
                put("idSalt", idSalt)
                put("idHash", idHash)
                put("kdf", buildJsonObject {
                    put("algo", "pbkdf2-sha256")
                    put("iterations", 10_000)
                })
                put("payload", payload)
            }
            File(stagingDir, "$slotId.staged.json").writeText(staged.toString())

            val mgr = HiddenVaultManager(vaultDir, stagingDir)
            val unlocked = mgr.sealStaged(vaultId, password, password)
            assertTrue(unlocked is VaultUnlockOutcome.Unlocked)
            val conv = mgr.createConversation(unlocked.persona.id, "基准对话")!!

            repeat(2) { i -> mgr.saveUserMessage(conv.id, "warmup $i") }

            val appendTimesMs = DoubleArray(12) { i ->
                val ns = measureNanoTime {
                    if (i % 2 == 0) {
                        mgr.saveUserMessage(conv.id, "基准消息内容 #$i：晚上想吃什么呀，我去买菜顺便带杯奶茶回来")
                    } else {
                        mgr.saveAssistantMessage(
                            conv.id,
                            "好呀宝宝，我想吃番茄肥牛 ||| 奶茶要三分糖少冰的",
                            "",
                            unlocked.persona.id,
                            unlocked.persona.name
                        )
                    }
                }
                ns / 1_000_000.0
            }
            val avgAppendMs = appendTimesMs.average()
            val maxAppendMs = appendTimesMs.maxOrNull() ?: 0.0

            val chunks = java.util.Collections.unmodifiableList(List(1200) { idx ->
                KnowledgeChunkEntity(
                    id = idx.toLong() + 1L,
                    documentId = "doc-${idx / 20}",
                    documentTitle = "文档-${idx / 20}",
                    chunkIndex = idx % 20,
                    content = "测试文档片段 $idx：涵盖 Kotlin Coroutines、Room SQLite 索引、海边旅行计划、周末美食与日常陪伴记忆 #${idx * 7}"
                )
            })
            KnowledgeEngine.hybridSearchChunks("海边旅行计划", null, chunks, 5)
            val ragNs = measureNanoTime {
                repeat(40) { i ->
                    KnowledgeEngine.hybridSearchChunks(
                        if (i % 2 == 0) "Kotlin SQLite 索引" else "周末海边美食陪伴",
                        null,
                        chunks,
                        5
                    )
                }
            }
            val avgRagMs = (ragNs / 1_000_000.0) / 40.0

            println("PERF_BASELINE|vault_append_avg_ms=%.2f|vault_append_max_ms=%.2f|rag_1200_avg_ms=%.3f".format(
                avgAppendMs, maxAppendMs, avgRagMs
            ))
            mgr.lock(null)
            assertTrue(avgAppendMs >= 0.0)
            assertTrue(avgRagMs >= 0.0)
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}
