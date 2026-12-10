package com.qiyi.companion.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.HealthAndSafety
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.qiyi.companion.data.agent.ApprovalTicket
import com.qiyi.companion.data.db.MessageEntity
import com.qiyi.companion.data.ssh.SshClientEngine
import com.qiyi.companion.data.ssh.SshCommandRecord
import com.qiyi.companion.data.ssh.SshCommandRisk
import com.qiyi.companion.data.ssh.SshHostMetrics
import com.qiyi.companion.data.ssh.SshHostProfile
import com.qiyi.companion.data.ssh.SshHostStore
import com.qiyi.companion.ui.QiYiViewModel
import com.qiyi.companion.ui.StreamingState
import com.qiyi.companion.ui.theme.GardenTagPill
import com.qiyi.companion.ui.theme.GardenWindowButton
import com.qiyi.companion.ui.theme.LocalGardenColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val TermBg = Color(0xFF0B111C)
private val TermCard = Color(0xFF131D2E)
private val TermBorder = Color(0xFF283A57)
private val TermText = Color(0xFFE8F0FC)
private val TermMuted = Color(0xFF8CA2C4)
private val TermGold = Color(0xFFF6CA6E)
private val TermJade = Color(0xFF5ED8AC)
private val TermCoral = Color(0xFFF28B82)

private data class TerminalLogEntry(
    val id: Long,
    val command: String,
    val stdout: String,
    val stderr: String,
    val exitCode: Int,
    val durationMs: Long,
    val note: String = ""
)

private val QuickSshCommands = listOf(
    "uptime" to "负载",
    "df -h" to "磁盘",
    "free -h" to "内存",
    "docker ps" to "Docker",
    "ps aux | head -n 15" to "进程",
    "git status" to "Git状态"
)

