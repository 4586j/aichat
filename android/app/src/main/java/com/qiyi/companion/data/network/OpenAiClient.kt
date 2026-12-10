package com.qiyi.companion.data.network

import com.qiyi.companion.data.context.ContextCompactionEngine
import com.qiyi.companion.data.tools.DeterministicToolRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.job
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.File
import java.io.IOException
import java.net.URI
import java.util.TreeMap
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

internal suspend fun Call.awaitResponse(): Response = suspendCancellableCoroutine { cont ->
    cont.invokeOnCancellation {
        runCatching { cancel() }
    }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (!cont.isCompleted) {
                cont.resumeWithException(e)
            }
        }

        override fun onResponse(call: Call, response: Response) {
            if (cont.isCancelled) {
                runCatching { response.close() }
                return
            }
            cont.resume(response)
        }
    })
}

data class ChatPromptMessage(
    val role: String,
    val content: String,
    val imageDataUris: List<String> = emptyList()
)

data class AgentPlanStep(
    val index: Int,
    val title: String,
    val status: String = "pending", // "pending" | "in_progress" | "done" | "skipped" | "failed"
    val note: String = ""
)

data class AgentPlanState(
    val goal: String = "",
    val steps: List<AgentPlanStep> = emptyList()
)

sealed interface StreamChunk {
    data class ContentDelta(val text: String) : StreamChunk
    data class ReasoningDelta(val text: String) : StreamChunk
    data class ToolStep(val summary: String) : StreamChunk
    data class PlanUpdate(val plan: AgentPlanState) : StreamChunk
    data class Usage(
        val promptTokens: Int,
        val cachedPromptTokens: Int = 0,
        val completionTokens: Int = 0,
        val reasoningTokens: Int = 0,
        val totalTokens: Int = 0
    ) : StreamChunk
    data object Done : StreamChunk
}

class ModelServiceException(
    message: String,
    val httpStatus: Int? = null,
    val isQuotaLimit: Boolean = false,
    val retryAfterSeconds: Long? = null
) : Exception(message)

@Serializable
private data class StreamOptions(
    val include_usage: Boolean = true
)

@Serializable
private data class ChatCompletionRequest(
    val model: String,
    val messages: List<RequestMessage>,
    val stream: Boolean = false,
    val max_tokens: Int = 8192,
    val stream_options: StreamOptions? = null
)

@Serializable
private data class RequestMessage(
    val role: String,
    val content: JsonElement
)

private class ToolCallAccumulator {
    var id: String = ""
    val name = StringBuilder()
    val arguments = StringBuilder()
}

private data class RoundStreamResult(
    val content: String,
    val toolCalls: List<AccumulatedToolCall>,
    val usage: StreamChunk.Usage?,
    val unsupportedToolsOrOptions: Boolean = false,
    val finishReason: String = ""
)

private data class AccumulatedToolCall(
    val id: String,
    val name: String,
    val arguments: String
)

