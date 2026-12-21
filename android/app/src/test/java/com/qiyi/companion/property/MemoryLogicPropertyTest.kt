package com.qiyi.companion.property

import com.qiyi.companion.data.db.MemoryEntity
import com.qiyi.companion.data.db.MemoryTripleEntity
import com.qiyi.companion.data.knowledge.MemoryLogicEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Formal Property & Logic Proof Tests for Android MemoryLogicEngine:
 * Verifies Security Lattice, No Write-Down, Belief Revision consistency,
 * Validity Interval expiration, 2-hop Horn Forward Chaining + TMS, and MMR pruning.
 */
class MemoryLogicPropertyTest {

    @Test
    fun `theorem 1 security lattice and no write-down hold across all context combinations`() {
        val modes = listOf("chat", "agent")
        val bools = listOf(false, true)
        val sharedMem = MemoryEntity(id = "s1", personaId = null, content = "共享档案", scope = MemoryLogicEngine.SCOPE_SHARED)
        val agentMem = MemoryEntity(id = "a1", personaId = "p1", content = "Agent规范", scope = MemoryLogicEngine.SCOPE_AGENT)
        val p1Mem = MemoryEntity(id = "p1m", personaId = "p1", content = "角色1专属", scope = MemoryLogicEngine.SCOPE_PERSONA)
        val p2Mem = MemoryEntity(id = "p2m", personaId = "p2", content = "角色2专属", scope = MemoryLogicEngine.SCOPE_PERSONA)

        for (isVault in bools) {
            for (mode in modes) {
                for (isGroup in bools) {
                    val allowed = MemoryLogicEngine.allowedReadScopes(isVault, mode, isGroup)
                    if (isVault) {
                        assertEquals(setOf(MemoryLogicEngine.SCOPE_PERSONA), allowed)
                        assertFalse(MemoryLogicEngine.canReadMemory(sharedMem, "v1", true, mode, isGroup))
                        assertFalse(MemoryLogicEngine.canReadMemory(agentMem, "v1", true, mode, isGroup))
                        assertEquals(MemoryLogicEngine.SCOPE_PERSONA, MemoryLogicEngine.resolveWriteScope(true, mode, MemoryLogicEngine.SCOPE_SHARED))
                        assertTrue(MemoryLogicEngine.parseRememberScopePrefix("共享：偷跑", true, mode).blockedVaultShared)
                    } else if (!isGroup && mode == "agent") {
                        assertTrue(MemoryLogicEngine.canReadMemory(sharedMem, "p1", false, mode, false))
                        assertTrue(MemoryLogicEngine.canReadMemory(agentMem, "p1", false, mode, false))
                        assertFalse(MemoryLogicEngine.canReadMemory(p1Mem, "p1", false, mode, false))
                        assertFalse(MemoryLogicEngine.canReadMemory(p2Mem, "p1", false, mode, false))
                    } else {
                        assertTrue(MemoryLogicEngine.canReadMemory(sharedMem, "p1", false, mode, isGroup))
                        assertTrue(MemoryLogicEngine.canReadMemory(p1Mem, "p1", false, mode, isGroup))
                        assertFalse(MemoryLogicEngine.canReadMemory(p2Mem, "p1", false, mode, isGroup))
                        assertFalse(MemoryLogicEngine.canReadMemory(agentMem, "p1", false, mode, isGroup))
                    }
                }
            }
        }
    }

