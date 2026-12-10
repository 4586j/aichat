package com.qiyi.companion.data.agent

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.util.concurrent.ConcurrentHashMap

data class UserQuestionTicket(
    val ticketId: String,
    val conversationId: String,
    val question: String,
    val options: List<String> = emptyList(),
    val allowMultiple: Boolean = false,
    val allowCustomInput: Boolean = true,
    val createdAt: Long = System.currentTimeMillis(),
    val expiresAt: Long = System.currentTimeMillis() + 10 * 60_000L
)

data class UserQuestionAnswer(
    val selectedOptions: List<String> = emptyList(),
    val customText: String = "",
    val skipped: Boolean = false,
    val timedOut: Boolean = false,
    val cancelled: Boolean = false
)

/**
 * Coordinates interactive `ask_user` structured clarification cards inside Chat.
 * Enforces single-use atomic completion and conversation-scoped cancellation.
 */
class UserQuestionBroker {
    private val waiters = ConcurrentHashMap<String, CompletableDeferred<UserQuestionAnswer>>()
    private val _pendingTickets = MutableStateFlow<Map<String, UserQuestionTicket>>(emptyMap())
    val pendingTickets: StateFlow<Map<String, UserQuestionTicket>> = _pendingTickets.asStateFlow()

    suspend fun ask(
        ticket: UserQuestionTicket,
        timeoutMs: Long = (ticket.expiresAt - System.currentTimeMillis()).coerceIn(5_000L, 10 * 60_000L)
    ): UserQuestionAnswer {
        val deferred = CompletableDeferred<UserQuestionAnswer>()
        waiters[ticket.ticketId] = deferred
        _pendingTickets.update { it + (ticket.ticketId to ticket) }

        return try {
            withTimeoutOrNull(timeoutMs) { deferred.await() } ?: UserQuestionAnswer(timedOut = true)
        } catch (ce: CancellationException) {
            throw ce
        } finally {
            waiters.remove(ticket.ticketId)
            _pendingTickets.update { it - ticket.ticketId }
        }
    }

    fun answer(ticketId: String, answer: UserQuestionAnswer): Boolean {
        val ticket = _pendingTickets.value[ticketId]
        val deferred = waiters.remove(ticketId) ?: return false
        _pendingTickets.update { it - ticketId }
        if (ticket != null && System.currentTimeMillis() > ticket.expiresAt) {
            deferred.complete(UserQuestionAnswer(timedOut = true))
            return false
        }
        return deferred.complete(answer)
    }

    fun cancelConversation(conversationId: String) {
        val ids = _pendingTickets.value.values
            .filter { it.conversationId == conversationId }
            .map { it.ticketId }
        for (id in ids) {
            val deferred = waiters.remove(id)
            _pendingTickets.update { it - id }
            deferred?.complete(UserQuestionAnswer(cancelled = true))
        }
    }

    suspend fun executeAskTool(
        conversationId: String,
        args: JsonObject,
        onWaitingQuestion: (UserQuestionTicket?) -> Unit = {}
    ): String {
        val question = args["question"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
        require(question.isNotEmpty()) { "问题文本不能为空。" }
        val options = args["options"]?.let { el ->
            runCatching { el.jsonArray.mapNotNull { it.jsonPrimitive.contentOrNull?.trim()?.takeIf { s -> s.isNotEmpty() } } }.getOrDefault(emptyList())
        }.orEmpty().take(6)
        val allowMultiple = args["allow_multiple"]?.jsonPrimitive?.booleanOrNull ?: false
        val allowCustom = if (options.isEmpty()) true else (args["allow_custom_input"]?.jsonPrimitive?.booleanOrNull ?: true)

        val ticket = UserQuestionTicket(
            ticketId = MobileInstructionInspector.generateTicketId(),
            conversationId = conversationId,
            question = question.take(280),
            options = options,
            allowMultiple = allowMultiple,
            allowCustomInput = allowCustom
        )
        onWaitingQuestion(ticket)
        val ans = try {
            ask(ticket)
        } finally {
            onWaitingQuestion(null)
        }
        return when {
            ans.cancelled -> "用户取消了本轮提问，请终止或直接简要说明。"
            ans.timedOut -> "用户超过 10 分钟未选择，请按最稳妥的默认方式继续或简洁询问。"
            ans.skipped -> "用户选择了跳过该问题，由你自主决定稳妥方案继续。"
            else -> buildString {
                append("用户已回复问题「").append(question).append("」：\n")
                if (ans.selectedOptions.isNotEmpty()) {
                    append("- 所选选项：").append(ans.selectedOptions.joinToString("、")).append('\n')
                }
                if (ans.customText.isNotBlank()) {
                    append("- 补充说明：").append(ans.customText.trim()).append('\n')
                }
                if (ans.selectedOptions.isEmpty() && ans.customText.isBlank()) {
                    append("- 用户确认直接继续。")
                }
            }
        }
    }

    companion object {
        const val TOOL_NAME = "ask_user"

        fun toolDefinition(): JsonObject = buildJsonObject {
            put("type", "function")
            put("function", buildJsonObject {
                put("name", TOOL_NAME)
                put("description", "当存在多个可行方案或关键参数不明确时，在聊天气泡内弹出可点选的确认卡片让用户选择，减少用户打字成本。")
                put("parameters", buildJsonObject {
                    put("type", "object")
                    put("properties", buildJsonObject {
                        put("question", buildJsonObject { put("type", "string"); put("description", "要请用户抉择的简短明确问题") })
                        put("options", buildJsonObject {
                            put("type", "array")
                            put("items", buildJsonObject { put("type", "string") })
                            put("description", "2~6 个建议选项")
                        })
                        put("allow_multiple", buildJsonObject { put("type", "boolean"); put("description", "是否允许复选，默认 false") })
                        put("allow_custom_input", buildJsonObject { put("type", "boolean"); put("description", "是否同时提供自定义输入框，默认 true") })
                    })
                    put("required", buildJsonArray { add(JsonPrimitive("question")); add(JsonPrimitive("options")) })
                })
            })
        }
    }
}
