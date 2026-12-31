package com.blecenter.app

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.BluetoothSearching
import androidx.compose.material.icons.rounded.HomeWork
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import com.blecenter.app.data.CenterSettings
import com.blecenter.app.data.CenterStateHolder
import com.blecenter.app.data.SpaceAnchor
import com.blecenter.app.data.TrackedItem
import com.blecenter.app.service.BleCenterForegroundService
import com.blecenter.app.service.KeepAliveWatchdog
import com.blecenter.app.ui.radar.ProximityRadarSheet
import com.blecenter.app.ui.screens.AlertRulesScreen
import com.blecenter.app.ui.screens.HubOverviewScreen
import com.blecenter.app.ui.screens.PersonalGuardScreen
import com.blecenter.app.ui.screens.SpaceAnchorEditorSheet
import com.blecenter.app.ui.screens.SpaceAnchorScreen
import com.blecenter.app.ui.screens.SystemLogScreen
import com.blecenter.app.ui.screens.TrackedItemEditorSheet
import com.blecenter.app.ui.theme.BleCenterTheme
import kotlinx.coroutines.launch

private data class NavTab(val label: String, val icon: ImageVector)

class MainActivity : ComponentActivity() {

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        BleCenterForegroundService.startOrEnsureRunning(this, "权限更新后重启巡检")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        BleCenterForegroundService.startOrEnsureRunning(this, "打开主界面")
        val app = application as BleCenterApp

