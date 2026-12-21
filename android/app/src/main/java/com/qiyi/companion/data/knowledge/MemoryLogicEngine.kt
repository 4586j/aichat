package com.qiyi.companion.data.knowledge

import com.qiyi.companion.data.db.MemoryEntity
import com.qiyi.companion.data.db.MemoryTripleEntity
import java.text.Normalizer

/**
 * Pure, deterministic Formal Memory Logic Engine for Android (1:1 parity with PC lib/memory-logic.mjs):
 * 1. Security Partial-Order Lattice (Shared ⊑ Persona(p), Shared ⊑ Agent; Vault Disjoint; No Write-Down)
 * 2. Validity Interval Logic (Point-in-Interval filtering & temporary situational duration inference)
 * 3. Belief Revision & Deterministic Contradiction Detection (Functional & Antonym Predicates)
 * 4. Bounded 2-Hop Horn Rule Forward Chaining + Truth Maintenance System (TMS)
 * 5. Maximal Marginal Relevance (MMR) Coverage Pruning
 */
object MemoryLogicEngine {
    const val SCOPE_SHARED = "shared"
    const val SCOPE_PERSONA = "persona"
    const val SCOPE_AGENT = "agent"

    private const val DAY_MS = 86_400_000L

    data class MemoryClaim(val subject: String, val predicate: String, val obj: String)

    data class DerivedInference(
        val id: String,
        val subject: String,
        val predicate: String,
        val obj: String,
        val hop: Int,
        val proof: List<String>,
        val explanation: String
    )

    data class ParsedRemember(
        val scope: String,
        val content: String,
        val blockedVaultShared: Boolean = false
    )

    // ========================================================================
    // 1. Security Partial-Order Lattice
    // ========================================================================

    fun normalizeScope(raw: String?, personaId: String? = null, fallback: String = SCOPE_PERSONA): String {
        val clean = raw?.trim()?.lowercase().orEmpty()
        return when (clean) {
            "shared", "global" -> SCOPE_SHARED
            "agent", "work" -> SCOPE_AGENT
            "persona", "private" -> if (personaId.isNullOrBlank() && raw == null) SCOPE_SHARED else SCOPE_PERSONA
            else -> if (personaId.isNullOrBlank()) SCOPE_SHARED else fallback
        }
    }

    fun effectiveScope(memory: MemoryEntity): String {
        val raw = memory.scope.trim().lowercase()
        if (raw == SCOPE_SHARED || raw == SCOPE_AGENT) return raw
        return if (memory.personaId.isNullOrBlank()) SCOPE_SHARED else SCOPE_PERSONA
    }

    /**
     * Read Closure Theorem: Read(ctx) = { m | scope(m) ⊑ ctx }
     * - Vault is strictly disjoint: Read(Vault) = {persona} (only within vault store)
     * - Single-chat Agent: Read(Agent) = {agent, shared} (NEVER persona)
     * - Companion / Group: Read(Persona) = {persona, shared} (NEVER agent)
     */
    fun allowedReadScopes(isVault: Boolean, conversationMode: String, isGroup: Boolean = false): Set<String> = when {
        isVault -> setOf(SCOPE_PERSONA)
        !isGroup && conversationMode == "agent" -> setOf(SCOPE_AGENT, SCOPE_SHARED)
        else -> setOf(SCOPE_PERSONA, SCOPE_SHARED)
    }

    fun canReadMemory(
        memory: MemoryEntity,
        targetPersonaId: String,
        isVault: Boolean,
        conversationMode: String,
        isGroup: Boolean = false
    ): Boolean {
        val scope = effectiveScope(memory)
        val allowed = allowedReadScopes(isVault, conversationMode, isGroup)
        if (scope !in allowed) return false
        return when (scope) {
            SCOPE_SHARED -> !isVault
            SCOPE_AGENT -> !isVault
            else -> memory.personaId == targetPersonaId
        }
    }

    /**
     * No Write-Down Invariant: Vault ALWAYS writes to 'persona'.
     */
    fun resolveWriteScope(isVault: Boolean, conversationMode: String, requestedScope: String? = null): String {
        if (isVault) return SCOPE_PERSONA
        val req = requestedScope?.trim()?.lowercase().orEmpty()
        if (req in setOf(SCOPE_SHARED, SCOPE_AGENT, SCOPE_PERSONA)) return req
        return if (conversationMode == "agent") SCOPE_AGENT else SCOPE_PERSONA
    }

