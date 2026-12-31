package com.blecenter.app

import com.blecenter.app.data.BeaconProtocolType
import com.blecenter.app.data.CenterSettings
import com.blecenter.app.data.ItemAlertLevel
import com.blecenter.app.data.ItemCategory
import com.blecenter.app.data.ItemGuardPhase
import com.blecenter.app.data.SettingsRepository
import com.blecenter.app.data.SpaceAnchor
import com.blecenter.app.data.TrackedItem
import com.blecenter.app.engine.ItemGuardEngine
import com.blecenter.app.engine.ItemRuntimeMemory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ItemGuardAndRollCallTest {

    @Test
    fun genericItem_seenNearThenDepartedTriggersOnlyOutsideSafeZone() {
        val item = TrackedItem(
            id = "k1",
            name = "钥匙",
            category = ItemCategory.KEYS,
            protocol = BeaconProtocolType.IBEACON,
            rssiThresholdDbm = -84,
            missingTimeoutSeconds = 20,
            exemptInSafeZone = true,
            alertLevel = ItemAlertLevel.ADAPTIVE_SMART
        )
        val settings = CenterSettings(isArmed = true, trackedItems = listOf(item))

        // 1. Never seen near -> WAITING_SEEN, never false-alarms
        val d0 = ItemGuardEngine.evaluateItemTick(
            item = item,
            settings = settings,
            memory = ItemRuntimeMemory(),
            bluetoothEnabled = true,
            globalSuppressedReason = null,
            activeSafeZoneName = null,
            nowMs = 1_000L
        )
        assertEquals(ItemGuardPhase.WAITING_SEEN, d0.phase)
        assertFalse(d0.shouldTriggerAlert)

        // 2. Seen near -> PROTECTED_NEAR
        val memNear = ItemRuntimeMemory(lastSeenMs = 2_000L, smoothedRssi = -65)
        val d1 = ItemGuardEngine.evaluateItemTick(item, settings, memNear, true, null, null, 3_000L)
        assertEquals(ItemGuardPhase.PROTECTED_NEAR, d1.phase)
        assertTrue(d1.updatedMemory.hasBeenSeenNear)

        // 3. Disappears inside Safe Zone ("工位") -> SAFE_ZONE_EXEMPT, no alarm
        val dSafe = ItemGuardEngine.evaluateItemTick(item, settings, d1.updatedMemory, true, null, "工位", 40_000L)
        assertEquals(ItemGuardPhase.SAFE_ZONE_EXEMPT, dSafe.phase)
        assertFalse(dSafe.shouldTriggerAlert)

        // 4. Disappears outside Safe Zone past timeout -> ALERTING
        val dVerify = ItemGuardEngine.evaluateItemTick(item, settings, d1.updatedMemory, true, null, null, 18_000L)
        assertEquals(ItemGuardPhase.VERIFYING_MISSING, dVerify.phase)
        val dAlert = ItemGuardEngine.evaluateItemTick(item, settings, dVerify.updatedMemory, true, null, null, 30_000L)
        assertEquals(ItemGuardPhase.ALERTING, dAlert.phase)
        assertTrue(dAlert.shouldTriggerAlert)
    }

    @Test
    fun departureRollCall_reportsOnlyMissingRequiredItemsAndOptionalCase() {
        val keys = TrackedItem(id = "k1", name = "钥匙", requiredOnDeparture = true, rssiThresholdDbm = -84)
        val badge = TrackedItem(id = "k2", name = "工牌", requiredOnDeparture = true, rssiThresholdDbm = -84)
        val umbrella = TrackedItem(id = "k3", name = "雨伞", requiredOnDeparture = false, rssiThresholdDbm = -84)

        val now = 100_000L
        val memories = mapOf(
            "k1" to ItemRuntimeMemory(lastSeenMs = now - 2_000L, smoothedRssi = -68), // present
            "k2" to ItemRuntimeMemory(lastSeenMs = now - 45_000L, smoothedRssi = -70) // stale -> missing!
        )

        val res = ItemGuardEngine.evaluateDepartureRollCall(
            departedSpaceName = "工位",
            requiredItems = listOf(keys, badge, umbrella),
            itemMemories = memories,
            includeClosedCase = true,
            closedCaseSeenRecently = false,
            nowMs = now
        )
        assertEquals(listOf("钥匙", "工牌", "耳机盒"), res.checkedItemNames)
        assertEquals(listOf("工牌", "耳机盒"), res.missingItemNames)
    }

    @Test
    fun settingsJsonRoundtrip_preservesSpaceAnchorsAndTrackedItems() {
        val original = CenterSettings(
            isArmed = true,
            phoneExemptInSafeZone = true,
            spaceAnchors = listOf(
                SpaceAnchor(
                    id = "sp1",
                    name = "办公室",
                    protocol = BeaconProtocolType.IBEACON,
                    iBeaconUuid = "E2C56DB5-DFFB-48D2-B060-D0F5A71096E0",
                    iBeaconMajor = 100,
                    iBeaconMinor = 2,
                    controlWifi = true,
                    isSafeZone = true,
                    triggerDepartureRollCall = true
                )
            ),
            trackedItems = listOf(
                TrackedItem(
                    id = "it1",
                    name = "相机包",
                    category = ItemCategory.CAMERA,
                    protocol = BeaconProtocolType.IBEACON,
                    iBeaconUuid = "E2C56DB5-DFFB-48D2-B060-D0F5A71096E0",
                    iBeaconMajor = 200,
                    iBeaconMinor = 9,
                    alertLevel = ItemAlertLevel.FULL_SPEAKER_ALARM
                )
            )
        )
        val encoded = SettingsRepository.encodeSettingsJson(original)
        val decoded = SettingsRepository.decodeSettingsJson(encoded)
        assertEquals(original.phoneExemptInSafeZone, decoded.phoneExemptInSafeZone)
        assertEquals(1, decoded.spaceAnchors.size)
        assertEquals("办公室", decoded.spaceAnchors.first().name)
        assertEquals(100, decoded.spaceAnchors.first().iBeaconMajor)
        assertEquals(1, decoded.trackedItems.size)
        assertEquals(ItemAlertLevel.FULL_SPEAKER_ALARM, decoded.trackedItems.first().alertLevel)
    }
}
