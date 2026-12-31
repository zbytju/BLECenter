package com.blecenter.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

private val Context.centerSettingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "blecenter_settings"
)

/**
 * Single JSON-serialized DataStore repository for all BLECenter configuration.
 * Provides clean business-only JSON export/import (strictly isolated from edit drafts).
 */
class SettingsRepository(private val context: Context) {

    private val KEY_SETTINGS_JSON = stringPreferencesKey("settings_json_v1")

    val settingsFlow: Flow<CenterSettings> = context.centerSettingsDataStore.data.map { prefs ->
        val raw = prefs[KEY_SETTINGS_JSON]
        if (raw.isNullOrBlank()) CenterSettings() else decodeSettingsJson(raw)
    }

    suspend fun getCurrent(): CenterSettings = settingsFlow.first()

    suspend fun update(transform: (CenterSettings) -> CenterSettings) {
        context.centerSettingsDataStore.edit { prefs ->
            val current = prefs[KEY_SETTINGS_JSON]?.takeIf { it.isNotBlank() }?.let { decodeSettingsJson(it) }
                ?: CenterSettings()
            val updated = transform(current)
            prefs[KEY_SETTINGS_JSON] = encodeSettingsJson(updated)
        }
    }

    suspend fun exportBusinessBackupJson(): String {
        val current = getCurrent()
        val wrapper = JSONObject().apply {
            put("format", "BLECenterBackup")
            put("schemaVersion", 1)
            put("exportedAtMs", System.currentTimeMillis())
            put("settings", JSONObject(encodeSettingsJson(current)))
        }
        return wrapper.toString(2)
    }

    suspend fun importBusinessBackupJson(rawJson: String): Result<CenterSettings> {
        return runCatching {
            val root = JSONObject(rawJson.trim())
            val settingsObj = if (root.has("settings") && root.optJSONObject("settings") != null) {
                root.getJSONObject("settings")
            } else {
                root
            }
            val parsed = decodeSettingsJson(settingsObj.toString())
            update { parsed }
            parsed
        }
    }

