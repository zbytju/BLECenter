package com.blecenter.app.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

object CenterStateHolder {
    private val _state = MutableStateFlow(CenterRuntimeState())
    val state: StateFlow<CenterRuntimeState> = _state.asStateFlow()

    // Action hooks registered by BleCenterForegroundService
    @Volatile var onTriggerTestAlarm: (() -> Unit)? = null
    @Volatile var onStopAlarm: (() -> Unit)? = null
    @Volatile var onCancelCountdown: (() -> Unit)? = null
    @Volatile var onRefreshDevices: (() -> Unit)? = null
    @Volatile var onForceReprobeRssi: (() -> Unit)? = null
    @Volatile var onStartNearbyBleDiscovery: (() -> Unit)? = null
    @Volatile var onStopNearbyBleDiscovery: (() -> Unit)? = null
    @Volatile var onBindShizukuNow: (() -> Unit)? = null
    @Volatile var onRefreshShizukuStatus: (() -> Unit)? = null
    @Volatile var onDiagnoseBluetoothStack: (() -> Unit)? = null
    @Volatile var onTestWifiSwitch: ((Boolean) -> Unit)? = null
    @Volatile var onForceSpaceProbeNow: (() -> Unit)? = null
    @Volatile var onClearWifiCooldown: (() -> Unit)? = null
    @Volatile var onTriggerDepartureRollCallNow: (() -> Unit)? = null
    @Volatile var onStartCaseProbeNear: (() -> Unit)? = null
    @Volatile var onStartCaseProbeFar: (() -> Unit)? = null
    @Volatile var onCancelCaseProbe: (() -> Unit)? = null
    @Volatile var onTestCaseAlert: (() -> Unit)? = null
    @Volatile var onTestClosedCaseAlert: (() -> Unit)? = null
    @Volatile var onDismissCaseAlertSession: (() -> Unit)? = null
    @Volatile var onDismissItemAlertSession: ((String) -> Unit)? = null
    @Volatile var onOpenProximityRadar: ((RadarTarget) -> Unit)? = null
    @Volatile var onCloseProximityRadar: (() -> Unit)? = null
    @Volatile var onUpdateRadarConfig: ((txPower: Int, sound: Boolean, haptic: Boolean) -> Unit)? = null

    fun update(transform: (CenterRuntimeState) -> CenterRuntimeState) {
        _state.update(transform)
    }
}
