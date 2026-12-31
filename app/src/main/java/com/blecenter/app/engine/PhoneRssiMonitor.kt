package com.blecenter.app.engine

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import com.blecenter.app.data.RssiProbeState
import com.blecenter.app.data.RssiSmoothingMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Manages BLE GATT RSSI polling (`autoConnect = false` + exponential backoff + internal probe isolation)
 * and accepts unified BLE scan / Shizuku RSSI injections for phone anti-lost targets & bound beacons.
 */
class PhoneRssiMonitor(
    private val context: Context,
    private val onReading: (RssiReading) -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val gattSessions = ConcurrentHashMap<String, BluetoothGatt>()
    private val activeGattAttemptId = ConcurrentHashMap<String, Long>()
    private val nextAttemptId = AtomicLong(0L)
    private val gattActualMac = ConcurrentHashMap<String, String>()
    private val gattConnected = ConcurrentHashMap<String, Boolean>()
    private val gattConnecting = ConcurrentHashMap<String, Boolean>()
    private val gattAttemptStartedMs = ConcurrentHashMap<String, Long>()
    private val lastGattConnectAttemptMs = ConcurrentHashMap<String, Long>()
    private val lastGattRssiSuccessMs = ConcurrentHashMap<String, Long>()
    private val gattFailCount = ConcurrentHashMap<String, Int>()
    private val gattReadFailCount = ConcurrentHashMap<String, Int>()
    private val internalGattCloseMs = ConcurrentHashMap<String, Long>()
    private val probeStartedMs = ConcurrentHashMap<String, Long>()
    private val smoothers = ConcurrentHashMap<String, RssiSmoother>()
    private val latestReadings = ConcurrentHashMap<String, RssiReading>()

    @Volatile private var targetDevices: Map<String, String> = emptyMap()
    @Volatile private var gattEligibleAddresses: Set<String> = emptySet()
    @Volatile private var beaconAddresses: Set<String> = emptySet()
    @Volatile private var discoveredAliases: Map<String, String> = emptyMap()
    @Volatile private var knownOtherAddresses: Set<String> = emptySet()
    @Volatile private var smoothingMode: RssiSmoothingMode = RssiSmoothingMode.BALANCED
    @Volatile private var sampleIntervalSeconds: Int = 2
    @Volatile private var enableGattChannel: Boolean = true
    @Volatile private var enableScanFallback: Boolean = true
    @Volatile private var enabled: Boolean = false

    private var loopJob: Job? = null

    fun configure(
        enabled: Boolean,
        targets: Map<String, String>,
        beaconTargets: Map<String, String> = emptyMap(),
        knownOtherAddresses: Set<String> = emptySet(),
        sampleIntervalSeconds: Int,
        smoothingMode: RssiSmoothingMode,
        enableGattChannel: Boolean = true,
        enableScanFallback: Boolean = true
    ) {
        val clampedInterval = sampleIntervalSeconds.coerceIn(1, 10)
        val intervalChanged = this.sampleIntervalSeconds != clampedInterval
        val normalizedConnected = targets.mapKeys { it.key.uppercase() }
        val normalizedBeacons = beaconTargets.mapKeys { it.key.uppercase() }
        val merged = normalizedConnected + normalizedBeacons
        val added = merged.keys - this.targetDevices.keys

        this.enabled = enabled
        this.targetDevices = merged
        this.gattEligibleAddresses = normalizedConnected.keys
        this.beaconAddresses = normalizedBeacons.keys
        this.knownOtherAddresses = knownOtherAddresses.map { it.uppercase() }.toSet()
        this.sampleIntervalSeconds = clampedInterval
        this.smoothingMode = smoothingMode
        this.enableGattChannel = enableGattChannel
        this.enableScanFallback = enableScanFallback

        if (!enabled || merged.isEmpty()) {
            stopAll()
            return
        }
        if (!enableGattChannel) {
            gattSessions.keys.toList().forEach { closeGatt(it, disconnectFirst = false) }
        }

        val stale = (gattSessions.keys + probeStartedMs.keys + latestReadings.keys)
            .filter { !merged.containsKey(it) }
            .distinct()
        stale.forEach { clearDevice(it) }

        val now = System.currentTimeMillis()
        added.forEach { addr ->
            probeStartedMs[addr] = now
            gattFailCount.remove(addr)
            lastGattConnectAttemptMs.remove(addr)
        }

        if (loopJob == null || !loopJob!!.isActive || intervalChanged || added.isNotEmpty()) {
            startLoop()
        }
    }

    fun registerDiscoveredBleAlias(primaryAddress: String, bleAliasMac: String) {
        val p = primaryAddress.uppercase()
        val a = bleAliasMac.uppercase()
        if (p != a) discoveredAliases = discoveredAliases + (a to p)
    }

    fun allTrackedBleMacs(): Set<String> =
        beaconAddresses + discoveredAliases.keys + gattEligibleAddresses

    fun onUnifiedBlePacket(packet: ParsedBlePacket) {
        if (!enabled || !enableScanFallback || targetDevices.isEmpty()) return
        val addr = packet.address.uppercase()
        val aliasTarget = discoveredAliases[addr]
        val matched = aliasTarget ?: RssiTargetMatcher.matchTarget(
            advAddress = addr,
            advName = packet.deviceName,
            targets = targetDevices,
            knownOtherAddresses = knownOtherAddresses
        ) ?: return
        val source = if (beaconAddresses.contains(matched)) "BLE信标" else "BLE扫描"
        recordSample(matched, packet.rssiDbm, source)
    }

    fun injectExternalReading(address: String, rawRssi: Int, source: String) {
        if (rawRssi !in -120..0) return
        recordSample(address.uppercase(), rawRssi, source)
    }

    fun forceReprobe(address: String? = null) {
        loopJob?.cancel()
        loopJob = null
        val now = System.currentTimeMillis()
        val keys = if (address != null) listOf(address.uppercase()) else targetDevices.keys.toList()
        keys.forEach { addr ->
            closeGatt(addr, disconnectFirst = false)
            gattFailCount.remove(addr)
            lastGattConnectAttemptMs.remove(addr)
            probeStartedMs[addr] = now
        }
        if (enabled && targetDevices.isNotEmpty()) startLoop()
    }

    fun getLatestReading(address: String): RssiReading? {
        val reading = latestReadings[address.uppercase()] ?: return null
        val maxAgeMs = (sampleIntervalSeconds * 1000L * 6).coerceAtLeast(25_000L)
        return if (System.currentTimeMillis() - reading.timestampMs <= maxAgeMs) reading else null
    }

    fun getProbeState(address: String): RssiProbeState {
        val key = address.uppercase()
        if (!enabled || !targetDevices.containsKey(key)) return RssiProbeState.IDLE
        if (getLatestReading(key) != null) return RssiProbeState.LIVE
        val started = probeStartedMs[key] ?: System.currentTimeMillis()
        return if ((System.currentTimeMillis() - started) < 14_000L) RssiProbeState.PROBING else RssiProbeState.UNAVAILABLE
    }

    fun isInternalGattProbeEvent(address: String, windowMs: Long = 4_000L): Boolean {
        val normalized = address.uppercase()
        val closedAt = internalGattCloseMs[normalized]
        if (closedAt != null && (System.currentTimeMillis() - closedAt) in 0L..windowMs) return true
        if (gattConnecting[normalized] == true) return true
        return gattActualMac.entries.any { (t, actual) -> actual == normalized && gattConnecting[t] == true }
    }

    fun clearDevice(address: String) {
        val key = address.uppercase()
        closeGatt(key, disconnectFirst = false)
        gattFailCount.remove(key)
        lastGattConnectAttemptMs.remove(key)
        lastGattRssiSuccessMs.remove(key)
        probeStartedMs.remove(key)
        smoothers.remove(key)
        latestReadings.remove(key)
    }

    fun stopAll() {
        loopJob?.cancel()
        loopJob = null
        gattSessions.keys.toList().forEach { closeGatt(it, disconnectFirst = false) }
        activeGattAttemptId.clear()
        gattConnected.clear()
        gattConnecting.clear()
        gattAttemptStartedMs.clear()
        gattFailCount.clear()
        gattReadFailCount.clear()
        lastGattConnectAttemptMs.clear()
        lastGattRssiSuccessMs.clear()
        probeStartedMs.clear()
        smoothers.clear()
        latestReadings.clear()
    }

    private fun startLoop() {
        loopJob?.cancel()
        loopJob = scope.launch {
            while (isActive && enabled) {
                val targets = targetDevices
                if (targets.isNotEmpty() && enableGattChannel &&
                    SystemContextHelper.hasBluetoothPermissions(context) &&
                    BluetoothDeviceInspector.isBluetoothEnabled(context)
                ) {
                    val now = System.currentTimeMillis()
                    for ((addr, name) in targets) {
                        if (gattEligibleAddresses.contains(addr)) {
                            pollGattDevice(addr, name, now)
                        }
                    }
                }
                delay(sampleIntervalSeconds * 1000L)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun pollGattDevice(address: String, targetName: String, now: Long) {
        val existingGatt = gattSessions[address]
        if (existingGatt != null && gattConnected[address] == true) {
            val lastSuccess = lastGattRssiSuccessMs[address] ?: now
            val zombieTimeoutMs = (sampleIntervalSeconds * 1000L * 6).coerceAtLeast(20_000L)
            if (now - lastSuccess > zombieTimeoutMs) {
                closeGatt(address, disconnectFirst = false)
                gattFailCount[address] = (gattFailCount[address] ?: 0) + 1
                return
            }
            val readStarted = runCatching { existingGatt.readRemoteRssi() }.getOrDefault(false)
            if (!readStarted) {
                val fails = (gattReadFailCount[address] ?: 0) + 1
                gattReadFailCount[address] = fails
                if (fails >= 3) {
                    closeGatt(address, disconnectFirst = false)
                    gattFailCount[address] = (gattFailCount[address] ?: 0) + 1
                }
            }
            return
        }

        if (gattConnecting[address] == true) {
            if (now - (gattAttemptStartedMs[address] ?: 0L) < 12_000L) return
            closeGatt(address, disconnectFirst = false)
            gattFailCount[address] = (gattFailCount[address] ?: 0) + 1
        }

        val failCount = gattFailCount[address] ?: 0
        val backoffMs = when (failCount) {
            0 -> 0L
            1 -> 20_000L
            2 -> 45_000L
            3 -> 120_000L
            else -> 300_000L
        }
        if (failCount > 0 && (now - (lastGattConnectAttemptMs[address] ?: 0L)) < backoffMs) return

        val manager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager ?: return
        val adapter = manager.adapter ?: return

        val activeGattDevice = BluetoothDeviceInspector.findConnectedGattDevice(
            context = context,
            targetAddress = address,
            targetName = targetName,
            excludedAddresses = knownOtherAddresses
        )
        val device = activeGattDevice
            ?: runCatching { adapter.getRemoteDevice(address) }.getOrNull()
            ?: return

        closeGatt(address, disconnectFirst = false)
        val attemptId = nextAttemptId.incrementAndGet()
        val actualMac = device.address?.uppercase() ?: address
        activeGattAttemptId[address] = attemptId
        gattActualMac[address] = actualMac
        lastGattConnectAttemptMs[address] = now
        gattAttemptStartedMs[address] = now
        gattConnecting[address] = true

        val callback = object : BluetoothGattCallback() {
            @SuppressLint("MissingPermission")
            override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                if (activeGattAttemptId[address] != attemptId) {
                    runCatching { gatt.close() }
                    return
                }
                gattSessions.putIfAbsent(address, gatt)
                if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                    gattConnecting[address] = false
                    gattConnected[address] = true
                    gattFailCount[address] = 0
                    gattReadFailCount[address] = 0
                    lastGattRssiSuccessMs[address] = System.currentTimeMillis()
                    runCatching { gatt.readRemoteRssi() }
                } else {
                    val wasConnected = gattConnected.remove(address) == true
                    gattConnecting[address] = false
                    activeGattAttemptId.remove(address, attemptId)
                    gattSessions.remove(address, gatt)
                    gattActualMac.remove(address)
                    lastGattRssiSuccessMs.remove(address)
                    val closedAt = System.currentTimeMillis()
                    internalGattCloseMs[address] = closedAt
                    internalGattCloseMs[actualMac] = closedAt
                    runCatching { gatt.close() }
                    if (!wasConnected) gattFailCount[address] = (gattFailCount[address] ?: 0) + 1
                }
            }

            override fun onReadRemoteRssi(gatt: BluetoothGatt, rssi: Int, status: Int) {
                if (activeGattAttemptId[address] != attemptId) return
                if (status == BluetoothGatt.GATT_SUCCESS && rssi in -120..0) {
                    gattReadFailCount[address] = 0
                    lastGattRssiSuccessMs[address] = System.currentTimeMillis()
                    recordSample(address, rssi, "GATT")
                } else {
                    val fails = (gattReadFailCount[address] ?: 0) + 1
                    gattReadFailCount[address] = fails
                    if (fails >= 3) {
                        closeGatt(address, disconnectFirst = false)
                        gattFailCount[address] = (gattFailCount[address] ?: 0) + 1
                    }
                }
            }
        }

        val transport = if (failCount == 1 && activeGattDevice == null) {
            BluetoothDevice.TRANSPORT_AUTO
        } else BluetoothDevice.TRANSPORT_LE

        runCatching {
            @Suppress("DEPRECATION")
            val gatt = device.connectGatt(context, false, callback, transport)
            if (gatt != null) {
                if (activeGattAttemptId[address] == attemptId) gattSessions[address] = gatt
                else runCatching { gatt.close() }
            } else {
                activeGattAttemptId.remove(address, attemptId)
                gattConnecting[address] = false
                gattActualMac.remove(address)
                gattFailCount[address] = failCount + 1
            }
        }.onFailure {
            activeGattAttemptId.remove(address, attemptId)
            gattConnecting[address] = false
            gattActualMac.remove(address)
            gattFailCount[address] = failCount + 1
        }
    }

    @SuppressLint("MissingPermission")
    private fun closeGatt(address: String, disconnectFirst: Boolean) {
        activeGattAttemptId.remove(address)
        val wasConnected = gattConnected.remove(address) == true
        gattConnecting.remove(address)
        gattAttemptStartedMs.remove(address)
        gattReadFailCount.remove(address)
        lastGattRssiSuccessMs.remove(address)
        val actualMac = gattActualMac.remove(address)
        val gatt = gattSessions.remove(address) ?: return
        val now = System.currentTimeMillis()
        internalGattCloseMs[address] = now
        if (actualMac != null) internalGattCloseMs[actualMac] = now
        runCatching {
            if (disconnectFirst && wasConnected) gatt.disconnect()
            gatt.close()
        }
    }

    private fun recordSample(address: String, rawRssi: Int, source: String) {
        val now = System.currentTimeMillis()
        val smoother = smoothers.computeIfAbsent(address) { RssiSmoother() }
        val smoothed = smoother.push(rawRssi, smoothingMode, now)
        val reading = RssiReading(
            address = address,
            smoothedDbm = smoothed,
            rawDbm = rawRssi,
            source = source,
            timestampMs = now
        )
        latestReadings[address] = reading
        onReading(reading)
    }
}
