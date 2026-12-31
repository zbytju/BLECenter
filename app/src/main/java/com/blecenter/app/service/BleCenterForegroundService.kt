package com.blecenter.app.service

import android.annotation.SuppressLint
import android.app.NotificationManager
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import androidx.core.content.ContextCompat
import com.blecenter.app.BleCenterApp
import com.blecenter.app.data.BeaconProtocolType
import com.blecenter.app.data.BoundBeaconUiInfo
import com.blecenter.app.data.CaseGuardPhase
import com.blecenter.app.data.CaseGuardRuntimeUi
import com.blecenter.app.data.CaseProbeStep
import com.blecenter.app.data.CenterSettings
import com.blecenter.app.data.CenterStateHolder
import com.blecenter.app.data.LiveSpaceAnchorStatus
import com.blecenter.app.data.LiveTrackedItemStatus
import com.blecenter.app.data.LogCategory
import com.blecenter.app.data.RadarLiveState
import com.blecenter.app.data.RadarTarget
import com.blecenter.app.data.RssiAlarmAction
import com.blecenter.app.data.RssiSmoothingMode
import com.blecenter.app.data.ShizukuStatus
import com.blecenter.app.data.SpaceAnchor
import com.blecenter.app.data.SpacePresenceState
import com.blecenter.app.engine.AlarmEngine
import com.blecenter.app.engine.BleAdvPacketSample
import com.blecenter.app.engine.BleProtocolParser
import com.blecenter.app.engine.BluetoothDeviceInspector
import com.blecenter.app.engine.DisconnectDecision
import com.blecenter.app.engine.EarbudCaseDiffLogic
import com.blecenter.app.engine.GuardRuleEvaluator
import com.blecenter.app.engine.ItemGuardEngine
import com.blecenter.app.engine.ItemRuntimeMemory
import com.blecenter.app.engine.ParsedBlePacket
import com.blecenter.app.engine.PhoneRssiMonitor
import com.blecenter.app.engine.RssiAlarmStateTracker
import com.blecenter.app.engine.RssiEscalationPolicy
import com.blecenter.app.engine.RssiEvaluationOutcome
import com.blecenter.app.engine.RssiReading
import com.blecenter.app.engine.RssiSmoother
import com.blecenter.app.engine.RssiWeakTrackerState
import com.blecenter.app.engine.SignificantMotionTracker
import com.blecenter.app.engine.SilentKeepAliveAudio
import com.blecenter.app.engine.SpaceWifiCommand
import com.blecenter.app.engine.SpaceWifiDecisionEngine
import com.blecenter.app.engine.SystemContextHelper
import com.blecenter.app.engine.UnifiedBleScanner
import com.blecenter.app.engine.UnifiedScanTier
import com.blecenter.app.engine.WifiEnvironmentSnapshot
import com.blecenter.app.notification.CenterNotificationHelper
import com.blecenter.app.shizuku.BluetoothDumpParser
import com.blecenter.app.shizuku.ShizukuBleCenterManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.roundToInt

/**
 * Single unified persistent foreground service orchestrating all 6 BLECenter subsystems:
 * 1) Phone anti-lost (4 channels: GATT + BLE beacon/scan + Shizuku 2s BQR LSTO + Classic SDP RTT)
 * 2) Earbud case dual-track guard (wearing + closed-case + 2-step diff probe + Significant Motion)
 * 3) Space anchors & BlueAnchor silent Wi-Fi control (directional cooldown + call-end defer + self-heal)
 * 4) Generic tracked personal items (iBeacon/Eddystone+TLM/BlueAnchor/MAC + Safe Zone exemption + last-seen memory)
 * 5) Departure Roll-Call (Space -> Item synergy with 5s high-frequency verification)
 * 6) Proximity Radar (live RSSI curve, distance estimation, cold/hot haptics/audio)
 */
