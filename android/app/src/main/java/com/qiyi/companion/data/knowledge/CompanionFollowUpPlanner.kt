package com.qiyi.companion.data.knowledge

import com.qiyi.companion.data.db.MemoryEntity
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

data class CompanionFollowUpCard(
    val memoryId: String,
    val badge: String,
    val greeting: String,
    val draftPrompt: String
)

/**
 * Pure-local, zero-LLM-cost companion continuity planner.
 * Surfaces at most one gentle follow-up card on a fresh chat welcome canvas
 * based on recent plan/event memories (12h .. 7d old), respecting user opt-out and quiet hours.
 */
object CompanionFollowUpPlanner {
    private const val MIN_AGE_MS = 12L * 3600L * 1000L
    private const val MAX_AGE_MS = 7L * 24L * 3600L * 1000L

    private val EVENT_KEYWORD_REGEX = Regex(
        "面试|考试|出差|答辩|汇报|旅行|旅游|体检|约会|比赛|演讲|开会|出发|搬家|演出|发布|截止|ddl",
        RegexOption.IGNORE_CASE
    )

    fun isInQuietHours(currentHour: Int, startHour: Int, endHour: Int): Boolean {
        val h = currentHour.coerceIn(0, 23)
        val s = startHour.coerceIn(0, 23)
        val e = endHour.coerceIn(0, 23)
        if (s == e) return false
        return if (s > e) {
            // Overnight window, e.g. 23:00 .. 08:00
            h >= s || h < e
        } else {
            // Same-day window, e.g. 13:00 .. 15:00
            h in s until e
        }
    }

    fun todayDateKey(nowMs: Long = System.currentTimeMillis()): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(nowMs))

    fun currentHourOfDay(nowMs: Long = System.currentTimeMillis()): Int {
        val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
        return cal.get(Calendar.HOUR_OF_DAY)
    }

    fun planFollowUp(
        memories: List<MemoryEntity>,
        personaId: String?,
        userNickname: String,
        enabled: Boolean,
        quietHoursEnabled: Boolean,
        quietStartHour: Int,
        quietEndHour: Int,
        dismissedDateKey: String,
        nowMs: Long = System.currentTimeMillis(),
        currentHour: Int = currentHourOfDay(nowMs),
        todayKey: String = todayDateKey(nowMs)
    ): CompanionFollowUpCard? {
        if (!enabled) return null
        if (dismissedDateKey.isNotBlank() && dismissedDateKey == todayKey) return null
        if (quietHoursEnabled && isInQuietHours(currentHour, quietStartHour, quietEndHour)) return null

        val candidate = memories.asSequence()
            .filter { it.content.isNotBlank() }
            .filter { it.personaId == null || it.personaId == personaId }
            .filter { mem ->
                mem.category == "plan" ||
                    mem.category == "event" ||
                    EVENT_KEYWORD_REGEX.containsMatchIn(mem.content)
            }
            .filter { mem ->
                val ageMs = nowMs - mem.updatedAt
                ageMs in MIN_AGE_MS..MAX_AGE_MS
            }
            .sortedWith(
                compareByDescending<MemoryEntity> { it.importance }
                    .thenByDescending { it.updatedAt }
                    .thenBy { it.id }
            )
            .firstOrNull()
            ?: return null

        val ageHours = ((nowMs - candidate.updatedAt) / (3600L * 1000L)).coerceAtLeast(1L)
        val badge = when {
            ageHours < 36L -> "轻续聊 · 昨日记事"
            ageHours < 72L -> "轻续聊 · 前些天记事"
            else -> "轻续聊 · 近期牵挂"
        }
        val cleanSnippet = candidate.content.trim().replace(Regex("""\s+"""), " ").take(42)
        val nickPrefix = userNickname.trim().take(12).let { if (it.isNotEmpty()) "${it}，" else "" }
        val greeting = "${nickPrefix}之前提过「$cleanSnippet」，后来进展还顺利吗？"
        val draftPrompt = "想跟你聊聊之前提到的事：$cleanSnippet"

        return CompanionFollowUpCard(
            memoryId = candidate.id,
            badge = badge,
            greeting = greeting,
            draftPrompt = draftPrompt
        )
    }
}
