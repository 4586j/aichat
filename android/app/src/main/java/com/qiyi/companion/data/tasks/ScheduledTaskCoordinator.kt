package com.qiyi.companion.data.tasks

import com.qiyi.companion.data.db.ScheduledTaskEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class TaskExecutionState(
    val consecutiveFailures: Int = 0,
    val nextRetryAtMs: Long = 0L,
    val lastAttemptAtMs: Long = 0L,
    val lastSuccessAtMs: Long = 0L,
    val lastError: String = "",
    val lastSource: String = ""
)

sealed interface TaskRunOutcome {
    data class Succeeded(val task: ScheduledTaskEntity, val result: String) : TaskRunOutcome
    data class Failed(val task: ScheduledTaskEntity, val error: Throwable, val nextRetryAtMs: Long) : TaskRunOutcome
    data class Skipped(val taskId: String, val reason: String) : TaskRunOutcome
}

data class DueSweepSummary(
    val executed: Int,
    val succeeded: Int,
    val failed: Int,
    val skipped: Int
)

/**
 * Single authoritative coordinator for scheduled tasks across foreground polling,
 * Android JobScheduler background execution, and manual user runs.
 *
 * Guarantees:
 * - Per-task mutual exclusion (no duplicate concurrent LLM calls for the same task)
 * - Authoritative double-checked due evaluation under lock (always reads latest task record)
 * - Persistent exponential backoff on failures (5m -> 15m -> 60m) to prevent retry storms
 */
