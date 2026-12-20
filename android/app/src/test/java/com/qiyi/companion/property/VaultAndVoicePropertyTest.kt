@file:OptIn(io.kotest.common.ExperimentalKotest::class)
package com.qiyi.companion.property

import com.qiyi.companion.data.media.CloudTtsProtocol
import com.qiyi.companion.data.media.TtsProviderPreset
import com.qiyi.companion.data.vault.HiddenVaultCrypto
import com.qiyi.companion.data.vault.HiddenVaultManager
import com.qiyi.companion.data.vault.VaultUnlockOutcome
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.arbitrary
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.byte
import io.kotest.property.arbitrary.byteArray
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.float
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.Base64

/**
 * Property-based tests turning every Hidden Vault (QYV2) & Cloud Voice-Cloning TTS bug/invariant
 * into randomized falsifiable checks.
 */
class VaultAndVoicePropertyTest {

    private val cfg = PropTestConfig(iterations = 40, seed = 20261213L)
    private val cryptoCfg = PropTestConfig(iterations = 18, seed = 20261214L)

    @Test
    fun qyv2VaultEncryptDecryptRoundTripsAndBitFlipAlwaysFails() = runTest {
        val vaultIdArb = arbitrary {
            val pool = listOf("小凌云", "作者的分身", "星河-528", "秘密基地 🌙", "Alpha_99", "  前后空格ID  ")
            pool.random(it.random) + "-" + it.random.nextInt(1, 999)
        }
        val passwordArb = arbitrary {
            val prefix = listOf("Pass#", "Xly@", "Auth!", "中文密码").random(it.random)
            prefix + it.random.nextInt(1000, 999999)
        }
        val voiceIdArb = arbitrary {
            listOf("", "speech:xly-${it.random.nextInt(999)}", "minimax_voice_${it.random.nextInt(999)}", "fish-ref-${it.random.nextInt(999)}").random(it.random)
        }

        checkAll(cryptoCfg, vaultIdArb, passwordArb, voiceIdArb, Arb.int(1, 5000)) { vaultId, pass, voiceId, nonce ->
            val norm = HiddenVaultCrypto.normalizeVaultId(vaultId)
            val idSalt = HiddenVaultCrypto.randomHex(16)
            val kdfSalt = HiddenVaultCrypto.randomHex(16)
            val iterations = 1_500 // fast KDF in property loop; crypto primitive identical
            val idHash = HiddenVaultCrypto.bytesToHex(HiddenVaultCrypto.hashVaultId(norm, idSalt, iterations))
            val key = HiddenVaultCrypto.deriveVaultKey(norm, pass, kdfSalt, iterations)

            val payload = buildJsonObject {
                put("version", 1)
                put("slotId", "slot-$nonce")
                put("persona", buildJsonObject {
                    put("id", "vault-persona-$nonce")
                    put("name", norm)
                    put("voiceId", voiceId)
                })
                put("secret", "绝密内容#$nonce")
            }
            val header = com.qiyi.companion.data.vault.VaultHeaderV2(
                slotId = "slot-$nonce",
                kdf = "pbkdf2-sha256",
                iterations = iterations,
                idSalt = idSalt,
                idHash = idHash,
                kdfSalt = kdfSalt
            )
            val encrypted = HiddenVaultCrypto.encryptPayloadV2(payload.toString(), key, header)

            // 1) Round-trip exact equality
            val (parsedHeader, decrypted) = HiddenVaultCrypto.decryptPayloadV2(encrypted, key)
            assertEquals("slot-$nonce", parsedHeader.slotId)
            assertEquals(voiceId, decrypted["persona"]?.jsonObject?.get("voiceId")?.jsonPrimitive?.content)
            assertEquals("绝密内容#$nonce", decrypted["secret"]?.jsonPrimitive?.content)

            // 2) Wrong password must ALWAYS fail decryption
            val wrongKey = HiddenVaultCrypto.deriveVaultKey(norm, pass + "X", kdfSalt, iterations)
            val wrongRes = runCatching { HiddenVaultCrypto.decryptPayloadV2(encrypted, wrongKey) }
            assertTrue("Wrong password must fail", wrongRes.isFailure)

            // 3) Single-byte bit-flip anywhere in ciphertext/IV/tag must ALWAYS fail GCM authentication
            val bodyStart = encrypted.size - 24
            val flipPos = (bodyStart + (nonce % 24)).coerceIn(0, encrypted.lastIndex)
            val tampered = encrypted.copyOf()
            tampered[flipPos] = (tampered[flipPos].toInt() xor 0x01).toByte()
            val tamperRes = runCatching { HiddenVaultCrypto.decryptPayloadV2(tampered, key) }
            assertTrue("Bit-flipped QYV2 blob must fail GCM auth", tamperRes.isFailure)
        }
    }

