package com.fightedu.reminders

import android.content.Context
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.time.Duration
import java.time.LocalDateTime
import java.util.concurrent.TimeUnit

/** Günlük hatırlatıcıyı kurar/iptal eder (testlerde sahtesiyle değiştirilir). */
interface ReminderControl {
    fun schedule(hour: Int)

    fun cancel()
}

/** WorkManager ile çalışan hatırlatıcı. */
class WorkManagerReminders(context: Context) : ReminderControl {
    private val appContext = context.applicationContext

    override fun schedule(hour: Int) = ReminderScheduler.schedule(appContext, hour)

    override fun cancel() = ReminderScheduler.cancel(appContext)
}

/** Her gün seçilen saatte çalışan hatırlatıcı işi kurar/iptal eder. */
object ReminderScheduler {
    private const val WORK_NAME = "daily_training_reminder"

    fun schedule(context: Context, hour: Int) {
        val now = LocalDateTime.now()
        var next = now.toLocalDate().atTime(hour, 0)
        if (!next.isAfter(now)) next = next.plusDays(1)
        val delay = Duration.between(now, next)

        val request = PeriodicWorkRequestBuilder<ReminderWorker>(1, TimeUnit.DAYS)
            .setInitialDelay(delay.toMinutes(), TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context)
            .enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    fun cancel(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
    }
}
