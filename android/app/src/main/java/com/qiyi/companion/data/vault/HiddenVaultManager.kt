package com.qiyi.companion.data.vault

import com.qiyi.companion.data.QiYiJson
import com.qiyi.companion.data.db.ConversationEntity
import com.qiyi.companion.data.db.KnowledgeChunkEntity
import com.qiyi.companion.data.db.KnowledgeDocumentEntity
import com.qiyi.companion.data.db.MemoryEntity
import com.qiyi.companion.data.db.MessageEntity
import com.qiyi.companion.data.db.PersonaEntity
import com.qiyi.companion.data.knowledge.KnowledgeEngine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.Normalizer
import java.time.Instant
import java.util.Base64
import java.util.Collections
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

data class VaultHeaderV2(
    val slotId: String,
    val kdf: String = "pbkdf2-sha256",
    val iterations: Int = DEFAULT_ITERATIONS,
    val idSalt: String,
    val idHash: String,
    val kdfSalt: String
) {
    companion object {
        const val DEFAULT_ITERATIONS = 210_000
    }
}

data class VaultSticker(
    val id: String,
    val slotId: String,
    val personaId: String,
    val name: String,
    val description: String,
    val tags: String,
    val mime: String,
    val data: ByteArray,
    val animated: Boolean,
    val enabled: Boolean,
    val scene: String,
    val intensity: Int,
    val createdAtIso: String
) {
    override fun equals(other: Any?): Boolean = other is VaultSticker && id == other.id && slotId == other.slotId
    override fun hashCode(): Int = 31 * id.hashCode() + slotId.hashCode()
}

data class UnlockedVaultSummary(
    val slotId: String,
    val personaId: String,
    val personaName: String,
    val docCount: Int,
    val stickerCount: Int
)

sealed interface VaultUnlockOutcome {
    data class Unlocked(val slotId: String, val persona: PersonaEntity) : VaultUnlockOutcome
    data class NeedsSeal(val message: String) : VaultUnlockOutcome
}

object HiddenVaultCrypto {
    private val MAGIC_V2 = "QYV2".toByteArray(Charsets.US_ASCII)
    private val json = QiYiJson.Lenient
    private val secureRandom = SecureRandom()

    fun normalizeVaultId(raw: String): String {
        val clean = Normalizer.normalize(raw, Normalizer.Form.NFKC).trim()
        require(clean.isNotEmpty() && clean.length <= 60 && clean.none { it.code < 0x20 || it.code == 0x7F }) {
            "隐藏空间 ID 需为 1～60 个有效字符。"
        }
        return clean
    }

    fun validatePassword(raw: String, label: String = "密码"): String {
        require(raw.length in 4..128) { "${label}长度需为 4～128 个字符。" }
        require(raw.none { it.code < 0x20 || it.code == 0x7F }) { "${label}不能包含控制字符。" }
        return raw
    }

    fun randomHex(bytes: Int): String {
        val buf = ByteArray(bytes)
        secureRandom.nextBytes(buf)
        return bytesToHex(buf)
    }

    fun bytesToHex(bytes: ByteArray): String =
        bytes.joinToString("") { "%02x".format(it.toInt() and 0xFF) }

    fun hexToBytes(hex: String): ByteArray {
        val clean = hex.trim()
        require(clean.length % 2 == 0) { "无效的十六进制字符串。" }
        return ByteArray(clean.length / 2) { i ->
            clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
    }

    private fun pbkdf2Sha256(utf8Bytes: ByteArray, saltHex: String, iterations: Int): ByteArray {
        // Encode UTF-8 bytes as pure ASCII Base64 so Node.js and all Android API levels match bit-for-bit.
        val asciiChars = Base64.getEncoder().encodeToString(utf8Bytes).toCharArray()
        val salt = hexToBytes(saltHex)
        val spec = PBEKeySpec(asciiChars, salt, iterations, 256)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
            asciiChars.fill('\u0000')
        }
    }

    fun hashVaultId(normalizedId: String, idSaltHex: String, iterations: Int = VaultHeaderV2.DEFAULT_ITERATIONS): ByteArray {
        val input = "id:$normalizedId".toByteArray(Charsets.UTF_8)
        return pbkdf2Sha256(input, idSaltHex, iterations)
    }

    fun deriveVaultKey(
        normalizedId: String,
        password: String,
        kdfSaltHex: String,
        iterations: Int = VaultHeaderV2.DEFAULT_ITERATIONS
    ): ByteArray {
        val input = "$normalizedId\u0000$password".toByteArray(Charsets.UTF_8)
        return pbkdf2Sha256(input, kdfSaltHex, iterations)
    }

    fun verifyVaultId(normalizedId: String, header: VaultHeaderV2): Boolean {
        val computed = hashVaultId(normalizedId, header.idSalt, header.iterations)
        val expected = runCatching { hexToBytes(header.idHash) }.getOrNull() ?: return false
        return MessageDigest.isEqual(computed, expected)
    }

