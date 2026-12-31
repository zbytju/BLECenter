package com.blecenter.app.engine

import com.blecenter.app.data.CaseDetectionTrack
import com.blecenter.app.data.CaseGuardPhase
import com.blecenter.app.data.CaseProbeCandidateUi
import com.blecenter.app.data.CenterSettings
import com.blecenter.app.data.ProbeConfidence
import kotlin.math.ceil
import kotlin.math.roundToInt

data class BleAdvPacketSample(
    val address: String,
    val name: String?,
    val vendorLabel: String,
    val manufacturerId: Int?,
    val manufacturerHexPrefix: String,
    val serviceUuid: String?,
    val rssiDbm: Int,
    val timestampMs: Long
)

data class CaseProbeDiffResult(
    val candidates: List<CaseProbeCandidateUi>,
    val summary: String
)

data class CaseGuardTickDecision(
    val phase: CaseGuardPhase,
    val statusDetail: String,
    val shouldTriggerAlert: Boolean = false,
    val shouldBoostScan: Boolean = false,
    val missingSinceMs: Long = 0L
)

object EarbudCaseDiffLogic {
    const val NATIVE_PULSE_SILENCE_TOLERANCE_MS = 20_000L
    const val BEACON_SILENCE_TOLERANCE_MS = 12_000L
    const val FULL_CYCLE_VERIFY_PROBE_MS = 18_000L
    const val BEACON_BOOST_PROBE_MS = 6_000L
    const val GRACE_TAIL_BOOST_MS = 10_000L
    const val STATIONARY_EXTRA_VERIFY_MS = 12_000L
    const val STATIONARY_STRONG_RSSI_DBM = -68

