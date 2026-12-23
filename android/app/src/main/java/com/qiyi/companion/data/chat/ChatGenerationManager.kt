package com.qiyi.companion.data.chat

import android.content.Context
import com.qiyi.companion.data.QiYiRepository
import com.qiyi.companion.data.agent.AgentPlanStore
import com.qiyi.companion.data.agent.ApprovalBroker
import com.qiyi.companion.data.agent.ApprovalTicket
import com.qiyi.companion.data.agent.IntentCritic
import com.qiyi.companion.data.agent.UserQuestionAnswer
import com.qiyi.companion.data.agent.UserQuestionBroker
import com.qiyi.companion.data.agent.UserQuestionTicket
import com.qiyi.companion.data.media.StickerCatalog
import com.qiyi.companion.data.network.AgentPlanState
import com.qiyi.companion.data.network.ChatPromptMessage
import com.qiyi.companion.data.network.ModelServiceException
import com.qiyi.companion.data.network.StreamChunk
import com.qiyi.companion.data.usage.UsageAnalytics
import com.qiyi.companion.ui.QuotaCheckpointState
import com.qiyi.companion.ui.StreamingState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

data class MessageRunMetrics(
    val model: String,
    val firstTokenMs: Long,
    val durationMs: Long,
    val promptTokens: Int,
    val cachedPromptTokens: Int,
    val completionTokens: Int,
    val toolCallCount: Int,
    val citationCount: Int
) {
    val tokensPerSec: Double
        get() = if (durationMs > 0L) (completionTokens * 1000.0 / durationMs) else 0.0

    val cacheHitPercent: Int
        get() = if (promptTokens > 0) ((cachedPromptTokens * 100.0 / promptTokens).toInt().coerceIn(0, 100)) else 0
}

internal class ConversationJobRegistry {
    private val activeJobs = ConcurrentHashMap<String, Job>()

    fun isActive(conversationId: String?): Boolean {
        if (conversationId.isNullOrBlank()) return false
        return activeJobs[conversationId]?.isActive == true
    }

    fun tryRegister(conversationId: String, job: Job): Boolean {
        val winner = activeJobs.compute(conversationId) { _, existing ->
            if (existing != null && existing.isActive) existing else job
        }
        return winner === job
    }

    fun release(conversationId: String, job: Job?) {
        if (job != null) {
            activeJobs.remove(conversationId, job)
        } else {
            activeJobs.remove(conversationId)
        }
    }

    fun cancel(conversationId: String) {
        activeJobs[conversationId]?.cancel()
    }
}

/**
 * Application-scoped per-conversation streaming generation coordinator.
 * - Isolates streaming state & Job per conversationId so users can freely switch conversations,
 *   personas, tabs, or background the app while replies continue streaming and persisting to Room.
 * - Enforces per-conversation single-concurrency lock (preventing overlapping replies in the same chat).
 * - Coordinates lightweight foreground keep-alive notification during active generation.
 */