class OpenAiClient(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()
) {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val streamOptionsUnsupportedHosts = java.util.concurrent.ConcurrentHashMap<String, Boolean>()

    fun normalizeBaseUrl(raw: String): String = normalizeBaseUrl(raw, hasApiKey = false)

    fun normalizeBaseUrl(raw: String, hasApiKey: Boolean): String {
        val trimmed = raw.trim().trimEnd('/')
        if (trimmed.isEmpty()) throw ModelServiceException("请先填写模型服务的 Base URL。")
        val uri = try {
            URI(trimmed)
        } catch (_: Exception) {
            throw ModelServiceException("Base URL 格式无效，请以 http:// 或 https:// 开头。")
        }
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") {
            throw ModelServiceException("Base URL 仅支持 http:// 或 https:// 协议。")
        }
        val host = uri.host
        if (host.isNullOrBlank()) {
            throw ModelServiceException("Base URL 缺少有效的主机名。")
        }
        if (scheme == "http" && hasApiKey && !isPrivateOrLocalHost(host)) {
            throw ModelServiceException("出于密钥安全保护，公网地址禁止使用明文 http:// 传输 API Key，请改用 https://（局域网本地服务不受限）。")
        }
        return trimmed
    }

    suspend fun listModels(baseUrl: String, apiKey: String): List<String> = withContext(Dispatchers.IO) {
        val normalized = normalizeBaseUrl(baseUrl, hasApiKey = apiKey.isNotBlank())
        val reqBuilder = Request.Builder().url("$normalized/models").get()
        if (apiKey.isNotBlank()) reqBuilder.header("Authorization", "Bearer ${apiKey.trim()}")
        val call = httpClient.newCall(reqBuilder.build())
        val cancelHandle = currentCoroutineContext().job.invokeOnCompletion { runCatching { call.cancel() } }
        try {
            call.awaitResponse().use { resp ->
                if (!resp.isSuccessful) {
                    throw ModelServiceException("获取模型列表失败（HTTP ${resp.code}），仍可手动输入模型 ID。", resp.code)
                }
                val body = resp.body?.string().orEmpty()
                val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
                    ?: throw ModelServiceException("模型列表响应格式无效。")
                val rows: JsonArray = root["data"] as? JsonArray
                    ?: root["models"] as? JsonArray
                    ?: return@withContext emptyList()
                rows.mapNotNull { item ->
                    when (item) {
                        is JsonObject -> item["id"]?.jsonPrimitive?.contentOrNull?.trim()
                        else -> item.jsonPrimitive.contentOrNull?.trim()
                    }
                }.filter { it.isNotEmpty() && it.length <= 160 }.distinct().sorted().take(300)
            }
        } catch (err: IOException) {
            if (call.isCanceled()) throw CancellationException("请求已取消", err)
            throw ModelServiceException("获取模型列表失败：${err.message ?: "网络异常"}")
        } finally {
            cancelHandle.dispose()
        }
    }

    suspend fun testConnection(baseUrl: String, apiKey: String, model: String): String = withContext(Dispatchers.IO) {
        val normalized = normalizeBaseUrl(baseUrl, hasApiKey = apiKey.isNotBlank())
        val cleanModel = model.trim()
        if (cleanModel.isEmpty()) throw ModelServiceException("请先填写模型 ID 再测试连接。")
        val payload = json.encodeToString(
            ChatCompletionRequest.serializer(),
            ChatCompletionRequest(
                model = cleanModel,
                messages = listOf(RequestMessage("user", JsonPrimitive("请只回答：连接成功"))),
                stream = false,
                max_tokens = 64
            )
        )
        val reqBuilder = Request.Builder()
            .url("$normalized/chat/completions")
            .post(payload.toRequestBody(jsonMediaType))
        if (apiKey.isNotBlank()) reqBuilder.header("Authorization", "Bearer ${apiKey.trim()}")
        val call = httpClient.newCall(reqBuilder.build())
        val cancelHandle = currentCoroutineContext().job.invokeOnCompletion { runCatching { call.cancel() } }
        try {
            call.awaitResponse().use { resp ->
                if (!resp.isSuccessful) throw mapHttpError(resp.code, resp.header("Retry-After"))
                val body = resp.body?.string().orEmpty()
                val root = json.parseToJsonElement(body).jsonObject
                val content = root["choices"]?.jsonArray?.firstOrNull()?.jsonObject
                    ?.get("message")?.jsonObject?.get("content")?.jsonPrimitive?.contentOrNull
                    ?.trim().orEmpty()
                content.ifEmpty { "连接成功" }
            }
        } catch (err: IOException) {
            if (call.isCanceled()) throw CancellationException("请求已取消", err)
            throw ModelServiceException("连接模型服务中断，请检查网络或配置：${err.message ?: "IO 异常"}")
        } finally {
            cancelHandle.dispose()
        }
    }

    fun streamChat(
        baseUrl: String,
        apiKey: String,
        model: String,
        messages: List<ChatPromptMessage>
    ): Flow<StreamChunk> = callbackFlow {
        val normalized = normalizeBaseUrl(baseUrl, hasApiKey = apiKey.isNotBlank())
        val cleanModel = model.trim()
        if (cleanModel.isEmpty()) {
            close(ModelServiceException("请先在设置或角色配置中填写模型 ID。"))
            return@callbackFlow
        }

        fun buildCall(withStreamOptions: Boolean): Call {
            val payload = json.encodeToString(
                ChatCompletionRequest.serializer(),
                ChatCompletionRequest(
                    model = cleanModel,
                    messages = messages.map { toRequestMessage(it) },
                    stream = true,
                    max_tokens = 8192,
                    stream_options = if (withStreamOptions) StreamOptions(include_usage = true) else null
                )
            )
            val reqBuilder = Request.Builder()
                .url("$normalized/chat/completions")
                .header("Accept", "text/event-stream")
                .post(payload.toRequestBody(jsonMediaType))
            if (apiKey.isNotBlank()) reqBuilder.header("Authorization", "Bearer ${apiKey.trim()}")
            return httpClient.newCall(reqBuilder.build())
        }

        val tryIncludeUsage = streamOptionsUnsupportedHosts[normalized] != true
        val currentCallRef = java.util.concurrent.atomic.AtomicReference(buildCall(tryIncludeUsage))
        val worker = Thread {
            try {
                var resp = currentCallRef.get().execute()
                // Auto-downgrade cleanly if an older gateway rejects stream_options with 400/422
                if (tryIncludeUsage && (resp.code == 400 || resp.code == 422)) {
                    resp.close()
                    streamOptionsUnsupportedHosts[normalized] = true
                    currentCallRef.set(buildCall(false))
                    resp = currentCallRef.get().execute()
                }
                resp.use { activeResp ->
                    if (!activeResp.isSuccessful) {
                        close(mapHttpError(activeResp.code, activeResp.header("Retry-After")))
                        return@use
                    }
                    val contentType = activeResp.header("Content-Type").orEmpty().lowercase()
                    val body = activeResp.body ?: run {
                        close(ModelServiceException("模型服务返回空响应。"))
                        return@use
                    }
                    if (contentType.contains("application/json")) {
                        val root = json.parseToJsonElement(body.string()).jsonObject
                        val usageObj = root["usage"] as? JsonObject
                        if (usageObj != null) {
                            parseUsageChunk(usageObj)?.let { trySend(it) }
                        }
                        val msg = root["choices"]?.jsonArray?.firstOrNull()?.jsonObject?.get("message")?.jsonObject
                        val reasoning = msg?.get("reasoning_content")?.jsonPrimitive?.contentOrNull.orEmpty()
                        val content = msg?.get("content")?.jsonPrimitive?.contentOrNull.orEmpty()
                        if (reasoning.isNotEmpty()) trySend(StreamChunk.ReasoningDelta(reasoning))
                        if (content.isNotEmpty()) trySend(StreamChunk.ContentDelta(content))
                        trySend(StreamChunk.Done)
                        close()
                        return@use
                    }

                    var latestUsage: StreamChunk.Usage? = null
                    body.charStream().buffered().use { reader ->
                        while (!currentCallRef.get().isCanceled()) {
                            val line = reader.readLine() ?: break
                            val trimmed = line.trim()
                            if (!trimmed.startsWith("data:")) continue
                            val data = trimmed.removePrefix("data:").trim()
                            if (data.isEmpty()) continue
                            if (data == "[DONE]") break
                            val parsed = runCatching { json.parseToJsonElement(data).jsonObject }.getOrNull() ?: continue
                            val usageObj = parsed["usage"] as? JsonObject
                            if (usageObj != null) {
                                parseUsageChunk(usageObj)?.let { latestUsage = it }
                            }
                            val delta = parsed["choices"]?.jsonArray?.firstOrNull()?.jsonObject?.get("delta")?.jsonObject ?: continue
                            val reasoning = delta["reasoning_content"]?.jsonPrimitive?.contentOrNull
                                ?: delta["reasoning"]?.jsonPrimitive?.contentOrNull
                            val content = delta["content"]?.jsonPrimitive?.contentOrNull
                            if (!reasoning.isNullOrEmpty()) trySend(StreamChunk.ReasoningDelta(reasoning))
                            if (!content.isNullOrEmpty()) trySend(StreamChunk.ContentDelta(content))
                        }
                    }
                    latestUsage?.let { trySend(it) }
                    trySend(StreamChunk.Done)
                    close()
                }
            } catch (err: IOException) {
                if (currentCallRef.get().isCanceled()) {
                    close()
                } else {
                    close(ModelServiceException("连接模型服务中断，请检查网络或配置：${err.message ?: "IO 异常"}"))
                }
            } catch (err: Exception) {
                close(err)
            }
        }.apply { isDaemon = true }
        worker.start()

        awaitClose {
            currentCallRef.get().cancel()
        }
    }

    /**
     * Multi-turn true-SSE ReAct tool-calling loop with 5-time duplicate call breaker and 5-time failure breaker,
     * preserving Prefix Prompt Cache and propagating coroutine cancellation directly to OkHttp sockets.
     */
    fun streamChatWithTools(
        baseUrl: String,
        apiKey: String,
        model: String,
        messages: List<ChatPromptMessage>,
        toolsEnabled: Boolean,
        knowledgeSearcher: suspend (String) -> String,
        extraToolsDef: JsonArray = JsonArray(emptyList()),
        toolExecutor: (suspend (name: String, args: JsonObject) -> String)? = null,
        maxRounds: Int = 15,
        isParallelSafeTool: (String) -> Boolean = { false }
    ): Flow<StreamChunk> {
        if (!toolsEnabled || maxRounds <= 0) return streamChat(baseUrl, apiKey, model, messages)
        return flow {
            val normalized = normalizeBaseUrl(baseUrl, hasApiKey = apiKey.isNotBlank())
            val cleanModel = model.trim()
            if (cleanModel.isEmpty()) throw ModelServiceException("请先在设置或角色配置中填写模型 ID。")

            val conversation = mutableListOf<JsonObject>()
            messages.forEach { msg ->
                val req = toRequestMessage(msg)
                conversation.add(buildJsonObject {
                    put("role", req.role)
                    put("content", req.content)
                })
            }

            val baseTools = DeterministicToolRegistry.openAiToolDefinitions()
            val toolsDef = if (extraToolsDef.isEmpty()) {
                baseTools
            } else {
                buildJsonArray {
                    baseTools.forEach { add(it) }
                    extraToolsDef.forEach { add(it) }
                }
            }
            var lastFingerprint = ""
            var duplicateStreak = 0
            var failureStreak = 0
            var needFinalConvergenceTurn = false
            var lengthRecoveryAttempts = 0
            val cappedRounds = maxRounds.coerceIn(1, 50)

            for (round in 0 until cappedRounds) {
                if (round >= ContextCompactionEngine.TOOL_MASK_KEEP_RECENT_ROUNDS) {
                    val (masked, maskedCount) = ContextCompactionEngine.maskStaleToolObservations(conversation)
                    if (maskedCount > 0) {
                        conversation.clear()
                        conversation.addAll(masked)
                    }
                }
                val roundResult = executeStreamingToolRound(
                    normalized = normalized,
                    apiKey = apiKey,
                    cleanModel = cleanModel,
                    conversation = conversation,
                    toolsDef = toolsDef,
                    toolChoice = "auto",
                    onReasoning = { emit(StreamChunk.ReasoningDelta(it)) },
                    onContent = { emit(StreamChunk.ContentDelta(it)) }
                )

                if (roundResult.unsupportedToolsOrOptions) {
                    if (round == 0) {
                        streamChat(baseUrl, apiKey, model, messages).collect { emit(it) }
                        return@flow
                    } else {
                        needFinalConvergenceTurn = true
                        break
                    }
                }

                roundResult.usage?.let { emit(it) }

                if (roundResult.toolCalls.isEmpty()) {
                    if (roundResult.content.isBlank() && roundResult.finishReason == "length") {
                        if (lengthRecoveryAttempts < 1 && round + 1 < cappedRounds) {
                            lengthRecoveryAttempts++
                            emit(StreamChunk.ToolStep("自动恢复：单轮思考触及输出长度上限，已自动切换为任务拆解与精简分步模式重试"))
                            conversation.add(buildJsonObject {
                                put("role", "user")
                                put(
                                    "content",
                                    "【系统自动恢复】你上一轮因思考过程过长触及单次输出长度上限（finish_reason=length）被截断，未能输出正文或调用工具。请立即按以下策略重试：\n" +
                                        "1. 思考过程极度精简（控制在 150 字以内，严禁在思考中默写完整 HTML/代码草稿）；\n" +
                                        "2. 若任务较复杂，先调用 plan_create 拆解为 2~4 个清晰步骤，再立即调用第一步所需工具（如先读取原资产或输出精简可运行的核心版本），分步推进而非一次堆砌全部代码。"
                                )
                            })
                            continue
                        }
                        emit(
                            StreamChunk.ContentDelta(
                                "（本轮思考或代码生成已达到模型单次输出长度上限而被截断，自动精简重试后仍超限。建议拆分需求分步完成，或让我先输出核心精简版本。）"
                            )
                        )
                    }
                    emit(StreamChunk.Done)
                    return@flow
                }

                val assistantToolCallsJson = buildJsonArray {
                    roundResult.toolCalls.forEachIndexed { idx, tc ->
                        val callId = tc.id.ifBlank { "call_${round}_$idx" }
                        add(buildJsonObject {
                            put("id", callId)
                            put("type", "function")
                            put("function", buildJsonObject {
                                put("name", tc.name)
                                put("arguments", tc.arguments.ifBlank { "{}" })
                            })
                        })
                    }
                }
                conversation.add(buildJsonObject {
                    put("role", "assistant")
                    put("content", roundResult.content)
                    put("tool_calls", assistantToolCallsJson)
                })

                val parsedCalls = roundResult.toolCalls.mapIndexed { idx, tc ->
                    val callId = tc.id.ifBlank { "call_${round}_$idx" }
                    val fnName = tc.name.trim()
                    val argsRaw = tc.arguments.ifBlank { "{}" }
                    val argsObj = runCatching { json.parseToJsonElement(argsRaw).jsonObject }.getOrElse { JsonObject(emptyMap()) }
                    val fingerprint = "$fnName:${canonicalJsonString(argsObj)}"
                    Triple(callId, fnName, argsObj to fingerprint)
                }

                val canRunParallel = parsedCalls.size > 1 &&
                    parsedCalls.all { (_, fnName, _) -> isParallelSafeTool(fnName) } &&
                    parsedCalls.none { (_, _, pair) -> pair.second == lastFingerprint } &&
                    parsedCalls.map { it.third.second }.distinct().size == parsedCalls.size

                var trippedBreaker = false
                if (canRunParallel) {
                    val concurrentResults = coroutineScope {
                        parsedCalls.map { (callId, fnName, pair) ->
                            val (argsObj, _) = pair
                            async {
                                try {
                                    val out = if (toolExecutor != null) {
                                        toolExecutor(fnName, argsObj)
                                    } else {
                                        DeterministicToolRegistry.execute(fnName, argsObj, knowledgeSearcher)
                                    }
                                    Triple(callId, fnName, Result.success(out))
                                } catch (ce: CancellationException) {
                                    throw ce
                                } catch (err: Exception) {
                                    Triple(callId, fnName, Result.failure<String>(err))
                                }
                            }
                        }.awaitAll()
                    }
                    lastFingerprint = parsedCalls.last().third.second
                    duplicateStreak = 1
                    for ((callId, fnName, res) in concurrentResults) {
                        val toolOutput = res.getOrElse { err ->
                            failureStreak++
                            "工具执行失败：${err.message ?: "未知错误"}"
                        }
                        if (res.isSuccess) failureStreak = 0
                        emit(StreamChunk.ToolStep(formatToolStepForDisplay("并发调用", fnName, toolOutput)))
                        conversation.add(buildJsonObject {
                            put("role", "tool")
                            put("tool_call_id", callId)
                            put("content", toolOutput)
                        })
                    }
                    if (failureStreak >= 5) {
                        emit(StreamChunk.ToolStep("阻断：工具连续失败 5 次，已中止工具链。"))
                        trippedBreaker = true
                    }
                } else {
                    for ((callIndex, callTuple) in parsedCalls.withIndex()) {
                        val (callId, fnName, pair) = callTuple
                        val (argsObj, fingerprint) = pair
                        if (fingerprint == lastFingerprint) {
                            duplicateStreak++
                        } else {
                            lastFingerprint = fingerprint
                            duplicateStreak = 1
                        }
                        if (duplicateStreak >= 5) {
                            emit(StreamChunk.ToolStep("熔断：连续 5 次重复调用 $fnName，已强制收敛输出。"))
                            for (rem in callIndex until parsedCalls.size) {
                                conversation.add(buildJsonObject {
                                    put("role", "tool")
                                    put("tool_call_id", parsedCalls[rem].first)
                                    put("content", "已触发重复调用熔断，跳过执行，请直接输出最终回答。")
                                })
                            }
                            trippedBreaker = true
                            break
                        }

                        val toolOutput = try {
                            val out = if (toolExecutor != null) {
                                toolExecutor(fnName, argsObj)
                            } else {
                                DeterministicToolRegistry.execute(fnName, argsObj, knowledgeSearcher)
                            }
                            failureStreak = 0
                            out
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (err: Exception) {
                            failureStreak++
                            "工具执行失败：${err.message ?: "未知错误"}"
                        }

                        emit(StreamChunk.ToolStep(formatToolStepForDisplay("调用", fnName, toolOutput)))
                        conversation.add(buildJsonObject {
                            put("role", "tool")
                            put("tool_call_id", callId)
                            put("content", toolOutput)
                        })

                        if (failureStreak >= 5) {
                            emit(StreamChunk.ToolStep("阻断：工具连续失败 5 次，已中止工具链。"))
                            for (rem in (callIndex + 1) until parsedCalls.size) {
                                conversation.add(buildJsonObject {
                                    put("role", "tool")
                                    put("tool_call_id", parsedCalls[rem].first)
                                    put("content", "已触发连续失败熔断，跳过执行，请直接说明情况。")
                                })
                            }
                            trippedBreaker = true
                            break
                        }
                    }
                }

                if (trippedBreaker) {
                    conversation.add(buildJsonObject {
                        put("role", "user")
                        put("content", "请直接基于以上已获得的工具结果给出清晰、完整的最终中文回答，不要再调用工具。")
                    })
                    needFinalConvergenceTurn = true
                    break
                }

                if (round == cappedRounds - 1) {
                    conversation.add(buildJsonObject {
                        put("role", "user")
                        put("content", "请直接基于以上已获得的工具结果给出清晰、完整的最终中文回答，不要再调用工具。")
                    })
                    needFinalConvergenceTurn = true
                }
            }

            if (needFinalConvergenceTurn) {
                val (masked, maskedCount) = ContextCompactionEngine.maskStaleToolObservations(conversation)
                if (maskedCount > 0) {
                    conversation.clear()
                    conversation.addAll(masked)
                }
                val finalRound = executeStreamingToolRound(
                    normalized = normalized,
                    apiKey = apiKey,
                    cleanModel = cleanModel,
                    conversation = conversation,
                    toolsDef = toolsDef,
                    toolChoice = "none",
                    onReasoning = { emit(StreamChunk.ReasoningDelta(it)) },
                    onContent = { emit(StreamChunk.ContentDelta(it)) }
                )
                if (finalRound.unsupportedToolsOrOptions) {
                    val fallbackMessages = safeToChatPromptMessages(conversation)
                    streamChat(baseUrl, apiKey, model, fallbackMessages).collect { emit(it) }
                    return@flow
                }
                finalRound.usage?.let { emit(it) }
                emit(StreamChunk.Done)
            }
        }
    }

    private suspend fun executeStreamingToolRound(
        normalized: String,
        apiKey: String,
        cleanModel: String,
        conversation: List<JsonObject>,
        toolsDef: JsonArray,
        toolChoice: String,
        onReasoning: suspend (String) -> Unit,
        onContent: suspend (String) -> Unit
    ): RoundStreamResult {
        fun buildRoundCall(includeUsage: Boolean, maxTokens: Int): Call {
            val bodyJson = buildJsonObject {
                put("model", cleanModel)
                put("messages", JsonArray(conversation))
                put("tools", toolsDef)
                put("tool_choice", toolChoice)
                put("stream", true)
                put("max_tokens", maxTokens)
                if (includeUsage) {
                    put("stream_options", buildJsonObject { put("include_usage", true) })
                }
            }.toString()

            val reqBuilder = Request.Builder()
                .url("$normalized/chat/completions")
                .header("Accept", "text/event-stream")
                .post(bodyJson.toRequestBody(jsonMediaType))
            if (apiKey.isNotBlank()) reqBuilder.header("Authorization", "Bearer ${apiKey.trim()}")
            return httpClient.newCall(reqBuilder.build())
        }

        val tryIncludeUsage = streamOptionsUnsupportedHosts[normalized] != true
        var activeMaxTokens = 16384
        var activeCall = buildRoundCall(tryIncludeUsage, activeMaxTokens)
        var resp = withContext(Dispatchers.IO) {
            val handle = currentCoroutineContext().job.invokeOnCompletion { runCatching { activeCall.cancel() } }
            try {
                activeCall.awaitResponse()
            } catch (err: IOException) {
                if (activeCall.isCanceled()) throw CancellationException("请求已取消", err)
                throw ModelServiceException("连接模型服务中断，请检查网络或配置：${err.message ?: "IO 异常"}")
            } finally {
                handle.dispose()
            }
        }

        if (resp.code == 400 || resp.code == 422) {
            resp.close()
            if (tryIncludeUsage) streamOptionsUnsupportedHosts[normalized] = true
            activeMaxTokens = 8192
            activeCall = buildRoundCall(false, activeMaxTokens)
            resp = withContext(Dispatchers.IO) {
                val handle = currentCoroutineContext().job.invokeOnCompletion { runCatching { activeCall.cancel() } }
                try {
                    activeCall.awaitResponse()
                } catch (err: IOException) {
                    if (activeCall.isCanceled()) throw CancellationException("请求已取消", err)
                    throw ModelServiceException("连接模型服务中断，请检查网络或配置：${err.message ?: "IO 异常"}")
                } finally {
                    handle.dispose()
                }
            }
        }

        val contentBuf = StringBuilder()
        val toolAccumulators = TreeMap<Int, ToolCallAccumulator>()
        var roundUsage: StreamChunk.Usage? = null
        var finishReason = ""
        val reasoningDeltas = mutableListOf<String>()
        val contentDeltas = mutableListOf<String>()

        return resp.use { activeResp ->
            if (activeResp.code == 400 || activeResp.code == 422) {
                return@use RoundStreamResult(
                    content = "",
                    toolCalls = emptyList(),
                    usage = null,
                    unsupportedToolsOrOptions = true
                )
            }
            if (!activeResp.isSuccessful) {
                throw mapHttpError(activeResp.code, activeResp.header("Retry-After"))
            }
            val contentType = activeResp.header("Content-Type").orEmpty().lowercase()
            val body = activeResp.body ?: throw ModelServiceException("模型服务返回空响应。")

            if (contentType.contains("application/json")) {
                val rawBody = withContext(Dispatchers.IO) { body.string() }
                val root = json.parseToJsonElement(rawBody).jsonObject
                val usageObj = root["usage"] as? JsonObject
                if (usageObj != null) {
                    roundUsage = parseUsageChunk(usageObj)
                }
                val choiceObj = root["choices"]?.jsonArray?.firstOrNull()?.jsonObject
                finishReason = choiceObj?.get("finish_reason")?.jsonPrimitive?.contentOrNull.orEmpty()
                val msgObj = choiceObj?.get("message")?.jsonObject
                val reasoning = msgObj?.get("reasoning_content")?.jsonPrimitive?.contentOrNull
                    ?: msgObj?.get("reasoning")?.jsonPrimitive?.contentOrNull.orEmpty()
                val content = msgObj?.get("content")?.jsonPrimitive?.contentOrNull.orEmpty()
                if (reasoning.isNotEmpty()) onReasoning(reasoning)
                val callsArr = msgObj?.get("tool_calls") as? JsonArray
                if (callsArr != null && callsArr.isNotEmpty()) {
                    callsArr.forEachIndexed { idx, el ->
                        val obj = el.jsonObject
                        val acc = ToolCallAccumulator()
                        acc.id = obj["id"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        val fn = obj["function"]?.jsonObject
                        acc.name.append(fn?.get("name")?.jsonPrimitive?.contentOrNull.orEmpty())
                        acc.arguments.append(fn?.get("arguments")?.jsonPrimitive?.contentOrNull.orEmpty())
                        toolAccumulators[idx] = acc
                    }
                } else if (content.isNotEmpty()) {
                    contentBuf.append(content)
                    onContent(content)
                }
            } else {
                // Stream SSE chunks on IO while emitting deltas immediately downstream
                val sseEvents = kotlinx.coroutines.channels.Channel<Pair<Boolean, String>>(
                    capacity = kotlinx.coroutines.channels.Channel.UNLIMITED
                )
                withContext(Dispatchers.IO) {
                    val cancelHandle = currentCoroutineContext().job.invokeOnCompletion { runCatching { activeCall.cancel() } }
                    try {
                        body.charStream().buffered().use { reader ->
                            while (!activeCall.isCanceled()) {
                                val line = reader.readLine() ?: break
                                val trimmed = line.trim()
                                if (!trimmed.startsWith("data:")) continue
                                val data = trimmed.removePrefix("data:").trim()
                                if (data.isEmpty()) continue
                                if (data == "[DONE]") break
                                val parsed = runCatching { json.parseToJsonElement(data).jsonObject }.getOrNull() ?: continue
                                val usageObj = parsed["usage"] as? JsonObject
                                if (usageObj != null) {
                                    parseUsageChunk(usageObj)?.let { roundUsage = it }
                                }
                                val choiceObj = parsed["choices"]?.jsonArray?.firstOrNull()?.jsonObject ?: continue
                                choiceObj["finish_reason"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let {
                                    finishReason = it
                                }
                                val delta = choiceObj["delta"]?.jsonObject ?: continue
                                val reasoning = delta["reasoning_content"]?.jsonPrimitive?.contentOrNull
                                    ?: delta["reasoning"]?.jsonPrimitive?.contentOrNull
                                if (!reasoning.isNullOrEmpty()) {
                                    reasoningDeltas.add(reasoning)
                                    sseEvents.trySend(true to reasoning)
                                }
                                val deltaToolCalls = delta["tool_calls"] as? JsonArray
                                if (deltaToolCalls != null) {
                                    for ((pos, callEl) in deltaToolCalls.withIndex()) {
                                        val callObj = callEl as? JsonObject ?: continue
                                        val index = callObj["index"]?.jsonPrimitive?.intOrNull ?: pos
                                        val acc = toolAccumulators.getOrPut(index) { ToolCallAccumulator() }
                                        val idPart = callObj["id"]?.jsonPrimitive?.contentOrNull
                                        if (!idPart.isNullOrBlank()) acc.id = idPart
                                        val fnObj = callObj["function"] as? JsonObject
                                        val namePart = fnObj?.get("name")?.jsonPrimitive?.contentOrNull
                                        if (!namePart.isNullOrEmpty()) acc.name.append(namePart)
                                        val argsPart = fnObj?.get("arguments")?.jsonPrimitive?.contentOrNull
                                        if (!argsPart.isNullOrEmpty()) acc.arguments.append(argsPart)
                                    }
                                }
                                val content = delta["content"]?.jsonPrimitive?.contentOrNull
                                if (!content.isNullOrEmpty()) {
                                    contentBuf.append(content)
                                    contentDeltas.add(content)
                                    sseEvents.trySend(false to content)
                                }
                            }
                        }
                    } catch (err: IOException) {
                        if (activeCall.isCanceled()) throw CancellationException("请求已取消", err)
                        throw ModelServiceException("连接模型服务中断，请检查网络或配置：${err.message ?: "IO 异常"}")
                    } finally {
                        cancelHandle.dispose()
                        sseEvents.close()
                    }
                }
                for ((isReasoning, text) in sseEvents) {
                    if (isReasoning) {
                        onReasoning(text)
                    } else if (toolAccumulators.isEmpty()) {
                        onContent(text)
                    }
                }
            }

            val accumulatedCalls = toolAccumulators.values
                .filter { it.name.isNotEmpty() }
                .map { AccumulatedToolCall(it.id, it.name.toString(), it.arguments.toString()) }

            RoundStreamResult(
                content = contentBuf.toString(),
                toolCalls = accumulatedCalls,
                usage = roundUsage,
                unsupportedToolsOrOptions = false,
                finishReason = finishReason
            )
        }
    }

    /**
     * Fetches a dense vector embedding via OpenAI-compatible `/embeddings` endpoint (optional hybrid RAG).
     */
    suspend fun fetchEmbedding(
        baseUrl: String,
        apiKey: String,
        embeddingModel: String,
        text: String
    ): List<Double>? = withContext(Dispatchers.IO) {
        val cleanModel = embeddingModel.trim()
        if (cleanModel.isEmpty() || text.isBlank()) return@withContext null
        val normalized = normalizeBaseUrl(baseUrl, hasApiKey = apiKey.isNotBlank())
        val payload = buildJsonObject {
            put("model", cleanModel)
            put("input", text.take(2000))
        }.toString()
        val reqBuilder = Request.Builder()
            .url("$normalized/embeddings")
            .post(payload.toRequestBody(jsonMediaType))
        if (apiKey.isNotBlank()) reqBuilder.header("Authorization", "Bearer ${apiKey.trim()}")
        val call = httpClient.newCall(reqBuilder.build())
        val cancelHandle = currentCoroutineContext().job.invokeOnCompletion { runCatching { call.cancel() } }
        try {
            runCatching {
                call.awaitResponse().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    val root = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
                    root["data"]?.jsonArray?.firstOrNull()?.jsonObject
                        ?.get("embedding")?.jsonArray
                        ?.mapNotNull { it.jsonPrimitive.doubleOrNull }
                }
            }.getOrNull()
        } finally {
            cancelHandle.dispose()
        }
    }

    internal fun parseUsageChunk(usageObj: JsonObject): StreamChunk.Usage? {
        val pTok = (usageObj["prompt_tokens"]?.jsonPrimitive?.intOrNull
            ?: usageObj["input_tokens"]?.jsonPrimitive?.intOrNull ?: 0).coerceAtLeast(0)
        val cTok = (usageObj["completion_tokens"]?.jsonPrimitive?.intOrNull
            ?: usageObj["output_tokens"]?.jsonPrimitive?.intOrNull ?: 0).coerceAtLeast(0)
        val rawTotal = usageObj["total_tokens"]?.jsonPrimitive?.intOrNull ?: (pTok + cTok)
        val tTok = rawTotal.coerceAtLeast(0)
        val promptDetails = usageObj["prompt_tokens_details"] as? JsonObject
        val cached = (promptDetails?.get("cached_tokens")?.jsonPrimitive?.intOrNull
            ?: usageObj["prompt_cache_hit_tokens"]?.jsonPrimitive?.intOrNull
            ?: usageObj["cache_read_input_tokens"]?.jsonPrimitive?.intOrNull
            ?: usageObj["cached_tokens"]?.jsonPrimitive?.intOrNull ?: 0).coerceAtLeast(0)
        val compDetails = usageObj["completion_tokens_details"] as? JsonObject
        val reasoning = (compDetails?.get("reasoning_tokens")?.jsonPrimitive?.intOrNull
            ?: usageObj["reasoning_tokens"]?.jsonPrimitive?.intOrNull ?: 0).coerceAtLeast(0)
        return if (tTok > 0 || pTok > 0 || cTok > 0) {
            StreamChunk.Usage(
                promptTokens = pTok,
                cachedPromptTokens = cached.coerceIn(0, pTok),
                completionTokens = cTok,
                reasoningTokens = reasoning,
                totalTokens = maxOf(tTok, pTok + cTok)
            )
        } else {
            null
        }
    }

    private fun toRequestMessage(msg: ChatPromptMessage): RequestMessage {
        if (msg.imageDataUris.isEmpty()) {
            return RequestMessage(msg.role, JsonPrimitive(msg.content))
        }
        val parts = buildJsonArray {
            if (msg.content.isNotBlank()) {
                add(buildJsonObject {
                    put("type", "text")
                    put("text", msg.content)
                })
            }
            for (uri in msg.imageDataUris) {
                add(buildJsonObject {
                    put("type", "image_url")
                    put("image_url", buildJsonObject {
                        put("url", uri)
                    })
                })
            }
        }
        return RequestMessage(msg.role, parts)
    }

    private fun safeToChatPromptMessages(conversation: List<JsonObject>): List<ChatPromptMessage> {
        val out = mutableListOf<ChatPromptMessage>()
        val pendingToolNotes = mutableListOf<String>()

        fun flushToolNotes() {
            if (pendingToolNotes.isNotEmpty()) {
                val combined = pendingToolNotes.joinToString("\n\n")
                val last = out.lastOrNull()
                if (last != null && last.role == "user") {
                    out[out.lastIndex] = last.copy(content = "${last.content}\n\n$combined")
                } else {
                    out.add(ChatPromptMessage("user", combined))
                }
                pendingToolNotes.clear()
            }
        }

        for (obj in conversation) {
            val role = obj["role"]?.jsonPrimitive?.contentOrNull ?: continue
            val contentEl = obj["content"]
            val (text, images) = extractTextAndImages(contentEl)

            when (role) {
                "tool" -> {
                    if (text.isNotBlank()) {
                        pendingToolNotes.add("[工具执行结果]\n$text")
                    }
                }
                "assistant" -> {
                    flushToolNotes()
                    if (text.isNotBlank()) {
                        out.add(ChatPromptMessage("assistant", text, images))
                    }
                }
                "user" -> {
                    val merged = if (pendingToolNotes.isNotEmpty()) {
                        val prefix = pendingToolNotes.joinToString("\n\n")
                        pendingToolNotes.clear()
                        if (text.isNotBlank()) "$prefix\n\n$text" else prefix
                    } else {
                        text
                    }
                    if (merged.isNotBlank() || images.isNotEmpty()) {
                        val prev = out.lastOrNull()
                        if (prev != null && prev.role == "user" && prev.imageDataUris.isEmpty() && images.isEmpty()) {
                            out[out.lastIndex] = prev.copy(content = "${prev.content}\n\n$merged")
                        } else {
                            out.add(ChatPromptMessage("user", merged, images))
                        }
                    }
                }
                else -> {
                    flushToolNotes()
                    if (text.isNotBlank() || images.isNotEmpty()) {
                        out.add(ChatPromptMessage(role, text, images))
                    }
                }
            }
        }
        flushToolNotes()
        return out
    }

    private fun extractTextAndImages(el: JsonElement?): Pair<String, List<String>> {
        return when (el) {
            null, is JsonNull -> "" to emptyList()
            is JsonPrimitive -> (el.contentOrNull.orEmpty()) to emptyList()
            is JsonArray -> {
                val textParts = mutableListOf<String>()
                val images = mutableListOf<String>()
                for (item in el) {
                    val part = item as? JsonObject ?: continue
                    when (part["type"]?.jsonPrimitive?.contentOrNull) {
                        "text" -> part["text"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let { textParts.add(it) }
                        "image_url" -> part["image_url"]?.jsonObject?.get("url")?.jsonPrimitive?.contentOrNull
                            ?.takeIf { it.isNotBlank() }?.let { images.add(it) }
                    }
                }
                textParts.joinToString("\n") to images
            }
            is JsonObject -> el.toString() to emptyList()
        }
    }

    private fun mapHttpError(code: Int, retryAfterHeader: String?): ModelServiceException {
        val retrySecs = retryAfterHeader?.trim()?.toLongOrNull()
        val hint = when (code) {
            401, 403 -> "请检查 API Key 与权限。"
            402, 429 -> "服务限流或额度不足，请稍后重试或切换模型。"
            404 -> "请检查 Base URL 和模型名称。"
            else -> "请检查服务商状态或模型配置。"
        }
        return ModelServiceException(
            message = "模型服务返回 HTTP $code，$hint",
            httpStatus = code,
            isQuotaLimit = code == 429 || code == 402,
            retryAfterSeconds = retrySecs
        )
    }

    suspend fun fetchAvailableModels(
        baseUrl: String,
        apiKey: String
    ): List<String> = withContext(Dispatchers.IO) {
        val normalized = normalizeBaseUrl(baseUrl, hasApiKey = apiKey.isNotBlank())
        val reqBuilder = Request.Builder()
            .url("$normalized/models")
            .get()
            .header("Accept", "application/json")
        if (apiKey.isNotBlank()) {
            reqBuilder.header("Authorization", "Bearer ${apiKey.trim()}")
        }
        val response = httpClient.newCall(reqBuilder.build()).execute()
        response.use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw ModelServiceException("拉取模型列表失败（HTTP ${resp.code}）：${raw.take(180).ifBlank { "请求失败" }}")
            }
            val obj = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull()
                ?: throw ModelServiceException("模型列表响应格式无法解析。")
            val dataArr = obj["data"] as? JsonArray ?: JsonArray(emptyList())
            dataArr.mapNotNull { item ->
                runCatching { item.jsonObject["id"]?.jsonPrimitive?.contentOrNull?.trim() }.getOrNull()
                    ?.takeIf { it.isNotEmpty() }
            }.distinct().sorted().take(120)
        }
    }

    suspend fun transcribeAudio(
        baseUrl: String,
        apiKey: String,
        model: String,
        audioFile: File,
        language: String = "zh"
    ): String = withContext(Dispatchers.IO) {
        val normalized = normalizeBaseUrl(baseUrl, hasApiKey = apiKey.isNotBlank())
        val cleanModel = model.trim()
        require(cleanModel.isNotEmpty()) { "请先在设置中填写语音转文字模型 ID（如 FunAudioLLM/SenseVoiceSmall 或 whisper-1）。" }
        require(audioFile.exists() && audioFile.length() > 256L) { "录音时长过短，请再试一次。" }

        val multipart = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart(
                "file",
                audioFile.name.ifBlank { "voice.m4a" },
                audioFile.asRequestBody("audio/mp4".toMediaType())
            )
            .addFormDataPart("model", cleanModel)
            .apply {
                if (language.isNotBlank()) addFormDataPart("language", language)
            }
            .build()

        val reqBuilder = Request.Builder()
            .url("$normalized/audio/transcriptions")
            .post(multipart)
            .header("Accept", "application/json")
        if (apiKey.isNotBlank()) {
            reqBuilder.header("Authorization", "Bearer ${apiKey.trim()}")
        }
        val response = httpClient.newCall(reqBuilder.build()).execute()
        response.use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw ModelServiceException("语音转文字失败（HTTP ${resp.code}）：${raw.take(180).ifBlank { "请求失败" }}")
            }
            parseTranscriptionResponse(raw)
        }
    }

    companion object {
        internal fun parseIpv4Octets(host: String): IntArray? {
            val parts = host.split('.')
            if (parts.size != 4) return null
            val out = IntArray(4)
            for (i in 0 until 4) {
                val p = parts[i]
                if (p.isEmpty() || p.length > 3 || !p.all { it.isDigit() }) return null
                val v = p.toIntOrNull() ?: return null
                if (v !in 0..255) return null
                out[i] = v
            }
            return out
        }

        internal fun isPrivateOrLocalHost(rawHost: String): Boolean {
            val host = rawHost.trim().lowercase().trimStart('[').trimEnd(']')
            if (host.isEmpty()) return false
            if (!host.contains('.') && !host.contains(':')) return true
            if (host == "localhost" || host == "::1" || host == "0:0:0:0:0:0:0:1" || host == "::" ||
                host.endsWith(".local") || host.endsWith(".lan") || host.endsWith(".internal")
            ) {
                return true
            }
            val ipv4 = parseIpv4Octets(host)
            if (ipv4 != null) {
                val a = ipv4[0]
                val b = ipv4[1]
                return a == 0 ||
                    a == 10 ||
                    a == 127 ||
                    (a == 169 && b == 254) ||
                    (a == 172 && b in 16..31) ||
                    (a == 192 && b == 168) ||
                    (a == 100 && b in 64..127)
            }
            if (host.contains(':')) {
                val firstGroup = host.substringBefore(':').lowercase()
                if (host.startsWith("::ffff:")) {
                    val mapped = host.removePrefix("::ffff:")
                    if (isPrivateOrLocalHost(mapped)) return true
                }
                val firstVal = firstGroup.toIntOrNull(16)
                if (firstVal != null) {
                    if ((firstVal and 0xFE00) == 0xFC00) return true // fc00::/7 ULA
                    if ((firstVal and 0xFFC0) == 0xFE80) return true // fe80::/10 link-local
                }
            }
            return false
        }

        internal fun canonicalJsonString(element: JsonElement): String = when (element) {
            is JsonObject -> element.entries.sortedBy { it.key }
                .joinToString(prefix = "{", postfix = "}", separator = ",") { (k, v) ->
                    "${JsonPrimitive(k)}:${canonicalJsonString(v)}"
                }
            is JsonArray -> element.joinToString(prefix = "[", postfix = "]", separator = ",") {
                canonicalJsonString(it)
            }
            else -> element.toString()
        }

        private val LLM_DELIVERY_HINT_REGEX = Regex("""请在回复正文末尾[\s\S]*""")
        private val UNTRUSTED_WRAPPER_REGEX = Regex("""</?untrusted_device_data\b[^>]*>""", RegexOption.IGNORE_CASE)

        fun parseTranscriptionResponse(raw: String): String {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return ""
            if (trimmed.startsWith("{")) {
                val parsed = runCatching {
                    Json { ignoreUnknownKeys = true }.parseToJsonElement(trimmed).jsonObject["text"]?.jsonPrimitive?.contentOrNull
                }.getOrNull()
                if (!parsed.isNullOrBlank()) return parsed.trim()
            }
            return trimmed
        }

        fun formatToolStepForDisplay(prefix: String, fnName: String, rawOutput: String): String {
            val cleaned = UNTRUSTED_WRAPPER_REGEX
                .replace(LLM_DELIVERY_HINT_REGEX.replace(rawOutput, ""), "")
                .replace(Regex("""\s+"""), " ")
                .trim()
                .trimEnd('。', '，', '；', ' ')
                .take(140)
            return "$prefix $fnName → ${cleaned.ifEmpty { "已完成" }}"
        }
    }
}
