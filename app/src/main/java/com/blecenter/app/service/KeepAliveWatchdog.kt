package com.blecenter.app.service

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.blecenter.app.receiver.WatchdogAlarmReceiver
import java.util.concurrent.TimeUnit

class KeepAliveWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        BleCenterForegroundService.startOrEnsureRunning(applicationContext, "WorkManager 定期巡检拉活")
        return Result.success()
    }
}

object KeepAliveWatchdog {
    private const val WORK_NAME = "blecenter_keepalive_worker"
    private const val REQ_WATCHDOG = 18801
    private const val REQ_SNOOZE = 18802

    fun scheduleAll(context: Context, intervalMinutes: Int, enableAlarm: Boolean) {
        val safeMinutes = intervalMinutes.coerceIn(15, 60).toLong()
        val req = PeriodicWorkRequestBuilder<KeepAliveWorker>(safeMinutes, TimeUnit.MINUTES).build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            req
        )
        if (enableAlarm) {
            scheduleNextWatchdogAlarm(context, intervalMinutes)
        } else {
            cancelWatchdogAlarm(context)
        }
    }

    fun scheduleNextWatchdogAlarm(context: Context, intervalMinutes: Int) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val triggerAt = System.currentTimeMillis() + intervalMinutes.coerceIn(5, 60) * 60_000L
        val pi = PendingIntent.getBroadcast(
            context,
            REQ_WATCHDOG,
            Intent(context, WatchdogAlarmReceiver::class.java).setAction(WatchdogAlarmReceiver.ACTION_WATCHDOG),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        runCatching { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi) }
    }

    fun scheduleSnoozeResume(context: Context, resumeAtMs: Long) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pi = PendingIntent.getBroadcast(
            context,
            REQ_SNOOZE,
            Intent(context, WatchdogAlarmReceiver::class.java).setAction(WatchdogAlarmReceiver.ACTION_SNOOZE_EXPIRED),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        runCatching { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, resumeAtMs, pi) }
    }

    fun cancelWatchdogAlarm(context: Context) {
        val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pi = PendingIntent.getBroadcast(
            context,
            REQ_WATCHDOG,
            Intent(context, WatchdogAlarmReceiver::class.java).setAction(WatchdogAlarmReceiver.ACTION_WATCHDOG),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        runCatching { am.cancel(pi) }
    }
}
