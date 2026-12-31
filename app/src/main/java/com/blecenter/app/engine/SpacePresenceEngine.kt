package com.blecenter.app.engine

import com.blecenter.app.data.CenterSettings
import com.blecenter.app.data.SpaceAnchor
import com.blecenter.app.data.SpacePresenceState

data class WifiEnvironmentSnapshot(
    val nowMs: Long,
    val anyWifiAnchorDetected: Boolean,
    val detectedAnchorName: String?,
    val bestRssi: Int?,
    val wifiEnabled: Boolean,
    val wifiHasInternet: Boolean,
    val currentWifiSsid: String?,
    val bluetoothEnabled: Boolean,
    val airplaneModeOn: Boolean,
    val hotspotActive: Boolean,
    val inPhoneCall: Boolean,
    val shizukuHealthy: Boolean = true
)

sealed class SpaceWifiCommand {
    data class TurnWifiOn(val reason: String, val anchorName: String?) : SpaceWifiCommand()
    data class TurnWifiOff(val reason: String) : SpaceWifiCommand()
    data class RequestConfirmRescan(val reason: String) : SpaceWifiCommand()
    data class TriggerWifiSelfHeal(val reason: String) : SpaceWifiCommand()
    data class GuardBlocked(val title: String, val detail: String) : SpaceWifiCommand()
}

data class SpaceWifiDecisionOutput(
    val presenceState: SpacePresenceState,
    val leavingRemainingSeconds: Int?,
    val commands: List<SpaceWifiCommand>
)

enum class ManualWifiOverrideBlock {
    NONE,
    BLOCK_WIFI_ON,
    BLOCK_WIFI_OFF
}

enum class ManualWifiOverrideOutcome {
    ACTIVATED_BLOCK_WIFI_ON,
    ACTIVATED_BLOCK_WIFI_OFF,
    CLEARED,
    IGNORED
}

enum class PendingShizukuWifiAction {
    NONE,
    TURN_ON,
    TURN_OFF
}

private enum class WifiOffGuardType {
    HOTSPOT,
    IN_CALL,
    TRUSTED_WIFI,
    MANUAL_COOLDOWN
}

private data class WifiOffGuardHit(
    val type: WifiOffGuardType,
    val detail: String
)

/**
 * Battle-tested BlueAnchor v1.0.3 edge-triggered Wi-Fi presence decision engine:
 * - Multi-anchor OR presence with per-anchor RSSI hysteresis
 * - Directional manual Wi-Fi cooldown + automatic deferred Wi-Fi ON recovery
 * - Call-end deferred Wi-Fi OFF + Shizuku reconnect deferred action recovery
 * - Optional in-range Wi-Fi no-internet self-healing
 */
class SpaceWifiDecisionEngine {

    private var confirmedState: SpacePresenceState = SpacePresenceState.UNKNOWN
    private var enterCandidateSinceMs: Long = 0L
    private var exitCandidateSinceMs: Long = 0L
    private var confirmRescanRequestedForExit: Boolean = false
    private var confirmRescanCompletedAtMs: Long = 0L

    private var manualOverrideUntilMs: Long = 0L
    private var manualOverrideBlock: ManualWifiOverrideBlock = ManualWifiOverrideBlock.NONE
    private var pendingWifiOnAfterCooldown: Boolean = false
    private var pendingWifiOffAfterCall: Boolean = false
    private var pendingActionAfterShizuku: PendingShizukuWifiAction = PendingShizukuWifiAction.NONE
    private var noInternetSinceMs: Long = 0L
    private var lastSelfHealAtMs: Long = 0L
    private var lastGuardReasonKey: String? = null

    @Synchronized
    fun currentManualOverrideUntilMs(): Long =
        if (manualOverrideBlock == ManualWifiOverrideBlock.NONE) 0L else manualOverrideUntilMs

