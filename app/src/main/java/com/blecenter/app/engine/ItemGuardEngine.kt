package com.blecenter.app.engine

import com.blecenter.app.data.CenterSettings
import com.blecenter.app.data.ItemGuardPhase
import com.blecenter.app.data.TrackedItem
import kotlin.math.ceil

data class ItemRuntimeMemory(
    val hasBeenSeenNear: Boolean = false,
    val lastSeenMs: Long = 0L,
    val smoothedRssi: Int? = null,
    val missingSinceMs: Long = 0L,
    val lastAlertMs: Long = 0L,
    val dismissedForSession: Boolean = false,
    val lastSeenSpaceName: String = "",
    val batteryPercent: Int? = null,
    val batteryMv: Int? = null,
    val temperatureC: Float? = null
)

data class ItemTickDecision(
    val phase: ItemGuardPhase,
    val detail: String,
    val shouldTriggerAlert: Boolean = false,
    val shouldBoostScan: Boolean = false,
    val updatedMemory: ItemRuntimeMemory
)

data class RollCallResult(
    val spaceName: String,
    val checkedItemNames: List<String>,
    val missingItemNames: List<String>
)

/**
 * Pure, unit-testable state machine for:
 * 1) Generic personal carried items ("seen-near then departed" anti-false-alarm model + Safe Zone exemption)
 * 2) Departure Roll-Call evaluation when leaving a roll-call-enabled SpaceAnchor
 */
object ItemGuardEngine {

    const val BEACON_PACKET_FRESH_MS = 14_000L
    const val HYSTERESIS_DB = 5