    @Test
    fun vaultDualSlotIsolationVoiceIdPersistenceAndLockZeroing() = runTest {
        checkAll(PropTestConfig(iterations = 10, seed = 20261215L), Arb.int(100, 9999)) { seed ->
            val root = Files.createTempDirectory("qiyi-prop-vault-").toFile()
            try {
                val mgr = HiddenVaultManager(File(root, "vaults"), File(root, "staging"))
                val idA = "密室A-$seed"
                val idB = "密室B-$seed"
                val passA = "PassA#$seed"
                val passB = "PassB#$seed"

                fun stage(slot: String, vid: String) {
                    val norm = HiddenVaultCrypto.normalizeVaultId(vid)
                    val idSalt = HiddenVaultCrypto.randomHex(16)
                    val idHash = HiddenVaultCrypto.bytesToHex(HiddenVaultCrypto.hashVaultId(norm, idSalt, 1_500))
                    val staged = buildJsonObject {
                        put("version", 2)
                        put("slotId", slot)
                        put("idSalt", idSalt)
                        put("idHash", idHash)
                        put("kdf", buildJsonObject { put("algo", "pbkdf2-sha256"); put("iterations", 1_500) })
                        put("payload", buildJsonObject {
                            put("version", 1)
                            put("slotId", slot)
                            put("persona", buildJsonObject {
                                put("id", "vault-persona-$slot")
                                put("name", vid)
                                put("systemPrompt", "你是$vid")
                                put("voiceId", "init-$slot")
                            })
                            put("documents", buildJsonArray {})
                            put("chunks", buildJsonArray {})
                            put("stickers", buildJsonArray {})
                            put("conversations", buildJsonArray {})
                            put("messages", buildJsonArray {})
                            put("memories", buildJsonArray {})
                        })
                    }
                    File(root, "staging").apply { mkdirs() }
                        .let { File(it, "$slot.staged.json").writeText(staged.toString()) }
                }

                stage("slot-a", idA)
                stage("slot-b", idB)

                val uA = mgr.sealStaged(idA, passA, passA)
                val uB = mgr.sealStaged(idB, passB, passB)
                assertEquals("init-slot-a", uA.persona.voiceId)
                assertEquals("init-slot-b", uB.persona.voiceId)

                // Update voiceId on A; must persist across lock/unlock and never touch B
                mgr.updatePersona(
                    personaId = uA.persona.id,
                    name = uA.persona.name,
                    description = "",
                    tone = "",
                    greeting = "",
                    systemPrompt = uA.persona.systemPrompt,
                    avatar = "",
                    model = "",
                    voiceId = "cloned-voice-a-$seed"
                )
                mgr.lock("slot-a")
                assertNull("Locked slot A persona must vanish", mgr.getPersona(uA.persona.id))
                assertNotNull("Slot B must stay unlocked when only A is locked", mgr.getPersona(uB.persona.id))

                // Cross-password unlock must fail
                assertTrue(runCatching { mgr.unlock(idA, passB) }.isFailure)

                // Re-unlock A with correct password -> updated voiceId intact
                val reloadedA = mgr.unlock(idA, passA) as VaultUnlockOutcome.Unlocked
                assertEquals("cloned-voice-a-$seed", reloadedA.persona.voiceId)

                // Global lock clears both slots completely
                mgr.lock(null)
                assertTrue(mgr.allUnlockedPersonas().isEmpty())
                assertTrue(mgr.allUnlockedConversations().isEmpty())
            } finally {
                root.deleteRecursively()
            }
        }
    }

