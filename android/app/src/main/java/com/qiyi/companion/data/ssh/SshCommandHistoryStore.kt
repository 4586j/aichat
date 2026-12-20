package com.qiyi.companion.data.ssh

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import com.qiyi.companion.data.QiYiJson
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

@Serializable
data class SshCommandRecord(
    val id: String,
    val hostId: String,
    val hostAlias: String,
    val command: String,
    /** "manual" or "ai" */
    val source: String = "manual",
    /** "SAFE", "SENSITIVE", or "CRITICAL" */
    val risk: String = "SAFE",
    val exitCode: Int = 0,
    val durationMs: Long = 0L,
    val stdoutSnippet: String = "",
    val stderrSnippet: String = "",
    val pinned: Boolean = false,
    val executedAt: Long = System.currentTimeMillis()
)

/**
 * Structured SSH command execution audit & reuse store.
 * Persisted locally in SharedPreferences JSON (zero Room migrations), retaining up to 300 records
 * with automatic password/token masking.
 */
class SshCommandHistoryStore(context: Context) {
    private val appContext = context.applicationContext ?: context
    private val prefs by lazy { appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE) }
    private val json = QiYiJson.WithDefaults
    private val loadLock = Any()
    @Volatile
    private var loaded = false

    private val _records = MutableStateFlow<List<SshCommandRecord>>(emptyList())
    val records: StateFlow<List<SshCommandRecord>> = _records.asStateFlow()

    fun ensureLoaded() {
        if (loaded) return
        synchronized(loadLock) {
            if (!loaded) {
                _records.value = readInternal()
                loaded = true
            }
        }
    }

    fun listForHost(hostId: String): List<SshCommandRecord> {
        ensureLoaded()
        return _records.value.filter { it.hostId == hostId }
    }

    fun record(
        hostId: String,
        hostAlias: String,
        command: String,
        source: String,
        risk: SshCommandRisk,
        exitCode: Int,
        durationMs: Long,
        stdout: String,
        stderr: String
    ): SshCommandRecord {
        ensureLoaded()
        val maskedCmd = maskSecretsInCommand(command.trim())
        val item = SshCommandRecord(
            id = "sshlog_" + UUID.randomUUID().toString().replace("-", "").take(10),
            hostId = hostId,
            hostAlias = hostAlias,
            command = maskedCmd.take(800),
            source = if (source == "ai") "ai" else "manual",
            risk = risk.name,
            exitCode = exitCode,
            durationMs = durationMs,
            stdoutSnippet = maskSecretsInCommand(stdout.trim()).take(1200),
            stderrSnippet = maskSecretsInCommand(stderr.trim()).take(800),
            pinned = false,
            executedAt = System.currentTimeMillis()
        )
        val updated = (listOf(item) + _records.value).take(MAX_RECORDS)
        writeInternal(updated)
        return item
    }

    fun togglePin(recordId: String): Boolean {
        ensureLoaded()
        var newPinned = false
        val updated = _records.value.map { r ->
            if (r.id == recordId) {
                newPinned = !r.pinned
                r.copy(pinned = newPinned)
            } else r
        }
        writeInternal(updated)
        return newPinned
    }

    fun deleteRecord(recordId: String) {
        ensureLoaded()
        writeInternal(_records.value.filterNot { it.id == recordId })
    }

    fun clearForHost(hostId: String) {
        ensureLoaded()
        writeInternal(_records.value.filterNot { it.hostId == hostId && !it.pinned })
    }

    private fun readInternal(): List<SshCommandRecord> {
        val raw = prefs.getString(KEY_RECORDS_JSON, "").orEmpty()
        if (raw.isBlank()) return emptyList()
        return runCatching {
            json.decodeFromString(ListSerializer(SshCommandRecord.serializer()), raw)
        }.getOrDefault(emptyList())
    }

    private fun writeInternal(list: List<SshCommandRecord>) {
        val encoded = json.encodeToString(ListSerializer(SshCommandRecord.serializer()), list)
        prefs.edit().putString(KEY_RECORDS_JSON, encoded).apply()
        _records.value = list
    }

    companion object {
        private const val PREFS_NAME = "qiyi_ssh_cmd_history_v1"
        private const val KEY_RECORDS_JSON = "records_json"
        private const val MAX_RECORDS = 300

        private val SECRET_KV_REGEX = Regex(
            """(?i)(?<![A-Za-z0-9])([A-Za-z0-9_]*?(?:password|passwd|pwd|token|api[_-]?key|secret|auth))\s*([=:]|\s+)\s*(['"]?)([^\s'"]{3,})\3"""
        )
        private val BEARER_REGEX = Regex("""(?i)\bBearer\s+[A-Za-z0-9._\-]{8,}""")
        private val MYSQL_PWD_REGEX = Regex("""(?i)(mysql|mysqldump)\b([^\n]*?)\s-p([^\s]+)""")

        fun maskSecretsInCommand(raw: String): String {
            var s = SECRET_KV_REGEX.replace(raw) { m ->
                "${m.groupValues[1]}${m.groupValues[2]}${m.groupValues[3]}***${m.groupValues[3]}"
            }
            s = BEARER_REGEX.replace(s, "Bearer ***")
            s = MYSQL_PWD_REGEX.replace(s) { m ->
                "${m.groupValues[1]}${m.groupValues[2]} -p***"
            }
            return s
        }

        fun buildMarkdownArchive(
            hostAlias: String,
            hostEndpoint: String,
            records: List<SshCommandRecord>
        ): String {
            val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
            return buildString {
                append("# SSH 运维执行复盘 · $hostAlias\n\n")
                append("- **目标主机**：`$hostEndpoint`\n")
                append("- **归档时间**：${fmt.format(Date())}\n")
                append("- **命令总数**：${records.size} 条（其中 AI 执行 ${records.count { it.source == "ai" }} 条，异常退出 ${records.count { it.exitCode != 0 }} 条）\n\n")
                append("## 命令执行时间轴\n\n")
                records.sortedBy { it.executedAt }.forEachIndexed { idx, r ->
                    val srcLabel = if (r.source == "ai") "AI 执行" else "手动执行"
                    val statusMark = if (r.exitCode == 0) "成功 (exit=0)" else "异常 (exit=${r.exitCode})"
                    append("### ${idx + 1}. `${r.command}`\n")
                    append("- 时间：${fmt.format(Date(r.executedAt))} · 来源：$srcLabel · 状态：$statusMark · 耗时：${r.durationMs}ms\n")
                    if (r.stdoutSnippet.isNotBlank()) {
                        append("\n```text\n${r.stdoutSnippet.take(800)}\n```\n")
                    }
                    if (r.stderrSnippet.isNotBlank()) {
                        append("\n**stderr：**\n```text\n${r.stderrSnippet.take(500)}\n```\n")
                    }
                    append("\n")
                }
            }.trimEnd()
        }
    }
}
