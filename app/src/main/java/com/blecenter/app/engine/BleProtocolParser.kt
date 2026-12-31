package com.blecenter.app.engine

import com.blecenter.app.data.BeaconProtocolType
import com.blecenter.app.data.BleCenterProtocol
import com.blecenter.app.data.RadarTarget
import com.blecenter.app.data.SpaceAnchor
import com.blecenter.app.data.TrackedItem
import java.util.UUID
import kotlin.math.pow
import kotlin.math.roundToInt

data class ParsedIBeacon(
    val uuid: String,
    val major: Int,
    val minor: Int,
    val txPower: Int
)

data class ParsedEddystoneUid(
    val txPowerAt0m: Int,
    val namespaceHex: String,
    val instanceHex: String
)

data class ParsedEddystoneTlm(
    val batteryMv: Int,
    val batteryPercent: Int,
    val temperatureC: Float?,
    val advCount: Long,
    val uptimeDeciSec: Long
)

data class ParsedBlePacket(
    val address: String,
    val deviceName: String?,
    val rssiDbm: Int,
    val timestampMs: Long,
    val vendorLabel: String,
    val manufacturerId: Int?,
    val manufacturerHexPrefix: String,
    val serviceUuids: List<String>,
    val iBeacon: ParsedIBeacon? = null,
    val eddystoneUid: ParsedEddystoneUid? = null,
    val eddystoneTlm: ParsedEddystoneTlm? = null,
    val blueAnchorServiceUuid: String? = null,
    val blueAnchorTag: String? = null
) {
    fun primaryProtocol(): BeaconProtocolType = when {
        iBeacon != null -> BeaconProtocolType.IBEACON
        blueAnchorServiceUuid != null -> BeaconProtocolType.BLUEANCHOR_UUID
        eddystoneUid != null -> BeaconProtocolType.EDDYSTONE_UID
        else -> BeaconProtocolType.FIXED_MAC_BLE
    }

    fun logicalKey(): String = when {
        iBeacon != null -> "IBEACON:${iBeacon.uuid}:${iBeacon.major}:${iBeacon.minor}"
        blueAnchorServiceUuid != null -> "BA:${blueAnchorServiceUuid}:${(blueAnchorTag ?: deviceName ?: address).uppercase()}"
        eddystoneUid != null -> "EDDY:${eddystoneUid.namespaceHex}:${eddystoneUid.instanceHex}"
        else -> "MAC:$address"
    }
}

/**
 * Pure, unit-testable BLE advertisement decoder supporting:
 * - Standard iBeacon (Apple 0x004C + 0x02 0x15 UUID/Major/Minor/TxPower)
 * - Eddystone UID (0xFEAA, frame 0x00) & Eddystone TLM telemetry (frame 0x20: battery mV/% & temp)
 * - BlueAnchor native fixed 128-bit Service UUID + LocalName tag
 * - Generic fixed-MAC BLE & manufacturer payload prefix fingerprints
 */
object BleProtocolParser {

    fun parseIBeacon(manufacturerId: Int, payload: ByteArray?): ParsedIBeacon? {
        if (manufacturerId != BleCenterProtocol.APPLE_MANUFACTURER_ID) return null
        if (payload == null || payload.size < 23) return null
        if (payload[0].toInt() and 0xFF != 0x02 || payload[1].toInt() and 0xFF != 0x15) return null

        val uuid = bytesToUuidString(payload, 2)
        val major = ((payload[18].toInt() and 0xFF) shl 8) or (payload[19].toInt() and 0xFF)
        val minor = ((payload[20].toInt() and 0xFF) shl 8) or (payload[21].toInt() and 0xFF)
        val txPower = payload[22].toInt() // signed byte, e.g. -59
        return ParsedIBeacon(uuid = uuid, major = major, minor = minor, txPower = txPower)
    }

    fun parseEddystoneUid(serviceData: ByteArray?): ParsedEddystoneUid? {
        if (serviceData == null || serviceData.size < 18) return null
        if ((serviceData[0].toInt() and 0xFF) != 0x00) return null
        val txPower0m = serviceData[1].toInt() // signed byte
        val namespace = bytesToHex(serviceData, 2, 10)
        val instance = bytesToHex(serviceData, 12, 6)
        return ParsedEddystoneUid(
            txPowerAt0m = txPower0m,
            namespaceHex = namespace,
            instanceHex = instance
        )
    }

