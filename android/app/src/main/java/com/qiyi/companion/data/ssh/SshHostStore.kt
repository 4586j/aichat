package com.qiyi.companion.data.ssh

import android.content.Context
import com.qiyi.companion.data.prefs.SecurePreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import com.qiyi.companion.data.QiYiJson
import java.util.UUID

@Serializable
data class SshHostProfile(
    val id: String,
    val alias: String,
    val host: String,
    val port: Int = 22,
    val username: String = "root",
    /** "password" or "key" */
    val authType: String = "password",
    val tags: String = "",
    val note: String = "",
    /** SHA-256 fingerprint pinned on first trust (TOFU) */
    val trustedFingerprint: String = "",
    val lastConnectedAt: Long = 0L,
    val createdAt: Long = System.currentTimeMillis()
)

data class ParsedSshHint(
    val username: String = "",
    val host: String = "",
    val port: Int = 22
)

/**
 * Local SSH host registry.
 * Non-secret metadata lives in plain SharedPreferences JSON; passwords, private keys, and passphrases
 * live EXCLUSIVELY in Android Keystore-backed EncryptedSharedPreferences via SecurePreferences.
 */
class SshHostStore(
    context: Context,
    private val prefs: SecurePreferences
) {
    private val appContext = context.applicationContext ?: context
    private val storePrefs by lazy { appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    private val json = QiYiJson.WithDefaults
    private val loadLock = Any()
    @Volatile
    private var loaded = false

    private val _hosts = MutableStateFlow<List<SshHostProfile>>(emptyList())
    val hosts: StateFlow<List<SshHostProfile>> = _hosts.asStateFlow()

    fun ensureLoaded() {
        if (loaded) return
        synchronized(loadLock) {
            if (!loaded) {
                _hosts.value = readHostsInternal()
                loaded = true
            }
        }
    }

    fun listHosts(): List<SshHostProfile> {
        ensureLoaded()
        return _hosts.value
    }

    fun findHost(idOrAlias: String): SshHostProfile? {
        ensureLoaded()
        val needle = idOrAlias.trim()
        if (needle.isEmpty()) return null
        return _hosts.value.firstOrNull { it.id == needle }
            ?: _hosts.value.firstOrNull { it.alias.equals(needle, ignoreCase = true) }
            ?: _hosts.value.firstOrNull { it.host.equals(needle, ignoreCase = true) }
    }

    fun saveHost(
        id: String? = null,
        alias: String,
        host: String,
        port: Int = 22,
        username: String = "root",
        authType: String = "password",
        tags: String = "",
        note: String = "",
        password: String? = null,
        privateKey: String? = null,
        passphrase: String? = null
    ): SshHostProfile {
        ensureLoaded()
        val cleanHost = host.trim()
        require(cleanHost.isNotEmpty()) { "主机地址不能为空。" }
        val cleanUser = username.trim().ifEmpty { "root" }
        val cleanPort = port.coerceIn(1, 65535)
        val cleanAlias = alias.trim().ifEmpty { "$cleanUser@$cleanHost" }.take(40)
        val cleanAuth = if (authType == "key") "key" else "password"

        val existing = id?.let { target -> _hosts.value.firstOrNull { it.id == target } }
        val finalId = existing?.id ?: ("ssh_" + UUID.randomUUID().toString().replace("-", "").take(10))

        // Reset TOFU fingerprint if host or port changed
        val fingerprint = if (existing != null && existing.host == cleanHost && existing.port == cleanPort) {
            existing.trustedFingerprint
        } else {
            ""
        }

        val profile = SshHostProfile(
            id = finalId,
            alias = cleanAlias,
            host = cleanHost,
            port = cleanPort,
            username = cleanUser,
            authType = cleanAuth,
            tags = tags.trim().take(80),
            note = note.trim().take(200),
            trustedFingerprint = fingerprint,
            lastConnectedAt = existing?.lastConnectedAt ?: 0L,
            createdAt = existing?.createdAt ?: System.currentTimeMillis()
        )

        // Secrets go ONLY to isolated SSH namespace in Keystore-backed EncryptedSharedPreferences
        if (!password.isNullOrBlank()) {
            prefs.saveSshSecret(passwordSecretKey(finalId), password)
        }
        if (!privateKey.isNullOrBlank()) {
            prefs.saveSshSecret(privateKeySecretKey(finalId), privateKey.trim())
        }
        if (passphrase != null) {
            if (passphrase.isBlank()) {
                prefs.deleteSshSecret(passphraseSecretKey(finalId))
            } else {
                prefs.saveSshSecret(passphraseSecretKey(finalId), passphrase)
            }
        }

        val updated = _hosts.value.filterNot { it.id == finalId }.toMutableList()
        updated.add(0, profile)
        writeHostsInternal(updated)
        return profile
    }

    fun deleteHost(hostId: String) {
        ensureLoaded()
        prefs.deleteSshSecret(passwordSecretKey(hostId))
        prefs.deleteSshSecret(privateKeySecretKey(hostId))
        prefs.deleteSshSecret(passphraseSecretKey(hostId))
        val updated = _hosts.value.filterNot { it.id == hostId }
        writeHostsInternal(updated)
    }

    fun updateTrustedFingerprint(hostId: String, fingerprint: String) {
        ensureLoaded()
        val updated = _hosts.value.map {
            if (it.id == hostId) it.copy(trustedFingerprint = fingerprint, lastConnectedAt = System.currentTimeMillis())
            else it
        }
        writeHostsInternal(updated)
    }

    fun markConnected(hostId: String) {
        ensureLoaded()
        val updated = _hosts.value.map {
            if (it.id == hostId) it.copy(lastConnectedAt = System.currentTimeMillis()) else it
        }
        writeHostsInternal(updated)
    }

    fun resetTrustedFingerprint(hostId: String) {
        ensureLoaded()
        val updated = _hosts.value.map {
            if (it.id == hostId) it.copy(trustedFingerprint = "") else it
        }
        writeHostsInternal(updated)
    }

    fun getPassword(hostId: String): String = prefs.getSshSecret(passwordSecretKey(hostId))
    fun getPrivateKey(hostId: String): String = prefs.getSshSecret(privateKeySecretKey(hostId))
    fun getPassphrase(hostId: String): String = prefs.getSshSecret(passphraseSecretKey(hostId))
    fun hasSecretConfigured(profile: SshHostProfile): Boolean =
        if (profile.authType == "key") getPrivateKey(profile.id).isNotBlank()
        else getPassword(profile.id).isNotBlank()

    private fun readHostsInternal(): List<SshHostProfile> {
        val raw = storePrefs.getString(KEY_HOSTS_JSON, "").orEmpty()
        if (raw.isBlank()) return emptyList()
        return runCatching {
            json.decodeFromString(ListSerializer(SshHostProfile.serializer()), raw)
        }.getOrDefault(emptyList())
    }

    private fun writeHostsInternal(list: List<SshHostProfile>) {
        val encoded = json.encodeToString(ListSerializer(SshHostProfile.serializer()), list.take(50))
        storePrefs.edit().putString(KEY_HOSTS_JSON, encoded).apply()
        _hosts.value = list.take(50)
    }

    companion object {
        private const val PREFS_NAME = "qiyi_ssh_hosts_v1"
        private const val KEY_HOSTS_JSON = "hosts_json"

        private fun passwordSecretKey(id: String) = "ssh_pwd_$id"
        private fun privateKeySecretKey(id: String) = "ssh_key_$id"
        private fun passphraseSecretKey(id: String) = "ssh_pass_$id"

        /**
         * Parses pasted connection strings such as:
         * - "ssh root@192.168.1.10 -p 2222"
         * - "ssh -p 2200 ubuntu@my-nas.local"
         * - "ubuntu@10.0.0.5:2222"
         * - "192.168.1.8"
         */
        fun parseSshCommandHint(raw: String): ParsedSshHint? {
            val cleaned = raw.trim().replace(Regex("\\s+"), " ")
            if (cleaned.isEmpty()) return null
            val tokens = cleaned.split(' ').filter { it.isNotBlank() }
            var port = 22
            var target = ""

            var i = 0
            while (i < tokens.size) {
                val tok = tokens[i]
                when {
                    tok.equals("ssh", ignoreCase = true) -> i++
                    (tok == "-p" || tok == "-P") && i + 1 < tokens.size -> {
                        port = tokens[i + 1].toIntOrNull()?.coerceIn(1, 65535) ?: 22
                        i += 2
                    }
                    tok.startsWith("-p") && tok.length > 2 -> {
                        port = tok.substring(2).toIntOrNull()?.coerceIn(1, 65535) ?: 22
                        i++
                    }
                    tok.startsWith("-") -> {
                        // Skip other flags (e.g. -i keyfile, -o Option)
                        i += if (tok in setOf("-i", "-o", "-l", "-F", "-J") && i + 1 < tokens.size) 2 else 1
                    }
                    else -> {
                        if (target.isEmpty()) target = tok
                        i++
                    }
                }
            }
            if (target.isEmpty()) return null

            var user = ""
            var hostPart = target
            if (target.contains('@')) {
                user = target.substringBefore('@').trim()
                hostPart = target.substringAfter('@').trim()
            }
            if (hostPart.contains(':') && !hostPart.startsWith("[")) {
                val p = hostPart.substringAfterLast(':').toIntOrNull()
                if (p != null) {
                    port = p.coerceIn(1, 65535)
                    hostPart = hostPart.substringBeforeLast(':')
                }
            }
            hostPart = hostPart.trim('[', ']', '/')
            if (hostPart.isEmpty()) return null
            return ParsedSshHint(username = user, host = hostPart, port = port)
        }
    }
}