    @Test
    fun `theorem 2 belief revision guarantees pairwise consistent active memory set`() {
        val oldSugar = MemoryEntity(id = "m1", personaId = null, content = "我平时喝奶茶喜欢全糖", scope = "shared", updatedAt = 1_000L)
        val newSugar = MemoryEntity(id = "m2", personaId = null, content = "现在控糖，奶茶只喝三分糖", scope = "shared", updatedAt = 2_000L)
        assertTrue(MemoryLogicEngine.memoriesContradict(oldSugar, newSugar))

        val sharedLike = MemoryEntity(id = "m3", personaId = null, content = "我爱吃香菜", scope = "shared", updatedAt = 3_000L)
        val personaHate = MemoryEntity(id = "m4", personaId = "p1", content = "我忌口香菜", scope = "persona", updatedAt = 1_000L)
        assertTrue(MemoryLogicEngine.memoriesContradict(sharedLike, personaHate))

        val resolved = MemoryLogicEngine.resolveConsistentMemories(
            listOf(oldSugar, newSugar, sharedLike, personaHate),
            preferredScope = MemoryLogicEngine.SCOPE_PERSONA
        )
        val ids = resolved.map { it.id }.toSet()
        assertTrue("m2" in ids && "m1" !in ids)
        assertTrue("m4" in ids && "m3" !in ids)
        for (i in resolved.indices) {
            for (j in i + 1 until resolved.size) {
                assertFalse(MemoryLogicEngine.memoriesContradict(resolved[i], resolved[j]))
            }
        }
    }

    @Test
    fun `theorem 3 validity interval auto-expires temporary situational memories`() {
        val t0 = 1_766_200_000_000L
        val (from, until) = MemoryLogicEngine.inferValidityInterval("最近感冒嗓子疼", t0)
        assertTrue(from != null && until != null && until > from)
        val mem = MemoryEntity(id = "t1", personaId = "p1", content = "最近感冒嗓子疼", validFrom = from, validUntil = until)
        assertTrue(MemoryLogicEngine.isMemoryValidAt(mem, t0 + 3 * 86_400_000L))
        assertFalse(MemoryLogicEngine.isMemoryValidAt(mem, t0 + 15 * 86_400_000L))
        assertNull(MemoryLogicEngine.inferValidityInterval("我习惯用 PowerShell", t0).second)
    }

    @Test
    fun `theorem 4 horn forward chaining produces proof traces and tms invalidates retracted premises`() {
        val base = listOf(
            MemoryTripleEntity(id = "t1", subject = "用户", predicate = "忌口", objectValue = "辣"),
            MemoryTripleEntity(id = "t2", subject = "麻辣香锅", predicate = "口味", objectValue = "辣"),
            MemoryTripleEntity(id = "t3", subject = "用户", predicate = "常用系统", objectValue = "Windows"),
            MemoryTripleEntity(id = "t4", subject = "Windows", predicate = "默认终端", objectValue = "PowerShell"),
            MemoryTripleEntity(id = "t5", subject = "用户", predicate = "伴侣", objectValue = "小凌云")
        )
        val derived = MemoryLogicEngine.deriveHornInferences(base, maxHops = 2)
        assertTrue(derived.any { it.subject == "用户" && it.predicate == "应避开" && it.obj == "麻辣香锅" && "t1" in it.proof && "t2" in it.proof })
        assertTrue(derived.any { it.subject == "用户" && it.predicate == "适用" && it.obj == "powershell" && "t3" in it.proof && "t4" in it.proof })
        assertTrue(derived.any { it.subject == "小凌云" && it.predicate == "伴侣" && it.obj == "用户" })

        // TMS cascading invalidation: retracting t1 immediately removes derived avoidance
        val afterRetract = MemoryLogicEngine.deriveHornInferences(base.filterNot { it.id == "t1" }, maxHops = 2)
        assertFalse(afterRetract.any { it.predicate == "应避开" && it.obj == "麻辣香锅" })
    }

    @Test
    fun `theorem 5 mmr pruning drops exact duplicates and respects limit`() {
        val m1 = MemoryEntity(id = "1", personaId = "p1", content = "我常用 Windows PowerShell")
        val m2 = MemoryEntity(id = "2", personaId = "p1", content = "我常用 Windows PowerShell")
        val m3 = MemoryEntity(id = "3", personaId = "p1", content = "奶茶三分糖去冰")
        val selected = MemoryLogicEngine.selectDiverseMemories(listOf(m1 to 1.0, m2 to 0.99, m3 to 0.8), limit = 3)
        assertEquals(listOf("1", "3"), selected.map { it.id })
    }
}
