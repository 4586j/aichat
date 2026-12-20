package com.qiyi.companion.data.workshop

import com.qiyi.companion.data.agent.ApprovalBroker
import com.qiyi.companion.data.agent.ApprovalOutcome
import com.qiyi.companion.data.agent.ApprovalTicket
import com.qiyi.companion.data.agent.MobileInstructionInspector
import com.qiyi.companion.data.agent.SecurityPolicyMode
import com.qiyi.companion.data.agent.ToolRiskLevel
import com.qiyi.companion.data.db.AgentAuditLogEntity
import com.qiyi.companion.data.db.CustomHttpToolEntity
import com.qiyi.companion.data.db.QiYiDatabase
import com.qiyi.companion.data.extensions.McpClientManager
import com.qiyi.companion.data.network.awaitResponse
import com.qiyi.companion.data.prefs.SecurePreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import com.qiyi.companion.data.QiYiJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import com.qiyi.companion.data.network.QiYiHttp
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.URI
import java.net.URLEncoder
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Executes user-defined declarative HTTP / Webhook tools safely (`http__<slug>`),
 * resolving Keystore secrets only against host-allowlisted targets and gating sensitive calls
 * behind ApprovalBroker.
 */
class CustomHttpToolEngine(
    private val db: QiYiDatabase,
    private val prefs: SecurePreferences,
    private val secretVault: SecretVaultManager,
    private val revisionManager: ExtensionRevisionManager,
    private val httpClient: OkHttpClient = QiYiHttp.newBuilder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()
) {
    val tools: Flow<List<CustomHttpToolEntity>> = db.customHttpToolDao().observeAll()

    suspend fun saveTool(
        existingId: String?,
        name: String,
        slugInput: String,
        description: String,
        method: String,
        urlTemplate: String,
        headersJson: String,
        bodyTemplate: String,
        parametersSchemaJson: String,
        responseExtractMode: String,
        responseExtractExpr: String,
        riskMode: String,
        enabled: Boolean = true,
        revisionSummary: String = "保存 HTTP 工具"
    ): CustomHttpToolEntity = withContext(Dispatchers.IO) {
        val cleanName = name.trim().take(60)
        require(cleanName.isNotEmpty()) { "工具名称不能为空。" }
        val cleanUrl = urlTemplate.trim()
        require(cleanUrl.startsWith("https://", true) || cleanUrl.startsWith("http://", true)) {
            "URL 模板必须以 https:// 或 http:// 开头。"
        }
        val baseSlug = McpClientManager.sanitizeIdentifier(slugInput.ifBlank { cleanName }, "http_tool", maxLen = 40)
            .lowercase(Locale.US)
        val existing = existingId?.let { db.customHttpToolDao().getById(it) }
            ?: db.customHttpToolDao().getBySlug(baseSlug)

        if (existing != null) {
            revisionManager.recordRevision(
                assetType = ExtensionRevisionManager.TYPE_HTTP_TOOL,
                assetId = existing.id,
                assetSlug = existing.slug,
                summary = revisionSummary,
                snapshotJson = ExtensionRevisionManager.encodeHttpToolSnapshot(existing)
            )
        }

        val all = db.customHttpToolDao().listAll()
        var finalSlug = baseSlug
        if (existing == null || !existing.slug.equals(baseSlug, ignoreCase = true)) {
            var idx = 2
            while (all.any { it.slug.equals(finalSlug, ignoreCase = true) && it.id != existing?.id }) {
                finalSlug = "${baseSlug.take(34)}_$idx"
                idx++
            }
        }

        val cleanMethod = method.trim().uppercase(Locale.US).takeIf {
            it in setOf("GET", "POST", "PUT", "PATCH", "DELETE", "HEAD")
        } ?: "GET"
        val cleanSchema = McpClientManager.sanitizeInputSchema(parametersSchemaJson).toString()
        val cleanExtractMode = responseExtractMode.trim().lowercase(Locale.US).takeIf {
            it in setOf("raw", "json_path", "regex")
        } ?: "raw"
        val cleanRiskMode = if (riskMode.trim().equals("confirm", ignoreCase = true)) "confirm" else "auto"

        val now = System.currentTimeMillis()
        val entity = CustomHttpToolEntity(
            id = existing?.id ?: UUID.randomUUID().toString(),
            slug = finalSlug,
            name = cleanName,
            description = description.trim().ifEmpty { "自定义 HTTP 工具：$cleanName" }.take(320),
            method = cleanMethod,
            urlTemplate = cleanUrl,
            headersJson = normalizeHeadersJson(headersJson),
            bodyTemplate = bodyTemplate.take(16_000),
            parametersSchemaJson = cleanSchema,
            responseExtractMode = cleanExtractMode,
            responseExtractExpr = responseExtractExpr.trim().take(240),
            riskMode = cleanRiskMode,
            enabled = enabled,
            createdAt = existing?.createdAt ?: now,
            updatedAt = now
        )
        db.customHttpToolDao().upsert(entity)
        entity
    }

    suspend fun setEnabled(id: String, enabled: Boolean) {
        db.customHttpToolDao().setEnabled(id, enabled, System.currentTimeMillis())
    }

    suspend fun deleteTool(id: String) {
        db.customHttpToolDao().deleteById(id)
    }

    suspend fun activeToolDefinitions(): Pair<JsonArray, Map<String, CustomHttpToolEntity>> =
        withContext(Dispatchers.IO) {
            val enabled = db.customHttpToolDao().listEnabled()
            if (enabled.isEmpty()) return@withContext JsonArray(emptyList()) to emptyMap()
            val lookup = HashMap<String, CustomHttpToolEntity>()
            val defs = buildJsonArray {
                for (tool in enabled) {
                    val exposed = buildExposedToolName(tool.slug)
                    if (lookup.containsKey(exposed)) continue
                    lookup[exposed] = tool
                    add(buildJsonObject {
                        put("type", "function")
                        put("function", buildJsonObject {
                            put("name", exposed)
                            put("description", "[自定义HTTP:${tool.method}] ${tool.description}".take(420))
                            put("parameters", McpClientManager.sanitizeInputSchema(tool.parametersSchemaJson))
                        })
                    })
                }
            }
            defs to lookup
        }

    suspend fun executeTool(
        conversationId: String,
        tool: CustomHttpToolEntity,
        args: JsonObject,
        approvalBroker: ApprovalBroker,
        onWaitingApproval: (ApprovalTicket?) -> Unit = {}
    ): String {
        val globalMode = SecurityPolicyMode.fromKey(prefs.settings.value.deviceSecurityMode)
        val risk = classifyHttpToolRisk(tool.method, tool.riskMode, globalMode)
        val auditId = UUID.randomUUID().toString()
        val exposedName = buildExposedToolName(tool.slug)
        val renderedUrlPreview = renderUrlTemplate(tool.urlTemplate, args)
        val maskedArgs = MobileInstructionInspector.maskSensitiveArgs(
            "${tool.method} $renderedUrlPreview | args=${args}"
        )

        val decision: String
        if (risk == ToolRiskLevel.SENSITIVE) {
            val ticket = ApprovalTicket(
                ticketId = MobileInstructionInspector.generateTicketId(),
                conversationId = conversationId,
                toolName = exposedName,
                title = "调用自定义 HTTP 工具：${tool.name}",
                summary = "将向外部端点发起 ${tool.method} 请求（涉及密钥占位符由系统在校验域名白名单后注入），请确认：",
                diffPreview = "${tool.method} $renderedUrlPreview\n\n参数：\n${args}",
                argsSummary = maskedArgs,
                allowSessionTrust = false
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
                    recordAudit(auditId, conversationId, exposedName, risk, maskedArgs, "rejected", "用户拒绝 HTTP 工具调用")
                    return "用户已拒绝执行自定义 HTTP 工具「${tool.name}」。"
                }
                ApprovalOutcome.TIMEOUT -> {
                    recordAudit(auditId, conversationId, exposedName, risk, maskedArgs, "timeout", "审批超时")
                    return "自定义 HTTP 工具「${tool.name}」审批超时未确认，已取消。"
                }
                ApprovalOutcome.CANCELLED -> {
                    recordAudit(auditId, conversationId, exposedName, risk, maskedArgs, "rejected", "会话取消")
                    return "自定义 HTTP 工具审批已取消。"
                }
            }
        } else {
            decision = "auto"
        }

        val rawOutput = performHttpRequest(tool, args)
        val wrapped = MobileInstructionInspector.wrapUntrustedDeviceData(
            source = "http:${tool.slug}",
            rawContent = rawOutput,
            maxChars = 16_000
        )
        recordAudit(
            id = auditId,
            conversationId = conversationId,
            toolName = exposedName,
            risk = risk,
            argsSummary = maskedArgs,
            decision = decision,
            resultSummary = rawOutput.take(220)
        )
        return wrapped
    }

    suspend fun testTool(tool: CustomHttpToolEntity, sampleArgs: JsonObject = JsonObject(emptyMap())): String =
        performHttpRequest(tool, sampleArgs)

    private suspend fun performHttpRequest(tool: CustomHttpToolEntity, args: JsonObject): String =
        withContext(Dispatchers.IO) {
            executePreparedHttp(
                httpClient = httpClient,
                tool = tool,
                args = args,
                resolveSecrets = { targetUrl, templates ->
                    secretVault.resolveTemplatesForTarget(targetUrl, templates)
                }
            )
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
        private val json = QiYiJson.Loose
        private val ARG_PLACEHOLDER_REGEX = Regex("""\{\{\s*arg\.([a-zA-Z0-9_-]+)\s*\}\}""")

        fun buildExposedToolName(slug: String): String {
            val cleaned = McpClientManager.sanitizeIdentifier(slug, "tool", maxLen = 58).lowercase(Locale.US)
            return "http__$cleaned".take(64)
        }

        fun normalizeHeadersJson(raw: String): String {
            val map = parseHeadersMap(raw)
            return buildJsonObject {
                for ((k, v) in map) put(k, v)
            }.toString()
        }

        fun parseHeadersMap(rawJson: String): Map<String, String> {
            if (rawJson.isBlank()) return emptyMap()
            val obj = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return emptyMap()
            return obj.mapNotNull { (k, v) ->
                val cleanK = k.trim()
                val valStr = v.jsonPrimitive.contentOrNull ?: v.toString()
                if (cleanK.isEmpty()) null else cleanK to valStr
            }.toMap()
        }

        fun validateTargetUrl(url: String) {
            val uri = runCatching { URI(url.trim()) }.getOrNull()
                ?: throw IllegalArgumentException("目标 URL 格式无效。")
            val scheme = uri.scheme?.lowercase(Locale.US)
            require(scheme == "https" || scheme == "http") { "仅支持 https:// 或 http:// 协议。" }
            require(!uri.host.isNullOrBlank()) { "目标 URL 缺少主机名。" }
        }

        fun renderUrlTemplate(template: String, args: JsonObject): String =
            ARG_PLACEHOLDER_REGEX.replace(template) { m ->
                val key = m.groupValues[1]
                val rawVal = args[key]?.let { jsonValueAsString(it) }.orEmpty()
                URLEncoder.encode(rawVal, "UTF-8").replace("+", "%20")
            }

        fun renderTextTemplate(template: String, args: JsonObject, jsonEscape: Boolean): String =
            ARG_PLACEHOLDER_REGEX.replace(template) { m ->
                val key = m.groupValues[1]
                val rawVal = args[key]?.let { jsonValueAsString(it) }.orEmpty()
                if (jsonEscape) escapeJsonStringContent(rawVal) else rawVal
            }

        fun extractResponse(
            rawBody: String,
            mode: String,
            expr: String,
            maxChars: Int = 16_000
        ): String {
            val cleanExpr = expr.trim()
            val extracted = when (mode.trim().lowercase(Locale.US)) {
                "json_path" -> {
                    if (cleanExpr.isEmpty()) rawBody
                    else extractJsonPath(rawBody, cleanExpr)
                }
                "regex" -> {
                    if (cleanExpr.isEmpty()) rawBody
                    else runCatching {
                        val m = Regex(cleanExpr).find(rawBody)
                        if (m == null) "（未匹配到符合正则「$cleanExpr」的内容）"
                        else m.groupValues.getOrNull(1)?.takeIf { it.isNotEmpty() } ?: m.value
                    }.getOrElse { "（提取正则表达式无效：${it.message}）" }
                }
                else -> rawBody
            }
            return if (extracted.length > maxChars) {
                extracted.take(maxChars) + "\n...（响应已截断至前 $maxChars 字符）"
            } else {
                extracted
            }
        }

        private fun extractJsonPath(rawJson: String, pathExpr: String): String {
            val root = runCatching { json.parseToJsonElement(rawJson) }.getOrNull()
                ?: return rawJson
            val normalized = pathExpr.trim().removePrefix("$").removePrefix(".")
            if (normalized.isEmpty()) return root.toString()

            var current: JsonElement = root
            val tokens = Regex("""([^.\[\]]+)|\[(\d+)\]""").findAll(normalized)
            for (token in tokens) {
                val field = token.groupValues[1]
                val indexStr = token.groupValues[2]
                current = when {
                    indexStr.isNotEmpty() -> {
                        val idx = indexStr.toIntOrNull() ?: return "（路径索引无效：$pathExpr）"
                        val arr = current as? JsonArray ?: return "（JSON 路径「$pathExpr」处非数组）"
                        arr.getOrNull(idx) ?: return "（JSON 路径「$pathExpr」索引越界）"
                    }
                    field.isNotEmpty() -> {
                        val obj = current as? JsonObject ?: return "（JSON 路径「$pathExpr」处非对象）"
                        obj[field] ?: return "（JSON 中未找到字段：$field）"
                    }
                    else -> current
                }
            }
            return if (current is JsonPrimitive && current.isString) current.content else current.toString()
        }

        fun classifyHttpToolRisk(
            method: String,
            riskMode: String,
            globalSecurityMode: SecurityPolicyMode
        ): ToolRiskLevel {
            if (globalSecurityMode == SecurityPolicyMode.STRICT) return ToolRiskLevel.SENSITIVE
            if (riskMode.trim().equals("confirm", ignoreCase = true)) return ToolRiskLevel.SENSITIVE
            val upper = method.trim().uppercase(Locale.US)
            return if (upper == "GET" || upper == "HEAD") ToolRiskLevel.SAFE else ToolRiskLevel.SENSITIVE
        }

        private fun jsonValueAsString(el: JsonElement): String =
            if (el is JsonPrimitive && el.isString) el.content else el.toString()

        private fun escapeJsonStringContent(s: String): String =
            buildString(s.length) {
                for (ch in s) {
                    when (ch) {
                        '\\' -> append("\\\\")
                        '"' -> append("\\\"")
                        '\n' -> append("\\n")
                        '\r' -> append("\\r")
                        '\t' -> append("\\t")
                        else -> append(ch)
                    }
                }
            }

        private fun looksLikeJson(template: String): Boolean {
            val t = template.trim()
            return t.startsWith("{") || t.startsWith("[")
        }

        suspend fun executePreparedHttp(
            httpClient: OkHttpClient,
            tool: CustomHttpToolEntity,
            args: JsonObject,
            resolveSecrets: suspend (targetUrl: String, templates: List<String>) -> List<String>
        ): String {
            val baseUrl = renderUrlTemplate(tool.urlTemplate, args)
            val headerMap = parseHeadersMap(tool.headersJson).mapValues { (_, v) ->
                renderTextTemplate(v, args, jsonEscape = false)
            }
            val bodyWithArgs = if (tool.method in setOf("GET", "HEAD")) {
                ""
            } else {
                renderTextTemplate(tool.bodyTemplate, args, jsonEscape = looksLikeJson(tool.bodyTemplate))
            }

            val hostCheckUrl = SecretVaultManager.sanitizeUrlForHostCheck(baseUrl)
            val resolvedUrl = resolveSecrets(hostCheckUrl, listOf(baseUrl)).first()
            validateTargetUrl(resolvedUrl)

            val resolvedValues = resolveSecrets(resolvedUrl, headerMap.values.toList() + listOf(bodyWithArgs))
            val resolvedHeaders = headerMap.keys.zip(resolvedValues.dropLast(1)).toMap()
            val resolvedBody = resolvedValues.last()

            val reqBuilder = Request.Builder().url(resolvedUrl)
            for ((k, v) in resolvedHeaders) {
                if (k.isNotBlank()) reqBuilder.header(k, v)
            }
            when (tool.method) {
                "GET" -> reqBuilder.get()
                "HEAD" -> reqBuilder.head()
                "DELETE" -> {
                    val rb = if (resolvedBody.isNotBlank()) {
                        resolvedBody.toRequestBody("application/json; charset=utf-8".toMediaType())
                    } else null
                    reqBuilder.delete(rb)
                }
                else -> {
                    val ct = resolvedHeaders.entries.firstOrNull {
                        it.key.equals("Content-Type", ignoreCase = true)
                    }?.value ?: "application/json; charset=utf-8"
                    reqBuilder.method(tool.method, resolvedBody.toRequestBody(ct.toMediaType()))
                }
            }

            // Never auto-follow redirects so secrets cannot leak to non-allowlisted or cleartext redirect hosts
            val safeClient = if (httpClient.followRedirects || httpClient.followSslRedirects) {
                httpClient.newBuilder().followRedirects(false).followSslRedirects(false).build()
            } else {
                httpClient
            }
            val call = safeClient.newCall(reqBuilder.build())
            val cancelHandle = currentCoroutineContext().job.invokeOnCompletion { runCatching { call.cancel() } }
            return try {
                call.awaitResponse().use { resp ->
                    if (resp.isRedirect) {
                        val loc = resp.header("Location").orEmpty()
                        throw IllegalStateException("安全阻断：HTTP 工具禁止自动重定向（HTTP ${resp.code} -> ${loc.take(120)}），请填写最终目标域名。")
                    }
                    val raw = resp.body?.charStream()?.use { reader ->
                        com.qiyi.companion.data.knowledge.WebClipper.readBoundedBody(reader, 1_000_000)
                    }.orEmpty()
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("HTTP ${resp.code}：${raw.take(400).ifBlank { resp.message }}")
                    }
                    extractResponse(raw, tool.responseExtractMode, tool.responseExtractExpr)
                }
            } catch (err: IOException) {
                if (call.isCanceled()) throw CancellationException("HTTP 工具请求已取消", err)
                throw IllegalStateException("请求失败：${err.message ?: "网络异常"}")
            } finally {
                cancelHandle.dispose()
            }
        }
    }
}
