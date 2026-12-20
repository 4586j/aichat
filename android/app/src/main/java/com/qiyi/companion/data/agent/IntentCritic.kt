package com.qiyi.companion.data.agent

import com.qiyi.companion.data.network.ChatPromptMessage
import com.qiyi.companion.data.network.OpenAiClient
import com.qiyi.companion.data.network.StreamChunk
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

data class CriticVerdict(
    val passed: Boolean,
    val issues: String = "",
    val fixHint: String = ""
)

/**
 * Lightweight answer quality & faithfulness verifier (Android counterpart to PC `lib/intent-critic.mjs`).
 * Stage 1 runs instant pure-Kotlin deterministic checks; Stage 2 (when enabled in settings) runs
 * a concise LLM critique to verify alignment against user intent and observed tool outputs.
 */
object IntentCritic {
    private val json = com.qiyi.companion.data.QiYiJson.Loose

    fun deterministicCheck(
        userQuery: String,
        draftAnswer: String,
        toolSteps: List<String>
    ): CriticVerdict {
        val cleanDraft = draftAnswer.trim()
        if (cleanDraft.isEmpty()) {
            return CriticVerdict(
                passed = false,
                issues = "回答正文为空",
                fixHint = "请结合问题「${userQuery.take(80)}」给出清晰完整的中文答复。"
            )
        }
        val mentionsNoCapability = listOf("没有播放音乐", "无法获取当前时间", "不能进行数学计算").any {
            cleanDraft.contains(it)
        }
        if (mentionsNoCapability && toolSteps.any { it.contains("music_control") || it.contains("get_system_time") || it.contains("calculator") }) {
            return CriticVerdict(
                passed = false,
                issues = "正文声称缺少能力，但工具链已经实际调用了对应能力",
                fixHint = "请删去“没有对应能力”的误报说明，直接基于已获取的工具结果自然回答。"
            )
        }
        return CriticVerdict(passed = true)
    }

    fun parseCriticVerdictJson(rawText: String): CriticVerdict {
        val clean = rawText.trim()
        val obj = extractBalancedJsonObjects(clean)
            .mapNotNull { runCatching { json.parseToJsonElement(it) as? JsonObject }.getOrNull() }
            .lastOrNull { it.containsKey("passed") }
            ?: return CriticVerdict(passed = true)
        val passed = obj["passed"]?.jsonPrimitive?.booleanOrNull ?: true
        val issues = obj["issues"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val fixHint = obj["fix_hint"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        return CriticVerdict(passed = passed, issues = issues, fixHint = fixHint)
    }

    private fun extractBalancedJsonObjects(text: String): List<String> {
        val out = mutableListOf<String>()
        var depth = 0
        var start = -1
        var inString = false
        var escaped = false
        for (i in text.indices) {
            val ch = text[i]
            if (inString) {
                if (escaped) {
                    escaped = false
                } else if (ch == '\\') {
                    escaped = true
                } else if (ch == '"') {
                    inString = false
                }
                continue
            }
            when (ch) {
                '"' -> inString = true
                '{' -> {
                    if (depth == 0) start = i
                    depth++
                }
                '}' -> {
                    if (depth > 0) {
                        depth--
                        if (depth == 0 && start >= 0) {
                            out.add(text.substring(start, i + 1))
                            start = -1
                        }
                    }
                }
            }
        }
        return out
    }

    suspend fun evaluateWithModel(
        client: OpenAiClient,
        baseUrl: String,
        apiKey: String,
        model: String,
        userQuery: String,
        draftAnswer: String,
        toolSteps: List<String>
    ): CriticVerdict {
        val preCheck = deterministicCheck(userQuery, draftAnswer, toolSteps)
        if (!preCheck.passed) return preCheck

        val criticPrompt = buildString {
            append("请严格核查「草稿回复」是否准确回应了「用户需求」，且不违背「工具执行摘要」。\n")
            append("【用户需求】\n").append(userQuery.take(600)).append("\n\n")
            if (toolSteps.isNotEmpty()) {
                append("【工具执行摘要】\n").append(toolSteps.joinToString("\n").take(1200)).append("\n\n")
            }
            append("【草稿回复】\n").append(draftAnswer.take(2400)).append("\n\n")
            append("仅输出严格 JSON（不要加解释或代码块）：{\"passed\": true/false, \"issues\": \"简述问题\", \"fix_hint\": \"修正建议\"}")
        }

        val sb = StringBuilder()
        try {
            client.streamChat(
                baseUrl = baseUrl,
                apiKey = apiKey,
                model = model,
                messages = listOf(
                    ChatPromptMessage("system", "你是客观严谨的 AI 回复质量审核官，只输出合法 JSON 对象。"),
                    ChatPromptMessage("user", criticPrompt)
                )
            ).collect { chunk ->
                if (chunk is StreamChunk.ContentDelta) sb.append(chunk.text)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            // Non-cancellation network/model error falls back gracefully
        }
        return parseCriticVerdictJson(sb.toString())
    }
}
