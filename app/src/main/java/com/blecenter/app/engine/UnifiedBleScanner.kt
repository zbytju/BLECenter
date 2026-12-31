package com.blecenter.app.engine

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.ParcelUuid
import com.blecenter.app.data.BeaconProtocolType
import com.blecenter.app.data.BleCenterProtocol
import com.blecenter.app.data.CenterSettings
import com.blecenter.app.data.DiscoveredBleBeacon
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

enum class UnifiedScanTier(val label: String, val androidMode: Int) {
    STOPPED("零扫描待机", ScanSettings.SCAN_MODE_LOW_POWER),
    LOW_POWER("低功耗硬件过滤", ScanSettings.SCAN_MODE_LOW_POWER),
    BALANCED("均衡复核扫描", ScanSettings.SCAN_MODE_BALANCED),
    LOW_LATENCY("高速发现/雷达", ScanSettings.SCAN_MODE_LOW_LATENCY)
}

/**
 * Single hardware-filtered BLE scanner orchestrating ALL BLECenter listeners:
 * - Space anchors (iBeacon, BlueAnchor UUID, Eddystone, Fixed MAC)
 * - Tracked personal items (iBeacon, Eddystone + TLM battery, BlueAnchor UUID, Fixed MAC)
 * - Earbud case guard (micro beacon + native vendor/prefix fingerprint + closed-case earbuds)
 * - Phone anti-lost bound beacons & scan fallback
 * - Proximity Radar & Nearby Discovery / 2-step Diff Probe
 *
 * Key engineering guarantees:
 * 1) Strict mutex lock prevents asynchronous ScanCallback leaks when switching scan tiers.
 * 2) Hardware ScanFilter deduplication merges all iBeacons into a single 0x004C/0x0215 mask slot
 *    and deduplicates UUIDs/MACs so buying 10+ beacons never overflows chip filter slots.
 * 3) Respects Android's 5-starts-per-30s scan throttle for non-urgent reconfigurations.
 * 4) Caches Eddystone-TLM battery telemetry per MAC so interleaved iBeacon + TLM tags report battery %.
 */