@Composable
fun SshOpsDialog(
    viewModel: QiYiViewModel,
    initialHostId: String? = null,
    onDismiss: () -> Unit
) {
    val garden = LocalGardenColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val hosts by viewModel.sshHosts.collectAsStateWithLifecycle()
    val allCommandRecords by viewModel.sshCommandRecords.collectAsStateWithLifecycle()
    val streamingMap by viewModel.streamingByConversation.collectAsStateWithLifecycle()
    val pendingApprovalsMap by viewModel.pendingApprovals.collectAsStateWithLifecycle()

    var activeHost by remember(initialHostId) {
        mutableStateOf(initialHostId?.let { id -> hosts.firstOrNull { it.id == id } })
    }
    LaunchedEffect(initialHostId, hosts) {
        if (initialHostId != null && activeHost == null) {
            activeHost = hosts.firstOrNull { it.id == initialHostId }
        }
    }
    /** 0 = AI 运维, 1 = 手动终端, 2 = 执行记录 */
    var hostWorkspaceMode by rememberSaveable { mutableStateOf(0) }
    var editingHost by remember { mutableStateOf<SshHostProfile?>(null) }
    var showEditor by remember { mutableStateOf(false) }
    var testingHostId by remember { mutableStateOf<String?>(null) }
    var testResultByHost by remember { mutableStateOf<Map<String, Pair<Boolean, String>>>(emptyMap()) }
    var metricsByHost by remember { mutableStateOf<Map<String, SshHostMetrics>>(emptyMap()) }
    var metricsLoadingHostId by remember { mutableStateOf<String?>(null) }
    var metricsError by remember { mutableStateOf<String?>(null) }
    var autoRefreshMetrics by remember { mutableStateOf(false) }

    val terminalLogs = remember { mutableStateListOf<TerminalLogEntry>() }
    val commandHistory = remember { mutableStateListOf<String>() }
    var historyCursor by remember { mutableStateOf(-1) }
    var commandInput by remember { mutableStateOf("") }
    var isRunningCmd by remember { mutableStateOf(false) }
    var pendingCriticalCmd by remember { mutableStateOf<String?>(null) }
    var showSftpReadDialog by remember { mutableStateOf(false) }

    // Keep activeHost synced if fingerprint/lastConnectedAt updates
    val currentActive = activeHost?.let { cur -> hosts.firstOrNull { it.id == cur.id } ?: cur }

    fun refreshHostMetrics(host: SshHostProfile) {
        if (metricsLoadingHostId == host.id) return
        metricsLoadingHostId = host.id
        metricsError = null
        scope.launch {
            val res = viewModel.fetchSshHostMetrics(host)
            res.onSuccess { m ->
                metricsByHost = metricsByHost + (host.id to m)
            }.onFailure { err ->
                metricsError = err.message ?: "采集状态失败"
            }
            if (metricsLoadingHostId == host.id) metricsLoadingHostId = null
        }
    }

    // Auto-fetch status when entering a host terminal, and optionally poll every 10s
    LaunchedEffect(currentActive?.id, autoRefreshMetrics) {
        val target = currentActive ?: return@LaunchedEffect
        refreshHostMetrics(target)
        while (autoRefreshMetrics) {
            delay(10_000L)
            refreshHostMetrics(target)
        }
    }

    fun executeCommandNow(host: SshHostProfile, cmd: String) {
        if (isRunningCmd) return
        val clean = cmd.trim()
        if (clean.isEmpty()) return
        isRunningCmd = true
        if (commandHistory.firstOrNull() != clean) {
            commandHistory.add(0, clean)
            if (commandHistory.size > 30) commandHistory.removeAt(commandHistory.lastIndex)
        }
        historyCursor = -1
        commandInput = ""
        scope.launch {
            val res = viewModel.execSshCommand(host, clean)
            res.onSuccess { r ->
                terminalLogs.add(
                    TerminalLogEntry(
                        id = System.nanoTime(),
                        command = r.command,
                        stdout = r.stdout,
                        stderr = r.stderr,
                        exitCode = r.exitCode,
                        durationMs = r.durationMs,
                        note = r.fingerprintNote
                    )
                )
            }.onFailure { err ->
                terminalLogs.add(
                    TerminalLogEntry(
                        id = System.nanoTime(),
                        command = clean,
                        stdout = "",
                        stderr = err.message ?: err.javaClass.simpleName,
                        exitCode = -1,
                        durationMs = 0L
                    )
                )
            }
            isRunningCmd = false
        }
    }

    fun runHealthCheck(host: SshHostProfile) {
        activeHost = host
        if (isRunningCmd) return
        isRunningCmd = true
        scope.launch {
            val res = viewModel.collectSshHostHealth(host)
            res.onSuccess { r ->
                terminalLogs.add(
                    TerminalLogEntry(
                        id = System.nanoTime(),
                        command = "[一键健康巡检]",
                        stdout = r.stdout,
                        stderr = r.stderr,
                        exitCode = r.exitCode,
                        durationMs = r.durationMs,
                        note = r.fingerprintNote
                    )
                )
            }.onFailure { err ->
                terminalLogs.add(
                    TerminalLogEntry(
                        id = System.nanoTime(),
                        command = "[一键健康巡检]",
                        stdout = "",
                        stderr = err.message ?: err.javaClass.simpleName,
                        exitCode = -1,
                        durationMs = 0L
                    )
                )
            }
            isRunningCmd = false
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 8.dp, vertical = 14.dp),
            shape = RoundedCornerShape(20.dp),
            color = if (currentActive != null) TermBg else garden.paper,
            border = BorderStroke(1.dp, if (currentActive != null) TermBorder else garden.line)
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // Header
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(if (currentActive != null) TermCard else garden.paperCard)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (currentActive != null) {
                            IconButton(
                                onClick = { activeHost = null },
                                modifier = Modifier.size(32.dp)
                            ) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回主机列表", tint = TermText)
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = currentActive.alias,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = TermGold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${currentActive.username}@${currentActive.host}:${currentActive.port}",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = TermMuted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        } else {
                            Icon(Icons.Default.Terminal, contentDescription = null, tint = garden.bamboo, modifier = Modifier.size(20.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "远驿 · SSH 远程运维",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = garden.ink
                                )
                                Text(
                                    text = "Keystore 加密存密 · TOFU 指纹校验 · AI 审批协同",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = garden.muted
                                )
                            }
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (currentActive == null) {
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = garden.bamboo,
                                modifier = Modifier.clickable {
                                    editingHost = null
                                    showEditor = true
                                }
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Icon(Icons.Default.Add, contentDescription = null, tint = garden.paperCard, modifier = Modifier.size(14.dp))
                                    Text("新增主机", style = MaterialTheme.typography.labelSmall, color = garden.paperCard)
                                }
                            }
                        } else {
                            TextButton(onClick = { terminalLogs.clear() }) {
                                Text("清屏", style = MaterialTheme.typography.labelSmall, color = TermMuted)
                            }
                        }
                        IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                            Icon(
                                Icons.Default.Close,
                                contentDescription = "关闭",
                                tint = if (currentActive != null) TermMuted else garden.muted
                            )
                        }
                    }
                }
                HorizontalDivider(color = if (currentActive != null) TermBorder else garden.line, thickness = 0.7.dp)

                if (currentActive == null) {
                    // HOST LIST VIEW
                    LazyColumn(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentPadding = PaddingValues(12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        item(key = "ssh_security_note") {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(12.dp),
                                color = garden.bambooSoft,
                                border = BorderStroke(0.7.dp, garden.bamboo.copy(alpha = 0.35f))
                            ) {
                                Row(
                                    modifier = Modifier.padding(10.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.Top
                                ) {
                                    Icon(Icons.Default.Security, contentDescription = null, tint = garden.bamboo, modifier = Modifier.size(16.dp))
                                    Text(
                                        text = "添加服务器后，不仅可在此直接打开移动端 SSH 终端，栖忆在对话中也将自动获得巡检、查日志与 SFTP 读写能力（所有变更与高危命令均强制弹出审批卡片）。",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = garden.ink
                                    )
                                }
                            }
                        }

                        if (hosts.isEmpty()) {
                            item(key = "empty_hosts") {
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(14.dp),
                                    color = garden.paperCard,
                                    border = BorderStroke(0.8.dp, garden.line)
                                ) {
                                    Column(
                                        modifier = Modifier.padding(20.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Text("尚未添加任何 SSH 主机", style = MaterialTheme.typography.titleSmall, color = garden.ink)
                                        Text(
                                            text = "支持云服务器、家里 NAS、树莓派或 Linux/macOS/Windows OpenSSH，支持密码与现代 Ed25519/RSA 私钥登录。",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = garden.muted
                                        )
                                        GardenWindowButton(
                                            text = "+ 添加第一台服务器",
                                            primary = true,
                                            onClick = {
                                                editingHost = null
                                                showEditor = true
                                            }
                                        )
                                    }
                                }
                            }
                        } else {
                            items(hosts, key = { it.id }) { host ->
                                val hasSecret = viewModel.hasSshSecret(host)
                                val testRes = testResultByHost[host.id]
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(14.dp),
                                    color = garden.paperCard,
                                    border = BorderStroke(0.8.dp, garden.line)
                                ) {
                                    Column(
                                        modifier = Modifier.padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Row(
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                ) {
                                                    Text(
                                                        text = host.alias,
                                                        style = MaterialTheme.typography.titleSmall,
                                                        fontWeight = FontWeight.Bold,
                                                        color = garden.ink
                                                    )
                                                    GardenTagPill(
                                                        text = if (host.authType == "key") "私钥" else "密码",
                                                        accent = garden.bamboo,
                                                        background = garden.bambooSoft
                                                    )
                                                    if (!hasSecret) {
                                                        GardenTagPill(
                                                            text = "未设凭据",
                                                            accent = garden.cinnabar,
                                                            background = garden.cinnabar.copy(alpha = 0.12f)
                                                        )
                                                    }
                                                }
                                                Text(
                                                    text = "${host.username}@${host.host}:${host.port}",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    fontFamily = FontFamily.Monospace,
                                                    color = garden.muted
                                                )
                                                if (host.note.isNotBlank() || host.tags.isNotBlank()) {
                                                    Text(
                                                        text = listOf(host.tags, host.note).filter { it.isNotBlank() }.joinToString(" · "),
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = garden.muted,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                            }
                                            Row {
                                                IconButton(
                                                    onClick = {
                                                        editingHost = host
                                                        showEditor = true
                                                    },
                                                    modifier = Modifier.size(30.dp)
                                                ) {
                                                    Icon(Icons.Default.Edit, contentDescription = "编辑", tint = garden.muted, modifier = Modifier.size(16.dp))
                                                }
                                                IconButton(
                                                    onClick = { viewModel.deleteSshHost(host.id) },
                                                    modifier = Modifier.size(30.dp)
                                                ) {
                                                    Icon(Icons.Default.DeleteOutline, contentDescription = "删除", tint = garden.cinnabar, modifier = Modifier.size(16.dp))
                                                }
                                            }
                                        }

                                        if (host.trustedFingerprint.isNotBlank()) {
                                            Text(
                                                text = "TOFU 指纹：${host.trustedFingerprint}",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontFamily = FontFamily.Monospace,
                                                color = garden.muted,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }

                                        metricsByHost[host.id]?.let { m ->
                                            val memStr = formatMemSummary(m.memUsedMb, m.memTotalMb)
                                            Surface(
                                                shape = RoundedCornerShape(8.dp),
                                                color = garden.bambooSoft,
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Text(
                                                    text = "CPU ${m.cpuPercent.toInt()}% (${m.cpuCores}核) · 内存 ${m.memPercent.toInt()}% ($memStr) · 磁盘 ${m.diskPercent.toInt()}%",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontFamily = FontFamily.Monospace,
                                                    color = garden.ink,
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                                )
                                            }
                                        }

                                        testRes?.let { (ok, msg) ->
                                            Text(
                                                text = msg,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = if (ok) garden.bamboo else garden.cinnabar
                                            )
                                        }

                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            GardenWindowButton(
                                                text = "打开终端",
                                                primary = true,
                                                onClick = {
                                                    terminalLogs.clear()
                                                    activeHost = host
                                                },
                                                modifier = Modifier.weight(1f)
                                            )
                                            OutlinedButton(
                                                onClick = { runHealthCheck(host) },
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                                            ) {
                                                Icon(Icons.Default.HealthAndSafety, contentDescription = null, modifier = Modifier.size(15.dp))
                                                Spacer(Modifier.width(4.dp))
                                                Text("巡检", style = MaterialTheme.typography.labelSmall)
                                            }
                                            OutlinedButton(
                                                enabled = testingHostId != host.id,
                                                onClick = {
                                                    testingHostId = host.id
                                                    scope.launch {
                                                        val r = viewModel.testSshConnection(host)
                                                        testResultByHost = testResultByHost + (host.id to (r.success to r.message))
                                                        testingHostId = null
                                                    }
                                                },
                                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                                            ) {
                                                if (testingHostId == host.id) {
                                                    CircularProgressIndicator(modifier = Modifier.size(13.dp), strokeWidth = 1.6.dp)
                                                } else {
                                                    Text("测速", style = MaterialTheme.typography.labelSmall)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else {
                    // ACTIVE HOST WORKSPACE: Telemetry + 3-Mode Switch (AI 运维 / 手动终端 / 执行记录)
                    val hostRecords = remember(allCommandRecords, currentActive.id) {
                        allCommandRecords.filter { it.hostId == currentActive.id }
                    }
                    val pinnedHostRecords = remember(hostRecords) {
                        hostRecords.filter { it.pinned }.distinctBy { it.command }
                    }
                    val sshConvId = "ssh_ops_${currentActive.id}"
                    val activeMetrics = metricsByHost[currentActive.id]
                    val metricsSummaryText = remember(activeMetrics) {
                        if (activeMetrics == null) "" else {
                            "CPU ${activeMetrics.cpuPercent.toInt()}%(${activeMetrics.cpuCores}核), 内存 ${activeMetrics.memPercent.toInt()}%(${formatMemSummary(activeMetrics.memUsedMb, activeMetrics.memTotalMb)}), 磁盘 ${activeMetrics.diskPercent.toInt()}%(${activeMetrics.diskUsedText}/${activeMetrics.diskTotalText}), 负载 ${activeMetrics.loadAvg}"
                        }
                    }
                    val recentManualSummary = remember(hostRecords) {
                        hostRecords.filter { it.source == "manual" }.take(3).joinToString("\n") { r ->
                            "$ ${r.command} (exit=${r.exitCode}): ${(r.stderrSnippet.ifBlank { r.stdoutSnippet }).take(140)}"
                        }
                    }

                    // Live Server Status Telemetry Strip (CPU / Memory / Disk / Load / Uptime)
                    ServerTelemetryBanner(
                        metrics = activeMetrics,
                        isLoading = metricsLoadingHostId == currentActive.id,
                        errorText = metricsError,
                        autoRefresh = autoRefreshMetrics,
                        onToggleAutoRefresh = { autoRefreshMetrics = !autoRefreshMetrics },
                        onRefresh = { refreshHostMetrics(currentActive) }
                    )
                    HorizontalDivider(color = TermBorder, thickness = 0.6.dp)

                    // 3-Mode Segmented Switch
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0xFF0E1626))
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        listOf(
                            0 to "✦ AI 运维",
                            1 to ">_ 手动终端",
                            2 to "执行记录 (${hostRecords.size})"
                        ).forEach { (idx, label) ->
                            val selected = hostWorkspaceMode == idx
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = if (selected) TermGold.copy(alpha = 0.22f) else TermCard,
                                border = BorderStroke(0.8.dp, if (selected) TermGold else TermBorder),
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable { hostWorkspaceMode = idx }
                            ) {
                                Box(
                                    modifier = Modifier.padding(vertical = 6.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = label,
                                        fontSize = 11.5.sp,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                        color = if (selected) TermGold else TermMuted,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                    HorizontalDivider(color = TermBorder, thickness = 0.6.dp)

                    when (hostWorkspaceMode) {
                        0 -> {
                            SshAiOpsPane(
                                host = currentActive,
                                convId = sshConvId,
                                viewModel = viewModel,
                                streaming = streamingMap[sshConvId],
                                pendingApproval = pendingApprovalsMap.values.firstOrNull { it.conversationId == sshConvId },
                                metricsSummary = metricsSummaryText,
                                recentManualLogs = recentManualSummary,
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth()
                            )
                        }

                        2 -> {
                            SshHistoryLogPane(
                                host = currentActive,
                                records = hostRecords,
                                onRerun = { cmd ->
                                    hostWorkspaceMode = 1
                                    val (risk, _) = SshClientEngine.classifyCommand(cmd)
                                    if (risk == SshCommandRisk.CRITICAL) pendingCriticalCmd = cmd
                                    else executeCommandNow(currentActive, cmd)
                                },
                                onFillInput = { cmd ->
                                    commandInput = cmd
                                    hostWorkspaceMode = 1
                                },
                                onTogglePin = { id -> viewModel.toggleSshCommandPin(id) },
                                onAskAi = { rec ->
                                    hostWorkspaceMode = 0
                                    val q = buildString {
                                        append("请帮我分析刚在这台主机执行的这条命令")
                                        if (rec.exitCode != 0) append("（异常退出 exit=${rec.exitCode}）")
                                        append("：\n```\n$ ${rec.command}\n")
                                        if (rec.stdoutSnippet.isNotBlank()) append(rec.stdoutSnippet).append('\n')
                                        if (rec.stderrSnippet.isNotBlank()) append("[stderr]\n").append(rec.stderrSnippet).append('\n')
                                        append("```")
                                    }
                                    viewModel.sendSshAgentMessage(currentActive, q, metricsSummaryText, recentManualSummary)
                                },
                                onDelete = { id -> viewModel.deleteSshCommandRecord(id) },
                                onClearNonPinned = { viewModel.clearSshHistoryForHost(currentActive.id) },
                                onArchiveToLibrary = { viewModel.archiveSshHistoryToLibrary(currentActive) },
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxWidth()
                            )
                        }

                        else -> {
                            // MANUAL TERMINAL VIEW
                            val listState = rememberLazyListState()
                            LaunchedEffect(terminalLogs.size) {
                                if (terminalLogs.isNotEmpty()) {
                                    listState.animateScrollToItem(terminalLogs.lastIndex)
                                }
                            }

                            // Quick Command Bar (built-in + pinned favorites)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(TermCard)
                                    .horizontalScroll(rememberScrollState())
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                QuickTermChip(label = "健康巡检", accent = TermJade) {
                                    runHealthCheck(currentActive)
                                }
                                QuickTermChip(label = "SFTP 读文件", accent = TermGold) {
                                    showSftpReadDialog = true
                                }
                                pinnedHostRecords.forEach { pinned ->
                                    QuickTermChip(
                                        label = "★ ${pinned.command.take(16)}",
                                        accent = TermGold
                                    ) {
                                        val (risk, _) = SshClientEngine.classifyCommand(pinned.command)
                                        if (risk == SshCommandRisk.CRITICAL) pendingCriticalCmd = pinned.command
                                        else executeCommandNow(currentActive, pinned.command)
                                    }
                                }
                                QuickSshCommands.forEach { (cmd, label) ->
                                    QuickTermChip(label = label, accent = TermText) {
                                        executeCommandNow(currentActive, cmd)
                                    }
                                }
                            }
                            HorizontalDivider(color = TermBorder, thickness = 0.6.dp)

                            // Output Console
                            LazyColumn(
                                state = listState,
                                modifier = Modifier
                                    .weight(1f)
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp),
                        contentPadding = PaddingValues(vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (terminalLogs.isEmpty()) {
                            item(key = "term_welcome") {
                                Text(
                                    text = "# 已就绪：${currentActive.username}@${currentActive.host}:${currentActive.port}\n# 点上方快捷胶囊或输入命令开始执行（高危命令将弹出二次确认）。",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.sp,
                                    color = TermMuted,
                                    modifier = Modifier.padding(6.dp)
                                )
                            }
                        }
                        items(terminalLogs, key = { it.id }) { entry ->
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = TermCard,
                                border = BorderStroke(0.6.dp, TermBorder),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "$ ${entry.command}",
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = TermGold,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Text(
                                            text = "exit=${entry.exitCode} · ${entry.durationMs}ms",
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 10.sp,
                                            color = if (entry.exitCode == 0) TermJade else TermCoral
                                        )
                                    }

                                    if (entry.note.isNotBlank()) {
                                        Text(
                                            text = entry.note,
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 11.sp,
                                            color = TermJade
                                        )
                                    }
                                    if (entry.stdout.isNotBlank()) {
                                        Text(
                                            text = entry.stdout,
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 11.5.sp,
                                            lineHeight = 16.sp,
                                            color = TermText
                                        )
                                    }
                                    if (entry.stderr.isNotBlank()) {
                                        Text(
                                            text = entry.stderr,
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 11.5.sp,
                                            lineHeight = 16.sp,
                                            color = TermCoral
                                        )
                                    }

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.End,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        TextButton(
                                            onClick = {
                                                val combined = buildString {
                                                    append("$ ${entry.command}\n")
                                                    if (entry.stdout.isNotBlank()) append(entry.stdout).append('\n')
                                                    if (entry.stderr.isNotBlank()) append("[stderr]\n").append(entry.stderr)
                                                }.trim()
                                                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                                                cm?.setPrimaryClip(ClipData.newPlainText("SSH输出", combined))
                                                viewModel.notify("已复制终端输出。")
                                            },
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                                        ) {
                                            Icon(Icons.Default.ContentCopy, contentDescription = null, tint = TermMuted, modifier = Modifier.size(13.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text("复制", fontSize = 11.sp, color = TermMuted)
                                        }
                                        TextButton(
                                            onClick = {
                                                val snippet = buildString {
                                                    append("请帮我分析服务器「${currentActive.alias}」上这条 SSH 命令的输出")
                                                    if (entry.exitCode != 0) append("（报错 exitCode=${entry.exitCode}）")
                                                    append("：\n```\n$ ${entry.command}\n")
                                                    if (entry.stdout.isNotBlank()) append(entry.stdout.take(2000)).append('\n')
                                                    if (entry.stderr.isNotBlank()) append("[stderr]\n").append(entry.stderr.take(1200)).append('\n')
                                                    append("```")
                                                }
                                                viewModel.updateDraftText(snippet)
                                                viewModel.notify("已填入对话输入框，切回对话即可让栖忆分析。")
                                                onDismiss()
                                            },
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                                        ) {
                                            Icon(Icons.Default.AutoAwesome, contentDescription = null, tint = TermGold, modifier = Modifier.size(13.dp))
                                            Spacer(Modifier.width(4.dp))
                                            Text("发给栖忆分析", fontSize = 11.sp, color = TermGold)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Bottom Command Input Bar
                    HorizontalDivider(color = TermBorder, thickness = 0.7.dp)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(TermCard)
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        IconButton(
                            enabled = commandHistory.isNotEmpty(),
                            onClick = {
                                if (commandHistory.isNotEmpty()) {
                                    historyCursor = (historyCursor + 1) % commandHistory.size
                                    commandInput = commandHistory[historyCursor]
                                }
                            },
                            modifier = Modifier.size(34.dp)
                        ) {
                            Icon(Icons.Default.History, contentDescription = "历史命令", tint = TermMuted, modifier = Modifier.size(18.dp))
                        }

                        OutlinedTextField(
                            value = commandInput,
                            onValueChange = { commandInput = it },
                            placeholder = { Text("输入 Shell 命令…", fontFamily = FontFamily.Monospace, fontSize = 13.sp, color = TermMuted) },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = FontFamily.Monospace,
                                color = TermText
                            ),
                            modifier = Modifier.weight(1f)
                        )

                        IconButton(
                            enabled = !isRunningCmd && commandInput.isNotBlank(),
                            onClick = {
                                val cmd = commandInput.trim()
                                val (risk, _) = SshClientEngine.classifyCommand(cmd)
                                if (risk == SshCommandRisk.CRITICAL) {
                                    pendingCriticalCmd = cmd
                                } else {
                                    executeCommandNow(currentActive, cmd)
                                }
                            },
                            modifier = Modifier.size(38.dp)
                        ) {
                            if (isRunningCmd) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = TermGold)
                            } else {
                                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "执行", tint = TermGold)
                            }
                        }
                    }
                        }
                    }
                }
            }
        }
    }

    // Critical command confirmation inside terminal
    pendingCriticalCmd?.let { critCmd ->
        val host = currentActive
        AlertDialog(
            onDismissRequest = { pendingCriticalCmd = null },
            title = { Text("⚠️ 高危命令二次确认") },
            text = {
                Text("命令「$critCmd」命中高危破坏规则，可能导致数据丢失或服务器宕机。确定要在「${host?.alias.orEmpty()}」上执行吗？")
            },
            confirmButton = {
                Button(onClick = {
                    pendingCriticalCmd = null
                    if (host != null) executeCommandNow(host, critCmd)
                }) { Text("确认执行") }
            },
            dismissButton = {
                TextButton(onClick = { pendingCriticalCmd = null }) { Text("取消") }
            }
        )
    }

    // SFTP quick read dialog
    if (showSftpReadDialog && currentActive != null) {
        var pathInput by remember { mutableStateOf("/etc/os-release") }
        AlertDialog(
            onDismissRequest = { showSftpReadDialog = false },
            title = { Text("SFTP 读取远程文件") },
            text = {
                OutlinedTextField(
                    value = pathInput,
                    onValueChange = { pathInput = it },
                    label = { Text("远程绝对路径") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    enabled = pathInput.isNotBlank() && !isRunningCmd,
                    onClick = {
                        val targetPath = pathInput.trim()
                        showSftpReadDialog = false
                        isRunningCmd = true
                        scope.launch {
                            val start = System.currentTimeMillis()
                            val res = viewModel.readSshRemoteFile(currentActive, targetPath)
                            val dur = System.currentTimeMillis() - start
                            res.onSuccess { text ->
                                terminalLogs.add(
                                    TerminalLogEntry(
                                        id = System.nanoTime(),
                                        command = "sftp get $targetPath",
                                        stdout = text,
                                        stderr = "",
                                        exitCode = 0,
                                        durationMs = dur
                                    )
                                )
                            }.onFailure { err ->
                                terminalLogs.add(
                                    TerminalLogEntry(
                                        id = System.nanoTime(),
                                        command = "sftp get $targetPath",
                                        stdout = "",
                                        stderr = err.message ?: err.javaClass.simpleName,
                                        exitCode = -1,
                                        durationMs = dur
                                    )
                                )
                            }
                            isRunningCmd = false
                        }
                    }
                ) { Text("读取") }
            },
            dismissButton = {
                TextButton(onClick = { showSftpReadDialog = false }) { Text("取消") }
            }
        )
    }

    if (showEditor) {
        SshHostEditorDialog(
            initial = editingHost,
            hasExistingSecret = editingHost?.let { viewModel.hasSshSecret(it) } == true,
            onDismiss = { showEditor = false },
            onResetFingerprint = { id ->
                viewModel.resetSshFingerprint(id)
                showEditor = false
            },
            onSave = { alias, host, port, username, authType, tags, note, pwd, key, pass ->
                viewModel.saveSshHost(
                    id = editingHost?.id,
                    alias = alias,
                    host = host,
                    port = port,
                    username = username,
                    authType = authType,
                    tags = tags,
                    note = note,
                    password = pwd,
                    privateKey = key,
                    passphrase = pass
                ) { showEditor = false }
            }
        )
    }
}

@Composable
private fun SshAiOpsPane(
    host: SshHostProfile,
    convId: String,
    viewModel: QiYiViewModel,
    streaming: StreamingState?,
    pendingApproval: ApprovalTicket?,
    metricsSummary: String,
    recentManualLogs: String,
    modifier: Modifier = Modifier
) {
    val messages by remember(host.id) { viewModel.observeSshOpsMessages(host.id) }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    var promptInput by remember { mutableStateOf("") }
    val listState = rememberLazyListState()
    val isBusy = streaming?.isStreaming == true

    LaunchedEffect(messages.size, streaming?.content?.length) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem((messages.size - 1).coerceAtLeast(0))
        }
    }

    Column(modifier = modifier) {
        // Quick AI Ops prompt chips
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(TermCard)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf(
                "全面巡检 CPU、内存和磁盘占用" to "全面巡检",
                "检查最近系统或服务报错日志" to "查报错日志",
                "列出运行中的 Docker 容器并检查异常" to "查 Docker",
                "排查根目录下占用空间最大的前 10 个目录" to "查磁盘大户"
            ).forEach { (prompt, label) ->
                QuickTermChip(label = "✦ $label", accent = TermJade) {
                    if (!isBusy) {
                        viewModel.sendSshAgentMessage(host, prompt, metricsSummary, recentManualLogs)
                    }
                }
            }
        }
        HorizontalDivider(color = TermBorder, thickness = 0.6.dp)

        // Messages + live stream + in-place approval card
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 10.dp),
            contentPadding = PaddingValues(vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (messages.isEmpty() && !isBusy) {
                item(key = "ssh_ai_welcome") {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = TermCard,
                        border = BorderStroke(0.7.dp, TermBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "✦ AI 运维副驾已锁定「${host.alias}」",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = TermGold
                            )
                            Text(
                                text = "直接用自然语言告诉我你想查什么或改什么。只读巡检会自动执行并汇总；涉及重启、写文件或高危命令会在此弹出审批卡片由你确认。",
                                fontSize = 12.sp,
                                color = TermMuted
                            )
                        }
                    }
                }
            }

            items(messages, key = { it.id }) { msg: MessageEntity ->
                val isUser = msg.role == "user"
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (isUser) Color(0xFF1D3152) else TermCard,
                    border = BorderStroke(0.7.dp, if (isUser) TermGold.copy(alpha = 0.5f) else TermBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = if (isUser) "你" else "栖忆 · AI 运维",
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (isUser) TermGold else TermJade
                        )
                        if (!isUser && msg.reasoning.isNotBlank()) {
                            Text(
                                text = msg.reasoning.take(360) + if (msg.reasoning.length > 360) "…" else "",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.5.sp,
                                color = TermMuted
                            )
                        }
                        Text(
                            text = msg.content.trim(),
                            fontSize = 12.5.sp,
                            lineHeight = 18.sp,
                            color = TermText
                        )
                    }
                }
            }

            if (isBusy && streaming != null) {
                item(key = "ssh_ai_streaming") {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = TermCard,
                        border = BorderStroke(0.8.dp, TermJade.copy(alpha = 0.6f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(13.dp), strokeWidth = 1.6.dp, color = TermJade)
                                Text(
                                    text = streaming.toolTrace.lines().lastOrNull { it.isNotBlank() }?.take(60)
                                        ?: "AI 正在分析并调用 SSH 工具…",
                                    fontSize = 11.sp,
                                    color = TermJade
                                )
                            }
                            if (streaming.reasoning.isNotBlank()) {
                                Text(
                                    text = streaming.reasoning.takeLast(320),
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.5.sp,
                                    color = TermMuted
                                )
                            }
                            if (streaming.content.isNotBlank()) {
                                Text(
                                    text = streaming.content,
                                    fontSize = 12.5.sp,
                                    lineHeight = 18.sp,
                                    color = TermText
                                )
                            }
                        }
                    }
                }
            }

            // In-place Approval Ticket Card
            if (pendingApproval != null) {
                item(key = "ssh_ai_approval_${pendingApproval.ticketId}") {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = Color(0xFF2A1D1B),
                        border = BorderStroke(1.2.dp, TermGold),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = pendingApproval.title,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = TermGold
                            )
                            Text(
                                text = pendingApproval.summary,
                                fontSize = 11.5.sp,
                                color = TermText
                            )
                            if (pendingApproval.diffPreview.isNotBlank()) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = TermBg,
                                    border = BorderStroke(0.6.dp, TermBorder),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = pendingApproval.diffPreview,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.5.sp,
                                        color = TermJade,
                                        modifier = Modifier.padding(8.dp)
                                    )
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = { viewModel.resolveApproval(pendingApproval.ticketId, approved = true) },
                                    modifier = Modifier.weight(1f)
                                ) { Text("允许执行") }
                                OutlinedButton(
                                    onClick = { viewModel.resolveApproval(pendingApproval.ticketId, approved = false) },
                                    modifier = Modifier.weight(1f)
                                ) { Text("拒绝", color = TermCoral) }
                            }
                        }
                    }
                }
            }
        }

        // Bottom AI Ops input bar
        HorizontalDivider(color = TermBorder, thickness = 0.7.dp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(TermCard)
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            OutlinedTextField(
                value = promptInput,
                onValueChange = { promptInput = it },
                placeholder = { Text("告诉栖忆你想在这台机器上做什么…", fontSize = 12.5.sp, color = TermMuted) },
                maxLines = 3,
                textStyle = MaterialTheme.typography.bodySmall.copy(color = TermText),
                modifier = Modifier.weight(1f)
            )
            if (isBusy) {
                IconButton(
                    onClick = { viewModel.stopGenerationFor(convId) },
                    modifier = Modifier.size(38.dp)
                ) {
                    Icon(Icons.Default.Stop, contentDescription = "停止", tint = TermCoral)
                }
            } else {
                IconButton(
                    enabled = promptInput.isNotBlank(),
                    onClick = {
                        val txt = promptInput.trim()
                        promptInput = ""
                        viewModel.sendSshAgentMessage(host, txt, metricsSummary, recentManualLogs)
                    },
                    modifier = Modifier.size(38.dp)
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "发送", tint = TermGold)
                }
            }
        }
    }
}