        setContent {
            BleCenterTheme {
                BleCenterMainApp(
                    app = app,
                    onRequestPermissions = { requestEssentialRuntimePermissions() }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        CenterStateHolder.onRefreshShizukuStatus?.invoke()
    }

    private fun requestEssentialRuntimePermissions() {
        val perms = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            perms += Manifest.permission.BLUETOOTH_CONNECT
            perms += Manifest.permission.BLUETOOTH_SCAN
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms += Manifest.permission.POST_NOTIFICATIONS
        }
        perms += Manifest.permission.READ_PHONE_STATE
        perms += Manifest.permission.ACCESS_FINE_LOCATION
        permissionLauncher.launch(perms.toTypedArray())
    }
}

@Composable
private fun BleCenterMainApp(
    app: BleCenterApp,
    onRequestPermissions: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val settings by app.settingsRepository.settingsFlow.collectAsState(initial = CenterSettings())
    val runtime by CenterStateHolder.state.collectAsState()
    val logs by app.eventLogRepository.logs.collectAsState()

    var currentTab by rememberSaveable { mutableIntStateOf(0) }
    var editingItem by remember { mutableStateOf<TrackedItem?>(null) }
    var showItemEditor by remember { mutableStateOf(false) }
    var editingAnchor by remember { mutableStateOf<SpaceAnchor?>(null) }
    var showAnchorEditor by remember { mutableStateOf(false) }

    val tabs = remember {
        listOf(
            NavTab("中枢", Icons.Rounded.Radar),
            NavTab("随身", Icons.AutoMirrored.Rounded.BluetoothSearching),
            NavTab("空间", Icons.Rounded.HomeWork),
            NavTab("警报", Icons.Rounded.NotificationsActive),
            NavTab("系统", Icons.Rounded.Tune)
        )
    }

    val updateSettings: ((CenterSettings) -> CenterSettings) -> Unit = { transform ->
        scope.launch { app.settingsRepository.update(transform) }
    }

    Scaffold(
        bottomBar = {
            NavigationBar {
                tabs.forEachIndexed { idx, tab ->
                    NavigationBarItem(
                        selected = currentTab == idx,
                        onClick = { currentTab = idx },
                        icon = { Icon(tab.icon, contentDescription = tab.label) },
                        label = { Text(tab.label) }
                    )
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when (currentTab) {
                0 -> HubOverviewScreen(
                    settings = settings,
                    runtime = runtime,
                    onToggleArmed = { armed -> updateSettings { it.copy(isArmed = armed, snoozeUntilMs = 0L) } },
                    onSnooze30Min = {
                        val until = System.currentTimeMillis() + 30 * 60_000L
                        updateSettings { it.copy(snoozeUntilMs = until) }
                        KeepAliveWatchdog.scheduleSnoozeResume(app, until)
                    },
                    onCancelSnooze = { updateSettings { it.copy(snoozeUntilMs = 0L) } },
                    onStopAlarm = { CenterStateHolder.onStopAlarm?.invoke() },
                    onTriggerTestAlarm = { CenterStateHolder.onTriggerTestAlarm?.invoke() },
                    onRefreshNow = {
                        CenterStateHolder.onForceSpaceProbeNow?.invoke()
                        CenterStateHolder.onRefreshDevices?.invoke()
                    },
                    onOpenRadar = { target -> CenterStateHolder.onOpenProximityRadar?.invoke(target) },
                    onJumpToTab = { currentTab = it }
                )

                1 -> PersonalGuardScreen(
                    settings = settings,
                    runtime = runtime,
                    onUpdateSettings = updateSettings,
                    onOpenItemEditor = { item ->
                        editingItem = item
                        showItemEditor = true
                    },
                    onDeleteItem = { id ->
                        updateSettings { s -> s.copy(trackedItems = s.trackedItems.filterNot { it.id == id }) }
                    },
                    onDismissItemSession = { id -> CenterStateHolder.onDismissItemAlertSession?.invoke(id) },
                    onOpenRadar = { target -> CenterStateHolder.onOpenProximityRadar?.invoke(target) },
                    onStartNearbyScan = { CenterStateHolder.onStartNearbyBleDiscovery?.invoke() },
                    onStopNearbyScan = { CenterStateHolder.onStopNearbyBleDiscovery?.invoke() },
                    onDiagnoseBluetoothStack = { CenterStateHolder.onDiagnoseBluetoothStack?.invoke() },
                    onForceReprobeRssi = { CenterStateHolder.onForceReprobeRssi?.invoke() },
                    onStartCaseProbeNear = { CenterStateHolder.onStartCaseProbeNear?.invoke() },
                    onStartCaseProbeFar = { CenterStateHolder.onStartCaseProbeFar?.invoke() },
                    onCancelCaseProbe = { CenterStateHolder.onCancelCaseProbe?.invoke() },
                    onTestCaseAlert = { CenterStateHolder.onTestCaseAlert?.invoke() },
                    onTestClosedCaseAlert = { CenterStateHolder.onTestClosedCaseAlert?.invoke() }
                )

                2 -> SpaceAnchorScreen(
                    settings = settings,
                    runtime = runtime,
                    onUpdateSettings = updateSettings,
                    onOpenAnchorEditor = { anchor ->
                        editingAnchor = anchor
                        showAnchorEditor = true
                    },
                    onDeleteAnchor = { id ->
                        updateSettings { s -> s.copy(spaceAnchors = s.spaceAnchors.filterNot { it.id == id }) }
                    },
                    onOpenRadar = { target -> CenterStateHolder.onOpenProximityRadar?.invoke(target) },
                    onTestWifiSwitch = { enable -> CenterStateHolder.onTestWifiSwitch?.invoke(enable) },
                    onClearWifiCooldown = { CenterStateHolder.onClearWifiCooldown?.invoke() },
                    onTriggerRollCallNow = { CenterStateHolder.onTriggerDepartureRollCallNow?.invoke() }
                )

                3 -> AlertRulesScreen(
                    settings = settings,
                    runtime = runtime,
                    draftRepository = app.draftRepository,
                    onUpdateSettings = updateSettings
                )

                4 -> SystemLogScreen(
                    settings = settings,
                    runtime = runtime,
                    logs = logs,
                    settingsRepository = app.settingsRepository,
                    onUpdateSettings = updateSettings,
                    onRequestRuntimePermissions = onRequestPermissions,
                    onBindShizukuNow = { CenterStateHolder.onBindShizukuNow?.invoke() },
                    onClearLogs = { app.eventLogRepository.clear() }
                )
            }
        }
    }

    // Active Proximity Radar Sheet
    if (runtime.radar.activeTarget != null) {
        ProximityRadarSheet(
            radar = runtime.radar,
            onUpdateConfig = { tx, sound, haptic ->
                CenterStateHolder.onUpdateRadarConfig?.invoke(tx, sound, haptic)
            },
            onDismiss = { CenterStateHolder.onCloseProximityRadar?.invoke() }
        )
    }

    // Tracked Item Add/Edit Sheet (with persistent DraftRepository auto-save)
    if (showItemEditor) {
        TrackedItemEditorSheet(
            editingItem = editingItem,
            draftRepository = app.draftRepository,
            discoveredBeacons = runtime.discoveredBeacons,
            isScanningNearby = runtime.isScanningNearbyBle,
            onToggleNearbyScan = {
                if (runtime.isScanningNearbyBle) CenterStateHolder.onStopNearbyBleDiscovery?.invoke()
                else CenterStateHolder.onStartNearbyBleDiscovery?.invoke()
            },
            onSave = { saved ->
                updateSettings { s ->
                    val exists = s.trackedItems.any { it.id == saved.id }
                    val next = if (exists) s.trackedItems.map { if (it.id == saved.id) saved else it } else s.trackedItems + saved
                    s.copy(trackedItems = next)
                }
                showItemEditor = false
                editingItem = null
            },
            onDismiss = {
                showItemEditor = false
                editingItem = null
            }
        )
    }

    // Space Anchor Add/Edit Sheet (with persistent DraftRepository auto-save)
    if (showAnchorEditor) {
        SpaceAnchorEditorSheet(
            editingAnchor = editingAnchor,
            draftRepository = app.draftRepository,
            discoveredBeacons = runtime.discoveredBeacons,
            isScanningNearby = runtime.isScanningNearbyBle,
            onToggleNearbyScan = {
                if (runtime.isScanningNearbyBle) CenterStateHolder.onStopNearbyBleDiscovery?.invoke()
                else CenterStateHolder.onStartNearbyBleDiscovery?.invoke()
            },
            onSave = { saved ->
                updateSettings { s ->
                    val exists = s.spaceAnchors.any { it.id == saved.id }
                    val next = if (exists) s.spaceAnchors.map { if (it.id == saved.id) saved else it } else s.spaceAnchors + saved
                    s.copy(spaceAnchors = next)
                }
                showAnchorEditor = false
                editingAnchor = null
            },
            onDismiss = {
                showAnchorEditor = false
                editingAnchor = null
            }
        )
    }
}
