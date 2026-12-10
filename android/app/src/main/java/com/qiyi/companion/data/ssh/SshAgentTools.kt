package com.qiyi.companion.data.ssh

import com.qiyi.companion.data.agent.ApprovalBroker
import com.qiyi.companion.data.agent.ApprovalOutcome
import com.qiyi.companion.data.agent.ApprovalTicket
import com.qiyi.companion.data.agent.MobileInstructionInspector
import com.qiyi.companion.data.agent.SecurityPolicyMode
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Exposes SSH host listing, health checks, command execution, and SFTP file read/write to the ReAct Agent.
 * Every mutating/critical command passes through MobileInstructionInspector + ApprovalBroker, and all
 * remote output is wrapped in untrusted data boundaries to prevent indirect prompt injection.
 */
class SshAgentTools(
    private val hostStore: SshHostStore,
    private val clientEngine: SshClientEngine,
    private val historyStore: SshCommandHistoryStore? = null
) {
    fun handlesTool(name: String): Boolean = name in TOOL_NAMES

    suspend fun execute(
        toolName: String,
        args: JsonObject,
        conversationId: String,
        policyMode: SecurityPolicyMode,
        approvalBroker: ApprovalBroker,
        onWaitingApproval: (ApprovalTicket?) -> Unit
    ): String {
        val clean = toolName.trim()
        return when (clean) {
            "ssh_list_hosts" -> {
                val hosts = hostStore.listHosts()
                if (hosts.isEmpty()) {
                    "当前尚未配置任何 SSH 主机。请引导用户前往「工坊 → 远驿 SSH」添加服务器。"
                } else {
                    buildString {
                        append("已配置 ${hosts.size} 台 SSH 主机：\n")
                        hosts.forEachIndexed { idx, h ->
                            val authLabel = if (h.authType == "key") "私钥" else "密码"
                            val tagStr = if (h.tags.isNotBlank()) " [${h.tags}]" else ""
                            val noteStr = if (h.note.isNotBlank()) " — ${h.note}" else ""
                            append("${idx + 1}. 别名「${h.alias}」(${h.username}@${h.host}:${h.port} · $authLabel)$tagStr$noteStr\n")
                        }
                    }.trimEnd()
                }
            }

            "ssh_host_health" -> {
                val hostKey = args["host"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val profile = resolveHostOrError(hostKey) ?: return notFoundMsg(hostKey)
                val res = clientEngine.collectHostHealth(profile)
                historyStore?.record(
                    hostId = profile.id,
                    hostAlias = profile.alias,
                    command = "[AI 一键健康巡检]",
                    source = "ai",
                    risk = SshCommandRisk.SAFE,
                    exitCode = res.exitCode,
                    durationMs = res.durationMs,
                    stdout = res.stdout,
                    stderr = res.stderr
                )
                val body = buildString {
                    if (res.fingerprintNote.isNotBlank()) append("${res.fingerprintNote}\n")
                    append(res.stdout.ifBlank { "(无标准输出)" })
                    if (res.stderr.isNotBlank()) append("\n[stderr]\n${res.stderr}")
                    append("\n[exitCode=${res.exitCode}, ${res.durationMs}ms]")
                }
                MobileInstructionInspector.wrapUntrustedDeviceData("ssh_health:${profile.alias}", body, maxChars = 7000)
            }

            "ssh_exec" -> {
                val hostKey = args["host"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val command = args["command"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val timeout = (args["timeout_seconds"]?.jsonPrimitive?.intOrNull ?: 20).coerceIn(3, 120)
                if (command.isEmpty()) return "ssh_exec 失败：command 不能为空。"
                val profile = resolveHostOrError(hostKey) ?: return notFoundMsg(hostKey)

                val (risk, reason) = SshClientEngine.classifyCommand(command)
                if (risk == SshCommandRisk.CRITICAL && policyMode == SecurityPolicyMode.STRICT) {
                    return "安全拦截（严格模式）：命令「$command」命中高危破坏规则（$reason），已禁止自动执行。若确需操作，请用户前往「远驿 SSH」终端手动执行。"
                }

                val needsApproval = when (risk) {
                    SshCommandRisk.CRITICAL -> true
                    SshCommandRisk.SENSITIVE -> true
                    SshCommandRisk.SAFE -> policyMode == SecurityPolicyMode.STRICT
                }

                if (needsApproval) {
                    val prefix = if (risk == SshCommandRisk.CRITICAL) "⚠️ 高危 SSH 指令确认" else "SSH 远程命令审批"
                    val ticket = ApprovalTicket(
                        ticketId = MobileInstructionInspector.generateTicketId(),
                        conversationId = conversationId,
                        toolName = "ssh_exec",
                        title = "$prefix：${profile.alias}",
                        summary = "目标：${profile.username}@${profile.host}:${profile.port}\n判定：${risk.label}（$reason）",
                        diffPreview = "$ $command",
                        argsSummary = "host=${profile.alias}, cmd=$command"
                    )
                    val denied = requestApprovalOrReturnError(ticket, approvalBroker, onWaitingApproval)
                    if (denied != null) return denied
                }

                val res = clientEngine.execCommand(profile, command, timeoutSeconds = timeout)
                historyStore?.record(
                    hostId = profile.id,
                    hostAlias = profile.alias,
                    command = res.command,
                    source = "ai",
                    risk = risk,
                    exitCode = res.exitCode,
                    durationMs = res.durationMs,
                    stdout = res.stdout,
                    stderr = res.stderr
                )
                val body = buildString {
                    if (res.fingerprintNote.isNotBlank()) append("${res.fingerprintNote}\n")
                    append("$ ${res.command}\n")
                    if (res.stdout.isNotBlank()) append(res.stdout)
                    if (res.stderr.isNotBlank()) append("\n[stderr]\n${res.stderr}")
                    append("\n[exitCode=${res.exitCode}, 耗时=${res.durationMs}ms]")
                }
                MobileInstructionInspector.wrapUntrustedDeviceData("ssh_exec:${profile.alias}", body, maxChars = 7000)
            }

            "ssh_read_file" -> {
                val hostKey = args["host"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val remotePath = args["path"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                if (remotePath.isEmpty()) return "ssh_read_file 失败：path 不能为空。"
                val profile = resolveHostOrError(hostKey) ?: return notFoundMsg(hostKey)

                if (policyMode == SecurityPolicyMode.STRICT) {
                    val ticket = ApprovalTicket(
                        ticketId = MobileInstructionInspector.generateTicketId(),
                        conversationId = conversationId,
                        toolName = "ssh_read_file",
                        title = "读取远程文件：${profile.alias}",
                        summary = "通过 SFTP 读取 ${profile.username}@${profile.host}:$remotePath",
                        diffPreview = remotePath,
                        argsSummary = "host=${profile.alias}, path=$remotePath"
                    )
                    val denied = requestApprovalOrReturnError(ticket, approvalBroker, onWaitingApproval)
                    if (denied != null) return denied
                }

                val content = clientEngine.readRemoteFile(profile, remotePath)
                MobileInstructionInspector.wrapUntrustedDeviceData("ssh_file:${profile.alias}:$remotePath", content, maxChars = 12_000)
            }

            "ssh_write_file" -> {
                val hostKey = args["host"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val remotePath = args["path"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val content = args["content"]?.jsonPrimitive?.contentOrNull ?: ""
                val backup = args["backup"]?.jsonPrimitive?.booleanOrNull ?: true
                if (remotePath.isEmpty()) return "ssh_write_file 失败：path 不能为空。"
                val profile = resolveHostOrError(hostKey) ?: return notFoundMsg(hostKey)

                val ticket = ApprovalTicket(
                    ticketId = MobileInstructionInspector.generateTicketId(),
                    conversationId = conversationId,
                    toolName = "ssh_write_file",
                    title = "写入远程文件：${profile.alias}",
                    summary = "通过 SFTP 写入 ${profile.username}@${profile.host}:$remotePath" +
                        if (backup) "（原文件将自动备份为 .qiyi.bak）" else "",
                    diffPreview = content.take(800),
                    argsSummary = "host=${profile.alias}, path=$remotePath, bytes=${content.length}"
                )
                val denied = requestApprovalOrReturnError(ticket, approvalBroker, onWaitingApproval)
                if (denied != null) return denied

                clientEngine.writeRemoteFile(profile, remotePath, content, createBackup = backup)
            }

            else -> "未知 SSH 工具：$clean"
        }
    }

    private fun resolveHostOrError(hostKey: String): SshHostProfile? {
        val clean = hostKey.trim()
        if (clean.isEmpty()) {
            val all = hostStore.listHosts()
            return if (all.size == 1) all.first() else null
        }
        return hostStore.findHost(clean)
    }

    private fun notFoundMsg(hostKey: String): String {
        val names = hostStore.listHosts().joinToString("、") { it.alias }
        return if (names.isBlank()) {
            "未找到 SSH 主机「$hostKey」，且当前未配置任何服务器。请先在「工坊 → 远驿 SSH」添加主机。"
        } else {
            "未找到 SSH 主机「$hostKey」。当前可用主机别名：$names"
        }
    }

    private suspend fun requestApprovalOrReturnError(
        ticket: ApprovalTicket,
        approvalBroker: ApprovalBroker,
        onWaitingApproval: (ApprovalTicket?) -> Unit
    ): String? {
        onWaitingApproval(ticket)
        val outcome = try {
            approvalBroker.requestApproval(ticket)
        } finally {
            onWaitingApproval(null)
        }
        return when (outcome) {
            ApprovalOutcome.APPROVED, ApprovalOutcome.APPROVED_SESSION -> null
            ApprovalOutcome.REJECTED -> "用户已拒绝执行「${ticket.title}」。请尊重用户决定，不要重复发起。"
            ApprovalOutcome.TIMEOUT -> "审批请求「${ticket.title}」超过 10 分钟未确认，已自动取消。"
            ApprovalOutcome.CANCELLED -> "审批已取消。"
        }
    }

    companion object {
        val TOOL_NAMES = setOf(
            "ssh_list_hosts",
            "ssh_host_health",
            "ssh_exec",
            "ssh_read_file",
            "ssh_write_file"
        )

        fun toolDefinitions(): JsonArray = buildJsonArray {
            add(def(
                name = "ssh_list_hosts",
                description = "列出用户已配置的远程 SSH 服务器列表（别名、地址、端口、标签与备注，不含密码/私钥）。",
                params = buildJsonObject {
                    put("type", "object")
                    put("properties", buildJsonObject {})
                }
            ))
            add(def(
                name = "ssh_host_health",
                description = "一键采集指定 SSH 主机的健康概览（运行时间、内存、磁盘空间与 Docker 容器状态，安全只读）。",
                params = buildJsonObject {
                    put("type", "object")
                    put("properties", buildJsonObject {
                        put("host", buildJsonObject { put("type", "string"); put("description", "主机别名或地址（仅有一台主机时可留空）") })
                    })
                }
            ))
            add(def(
                name = "ssh_exec",
                description = "在指定 SSH 主机上执行单条 Shell 命令并返回输出与退出码。只读巡检命令自动放行，变更或高危命令会弹出审批卡片请用户确认。",
                params = buildJsonObject {
                    put("type", "object")
                    put("properties", buildJsonObject {
                        put("host", buildJsonObject { put("type", "string"); put("description", "主机别名或地址") })
                        put("command", buildJsonObject { put("type", "string"); put("description", "要执行的 Shell 命令") })
                        put("timeout_seconds", buildJsonObject { put("type", "integer"); put("description", "超时秒数（3~120，默认 20）") })
                    })
                    put("required", buildJsonArray { add(JsonPrimitive("command")) })
                }
            ))
            add(def(
                name = "ssh_read_file",
                description = "通过 SFTP 读取远程主机上的文本文件或日志片段（最多 64KB，只读）。",
                params = buildJsonObject {
                    put("type", "object")
                    put("properties", buildJsonObject {
                        put("host", buildJsonObject { put("type", "string"); put("description", "主机别名或地址") })
                        put("path", buildJsonObject { put("type", "string"); put("description", "远程文件绝对路径，例如 /etc/nginx/nginx.conf") })
                    })
                    put("required", buildJsonArray { add(JsonPrimitive("path")) })
                }
            ))
            add(def(
                name = "ssh_write_file",
                description = "通过 SFTP 写入远程主机文本文件（强制弹出审批卡片确认，默认自动备份原文件为 .qiyi.bak）。",
                params = buildJsonObject {
                    put("type", "object")
                    put("properties", buildJsonObject {
                        put("host", buildJsonObject { put("type", "string"); put("description", "主机别名或地址") })
                        put("path", buildJsonObject { put("type", "string"); put("description", "远程文件绝对路径") })
                        put("content", buildJsonObject { put("type", "string"); put("description", "要写入的完整文本内容") })
                        put("backup", buildJsonObject { put("type", "boolean"); put("description", "覆写前是否自动备份原文件，默认 true") })
                    })
                    put("required", buildJsonArray { add(JsonPrimitive("path")); add(JsonPrimitive("content")) })
                }
            ))
        }

        private fun def(name: String, description: String, params: JsonObject): JsonObject = buildJsonObject {
            put("type", "function")
            put("function", buildJsonObject {
                put("name", name)
                put("description", description)
                put("parameters", params)
            })
        }
    }
}
