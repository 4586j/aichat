package com.qiyi.companion.data.backup

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.DigestInputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

@Serializable
data class QiYiArchiveCounts(
    val personas: Int = 0,
    val conversations: Int = 0,
    val messages: Int = 0,
    val memories: Int = 0,
    val knowledgeDocuments: Int = 0,
    val diaries: Int = 0,
    val mediaFiles: Int = 0
)

@Serializable
data class QiYiArchiveManifest(
    val format: String = BackupArchiveEngine.ARCHIVE_FORMAT_NAME,
    val version: Int = BackupArchiveEngine.ARCHIVE_FORMAT_VERSION,
    val createdAt: String = "",
    val encrypted: Boolean = false,
    val kdf: String = "",
    val iterations: Int = 0,
    val saltBase64: String = "",
    val ivBase64: String = "",
    val chunkSize: Int = 0,
    val counts: QiYiArchiveCounts = QiYiArchiveCounts()
)

enum class BackupImportFormat {
    PLAIN_JSON,
    ENCRYPTED_JSON,
    PLAIN_ARCHIVE,
    ENCRYPTED_ARCHIVE
}

data class BackupInspection(
    val format: BackupImportFormat,
    val manifest: QiYiArchiveManifest? = null
)

data class ArchiveWriteStats(
    val mediaCount: Int,
    val missingMediaCount: Int,
    val totalBytes: Long
)

data class ArchiveReadResult(
    val payload: BackupPayload,
    val restoredMediaCount: Int,
    val skippedMissingMediaCount: Int,
    val manifest: QiYiArchiveManifest? = null
)

/**
 * Streaming self-contained `.qiyi` ZIP backup archive engine (zero third-party dependencies).
 *
 * Layout (unencrypted archive):
 * - `database.json`          : QiYiBackupEnvelope with portable relative media paths (`media/...`)
 * - `media/chat_images/...`  : Chat image attachments referenced by MessageEntity.imagePathsJson
 * - `media/avatars/...`      : Persona avatars & user avatar
 * - `media/backgrounds/...`  : Custom theme chat backgrounds
 * - `checksums.json`         : SHA-256 hex digest of `database.json` and every `media/...` entry
 * - `manifest.json`          : Format metadata & counts
 *
 * Layout (encrypted archive):
 * - `manifest.json`          : Public metadata + KDF parameters (PBKDF2WithHmacSHA256 + base IV)
 * - `payload.qiyi.enc`       : Chunked AES-256-GCM authenticated stream wrapping the inner archive ZIP
 *
 * Strictly excludes API keys and keystore credentials.
 */
object BackupArchiveEngine {
    const val ARCHIVE_FORMAT_NAME = "qiyi-android-archive"
    const val ARCHIVE_FORMAT_VERSION = 1

    private const val ENTRY_MANIFEST = "manifest.json"
    private const val ENTRY_DATABASE = "database.json"
    private const val ENTRY_CHECKSUMS = "checksums.json"
    private const val ENTRY_ENCRYPTED_PAYLOAD = "payload.qiyi.enc"

    private const val DEFAULT_CHUNK_SIZE = 64 * 1024
    private const val DEFAULT_KDF_ITERATIONS = 120_000
    private const val KDF_ALGORITHM = "PBKDF2WithHmacSHA256"

    private const val MAX_META_BYTES = 2L * 1024L * 1024L
    private const val MAX_DATABASE_BYTES = 128L * 1024L * 1024L
    private const val MAX_SINGLE_MEDIA_BYTES = 32L * 1024L * 1024L
    private const val MAX_TOTAL_UNCOMPRESSED_BYTES = 1024L * 1024L * 1024L
    private const val MAX_ZIP_ENTRIES = 10_000
    private const val MAX_IMPORT_FILE_BYTES = 1024L * 1024L * 1024L

    private val json = Json {
        prettyPrint = false
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private data class StagedMediaEntry(
        val archivePath: String,
        val sourceFile: File
    )

    private class CountingOutputStream(private val delegate: OutputStream) : OutputStream() {
        var bytesWritten: Long = 0L
            private set

        override fun write(b: Int) {
            delegate.write(b)
            bytesWritten++
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            delegate.write(b, off, len)
            bytesWritten += len
        }

        override fun flush() = delegate.flush()
    }

    /** Copies a SAF/external stream to a local temp file with a hard upper size limit. */
    fun copyStreamBounded(input: InputStream, dest: File, maxBytes: Long = MAX_IMPORT_FILE_BYTES): Long {
        var total = 0L
        val buf = ByteArray(64 * 1024)
        BufferedOutputStream(FileOutputStream(dest)).use { out ->
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                total += n
                require(total <= maxBytes) { "备份文件超过大小上限（${maxBytes / (1024 * 1024)}MB）。" }
                out.write(buf, 0, n)
            }
        }
        return total
    }

