package com.blecenter.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.blecenter.app.data.CenterRuntimeState
import com.blecenter.app.data.CenterSettings
import com.blecenter.app.data.ItemGuardPhase
import com.blecenter.app.data.RadarTarget
import com.blecenter.app.data.SpacePresenceState
import com.blecenter.app.engine.BleProtocolParser
import com.blecenter.app.ui.components.PrecisionCard
import com.blecenter.app.ui.components.SectionHeader
import com.blecenter.app.ui.components.StatusPill
import com.blecenter.app.ui.theme.BleCenterColors

@Composable
fun HubOverviewScreen(
    settings: CenterSettings,
    runtime: CenterRuntimeState,
    onToggleArmed: (Boolean) -> Unit,
    onSnooze30Min: () -> Unit,
    onCancelSnooze: () -> Unit,
    onStopAlarm: () -> Unit,
    onTriggerTestAlarm: () -> Unit,
    onRefreshNow: () -> Unit,
    onOpenRadar: (RadarTarget) -> Unit,
    onJumpToTab: (Int) -> Unit
) {
    val isSnoozed = settings.isSnoozed()
    val alarmActive = runtime.activeAlarmDeviceName != null
    val heroAccent = when {
        alarmActive -> BleCenterColors.CoralRed
        !settings.isArmed || isSnoozed -> BleCenterColors.Amber
        runtime.serviceRunning -> BleCenterColors.Emerald
        else -> BleCenterColors.SlateMuted
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. Unified Hero Status Instrument Card
        item(key = "hub_hero") {
            PrecisionCard(
                containerColor = if (alarmActive) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surface,
                borderColor = heroAccent.copy(alpha = 0.45f)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        StatusPill(
                            text = when {
                                alarmActive -> "警报触发中"
                                !settings.isArmed -> "总守护已暂停"
                                isSnoozed -> "临时小睡暂停中"
                                runtime.activeSafeZoneNames.isNotEmpty() -> "安全空间 · ${runtime.activeSafeZoneNames.first()}"
                                else -> "全域守护运行中"
                            },
                            color = heroAccent
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "BLE中心",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = runtime.suppressionStatus ?: "统一硬件扫描 · ${runtime.currentScanModeLabel}（${runtime.activeHardwareFilterCount} 槽位）",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(checked = settings.isArmed, onCheckedChange = onToggleArmed)
                }

                if (alarmActive) {
                    Button(
                        onClick = onStopAlarm,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                    ) {
                        Text("立即停止警报（${runtime.activeAlarmDeviceName}）")
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (isSnoozed) {
                            FilledTonalButton(onClick = onCancelSnooze, modifier = Modifier.weight(1f)) {
                                Text("恢复守护")
                            }
                        } else {
                            FilledTonalButton(onClick = onSnooze30Min, modifier = Modifier.weight(1f)) {
                                Text("小睡 30 分")
                            }
                        }
                        OutlinedButton(onClick = onRefreshNow, modifier = Modifier.weight(1f)) {
                            Text("立即探测")
                        }
                        OutlinedButton(onClick = onTriggerTestAlarm, modifier = Modifier.weight(1f)) {
                            Text("测试警报")
                        }
                    }
                }
            }
        }

        // 2. Roll-call / Countdown live alert banner
        if (runtime.rollCallInProgressForSpace != null || runtime.countdownRemainingSec > 0) {
            item(key = "hub_live_banner") {
                PrecisionCard(
                    containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                    borderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
                ) {
                    if (runtime.countdownRemainingSec > 0) {
                        Text(
                            "⏳ 断连宽限倒计时：${runtime.countdownDeviceName}（剩余 ${runtime.countdownRemainingSec} 秒）",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    if (runtime.rollCallInProgressForSpace != null) {
                        Text(
                            "🔍 离开【${runtime.rollCallInProgressForSpace}】自动点名复核中...",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }

        // 3. 4-Quadrant Live Telemetry Matrix
        item(key = "hub_matrix_row1") {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MetricTile(
                    title = "手机防丢",
                    value = "${runtime.connectedWatchedCount}/${runtime.totalWatchedCount}",
                    subtitle = if (runtime.totalWatchedCount == 0) "点此勾选手表" else "已连接监控设备",
                    accent = if (runtime.connectedWatchedCount > 0) BleCenterColors.Emerald else BleCenterColors.SlateMuted,
                    modifier = Modifier.weight(1f).clickable { onJumpToTab(1) }
                )
                MetricTile(
                    title = "空间控网",
                    value = if (runtime.activeSpaceAnchorNames.isNotEmpty()) runtime.activeSpaceAnchorNames.first() else runtime.spacePresenceState.label,
                    subtitle = "Wi-Fi ${if (runtime.wifiEnabled) "开" else "关"}" + (runtime.wifiConnectedSsid?.let { " · $it" } ?: ""),
                    accent = if (runtime.spacePresenceState == SpacePresenceState.PRESENT) BleCenterColors.SkyBlue else BleCenterColors.SlateMuted,
                    modifier = Modifier.weight(1f).clickable { onJumpToTab(2) }
                )
            }
        }

        item(key = "hub_matrix_row2") {
            val nearItems = runtime.itemStatuses.count { it.phase == ItemGuardPhase.PROTECTED_NEAR }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MetricTile(
                    title = "随身物品",
                    value = "$nearItems/${runtime.itemStatuses.size}",
                    subtitle = if (runtime.itemStatuses.isEmpty()) "支持 iBeacon / Eddystone" else "在身守护 · 点名就绪",
                    accent = if (nearItems > 0) BleCenterColors.Emerald else BleCenterColors.SkyBlue,
                    modifier = Modifier.weight(1f).clickable { onJumpToTab(1) }
                )
                MetricTile(
                    title = "耳机盒守护",
                    value = runtime.caseGuard.phase.label,
                    subtitle = runtime.caseGuard.caseRssiDbm?.let { "$it dBm (${runtime.caseGuard.caseSignalSource ?: "BLE"})" } ?: "双轨按需零耗电",
                    accent = if (runtime.caseGuard.caseRssiDbm != null) BleCenterColors.Emerald else BleCenterColors.SlateMuted,
                    modifier = Modifier.weight(1f).clickable { onJumpToTab(1) }
                )
            }
        }

        // 4. Unified Shizuku & Roll-Call summary bar
        item(key = "hub_shizuku_strip") {
            PrecisionCard(modifier = Modifier.clickable { onJumpToTab(4) }) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Shizuku 统一底层通道", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text(
                            runtime.shizukuStatus.label,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    StatusPill(
                        text = if (runtime.shizukuStatus.healthy) "双引擎就绪" else "点击配置",
                        color = if (runtime.shizukuStatus.healthy) BleCenterColors.Emerald else BleCenterColors.Amber
                    )
                }
                if (!runtime.lastRollCallSummary.isNullOrBlank()) {
                    Text(
                        text = "最近点名：${runtime.lastRollCallSummary}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // 5. Quick Proximity Radar Launch List (Tracked Items + Space Anchors)
        item(key = "hub_radar_header") {
            SectionHeader(
                title = "随身信标与快速寻物雷达",
                subtitle = "点击任意已登记信标立即启动高频冷热测距寻物"
            )
        }

        if (settings.trackedItems.isEmpty() && settings.spaceAnchors.isEmpty()) {
            item(key = "hub_radar_empty") {
                PrecisionCard {
                    Text("尚未登记随身物品或空间锚点", fontWeight = FontWeight.SemiBold)
                    Text(
                        "前往「随身」页添加贴有 iBeacon / BLE 信标的钥匙、背包，或在「空间」页添加 Mac / ESP32 空间锚点，即可在此一屏掌握信号并随时启动寻物雷达。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        items(settings.trackedItems, key = { "hub_item_${it.id}" }) { item ->
            val live = runtime.itemStatuses.firstOrNull { it.itemId == item.id }
            PrecisionCard(
                modifier = Modifier.clickable {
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
                }
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("${item.name} · ${item.category.label}", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text(
                            live?.detail ?: "等待信号",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (live?.batteryPercent != null) {
                            Text(
                                "信标电量 ${live.batteryPercent}%",
                                style = MaterialTheme.typography.labelSmall,
                                color = BleCenterColors.Emerald
                            )
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        StatusPill(
                            text = live?.rssiDbm?.let { "$it dBm · ${BleProtocolParser.formatMeters(live.estimatedMeters)}" } ?: "寻物",
                            color = if (live?.rssiDbm != null) BleCenterColors.Emerald else MaterialTheme.colorScheme.primary
                        )
                        Spacer(Modifier.width(6.dp))
                        Icon(Icons.Rounded.Radar, contentDescription = "打开寻物雷达", tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }
}

@Composable
private fun MetricTile(
    title: String,
    value: String,
    subtitle: String,
    accent: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surface,
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = accent, maxLines = 1)
            Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
    }
}
