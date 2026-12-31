package com.blecenter.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.blecenter.app.data.CaseAlertMode
import com.blecenter.app.data.CaseDetectionTrack
import com.blecenter.app.data.CaseProbeStep
import com.blecenter.app.data.CenterRuntimeState
import com.blecenter.app.data.CenterSettings
import com.blecenter.app.data.ClosedCaseAlertMode
import com.blecenter.app.data.ItemGuardPhase
import com.blecenter.app.data.RadarTarget
import com.blecenter.app.engine.BleProtocolParser
import com.blecenter.app.engine.RssiPanelUiState
import com.blecenter.app.engine.resolveRssiPanelUiState
import com.blecenter.app.ui.components.PrecisionCard
import com.blecenter.app.ui.components.SectionHeader
import com.blecenter.app.ui.components.SliderSettingRow
import com.blecenter.app.ui.components.StatusPill
import com.blecenter.app.ui.components.SwitchSettingRow
import com.blecenter.app.ui.theme.BleCenterColors
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PersonalGuardScreen(
    settings: CenterSettings,
    runtime: CenterRuntimeState,
    onUpdateSettings: ((CenterSettings) -> CenterSettings) -> Unit,
    onOpenItemEditor: (com.blecenter.app.data.TrackedItem?) -> Unit,
    onDeleteItem: (String) -> Unit,
    onDismissItemSession: (String) -> Unit,
    onOpenRadar: (RadarTarget) -> Unit,
    onStartNearbyScan: () -> Unit,
    onStopNearbyScan: () -> Unit,
    onDiagnoseBluetoothStack: () -> Unit,
    onForceReprobeRssi: () -> Unit,
    onStartCaseProbeNear: () -> Unit,
    onStartCaseProbeFar: () -> Unit,
    onCancelCaseProbe: () -> Unit,
    onTestCaseAlert: () -> Unit,
    onTestClosedCaseAlert: () -> Unit
) {
    var subTab by rememberSaveable { mutableIntStateOf(0) }
    val tabs = listOf("随身物品", "手机防丢", "耳机盒")
    val rssiPanelState = remember(settings, runtime) { resolveRssiPanelUiState(settings, runtime) }

    Column(modifier = Modifier.fillMaxSize()) {
        SingleChoiceSegmentedButtonRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp)
        ) {
            tabs.forEachIndexed { index, label ->
                SegmentedButton(
                    selected = subTab == index,
                    onClick = { subTab = index },
                    shape = SegmentedButtonDefaults.itemShape(index = index, count = tabs.size),
                    label = { Text(label) }
                )
            }
        }

        when (subTab) {
            // ================= SubTab 0: Tracked Personal Items =================
            0 -> LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item(key = "items_header") {
                    SectionHeader(
                        title = "通用随身物品池",
                        subtitle = "钥匙/背包/工牌贴 iBeacon 或 Eddystone · 先见到在身再防丢",
                        trailing = {
                            Button(onClick = { onOpenItemEditor(null) }) {
                                Icon(Icons.Rounded.Add, contentDescription = null)
                                Spacer(Modifier.width(4.dp))
                                Text("添加物品")
                            }
                        }
                    )
                }

                if (settings.trackedItems.isEmpty()) {
                    item(key = "items_empty") {
                        PrecisionCard {
                            Text("还没有绑定任何随身物品", fontWeight = FontWeight.SemiBold)
                            Text(
                                "买来的 iBeacon / Eddystone 纽扣信标贴在钥匙、背包、工牌或相机包上，点击右上角「添加物品」一键扫码绑定，即可解锁在身守护、安全空间免误报、离开空间自动点名与近场寻物雷达。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                items(settings.trackedItems, key = { "item_card_${it.id}" }) { item ->
                    val live = runtime.itemStatuses.firstOrNull { it.itemId == item.id }
                    val phaseColor = when (live?.phase) {
                        ItemGuardPhase.PROTECTED_NEAR -> BleCenterColors.Emerald
                        ItemGuardPhase.SAFE_ZONE_EXEMPT -> BleCenterColors.SkyBlue
                        ItemGuardPhase.VERIFYING_MISSING -> BleCenterColors.Amber
                        ItemGuardPhase.ALERTING -> BleCenterColors.CoralRed
                        else -> BleCenterColors.SlateMuted
                    }
                    PrecisionCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("${item.name} · ${item.category.label}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                Text(
                                    live?.detail ?: "等待扫描",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            StatusPill(text = live?.phase?.label ?: "待机", color = phaseColor)
                        }

                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            StatusPill(text = item.protocol.shortLabel, color = MaterialTheme.colorScheme.primary)
                            if (item.requiredOnDeparture) StatusPill(text = "出门必带", color = BleCenterColors.Amber)
                            if (item.exemptInSafeZone) StatusPill(text = "安全区豁免", color = BleCenterColors.SkyBlue)
                            if (live?.batteryPercent != null) StatusPill(text = "电量 ${live.batteryPercent}%", color = BleCenterColors.Emerald)
                            val lastSpace = live?.lastSeenSpaceName?.ifBlank { item.lastSeenSpaceName }.orEmpty()
                            if (lastSpace.isNotBlank()) StatusPill(text = "上次在【$lastSpace】", color = BleCenterColors.SlateMuted)
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilledTonalButton(onClick = {
                                    onOpenRadar(
                                        RadarTarget(
                                            id = item.id,
                                            title = item.name,
                                            subtitle = item.category.label,
                                            protocol = item.protocol,
                                            iBeaconUuid = item.iBeaconUuid,
                                            iBeaconMajor = item.iBeaconMajor,
                                            iBeaconMinor = item.iBeaconMinor,
                                            eddystoneNamespace = item.eddystoneNamespace,
                                            eddystoneInstance = item.eddystoneInstance,
                                            serviceUuid = item.serviceUuid,
                                            beaconTag = item.beaconTag,
                                            macAddress = item.macAddress,
                                            calibratedTxPower = item.calibratedTxPower,
                                            lastSeenSpaceName = live?.lastSeenSpaceName?.ifBlank { item.lastSeenSpaceName }.orEmpty()
                                        )
                                    )
                                }) {
                                    Icon(Icons.Rounded.Radar, contentDescription = null)
                                    Spacer(Modifier.width(4.dp))
                                    Text("寻物雷达")
                                }
                                if (live?.phase == ItemGuardPhase.ALERTING) {
                                    OutlinedButton(onClick = { onDismissItemSession(item.id) }) {
                                        Text("本次忽略")
                                    }
                                }
                            }
                            Row {
                                IconButton(onClick = { onOpenItemEditor(item) }) {
                                    Icon(Icons.Rounded.Edit, contentDescription = "编辑物品")
                                }
                                IconButton(onClick = { onDeleteItem(item.id) }) {
                                    Icon(Icons.Rounded.DeleteOutline, contentDescription = "删除物品")
                                }
                            }
                        }
                    }
                }
            }

            // ================= SubTab 1: Phone Anti-Lost (WristGuard 4-Channel) =================
            1 -> LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item(key = "phone_rssi_status") {
                    PrecisionCard {
                        Text("手机防丢 · 四通道蓝牙监控引擎", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        val rssiText = when (val s = rssiPanelState) {
                            is RssiPanelUiState.BluetoothOff -> "手机蓝牙未开启"
                            is RssiPanelUiState.Disabled -> "弱信号提前防丢已关闭（仅断连报警）"
                            is RssiPanelUiState.Live -> "实时信号：${s.device.name} · ${s.dbm} dBm (${s.device.rssiSource ?: "BLE"})"
                            is RssiPanelUiState.ConnectedProbing -> "正在探测 ${s.device.name} 的 BLE/GATT 信号..."
                            is RssiPanelUiState.ConnectedUnavailable -> "${s.device.name} 为纯经典蓝牙链路，已自动由 Shizuku BQR + SDP 主动心跳加速守护"
                            is RssiPanelUiState.ConnectedButUnwatched -> "检测到已连接设备「${s.suggestedDevice.name}」尚未勾选监控"
                            is RssiPanelUiState.WaitingForWatchedConnection -> "等待已勾选的手表/手环连接（共 ${s.offlineWatchedCount} 台）"
                        }
                        Text(rssiText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilledTonalButton(onClick = onDiagnoseBluetoothStack, enabled = !runtime.isRunningShizukuDiagnostic) {
                                Text(if (runtime.isRunningShizukuDiagnostic) "诊断中..." else "诊断手表蓝牙栈")
                            }
                            OutlinedButton(onClick = onForceReprobeRssi) {
                                Text("重探信号")
                            }
                        }
                        if (!runtime.shizukuDiagnosticSummary.isNullOrBlank()) {
                            Text(
                                runtime.shizukuDiagnosticSummary,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }

                item(key = "phone_devices_header") {
                    SectionHeader(
                        title = "选择监控的手表 / 手环",
                        subtitle = "勾选后一旦断开或远距失联，立刻触发锁屏全功率警报防丢手机"
                    )
                }

                items(runtime.knownDevices, key = { "phone_dev_${it.address}" }) { dev ->
                    PrecisionCard {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onUpdateSettings { s ->
                                        val nextSet = s.watchedAddresses.toMutableSet()
                                        val nextNames = s.watchedNames.toMutableMap()
                                        if (nextSet.contains(dev.address)) {
                                            nextSet.remove(dev.address)
                                        } else {
                                            nextSet.add(dev.address)
                                            nextNames[dev.address] = dev.name
                                        }
                                        s.copy(watchedAddresses = nextSet, watchedNames = nextNames)
                                    }
                                },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = settings.watchedAddresses.contains(dev.address),
                                onCheckedChange = { checked ->
                                    onUpdateSettings { s ->
                                        val nextSet = s.watchedAddresses.toMutableSet()
                                        val nextNames = s.watchedNames.toMutableMap()
                                        if (checked) {
                                            nextSet.add(dev.address)
                                            nextNames[dev.address] = dev.name
                                        } else nextSet.remove(dev.address)
                                        s.copy(watchedAddresses = nextSet, watchedNames = nextNames)
                                    }
                                }
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(dev.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                                val rtt = runtime.classicProbeRttMs[dev.address]?.let { " · SDP ${it}ms" }.orEmpty()
                                val rssi = dev.rssiDbm?.let { " · ${it}dBm(${dev.rssiSource})" }.orEmpty()
                                Text(
                                    "${dev.typeLabel} · ${dev.address}$rssi$rtt",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            StatusPill(
                                text = if (dev.isConnected) "已连接" else "离线",
                                color = if (dev.isConnected) BleCenterColors.Emerald else BleCenterColors.SlateMuted
                            )
                        }
                    }
                }

                item(key = "phone_channels_card") {
                    PrecisionCard {
                        Text("四通道测距与极速断连调优", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        SwitchSettingRow(
                            title = "启用弱信号（RSSI）提前防丢",
                            checked = settings.enableRssiMonitor,
                            onCheckedChange = { v -> onUpdateSettings { it.copy(enableRssiMonitor = v) } }
                        )
                        SliderSettingRow(
                            title = "弱信号触发阈值",
                            valueLabel = "${settings.rssiThresholdDbm} dBm",
                            value = settings.rssiThresholdDbm.toFloat(),
                            valueRange = -96f..-65f,
                            steps = 30,
                            onValueChange = { v -> onUpdateSettings { it.copy(rssiThresholdDbm = v.roundToInt()) } }
                        )
                        SwitchSettingRow(
                            title = "通道 1 · BLE GATT 实时测距",
                            checked = settings.enableRssiGattChannel,
                            onCheckedChange = { v -> onUpdateSettings { it.copy(enableRssiGattChannel = v) } }
                        )
                        SwitchSettingRow(
                            title = "通道 3 · Shizuku 2秒底层 BQR Approach LSTO 预警",
                            subtitle = "经典蓝牙彻底断连前提前捕获芯片预警",
                            checked = settings.enableShizukuLstoEarlyAlarm,
                            onCheckedChange = { v -> onUpdateSettings { it.copy(enableShizukuLstoEarlyAlarm = v) } }
                        )
                        SwitchSettingRow(
                            title = "通道 4 · 经典蓝牙主动 SDP 心跳探活",
                            subtitle = "唤醒 SNIFF 省电链路，走远连续 2 次超时提前报警",
                            checked = settings.enableClassicFastProbe,
                            onCheckedChange = { v -> onUpdateSettings { it.copy(enableClassicFastProbe = v) } }
                        )
                        SliderSettingRow(
                            title = "彻底断连重连宽限期",
                            valueLabel = "${settings.gracePeriodSeconds} 秒",
                            value = settings.gracePeriodSeconds.toFloat(),
                            valueRange = 0f..60f,
                            steps = 11,
                            onValueChange = { v -> onUpdateSettings { it.copy(gracePeriodSeconds = v.roundToInt()) } }
                        )
                    }
                }
            }

            // ================= SubTab 2: Earbud Case Dual-Track Guard =================
            2 -> LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item(key = "case_status_card") {
                    PrecisionCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("耳机盒双轨伴随守护", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            StatusPill(
                                text = runtime.caseGuard.phase.label,
                                color = if (runtime.caseGuard.caseRssiDbm != null) BleCenterColors.Emerald else BleCenterColors.SkyBlue
                            )
                        }
                        Text(runtime.caseGuard.statusDetail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        SwitchSettingRow(
                            title = "戴耳机查空盒（仅戴耳机时唤醒扫描）",
                            subtitle = "默认走蓝牙耳机内 TTS 语音闪避播报，不外放不社死",
                            checked = settings.enableCaseGuard,
                            onCheckedChange = { v -> onUpdateSettings { it.copy(enableCaseGuard = v) } }
                        )
                        SwitchSettingRow(
                            title = "合盖整盒防丢（没戴耳机也守整盒）",
                            subtitle = "先见到在身、离开再报；默认在安全空间自动豁免",
                            checked = settings.enableClosedCaseGuard,
                            onCheckedChange = { v -> onUpdateSettings { it.copy(enableClosedCaseGuard = v) } }
                        )
                        SwitchSettingRow(
                            title = "将合盖耳机盒纳入「离开空间出门点名」",
                            checked = settings.closedCaseIncludeInRollCall,
                            onCheckedChange = { v -> onUpdateSettings { it.copy(closedCaseIncludeInRollCall = v) } }
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilledTonalButton(onClick = onTestCaseAlert) { Text("试听耳机内语音") }
                            OutlinedButton(onClick = onTestClosedCaseAlert) { Text("试听合盖提醒") }
                        }
                    }
                }

                item(key = "case_trigger_earbuds") {
                    PrecisionCard {
                        Text("第一步：勾选触发检测的蓝牙耳机", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        val earbuds = runtime.knownDevices.sortedByDescending { it.isEarbudLikely }
                        if (earbuds.isEmpty()) {
                            Text("暂无已配对蓝牙设备", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        } else {
                            earbuds.forEach { dev ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Checkbox(
                                        checked = settings.caseTriggerEarbudAddresses.contains(dev.address),
                                        onCheckedChange = { checked ->
                                            onUpdateSettings { s ->
                                                val set = s.caseTriggerEarbudAddresses.toMutableSet()
                                                val names = s.caseTriggerEarbudNames.toMutableMap()
                                                if (checked) {
                                                    set.add(dev.address)
                                                    names[dev.address] = dev.name
                                                } else set.remove(dev.address)
                                                s.copy(caseTriggerEarbudAddresses = set, caseTriggerEarbudNames = names)
                                            }
                                        }
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(dev.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                        Text(dev.address, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    if (dev.isConnected) StatusPill("已连", BleCenterColors.Emerald)
                                }
                            }
                        }
                    }
                }

                item(key = "case_diff_probe") {
                    PrecisionCard {
                        Text("轨道一 · 原生充电盒两步差分 BLE 探针", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Text(
                            "步骤 1：戴耳机连手机，合盖空盒紧贴手机采样 10 秒；步骤 2：继续戴耳机，将空盒移远 8-10 米对照 10 秒，自动过滤耳机本体与环境干扰。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = onStartCaseProbeNear,
                                enabled = runtime.caseGuard.probeStep == CaseProbeStep.IDLE || runtime.caseGuard.probeStep == CaseProbeStep.DIFF_READY
                            ) {
                                Text(if (runtime.caseGuard.probeStep == CaseProbeStep.SCANNING_NEAR) "近场采集中 ${runtime.caseGuard.probeRemainingSec}s" else "1. 近场采样 10s")
                            }
                            FilledTonalButton(
                                onClick = onStartCaseProbeFar,
                                enabled = runtime.caseGuard.probeStep == CaseProbeStep.NEAR_CAPTURED
                            ) {
                                Text(if (runtime.caseGuard.probeStep == CaseProbeStep.SCANNING_FAR) "远场对照中 ${runtime.caseGuard.probeRemainingSec}s" else "2. 远场对照 10s")
                            }
                            if (runtime.caseGuard.probeStep != CaseProbeStep.IDLE) {
                                OutlinedButton(onClick = onCancelCaseProbe) { Text("取消") }
                            }
                        }
                        if (!runtime.caseGuard.probeSummary.isNullOrBlank()) {
                            Text(runtime.caseGuard.probeSummary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                        }
                        runtime.caseGuard.probeCandidates.forEach { cand ->
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("${cand.title} · ${cand.confidence.label}", style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                                    Text(cand.reason, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                OutlinedButton(onClick = {
                                    onUpdateSettings {
                                        it.copy(
                                            caseNativeAddress = cand.address,
                                            caseNativeMfgId = cand.manufacturerId ?: -1,
                                            caseNativeMfgPrefixHex = cand.manufacturerHexPrefix,
                                            caseNativeServiceUuid = cand.serviceUuid.orEmpty(),
                                            caseNativeLabel = cand.title
                                        )
                                    }
                                }) { Text("绑定指纹") }
                            }
                        }
                    }
                }

                item(key = "case_beacon_track") {
                    PrecisionCard {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("轨道二 · 外置微型 BLE 信标（最稳推荐）", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            OutlinedButton(onClick = if (runtime.isScanningNearbyBle) onStopNearbyScan else onStartNearbyScan) {
                                Text(if (runtime.isScanningNearbyBle) "停止扫描" else "扫描信标")
                            }
                        }
                        if (settings.caseBeaconAddress.isNotBlank()) {
                            Text("已绑定信标：${settings.caseBeaconName} (${settings.caseBeaconAddress})", style = MaterialTheme.typography.bodySmall, color = BleCenterColors.Emerald)
                        }
                        runtime.discoveredBeacons.take(5).forEach { b ->
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(b.displayName, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                                    Text("${b.address} · ${b.rssiDbm} dBm", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                OutlinedButton(onClick = {
                                    onUpdateSettings { it.copy(caseBeaconAddress = b.address, caseBeaconName = b.displayName) }
                                }) { Text("绑定为耳机盒") }
                            }
                        }

                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            CaseDetectionTrack.entries.forEach { tr ->
                                FilterChip(
                                    selected = settings.caseDetectionTrack == tr,
                                    onClick = { onUpdateSettings { it.copy(caseDetectionTrack = tr) } },
                                    label = { Text(tr.label) }
                                )
                            }
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            CaseAlertMode.entries.forEach { m ->
                                FilterChip(
                                    selected = settings.caseAlertMode == m,
                                    onClick = { onUpdateSettings { it.copy(caseAlertMode = m) } },
                                    label = { Text(m.label.substringBefore("（")) }
                                )
                            }
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ClosedCaseAlertMode.entries.forEach { m ->
                                FilterChip(
                                    selected = settings.closedCaseAlertMode == m,
                                    onClick = { onUpdateSettings { it.copy(closedCaseAlertMode = m) } },
                                    label = { Text("合盖:${m.label.substringBefore("（")}") }
                                )
                            }
                        }
                        SwitchSettingRow(
                            title = "手机静止硬件防误报门控（可选）",
                            subtitle = "利用传感器中枢显著运动检测，静止放桌面时追加 12 秒二次确认",
                            checked = settings.caseMotionAntiFalseAlarm,
                            onCheckedChange = { v -> onUpdateSettings { it.copy(caseMotionAntiFalseAlarm = v) } }
                        )
                    }
                }
            }
        }
    }
}