    @Test
    fun ttsSanitizerIsIdempotentBoundedAndStripsStickersUrlsAndCodeBlocks() = runTest {
        val rawArb = arbitrary {
            val pieces = listOf(
                "宝宝早安", "想你啦", "今天吃什么呀", "[表情:抱抱贴贴]", "[表情:蹭蹭]",
                "[1]", "[12]", " ||| ", "```kotlin\nval x = 1\n```", "https://example.com/secret?a=1",
                "**重点**", "`inline_code`", "   \n\t  "
            )
            buildString {
                repeat(it.random.nextInt(1, 18)) { _ ->
                    append(pieces.random(it.random))
                }
            }
        }
        checkAll(cfg, rawArb) { raw ->
            val once = CloudTtsProtocol.sanitizeTextForSpeech(raw)
            val twice = CloudTtsProtocol.sanitizeTextForSpeech(once)
            assertEquals("sanitizeTextForSpeech must be idempotent", once, twice)
            assertTrue("Length must be <= 1200", once.length <= 1200)
            assertFalse("Must strip [表情:...]", once.contains("[表情:"))
            assertFalse("Must strip URLs", once.contains("https://") || once.contains("http://"))
            assertFalse("Must strip fenced code ticks", once.contains("```"))
            assertFalse("Must normalize ||| separator", once.contains("|||"))
            val sec = CloudTtsProtocol.estimateVoiceSeconds(raw)
            assertTrue("Voice seconds must be in [1, 60]", sec in 1..60)
        }
    }

    @Test
    fun miniMaxHexDecodeRoundTripsAndRejectsCorruptHexOrNonZeroStatus() = runTest {
        val bytesArb = Arb.byteArray(Arb.int(8, 256), Arb.byte())
        checkAll(cfg, bytesArb, Arb.int(1, 9999)) { bytes, errCode ->
            val hex = bytes.joinToString("") { "%02x".format(it) }
            assertArrayEquals(bytes, CloudTtsProtocol.decodeHex(hex))

            val okJson = """{"base_resp":{"status_code":0,"status_msg":"ok"},"data":{"audio":"$hex"}}"""
            assertArrayEquals(bytes, CloudTtsProtocol.parseMiniMaxHexAudio(okJson))

            // Non-zero MiniMax status_code must ALWAYS raise IOException
            val errJson = """{"base_resp":{"status_code":$errCode,"status_msg":"err_$errCode"},"data":{"audio":"$hex"}}"""
            assertTrue(runCatching { CloudTtsProtocol.parseMiniMaxHexAudio(errJson) }.exceptionOrNull() is IOException)

            // Odd-length hex or non-hex chars must ALWAYS fail cleanly
            assertTrue(runCatching { CloudTtsProtocol.decodeHex(hex + "a") }.isFailure)
            assertTrue(runCatching { CloudTtsProtocol.decodeHex("zz" + hex) }.isFailure)
        }
    }

    @Test
    fun ttsUrlValidationBlocksDangerousSchemesAndAllPresetsBuildValidJson() = runTest {
        val badUrlArb = Arb.element(
            "javascript:alert(1)",
            "file:///etc/passwd",
            "ftp://example.com/tts",
            "data:text/html,hi",
            "not a url at all"
        )
        checkAll(cfg, badUrlArb) { bad ->
            assertTrue("Dangerous URL must be rejected: $bad", runCatching { CloudTtsProtocol.validateUrl(bad) }.isFailure)
        }

        val providerArb = Arb.element(TtsProviderPreset.entries)
        checkAll(cfg, providerArb, Arb.float(0.1f, 5.0f)) { preset, rawSpeed ->
            val req = CloudTtsProtocol.buildRequest(
                providerKey = preset.key,
                baseUrl = "",
                model = "",
                speed = rawSpeed,
                text = "测试语音合成句子 ||| 第二句",
                voiceId = "voice-id-123",
                defaultVoice = ""
            )
            assertTrue(req.endpoint.startsWith("https://"))
            val parsed = Json.parseToJsonElement(req.bodyJson).jsonObject
            assertTrue("Prepared payload JSON must not be empty", parsed.isNotEmpty())
        }
    }
}