class ScheduledTaskCoordinator(
    private val listTasks: suspend () -> List<ScheduledTaskEntity>,
    private val getTaskById: suspend (String) -> ScheduledTaskEntity?,
    private val executeTask: suspend (ScheduledTaskEntity) -> String,
    private val stateFile: File? = null,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val guard = Mutex()
    private val inFlight = LinkedHashSet<String>()
    private val states = LinkedHashMap<String, TaskExecutionState>().apply {
        putAll(loadPersistedStates())
    }

    private val _runningTaskIds = MutableStateFlow<Set<String>>(emptySet())
    val runningTaskIds: StateFlow<Set<String>> = _runningTaskIds.asStateFlow()

    suspend fun stateOf(taskId: String): TaskExecutionState = guard.withLock {
        states[taskId] ?: TaskExecutionState()
    }

    suspend fun resetBackoff(taskId: String) = guard.withLock {
        val current = states[taskId] ?: return@withLock
        if (current.consecutiveFailures > 0 || current.nextRetryAtMs > 0L) {
            states[taskId] = current.copy(consecutiveFailures = 0, nextRetryAtMs = 0L, lastError = "")
            persistStatesLocked()
        }
    }

    suspend fun clearState(taskId: String) = guard.withLock {
        if (states.remove(taskId) != null) {
            persistStatesLocked()
        }
    }

    /**
     * Attempts to claim and execute a single task.
     * When [force] is false, enforces enabled status, interval due window, and failure backoff.
     */
    suspend fun runTask(
        taskId: String,
        force: Boolean,
        source: String
    ): TaskRunOutcome {
        val claimedTask: ScheduledTaskEntity = guard.withLock {
            if (taskId in inFlight) {
                return TaskRunOutcome.Skipped(taskId, "running")
            }
            val latest = getTaskById(taskId)
                ?: return TaskRunOutcome.Skipped(taskId, "missing")
            val now = clock()
            if (!force) {
                if (!latest.enabled) {
                    return TaskRunOutcome.Skipped(taskId, "disabled")
                }
                val intervalMs = latest.intervalMinutes.coerceAtLeast(1) * 60_000L
                if (latest.lastRunAt > 0L && (now - latest.lastRunAt) < intervalMs) {
                    return TaskRunOutcome.Skipped(taskId, "not_due")
                }
                val st = states[taskId]
                if (st != null && st.nextRetryAtMs > now) {
                    return TaskRunOutcome.Skipped(taskId, "backoff")
                }
            }
            inFlight.add(taskId)
            _runningTaskIds.value = inFlight.toSet()
            val prev = states[taskId] ?: TaskExecutionState()
            states[taskId] = prev.copy(lastAttemptAtMs = now, lastSource = source)
            persistStatesLocked()
            latest
        }

        return try {
            val resultText = executeTask(claimedTask)
            val finishedAt = clock()
            guard.withLock {
                inFlight.remove(taskId)
                _runningTaskIds.value = inFlight.toSet()
                val prev = states[taskId] ?: TaskExecutionState()
                states[taskId] = prev.copy(
                    consecutiveFailures = 0,
                    nextRetryAtMs = 0L,
                    lastSuccessAtMs = finishedAt,
                    lastError = "",
                    lastSource = source
                )
                persistStatesLocked()
            }
            TaskRunOutcome.Succeeded(claimedTask, resultText)
        } catch (cancel: CancellationException) {
            guard.withLock {
                inFlight.remove(taskId)
                _runningTaskIds.value = inFlight.toSet()
            }
            throw cancel
        } catch (error: Exception) {
            val failedAt = clock()
            val nextRetryAt = guard.withLock {
                inFlight.remove(taskId)
                _runningTaskIds.value = inFlight.toSet()
                val prev = states[taskId] ?: TaskExecutionState()
                val failures = (prev.consecutiveFailures + 1).coerceAtMost(10)
                val retryAt = failedAt + backoffDelayMs(failures)
                states[taskId] = prev.copy(
                    consecutiveFailures = failures,
                    nextRetryAtMs = retryAt,
                    lastError = (error.message ?: error.javaClass.simpleName).take(240),
                    lastSource = source
                )
                persistStatesLocked()
                retryAt
            }
            TaskRunOutcome.Failed(claimedTask, error, nextRetryAt)
        }
    }

    /** Sweeps all enabled tasks directly from the authoritative task store and runs due ones sequentially. */
    suspend fun runDueTasks(
        source: String,
        onTaskSucceeded: ((ScheduledTaskEntity, String) -> Unit)? = null
    ): DueSweepSummary {
        val candidates = listTasks().filter { it.enabled }
        var executed = 0
        var succeeded = 0
        var failed = 0
        var skipped = 0
        for (task in candidates) {
            when (val outcome = runTask(task.id, force = false, source = source)) {
                is TaskRunOutcome.Succeeded -> {
                    executed++
                    succeeded++
                    onTaskSucceeded?.invoke(outcome.task, outcome.result)
                }
                is TaskRunOutcome.Failed -> {
                    executed++
                    failed++
                }
                is TaskRunOutcome.Skipped -> {
                    skipped++
                }
            }
        }
        return DueSweepSummary(
            executed = executed,
            succeeded = succeeded,
            failed = failed,
            skipped = skipped
        )
    }

    private fun loadPersistedStates(): Map<String, TaskExecutionState> {
        val file = stateFile ?: return emptyMap()
        if (!file.exists()) return emptyMap()
        return runCatching {
            json.decodeFromString(
                MapSerializer(String.serializer(), TaskExecutionState.serializer()),
                file.readText(Charsets.UTF_8)
            )
        }.getOrDefault(emptyMap())
    }

    private fun persistStatesLocked() {
        val file = stateFile ?: return
        runCatching {
            file.parentFile?.mkdirs()
            file.writeText(
                json.encodeToString(
                    MapSerializer(String.serializer(), TaskExecutionState.serializer()),
                    states
                ),
                Charsets.UTF_8
            )
        }
    }

    companion object {
        fun backoffDelayMs(consecutiveFailures: Int): Long = when {
            consecutiveFailures <= 1 -> 5L * 60_000L
            consecutiveFailures == 2 -> 15L * 60_000L
            else -> 60L * 60_000L
        }
    }
}