    /** Inspects an imported backup file without loading large binaries into memory. */
    fun inspectBackupFile(file: File): BackupInspection {
        require(file.exists() && file.isFile && file.length() > 0L) { "备份文件不存在或为空。" }
        if (hasZipMagic(file)) {
            val manifest = readOuterManifest(file)
                ?: throw IllegalArgumentException("不是有效的栖忆归档备份包（缺少 manifest.json）。")
            require(manifest.format == ARCHIVE_FORMAT_NAME) {
                "不是有效的栖忆归档备份包（format=${manifest.format}）。"
            }
            require(manifest.version in 1..ARCHIVE_FORMAT_VERSION) {
                "不支持的栖忆归档版本（version=${manifest.version}）。"
            }
            return BackupInspection(
                format = if (manifest.encrypted) BackupImportFormat.ENCRYPTED_ARCHIVE else BackupImportFormat.PLAIN_ARCHIVE,
                manifest = manifest
            )
        }

        // Legacy or lightweight JSON: detect top-level "format" property without scanning huge bodies
        val topLevelFormat = peekTopLevelJsonFormatField(file)
        return if (topLevelFormat == BackupCodec.ENCRYPTED_FORMAT_NAME) {
            BackupInspection(BackupImportFormat.ENCRYPTED_JSON)
        } else {
            BackupInspection(BackupImportFormat.PLAIN_JSON)
        }
    }

    /** Reads a lightweight/legacy JSON backup file (plain or AES-GCM encrypted) without 20M char cap. */
    fun readJsonBackupFile(file: File, passphrase: String? = null): BackupPayload {
        require(file.exists() && file.length() <= MAX_DATABASE_BYTES) {
            "JSON 备份文件过大或不存在。"
        }
        val raw = file.readText(Charsets.UTF_8)
        val plain = if (BackupCodec.isEncryptedBackup(raw)) {
            val pass = passphrase?.trim().orEmpty()
            require(pass.isNotEmpty()) { "请输入备份解密口令。" }
            BackupCodec.decryptBackupJson(raw, pass)
        } else {
            raw
        }
        return BackupCodec.decodeBackup(plain)
    }