class UnifiedBleScanner(
    private val context: Context,
    private val onPacket: (ParsedBlePacket) -> Unit
) {
    private val lock = Any()
    private val bluetoothManager: BluetoothManager?
        get() = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val bluetoothAdapter: BluetoothAdapter?
        get() = bluetoothManager?.adapter

    private val tlmByMac = ConcurrentHashMap<String, ParsedEddystoneTlm>()
    private val recentDiscovered = ConcurrentHashMap<String, DiscoveredBleBeacon>()

    @Volatile private var activeCallback: ScanCallback? = null
    @Volatile private var activeScanner: BluetoothLeScanner? = null
    @Volatile private var activeTier: UnifiedScanTier = UnifiedScanTier.STOPPED
    @Volatile private var activeFilterSignature: String = ""
    @Volatile private var activeFilterCount: Int = 0
    @Volatile private var lastScanStartMs: Long = 0L

    fun currentTier(): UnifiedScanTier = activeTier
    fun activeFilterSlotCount(): Int = activeFilterCount

    fun getCachedTelemetry(macAddress: String): ParsedEddystoneTlm? =
        tlmByMac[macAddress.uppercase()]

    fun getRecentDiscoveredBeacons(nowMs: Long = System.currentTimeMillis()): List<DiscoveredBleBeacon> {
        val cutoff = nowMs - 25_000L
        return recentDiscovered.values
            .filter { it.lastSeenMs >= cutoff }
            .sortedByDescending { it.rssiDbm }
            .take(35)
    }

    fun clearDiscoveredCache() {
        recentDiscovered.clear()
    }

    /**
     * Reconciles desired scan tier & hardware filters across all active modules.
     * [unfilteredDiscovery] should ONLY be true while user is actively on discovery/diff-probe UI (screen on).
     */
    @SuppressLint("MissingPermission")
    fun sync(
        settings: CenterSettings,
        desiredTier: UnifiedScanTier,
        unfilteredDiscovery: Boolean,
        extraMacs: Set<String> = emptySet(),
        caseGuardActive: Boolean = false,
        closedCaseActive: Boolean = false
    ) {
        synchronized(lock) {
            if (desiredTier == UnifiedScanTier.STOPPED) {
                stopLocked()
                return
            }
            if (!SystemContextHelper.hasBluetoothPermissions(context) ||
                bluetoothAdapter?.isEnabled != true
            ) {
                stopLocked()
                return
            }

            val filters: List<ScanFilter>? = if (unfilteredDiscovery) {
                null
            } else {
                buildDeduplicatedHardwareFilters(
                    settings = settings,
                    extraMacs = extraMacs,
                    caseGuardActive = caseGuardActive,
                    closedCaseActive = closedCaseActive
                )
            }

            // If no hardware filters and not discovering, no need to run BLE scan at all!
            if (!unfilteredDiscovery && filters.isNullOrEmpty()) {
                stopLocked()
                return
            }

            val sig = if (unfilteredDiscovery) {
                "UNFILTERED:${desiredTier.name}"
            } else {
                "FILTERED:${desiredTier.name}:${filters?.joinToString("|") { it.toString() }}"
            }

            if (activeCallback != null && activeTier == desiredTier && activeFilterSignature == sig) {
                return
            }

            val now = System.currentTimeMillis()
            val isUrgentUpgrade = desiredTier.ordinal > activeTier.ordinal || unfilteredDiscovery
            if (activeCallback != null && !isUrgentUpgrade && (now - lastScanStartMs) < 6_500L) {
                return
            }

            val scanner = bluetoothAdapter?.bluetoothLeScanner ?: return
            stopLocked()

            val scanSettings = ScanSettings.Builder()
                .setScanMode(desiredTier.androidMode)
                .setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES)
                .setMatchMode(ScanSettings.MATCH_MODE_AGGRESSIVE)
                .setReportDelay(0L)
                .build()

            val cb = object : ScanCallback() {
                override fun onScanResult(callbackType: Int, result: ScanResult) {
                    if (activeCallback !== this) return
                    handleScanResult(result)
                }

                override fun onBatchScanResults(results: MutableList<ScanResult>) {
                    if (activeCallback !== this) return
                    results.forEach { handleScanResult(it) }
                }

                override fun onScanFailed(errorCode: Int) {
                    synchronized(lock) {
                        if (activeCallback === this) {
                            activeCallback = null
                            activeScanner = null
                            activeTier = UnifiedScanTier.STOPPED
                            activeFilterSignature = ""
                            activeFilterCount = 0
                        }
                    }
                }
            }

            runCatching {
                scanner.startScan(filters, scanSettings, cb)
                activeCallback = cb
                activeScanner = scanner
                activeTier = desiredTier
                activeFilterSignature = sig
                activeFilterCount = filters?.size ?: 0
                lastScanStartMs = now
            }.onFailure {
                activeCallback = null
                activeScanner = null
                activeTier = UnifiedScanTier.STOPPED
                activeFilterCount = 0
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun stop() {
        synchronized(lock) {
            stopLocked()
        }
    }

    @SuppressLint("MissingPermission")
    private fun stopLocked() {
        val cb = activeCallback
        val scanner = activeScanner
        activeCallback = null
        activeScanner = null
        activeTier = UnifiedScanTier.STOPPED
        activeFilterSignature = ""
        activeFilterCount = 0
        if (cb != null && scanner != null && SystemContextHelper.hasBluetoothPermissions(context)) {
            runCatching { scanner.stopScan(cb) }
        }
    }

    @SuppressLint("MissingPermission")
    private fun handleScanResult(result: ScanResult) {
        val rssi = result.rssi
        // Accept full close-range RSSI up to 0 dBm (avoids APK2's historic -10 dBm close-contact bug)
        if (rssi !in -118..0) return
        val addr = result.device?.address?.uppercase() ?: return
        val now = System.currentTimeMillis()
        val record = result.scanRecord

        val devName = record?.deviceName?.takeIf { it.isNotBlank() }
            ?: runCatching { result.device?.name?.takeIf { it.isNotBlank() } }.getOrNull()

        val serviceUuids = record?.serviceUuids?.map { it.uuid.toString().uppercase() }.orEmpty()

        // Parse manufacturer data (first entry + specifically Apple iBeacon if present)
        val mfgData = record?.manufacturerSpecificData
        var primaryMfgId: Int? = null
        var primaryMfgPrefix = ""
        var parsedIBeacon: ParsedIBeacon? = null
        if (mfgData != null && mfgData.size() > 0) {
            primaryMfgId = mfgData.keyAt(0)
            primaryMfgPrefix = mfgData.valueAt(0)
                ?.take(6)
                ?.joinToString("") { b -> String.format("%02X", b) }
                .orEmpty()
            for (i in 0 until mfgData.size()) {
                val id = mfgData.keyAt(i)
                val bytes = mfgData.valueAt(i)
                val ib = BleProtocolParser.parseIBeacon(id, bytes)
                if (ib != null) {
                    parsedIBeacon = ib
                    primaryMfgId = id
                    primaryMfgPrefix = bytes?.take(6)?.joinToString("") { b -> String.format("%02X", b) }.orEmpty()
                    break
                }
            }
        }

        // Parse Eddystone Service Data (0xFEAA)
        var parsedEddyUid: ParsedEddystoneUid? = null
        var parsedEddyTlm: ParsedEddystoneTlm? = null
        val eddyParcel = ParcelUuid(UUID.fromString(BleCenterProtocol.EDDYSTONE_SERVICE_UUID_16))
        val eddyBytes = record?.getServiceData(eddyParcel)
        if (eddyBytes != null) {
            parsedEddyUid = BleProtocolParser.parseEddystoneUid(eddyBytes)
            parsedEddyTlm = BleProtocolParser.parseEddystoneTlm(eddyBytes)
            if (parsedEddyTlm != null) {
                tlmByMac[addr] = parsedEddyTlm
            }
        }

        // BlueAnchor compatible Service UUID
        val baUuid = serviceUuids.firstOrNull {
            it.equals(BleCenterProtocol.BLUEANCHOR_SERVICE_UUID_STRING, ignoreCase = true)
        } ?: serviceUuids.firstOrNull()

        val vendor = BleProtocolParser.detectVendorLabel(primaryMfgId)
        val packet = ParsedBlePacket(
            address = addr,
            deviceName = devName?.trim(),
            rssiDbm = rssi,
            timestampMs = now,
            vendorLabel = vendor,
            manufacturerId = primaryMfgId,
            manufacturerHexPrefix = primaryMfgPrefix,
            serviceUuids = serviceUuids,
            iBeacon = parsedIBeacon,
            eddystoneUid = parsedEddyUid,
            eddystoneTlm = parsedEddyTlm ?: tlmByMac[addr],
            blueAnchorServiceUuid = if (serviceUuids.any { it.equals(BleCenterProtocol.BLUEANCHOR_SERVICE_UUID_STRING, true) }) {
                BleCenterProtocol.BLUEANCHOR_SERVICE_UUID_STRING.uppercase()
            } else null,
            blueAnchorTag = if (baUuid != null) devName?.trim() else null
        )

        updateDiscoveredBeaconCache(packet)
        onPacket(packet)
    }

    private fun updateDiscoveredBeaconCache(packet: ParsedBlePacket) {
        val protocol = packet.primaryProtocol()
        val key = packet.logicalKey()
        val tlm = packet.eddystoneTlm ?: tlmByMac[packet.address]
        val displayName = when {
            packet.iBeacon != null -> {
                val base = packet.deviceName ?: "iBeacon"
                "$base (${packet.iBeacon.major}/${packet.iBeacon.minor})"
            }
            packet.blueAnchorServiceUuid != null -> {
                packet.blueAnchorTag ?: packet.deviceName ?: "蓝锚信标 (${packet.address.takeLast(5)})"
            }
            packet.eddystoneUid != null -> {
                packet.deviceName ?: "Eddystone (${packet.eddystoneUid.instanceHex.takeLast(6)})"
            }
            else -> packet.deviceName ?: "${packet.vendorLabel} (${packet.address.takeLast(5)})"
        }

        recentDiscovered[key] = DiscoveredBleBeacon(
            key = key,
            address = packet.address,
            displayName = displayName,
            protocol = protocol,
            rssiDbm = packet.rssiDbm,
            vendorLabel = packet.vendorLabel,
            lastSeenMs = packet.timestampMs,
            iBeaconUuid = packet.iBeacon?.uuid,
            iBeaconMajor = packet.iBeacon?.major,
            iBeaconMinor = packet.iBeacon?.minor,
            txPower = packet.iBeacon?.txPower ?: packet.eddystoneUid?.txPowerAt0m,
            eddystoneNamespace = packet.eddystoneUid?.namespaceHex,
            eddystoneInstance = packet.eddystoneUid?.instanceHex,
            batteryPercent = tlm?.batteryPercent,
            batteryMv = tlm?.batteryMv,
            temperatureC = tlm?.temperatureC,
            serviceUuid = packet.blueAnchorServiceUuid ?: packet.serviceUuids.firstOrNull(),
            beaconTag = packet.blueAnchorTag ?: packet.deviceName,
            manufacturerId = packet.manufacturerId,
            manufacturerHexPrefix = packet.manufacturerHexPrefix
        )
    }

    /**
     * Deduplicates hardware scan filters across all modules to stay well within Android chip filter limits.
     */
    private fun buildDeduplicatedHardwareFilters(
        settings: CenterSettings,
        extraMacs: Set<String>,
        caseGuardActive: Boolean,
        closedCaseActive: Boolean
    ): List<ScanFilter> {
        val filters = mutableListOf<ScanFilter>()
        val serviceUuids = linkedSetOf<String>()
        val macs = linkedSetOf<String>()
        var needIBeaconFilter = false
        var needEddystoneFilter = false

        // 1. Space Anchors
        for (anchor in settings.enabledSpaceAnchors()) {
            when (anchor.protocol) {
                BeaconProtocolType.IBEACON -> {
                    needIBeaconFilter = true
                    needEddystoneFilter = true // also pick up interleaved TLM battery frames
                }
                BeaconProtocolType.BLUEANCHOR_UUID -> {
                    serviceUuids.add(anchor.serviceUuid.ifBlank { BleCenterProtocol.BLUEANCHOR_SERVICE_UUID_STRING }.uppercase())
                }
                BeaconProtocolType.EDDYSTONE_UID -> needEddystoneFilter = true
                BeaconProtocolType.FIXED_MAC_BLE -> {
                    if (anchor.macAddress.isNotBlank()) macs.add(anchor.macAddress.uppercase())
                }
                else -> Unit
            }
        }

        // 2. Tracked Personal Items
        for (item in settings.enabledTrackedItems()) {
            when (item.protocol) {
                BeaconProtocolType.IBEACON -> {
                    needIBeaconFilter = true
                    needEddystoneFilter = true
                }
                BeaconProtocolType.BLUEANCHOR_UUID -> {
                    serviceUuids.add(item.serviceUuid.ifBlank { BleCenterProtocol.BLUEANCHOR_SERVICE_UUID_STRING }.uppercase())
                }
                BeaconProtocolType.EDDYSTONE_UID -> needEddystoneFilter = true
                BeaconProtocolType.FIXED_MAC_BLE -> {
                    if (item.macAddress.isNotBlank()) macs.add(item.macAddress.uppercase())
                }
                else -> Unit
            }
        }

        // 3. Phone Anti-Lost Bound Beacons
        if (settings.enableRssiMonitor) {
            settings.rssiBeaconAddresses.forEach { macs.add(it.uppercase()) }
        }

        // 4. Extra MACs (e.g. radar target or watch BLE aliases)
        extraMacs.forEach { macs.add(it.uppercase()) }

        // 5. Earbud Case Guard (only when actively needed!)
        if (caseGuardActive || closedCaseActive) {
            if (settings.caseBeaconAddress.isNotBlank()) {
                macs.add(settings.caseBeaconAddress.uppercase())
            }
            if (settings.caseNativeAddress.isNotBlank()) {
                macs.add(settings.caseNativeAddress.uppercase())
            }
            if (settings.caseNativeServiceUuid.isNotBlank()) {
                serviceUuids.add(settings.caseNativeServiceUuid.uppercase())
            }
            if (settings.caseNativeMfgId >= 0) {
                val prefixBytes = hexToBytes(settings.caseNativeMfgPrefixHex)
                runCatching {
                    if (prefixBytes.isNotEmpty()) {
                        val mask = ByteArray(prefixBytes.size) { 0xFF.toByte() }
                        filters.add(
                            ScanFilter.Builder()
                                .setManufacturerData(settings.caseNativeMfgId, prefixBytes, mask)
                                .build()
                        )
                    } else {
                        filters.add(
                            ScanFilter.Builder()
                                .setManufacturerData(settings.caseNativeMfgId, byteArrayOf())
                                .build()
                        )
                    }
                }
            }
            if (closedCaseActive) {
                settings.caseTriggerEarbudAddresses.forEach { macs.add(it.uppercase()) }
            }
        }

        // Build consolidated hardware filters
        if (needIBeaconFilter) {
            // Single shared hardware filter catches ALL Apple iBeacon packets (0x004C, prefix 0x02 0x15)
            runCatching {
                filters.add(
                    ScanFilter.Builder()
                        .setManufacturerData(
                            BleCenterProtocol.APPLE_MANUFACTURER_ID,
                            byteArrayOf(0x02, 0x15),
                            byteArrayOf(0xFF.toByte(), 0xFF.toByte())
                        )
                        .build()
                )
            }
        }
        if (needEddystoneFilter) {
            serviceUuids.add(BleCenterProtocol.EDDYSTONE_SERVICE_UUID_16)
        }

        for (uuidStr in serviceUuids) {
            runCatching {
                filters.add(ScanFilter.Builder().setServiceUuid(ParcelUuid(UUID.fromString(uuidStr))).build())
            }
        }
        for (mac in macs) {
            if (BluetoothAdapter.checkBluetoothAddress(mac)) {
                runCatching {
                    filters.add(ScanFilter.Builder().setDeviceAddress(mac).build())
                }
            }
        }
        return filters
    }

    private fun hexToBytes(hex: String): ByteArray {
        val clean = hex.trim().replace(":", "").replace(" ", "")
        if (clean.length < 2) return byteArrayOf()
        val evenLen = clean.length - (clean.length % 2)
        val out = ByteArray(evenLen / 2)
        for (i in 0 until evenLen step 2) {
            out[i / 2] = clean.substring(i, i + 2).toIntOrNull(16)?.toByte() ?: return byteArrayOf()
        }
        return out
    }
}