    fun parseRememberScopePrefix(rawArg: String, isVault: Boolean, conversationMode: String): ParsedRemember {
        val clean = rawArg.trim()
        val sharedRe = Regex("""^(?:共享|全局|shared|global)\s*[:：]\s*([\s\S]+)$""", RegexOption.IGNORE_CASE)
        sharedRe.matchEntire(clean)?.let { m ->
            return ParsedRemember(
                scope = if (isVault) SCOPE_PERSONA else SCOPE_SHARED,
                content = m.groupValues[1].trim(),
                blockedVaultShared = isVault
            )
        }
        val agentRe = Regex("""^(?:agent|工作|工作台)\s*[:：]\s*([\s\S]+)$""", RegexOption.IGNORE_CASE)
        agentRe.matchEntire(clean)?.let { m ->
            return ParsedRemember(
                scope = if (isVault) SCOPE_PERSONA else SCOPE_AGENT,
                content = m.groupValues[1].trim(),
                blockedVaultShared = isVault
            )
        }
        return ParsedRemember(
            scope = resolveWriteScope(isVault, conversationMode),
            content = clean,
            blockedVaultShared = false
        )
    }

    // ========================================================================
    // 2. Validity Interval Logic
    // ========================================================================

    fun isMemoryValidAt(memory: MemoryEntity, nowMs: Long = System.currentTimeMillis()): Boolean {
        if (!memory.supersededBy.isNullOrBlank()) return false
        val from = memory.validFrom
        if (from != null && nowMs < from) return false
        val until = memory.validUntil
        if (until != null && nowMs > until) return false
        return true
    }

    fun inferValidityInterval(content: String, nowMs: Long = System.currentTimeMillis()): Pair<Long?, Long?> {
        val text = content.trim()
        if (text.isEmpty()) return null to null
        if (Regex("今天|今晚|今日").containsMatchIn(text) && !Regex("每天|一向|总是|习惯").containsMatchIn(text)) {
            return nowMs to (nowMs + 2L * DAY_MS)
        }
        if (Regex("这周|本周|这几天|近几天").containsMatchIn(text)) {
            return nowMs to (nowMs + 7L * DAY_MS)
        }
        if (Regex("最近(?:感冒|发烧|生病|出差|咳嗽|上火|减肥|在忙)").containsMatchIn(text)) {
            return nowMs to (nowMs + 10L * DAY_MS)
        }
        if (Regex("这个月|本月|近期").containsMatchIn(text)) {
            return nowMs to (nowMs + 30L * DAY_MS)
        }
        return null to null
    }

    // ========================================================================
    // 3. Belief Revision & Deterministic Contradiction Detection
    // ========================================================================

    private val functionalPredicates = setOf(
        "居住城市", "住在", "所在城市", "当前城市",
        "职业", "工作", "职位", "就职于",
        "奶茶甜度", "甜度偏好", "常用系统", "操作系统", "默认终端",
        "作息", "睡觉时间"
    )

    private val antonymMap: Map<String, Set<String>> = buildMap {
        val pairs = listOf(
            "喜欢" to "忌口", "喜欢" to "讨厌", "喜欢" to "不吃", "喜欢" to "过敏",
            "爱吃" to "忌口", "爱吃" to "不吃", "爱吃" to "讨厌", "爱吃" to "过敏",
            "偏好" to "避开"
        )
        val tmp = mutableMapOf<String, MutableSet<String>>()
        for ((a, b) in pairs) {
            tmp.getOrPut(a) { mutableSetOf() }.add(b)
            tmp.getOrPut(b) { mutableSetOf() }.add(a)
        }
        putAll(tmp)
    }

    private fun normAtom(s: String?): String =
        Normalizer.normalize(s.orEmpty(), Normalizer.Form.NFKC).trim().lowercase()

    fun extractClaims(content: String, triples: List<MemoryTripleEntity> = emptyList()): List<MemoryClaim> {
        val claims = mutableListOf<MemoryClaim>()
        for (t in triples) {
            val s = normAtom(t.subject)
            val p = normAtom(t.predicate)
            val o = normAtom(t.objectValue)
            if (s.isNotEmpty() && p.isNotEmpty() && o.isNotEmpty()) {
                claims.add(MemoryClaim(s, p, o))
            }
        }
        val text = content.trim()
        if (text.isEmpty()) return claims
        val patterns = listOf(
            Regex("(?:住在|居住在|定居在|现在在)([\\u4e00-\\u9fa5A-Za-z]{2,12})") to "居住城市",
            Regex("(?:奶茶|果茶)[^，。！？；]{0,12}(全糖|七分糖|五分糖|三分糖|微糖|无糖|半糖)") to "奶茶甜度",
            Regex("(?:使用|常用|主力系统|电脑是)[^，。！？；]{0,6}(windows|macos|linux|ubuntu)", RegexOption.IGNORE_CASE) to "常用系统",
            Regex("(?:忌口|不吃|讨厌吃?|过敏)([\\u4e00-\\u9fa5A-Za-z]{1,10})") to "忌口",
            Regex("(?:喜欢吃|爱吃|最爱吃?)([\\u4e00-\\u9fa5A-Za-z]{1,10})") to "爱吃"
        )
        for ((re, pred) in patterns) {
            re.find(text)?.groupValues?.getOrNull(1)?.let { v ->
                claims.add(MemoryClaim("用户", pred, normAtom(v)))
            }
        }
        return claims
    }

