package com.qiyi.companion.data.agent

import com.qiyi.companion.data.db.MemoryEntity
import com.qiyi.companion.data.db.MemoryTripleEntity
import com.qiyi.companion.data.db.QiYiDatabase
import com.qiyi.companion.data.knowledge.KnowledgeEngine
import com.qiyi.companion.data.knowledge.MemoryLogicEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * Proactive Agent Memory, Knowledge Archiving & Cross-Conversation History Search tools.
 */
class AgentMemoryAndHistoryTools(
    private val db: QiYiDatabase,
    private val saveKnowledgeDoc: suspend (title: String, rawContent: String, sourceName: String) -> String
) {
    fun handlesTool(name: String): Boolean = name.trim().lowercase(Locale.US) in TOOL_NAMES

    suspend fun execute(
        toolName: String,
        args: JsonObject,
        personaId: String,
        currentConversationId: String,
        conversationMode: String = "agent",
        isVault: Boolean = false,
        isGroup: Boolean = false,
        approvalBroker: ApprovalBroker? = null,
        onWaitingApproval: (ApprovalTicket?) -> Unit = {}
    ): String = withContext(Dispatchers.IO) {
        when (toolName.trim().lowercase(Locale.US)) {
            "memory_search" -> {
                val query = args["query"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
                val category = args["category"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val nowMs = System.currentTimeMillis()
                val candidates = db.memoryDao().listAll()
                    .filter { MemoryLogicEngine.canReadMemory(it, personaId, isVault, conversationMode, isGroup) }
                    .filter { MemoryLogicEngine.isMemoryValidAt(it, nowMs) }
                    .filter { category.isBlank() || it.category.equals(category, ignoreCase = true) }
                val hits = if (query.isEmpty()) {
                    candidates.take(8)
                } else {
                    KnowledgeEngine.recallMemories(query, candidates, topK = 8).map { it.memory }
                }
                val triples = db.memoryTripleDao().listAll().filter { t ->
                    query.isEmpty() ||
                        t.subject.contains(query, ignoreCase = true) ||
                        t.predicate.contains(query, ignoreCase = true) ||
                        t.objectValue.contains(query, ignoreCase = true)
                }.take(10)
                if (hits.isEmpty() && triples.isEmpty()) {
                    return@withContext "长期记忆与图谱中暂未检索到与「$query」相关的条目。"
                }
                buildString {
                    if (hits.isNotEmpty()) {
                        append("### 长期记忆 (${hits.size})\n")
                        for (m in hits) {
                            append("- [id=").append(m.id.take(8)).append("][").append(m.category).append("] ")
                            if (m.isPinned) append("📌")
                            append(m.content).append('\n')
                        }
                    }
                    if (triples.isNotEmpty()) {
                        append("\n### 关系三元组 (${triples.size})\n")
                        for (t in triples) {
                            append("- [id=").append(t.id.take(8)).append("] ")
                            append(t.subject).append(" → ").append(t.predicate).append(" → ").append(t.objectValue).append('\n')
                        }
                    }
                }
            }

            "memory_save" -> {
                val content = args["content"]?.jsonPrimitive?.contentOrNull.orEmpty().trim().take(500)
                require(content.isNotEmpty()) { "记忆内容不能为空。" }
                val category = args["category"]?.jsonPrimitive?.contentOrNull?.trim()?.ifEmpty { "fact" } ?: "fact"
                val importance = (args["importance"]?.jsonPrimitive?.intOrNull ?: 3).coerceIn(1, 5)
                val isPinned = args["is_pinned"]?.jsonPrimitive?.booleanOrNull ?: false
                val globalScopeArg = args["global_scope"]?.jsonPrimitive?.booleanOrNull
                val requestedScope = args["scope"]?.jsonPrimitive?.contentOrNull?.trim()
                    ?: if (globalScopeArg == true) MemoryLogicEngine.SCOPE_SHARED else null
                val resolvedScope = MemoryLogicEngine.resolveWriteScope(
                    isVault = isVault,
                    conversationMode = conversationMode,
                    requestedScope = requestedScope
                )
                val targetPersonaId = if (resolvedScope == MemoryLogicEngine.SCOPE_SHARED) null else personaId.takeIf { it.isNotBlank() }

                val existing = db.memoryDao().listAll()
                val dup = existing.firstOrNull {
                    MemoryLogicEngine.effectiveScope(it) == resolvedScope &&
                        it.personaId == targetPersonaId &&
                        it.content.trim().equals(content, ignoreCase = true)
                }
                val now = System.currentTimeMillis()
                val entity = MemoryEntity(
                    id = dup?.id ?: UUID.randomUUID().toString(),
                    personaId = targetPersonaId,
                    category = category,
                    content = content,
                    importance = maxOf(importance, dup?.importance ?: 1),
                    isPinned = isPinned || (dup?.isPinned == true),
                    createdAt = dup?.createdAt ?: now,
                    updatedAt = now,
                    scope = resolvedScope
                )
                db.memoryDao().upsert(entity)
                if (dup != null) "已更新合并已有长期记忆：${entity.content}" else "已记入长期记忆：[${entity.category}] ${entity.content}"
            }

            "memory_delete" -> {
                val target = args["id_or_keyword"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
                require(target.isNotEmpty()) { "请提供要删除的记忆 ID 前缀或精确全文。" }
                val all = db.memoryDao().listAll()
                val exactById = if (target.length >= 6) {
                    all.filter { it.id.equals(target, ignoreCase = true) || it.id.startsWith(target, ignoreCase = true) }
                } else {
                    emptyList()
                }
                val exactByText = all.filter { it.content.trim().equals(target, ignoreCase = true) }
                val directHits = if (exactById.isNotEmpty()) exactById else exactByText
                when {
                    directHits.size == 1 -> {
                        val victim = directHits.first()
                        val broker = approvalBroker
                            ?: return@withContext "删除长期记忆需要用户明确确认，当前环境未接入审批通道，已取消删除：[id=${victim.id.take(8)}] ${victim.content}"
                        val ticket = ApprovalTicket(
                            ticketId = UUID.randomUUID().toString(),
                            conversationId = currentConversationId,
                            toolName = "memory_delete",
                            title = "确认删除长期记忆",
                            summary = "作用域：${MemoryLogicEngine.effectiveScope(victim)} · ID：${victim.id.take(8)}",
                            diffPreview = "- [${victim.category}] ${victim.content}",
                            argsSummary = target.take(120),
                            allowSessionTrust = false
                        )
                        onWaitingApproval(ticket)
                        val outcome = try {
                            broker.requestApproval(ticket)
                        } finally {
                            onWaitingApproval(null)
                        }
                        if (outcome == ApprovalOutcome.APPROVED || outcome == ApprovalOutcome.APPROVED_SESSION) {
                            db.memoryDao().deleteById(victim.id)
                            "已遗忘并删除记忆：[id=${victim.id.take(8)}] ${victim.content}"
                        } else {
                            "用户未批准删除记忆（${outcome.name}），数据未变更。"
                        }
                    }
                    directHits.size > 1 -> "匹配到 ${directHits.size} 条记忆，请指定更精确的 id 前缀避免误删：\n" +
                        directHits.take(5).joinToString("\n") { "- id=${it.id.take(8)}: ${it.content}" }
                    else -> {
                        val fuzzy = all.filter { it.content.contains(target, ignoreCase = true) }
                        if (fuzzy.isEmpty()) {
                            "未找到匹配「$target」的记忆条目。"
                        } else {
                            "为防止关键词误删，未直接删除。以下为包含「$target」的候选记忆，请核对后传入对应 8 位 id 前缀再次调用 memory_delete：\n" +
                                fuzzy.take(6).joinToString("\n") { "- id=${it.id.take(8)}: ${it.content}" }
                        }
                    }
                }
            }

            "memory_triple_save" -> {
                val s = args["subject"]?.jsonPrimitive?.contentOrNull.orEmpty().trim().take(60)
                val p = args["predicate"]?.jsonPrimitive?.contentOrNull.orEmpty().trim().take(40)
                val o = args["object_value"]?.jsonPrimitive?.contentOrNull.orEmpty().trim().take(80)
                require(s.isNotEmpty() && p.isNotEmpty() && o.isNotEmpty()) { "subject、predicate、object_value 均不能为空。" }
                val existing = db.memoryTripleDao().listAll().firstOrNull {
                    it.subject.equals(s, true) && it.predicate.equals(p, true) && it.objectValue.equals(o, true)
                }
                if (existing != null) {
                    "该关系三元组已存在：[id=${existing.id.take(8)}] $s → $p → $o"
                } else {
                    val created = MemoryTripleEntity(UUID.randomUUID().toString(), s, p, o)
                    db.memoryTripleDao().upsert(created)
                    "已记录知识图谱三元组：[id=${created.id.take(8)}] $s → $p → $o"
                }
            }

            "memory_triple_delete" -> {
                val idPrefix = args["id_prefix"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
                val s = args["subject"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
                val p = args["predicate"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
                val o = args["object_value"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
                require(idPrefix.length >= 6 || (s.isNotEmpty() && p.isNotEmpty() && o.isNotEmpty())) {
                    "请提供至少 6 位三元组 id_prefix，或同时提供完整的 subject、predicate、object_value。"
                }
                val all = db.memoryTripleDao().listAll()
                val matched = if (idPrefix.length >= 6) {
                    all.filter { it.id.equals(idPrefix, true) || it.id.startsWith(idPrefix, true) }
                } else {
                    all.filter {
                        it.subject.equals(s, true) && it.predicate.equals(p, true) && it.objectValue.equals(o, true)
                    }
                }
                when {
                    matched.isEmpty() -> "未找到匹配的关系三元组。"
                    matched.size > 1 -> "匹配到 ${matched.size} 条三元组，请提供更精确的 id_prefix：\n" +
                        matched.take(5).joinToString("\n") { "- id=${it.id.take(8)}: ${it.subject} → ${it.predicate} → ${it.objectValue}" }
                    else -> {
                        val victim = matched.first()
                        val broker = approvalBroker
                            ?: return@withContext "删除关系三元组需要用户明确确认，当前环境未接入审批通道，已取消删除：[id=${victim.id.take(8)}] ${victim.subject} → ${victim.predicate} → ${victim.objectValue}"
                        val ticket = ApprovalTicket(
                            ticketId = UUID.randomUUID().toString(),
                            conversationId = currentConversationId,
                            toolName = "memory_triple_delete",
                            title = "确认删除关系三元组",
                            summary = "ID：${victim.id.take(8)}",
                            diffPreview = "- ${victim.subject} → ${victim.predicate} → ${victim.objectValue}",
                            argsSummary = idPrefix.ifBlank { "${victim.subject} ${victim.predicate} ${victim.objectValue}" }.take(120),
                            allowSessionTrust = false
                        )
                        onWaitingApproval(ticket)
                        val outcome = try {
                            broker.requestApproval(ticket)
                        } finally {
                            onWaitingApproval(null)
                        }
                        if (outcome == ApprovalOutcome.APPROVED || outcome == ApprovalOutcome.APPROVED_SESSION) {
                            db.memoryTripleDao().deleteById(victim.id)
                            "已删除关系三元组：${victim.subject} → ${victim.predicate} → ${victim.objectValue}"
                        } else {
                            "用户未批准删除关系三元组（${outcome.name}），数据未变更。"
                        }
                    }
                }
            }

            "knowledge_list" -> {
                val docs = db.knowledgeDao().listDocuments()
                if (docs.isEmpty()) {
                    "当前本地「书阁」知识库暂无文档。"
                } else {
                    val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
                    val lines = docs.take(50).mapIndexed { idx, d ->
                        val src = if (d.sourceName.isNotBlank()) " · 来源:${d.sourceName}" else ""
                        "${idx + 1}. 《${d.title}》(${d.chunkCount}片 / ${d.charCount}字$src · 更新于 ${fmt.format(Date(d.createdAt))})"
                    }
                    "本地「书阁」知识库共 ${docs.size} 篇文档：\n" + lines.joinToString("\n")
                }
            }

            "knowledge_save" -> {
                val title = args["title"]?.jsonPrimitive?.contentOrNull.orEmpty().trim().take(120)
                val content = args["content"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
                val source = args["source_name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().ifEmpty { "AI整理归档" }
                require(title.isNotEmpty() && content.isNotEmpty()) { "标题与正文内容不能为空。" }
                saveKnowledgeDoc(title, content, source)
            }

            "conversation_search" -> {
                val query = args["query"]?.jsonPrimitive?.contentOrNull.orEmpty().trim()
                val limit = (args["limit"]?.jsonPrimitive?.intOrNull ?: 6).coerceIn(1, 15)
                require(query.isNotEmpty()) { "搜索关键词不能为空。" }
                searchAcrossConversations(query, currentConversationId, limit)
            }

            else -> "不支持的记忆工具：$toolName"
        }
    }

    private suspend fun searchAcrossConversations(
        query: String,
        currentConversationId: String,
        limit: Int
    ): String {
        val convMap = db.conversationDao().listAll().associateBy { it.id }
        val allMsgs = db.messageDao().listAll()
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
        val terms = query.lowercase(Locale.US).split(Regex("""[\s,，。；;]+""")).filter { it.length >= 2 }.ifEmpty { listOf(query.lowercase(Locale.US)) }

        val scored = allMsgs
            .asReversed()
            .filter { it.conversationId != currentConversationId && it.content.isNotBlank() }
            .mapNotNull { msg ->
                val lower = msg.content.lowercase(Locale.US)
                var score = 0
                if (lower.contains(query.lowercase(Locale.US))) score += 5
                for (t in terms) {
                    if (lower.contains(t)) score += 2
                }
                if (score == 0) return@mapNotNull null
                val convTitle = convMap[msg.conversationId]?.title?.ifBlank { "未命名对话" } ?: "历史对话"
                val roleLabel = if (msg.role == "user") "用户" else (msg.senderName?.ifBlank { null } ?: "助手")
                val snippet = extractSnippet(msg.content, terms.firstOrNull() ?: query)
                Triple(score, msg.createdAt, "[对话:《$convTitle》 · ${fmt.format(Date(msg.createdAt))} · $roleLabel]\n$snippet")
            }
            .sortedWith(compareByDescending<Triple<Int, Long, String>> { it.first }.thenByDescending { it.second })
            .take(limit)

        if (scored.isEmpty()) {
            return "在历史对话记录中未找到与「$query」相关的内容。"
        }
        return MobileInstructionInspector.wrapUntrustedDeviceData(
            source = "conversation_search",
            rawContent = scored.mapIndexed { idx, (_, _, text) -> "${idx + 1}. $text" }.joinToString("\n\n"),
            maxChars = 12_000
        )
    }

    private fun extractSnippet(content: String, needle: String): String {
        val clean = content.replace(Regex("""<user_attachment\b[^>]*>[\s\S]*?</user_attachment>""", RegexOption.IGNORE_CASE), "[附件]").trim()
        val idx = clean.indexOf(needle, ignoreCase = true)
        if (idx < 0) return clean.take(260)
        val start = (idx - 80).coerceAtLeast(0)
        val end = (idx + 200).coerceAtMost(clean.length)
        return (if (start > 0) "…" else "") + clean.substring(start, end) + (if (end < clean.length) "…" else "")
    }

    companion object {
        private val TOOL_NAMES = setOf(
            "memory_search",
            "memory_save",
            "memory_delete",
            "memory_triple_save",
            "memory_triple_delete",
            "knowledge_list",
            "knowledge_save",
            "conversation_search"
        )

        fun toolDefinitions(): JsonArray = buildJsonArray {
            add(def("memory_search", "主动检索长期记忆库和关系三元组（只读）。", buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {
                    put("query", buildJsonObject { put("type", "string"); put("description", "检索关键词，留空返回重要度最高的记忆") })
                    put("category", buildJsonObject { put("type", "string"); put("description", "可选分类筛选：preference / fact / habit / plan") })
                })
            }))
            add(def("memory_save", "主动把用户长期偏好、重要约定或核心事实写入本地长期记忆库（自动去重）。", buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {
                    put("content", buildJsonObject { put("type", "string"); put("description", "简明扼要的一条长期记忆") })
                    put("category", buildJsonObject { put("type", "string"); put("description", "preference(偏好)/fact(事实)/habit(习惯)/plan(计划)") })
                    put("importance", buildJsonObject { put("type", "integer"); put("description", "重要程度 1~5，默认 3") })
                    put("is_pinned", buildJsonObject { put("type", "boolean"); put("description", "是否置顶永久记忆，默认 false") })
                    put("global_scope", buildJsonObject { put("type", "boolean"); put("description", "true 对全角色生效，false 仅当前角色") })
                })
                put("required", buildJsonArray { add(JsonPrimitive("content")) })
            }))
            add(def("memory_delete", "按精确 id 前缀（至少 6 位，由 memory_search 获取）或完整记忆原文删除过时记忆；传模糊关键词时仅返回候选列表不直接删除。", buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {
                    put("id_or_keyword", buildJsonObject { put("type", "string"); put("description", "从 memory_search 获得的 8 位 id 前缀，或完整记忆全文") })
                })
                put("required", buildJsonArray { add(JsonPrimitive("id_or_keyword")) })
            }))
            add(def("memory_triple_save", "写入结构化知识图谱三元组（主体 -> 关系 -> 客体）。", buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {
                    put("subject", buildJsonObject { put("type", "string") })
                    put("predicate", buildJsonObject { put("type", "string") })
                    put("object_value", buildJsonObject { put("type", "string") })
                })
                put("required", buildJsonArray { add(JsonPrimitive("subject")); add(JsonPrimitive("predicate")); add(JsonPrimitive("object_value")) })
            }))
            add(def("memory_triple_delete", "删除过时或错误的知识图谱三元组（按 memory_search 返回的 8 位 id_prefix，或精确 subject + predicate + object_value）。", buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {
                    put("id_prefix", buildJsonObject { put("type", "string"); put("description", "至少 6 位的三元组 id 前缀") })
                    put("subject", buildJsonObject { put("type", "string") })
                    put("predicate", buildJsonObject { put("type", "string") })
                    put("object_value", buildJsonObject { put("type", "string") })
                })
            }))
            add(def("knowledge_list", "列出本地「书阁」知识库中已收录的全部文档标题、切片数与来源（只读）。", buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {})
            }))
            add(def("knowledge_save", "将长篇总结、研究报告或重要笔记永久归档写入本地「书阁」知识库（支持后续向量+关键词检索）。", buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {
                    put("title", buildJsonObject { put("type", "string"); put("description", "文档标题") })
                    put("content", buildJsonObject { put("type", "string"); put("description", "完整 Markdown 正文内容") })
                    put("source_name", buildJsonObject { put("type", "string"); put("description", "来源标注，可选") })
                })
                put("required", buildJsonArray { add(JsonPrimitive("title")); add(JsonPrimitive("content")) })
            }))
            add(def("conversation_search", "跨历史会话全文搜索过去聊过的内容与片段（不含本轮，只读）。", buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject {
                    put("query", buildJsonObject { put("type", "string"); put("description", "搜索关键词或短语") })
                    put("limit", buildJsonObject { put("type", "integer"); put("description", "返回条数 1~15，默认 6") })
                })
                put("required", buildJsonArray { add(JsonPrimitive("query")) })
            }))
        }

        private fun def(name: String, desc: String, params: JsonObject): JsonObject = buildJsonObject {
            put("type", "function")
            put("function", buildJsonObject {
                put("name", name)
                put("description", desc)
                put("parameters", params)
            })
        }
    }
}
