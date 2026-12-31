package com.blecenter.app.engine

import android.Manifest
import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.app.NotificationManager
import android.bluetooth.BluetoothManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.telecom.TelecomManager
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import com.blecenter.app.service.CenterAccessibilityService
import com.blecenter.app.service.CenterNotificationListenerService
import java.util.Calendar

data class KeepAliveHealthItem(
    val id: String,
    val title: String,
    val description: String,
    val isOk: Boolean,
    val optional: Boolean = false
)

object SystemContextHelper {

    fun hasBluetoothPermissions(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH) == PackageManager.PERMISSION_GRANTED
        }
    }

    fun hasNotificationPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else true
    }

    fun hasLocationPermission(context: Context): Boolean {
        return ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    }

    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return false
        return pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    fun canDrawOverlays(context: Context): Boolean = Settings.canDrawOverlays(context)

    fun hasDndPolicyAccess(context: Context): Boolean {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return false
        return nm.isNotificationPolicyAccessGranted
    }

    fun canUseFullScreenIntent(context: Context): Boolean {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return true
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            nm.canUseFullScreenIntent()
        } else true
    }

    fun isNotificationListenerEnabled(context: Context): Boolean {
        val cn = ComponentName(context, CenterNotificationListenerService::class.java)
        val flat = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners") ?: return false
        return flat.contains(cn.flattenToString()) || flat.contains(cn.flattenToShortString())
    }

    fun isAccessibilityServiceEnabled(context: Context): Boolean {
        val cn = ComponentName(context, CenterAccessibilityService::class.java)
        val flat = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        return flat.contains(cn.flattenToString()) || flat.contains(cn.flattenToShortString())
    }

    fun isScreenLocked(context: Context): Boolean {
        val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager ?: return false
        return km.isKeyguardLocked
    }

    fun isScreenInteractive(context: Context): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return true
        return pm.isInteractive
    }

    fun isAirplaneModeOn(context: Context): Boolean {
        return Settings.Global.getInt(context.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) != 0
    }

    fun isCharging(context: Context): Boolean {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return false
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        return status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
    }

    fun isSystemSleepOrDndActive(context: Context): Boolean {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return false
        return runCatching {
            nm.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL
        }.getOrDefault(false)
    }

    @SuppressLint("MissingPermission")
    fun isInPhoneCall(context: Context): Boolean {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        if (am != null && (am.mode == AudioManager.MODE_IN_CALL || am.mode == AudioManager.MODE_IN_COMMUNICATION || am.mode == AudioManager.MODE_RINGTONE)) {
            return true
        }
        val tm = context.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
        if (tm != null && ContextCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED) {
            if (runCatching { tm.isInCall }.getOrDefault(false)) return true
        }
        val tel = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
        if (tel != null && ContextCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED) {
            @Suppress("DEPRECATION")
            val state = runCatching { tel.callState }.getOrDefault(TelephonyManager.CALL_STATE_IDLE)
            if (state != TelephonyManager.CALL_STATE_IDLE) return true
        }
        return false
    }

    fun isBluetoothEnabled(context: Context): Boolean {
        val bm = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        return bm?.adapter?.isEnabled == true
    }

    fun isWifiEnabled(context: Context): Boolean {
        val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return false
        return runCatching { wm.isWifiEnabled }.getOrDefault(false)
    }

    fun isHotspotActive(context: Context): Boolean {
        val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return false
        return runCatching {
            val method = wm.javaClass.getDeclaredMethod("isWifiApEnabled")
            method.isAccessible = true
            (method.invoke(wm) as? Boolean) == true
        }.getOrDefault(false)
    }

    fun isWifiInternetValidated(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val active = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    @SuppressLint("MissingPermission")
    fun getCurrentWifiSsid(context: Context): String? {
        if (!hasLocationPermission(context)) return null
        val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager ?: return null
        @Suppress("DEPRECATION")
        val raw = runCatching { wm.connectionInfo?.ssid }.getOrNull() ?: return null
        val cleaned = raw.trim().removeSurrounding("\"")
        return cleaned.takeIf { it.isNotBlank() && !it.equals("<unknown ssid>", ignoreCase = true) }
    }

    fun isWithinQuietHours(startMinutes: Int, endMinutes: Int, nowMs: Long = System.currentTimeMillis()): Boolean {
        val cal = Calendar.getInstance().apply { timeInMillis = nowMs }
        val nowMin = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        return if (startMinutes <= endMinutes) {
            nowMin in startMinutes until endMinutes
        } else {
            nowMin >= startMinutes || nowMin < endMinutes
        }
    }

    fun buildKeepAliveChecklist(
        context: Context,
        shizukuBound: Boolean,
        needLocationForTrustedWifi: Boolean
    ): List<KeepAliveHealthItem> {
        return listOf(
            KeepAliveHealthItem("bt", "附近蓝牙连接与扫描权限", "监控手表、耳机盒、空间锚点与随身信标的基础权限", hasBluetoothPermissions(context)),
            KeepAliveHealthItem("notif", "通知与常驻状态栏权限", "维持前台守护常驻与遗落/点名提醒推送", hasNotificationPermission(context)),
            KeepAliveHealthItem("battery", "忽略电池优化（Doze 白名单）", "防止息屏进入深度休眠后停止硬件 BLE 监听", isIgnoringBatteryOptimizations(context)),
            KeepAliveHealthItem("overlay", "悬浮窗 / 后台弹窗权限", "支持锁屏点亮全屏红屏警报页", canDrawOverlays(context)),
            KeepAliveHealthItem("fsi", "全屏锁屏提醒权限", "Android 14+ 锁屏直接拉起全屏警报页", canUseFullScreenIntent(context)),
            KeepAliveHealthItem("dnd", "勿扰模式穿透权限", "保证手机防丢警报在静音/勿扰下依然响铃（并读取睡眠勿扰状态）", hasDndPolicyAccess(context)),
            KeepAliveHealthItem("nl", "系统通知监听保活（Layer 3）", "由系统托管绑定，后台被回收时自动拉活主服务", isNotificationListenerEnabled(context)),
            KeepAliveHealthItem("acc", "零隐私无障碍防杀锚点（Layer 4）", "canRetrieveWindowContent=false 零屏幕读取，极致抗杀", isAccessibilityServiceEnabled(context)),
            KeepAliveHealthItem("shizuku", "Shizuku 统一底层通道（推荐）", "免 Root 实现无感开关 Wi-Fi 与蓝牙栈 BQR 预警", shizukuBound, optional = true),
            KeepAliveHealthItem("loc", "Wi-Fi SSID 定位权限（按需）", "仅开启可信 Wi-Fi 白名单且未用 Shizuku 时需要，从不调用 GPS", !needLocationForTrustedWifi || hasLocationPermission(context), optional = !needLocationForTrustedWifi)
        )
    }

    fun openAppStartupManagement(context: Context): Boolean {
        val candidates = listOf(
            ComponentName("com.hihonor.systemmanager", "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
            ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
            ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
            ComponentName("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
            ComponentName("com.oplus.safecenter", "com.oplus.safecenter.permission.startup.StartupAppListActivity"),
            ComponentName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity")
        )
        for (cn in candidates) {
            val intent = Intent().setComponent(cn).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { context.startActivity(intent); true }.getOrDefault(false)) {
                return true
            }
        }
        return runCatching {
            context.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            true
        }.getOrDefault(false)
    }

    fun openBatteryOptimizationSettings(context: Context) {
        val req = Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:${context.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (!runCatching { context.startActivity(req); true }.getOrDefault(false)) {
            runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }
    }
}