@Composable
private fun SshHistoryLogPane(
    host: SshHostProfile,
    records: List<SshCommandRecord>,
    onRerun: (String) -> Unit,
    onFillInput: (String) -> Unit,
    onTogglePin: (String) -> Unit,
    onAskAi: (SshCommandRecord) -> Unit,
    onDelete: (String) -> Unit,
    onClearNonPinned: () -> Unit,
    onArchiveToLibrary: () -> Unit,
    modifier: Modifier = Modifier
) {
    /** 0=全部, 1=AI执行, 2=报错, 3=已收藏 */
    var filterMode by remember { mutableStateOf(0) }
    var searchQuery by remember { mutableStateOf("") }
    val fmt = remember { SimpleDateFormat("MM-dd HH:mm:ss", Locale.US) }

    val filtered = remember(records, filterMode, searchQuery) {
        records.filter { r ->
            val passFilter = when (filterMode) {
                1 -> r.source == "ai"
                2 -> r.exitCode != 0
                3 -> r.pinned
                else -> true
            }
            val q = searchQuery.trim()
            val passSearch = q.isEmpty() ||
                r.command.contains(q, ignoreCase = true) ||
                r.stdoutSnippet.contains(q, ignoreCase = true) ||
                r.stderrSnippet.contains(q, ignoreCase = true)
            passFilter && passSearch
        }
    }

    Column(modifier = modifier) {
        // Filter + Archive bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(TermCard)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            listOf(0 to "全部", 1 to "✦ AI执行", 2 to "⚠ 报错", 3 to "★ 收藏").forEach { (m, label) ->
                QuickTermChip(
                    label = label,
                    accent = if (filterMode == m) TermGold else TermMuted
                ) { filterMode = m }
            }
            QuickTermChip(label = "归档到书阁", accent = TermJade) { onArchiveToLibrary() }
            QuickTermChip(label = "清空非收藏", accent = TermCoral) { onClearNonPinned() }
        }

        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            placeholder = { Text("搜索历史命令或输出…", fontSize = 12.sp, color = TermMuted) },
            singleLine = true,
            textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, color = TermText),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp)
        )

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 10.dp),
            contentPadding = PaddingValues(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (filtered.isEmpty()) {
                item(key = "ssh_hist_empty") {
                    Text(
                        text = "暂无符合条件的执行记录（手动命令与 AI 执行的命令都会自动留痕并脱敏）。",
                        fontSize = 12.sp,
                        color = TermMuted,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            } else {
                items(filtered, key = { it.id }) { rec ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = TermCard,
                        border = BorderStroke(0.6.dp, if (rec.exitCode == 0) TermBorder else TermCoral.copy(alpha = 0.55f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${if (rec.source == "ai") "✦ AI" else "👤 手动"} · ${fmt.format(Date(rec.executedAt))}",
                                    fontSize = 10.sp,
                                    color = if (rec.source == "ai") TermJade else TermMuted
                                )
                                Text(
                                    text = "exit=${rec.exitCode} · ${rec.durationMs}ms",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.sp,
                                    color = if (rec.exitCode == 0) TermJade else TermCoral
                                )
                            }

                            Text(
                                text = "$ ${rec.command}",
                                fontFamily = FontFamily.Monospace,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = TermGold
                            )

                            val preview = rec.stderrSnippet.ifBlank { rec.stdoutSnippet }
                            if (preview.isNotBlank()) {
                                Text(
                                    text = preview.take(220) + if (preview.length > 220) "…" else "",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.5.sp,
                                    color = if (rec.stderrSnippet.isNotBlank()) TermCoral else TermMuted,
                                    maxLines = 3,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    TextButton(
                                        onClick = { onRerun(rec.command) },
                                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                                    ) {
                                        Icon(Icons.Default.Replay, contentDescription = null, tint = TermJade, modifier = Modifier.size(13.dp))
                                        Spacer(Modifier.width(3.dp))
                                        Text("重跑", fontSize = 11.sp, color = TermJade)
                                    }
                                    TextButton(
                                        onClick = { onFillInput(rec.command) },
                                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                                    ) {
                                        Text("填回", fontSize = 11.sp, color = TermText)
                                    }
                                    TextButton(
                                        onClick = { onAskAi(rec) },
                                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                                    ) {
                                        Text("问AI", fontSize = 11.sp, color = TermGold)
                                    }
                                }
                                Row {
                                    IconButton(
                                        onClick = { onTogglePin(rec.id) },
                                        modifier = Modifier.size(26.dp)
                                    ) {
                                        Icon(
                                            if (rec.pinned) Icons.Default.Star else Icons.Default.StarBorder,
                                            contentDescription = "收藏快捷命令",
                                            tint = if (rec.pinned) TermGold else TermMuted,
                                            modifier = Modifier.size(15.dp)
                                        )
                                    }
                                    IconButton(
                                        onClick = { onDelete(rec.id) },
                                        modifier = Modifier.size(26.dp)
                                    ) {
                                        Icon(Icons.Default.DeleteOutline, contentDescription = "删除记录", tint = TermCoral, modifier = Modifier.size(14.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ServerTelemetryBanner(
    metrics: SshHostMetrics?,
    isLoading: Boolean,
    errorText: String?,
    autoRefresh: Boolean,
    onToggleAutoRefresh: () -> Unit,
    onRefresh: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(0xFF0E1626))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            val headerInfo = when {
                metrics != null -> listOfNotNull(
                    metrics.osName.takeIf { it.isNotBlank() }?.take(22),
                    metrics.uptimeText.takeIf { it.isNotBlank() }?.let { "运行 $it" },
                    metrics.loadAvg.takeIf { it.isNotBlank() }?.let { "负载 $it" }
                ).joinToString(" · ").ifBlank { "服务器实时状态" }
                isLoading -> "正在采集服务器 CPU / 内存 / 磁盘状态…"
                !errorText.isNullOrBlank() -> "状态采集失败：$errorText"
                else -> "服务器实时状态"
            }
            Text(
                text = headerInfo,
                fontSize = 10.5.sp,
                fontFamily = FontFamily.Monospace,
                color = if (!errorText.isNullOrBlank() && metrics == null) TermCoral else TermMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (autoRefresh) TermJade.copy(alpha = 0.2f) else Color(0xFF1A2840),
                    border = BorderStroke(0.6.dp, if (autoRefresh) TermJade else TermBorder),
                    modifier = Modifier.clickable(onClick = onToggleAutoRefresh)
                ) {
                    Text(
                        text = if (autoRefresh) "10s自动刷新:开" else "自动刷新",
                        fontSize = 10.sp,
                        color = if (autoRefresh) TermJade else TermMuted,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
                IconButton(
                    enabled = !isLoading,
                    onClick = onRefresh,
                    modifier = Modifier.size(24.dp)
                ) {
                    if (isLoading) {
                        CircularProgressIndicator(modifier = Modifier.size(13.dp), strokeWidth = 1.6.dp, color = TermGold)
                    } else {
                        Icon(Icons.Default.Refresh, contentDescription = "刷新状态", tint = TermGold, modifier = Modifier.size(15.dp))
                    }
                }
            }
        }

        if (metrics != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TelemetryGaugeTile(
                    title = "CPU (${metrics.cpuCores}核)",
                    percent = metrics.cpuPercent,
                    detail = "${metrics.cpuPercent.toInt()}%",
                    modifier = Modifier.weight(1f)
                )
                TelemetryGaugeTile(
                    title = "内存",
                    percent = metrics.memPercent,
                    detail = if (metrics.memTotalMb > 0L) formatMemSummary(metrics.memUsedMb, metrics.memTotalMb) else "${metrics.memPercent.toInt()}%",
                    modifier = Modifier.weight(1f)
                )
                TelemetryGaugeTile(
                    title = "磁盘 /",
                    percent = metrics.diskPercent,
                    detail = if (metrics.diskTotalText.isNotBlank()) "${metrics.diskUsedText}/${metrics.diskTotalText}" else "${metrics.diskPercent.toInt()}%",
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun TelemetryGaugeTile(
    title: String,
    percent: Float,
    detail: String,
    modifier: Modifier = Modifier
) {
    val barColor = when {
        percent >= 85f -> TermCoral
        percent >= 65f -> TermGold
        else -> TermJade
    }
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(8.dp),
        color = TermCard,
        border = BorderStroke(0.6.dp, TermBorder)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 5.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(title, fontSize = 10.sp, color = TermMuted, maxLines = 1)
                Text("${percent.toInt()}%", fontSize = 10.5.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace, color = barColor)
            }
            LinearProgressIndicator(
                progress = { (percent / 100f).coerceIn(0f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp),
                color = barColor,
                trackColor = Color(0xFF1F2F49)
            )
            Text(
                text = detail,
                fontSize = 9.5.sp,
                fontFamily = FontFamily.Monospace,
                color = TermText.copy(alpha = 0.85f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

private fun formatMemSummary(usedMb: Long, totalMb: Long): String {
    if (totalMb <= 0L) return "--"
    return if (totalMb >= 1024L) {
        String.format(Locale.US, "%.1f/%.1fG", usedMb / 1024.0, totalMb / 1024.0)
    } else {
        "${usedMb}/${totalMb}M"
    }
}

@Composable
private fun QuickTermChip(
    label: String,
    accent: Color,
    onClick: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = Color(0xFF1A2840),
        border = BorderStroke(0.6.dp, accent.copy(alpha = 0.45f)),
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            color = accent,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
        )
    }
}

@Composable
private fun SshHostEditorDialog(
    initial: SshHostProfile?,
    hasExistingSecret: Boolean,
    onDismiss: () -> Unit,
    onResetFingerprint: (String) -> Unit,
    onSave: (
        alias: String,
        host: String,
        port: Int,
        username: String,
        authType: String,
        tags: String,
        note: String,
        password: String?,
        privateKey: String?,
        passphrase: String?
    ) -> Unit
) {
    val context = LocalContext.current
    var alias by remember(initial) { mutableStateOf(initial?.alias.orEmpty()) }
    var host by remember(initial) { mutableStateOf(initial?.host.orEmpty()) }
    var portText by remember(initial) { mutableStateOf((initial?.port ?: 22).toString()) }
    var username by remember(initial) { mutableStateOf(initial?.username ?: "root") }
    var authType by remember(initial) { mutableStateOf(initial?.authType ?: "password") }
    var password by remember(initial) { mutableStateOf("") }
    var privateKey by remember(initial) { mutableStateOf("") }
    var passphrase by remember(initial) { mutableStateOf("") }
    var tags by remember(initial) { mutableStateOf(initial?.tags.orEmpty()) }
    var note by remember(initial) { mutableStateOf(initial?.note.orEmpty()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "新增 SSH 主机" else "编辑 SSH 主机") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 440.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (initial == null) {
                    OutlinedButton(
                        onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            val clip = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                            val parsed = SshHostStore.parseSshCommandHint(clip)
                            if (parsed != null) {
                                if (parsed.username.isNotBlank()) username = parsed.username
                                host = parsed.host
                                portText = parsed.port.toString()
                                if (alias.isBlank()) alias = parsed.host
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.ContentPaste, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("从剪贴板解析 ssh user@host -p 端口", style = MaterialTheme.typography.labelSmall)
                    }
                }

                OutlinedTextField(value = alias, onValueChange = { alias = it }, label = { Text("别名（如：家里NAS / 阿里云）") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = host, onValueChange = { host = it }, label = { Text("IP 或域名") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = portText, onValueChange = { portText = it.filter { c -> c.isDigit() }.take(5) }, label = { Text("端口") }, singleLine = true, modifier = Modifier.width(84.dp))
                }
                OutlinedTextField(value = username, onValueChange = { username = it }, label = { Text("用户名") }, singleLine = true, modifier = Modifier.fillMaxWidth())

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = authType == "password", onClick = { authType = "password" }, label = { Text("密码认证") })
                    FilterChip(selected = authType == "key", onClick = { authType = "key" }, label = { Text("SSH 私钥") })
                }

                if (authType == "password") {
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text(if (hasExistingSecret) "登录密码（留空保持原密码）" else "登录密码（仅存 Keystore）") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    OutlinedTextField(
                        value = privateKey,
                        onValueChange = { privateKey = it },
                        label = { Text(if (hasExistingSecret) "SSH 私钥（留空保持原私钥）" else "粘贴 OpenSSH / PEM 私钥全文") },
                        minLines = 3,
                        maxLines = 5,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = passphrase,
                        onValueChange = { passphrase = it },
                        label = { Text("私钥口令（若无请留空）") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                OutlinedTextField(value = tags, onValueChange = { tags = it }, label = { Text("标签（如：生产, Docker）") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = note, onValueChange = { note = it }, label = { Text("备注用途") }, singleLine = true, modifier = Modifier.fillMaxWidth())

                if (initial != null && initial.trustedFingerprint.isNotBlank()) {
                    TextButton(onClick = { onResetFingerprint(initial.id) }) {
                        Text("重置已信任主机指纹（重装系统后使用）", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = host.isNotBlank() && username.isNotBlank(),
                onClick = {
                    onSave(
                        alias,
                        host,
                        portText.toIntOrNull() ?: 22,
                        username,
                        authType,
                        tags,
                        note,
                        password.takeIf { it.isNotBlank() },
                        privateKey.takeIf { it.isNotBlank() },
                        if (authType == "key" && passphrase.isNotBlank()) passphrase else null
                    )
                }
            ) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}