    fun computeDiff(
        nearSamples: List<BleAdvPacketSample>,
        farSamples: List<BleAdvPacketSample>,
        excludedAddresses: Set<String> = emptySet()
    ): CaseProbeDiffResult {
        val excluded = excludedAddresses.map { it.uppercase() }.toSet()
        val nearByMac = nearSamples
            .filter { !excluded.contains(it.address.uppercase()) }
            .groupBy { it.address.uppercase() }
        val farByMac = farSamples.groupBy { it.address.uppercase() }

        val farStrongBySignature = farSamples
            .filter { it.manufacturerId != null || !it.serviceUuid.isNullOrBlank() }
            .groupBy { buildSignatureKey(it.manufacturerId, it.manufacturerHexPrefix, it.serviceUuid) }
            .mapValues { (_, list) -> averageTopRssi(list.map { it.rssiDbm }) }

        val candidates = mutableListOf<CaseProbeCandidateUi>()

        for ((mac, samples) in nearByMac) {
            if (samples.isEmpty()) continue
            val nearRssi = averageTopRssi(samples.map { it.rssiDbm })
            if (nearRssi < -74) continue

            val rep = samples.maxByOrNull { it.rssiDbm } ?: samples.first()
            val sigKey = buildSignatureKey(rep.manufacturerId, rep.manufacturerHexPrefix, rep.serviceUuid)
            val farMacSamples = farByMac[mac].orEmpty()

            val farRssi: Int?
            val farCount: Int
            var stayedStrongViaSignature = false

            if (farMacSamples.isNotEmpty()) {
                farRssi = averageTopRssi(farMacSamples.map { it.rssiDbm })
                farCount = farMacSamples.size
            } else {
                val farSigRssi = if (sigKey != null) farStrongBySignature[sigKey] else null
                if (farSigRssi != null && farSigRssi >= -68) {
                    stayedStrongViaSignature = true
                    farRssi = farSigRssi
                    farCount = farSamples.count {
                        buildSignatureKey(it.manufacturerId, it.manufacturerHexPrefix, it.serviceUuid) == sigKey
                    }
                } else {
                    farRssi = null
                    farCount = 0
                }
            }

            if (stayedStrongViaSignature) continue

            val dropDbm = if (farRssi == null) (nearRssi - (-105)).coerceAtLeast(15) else nearRssi - farRssi
            if (!(farRssi == null || (dropDbm >= 12 && farRssi <= -75))) continue

            val confidence = when {
                nearRssi >= -62 && (farRssi == null || dropDbm >= 18) && samples.size >= 2 -> ProbeConfidence.HIGH
                nearRssi >= -70 && (farRssi == null || dropDbm >= 12) -> ProbeConfidence.MEDIUM
                else -> ProbeConfidence.LOW
            }

            val mfgHex = rep.manufacturerId?.let { String.format("0x%04X", it) }
            val title = if (!rep.name.isNullOrBlank()) rep.name else {
                buildString {
                    append(rep.vendorLabel)
                    if (mfgHex != null) append(" ($mfgHex)")
                }
            }
            val reason = if (farRssi == null) {
                "近场 ${nearRssi} dBm（${samples.size}包）→ 移远后彻底消失"
            } else {
                "近场 ${nearRssi} dBm → 远场 ${farRssi} dBm（衰减 ${dropDbm} dB）"
            }

            candidates.add(
                CaseProbeCandidateUi(
                    id = "MAC:$mac",
                    title = title,
                    address = mac,
                    vendorLabel = rep.vendorLabel,
                    manufacturerId = rep.manufacturerId,
                    manufacturerHexPrefix = rep.manufacturerHexPrefix,
                    serviceUuid = rep.serviceUuid,
                    nearRssiDbm = nearRssi,
                    farRssiDbm = farRssi,
                    rssiDropDbm = dropDbm,
                    nearPackets = samples.size,
                    farPackets = farCount,
                    confidence = confidence,
                    reason = reason
                )
            )
        }

        val sorted = candidates.sortedWith(
            compareBy<CaseProbeCandidateUi> { it.confidence.ordinal }
                .thenByDescending { it.farRssiDbm == null }
                .thenByDescending { it.nearRssiDbm }
                .thenByDescending { it.nearPackets }
        ).take(8)

        val highCount = sorted.count { it.confidence == ProbeConfidence.HIGH }
        val summary = when {
            highCount > 0 ->
                "差分实测发现 $highCount 个高匹配候选信号！可直接点击「绑定原生指纹」实测；若充电盒 MAC 定时旋转失效，也可随时切换外置微型 BLE 信标轨道。"
            sorted.isNotEmpty() ->
                "发现 ${sorted.size} 个中等/弱匹配候选信号（近场 ${nearSamples.size} 包 / 远场 ${farSamples.size} 包）。可尝试绑定，更推荐外置微型 BLE 信标轨道。"
            else ->
                "未检测到空盒合盖后的稳定独立 BLE 广播（近场 ${nearSamples.size} 包 / 远场 ${farSamples.size} 包）。建议直接使用外置微型 BLE 信标轨道，息屏 100% 稳定。"
        }
        return CaseProbeDiffResult(candidates = sorted, summary = summary)
    }

    fun matchesCaseTarget(
        sample: BleAdvPacketSample,
        settings: CenterSettings,
        allowTriggerEarbudClosedAdv: Boolean = false
    ): String? {
        val addr = sample.address.uppercase()
        val triggerEarbuds = settings.caseTriggerEarbudAddresses.map { it.uppercase() }.toSet()
        if (!allowTriggerEarbudClosedAdv && triggerEarbuds.contains(addr)) return null

        val checkBeacon = settings.caseDetectionTrack != CaseDetectionTrack.NATIVE_SIGNATURE && settings.hasCaseBeaconBound()
        if (checkBeacon && addr == settings.caseBeaconAddress.uppercase()) {
            return "BLE信标"
        }

        val checkNative = settings.caseDetectionTrack != CaseDetectionTrack.BEACON_ONLY && settings.hasCaseNativeBound()
        if (checkNative) {
            if (settings.caseNativeAddress.isNotBlank() && addr == settings.caseNativeAddress.uppercase()) {
                return "原生盒MAC"
            }
            val watchedSet = settings.watchedAddresses.map { it.uppercase() }.toSet()
            if (!watchedSet.contains(addr) && !triggerEarbuds.contains(addr)) {
                val mfgOk = if (settings.caseNativeMfgId >= 0) {
                    sample.manufacturerId == settings.caseNativeMfgId &&
                        (settings.caseNativeMfgPrefixHex.isBlank() ||
                            sample.manufacturerHexPrefix.uppercase().startsWith(settings.caseNativeMfgPrefixHex.uppercase()))
                } else false
                val uuidOk = settings.caseNativeServiceUuid.isNotBlank() &&
                    sample.serviceUuid?.equals(settings.caseNativeServiceUuid, ignoreCase = true) == true
                if (mfgOk || uuidOk) return "原生盒指纹"
            }
        }

        if (allowTriggerEarbudClosedAdv && triggerEarbuds.contains(addr)) {
            return "合盖耳机BLE"
        }
        return null
    }

