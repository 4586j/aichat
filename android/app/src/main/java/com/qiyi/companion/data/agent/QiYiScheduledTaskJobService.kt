package com.qiyi.companion.data.agent

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.qiyi.companion.MainActivity
import com.qiyi.companion.QiYiApplication
import com.qiyi.companion.R
import com.qiyi.companion.data.db.ScheduledTaskEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Coordinates true background periodic task execution via native Android SDK `JobScheduler`
 * (zero WorkManager dependency, survives app close and device reboot).
 */
object ScheduledTaskScheduler {
    private const val JOB_ID = 431701
    const val CHANNEL_ID = "qiyi_task_results"

    fun sync(context: Context, tasks: List<ScheduledTaskEntity>, backgroundEnabled: Boolean) {
        val scheduler = context.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
        val enabledTasks = tasks.filter { it.enabled }
        if (!backgroundEnabled || enabledTasks.isEmpty()) {
            scheduler.cancel(JOB_ID)
            return
        }
        val minIntervalMs = enabledTasks.minOf { it.intervalMinutes.coerceAtLeast(15) } * 60_000L
        val component = ComponentName(context, QiYiScheduledTaskJobService::class.java)
        val info = JobInfo.Builder(JOB_ID, component)
            .setPeriodic(minIntervalMs.coerceAtLeast(15 * 60_000L))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setPersisted(true)
            .build()
        scheduler.schedule(info)
    }

    fun ensureNotificationChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(
                        CHANNEL_ID,
                        "任务简报与主动提醒",
                        NotificationManager.IMPORTANCE_DEFAULT
                    ).apply {
                        description = "栖忆后台定时任务执行完成后推送简报通知"
                    }
                )
            }
        }
    }

    fun postTaskResultNotification(context: Context, task: ScheduledTaskEntity, summaryText: String) {
        ensureNotificationChannel(context)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            context,
            task.id.hashCode(),
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val cleanBody = summaryText.trim().take(240)
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("栖忆定时任务：${task.title}")
            .setContentText(cleanBody.take(72))
            .setStyle(NotificationCompat.BigTextStyle().bigText(cleanBody))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        runCatching { nm.notify(task.id.hashCode(), notification) }
    }
}

class QiYiScheduledTaskJobService : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var activeJob: Job? = null

    override fun onStartJob(params: JobParameters?): Boolean {
        val app = application as? QiYiApplication ?: return false
        if (!app.securePreferences.settings.value.backgroundTasksEnabled) {
            jobFinished(params, false)
            return false
        }
        activeJob?.cancel()
        activeJob = scope.launch {
            var shouldReschedule = false
            try {
                val now = System.currentTimeMillis()
                val dueTasks = app.database.scheduledTaskDao().listAll().filter {
                    it.enabled && (now - it.lastRunAt) >= it.intervalMinutes * 60_000L
                }
                for (task in dueTasks) {
                    val res = runCatching { app.repository.runScheduledTaskNow(task) }
                    res.onSuccess { resultText ->
                        ScheduledTaskScheduler.postTaskResultNotification(applicationContext, task, resultText)
                    }.onFailure {
                        shouldReschedule = true
                    }
                }
            } finally {
                jobFinished(params, shouldReschedule)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean {
        activeJob?.cancel()
        return true
    }
}
