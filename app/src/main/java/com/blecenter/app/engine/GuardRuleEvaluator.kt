package com.blecenter.app.engine

import android.content.Context
import com.blecenter.app.data.CenterSettings
import com.blecenter.app.data.UnlockedBehavior

sealed interface DisconnectDecision {
    data object TriggerAlarm : DisconnectDecision
    data class GentleNotify(val reason: String) : DisconnectDecision
    data class Suppress(val reason: String) : DisconnectDecision
}

object GuardRuleEvaluator {

    fun currentEnvironmentSuppression(
        context: Context,
        settings: CenterSettings,
        activeSafeZoneNames: List<String> = emptyList(),
        wifiSsidOverride: String? = null
    ): String? {
        val now = System.currentTimeMillis()
        if (!settings.isArmed) return "已手动暂停全局守护"
        if (settings.isSnoozed(now)) {
            val minsLeft = ((settings.snoozeUntilMs - now) / 60_000L).coerceAtLeast(1L)
            return "小睡暂停中（剩余约 ${minsLeft} 分钟）"
        }
        if (settings.ignoreAirplaneMode && SystemContextHelper.isAirplaneModeOn(context)) {
            return "飞行模式自动暂停"
        }
        if (settings.pauseWhileCharging && SystemContextHelper.isCharging(context)) {
            return "充电状态自动暂停"
        }
        if (settings.respectSystemSleepDnd && SystemContextHelper.isSystemSleepOrDndActive(context)) {
            return "系统睡眠/勿扰模式自动静默"
        }
        if (settings.enableQuietHours &&
            SystemContextHelper.isWithinQuietHours(settings.quietStartMinutes, settings.quietEndMinutes)
        ) {
            return "夜间免打扰时段自动暂停"
        }
        if (settings.phoneExemptInSafeZone && activeSafeZoneNames.isNotEmpty()) {
            return "位于安全空间「${activeSafeZoneNames.first()}」中"
        }
        if (settings.enableTrustedWifi && settings.trustedWifiSsids.isNotEmpty()) {
            val ssid = wifiSsidOverride ?: SystemContextHelper.getCurrentWifiSsid(context)
            if (ssid != null && settings.trustedWifiSsids.any { it.equals(ssid, ignoreCase = true) }) {
                return "已连可信 Wi-Fi ($ssid)"
            }
        }
        return null
    }

    fun evaluatePhoneDisconnect(
        context: Context,
        settings: CenterSettings,
        lastDismissedAtMs: Long,
        bluetoothAdapterEnabled: Boolean,
        activeSafeZoneNames: List<String> = emptyList(),
        wifiSsidOverride: String? = null
    ): DisconnectDecision {
        val now = System.currentTimeMillis()
        if (!settings.isArmed) return DisconnectDecision.Suppress("守护总开关未开启")
        if (settings.isSnoozed(now)) return DisconnectDecision.Suppress("处于临时小睡暂停期间")
        if (settings.ignoreManualBluetoothOff && !bluetoothAdapterEnabled) {
            return DisconnectDecision.Suppress("检测到手机蓝牙已主动关闭")
        }
        if (settings.ignoreAirplaneMode && SystemContextHelper.isAirplaneModeOn(context)) {
            return DisconnectDecision.Suppress("手机处于飞行模式")
        }
        if (settings.pauseWhileCharging && SystemContextHelper.isCharging(context)) {
            return DisconnectDecision.Suppress("手机正在充电（充电免打扰）")
        }
        if (settings.pauseDuringPhoneCall && SystemContextHelper.isInPhoneCall(context)) {
            return DisconnectDecision.Suppress("正在通话中（通话免打扰）")
        }
        if (settings.respectSystemSleepDnd && SystemContextHelper.isSystemSleepOrDndActive(context)) {
            return DisconnectDecision.Suppress("手机处于系统睡眠/勿扰模式（自动静默）")
        }
        if (settings.enableQuietHours &&
            SystemContextHelper.isWithinQuietHours(settings.quietStartMinutes, settings.quietEndMinutes)
        ) {
            return DisconnectDecision.Suppress("处于夜间免打扰时段内")
        }
        if (settings.phoneExemptInSafeZone && activeSafeZoneNames.isNotEmpty()) {
            return DisconnectDecision.Suppress("处于安全空间「${activeSafeZoneNames.first()}」豁免中")
        }
        if (settings.enableTrustedWifi && settings.trustedWifiSsids.isNotEmpty()) {
            val ssid = wifiSsidOverride ?: SystemContextHelper.getCurrentWifiSsid(context)
            if (ssid != null && settings.trustedWifiSsids.any { it.equals(ssid, ignoreCase = true) }) {
                return DisconnectDecision.Suppress("连接在可信 Wi-Fi「$ssid」中")
            }
        }
        if (settings.alarmCooldownSeconds > 0 &&
            lastDismissedAtMs > 0L &&
            (now - lastDismissedAtMs) < settings.alarmCooldownSeconds * 1000L
        ) {
            return DisconnectDecision.Suppress("处于手动关闭后的冷却期内")
        }

        val locked = SystemContextHelper.isScreenLocked(context)
        if (!locked) {
            if (settings.onlyTriggerWhenLocked) {
                return DisconnectDecision.Suppress("当前处于解锁使用状态（已开启仅锁屏报警）")
            }
            return when (settings.unlockedBehavior) {
                UnlockedBehavior.IGNORE -> DisconnectDecision.Suppress("当前已解锁使用手机，自动忽略")
                UnlockedBehavior.GENTLE_NOTIFICATION -> DisconnectDecision.GentleNotify("手机已解锁，改为温和通知提醒")
                UnlockedBehavior.ALARM_ANYWAY -> DisconnectDecision.TriggerAlarm
            }
        }

        return DisconnectDecision.TriggerAlarm
    }
}
