package com.qiyi.companion.data.update

import com.qiyi.companion.data.QiYiJson
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.File
import java.security.MessageDigest
import java.util.Locale

@Serializable
data class UpdateManifest(
    val schemaVersion: Int = 1,
    val channel: String = "",
    val latestVersionCode: Long = 0L,
    val latestVersionName: String = "",
    val minSupportedVersionCode: Long = 0L,
    val forceUpdate: Boolean = false,
    val publishedAt: String = "",
    val releaseNotes: String = "",
    val apkUrl: String = "",
    val backupUrls: List<String> = emptyList(),
    val sha256: String = "",
    val sizeBytes: Long = 0L,
    val rolloutPercent: Int = 100
) {
    fun isForcedFor(currentVersionCode: Long): Boolean =
        forceUpdate || (minSupportedVersionCode > 0L && currentVersionCode < minSupportedVersionCode)

    fun candidateDownloadUrls(): List<String> = buildList {
        val primary = apkUrl.trim()
        if (primary.isNotEmpty()) add(primary)
        for (raw in backupUrls) {
            val clean = raw.trim()
            if (clean.isNotEmpty() && clean !in this) {
                add(clean)
            }
        }
    }
}

sealed interface UpdateDecision {
    data object UpToDate : UpdateDecision
    data class Ignored(val manifest: UpdateManifest) : UpdateDecision
    data class NotRolledOut(val manifest: UpdateManifest) : UpdateDecision
    data class UpdateAvailable(val manifest: UpdateManifest, val forced: Boolean) : UpdateDecision
}

sealed interface AppUpdateState {
    data object Idle : AppUpdateState
    data class Checking(val manual: Boolean) : AppUpdateState
    data class UpToDate(
        val currentVersionName: String,
        val currentVersionCode: Long,
        val manual: Boolean
    ) : AppUpdateState
    data class Available(
        val manifest: UpdateManifest,
        val forced: Boolean,
        val manual: Boolean
    ) : AppUpdateState
    data class Downloading(
        val manifest: UpdateManifest,
        val forced: Boolean,
        val downloadedBytes: Long,
        val totalBytes: Long,
        val progress: Float?,
        val inBackground: Boolean = false
    ) : AppUpdateState
    data class Verifying(
        val manifest: UpdateManifest,
        val forced: Boolean,
        val inBackground: Boolean = false
    ) : AppUpdateState
    data class ReadyToInstall(
        val manifest: UpdateManifest,
        val forced: Boolean,
        val apkFile: File,
        val inBackground: Boolean = false
    ) : AppUpdateState
    data class Error(
        val message: String,
        val manifest: UpdateManifest? = null,
        val forced: Boolean = false,
        val manual: Boolean = true
    ) : AppUpdateState
}

interface ApkPackageVerifier {
    fun verify(apkFile: File, manifest: UpdateManifest, currentVersionCode: Long): Result<Unit>
}

object UpdateValidator {
    const val HEADER_UPDATE_TOKEN = "X-QiYi-Update-Token"
    const val MAX_MANIFEST_BYTES = 256L * 1024L
    const val MAX_APK_BYTES = 512L * 1024L * 1024L
    const val AUTO_CHECK_INTERVAL_MS = 6L * 60L * 60L * 1000L

    private val SHA256_REGEX = Regex("^[0-9a-fA-F]{64}$")

