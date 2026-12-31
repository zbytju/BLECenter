package com.blecenter.app.shizuku

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import com.blecenter.app.BuildConfig
import com.blecenter.app.data.ShizukuStatus
import rikka.shizuku.Shizuku

/**
 * Unified Shizuku manager coordinating both silent Wi-Fi control and low-level Bluetooth stack inspection
 * through a single bound UID-2000 UserService.
 */
class ShizukuBleCenterManager(
    private val context: Context,
    private val onStatusChanged: (ShizukuStatus) -> Unit
) {
    @Volatile
    private var service: IShizukuBleCenterService? = null

    @Volatile
    private var bindingInProgress: Boolean = false

    @Volatile
    private var bindStartedAtMs: Long = 0L

    @Volatile
    var currentStatus: ShizukuStatus = ShizukuStatus.NOT_INSTALLED
        private set

    private val userServiceArgs = Shizuku.UserServiceArgs(
        ComponentName(BuildConfig.APPLICATION_ID, ShizukuBleCenterUserService::class.java.name)
    )
        .daemon(false)
        .processNameSuffix("shizuku_blecenter")
        .debuggable(BuildConfig.DEBUG)
        .version(BuildConfig.VERSION_CODE)

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            bindingInProgress = false
            if (binder != null && binder.pingBinder()) {
                service = IShizukuBleCenterService.Stub.asInterface(binder)
                updateStatus(ShizukuStatus.BOUND)
            } else {
                service = null
                refreshStatus()
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            bindingInProgress = false
            service = null
            refreshStatus()
        }
    }

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        refreshStatus()
        if (hasPermission()) {
            bindServiceIfPossible()
        }
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        bindingInProgress = false
        service = null
        refreshStatus()
    }

    private val permissionResultListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode == SHIZUKU_PERMISSION_REQUEST_CODE) {
            if (grantResult == PackageManager.PERMISSION_GRANTED) {
                updateStatus(ShizukuStatus.AUTHORIZED)
                bindServiceIfPossible()
            } else {
                refreshStatus()
            }
        }
    }

    fun start() {
        runCatching {
            Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
            Shizuku.addBinderDeadListener(binderDeadListener)
            Shizuku.addRequestPermissionResultListener(permissionResultListener)
        }
        refreshStatus()
        if (hasPermission()) {
            bindServiceIfPossible()
        }
    }

    fun stop() {
        runCatching {
            Shizuku.removeBinderReceivedListener(binderReceivedListener)
            Shizuku.removeBinderDeadListener(binderDeadListener)
            Shizuku.removeRequestPermissionResultListener(permissionResultListener)
        }
        unbindService()
    }

    fun isShizukuInstalled(): Boolean {
        if (runCatching { Shizuku.pingBinder() }.getOrDefault(false)) return true
        return runCatching {
            context.packageManager.getPackageInfo("moe.shizuku.privileged.api", 0)
            true
        }.getOrDefault(false)
    }

    fun isBinderAlive(): Boolean = runCatching { Shizuku.pingBinder() }.getOrDefault(false)

    fun hasPermission(): Boolean {
        if (!isBinderAlive()) return false
        return runCatching {
            !Shizuku.isPreV11() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
    }

    fun requestPermissionOrBind(): Boolean {
        refreshStatus()
        if (!isBinderAlive()) return false
        return if (hasPermission()) {
            bindServiceIfPossible()
            true
        } else {
            runCatching {
                Shizuku.requestPermission(SHIZUKU_PERMISSION_REQUEST_CODE)
                true
            }.getOrDefault(false)
        }
    }

    fun refreshStatus(): ShizukuStatus {
        val status = when {
            !isShizukuInstalled() -> ShizukuStatus.NOT_INSTALLED
            !isBinderAlive() -> ShizukuStatus.NOT_RUNNING
            !hasPermission() -> ShizukuStatus.UNAUTHORIZED
            service?.asBinder()?.pingBinder() == true -> ShizukuStatus.BOUND
            else -> ShizukuStatus.AUTHORIZED
        }
        updateStatus(status)
        if (status == ShizukuStatus.AUTHORIZED && !bindingInProgress) {
            bindServiceIfPossible()
        }
        return status
    }

    fun bindServiceIfPossible() {
        if (service?.asBinder()?.pingBinder() == true) {
            updateStatus(ShizukuStatus.BOUND)
            return
        }
        val now = System.currentTimeMillis()
        if (bindingInProgress && (now - bindStartedAtMs) >= BIND_TIMEOUT_MS) {
            bindingInProgress = false
        }
        if (bindingInProgress || !hasPermission()) return
        bindingInProgress = true
        bindStartedAtMs = now
        updateStatus(ShizukuStatus.AUTHORIZED)
        runCatching {
            Shizuku.bindUserService(userServiceArgs, serviceConnection)
        }.onFailure {
            bindingInProgress = false
            refreshStatus()
        }
    }

    fun unbindService() {
        bindingInProgress = false
        val current = service
        service = null
        if (current != null) {
            runCatching { Shizuku.unbindUserService(userServiceArgs, serviceConnection, true) }
        }
    }

    fun isBound(): Boolean = service?.asBinder()?.pingBinder() == true

    private fun ensureBoundServiceWait(): IShizukuBleCenterService? {
        service?.takeIf { runCatching { it.asBinder().pingBinder() }.getOrDefault(false) }?.let { return it }
        service = null
        val st = refreshStatus()
        if (st == ShizukuStatus.AUTHORIZED) {
            bindServiceIfPossible()
            repeat(10) {
                runCatching { Thread.sleep(150L) }
                service?.takeIf { runCatching { it.asBinder().pingBinder() }.getOrDefault(false) }?.let { return it }
            }
        }
        return null
    }

    // ---- Wi-Fi Operations ----

    fun setWifiEnabled(enabled: Boolean): Pair<Boolean, String> {
        val svc = ensureBoundServiceWait()
        if (svc == null) {
            return false to "Shizuku 未就绪（${currentStatus.label}）"
        }
        return runCatching {
            val res = svc.setWifiEnabled(enabled) ?: "ERR:null"
            res.startsWith("OK:") to res
        }.getOrElse { err ->
            service = null
            refreshStatus()
            false to "Shizuku 调用异常: ${err.message}"
        }
    }

    fun reconnectWifi(preferredSsid: String = ""): Pair<Boolean, String> {
        val svc = ensureBoundServiceWait()
        if (svc == null) {
            return false to "Shizuku 未就绪（${currentStatus.label}）"
        }
        return runCatching {
            val res = svc.reconnectWifi(preferredSsid) ?: "ERR:null"
            res.startsWith("OK:") to res
        }.getOrElse { err ->
            service = null
            refreshStatus()
            false to "Wi-Fi 自愈调用异常: ${err.message}"
        }
    }

    fun queryConnectedWifiSsid(): String? {
        val svc = service ?: return null
        if (!svc.asBinder().pingBinder()) return null
        val summary = runCatching { svc.getWifiStatusSummary() }.getOrNull().orEmpty()
        if (summary.isBlank() || summary.startsWith("ERR:")) return null
        val m = CONNECTED_TO_SSID_REGEX.find(summary) ?: SSID_REGEX.find(summary) ?: return null
        val ssid = m.groupValues[1].trim().removeSurrounding("\"")
        return ssid.takeIf { it.isNotBlank() && !it.equals("<unknown ssid>", ignoreCase = true) }
    }

    // ---- Bluetooth Stack Operations ----

    fun dumpBluetoothManager(): String {
        val svc = service ?: return ""
        if (!svc.asBinder().pingBinder()) {
            refreshStatus()
            return ""
        }
        return runCatching { svc.dumpBluetoothManager().orEmpty() }.getOrElse {
            service = null
            refreshStatus()
            ""
        }
    }

    private fun updateStatus(status: ShizukuStatus) {
        if (currentStatus != status) {
            currentStatus = status
            onStatusChanged(status)
        }
    }

    companion object {
        private const val SHIZUKU_PERMISSION_REQUEST_CODE = 1018
        private const val BIND_TIMEOUT_MS = 12_000L
        private val CONNECTED_TO_SSID_REGEX = Regex("""connected to "([^"]+)"""", RegexOption.IGNORE_CASE)
        private val SSID_REGEX = Regex("""SSID:\s*"?([^",\r\n]+)"?""")
    }
}
