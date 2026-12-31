package com.blecenter.app.engine

import com.blecenter.app.data.BluetoothDeviceUiInfo
import com.blecenter.app.data.CenterRuntimeState
import com.blecenter.app.data.CenterSettings
import com.blecenter.app.data.RssiProbeState
import com.blecenter.app.data.RssiSmoothingMode
import kotlin.math.roundToInt

data class RssiReading(
    val address: String,
    val smoothedDbm: Int,
    val rawDbm: Int,
    val source: String,
    val timestampMs: Long
)

object RssiTargetMatcher {
    private val genericTokens = setOf(
        "HUAWEI", "HONOR", "XIAOMI", "REDMI", "OPPO", "VIVO", "SAMSUNG",
        "APPLE", "GARMIN", "AMAZFIT", "ZEPP", "WATCH", "BAND", "SMART",
        "DEVICE", "BLUETOOTH", "BLE", "AUDIO", "PRO", "PLUS", "MAX", "LITE", "ULTRA"
    )

    private val conflictCategories = listOf(
        setOf("WATCH", "BAND", "FIT", "GT", "手表", "手环"),
        setOf("FREEBUDS", "BUDS", "EARBUD", "EARBUDS", "AIRPODS", "PODS", "HEADSET", "HEADPHONE", "耳机"),
        setOf("PAD", "MAGICPAD", "MATEPAD", "IPAD", "TABLET", "平板"),
        setOf("CAR", "AUTO", "SPEAKER", "TV", "LAPTOP", "BOOK", "音箱", "车载")
    )

    fun matchTarget(
        advAddress: String?,
        advName: String?,
        targets: Map<String, String>,
        knownOtherAddresses: Set<String> = emptySet()
    ): String? {
        if (targets.isEmpty()) return null
        val normalizedTargets = targets.mapKeys { it.key.trim().uppercase() }
        val normalizedAddr = advAddress?.trim()?.uppercase()

        if (!normalizedAddr.isNullOrBlank() && normalizedTargets.containsKey(normalizedAddr)) {
            return normalizedAddr
        }
        if (!normalizedAddr.isNullOrBlank() && knownOtherAddresses.any { it.equals(normalizedAddr, ignoreCase = true) }) {
            return null
        }

        val cleanAdv = normalizeName(advName) ?: return null
        val exactMatches = normalizedTargets.entries.filter { (_, watchedName) ->
            normalizeName(watchedName)?.equals(cleanAdv, ignoreCase = true) == true
        }
        if (exactMatches.size == 1) return exactMatches.first().key
        if (exactMatches.size > 1) return null

        val advTokens = tokenize(cleanAdv)
        if (advTokens.isEmpty()) return null
        val partialMatches = normalizedTargets.entries.filter { (_, watchedName) ->
            val cleanWatched = normalizeName(watchedName) ?: return@filter false
            isSafeTruncatedNameMatch(cleanAdv, advTokens, cleanWatched)
        }
        return if (partialMatches.size == 1) partialMatches.first().key else null
    }

    private fun isSafeTruncatedNameMatch(
        cleanAdv: String,
        advTokens: List<String>,
        cleanWatched: String
    ): Boolean {
        val watchedTokens = tokenize(cleanWatched)
        if (watchedTokens.isEmpty()) return false
        val advCat = detectCategory(advTokens)
        val watchedCat = detectCategory(watchedTokens)
        if (advCat != null && watchedCat != null && advCat != watchedCat) return false

        val shorter = if (cleanAdv.length <= cleanWatched.length) cleanAdv else cleanWatched
        val longer = if (cleanAdv.length <= cleanWatched.length) cleanWatched else cleanAdv
        val shorterTokens = if (cleanAdv.length <= cleanWatched.length) advTokens else watchedTokens
        val longerTokens = if (cleanAdv.length <= cleanWatched.length) watchedTokens else advTokens

        if (shorter.length < 8 || shorterTokens.size < 2) return false
        if (shorterTokens.none { it !in genericTokens }) return false

        val matchIdx = longer.indexOf(shorter, ignoreCase = true)
        if (matchIdx != 0) return false
        val endIdx = matchIdx + shorter.length
        if (endIdx < longer.length && longer[endIdx].isLetterOrDigit()) return false

        return shorterTokens.all { tok ->
            longerTokens.any { cand ->
                cand.equals(tok, ignoreCase = true) ||
                    (tok.any { it.isLetter() } && cand.startsWith(tok, ignoreCase = true))
            }
        }
    }

    private fun detectCategory(tokens: List<String>): Int? {
        conflictCategories.forEachIndexed { idx, keywords ->
            if (tokens.any { tok -> keywords.any { kw -> tok == kw || tok.contains(kw) } }) return idx
        }
        return null
    }

    private fun normalizeName(raw: String?): String? =
        raw?.trim()?.replace(Regex("\\s+"), " ")?.takeIf { it.isNotBlank() }

    private fun tokenize(cleanName: String): List<String> =
        cleanName.uppercase().split(Regex("[\\s\\-_]+")).filter { it.isNotBlank() }
}

