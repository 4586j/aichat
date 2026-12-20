package com.qiyi.companion.data.agent

import com.qiyi.companion.data.network.AgentPlanState
import com.qiyi.companion.data.network.AgentPlanStep
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
private data class PersistedPlanStep(
    val index: Int,
    val title: String,
    val status: String = "pending",
    val note: String = ""
)

@Serializable
private data class PersistedMessagePlan(
    val messageId: Long,
    val goal: String,
    val steps: List<PersistedPlanStep>
)

@Serializable
private data class PersistedPlansPayload(
    val entries: List<PersistedMessagePlan> = emptyList()
)

/**
 * Lightweight zero-DB-migration persistent store for completed/saved Agent task checklists,
 * keyed by `MessageEntity.id` (`message_plans_cache.json`, LRU capped at 100 messages).
 */
class AgentPlanStore(private val appFilesDir: File?) {
    private val json = com.qiyi.companion.data.QiYiJson.Loose
    private val cache = LinkedHashMap<Long, AgentPlanState>()
    private var loaded = false

    private fun storeFile(): File? = appFilesDir?.let { File(it, "message_plans_cache.json") }

    @Synchronized
    private fun ensureLoaded() {
        if (loaded) return
        loaded = true
        val file = storeFile() ?: return
        if (!file.exists() || !file.isFile) return
        val payload = runCatching { json.decodeFromString<PersistedPlansPayload>(file.readText()) }.getOrNull() ?: return
        for (entry in payload.entries) {
            cache[entry.messageId] = AgentPlanState(
                goal = entry.goal,
                steps = entry.steps.map { AgentPlanStep(it.index, it.title, it.status, it.note) }
            )
        }
    }

    @Synchronized
    fun savePlan(messageId: Long, plan: AgentPlanState) {
        if (messageId <= 0L || plan.steps.isEmpty()) return
        ensureLoaded()
        cache.remove(messageId)
        cache[messageId] = plan
        while (cache.size > 100) {
            val eldest = cache.keys.firstOrNull() ?: break
            cache.remove(eldest)
        }
        val file = storeFile() ?: return
        runCatching {
            file.parentFile?.mkdirs()
            val payload = PersistedPlansPayload(
                entries = cache.entries.map { (id, st) ->
                    PersistedMessagePlan(
                        messageId = id,
                        goal = st.goal,
                        steps = st.steps.map { PersistedPlanStep(it.index, it.title, it.status, it.note) }
                    )
                }
            )
            file.writeText(json.encodeToString(payload))
        }
    }

    @Synchronized
    fun getPlan(messageId: Long): AgentPlanState? {
        if (messageId <= 0L) return null
        ensureLoaded()
        return cache[messageId]
    }

    companion object {
        /**
         * Updates step [stepIndex] and automatically promotes the next pending step to `in_progress`
         * whenever [status] is `"done"` or `"skipped"` and no other step is currently active.
         */
        fun autoAdvanceOnUpdate(
            current: AgentPlanState,
            stepIndex: Int,
            status: String,
            note: String = ""
        ): AgentPlanState {
            if (current.steps.isEmpty()) return current
            val cleanStatus = status.trim().lowercase().ifEmpty { "done" }
            val updatedSteps = current.steps.map { s ->
                if (s.index == stepIndex) {
                    s.copy(status = cleanStatus, note = note.take(120))
                } else {
                    s
                }
            }.toMutableList()

            if (cleanStatus == "done" || cleanStatus == "skipped") {
                val hasActive = updatedSteps.any { it.status == "in_progress" }
                if (!hasActive) {
                    val nextIdx = updatedSteps.indexOfFirst { it.index > stepIndex && it.status == "pending" }
                        .takeIf { it >= 0 }
                        ?: updatedSteps.indexOfFirst { it.status == "pending" }
                    if (nextIdx >= 0) {
                        updatedSteps[nextIdx] = updatedSteps[nextIdx].copy(status = "in_progress")
                    }
                }
            }
            return current.copy(steps = updatedSteps)
        }

        /**
         * On normal completion of a turn, auto-checks any remaining `in_progress` final step
         * so the user doesn't see a stuck spinner when the assistant already finished.
         */
        fun finalizeCompletedPlan(plan: AgentPlanState): AgentPlanState {
            if (plan.steps.isEmpty()) return plan
            val finishedSteps = plan.steps.map { s ->
                if (s.status == "in_progress") s.copy(status = "done") else s
            }
            return plan.copy(steps = finishedSteps)
        }
    }
}