    /**
     * Streams a complete `.qiyi` archive (database + diaries + tags + chat images + avatars + theme backgrounds)
     * directly to [outputStream]. When [passphrase] is non-blank, wraps the inner archive in a chunked
     * AES-256-GCM encrypted stream with zero full-file memory buffering.
     */
    fun writeArchive(
        payload: BackupPayload,
        outputStream: OutputStream,
        passphrase: String? = null
    ): ArchiveWriteStats {
        val cleanPass = passphrase?.trim().orEmpty()
        if (cleanPass.isNotEmpty()) {
            require(cleanPass.length >= 4) { "加密口令至少需要 4 位字符。" }
        }

        val mediaByCanonical = LinkedHashMap<String, StagedMediaEntry>()
        var missingMediaCount = 0
        var mediaSeq = 0

        fun registerMedia(rawPath: String, folder: String): String {
            val file = resolveExistingLocalFile(rawPath)
            if (file == null) {
                if (BackupCodec.isDeviceFilePath(rawPath)) missingMediaCount++
                return ""
            }
            val canonical = runCatching { file.canonicalPath }.getOrElse { file.absolutePath }
            mediaByCanonical[canonical]?.let { return it.archivePath }
            mediaSeq++
            val safeName = sanitizeArchiveFileName(file.name, fallback = "asset_$mediaSeq.bin")
            val archivePath = "media/$folder/${mediaSeq.toString().padStart(4, '0')}_$safeName"
            mediaByCanonical[canonical] = StagedMediaEntry(archivePath, file)
            return archivePath
        }

        val portablePersonas = payload.personas.map { persona ->
            val rawAvatar = persona.avatar.trim()
            val mappedAvatar = if (BackupCodec.isDeviceFilePath(rawAvatar)) {
                registerMedia(rawAvatar, "avatars")
            } else {
                rawAvatar
            }
            persona.copy(avatar = mappedAvatar)
        }

        val mappedUserAvatar = if (BackupCodec.isDeviceFilePath(payload.userAvatar)) {
            registerMedia(payload.userAvatar, "avatars")
        } else {
            payload.userAvatar.trim()
        }

        val portableThemes = payload.customThemes.map { theme ->
            val mappedBg = if (theme.chatBackgroundPath.isNotBlank()) {
                registerMedia(theme.chatBackgroundPath, "backgrounds")
            } else {
                ""
            }
            theme.copy(chatBackgroundPath = mappedBg)
        }

        val portableMessages = payload.messages.map { msg ->
            if (msg.imagePathsJson.isBlank()) {
                msg
            } else {
                val paths = runCatching {
                    json.decodeFromString(ListSerializer(String.serializer()), msg.imagePathsJson)
                }.getOrDefault(emptyList())
                val mapped = paths.mapNotNull { p ->
                    val trimmed = p.trim()
                    if (trimmed.isEmpty()) return@mapNotNull null
                    val rel = registerMedia(trimmed, "chat_images")
                    rel.ifBlank { null }
                }
                val encoded = if (mapped.isEmpty()) "" else json.encodeToString(ListSerializer(String.serializer()), mapped)
                msg.copy(imagePathsJson = encoded)
            }
        }

        val portablePayload = payload.copy(
            personas = portablePersonas,
            messages = portableMessages,
            customThemes = portableThemes,
            userAvatar = mappedUserAvatar
        )
        val mediaEntries = mediaByCanonical.values.toList()
        val counts = QiYiArchiveCounts(
            personas = portablePayload.personas.size,
            conversations = portablePayload.conversations.size,
            messages = portablePayload.messages.size,
            memories = portablePayload.memories.size,
            knowledgeDocuments = portablePayload.knowledgeDocuments.size,
            diaries = portablePayload.diaries.size,
            mediaFiles = mediaEntries.size
        )

        val counting = CountingOutputStream(outputStream)
        val nowIso = utcIsoNow()

        if (cleanPass.isEmpty()) {
            writePlainArchiveZip(portablePayload, mediaEntries, counts, nowIso, counting)
        } else {
            val rng = SecureRandom()
            val salt = ByteArray(16).also { rng.nextBytes(it) }
            val baseIv = ByteArray(12).also { rng.nextBytes(it) }
            val keyBytes = deriveKey(cleanPass, salt, DEFAULT_KDF_ITERATIONS)
            val b64 = Base64.getEncoder()
            val outerManifest = QiYiArchiveManifest(
                format = ARCHIVE_FORMAT_NAME,
                version = ARCHIVE_FORMAT_VERSION,
                createdAt = nowIso,
                encrypted = true,
                kdf = KDF_ALGORITHM,
                iterations = DEFAULT_KDF_ITERATIONS,
                saltBase64 = b64.encodeToString(salt),
                ivBase64 = b64.encodeToString(baseIv),
                chunkSize = DEFAULT_CHUNK_SIZE,
                counts = counts
            )
            ZipOutputStream(BufferedOutputStream(counting)).use { outerZos ->
                writeUtf8ZipEntry(
                    outerZos,
                    ENTRY_MANIFEST,
                    json.encodeToString(QiYiArchiveManifest.serializer(), outerManifest)
                )
                outerZos.putNextEntry(ZipEntry(ENTRY_ENCRYPTED_PAYLOAD))
                ChunkedAesGcmOutputStream(
                    out = outerZos,
                    keyBytes = keyBytes,
                    baseIv = baseIv,
                    chunkSize = DEFAULT_CHUNK_SIZE
                ).use { encOut ->
                    writePlainArchiveZip(portablePayload, mediaEntries, counts, nowIso, encOut)
                }
                outerZos.closeEntry()
            }
        }
        counting.flush()
        return ArchiveWriteStats(
            mediaCount = mediaEntries.size,
            missingMediaCount = missingMediaCount,
            totalBytes = counting.bytesWritten
        )
    }

    /**
     * Reads, decrypts (if encrypted), verifies SHA-256 checksums, safely stages and installs media files
     * under [targetFilesDir], and returns the restored [BackupPayload] with remapped local paths.
     */
    fun readArchive(
        archiveFile: File,
        targetFilesDir: File,
        passphrase: String? = null
    ): ArchiveReadResult {
        val inspection = inspectBackupFile(archiveFile)
        val outerManifest = inspection.manifest
            ?: throw IllegalArgumentException("不是有效的栖忆归档备份包。")

        if (inspection.format == BackupImportFormat.ENCRYPTED_ARCHIVE) {
            val cleanPass = passphrase?.trim().orEmpty()
            require(cleanPass.isNotEmpty()) { "请输入备份解密口令。" }
            val b64 = Base64.getDecoder()
            val salt = runCatching { b64.decode(outerManifest.saltBase64) }.getOrNull()
                ?: throw IllegalArgumentException("加密归档盐值损坏。")
            val baseIv = runCatching { b64.decode(outerManifest.ivBase64) }.getOrNull()
                ?: throw IllegalArgumentException("加密归档 IV 损坏。")
            require(salt.isNotEmpty() && baseIv.size == 12) { "加密归档元数据无效。" }
            val iterations = outerManifest.iterations.coerceIn(10_000, 500_000)
            val chunkSize = outerManifest.chunkSize.coerceIn(4096, 1024 * 1024)
            val keyBytes = deriveKey(cleanPass, salt, iterations)

            ZipInputStream(BufferedInputStream(FileInputStream(archiveFile))).use { outerZis ->
                while (true) {
                    val entry = outerZis.nextEntry ?: break
                    val name = validateArchiveEntryName(entry.name)
                    if (!entry.isDirectory && name == ENTRY_ENCRYPTED_PAYLOAD) {
                        val decStream = ChunkedAesGcmInputStream(
                            input = outerZis,
                            keyBytes = keyBytes,
                            baseIv = baseIv,
                            maxChunkSize = chunkSize
                        )
                        val result = readPlainArchiveZip(decStream, targetFilesDir)
                        decStream.verifyReachedFinalChunk()
                        return result.copy(manifest = outerManifest)
                    }
                    outerZis.closeEntry()
                }
            }
            throw IllegalArgumentException("加密归档缺少数据体（$ENTRY_ENCRYPTED_PAYLOAD）。")
        }

        require(inspection.format == BackupImportFormat.PLAIN_ARCHIVE) {
            "文件不是栖忆归档包格式。"
        }
        BufferedInputStream(FileInputStream(archiveFile)).use { fis ->
            return readPlainArchiveZip(fis, targetFilesDir)
        }
    }