class RssiSmoother {
    private val window = ArrayDeque<Int>()
    private var ema: Float? = null
    private var lastSampleMs: Long? = null

    @Synchronized
    fun push(sample: Int, mode: RssiSmoothingMode, nowMs: Long = System.currentTimeMillis()): Int {
        val prevMs = lastSampleMs
        if (prevMs != null && (nowMs - prevMs) > STALE_RESET_GAP_MS) {
            window.clear()
            ema = null
        }
        lastSampleMs = nowMs

        window.addLast(sample)
        while (window.size > mode.windowSize) window.removeFirst()

        val sorted = window.sorted()
        val robust = if (sorted.size >= 4) {
            sorted.subList(1, sorted.size - 1).average().toFloat()
        } else {
            sorted[sorted.size / 2].toFloat()
        }

        val current = ema
        val next = if (current == null) robust else (mode.alpha * robust + (1f - mode.alpha) * current)
        ema = next
        return next.roundToInt()
    }

    @Synchronized
    fun reset() {
        window.clear()
        ema = null
        lastSampleMs = null
    }

    companion object {
        const val STALE_RESET_GAP_MS = 30_000L
    }
}

data class RssiWeakTrackerState(
    val belowSinceMs: Long? = null,
    val lastWeakSampleMs: Long? = null,
    val consecutiveWeakSamples: Int = 0,
    val warningActive: Boolean = false
)

sealed interface RssiEvaluationOutcome {
    data object Normal : RssiEvaluationOutcome
    data class Recovered(val hadWarningOrDip: Boolean) : RssiEvaluationOutcome
    data class Holding(val heldSeconds: Int, val requiredSeconds: Int) : RssiEvaluationOutcome
    data object Triggered : RssiEvaluationOutcome
    data object InHysteresisBand : RssiEvaluationOutcome
}

object RssiAlarmStateTracker {
    fun maxAllowedSampleGapMs(sampleIntervalSeconds: Int, isScanFallback: Boolean): Long {
        val base = (sampleIntervalSeconds.coerceIn(1, 10) * 1000L * 3).coerceAtLeast(10_000L)
        return if (isScanFallback) maxOf(base, 18_000L) else base
    }

    fun evaluate(
        previous: RssiWeakTrackerState,
        smoothedDbm: Int,
        thresholdDbm: Int,
        hysteresisDbm: Int,
        holdSeconds: Int,
        sampleIntervalSeconds: Int,
        nowMs: Long,
        isScanFallback: Boolean = false
    ): Pair<RssiWeakTrackerState, RssiEvaluationOutcome> {
        val recoveryThreshold = (thresholdDbm + hysteresisDbm).coerceAtMost(-35)
        if (smoothedDbm >= recoveryThreshold) {
            val hadDipOrWarning = previous.belowSinceMs != null || previous.warningActive
            return RssiWeakTrackerState() to RssiEvaluationOutcome.Recovered(hadDipOrWarning)
        }
        if (smoothedDbm < thresholdDbm) {
            val maxGap = maxAllowedSampleGapMs(sampleIntervalSeconds, isScanFallback)
            val prevLastMs = previous.lastWeakSampleMs
            val isContinuous = previous.belowSinceMs != null && prevLastMs != null && (nowMs - prevLastMs) in 0L..maxGap
            val sinceMs = if (isContinuous) previous.belowSinceMs!! else nowMs
            val count = if (isContinuous) previous.consecutiveWeakSamples + 1 else 1
            val heldSec = ((nowMs - sinceMs).coerceAtLeast(0L) / 1000L).toInt()
            val minSamples = if (holdSeconds <= 1) 1 else 2

            if (heldSec < holdSeconds || count < minSamples) {
                return RssiWeakTrackerState(
                    belowSinceMs = sinceMs,
                    lastWeakSampleMs = nowMs,
                    consecutiveWeakSamples = count,
                    warningActive = if (isContinuous) previous.warningActive else false
                ) to RssiEvaluationOutcome.Holding(heldSec, holdSeconds)
            }
            return RssiWeakTrackerState(
                belowSinceMs = sinceMs,
                lastWeakSampleMs = nowMs,
                consecutiveWeakSamples = count,
                warningActive = true
            ) to RssiEvaluationOutcome.Triggered
        }
        return if (previous.warningActive) {
            previous to RssiEvaluationOutcome.InHysteresisBand
        } else {
            RssiWeakTrackerState() to RssiEvaluationOutcome.Normal
        }
    }
}

object RssiEscalationPolicy {
    fun maxFreshAgeMs(sampleIntervalSeconds: Int, isScanFallback: Boolean): Long {
        val gattBound = (sampleIntervalSeconds.coerceIn(1, 10) * 1000L * 3).coerceAtLeast(8_000L)
        return if (isScanFallback) maxOf(gattBound, 16_000L) else gattBound
    }

    fun isReadingFresh(
        readingTimestampMs: Long,
        nowMs: Long,
        sampleIntervalSeconds: Int,
        isScanFallback: Boolean
    ): Boolean {
        val ageMs = nowMs - readingTimestampMs
        return ageMs in 0L..maxFreshAgeMs(sampleIntervalSeconds, isScanFallback)
    }