    @Synchronized
    fun recordManualWifiChange(
        nowMs: Long,
        wifiEnabled: Boolean,
        cooldownMinutes: Int
    ): ManualWifiOverrideOutcome {
        if (manualOverrideUntilMs > 0L && nowMs >= manualOverrideUntilMs) {
            manualOverrideUntilMs = 0L
            manualOverrideBlock = ManualWifiOverrideBlock.NONE
        }

        val isPresentSteady = confirmedState == SpacePresenceState.PRESENT && exitCandidateSinceMs == 0L
        val isLeaving = confirmedState == SpacePresenceState.PRESENT && exitCandidateSinceMs > 0L
        val isEntering = confirmedState == SpacePresenceState.UNKNOWN && enterCandidateSinceMs > 0L
        val isAbsent = confirmedState == SpacePresenceState.ABSENT

        pendingActionAfterShizuku = PendingShizukuWifiAction.NONE
        pendingWifiOffAfterCall = false

        return if (!wifiEnabled) {
            if (isPresentSteady || isEntering) {
                if (cooldownMinutes <= 0) ManualWifiOverrideOutcome.IGNORED else {
                    manualOverrideUntilMs = nowMs + cooldownMinutes * 60_000L
                    manualOverrideBlock = ManualWifiOverrideBlock.BLOCK_WIFI_ON
                    pendingWifiOnAfterCooldown = false
                    ManualWifiOverrideOutcome.ACTIVATED_BLOCK_WIFI_ON
                }
            } else if (manualOverrideBlock == ManualWifiOverrideBlock.BLOCK_WIFI_OFF && nowMs < manualOverrideUntilMs) {
                manualOverrideUntilMs = 0L
                manualOverrideBlock = ManualWifiOverrideBlock.NONE
                lastGuardReasonKey = null
                ManualWifiOverrideOutcome.CLEARED
            } else ManualWifiOverrideOutcome.IGNORED
        } else {
            if (isAbsent || isLeaving) {
                if (cooldownMinutes <= 0) ManualWifiOverrideOutcome.IGNORED else {
                    manualOverrideUntilMs = nowMs + cooldownMinutes * 60_000L
                    manualOverrideBlock = ManualWifiOverrideBlock.BLOCK_WIFI_OFF
                    ManualWifiOverrideOutcome.ACTIVATED_BLOCK_WIFI_OFF
                }
            } else if (manualOverrideBlock == ManualWifiOverrideBlock.BLOCK_WIFI_ON && nowMs < manualOverrideUntilMs) {
                manualOverrideUntilMs = 0L
                manualOverrideBlock = ManualWifiOverrideBlock.NONE
                pendingWifiOnAfterCooldown = false
                lastGuardReasonKey = null
                ManualWifiOverrideOutcome.CLEARED
            } else ManualWifiOverrideOutcome.IGNORED
        }
    }

    @Synchronized
    fun clearManualOverride() {
        val wasBlockingOn = manualOverrideBlock == ManualWifiOverrideBlock.BLOCK_WIFI_ON
        manualOverrideUntilMs = 0L
        manualOverrideBlock = ManualWifiOverrideBlock.NONE
        lastGuardReasonKey = null
        if (confirmedState == SpacePresenceState.PRESENT && (wasBlockingOn || pendingWifiOnAfterCooldown)) {
            pendingWifiOnAfterCooldown = true
        }
    }

    @Synchronized
    fun markConfirmRescanDone(nowMs: Long) {
        confirmRescanCompletedAtMs = nowMs
    }

    @Synchronized
    fun recordWifiSwitchFailedDueToShizuku(targetWifiEnabled: Boolean) {
        pendingActionAfterShizuku = when {
            targetWifiEnabled && confirmedState == SpacePresenceState.PRESENT && exitCandidateSinceMs == 0L ->
                PendingShizukuWifiAction.TURN_ON
            !targetWifiEnabled && confirmedState == SpacePresenceState.ABSENT ->
                PendingShizukuWifiAction.TURN_OFF
            else -> PendingShizukuWifiAction.NONE
        }
    }

    @Synchronized
    fun reset() {
        confirmedState = SpacePresenceState.UNKNOWN
        enterCandidateSinceMs = 0L
        exitCandidateSinceMs = 0L
        confirmRescanRequestedForExit = false
        confirmRescanCompletedAtMs = 0L
        pendingWifiOnAfterCooldown = false
        pendingWifiOffAfterCall = false
        pendingActionAfterShizuku = PendingShizukuWifiAction.NONE
        noInternetSinceMs = 0L
        lastGuardReasonKey = null
    }