    private fun parseHeaderV2Json(headerBytes: ByteArray, offset: Int, length: Int): VaultHeaderV2? {
        val headerText = String(headerBytes, offset, length, Charsets.UTF_8)
        val obj = runCatching { json.parseToJsonElement(headerText).jsonObject }.getOrNull() ?: return null
        val v = obj["v"]?.jsonPrimitive?.intOrNull ?: return null
        if (v != 2) return null
        val slotId = obj["slotId"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
        val kdf = obj["kdf"]?.jsonPrimitive?.contentOrNull ?: "pbkdf2-sha256"
        val iterations = obj["iterations"]?.jsonPrimitive?.intOrNull ?: VaultHeaderV2.DEFAULT_ITERATIONS
        val idSalt = obj["idSalt"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
        val idHash = obj["idHash"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
        val kdfSalt = obj["kdfSalt"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
        return VaultHeaderV2(slotId, kdf, iterations, idSalt, idHash, kdfSalt)
    }

    fun inspectHeaderV2(bytes: ByteArray): Pair<VaultHeaderV2, Int>? {
        if (bytes.size < 36) return null
        for (i in 0 until 4) {
            if (bytes[i] != MAGIC_V2[i]) return null
        }
        val headerLen = ByteBuffer.wrap(bytes, 4, 4).int
        if (headerLen < 2 || headerLen > 65536 || bytes.size < 8 + headerLen + 28) return null
        val header = parseHeaderV2Json(bytes, 8, headerLen) ?: return null
        return header to (8 + headerLen)
    }

    /**
     * Reads only the QYV2 file prefix + JSON header (~200 bytes) without loading multi-megabyte
     * encrypted bodies into memory during vault discovery & ID verification.
     */
    fun readHeaderOnlyV2(file: File): VaultHeaderV2? {
        val totalLen = file.length()
        if (!file.isFile || totalLen < 36L) return null
        return runCatching {
            FileInputStream(file).use { fis ->
                val prefix = ByteArray(8)
                if (!readExact(fis, prefix)) return@use null
                for (i in 0 until 4) {
                    if (prefix[i] != MAGIC_V2[i]) return@use null
                }
                val headerLen = ByteBuffer.wrap(prefix, 4, 4).int
                if (headerLen < 2 || headerLen > 65536 || totalLen < 8L + headerLen + 28L) return@use null
                val headerBytes = ByteArray(headerLen)
                if (!readExact(fis, headerBytes)) return@use null
                parseHeaderV2Json(headerBytes, 0, headerLen)
            }
        }.getOrNull()
    }

    private fun readExact(input: FileInputStream, dest: ByteArray): Boolean {
        var offset = 0
        while (offset < dest.size) {
            val n = input.read(dest, offset, dest.size - offset)
            if (n <= 0) return false
            offset += n
        }
        return true
    }

    fun encryptPayloadV2(payloadJson: String, key: ByteArray, header: VaultHeaderV2): ByteArray {
        val headerObj = buildJsonObject {
            put("v", 2)
            put("slotId", header.slotId)
            put("kdf", "pbkdf2-sha256")
            put("iterations", header.iterations)
            put("idSalt", header.idSalt)
            put("idHash", header.idHash)
            put("kdfSalt", header.kdfSalt)
        }
        val headerBytes = headerObj.toString().toByteArray(Charsets.UTF_8)
        val compressed = gzip(payloadJson.toByteArray(Charsets.UTF_8))

        val iv = ByteArray(12).also { secureRandom.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        cipher.updateAAD("qiyi-vault:${header.slotId}".toByteArray(Charsets.UTF_8))
        val sealed = cipher.doFinal(compressed)
        // Split Java GCM output [ciphertext || 16B tag] into QYV2 [12B iv || 16B tag || ciphertext]
        val ctLen = sealed.size - 16
        val ciphertext = sealed.copyOfRange(0, ctLen)
        val tag = sealed.copyOfRange(ctLen, sealed.size)

        val out = ByteArrayOutputStream(8 + headerBytes.size + 12 + 16 + ciphertext.size)
        out.write(MAGIC_V2)
        out.write(ByteBuffer.allocate(4).putInt(headerBytes.size).array())
        out.write(headerBytes)
        out.write(iv)
        out.write(tag)
        out.write(ciphertext)
        return out.toByteArray()
    }

    fun decryptPayloadV2(bytes: ByteArray, key: ByteArray): Pair<VaultHeaderV2, JsonObject> {
        val (header, bodyOffset) = inspectHeaderV2(bytes)
            ?: throw IllegalStateException("密室文件格式无效或已损坏。")
        val iv = bytes.copyOfRange(bodyOffset, bodyOffset + 12)
        val tag = bytes.copyOfRange(bodyOffset + 12, bodyOffset + 28)
        val ciphertext = bytes.copyOfRange(bodyOffset + 28, bytes.size)
        val combined = ByteArray(ciphertext.size + tag.size)
        System.arraycopy(ciphertext, 0, combined, 0, ciphertext.size)
        System.arraycopy(tag, 0, combined, ciphertext.size, tag.size)

        val compressed = try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
            cipher.updateAAD("qiyi-vault:${header.slotId}".toByteArray(Charsets.UTF_8))
            cipher.doFinal(combined)
        } catch (_: Exception) {
            throw SecurityException("ID 或密码不正确。")
        }

        val jsonText = gunzip(compressed).toString(Charsets.UTF_8)
        val payload = json.parseToJsonElement(jsonText).jsonObject
        return header to payload
    }

    private fun gzip(input: ByteArray): ByteArray {
        val bos = ByteArrayOutputStream()
        GZIPOutputStream(bos).use { it.write(input) }
        return bos.toByteArray()
    }

    private fun gunzip(input: ByteArray): ByteArray {
        return GZIPInputStream(ByteArrayInputStream(input)).use { it.readBytes() }
    }
}

/**
 * Scheme B Encrypted Hidden Vault Manager for Android:
 * - Zero hidden personas, conversations, messages, knowledge chunks, memories, or stickers are ever written to Room `qiyi.db`.
 * - Persists exclusively to `vaultDir/<slotId>.vault.enc` in QYV2 AES-256-GCM format, 100% interoperable with PC QiYi.
 * - Locking zeroes derived AES keys in memory and releases all decrypted state immediately.
 */
class HiddenVaultManager(
    private val vaultDir: File,
    private val stagingDir: File,
    private val awaitExternalSeed: () -> Unit = {}
) {
    private val json = QiYiJson.Lenient
    private val lock = Any()
    private val persistIoLock = Any()
    private val persistExecutor = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "qiyi-vault-persist").apply { isDaemon = true }
    }
    private val pendingFlushTasks = HashMap<String, ScheduledFuture<*>>()

    private class VaultRuntime(
        val slotId: String,
        val file: File,
        var header: VaultHeaderV2,
        var key: ByteArray,
        var persona: PersonaEntity,
        val documents: MutableList<KnowledgeDocumentEntity>,
        val chunks: MutableList<KnowledgeChunkEntity>,
        val chunkIds: MutableMap<Long, String>,
        val stickers: MutableList<VaultSticker>,
        val conversations: MutableList<ConversationEntity>,
        val messages: MutableList<MessageEntity>,
        val memories: MutableList<MemoryEntity>,
        var nextMessageId: Long,
        var nextChunkRowId: Long
    ) {
        val stickerById: Map<String, VaultSticker> = stickers.associateBy { it.id }
        var chunksSnapshot: List<KnowledgeChunkEntity> = Collections.unmodifiableList(chunks.toList())
        var cachedStickersJson: JsonArray? = null
        var cachedDocsAndChunksJson: Pair<JsonArray, JsonArray>? = null
        var dirty: Boolean = false
        var dirtyGeneration: Long = 0L

        fun invalidateDocCache() {
            cachedDocsAndChunksJson = null
            chunksSnapshot = Collections.unmodifiableList(chunks.toList())
        }

        fun destroy() {
            key.fill(0)
            documents.clear()
            chunks.clear()
            chunksSnapshot = emptyList()
            cachedStickersJson = null
            cachedDocsAndChunksJson = null
            dirty = false
            stickers.forEach { it.data.fill(0) }
            stickers.clear()
            conversations.clear()
            messages.clear()
            memories.clear()
        }
    }

    private val unlockedMap = LinkedHashMap<String, VaultRuntime>()
    private var failedAttempts = 0
    private var lockoutUntilMs = 0L

    private val _revision = MutableStateFlow(0L)
    val revisionFlow: StateFlow<Long> = _revision.asStateFlow()

    private val _unlocked = MutableStateFlow<List<UnlockedVaultSummary>>(emptyList())
    val unlockedFlow: StateFlow<List<UnlockedVaultSummary>> = _unlocked.asStateFlow()

    private fun bumpRevisionLocked() {
        _unlocked.value = unlockedMap.values.map { rt ->
            UnlockedVaultSummary(
                slotId = rt.slotId,
                personaId = rt.persona.id,
                personaName = rt.persona.name,
                docCount = rt.documents.size,
                stickerCount = rt.stickers.size
            )
        }
        _revision.value = _revision.value + 1L
    }

    private fun checkRateLimitLocked() {
        val now = System.currentTimeMillis()
        if (lockoutUntilMs > now) {
            val sec = ((lockoutUntilMs - now + 999L) / 1000L).coerceAtLeast(1L)
            throw SecurityException("尝试次数过多，请 $sec 秒后再试。")
        }
    }

    private fun recordFailureLocked() {
        failedAttempts += 1
        if (failedAttempts >= 5) {
            lockoutUntilMs = System.currentTimeMillis() + 30_000L
            failedAttempts = 0
        }
    }

    private fun resetFailuresLocked() {
        failedAttempts = 0
        lockoutUntilMs = 0L
    }

    fun hasAnyVaultFiles(): Boolean {
        awaitExternalSeed()
        return synchronized(lock) {
            listVaultFilesLocked().isNotEmpty() || listStagedFilesLocked().isNotEmpty()
        }
    }

    fun hasStagedFiles(): Boolean = synchronized(lock) {
        listStagedFilesLocked().isNotEmpty()
    }

    private fun listVaultFilesLocked(): List<File> {
        if (!vaultDir.exists()) return emptyList()
        return vaultDir.listFiles { f -> f.isFile && f.name.endsWith(".vault.enc") }?.toList().orEmpty()
    }

    private fun listStagedFilesLocked(): List<File> {
        if (!stagingDir.exists()) return emptyList()
        return stagingDir.listFiles { f -> f.isFile && f.name.endsWith(".staged.json") }?.toList().orEmpty()
    }

    /**
     * Imports either an encrypted `.vault.enc` (QYV2) file or an unsealed `.staged.json` file.
     * Returns a user-facing summary message without leaking hidden IDs.
     */
    fun importVaultFile(bytes: ByteArray): String = synchronized(lock) {
        val v2 = HiddenVaultCrypto.inspectHeaderV2(bytes)
        if (v2 != null) {
            val (header, _) = v2
            vaultDir.mkdirs()
            val safeSlot = sanitizeSlotId(header.slotId)
            val target = File(vaultDir, "$safeSlot.vault.enc")
            atomicWrite(target, bytes)
            bumpRevisionLocked()
            return "已导入加密密室文件，输入对应 ID 与密码即可解锁。"
        }
        val text = runCatching { bytes.toString(Charsets.UTF_8) }.getOrNull()
            ?: throw IllegalArgumentException("无法识别该密室文件格式（需为 .vault.enc 或 .staged.json）。")
        val obj = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
            ?: throw IllegalArgumentException("密室文件格式无效（需为 .vault.enc 或 .staged.json）。")
        val slotId = obj["slotId"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("待封存文件缺少 slotId 字段。")
        if (obj["idHash"] == null || obj["idSalt"] == null || obj["payload"] == null) {
            throw IllegalArgumentException("待封存密室文件缺少必要校验字段。")
        }
        stagingDir.mkdirs()
        val safeSlot = sanitizeSlotId(slotId)
        val target = File(stagingDir, "$safeSlot.staged.json")
        atomicWrite(target, bytes)
        bumpRevisionLocked()
        return "已导入待封存密室包，请输入对应 ID 并为其设置独立加密密码。"
    }

    fun unlock(vaultId: String, password: String): VaultUnlockOutcome {
        awaitExternalSeed()
        return synchronized(lock) {
            checkRateLimitLocked()
            val normalizedId = HiddenVaultCrypto.normalizeVaultId(vaultId)
            val candidates = listVaultFilesLocked().mapNotNull { file ->
                HiddenVaultCrypto.readHeaderOnlyV2(file)?.let { header -> file to header }
            }
            val matched: Pair<File, VaultHeaderV2>? = when (candidates.size) {
                0 -> null
                1 -> candidates[0].takeIf { HiddenVaultCrypto.verifyVaultId(normalizedId, it.second) }
                else -> {
                    val futures = candidates.map { pair ->
                        CompletableFuture.supplyAsync {
                            if (HiddenVaultCrypto.verifyVaultId(normalizedId, pair.second)) pair else null
                        }
                    }
                    futures.firstNotNullOfOrNull { runCatching { it.join() }.getOrNull() }
                }
            }

            if (matched != null) {
                val (file, header) = matched
                val cleanPass = HiddenVaultCrypto.validatePassword(password)
                val key = HiddenVaultCrypto.deriveVaultKey(normalizedId, cleanPass, header.kdfSalt, header.iterations)
                val bytes = runCatching { file.readBytes() }.getOrElse {
                    key.fill(0)
                    throw SecurityException("读取密室文件失败。")
                }
                val payload = try {
                    HiddenVaultCrypto.decryptPayloadV2(bytes, key).second
                } catch (e: Exception) {
                    key.fill(0)
                    recordFailureLocked()
                    throw SecurityException("ID 或密码不正确。")
                }
                resetFailuresLocked()
                unlockedMap[header.slotId]?.destroy()
                val runtime = hydrateRuntime(header.slotId, file, header, key, payload)
                unlockedMap[header.slotId] = runtime
                bumpRevisionLocked()
                return@synchronized VaultUnlockOutcome.Unlocked(header.slotId, runtime.persona)
            }

            // Check if this ID matches an unsealed staged package
            if (findStagedByIdLocked(normalizedId) != null) {
                return@synchronized VaultUnlockOutcome.NeedsSeal("该隐藏空间尚未设置首次密码，请为其设置专属独立密码完成加密封存。")
            }
            recordFailureLocked()
            throw SecurityException("ID 或密码不正确。")
        }
    }

    fun sealStaged(vaultId: String, password: String, confirmPassword: String): VaultUnlockOutcome.Unlocked = synchronized(lock) {
        checkRateLimitLocked()
        val normalizedId = HiddenVaultCrypto.normalizeVaultId(vaultId)
        val cleanPass = HiddenVaultCrypto.validatePassword(password, "密码")
        require(confirmPassword == cleanPass) { "两次输入的密码不一致。" }

        val match = findStagedByIdLocked(normalizedId)
        if (match == null) {
            recordFailureLocked()
            throw IllegalArgumentException("未找到匹配的待封存隐藏空间 ID，或该空间已完成封存。")
        }
        val (stagedFile, stagedObj) = match
        val slotId = sanitizeSlotId(stagedObj["slotId"]!!.jsonPrimitive.content)
        val payloadObj = stagedObj["payload"]!!.jsonObject

        val idSalt = HiddenVaultCrypto.randomHex(16)
        val idHash = HiddenVaultCrypto.bytesToHex(HiddenVaultCrypto.hashVaultId(normalizedId, idSalt))
        val kdfSalt = HiddenVaultCrypto.randomHex(16)
        val key = HiddenVaultCrypto.deriveVaultKey(normalizedId, cleanPass, kdfSalt)
        val header = VaultHeaderV2(
            slotId = slotId,
            kdf = "pbkdf2-sha256",
            iterations = VaultHeaderV2.DEFAULT_ITERATIONS,
            idSalt = idSalt,
            idHash = idHash,
            kdfSalt = kdfSalt
        )
        vaultDir.mkdirs()
        val encFile = File(vaultDir, "$slotId.vault.enc")
        val encrypted = HiddenVaultCrypto.encryptPayloadV2(payloadObj.toString(), key, header)
        atomicWrite(encFile, encrypted)
        secureErase(stagedFile)
        resetFailuresLocked()

        unlockedMap[slotId]?.destroy()
        val runtime = hydrateRuntime(slotId, encFile, header, key, payloadObj)
        unlockedMap[slotId] = runtime
        bumpRevisionLocked()
        return VaultUnlockOutcome.Unlocked(slotId, runtime.persona)
    }

    fun changePassword(vaultId: String, currentPassword: String, newPassword: String, confirmPassword: String) = synchronized(lock) {
        checkRateLimitLocked()
        val normalizedId = HiddenVaultCrypto.normalizeVaultId(vaultId)
        val oldPass = HiddenVaultCrypto.validatePassword(currentPassword, "原密码")
        val nextPass = HiddenVaultCrypto.validatePassword(newPassword, "新密码")
        require(confirmPassword == nextPass) { "两次输入的新密码不一致。" }

        val rt = unlockedMap.values.firstOrNull { HiddenVaultCrypto.verifyVaultId(normalizedId, it.header) }
        if (rt == null) {
            recordFailureLocked()
            throw SecurityException("ID 或原密码不正确。")
        }
        flushRuntimeLocked(rt)
        val oldKey = HiddenVaultCrypto.deriveVaultKey(normalizedId, oldPass, rt.header.kdfSalt, rt.header.iterations)
        try {
            HiddenVaultCrypto.decryptPayloadV2(rt.file.readBytes(), oldKey)
        } catch (_: Exception) {
            oldKey.fill(0)
            recordFailureLocked()
            throw SecurityException("ID 或原密码不正确。")
        }
        oldKey.fill(0)

        val newIdSalt = HiddenVaultCrypto.randomHex(16)
        val newIdHash = HiddenVaultCrypto.bytesToHex(HiddenVaultCrypto.hashVaultId(normalizedId, newIdSalt))
        val newKdfSalt = HiddenVaultCrypto.randomHex(16)
        val newKey = HiddenVaultCrypto.deriveVaultKey(normalizedId, nextPass, newKdfSalt)
        rt.key.fill(0)
        rt.key = newKey
        rt.header = VaultHeaderV2(
            slotId = rt.slotId,
            kdf = "pbkdf2-sha256",
            iterations = VaultHeaderV2.DEFAULT_ITERATIONS,
            idSalt = newIdSalt,
            idHash = newIdHash,
            kdfSalt = newKdfSalt
        )
        persistNowLocked(rt)
        resetFailuresLocked()
        bumpRevisionLocked()
    }

    fun flushAll() = synchronized(lock) {
        unlockedMap.values.forEach { rt -> flushRuntimeLocked(rt) }
    }

    fun lock(slotId: String? = null) = synchronized(lock) {
        if (slotId.isNullOrBlank()) {
            unlockedMap.values.forEach { rt ->
                flushRuntimeLocked(rt)
                rt.destroy()
            }
            unlockedMap.clear()
        } else {
            unlockedMap.remove(slotId)?.let { rt ->
                flushRuntimeLocked(rt)
                rt.destroy()
            }
        }
        bumpRevisionLocked()
    }

    fun isVaultPersona(personaId: String?): Boolean = synchronized(lock) {
        if (personaId.isNullOrBlank()) return false
        unlockedMap.values.any { it.persona.id == personaId }
    }

    fun slotIdForPersona(personaId: String?): String? = synchronized(lock) {
        if (personaId.isNullOrBlank()) return null
        unlockedMap.values.firstOrNull { it.persona.id == personaId }?.slotId
    }

    fun isVaultConversation(conversationId: String?): Boolean = synchronized(lock) {
        if (conversationId.isNullOrBlank()) return false
        unlockedMap.values.any { rt -> rt.conversations.any { it.id == conversationId } }
    }

    fun allUnlockedPersonas(): List<PersonaEntity> = synchronized(lock) {
        unlockedMap.values.map { it.persona }
    }

    fun getPersona(personaId: String): PersonaEntity? = synchronized(lock) {
        unlockedMap.values.firstOrNull { it.persona.id == personaId }?.persona
    }

    fun updatePersona(
        personaId: String,
        name: String,
        description: String,
        tone: String,
        greeting: String,
        systemPrompt: String,
        avatar: String,
        model: String,
        voiceId: String? = null
    ): PersonaEntity? = synchronized(lock) {
        val rt = unlockedMap.values.firstOrNull { it.persona.id == personaId } ?: return null
        val updated = rt.persona.copy(
            name = name.trim().take(60),
            description = description.trim().take(300),
            tone = tone.trim().take(200),
            greeting = greeting.trim().take(1000),
            systemPrompt = systemPrompt.trim().take(8000),
            avatar = avatar.trim().take(524288),
            model = model.trim().take(160),
            voiceId = voiceId?.trim()?.take(240) ?: rt.persona.voiceId
        )
        rt.persona = updated
        persistLocked(rt)
        bumpRevisionLocked()
        updated
    }

    fun allUnlockedConversations(): List<ConversationEntity> = synchronized(lock) {
        unlockedMap.values.flatMap { it.conversations }.sortedByDescending { it.updatedAt }
    }

    fun getConversation(conversationId: String): ConversationEntity? = synchronized(lock) {
        unlockedMap.values.firstNotNullOfOrNull { rt -> rt.conversations.firstOrNull { it.id == conversationId } }
    }

    fun createConversation(personaId: String, title: String = "新的对话"): ConversationEntity? = synchronized(lock) {
        val rt = unlockedMap.values.firstOrNull { it.persona.id == personaId } ?: return null
        val now = System.currentTimeMillis()
        val conv = ConversationEntity(
            id = "vault-conv-${UUID.randomUUID()}",
            personaId = personaId,
            title = title.trim().ifEmpty { "新的对话" }.take(100),
            mode = "chat",
            createdAt = now,
            updatedAt = now
        )
        rt.conversations.add(0, conv)
        persistLocked(rt)
        bumpRevisionLocked()
        conv
    }

    fun deleteConversation(conversationId: String): Boolean = synchronized(lock) {
        val rt = unlockedMap.values.firstOrNull { r -> r.conversations.any { it.id == conversationId } } ?: return false
        rt.conversations.removeAll { it.id == conversationId }
        rt.messages.removeAll { it.conversationId == conversationId }
        persistLocked(rt)
        bumpRevisionLocked()
        true
    }

    fun renameConversation(conversationId: String, newTitle: String): Boolean = synchronized(lock) {
        val rt = unlockedMap.values.firstOrNull { r -> r.conversations.any { it.id == conversationId } } ?: return false
        val idx = rt.conversations.indexOfFirst { it.id == conversationId }
        if (idx < 0) return false
        rt.conversations[idx] = rt.conversations[idx].copy(
            title = newTitle.trim().take(60),
            updatedAt = System.currentTimeMillis()
        )
        persistLocked(rt)
        bumpRevisionLocked()
        true
    }

    fun messagesOf(conversationId: String): List<MessageEntity> = synchronized(lock) {
        val rt = unlockedMap.values.firstOrNull { r -> r.conversations.any { it.id == conversationId } }
            ?: return emptyList()
        rt.messages.filter { it.conversationId == conversationId }.sortedBy { it.id }
    }

    fun earlierMessages(conversationId: String, beforeId: Long, limit: Int): List<MessageEntity> = synchronized(lock) {
        val all = messagesOf(conversationId).filter { it.id < beforeId }
        if (all.size <= limit) all else all.takeLast(limit)
    }

    fun questionBefore(conversationId: String, messageId: Long): MessageEntity? = synchronized(lock) {
        messagesOf(conversationId).lastOrNull { it.id < messageId && it.role == "user" }
    }

    fun isLatestMessage(conversationId: String, messageId: Long): Boolean = synchronized(lock) {
        messagesOf(conversationId).lastOrNull()?.id == messageId
    }

    fun updateAssistantMessage(
        messageId: Long,
        content: String,
        reasoning: String,
        stickerId: String = "",
        citationsJson: String = "",
        toolTrace: String = ""
    ): Boolean = synchronized(lock) {
        val rt = unlockedMap.values.firstOrNull { r -> r.messages.any { it.id == messageId } } ?: return false
        val idx = rt.messages.indexOfFirst { it.id == messageId }
        if (idx < 0) return false
        val cur = rt.messages[idx]
        rt.messages[idx] = cur.copy(
            content = content,
            reasoning = reasoning,
            stickerId = stickerId,
            citationsJson = citationsJson,
            toolTrace = toolTrace
        )
        val cIdx = rt.conversations.indexOfFirst { it.id == cur.conversationId }
        if (cIdx >= 0) {
            rt.conversations[cIdx] = rt.conversations[cIdx].copy(updatedAt = System.currentTimeMillis())
        }
        persistLocked(rt)
        bumpRevisionLocked()
        true
    }

    fun slotIdForConversation(conversationId: String?): String? = synchronized(lock) {
        if (conversationId.isNullOrBlank()) return null
        unlockedMap.values.firstOrNull { r -> r.conversations.any { it.id == conversationId } }?.slotId
    }

    fun exportEncryptedBytes(slotId: String): ByteArray? = synchronized(lock) {
        val rt = unlockedMap[slotId] ?: return null
        flushRuntimeLocked(rt)
        if (!rt.file.exists()) return null
        rt.file.readBytes()
    }

    fun saveUserMessage(conversationId: String, content: String, imagePathsJson: String = ""): Long? = synchronized(lock) {
        val rt = unlockedMap.values.firstOrNull { r -> r.conversations.any { it.id == conversationId } } ?: return null
        val now = System.currentTimeMillis()
        val msgId = rt.nextMessageId++
        rt.messages.add(
            MessageEntity(
                id = msgId,
                conversationId = conversationId,
                role = "user",
                content = content,
                imagePathsJson = imagePathsJson,
                createdAt = now
            )
        )
        val cIdx = rt.conversations.indexOfFirst { it.id == conversationId }
        if (cIdx >= 0) {
            val cur = rt.conversations[cIdx]
            val nextTitle = if (cur.title == "新的对话") content.trim().replace(Regex("\\s+"), " ").take(28).ifEmpty { "新的对话" } else cur.title
            rt.conversations[cIdx] = cur.copy(title = nextTitle, updatedAt = now)
        }
        persistLocked(rt)
        bumpRevisionLocked()
        msgId
    }

    fun saveAssistantMessage(
        conversationId: String,
        content: String,
        reasoning: String,
        senderPersonaId: String?,
        senderName: String?,
        stickerId: String = "",
        citationsJson: String = "",
        toolTrace: String = ""
    ): Long? = synchronized(lock) {
        val rt = unlockedMap.values.firstOrNull { r -> r.conversations.any { it.id == conversationId } } ?: return null
        val now = System.currentTimeMillis()
        val msgId = rt.nextMessageId++
        rt.messages.add(
            MessageEntity(
                id = msgId,
                conversationId = conversationId,
                role = "assistant",
                content = content,
                reasoning = reasoning,
                senderPersonaId = senderPersonaId,
                senderName = senderName,
                stickerId = stickerId,
                citationsJson = citationsJson,
                toolTrace = toolTrace,
                createdAt = now
            )
        )
        val cIdx = rt.conversations.indexOfFirst { it.id == conversationId }
        if (cIdx >= 0) {
            rt.conversations[cIdx] = rt.conversations[cIdx].copy(updatedAt = now)
        }
        persistLocked(rt)
        bumpRevisionLocked()
        msgId
    }

    fun deleteMessage(messageId: Long): Boolean = synchronized(lock) {
        val rt = unlockedMap.values.firstOrNull { r -> r.messages.any { it.id == messageId } } ?: return false
        rt.messages.removeAll { it.id == messageId }
        persistLocked(rt)
        bumpRevisionLocked()
        true
    }

    fun documentsOfSlot(slotId: String): List<KnowledgeDocumentEntity> = synchronized(lock) {
        unlockedMap[slotId]?.documents?.toList().orEmpty()
    }

    fun chunksOfSlot(slotId: String): List<KnowledgeChunkEntity> = synchronized(lock) {
        unlockedMap[slotId]?.chunksSnapshot.orEmpty()
    }

    fun chunksOfDocument(documentId: String): List<KnowledgeChunkEntity>? = synchronized(lock) {
        val rt = unlockedMap.values.firstOrNull { r -> r.documents.any { it.id == documentId } } ?: return null
        rt.chunks.filter { it.documentId == documentId }.sortedBy { it.chunkIndex }
    }

    fun importDocument(slotId: String, title: String, rawContent: String, sourceName: String = ""): KnowledgeDocumentEntity = synchronized(lock) {
        val rt = unlockedMap[slotId] ?: throw IllegalStateException("该隐藏知识库尚未解锁。")
        val cleanTitle = title.trim().ifEmpty { "未命名文档" }.take(120)
        val cleanContent = rawContent.trim()
        require(cleanContent.isNotEmpty()) { "文档内容不能为空。" }
        val pieces = KnowledgeEngine.chunkText(cleanContent)
        require(pieces.isNotEmpty()) { "未能从文档中解析出有效段落。" }
        val docId = "vdoc-${slotId}-${UUID.randomUUID().toString().take(12)}"
        val now = System.currentTimeMillis()
        val doc = KnowledgeDocumentEntity(
            id = docId,
            title = cleanTitle,
            sourceName = sourceName.trim().take(120),
            chunkCount = pieces.size,
            charCount = cleanContent.length,
            createdAt = now
        )
        rt.documents.add(0, doc)
        pieces.forEachIndexed { idx, content ->
            val rowId = rt.nextChunkRowId++
            rt.chunkIds[rowId] = "vchk-${slotId}-${UUID.randomUUID().toString().take(12)}"
            rt.chunks.add(
                KnowledgeChunkEntity(
                    id = rowId,
                    documentId = docId,
                    documentTitle = cleanTitle,
                    chunkIndex = idx + 1,
                    content = content,
                    embeddingJson = ""
                )
            )
        }
        rt.invalidateDocCache()
        persistLocked(rt)
        bumpRevisionLocked()
        doc
    }

    fun deleteDocument(documentId: String): Boolean = synchronized(lock) {
        val rt = unlockedMap.values.firstOrNull { r -> r.documents.any { it.id == documentId } } ?: return false
        rt.documents.removeAll { it.id == documentId }
        val removedRows = rt.chunks.filter { it.documentId == documentId }.map { it.id }
        rt.chunks.removeAll { it.documentId == documentId }
        removedRows.forEach { rt.chunkIds.remove(it) }
        rt.invalidateDocCache()
        persistLocked(rt)
        bumpRevisionLocked()
        true
    }

    fun allUnlockedMemories(): List<MemoryEntity> = synchronized(lock) {
        unlockedMap.values.flatMap { it.memories }.sortedByDescending { it.updatedAt }
    }

    fun memoriesForPersona(personaId: String): List<MemoryEntity> = synchronized(lock) {
        unlockedMap.values.firstOrNull { it.persona.id == personaId }?.memories?.toList().orEmpty()
    }

    fun saveMemory(
        existingId: String?,
        personaId: String,
        category: String,
        content: String,
        importance: Int,
        isPinned: Boolean
    ): MemoryEntity? = synchronized(lock) {
        val rt = unlockedMap.values.firstOrNull { it.persona.id == personaId } ?: return null
        val now = System.currentTimeMillis()
        val memId = existingId?.takeIf { it.isNotBlank() } ?: "vmem-${rt.slotId}-${UUID.randomUUID().toString().take(12)}"
        val entity = MemoryEntity(
            id = memId,
            personaId = personaId,
            category = category.trim().ifEmpty { "fact" },
            content = content.trim().take(500),
            importance = importance.coerceIn(1, 5),
            isPinned = isPinned,
            createdAt = now,
            updatedAt = now
        )
        val idx = rt.memories.indexOfFirst { it.id == memId }
        if (idx >= 0) rt.memories[idx] = entity else rt.memories.add(0, entity)
        persistLocked(rt)
        bumpRevisionLocked()
        entity
    }

    fun deleteMemory(memoryId: String): Boolean = synchronized(lock) {
        val rt = unlockedMap.values.firstOrNull { r -> r.memories.any { it.id == memoryId } } ?: return false
        rt.memories.removeAll { it.id == memoryId }
        persistLocked(rt)
        bumpRevisionLocked()
        true
    }

    fun setMemoryPinned(memoryId: String, pinned: Boolean): Boolean = synchronized(lock) {
        val rt = unlockedMap.values.firstOrNull { r -> r.memories.any { it.id == memoryId } } ?: return false
        val idx = rt.memories.indexOfFirst { it.id == memoryId }
        if (idx < 0) return false
        rt.memories[idx] = rt.memories[idx].copy(isPinned = pinned, updatedAt = System.currentTimeMillis())
        persistLocked(rt)
        bumpRevisionLocked()
        true
    }

    fun findStickerById(stickerId: String?): VaultSticker? = synchronized(lock) {
        if (stickerId.isNullOrBlank()) return null
        unlockedMap.values.firstNotNullOfOrNull { rt -> rt.stickerById[stickerId] }
    }

    fun matchStickerForPersona(personaId: String, userQuery: String, replyText: String): VaultSticker? = synchronized(lock) {
        val list = unlockedMap.values.firstOrNull { it.persona.id == personaId }?.stickers?.filter { it.enabled }.orEmpty()
        if (list.isEmpty()) return null
        val combined = "$userQuery\n$replyText".lowercase()
        var best: VaultSticker? = null
        var bestScore = 0
        for (stk in list) {
            val tokens = "${stk.name} ${stk.tags} ${stk.description}"
                .split(Regex("[\\s,，、；;|]+"))
                .map { it.trim().lowercase() }
                .filter { it.length >= 2 }
                .distinct()
            var score = 0
            for (tok in tokens) {
                if (combined.contains(tok)) score += if (stk.tags.lowercase().contains(tok)) 2 else 1
            }
            if (score > bestScore) {
                bestScore = score
                best = stk
            }
        }
        if (bestScore >= 2) best else null
    }

    private fun findStagedByIdLocked(normalizedId: String): Pair<File, JsonObject>? {
        for (file in listStagedFilesLocked()) {
            val obj = runCatching { json.parseToJsonElement(file.readText(Charsets.UTF_8)).jsonObject }.getOrNull()
                ?: continue
            val idSalt = obj["idSalt"]?.jsonPrimitive?.contentOrNull ?: continue
            val idHash = obj["idHash"]?.jsonPrimitive?.contentOrNull ?: continue
            val iterations = obj["kdf"]?.jsonObject?.get("iterations")?.jsonPrimitive?.intOrNull
                ?: VaultHeaderV2.DEFAULT_ITERATIONS
            val tempHeader = VaultHeaderV2("staged", "pbkdf2-sha256", iterations, idSalt, idHash, idSalt)
            if (HiddenVaultCrypto.verifyVaultId(normalizedId, tempHeader)) {
                return file to obj
            }
        }
        return null
    }

    private fun hydrateRuntime(
        slotId: String,
        file: File,
        header: VaultHeaderV2,
        key: ByteArray,
        payload: JsonObject
    ): VaultRuntime {
        val pObj = payload["persona"]?.jsonObject ?: throw IllegalStateException("密室数据缺少角色信息。")
        val personaId = pObj["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: "vault-persona-$slotId"
        val persona = PersonaEntity(
            id = personaId,
            name = pObj["name"]?.jsonPrimitive?.contentOrNull ?: slotId,
            description = pObj["description"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            systemPrompt = pObj["systemPrompt"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            tone = pObj["tone"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            greeting = pObj["greeting"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            avatar = pObj["avatar"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            model = pObj["model"]?.jsonPrimitive?.contentOrNull.orEmpty(),
            createdAt = parseTimeMs(pObj["createdAt"]),
            voiceId = pObj["voiceId"]?.jsonPrimitive?.contentOrNull.orEmpty()
        )

        val docTitleMap = HashMap<String, String>()
        val documents = mutableListOf<KnowledgeDocumentEntity>()
        for (el in payload["documents"]?.jsonArray.orEmpty()) {
            val d = el.jsonObject
            val id = d["id"]?.jsonPrimitive?.contentOrNull ?: continue
            val title = d["name"]?.jsonPrimitive?.contentOrNull ?: d["title"]?.jsonPrimitive?.contentOrNull ?: "未命名文档"
            docTitleMap[id] = title
            documents.add(
                KnowledgeDocumentEntity(
                    id = id,
                    title = title,
                    sourceName = d["format"]?.jsonPrimitive?.contentOrNull ?: "md",
                    chunkCount = d["chunkCount"]?.jsonPrimitive?.intOrNull ?: 0,
                    charCount = d["charCount"]?.jsonPrimitive?.intOrNull ?: 0,
                    createdAt = parseTimeMs(d["createdAt"])
                )
            )
        }

        val chunks = mutableListOf<KnowledgeChunkEntity>()
        val chunkIds = HashMap<Long, String>()
        var nextChunkRowId = 1L
        for (el in payload["chunks"]?.jsonArray.orEmpty()) {
            val c = el.jsonObject
            val docId = c["documentId"]?.jsonPrimitive?.contentOrNull ?: continue
            val chunkIdStr = c["id"]?.jsonPrimitive?.contentOrNull ?: "vchk-$nextChunkRowId"
            val rowId = nextChunkRowId++
            chunkIds[rowId] = chunkIdStr
            val heading = c["headingPath"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val body = c["content"]?.jsonPrimitive?.contentOrNull.orEmpty()
            chunks.add(
                KnowledgeChunkEntity(
                    id = rowId,
                    documentId = docId,
                    documentTitle = docTitleMap[docId] ?: heading.ifBlank { "专属知识库" },
                    chunkIndex = c["chunkIndex"]?.jsonPrimitive?.intOrNull ?: 1,
                    content = body,
                    embeddingJson = ""
                )
            )
        }

        val stickers = mutableListOf<VaultSticker>()
        for (el in payload["stickers"]?.jsonArray.orEmpty()) {
            val s = el.jsonObject
            val id = s["id"]?.jsonPrimitive?.contentOrNull ?: continue
            val b64 = s["dataBase64"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val bin = runCatching { Base64.getDecoder().decode(b64) }.getOrElse { ByteArray(0) }
            if (bin.isEmpty()) continue
            stickers.add(
                VaultSticker(
                    id = id,
                    slotId = slotId,
                    personaId = personaId,
                    name = s["name"]?.jsonPrimitive?.contentOrNull ?: id,
                    description = s["description"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    tags = s["tags"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    mime = s["mime"]?.jsonPrimitive?.contentOrNull ?: "image/png",
                    data = bin,
                    animated = s["animated"]?.jsonPrimitive?.booleanOrNull ?: false,
                    enabled = s["enabled"]?.jsonPrimitive?.booleanOrNull ?: true,
                    scene = s["scene"]?.jsonPrimitive?.contentOrNull ?: "general",
                    intensity = s["intensity"]?.jsonPrimitive?.intOrNull ?: 2,
                    createdAtIso = s["createdAt"]?.jsonPrimitive?.contentOrNull ?: Instant.now().toString()
                )
            )
        }

        val conversations = mutableListOf<ConversationEntity>()
        for (el in payload["conversations"]?.jsonArray.orEmpty()) {
            val c = el.jsonObject
            val id = c["id"]?.jsonPrimitive?.contentOrNull ?: continue
            conversations.add(
                ConversationEntity(
                    id = id,
                    personaId = c["personaId"]?.jsonPrimitive?.contentOrNull ?: personaId,
                    title = c["title"]?.jsonPrimitive?.contentOrNull ?: "新的对话",
                    isGroup = false,
                    mode = "chat",
                    createdAt = parseTimeMs(c["createdAt"]),
                    updatedAt = parseTimeMs(c["updatedAt"])
                )
            )
        }

        val messages = mutableListOf<MessageEntity>()
        var maxMsgId = 1L
        for (el in payload["messages"]?.jsonArray.orEmpty()) {
            val m = el.jsonObject
            val convId = m["conversationId"]?.jsonPrimitive?.contentOrNull ?: continue
            val msgId = m["id"]?.jsonPrimitive?.longOrNull ?: maxMsgId
            if (msgId >= maxMsgId) maxMsgId = msgId + 1L
            val stickerId = extractStickerIdFromMessageJson(m)
            messages.add(
                MessageEntity(
                    id = msgId,
                    conversationId = convId,
                    role = m["role"]?.jsonPrimitive?.contentOrNull ?: "user",
                    content = m["content"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    reasoning = m["reasoning"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    senderPersonaId = m["speakerPersonaId"]?.jsonPrimitive?.contentOrNull ?: personaId,
                    senderName = if ((m["role"]?.jsonPrimitive?.contentOrNull ?: "user") == "assistant") persona.name else null,
                    stickerId = stickerId,
                    citationsJson = "",
                    createdAt = parseTimeMs(m["createdAt"])
                )
            )
        }

        val memories = mutableListOf<MemoryEntity>()
        for (el in payload["memories"]?.jsonArray.orEmpty()) {
            val mem = el.jsonObject
            val id = mem["id"]?.jsonPrimitive?.contentOrNull ?: continue
            val rawImp = mem["importance"]?.jsonPrimitive?.doubleOrNull ?: 0.8
            val impInt = if (rawImp <= 1.0) (rawImp * 5.0).toInt().coerceIn(1, 5) else rawImp.toInt().coerceIn(1, 5)
            memories.add(
                MemoryEntity(
                    id = id,
                    personaId = personaId,
                    category = mem["category"]?.jsonPrimitive?.contentOrNull ?: "fact",
                    content = mem["content"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    importance = impInt,
                    isPinned = mem["pinned"]?.jsonPrimitive?.booleanOrNull
                        ?: (mem["pinned"]?.jsonPrimitive?.intOrNull == 1)
                        || (mem["isPinned"]?.jsonPrimitive?.booleanOrNull == true),
                    createdAt = parseTimeMs(mem["createdAt"]),
                    updatedAt = parseTimeMs(mem["reinforcedAt"] ?: mem["updatedAt"] ?: mem["createdAt"])
                )
            )
        }

        return VaultRuntime(
            slotId = slotId,
            file = file,
            header = header,
            key = key,
            persona = persona,
            documents = documents,
            chunks = chunks,
            chunkIds = chunkIds,
            stickers = stickers,
            conversations = conversations,
            messages = messages,
            memories = memories,
            nextMessageId = maxMsgId,
            nextChunkRowId = nextChunkRowId
        )
    }

    private fun extractStickerIdFromMessageJson(m: JsonObject): String {
        m["stickerId"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let { return it }
        val rawAtt = m["attachments"] ?: return ""
        val arr = when (rawAtt) {
            is JsonArray -> rawAtt
            is JsonPrimitive -> runCatching { json.parseToJsonElement(rawAtt.content).jsonArray }.getOrNull()
            else -> null
        } ?: return ""
        for (item in arr) {
            val obj = runCatching { item.jsonObject }.getOrNull() ?: continue
            if (obj["type"]?.jsonPrimitive?.contentOrNull == "sticker") {
                val id = obj["id"]?.jsonPrimitive?.contentOrNull.orEmpty()
                if (id.isNotBlank()) return id
            }
        }
        return ""
    }

    private fun persistLocked(rt: VaultRuntime) {
        rt.dirty = true
        val gen = ++rt.dirtyGeneration
        pendingFlushTasks.remove(rt.slotId)?.cancel(false)
        val slotId = rt.slotId
        pendingFlushTasks[slotId] = persistExecutor.schedule(
            { flushSlotAsync(slotId, gen) },
            220L,
            TimeUnit.MILLISECONDS
        )
    }

    private fun flushRuntimeLocked(rt: VaultRuntime) {
        pendingFlushTasks.remove(rt.slotId)?.cancel(false)
        if (!rt.dirty) return
        persistNowLocked(rt)
    }

    private fun persistNowLocked(rt: VaultRuntime) {
        val payloadStr = buildPayloadJsonLocked(rt).toString()
        val keyCopy = rt.key.copyOf()
        val headerSnap = rt.header
        val fileSnap = rt.file
        rt.dirty = false
        try {
            synchronized(persistIoLock) {
                val encrypted = HiddenVaultCrypto.encryptPayloadV2(payloadStr, keyCopy, headerSnap)
                atomicWrite(fileSnap, encrypted)
            }
        } finally {
            keyCopy.fill(0)
        }
    }

    private fun flushSlotAsync(slotId: String, expectedGen: Long) {
        var payloadStr: String? = null
        var keyCopy: ByteArray? = null
        var headerSnap: VaultHeaderV2? = null
        var fileSnap: File? = null
        synchronized(lock) {
            val rt = unlockedMap[slotId] ?: return
            if (!rt.dirty || rt.dirtyGeneration != expectedGen) return
            payloadStr = buildPayloadJsonLocked(rt).toString()
            keyCopy = rt.key.copyOf()
            headerSnap = rt.header
            fileSnap = rt.file
            rt.dirty = false
        }
        val key = keyCopy ?: return
        try {
            synchronized(persistIoLock) {
                val encrypted = HiddenVaultCrypto.encryptPayloadV2(payloadStr!!, key, headerSnap!!)
                atomicWrite(fileSnap!!, encrypted)
            }
        } catch (_: Exception) {
            // Re-mark dirty if background write failed so next flush or lock retries cleanly
            synchronized(lock) {
                unlockedMap[slotId]?.let { if (it.dirtyGeneration == expectedGen) it.dirty = true }
            }
        } finally {
            key.fill(0)
        }
    }

    private fun buildPayloadJsonLocked(rt: VaultRuntime): JsonObject {
        val nowIso = Instant.now().toString()
        val (docsJson, chunksJson) = rt.cachedDocsAndChunksJson ?: Pair(
            buildJsonArray {
                for (d in rt.documents) {
                    add(buildJsonObject {
                        put("id", d.id)
                        put("name", d.title)
                        put("format", d.sourceName.ifBlank { "md" })
                        put("charCount", d.charCount)
                        put("chunkCount", d.chunkCount)
                        put("createdAt", Instant.ofEpochMilli(d.createdAt).toString())
                    })
                }
            },
            buildJsonArray {
                for (c in rt.chunks) {
                    add(buildJsonObject {
                        put("id", rt.chunkIds[c.id] ?: "vchk-${c.id}")
                        put("documentId", c.documentId)
                        put("chunkIndex", c.chunkIndex)
                        put("content", c.content)
                        put("headingPath", c.documentTitle)
                    })
                }
            }
        ).also { rt.cachedDocsAndChunksJson = it }

        val stickersJson = rt.cachedStickersJson ?: buildJsonArray {
            val encoder = Base64.getEncoder()
            for (s in rt.stickers) {
                add(buildJsonObject {
                    put("id", s.id)
                    put("name", s.name)
                    put("description", s.description)
                    put("tags", s.tags)
                    put("mime", s.mime)
                    put("dataBase64", encoder.encodeToString(s.data))
                    put("animated", s.animated)
                    put("builtin", false)
                    put("enabled", s.enabled)
                    put("scene", s.scene)
                    put("intensity", s.intensity)
                    put("createdAt", s.createdAtIso)
                })
            }
        }.also { rt.cachedStickersJson = it }

        return buildJsonObject {
            put("version", 1)
            put("slotId", rt.slotId)
            put("updatedAt", nowIso)
            put("persona", buildJsonObject {
                put("id", rt.persona.id)
                put("name", rt.persona.name)
                put("description", rt.persona.description)
                put("systemPrompt", rt.persona.systemPrompt)
                put("tone", rt.persona.tone)
                put("greeting", rt.persona.greeting)
                put("avatar", rt.persona.avatar)
                put("model", rt.persona.model)
                put("voiceId", rt.persona.voiceId)
                put("createdAt", Instant.ofEpochMilli(rt.persona.createdAt).toString())
            })
            put("documents", docsJson)
            put("chunks", chunksJson)
            put("stickers", stickersJson)
            put("conversations", buildJsonArray {
                for (c in rt.conversations) {
                    add(buildJsonObject {
                        put("id", c.id)
                        put("personaId", c.personaId)
                        put("title", c.title)
                        put("kind", "direct")
                        put("summaryCursor", 0)
                        put("summarizedAt", Instant.ofEpochMilli(c.updatedAt).toString())
                        put("createdAt", Instant.ofEpochMilli(c.createdAt).toString())
                        put("updatedAt", Instant.ofEpochMilli(c.updatedAt).toString())
                    })
                }
            })
            put("messages", buildJsonArray {
                for (m in rt.messages) {
                    val attJson = if (m.stickerId.isNotBlank()) {
                        val stk = rt.stickerById[m.stickerId]
                        buildJsonArray {
                            add(buildJsonObject {
                                put("type", "sticker")
                                put("id", m.stickerId)
                                put("name", stk?.name ?: m.stickerId)
                                put("animated", stk?.animated ?: false)
                                put("origin", "local")
                                put("imageUrl", "/api/media/sticker-image?id=${m.stickerId}")
                            })
                        }.toString()
                    } else "[]"
                    add(buildJsonObject {
                        put("id", m.id)
                        put("conversationId", m.conversationId)
                        put("role", m.role)
                        put("content", m.content)
                        put("reasoning", m.reasoning)
                        put("sources", "[]")
                        put("recalledMemories", "[]")
                        put("attachments", attJson)
                        put("responseBehavior", "{}")
                        put("musicFeedback", "")
                        put("origin", "user")
                        put("speakerPersonaId", m.senderPersonaId ?: rt.persona.id)
                        put("stickerId", m.stickerId)
                        put("createdAt", Instant.ofEpochMilli(m.createdAt).toString())
                    })
                }
            })
            put("memories", buildJsonArray {
                for (mem in rt.memories) {
                    add(buildJsonObject {
                        put("id", mem.id)
                        put("personaId", rt.persona.id)
                        put("content", mem.content)
                        put("category", mem.category)
                        put("importance", (mem.importance / 5.0).coerceIn(0.2, 1.0))
                        put("confidence", 1.0)
                        put("source", "manual")
                        put("mentions", 1)
                        put("accessCount", 0)
                        put("pinned", mem.isPinned)
                        put("status", "active")
                        put("createdAt", Instant.ofEpochMilli(mem.createdAt).toString())
                        put("reinforcedAt", Instant.ofEpochMilli(mem.updatedAt).toString())
                    })
                }
            })
        }
    }

    private fun parseTimeMs(el: JsonElement?): Long {
        if (el == null || el is JsonNull) return System.currentTimeMillis()
        val p = el.jsonPrimitive
        p.longOrNull?.let { return it }
        val str = p.contentOrNull ?: return System.currentTimeMillis()
        return runCatching { Instant.parse(str).toEpochMilli() }.getOrElse { System.currentTimeMillis() }
    }

    private fun sanitizeSlotId(raw: String): String =
        raw.trim().replace(Regex("[^a-zA-Z0-9_-]"), "_").take(64).ifBlank { "vault" }

    private fun atomicWrite(target: File, data: ByteArray) {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "${target.name}.${UUID.randomUUID()}.tmp")
        try {
            tmp.writeBytes(data)
            if (target.exists() && !target.delete()) {
                // On Windows/Android fallback overwrite if rename fails
                target.writeBytes(data)
                tmp.delete()
            } else if (!tmp.renameTo(target)) {
                target.writeBytes(data)
                tmp.delete()
            }
        } catch (e: Exception) {
            tmp.delete()
            throw e
        }
    }

    private fun secureErase(file: File) {
        if (!file.exists()) return
        runCatching {
            val len = file.length()
            if (len in 1..64_000_000L) {
                val rnd = ByteArray(len.toInt())
                SecureRandom().nextBytes(rnd)
                file.writeBytes(rnd)
            }
        }
        runCatching { file.delete() }
    }
}
