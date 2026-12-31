package com.blecenter.app

import com.blecenter.app.data.BeaconProtocolType
import com.blecenter.app.data.BleCenterProtocol
import com.blecenter.app.data.SpaceAnchor
import com.blecenter.app.data.TrackedItem
import com.blecenter.app.engine.BleProtocolParser
import com.blecenter.app.engine.ParsedBlePacket
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BleProtocolParserTest {

    @Test
    fun parseStandardAppleIBeacon_extractsUuidMajorMinorTxPower() {
        // UUID: E2C56DB5-DFFB-48D2-B060-D0F5A71096E0, Major=1001 (0x03E9), Minor=42 (0x002A), TxPower=-59 (0xC5)
        val payload = byteArrayOf(
            0x02, 0x15,
            0xE2.toByte(), 0xC5.toByte(), 0x6D, 0xB5.toByte(),
            0xDF.toByte(), 0xFB.toByte(), 0x48, 0xD2.toByte(),
            0xB0.toByte(), 0x60, 0xD0.toByte(), 0xF5.toByte(),
            0xA7.toByte(), 0x10, 0x96.toByte(), 0xE0.toByte(),
            0x03, 0xE9.toByte(),
            0x00, 0x2A,
            (-59).toByte()
        )
        val parsed = BleProtocolParser.parseIBeacon(BleCenterProtocol.APPLE_MANUFACTURER_ID, payload)
        assertNotNull(parsed)
        assertEquals("E2C56DB5-DFFB-48D2-B060-D0F5A71096E0", parsed!!.uuid)
        assertEquals(1001, parsed.major)
        assertEquals(42, parsed.minor)
        assertEquals(-59, parsed.txPower)
    }

    @Test
    fun parseIBeacon_rejectsNonAppleOrWrongHeader() {
        val payload = ByteArray(23) { 0x01 }
        assertNull(BleProtocolParser.parseIBeacon(0x0059, payload))
        assertNull(BleProtocolParser.parseIBeacon(BleCenterProtocol.APPLE_MANUFACTURER_ID, payload))
    }

    @Test
    fun parseEddystoneUidAndTlm_decodesIdsBatteryAndTemp() {
        val uidBytes = ByteArray(18).apply {
            this[0] = 0x00
            this[1] = (-20).toByte()
            for (i in 2 until 12) this[i] = (0xA0 + i).toByte()
            for (i in 12 until 18) this[i] = (0x10 + i).toByte()
        }
        val uid = BleProtocolParser.parseEddystoneUid(uidBytes)
        assertNotNull(uid)
        assertEquals(-20, uid!!.txPowerAt0m)
        assertEquals(20, uid.namespaceHex.length)
        assertEquals(12, uid.instanceHex.length)

        // TLM: version=0, batt=2950mV (0x0B86), temp=24.5C (0x18, 0x80)
        val tlmBytes = byteArrayOf(
            0x20, 0x00,
            0x0B, 0x86.toByte(),
            0x18, 0x80.toByte(),
            0x00, 0x00, 0x01, 0x00,
            0x00, 0x00, 0x02, 0x00
        )
        val tlm = BleProtocolParser.parseEddystoneTlm(tlmBytes)
        assertNotNull(tlm)
        assertEquals(2950, tlm!!.batteryMv)
        assertTrue(tlm.batteryPercent in 90..96)
        assertEquals(24.5f, tlm.temperatureC!!, 0.05f)
    }

    @Test
    fun matchItemAndAnchor_byProtocolIdentityIgnoresRotatingMac() {
        val ib = BleProtocolParser.parseIBeacon(
            0x004C,
            byteArrayOf(
                0x02, 0x15,
                0xE2.toByte(), 0xC5.toByte(), 0x6D, 0xB5.toByte(),
                0xDF.toByte(), 0xFB.toByte(), 0x48, 0xD2.toByte(),
                0xB0.toByte(), 0x60, 0xD0.toByte(), 0xF5.toByte(),
                0xA7.toByte(), 0x10, 0x96.toByte(), 0xE0.toByte(),
                0x00, 0x01, 0x00, 0x07, (-59).toByte()
            )
        )
        val packet = ParsedBlePacket(
            address = "AA:BB:CC:11:22:33",
            deviceName = null,
            rssiDbm = -62,
            timestampMs = 1000L,
            vendorLabel = "Apple / iBeacon",
            manufacturerId = 0x004C,
            manufacturerHexPrefix = "0215",
            serviceUuids = emptyList(),
            iBeacon = ib
        )
        val matchingItem = TrackedItem(
            name = "钥匙",
            protocol = BeaconProtocolType.IBEACON,
            iBeaconUuid = "E2C56DB5-DFFB-48D2-B060-D0F5A71096E0",
            iBeaconMajor = 1,
            iBeaconMinor = 7,
            macAddress = "FF:EE:DD:CC:BB:AA" // rotated MAC differs
        )
        val otherItem = matchingItem.copy(iBeaconMinor = 8)

        assertTrue(BleProtocolParser.matchesTrackedItem(packet, matchingItem))
        assertFalse(BleProtocolParser.matchesTrackedItem(packet, otherItem))

        val baPacket = ParsedBlePacket(
            address = "11:22:33:44:55:66",
            deviceName = "BA:Desktop",
            rssiDbm = -65,
            timestampMs = 1000L,
            vendorLabel = "通用 BLE",
            manufacturerId = null,
            manufacturerHexPrefix = "",
            serviceUuids = listOf(BleCenterProtocol.BLUEANCHOR_SERVICE_UUID_STRING),
            blueAnchorServiceUuid = BleCenterProtocol.BLUEANCHOR_SERVICE_UUID_STRING,
            blueAnchorTag = "BA:Desktop"
        )
        val anchor = SpaceAnchor(name = "工位", protocol = BeaconProtocolType.BLUEANCHOR_UUID, beaconTag = "BA:Desktop")
        assertTrue(BleProtocolParser.matchesSpaceAnchor(baPacket, anchor))
    }

    @Test
    fun estimateDistance_monotonicallyIncreasesAsRssiDrops() {
        val near = BleProtocolParser.estimateDistanceMeters(-55, -59)
        val mid = BleProtocolParser.estimateDistanceMeters(-72, -59)
        val far = BleProtocolParser.estimateDistanceMeters(-88, -59)
        assertTrue(near < mid && mid < far)
    }
}
