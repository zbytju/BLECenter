package com.blecenter.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Radar
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.blecenter.app.data.CenterRuntimeState
import com.blecenter.app.data.CenterSettings
import com.blecenter.app.data.RadarTarget
import com.blecenter.app.data.SpaceAnchor
import com.blecenter.app.data.SpacePresenceState
import com.blecenter.app.data.WifiPolicyPreset
import com.blecenter.app.ui.components.PrecisionCard
import com.blecenter.app.ui.components.SectionHeader
import com.blecenter.app.ui.components.SliderSettingRow
import com.blecenter.app.ui.components.StatusPill
import com.blecenter.app.ui.components.SwitchSettingRow
import com.blecenter.app.ui.components.formatMinutesRounded
import com.blecenter.app.ui.theme.BleCenterColors
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SpaceAnchorScreen(
    settings: CenterSettings,
    runtime: CenterRuntimeState,
    onUpdateSettings: ((CenterSettings) -> CenterSettings) -> Unit,
    onOpenAnchorEditor: (SpaceAnchor?) -> Unit,
    onDeleteAnchor: (String) -> Unit,
    onOpenRadar: (RadarTarget) -> Unit,
    onTestWifiSwitch: (Boolean) -> Unit,
    onClearWifiCooldown: () -> Unit,
    onTriggerRollCallNow: () -> Unit
) {
    val now = System.currentTimeMillis()
    val cooldownLeftMs = (runtime.wifiManualOverrideUntilMs - now).coerceAtLeast(0L)

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. Live Space & BlueAnchor Wi-Fi Status Card
        item(key = "space_hero") {
            PrecisionCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("空间锚点与无感控网（蓝锚引擎）", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(
                            runtime.wifiLastActionSummary,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    StatusPill(
                        text = runtime.spacePresenceState.label,
                        color = when (runtime.spacePresenceState) {
                            SpacePresenceState.PRESENT -> BleCenterColors.Emerald
                            SpacePresenceState.LEAVING_COUNTDOWN -> BleCenterColors.Amber
                            else -> BleCenterColors.SlateMuted
                        }
                    )
                }

                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    StatusPill(
                        text = "Wi-Fi：${if (runtime.wifiEnabled) "已开" else "已关"}" + (runtime.wifiConnectedSsid?.let { " ($it)" } ?: ""),
                        color = if (runtime.wifiEnabled) BleCenterColors.SkyBlue else BleCenterColors.SlateMuted
                    )
                    if (runtime.activeSafeZoneNames.isNotEmpty()) {
                        StatusPill(text = "安全区：${runtime.activeSafeZoneNames.joinToString("、")}", color = BleCenterColors.Emerald)
                    }
                    if (runtime.spaceLeavingRemainingSeconds != null) {
                        StatusPill(text = "离场倒计时 ${runtime.spaceLeavingRemainingSeconds}s", color = BleCenterColors.Amber)
                    }
                }

                if (cooldownLeftMs > 0L) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "手动切换 Wi-Fi 方向性冷静期：约剩 ${formatMinutesRounded(cooldownLeftMs)} 分钟",
                            style = MaterialTheme.typography.bodySmall,
                            color = BleCenterColors.Amber
                        )
                        OutlinedButton(onClick = onClearWifiCooldown) { Text("解除冷静期") }
                    }
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = { onTestWifiSwitch(true) }, modifier = Modifier.weight(1f)) {
                        Text("测试静默开 Wi-Fi")
                    }
                    OutlinedButton(onClick = { onTestWifiSwitch(false) }, modifier = Modifier.weight(1f)) {
                        Text("测试静默关 Wi-Fi")
                    }
                }
                OutlinedButton(onClick = onTriggerRollCallNow, modifier = Modifier.fillMaxWidth()) {
                    Text("立即执行一次「出门点名」测试")
                }
            }
        }

        // 2. Space Anchor List
        item(key = "space_list_header") {
            SectionHeader(
                title = "空间锚点列表",
                subtitle = "每个锚点可独立配置「自动控 Wi-Fi / 安全空间 / 离场点名」",
                trailing = {
                    Button(onClick = { onOpenAnchorEditor(null) }) {
                        Icon(Icons.Rounded.Add, contentDescription = null)
                        Spacer(Modifier.width(4.dp))
                        Text("添加锚点")
                    }
                }
            )
        }

        if (settings.spaceAnchors.isEmpty()) {
            item(key = "space_empty") {
                PrecisionCard {
                    Text("尚未配置空间锚点", fontWeight = FontWeight.SemiBold)
                    Text(
                        "支持直接无缝识别 Mac 上已部署的蓝锚 `mac-beacon`（UUID `7B8A4E10-...`），也支持 ESP32-C3、标准 iBeacon 与已配对蓝牙设备。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        items(settings.spaceAnchors, key = { "space_anchor_${it.id}" }) { anchor ->
            val live = runtime.spaceStatuses.firstOrNull { it.anchorId == anchor.id }
            PrecisionCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(anchor.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(
                            "${anchor.protocol.shortLabel} · ${live?.detail ?: "待探测"}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = anchor.enabled,
                        onCheckedChange = { checked ->
                            onUpdateSettings { s ->
                                s.copy(spaceAnchors = s.spaceAnchors.map { if (it.id == anchor.id) it.copy(enabled = checked) else it })
                            }
                        }
                    )
                }

                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    StatusPill(
                        text = if (live?.present == true) "在场" else "离场",
                        color = if (live?.present == true) BleCenterColors.Emerald else BleCenterColors.SlateMuted
                    )
                    if (anchor.controlWifi) StatusPill("控 Wi-Fi", BleCenterColors.SkyBlue)
                    if (anchor.isSafeZone) StatusPill("安全空间", BleCenterColors.Emerald)
                    if (anchor.triggerDepartureRollCall) StatusPill("离场点名", BleCenterColors.Amber)
                    if (live?.batteryPercent != null) StatusPill("电量 ${live.batteryPercent}%", BleCenterColors.Emerald)
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    IconButton(onClick = {
                        onOpenRadar(
                            RadarTarget(
                                id = anchor.id,
                                title = anchor.name,
                                subtitle = "空间锚点",
                                protocol = anchor.protocol,
                                iBeaconUuid = anchor.iBeaconUuid,
                                iBeaconMajor = anchor.iBeaconMajor,
                                iBeaconMinor = anchor.iBeaconMinor,
                                eddystoneNamespace = anchor.eddystoneNamespace,
                                eddystoneInstance = anchor.eddystoneInstance,
                                serviceUuid = anchor.serviceUuid,
                                beaconTag = anchor.beaconTag,
                                macAddress = anchor.macAddress,
                                calibratedTxPower = anchor.calibratedTxPower
                            )
                        )
                    }) {
                        Icon(Icons.Rounded.Radar, contentDescription = "测距雷达")
                    }
                    IconButton(onClick = { onOpenAnchorEditor(anchor) }) {
                        Icon(Icons.Rounded.Edit, contentDescription = "编辑锚点")
                    }
                    IconButton(onClick = { onDeleteAnchor(anchor.id) }) {
                        Icon(Icons.Rounded.DeleteOutline, contentDescription = "删除锚点")
                    }
                }
            }
        }

        // 3. BlueAnchor Wi-Fi & Roll-Call Strategy Card
        item(key = "space_policy_card") {
            PrecisionCard {
                Text("空间控网与离场点名策略", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                SwitchSettingRow(
                    title = "启用空间自动开关 Wi-Fi（需 Shizuku）",
                    checked = settings.enableSpaceWifiControl,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(enableSpaceWifiControl = v) } }
                )

                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    WifiPolicyPreset.entries.forEach { preset ->
                        FilterChip(
                            selected = settings.wifiPreset == preset,
                            onClick = { onUpdateSettings { it.withWifiPreset(preset) } },
                            label = { Text(preset.label.substringBefore("（")) }
                        )
                    }
                }

                SliderSettingRow(
                    title = "离场宽限时间（防穿墙误关）",
                    valueLabel = "${settings.exitGraceSeconds} 秒",
                    value = settings.exitGraceSeconds.toFloat(),
                    valueRange = 5f..90f,
                    steps = 16,
                    onValueChange = { v -> onUpdateSettings { it.copy(wifiPreset = WifiPolicyPreset.CUSTOM, exitGraceSeconds = v.roundToInt()) } }
                )
                SliderSettingRow(
                    title = "默认进场 / 离场 RSSI 回滞",
                    valueLabel = "${settings.defaultSpaceEnterRssi} / ${settings.defaultSpaceExitRssi} dBm",
                    value = settings.defaultSpaceEnterRssi.toFloat(),
                    valueRange = -90f..-65f,
                    steps = 24,
                    onValueChange = { v ->
                        val enter = v.roundToInt()
                        onUpdateSettings { it.copy(wifiPreset = WifiPolicyPreset.CUSTOM, defaultSpaceEnterRssi = enter, defaultSpaceExitRssi = (enter - 10).coerceAtLeast(-98)) }
                    }
                )
                SwitchSettingRow(
                    title = "离场关 Wi-Fi 前二次重扫确认",
                    checked = settings.confirmRescanBeforeWifiOff,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(confirmRescanBeforeWifiOff = v) } }
                )
                SwitchSettingRow(
                    title = "通话中暂缓关 Wi-Fi（挂断仍离场自动补关）",
                    checked = settings.pauseWifiInCall,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(pauseWifiInCall = v) } }
                )
                SwitchSettingRow(
                    title = "在场 Wi-Fi 假死无网自动重连自愈",
                    subtitle = "空间在场但 Wi-Fi 持续 45s 无有效互联网时静默重连一次",
                    checked = settings.enableWifiSelfHeal,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(enableWifiSelfHeal = v) } }
                )
                SwitchSettingRow(
                    title = "启用离开空间自动「出门点名」",
                    subtitle = "离开带「离场点名」标签的锚点时，自动核对全部出门必带物品",
                    checked = settings.enableDepartureRollCall,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(enableDepartureRollCall = v) } }
                )
                if (settings.enableDepartureRollCall) {
                    SliderSettingRow(
                        title = "点名前高频复核时长",
                        valueLabel = "${settings.rollCallVerifySeconds} 秒",
                        value = settings.rollCallVerifySeconds.toFloat(),
                        valueRange = 3f..12f,
                        steps = 8,
                        onValueChange = { v -> onUpdateSettings { it.copy(rollCallVerifySeconds = v.roundToInt()) } }
                    )
                }
            }
        }
    }
}
