package com.blecenter.app.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.blecenter.app.BleCenterApp
import com.blecenter.app.data.CenterStateHolder
import com.blecenter.app.service.BleCenterForegroundService
import com.blecenter.app.service.KeepAliveWatchdog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class NotificationActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as? BleCenterApp
        when (intent.action) {
            ACTION_STOP_ALARM -> CenterStateHolder.onStopAlarm?.invoke()
            ACTION_CANCEL_COUNTDOWN -> CenterStateHolder.onCancelCountdown?.invoke()
            ACTION_PROBE_NOW -> {
                CenterStateHolder.onForceSpaceProbeNow?.invoke()
                CenterStateHolder.onRefreshDevices?.invoke()
            }
            ACTION_DISMISS_CASE -> CenterStateHolder.onDismissCaseAlertSession?.invoke()
            ACTION_DISMISS_ITEM -> {
                val id = intent.getStringExtra(EXTRA_ITEM_ID)
                if (!id.isNullOrBlank()) {
                    CenterStateHolder.onDismissItemAlertSession?.invoke(id)
                }
            }
            ACTION_TOGGLE_ARM -> {
                val pending = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        app?.settingsRepository?.update { it.copy(isArmed = !it.isArmed, snoozeUntilMs = 0L) }
                        BleCenterForegroundService.startOrEnsureRunning(context, "通知栏切换总警戒")
                    } finally {
                        pending.finish()
                    }
                }
            }
            ACTION_SNOOZE_30 -> {
                val pending = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        val until = System.currentTimeMillis() + 30 * 60_000L
                        app?.settingsRepository?.update { it.copy(snoozeUntilMs = until) }
                        KeepAliveWatchdog.scheduleSnoozeResume(context, until)
                        CenterStateHolder.onCancelCountdown?.invoke()
                    } finally {
                        pending.finish()
                    }
                }
            }
        }
    }

    companion object {
        const val ACTION_STOP_ALARM = "com.blecenter.app.action.STOP_ALARM"
        const val ACTION_CANCEL_COUNTDOWN = "com.blecenter.app.action.CANCEL_COUNTDOWN"
        const val ACTION_TOGGLE_ARM = "com.blecenter.app.action.TOGGLE_ARM"
        const val ACTION_SNOOZE_30 = "com.blecenter.app.action.SNOOZE_30"
        const val ACTION_PROBE_NOW = "com.blecenter.app.action.PROBE_NOW"
        const val ACTION_DISMISS_CASE = "com.blecenter.app.action.DISMISS_CASE"
        const val ACTION_DISMISS_ITEM = "com.blecenter.app.action.DISMISS_ITEM"
        const val EXTRA_ITEM_ID = "extra_item_id"
    }
}
