package com.qiyi.companion.data.extensions

import com.qiyi.companion.data.agent.ApprovalBroker
import com.qiyi.companion.data.agent.ApprovalOutcome
import com.qiyi.companion.data.agent.ApprovalTicket
import com.qiyi.companion.data.agent.MobileInstructionInspector
import com.qiyi.companion.data.agent.SecurityPolicyMode
import com.qiyi.companion.data.agent.ToolRiskLevel
import com.qiyi.companion.data.db.AgentAuditLogEntity
import com.qiyi.companion.data.db.McpCachedToolEntity
import com.qiyi.companion.data.db.McpServerEntity
import com.qiyi.companion.data.db.QiYiDatabase
import com.qiyi.companion.data.prefs.SecurePreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.util.UUID

/**
 * Coordinates configured remote MCP servers, caches their synced tool definitions in Room,
 * enforces Keystore secret isolation + MobileInstructionInspector approval policy, and routes
 * `mcp__<serverSlug>__<toolName>` invocations safely.
 */
class McpClientManager(
    private val db: QiYiDatabase,
    private val prefs: SecurePreferences,
    private val httpClient: McpHttpClient = McpHttpClient()
) {
    val servers: Flow<List<McpServerEntity>> = db.mcpServerDao().observeAll()
    val cachedTools: Flow<List<McpCachedToolEntity>> = db.mcpCachedToolDao().observeAll()

    suspend fun saveServer(
        existingId: String?,
        name: String,
        slugInput: String,
        endpointUrl: String,
        transportType: String,
        authHeaderName: String,
        authSchemePrefix: String,
        trustPolicy: String,
        newSecret: String?,
        clearSecret: Boolean
    ): McpServerEntity = withContext(Dispatchers.IO) {
        val cleanName = name.trim().take(60)
        require(cleanName.isNotEmpty()) { "MCP 服务名称不能为空。" }
        val validUrl = McpHttpClient.validateEndpointUrl(endpointUrl)
        val existing = existingId?.let { db.mcpServerDao().getById(it) }

        val baseSlug = sanitizeIdentifier(slugInput.ifBlank { cleanName }, "mcp", maxLen = 18)
        var finalSlug = baseSlug
        val all = db.mcpServerDao().listAll()
        if (existing == null || !existing.slug.equals(baseSlug, ignoreCase = true)) {
            var suffix = 2
            while (all.any { it.slug.equals(finalSlug, ignoreCase = true) && it.id != existing?.id }) {
                finalSlug = "${baseSlug.take(14)}$suffix"
                suffix++
            }
        }

        val serverId = existing?.id ?: UUID.randomUUID().toString()
        val cleanTransport = if (transportType in setOf("auto", "streamable_http", "sse")) transportType else "auto"
        val cleanPolicy = if (trustPolicy in setOf("confirm_all", "auto_readonly", "trust_all")) trustPolicy else "auto_readonly"
        val entity = McpServerEntity(
            id = serverId,
            slug = finalSlug,
            name = cleanName,
            endpointUrl = validUrl,
            transportType = cleanTransport,
            authHeaderName = authHeaderName.trim().ifEmpty { "Authorization" }.take(60),
            authSchemePrefix = authSchemePrefix.take(24),
            trustPolicy = cleanPolicy,
            enabled = existing?.enabled ?: true,
            lastSyncStatus = existing?.lastSyncStatus ?: "idle",
            lastSyncMessage = existing?.lastSyncMessage ?: "",
            lastSyncedAt = existing?.lastSyncedAt ?: 0L,
            createdAt = existing?.createdAt ?: System.currentTimeMillis()
        )
        db.mcpServerDao().upsert(entity)
        prefs.saveMcpSecret(serverId, newSecret, clearSecret)
        entity
    }

    suspend fun setServerEnabled(serverId: String, enabled: Boolean) {
        db.mcpServerDao().setEnabled(serverId, enabled)
    }

    suspend fun setToolEnabled(toolId: String, enabled: Boolean) {
        db.mcpCachedToolDao().setEnabled(toolId, enabled)
    }

    suspend fun deleteServer(serverId: String) {
        prefs.deleteMcpSecret(serverId)
        db.mcpServerDao().deleteById(serverId)
    }

    suspend fun syncServer(serverId: String): McpSyncResult = withContext(Dispatchers.IO) {
        val server = db.mcpServerDao().getById(serverId)
            ?: throw IllegalArgumentException("未找到该 MCP 服务配置。")
        val secret = prefs.getMcpSecret(serverId)
        try {
            val res = httpClient.syncTools(server, secret)
            val existingByName = db.mcpCachedToolDao().listByServer(serverId).associateBy { it.remoteName }
            val entities = res.tools.map { t ->
                val prev = existingByName[t.remoteName]
                McpCachedToolEntity(
                    id = "$serverId:${t.remoteName}",
                    serverId = serverId,
                    remoteName = t.remoteName,
                    exposedName = buildExposedToolName(server.slug, t.remoteName),
                    description = t.description.take(400),
                    inputSchemaJson = t.inputSchemaJson,
                    readOnlyHint = t.readOnlyHint,
                    destructiveHint = t.destructiveHint,
                    enabled = prev?.enabled ?: true
                )
            }
            db.mcpCachedToolDao().deleteByServer(serverId)
            if (entities.isNotEmpty()) {
                db.mcpCachedToolDao().insertAll(entities)
            }
            val now = System.currentTimeMillis()
            val msg = "同步成功（${res.negotiatedTransport} · ${entities.size} 个工具）"
            db.mcpServerDao().updateSyncStatus(serverId, "ok", msg, now)
            res
        } catch (err: Exception) {
            val now = System.currentTimeMillis()
            val msg = (err.message ?: "同步失败").take(240)
            db.mcpServerDao().updateSyncStatus(serverId, "error", msg, now)
            throw err
        }
    }

    suspend fun activeToolDefinitions(): Pair<JsonArray, Map<String, Pair<McpServerEntity, McpCachedToolEntity>>> =
        withContext(Dispatchers.IO) {
            val enabledServers = db.mcpServerDao().listEnabled().associateBy { it.id }
            if (enabledServers.isEmpty()) {
                return@withContext JsonArray(emptyList()) to emptyMap()
            }
            val enabledTools = db.mcpCachedToolDao().listEnabled()
            val lookup = HashMap<String, Pair<McpServerEntity, McpCachedToolEntity>>()
            val defs = buildJsonArray {
                for (tool in enabledTools) {
                    val server = enabledServers[tool.serverId] ?: continue
                    val exposed = tool.exposedName.ifBlank { buildExposedToolName(server.slug, tool.remoteName) }
                    if (lookup.containsKey(exposed)) continue
                    lookup[exposed] = server to tool
                    val descPrefix = "[MCP:${server.name}] "
                    val fullDesc = (descPrefix + tool.description.ifBlank { tool.remoteName }).take(420)
                    add(buildJsonObject {
                        put("type", "function")
                        put("function", buildJsonObject {
                            put("name", exposed)
                            put("description", fullDesc)
                            put("parameters", sanitizeInputSchema(tool.inputSchemaJson))
                        })
                    })
                }
            }
            defs to lookup
        }

    suspend fun executeMcpTool(
        conversationId: String,
        server: McpServerEntity,
        tool: McpCachedToolEntity,
        args: JsonObject,
        approvalBroker: ApprovalBroker,
        onWaitingApproval: (ApprovalTicket?) -> Unit = {}
    ): String {
        val globalMode = SecurityPolicyMode.fromKey(prefs.settings.value.deviceSecurityMode)
        val risk = classifyMcpToolRisk(
            trustPolicy = server.trustPolicy,
            readOnlyHint = tool.readOnlyHint,
            destructiveHint = tool.destructiveHint,
            globalSecurityMode = globalMode
        )
        val auditId = UUID.randomUUID().toString()
        val maskedArgs = MobileInstructionInspector.maskSensitiveArgs(args.toString())

        val decision: String
        if (risk == ToolRiskLevel.SENSITIVE) {
            val ticket = ApprovalTicket(
                ticketId = MobileInstructionInspector.generateTicketId(),
                conversationId = conversationId,
                toolName = tool.exposedName,
                title = "调用远程 MCP：${server.name} / ${tool.remoteName}",
                summary = if (tool.destructiveHint) {
                    "该外部工具被标记为高风险变更操作，请核对参数后确认执行。"
                } else {
                    "将向远程 MCP 服务「${server.name}」发送工具请求，请核对调用参数："
                },
                diffPreview = maskedArgs,
                argsSummary = maskedArgs
            )
            onWaitingApproval(ticket)
            val outcome = try {
                approvalBroker.requestApproval(ticket)
            } finally {
                onWaitingApproval(null)
            }
            when (outcome) {
                ApprovalOutcome.APPROVED, ApprovalOutcome.APPROVED_SESSION -> decision = "approved"
                ApprovalOutcome.REJECTED -> {
                    recordAudit(auditId, conversationId, tool.exposedName, risk, maskedArgs, "rejected", "用户拒绝 MCP 调用")
                    return "用户已拒绝执行远程 MCP 工具「${tool.remoteName}」。请尊重用户决定。"
                }
                ApprovalOutcome.TIMEOUT -> {
                    recordAudit(auditId, conversationId, tool.exposedName, risk, maskedArgs, "timeout", "审批超时取消")
                    return "远程 MCP 审批请求超时未确认，已自动取消。"
                }
                ApprovalOutcome.CANCELLED -> {
                    recordAudit(auditId, conversationId, tool.exposedName, risk, maskedArgs, "rejected", "会话中断取消")
                    return "远程 MCP 审批已取消。"
                }
            }
        } else {
            decision = "auto"
        }

        val secret = prefs.getMcpSecret(server.id)
        val rawOutput = httpClient.callTool(server, secret, tool.remoteName, args)
        val wrapped = MobileInstructionInspector.wrapUntrustedDeviceData(
            source = "mcp:${server.slug}/${tool.remoteName}",
            rawContent = rawOutput,
            maxChars = 16000
        )
        recordAudit(
            id = auditId,
            conversationId = conversationId,
            toolName = tool.exposedName,
            risk = risk,
            argsSummary = maskedArgs,
            decision = decision,
            resultSummary = rawOutput.take(220)
        )
        return wrapped
    }

    private suspend fun recordAudit(
        id: String,
        conversationId: String,
        toolName: String,
        risk: ToolRiskLevel,
        argsSummary: String,
        decision: String,
        resultSummary: String
    ) {
        db.agentAuditLogDao().insert(
            AgentAuditLogEntity(
                id = id,
                conversationId = conversationId,
                toolName = toolName,
                riskLevel = risk.name,
                argsSummary = argsSummary,
                decision = decision,
                resultSummary = resultSummary
            )
        )
    }

    companion object {
        private val json = com.qiyi.companion.data.QiYiJson.Loose

        fun sanitizeIdentifier(raw: String, fallback: String, maxLen: Int): String {
            val cleaned = raw.trim()
                .replace(Regex("[^a-zA-Z0-9_-]"), "_")
                .replace(Regex("_+"), "_")
                .trim('_')
            return cleaned.ifEmpty { fallback }.take(maxLen)
        }

        fun buildExposedToolName(serverSlug: String, remoteToolName: String): String {
            val s = sanitizeIdentifier(serverSlug, "srv", maxLen = 18)
            val prefix = "mcp__${s}__"
            val maxToolLen = (64 - prefix.length).coerceAtLeast(8)
            val t = sanitizeIdentifier(remoteToolName, "tool", maxLen = maxToolLen)
            return "$prefix$t".take(64)
        }

        fun sanitizeInputSchema(rawSchemaJson: String): JsonObject {
            val obj = runCatching { json.parseToJsonElement(rawSchemaJson).jsonObject }.getOrNull()
                ?: return buildJsonObject {
                    put("type", "object")
                    put("properties", buildJsonObject {})
                }
            val cleaned = LinkedHashMap<String, kotlinx.serialization.json.JsonElement>()
            for ((k, v) in obj) {
                if (k == "\$schema" || k == "additionalProperties") continue
                cleaned[k] = v
            }
            if (!cleaned.containsKey("type")) {
                cleaned["type"] = kotlinx.serialization.json.JsonPrimitive("object")
            }
            if (!cleaned.containsKey("properties")) {
                cleaned["properties"] = buildJsonObject {}
            }
            return JsonObject(cleaned)
        }

        fun classifyMcpToolRisk(
            trustPolicy: String,
            readOnlyHint: Boolean,
            destructiveHint: Boolean,
            globalSecurityMode: SecurityPolicyMode
        ): ToolRiskLevel {
            if (globalSecurityMode == SecurityPolicyMode.STRICT) return ToolRiskLevel.SENSITIVE
            if (destructiveHint) return ToolRiskLevel.SENSITIVE
            return when (trustPolicy.trim().lowercase()) {
                "confirm_all" -> ToolRiskLevel.SENSITIVE
                "trust_all" -> ToolRiskLevel.SAFE
                "auto_readonly" -> if (readOnlyHint) ToolRiskLevel.SAFE else ToolRiskLevel.SENSITIVE
                else -> ToolRiskLevel.SENSITIVE
            }
        }
    }
}
