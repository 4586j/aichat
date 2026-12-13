package com.qiyi.companion

import com.qiyi.companion.data.db.ScheduledTaskEntity
import com.qiyi.companion.data.tasks.ScheduledTaskCoordinator
import com.qiyi.companion.data.tasks.TaskRunOutcome
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

class ScheduledTaskCoordinatorTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun concurrentForegroundAndBackgroundTriggersExecuteTaskOnlyOnce() = runTest {
        var now = 1_000_000L
        val taskStore = linkedMapOf(
            "t1" to ScheduledTaskEntity(
                id = "t1",
                personaId = "p1",
                title = "早报",
                prompt = "总结今日要点",
                intervalMinutes = 60,
                enabled = true,
                lastRunAt = 0L
            )
        )
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val invocations = AtomicInteger(0)

        val coordinator = ScheduledTaskCoordinator(
            listTasks = { taskStore.values.toList() },
            getTaskById = { taskStore[it] },
            executeTask = { task ->
                invocations.incrementAndGet()
                started.complete(Unit)
                release.await()
                taskStore[task.id] = task.copy(lastRunAt = now, lastResult = "ok")
                "ok"
            },
            stateFile = File(tempFolder.root, "task_state.json"),
            clock = { now }
        )

        val firstJob = async { coordinator.runTask("t1", force = false, source = "foreground") }
        started.await()

        // Second trigger while first is still running must be skipped immediately
        val secondOutcome = coordinator.runTask("t1", force = false, source = "job_scheduler")
        assertTrue(secondOutcome is TaskRunOutcome.Skipped)
        assertEquals("running", (secondOutcome as TaskRunOutcome.Skipped).reason)

        // Manual run while already running must also be skipped
        val manualOutcome = coordinator.runTask("t1", force = true, source = "manual")
        assertTrue(manualOutcome is TaskRunOutcome.Skipped)
        assertEquals("running", (manualOutcome as TaskRunOutcome.Skipped).reason)

        release.complete(Unit)
        val firstOutcome = firstJob.await()
        assertTrue(firstOutcome is TaskRunOutcome.Succeeded)
        assertEquals(1, invocations.get())

        // Subsequent sweep before interval elapses must skip as not_due
        now += 10 * 60_000L
        val sweep = coordinator.runDueTasks(source = "job_scheduler")
        assertEquals(0, sweep.executed)
        assertEquals(1, sweep.skipped)
        assertEquals(1, invocations.get())
    }

    @Test
    fun failuresApplyPersistentExponentialBackoffAndResetOnManualSuccess() = runTest {
        var now = 10_000_000L
        val stateFile = File(tempFolder.root, "backoff_state.json")
        val taskStore = linkedMapOf(
            "t1" to ScheduledTaskEntity(
                id = "t1",
                personaId = "p1",
                title = "晚间回顾",
                prompt = "回顾",
                intervalMinutes = 30,
                enabled = true,
                lastRunAt = 0L
            )
        )
        var shouldFail = true
        val invocations = AtomicInteger(0)

        fun buildCoordinator() = ScheduledTaskCoordinator(
            listTasks = { taskStore.values.toList() },
            getTaskById = { taskStore[it] },
            executeTask = { task ->
                invocations.incrementAndGet()
                if (shouldFail) throw IllegalStateException("HTTP 429")
                taskStore[task.id] = task.copy(lastRunAt = now, lastResult = "done")
                "done"
            },
            stateFile = stateFile,
            clock = { now }
        )

        val c1 = buildCoordinator()
        // Failure #1 -> 5m backoff
        val fail1 = c1.runTask("t1", force = false, source = "foreground")
        assertTrue(fail1 is TaskRunOutcome.Failed)
        assertEquals(now + 5 * 60_000L, (fail1 as TaskRunOutcome.Failed).nextRetryAtMs)

        // Simulate process restart: new coordinator loads persisted backoff state
        val c2 = buildCoordinator()
        now += 3 * 60_000L
        val skippedDuringBackoff = c2.runTask("t1", force = false, source = "job_scheduler")
        assertTrue(skippedDuringBackoff is TaskRunOutcome.Skipped)
        assertEquals("backoff", (skippedDuringBackoff as TaskRunOutcome.Skipped).reason)
        assertEquals(1, invocations.get())

        // After 5m passes, failure #2 -> 15m backoff
        now += 3 * 60_000L
        val fail2 = c2.runTask("t1", force = false, source = "job_scheduler")
        assertTrue(fail2 is TaskRunOutcome.Failed)
        assertEquals(now + 15 * 60_000L, (fail2 as TaskRunOutcome.Failed).nextRetryAtMs)
        assertEquals(2, invocations.get())

        // Manual run ignores backoff and resets failure counter on success
        shouldFail = false
        now += 60_000L
        val manualOk = c2.runTask("t1", force = true, source = "manual")
        assertTrue(manualOk is TaskRunOutcome.Succeeded)
        val stateAfterSuccess = c2.stateOf("t1")
        assertEquals(0, stateAfterSuccess.consecutiveFailures)
        assertEquals(0L, stateAfterSuccess.nextRetryAtMs)
        assertEquals("", stateAfterSuccess.lastError)
    }
}
