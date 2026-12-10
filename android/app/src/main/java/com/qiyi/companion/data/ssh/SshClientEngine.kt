package com.qiyi.companion.data.ssh

import com.jcraft.jsch.ChannelExec
import com.jcraft.jsch.ChannelSftp
import com.jcraft.jsch.HostKey
import com.jcraft.jsch.HostKeyRepository
import com.jcraft.jsch.JSch
import com.jcraft.jsch.Session
import com.jcraft.jsch.UserInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Base64
import java.util.Locale
import java.util.Properties

enum class SshCommandRisk(val label: String) {
    SAFE("安全只读"),
    SENSITIVE("变更操作（需审批）"),
    CRITICAL("高危破坏（强拦截）")
}

data class SshExecResult(
    val hostAlias: String,
    val command: String,
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
    val durationMs: Long,
    val fingerprintNote: String = ""
)

data class SshConnectionTestResult(
    val success: Boolean,
    val message: String,
    val fingerprint: String = "",
    val latencyMs: Long = 0L
)

data class SshHostMetrics(
    val hostname: String = "",
    val osName: String = "",
    val uptimeText: String = "",
    val loadAvg: String = "",
    val cpuCores: Int = 0,
    val cpuPercent: Float = 0f,
    val memUsedMb: Long = 0L,
    val memTotalMb: Long = 0L,
    val memPercent: Float = 0f,
    val diskUsedText: String = "",
    val diskTotalText: String = "",
    val diskPercent: Float = 0f,
    val sampledAt: Long = System.currentTimeMillis()
)

/**
 * Native SSHv2 / SFTP client powered by modern mwiede:jsch (OpenSSH ed25519 / rsa-sha2-512 / aes-gcm).
 * Features TOFU SHA-256 host-key pinning, command risk classification, output truncation, and ANSI stripping.
 */