    companion object {
        fun encodeSettingsJson(s: CenterSettings): String {
            val obj = JSONObject()
            obj.put("isArmed", s.isArmed)
            obj.put("snoozeUntilMs", s.snoozeUntilMs)

            // Phone guard
            obj.put("watchedAddresses", JSONArray(s.watchedAddresses.toList()))
            obj.put("watchedNames", JSONObject(s.watchedNames))
            obj.put("monitorAllDevices", s.monitorAllDevices)
            obj.put("gracePeriodSeconds", s.gracePeriodSeconds)
            obj.put("showCountdownNotification", s.showCountdownNotification)
            obj.put("unlockedBehavior", s.unlockedBehavior.name)
            obj.put("onlyTriggerWhenLocked", s.onlyTriggerWhenLocked)
            obj.put("ignoreManualBluetoothOff", s.ignoreManualBluetoothOff)
            obj.put("ignoreAirplaneMode", s.ignoreAirplaneMode)
            obj.put("pauseWhileCharging", s.pauseWhileCharging)
            obj.put("pauseDuringPhoneCall", s.pauseDuringPhoneCall)
            obj.put("enableTrustedWifi", s.enableTrustedWifi)
            obj.put("trustedWifiSsids", JSONArray(s.trustedWifiSsids.toList()))
            obj.put("respectSystemSleepDnd", s.respectSystemSleepDnd)
            obj.put("enableQuietHours", s.enableQuietHours)
            obj.put("quietStartMinutes", s.quietStartMinutes)
            obj.put("quietEndMinutes", s.quietEndMinutes)
            obj.put("alarmCooldownSeconds", s.alarmCooldownSeconds)
            obj.put("phoneExemptInSafeZone", s.phoneExemptInSafeZone)

            // Phone 4-channel RSSI
            obj.put("enableRssiMonitor", s.enableRssiMonitor)
            obj.put("rssiThresholdDbm", s.rssiThresholdDbm)
            obj.put("rssiHoldSeconds", s.rssiHoldSeconds)
            obj.put("rssiHysteresisDbm", s.rssiHysteresisDbm)
            obj.put("rssiSampleIntervalSeconds", s.rssiSampleIntervalSeconds)
            obj.put("rssiSmoothingMode", s.rssiSmoothingMode.name)
            obj.put("rssiAlarmAction", s.rssiAlarmAction.name)
            obj.put("rssiEscalateAfterSeconds", s.rssiEscalateAfterSeconds)
            obj.put("rssiAutoStopOnRecovery", s.rssiAutoStopOnRecovery)
            obj.put("enableRssiGattChannel", s.enableRssiGattChannel)
            obj.put("rssiEnableScanFallback", s.rssiEnableScanFallback)
            obj.put("enableRssiShizukuChannel", s.enableRssiShizukuChannel)
            obj.put("enableShizukuLstoEarlyAlarm", s.enableShizukuLstoEarlyAlarm)
            obj.put("enableClassicFastProbe", s.enableClassicFastProbe)
            obj.put("classicProbeIntervalSeconds", s.classicProbeIntervalSeconds)
            obj.put("rssiBeaconAddresses", JSONArray(s.rssiBeaconAddresses.toList()))
            obj.put("rssiBeaconNames", JSONObject(s.rssiBeaconNames))
            obj.put("enableBeaconLostAlarm", s.enableBeaconLostAlarm)
            obj.put("beaconLostTimeoutSeconds", s.beaconLostTimeoutSeconds)
            obj.put("rssiRespectSuppressionRules", s.rssiRespectSuppressionRules)

            // Alarm engine
            obj.put("audioSourceType", s.audioSourceType.name)
            obj.put("sirenTone", s.sirenTone.name)
            obj.put("systemRingtoneUri", s.systemRingtoneUri)
            obj.put("systemRingtoneTitle", s.systemRingtoneTitle)
            obj.put("customAudioUri", s.customAudioUri)
            obj.put("customAudioTitle", s.customAudioTitle)
            obj.put("ttsText", s.ttsText)
            obj.put("ttsRate", s.ttsRate.toDouble())
            obj.put("ttsAlternateWithSiren", s.ttsAlternateWithSiren)
            obj.put("targetVolumePercent", s.targetVolumePercent)
            obj.put("overrideDndAndSilent", s.overrideDndAndSilent)
            obj.put("restoreVolumeAfterStop", s.restoreVolumeAfterStop)
            obj.put("forceSpeakerphone", s.forceSpeakerphone)
            obj.put("volumeRampSeconds", s.volumeRampSeconds)
            obj.put("maxAlarmDurationSeconds", s.maxAlarmDurationSeconds)
            obj.put("showLockScreenPopup", s.showLockScreenPopup)
            obj.put("dismissMode", s.dismissMode.name)
            obj.put("enableVibration", s.enableVibration)
            obj.put("vibrationPattern", s.vibrationPattern.name)
            obj.put("enableFlashlightStrobe", s.enableFlashlightStrobe)
            obj.put("autoStopOnReconnect", s.autoStopOnReconnect)
            obj.put("reconnectFeedbackBeep", s.reconnectFeedbackBeep)

            // Case guard
            obj.put("enableCaseGuard", s.enableCaseGuard)
            obj.put("caseTriggerEarbudAddresses", JSONArray(s.caseTriggerEarbudAddresses.toList()))
            obj.put("caseTriggerEarbudNames", JSONObject(s.caseTriggerEarbudNames))
            obj.put("caseDetectionTrack", s.caseDetectionTrack.name)
            obj.put("caseBeaconAddress", s.caseBeaconAddress)
            obj.put("caseBeaconName", s.caseBeaconName)
            obj.put("caseNativeAddress", s.caseNativeAddress)
            obj.put("caseNativeMfgId", s.caseNativeMfgId)
            obj.put("caseNativeMfgPrefixHex", s.caseNativeMfgPrefixHex)
            obj.put("caseNativeServiceUuid", s.caseNativeServiceUuid)
            obj.put("caseNativeLabel", s.caseNativeLabel)
            obj.put("caseConnectGraceSeconds", s.caseConnectGraceSeconds)
            obj.put("caseMissingTimeoutSeconds", s.caseMissingTimeoutSeconds)
            obj.put("caseRssiThresholdDbm", s.caseRssiThresholdDbm)
            obj.put("caseAlertMode", s.caseAlertMode.name)
            obj.put("caseAlertTtsText", s.caseAlertTtsText)
            obj.put("caseAlertRepeatCount", s.caseAlertRepeatCount)
            obj.put("caseAlertCooldownSeconds", s.caseAlertCooldownSeconds)
            obj.put("caseSkipOnTrustedWifi", s.caseSkipOnTrustedWifi)
            obj.put("caseExemptInSafeZone", s.caseExemptInSafeZone)
            obj.put("caseMotionAntiFalseAlarm", s.caseMotionAntiFalseAlarm)
            obj.put("enableClosedCaseGuard", s.enableClosedCaseGuard)
            obj.put("closedCaseMissingTimeoutSeconds", s.closedCaseMissingTimeoutSeconds)
            obj.put("closedCaseRssiThresholdDbm", s.closedCaseRssiThresholdDbm)
            obj.put("closedCaseAlertMode", s.closedCaseAlertMode.name)
            obj.put("closedCaseSkipOnTrustedWifi", s.closedCaseSkipOnTrustedWifi)
            obj.put("closedCaseExemptInSafeZone", s.closedCaseExemptInSafeZone)
            obj.put("closedCaseIncludeInRollCall", s.closedCaseIncludeInRollCall)
            obj.put("closedCaseAlertCooldownSeconds", s.closedCaseAlertCooldownSeconds)

            // Space & Wi-Fi
            obj.put("enableSpaceWifiControl", s.enableSpaceWifiControl)
            obj.put("wifiPreset", s.wifiPreset.name)
            obj.put("enterDebounceSeconds", s.enterDebounceSeconds)
            obj.put("exitGraceSeconds", s.exitGraceSeconds)
            obj.put("confirmRescanBeforeWifiOff", s.confirmRescanBeforeWifiOff)
            obj.put("rssiHysteresisEnabled", s.rssiHysteresisEnabled)
            obj.put("defaultSpaceEnterRssi", s.defaultSpaceEnterRssi)
            obj.put("defaultSpaceExitRssi", s.defaultSpaceExitRssi)
            obj.put("spaceBeaconTimeoutSeconds", s.spaceBeaconTimeoutSeconds)
            obj.put("spaceActiveProbeIntervalSeconds", s.spaceActiveProbeIntervalSeconds)
            obj.put("pauseWifiWhenBluetoothOff", s.pauseWifiWhenBluetoothOff)
            obj.put("pauseWifiInAirplaneMode", s.pauseWifiInAirplaneMode)
            obj.put("pauseWifiWhenHotspotActive", s.pauseWifiWhenHotspotActive)
            obj.put("pauseWifiInCall", s.pauseWifiInCall)
            obj.put("pauseWifiOnTrustedWifi", s.pauseWifiOnTrustedWifi)
            obj.put("manualWifiOverrideCooldownMinutes", s.manualWifiOverrideCooldownMinutes)
            obj.put("enableWifiSelfHeal", s.enableWifiSelfHeal)
            obj.put("selfHealNoInternetSeconds", s.selfHealNoInternetSeconds)
            obj.put("selfHealCooldownMinutes", s.selfHealCooldownMinutes)
            obj.put("notifyOnShizukuDrop", s.notifyOnShizukuDrop)
            obj.put("notifyOnWifiSwitch", s.notifyOnWifiSwitch)
            obj.put("spaceAnchors", encodeSpaceAnchors(s.spaceAnchors))

            // Items & Roll-Call
            obj.put("trackedItems", encodeTrackedItems(s.trackedItems))
            obj.put("enableDepartureRollCall", s.enableDepartureRollCall)
            obj.put("rollCallVerifySeconds", s.rollCallVerifySeconds)
            obj.put("rollCallCooldownSeconds", s.rollCallCooldownSeconds)

            // Keep-alive
            obj.put("autoStartOnBoot", s.autoStartOnBoot)
            obj.put("pollIntervalSeconds", s.pollIntervalSeconds)
            obj.put("requireAllChannelsDisconnected", s.requireAllChannelsDisconnected)
            obj.put("enableWatchdogAlarm", s.enableWatchdogAlarm)
            obj.put("watchdogIntervalMinutes", s.watchdogIntervalMinutes)
            obj.put("enableSilentAudioKeepAlive", s.enableSilentAudioKeepAlive)
            obj.put("enableNotificationListenerWatchdog", s.enableNotificationListenerWatchdog)
            obj.put("enableAccessibilityWatchdog", s.enableAccessibilityWatchdog)
            obj.put("showDetailedNotification", s.showDetailedNotification)

            return obj.toString()
        }

        fun decodeSettingsJson(raw: String): CenterSettings {
            val d = CenterSettings()
            val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return d
            return CenterSettings(
                isArmed = obj.optBoolean("isArmed", d.isArmed),
                snoozeUntilMs = obj.optLong("snoozeUntilMs", d.snoozeUntilMs),
                watchedAddresses = readStringSet(obj.optJSONArray("watchedAddresses")),
                watchedNames = readStringMap(obj.optJSONObject("watchedNames")),
                monitorAllDevices = obj.optBoolean("monitorAllDevices", d.monitorAllDevices),
                gracePeriodSeconds = obj.optInt("gracePeriodSeconds", d.gracePeriodSeconds),
                showCountdownNotification = obj.optBoolean("showCountdownNotification", d.showCountdownNotification),
                unlockedBehavior = readEnum(obj.optString("unlockedBehavior"), d.unlockedBehavior),
                onlyTriggerWhenLocked = obj.optBoolean("onlyTriggerWhenLocked", d.onlyTriggerWhenLocked),
                ignoreManualBluetoothOff = obj.optBoolean("ignoreManualBluetoothOff", d.ignoreManualBluetoothOff),
                ignoreAirplaneMode = obj.optBoolean("ignoreAirplaneMode", d.ignoreAirplaneMode),
                pauseWhileCharging = obj.optBoolean("pauseWhileCharging", d.pauseWhileCharging),
                pauseDuringPhoneCall = obj.optBoolean("pauseDuringPhoneCall", d.pauseDuringPhoneCall),
                enableTrustedWifi = obj.optBoolean("enableTrustedWifi", d.enableTrustedWifi),
                trustedWifiSsids = readStringSet(obj.optJSONArray("trustedWifiSsids")),
                respectSystemSleepDnd = obj.optBoolean("respectSystemSleepDnd", d.respectSystemSleepDnd),
                enableQuietHours = obj.optBoolean("enableQuietHours", d.enableQuietHours),
                quietStartMinutes = obj.optInt("quietStartMinutes", d.quietStartMinutes),
                quietEndMinutes = obj.optInt("quietEndMinutes", d.quietEndMinutes),
                alarmCooldownSeconds = obj.optInt("alarmCooldownSeconds", d.alarmCooldownSeconds),
                phoneExemptInSafeZone = obj.optBoolean("phoneExemptInSafeZone", d.phoneExemptInSafeZone),
                enableRssiMonitor = obj.optBoolean("enableRssiMonitor", d.enableRssiMonitor),
                rssiThresholdDbm = obj.optInt("rssiThresholdDbm", d.rssiThresholdDbm),
                rssiHoldSeconds = obj.optInt("rssiHoldSeconds", d.rssiHoldSeconds),
                rssiHysteresisDbm = obj.optInt("rssiHysteresisDbm", d.rssiHysteresisDbm),
                rssiSampleIntervalSeconds = obj.optInt("rssiSampleIntervalSeconds", d.rssiSampleIntervalSeconds),
                rssiSmoothingMode = readEnum(obj.optString("rssiSmoothingMode"), d.rssiSmoothingMode),
                rssiAlarmAction = readEnum(obj.optString("rssiAlarmAction"), d.rssiAlarmAction),
                rssiEscalateAfterSeconds = obj.optInt("rssiEscalateAfterSeconds", d.rssiEscalateAfterSeconds),
                rssiAutoStopOnRecovery = obj.optBoolean("rssiAutoStopOnRecovery", d.rssiAutoStopOnRecovery),
                enableRssiGattChannel = obj.optBoolean("enableRssiGattChannel", d.enableRssiGattChannel),
                rssiEnableScanFallback = obj.optBoolean("rssiEnableScanFallback", d.rssiEnableScanFallback),
                enableRssiShizukuChannel = obj.optBoolean("enableRssiShizukuChannel", d.enableRssiShizukuChannel),
                enableShizukuLstoEarlyAlarm = obj.optBoolean("enableShizukuLstoEarlyAlarm", d.enableShizukuLstoEarlyAlarm),
                enableClassicFastProbe = obj.optBoolean("enableClassicFastProbe", d.enableClassicFastProbe),
                classicProbeIntervalSeconds = obj.optInt("classicProbeIntervalSeconds", d.classicProbeIntervalSeconds),
                rssiBeaconAddresses = readStringSet(obj.optJSONArray("rssiBeaconAddresses")),
                rssiBeaconNames = readStringMap(obj.optJSONObject("rssiBeaconNames")),
                enableBeaconLostAlarm = obj.optBoolean("enableBeaconLostAlarm", d.enableBeaconLostAlarm),
                beaconLostTimeoutSeconds = obj.optInt("beaconLostTimeoutSeconds", d.beaconLostTimeoutSeconds),
                rssiRespectSuppressionRules = obj.optBoolean("rssiRespectSuppressionRules", d.rssiRespectSuppressionRules),
                audioSourceType = readEnum(obj.optString("audioSourceType"), d.audioSourceType),
                sirenTone = readEnum(obj.optString("sirenTone"), d.sirenTone),
                systemRingtoneUri = obj.optString("systemRingtoneUri", d.systemRingtoneUri),
                systemRingtoneTitle = obj.optString("systemRingtoneTitle", d.systemRingtoneTitle),
                customAudioUri = obj.optString("customAudioUri", d.customAudioUri),
                customAudioTitle = obj.optString("customAudioTitle", d.customAudioTitle),
                ttsText = obj.optString("ttsText", d.ttsText),
                ttsRate = obj.optDouble("ttsRate", d.ttsRate.toDouble()).toFloat(),
                ttsAlternateWithSiren = obj.optBoolean("ttsAlternateWithSiren", d.ttsAlternateWithSiren),
                targetVolumePercent = obj.optInt("targetVolumePercent", d.targetVolumePercent),
                overrideDndAndSilent = obj.optBoolean("overrideDndAndSilent", d.overrideDndAndSilent),
                restoreVolumeAfterStop = obj.optBoolean("restoreVolumeAfterStop", d.restoreVolumeAfterStop),
                forceSpeakerphone = obj.optBoolean("forceSpeakerphone", d.forceSpeakerphone),
                volumeRampSeconds = obj.optInt("volumeRampSeconds", d.volumeRampSeconds),
                maxAlarmDurationSeconds = obj.optInt("maxAlarmDurationSeconds", d.maxAlarmDurationSeconds),
                showLockScreenPopup = obj.optBoolean("showLockScreenPopup", d.showLockScreenPopup),
                dismissMode = readEnum(obj.optString("dismissMode"), d.dismissMode),
                enableVibration = obj.optBoolean("enableVibration", d.enableVibration),
                vibrationPattern = readEnum(obj.optString("vibrationPattern"), d.vibrationPattern),
                enableFlashlightStrobe = obj.optBoolean("enableFlashlightStrobe", d.enableFlashlightStrobe),
                autoStopOnReconnect = obj.optBoolean("autoStopOnReconnect", d.autoStopOnReconnect),
                reconnectFeedbackBeep = obj.optBoolean("reconnectFeedbackBeep", d.reconnectFeedbackBeep),
                enableCaseGuard = obj.optBoolean("enableCaseGuard", d.enableCaseGuard),
                caseTriggerEarbudAddresses = readStringSet(obj.optJSONArray("caseTriggerEarbudAddresses")),
                caseTriggerEarbudNames = readStringMap(obj.optJSONObject("caseTriggerEarbudNames")),
                caseDetectionTrack = readEnum(obj.optString("caseDetectionTrack"), d.caseDetectionTrack),
                caseBeaconAddress = obj.optString("caseBeaconAddress", d.caseBeaconAddress),
                caseBeaconName = obj.optString("caseBeaconName", d.caseBeaconName),
                caseNativeAddress = obj.optString("caseNativeAddress", d.caseNativeAddress),
                caseNativeMfgId = obj.optInt("caseNativeMfgId", d.caseNativeMfgId),
                caseNativeMfgPrefixHex = obj.optString("caseNativeMfgPrefixHex", d.caseNativeMfgPrefixHex),
                caseNativeServiceUuid = obj.optString("caseNativeServiceUuid", d.caseNativeServiceUuid),
                caseNativeLabel = obj.optString("caseNativeLabel", d.caseNativeLabel),
                caseConnectGraceSeconds = obj.optInt("caseConnectGraceSeconds", d.caseConnectGraceSeconds),
                caseMissingTimeoutSeconds = obj.optInt("caseMissingTimeoutSeconds", d.caseMissingTimeoutSeconds),
                caseRssiThresholdDbm = obj.optInt("caseRssiThresholdDbm", d.caseRssiThresholdDbm),
                caseAlertMode = readEnum(obj.optString("caseAlertMode"), d.caseAlertMode),
                caseAlertTtsText = obj.optString("caseAlertTtsText", d.caseAlertTtsText),
                caseAlertRepeatCount = obj.optInt("caseAlertRepeatCount", d.caseAlertRepeatCount),
                caseAlertCooldownSeconds = obj.optInt("caseAlertCooldownSeconds", d.caseAlertCooldownSeconds),
                caseSkipOnTrustedWifi = obj.optBoolean("caseSkipOnTrustedWifi", d.caseSkipOnTrustedWifi),
                caseExemptInSafeZone = obj.optBoolean("caseExemptInSafeZone", d.caseExemptInSafeZone),
                caseMotionAntiFalseAlarm = obj.optBoolean("caseMotionAntiFalseAlarm", d.caseMotionAntiFalseAlarm),
                enableClosedCaseGuard = obj.optBoolean("enableClosedCaseGuard", d.enableClosedCaseGuard),
                closedCaseMissingTimeoutSeconds = obj.optInt("closedCaseMissingTimeoutSeconds", d.closedCaseMissingTimeoutSeconds),
                closedCaseRssiThresholdDbm = obj.optInt("closedCaseRssiThresholdDbm", d.closedCaseRssiThresholdDbm),
                closedCaseAlertMode = readEnum(obj.optString("closedCaseAlertMode"), d.closedCaseAlertMode),
                closedCaseSkipOnTrustedWifi = obj.optBoolean("closedCaseSkipOnTrustedWifi", d.closedCaseSkipOnTrustedWifi),
                closedCaseExemptInSafeZone = obj.optBoolean("closedCaseExemptInSafeZone", d.closedCaseExemptInSafeZone),
                closedCaseIncludeInRollCall = obj.optBoolean("closedCaseIncludeInRollCall", d.closedCaseIncludeInRollCall),
                closedCaseAlertCooldownSeconds = obj.optInt("closedCaseAlertCooldownSeconds", d.closedCaseAlertCooldownSeconds),
                enableSpaceWifiControl = obj.optBoolean("enableSpaceWifiControl", d.enableSpaceWifiControl),
                wifiPreset = readEnum(obj.optString("wifiPreset"), d.wifiPreset),
                enterDebounceSeconds = obj.optInt("enterDebounceSeconds", d.enterDebounceSeconds),
                exitGraceSeconds = obj.optInt("exitGraceSeconds", d.exitGraceSeconds),
                confirmRescanBeforeWifiOff = obj.optBoolean("confirmRescanBeforeWifiOff", d.confirmRescanBeforeWifiOff),
                rssiHysteresisEnabled = obj.optBoolean("rssiHysteresisEnabled", d.rssiHysteresisEnabled),
                defaultSpaceEnterRssi = obj.optInt("defaultSpaceEnterRssi", d.defaultSpaceEnterRssi),
                defaultSpaceExitRssi = obj.optInt("defaultSpaceExitRssi", d.defaultSpaceExitRssi),
                spaceBeaconTimeoutSeconds = obj.optInt("spaceBeaconTimeoutSeconds", d.spaceBeaconTimeoutSeconds),
                spaceActiveProbeIntervalSeconds = obj.optInt("spaceActiveProbeIntervalSeconds", d.spaceActiveProbeIntervalSeconds),
                pauseWifiWhenBluetoothOff = obj.optBoolean("pauseWifiWhenBluetoothOff", d.pauseWifiWhenBluetoothOff),
                pauseWifiInAirplaneMode = obj.optBoolean("pauseWifiInAirplaneMode", d.pauseWifiInAirplaneMode),
                pauseWifiWhenHotspotActive = obj.optBoolean("pauseWifiWhenHotspotActive", d.pauseWifiWhenHotspotActive),
                pauseWifiInCall = obj.optBoolean("pauseWifiInCall", d.pauseWifiInCall),
                pauseWifiOnTrustedWifi = obj.optBoolean("pauseWifiOnTrustedWifi", d.pauseWifiOnTrustedWifi),
                manualWifiOverrideCooldownMinutes = obj.optInt("manualWifiOverrideCooldownMinutes", d.manualWifiOverrideCooldownMinutes),
                enableWifiSelfHeal = obj.optBoolean("enableWifiSelfHeal", d.enableWifiSelfHeal),
                selfHealNoInternetSeconds = obj.optInt("selfHealNoInternetSeconds", d.selfHealNoInternetSeconds),
                selfHealCooldownMinutes = obj.optInt("selfHealCooldownMinutes", d.selfHealCooldownMinutes),
                notifyOnShizukuDrop = obj.optBoolean("notifyOnShizukuDrop", d.notifyOnShizukuDrop),
                notifyOnWifiSwitch = obj.optBoolean("notifyOnWifiSwitch", d.notifyOnWifiSwitch),
                spaceAnchors = decodeSpaceAnchors(obj.optJSONArray("spaceAnchors")),
                trackedItems = decodeTrackedItems(obj.optJSONArray("trackedItems")),
                enableDepartureRollCall = obj.optBoolean("enableDepartureRollCall", d.enableDepartureRollCall),
                rollCallVerifySeconds = obj.optInt("rollCallVerifySeconds", d.rollCallVerifySeconds),
                rollCallCooldownSeconds = obj.optInt("rollCallCooldownSeconds", d.rollCallCooldownSeconds),
                autoStartOnBoot = obj.optBoolean("autoStartOnBoot", d.autoStartOnBoot),
                pollIntervalSeconds = obj.optInt("pollIntervalSeconds", d.pollIntervalSeconds),
                requireAllChannelsDisconnected = obj.optBoolean("requireAllChannelsDisconnected", d.requireAllChannelsDisconnected),
                enableWatchdogAlarm = obj.optBoolean("enableWatchdogAlarm", d.enableWatchdogAlarm),
                watchdogIntervalMinutes = obj.optInt("watchdogIntervalMinutes", d.watchdogIntervalMinutes),
                enableSilentAudioKeepAlive = obj.optBoolean("enableSilentAudioKeepAlive", d.enableSilentAudioKeepAlive),
                enableNotificationListenerWatchdog = obj.optBoolean("enableNotificationListenerWatchdog", d.enableNotificationListenerWatchdog),
                enableAccessibilityWatchdog = obj.optBoolean("enableAccessibilityWatchdog", d.enableAccessibilityWatchdog),
                showDetailedNotification = obj.optBoolean("showDetailedNotification", d.showDetailedNotification)
            )
        }

        private fun encodeSpaceAnchors(list: List<SpaceAnchor>): JSONArray {
            val arr = JSONArray()
            for (a in list) {
                arr.put(JSONObject().apply {
                    put("id", a.id)
                    put("name", a.name)
                    put("protocol", a.protocol.name)
                    put("serviceUuid", a.serviceUuid)
                    put("beaconTag", a.beaconTag)
                    put("iBeaconUuid", a.iBeaconUuid)
                    a.iBeaconMajor?.let { put("iBeaconMajor", it) }
                    a.iBeaconMinor?.let { put("iBeaconMinor", it) }
                    put("eddystoneNamespace", a.eddystoneNamespace)
                    put("eddystoneInstance", a.eddystoneInstance)
                    put("macAddress", a.macAddress)
                    put("enabled", a.enabled)
                    put("controlWifi", a.controlWifi)
                    put("isSafeZone", a.isSafeZone)
                    put("triggerDepartureRollCall", a.triggerDepartureRollCall)
                    put("useCustomRssi", a.useCustomRssi)
                    put("enterRssiThreshold", a.enterRssiThreshold)
                    put("exitRssiThreshold", a.exitRssiThreshold)
                    put("preferredWifiSsid", a.preferredWifiSsid)
                    put("calibratedTxPower", a.calibratedTxPower)
                })
            }
            return arr
        }

        private fun decodeSpaceAnchors(arr: JSONArray?): List<SpaceAnchor> {
            if (arr == null) return emptyList()
            val out = mutableListOf<SpaceAnchor>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                out += SpaceAnchor(
                    id = o.optString("id").ifBlank { java.util.UUID.randomUUID().toString() },
                    name = o.optString("name", "空间锚点"),
                    protocol = readEnum(o.optString("protocol"), BeaconProtocolType.BLUEANCHOR_UUID),
                    serviceUuid = o.optString("serviceUuid", BleCenterProtocol.BLUEANCHOR_SERVICE_UUID_STRING),
                    beaconTag = o.optString("beaconTag", ""),
                    iBeaconUuid = o.optString("iBeaconUuid", ""),
                    iBeaconMajor = if (o.has("iBeaconMajor")) o.optInt("iBeaconMajor") else null,
                    iBeaconMinor = if (o.has("iBeaconMinor")) o.optInt("iBeaconMinor") else null,
                    eddystoneNamespace = o.optString("eddystoneNamespace", ""),
                    eddystoneInstance = o.optString("eddystoneInstance", ""),
                    macAddress = o.optString("macAddress", ""),
                    enabled = o.optBoolean("enabled", true),
                    controlWifi = o.optBoolean("controlWifi", true),
                    isSafeZone = o.optBoolean("isSafeZone", true),
                    triggerDepartureRollCall = o.optBoolean("triggerDepartureRollCall", true),
                    useCustomRssi = o.optBoolean("useCustomRssi", false),
                    enterRssiThreshold = o.optInt("enterRssiThreshold", -78),
                    exitRssiThreshold = o.optInt("exitRssiThreshold", -88),
                    preferredWifiSsid = o.optString("preferredWifiSsid", ""),
                    calibratedTxPower = o.optInt("calibratedTxPower", -59)
                )
            }
            return out
        }