    fun validateUrl(rawUrl: String, allowCleartextLocal: Boolean = false): Result<HttpUrl> {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) {
            return Result.failure(IllegalArgumentException("未配置更新源地址。"))
        }
        val parsed = trimmed.toHttpUrlOrNull()
            ?: return Result.failure(IllegalArgumentException("更新地址格式无效：$trimmed"))
        if (parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) {
            return Result.failure(IllegalArgumentException("更新地址不允许内嵌用户名或密码。"))
        }
        val scheme = parsed.scheme.lowercase(Locale.ROOT)
        if (scheme == "https") {
            return Result.success(parsed)
        }
        if (scheme == "http" && allowCleartextLocal && isLocalOrPrivateHost(parsed.host)) {
            return Result.success(parsed)
        }
        return Result.failure(IllegalArgumentException("出于安全考虑，更新地址必须使用 HTTPS。"))
    }

    fun isLocalOrPrivateHost(host: String): Boolean {
        val lower = host.trim().lowercase(Locale.ROOT).trim('[', ']')
        if (lower == "localhost" || lower == "127.0.0.1" || lower == "::1" || lower == "10.0.2.2") {
            return true
        }
        val parts = lower.split('.')
        if (parts.size == 4) {
            val nums = parts.map { it.toIntOrNull() ?: return false }
            if (nums.any { it !in 0..255 }) return false
            val a = nums[0]
            val b = nums[1]
            if (a == 10) return true
            if (a == 192 && b == 168) return true
            if (a == 172 && b in 16..31) return true
            if (a == 127) return true
        }
        return false
    }

    fun isSameOrigin(a: HttpUrl, b: HttpUrl): Boolean =
        a.scheme.equals(b.scheme, ignoreCase = true) &&
            a.host.equals(b.host, ignoreCase = true) &&
            a.port == b.port

    fun parseAndValidateManifest(
        rawBody: String,
        expectedChannel: String,
        allowCleartextLocal: Boolean = false
    ): Result<UpdateManifest> {
        val trimmed = rawBody.trim()
        if (trimmed.isEmpty()) {
            return Result.failure(IllegalArgumentException("更新清单内容为空。"))
        }
        if (trimmed.toByteArray(Charsets.UTF_8).size > MAX_MANIFEST_BYTES) {
            return Result.failure(IllegalArgumentException("更新清单体积超出安全限制。"))
        }
        if (!trimmed.startsWith("{")) {
            return Result.failure(IllegalArgumentException("更新源返回的不是有效的 JSON 清单（可能被代理拦截或地址有误）。"))
        }
        val decoded = runCatching { QiYiJson.Loose.decodeFromString<UpdateManifest>(trimmed) }
            .getOrElse {
                return Result.failure(IllegalArgumentException("解析更新清单失败：JSON 格式不合法。"))
            }

        if (decoded.schemaVersion != 1) {
            return Result.failure(IllegalArgumentException("不支持的更新清单协议版本：v${decoded.schemaVersion}。"))
        }
        val manifestChannel = decoded.channel.trim()
        val expected = expectedChannel.trim()
        if (manifestChannel.isEmpty() || !manifestChannel.equals(expected, ignoreCase = true)) {
            return Result.failure(
                IllegalArgumentException("更新渠道不匹配（期望 $expected，清单为 ${manifestChannel.ifEmpty { "空" }}），已阻止跨渠道安装。")
            )
        }
        if (decoded.latestVersionCode <= 0L) {
            return Result.failure(IllegalArgumentException("更新清单缺少有效的版本号（latestVersionCode）。"))
        }
        val cleanVersionName = decoded.latestVersionName.trim()
        if (cleanVersionName.isEmpty() || cleanVersionName.length > 64) {
            return Result.failure(IllegalArgumentException("更新清单版本名（latestVersionName）无效。"))
        }
        val cleanSha = decoded.sha256.trim().lowercase(Locale.ROOT)
        if (!SHA256_REGEX.matches(cleanSha)) {
            return Result.failure(IllegalArgumentException("更新清单缺少有效的 SHA-256 校验指纹，已拒绝不安全更新。"))
        }
        if (decoded.sizeBytes !in 1L..MAX_APK_BYTES) {
            return Result.failure(IllegalArgumentException("更新包大小声明异常（${decoded.sizeBytes} 字节）。"))
        }
        if (decoded.rolloutPercent !in 0..100) {
            return Result.failure(IllegalArgumentException("灰度比例 rolloutPercent 超出 0~100 范围。"))
        }

        val primaryUrl = validateUrl(decoded.apkUrl, allowCleartextLocal).getOrElse {
            return Result.failure(IllegalArgumentException("主下载地址无效：${it.message}"))
        }
        val cleanBackups = mutableListOf<String>()
        for (backup in decoded.backupUrls) {
            if (backup.isBlank()) continue
            val validated = validateUrl(backup, allowCleartextLocal).getOrElse {
                return Result.failure(IllegalArgumentException("备用下载地址无效：${it.message}"))
            }
            val s = validated.toString()
            if (s != primaryUrl.toString() && s !in cleanBackups) {
                cleanBackups.add(s)
            }
        }

        return Result.success(
            decoded.copy(
                channel = manifestChannel,
                latestVersionName = cleanVersionName,
                publishedAt = decoded.publishedAt.trim().take(64),
                releaseNotes = decoded.releaseNotes.trim().take(4000),
                apkUrl = primaryUrl.toString(),
                backupUrls = cleanBackups,
                sha256 = cleanSha
            )
        )
    }

    fun evaluateAvailability(
        manifest: UpdateManifest,
        currentVersionCode: Long,
        ignoredVersionCode: Long,
        rolloutBucket: Int,
        manual: Boolean
    ): UpdateDecision {
        if (manifest.latestVersionCode <= currentVersionCode) {
            return UpdateDecision.UpToDate
        }
        val forced = manifest.isForcedFor(currentVersionCode)
        if (!manual && !forced) {
            val safeBucket = rolloutBucket.coerceIn(0, 99)
            if (manifest.rolloutPercent < 100 && safeBucket >= manifest.rolloutPercent) {
                return UpdateDecision.NotRolledOut(manifest)
            }
            if (ignoredVersionCode >= manifest.latestVersionCode) {
                return UpdateDecision.Ignored(manifest)
            }
        }
        return UpdateDecision.UpdateAvailable(manifest, forced)
    }

    fun computeSha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(16 * 1024)
        file.inputStream().use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun verifyDownloadedFileIntegrity(
        file: File,
        expectedSha256: String,
        expectedSizeBytes: Long
    ): Result<Unit> {
        if (!file.isFile) {
            return Result.failure(IllegalStateException("下载的安装包文件不存在。"))
        }
        val actualSize = file.length()
        if (actualSize != expectedSizeBytes) {
            return Result.failure(
                IllegalStateException(
                    "安装包体积校验失败（期望 ${formatByteSize(expectedSizeBytes)}，实际 ${formatByteSize(actualSize)}）。"
                )
            )
        }
        val actualSha = computeSha256Hex(file)
        if (!actualSha.equals(expectedSha256.trim(), ignoreCase = true)) {
            return Result.failure(IllegalStateException("安装包 SHA-256 指纹校验失败，文件可能已损坏或被篡改。"))
        }
        return Result.success(Unit)
    }

    fun formatByteSize(bytes: Long): String {
        if (bytes < 0L) return "未知大小"
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024.0) return String.format(Locale.US, "%.1f MB", mb)
        return String.format(Locale.US, "%.2f GB", mb / 1024.0)
    }

    fun sanitizeErrorBodyMessage(statusCode: Int, urlHost: String): String = when (statusCode) {
        401, 403 -> "更新源拒绝访问（HTTP $statusCode），请检查私有更新口令或服务器权限。"
        404 -> "更新源未找到文件（HTTP 404），请确认 $urlHost 上已上传最新版本文件。"
        429 -> "更新请求过于频繁（HTTP 429），请稍后重试。"
        in 500..599 -> "更新服务器暂时不可用（HTTP $statusCode），请稍后重试。"
        else -> "更新请求失败（HTTP $statusCode）。"
    }
}
