package com.blecenter.app.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.blecenter.app.service.BleCenterForegroundService

class SystemEventReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val reason = when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_LOCKED_BOOT_COMPLETED -> "系统开机自动拉起"
            Intent.ACTION_MY_PACKAGE_REPLACED -> "应用更新完成自动拉起"
            Intent.ACTION_POWER_CONNECTED -> "接通电源巡检拉活"
            Intent.ACTION_POWER_DISCONNECTED -> "断开电源巡检拉活"
            else -> "系统广播拉活 (${intent.action})"
        }
        BleCenterForegroundService.startOrEnsureRunning(context, reason)
    }
}