    fun evaluateItemTick(
        item: TrackedItem,
        settings: CenterSettings,
        memory: ItemRuntimeMemory,
        bluetoothEnabled: Boolean,
        globalSuppressedReason: String?,
        activeSafeZoneName: String?,
        nowMs: Long
    ): ItemTickDecision {
        if (!item.enabled) {
            return ItemTickDecision(
                phase = ItemGuardPhase.DISABLED,
                detail = "已停用守护",
                updatedMemory = memory.copy(missingSinceMs = 0L)
            )
        }
        if (!settings.isArmed || settings.isSnoozed(nowMs)) {
            return ItemTickDecision(
                phase = ItemGuardPhase.SUPPRESSED,
                detail = if (!settings.isArmed) "总守护已暂停" else "总守护小睡暂停中",
                updatedMemory = memory.copy(missingSinceMs = 0L)
            )
        }
        if (!bluetoothEnabled) {
            return ItemTickDecision(
                phase = ItemGuardPhase.SUPPRESSED,
                detail = "手机蓝牙未开启",
                updatedMemory = memory.copy(missingSinceMs = 0L)
            )
        }
        if (!globalSuppressedReason.isNullOrBlank()) {
            return ItemTickDecision(
                phase = ItemGuardPhase.SUPPRESSED,
                detail = "已暂停：$globalSuppressedReason",
                updatedMemory = memory.copy(missingSinceMs = 0L)
            )
        }

        val threshold = item.rssiThresholdDbm
        val recoveryThreshold = (threshold + HYSTERESIS_DB).coerceAtMost(-35)
        val silenceGapMs = if (memory.lastSeenMs > 0L) (nowMs - memory.lastSeenMs).coerceAtLeast(0L) else Long.MAX_VALUE
        val packetFresh = memory.lastSeenMs > 0L && silenceGapMs <= BEACON_PACKET_FRESH_MS
        val effectiveThreshold = if (memory.missingSinceMs > 0L) recoveryThreshold else threshold
        val isNearNow = packetFresh && memory.smoothedRssi != null && memory.smoothedRssi >= effectiveThreshold

        if (isNearNow) {
            val dist = BleProtocolParser.formatMeters(
                BleProtocolParser.estimateDistanceMeters(memory.smoothedRssi!!, item.calibratedTxPower)
            )
            val updated = memory.copy(
                hasBeenSeenNear = true,
                missingSinceMs = 0L,
                dismissedForSession = false
            )
            return ItemTickDecision(
                phase = ItemGuardPhase.PROTECTED_NEAR,
                detail = "在身 · ${memory.smoothedRssi} dBm（约 $dist）",
                updatedMemory = updated
            )
        }

        // Safe-zone exemption protects against false alarms when leaving keys/bag on desk inside home/office
        if (item.exemptInSafeZone && !activeSafeZoneName.isNullOrBlank()) {
            return ItemTickDecision(
                phase = ItemGuardPhase.SAFE_ZONE_EXEMPT,
                detail = "处于安全空间「$activeSafeZoneName」中 · 已豁免遗落误报",
                updatedMemory = memory.copy(missingSinceMs = 0L)
            )
        }

        if (memory.dismissedForSession) {
            return ItemTickDecision(
                phase = ItemGuardPhase.DISMISSED_SESSION,
                detail = "本次外出已忽略，重新靠近物品后自动恢复布防",
                updatedMemory = memory
            )
        }

        if (!memory.hasBeenSeenNear) {
            val lastLoc = memory.lastSeenSpaceName.ifBlank { item.lastSeenSpaceName }
            val hint = if (lastLoc.isNotBlank()) "未随行 · 上次见于「$lastLoc」" else "未随行待机 · 带在身边后自动激活"
            return ItemTickDecision(
                phase = ItemGuardPhase.WAITING_SEEN,
                detail = hint,
                updatedMemory = memory.copy(missingSinceMs = 0L)
            )
        }

        // Was seen near earlier in this outing, now missing or weak outside safe zone!
        val isWeakButReceiving = packetFresh && memory.smoothedRssi != null
        val timeoutMs = item.missingTimeoutSeconds.coerceIn(8, 120) * 1000L
        val cooldownMs = item.alertCooldownSeconds.coerceIn(30, 600) * 1000L

        val missingSince = if (memory.missingSinceMs > 0L) {
            memory.missingSinceMs
        } else if (isWeakButReceiving) {
            nowMs
        } else {
            (memory.lastSeenMs + BEACON_PACKET_FRESH_MS).coerceAtMost(nowMs)
        }

        val elapsedVerifyMs = (nowMs - missingSince).coerceAtLeast(0L)
        val requiredVerifyMs = if (isWeakButReceiving) {
            timeoutMs
        } else {
            (timeoutMs - BEACON_PACKET_FRESH_MS).coerceAtLeast(6_000L)
        }

        if (elapsedVerifyMs < requiredVerifyMs) {
            val remainSec = ceil((requiredVerifyMs - elapsedVerifyMs) / 1000.0).toInt().coerceAtLeast(1)
            return ItemTickDecision(
                phase = ItemGuardPhase.VERIFYING_MISSING,
                detail = "未检测到「${item.name}」· 复核中（${remainSec}秒后提醒）",
                shouldBoostScan = elapsedVerifyMs < 8_000L,
                updatedMemory = memory.copy(missingSinceMs = missingSince)
            )
        }

        val cooldownElapsed = memory.lastAlertMs == 0L || (nowMs - memory.lastAlertMs) >= cooldownMs
        return ItemTickDecision(
            phase = ItemGuardPhase.ALERTING,
            detail = if (isWeakButReceiving) {
                "「${item.name}」信号过弱（${memory.smoothedRssi} dBm），疑似遗落"
            } else {
                "「${item.name}」已离开安全范围，请检查是否忘带！"
            },
            shouldTriggerAlert = cooldownElapsed,
            updatedMemory = memory.copy(
                missingSinceMs = missingSince,
                lastAlertMs = if (cooldownElapsed) nowMs else memory.lastAlertMs
            )
        )
    }

    /**
     * Evaluates Departure Roll-Call after a brief high-frequency scan window when leaving [departedSpaceName].
     */
    fun evaluateDepartureRollCall(
        departedSpaceName: String,
        requiredItems: List<TrackedItem>,
        itemMemories: Map<String, ItemRuntimeMemory>,
        includeClosedCase: Boolean,
        closedCaseSeenRecently: Boolean,
        nowMs: Long,
        freshWindowMs: Long = 15_000L
    ): RollCallResult {
        val checked = mutableListOf<String>()
        val missing = mutableListOf<String>()

        for (item in requiredItems) {
            if (!item.enabled || !item.requiredOnDeparture) continue
            checked += item.name
            val mem = itemMemories[item.id]
            val fresh = mem != null &&
                mem.lastSeenMs > 0L &&
                (nowMs - mem.lastSeenMs) in 0L..freshWindowMs &&
                (mem.smoothedRssi == null || mem.smoothedRssi >= item.rssiThresholdDbm)
            if (!fresh) {
                missing += item.name
            }
        }

        if (includeClosedCase) {
            checked += "耳机盒"
            if (!closedCaseSeenRecently) {
                missing += "耳机盒"
            }
        }

        return RollCallResult(
            spaceName = departedSpaceName,
            checkedItemNames = checked,
            missingItemNames = missing
        )
    }
}
