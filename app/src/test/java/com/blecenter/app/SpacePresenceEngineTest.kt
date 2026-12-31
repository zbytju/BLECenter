package com.blecenter.app

import com.blecenter.app.data.CenterSettings
import com.blecenter.app.data.SpaceAnchor
import com.blecenter.app.data.SpacePresenceState
import com.blecenter.app.engine.ManualWifiOverrideOutcome
import com.blecenter.app.engine.SpaceWifiCommand
import com.blecenter.app.engine.SpaceWifiDecisionEngine
import com.blecenter.app.engine.WifiEnvironmentSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpacePresenceEngineTest {

    private fun baseSettings(): CenterSettings = CenterSettings(
        isArmed = true,
        enableSpaceWifiControl = true,
        enterDebounceSeconds = 0,
        exitGraceSeconds = 10,
        confirmRescanBeforeWifiOff = false,
        manualWifiOverrideCooldownMinutes = 10,
        pauseWifiInCall = true,
        spaceAnchors = listOf(SpaceAnchor(id = "a1", name = "工位", controlWifi = true, isSafeZone = true))
    )

    private fun snap(
        nowMs: Long,
        detected: Boolean,
        wifiOn: Boolean,
        inCall: Boolean = false,
        shizukuHealthy: Boolean = true
    ) = WifiEnvironmentSnapshot(
        nowMs = nowMs,
        anyWifiAnchorDetected = detected,
        detectedAnchorName = if (detected) "工位" else null,
        bestRssi = if (detected) -65 else null,
        wifiEnabled = wifiOn,
        wifiHasInternet = wifiOn,
        currentWifiSsid = if (wifiOn) "OfficeWiFi" else null,
        bluetoothEnabled = true,
        airplaneModeOn = false,
        hotspotActive = false,
        inPhoneCall = inCall,
        shizukuHealthy = shizukuHealthy
    )

    @Test
    fun directionalManualCooldown_doesNotBlockReturnWifiOnAfterLeavingManualOff() {
        val engine = SpaceWifiDecisionEngine()
        val s = baseSettings()

        // Enter -> PRESENT -> turns Wi-Fi on
        val r1 = engine.evaluate(s, snap(1_000L, detected = true, wifiOn = false))
        assertEquals(SpacePresenceState.PRESENT, r1.presenceState)
        assertTrue(r1.commands.any { it is SpaceWifiCommand.TurnWifiOn })

        // Leave and wait grace -> ABSENT -> turns Wi-Fi off
        engine.evaluate(s, snap(2_000L, detected = false, wifiOn = true))
        val rLeave = engine.evaluate(s, snap(13_000L, detected = false, wifiOn = true))
        assertEquals(SpacePresenceState.ABSENT, rLeave.presenceState)

        // User manually toggles Wi-Fi OFF while ABSENT -> aligned with ABSENT, must NOT block next return ON!
        val outcome = engine.recordManualWifiChange(14_000L, wifiEnabled = false, cooldownMinutes = 10)
        assertEquals(ManualWifiOverrideOutcome.IGNORED, outcome)

        // Return to space -> must immediately TurnWifiOn!
        val rReturn = engine.evaluate(s, snap(20_000L, detected = true, wifiOn = false))
        assertEquals(SpacePresenceState.PRESENT, rReturn.presenceState)
        assertTrue(rReturn.commands.any { it is SpaceWifiCommand.TurnWifiOn })
    }

    @Test
    fun deferredWifiOff_executesAfterPhoneCallEnds() {
        val engine = SpaceWifiDecisionEngine()
        val s = baseSettings()

        engine.evaluate(s, snap(1_000L, detected = true, wifiOn = true))
        engine.evaluate(s, snap(2_000L, detected = false, wifiOn = true, inCall = true))
        val duringCall = engine.evaluate(s, snap(15_000L, detected = false, wifiOn = true, inCall = true))
        assertEquals(SpacePresenceState.ABSENT, duringCall.presenceState)
        assertTrue(duringCall.commands.none { it is SpaceWifiCommand.TurnWifiOff })

        // Phone call ends while still absent -> immediately turns Wi-Fi off!
        val afterCall = engine.evaluate(s, snap(20_000L, detected = false, wifiOn = true, inCall = false))
        assertTrue(afterCall.commands.any { it is SpaceWifiCommand.TurnWifiOff })
    }

    @Test
    fun deferredWifiOn_recoversImmediatelyWhenShizukuReconnects() {
        val engine = SpaceWifiDecisionEngine()
        val s = baseSettings()

        // Enter space while Shizuku is disconnected -> TurnWifiOn is emitted, fails, and gets queued
        val enterRes = engine.evaluate(s, snap(1_000L, detected = true, wifiOn = false, shizukuHealthy = false))
        assertEquals(SpacePresenceState.PRESENT, enterRes.presenceState)
        assertTrue(enterRes.commands.any { it is SpaceWifiCommand.TurnWifiOn })
        engine.recordWifiSwitchFailedDueToShizuku(targetWifiEnabled = true)

        // While Shizuku stays unhealthy, do not spam TurnWifiOn
        val stillDown = engine.evaluate(s, snap(5_000L, detected = true, wifiOn = false, shizukuHealthy = false))
        assertTrue(stillDown.commands.none { it is SpaceWifiCommand.TurnWifiOn })

        // As soon as Shizuku recovers while still present & Wi-Fi off -> immediately emits TurnWifiOn!
        val recovered = engine.evaluate(s, snap(9_000L, detected = true, wifiOn = false, shizukuHealthy = true))
        assertTrue(recovered.commands.any { it is SpaceWifiCommand.TurnWifiOn })
    }
}