    fun evaluateWearingTick(
        settings: CenterSettings,
        bluetoothEnabled: Boolean,
        suppressedReason: String?,
        activeEarbudAddress: String?,
        activeEarbudName: String?,
        earbudConnectedAtMs: Long,
        dismissedForSession: Boolean,
        lastCaseSeenMs: Long,
        lastCaseStrongMs: Long,
        smoothedCaseRssi: Int?,
        caseSignalSource: String?,
        prevMissingSinceMs: Long,
        lastAlertMs: Long,
        nowMs: Long,
        phoneMovedRecently: Boolean = true
    ): CaseGuardTickDecision {
        if (!settings.enableCaseGuard) {
            return CaseGuardTickDecision(CaseGuardPhase.DISABLED, "未开启耳机盒伴随守护")
        }
        if (!settings.isArmed || settings.isSnoozed(nowMs)) {
            return CaseGuardTickDecision(CaseGuardPhase.SUPPRESSED, if (!settings.isArmed) "总守护已暂停" else "总守护小睡暂停中")
        }
        if (!bluetoothEnabled) return CaseGuardTickDecision(CaseGuardPhase.SUPPRESSED, "手机蓝牙未开启")
        if (settings.caseTriggerEarbudAddresses.isEmpty()) {
            return CaseGuardTickDecision(CaseGuardPhase.WAITING_EARBUDS, "请先选择佩戴时触发检测的无线耳机")
        }
        if (!settings.hasAnyCaseTargetBound()) {
            return CaseGuardTickDecision(CaseGuardPhase.WAITING_EARBUDS, "请先绑定耳机盒 BLE 信标，或运行差分探针绑定原生指纹")
        }
        if (activeEarbudAddress.isNullOrBlank()) {
            return CaseGuardTickDecision(CaseGuardPhase.WAITING_EARBUDS, "已选耳机未连接 · 当前零扫描待机")
        }
        if (!suppressedReason.isNullOrBlank()) {
            return CaseGuardTickDecision(CaseGuardPhase.SUPPRESSED, "已暂停：$suppressedReason")
        }
        if (dismissedForSession) {
            return CaseGuardTickDecision(CaseGuardPhase.DISMISSED_SESSION, "本次佩戴「${activeEarbudName ?: "耳机"}」已忽略，下次重连自动恢复")
        }

        val graceMs = settings.caseConnectGraceSeconds.coerceIn(5, 60) * 1000L
        val configuredTimeoutMs = settings.caseMissingTimeoutSeconds.coerceIn(8, 90) * 1000L
        val cooldownMs = settings.caseAlertCooldownSeconds.coerceIn(30, 600) * 1000L
        val threshold = settings.caseRssiThresholdDbm
        val recoveryThreshold = (threshold + 5).coerceAtMost(-35)

        val isExternalBeacon = caseSignalSource == "BLE信标"
        val silenceToleranceMs = if (isExternalBeacon) {
            minOf(BEACON_SILENCE_TOLERANCE_MS, configuredTimeoutMs)
        } else NATIVE_PULSE_SILENCE_TOLERANCE_MS

        val silenceGapMs = if (lastCaseSeenMs > 0L) (nowMs - lastCaseSeenMs).coerceAtLeast(0L) else Long.MAX_VALUE
        val packetFresh = lastCaseSeenMs > 0L && silenceGapMs <= silenceToleranceMs
        val seenThisSession = lastCaseSeenMs >= (earbudConnectedAtMs - 3_000L)
        val effectiveThreshold = if (prevMissingSinceMs > 0L) recoveryThreshold else threshold
        val isStrongNow = packetFresh && smoothedCaseRssi != null && smoothedCaseRssi >= effectiveThreshold

        if (isStrongNow && seenThisSession) {
            return CaseGuardTickDecision(
                phase = CaseGuardPhase.PROTECTED_NEAR,
                statusDetail = "耳机盒在身 · ${smoothedCaseRssi} dBm（${caseSignalSource ?: "BLE"} · 阈值 ${threshold} dBm）"
            )
        }

        val elapsedSinceConnect = (nowMs - earbudConnectedAtMs).coerceAtLeast(0L)
        if (elapsedSinceConnect < graceMs) {
            val remainMs = (graceMs - elapsedSinceConnect).coerceAtLeast(0L)
            val remainSec = ceil(remainMs / 1000.0).toInt().coerceAtLeast(1)
            return CaseGuardTickDecision(
                phase = CaseGuardPhase.GRACE_PERIOD,
                statusDetail = "已连「${activeEarbudName ?: "耳机"}」，宽限期探测耳机盒中（${remainSec}秒）",
                shouldBoostScan = remainMs <= GRACE_TAIL_BOOST_MS
            )
        }

        val hadStrongBefore = lastCaseStrongMs >= (earbudConnectedAtMs - 3_000L)
        if (!hadStrongBefore) {
            val cooldownElapsed = lastAlertMs == 0L || (nowMs - lastAlertMs) >= cooldownMs
            return CaseGuardTickDecision(
                phase = CaseGuardPhase.ALERTING,
                statusDetail = "佩戴「${activeEarbudName ?: "耳机"}」期间未检测到耳机盒信号，请检查是否忘带",
                shouldTriggerAlert = cooldownElapsed,
                missingSinceMs = earbudConnectedAtMs
            )
        }

        val isWeakButReceiving = packetFresh && smoothedCaseRssi != null
        val missingSince = when {
            isWeakButReceiving -> if (prevMissingSinceMs > 0L) prevMissingSinceMs else nowMs
            else -> if (prevMissingSinceMs > 0L) prevMissingSinceMs else (lastCaseSeenMs + silenceToleranceMs).coerceAtMost(nowMs)
        }
        val verifyElapsedMs = (nowMs - missingSince).coerceAtLeast(0L)
        val baseProbeMs = if (isExternalBeacon || isWeakButReceiving) BEACON_BOOST_PROBE_MS else FULL_CYCLE_VERIFY_PROBE_MS
        val stationaryGuardActive = settings.caseMotionAntiFalseAlarm &&
            !isExternalBeacon && !isWeakButReceiving && !phoneMovedRecently &&
            (smoothedCaseRssi ?: -100) >= STATIONARY_STRONG_RSSI_DBM
        val baseVerifyMs = if (isWeakButReceiving) configuredTimeoutMs else (configuredTimeoutMs - silenceToleranceMs).coerceAtLeast(baseProbeMs)
        val requiredVerifyMs = baseVerifyMs + if (stationaryGuardActive) STATIONARY_EXTRA_VERIFY_MS else 0L

        if (verifyElapsedMs < requiredVerifyMs) {
            val remainSec = ceil((requiredVerifyMs - verifyElapsedMs) / 1000.0).toInt().coerceAtLeast(1)
            val inBoostWindow = if (stationaryGuardActive) {
                verifyElapsedMs < baseProbeMs || (requiredVerifyMs - verifyElapsedMs) <= 8_000L
            } else verifyElapsedMs < baseProbeMs
            val note = if (isWeakButReceiving) "信号过弱（${smoothedCaseRssi} dBm < ${threshold} dBm）" else "超 ${silenceToleranceMs / 1000} 秒未收到耳机盒广播"
            return CaseGuardTickDecision(
                phase = CaseGuardPhase.VERIFYING_MISSING,
                statusDetail = if (stationaryGuardActive) "手机静止防误报 · 二次复核中（${remainSec}秒）" else "$note · 复核中（${remainSec}秒后提醒）",
                shouldBoostScan = inBoostWindow,
                missingSinceMs = missingSince
            )
        }

        val cooldownElapsed = lastAlertMs == 0L || (nowMs - lastAlertMs) >= cooldownMs
        return CaseGuardTickDecision(
            phase = CaseGuardPhase.ALERTING,
            statusDetail = if (isWeakButReceiving) "耳机盒信号过弱（${smoothedCaseRssi} dBm），疑似未随身携带" else "佩戴「${activeEarbudName ?: "耳机"}」期间未检测到耳机盒信号，请检查是否忘带",
            shouldTriggerAlert = cooldownElapsed,
            missingSinceMs = missingSince
        )
    }