    @Synchronized
    fun evaluate(settings: CenterSettings, env: WifiEnvironmentSnapshot): SpaceWifiDecisionOutput {
        val commands = mutableListOf<SpaceWifiCommand>()

        if (manualOverrideUntilMs > 0L && env.nowMs >= manualOverrideUntilMs) {
            manualOverrideUntilMs = 0L
            manualOverrideBlock = ManualWifiOverrideBlock.NONE
        }

        if (!settings.enableSpaceWifiControl || !settings.isEffectivelyActive(env.nowMs) || settings.enabledWifiSpaceAnchors().isEmpty()) {
            enterCandidateSinceMs = 0L
            exitCandidateSinceMs = 0L
            noInternetSinceMs = 0L
            return SpaceWifiDecisionOutput(SpacePresenceState.PAUSED, null, emptyList())
        }

        if (settings.pauseWifiWhenBluetoothOff && !env.bluetoothEnabled) {
            enterCandidateSinceMs = 0L
            exitCandidateSinceMs = 0L
            emitGuardOnce(commands, "bt_off", "蓝牙已关闭，暂停空间自动控网", "不会因本机关闭蓝牙而误关 Wi-Fi")
            return SpaceWifiDecisionOutput(SpacePresenceState.PAUSED, null, commands)
        }
        if (settings.pauseWifiInAirplaneMode && env.airplaneModeOn) {
            enterCandidateSinceMs = 0L
            exitCandidateSinceMs = 0L
            emitGuardOnce(commands, "airplane", "飞行模式中，暂停空间自动控网", "退出飞行模式后自动恢复")
            return SpaceWifiDecisionOutput(SpacePresenceState.PAUSED, null, commands)
        }

        if (env.anyWifiAnchorDetected) {
            exitCandidateSinceMs = 0L
            confirmRescanRequestedForExit = false
            confirmRescanCompletedAtMs = 0L

            if (confirmedState != SpacePresenceState.PRESENT) {
                if (enterCandidateSinceMs == 0L) enterCandidateSinceMs = env.nowMs
                val elapsedSec = (env.nowMs - enterCandidateSinceMs) / 1000L
                if (elapsedSec >= settings.enterDebounceSeconds) {
                    val prev = confirmedState
                    confirmedState = SpacePresenceState.PRESENT
                    enterCandidateSinceMs = 0L
                    lastGuardReasonKey = null
                    pendingActionAfterShizuku = PendingShizukuWifiAction.NONE
                    pendingWifiOffAfterCall = false

                    if (!env.wifiEnabled) {
                        val blockReason = checkWifiOnGuard(settings, env)
                        if (blockReason != null) {
                            if (manualOverrideBlock == ManualWifiOverrideBlock.BLOCK_WIFI_ON && env.nowMs < manualOverrideUntilMs) {
                                pendingWifiOnAfterCooldown = true
                            }
                            emitGuardOnce(commands, "on_$blockReason", "跳过自动开启 Wi-Fi", blockReason)
                        } else {
                            pendingWifiOnAfterCooldown = false
                            val label = env.detectedAnchorName ?: "空间锚点"
                            val edgeDesc = if (prev == SpacePresenceState.UNKNOWN) "首次识别到【$label】" else "重新进入【$label】范围"
                            commands += SpaceWifiCommand.TurnWifiOn(edgeDesc, env.detectedAnchorName)
                        }
                    } else {
                        pendingWifiOnAfterCooldown = false
                    }
                }
            } else {
                if (env.wifiEnabled) {
                    pendingWifiOnAfterCooldown = false
                    if (pendingActionAfterShizuku == PendingShizukuWifiAction.TURN_ON) {
                        pendingActionAfterShizuku = PendingShizukuWifiAction.NONE
                    }
                } else if (pendingWifiOnAfterCooldown) {
                    if (checkWifiOnGuard(settings, env) == null) {
                        pendingWifiOnAfterCooldown = false
                        pendingActionAfterShizuku = PendingShizukuWifiAction.NONE
                        lastGuardReasonKey = null
                        val label = env.detectedAnchorName ?: "空间锚点"
                        commands += SpaceWifiCommand.TurnWifiOn("手动冷静期已解除，补开【$label】在场 Wi-Fi", env.detectedAnchorName)
                    }
                } else if (pendingActionAfterShizuku == PendingShizukuWifiAction.TURN_ON && env.shizukuHealthy) {
                    val blockReason = checkWifiOnGuard(settings, env)
                    pendingActionAfterShizuku = PendingShizukuWifiAction.NONE
                    if (blockReason != null) {
                        if (manualOverrideBlock == ManualWifiOverrideBlock.BLOCK_WIFI_ON && env.nowMs < manualOverrideUntilMs) {
                            pendingWifiOnAfterCooldown = true
                        }
                        emitGuardOnce(commands, "on_$blockReason", "跳过补开 Wi-Fi", blockReason)
                    } else {
                        lastGuardReasonKey = null
                        val label = env.detectedAnchorName ?: "空间锚点"
                        commands += SpaceWifiCommand.TurnWifiOn("Shizuku 已恢复，补开【$label】在场 Wi-Fi", env.detectedAnchorName)
                    }
                }
                evaluateSelfHeal(settings, env, commands)
            }

            return SpaceWifiDecisionOutput(
                presenceState = if (confirmedState == SpacePresenceState.PRESENT) SpacePresenceState.PRESENT else SpacePresenceState.UNKNOWN,
                leavingRemainingSeconds = null,
                commands = commands
            )
        } else {
            enterCandidateSinceMs = 0L
            noInternetSinceMs = 0L

            if (confirmedState == SpacePresenceState.UNKNOWN) {
                confirmedState = SpacePresenceState.ABSENT
                return SpaceWifiDecisionOutput(SpacePresenceState.ABSENT, null, emptyList())
            }

            if (confirmedState == SpacePresenceState.ABSENT) {
                if (!env.wifiEnabled) {
                    if (pendingActionAfterShizuku == PendingShizukuWifiAction.TURN_OFF) {
                        pendingActionAfterShizuku = PendingShizukuWifiAction.NONE
                    }
                    pendingWifiOffAfterCall = false
                } else if (pendingWifiOffAfterCall && (!settings.pauseWifiInCall || !env.inPhoneCall)) {
                    val hit = checkWifiOffGuard(settings, env)
                    pendingWifiOffAfterCall = false
                    if (hit != null) {
                        emitGuardOnce(commands, "off_${hit.detail}", "已离场，但触发防误关保护", hit.detail)
                    } else {
                        lastGuardReasonKey = null
                        commands += SpaceWifiCommand.TurnWifiOff("通话已结束且仍处于离场状态，补关 Wi-Fi")
                    }
                } else if (pendingActionAfterShizuku == PendingShizukuWifiAction.TURN_OFF && env.shizukuHealthy) {
                    val hit = checkWifiOffGuard(settings, env)
                    pendingActionAfterShizuku = PendingShizukuWifiAction.NONE
                    if (hit != null) {
                        if (hit.type == WifiOffGuardType.IN_CALL) pendingWifiOffAfterCall = true
                        emitGuardOnce(commands, "off_${hit.detail}", "已离场，但触发防误关保护", hit.detail)
                    } else {
                        lastGuardReasonKey = null
                        commands += SpaceWifiCommand.TurnWifiOff("Shizuku 已恢复，补关离场 Wi-Fi")
                    }
                }
                return SpaceWifiDecisionOutput(SpacePresenceState.ABSENT, null, commands)
            }

            if (exitCandidateSinceMs == 0L) {
                exitCandidateSinceMs = env.nowMs
                confirmRescanRequestedForExit = false
                confirmRescanCompletedAtMs = 0L
            }

            val elapsedSec = ((env.nowMs - exitCandidateSinceMs) / 1000L).toInt()
            val remainingSec = (settings.exitGraceSeconds - elapsedSec).coerceAtLeast(0)

            if (settings.confirmRescanBeforeWifiOff && !confirmRescanRequestedForExit && remainingSec <= 4) {
                confirmRescanRequestedForExit = true
                commands += SpaceWifiCommand.RequestConfirmRescan("离场宽限即将结束，执行关前二次重扫确认")
            }

            if (remainingSec > 0) {
                return SpaceWifiDecisionOutput(SpacePresenceState.LEAVING_COUNTDOWN, remainingSec, commands)
            }
            if (settings.confirmRescanBeforeWifiOff &&
                confirmRescanCompletedAtMs == 0L &&
                elapsedSec < settings.exitGraceSeconds + 3
            ) {
                return SpaceWifiDecisionOutput(SpacePresenceState.LEAVING_COUNTDOWN, 1, commands)
            }

            confirmedState = SpacePresenceState.ABSENT
            exitCandidateSinceMs = 0L
            confirmRescanRequestedForExit = false
            confirmRescanCompletedAtMs = 0L
            pendingWifiOnAfterCooldown = false
            pendingWifiOffAfterCall = false
            pendingActionAfterShizuku = PendingShizukuWifiAction.NONE

            if (env.wifiEnabled) {
                val hit = checkWifiOffGuard(settings, env)
                if (hit != null) {
                    if (hit.type == WifiOffGuardType.IN_CALL) pendingWifiOffAfterCall = true
                    emitGuardOnce(commands, "off_${hit.detail}", "已离场，但触发防误关保护", hit.detail)
                } else {
                    lastGuardReasonKey = null
                    commands += SpaceWifiCommand.TurnWifiOff("已离开全部控网空间锚点并超过 ${settings.exitGraceSeconds}s 宽限")
                }
            }
            return SpaceWifiDecisionOutput(SpacePresenceState.ABSENT, null, commands)
        }
    }