    fun parseEddystoneTlm(serviceData: ByteArray?): ParsedEddystoneTlm? {
        if (serviceData == null || serviceData.size < 14) return null
        if ((serviceData[0].toInt() and 0xFF) != 0x20) return null
        val version = serviceData[1].toInt() and 0xFF
        if (version != 0x00) return null // unencrypted TLM
        val batteryMv = ((serviceData[2].toInt() and 0xFF) shl 8) or (serviceData[3].toInt() and 0xFF)
        val tempInt = serviceData[4].toInt() // signed 8.8 fixed point
        val tempFrac = serviceData[5].toInt() and 0xFF
        val temperatureC = if (tempInt == -128 && tempFrac == 0) {
            null // 0x8000 = unsupported temperature
        } else {
            tempInt + (tempFrac / 256.0f)
        }
        val advCount = ((serviceData[6].toLong() and 0xFF) shl 24) or
            ((serviceData[7].toLong() and 0xFF) shl 16) or
            ((serviceData[8].toLong() and 0xFF) shl 8) or
            (serviceData[9].toLong() and 0xFF)
        val uptimeDeci = ((serviceData[10].toLong() and 0xFF) shl 24) or
            ((serviceData[11].toLong() and 0xFF) shl 16) or
            ((serviceData[12].toLong() and 0xFF) shl 8) or
            (serviceData[13].toLong() and 0xFF)

        return ParsedEddystoneTlm(
            batteryMv = batteryMv,
            batteryPercent = estimateCr2032BatteryPercent(batteryMv),
            temperatureC = temperatureC,
            advCount = advCount,
            uptimeDeciSec = uptimeDeci
        )
    }

    /**
     * Converts CR2032 / lithium coin cell voltage (mV) to intuitive 0..100% battery level.
     */
    fun estimateCr2032BatteryPercent(batteryMv: Int): Int {
        if (batteryMv <= 0) return 0
        return when {
            batteryMv >= 3000 -> 100
            batteryMv >= 2900 -> 85 + ((batteryMv - 2900) * 15 / 100)
            batteryMv >= 2700 -> 50 + ((batteryMv - 2700) * 35 / 200)
            batteryMv >= 2400 -> 15 + ((batteryMv - 2400) * 35 / 300)
            batteryMv >= 2000 -> ((batteryMv - 2000) * 15 / 400)
            else -> 0
        }.coerceIn(0, 100)
    }

    /**
     * Indoor log-distance path loss estimator.
     * [txPowerAt1m] defaults to -59 dBm for typical iBeacon/BLE tags; n = 2.4 indoor exponent.
     */
    fun estimateDistanceMeters(rssiDbm: Int, txPowerAt1m: Int = -59, pathLossExponent: Double = 2.4): Float {
        if (rssiDbm >= 0) return 0.1f
        val ratio = (txPowerAt1m - rssiDbm).toDouble() / (10.0 * pathLossExponent)
        val meters = 10.0.pow(ratio)
        return meters.toFloat().coerceIn(0.1f, 30.0f)
    }

    fun proximityTierLabel(rssiDbm: Int, txPowerAt1m: Int = -59): Pair<String, Float> {
        val delta = rssiDbm - txPowerAt1m // >=0 means <1m, -15 means ~4m, -30 means ~15m
        val progress = ((rssiDbm - (-100)).toFloat() / ((-42) - (-100)).toFloat()).coerceIn(0f, 1f)
        val label = when {
            delta >= 3 || rssiDbm >= -52 -> "就在手边（贴近）"
            delta >= -7 || rssiDbm >= -64 -> "非常近（约 0.5–1.5 米）"
            delta >= -16 || rssiDbm >= -75 -> "较近（约 1.5–4 米）"
            delta >= -26 || rssiDbm >= -86 -> "较远（约 4–8 米）"
            else -> "信号微弱（较远或遮挡）"
        }
        return label to progress
    }