class SshClientEngine(
    private val hostStore: SshHostStore
) {
    suspend fun testConnection(profile: SshHostProfile): SshConnectionTestResult = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        var session: Session? = null
        try {
            val (s, fpNote, fp) = openVerifiedSession(profile, connectTimeoutMs = 10_000)
            session = s
            val latency = System.currentTimeMillis() - start
            val info = execOnSession(s, "uname -sr 2>/dev/null || hostname", timeoutSeconds = 8)
            val banner = stripAnsi(info.first).trim().ifEmpty { "已建立 SSH 会话" }
            SshConnectionTestResult(
                success = true,
                message = "连接成功（${latency}ms）· $banner" + if (fpNote.isNotBlank()) "\n$fpNote" else "",
                fingerprint = fp,
                latencyMs = latency
            )
        } catch (e: Exception) {
            SshConnectionTestResult(
                success = false,
                message = "连接失败：${e.message ?: e.javaClass.simpleName}",
                latencyMs = System.currentTimeMillis() - start
            )
        } finally {
            runCatching { session?.disconnect() }
        }
    }

    suspend fun execCommand(
        profile: SshHostProfile,
        command: String,
        timeoutSeconds: Int = 20
    ): SshExecResult = withContext(Dispatchers.IO) {
        val cleanCmd = command.trim()
        require(cleanCmd.isNotEmpty()) { "执行命令不能为空。" }
        val start = System.currentTimeMillis()
        var session: Session? = null
        try {
            val (s, fpNote, _) = openVerifiedSession(profile, connectTimeoutMs = 12_000)
            session = s
            val (rawOut, rawErr, exitCode) = execOnSession(s, cleanCmd, timeoutSeconds.coerceIn(3, 120))
            SshExecResult(
                hostAlias = profile.alias,
                command = cleanCmd,
                exitCode = exitCode,
                stdout = truncateOutput(stripAnsi(rawOut)),
                stderr = truncateOutput(stripAnsi(rawErr), maxChars = 2500),
                durationMs = System.currentTimeMillis() - start,
                fingerprintNote = fpNote
            )
        } finally {
            runCatching { session?.disconnect() }
        }
    }

    suspend fun collectHostHealth(profile: SshHostProfile): SshExecResult {
        val script = """
            echo "=== 主机与运行时间 ==="
            hostname; uptime
            echo "=== 内存使用 ==="
            free -h 2>/dev/null || vm_stat 2>/dev/null | head -n 10
            echo "=== 磁盘空间 ==="
            df -hT 2>/dev/null | head -n 12 || df -h | head -n 12
            echo "=== Docker 容器（若已安装）==="
            (command -v docker >/dev/null 2>&1 && docker ps --format "table {{.Names}}\t{{.Status}}\t{{.Ports}}" | head -n 15) || echo "未检测到 Docker"
        """.trimIndent()
        return execCommand(profile, script, timeoutSeconds = 18)
    }

    /**
     * Fast structured telemetry probe for CPU, memory, root disk, load average, uptime, and OS name.
     */
    suspend fun fetchHostMetrics(profile: SshHostProfile): SshHostMetrics {
        val probe = """
            echo "HOST=$(hostname 2>/dev/null)"
            echo "OS=$(awk -F= '/^PRETTY_NAME=/{gsub(/"/,"",${'$'}2); print ${'$'}2; exit}' /etc/os-release 2>/dev/null || uname -sr)"
            echo "CORES=$(nproc 2>/dev/null || grep -c ^processor /proc/cpuinfo 2>/dev/null || echo 1)"
            echo "LOAD=$(awk '{print ${'$'}1" "${'$'}2" "${'$'}3}' /proc/loadavg 2>/dev/null)"
            echo "UPSEC=$(awk '{print int(${'$'}1)}' /proc/uptime 2>/dev/null)"
            awk '/^MemTotal:/{t=${'$'}2} /^MemAvailable:/{a=${'$'}2} /^MemFree:/{f=${'$'}2} /^Buffers:/{b=${'$'}2} /^Cached:/{c=${'$'}2} END{if(t>0){avail=(a>0?a:(f+b+c)); print "MEM="t" "avail}}' /proc/meminfo 2>/dev/null
            echo "DISK=$(df -hP / 2>/dev/null | awk 'NR==2{print ${'$'}3" "${'$'}2" "${'$'}5}')"
            awk 'NR==1{u1=${'$'}2+${'$'}3+${'$'}4+${'$'}5+${'$'}6+${'$'}7+${'$'}8; i1=${'$'}5; exit}' /proc/stat 2>/dev/null
            CPU1=$(awk '/^cpu /{print ${'$'}2+${'$'}3+${'$'}4+${'$'}5+${'$'}6+${'$'}7+${'$'}8, ${'$'}5; exit}' /proc/stat 2>/dev/null)
            sleep 0.25
            CPU2=$(awk '/^cpu /{print ${'$'}2+${'$'}3+${'$'}4+${'$'}5+${'$'}6+${'$'}7+${'$'}8, ${'$'}5; exit}' /proc/stat 2>/dev/null)
            echo "CPU1=${'$'}CPU1"
            echo "CPU2=${'$'}CPU2"
        """.trimIndent()
        val res = execCommand(profile, probe, timeoutSeconds = 12)
        return parseHostMetrics(res.stdout)
    }

    suspend fun readRemoteFile(
        profile: SshHostProfile,
        remotePath: String,
        maxBytes: Int = 65_536
    ): String = withContext(Dispatchers.IO) {
        val cleanPath = remotePath.trim()
        require(cleanPath.isNotEmpty()) { "远程文件路径不能为空。" }
        var session: Session? = null
        var sftp: ChannelSftp? = null
        try {
            val (s, _, _) = openVerifiedSession(profile, connectTimeoutMs = 12_000)
            session = s
            sftp = (s.openChannel("sftp") as ChannelSftp).apply { connect(10_000) }
            val buf = ByteArrayOutputStream()
            sftp.get(cleanPath).use { input ->
                val chunk = ByteArray(4096)
                var total = 0
                while (total < maxBytes) {
                    val toRead = minOf(chunk.size, maxBytes - total)
                    val n = input.read(chunk, 0, toRead)
                    if (n <= 0) break
                    buf.write(chunk, 0, n)
                    total += n
                }
            }
            val text = buf.toString(StandardCharsets.UTF_8.name())
            truncateOutput(text, maxChars = 12_000)
        } finally {
            runCatching { sftp?.disconnect() }
            runCatching { session?.disconnect() }
        }
    }

    suspend fun writeRemoteFile(
        profile: SshHostProfile,
        remotePath: String,
        content: String,
        createBackup: Boolean = true
    ): String = withContext(Dispatchers.IO) {
        val cleanPath = remotePath.trim()
        require(cleanPath.isNotEmpty()) { "远程文件路径不能为空。" }
        var session: Session? = null
        var sftp: ChannelSftp? = null
        try {
            val (s, _, _) = openVerifiedSession(profile, connectTimeoutMs = 12_000)
            session = s
            sftp = (s.openChannel("sftp") as ChannelSftp).apply { connect(10_000) }
            var backupNote = ""
            if (createBackup) {
                val exists = runCatching { sftp.stat(cleanPath) != null }.getOrDefault(false)
                if (exists) {
                    val backupPath = "$cleanPath.qiyi.bak"
                    val oldBytes = ByteArrayOutputStream()
                    runCatching {
                        sftp.get(cleanPath).use { it.copyTo(oldBytes) }
                        sftp.put(ByteArrayInputStream(oldBytes.toByteArray()), backupPath)
                        backupNote = "（已自动备份原文件至 $backupPath）"
                    }
                }
            }
            val bytes = content.toByteArray(StandardCharsets.UTF_8)
            sftp.put(ByteArrayInputStream(bytes), cleanPath)
            "已成功写入 $cleanPath（${bytes.size} 字节）$backupNote"
        } finally {
            runCatching { sftp?.disconnect() }
            runCatching { session?.disconnect() }
        }
    }

    private fun openVerifiedSession(
        profile: SshHostProfile,
        connectTimeoutMs: Int
    ): Triple<Session, String, String> {
        val jsch = JSch()
        if (profile.authType == "key") {
            val keyText = hostStore.getPrivateKey(profile.id)
            require(keyText.isNotBlank()) { "主机「${profile.alias}」未配置 SSH 私钥，请先在远程运维中补充。" }
            val passphrase = hostStore.getPassphrase(profile.id)
            jsch.addIdentity(
                profile.id,
                keyText.toByteArray(StandardCharsets.UTF_8),
                null,
                passphrase.takeIf { it.isNotEmpty() }?.toByteArray(StandardCharsets.UTF_8)
            )
        }

        val session = jsch.getSession(profile.username, profile.host, profile.port)
        if (profile.authType != "key") {
            val pwd = hostStore.getPassword(profile.id)
            require(pwd.isNotBlank()) { "主机「${profile.alias}」未配置登录密码，请先在远程运维中补充。" }
            session.setPassword(pwd)
        }

        val pinned = profile.trustedFingerprint.trim()
        var observedFingerprint = ""
        var mismatchFingerprint: String? = null
        jsch.hostKeyRepository = object : HostKeyRepository {
            override fun check(host: String, key: ByteArray): Int {
                if (key.isEmpty()) return HostKeyRepository.CHANGED
                val fp = runCatching { computeSha256Fingerprint(key) }.getOrDefault("")
                if (fp.isBlank()) return HostKeyRepository.CHANGED
                observedFingerprint = fp
                return when {
                    pinned.isEmpty() -> HostKeyRepository.OK
                    pinned == fp -> HostKeyRepository.OK
                    else -> {
                        mismatchFingerprint = fp
                        HostKeyRepository.CHANGED
                    }
                }
            }
            override fun add(hostkey: HostKey?, ui: UserInfo?) = Unit
            override fun remove(host: String?, type: String?) = Unit
            override fun remove(host: String?, type: String?, key: ByteArray?) = Unit
            override fun getKnownHostsRepositoryID(): String = "qiyi-tofu"
            override fun getHostKey(): Array<HostKey> = emptyArray()
            override fun getHostKey(host: String?, type: String?): Array<HostKey> = emptyArray()
        }

        val config = Properties().apply {
            // Enforce TOFU SHA-256 fingerprint verification during KEX BEFORE sending credentials
            put("StrictHostKeyChecking", "yes")
            put("PreferredAuthentications", if (profile.authType == "key") "publickey,keyboard-interactive,password" else "password,keyboard-interactive,publickey")
            put("MaxAuthTries", "3")
        }
        session.setConfig(config)
        session.timeout = 25_000
        try {
            session.connect(connectTimeoutMs)
        } catch (err: Exception) {
            val badFp = mismatchFingerprint
            if (badFp != null) {
                throw SecurityException(
                    "安全拦截：主机「${profile.alias}」的 SSH 指纹发生变化（已在认证前阻断连接）！\n" +
                        "已信任：$pinned\n" +
                        "当前值：$badFp\n" +
                        "若服务器确系重装系统，请前往「远驿 SSH」编辑该主机并点击「重置指纹」后重试。"
                )
            }
            throw err
        }

        if (observedFingerprint.isBlank()) {
            session.disconnect()
            throw SecurityException("安全拦截：未能验证主机「${profile.alias}」的 SSH 公钥指纹，已拒绝连接。")
        }

        val fingerprint = observedFingerprint
        var fpNote = ""
        if (pinned.isEmpty()) {
            hostStore.updateTrustedFingerprint(profile.id, fingerprint)
            fpNote = "首次连接已自动记录主机指纹（TOFU）：$fingerprint"
        } else {
            hostStore.markConnected(profile.id)
        }

        return Triple(session, fpNote, fingerprint)
    }

    private fun execOnSession(
        session: Session,
        command: String,
        timeoutSeconds: Int
    ): Triple<String, String, Int> {
        val channel = session.openChannel("exec") as ChannelExec
        val outBuf = ByteArrayOutputStream()
        val errBuf = ByteArrayOutputStream()
        try {
            channel.setCommand(command)
            channel.inputStream = null
            channel.setErrStream(errBuf)
            val input = channel.inputStream
            channel.connect(10_000)

            val deadline = System.currentTimeMillis() + timeoutSeconds * 1000L
            val tmp = ByteArray(4096)
            var totalBytes = 0
            val maxReadBytes = 256 * 1024

            while (true) {
                while (input.available() > 0) {
                    val n = input.read(tmp, 0, tmp.size)
                    if (n < 0) break
                    if (totalBytes < maxReadBytes) {
                        val take = minOf(n, maxReadBytes - totalBytes)
                        outBuf.write(tmp, 0, take)
                        totalBytes += take
                    }
                }
                if (channel.isClosed) {
                    if (input.available() > 0) continue
                    break
                }
                if (System.currentTimeMillis() > deadline) {
                    errBuf.write("\n[命令执行超时，已在 ${timeoutSeconds}s 后中止]".toByteArray(StandardCharsets.UTF_8))
                    break
                }
                Thread.sleep(50)
            }
            val exitCode = if (channel.isClosed) channel.exitStatus else -1
            return Triple(
                outBuf.toString(StandardCharsets.UTF_8.name()),
                errBuf.toString(StandardCharsets.UTF_8.name()),
                exitCode
            )
        } finally {
            runCatching { channel.disconnect() }
        }
    }

    companion object {
        private val ANSI_REGEX = Regex("""\u001B\[[0-?]*[ -/]*[@-~]""")

        private val CRITICAL_PATTERNS = listOf(
            Regex("""\brm\s+[^\n]*-[a-zA-Z]*r[a-zA-Z]*f|\brm\s+[^\n]*-[a-zA-Z]*f[a-zA-Z]*r""", RegexOption.IGNORE_CASE),
            Regex("""\brm\s+-rf\s+/"""),
            Regex("""\bmkfs(\.[a-z0-9]+)?\b""", RegexOption.IGNORE_CASE),
            Regex("""\bdd\s+if=""", RegexOption.IGNORE_CASE),
            Regex("""\b(shutdown|reboot|poweroff|halt)\b""", RegexOption.IGNORE_CASE),
            Regex("""\binit\s+[06]\b"""),
            Regex("""\brm\s+(?=[^;&|\n]*(?:-[a-zA-Z]*r|--recursive))(?=[^;&|\n]*(?:-[a-zA-Z]*f|--force))[^;&|\n]*\s+/(?:\*|\s|$)"""),
            Regex("""\bchmod\s+-R\s+0?777\b"""),
            Regex("""\biptables\s+-F\b""", RegexOption.IGNORE_CASE),
            Regex("""\bufw\s+disable\b""", RegexOption.IGNORE_CASE),
            Regex("""\b(drop\s+database|drop\s+table|truncate\s+table)\b""", RegexOption.IGNORE_CASE),
            Regex("""(?::\(\)\s*\{|>\s*/dev/sd[a-z])""")
        )

        private val SHELL_CHAIN_OR_REDIRECT = Regex("""[;&`]|\$\(|<\(|>\(|\|\||>>?|\r|\n""")

        private val SAFE_SINGLE_COMMANDS = setOf(
            "ls", "ll", "pwd", "whoami", "id", "hostname", "uname", "uptime", "date",
            "df", "du", "free", "ps", "top", "vmstat", "iostat", "lscpu", "lsblk",
            "ip", "ss", "netstat", "ifconfig", "ping", "cat", "head", "tail", "wc",
            "stat", "file", "grep", "egrep", "fgrep", "rg", "which", "whereis", "journalctl"
        )

        private val SAFE_PIPE_FILTERS = setOf(
            "head", "tail", "grep", "egrep", "fgrep", "wc", "sort", "uniq", "cut", "tr", "nl"
        )

        private val SAFE_TWO_WORD_PREFIXES = setOf(
            "systemctl status", "systemctl is-active", "systemctl list-units",
            "docker ps", "docker images", "docker logs", "docker stats", "docker inspect", "docker version",
            "git status", "git log", "git branch", "git diff", "git show", "git remote",
            "kubectl get", "kubectl describe", "kubectl logs", "nginx -t"
        )

        private val FIND_MUTATING_FLAGS = setOf(
            "-delete", "-exec", "-execdir", "-ok", "-okdir", "-fprint", "-fprint0", "-fprintf", "-fls"
        )

        private val IP_MUTATING_WORDS = setOf(
            "set", "add", "del", "delete", "change", "replace", "flush", "down", "up", "append"
        )

        private fun hasMutatingArgs(cmd0: String, tokens: List<String>): Boolean {
            val rest = tokens.drop(1).map { it.lowercase(Locale.US) }
            return when (cmd0) {
                "sort" -> rest.any { it == "-o" || it.startsWith("-o") && it.length > 2 || it == "--output" || it.startsWith("--output=") }
                "date" -> rest.any { it == "-s" || it.startsWith("--set") }
                "journalctl" -> rest.any { it.startsWith("--vacuum") || it == "--rotate" || it == "--flush" }
                "ip" -> {
                    val sub = rest.firstOrNull { !it.startsWith("-") }.orEmpty()
                    val allowedSubs = setOf("a", "addr", "address", "r", "route", "n", "neigh", "link", "s", "stats")
                    sub.isEmpty() || sub !in allowedSubs || rest.any { it in IP_MUTATING_WORDS }
                }
                "ifconfig" -> rest.any { it in setOf("up", "down", "add", "del", "mtu", "netmask", "broadcast", "hw", "promisc", "-promisc") }
                "find" -> rest.any { it in FIND_MUTATING_FLAGS }
                "git" -> {
                    val sub = rest.firstOrNull().orEmpty()
                    val args = rest.drop(1)
                    when (sub) {
                        "branch" -> args.any {
                            it in setOf("-d", "-m", "-c", "--delete", "--move", "--copy", "--set-upstream-to", "--unset-upstream") ||
                                (!it.startsWith("-") && args.none { a -> a in setOf("--list", "-l", "--contains", "--merged", "--no-merged") })
                        }
                        "remote" -> args.any { it in setOf("add", "remove", "rm", "rename", "set-url", "set-head", "prune", "update") }
                        else -> false
                    }
                }
                else -> false
            }
        }

        fun classifyCommand(command: String): Pair<SshCommandRisk, String> {
            val trimmed = command.trim()
            if (trimmed.isEmpty()) return SshCommandRisk.SENSITIVE to "空命令"

            for (pattern in CRITICAL_PATTERNS) {
                if (pattern.containsMatchIn(trimmed)) {
                    return SshCommandRisk.CRITICAL to "命中高危破坏性指令规则（${pattern.pattern.take(28)}）"
                }
            }

            // Any command chaining, logical OR/AND, process/command substitution, or output redirection is at least SENSITIVE
            if (SHELL_CHAIN_OR_REDIRECT.containsMatchIn(trimmed)) {
                return SshCommandRisk.SENSITIVE to "包含复合命令、子命令替换或文件重定向"
            }

            // Split by single pipe '|' (reject empty segments like leading/trailing '|')
            val rawSegments = trimmed.split('|')
            if (rawSegments.any { it.isBlank() }) {
                return SshCommandRisk.SENSITIVE to "包含无效管道语法"
            }
            val segments = rawSegments.map { it.trim() }

            val firstSeg = segments.first()
            val tokens = firstSeg.split(Regex("\\s+")).filter { it.isNotEmpty() }
            val cmd0 = tokens.getOrNull(0)?.lowercase(Locale.US).orEmpty()
            val cmd01 = if (tokens.size >= 2) "$cmd0 ${tokens[1].lowercase(Locale.US)}" else ""

            val headAllowed = cmd0 in SAFE_SINGLE_COMMANDS ||
                cmd01 in SAFE_TWO_WORD_PREFIXES ||
                cmd0 == "find"

            if (!headAllowed || hasMutatingArgs(cmd0, tokens)) {
                return SshCommandRisk.SENSITIVE to "涉及系统变更或非常规只读指令（$cmd0）"
            }

            for (i in 1 until segments.size) {
                val segTokens = segments[i].split(Regex("\\s+")).filter { it.isNotEmpty() }
                val filterCmd = segTokens.firstOrNull()?.lowercase(Locale.US).orEmpty()
                if (filterCmd !in SAFE_PIPE_FILTERS || hasMutatingArgs(filterCmd, segTokens)) {
                    return SshCommandRisk.SENSITIVE to "管道下游指令「$filterCmd」不在只读过滤白名单内"
                }
            }

            return SshCommandRisk.SAFE to "只读巡检指令"
        }

        fun stripAnsi(raw: String): String = ANSI_REGEX.replace(raw, "")

        fun truncateOutput(raw: String, maxChars: Int = 6000): String {
            if (raw.length <= maxChars) return raw
            val headLen = (maxChars * 0.55f).toInt()
            val tailLen = (maxChars * 0.35f).toInt()
            val omitted = raw.length - headLen - tailLen
            return raw.take(headLen) +
                "\n... [输出过长，已省略中间 $omitted 字符] ...\n" +
                raw.takeLast(tailLen)
        }

        fun computeSha256Fingerprint(hostKeyBytes: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(hostKeyBytes)
            val b64 = Base64.getEncoder().encodeToString(digest).trimEnd('=')
            return "SHA256:$b64"
        }

        fun parseHostMetrics(raw: String): SshHostMetrics {
            val map = LinkedHashMap<String, String>()
            raw.lineSequence().forEach { line ->
                val idx = line.indexOf('=')
                if (idx > 0) {
                    val k = line.substring(0, idx).trim()
                    val v = line.substring(idx + 1).trim()
                    if (k.isNotEmpty()) map[k] = v
                }
            }
            val hostname = map["HOST"].orEmpty()
            val osName = map["OS"].orEmpty()
            val cores = map["CORES"]?.toIntOrNull()?.coerceAtLeast(1) ?: 1
            val loadAvg = map["LOAD"].orEmpty().split(Regex("\\s+")).filter { it.isNotBlank() }.joinToString(" / ")
            val upSec = map["UPSEC"]?.toLongOrNull() ?: 0L
            val uptimeText = if (upSec > 0L) formatUptimeSeconds(upSec) else ""

            // Memory (kB -> MB)
            var memTotalMb = 0L
            var memUsedMb = 0L
            var memPct = 0f
            val memParts = map["MEM"].orEmpty().split(Regex("\\s+")).mapNotNull { it.toLongOrNull() }
            if (memParts.size >= 2 && memParts[0] > 0L) {
                val totalKb = memParts[0]
                val availKb = memParts[1].coerceIn(0L, totalKb)
                val usedKb = totalKb - availKb
                memTotalMb = totalKb / 1024L
                memUsedMb = usedKb / 1024L
                memPct = ((usedKb.toDouble() / totalKb.toDouble()) * 100.0).toFloat().coerceIn(0f, 100f)
            }

            // Disk ("18G 50G 38%")
            var diskUsed = ""
            var diskTotal = ""
            var diskPct = 0f
            val diskParts = map["DISK"].orEmpty().split(Regex("\\s+")).filter { it.isNotBlank() }
            if (diskParts.size >= 3) {
                diskUsed = diskParts[0]
                diskTotal = diskParts[1]
                diskPct = diskParts[2].trimEnd('%').toFloatOrNull()?.coerceIn(0f, 100f) ?: 0f
            }

            // CPU delta from /proc/stat
            var cpuPct = 0f
            val c1 = map["CPU1"].orEmpty().split(Regex("\\s+")).mapNotNull { it.toLongOrNull() }
            val c2 = map["CPU2"].orEmpty().split(Regex("\\s+")).mapNotNull { it.toLongOrNull() }
            if (c1.size >= 2 && c2.size >= 2) {
                val dTotal = (c2[0] - c1[0]).coerceAtLeast(0L)
                val dIdle = (c2[1] - c1[1]).coerceAtLeast(0L)
                if (dTotal > 0L) {
                    cpuPct = (((dTotal - dIdle).toDouble() / dTotal.toDouble()) * 100.0).toFloat().coerceIn(0f, 100f)
                }
            } else {
                // Fallback from 1-min load average / cores
                val load1 = map["LOAD"].orEmpty().substringBefore(' ').toFloatOrNull() ?: 0f
                cpuPct = ((load1 / cores.toFloat()) * 100f).coerceIn(0f, 100f)
            }

            return SshHostMetrics(
                hostname = hostname,
                osName = osName,
                uptimeText = uptimeText,
                loadAvg = loadAvg,
                cpuCores = cores,
                cpuPercent = cpuPct,
                memUsedMb = memUsedMb,
                memTotalMb = memTotalMb,
                memPercent = memPct,
                diskUsedText = diskUsed,
                diskTotalText = diskTotal,
                diskPercent = diskPct
            )
        }

        private fun formatUptimeSeconds(totalSec: Long): String {
            val days = totalSec / 86400
            val hours = (totalSec % 86400) / 3600
            val mins = (totalSec % 3600) / 60
            return buildString {
                if (days > 0) append("${days}天")
                if (hours > 0 || days > 0) append("${hours}小时")
                append("${mins}分")
            }
        }
    }
}