    private fun checkWifiOnGuard(settings: CenterSettings, env: WifiEnvironmentSnapshot): String? {
        if (settings.pauseWifiWhenHotspotActive && env.hotspotActive) {
            return "个人热点正在运行，避免打开 Wi-Fi 中断热点"
        }
        if (manualOverrideBlock == ManualWifiOverrideBlock.BLOCK_WIFI_ON &&
            settings.manualWifiOverrideCooldownMinutes > 0 &&
            env.nowMs < manualOverrideUntilMs
        ) {
            val leftMin = ((manualOverrideUntilMs - env.nowMs) / 60_000L) + 1
            return "手动关闭冷静期内（剩余约 ${leftMin} 分钟），暂不反向自动开启"
        }
        return null
    }

    private fun checkWifiOffGuard(settings: CenterSettings, env: WifiEnvironmentSnapshot): WifiOffGuardHit? {
        if (settings.pauseWifiWhenHotspotActive && env.hotspotActive) {
            return WifiOffGuardHit(WifiOffGuardType.HOTSPOT, "个人热点正在运行，暂缓关闭 Wi-Fi")
        }
        if (settings.pauseWifiInCall && env.inPhoneCall) {
            return WifiOffGuardHit(WifiOffGuardType.IN_CALL, "通话中暂缓关闭 Wi-Fi（挂断后仍离场将自动补关）")
        }
        if (settings.pauseWifiOnTrustedWifi &&
            !env.currentWifiSsid.isNullOrBlank() &&
            settings.trustedWifiSsids.any { it.equals(env.currentWifiSsid, ignoreCase = true) }
        ) {
            return WifiOffGuardHit(WifiOffGuardType.TRUSTED_WIFI, "已连可信 Wi-Fi「${env.currentWifiSsid}」，暂缓关闭")
        }
        if (manualOverrideBlock == ManualWifiOverrideBlock.BLOCK_WIFI_OFF &&
            settings.manualWifiOverrideCooldownMinutes > 0 &&
            env.nowMs < manualOverrideUntilMs
        ) {
            val leftMin = ((manualOverrideUntilMs - env.nowMs) / 60_000L) + 1
            return WifiOffGuardHit(WifiOffGuardType.MANUAL_COOLDOWN, "手动开启冷静期内（剩余约 ${leftMin} 分钟），暂不反向自动关闭")
        }
        return null
    }