    private fun writePlainArchiveZip(
        portablePayload: BackupPayload,
        mediaEntries: List<StagedMediaEntry>,
        counts: QiYiArchiveCounts,
        nowIso: String,
        targetOut: OutputStream
    ) {
        val checksums = LinkedHashMap<String, String>()
        val innerManifest = QiYiArchiveManifest(
            format = ARCHIVE_FORMAT_NAME,
            version = ARCHIVE_FORMAT_VERSION,
            createdAt = nowIso,
            encrypted = false,
            counts = counts
        )
        ZipOutputStream(BufferedOutputStream(targetOut)).use { zos ->
            // 1. Write manifest.json first so stream inspection never scans past media payloads
            writeUtf8ZipEntry(
                zos,
                ENTRY_MANIFEST,
                json.encodeToString(QiYiArchiveManifest.serializer(), innerManifest)
            )

            // 2. Write database.json & compute SHA-256
            val dbBytes = BackupCodec.encodeBackup(portablePayload).toByteArray(Charsets.UTF_8)
            checksums[ENTRY_DATABASE] = sha256Hex(dbBytes)
            zos.putNextEntry(ZipEntry(ENTRY_DATABASE))
            zos.write(dbBytes)
            zos.closeEntry()

            // 3. Stream each media file with 64KB buffer & compute SHA-256
            val buf = ByteArray(64 * 1024)
            for (item in mediaEntries) {
                val md = MessageDigest.getInstance("SHA-256")
                zos.putNextEntry(ZipEntry(item.archivePath))
                FileInputStream(item.sourceFile).use { fis ->
                    while (true) {
                        val n = fis.read(buf)
                        if (n <= 0) break
                        md.update(buf, 0, n)
                        zos.write(buf, 0, n)
                    }
                }
                zos.closeEntry()
                checksums[item.archivePath] = toHex(md.digest())
            }

            // 4. Write checksums.json
            val checksumsJson = json.encodeToString(
                MapSerializer(String.serializer(), String.serializer()),
                checksums
            )
            writeUtf8ZipEntry(zos, ENTRY_CHECKSUMS, checksumsJson)
        }
    }