    fun evaluateClosedCaseTick(
        settings: CenterSettings,
        bluetoothEnabled: Boolean,
        suppressedReason: String?,
        activeSafeZoneName: String?,
        hasBeenSeenNear: Boolean,
        dismissedForSession: Boolean,
        lastCaseSeenMs: Long,
        smoothedCaseRssi: Int?,
        caseSignalSource: String?,
        prevMissingSinceMs: Long,
        lastAlertMs: Long,
        nowMs: Long,
        phoneMovedRecently: Boolean = true
    ): CaseGuardTickDecision {
        if (!settings.enableClosedCaseGuard) {
            return CaseGuardTickDecision(
                phase = if (settings.enableCaseGuard) CaseGuardPhase.WAITING_EARBUDS else CaseGuardPhase.DISABLED,
                statusDetail = if (settings.enableCaseGuard) "已选耳机未连接 · 零扫描待机" else "未开启耳机盒守护"
            )
        }
        if (!settings.isArmed || settings.isSnoozed(nowMs)) {
            return CaseGuardTickDecision(CaseGuardPhase.SUPPRESSED, if (!settings.isArmed) "总守护已暂停" else "总守护小睡暂停中")
        }
        if (!bluetoothEnabled) return CaseGuardTickDecision(CaseGuardPhase.SUPPRESSED, "手机蓝牙未开启")
        if (!settings.hasClosedCaseTargetBound()) {
            return CaseGuardTickDecision(CaseGuardPhase.CLOSED_WAITING_SEEN, "请先勾选耳机或绑定耳机盒指纹/信标")
        }
        if (!suppressedReason.isNullOrBlank()) {
            return CaseGuardTickDecision(CaseGuardPhase.SUPPRESSED, "合盖整盒防丢已暂停：$suppressedReason")
        }
        if (settings.closedCaseExemptInSafeZone && !activeSafeZoneName.isNullOrBlank()) {
            return CaseGuardTickDecision(
                phase = CaseGuardPhase.CLOSED_SAFE_ZONE,
                statusDetail = "位于安全空间「$activeSafeZoneName」内，合盖整盒自动豁免防误报"
            )
        }
        if (dismissedForSession) {
            return CaseGuardTickDecision(CaseGuardPhase.DISMISSED_SESSION, "本次合盖遗落提醒已忽略，重新靠近后自动恢复")
        }

        val configuredTimeoutMs = settings.closedCaseMissingTimeoutSeconds.coerceIn(10, 90) * 1000L
        val cooldownMs = settings.closedCaseAlertCooldownSeconds.coerceIn(30, 600) * 1000L
        val threshold = settings.closedCaseRssiThresholdDbm
        val recoveryThreshold = (threshold + 5).coerceAtMost(-35)

        val isExternalBeacon = caseSignalSource == "BLE信标"
        val silenceToleranceMs = if (isExternalBeacon) {
            minOf(BEACON_SILENCE_TOLERANCE_MS, configuredTimeoutMs)
        } else NATIVE_PULSE_SILENCE_TOLERANCE_MS

        val silenceGapMs = if (lastCaseSeenMs > 0L) (nowMs - lastCaseSeenMs).coerceAtLeast(0L) else Long.MAX_VALUE
        val packetFresh = lastCaseSeenMs > 0L && silenceGapMs <= silenceToleranceMs
        val effectiveThreshold = if (prevMissingSinceMs > 0L) recoveryThreshold else threshold
        val isStrongNow = packetFresh && smoothedCaseRssi != null && smoothedCaseRssi >= effectiveThreshold

        if (isStrongNow) {
            return CaseGuardTickDecision(
                phase = CaseGuardPhase.CLOSED_PROTECTED_NEAR,
                statusDetail = "合盖整盒在身 · ${smoothedCaseRssi} dBm（${caseSignalSource ?: "BLE"} · 阈值 ${threshold} dBm）"
            )
        }
        if (!hasBeenSeenNear) {
            return CaseGuardTickDecision(
                phase = CaseGuardPhase.CLOSED_WAITING_SEEN,
                statusDetail = "合盖待布防 · 带在身边后自动激活防丢"
            )
        }

        val isWeakButReceiving = packetFresh && smoothedCaseRssi != null
        val missingSince = when {
            isWeakButReceiving -> if (prevMissingSinceMs > 0L) prevMissingSinceMs else nowMs
            else -> if (prevMissingSinceMs > 0L) prevMissingSinceMs else (lastCaseSeenMs + silenceToleranceMs).coerceAtMost(nowMs)
        }
        val verifyElapsedMs = (nowMs - missingSince).coerceAtLeast(0L)
        val baseProbeMs = if (isExternalBeacon || isWeakButReceiving) BEACON_BOOST_PROBE_MS else FULL_CYCLE_VERIFY_PROBE_MS
        val stationaryGuardActive = settings.caseMotionAntiFalseAlarm &&
            !isExternalBeacon && !isWeakButReceiving && !phoneMovedRecently &&
            (smoothedCaseRssi ?: -100) >= STATIONARY_STRONG_RSSI_DBM
        val baseVerifyMs = if (isWeakButReceiving) configuredTimeoutMs else (configuredTimeoutMs - silenceToleranceMs).coerceAtLeast(baseProbeMs)
        val requiredVerifyMs = baseVerifyMs + if (stationaryGuardActive) STATIONARY_EXTRA_VERIFY_MS else 0L

        if (verifyElapsedMs < requiredVerifyMs) {
            val remainSec = ceil((requiredVerifyMs - verifyElapsedMs) / 1000.0).toInt().coerceAtLeast(1)
            val inBoostWindow = if (stationaryGuardActive) {
                verifyElapsedMs < baseProbeMs || (requiredVerifyMs - verifyElapsedMs) <= 8_000L
            } else verifyElapsedMs < baseProbeMs
            return CaseGuardTickDecision(
                phase = CaseGuardPhase.CLOSED_VERIFYING_MISSING,
                statusDetail = "合盖整盒信号远离 · 复核确认中（${remainSec}秒后提醒）",
                shouldBoostScan = inBoostWindow,
                missingSinceMs = missingSince
            )
        }

        val cooldownElapsed = lastAlertMs == 0L || (nowMs - lastAlertMs) >= cooldownMs
        return CaseGuardTickDecision(
            phase = CaseGuardPhase.CLOSED_ALERTING,
            statusDetail = "合盖耳机盒疑似遗落，请检查是否忘带",
            shouldTriggerAlert = cooldownElapsed,
            missingSinceMs = missingSince
        )
    }

    private fun buildSignatureKey(mfgId: Int?, prefixHex: String, serviceUuid: String?): String? {
        if (mfgId == null && serviceUuid.isNullOrBlank()) return null
        return "${mfgId ?: -1}:${prefixHex.uppercase().take(4)}:${serviceUuid?.uppercase().orEmpty()}"
    }

    private fun averageTopRssi(values: List<Int>): Int {
        if (values.isEmpty()) return -100
        val sorted = values.sortedDescending()
        return sorted.take(((sorted.size + 1) / 2).coerceAtLeast(1)).average().roundToInt()
    }
}