class ChatGenerationManager(
    private val appContext: Context,
    private val repository: QiYiRepository
) {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val jobRegistry = ConversationJobRegistry()
    val approvalBroker = ApprovalBroker()
    val pendingApprovals: StateFlow<Map<String, ApprovalTicket>> = approvalBroker.pendingTickets
    val questionBroker = UserQuestionBroker()
    val pendingQuestions: StateFlow<Map<String, UserQuestionTicket>> = questionBroker.pendingTickets

    private val _streamingByConversation = MutableStateFlow<Map<String, StreamingState>>(emptyMap())
    val streamingByConversation: StateFlow<Map<String, StreamingState>> = _streamingByConversation.asStateFlow()

    private val _messageRunMetrics = MutableStateFlow<Map<Long, MessageRunMetrics>>(emptyMap())
    val messageRunMetrics: StateFlow<Map<Long, MessageRunMetrics>> = _messageRunMetrics.asStateFlow()

    private val _notices = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val notices: SharedFlow<String> = _notices.asSharedFlow()

    private val _quotaCheckpoints = MutableSharedFlow<QuotaCheckpointState>(extraBufferCapacity = 8)
    val quotaCheckpoints: SharedFlow<QuotaCheckpointState> = _quotaCheckpoints.asSharedFlow()

    fun resolveApproval(ticketId: String, approved: Boolean, trustSession: Boolean = false): Boolean {
        return approvalBroker.resolve(ticketId, approved, trustSession)
    }

    fun answerQuestion(ticketId: String, answer: UserQuestionAnswer): Boolean {
        return questionBroker.answer(ticketId, answer)
    }

    fun isGenerating(conversationId: String?): Boolean = jobRegistry.isActive(conversationId)

    fun stopGeneration(conversationId: String?) {
        if (conversationId.isNullOrBlank()) return
        approvalBroker.cancelConversation(conversationId)
        questionBroker.cancelConversation(conversationId)
        jobRegistry.cancel(conversationId)
    }

    fun startResponderQueue(
        convId: String,
        responderIds: List<String>,
        latestQuery: String,
        isGroupChat: Boolean,
        latestImageDataUris: List<String> = emptyList(),
        turnMusicNote: String = "",
        replaceMessageId: Long? = null,
        turnContextNote: String = ""
    ): Boolean {
        if (responderIds.isEmpty()) return false
        if (jobRegistry.isActive(convId)) return false

        val job = appScope.launch(start = CoroutineStart.LAZY) {
            val selfJob = coroutineContext[Job]
            try {
                for ((index, pid) in responderIds.withIndex()) {
                    val persona = repository.getPersona(pid) ?: continue
                    val contentBuilder = StringBuilder()
                    val reasoningBuilder = StringBuilder()
                    val toolSteps = mutableListOf<String>()
                    var latestPlan = AgentPlanState()
                    val startedAt = System.currentTimeMillis()
                    var firstTokenAt = 0L
                    var promptTok = 0
                    var cachedTok = 0
                    var completionTok = 0
                    var reasoningTok = 0
                    var totalTok = 0
                    var usageFromProvider = false
                    val isInPlaceRegen = replaceMessageId != null && index == 0

                    updateStreamState(
                        convId,
                        StreamingState(
                            isStreaming = true,
                            conversationId = convId,
                            speakerName = persona.name,
                            speakerAvatar = persona.avatar.ifBlank { persona.name.take(1) },
                            content = "",
                            reasoning = "",
                            statusHint = if (isInPlaceRegen) "正在整理上下文，生成新版本…" else "正在检索书阁与记忆…"
                        )
                    )
                    syncForegroundNotification(persona.name)

                    if (index == 0) {
                        val autoCompacted = withContext(Dispatchers.Default) {
                            repository.autoCompactIfNeeded(
                                conversationId = convId,
                                persona = persona,
                                onCompactingStart = {
                                    updateStreamContent(
                                        convId,
                                        toolTrace = "自动整理早期上下文中…",
                                        statusHint = "正在整理早期上下文…"
                                    )
                                }
                            )
                        }
                        if (autoCompacted != null) {
                            val modeLabel = if (autoCompacted.usedAi) "AI 交接摘要" else "本地快速摘要"
                            val stepLine = "自动压缩上下文（$modeLabel）：已折叠较早 ${autoCompacted.foldedCount} 条对话，保留近 ${autoCompacted.keptCount} 条原文（约省 ${autoCompacted.savedTokensEstimate} tokens）"
                            toolSteps.add(stepLine)
                            updateStreamContent(convId, toolTrace = toolSteps.joinToString("\n"))
                        }
                    }

                    val promptContext = withContext(Dispatchers.IO) {
                        repository.buildPromptContext(
                            persona = persona,
                            conversationId = convId,
                            latestQuery = latestQuery,
                            isGroupChat = isGroupChat,
                            latestImageDataUris = latestImageDataUris,
                            turnMusicNote = turnMusicNote,
                            excludeMessageId = if (isInPlaceRegen) replaceMessageId else null,
                            turnContextNote = turnContextNote
                        )
                    }
                    val promptMessages = promptContext.messages
                    val isVaultTurn = repository.isVaultPersona(persona.id)
                    val convMode = withContext(Dispatchers.IO) { repository.getConversation(convId)?.mode }
                    val isCompanionTurn = QiYiRepository.isCompanionMode(isVaultTurn, convMode, isGroupChat)
                    updateStreamContent(
                        convId,
                        statusHint = when {
                            isCompanionTurn -> "对方正在输入…"
                            isInPlaceRegen -> "正在生成新版本回答…"
                            else -> "正在等待模型响应…"
                        }
                    )

                    try {
                        val settingsNow = repository.settings.value
                        val useTools = if (isCompanionTurn) settingsNow.companionHelperEnabled else settingsNow.toolsEnabled
                        var lastUiFlushAt = 0L
                        var pendingUiContent = false
                        var pendingUiReasoning = false

                        fun flushStreamUi(force: Boolean) {
                            if (!pendingUiContent && !pendingUiReasoning) return
                            val nowMs = System.currentTimeMillis()
                            if (!force && lastUiFlushAt != 0L && nowMs - lastUiFlushAt < STREAM_UI_THROTTLE_MS) {
                                return
                            }
                            lastUiFlushAt = nowMs
                            val nextContent = if (pendingUiContent) contentBuilder.toString() else null
                            val nextReasoning = if (pendingUiReasoning) reasoningBuilder.toString() else null
                            pendingUiContent = false
                            pendingUiReasoning = false
                            updateStreamContent(convId, content = nextContent, reasoning = nextReasoning)
                        }

                        repository.streamReply(
                            persona = persona,
                            promptMessages = promptMessages,
                            toolsEnabled = useTools,
                            conversationId = convId,
                            approvalBroker = approvalBroker,
                            onWaitingApproval = { ticket ->
                                flushStreamUi(force = true)
                                if (ticket != null) {
                                    syncForegroundNotification("等待确认：${ticket.title}")
                                } else {
                                    syncForegroundNotification(persona.name)
                                }
                            },
                            userQuestionBroker = questionBroker,
                            rawUserInput = promptContext.rawLatestUserText,
                            onWaitingQuestion = { q ->
                                flushStreamUi(force = true)
                                if (q != null) {
                                    syncForegroundNotification("等待选择：${q.question}")
                                } else {
                                    syncForegroundNotification(persona.name)
                                }
                            },
                            onPlanUpdate = { nextPlan ->
                                latestPlan = nextPlan
                                updateStreamPlan(convId, nextPlan)
                            }
                        ).collect { chunk ->
                            when (chunk) {
                                is StreamChunk.ContentDelta -> {
                                    if (firstTokenAt == 0L) {
                                        firstTokenAt = System.currentTimeMillis()
                                        updateStreamContent(
                                            convId,
                                            statusHint = if (isInPlaceRegen) "正在生成新版本…" else "正在生成回答…"
                                        )
                                    }
                                    contentBuilder.append(chunk.text)
                                    pendingUiContent = true
                                    flushStreamUi(force = false)
                                }
                                is StreamChunk.ReasoningDelta -> {
                                    if (firstTokenAt == 0L) {
                                        firstTokenAt = System.currentTimeMillis()
                                        updateStreamContent(convId, statusHint = "正在思考中…")
                                    }
                                    reasoningBuilder.append(chunk.text)
                                    pendingUiReasoning = true
                                    flushStreamUi(force = false)
                                }
                                is StreamChunk.ToolStep -> {
                                    toolSteps.add(chunk.summary)
                                    if (reasoningBuilder.isNotEmpty() && !reasoningBuilder.endsWith("\n")) {
                                        reasoningBuilder.append("\n\n")
                                    }
                                    pendingUiReasoning = false
                                    val nextContent = if (pendingUiContent) {
                                        pendingUiContent = false
                                        contentBuilder.toString()
                                    } else null
                                    lastUiFlushAt = System.currentTimeMillis()
                                    val companionHint = if (isCompanionTurn) {
                                        when {
                                            chunk.summary.contains("ask_agent_helper") -> "正在帮你查一下…"
                                            chunk.summary.contains("music_control") -> "正在帮你找歌…"
                                            else -> "正在帮你处理…"
                                        }
                                    } else null
                                    updateStreamContent(
                                        convId,
                                        content = nextContent,
                                        reasoning = reasoningBuilder.toString(),
                                        toolTrace = toolSteps.joinToString("\n"),
                                        statusHint = companionHint
                                    )
                                }
                                is StreamChunk.PlanUpdate -> {
                                    latestPlan = chunk.plan
                                    updateStreamPlan(convId, chunk.plan)
                                }
                                is StreamChunk.Usage -> {
                                    usageFromProvider = true
                                    promptTok += chunk.promptTokens
                                    cachedTok += chunk.cachedPromptTokens
                                    completionTok += chunk.completionTokens
                                    reasoningTok += chunk.reasoningTokens
                                    totalTok += chunk.totalTokens
                                }
                                StreamChunk.Done -> flushStreamUi(force = true)
                            }
                        }
                        flushStreamUi(force = true)

                        var finalContent = contentBuilder.toString().trim()
                        if (!isCompanionTurn && settingsNow.criticEnabled && !isGroupChat && finalContent.isNotBlank() && (toolSteps.isNotEmpty() || finalContent.length > 260)) {
                            val verdict = repository.runIntentCriticCheck(
                                persona = persona,
                                userQuery = latestQuery,
                                draftAnswer = finalContent,
                                toolSteps = toolSteps
                            )
                            if (!verdict.passed) {
                                reasoningBuilder.append("\n\n[自检] 发现偏差：").append(verdict.issues).append("\n")
                                updateStreamContent(convId, reasoning = reasoningBuilder.toString())
                                val refined = StringBuilder()
                                val refineMsgs = promptMessages + listOf(
                                    ChatPromptMessage("assistant", finalContent),
                                    ChatPromptMessage(
                                        "user",
                                        "质量自检发现以下问题：${verdict.issues}\n请按此修正建议直接重新输出完整、准确的最终中文回答：${verdict.fixHint}"
                                    )
                                )
                                updateStreamContent(convId, content = "")
                                repository.streamPlainFix(persona, refineMsgs).collect { chunk ->
                                    if (chunk is StreamChunk.ContentDelta) {
                                        refined.append(chunk.text)
                                        updateStreamContent(convId, content = refined.toString())
                                    } else if (chunk is StreamChunk.Usage) {
                                        promptTok += chunk.promptTokens
                                        completionTok += chunk.completionTokens
                                        totalTok += chunk.totalTokens
                                    }
                                }
                                val refinedStr = refined.toString().trim()
                                if (refinedStr.isNotEmpty()) {
                                    finalContent = refinedStr
                                } else {
                                    updateStreamContent(convId, content = finalContent)
                                }
                            }
                        }
                        if (isCompanionTurn && finalContent.isNotBlank()) {
                            finalContent = QiYiRepository.cleanCompanionReply(finalContent)
                        }
                        val elapsedMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(1L)
                        val finalReasoning = reasoningBuilder.toString().trim()
                        if (finalContent.isNotEmpty() || finalReasoning.isNotEmpty()) {
                            val matchedSticker = if (isCompanionTurn && repository.settings.value.stickerEnabled) {
                                repository.matchStickerForPersona(persona.id, latestQuery, finalContent)
                            } else {
                                ""
                            }
                            val savedMsgId = if (isInPlaceRegen) {
                                repository.appendAssistantMessageVersion(
                                    targetMessageId = replaceMessageId!!,
                                    content = finalContent.ifEmpty { "（模型未返回正文）" },
                                    reasoning = finalReasoning,
                                    stickerId = matchedSticker,
                                    citationsJson = promptContext.citationsJson,
                                    toolTrace = toolSteps.joinToString("\n")
                                )
                            } else {
                                repository.saveAssistantMessage(
                                    conversationId = convId,
                                    content = finalContent.ifEmpty { "（模型未返回正文）" },
                                    reasoning = finalReasoning,
                                    senderPersonaId = persona.id,
                                    senderName = persona.name,
                                    stickerId = matchedSticker,
                                    citationsJson = promptContext.citationsJson,
                                    toolTrace = toolSteps.joinToString("\n")
                                )
                            }
                            if (latestPlan.steps.isNotEmpty() && !repository.isVaultConversation(convId)) {
                                repository.saveMessagePlan(
                                    savedMsgId,
                                    AgentPlanStore.finalizeCompletedPlan(latestPlan)
                                )
                            }
                            val estPrompt = if (usageFromProvider && promptTok > 0) promptTok
                            else promptMessages.sumOf { UsageAnalytics.estimateTextTokens(it.content) + 4 }.coerceAtLeast(1)
                            val estReasoning = if (usageFromProvider && reasoningTok > 0) reasoningTok
                            else UsageAnalytics.estimateTextTokens(finalReasoning)
                            val estComp = if (usageFromProvider && completionTok > 0) completionTok
                            else (UsageAnalytics.estimateTextTokens(finalContent) + estReasoning).coerceAtLeast(1)
                            val estTotal = if (usageFromProvider && totalTok > 0) totalTok else (estPrompt + estComp)
                            val effectiveModel = repository.effectiveModelFor(persona)
                            repository.recordUsage(
                                conversationId = convId,
                                personaId = persona.id,
                                model = effectiveModel,
                                promptTokens = estPrompt,
                                cachedPromptTokens = cachedTok,
                                completionTokens = estComp,
                                reasoningTokens = estReasoning,
                                totalTokens = estTotal,
                                durationMs = elapsedMs,
                                source = if (usageFromProvider) "provider" else "estimated"
                            )
                            val citeCount = runCatching {
                                com.qiyi.companion.data.knowledge.KnowledgeEngine
                                    .decodeCitations(promptContext.citationsJson)
                                    .count { it.memoryIds.isEmpty() }
                            }.getOrDefault(0)
                            val firstMs = if (firstTokenAt > startedAt) (firstTokenAt - startedAt) else elapsedMs
                            _messageRunMetrics.update { map ->
                                val next = LinkedHashMap<Long, MessageRunMetrics>()
                                val existing = map.entries.toList()
                                val trimFrom = (existing.size - 199).coerceAtLeast(0)
                                for (k in trimFrom until existing.size) {
                                    next[existing[k].key] = existing[k].value
                                }
                                next[savedMsgId] = MessageRunMetrics(
                                    model = effectiveModel,
                                    firstTokenMs = firstMs,
                                    durationMs = elapsedMs,
                                    promptTokens = estPrompt,
                                    cachedPromptTokens = cachedTok,
                                    completionTokens = estComp,
                                    toolCallCount = toolSteps.size,
                                    citationCount = citeCount
                                )
                                next
                            }
                        }
                    } catch (cancel: CancellationException) {
                        val partialContent = contentBuilder.toString().trim()
                        val partialReasoning = reasoningBuilder.toString().trim()
                        if (isInPlaceRegen) {
                            _notices.tryEmit("已停止重新生成，原回答保持不变。")
                        } else if (partialContent.isNotEmpty()) {
                            withContext(NonCancellable) {
                                runCatching {
                                    repository.saveAssistantMessage(
                                        conversationId = convId,
                                        content = "$partialContent\n\n（已手动停止生成）",
                                        reasoning = partialReasoning,
                                        senderPersonaId = persona.id,
                                        senderName = persona.name,
                                        toolTrace = toolSteps.joinToString("\n")
                                    )
                                }
                            }
                            _notices.tryEmit("已停止生成。")
                        } else {
                            _notices.tryEmit("已停止生成。")
                        }
                        throw cancel
                    } catch (err: ModelServiceException) {
                        val partialContent = contentBuilder.toString().trim()
                        if (!isInPlaceRegen && partialContent.isNotEmpty()) {
                            repository.saveAssistantMessage(
                                conversationId = convId,
                                content = "$partialContent\n\n（连接中断，已保留已生成内容）",
                                reasoning = reasoningBuilder.toString().trim(),
                                senderPersonaId = persona.id,
                                senderName = persona.name,
                                toolTrace = toolSteps.joinToString("\n")
                            )
                        }
                        if (err.isQuotaLimit && !isInPlaceRegen) {
                            val waitSeconds = (err.retryAfterSeconds ?: 60L).coerceIn(5L, 600L)
                            _quotaCheckpoints.tryEmit(
                                QuotaCheckpointState(
                                    conversationId = convId,
                                    pendingPersonaIds = responderIds.drop(index),
                                    latestQuery = latestQuery,
                                    isGroupChat = isGroupChat,
                                    remainingSeconds = waitSeconds,
                                    reason = err.message ?: "模型额度受限（HTTP 429）"
                                )
                            )
                            return@launch
                        } else {
                            val suffix = if (isInPlaceRegen) "（原回答已完整保留）" else ""
                            _notices.tryEmit((err.message ?: "生成回复失败，请检查网络或模型配置。") + suffix)
                            return@launch
                        }
                    } catch (err: Exception) {
                        val partialContent = contentBuilder.toString().trim()
                        if (!isInPlaceRegen && partialContent.isNotEmpty()) {
                            repository.saveAssistantMessage(
                                conversationId = convId,
                                content = "$partialContent\n\n（网络异常，已保留已生成内容）",
                                reasoning = reasoningBuilder.toString().trim(),
                                senderPersonaId = persona.id,
                                senderName = persona.name,
                                toolTrace = toolSteps.joinToString("\n")
                            )
                        }
                        val suffix = if (isInPlaceRegen) "（原回答已完整保留）" else ""
                        _notices.tryEmit((err.message ?: "生成回复失败，请检查网络或模型配置。") + suffix)
                        return@launch
                    }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                _notices.tryEmit(error.message ?: "准备回复失败，已保留原消息，可稍后重试。")
            } finally {
                approvalBroker.cancelConversation(convId)
                questionBroker.cancelConversation(convId)
                jobRegistry.release(convId, selfJob)
                _streamingByConversation.update { it - convId }
                syncForegroundNotification("")
            }
        }
        if (!jobRegistry.tryRegister(convId, job)) {
            job.cancel()
            return false
        }
        job.start()
        return true
    }

    private fun updateStreamState(convId: String, state: StreamingState) {
        _streamingByConversation.update { it + (convId to state) }
    }

    private fun updateStreamContent(
        convId: String,
        content: String? = null,
        reasoning: String? = null,
        toolTrace: String? = null,
        statusHint: String? = null
    ) {
        _streamingByConversation.update { map ->
            val prev = map[convId] ?: return@update map
            map + (convId to prev.copy(
                content = content ?: prev.content,
                reasoning = reasoning ?: prev.reasoning,
                toolTrace = toolTrace ?: prev.toolTrace,
                statusHint = statusHint ?: prev.statusHint
            ))
        }
    }

    private fun updateStreamPlan(convId: String, plan: AgentPlanState) {
        _streamingByConversation.update { map ->
            val prev = map[convId] ?: return@update map
            map + (convId to prev.copy(plan = plan))
        }
    }

    private fun syncForegroundNotification(latestSpeaker: String) {
        val activeMap = _streamingByConversation.value
        val count = activeMap.size
        val speaker = latestSpeaker.ifBlank { activeMap.values.firstOrNull()?.speakerName.orEmpty() }
        ChatGenerationService.update(appContext, speaker, count)
    }

    companion object {
        private const val STREAM_UI_THROTTLE_MS = 48L
    }
}
