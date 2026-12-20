package com.qiyi.companion.data.extensions

import com.qiyi.companion.data.db.McpServerEntity
import com.qiyi.companion.data.network.awaitResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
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
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

data class RemoteMcpToolDescriptor(
    val remoteName: String,
    val description: String,
    val inputSchemaJson: String,
    val readOnlyHint: Boolean,
    val destructiveHint: Boolean
)

data class McpSyncResult(
    val negotiatedTransport: String,
    val serverInfoName: String,
    val tools: List<RemoteMcpToolDescriptor>
)

/**
 * Pure OkHttp + kotlinx.serialization Remote MCP (Model Context Protocol) JSON-RPC 2.0 client.
 * Supports:
 * - MCP Streamable HTTP (2025-03-26): POST JSON-RPC with Mcp-Session-Id & JSON or SSE responses
 * - Legacy HTTP+SSE (2024-11-05): GET /sse -> event: endpoint -> POST requests -> correlated SSE replies
 * - `auto` mode: attempts Streamable HTTP and transparently falls back to Legacy SSE on 404/405/406
 */
class McpHttpClient(
    private val httpClient: OkHttpClient = QiYiHttp.newBuilder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(35, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()
) {
    private val json = com.qiyi.companion.data.QiYiJson.NoNulls
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val nextRequestId = AtomicInteger(1)

    suspend fun syncTools(server: McpServerEntity, secret: String): McpSyncResult =
        withContext(Dispatchers.IO) {
            val cleanUrl = validateEndpointUrl(server.endpointUrl)
            withMcpSession(server.copy(endpointUrl = cleanUrl), secret) { session ->
                val initResult = session.request(
                    method = "initialize",
                    params = buildJsonObject {
                        put("protocolVersion", PROTOCOL_STREAMABLE)
                        put("capabilities", buildJsonObject {})
                        put("clientInfo", buildJsonObject {
                            put("name", "QiYi-Android")
                            put("version", "1.0.0")
                        })
                    }
                )
                val serverName = initResult["serverInfo"]?.jsonObject?.get("name")
                    ?.jsonPrimitive?.contentOrNull?.trim().orEmpty().ifEmpty { server.name }

                session.notify("notifications/initialized")

                val allTools = mutableListOf<RemoteMcpToolDescriptor>()
                var cursor: String? = null
                for (page in 0 until 8) {
                    val params = buildJsonObject {
                        if (!cursor.isNullOrBlank()) put("cursor", cursor)
                    }
                    val listRes = session.request("tools/list", params)
                    val arr = listRes["tools"] as? JsonArray ?: break
                    for (el in arr) {
                        if (allTools.size >= MAX_TOOLS_PER_SERVER) break
                        val obj = el as? JsonObject ?: continue
                        val name = obj["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                        if (name.isEmpty()) continue
                        val desc = obj["description"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                        val schemaJson = (obj["inputSchema"] as? JsonObject)?.toString()
                            ?: """{"type":"object","properties":{}}"""
                        val ann = obj["annotations"] as? JsonObject
                        val readOnly = ann?.get("readOnlyHint")?.jsonPrimitive?.booleanOrNull ?: false
                        val destructive = ann?.get("destructiveHint")?.jsonPrimitive?.booleanOrNull ?: false
                        allTools.add(
                            RemoteMcpToolDescriptor(
                                remoteName = name,
                                description = desc,
                                inputSchemaJson = schemaJson,
                                readOnlyHint = readOnly,
                                destructiveHint = destructive
                            )
                        )
                    }
                    cursor = listRes["nextCursor"]?.jsonPrimitive?.contentOrNull?.trim()
                    if (cursor.isNullOrBlank() || allTools.size >= MAX_TOOLS_PER_SERVER) break
                }

                McpSyncResult(
                    negotiatedTransport = session.transportUsed,
                    serverInfoName = serverName,
                    tools = allTools
                )
            }
        }

    suspend fun callTool(
        server: McpServerEntity,
        secret: String,
        remoteToolName: String,
        arguments: JsonObject,
        maxChars: Int = 16_000
    ): String = withContext(Dispatchers.IO) {
        val cleanUrl = validateEndpointUrl(server.endpointUrl)
        withMcpSession(server.copy(endpointUrl = cleanUrl), secret) { session ->
            session.request(
                method = "initialize",
                params = buildJsonObject {
                    put("protocolVersion", PROTOCOL_STREAMABLE)
                    put("capabilities", buildJsonObject {})
                    put("clientInfo", buildJsonObject {
                        put("name", "QiYi-Android")
                        put("version", "1.0.0")
                    })
                }
            )
            session.notify("notifications/initialized")

            val result = session.request(
                method = "tools/call",
                params = buildJsonObject {
                    put("name", remoteToolName)
                    put("arguments", arguments)
                }
            )
            val isError = result["isError"]?.jsonPrimitive?.booleanOrNull ?: false
            val textParts = extractContentTexts(result["content"])
            val merged = textParts.ifEmpty { result.toString() }.trim()
            if (isError) {
                throw IllegalStateException("MCP 工具 [$remoteToolName] 执行失败：${merged.take(400)}")
            }
            if (merged.length > maxChars) {
                merged.take(maxChars) + "\n...（MCP 返回结果已截断至前 $maxChars 字符）"
            } else {
                merged
            }
        }
    }

    private interface McpTransportSession {
        val transportUsed: String
        suspend fun request(method: String, params: JsonObject = JsonObject(emptyMap())): JsonObject
        suspend fun notify(method: String, params: JsonObject? = null)
        fun close()
    }

    private suspend fun <T> withMcpSession(
        server: McpServerEntity,
        secret: String,
        block: suspend (McpTransportSession) -> T
    ): T {
        val mode = server.transportType.trim().lowercase()
        if (mode == "sse") {
            val sseSession = openLegacySseSession(server, secret)
            return try {
                block(sseSession)
            } finally {
                sseSession.close()
            }
        }

        val streamable = StreamableHttpSession(server, secret)
        return try {
            block(streamable)
        } catch (fallback: FallbackToLegacySseException) {
            streamable.close()
            if (mode == "streamable_http") {
                throw IllegalStateException("服务端返回 HTTP ${fallback.statusCode}，不支持 Streamable HTTP。")
            }
            val sseSession = openLegacySseSession(server, secret)
            try {
                block(sseSession)
            } finally {
                sseSession.close()
            }
        } finally {
            streamable.close()
        }
    }

    private class FallbackToLegacySseException(val statusCode: Int) : Exception()

    private inner class StreamableHttpSession(
        private val server: McpServerEntity,
        private val secret: String
    ) : McpTransportSession {
        override val transportUsed: String = "streamable_http"
        @Volatile
        private var sessionId: String? = null
        private var didInitRequest = false

        override suspend fun request(method: String, params: JsonObject): JsonObject {
            val id = nextRequestId.getAndIncrement()
            val payload = buildJsonObject {
                put("jsonrpc", "2.0")
                put("id", id)
                put("method", method)
                put("params", params)
            }.toString()

            val reqBuilder = Request.Builder()
                .url(server.endpointUrl)
                .header("Accept", "application/json, text/event-stream")
                .header("MCP-Protocol-Version", PROTOCOL_STREAMABLE)
                .post(payload.toRequestBody(jsonMediaType))
            applyAuthHeader(reqBuilder, server, secret)
            sessionId?.let { reqBuilder.header("Mcp-Session-Id", it) }

            val call = httpClient.newCall(reqBuilder.build())
            val cancelHandle = currentCoroutineContext().job.invokeOnCompletion { runCatching { call.cancel() } }
            try {
                call.awaitResponse().use { resp ->
                    resp.header("Mcp-Session-Id")?.takeIf { it.isNotBlank() }?.let { sessionId = it }
                    if (!didInitRequest && method == "initialize" && resp.code in listOf(404, 405, 406)) {
                        throw FallbackToLegacySseException(resp.code)
                    }
                    didInitRequest = true
                    if (!resp.isSuccessful) {
                        val errSnippet = runCatching { resp.body?.string().orEmpty().take(220) }.getOrDefault("")
                        throw IllegalStateException("MCP 服务返回 HTTP ${resp.code}${if (errSnippet.isNotBlank()) "：$errSnippet" else ""}")
                    }
                    val contentType = resp.header("Content-Type").orEmpty().lowercase()
                    val body = resp.body ?: throw IllegalStateException("MCP 服务返回空响应。")

                    if (contentType.contains("text/event-stream")) {
                        body.charStream().buffered().use { reader ->
                            while (true) {
                                val line = reader.readLine() ?: break
                                val trimmed = line.trim()
                                if (!trimmed.startsWith("data:")) continue
                                val data = trimmed.removePrefix("data:").trim()
                                if (data.isEmpty() || data == "[DONE]") continue
                                val obj = runCatching { json.parseToJsonElement(data).jsonObject }.getOrNull() ?: continue
                                val msgId = obj["id"]?.jsonPrimitive?.intOrNull
                                if (msgId == id) {
                                    return unwrapJsonRpcResponse(obj)
                                }
                            }
                        }
                        throw IllegalStateException("MCP SSE 响应流未返回匹配的 JSON-RPC 结果（id=$id）。")
                    } else {
                        val rawBody = body.string()
                        val obj = runCatching { json.parseToJsonElement(rawBody).jsonObject }.getOrElse {
                            throw IllegalStateException("MCP 服务响应不是有效 JSON。")
                        }
                        return unwrapJsonRpcResponse(obj)
                    }
                }
            } catch (err: IOException) {
                if (call.isCanceled()) throw CancellationException("MCP 请求已取消", err)
                throw IllegalStateException("连接 MCP 服务失败：${err.message ?: "网络异常"}")
            } finally {
                cancelHandle.dispose()
            }
        }

        override suspend fun notify(method: String, params: JsonObject?) {
            val payload = buildJsonObject {
                put("jsonrpc", "2.0")
                put("method", method)
                if (params != null) put("params", params)
            }.toString()
            val reqBuilder = Request.Builder()
                .url(server.endpointUrl)
                .header("Accept", "application/json, text/event-stream")
                .header("MCP-Protocol-Version", PROTOCOL_STREAMABLE)
                .post(payload.toRequestBody(jsonMediaType))
            applyAuthHeader(reqBuilder, server, secret)
            sessionId?.let { reqBuilder.header("Mcp-Session-Id", it) }

            val call = httpClient.newCall(reqBuilder.build())
            runCatching { call.awaitResponse().close() }
        }

        override fun close() = Unit
    }

    private suspend fun openLegacySseSession(server: McpServerEntity, secret: String): McpTransportSession {
        val sseScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val endpointDeferred = CompletableDeferred<String>()
        val pending = ConcurrentHashMap<Int, CompletableDeferred<JsonObject>>()

        val reqBuilder = Request.Builder()
            .url(server.endpointUrl)
            .header("Accept", "text/event-stream")
            .get()
        applyAuthHeader(reqBuilder, server, secret)
        val sseCall = httpClient.newCall(reqBuilder.build())

        sseScope.launch {
            try {
                sseCall.execute().use { resp ->
                    if (!resp.isSuccessful) {
                        endpointDeferred.completeExceptionally(
                            IllegalStateException("Legacy SSE 连接失败（HTTP ${resp.code}）")
                        )
                        return@use
                    }
                    val reader = resp.body?.charStream()?.buffered() ?: run {
                        endpointDeferred.completeExceptionally(IllegalStateException("SSE 响应体为空"))
                        return@use
                    }
                    var eventName = ""
                    val dataBuf = StringBuilder()

                    fun dispatchEvent() {
                        val payload = dataBuf.toString().trim()
                        dataBuf.setLength(0)
                        if (payload.isEmpty()) return
                        if (eventName == "endpoint" && !endpointDeferred.isCompleted) {
                            val resolved = resolveUrl(server.endpointUrl, payload)
                            if (!isSameOrigin(server.endpointUrl, resolved)) {
                                endpointDeferred.completeExceptionally(
                                    SecurityException("安全阻断：MCP SSE 返回的 endpoint 跨源或发生协议降级（$resolved）。")
                                )
                            } else {
                                endpointDeferred.complete(resolved)
                            }
                        } else {
                            val obj = runCatching { json.parseToJsonElement(payload).jsonObject }.getOrNull() ?: return
                            val msgId = obj["id"]?.jsonPrimitive?.intOrNull ?: return
                            pending.remove(msgId)?.complete(obj)
                        }
                        eventName = ""
                    }

                    reader.use { br ->
                        while (true) {
                            val line = br.readLine() ?: break
                            when {
                                line.isEmpty() -> dispatchEvent()
                                line.startsWith("event:") -> eventName = line.removePrefix("event:").trim()
                                line.startsWith("data:") -> {
                                    if (dataBuf.length < MAX_SSE_EVENT_CHARS) {
                                        if (dataBuf.isNotEmpty()) dataBuf.append('\n')
                                        dataBuf.append(line.removePrefix("data:").trim())
                                    }
                                }
                            }
                        }
                        dispatchEvent()
                    }
                }
            } catch (err: Exception) {
                if (!endpointDeferred.isCompleted) {
                    endpointDeferred.completeExceptionally(
                        IllegalStateException("Legacy SSE 连接中断：${err.message ?: "IO 异常"}")
                    )
                }
                pending.values.forEach { it.completeExceptionally(err) }
            } finally {
                if (!endpointDeferred.isCompleted) {
                    endpointDeferred.completeExceptionally(IllegalStateException("Legacy SSE 连接已关闭，未收到 endpoint 事件。"))
                }
                val closedErr = IllegalStateException("Legacy SSE 连接已提前关闭。")
                pending.values.forEach { if (!it.isCompleted) it.completeExceptionally(closedErr) }
            }
        }

        val postEndpoint = try {
            withTimeoutOrNull(10_000L) { endpointDeferred.await() }
                ?: throw IllegalStateException("连接 MCP SSE 超时，未收到 endpoint 事件。")
        } catch (e: Exception) {
            runCatching { sseCall.cancel() }
            sseScope.cancel()
            throw e
        }

        return object : McpTransportSession {
            override val transportUsed: String = "sse"

            override suspend fun request(method: String, params: JsonObject): JsonObject {
                val id = nextRequestId.getAndIncrement()
                val waiter = CompletableDeferred<JsonObject>()
                pending[id] = waiter
                val payload = buildJsonObject {
                    put("jsonrpc", "2.0")
                    put("id", id)
                    put("method", method)
                    put("params", params)
                }.toString()

                val postReq = Request.Builder()
                    .url(postEndpoint)
                    .post(payload.toRequestBody(jsonMediaType))
                applyAuthHeader(postReq, server, secret)

                val postCall = httpClient.newCall(postReq.build())
                val cancelHandle = currentCoroutineContext().job.invokeOnCompletion {
                    runCatching { postCall.cancel() }
                    pending.remove(id)?.cancel()
                }
                try {
                    postCall.awaitResponse().use { resp ->
                        if (!resp.isSuccessful) {
                            throw IllegalStateException("MCP SSE POST 失败（HTTP ${resp.code}）")
                        }
                        val ct = resp.header("Content-Type").orEmpty().lowercase()
                        if (ct.contains("application/json")) {
                            val direct = runCatching { json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject }.getOrNull()
                            if (direct != null && (direct.containsKey("result") || direct.containsKey("error"))) {
                                pending.remove(id)
                                return unwrapJsonRpcResponse(direct)
                            }
                        }
                    }
                    val rpcObj = withTimeoutOrNull(25_000L) { waiter.await() }
                        ?: throw IllegalStateException("等待 MCP [$method] 响应超时。")
                    return unwrapJsonRpcResponse(rpcObj)
                } finally {
                    pending.remove(id)
                    cancelHandle.dispose()
                }
            }

            override suspend fun notify(method: String, params: JsonObject?) {
                val payload = buildJsonObject {
                    put("jsonrpc", "2.0")
                    put("method", method)
                    if (params != null) put("params", params)
                }.toString()
                val postReq = Request.Builder()
                    .url(postEndpoint)
                    .post(payload.toRequestBody(jsonMediaType))
                applyAuthHeader(postReq, server, secret)
                try {
                    httpClient.newCall(postReq.build()).awaitResponse().close()
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Exception) {
                    // Best-effort notification
                }
            }

            override fun close() {
                runCatching { sseCall.cancel() }
                sseScope.cancel()
            }
        }
    }

    private fun unwrapJsonRpcResponse(obj: JsonObject): JsonObject {
        val err = obj["error"] as? JsonObject
        if (err != null) {
            val code = err["code"]?.jsonPrimitive?.intOrNull
            val msg = err["message"]?.jsonPrimitive?.contentOrNull ?: err.toString()
            throw IllegalStateException("MCP 服务返回错误${if (code != null) " ($code)" else ""}：$msg")
        }
        return (obj["result"] as? JsonObject) ?: JsonObject(emptyMap())
    }

    private fun extractContentTexts(contentEl: JsonElement?): String {
        val arr = contentEl as? JsonArray ?: return ""
        return arr.mapNotNull { item ->
            val obj = item as? JsonObject ?: return@mapNotNull null
            when (obj["type"]?.jsonPrimitive?.contentOrNull) {
                "text" -> obj["text"]?.jsonPrimitive?.contentOrNull
                "resource" -> obj["resource"]?.jsonObject?.get("text")?.jsonPrimitive?.contentOrNull
                else -> obj["text"]?.jsonPrimitive?.contentOrNull
            }
        }.joinToString("\n\n")
    }

    private fun applyAuthHeader(builder: Request.Builder, server: McpServerEntity, secret: String) {
        if (secret.isBlank()) return
        val headerName = server.authHeaderName.trim().ifEmpty { "Authorization" }
        val value = if (server.authSchemePrefix.isNotEmpty()) {
            "${server.authSchemePrefix}$secret"
        } else {
            secret
        }
        builder.header(headerName, value)
    }

    companion object {
        const val PROTOCOL_STREAMABLE = "2025-03-26"
        private const val MAX_TOOLS_PER_SERVER = 80
        private const val MAX_SSE_EVENT_CHARS = 2 * 1024 * 1024

        fun isSameOrigin(baseUrl: String, targetUrl: String): Boolean {
            val base = runCatching { URI(baseUrl.trim()) }.getOrNull() ?: return false
            val target = runCatching { URI(targetUrl.trim()) }.getOrNull() ?: return false
            val bScheme = base.scheme?.lowercase() ?: return false
            val tScheme = target.scheme?.lowercase() ?: return false
            val bHost = base.host?.lowercase() ?: return false
            val tHost = target.host?.lowercase() ?: return false
            if (bScheme != tScheme || bHost != tHost) return false
            fun effectivePort(u: URI, scheme: String): Int =
                if (u.port > 0) u.port else if (scheme == "https") 443 else 80
            return effectivePort(base, bScheme) == effectivePort(target, tScheme)
        }

        fun validateEndpointUrl(raw: String): String {
            val trimmed = raw.trim().trimEnd('/')
            require(trimmed.isNotEmpty()) { "MCP 服务地址不能为空。" }
            val uri = runCatching { URI(trimmed) }.getOrNull()
                ?: throw IllegalArgumentException("MCP 服务地址格式无效。")
            val scheme = uri.scheme?.lowercase()
            require(scheme == "http" || scheme == "https") {
                "MCP 地址仅支持 https:// 或 http:// 协议。"
            }
            require(!uri.host.isNullOrBlank()) { "MCP 地址缺少主机名。" }
            return trimmed
        }

        fun resolveUrl(baseUrl: String, relativeOrFull: String): String {
            val clean = relativeOrFull.trim()
            if (clean.startsWith("http://", true) || clean.startsWith("https://", true)) return clean
            return runCatching { URI(baseUrl).resolve(clean).toString() }.getOrDefault(clean)
        }
    }
}