    fun claimsContradict(a: MemoryClaim, b: MemoryClaim): Boolean {
        if (a.subject != b.subject) return false
        if (a.predicate == b.predicate && a.predicate in functionalPredicates && a.obj != b.obj) return true
        val opp = antonymMap[a.predicate]
        if (opp != null && b.predicate in opp && a.obj == b.obj) return true
        return false
    }

    fun memoriesContradict(a: MemoryEntity, b: MemoryEntity): Boolean {
        val ca = extractClaims(a.content)
        val cb = extractClaims(b.content)
        return ca.any { x -> cb.any { y -> claimsContradict(x, y) } }
    }

    /**
     * Total-order priority comparator: >0 means `a` strictly outranks `b`.
     * Axiom: Pinned > Context-specific Scope > Shared Scope > Newer Timestamp > Higher Importance
     */
    fun comparePriority(a: MemoryEntity, b: MemoryEntity, preferredScope: String = SCOPE_PERSONA): Int {
        val pinDiff = (if (a.isPinned) 1 else 0) - (if (b.isPinned) 1 else 0)
        if (pinDiff != 0) return pinDiff
        val sa = effectiveScope(a)
        val sb = effectiveScope(b)
        val specA = when (sa) { preferredScope -> 2; SCOPE_SHARED -> 1; else -> 0 }
        val specB = when (sb) { preferredScope -> 2; SCOPE_SHARED -> 1; else -> 0 }
        if (specA != specB) return specA - specB
        val timeDiff = a.updatedAt.compareTo(b.updatedAt)
        if (timeDiff != 0) return timeDiff
        return a.importance.compareTo(b.importance)
    }

    fun findSupersededMemoryIds(
        newMemory: MemoryEntity,
        existingMemories: List<MemoryEntity>,
        preferredScope: String = effectiveScope(newMemory)
    ): List<String> = existingMemories.mapNotNull { old ->
        if (old.id == newMemory.id || !old.supersededBy.isNullOrBlank()) return@mapNotNull null
        if (old.isPinned && !newMemory.isPinned) return@mapNotNull null
        if (memoriesContradict(newMemory, old) && comparePriority(newMemory, old, preferredScope) >= 0) {
            old.id
        } else null
    }

    fun resolveConsistentMemories(
        memories: List<MemoryEntity>,
        nowMs: Long = System.currentTimeMillis(),
        preferredScope: String = SCOPE_PERSONA
    ): List<MemoryEntity> {
        val valid = memories.filter { isMemoryValidAt(it, nowMs) }
        val sorted = valid.sortedWith { a, b -> comparePriority(b, a, preferredScope) }
        val accepted = mutableListOf<MemoryEntity>()
        for (cand in sorted) {
            if (accepted.none { memoriesContradict(it, cand) }) {
                accepted.add(cand)
            }
        }
        return accepted
    }

    // ========================================================================
    // 4. Bounded 2-Hop Horn Forward Chaining + TMS
    // ========================================================================

    private val symmetricPreds = setOf("伴侣", "对象", "同事", "朋友", "同学", "室友", "合作")
    private val transitiveLeftPreds = setOf("属于", "就职于", "在读于", "工作于")
    private val locationPreds = setOf("位于", "在", "所在地")
    private val avoidLeftPreds = setOf("忌口", "不吃", "过敏", "讨厌")
    private val propRightPreds = setOf("含有", "特性", "口味", "包含", "属于")
    private val envLeftPreds = setOf("使用", "常用", "常用系统", "主力系统")
    private val envRightPreds = setOf("默认", "配套", "默认终端", "搭配")