    private fun readPlainArchiveZip(inputStream: InputStream, targetFilesDir: File): ArchiveReadResult {
        val stagingRoot = File(targetFilesDir, "backup_staging_${UUID.randomUUID()}").apply { mkdirs() }
        val stagingCanonical = stagingRoot.canonicalPath
        try {
            var manifest: QiYiArchiveManifest? = null
            var expectedChecksums: Map<String, String>? = null
            val actualChecksums = LinkedHashMap<String, String>()
            val stagedMedia = LinkedHashMap<String, File>()
            var stagedDbFile: File? = null
            var entryCount = 0
            var totalBytes = 0L

            ZipInputStream(BufferedInputStream(inputStream)).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    entryCount++
                    require(entryCount <= MAX_ZIP_ENTRIES) { "归档文件条目数过多，已中止恢复。" }
                    val cleanName = validateArchiveEntryName(entry.name)
                    if (!entry.isDirectory) {
                        when {
                            cleanName == ENTRY_MANIFEST -> {
                                val bytes = readEntryBytesBounded(zis, MAX_META_BYTES) { delta ->
                                    totalBytes += delta
                                    require(totalBytes <= MAX_TOTAL_UNCOMPRESSED_BYTES) { "归档总解压体积超过安全上限。" }
                                }
                                manifest = json.decodeFromString(
                                    QiYiArchiveManifest.serializer(),
                                    String(bytes, Charsets.UTF_8)
                                )
                            }

                            cleanName == ENTRY_CHECKSUMS -> {
                                val bytes = readEntryBytesBounded(zis, MAX_META_BYTES) { delta ->
                                    totalBytes += delta
                                    require(totalBytes <= MAX_TOTAL_UNCOMPRESSED_BYTES) { "归档总解压体积超过安全上限。" }
                                }
                                expectedChecksums = json.decodeFromString(
                                    MapSerializer(String.serializer(), String.serializer()),
                                    String(bytes, Charsets.UTF_8)
                                )
                            }

                            cleanName == ENTRY_DATABASE -> {
                                val dbFile = File(stagingRoot, ENTRY_DATABASE)
                                val digest = copyEntryToFileBounded(zis, dbFile, MAX_DATABASE_BYTES) { delta ->
                                    totalBytes += delta
                                    require(totalBytes <= MAX_TOTAL_UNCOMPRESSED_BYTES) { "归档总解压体积超过安全上限。" }
                                }
                                stagedDbFile = dbFile
                                actualChecksums[ENTRY_DATABASE] = digest
                            }

                            isAllowedMediaEntry(cleanName) -> {
                                val dest = File(stagingRoot, cleanName)
                                require(dest.canonicalPath.startsWith(stagingCanonical + File.separator)) {
                                    "检测到非法归档路径：$cleanName"
                                }
                                dest.parentFile?.mkdirs()
                                val digest = copyEntryToFileBounded(zis, dest, MAX_SINGLE_MEDIA_BYTES) { delta ->
                                    totalBytes += delta
                                    require(totalBytes <= MAX_TOTAL_UNCOMPRESSED_BYTES) { "归档总解压体积超过安全上限。" }
                                }
                                stagedMedia[cleanName] = dest
                                actualChecksums[cleanName] = digest
                            }

                            else -> {
                                // Safely drain unknown entries while still respecting total size limit (Zip Bomb protection)
                                drainEntryBounded(zis, MAX_META_BYTES) { delta ->
                                    totalBytes += delta
                                    require(totalBytes <= MAX_TOTAL_UNCOMPRESSED_BYTES) { "归档总解压体积超过安全上限。" }
                                }
                            }
                        }
                    }
                    zis.closeEntry()
                }
            }

            val dbFile = stagedDbFile
                ?: throw IllegalArgumentException("归档包损坏：缺少核心数据文件（$ENTRY_DATABASE）。")
            val expected = expectedChecksums
                ?: throw IllegalArgumentException("归档包损坏：缺少完整性校验清单（$ENTRY_CHECKSUMS）。")
            require(ENTRY_DATABASE in expected) { "校验清单缺少 $ENTRY_DATABASE 条目。" }

            // Verify every declared checksum matches actual extracted digest
            for ((path, expectedHex) in expected) {
                val actualHex = actualChecksums[path]
                    ?: throw IllegalArgumentException("归档完整性校验失败：缺失条目「$path」。")
                if (!actualHex.equals(expectedHex, ignoreCase = true)) {
                    throw IllegalArgumentException("归档完整性校验失败：「$path」内容已损坏或被篡改。")
                }
            }
            // Also reject tampered undeclared media files
            for (actualPath in actualChecksums.keys) {
                if (actualPath !in expected) {
                    throw IllegalArgumentException("归档完整性校验失败：发现未登记的额外条目「$actualPath」。")
                }
            }

            // Decode database payload before touching live media directories
            val decoded = BackupCodec.decodeBackup(dbFile.readText(Charsets.UTF_8))

            // Promote verified media files into targetFilesDir
            val installedMap = LinkedHashMap<String, String>()
            for ((archivePath, stagedFile) in stagedMedia) {
                val targetDirName = when {
                    archivePath.startsWith("media/chat_images/") -> "chat_images"
                    archivePath.startsWith("media/avatars/") -> "avatars"
                    archivePath.startsWith("media/backgrounds/") -> "theme_backgrounds"
                    else -> continue
                }
                val destDir = File(targetFilesDir, targetDirName).apply { mkdirs() }
                val baseName = sanitizeArchiveFileName(stagedFile.name, fallback = "restored.bin")
                val uniqueName = "r_${UUID.randomUUID().toString().take(8)}_$baseName"
                val destFile = File(destDir, uniqueName)
                stagedFile.copyTo(destFile, overwrite = true)
                installedMap[archivePath] = destFile.absolutePath
            }

            // Remap portable media paths back to newly installed local file paths
            var skippedMissing = 0

            fun remapSinglePath(raw: String): String {
                val trimmed = raw.trim()
                if (trimmed.isEmpty()) return ""
                if (BackupCodec.isPortableArchivePath(trimmed)) {
                    val mapped = installedMap[trimmed]
                    if (mapped != null) return mapped
                    skippedMissing++
                    return ""
                }
                return trimmed
            }