    fun matchesSpaceAnchor(packet: ParsedBlePacket, anchor: SpaceAnchor): Boolean {
        return when (anchor.protocol) {
            BeaconProtocolType.IBEACON -> {
                val ib = packet.iBeacon ?: return false
                val uuidMatch = anchor.iBeaconUuid.isBlank() ||
                    ib.uuid.equals(anchor.iBeaconUuid.trim(), ignoreCase = true)
                val majorMatch = anchor.iBeaconMajor == null || ib.major == anchor.iBeaconMajor
                val minorMatch = anchor.iBeaconMinor == null || ib.minor == anchor.iBeaconMinor
                uuidMatch && majorMatch && minorMatch
            }
            BeaconProtocolType.BLUEANCHOR_UUID -> {
                val wantUuid = anchor.serviceUuid.trim().uppercase().ifBlank {
                    BleCenterProtocol.BLUEANCHOR_SERVICE_UUID_STRING.uppercase()
                }
                val hasUuid = packet.blueAnchorServiceUuid.equals(wantUuid, ignoreCase = true) ||
                    packet.serviceUuids.any { it.equals(wantUuid, ignoreCase = true) }
                if (!hasUuid) return false
                val wantTag = anchor.beaconTag.trim()
                val actualTag = (packet.blueAnchorTag ?: packet.deviceName).orEmpty()
                wantTag.isBlank() || wantTag == "*" ||
                    actualTag.equals(wantTag, ignoreCase = true) ||
                    actualTag.contains(wantTag, ignoreCase = true)
            }
            BeaconProtocolType.EDDYSTONE_UID -> {
                val uid = packet.eddystoneUid ?: return false
                val nsOk = anchor.eddystoneNamespace.isBlank() ||
                    uid.namespaceHex.equals(anchor.eddystoneNamespace.trim(), ignoreCase = true)
                val instOk = anchor.eddystoneInstance.isBlank() ||
                    uid.instanceHex.equals(anchor.eddystoneInstance.trim(), ignoreCase = true)
                nsOk && instOk
            }
            BeaconProtocolType.FIXED_MAC_BLE -> {
                anchor.macAddress.isNotBlank() &&
                    packet.address.equals(anchor.macAddress.trim(), ignoreCase = true)
            }
            BeaconProtocolType.PAIRED_ACTIVE_PROBE,
            BeaconProtocolType.CONNECTED_ONLY -> false
        }
    }

    fun matchesTrackedItem(packet: ParsedBlePacket, item: TrackedItem): Boolean {
        return when (item.protocol) {
            BeaconProtocolType.IBEACON -> {
                val ib = packet.iBeacon ?: return false
                val uuidMatch = item.iBeaconUuid.isBlank() ||
                    ib.uuid.equals(item.iBeaconUuid.trim(), ignoreCase = true)
                val majorMatch = item.iBeaconMajor == null || ib.major == item.iBeaconMajor
                val minorMatch = item.iBeaconMinor == null || ib.minor == item.iBeaconMinor
                uuidMatch && majorMatch && minorMatch
            }
            BeaconProtocolType.BLUEANCHOR_UUID -> {
                val wantUuid = item.serviceUuid.trim().uppercase().ifBlank {
                    BleCenterProtocol.BLUEANCHOR_SERVICE_UUID_STRING.uppercase()
                }
                val hasUuid = packet.blueAnchorServiceUuid.equals(wantUuid, ignoreCase = true) ||
                    packet.serviceUuids.any { it.equals(wantUuid, ignoreCase = true) }
                if (!hasUuid) return false
                val wantTag = item.beaconTag.trim()
                val actualTag = (packet.blueAnchorTag ?: packet.deviceName).orEmpty()
                wantTag.isBlank() || wantTag == "*" ||
                    actualTag.equals(wantTag, ignoreCase = true) ||
                    actualTag.contains(wantTag, ignoreCase = true)
            }
            BeaconProtocolType.EDDYSTONE_UID -> {
                val uid = packet.eddystoneUid ?: return false
                val nsOk = item.eddystoneNamespace.isBlank() ||
                    uid.namespaceHex.equals(item.eddystoneNamespace.trim(), ignoreCase = true)
                val instOk = item.eddystoneInstance.isBlank() ||
                    uid.instanceHex.equals(item.eddystoneInstance.trim(), ignoreCase = true)
                nsOk && instOk
            }
            BeaconProtocolType.FIXED_MAC_BLE -> {
                item.macAddress.isNotBlank() &&
                    packet.address.equals(item.macAddress.trim(), ignoreCase = true)
            }
            BeaconProtocolType.PAIRED_ACTIVE_PROBE,
            BeaconProtocolType.CONNECTED_ONLY -> false
        }
    }