        private fun encodeTrackedItems(list: List<TrackedItem>): JSONArray {
            val arr = JSONArray()
            for (item in list) {
                arr.put(JSONObject().apply {
                    put("id", item.id)
                    put("name", item.name)
                    put("category", item.category.name)
                    put("protocol", item.protocol.name)
                    put("iBeaconUuid", item.iBeaconUuid)
                    item.iBeaconMajor?.let { put("iBeaconMajor", it) }
                    item.iBeaconMinor?.let { put("iBeaconMinor", it) }
                    put("eddystoneNamespace", item.eddystoneNamespace)
                    put("eddystoneInstance", item.eddystoneInstance)
                    put("serviceUuid", item.serviceUuid)
                    put("beaconTag", item.beaconTag)
                    put("macAddress", item.macAddress)
                    put("enabled", item.enabled)
                    put("requiredOnDeparture", item.requiredOnDeparture)
                    put("exemptInSafeZone", item.exemptInSafeZone)
                    put("rssiThresholdDbm", item.rssiThresholdDbm)
                    put("missingTimeoutSeconds", item.missingTimeoutSeconds)
                    put("alertCooldownSeconds", item.alertCooldownSeconds)
                    put("alertLevel", item.alertLevel.name)
                    put("calibratedTxPower", item.calibratedTxPower)
                    put("lastSeenAtMs", item.lastSeenAtMs)
                    put("lastSeenSpaceName", item.lastSeenSpaceName)
                })
            }
            return arr
        }