    fun deriveHornInferences(
        baseTriples: List<MemoryTripleEntity>,
        maxHops: Int = 2,
        maxDerived: Int = 12
    ): List<DerivedInference> {
        data class Fact(
            val id: String,
            val subject: String,
            val predicate: String,
            val obj: String,
            val proof: List<String>
        )
        val facts = mutableListOf<Fact>()
        val seen = mutableSetOf<String>()
        fun keyOf(s: String, p: String, o: String) = "$s\u0000$p\u0000$o"

        for (t in baseTriples) {
            val s = normAtom(t.subject)
            val p = normAtom(t.predicate)
            val o = normAtom(t.objectValue)
            if (s.isEmpty() || p.isEmpty() || o.isEmpty()) continue
            val k = keyOf(s, p, o)
            if (seen.add(k)) {
                facts.add(Fact(t.id.ifBlank { k }, s, p, o, listOf(t.id.ifBlank { k })))
            }
        }

        val derived = mutableListOf<DerivedInference>()
        fun addDerived(s: String, p: String, o: String, hop: Int, proof: List<String>, reason: String): Boolean {
            if (s.isEmpty() || p.isEmpty() || o.isEmpty() || s == o || derived.size >= maxDerived) return false
            val k = keyOf(s, p, o)
            if (!seen.add(k)) return false
            val id = "derived:${derived.size + 1}"
            facts.add(Fact(id, s, p, o, proof))
            derived.add(DerivedInference(id, s, p, o, hop, proof, reason))
            return true
        }

        val boundedHops = maxHops.coerceIn(1, 2)
        for (hop in 1..boundedHops) {
            val snapshot = facts.toList()
            var added = 0
            for (f in snapshot) {
                if (f.predicate in symmetricPreds) {
                    if (addDerived(f.obj, f.predicate, f.subject, hop, f.proof, "对称关系(${f.subject}-${f.predicate}-${f.obj})")) added++
                }
            }
            outer@ for (a in snapshot) {
                for (b in snapshot) {
                    if (a === b) continue
                    if (a.predicate in transitiveLeftPreds && b.predicate in locationPreds && a.obj == b.subject) {
                        if (addDerived(a.subject, "位于", b.obj, hop, a.proof + b.proof, "${a.subject}${a.predicate}${a.obj}且${b.subject}${b.predicate}${b.obj}")) added++
                    }
                    if (a.predicate in avoidLeftPreds && b.predicate in propRightPreds && a.obj == b.obj) {
                        if (addDerived(a.subject, "应避开", b.subject, hop, a.proof + b.proof, "${a.subject}${a.predicate}${a.obj}且${b.subject}${b.predicate}${b.obj}")) added++
                    }
                    if (a.predicate in envLeftPreds && b.predicate in envRightPreds && a.obj == b.subject) {
                        if (addDerived(a.subject, "适用", b.obj, hop, a.proof + b.proof, "${a.subject}${a.predicate}${a.obj}且${b.subject}${b.predicate}${b.obj}")) added++
                    }
                    if (derived.size >= maxDerived) break@outer
                }
            }
            if (added == 0 || derived.size >= maxDerived) break
        }
        return derived
    }

    // ========================================================================
    // 5. MMR Coverage Pruning
    // ========================================================================

    private fun tokenize(text: String): Set<String> {
        val clean = normAtom(text).replace(Regex("[^\\p{L}\\p{N}]+"), " ")
        val out = mutableSetOf<String>()
        for (part in clean.split(Regex("\\s+"))) {
            if (part.isEmpty()) continue
            if (part.all { it.code in 0x4E00..0x9FA5 } && part.length >= 2) {
                for (i in 0 until part.length - 1) out.add(part.substring(i, i + 2))
            } else {
                out.add(part)
            }
        }
        return out
    }

    private fun jaccard(a: Set<String>, b: Set<String>): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val inter = a.count { it in b }
        val union = a.size + b.size - inter
        return if (union > 0) inter.toDouble() / union else 0.0
    }

    fun selectDiverseMemories(
        ranked: List<Pair<MemoryEntity, Double>>,
        limit: Int = 6,
        charBudget: Int = 1600,
        lambda: Double = 0.72
    ): List<MemoryEntity> {
        if (ranked.isEmpty()) return emptyList()
        val maxRank = ranked.maxOf { it.second }.coerceAtLeast(1e-6)
        data class Cand(val mem: MemoryEntity, val normRank: Double, val tokens: Set<String>, val normText: String)
        val pool = ranked.map { (m, r) ->
            Cand(m, r / maxRank, tokenize(m.content), normAtom(m.content))
        }.toMutableList()

        val selected = mutableListOf<Cand>()
        var usedChars = 0
        while (selected.size < limit && pool.isNotEmpty()) {
            var bestIdx = -1
            var bestScore = Double.NEGATIVE_INFINITY
            for (i in pool.indices) {
                val cand = pool[i]
                if (selected.isNotEmpty() && usedChars + cand.mem.content.length > charBudget && !cand.mem.isPinned) continue
                if (!cand.mem.isPinned && selected.any { it.normText == cand.normText }) continue
                val maxSim = selected.maxOfOrNull { jaccard(cand.tokens, it.tokens) } ?: 0.0
                val mmr = lambda * cand.normRank - (1.0 - lambda) * maxSim + if (cand.mem.isPinned) 0.35 else 0.0
                if (mmr > bestScore) {
                    bestScore = mmr
                    bestIdx = i
                }
            }
            if (bestIdx == -1) break
            val picked = pool.removeAt(bestIdx)
            selected.add(picked)
            usedChars += picked.mem.content.length
        }
        return selected.map { it.mem }
    }
}