            val remappedPersonas = decoded.personas.map { p ->
                p.copy(avatar = remapSinglePath(p.avatar))
            }
            val remappedUserAvatar = remapSinglePath(decoded.userAvatar)
            val remappedThemes = decoded.customThemes.map { t ->
                t.copy(chatBackgroundPath = remapSinglePath(t.chatBackgroundPath))
            }
            val remappedMessages = decoded.messages.map { m ->
                if (m.imagePathsJson.isBlank()) {
                    m
                } else {
                    val rawPaths = runCatching {
                        json.decodeFromString(ListSerializer(String.serializer()), m.imagePathsJson)
                    }.getOrDefault(emptyList())
                    val mapped = rawPaths.mapNotNull { p ->
                        val resolved = remapSinglePath(p)
                        resolved.ifBlank { null }
                    }
                    val encoded = if (mapped.isEmpty()) "" else json.encodeToString(ListSerializer(String.serializer()), mapped)
                    m.copy(imagePathsJson = encoded)
                }
            }

            val finalPayload = decoded.copy(
                personas = remappedPersonas,
                messages = remappedMessages,
                customThemes = remappedThemes,
                userAvatar = remappedUserAvatar
            )
            return ArchiveReadResult(
                payload = finalPayload,
                restoredMediaCount = installedMap.size,
                skippedMissingMediaCount = skippedMissing,
                manifest = manifest
            )
        } finally {
            runCatching { stagingRoot.deleteRecursively() }
        }
    }

    private fun hasZipMagic(file: File): Boolean {
        val header = ByteArray(4)
        val n = FileInputStream(file).use { it.read(header) }
        return n == 4 &&
            header[0] == 0x50.toByte() &&
            header[1] == 0x4B.toByte() &&
            header[2] == 0x03.toByte() &&
            header[3] == 0x04.toByte()
    }

    private fun readOuterManifest(file: File): QiYiArchiveManifest? {
        return runCatching {
            ZipInputStream(BufferedInputStream(FileInputStream(file))).use { zis ->
                var checked = 0
                while (checked < MAX_ZIP_ENTRIES) {
                    val entry = zis.nextEntry ?: break
                    checked++
                    val name = validateArchiveEntryName(entry.name)
                    if (!entry.isDirectory && name == ENTRY_MANIFEST) {
                        val bytes = readEntryBytesBounded(zis, MAX_META_BYTES) {}
                        return@use json.decodeFromString(
                            QiYiArchiveManifest.serializer(),
                            String(bytes, Charsets.UTF_8)
                        )
                    }
                    zis.closeEntry()
                }
                null
            }
        }.getOrNull()
    }

    /**
     * Reads only the leading UTF-8 prefix of a JSON file to extract top-level `"format"` string
     * without reading arbitrarily large JSON files into memory or being fooled by nested message content.
     */
    private fun peekTopLevelJsonFormatField(file: File): String? {
        val headBytes = ByteArray(minOf(file.length(), 16L * 1024L).toInt())
        FileInputStream(file).use { fis ->
            var off = 0
            while (off < headBytes.size) {
                val n = fis.read(headBytes, off, headBytes.size - off)
                if (n <= 0) break
                off += n
            }
        }
        val text = String(headBytes, Charsets.UTF_8)
        var i = 0
        fun skipWs() {
            while (i < text.length && text[i].isWhitespace()) i++
        }
        skipWs()
        if (i >= text.length || text[i] != '{') return null
        i++
        var depth = 1
        while (i < text.length && depth > 0) {
            skipWs()
            if (i >= text.length) break
            when (text[i]) {
                '}' -> {
                    depth--
                    i++
                }
                ',' -> i++
                '"' -> {
                    val key = readJsonStringToken(text, i) ?: return null
                    i = key.second
                    skipWs()
                    if (depth == 1 && i < text.length && text[i] == ':') {
                        i++
                        skipWs()
                        if (key.first == "format" && i < text.length && text[i] == '"') {
                            return readJsonStringToken(text, i)?.first
                        }
                    }
                }
                '{' -> {
                    depth++
                    i++
                }
                '[' -> {
                    depth++
                    i++
                }
                ']' -> {
                    depth--
                    i++
                }
                else -> i++
            }
        }
        return null
    }

    private fun readJsonStringToken(text: String, startQuote: Int): Pair<String, Int>? {
        if (startQuote >= text.length || text[startQuote] != '"') return null
        val sb = StringBuilder()
        var i = startQuote + 1
        while (i < text.length) {
            val ch = text[i]
            if (ch == '\\') {
                if (i + 1 >= text.length) return null
                sb.append(text[i + 1])
                i += 2
            } else if (ch == '"') {
                return sb.toString() to (i + 1)
            } else {
                sb.append(ch)
                i++
            }
        }
        return null
    }

    private fun validateArchiveEntryName(raw: String): String {
        require(!raw.contains('\u0000') && !raw.contains('\\')) { "归档包含非法路径字符。" }
        val clean = raw.trimStart('/')
        require(clean.isNotBlank()) { "归档包含空路径条目。" }
        val segments = clean.split('/')
        require(segments.none { it == ".." || it == "." }) { "检测到不安全的归档路径（Zip Slip 防护已拦截）：$raw" }
        return clean
    }

    private fun isAllowedMediaEntry(cleanName: String): Boolean {
        val parts = cleanName.split('/')
        return parts.size == 3 &&
            parts[0] == "media" &&
            parts[1] in setOf("chat_images", "avatars", "backgrounds") &&
            parts[2].isNotBlank()
    }

    private fun resolveExistingLocalFile(rawPath: String): File? {
        val clean = rawPath.trim()
        if (clean.isEmpty()) return null
        val normalized = if (clean.startsWith("file://")) clean.removePrefix("file://") else clean
        if (!BackupCodec.isDeviceFilePath(normalized)) return null
        val file = File(normalized)
        return if (file.exists() && file.isFile && file.length() > 0L) file else null
    }

    private fun sanitizeArchiveFileName(name: String, fallback: String): String {
        val cleaned = name.replace(Regex("[^A-Za-z0-9._-]"), "_").trim('_', '.')
        return if (cleaned.isBlank()) fallback else cleaned.take(80)
    }

    private fun writeUtf8ZipEntry(zos: ZipOutputStream, entryName: String, content: String) {
        zos.putNextEntry(ZipEntry(entryName))
        zos.write(content.toByteArray(Charsets.UTF_8))
        zos.closeEntry()
    }

    private fun readEntryBytesBounded(
        zis: ZipInputStream,
        maxBytes: Long,
        onBytes: (Long) -> Unit
    ): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var readTotal = 0L
        while (true) {
            val n = zis.read(buf)
            if (n <= 0) break
            readTotal += n
            require(readTotal <= maxBytes) { "归档元数据条目超过安全大小上限。" }
            onBytes(n.toLong())
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private fun copyEntryToFileBounded(
        zis: ZipInputStream,
        dest: File,
        maxBytes: Long,
        onBytes: (Long) -> Unit
    ): String {
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(64 * 1024)
        var readTotal = 0L
        BufferedOutputStream(FileOutputStream(dest)).use { fos ->
            val dis = DigestInputStream(zis, md)
            while (true) {
                val n = dis.read(buf)
                if (n <= 0) break
                readTotal += n
                require(readTotal <= maxBytes) { "归档条目「${dest.name}」超过安全大小上限。" }
                onBytes(n.toLong())
                fos.write(buf, 0, n)
            }
        }
        return toHex(md.digest())
    }

    private fun drainEntryBounded(
        zis: ZipInputStream,
        maxBytes: Long,
        onBytes: (Long) -> Unit
    ) {
        val buf = ByteArray(16 * 1024)
        var readTotal = 0L
        while (true) {
            val n = zis.read(buf)
            if (n <= 0) break
            readTotal += n
            require(readTotal <= maxBytes) { "归档包含异常超大未知条目，已中止恢复。" }
            onBytes(n.toLong())
        }
    }

    private fun deriveKey(passphrase: String, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, iterations, 256)
        return SecretKeyFactory.getInstance(KDF_ALGORITHM).generateSecret(spec).encoded
    }

    private fun deriveChunkIv(baseIv: ByteArray, chunkIndex: Int): ByteArray {
        val iv = baseIv.copyOf()
        iv[8] = (iv[8].toInt() xor ((chunkIndex ushr 24) and 0xFF)).toByte()
        iv[9] = (iv[9].toInt() xor ((chunkIndex ushr 16) and 0xFF)).toByte()
        iv[10] = (iv[10].toInt() xor ((chunkIndex ushr 8) and 0xFF)).toByte()
        iv[11] = (iv[11].toInt() xor (chunkIndex and 0xFF)).toByte()
        return iv
    }

    private fun chunkAad(chunkIndex: Int, isFinal: Boolean): ByteArray = byteArrayOf(
        ((chunkIndex ushr 24) and 0xFF).toByte(),
        ((chunkIndex ushr 16) and 0xFF).toByte(),
        ((chunkIndex ushr 8) and 0xFF).toByte(),
        (chunkIndex and 0xFF).toByte(),
        if (isFinal) 1 else 0
    )

    private fun sha256Hex(bytes: ByteArray): String =
        toHex(MessageDigest.getInstance("SHA-256").digest(bytes))

    private fun toHex(bytes: ByteArray): String {
        val chars = CharArray(bytes.size * 2)
        val hex = "0123456789abcdef"
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            chars[i * 2] = hex[v ushr 4]
            chars[i * 2 + 1] = hex[v and 0x0F]
        }
        return String(chars)
    }

    private fun utcIsoNow(): String = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
        timeZone = TimeZone.getTimeZone("UTC")
    }.format(Date())

    /**
     * Streaming chunked AES-256-GCM writer.
     * Frame format per chunk: `[flag: 1 byte (0=more, 1=final)][cipherLen: 4 bytes BE][ciphertext+16B tag]`.
     * Prevents chunk reordering, modification, and silent truncation via per-chunk IV & AAD.
     */
    private class ChunkedAesGcmOutputStream(
        out: OutputStream,
        keyBytes: ByteArray,
        private val baseIv: ByteArray,
        private val chunkSize: Int
    ) : OutputStream() {
        private val dos = DataOutputStream(out)
        private val keySpec = SecretKeySpec(keyBytes, "AES")
        private val buffer = ByteArray(chunkSize)
        private var buffered = 0
        private var chunkIndex = 0
        private var closed = false

        override fun write(b: Int) {
            if (buffered >= chunkSize) flushChunk(isFinal = false)
            buffer[buffered++] = b.toByte()
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            var pos = off
            var remaining = len
            while (remaining > 0) {
                if (buffered >= chunkSize) flushChunk(isFinal = false)
                val take = minOf(remaining, chunkSize - buffered)
                System.arraycopy(b, pos, buffer, buffered, take)
                buffered += take
                pos += take
                remaining -= take
            }
        }

        private fun flushChunk(isFinal: Boolean) {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.ENCRYPT_MODE,
                keySpec,
                GCMParameterSpec(128, deriveChunkIv(baseIv, chunkIndex))
            )
            cipher.updateAAD(chunkAad(chunkIndex, isFinal))
            val encrypted = cipher.doFinal(buffer, 0, buffered)
            dos.writeByte(if (isFinal) 1 else 0)
            dos.writeInt(encrypted.size)
            dos.write(encrypted)
            buffered = 0
            chunkIndex++
        }

        override fun flush() {
            dos.flush()
        }

        override fun close() {
            if (closed) return
            closed = true
            flushChunk(isFinal = true)
            dos.flush()
        }
    }

    /** Streaming chunked AES-256-GCM reader paired with [ChunkedAesGcmOutputStream]. */
    private class ChunkedAesGcmInputStream(
        input: InputStream,
        keyBytes: ByteArray,
        private val baseIv: ByteArray,
        private val maxChunkSize: Int
    ) : InputStream() {
        private val dis = DataInputStream(input)
        private val keySpec = SecretKeySpec(keyBytes, "AES")
        private var plainBuf = ByteArray(0)
        private var plainPos = 0
        private var chunkIndex = 0
        private var reachedFinal = false

        override fun read(): Int {
            val one = ByteArray(1)
            val n = read(one, 0, 1)
            return if (n <= 0) -1 else (one[0].toInt() and 0xFF)
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            while (plainPos >= plainBuf.size) {
                if (reachedFinal) return -1
                loadNextChunk()
            }
            val take = minOf(len, plainBuf.size - plainPos)
            System.arraycopy(plainBuf, plainPos, b, off, take)
            plainPos += take
            return take
        }

        fun verifyReachedFinalChunk() {
            while (!reachedFinal) {
                loadNextChunk()
            }
        }

        private fun loadNextChunk() {
            try {
                val flagByte = dis.read()
                if (flagByte < 0) {
                    throw IllegalArgumentException("解密失败：加密归档已被截断或损坏。")
                }
                val isFinal = when (flagByte) {
                    0 -> false
                    1 -> true
                    else -> throw IllegalArgumentException("解密失败：加密归档格式损坏。")
                }
                val cipherLen = dis.readInt()
                require(cipherLen in 16..(maxChunkSize + 64)) { "加密分块长度异常。" }
                val cipherBytes = ByteArray(cipherLen)
                dis.readFully(cipherBytes)

                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(
                    Cipher.DECRYPT_MODE,
                    keySpec,
                    GCMParameterSpec(128, deriveChunkIv(baseIv, chunkIndex))
                )
                cipher.updateAAD(chunkAad(chunkIndex, isFinal))
                plainBuf = cipher.doFinal(cipherBytes)
                plainPos = 0
                chunkIndex++
                if (isFinal) {
                    reachedFinal = true
                }
            } catch (e: IllegalArgumentException) {
                throw e
            } catch (_: EOFException) {
                throw IllegalArgumentException("解密失败：加密归档已被截断或损坏。")
            } catch (_: Exception) {
                throw IllegalArgumentException("解密失败：口令错误或备份文件已损坏。")
            }
        }
    }
}