        private fun decodeTrackedItems(arr: JSONArray?): List<TrackedItem> {
            if (arr == null) return emptyList()
            val out = mutableListOf<TrackedItem>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                out += TrackedItem(
                    id = o.optString("id").ifBlank { java.util.UUID.randomUUID().toString() },
                    name = o.optString("name", "随身物品"),
                    category = readEnum(o.optString("category"), ItemCategory.OTHER),
                    protocol = readEnum(o.optString("protocol"), BeaconProtocolType.IBEACON),
                    iBeaconUuid = o.optString("iBeaconUuid", ""),
                    iBeaconMajor = if (o.has("iBeaconMajor")) o.optInt("iBeaconMajor") else null,
                    iBeaconMinor = if (o.has("iBeaconMinor")) o.optInt("iBeaconMinor") else null,
                    eddystoneNamespace = o.optString("eddystoneNamespace", ""),
                    eddystoneInstance = o.optString("eddystoneInstance", ""),
                    serviceUuid = o.optString("serviceUuid", ""),
                    beaconTag = o.optString("beaconTag", ""),
                    macAddress = o.optString("macAddress", ""),
                    enabled = o.optBoolean("enabled", true),
                    requiredOnDeparture = o.optBoolean("requiredOnDeparture", true),
                    exemptInSafeZone = o.optBoolean("exemptInSafeZone", true),
                    rssiThresholdDbm = o.optInt("rssiThresholdDbm", -84),
                    missingTimeoutSeconds = o.optInt("missingTimeoutSeconds", 25),
                    alertCooldownSeconds = o.optInt("alertCooldownSeconds", 120),
                    alertLevel = readEnum(o.optString("alertLevel"), ItemAlertLevel.ADAPTIVE_SMART),
                    calibratedTxPower = o.optInt("calibratedTxPower", -59),
                    lastSeenAtMs = o.optLong("lastSeenAtMs", 0L),
                    lastSeenSpaceName = o.optString("lastSeenSpaceName", "")
                )
            }
            return out
        }

        private fun readStringSet(arr: JSONArray?): Set<String> {
            if (arr == null) return emptySet()
            val out = linkedSetOf<String>()
            for (i in 0 until arr.length()) {
                val v = arr.optString(i)
                if (v.isNotBlank()) out.add(v)
            }
            return out
        }

        private fun readStringMap(obj: JSONObject?): Map<String, String> {
            if (obj == null) return emptyMap()
            val out = linkedMapOf<String, String>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                out[k] = obj.optString(k, "")
            }
            return out
        }

        private inline fun <reified T : Enum<T>> readEnum(raw: String?, default: T): T {
            if (raw.isNullOrBlank()) return default
            return runCatching { enumValueOf<T>(raw) }.getOrDefault(default)
        }
    }
}
