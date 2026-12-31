package com.blecenter.app

import com.blecenter.app.shizuku.BluetoothDumpParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class BluetoothDumpParserTest {

    @Test
    fun parsesClassicAclWithoutFalseBleFromHandleToken() {
        val nowMs = System.currentTimeMillis()
        val freshTs = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(Date(nowMs - 2_000L))
        val staleTs = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(Date(nowMs - 120_000L))

        val dump = """
            Device: AA:BB:CC:DD:EE:01 Smart Watch Demo [ACL BR/EDR:Y LE:N]
              HID_CONN_STATE_CONNECTED handle:0
              Power mode change ==> IMMEDIATE:SNIFF
            --- BQR TAIL ---
            $staleTs BQR Approach LSTO RemoteDevAddr: xx:xx:xx:xx:EE:01 RSSI: -91
            $freshTs BQR Approach LSTO RemoteDevAddr: xx:xx:xx:xx:EE:01 RSSI: -86
        """.trimIndent()

        val analysis = BluetoothDumpParser.analyze(
            dumpText = dump,
            targets = mapOf("AA:BB:CC:DD:EE:01" to "Smart Watch Demo"),
            nowMs = nowMs
        )
        val res = analysis.perTarget["AA:BB:CC:DD:EE:01"]!!
        assertTrue(res.classicConnectedHint)
        assertFalse(res.gattConnectedHint)
        assertEquals("SNIFF省电态", res.linkPowerMode)
        assertTrue(res.approachLstoDetected)
        assertEquals(-86, res.rssiDbm)

        // With minBqrEventMs set AFTER the fresh event (e.g. device just reconnected), LSTO must be ignored
        val filtered = BluetoothDumpParser.analyze(
            dumpText = dump,
            targets = mapOf("AA:BB:CC:DD:EE:01" to "Smart Watch Demo"),
            nowMs = nowMs,
            minBqrEventMs = mapOf("AA:BB:CC:DD:EE:01" to nowMs - 500L)
        )
        assertFalse(filtered.perTarget["AA:BB:CC:DD:EE:01"]!!.approachLstoDetected)
    }
}
