package com.blecenter.app

import com.blecenter.app.data.CaseGuardPhase
import com.blecenter.app.data.CenterSettings
import com.blecenter.app.data.ProbeConfidence
import com.blecenter.app.engine.BleAdvPacketSample
import com.blecenter.app.engine.EarbudCaseDiffLogic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EarbudCaseDiffLogicTest {

    @Test
    fun diffProbe_filtersEarbudsOnHeadAndFindsVanishedCase() {
        val near = listOf(
            // Earbuds on head: strong in both near and far
            BleAdvPacketSample("AA:00:00:00:00:01", "Demo Buds", "厂商", 0x027D, "01020304", null, -52, 1000L),
            BleAdvPacketSample("AA:00:00:00:00:01", "Demo Buds", "厂商", 0x027D, "01020304", null, -54, 2000L),
            // Empty charging case: strong in near, gone in far
            BleAdvPacketSample("BB:00:00:00:00:02", null, "厂商", 0x027D, "AA550011", null, -48, 1000L),
            BleAdvPacketSample("BB:00:00:00:00:02", null, "厂商", 0x027D, "AA550011", null, -50, 2000L)
        )
        val far = listOf(
            BleAdvPacketSample("AA:00:00:00:00:01", "Demo Buds", "厂商", 0x027D, "01020304", null, -53, 12000L)
        )
        val diff = EarbudCaseDiffLogic.computeDiff(near, far)
        assertEquals(1, diff.candidates.size)
        assertEquals("BB:00:00:00:00:02", diff.candidates.first().address)
        assertEquals(ProbeConfidence.HIGH, diff.candidates.first().confidence)
    }

    @Test
    fun closedCase_exemptedAutomaticallyInsideSafeZone() {
        val settings = CenterSettings(
            isArmed = true,
            enableClosedCaseGuard = true,
            closedCaseExemptInSafeZone = true,
            caseBeaconAddress = "CC:11:22:33:44:55"
        )
        val decision = EarbudCaseDiffLogic.evaluateClosedCaseTick(
            settings = settings,
            bluetoothEnabled = true,
            suppressedReason = null,
            activeSafeZoneName = "工位",
            hasBeenSeenNear = true,
            dismissedForSession = false,
            lastCaseSeenMs = 1_000L,
            smoothedCaseRssi = -95,
            caseSignalSource = "BLE信标",
            prevMissingSinceMs = 0L,
            lastAlertMs = 0L,
            nowMs = 60_000L
        )
        assertEquals(CaseGuardPhase.CLOSED_SAFE_ZONE, decision.phase)
        assertTrue(!decision.shouldTriggerAlert)
    }
}