    fun matchesRadarTarget(packet: ParsedBlePacket, target: RadarTarget): Boolean {
        return when (target.protocol) {
            BeaconProtocolType.IBEACON -> {
                val ib = packet.iBeacon ?: return false
                (target.iBeaconUuid.isBlank() || ib.uuid.equals(target.iBeaconUuid, ignoreCase = true)) &&
                    (target.iBeaconMajor == null || ib.major == target.iBeaconMajor) &&
                    (target.iBeaconMinor == null || ib.minor == target.iBeaconMinor)
            }
            BeaconProtocolType.BLUEANCHOR_UUID -> {
                val wantUuid = target.serviceUuid.ifBlank { BleCenterProtocol.BLUEANCHOR_SERVICE_UUID_STRING }
                val hasUuid = packet.blueAnchorServiceUuid.equals(wantUuid, ignoreCase = true) ||
                    packet.serviceUuids.any { it.equals(wantUuid, ignoreCase = true) }
                if (!hasUuid) return false
                val wantTag = target.beaconTag.trim()
                val actualTag = (packet.blueAnchorTag ?: packet.deviceName).orEmpty()
                wantTag.isBlank() || wantTag == "*" ||
                    actualTag.equals(wantTag, ignoreCase = true) ||
                    actualTag.contains(wantTag, ignoreCase = true)
            }
            BeaconProtocolType.EDDYSTONE_UID -> {
                val uid = packet.eddystoneUid ?: return false
                (target.eddystoneNamespace.isBlank() || uid.namespaceHex.equals(target.eddystoneNamespace, ignoreCase = true)) &&
                    (target.eddystoneInstance.isBlank() || uid.instanceHex.equals(target.eddystoneInstance, ignoreCase = true))
            }
            else -> target.macAddress.isNotBlank() && packet.address.equals(target.macAddress, ignoreCase = true)
        }
    }

    fun detectVendorLabel(manufacturerId: Int?): String = when (manufacturerId) {
        0x004C -> "Apple / iBeacon"
        0x027D -> "华为 / 荣耀"
        0x038F -> "小米"
        0x0075 -> "三星"
        0x00E0 -> "Google"
        0x0087 -> "Garmin"
        0x0157 -> "Amazfit"
        0x0059 -> "Nordic Semi"
        0x02E5 -> "Espressif (ESP32)"
        null -> "通用 BLE"
        else -> String.format("厂商 0x%04X", manufacturerId)
    }

    fun bytesToUuidString(bytes: ByteArray, offset: Int): String {
        var msb = 0L
        for (i in 0 until 8) {
            msb = (msb shl 8) or (bytes[offset + i].toLong() and 0xFF)
        }
        var lsb = 0L
        for (i in 8 until 16) {
            lsb = (lsb shl 8) or (bytes[offset + i].toLong() and 0xFF)
        }
        return UUID(msb, lsb).toString().uppercase()
    }

    fun bytesToHex(bytes: ByteArray, offset: Int, length: Int): String {
        val sb = StringBuilder(length * 2)
        for (i in offset until (offset + length).coerceAtMost(bytes.size)) {
            sb.append(String.format("%02X", bytes[i]))
        }
        return sb.toString()
    }

    fun formatMeters(meters: Float?): String {
        if (meters == null) return "--"
        return if (meters < 1.0f) {
            "${(meters * 100).roundToInt()} cm"
        } else {
            String.format("%.1f m", meters)
        }
    }
}