class BleCenterForegroundService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private lateinit var app: BleCenterApp
    private lateinit var alarmEngine: AlarmEngine
    private lateinit var shizukuManager: ShizukuBleCenterManager
    private lateinit var unifiedScanner: UnifiedBleScanner
    private lateinit var phoneRssiMonitor: PhoneRssiMonitor
    private lateinit var motionTracker: SignificantMotionTracker
    private val silentAudio = SilentKeepAliveAudio()
    private val spaceWifiEngine = SpaceWifiDecisionEngine()

    @Volatile private var currentSettings: CenterSettings = CenterSettings()

    // Phone anti-lost runtime trackers
    private val aclConnectedHint = ConcurrentHashMap<String, Long>()
    private val profileConnectedHint = ConcurrentHashMap.newKeySet<String>()
    private val wasConnectedWatched = ConcurrentHashMap<String, Boolean>()
    private val reconnectTimestampMs = ConcurrentHashMap<String, Long>()
    private val rssiWeakTrackers = ConcurrentHashMap<String, RssiWeakTrackerState>()
    private val sdpProbeSentAtMs = ConcurrentHashMap<String, Long>()
    private val sdpConsecutiveTimeouts = ConcurrentHashMap<String, Int>()
    private val sdpEverResponded = ConcurrentHashMap<String, Boolean>()
    private val classicProbeRttMs = ConcurrentHashMap<String, Long>()
    private val lastBeaconSeenMs = ConcurrentHashMap<String, Long>()
    private val beaconEverSeen = ConcurrentHashMap<String, Boolean>()
    private var countdownJob: Job? = null
    private var rssiEscalateJob: Job? = null
    private var lastShizukuBqrPollMs: Long = 0L

    // Earbud case guard runtime trackers
    private var activeEarbudAddr: String? = null
    private var activeEarbudName: String? = null
    private var earbudConnectedAtMs: Long = 0L
    private var caseDismissedForSession: Boolean = false
    private var lastCaseSeenMs: Long = 0L
    private var lastCaseStrongMs: Long = 0L
    private var caseSmoother = RssiSmoother()
    private var caseSmoothedRssi: Int? = null
    private var caseSignalSource: String? = null
    private var caseMissingSinceMs: Long = 0L
    private var caseLastAlertMs: Long = 0L
    private var closedCaseSeenNear: Boolean = false
    private var caseNeedsBoostScan: Boolean = false

    // 2-step diff probe state
    @Volatile private var probeStep: CaseProbeStep = CaseProbeStep.IDLE
    private val probeNearSamples = CopyOnWriteArrayList<BleAdvPacketSample>()
    private val probeFarSamples = CopyOnWriteArrayList<BleAdvPacketSample>()
    private var probeJob: Job? = null

    // Space anchors runtime trackers
    private data class SpaceAnchorObs(
        var smoothedRssi: Double,
        var rawRssi: Int,
        var lastSeenMs: Long,
        var batteryPercent: Int? = null
    )
    private val spaceObsByAnchorId = ConcurrentHashMap<String, SpaceAnchorObs>()
    private val spaceLastPresentMap = ConcurrentHashMap<String, Boolean>()
    private val spacePairedReachableMs = ConcurrentHashMap<String, Long>()
    private val spacePairedProbeSentMs = ConcurrentHashMap<String, Long>()
    @Volatile private var expectedWifiToggleUntilMs: Long = 0L
    @Volatile private var expectedWifiToggleTarget: Boolean? = null
    @Volatile private var spaceRescanBoostUntilMs: Long = 0L
    private var prevShizukuBound: Boolean = false
    private var lastShizukuRefreshMs: Long = 0L
    private var lastShizukuFailNoticeMs: Long = 0L
    private var cachedWifiSsidFromShizuku: String? = null
    private var lastWifiSsidQueryMs: Long = 0L

    // Generic tracked items & departure roll-call trackers
    private val itemMemories = ConcurrentHashMap<String, ItemRuntimeMemory>()
    private val itemSmoothers = ConcurrentHashMap<String, RssiSmoother>()
    private val lastRollCallTriggeredAtBySpace = ConcurrentHashMap<String, Long>()
    private var rollCallJob: Job? = null
    @Volatile private var rollCallBoostUntilMs: Long = 0L
    @Volatile private var itemNeedsBoostScan: Boolean = false

    // Discovery & Proximity Radar runtime
    @Volatile private var nearbyDiscoveryActive: Boolean = false
    private var nearbyDiscoveryJob: Job? = null
    @Volatile private var radarTarget: RadarTarget? = null
    private var radarSmoother = RssiSmoother()
    private val radarHistory = ArrayDeque<Int>(36)
    @Volatile private var radarSoundEnabled: Boolean = false
    @Volatile private var radarHapticEnabled: Boolean = true
    private var radarPulseJob: Job? = null

    // Main tick loop & notification deduplication
    private var mainLoopJob: Job? = null
    private var lastNotifTitle: String = ""
    private var lastNotifBody: String = ""
    private var lastNotifFlags: Int = -1
    private var receiversRegistered: Boolean = false

    private val systemBroadcastReceiver = object : BroadcastReceiver() {
        @SuppressLint("MissingPermission")
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                BluetoothDevice.ACTION_ACL_CONNECTED -> {
                    val dev = getParcelableDevice(intent) ?: return
                    val addr = dev.address?.uppercase() ?: return
                    val now = System.currentTimeMillis()
                    aclConnectedHint[addr] = now
                    spacePairedReachableMs[addr] = now
                    handlePossibleWatchReconnected(addr, dev)
                }
                BluetoothDevice.ACTION_ACL_DISCONNECT_REQUESTED,
                BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                    val dev = getParcelableDevice(intent) ?: return
                    val addr = dev.address?.uppercase() ?: return
                    aclConnectedHint.remove(addr)
                    if (phoneRssiMonitor.isInternalGattProbeEvent(addr)) return
                    handlePossibleWatchDisconnected(addr, dev)
                }
                BluetoothDevice.ACTION_UUID -> {
                    val dev = getParcelableDevice(intent) ?: return
                    val addr = dev.address?.uppercase() ?: return
                    val now = System.currentTimeMillis()
                    val uuids = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        intent.getParcelableArrayExtra(BluetoothDevice.EXTRA_UUID, android.os.ParcelUuid::class.java)
                    } else {
                        @Suppress("DEPRECATION")
                        intent.getParcelableArrayExtra(BluetoothDevice.EXTRA_UUID)
                    }
                    if (uuids != null && uuids.isNotEmpty()) {
                        val sentAt = sdpProbeSentAtMs[addr]
                        if (sentAt != null && (now - sentAt) in 0L..12_000L) {
                            classicProbeRttMs[addr] = (now - sentAt).coerceAtLeast(1L)
                            sdpConsecutiveTimeouts[addr] = 0
                            sdpEverResponded[addr] = true
                        }
                        val spaceSent = spacePairedProbeSentMs[addr]
                        if (spaceSent != null && (now - spaceSent) in 0L..12_000L) {
                            spacePairedReachableMs[addr] = now
                        }
                    }
                }
                BluetoothAdapter.ACTION_STATE_CHANGED -> {
                    val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
                    val btOn = state == BluetoothAdapter.STATE_ON
                    CenterStateHolder.update { it.copy(isBluetoothEnabled = btOn) }
                    if (!btOn) {
                        unifiedScanner.stop()
                        cancelCountdown()
                    }
                }
                WifiManager.WIFI_STATE_CHANGED_ACTION -> {
                    val wifiState = intent.getIntExtra(WifiManager.EXTRA_WIFI_STATE, WifiManager.WIFI_STATE_UNKNOWN)
                    if (wifiState == WifiManager.WIFI_STATE_ENABLED || wifiState == WifiManager.WIFI_STATE_DISABLED) {
                        val enabled = wifiState == WifiManager.WIFI_STATE_ENABLED
                        CenterStateHolder.update { it.copy(wifiEnabled = enabled) }
                        val now = System.currentTimeMillis()
                        val expectedTarget = expectedWifiToggleTarget
                        val isSelfInitiated = expectedTarget == enabled && now <= expectedWifiToggleUntilMs
                        if (!isSelfInitiated) {
                            val outcome = spaceWifiEngine.recordManualWifiChange(
                                nowMs = now,
                                wifiEnabled = enabled,
                                cooldownMinutes = currentSettings.manualWifiOverrideCooldownMinutes
                            )
                            if (outcome != com.blecenter.app.engine.ManualWifiOverrideOutcome.IGNORED) {
                                app.eventLogRepository.add(
                                    LogCategory.SPACE_WIFI,
                                    "检测到手动${if (enabled) "开启" else "关闭"} Wi-Fi",
                                    "方向性冷静期状态：$outcome"
                                )
                            }
                        }
                    }
                }
                Intent.ACTION_SCREEN_OFF, Intent.ACTION_USER_PRESENT -> {
                    CenterStateHolder.update { it.copy(isScreenLocked = SystemContextHelper.isScreenLocked(this@BleCenterForegroundService)) }
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        app = application as BleCenterApp
        alarmEngine = AlarmEngine(this, app.eventLogRepository)
        motionTracker = SignificantMotionTracker(this)
        unifiedScanner = UnifiedBleScanner(this) { packet -> handleUnifiedBlePacket(packet) }
        phoneRssiMonitor = PhoneRssiMonitor(this) { reading -> handlePhoneRssiReading(reading) }
        shizukuManager = ShizukuBleCenterManager(this) { status -> handleShizukuStatusChanged(status) }

        startForegroundSafely("BLE中心 · 初始化守护中", "正在加载蓝牙防丢与空间锚点引擎...")
        registerActionCallbacks()
        registerReceivers()
        shizukuManager.start()

        scope.launch {
            app.settingsRepository.settingsFlow.collectLatest { settings ->
                currentSettings = settings
                applySettingsSideEffects(settings)
            }
        }

        startMainLoop()
        CenterStateHolder.update {
            it.copy(
                serviceRunning = true,
                isBluetoothEnabled = BluetoothDeviceInspector.isBluetoothEnabled(this),
                wifiEnabled = SystemContextHelper.isWifiEnabled(this),
                notificationListenerBound = SystemContextHelper.isNotificationListenerEnabled(this),
                accessibilityServiceBound = SystemContextHelper.isAccessibilityServiceEnabled(this)
            )
        }
        app.eventLogRepository.add(LogCategory.KEEPALIVE, "BLE中心 统一守护服务已启动", "单进程 · 单 Shizuku · 统一硬件过滤扫描器")
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val reason = intent?.getStringExtra(EXTRA_START_REASON)
        if (!reason.isNullOrBlank()) {
            app.eventLogRepository.add(LogCategory.KEEPALIVE, "服务巡检保活", reason)
        }
        startForegroundSafely(
            lastNotifTitle.ifBlank { "BLE中心 · 统一守护运行中" },
            lastNotifBody.ifBlank { "手机防丢 · 耳机盒 · 空间控网 · 随身物品就绪" }
        )
        shizukuManager.refreshStatus()
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        super.onDestroy()
        unregisterReceivers()
        mainLoopJob?.cancel()
        probeJob?.cancel()
        rollCallJob?.cancel()
        radarPulseJob?.cancel()
        nearbyDiscoveryJob?.cancel()
        countdownJob?.cancel()
        rssiEscalateJob?.cancel()
        unifiedScanner.stop()
        phoneRssiMonitor.stopAll()
        motionTracker.stop()
        silentAudio.stop()
        alarmEngine.stopAlarm(manualDismiss = false, reason = "服务销毁")
        alarmEngine.stopGuidanceReminder()
        shizukuManager.stop()
        CenterStateHolder.update { it.copy(serviceRunning = false) }
        scope.cancel()
    }

    // ==================== Unified BLE Packet Dispatcher ====================

    private fun handleUnifiedBlePacket(packet: ParsedBlePacket) {
        val settings = currentSettings
        val now = packet.timestampMs

        // 1. Proximity Radar live feed
        val activeRadar = radarTarget
        if (activeRadar != null && BleProtocolParser.matchesRadarTarget(packet, activeRadar)) {
            updateRadarPacket(activeRadar, packet)
        }

        // 2. Earbud Case 2-step differential probe capture
        if (probeStep == CaseProbeStep.SCANNING_NEAR || probeStep == CaseProbeStep.SCANNING_FAR) {
            val sample = BleAdvPacketSample(
                address = packet.address,
                name = packet.deviceName,
                vendorLabel = packet.vendorLabel,
                manufacturerId = packet.manufacturerId,
                manufacturerHexPrefix = packet.manufacturerHexPrefix,
                serviceUuid = packet.serviceUuids.firstOrNull(),
                rssiDbm = packet.rssiDbm,
                timestampMs = now
            )
            if (probeStep == CaseProbeStep.SCANNING_NEAR) probeNearSamples.add(sample)
            else probeFarSamples.add(sample)
        }

        // 3. Earbud Case Guard matching (wearing or closed-case)
        if (settings.enableCaseGuard || settings.enableClosedCaseGuard) {
            val allowClosed = activeEarbudAddr.isNullOrBlank() && settings.enableClosedCaseGuard
            val sample = BleAdvPacketSample(
                address = packet.address,
                name = packet.deviceName,
                vendorLabel = packet.vendorLabel,
                manufacturerId = packet.manufacturerId,
                manufacturerHexPrefix = packet.manufacturerHexPrefix,
                serviceUuid = packet.serviceUuids.firstOrNull(),
                rssiDbm = packet.rssiDbm,
                timestampMs = now
            )
            val matchedSource = EarbudCaseDiffLogic.matchesCaseTarget(sample, settings, allowTriggerEarbudClosedAdv = allowClosed)
            if (matchedSource != null) {
                val smoothed = caseSmoother.push(packet.rssiDbm, RssiSmoothingMode.BALANCED, now)
                lastCaseSeenMs = now
                caseSmoothedRssi = smoothed
                caseSignalSource = matchedSource
                val threshold = if (activeEarbudAddr != null) settings.caseRssiThresholdDbm else settings.closedCaseRssiThresholdDbm
                if (smoothed >= threshold) {
                    lastCaseStrongMs = now
                    if (activeEarbudAddr == null) closedCaseSeenNear = true
                }
            }
        }

        // 4. Phone anti-lost RSSI & bound beacons
        if (settings.enableRssiMonitor) {
            phoneRssiMonitor.onUnifiedBlePacket(packet)
            if (settings.rssiBeaconAddresses.any { it.equals(packet.address, ignoreCase = true) }) {
                val key = packet.address.uppercase()
                lastBeaconSeenMs[key] = now
                beaconEverSeen[key] = true
            }
        }

        // 5. Space Anchors
        for (anchor in settings.enabledSpaceAnchors()) {
            if (BleProtocolParser.matchesSpaceAnchor(packet, anchor)) {
                val tlm = packet.eddystoneTlm ?: unifiedScanner.getCachedTelemetry(packet.address)
                spaceObsByAnchorId.compute(anchor.id) { _, existing ->
                    if (existing == null) {
                        SpaceAnchorObs(packet.rssiDbm.toDouble(), packet.rssiDbm, now, tlm?.batteryPercent)
                    } else {
                        val smoothed = if (now - existing.lastSeenMs > 15_000L) packet.rssiDbm.toDouble()
                        else existing.smoothedRssi * 0.55 + packet.rssiDbm * 0.45
                        existing.copy(
                            smoothedRssi = smoothed,
                            rawRssi = packet.rssiDbm,
                            lastSeenMs = now,
                            batteryPercent = tlm?.batteryPercent ?: existing.batteryPercent
                        )
                    }
                }
            }
        }

        // 6. Generic Tracked Personal Items (+ pure-offline Last Seen Space Anchor memory!)
        val activeSpaceName = CenterStateHolder.state.value.activeSpaceAnchorNames.firstOrNull().orEmpty()
        for (item in settings.enabledTrackedItems()) {
            if (BleProtocolParser.matchesTrackedItem(packet, item)) {
                val smoother = itemSmoothers.computeIfAbsent(item.id) { RssiSmoother() }
                val smoothed = smoother.push(packet.rssiDbm, RssiSmoothingMode.BALANCED, now)
                val tlm = packet.eddystoneTlm ?: unifiedScanner.getCachedTelemetry(packet.address)
                itemMemories.compute(item.id) { _, prev ->
                    val base = prev ?: ItemRuntimeMemory(
                        lastSeenSpaceName = item.lastSeenSpaceName,
                        lastSeenMs = item.lastSeenAtMs
                    )
                    val rememberedSpace = if (activeSpaceName.isNotBlank()) activeSpaceName else base.lastSeenSpaceName
                    base.copy(
                        lastSeenMs = now,
                        smoothedRssi = smoothed,
                        hasBeenSeenNear = base.hasBeenSeenNear || smoothed >= item.rssiThresholdDbm,
                        lastSeenSpaceName = rememberedSpace,
                        batteryPercent = tlm?.batteryPercent ?: base.batteryPercent,
                        batteryMv = tlm?.batteryMv ?: base.batteryMv,
                        temperatureC = tlm?.temperatureC ?: base.temperatureC
                    )
                }
            }
        }
    }

    // ==================== Main Unified 2s Heartbeat Loop ====================

    private fun startMainLoop() {
        mainLoopJob?.cancel()
        mainLoopJob = scope.launch {
            while (isActive) {
                runCatching { tickAllSubsystems() }
                delay(2_000L)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun tickAllSubsystems() {
        val now = System.currentTimeMillis()
        val settings = currentSettings
        val btEnabled = BluetoothDeviceInspector.isBluetoothEnabled(this)
        val wifiEnabled = SystemContextHelper.isWifiEnabled(this)
        val wifiInternet = SystemContextHelper.isWifiInternetValidated(this)

        // Periodically refresh Shizuku status/binding when needed and not yet bound
        val needsShizuku = (settings.enableSpaceWifiControl && settings.enabledWifiSpaceAnchors().isNotEmpty()) ||
            (settings.enableRssiMonitor && settings.enableRssiShizukuChannel)
        if (needsShizuku && !shizukuManager.isBound() && (now - lastShizukuRefreshMs >= 15_000L)) {
            lastShizukuRefreshMs = now
            shizukuManager.refreshStatus()
        }

        // Periodically refresh Wi-Fi SSID (Shizuku fallback works without Location permission)
        if (wifiEnabled && (now - lastWifiSsidQueryMs >= 8_000L)) {
            lastWifiSsidQueryMs = now
            cachedWifiSsidFromShizuku = shizukuManager.queryConnectedWifiSsid()
        } else if (!wifiEnabled) {
            cachedWifiSsidFromShizuku = null
        }
        val currentSsid = SystemContextHelper.getCurrentWifiSsid(this) ?: cachedWifiSsidFromShizuku

        // 1. Evaluate Space Anchors first (so Safe Zones & Departure Roll-Call feed into Personal Guard)
        val (spaceStatuses, activeSpaceNames, activeSafeZoneNames, wifiAnchorPresentName, bestWifiAnchorRssi) =
            evaluateSpaceAnchors(settings, btEnabled, now)

        val activeSafeZonePrimary = activeSafeZoneNames.firstOrNull()

        // 2. Evaluate Space Wi-Fi automation (BlueAnchor engine)
        val wifiEnv = WifiEnvironmentSnapshot(
            nowMs = now,
            anyWifiAnchorDetected = wifiAnchorPresentName != null,
            detectedAnchorName = wifiAnchorPresentName,
            bestRssi = bestWifiAnchorRssi,
            wifiEnabled = wifiEnabled,
            wifiHasInternet = wifiInternet,
            currentWifiSsid = currentSsid,
            bluetoothEnabled = btEnabled,
            airplaneModeOn = SystemContextHelper.isAirplaneModeOn(this),
            hotspotActive = SystemContextHelper.isHotspotActive(this),
            inPhoneCall = SystemContextHelper.isInPhoneCall(this),
            shizukuHealthy = shizukuManager.isBound()
        )
        val wifiDecision = spaceWifiEngine.evaluate(settings, wifiEnv)
        executeSpaceWifiCommands(wifiDecision.commands, settings, now)

        // 3. Inspect bonded & GATT Bluetooth devices (Phone anti-lost + Earbud triggers)
        val knownDevicesRaw = BluetoothDeviceInspector.inspectDevices(
            context = this,
            settings = settings,
            aclConnectedHint = aclConnectedHint,
            profileConnectedHint = profileConnectedHint,
            nowMs = now
        )

        // Reconcile phone anti-lost connections, Shizuku 2s BQR polling, Classic SDP heartbeat, and bound beacons
        val watchedDevices = if (settings.monitorAllDevices) knownDevicesRaw else knownDevicesRaw.filter { it.isWatched }
        val connectedWatched = watchedDevices.filter { it.isConnected }

        for (dev in watchedDevices) {
            val prev = wasConnectedWatched[dev.address]
            if (prev == true && !dev.isConnected) {
                if (!phoneRssiMonitor.isInternalGattProbeEvent(dev.address)) {
                    schedulePhoneDisconnectGrace(dev.address, dev.name, settings, activeSafeZoneNames, currentSsid)
                }
            } else if (prev != true && dev.isConnected) {
                reconnectTimestampMs[dev.address] = now
                if (CenterStateHolder.state.value.countdownDeviceAddress == dev.address) cancelCountdown()
                if (settings.autoStopOnReconnect && alarmEngine.isAlarmActive() &&
                    CenterStateHolder.state.value.activeAlarmDeviceAddress == dev.address
                ) {
                    alarmEngine.stopAlarm(manualDismiss = false, reason = "${dev.name} 重新连接")
                    alarmEngine.playReconnectConfirmation(settings)
                }
            }
            wasConnectedWatched[dev.address] = dev.isConnected
        }

        // Configure PhoneRssiMonitor
        val connectedWatchedMap = connectedWatched.associate { it.address to it.name }
        val boundBeaconMap = settings.rssiBeaconAddresses.associateWith { addr ->
            settings.rssiBeaconNames[addr] ?: "BLE信标 (${addr.takeLast(5)})"
        }
        val otherKnownMacs = knownDevicesRaw.map { it.address }.toSet() - connectedWatchedMap.keys - boundBeaconMap.keys
        phoneRssiMonitor.configure(
            enabled = settings.isEffectivelyActive(now) && settings.enableRssiMonitor && btEnabled,
            targets = connectedWatchedMap,
            beaconTargets = boundBeaconMap,
            knownOtherAddresses = otherKnownMacs,
            sampleIntervalSeconds = settings.rssiSampleIntervalSeconds,
            smoothingMode = settings.rssiSmoothingMode,
            enableGattChannel = settings.enableRssiGattChannel,
            enableScanFallback = settings.rssiEnableScanFallback
        )

        // Shizuku Channel 3: 2s BQR Approach LSTO poll
        if (settings.isEffectivelyActive(now) && settings.enableRssiMonitor && settings.enableRssiShizukuChannel &&
            shizukuManager.isBound() && connectedWatchedMap.isNotEmpty() && (now - lastShizukuBqrPollMs >= 2_000L)
        ) {
            lastShizukuBqrPollMs = now
            pollShizukuBluetoothBqr(connectedWatchedMap, settings, activeSafeZoneNames, currentSsid, now)
        }

        // Channel 4: Classic SDP active heartbeat probe for connected pure-Classic watches
        if (settings.isEffectivelyActive(now) && settings.enableRssiMonitor && settings.enableClassicFastProbe && btEnabled) {
            pollClassicWatchSdpHeartbeats(connectedWatched, settings, activeSafeZoneNames, currentSsid, now)
        }

        // Channel 2: Bound BLE beacon lost timeout check
        val boundBeaconUiList = evaluateBoundBeacons(settings, activeSafeZoneNames, currentSsid, now)

        // Enrich knownDevices with live RSSI readings
        val enrichedDevices = knownDevicesRaw.map { dev ->
            val reading = phoneRssiMonitor.getLatestReading(dev.address)
            dev.copy(
                rssiDbm = reading?.smoothedDbm,
                rssiSource = reading?.source,
                rssiProbeState = phoneRssiMonitor.getProbeState(dev.address)
            )
        }

        // 4. Evaluate Earbud Case Guard (wearing + closed-case)
        val caseUi = evaluateEarbudCaseGuard(
            settings = settings,
            knownDevices = enrichedDevices,
            btEnabled = btEnabled,
            activeSafeZonePrimary = activeSafeZonePrimary,
            currentSsid = currentSsid,
            now = now
        )

        // 5. Evaluate Generic Tracked Personal Items
        val earbudsAudioConnected = BluetoothDeviceInspector.isAnyEarbudOrHeadsetAudioConnected(this, enrichedDevices)
        val globalItemSuppression = buildItemGlobalSuppression(settings, currentSsid, now)
        val itemStatuses = evaluateTrackedItems(
            settings = settings,
            btEnabled = btEnabled,
            globalSuppressedReason = globalItemSuppression,
            activeSafeZonePrimary = activeSafeZonePrimary,
            earbudsAudioConnected = earbudsAudioConnected,
            now = now
        )

        // 6. Arbitrate Unified BLE Scanner tier & hardware filters
        reconcileUnifiedBleScanner(settings, btEnabled, now)

        // 7. Publish unified runtime state & single deduplicated status notification
        val envSuppression = GuardRuleEvaluator.currentEnvironmentSuppression(this, settings, activeSafeZoneNames, currentSsid)
        val discovered = if (nearbyDiscoveryActive || probeStep != CaseProbeStep.IDLE) {
            unifiedScanner.getRecentDiscoveredBeacons(now)
        } else CenterStateHolder.state.value.discoveredBeacons

        CenterStateHolder.update {
            it.copy(
                serviceRunning = true,
                isBluetoothEnabled = btEnabled,
                shizukuStatus = shizukuManager.currentStatus,
                knownDevices = enrichedDevices,
                boundBeacons = boundBeaconUiList,
                classicProbeRttMs = classicProbeRttMs.toMap(),
                connectedWatchedCount = connectedWatched.size,
                totalWatchedCount = watchedDevices.size,
                caseGuard = caseUi,
                spacePresenceState = wifiDecision.presenceState,
                activeSpaceAnchorNames = activeSpaceNames,
                activeSafeZoneNames = activeSafeZoneNames,
                spaceBestRssi = bestWifiAnchorRssi,
                spaceLeavingRemainingSeconds = wifiDecision.leavingRemainingSeconds,
                wifiEnabled = wifiEnabled,
                wifiConnectedSsid = currentSsid,
                wifiHasInternet = wifiInternet,
                wifiManualOverrideUntilMs = spaceWifiEngine.currentManualOverrideUntilMs(),
                spaceStatuses = spaceStatuses,
                itemStatuses = itemStatuses,
                discoveredBeacons = discovered,
                activeHardwareFilterCount = unifiedScanner.activeFilterSlotCount(),
                currentScanModeLabel = unifiedScanner.currentTier().label,
                suppressionStatus = envSuppression,
                isCharging = SystemContextHelper.isCharging(this),
                isScreenLocked = SystemContextHelper.isScreenLocked(this),
                lastHeartbeatMs = now,
                notificationListenerBound = SystemContextHelper.isNotificationListenerEnabled(this),
                accessibilityServiceBound = SystemContextHelper.isAccessibilityServiceEnabled(this)
            )
        }

        updateUnifiedForegroundNotification(
            settings = settings,
            connectedWatchedCount = connectedWatched.size,
            totalWatchedCount = watchedDevices.size,
            activeSpaceNames = activeSpaceNames,
            wifiDecisionState = wifiDecision.presenceState,
            wifiEnabled = wifiEnabled,
            shizukuStatus = shizukuManager.currentStatus,
            itemStatuses = itemStatuses,
            casePhase = caseUi.phase
        )
    }

    // ==================== Space Anchors + Roll-Call Edge Detection ====================

    private data class SpaceEvalSummary(
        val statuses: List<LiveSpaceAnchorStatus>,
        val activeSpaceNames: List<String>,
        val activeSafeZoneNames: List<String>,
        val wifiPresentAnchorName: String?,
        val bestWifiRssi: Int?
    )

    @SuppressLint("MissingPermission")
    private fun evaluateSpaceAnchors(
        settings: CenterSettings,
        btEnabled: Boolean,
        now: Long
    ): SpaceEvalSummary {
        val timeoutMs = settings.spaceBeaconTimeoutSeconds.coerceIn(6, 90) * 1000L
        val probeIntervalMs = settings.spaceActiveProbeIntervalSeconds.coerceIn(10, 120) * 1000L
        val probeValidMs = (settings.spaceActiveProbeIntervalSeconds.coerceIn(10, 120) * 2 + 12) * 1000L

        val bm = getSystemService(Context.BLUETOOTH_SERVICE) as? android.bluetooth.BluetoothManager
        val bondedByMac = if (btEnabled && SystemContextHelper.hasBluetoothPermissions(this)) {
            runCatching { bm?.adapter?.bondedDevices.orEmpty() }.getOrDefault(emptySet())
                .associateBy { it.address.uppercase() }
        } else emptyMap()

        val statuses = mutableListOf<LiveSpaceAnchorStatus>()
        val activeSpaceNames = mutableListOf<String>()
        val activeSafeZones = mutableListOf<String>()
        var wifiPresentName: String? = null
        var bestWifiRssi: Int? = null

        for (anchor in settings.spaceAnchors) {
            if (!anchor.enabled) {
                spaceLastPresentMap[anchor.id] = false
                statuses += LiveSpaceAnchorStatus(anchor.id, anchor.name, anchor.protocol, false, false, detail = "已停用")
                continue
            }

            val wasPresent = spaceLastPresentMap[anchor.id] ?: false
            var isPresent = false
            var rssi: Int? = null
            var lastSeen = 0L
            var battery: Int? = null
            var detail = "未检测到信号"

            when (anchor.protocol) {
                BeaconProtocolType.IBEACON,
                BeaconProtocolType.BLUEANCHOR_UUID,
                BeaconProtocolType.EDDYSTONE_UID,
                BeaconProtocolType.FIXED_MAC_BLE -> {
                    val obs = spaceObsByAnchorId[anchor.id]
                    if (obs != null && (now - obs.lastSeenMs) <= timeoutMs) {
                        val sRssi = obs.smoothedRssi.roundToInt()
                        rssi = sRssi
                        lastSeen = obs.lastSeenMs
                        battery = obs.batteryPercent
                        isPresent = SpaceWifiDecisionEngine.evaluateAnchorRssiHysteresis(sRssi, wasPresent, settings, anchor)
                        val ageSec = ((now - obs.lastSeenMs) / 1000L).coerceAtLeast(0L)
                        detail = if (isPresent) "在场 · ${sRssi} dBm · ${ageSec}s 前" else "信号偏弱 ${sRssi} dBm"
                    }
                }
                BeaconProtocolType.PAIRED_ACTIVE_PROBE -> {
                    val mac = anchor.macAddress.trim().uppercase()
                    val dev = bondedByMac[mac]
                    val liveConn = dev != null && BluetoothDeviceInspector.isDeviceStillConnected(this, mac)
                    if (liveConn) spacePairedReachableMs[mac] = now
                    else if (dev != null && now - (spacePairedProbeSentMs[mac] ?: 0L) >= probeIntervalMs) {
                        spacePairedProbeSentMs[mac] = now
                        runCatching { dev.fetchUuidsWithSdp() }
                    }
                    val lastHit = spacePairedReachableMs[mac] ?: 0L
                    isPresent = liveConn || (lastHit > 0L && now - lastHit <= probeValidMs)
                    lastSeen = lastHit
                    detail = when {
                        dev == null -> "未在已配对列表中找到"
                        liveConn -> "已连接（在场）"
                        isPresent -> "主动探测可达 · ${(now - lastHit) / 1000L}s 前"
                        else -> "主动探测未响应"
                    }
                }
                BeaconProtocolType.CONNECTED_ONLY -> {
                    val mac = anchor.macAddress.trim().uppercase()
                    val liveConn = mac.isNotBlank() && (BluetoothDeviceInspector.isDeviceStillConnected(this, mac) || aclConnectedHint.containsKey(mac))
                    if (liveConn) spacePairedReachableMs[mac] = now
                    isPresent = liveConn
                    lastSeen = if (liveConn) now else (spacePairedReachableMs[mac] ?: 0L)
                    detail = if (liveConn) "蓝牙已连接（在场）" else "未连接"
                }
            }

            spaceLastPresentMap[anchor.id] = isPresent
            statuses += LiveSpaceAnchorStatus(anchor.id, anchor.name, anchor.protocol, true, isPresent, rssi, battery, lastSeen, detail)

            if (isPresent) {
                activeSpaceNames += anchor.name
                if (anchor.isSafeZone) activeSafeZones += anchor.name
                if (anchor.controlWifi) {
                    if (wifiPresentName == null || (rssi != null && (bestWifiRssi == null || rssi > bestWifiRssi))) {
                        wifiPresentName = anchor.name
                        bestWifiRssi = rssi
                    }
                }
            } else if (wasPresent && anchor.triggerDepartureRollCall && settings.enableDepartureRollCall && settings.isEffectivelyActive(now)) {
                // PRESENT -> ABSENT edge on a roll-call space anchor!
                scheduleDepartureRollCall(anchor, settings)
            }
        }

        return SpaceEvalSummary(statuses, activeSpaceNames, activeSafeZones, wifiPresentName, bestWifiRssi)
    }

    private fun scheduleDepartureRollCall(anchor: SpaceAnchor, settings: CenterSettings) {
        val now = System.currentTimeMillis()
        val lastRun = lastRollCallTriggeredAtBySpace[anchor.id] ?: 0L
        if (now - lastRun < settings.rollCallCooldownSeconds.coerceIn(30, 900) * 1000L) return

        val hasTargets = settings.enabledTrackedItems().any { it.requiredOnDeparture } || settings.closedCaseIncludeInRollCall
        if (!hasTargets) return

        lastRollCallTriggeredAtBySpace[anchor.id] = now
        val verifySec = settings.rollCallVerifySeconds.coerceIn(3, 15)
        rollCallBoostUntilMs = now + verifySec * 1000L + 1_000L
        CenterStateHolder.update { it.copy(rollCallInProgressForSpace = anchor.name) }
        app.eventLogRepository.add(LogCategory.ROLL_CALL, "离开【${anchor.name}】启动出门点名", "开启 ${verifySec}s 高频扫描复核必带随身物品...")

        rollCallJob?.cancel()
        rollCallJob = scope.launch {
            reconcileUnifiedBleScanner(currentSettings, BluetoothDeviceInspector.isBluetoothEnabled(this@BleCenterForegroundService), System.currentTimeMillis())
            delay(verifySec * 1000L)

            val doneNow = System.currentTimeMillis()
            val curSettings = currentSettings
            // If user walked back into this space anchor during verify window, abort roll-call silently
            if (spaceLastPresentMap[anchor.id] == true) {
                CenterStateHolder.update { it.copy(rollCallInProgressForSpace = null, lastRollCallSummary = "已返回【${anchor.name}】，取消出门点名") }
                return@launch
            }

            val closedCaseFresh = lastCaseSeenMs > 0L && (doneNow - lastCaseSeenMs) <= 18_000L
            val result = ItemGuardEngine.evaluateDepartureRollCall(
                departedSpaceName = anchor.name,
                requiredItems = curSettings.enabledTrackedItems(),
                itemMemories = itemMemories,
                includeClosedCase = curSettings.closedCaseIncludeInRollCall,
                closedCaseSeenRecently = closedCaseFresh,
                nowMs = doneNow,
                freshWindowMs = (verifySec * 1000L + 10_000L)
            )
            if (result.missingItemNames.isNotEmpty()) {
                val earbudsOn = BluetoothDeviceInspector.isAnyEarbudOrHeadsetAudioConnected(
                    this@BleCenterForegroundService,
                    CenterStateHolder.state.value.knownDevices
                )
                alarmEngine.triggerDepartureRollCallAlert(anchor.name, result.missingItemNames, curSettings, earbudsOn)
                CenterStateHolder.update {
                    it.copy(
                        rollCallInProgressForSpace = null,
                        lastRollCallSummary = "⚠️ 离开【${anchor.name}】缺少：${result.missingItemNames.joinToString("、")}"
                    )
                }
            } else {
                val msg = "离开【${anchor.name}】点名通过（${result.checkedItemNames.size} 件必带物品全在身）"
                app.eventLogRepository.add(LogCategory.ROLL_CALL, "出门点名全部在身", msg)
                CenterStateHolder.update { it.copy(rollCallInProgressForSpace = null, lastRollCallSummary = "✅ $msg") }
            }
        }
    }

    private fun executeSpaceWifiCommands(commands: List<SpaceWifiCommand>, settings: CenterSettings, now: Long) {
        for (cmd in commands) {
            when (cmd) {
                is SpaceWifiCommand.TurnWifiOn -> toggleWifiViaShizuku(true, cmd.reason, settings)
                is SpaceWifiCommand.TurnWifiOff -> toggleWifiViaShizuku(false, cmd.reason, settings)
                is SpaceWifiCommand.RequestConfirmRescan -> {
                    spaceRescanBoostUntilMs = now + 4_500L
                    scope.launch {
                        reconcileUnifiedBleScanner(currentSettings, true, System.currentTimeMillis())
                        delay(2_800L)
                        spaceWifiEngine.markConfirmRescanDone(System.currentTimeMillis())
                    }
                }
                is SpaceWifiCommand.TriggerWifiSelfHeal -> {
                    app.eventLogRepository.add(LogCategory.SPACE_WIFI, "触发 Wi-Fi 假死自愈", cmd.reason)
                    val preferred = settings.enabledWifiSpaceAnchors().firstOrNull { it.preferredWifiSsid.isNotBlank() }?.preferredWifiSsid.orEmpty()
                    expectedWifiToggleTarget = true
                    expectedWifiToggleUntilMs = System.currentTimeMillis() + 9_000L
                    val (ok, msg) = shizukuManager.reconnectWifi(preferred)
                    updateWifiSummary(if (ok) "Wi-Fi 假死自愈成功" else "Wi-Fi 自愈失败：$msg")
                }
                is SpaceWifiCommand.GuardBlocked -> {
                    app.eventLogRepository.add(LogCategory.SUPPRESSED, cmd.title, cmd.detail)
                    updateWifiSummary("${cmd.title} · ${cmd.detail}")
                }
            }
        }
    }

    private fun toggleWifiViaShizuku(enable: Boolean, reason: String, settings: CenterSettings) {
        expectedWifiToggleTarget = enable
        expectedWifiToggleUntilMs = System.currentTimeMillis() + 7_000L
        val (ok, msg) = shizukuManager.setWifiEnabled(enable)
        val actionText = if (enable) "静默开启 Wi-Fi" else "静默关闭 Wi-Fi"
        if (ok) {
            app.eventLogRepository.add(LogCategory.SPACE_WIFI, "$actionText 成功", reason)
            updateWifiSummary("$actionText · $reason")
            if (settings.notifyOnWifiSwitch) {
                CenterNotificationHelper.showSystemNotice(this, 18010, "BLE中心 · $actionText", reason)
            }
        } else {
            spaceWifiEngine.recordWifiSwitchFailedDueToShizuku(enable)
            app.eventLogRepository.add(LogCategory.SHIZUKU, "$actionText 失败（待 Shizuku 恢复自动补切）", msg)
            updateWifiSummary("$actionText 失败：$msg")
            val nowMs = System.currentTimeMillis()
            if (settings.notifyOnShizukuDrop && (nowMs - lastShizukuFailNoticeMs >= 10 * 60_000L)) {
                lastShizukuFailNoticeMs = nowMs
                CenterNotificationHelper.showSystemNotice(
                    this,
                    CenterNotificationHelper.NOTIF_ID_SHIZUKU_DROP,
                    "BLE中心 · ${actionText}失败（Shizuku 未就绪）",
                    "已识别空间变化，但当前 Shizuku 为「${shizukuManager.currentStatus.label}」。重启或授权 Shizuku 并打开一次 BLE中心 后将自动补切 Wi-Fi。"
                )
            }
        }
    }

    private fun updateWifiSummary(summary: String) {
        CenterStateHolder.update {
            it.copy(wifiLastActionSummary = summary, wifiLastActionTimeMs = System.currentTimeMillis())
        }
    }

    // ==================== Phone Anti-Lost Helpers ====================

    private fun handlePossibleWatchDisconnected(addr: String, device: BluetoothDevice) {
        val settings = currentSettings
        val watched = settings.monitorAllDevices || settings.watchedAddresses.any { it.equals(addr, ignoreCase = true) }
        if (!watched) return
        val name = BluetoothDeviceInspector.resolveDeviceName(this, device, settings.watchedNames)
        val activeSafeZones = CenterStateHolder.state.value.activeSafeZoneNames
        val currentSsid = CenterStateHolder.state.value.wifiConnectedSsid
        schedulePhoneDisconnectGrace(addr, name, settings, activeSafeZones, currentSsid)
    }

    private fun handlePossibleWatchReconnected(addr: String, device: BluetoothDevice) {
        val settings = currentSettings
        reconnectTimestampMs[addr] = System.currentTimeMillis()
        if (CenterStateHolder.state.value.countdownDeviceAddress == addr) cancelCountdown()
        if (settings.autoStopOnReconnect && alarmEngine.isAlarmActive() &&
            CenterStateHolder.state.value.activeAlarmDeviceAddress == addr
        ) {
            val name = BluetoothDeviceInspector.resolveDeviceName(this, device, settings.watchedNames)
            alarmEngine.stopAlarm(manualDismiss = false, reason = "$name 已重新连接")
            alarmEngine.playReconnectConfirmation(settings)
        }
    }

    private fun schedulePhoneDisconnectGrace(
        addr: String,
        name: String,
        settings: CenterSettings,
        activeSafeZones: List<String>,
        currentSsid: String?
    ) {
        if (alarmEngine.isAlarmActive()) return
        val decision = GuardRuleEvaluator.evaluatePhoneDisconnect(
            context = this,
            settings = settings,
            lastDismissedAtMs = alarmEngine.lastManualDismissMs,
            bluetoothAdapterEnabled = BluetoothDeviceInspector.isBluetoothEnabled(this),
            activeSafeZoneNames = activeSafeZones,
            wifiSsidOverride = currentSsid
        )
        if (decision is DisconnectDecision.Suppress) {
            app.eventLogRepository.add(LogCategory.SUPPRESSED, "拦截手表断连报警：$name", decision.reason)
            return
        }

        val graceSec = settings.gracePeriodSeconds.coerceIn(0, 60)
        countdownJob?.cancel()
        countdownJob = scope.launch {
            for (rem in graceSec downTo 1) {
                if (BluetoothDeviceInspector.isDeviceStillConnected(this@BleCenterForegroundService, addr)) {
                    cancelCountdown()
                    return@launch
                }
                CenterStateHolder.update {
                    it.copy(countdownDeviceAddress = addr, countdownDeviceName = name, countdownRemainingSec = rem)
                }
                delay(1_000L)
            }
            CenterStateHolder.update {
                it.copy(countdownDeviceAddress = null, countdownDeviceName = null, countdownRemainingSec = 0)
            }
            if (BluetoothDeviceInspector.isDeviceStillConnected(this@BleCenterForegroundService, addr)) return@launch

            val finalDecision = GuardRuleEvaluator.evaluatePhoneDisconnect(
                context = this@BleCenterForegroundService,
                settings = currentSettings,
                lastDismissedAtMs = alarmEngine.lastManualDismissMs,
                bluetoothAdapterEnabled = BluetoothDeviceInspector.isBluetoothEnabled(this@BleCenterForegroundService),
                activeSafeZoneNames = CenterStateHolder.state.value.activeSafeZoneNames,
                wifiSsidOverride = CenterStateHolder.state.value.wifiConnectedSsid
            )
            when (finalDecision) {
                is DisconnectDecision.Suppress -> app.eventLogRepository.add(LogCategory.SUPPRESSED, "断连宽限后拦截：$name", finalDecision.reason)
                is DisconnectDecision.GentleNotify -> {
                    alarmEngine.playGentleRssiWarning(currentSettings)
                    CenterNotificationHelper.showSystemNotice(this@BleCenterForegroundService, 18011, "⚠️ $name 已断开连接", finalDecision.reason)
                }
                DisconnectDecision.TriggerAlarm -> {
                    alarmEngine.triggerFullAlarm(addr, name, "与「$name」蓝牙断开超过 ${graceSec}s，疑似忘带手机！", currentSettings)
                }
            }
        }
    }

    private fun cancelCountdown() {
        countdownJob?.cancel()
        countdownJob = null
        CenterStateHolder.update {
            it.copy(countdownDeviceAddress = null, countdownDeviceName = null, countdownRemainingSec = 0)
        }
    }

    private fun handlePhoneRssiReading(reading: RssiReading) {
        val settings = currentSettings
        if (!settings.isEffectivelyActive() || !settings.enableRssiMonitor) return
        val now = reading.timestampMs
        val prev = rssiWeakTrackers[reading.address] ?: RssiWeakTrackerState()
        val isScan = reading.source == "BLE扫描" || reading.source == "BLE信标"
        val (next, outcome) = RssiAlarmStateTracker.evaluate(
            previous = prev,
            smoothedDbm = reading.smoothedDbm,
            thresholdDbm = settings.rssiThresholdDbm,
            hysteresisDbm = settings.rssiHysteresisDbm,
            holdSeconds = settings.rssiHoldSeconds,
            sampleIntervalSeconds = settings.rssiSampleIntervalSeconds,
            nowMs = now,
            isScanFallback = isScan
        )
        rssiWeakTrackers[reading.address] = next
        val devName = settings.watchedNames[reading.address] ?: settings.rssiBeaconNames[reading.address] ?: reading.address

        when (outcome) {
            is RssiEvaluationOutcome.Recovered -> {
                if (outcome.hadWarningOrDip) {
                    rssiEscalateJob?.cancel()
                    CenterStateHolder.update {
                        it.copy(rssiWarningDeviceAddress = null, rssiWarningDeviceName = null, rssiWarningDbm = null, rssiWarningStatusText = null)
                    }
                    if (settings.rssiAutoStopOnRecovery && alarmEngine.isAlarmActive() &&
                        CenterStateHolder.state.value.activeAlarmIsRssi &&
                        CenterStateHolder.state.value.activeAlarmDeviceAddress == reading.address
                    ) {
                        alarmEngine.stopAlarm(manualDismiss = false, reason = "信号恢复至 ${reading.smoothedDbm} dBm")
                        alarmEngine.playReconnectConfirmation(settings)
                    }
                }
            }
            is RssiEvaluationOutcome.Holding -> {
                CenterStateHolder.update {
                    it.copy(
                        rssiWarningDeviceAddress = reading.address,
                        rssiWarningDeviceName = devName,
                        rssiWarningDbm = reading.smoothedDbm,
                        rssiWarningStatusText = "弱信号持续 ${outcome.heldSeconds}/${outcome.requiredSeconds}s（${reading.smoothedDbm} dBm）"
                    )
                }
            }
            RssiEvaluationOutcome.Triggered -> {
                if (alarmEngine.isAlarmActive()) return
                if (settings.rssiRespectSuppressionRules) {
                    val decision = GuardRuleEvaluator.evaluatePhoneDisconnect(
                        context = this,
                        settings = settings,
                        lastDismissedAtMs = alarmEngine.lastManualDismissMs,
                        bluetoothAdapterEnabled = BluetoothDeviceInspector.isBluetoothEnabled(this),
                        activeSafeZoneNames = CenterStateHolder.state.value.activeSafeZoneNames,
                        wifiSsidOverride = CenterStateHolder.state.value.wifiConnectedSsid
                    )
                    if (decision is DisconnectDecision.Suppress) return
                }
                when (settings.rssiAlarmAction) {
                    RssiAlarmAction.FULL_ALARM -> {
                        alarmEngine.triggerFullAlarm(reading.address, devName, "蓝牙信号持续弱于 ${settings.rssiThresholdDbm} dBm（当前 ${reading.smoothedDbm} dBm）", settings, isRssiTrigger = true)
                    }
                    RssiAlarmAction.GENTLE_WARNING -> {
                        alarmEngine.playGentleRssiWarning(settings)
                        CenterNotificationHelper.showSystemNotice(this, 18012, "⚠️ $devName 信号过弱", "当前 ${reading.smoothedDbm} dBm，请留意手机位置")
                    }
                    RssiAlarmAction.TWO_STAGE_ESCALATE -> {
                        if (rssiEscalateJob?.isActive == true) return
                        alarmEngine.playGentleRssiWarning(settings)
                        val escalateStart = System.currentTimeMillis()
                        val escSec = settings.rssiEscalateAfterSeconds.coerceIn(5, 60)
                        rssiEscalateJob = scope.launch {
                            delay(escSec * 1000L)
                            val freshReading = phoneRssiMonitor.getLatestReading(reading.address)
                            if (RssiEscalationPolicy.shouldEscalateAtCountdownEnd(
                                    freshReading, escalateStart, System.currentTimeMillis(),
                                    currentSettings.rssiThresholdDbm, currentSettings.rssiSampleIntervalSeconds
                                )
                            ) {
                                alarmEngine.triggerFullAlarm(
                                    reading.address, devName,
                                    "弱信号持续 ${escSec}s 未恢复（${freshReading?.smoothedDbm} dBm），升级全功率警报！",
                                    currentSettings, isRssiTrigger = true
                                )
                            }
                        }
                    }
                }
            }
            else -> Unit
        }
    }

    private fun pollShizukuBluetoothBqr(
        targets: Map<String, String>,
        settings: CenterSettings,
        activeSafeZones: List<String>,
        currentSsid: String?,
        now: Long
    ) {
        val dump = shizukuManager.dumpBluetoothManager()
        if (dump.isBlank()) return
        val analysis = BluetoothDumpParser.analyze(dump, targets, nowMs = now, minBqrEventMs = reconnectTimestampMs)
        for ((addr, res) in analysis.perTarget) {
            res.discoveredBleAddresses.forEach { alias -> phoneRssiMonitor.registerDiscoveredBleAlias(addr, alias) }
            if (res.rssiDbm != null) {
                phoneRssiMonitor.injectExternalReading(addr, res.rssiDbm, "Shizuku底层")
            }
            if (res.approachLstoDetected && settings.enableShizukuLstoEarlyAlarm && !alarmEngine.isAlarmActive()) {
                val devName = targets[addr] ?: addr
                val decision = GuardRuleEvaluator.evaluatePhoneDisconnect(
                    this, settings, alarmEngine.lastManualDismissMs, true, activeSafeZones, currentSsid
                )
                if (decision is DisconnectDecision.TriggerAlarm) {
                    alarmEngine.triggerFullAlarm(addr, devName, "Shizuku 底层捕获 Approach LSTO 即将超时断连预警！", settings, isRssiTrigger = true)
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun pollClassicWatchSdpHeartbeats(
        connectedWatched: List<com.blecenter.app.data.BluetoothDeviceUiInfo>,
        settings: CenterSettings,
        activeSafeZones: List<String>,
        currentSsid: String?,
        now: Long
    ) {
        val intervalMs = settings.classicProbeIntervalSeconds.coerceIn(2, 15) * 1000L
        val bm = getSystemService(Context.BLUETOOTH_SERVICE) as? android.bluetooth.BluetoothManager ?: return
        val adapter = bm.adapter ?: return
        for (dev in connectedWatched) {
            if (dev.isGattConnected) continue
            val lastSent = sdpProbeSentAtMs[dev.address] ?: 0L
            if (lastSent > 0L && (now - lastSent) >= (intervalMs + 2_500L)) {
                val rtt = classicProbeRttMs[dev.address]
                if (rtt == null && sdpEverResponded[dev.address] == true) {
                    val misses = (sdpConsecutiveTimeouts[dev.address] ?: 0) + 1
                    sdpConsecutiveTimeouts[dev.address] = misses
                    if (misses >= 2 && !alarmEngine.isAlarmActive()) {
                        val decision = GuardRuleEvaluator.evaluatePhoneDisconnect(
                            this, settings, alarmEngine.lastManualDismissMs, true, activeSafeZones, currentSsid
                        )
                        if (decision is DisconnectDecision.TriggerAlarm) {
                            alarmEngine.triggerFullAlarm(dev.address, dev.name, "经典蓝牙主动心跳连续超时，疑似已远离手机！", settings, isRssiTrigger = true)
                        }
                    }
                }
            }
            if (now - lastSent >= intervalMs) {
                sdpProbeSentAtMs[dev.address] = now
                runCatching { adapter.getRemoteDevice(dev.address).fetchUuidsWithSdp() }
            }
        }
    }

    private fun evaluateBoundBeacons(
        settings: CenterSettings,
        activeSafeZones: List<String>,
        currentSsid: String?,
        now: Long
    ): List<BoundBeaconUiInfo> {
        val timeoutMs = settings.beaconLostTimeoutSeconds.coerceIn(10, 60) * 1000L
        return settings.rssiBeaconAddresses.map { rawAddr ->
            val addr = rawAddr.uppercase()
            val name = settings.rssiBeaconNames[addr] ?: "BLE信标 (${addr.takeLast(5)})"
            val reading = phoneRssiMonitor.getLatestReading(addr)
            val seenAt = lastBeaconSeenMs[addr] ?: 0L
            val active = seenAt > 0L && (now - seenAt) <= timeoutMs
            if (settings.enableBeaconLostAlarm && settings.isEffectivelyActive(now) &&
                beaconEverSeen[addr] == true && !active && !alarmEngine.isAlarmActive()
            ) {
                val decision = GuardRuleEvaluator.evaluatePhoneDisconnect(
                    this, settings, alarmEngine.lastManualDismissMs, true, activeSafeZones, currentSsid
                )
                if (decision is DisconnectDecision.TriggerAlarm) {
                    alarmEngine.triggerFullAlarm(addr, name, "随身测距信标「$name」失联超过 ${settings.beaconLostTimeoutSeconds}s！", settings, isRssiTrigger = true)
                }
            }
            BoundBeaconUiInfo(addr, name, reading?.smoothedDbm, reading?.source, seenAt, active)
        }
    }

    // ==================== Earbud Case Guard ====================

    private fun evaluateEarbudCaseGuard(
        settings: CenterSettings,
        knownDevices: List<com.blecenter.app.data.BluetoothDeviceUiInfo>,
        btEnabled: Boolean,
        activeSafeZonePrimary: String?,
        currentSsid: String?,
        now: Long
    ): CaseGuardRuntimeUi {
        val triggerSet = settings.caseTriggerEarbudAddresses.map { it.uppercase() }.toSet()
        val connectedTrigger = knownDevices.firstOrNull { it.isConnected && triggerSet.contains(it.address.uppercase()) }

        if (connectedTrigger != null) {
            if (activeEarbudAddr != connectedTrigger.address) {
                activeEarbudAddr = connectedTrigger.address
                activeEarbudName = connectedTrigger.name
                earbudConnectedAtMs = now
                caseDismissedForSession = false
                caseMissingSinceMs = 0L
            }
        } else if (activeEarbudAddr != null) {
            activeEarbudAddr = null
            activeEarbudName = null
            caseDismissedForSession = false
            caseMissingSinceMs = 0L
        }

        motionTracker.setActive(settings.caseMotionAntiFalseAlarm && (settings.enableCaseGuard || settings.enableClosedCaseGuard))
        val movedRecently = motionTracker.hasMovedRecently(now)

        val suppressedReason = buildCaseSuppression(settings, activeEarbudAddr != null, activeSafeZonePrimary, currentSsid, now)
        val decision = if (activeEarbudAddr != null) {
            EarbudCaseDiffLogic.evaluateWearingTick(
                settings = settings,
                bluetoothEnabled = btEnabled,
                suppressedReason = suppressedReason,
                activeEarbudAddress = activeEarbudAddr,
                activeEarbudName = activeEarbudName,
                earbudConnectedAtMs = earbudConnectedAtMs,
                dismissedForSession = caseDismissedForSession,
                lastCaseSeenMs = lastCaseSeenMs,
                lastCaseStrongMs = lastCaseStrongMs,
                smoothedCaseRssi = caseSmoothedRssi,
                caseSignalSource = caseSignalSource,
                prevMissingSinceMs = caseMissingSinceMs,
                lastAlertMs = caseLastAlertMs,
                nowMs = now,
                phoneMovedRecently = movedRecently
            )
        } else {
            EarbudCaseDiffLogic.evaluateClosedCaseTick(
                settings = settings,
                bluetoothEnabled = btEnabled,
                suppressedReason = suppressedReason,
                activeSafeZoneName = activeSafeZonePrimary,
                hasBeenSeenNear = closedCaseSeenNear,
                dismissedForSession = caseDismissedForSession,
                lastCaseSeenMs = lastCaseSeenMs,
                smoothedCaseRssi = caseSmoothedRssi,
                caseSignalSource = caseSignalSource,
                prevMissingSinceMs = caseMissingSinceMs,
                lastAlertMs = caseLastAlertMs,
                nowMs = now,
                phoneMovedRecently = movedRecently
            )
        }

        caseMissingSinceMs = decision.missingSinceMs
        caseNeedsBoostScan = decision.shouldBoostScan
        if (decision.shouldTriggerAlert) {
            caseLastAlertMs = now
            if (activeEarbudAddr != null) {
                alarmEngine.triggerEarbudCaseReminder(activeEarbudName ?: "无线耳机", decision.statusDetail, settings)
            } else {
                alarmEngine.triggerClosedCaseReminder(decision.statusDetail, settings)
            }
        }

        val prevUi = CenterStateHolder.state.value.caseGuard
        return prevUi.copy(
            phase = decision.phase,
            activeEarbudName = activeEarbudName,
            activeEarbudAddress = activeEarbudAddr,
            caseRssiDbm = if (now - lastCaseSeenMs <= 30_000L) caseSmoothedRssi else null,
            caseSignalSource = caseSignalSource,
            caseLastSeenMs = lastCaseSeenMs,
            statusDetail = decision.statusDetail,
            probeStep = probeStep,
            probeNearPacketTotal = probeNearSamples.size,
            probeFarPacketTotal = probeFarSamples.size
        )
    }

    private fun buildCaseSuppression(
        settings: CenterSettings,
        isWearingMode: Boolean,
        activeSafeZonePrimary: String?,
        currentSsid: String?,
        now: Long
    ): String? {
        if (settings.respectSystemSleepDnd && SystemContextHelper.isSystemSleepOrDndActive(this)) return "系统睡眠/勿扰模式"
        if (settings.enableQuietHours && SystemContextHelper.isWithinQuietHours(settings.quietStartMinutes, settings.quietEndMinutes, now)) return "夜间免打扰时段"
        if (isWearingMode && settings.caseExemptInSafeZone && !activeSafeZonePrimary.isNullOrBlank()) return "安全空间「$activeSafeZonePrimary」豁免"
        val skipWifi = if (isWearingMode) settings.caseSkipOnTrustedWifi else settings.closedCaseSkipOnTrustedWifi
        if (skipWifi && settings.trustedWifiSsids.isNotEmpty() && !currentSsid.isNullOrBlank() &&
            settings.trustedWifiSsids.any { it.equals(currentSsid, ignoreCase = true) }
        ) return "可信 Wi-Fi「$currentSsid」"
        return null
    }

    // ==================== Generic Tracked Personal Items ====================

    private fun buildItemGlobalSuppression(settings: CenterSettings, currentSsid: String?, now: Long): String? {
        if (settings.ignoreAirplaneMode && SystemContextHelper.isAirplaneModeOn(this)) return "飞行模式"
        if (settings.respectSystemSleepDnd && SystemContextHelper.isSystemSleepOrDndActive(this)) return "系统睡眠/勿扰模式"
        if (settings.enableQuietHours && SystemContextHelper.isWithinQuietHours(settings.quietStartMinutes, settings.quietEndMinutes, now)) return "夜间免打扰时段"
        return null
    }

    private fun evaluateTrackedItems(
        settings: CenterSettings,
        btEnabled: Boolean,
        globalSuppressedReason: String?,
        activeSafeZonePrimary: String?,
        earbudsAudioConnected: Boolean,
        now: Long
    ): List<LiveTrackedItemStatus> {
        var anyNeedsBoost = false
        val list = settings.trackedItems.map { item ->
            val mem = itemMemories[item.id] ?: ItemRuntimeMemory(
                lastSeenMs = item.lastSeenAtMs,
                lastSeenSpaceName = item.lastSeenSpaceName
            )
            val decision = ItemGuardEngine.evaluateItemTick(
                item = item,
                settings = settings,
                memory = mem,
                bluetoothEnabled = btEnabled,
                globalSuppressedReason = globalSuppressedReason,
                activeSafeZoneName = activeSafeZonePrimary,
                nowMs = now
            )
            itemMemories[item.id] = decision.updatedMemory
            if (decision.shouldBoostScan) anyNeedsBoost = true
            if (decision.shouldTriggerAlert) {
                alarmEngine.triggerTrackedItemReminder(item, decision.detail, settings, earbudsAudioConnected)
            }
            val freshRssi = if (decision.updatedMemory.lastSeenMs > 0L && (now - decision.updatedMemory.lastSeenMs) <= 25_000L) {
                decision.updatedMemory.smoothedRssi
            } else null
            val estMeters = freshRssi?.let { BleProtocolParser.estimateDistanceMeters(it, item.calibratedTxPower) }
            LiveTrackedItemStatus(
                itemId = item.id,
                name = item.name,
                category = item.category,
                protocol = item.protocol,
                phase = decision.phase,
                rssiDbm = freshRssi,
                estimatedMeters = estMeters,
                batteryPercent = decision.updatedMemory.batteryPercent,
                batteryMv = decision.updatedMemory.batteryMv,
                temperatureC = decision.updatedMemory.temperatureC,
                lastSeenMs = decision.updatedMemory.lastSeenMs,
                lastSeenSpaceName = decision.updatedMemory.lastSeenSpaceName,
                detail = decision.detail
            )
        }
        itemNeedsBoostScan = anyNeedsBoost
        return list
    }

    // ==================== Unified BLE Scanner Arbitration ====================

    private fun reconcileUnifiedBleScanner(settings: CenterSettings, btEnabled: Boolean, now: Long) {
        if (!btEnabled) {
            unifiedScanner.stop()
            return
        }
        val activeRadar = radarTarget
        val isProbingCase = probeStep == CaseProbeStep.SCANNING_NEAR || probeStep == CaseProbeStep.SCANNING_FAR
        val unfiltered = nearbyDiscoveryActive || isProbingCase

        val caseWearingActive = settings.enableCaseGuard && activeEarbudAddr != null && settings.hasAnyCaseTargetBound()
        val caseClosedActive = settings.enableClosedCaseGuard && activeEarbudAddr == null && settings.hasClosedCaseTargetBound()

        val hasAnyBleConsumer = settings.enabledSpaceAnchors().any {
            it.protocol in setOf(BeaconProtocolType.IBEACON, BeaconProtocolType.BLUEANCHOR_UUID, BeaconProtocolType.EDDYSTONE_UID, BeaconProtocolType.FIXED_MAC_BLE)
        } || settings.enabledTrackedItems().isNotEmpty() ||
            (settings.enableRssiMonitor && settings.rssiBeaconAddresses.isNotEmpty()) ||
            caseWearingActive || caseClosedActive || activeRadar != null || unfiltered

        val desiredTier = when {
            !hasAnyBleConsumer -> UnifiedScanTier.STOPPED
            unfiltered || activeRadar != null -> UnifiedScanTier.LOW_LATENCY
            now < spaceRescanBoostUntilMs || now < rollCallBoostUntilMs || caseNeedsBoostScan || itemNeedsBoostScan -> UnifiedScanTier.BALANCED
            else -> UnifiedScanTier.LOW_POWER
        }

        val extraMacs = buildSet {
            addAll(phoneRssiMonitor.allTrackedBleMacs())
            if (activeRadar != null && activeRadar.macAddress.isNotBlank()) add(activeRadar.macAddress)
        }

        unifiedScanner.sync(
            settings = settings,
            desiredTier = desiredTier,
            unfilteredDiscovery = unfiltered,
            extraMacs = extraMacs,
            caseGuardActive = caseWearingActive,
            closedCaseActive = caseClosedActive
        )
    }

    // ==================== Proximity Radar ====================

    private fun updateRadarPacket(target: RadarTarget, packet: ParsedBlePacket) {
        val smoothed = radarSmoother.push(packet.rssiDbm, RssiSmoothingMode.FAST, packet.timestampMs)
        synchronized(radarHistory) {
            if (radarHistory.size >= 36) radarHistory.removeFirst()
            radarHistory.addLast(smoothed)
        }
        val meters = BleProtocolParser.estimateDistanceMeters(smoothed, target.calibratedTxPower)
        val (label, progress) = BleProtocolParser.proximityTierLabel(smoothed, target.calibratedTxPower)
        val tlm = packet.eddystoneTlm ?: unifiedScanner.getCachedTelemetry(packet.address)

        CenterStateHolder.update { state ->
            val prev = state.radar
            state.copy(
                radar = prev.copy(
                    activeTarget = target,
                    liveRssiDbm = packet.rssiDbm,
                    smoothedRssiDbm = smoothed,
                    estimatedMeters = meters,
                    proximityLabel = label,
                    proximityProgress = progress,
                    rssiHistory = synchronized(radarHistory) { radarHistory.toList() },
                    packetCount = prev.packetCount + 1,
                    lastPacketMs = packet.timestampMs,
                    batteryPercent = tlm?.batteryPercent ?: prev.batteryPercent,
                    batteryMv = tlm?.batteryMv ?: prev.batteryMv,
                    temperatureC = tlm?.temperatureC ?: prev.temperatureC,
                    soundFeedbackEnabled = radarSoundEnabled,
                    hapticFeedbackEnabled = radarHapticEnabled
                )
            )
        }
    }

    private fun openProximityRadar(target: RadarTarget) {
        radarTarget = target
        radarSmoother.reset()
        synchronized(radarHistory) { radarHistory.clear() }
        CenterStateHolder.update {
            it.copy(
                radar = RadarLiveState(
                    activeTarget = target,
                    soundFeedbackEnabled = radarSoundEnabled,
                    hapticFeedbackEnabled = radarHapticEnabled
                )
            )
        }
        reconcileUnifiedBleScanner(currentSettings, BluetoothDeviceInspector.isBluetoothEnabled(this), System.currentTimeMillis())

        radarPulseJob?.cancel()
        radarPulseJob = scope.launch {
            while (isActive && radarTarget != null) {
                val r = CenterStateHolder.state.value.radar
                val fresh = r.lastPacketMs > 0L && (System.currentTimeMillis() - r.lastPacketMs) <= 6_000L
                if (fresh && (radarSoundEnabled || radarHapticEnabled)) {
                    alarmEngine.playRadarPulse(r.proximityProgress, radarSoundEnabled, radarHapticEnabled)
                    val intervalMs = (1_350L - (r.proximityProgress * 1_000L).toLong()).coerceIn(280L, 1_350L)
                    delay(intervalMs)
                } else {
                    delay(450L)
                }
            }
        }
    }

    private fun closeProximityRadar() {
        radarTarget = null
        radarPulseJob?.cancel()
        radarPulseJob = null
        CenterStateHolder.update { it.copy(radar = RadarLiveState()) }
        reconcileUnifiedBleScanner(currentSettings, BluetoothDeviceInspector.isBluetoothEnabled(this), System.currentTimeMillis())
    }

    // ==================== 2-Step Earbud Case Diff Probe ====================

    private fun startCaseDiffProbe(isNear: Boolean) {
        probeJob?.cancel()
        if (isNear) {
            probeNearSamples.clear()
            probeFarSamples.clear()
            probeStep = CaseProbeStep.SCANNING_NEAR
        } else {
            probeFarSamples.clear()
            probeStep = CaseProbeStep.SCANNING_FAR
        }
        reconcileUnifiedBleScanner(currentSettings, BluetoothDeviceInspector.isBluetoothEnabled(this), System.currentTimeMillis())

        probeJob = scope.launch {
            for (rem in 10 downTo 1) {
                CenterStateHolder.update { s ->
                    s.copy(
                        caseGuard = s.caseGuard.copy(
                            probeStep = probeStep,
                            probeRemainingSec = rem,
                            probeNearPacketTotal = probeNearSamples.size,
                            probeFarPacketTotal = probeFarSamples.size
                        )
                    )
                }
                delay(1_000L)
            }
            if (isNear) {
                probeStep = CaseProbeStep.NEAR_CAPTURED
                CenterStateHolder.update { s ->
                    s.copy(caseGuard = s.caseGuard.copy(probeStep = probeStep, probeRemainingSec = 0))
                }
            } else {
                val excluded = currentSettings.watchedAddresses + currentSettings.caseTriggerEarbudAddresses
                val diff = EarbudCaseDiffLogic.computeDiff(probeNearSamples.toList(), probeFarSamples.toList(), excluded)
                probeStep = CaseProbeStep.DIFF_READY
                CenterStateHolder.update { s ->
                    s.copy(
                        caseGuard = s.caseGuard.copy(
                            probeStep = probeStep,
                            probeRemainingSec = 0,
                            probeSummary = diff.summary,
                            probeCandidates = diff.candidates
                        )
                    )
                }
            }
            reconcileUnifiedBleScanner(currentSettings, BluetoothDeviceInspector.isBluetoothEnabled(this@BleCenterForegroundService), System.currentTimeMillis())
        }
    }

    // ==================== Action Callbacks & Lifecycle ====================

    private fun registerActionCallbacks() {
        CenterStateHolder.onTriggerTestAlarm = {
            alarmEngine.triggerFullAlarm("TEST", "测试警报设备", "用户手动触发 5 秒锁屏防丢测试", currentSettings, isTest = true)
        }
        CenterStateHolder.onStopAlarm = { alarmEngine.stopAlarm(manualDismiss = true) }
        CenterStateHolder.onCancelCountdown = { cancelCountdown() }
        CenterStateHolder.onRefreshDevices = { scope.launch { runCatching { tickAllSubsystems() } } }
        CenterStateHolder.onForceReprobeRssi = { phoneRssiMonitor.forceReprobe() }
        CenterStateHolder.onStartNearbyBleDiscovery = {
            nearbyDiscoveryActive = true
            unifiedScanner.clearDiscoveredCache()
            CenterStateHolder.update { it.copy(isScanningNearbyBle = true) }
            reconcileUnifiedBleScanner(currentSettings, BluetoothDeviceInspector.isBluetoothEnabled(this), System.currentTimeMillis())
            nearbyDiscoveryJob?.cancel()
            nearbyDiscoveryJob = scope.launch {
                delay(12_000L)
                nearbyDiscoveryActive = false
                CenterStateHolder.update { it.copy(isScanningNearbyBle = false, discoveredBeacons = unifiedScanner.getRecentDiscoveredBeacons()) }
                reconcileUnifiedBleScanner(currentSettings, BluetoothDeviceInspector.isBluetoothEnabled(this@BleCenterForegroundService), System.currentTimeMillis())
            }
        }
        CenterStateHolder.onStopNearbyBleDiscovery = {
            nearbyDiscoveryJob?.cancel()
            nearbyDiscoveryActive = false
            CenterStateHolder.update { it.copy(isScanningNearbyBle = false) }
            reconcileUnifiedBleScanner(currentSettings, BluetoothDeviceInspector.isBluetoothEnabled(this), System.currentTimeMillis())
        }
        CenterStateHolder.onBindShizukuNow = { shizukuManager.requestPermissionOrBind() }
        CenterStateHolder.onRefreshShizukuStatus = { shizukuManager.refreshStatus() }
        CenterStateHolder.onDiagnoseBluetoothStack = {
            scope.launch {
                CenterStateHolder.update { it.copy(isRunningShizukuDiagnostic = true) }
                val targets = currentSettings.watchedAddresses.associateWith { addr ->
                    currentSettings.watchedNames[addr] ?: addr
                }
                val dump = shizukuManager.dumpBluetoothManager()
                val summary = if (dump.isBlank()) {
                    "无法读取蓝牙栈日志，请确认 Shizuku 已启动并完成授权绑定。"
                } else if (targets.isEmpty()) {
                    "已成功连通 Shizuku 蓝牙底层（读取 ${dump.length} 字符），请先在「随身 → 手机防丢」勾选监控手表。"
                } else {
                    BluetoothDumpParser.analyze(dump, targets).diagnosticSummary
                }
                CenterStateHolder.update { it.copy(isRunningShizukuDiagnostic = false, shizukuDiagnosticSummary = summary) }
            }
        }
        CenterStateHolder.onTestWifiSwitch = { enable ->
            scope.launch { toggleWifiViaShizuku(enable, "应用内一键测试", currentSettings) }
        }
        CenterStateHolder.onForceSpaceProbeNow = {
            spaceRescanBoostUntilMs = System.currentTimeMillis() + 5_000L
            scope.launch { runCatching { tickAllSubsystems() } }
        }
        CenterStateHolder.onClearWifiCooldown = {
            spaceWifiEngine.clearManualOverride()
            CenterStateHolder.update { it.copy(wifiManualOverrideUntilMs = 0L) }
            scope.launch { runCatching { tickAllSubsystems() } }
        }
        CenterStateHolder.onTriggerDepartureRollCallNow = {
            val anchor = currentSettings.enabledSpaceAnchors().firstOrNull { it.triggerDepartureRollCall }
                ?: SpaceAnchor(id = "manual", name = "手动点名", triggerDepartureRollCall = true)
            lastRollCallTriggeredAtBySpace.remove(anchor.id)
            scheduleDepartureRollCall(anchor, currentSettings)
        }
        CenterStateHolder.onStartCaseProbeNear = { startCaseDiffProbe(isNear = true) }
        CenterStateHolder.onStartCaseProbeFar = { startCaseDiffProbe(isNear = false) }
        CenterStateHolder.onCancelCaseProbe = {
            probeJob?.cancel()
            probeStep = CaseProbeStep.IDLE
            CenterStateHolder.update { s -> s.copy(caseGuard = s.caseGuard.copy(probeStep = CaseProbeStep.IDLE, probeRemainingSec = 0)) }
            reconcileUnifiedBleScanner(currentSettings, BluetoothDeviceInspector.isBluetoothEnabled(this), System.currentTimeMillis())
        }
        CenterStateHolder.onTestCaseAlert = {
            alarmEngine.triggerEarbudCaseReminder("测试蓝牙耳机", "耳机盒遗落语音提醒试听", currentSettings, isTest = true)
        }
        CenterStateHolder.onTestClosedCaseAlert = {
            alarmEngine.triggerClosedCaseReminder("合盖整盒防丢提醒试听", currentSettings, isTest = true)
        }
        CenterStateHolder.onDismissCaseAlertSession = {
            caseDismissedForSession = true
            alarmEngine.stopGuidanceReminder(cancelNotification = true)
            app.eventLogRepository.add(LogCategory.CASE_GUARD, "已忽略本次耳机盒提醒", "重新佩戴或耳机盒靠近后自动恢复")
        }
        CenterStateHolder.onDismissItemAlertSession = { itemId ->
            itemMemories.compute(itemId) { _, prev -> (prev ?: ItemRuntimeMemory()).copy(dismissedForSession = true) }
            app.eventLogRepository.add(LogCategory.ITEM_GUARD, "已忽略本次随身物品提醒", itemId)
        }
        CenterStateHolder.onOpenProximityRadar = { target -> openProximityRadar(target) }
        CenterStateHolder.onCloseProximityRadar = { closeProximityRadar() }
        CenterStateHolder.onUpdateRadarConfig = { txPower, sound, haptic ->
            radarSoundEnabled = sound
            radarHapticEnabled = haptic
            radarTarget = radarTarget?.copy(calibratedTxPower = txPower)
            CenterStateHolder.update { s ->
                s.copy(
                    radar = s.radar.copy(
                        activeTarget = radarTarget,
                        soundFeedbackEnabled = sound,
                        hapticFeedbackEnabled = haptic
                    )
                )
            }
        }
    }

    private fun handleShizukuStatusChanged(status: ShizukuStatus) {
        CenterStateHolder.update { it.copy(shizukuStatus = status) }
        if (status == ShizukuStatus.BOUND) {
            lastShizukuFailNoticeMs = 0L
            CenterNotificationHelper.cancelSystemNotice(this, CenterNotificationHelper.NOTIF_ID_SHIZUKU_DROP)
            app.eventLogRepository.add(LogCategory.SHIZUKU, "Shizuku 统一子进程已就绪", "Wi-Fi 静默控网 + 蓝牙底层 BQR 通道已连通")
            prevShizukuBound = true
            scope.launch { runCatching { tickAllSubsystems() } }
        } else if (prevShizukuBound && currentSettings.notifyOnShizukuDrop) {
            prevShizukuBound = false
            app.eventLogRepository.add(LogCategory.SHIZUKU, "Shizuku 连接断开", status.label)
            CenterNotificationHelper.showSystemNotice(
                this,
                CenterNotificationHelper.NOTIF_ID_SHIZUKU_DROP,
                "BLE中心 · Shizuku 通道已断开",
                "静默开关 Wi-Fi 与底层 BQR 预警暂不可用，请打开 Shizuku 一键重启。"
            )
        }
    }

    private fun applySettingsSideEffects(settings: CenterSettings) {
        KeepAliveWatchdog.scheduleAll(this, settings.watchdogIntervalMinutes, settings.enableWatchdogAlarm)
        if (settings.enableSilentAudioKeepAlive && settings.isArmed && !alarmEngine.isAlarmActive()) {
            silentAudio.start()
        } else {
            silentAudio.stop()
        }
        if (settings.snoozeUntilMs > System.currentTimeMillis()) {
            KeepAliveWatchdog.scheduleSnoozeResume(this, settings.snoozeUntilMs)
        }
    }

    private fun updateUnifiedForegroundNotification(
        settings: CenterSettings,
        connectedWatchedCount: Int,
        totalWatchedCount: Int,
        activeSpaceNames: List<String>,
        wifiDecisionState: SpacePresenceState,
        wifiEnabled: Boolean,
        shizukuStatus: ShizukuStatus,
        itemStatuses: List<LiveTrackedItemStatus>,
        casePhase: CaseGuardPhase
    ) {
        val hasAlarm = alarmEngine.isAlarmActive()
        val hasCountdown = CenterStateHolder.state.value.countdownRemainingSec > 0
        val title = when {
            hasAlarm -> "⚠️ BLE中心 · 防丢警报触发中！"
            hasCountdown -> "⏳ BLE中心 · 断连确认倒计时 ${CenterStateHolder.state.value.countdownRemainingSec}s"
            !settings.isArmed -> "BLE中心 · 全局守护已暂停"
            settings.isSnoozed() -> "BLE中心 · 临时小睡暂停中"
            else -> "BLE中心 · 统一守护运行中"
        }
        val spaceLabel = if (activeSpaceNames.isNotEmpty()) "在【${activeSpaceNames.first()}】" else wifiDecisionState.label
        val needsShizuku = (settings.enableSpaceWifiControl && settings.enabledWifiSpaceAnchors().isNotEmpty()) ||
            (settings.enableRssiMonitor && settings.enableRssiShizukuChannel)
        val shizukuWarnTag = if (needsShizuku && shizukuStatus != ShizukuStatus.BOUND) {
            if (shizukuStatus == ShizukuStatus.UNAUTHORIZED) " · Shizuku待授权" else " · Shizuku未连"
        } else ""
        val nearItems = itemStatuses.count { it.phase == com.blecenter.app.data.ItemGuardPhase.PROTECTED_NEAR }
        val body = buildString {
            append("手机:$connectedWatchedCount/$totalWatchedCount")
            append(" · 空间:$spaceLabel(Wi-Fi:${if (wifiEnabled) "开" else "关"}$shizukuWarnTag)")
            if (itemStatuses.isNotEmpty()) append(" · 物品:${nearItems}/${itemStatuses.size}在身")
            if (casePhase != CaseGuardPhase.DISABLED) append(" · 耳机盒:${casePhase.label}")
        }
        val flags = (if (settings.isArmed) 1 else 0) or
            (if (hasAlarm) 2 else 0) or
            (if (hasCountdown) 4 else 0) or
            (shizukuStatus.ordinal shl 4)
        if (title == lastNotifTitle && body == lastNotifBody && flags == lastNotifFlags) return

        lastNotifTitle = title
        lastNotifBody = body
        lastNotifFlags = flags
        val notif = CenterNotificationHelper.buildForegroundNotification(this, title, body, settings.isArmed, hasAlarm, hasCountdown)
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        nm?.notify(CenterNotificationHelper.NOTIF_ID_FOREGROUND, notif)
    }

    private fun startForegroundSafely(title: String, body: String) {
        val notif = CenterNotificationHelper.buildForegroundNotification(this, title, body, true, false, false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val type = if (SystemContextHelper.hasBluetoothPermissions(this)) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            }
            runCatching { startForeground(CenterNotificationHelper.NOTIF_ID_FOREGROUND, notif, type) }
                .onFailure {
                    runCatching { startForeground(CenterNotificationHelper.NOTIF_ID_FOREGROUND, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) }
                }
        } else {
            startForeground(CenterNotificationHelper.NOTIF_ID_FOREGROUND, notif)
        }
    }

    private fun registerReceivers() {
        if (receiversRegistered) return
        val filter = IntentFilter().apply {
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECT_REQUESTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            addAction(BluetoothDevice.ACTION_UUID)
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(WifiManager.WIFI_STATE_CHANGED_ACTION)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        ContextCompat.registerReceiver(this, systemBroadcastReceiver, filter, ContextCompat.RECEIVER_EXPORTED)
        receiversRegistered = true
    }

    private fun unregisterReceivers() {
        if (!receiversRegistered) return
        runCatching { unregisterReceiver(systemBroadcastReceiver) }
        receiversRegistered = false
    }

    private fun getParcelableDevice(intent: Intent): BluetoothDevice? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        }
    }

    companion object {
        private const val EXTRA_START_REASON = "extra_start_reason"

        fun startOrEnsureRunning(context: Context, reason: String? = null) {
            val intent = Intent(context, BleCenterForegroundService::class.java).apply {
                if (!reason.isNullOrBlank()) putExtra(EXTRA_START_REASON, reason)
            }
            runCatching { ContextCompat.startForegroundService(context, intent) }
        }
    }
}
