package com.blecenter.app

import com.blecenter.app.data.RssiSmoothingMode
import com.blecenter.app.engine.ConnectionStateResolver
import com.blecenter.app.engine.RssiAlarmStateTracker
import com.blecenter.app.engine.RssiEscalationPolicy
import com.blecenter.app.engine.RssiEvaluationOutcome
import com.blecenter.app.engine.RssiReading
import com.blecenter.app.engine.RssiSmoother
import com.blecenter.app.engine.RssiTargetMatcher
import com.blecenter.app.engine.RssiWeakTrackerState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RssiLogicTest {

    @Test
    fun targetMatcher_preventsCrossCategoryEarbudContamination() {
        val targets = mapOf("AA:BB:CC:00:00:01" to "Demo Watch Alpha")
        assertNull(
            RssiTargetMatcher.matchTarget(
                advAddress = "11:22:33:44:55:66",
                advName = "Demo FreeBuds Alpha",
                targets = targets
            )
        )
        assertEquals(
            "AA:BB:CC:00:00:01",
            RssiTargetMatcher.matchTarget(
                advAddress = "AA:BB:CC:00:00:01",
                advName = null,
                targets = targets
            )
        )
    }

    @Test
    fun smoother_resetsAfterLongGap() {
        val smoother = RssiSmoother()
        val s1 = smoother.push(-92, RssiSmoothingMode.BALANCED, nowMs = 1_000L)
        assertEquals(-92, s1)
        val s2 = smoother.push(-55, RssiSmoothingMode.BALANCED, nowMs = 45_000L)
        assertEquals(-55, s2)
    }

    @Test
    fun stateTracker_requiresHoldAndHysteresisRecovery() {
        var state = RssiWeakTrackerState()
        val (s1, o1) = RssiAlarmStateTracker.evaluate(state, -86, -82, 5, 6, 2, 10_000L)
        assertTrue(o1 is RssiEvaluationOutcome.Holding)
        state = s1

        val (s2, o2) = RssiAlarmStateTracker.evaluate(state, -87, -82, 5, 6, 2, 17_000L)
        assertEquals(RssiEvaluationOutcome.Triggered, o2)
        state = s2

        // -80 is inside hysteresis band [-82, -77) -> stays warned
        val (s3, o3) = RssiAlarmStateTracker.evaluate(state, -80, -82, 5, 6, 2, 19_000L)
        assertEquals(RssiEvaluationOutcome.InHysteresisBand, o3)
        state = s3

        // -76 >= -77 -> recovered
        val (_, o4) = RssiAlarmStateTracker.evaluate(state, -76, -82, 5, 6, 2, 21_000L)
        assertTrue(o4 is RssiEvaluationOutcome.Recovered && o4.hadWarningOrDip)
    }

    @Test
    fun escalationPolicy_blocksStaleReadings() {
        val stale = RssiReading("AA:BB:CC:00:00:01", -88, -88, "GATT", timestampMs = 10_000L)
        assertFalse(RssiEscalationPolicy.shouldEscalateAtCountdownEnd(stale, 10_000L, 20_000L, -82, 2))

        val fresh = RssiReading("AA:BB:CC:00:00:01", -88, -88, "GATT", timestampMs = 18_500L)
        assertTrue(RssiEscalationPolicy.shouldEscalateAtCountdownEnd(fresh, 10_000L, 20_000L, -82, 2))
    }

    @Test
    fun connectionStateResolver_honorsBoundedAclGrace() {
        assertTrue(ConnectionStateResolver.isConnected(false, false, false, 10_000L, 14_000L))
        assertFalse(ConnectionStateResolver.isConnected(false, false, false, 10_000L, 20_000L))
    }
}
