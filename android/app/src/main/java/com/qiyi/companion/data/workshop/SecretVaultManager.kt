package com.qiyi.companion.data.workshop

import com.qiyi.companion.data.db.QiYiDatabase
import com.qiyi.companion.data.db.SecretMetadataEntity
import com.qiyi.companion.data.extensions.SkillMarkdownCodec
import com.qiyi.companion.data.prefs.SecurePreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.net.URI
import java.util.Locale

/**
 * Named Android Keystore Secret Vault with Host allowlisting.
 * Secret values live ONLY in EncryptedSharedPreferences (`vault_secret_*`) and are
 * NEVER persisted in Room, backups, `.qiyi-pack.zip`, or AI prompt context.
 */
class SecretVaultManager(
    private val db: QiYiDatabase,
    private val prefs: SecurePreferences
) {
    val metadata: Flow<List<SecretMetadataEntity>> = db.secretMetadataDao().observeAll()

    suspend fun saveSecret(
        rawName: String,
        description: String,
        allowedHostsRaw: String,
        newSecretValue: String?
    ): SecretMetadataEntity = withContext(Dispatchers.IO) {
        val name = normalizeSecretName(rawName)
        require(name.isNotEmpty()) { "凭据名称不能为空，仅支持字母、数字、下划线或连字符。" }
        require(!isReservedInternalSecretName(name)) { "凭据名称使用了内部保留前缀，请更换名称。" }
        val hosts = parseAllowedHosts(allowedHostsRaw)
        require(hosts.isNotEmpty()) { "请至少填写一个允许发送该凭据的目标域名或内网 IP（allowedHosts）。" }

        val existing = db.secretMetadataDao().getByName(name)
        val hasExistingValue = prefs.hasVaultSecret(name)
        require(!newSecretValue.isNullOrBlank() || hasExistingValue) { "首次创建凭据时必须填写密钥内容。" }

        val now = System.currentTimeMillis()
        val entity = SecretMetadataEntity(
            name = name,
            description = description.trim().take(200),
            allowedHostsJson = SkillMarkdownCodec.encodeStringList(hosts),
            createdAt = existing?.createdAt ?: now,
            updatedAt = now
        )
        db.secretMetadataDao().upsert(entity)
        if (!newSecretValue.isNullOrBlank()) {
            prefs.saveVaultSecret(name, newSecretValue.trim())
        }
        entity
    }

    suspend fun deleteSecret(name: String) = withContext(Dispatchers.IO) {
        val clean = normalizeSecretName(name)
        if (clean.isEmpty()) return@withContext
        prefs.deleteVaultSecret(clean)
        db.secretMetadataDao().deleteByName(clean)
    }

    fun hasSecretValue(name: String): Boolean = prefs.hasVaultSecret(normalizeSecretName(name))

    suspend fun resolveTemplatesForTarget(
        targetUrl: String,
        templates: List<String>
    ): List<String> = withContext(Dispatchers.IO) {
        val needed = extractReferencedSecrets(*templates.toTypedArray())
        if (needed.isEmpty()) return@withContext templates

        val metadataMap = HashMap<String, List<String>>()
        for (secretName in needed) {
            val meta = db.secretMetadataDao().getByName(secretName)
                ?: throw IllegalStateException("未在凭据库中找到「$secretName」，请先前往 工坊 -> 凭据库 添加该凭据并绑定允许域名。")
            metadataMap[secretName] = SkillMarkdownCodec.decodeStringList(meta.allowedHostsJson)
        }

        templates.map { tpl ->
            resolveSecretTemplates(
                template = tpl,
                targetUrl = targetUrl,
                metadataByName = metadataMap,
                secretLookup = { key -> prefs.getVaultSecret(key) }
            )
        }
    }

    companion object {
        private val SECRET_PLACEHOLDER_REGEX = Regex("""\{\{\s*secret\s*:\s*([a-zA-Z0-9_-]{1,40})\s*\}\}""")

        fun isReservedInternalSecretName(name: String): Boolean {
            val clean = name.trim().lowercase(Locale.US)
            return clean.startsWith("ssh_pwd_") || clean.startsWith("ssh_key_") || clean.startsWith("ssh_pass_")
        }

        fun sanitizeUrlForHostCheck(rawUrl: String): String =
            SECRET_PLACEHOLDER_REGEX.replace(rawUrl.trim(), "qiyi_secret_placeholder")

        fun normalizeSecretName(raw: String): String =
            raw.trim()
                .lowercase(Locale.US)
                .replace(Regex("[^a-z0-9_-]+"), "_")
                .trim('_', '-')
                .take(40)

        fun parseAllowedHosts(raw: String): List<String> {
            return raw.split(',', '\n', ';', ' ')
                .mapNotNull { token ->
                    var host = token.trim().lowercase(Locale.US)
                    if (host.isEmpty()) return@mapNotNull null
                    if (host.contains("://")) {
                        host = runCatching { URI(host).host.orEmpty() }.getOrDefault("")
                    }
                    host = if (host.startsWith("[")) {
                        val close = host.indexOf(']')
                        if (close > 0) host.substring(1, close) else host.trim('[', ']')
                    } else {
                        host.substringBefore('/').substringBefore(':').trim()
                    }
                    if (host.isEmpty() || host.contains("..") || host == "*") return@mapNotNull null
                    if (host.startsWith("*.")) {
                        val suffix = host.removePrefix("*.")
                        if (!suffix.contains('.') || suffix.startsWith('.') || suffix.endsWith('.')) {
                            return@mapNotNull null
                        }
                    }
                    host
                }
                .distinct()
                .take(24)
        }

        fun isPrivateLanHost(host: String): Boolean {
            val h = host.trim().lowercase(Locale.US).trimStart('[').trimEnd(']')
            if (h == "localhost" || h == "::1" || h == "0:0:0:0:0:0:0:1" || h.endsWith(".local")) return true
            val parts = h.split('.')
            if (parts.size != 4) return false
            val nums = parts.map { it.toIntOrNull() ?: return false }
            if (nums.any { it < 0 || it > 255 }) return false
            val (a, b, _, _) = nums
            return a == 10 ||
                a == 127 ||
                (a == 192 && b == 168) ||
                (a == 172 && b in 16..31)
        }

        fun isHostAllowedForSecret(targetUrl: String, allowedHosts: List<String>): Boolean {
            if (allowedHosts.isEmpty()) return false
            val uri = runCatching { URI(sanitizeUrlForHostCheck(targetUrl)) }.getOrNull() ?: return false
            val scheme = uri.scheme?.lowercase(Locale.US) ?: return false
            val host = uri.host?.lowercase(Locale.US)?.trimStart('[')?.trimEnd(']') ?: return false

            if (scheme == "http") {
                if (!isPrivateLanHost(host)) return false
            } else if (scheme != "https") {
                return false
            }

            return allowedHosts.any { rawPattern ->
                val pattern = rawPattern.trim().lowercase(Locale.US).trimStart('[').trimEnd(']')
                when {
                    pattern.isEmpty() -> false
                    pattern.startsWith("*.") -> {
                        val suffix = pattern.removePrefix("*") // ".example.com"
                        suffix.count { it == '.' } >= 2 && host.endsWith(suffix) && host.length > suffix.length
                    }
                    else -> host == pattern
                }
            }
        }

        fun extractReferencedSecrets(vararg templates: String): Set<String> {
            val out = LinkedHashSet<String>()
            for (tpl in templates) {
                for (m in SECRET_PLACEHOLDER_REGEX.findAll(tpl)) {
                    out.add(m.groupValues[1].lowercase(Locale.US))
                }
            }
            return out
        }

        fun resolveSecretTemplates(
            template: String,
            targetUrl: String,
            metadataByName: Map<String, List<String>>,
            secretLookup: (String) -> String,
            transformValue: (String) -> String = { it }
        ): String {
            if (!SECRET_PLACEHOLDER_REGEX.containsMatchIn(template)) return template
            val safeTargetUrl = sanitizeUrlForHostCheck(targetUrl)
            return SECRET_PLACEHOLDER_REGEX.replace(template) { match ->
                val name = match.groupValues[1].lowercase(Locale.US)
                require(!isReservedInternalSecretName(name)) { "安全阻断：禁止跨模块访问内部保留凭据「$name」。" }
                val allowed = metadataByName[name]
                    ?: throw IllegalStateException("凭据「$name」未配置允许域名白名单。")
                if (!isHostAllowedForSecret(safeTargetUrl, allowed)) {
                    val host = runCatching { URI(safeTargetUrl).host }.getOrNull().orEmpty()
                    val scheme = runCatching { URI(safeTargetUrl).scheme }.getOrNull().orEmpty()
                    if (scheme.equals("http", ignoreCase = true) && !isPrivateLanHost(host)) {
                        throw IllegalStateException("安全阻断：公网地址发送凭据「$name」必须使用 https://，禁止明文 http://。")
                    }
                    throw IllegalStateException("安全阻断：目标域名「$host」不在凭据「$name」的允许域名白名单中。")
                }
                val secretVal = secretLookup(name)
                require(secretVal.isNotBlank()) { "凭据「$name」密钥为空，请在 凭据库 中重新录入。" }
                transformValue(secretVal)
            }
        }
    }
}