    private fun evaluateSelfHeal(
        settings: CenterSettings,
        env: WifiEnvironmentSnapshot,
        commands: MutableList<SpaceWifiCommand>
    ) {
        if (!settings.enableWifiSelfHeal || !env.wifiEnabled || env.wifiHasInternet ||
            (settings.pauseWifiInCall && env.inPhoneCall)
        ) {
            noInternetSinceMs = 0L
            return
        }
        if (noInternetSinceMs == 0L) {
            noInternetSinceMs = env.nowMs
            return
        }
        val noNetSec = (env.nowMs - noInternetSinceMs) / 1000L
        val cooldownMs = settings.selfHealCooldownMinutes * 60_000L
        if (noNetSec >= settings.selfHealNoInternetSeconds &&
            (lastSelfHealAtMs == 0L || env.nowMs - lastSelfHealAtMs >= cooldownMs)
        ) {
            lastSelfHealAtMs = env.nowMs
            noInternetSinceMs = 0L
            commands += SpaceWifiCommand.TriggerWifiSelfHeal("空间在场但 Wi-Fi 持续 ${noNetSec}s 无互联网，尝试自动重连自愈")
        }
    }

    private fun emitGuardOnce(commands: MutableList<SpaceWifiCommand>, key: String, title: String, detail: String) {
        if (lastGuardReasonKey != key) {
            lastGuardReasonKey = key
            commands += SpaceWifiCommand.GuardBlocked(title, detail)
        }
    }

    companion object {
        fun evaluateAnchorRssiHysteresis(
            rssi: Int,
            wasPresent: Boolean,
            settings: CenterSettings,
            anchor: SpaceAnchor
        ): Boolean {
            if (!settings.rssiHysteresisEnabled && !anchor.useCustomRssi) return true
            val enter = if (anchor.useCustomRssi) anchor.enterRssiThreshold else settings.defaultSpaceEnterRssi
            val exitRaw = if (anchor.useCustomRssi) anchor.exitRssiThreshold else settings.defaultSpaceExitRssi
            val exit = exitRaw.coerceAtMost(enter - 3)
            return if (wasPresent) rssi >= exit else rssi >= enter
        }
    }
}
