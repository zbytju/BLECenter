package com.blecenter.app.service

import android.companion.CompanionDeviceService
import android.os.Build
import androidx.annotation.RequiresApi

@RequiresApi(Build.VERSION_CODES.S)
@Suppress("OVERRIDE_DEPRECATION")
class CenterCompanionService : CompanionDeviceService() {
    override fun onDeviceAppeared(address: String) {
        BleCenterForegroundService.startOrEnsureRunning(applicationContext, "伴随设备硬件唤醒 ($address)")
    }

    override fun onDeviceDisappeared(address: String) {
        BleCenterForegroundService.startOrEnsureRunning(applicationContext, "伴随设备离场唤醒 ($address)")
    }
}