    fun shouldEscalateAtCountdownEnd(
        reading: RssiReading?,
        escalationStartedMs: Long,
        nowMs: Long,
        thresholdDbm: Int,
        sampleIntervalSeconds: Int
    ): Boolean {
        if (reading == null) return false
        val isScanFallback = reading.source == "BLE扫描" || reading.source == "BLE信标"
        if (!isReadingFresh(reading.timestampMs, nowMs, sampleIntervalSeconds, isScanFallback)) return false
        if (reading.timestampMs <= escalationStartedMs) return false
        return reading.smoothedDbm < thresholdDbm
    }
}

object ConnectionStateResolver {
    const val ACL_HINT_GRACE_MS = 6_000L

    fun isConnected(
        reflectionConnected: Boolean?,
        isGattConnected: Boolean,
        isProfileConnected: Boolean,
        aclHintTimestampMs: Long?,
        nowMs: Long
    ): Boolean {
        if (isGattConnected || isProfileConnected || reflectionConnected == true) return true
        if (aclHintTimestampMs == null) return false
        return if (reflectionConnected == false) {
            (nowMs - aclHintTimestampMs) in 0L..ACL_HINT_GRACE_MS
        } else true
    }
}

sealed interface RssiPanelUiState {
    data object BluetoothOff : RssiPanelUiState
    data class Disabled(val connectedWatchedDevice: BluetoothDeviceUiInfo?) : RssiPanelUiState
    data class Live(val device: BluetoothDeviceUiInfo, val dbm: Int) : RssiPanelUiState
    data class ConnectedProbing(val device: BluetoothDeviceUiInfo) : RssiPanelUiState
    data class ConnectedUnavailable(val device: BluetoothDeviceUiInfo) : RssiPanelUiState
    data class ConnectedButUnwatched(
        val suggestedDevice: BluetoothDeviceUiInfo,
        val offlineWatchedCount: Int
    ) : RssiPanelUiState
    data class WaitingForWatchedConnection(val offlineWatchedCount: Int) : RssiPanelUiState
}

fun resolveRssiPanelUiState(
    settings: CenterSettings,
    runtime: CenterRuntimeState
): RssiPanelUiState {
    if (!runtime.isBluetoothEnabled) return RssiPanelUiState.BluetoothOff
    val watchedSet = settings.watchedAddresses.map { it.uppercase() }.toSet()
    val effectiveDevices = runtime.knownDevices.map { d ->
        d.copy(isWatched = watchedSet.contains(d.address.uppercase()))
    }
    val watchedDevices = if (settings.monitorAllDevices) effectiveDevices else effectiveDevices.filter { it.isWatched }
    val connectedWatched = watchedDevices.filter { it.isConnected }
    val primaryConnectedWatched = connectedWatched.sortedByDescending { it.isWatchLikely }.firstOrNull()

    if (!settings.enableRssiMonitor) return RssiPanelUiState.Disabled(primaryConnectedWatched)

    val liveDevice = connectedWatched.sortedByDescending { it.isWatchLikely }.firstOrNull { it.rssiDbm != null }
    if (liveDevice != null && liveDevice.rssiDbm != null) {
        return RssiPanelUiState.Live(liveDevice, liveDevice.rssiDbm)
    }

    val liveBeacon = runtime.boundBeacons.firstOrNull { it.isActive && it.rssiDbm != null }
    if (liveBeacon != null && liveBeacon.rssiDbm != null) {
        return RssiPanelUiState.Live(
            BluetoothDeviceUiInfo(
                address = liveBeacon.address,
                name = "${liveBeacon.name} (信标)",
                typeLabel = "BLE 测距信标",
                isBonded = false,
                isConnected = true,
                isGattConnected = false,
                isWatched = true,
                isWatchLikely = false,
                rssiDbm = liveBeacon.rssiDbm,
                rssiSource = liveBeacon.rssiSource ?: "BLE信标",
                rssiProbeState = RssiProbeState.LIVE
            ),
            liveBeacon.rssiDbm
        )
    }

    if (primaryConnectedWatched != null) {
        return when (primaryConnectedWatched.rssiProbeState) {
            RssiProbeState.UNAVAILABLE -> RssiPanelUiState.ConnectedUnavailable(primaryConnectedWatched)
            else -> RssiPanelUiState.ConnectedProbing(primaryConnectedWatched)
        }
    }

    if (!settings.monitorAllDevices) {
        val hasWatchedSmartwatch = watchedDevices.any { it.isWatchLikely }
        val connectedUnwatched = effectiveDevices
            .filter { it.isConnected && !it.isWatched }
            .filter { it.isWatchLikely || !hasWatchedSmartwatch }
            .sortedByDescending { it.isWatchLikely }
            .firstOrNull()
        if (connectedUnwatched != null) {
            return RssiPanelUiState.ConnectedButUnwatched(connectedUnwatched, watchedDevices.size)
        }
    }

    return RssiPanelUiState.WaitingForWatchedConnection(watchedDevices.size)
}
