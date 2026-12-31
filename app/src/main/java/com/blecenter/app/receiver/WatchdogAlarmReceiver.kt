package com.blecenter.app.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.blecenter.app.BleCenterApp
import com.blecenter.app.service.BleCenterForegroundService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class WatchdogAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_SNOOZE_EXPIRED -> {
                val app = context.applicationContext as? BleCenterApp
                val pending = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        app?.settingsRepository?.update { it.copy(snoozeUntilMs = 0L) }
                        BleCenterForegroundService.startOrEnsureRunning(context, "小睡到期自动恢复守护")
                    } finally {
                        pending.finish()
                    }
                }
            }
            else -> BleCenterForegroundService.startOrEnsureRunning(context, "AlarmManager 定时看门狗巡检")
        }
    }

    companion object {
        const val ACTION_WATCHDOG = "com.blecenter.app.action.WATCHDOG"
        const val ACTION_SNOOZE_EXPIRED = "com.blecenter.app.action.SNOOZE_EXPIRED"
    }
}
