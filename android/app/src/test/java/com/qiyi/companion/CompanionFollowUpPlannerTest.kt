package com.qiyi.companion

import com.qiyi.companion.data.db.MemoryEntity
import com.qiyi.companion.data.knowledge.CompanionFollowUpPlanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CompanionFollowUpPlannerTest {

    @Test
    fun quietHoursHandleOvernightAndSameDayWindowsAccurately() {
        // Overnight 23..08
        assertTrue(CompanionFollowUpPlanner.isInQuietHours(23, 23, 8))
        assertTrue(CompanionFollowUpPlanner.isInQuietHours(0, 23, 8))
        assertTrue(CompanionFollowUpPlanner.isInQuietHours(7, 23, 8))
        assertFalse(CompanionFollowUpPlanner.isInQuietHours(8, 23, 8))
        assertFalse(CompanionFollowUpPlanner.isInQuietHours(15, 23, 8))

        // Same-day 13..15
        assertTrue(CompanionFollowUpPlanner.isInQuietHours(13, 13, 15))
        assertTrue(CompanionFollowUpPlanner.isInQuietHours(14, 13, 15))
        assertFalse(CompanionFollowUpPlanner.isInQuietHours(15, 13, 15))
        assertFalse(CompanionFollowUpPlanner.isInQuietHours(12, 13, 15))
    }

    @Test
    fun plansFollowUpForRecentEventAndRespectsQuietHoursAndDismissal() {
        val now = 1_700_000_000_000L
        val oneDayAgo = now - 24L * 3600L * 1000L
        val twoHoursAgo = now - 2L * 3600L * 1000L
        val tenDaysAgo = now - 10L * 24L * 3600L * 1000L

        val memories = listOf(
            MemoryEntity(id = "too_fresh", category = "event", content = "两小时前刚说的计划", importance = 5, updatedAt = twoHoursAgo),
            MemoryEntity(id = "too_old", category = "plan", content = "十天前的旧计划", importance = 5, updatedAt = tenDaysAgo),
            MemoryEntity(id = "other_role", personaId = "p2", category = "event", content = "其他角色的面试", importance = 5, updatedAt = oneDayAgo),
            MemoryEntity(id = "target", personaId = null, category = "event", content = "明天下午有一场重要面试", importance = 4, updatedAt = oneDayAgo)
        )

        val card = CompanionFollowUpPlanner.planFollowUp(
            memories = memories,
            personaId = "p1",
            userNickname = "阿舟",
            enabled = true,
            quietHoursEnabled = true,
            quietStartHour = 23,
            quietEndHour = 8,
            dismissedDateKey = "",
            nowMs = now,
            currentHour = 10,
            todayKey = "2026-12-13"
        )
        assertNotNull(card)
        assertEquals("target", card!!.memoryId)
        assertTrue(card.greeting.startsWith("阿舟，"))
        assertTrue(card.greeting.contains("重要面试"))

        // Quiet hour blocks follow-up
        assertNull(
            CompanionFollowUpPlanner.planFollowUp(
                memories = memories,
                personaId = "p1",
                userNickname = "阿舟",
                enabled = true,
                quietHoursEnabled = true,
                quietStartHour = 23,
                quietEndHour = 8,
                dismissedDateKey = "",
                nowMs = now,
                currentHour = 23,
                todayKey = "2026-12-13"
            )
        )

        // Dismissed today blocks follow-up
        assertNull(
            CompanionFollowUpPlanner.planFollowUp(
                memories = memories,
                personaId = "p1",
                userNickname = "阿舟",
                enabled = true,
                quietHoursEnabled = false,
                quietStartHour = 23,
                quietEndHour = 8,
                dismissedDateKey = "2026-12-13",
                nowMs = now,
                currentHour = 10,
                todayKey = "2026-12-13"
            )
        )

        // Master switch off blocks follow-up
        assertNull(
            CompanionFollowUpPlanner.planFollowUp(
                memories = memories,
                personaId = "p1",
                userNickname = "",
                enabled = false,
                quietHoursEnabled = false,
                quietStartHour = 23,
                quietEndHour = 8,
                dismissedDateKey = "",
                nowMs = now,
                currentHour = 10,
                todayKey = "2026-12-13"
            )
        )
    }
}
