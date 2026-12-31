package com.blecenter.app.service

import android.service.notification.NotificationListenerService
import com.blecenter.app.data.CenterStateHolder

class CenterNotificationListenerService : NotificationListenerService() {
    override fun onListenerConnected() {
        super.onListenerConnected()
        CenterStateHolder.update { it.copy(notificationListenerBound = true) }
        BleCenterForegroundService.startOrEnsureRunning(applicationContext, "系统通知监听保活拉起")
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        CenterStateHolder.update { it.copy(notificationListenerBound = false) }
    }
}
