package com.blecenter.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.blecenter.app.data.BeaconProtocolType
import com.blecenter.app.data.BleCenterProtocol
import com.blecenter.app.data.DiscoveredBleBeacon
import com.blecenter.app.data.DraftRepository
import com.blecenter.app.data.ItemAlertLevel
import com.blecenter.app.data.ItemCategory
import com.blecenter.app.data.SpaceAnchor
import com.blecenter.app.data.TrackedItem
import com.blecenter.app.ui.components.DraftRestoredBanner
import com.blecenter.app.ui.components.GuardedEditorBottomSheet
import com.blecenter.app.ui.components.SliderSettingRow
import com.blecenter.app.ui.components.StatusPill
import com.blecenter.app.ui.components.SwitchSettingRow
import com.blecenter.app.ui.theme.BleCenterColors
import kotlinx.coroutines.launch
import org.json.JSONObject
import kotlin.math.roundToInt

/**
 * Add / Edit Tracked Personal Item sheet with:
 * - Guaranteed persistent draft auto-save (DraftRepository) on edits & dismissal
 * - Anti-penetration top scroll gate (GuardedEditorBottomSheet)
 * - One-tap nearby BLE beacon discovery autofill (iBeacon / Eddystone / BlueAnchor / MAC)
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TrackedItemEditorSheet(
    editingItem: TrackedItem?,
    draftRepository: DraftRepository,
    discoveredBeacons: List<DiscoveredBleBeacon>,
    isScanningNearby: Boolean,
    onToggleNearbyScan: () -> Unit,
    onSave: (TrackedItem) -> Unit,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val draftKey = remember(editingItem?.id) {
        if (editingItem == null) "item_new" else "item_${editingItem.id}"
    }

    var name by remember { mutableStateOf(editingItem?.name.orEmpty()) }
    var category by remember { mutableStateOf(editingItem?.category ?: ItemCategory.KEYS) }
    var protocol by remember { mutableStateOf(editingItem?.protocol ?: BeaconProtocolType.IBEACON) }
    var iBeaconUuid by remember { mutableStateOf(editingItem?.iBeaconUuid.orEmpty()) }
    var iBeaconMajor by remember { mutableStateOf(editingItem?.iBeaconMajor?.toString().orEmpty()) }
    var iBeaconMinor by remember { mutableStateOf(editingItem?.iBeaconMinor?.toString().orEmpty()) }
    var eddyNs by remember { mutableStateOf(editingItem?.eddystoneNamespace.orEmpty()) }
    var eddyInst by remember { mutableStateOf(editingItem?.eddystoneInstance.orEmpty()) }
    var serviceUuid by remember { mutableStateOf(editingItem?.serviceUuid.orEmpty().ifBlank { BleCenterProtocol.BLUEANCHOR_SERVICE_UUID_STRING }) }
    var beaconTag by remember { mutableStateOf(editingItem?.beaconTag.orEmpty()) }
    var macAddress by remember { mutableStateOf(editingItem?.macAddress.orEmpty()) }
    var requiredOnDeparture by remember { mutableStateOf(editingItem?.requiredOnDeparture ?: true) }
    var exemptInSafeZone by remember { mutableStateOf(editingItem?.exemptInSafeZone ?: true) }
    var rssiThreshold by remember { mutableIntStateOf(editingItem?.rssiThresholdDbm ?: -84) }
    var missingTimeout by remember { mutableIntStateOf(editingItem?.missingTimeoutSeconds ?: 25) }
    var alertLevel by remember { mutableStateOf(editingItem?.alertLevel ?: ItemAlertLevel.ADAPTIVE_SMART) }
    var txPower by remember { mutableIntStateOf(editingItem?.calibratedTxPower ?: -59) }
    var draftRestored by remember { mutableStateOf(false) }
    var draftLoaded by remember { mutableStateOf(false) }

    fun serializeDraft(): String = JSONObject().apply {
        put("name", name)
        put("category", category.name)
        put("protocol", protocol.name)
        put("iBeaconUuid", iBeaconUuid)
        put("iBeaconMajor", iBeaconMajor)
        put("iBeaconMinor", iBeaconMinor)
        put("eddyNs", eddyNs)
        put("eddyInst", eddyInst)
        put("serviceUuid", serviceUuid)
        put("beaconTag", beaconTag)
        put("macAddress", macAddress)
        put("requiredOnDeparture", requiredOnDeparture)
        put("exemptInSafeZone", exemptInSafeZone)
        put("rssiThreshold", rssiThreshold)
        put("missingTimeout", missingTimeout)
        put("alertLevel", alertLevel.name)
        put("txPower", txPower)
    }.toString()

    fun resetToOriginal() {
        name = editingItem?.name.orEmpty()
        category = editingItem?.category ?: ItemCategory.KEYS
        protocol = editingItem?.protocol ?: BeaconProtocolType.IBEACON
        iBeaconUuid = editingItem?.iBeaconUuid.orEmpty()
        iBeaconMajor = editingItem?.iBeaconMajor?.toString().orEmpty()
        iBeaconMinor = editingItem?.iBeaconMinor?.toString().orEmpty()
        eddyNs = editingItem?.eddystoneNamespace.orEmpty()
        eddyInst = editingItem?.eddystoneInstance.orEmpty()
        serviceUuid = editingItem?.serviceUuid.orEmpty().ifBlank { BleCenterProtocol.BLUEANCHOR_SERVICE_UUID_STRING }
        beaconTag = editingItem?.beaconTag.orEmpty()
        macAddress = editingItem?.macAddress.orEmpty()
        requiredOnDeparture = editingItem?.requiredOnDeparture ?: true
        exemptInSafeZone = editingItem?.exemptInSafeZone ?: true
        rssiThreshold = editingItem?.rssiThresholdDbm ?: -84
        missingTimeout = editingItem?.missingTimeoutSeconds ?: 25
        alertLevel = editingItem?.alertLevel ?: ItemAlertLevel.ADAPTIVE_SMART
        txPower = editingItem?.calibratedTxPower ?: -59
        draftRestored = false
        scope.launch { draftRepository.clearDraft(draftKey) }
    }

    LaunchedEffect(draftKey) {
        val raw = draftRepository.loadDraft(draftKey)
        if (!raw.isNullOrBlank()) {
            runCatching {
                val o = JSONObject(raw)
                name = o.optString("name", name)
                category = runCatching { ItemCategory.valueOf(o.optString("category")) }.getOrDefault(category)
                protocol = runCatching { BeaconProtocolType.valueOf(o.optString("protocol")) }.getOrDefault(protocol)
                iBeaconUuid = o.optString("iBeaconUuid", iBeaconUuid)
                iBeaconMajor = o.optString("iBeaconMajor", iBeaconMajor)
                iBeaconMinor = o.optString("iBeaconMinor", iBeaconMinor)
                eddyNs = o.optString("eddyNs", eddyNs)
                eddyInst = o.optString("eddyInst", eddyInst)
                serviceUuid = o.optString("serviceUuid", serviceUuid)
                beaconTag = o.optString("beaconTag", beaconTag)
                macAddress = o.optString("macAddress", macAddress)
                requiredOnDeparture = o.optBoolean("requiredOnDeparture", requiredOnDeparture)
                exemptInSafeZone = o.optBoolean("exemptInSafeZone", exemptInSafeZone)
                rssiThreshold = o.optInt("rssiThreshold", rssiThreshold)
                missingTimeout = o.optInt("missingTimeout", missingTimeout)
                alertLevel = runCatching { ItemAlertLevel.valueOf(o.optString("alertLevel")) }.getOrDefault(alertLevel)
                txPower = o.optInt("txPower", txPower)
                draftRestored = true
            }
        }
        draftLoaded = true
    }

    // Continuously persist draft on any field edit after initial load
    LaunchedEffect(
        draftLoaded, name, category, protocol, iBeaconUuid, iBeaconMajor, iBeaconMinor,
        eddyNs, eddyInst, serviceUuid, beaconTag, macAddress, requiredOnDeparture,
        exemptInSafeZone, rssiThreshold, missingTimeout, alertLevel, txPower
    ) {
        if (draftLoaded) {
            draftRepository.saveDraft(draftKey, serializeDraft())
        }
    }

    GuardedEditorBottomSheet(
        title = if (editingItem == null) "添加随身物品信标" else "编辑随身物品 · ${editingItem.name}",
        subtitle = "返回或关闭时自动保存草稿，随时回来继续编辑",
        onDismissAndPersistDraft = {
            scope.launch {
                draftRepository.saveDraft(draftKey, serializeDraft())
                onDismiss()
            }
        }
    ) {
        DraftRestoredBanner(visible = draftRestored, onClearOrReset = { resetToOriginal() })

        // Nearby one-tap autofill scanner
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("一键扫码识别附近信标", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            OutlinedButton(onClick = onToggleNearbyScan) {
                Text(if (isScanningNearby) "扫描中...（停止）" else "扫描附近 BLE 信标")
            }
        }

        if (discoveredBeacons.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                discoveredBeacons.take(6).forEach { b ->
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                if (name.isBlank()) name = b.displayName
                                protocol = b.protocol
                                iBeaconUuid = b.iBeaconUuid.orEmpty()
                                iBeaconMajor = b.iBeaconMajor?.toString().orEmpty()
                                iBeaconMinor = b.iBeaconMinor?.toString().orEmpty()
                                eddyNs = b.eddystoneNamespace.orEmpty()
                                eddyInst = b.eddystoneInstance.orEmpty()
                                serviceUuid = b.serviceUuid ?: BleCenterProtocol.BLUEANCHOR_SERVICE_UUID_STRING
                                beaconTag = b.beaconTag.orEmpty()
                                macAddress = b.address
                                b.txPower?.let { txPower = it.coerceIn(-75, -45) }
                            },
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(b.displayName, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                Text(
                                    "${b.protocol.shortLabel} · ${b.address}" + (b.batteryPercent?.let { " · 电量 $it%" } ?: ""),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            StatusPill(text = "${b.rssiDbm} dBm", color = BleCenterColors.Emerald)
                        }
                    }
                }
            }
        }

        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            label = { Text("物品名称（如：钥匙、背包、工牌）") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        Text("物品分类", style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            ItemCategory.entries.forEach { cat ->
                FilterChip(
                    selected = category == cat,
                    onClick = { category = cat },
                    label = { Text(cat.label) }
                )
            }
        }

        Text("信标识别协议", style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf(
                BeaconProtocolType.IBEACON,
                BeaconProtocolType.EDDYSTONE_UID,
                BeaconProtocolType.BLUEANCHOR_UUID,
                BeaconProtocolType.FIXED_MAC_BLE
            ).forEach { p ->
                FilterChip(selected = protocol == p, onClick = { protocol = p }, label = { Text(p.shortLabel) })
            }
        }

        when (protocol) {
            BeaconProtocolType.IBEACON -> {
                OutlinedTextField(
                    value = iBeaconUuid,
                    onValueChange = { iBeaconUuid = it.uppercase() },
                    label = { Text("iBeacon Proximity UUID") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = iBeaconMajor,
                        onValueChange = { iBeaconMajor = it.filter(Char::isDigit) },
                        label = { Text("Major（可选）") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = iBeaconMinor,
                        onValueChange = { iBeaconMinor = it.filter(Char::isDigit) },
                        label = { Text("Minor（可选）") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            BeaconProtocolType.EDDYSTONE_UID -> {
                OutlinedTextField(
                    value = eddyNs,
                    onValueChange = { eddyNs = it.uppercase() },
                    label = { Text("Eddystone Namespace (20位十六进制)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = eddyInst,
                    onValueChange = { eddyInst = it.uppercase() },
                    label = { Text("Eddystone Instance (12位十六进制)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            BeaconProtocolType.BLUEANCHOR_UUID -> {
                OutlinedTextField(
                    value = serviceUuid,
                    onValueChange = { serviceUuid = it.uppercase() },
                    label = { Text("Service UUID") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = beaconTag,
                    onValueChange = { beaconTag = it },
                    label = { Text("广播名称前缀（留空或 * 匹配全部）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            else -> {
                OutlinedTextField(
                    value = macAddress,
                    onValueChange = { macAddress = it.uppercase() },
                    label = { Text("固定蓝牙 MAC（如 AA:BB:CC:DD:EE:FF）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        SwitchSettingRow(
            title = "出门必带（参与离场自动点名）",
            subtitle = "离开开启了「离场点名」的空间锚点时，自动核查此物品是否随身携带",
            checked = requiredOnDeparture,
            onCheckedChange = { requiredOnDeparture = it }
        )
        SwitchSettingRow(
            title = "在安全空间内自动豁免误报",
            subtitle = "位于房间/工位安全空间内，放在桌上走开不误报",
            checked = exemptInSafeZone,
            onCheckedChange = { exemptInSafeZone = it }
        )

        SliderSettingRow(
            title = "防丢弱信号阈值",
            valueLabel = "$rssiThreshold dBm",
            value = rssiThreshold.toFloat(),
            valueRange = -96f..-65f,
            steps = 30,
            onValueChange = { rssiThreshold = it.roundToInt() }
        )
        SliderSettingRow(
            title = "离开复核宽限时间",
            valueLabel = "${missingTimeout} 秒",
            value = missingTimeout.toFloat(),
            valueRange = 10f..90f,
            steps = 15,
            onValueChange = { missingTimeout = it.roundToInt() }
        )

        Text("提醒强度级别（单物品可覆写）", style = MaterialTheme.typography.labelLarge)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            ItemAlertLevel.entries.forEach { lvl ->
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { alertLevel = lvl },
                    shape = RoundedCornerShape(12.dp),
                    color = if (alertLevel == lvl) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(lvl.label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                        Text(lvl.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }

        Spacer(Modifier.height(4.dp))
        Button(
            onClick = {
                val finalName = name.trim().ifBlank { category.label }
                val saved = TrackedItem(
                    id = editingItem?.id ?: java.util.UUID.randomUUID().toString(),
                    name = finalName,
                    category = category,
                    protocol = protocol,
                    iBeaconUuid = iBeaconUuid.trim(),
                    iBeaconMajor = iBeaconMajor.toIntOrNull(),
                    iBeaconMinor = iBeaconMinor.toIntOrNull(),
                    eddystoneNamespace = eddyNs.trim(),
                    eddystoneInstance = eddyInst.trim(),
                    serviceUuid = serviceUuid.trim(),
                    beaconTag = beaconTag.trim(),
                    macAddress = macAddress.trim().uppercase(),
                    enabled = editingItem?.enabled ?: true,
                    requiredOnDeparture = requiredOnDeparture,
                    exemptInSafeZone = exemptInSafeZone,
                    rssiThresholdDbm = rssiThreshold,
                    missingTimeoutSeconds = missingTimeout,
                    alertLevel = alertLevel,
                    calibratedTxPower = txPower,
                    lastSeenAtMs = editingItem?.lastSeenAtMs ?: 0L,
                    lastSeenSpaceName = editingItem?.lastSeenSpaceName.orEmpty()
                )
                scope.launch {
                    draftRepository.clearDraft(draftKey)
                    onSave(saved)
                }
            },
            modifier = Modifier.fillMaxWidth().height(50.dp),
            shape = RoundedCornerShape(14.dp)
        ) {
            Text(if (editingItem == null) "保存并开始守护" else "保存修改")
        }
    }
}

/**
 * Add / Edit Space Anchor sheet with capability tags ("自动控 Wi-Fi" / "安全空间" / "离场点名")
 * and persistent DraftRepository auto-save.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SpaceAnchorEditorSheet(
    editingAnchor: SpaceAnchor?,
    draftRepository: DraftRepository,
    discoveredBeacons: List<DiscoveredBleBeacon>,
    isScanningNearby: Boolean,
    onToggleNearbyScan: () -> Unit,
    onSave: (SpaceAnchor) -> Unit,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val draftKey = remember(editingAnchor?.id) {
        if (editingAnchor == null) "space_new" else "space_${editingAnchor.id}"
    }

    var name by remember { mutableStateOf(editingAnchor?.name.orEmpty()) }
    var protocol by remember { mutableStateOf(editingAnchor?.protocol ?: BeaconProtocolType.BLUEANCHOR_UUID) }
    var serviceUuid by remember { mutableStateOf(editingAnchor?.serviceUuid.orEmpty().ifBlank { BleCenterProtocol.BLUEANCHOR_SERVICE_UUID_STRING }) }
    var beaconTag by remember { mutableStateOf(editingAnchor?.beaconTag.orEmpty().ifBlank { BleCenterProtocol.DEFAULT_BEACON_TAG }) }
    var iBeaconUuid by remember { mutableStateOf(editingAnchor?.iBeaconUuid.orEmpty()) }
    var iBeaconMajor by remember { mutableStateOf(editingAnchor?.iBeaconMajor?.toString().orEmpty()) }
    var iBeaconMinor by remember { mutableStateOf(editingAnchor?.iBeaconMinor?.toString().orEmpty()) }
    var eddyNs by remember { mutableStateOf(editingAnchor?.eddystoneNamespace.orEmpty()) }
    var eddyInst by remember { mutableStateOf(editingAnchor?.eddystoneInstance.orEmpty()) }
    var macAddress by remember { mutableStateOf(editingAnchor?.macAddress.orEmpty()) }
    var controlWifi by remember { mutableStateOf(editingAnchor?.controlWifi ?: true) }
    var isSafeZone by remember { mutableStateOf(editingAnchor?.isSafeZone ?: true) }
    var triggerRollCall by remember { mutableStateOf(editingAnchor?.triggerDepartureRollCall ?: true) }
    var useCustomRssi by remember { mutableStateOf(editingAnchor?.useCustomRssi ?: false) }
    var enterRssi by remember { mutableIntStateOf(editingAnchor?.enterRssiThreshold ?: -78) }
    var exitRssi by remember { mutableIntStateOf(editingAnchor?.exitRssiThreshold ?: -88) }
    var preferredSsid by remember { mutableStateOf(editingAnchor?.preferredWifiSsid.orEmpty()) }
    var draftRestored by remember { mutableStateOf(false) }
    var draftLoaded by remember { mutableStateOf(false) }

    fun serializeDraft(): String = JSONObject().apply {
        put("name", name)
        put("protocol", protocol.name)
        put("serviceUuid", serviceUuid)
        put("beaconTag", beaconTag)
        put("iBeaconUuid", iBeaconUuid)
        put("iBeaconMajor", iBeaconMajor)
        put("iBeaconMinor", iBeaconMinor)
        put("eddyNs", eddyNs)
        put("eddyInst", eddyInst)
        put("macAddress", macAddress)
        put("controlWifi", controlWifi)
        put("isSafeZone", isSafeZone)
        put("triggerRollCall", triggerRollCall)
        put("useCustomRssi", useCustomRssi)
        put("enterRssi", enterRssi)
        put("exitRssi", exitRssi)
        put("preferredSsid", preferredSsid)
    }.toString()

    fun resetToOriginal() {
        name = editingAnchor?.name.orEmpty()
        protocol = editingAnchor?.protocol ?: BeaconProtocolType.BLUEANCHOR_UUID
        serviceUuid = editingAnchor?.serviceUuid.orEmpty().ifBlank { BleCenterProtocol.BLUEANCHOR_SERVICE_UUID_STRING }
        beaconTag = editingAnchor?.beaconTag.orEmpty().ifBlank { BleCenterProtocol.DEFAULT_BEACON_TAG }
        iBeaconUuid = editingAnchor?.iBeaconUuid.orEmpty()
        iBeaconMajor = editingAnchor?.iBeaconMajor?.toString().orEmpty()
        iBeaconMinor = editingAnchor?.iBeaconMinor?.toString().orEmpty()
        eddyNs = editingAnchor?.eddystoneNamespace.orEmpty()
        eddyInst = editingAnchor?.eddystoneInstance.orEmpty()
        macAddress = editingAnchor?.macAddress.orEmpty()
        controlWifi = editingAnchor?.controlWifi ?: true
        isSafeZone = editingAnchor?.isSafeZone ?: true
        triggerRollCall = editingAnchor?.triggerDepartureRollCall ?: true
        useCustomRssi = editingAnchor?.useCustomRssi ?: false
        enterRssi = editingAnchor?.enterRssiThreshold ?: -78
        exitRssi = editingAnchor?.exitRssiThreshold ?: -88
        preferredSsid = editingAnchor?.preferredWifiSsid.orEmpty()
        draftRestored = false
        scope.launch { draftRepository.clearDraft(draftKey) }
    }

    LaunchedEffect(draftKey) {
        val raw = draftRepository.loadDraft(draftKey)
        if (!raw.isNullOrBlank()) {
            runCatching {
                val o = JSONObject(raw)
                name = o.optString("name", name)
                protocol = runCatching { BeaconProtocolType.valueOf(o.optString("protocol")) }.getOrDefault(protocol)
                serviceUuid = o.optString("serviceUuid", serviceUuid)
                beaconTag = o.optString("beaconTag", beaconTag)
                iBeaconUuid = o.optString("iBeaconUuid", iBeaconUuid)
                iBeaconMajor = o.optString("iBeaconMajor", iBeaconMajor)
                iBeaconMinor = o.optString("iBeaconMinor", iBeaconMinor)
                eddyNs = o.optString("eddyNs", eddyNs)
                eddyInst = o.optString("eddyInst", eddyInst)
                macAddress = o.optString("macAddress", macAddress)
                controlWifi = o.optBoolean("controlWifi", controlWifi)
                isSafeZone = o.optBoolean("isSafeZone", isSafeZone)
                triggerRollCall = o.optBoolean("triggerRollCall", triggerRollCall)
                useCustomRssi = o.optBoolean("useCustomRssi", useCustomRssi)
                enterRssi = o.optInt("enterRssi", enterRssi)
                exitRssi = o.optInt("exitRssi", exitRssi)
                preferredSsid = o.optString("preferredSsid", preferredSsid)
                draftRestored = true
            }
        }
        draftLoaded = true
    }

    LaunchedEffect(
        draftLoaded, name, protocol, serviceUuid, beaconTag, iBeaconUuid, iBeaconMajor, iBeaconMinor,
        eddyNs, eddyInst, macAddress, controlWifi, isSafeZone, triggerRollCall,
        useCustomRssi, enterRssi, exitRssi, preferredSsid
    ) {
        if (draftLoaded) draftRepository.saveDraft(draftKey, serializeDraft())
    }

    GuardedEditorBottomSheet(
        title = if (editingAnchor == null) "添加空间锚点" else "编辑空间锚点 · ${editingAnchor.name}",
        subtitle = "支持桌面 Mac 信标、ESP32-C3、iBeacon 或已配对设备；返回自动暂存草稿",
        onDismissAndPersistDraft = {
            scope.launch {
                draftRepository.saveDraft(draftKey, serializeDraft())
                onDismiss()
            }
        }
    ) {
        DraftRestoredBanner(visible = draftRestored, onClearOrReset = { resetToOriginal() })

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("一键识别附近空间信标", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            OutlinedButton(onClick = onToggleNearbyScan) {
                Text(if (isScanningNearby) "扫描中...（停止）" else "扫描附近信标")
            }
        }

        if (discoveredBeacons.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                discoveredBeacons.take(5).forEach { b ->
                    Surface(
                        modifier = Modifier.fillMaxWidth().clickable {
                            if (name.isBlank()) name = b.displayName
                            protocol = b.protocol
                            iBeaconUuid = b.iBeaconUuid.orEmpty()
                            iBeaconMajor = b.iBeaconMajor?.toString().orEmpty()
                            iBeaconMinor = b.iBeaconMinor?.toString().orEmpty()
                            eddyNs = b.eddystoneNamespace.orEmpty()
                            eddyInst = b.eddystoneInstance.orEmpty()
                            serviceUuid = b.serviceUuid ?: BleCenterProtocol.BLUEANCHOR_SERVICE_UUID_STRING
                            beaconTag = b.beaconTag.orEmpty()
                            macAddress = b.address
                        },
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(b.displayName, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                Text("${b.protocol.shortLabel} · ${b.address}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            StatusPill(text = "${b.rssiDbm} dBm", color = BleCenterColors.SkyBlue)
                        }
                    }
                }
            }
        }

        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            label = { Text("空间名称（如：工位、客厅、车内）") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        Text("空间能力标签（可自由组合）", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
        SwitchSettingRow(
            title = "自动控 Wi-Fi（蓝锚引擎）",
            subtitle = "进入该空间静默开 Wi-Fi，离开全部控网空间宽限后静默关 Wi-Fi",
            checked = controlWifi,
            onCheckedChange = { controlWifi = it }
        )
        SwitchSettingRow(
            title = "设为安全空间（免随身防丢误报）",
            subtitle = "在此空间内自动豁免随身物品与合盖耳机盒防丢报警",
            checked = isSafeZone,
            onCheckedChange = { isSafeZone = it }
        )
        SwitchSettingRow(
            title = "离场自动点名（防落东西）",
            subtitle = "离开该空间瞬间启动短时高频复核，核对全部「出门必带」物品",
            checked = triggerRollCall,
            onCheckedChange = { triggerRollCall = it }
        )

        Text("锚点蓝牙协议", style = MaterialTheme.typography.labelLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            BeaconProtocolType.entries.forEach { p ->
                FilterChip(selected = protocol == p, onClick = { protocol = p }, label = { Text(p.shortLabel) })
            }
        }

        when (protocol) {
            BeaconProtocolType.BLUEANCHOR_UUID -> {
                OutlinedTextField(
                    value = serviceUuid,
                    onValueChange = { serviceUuid = it.uppercase() },
                    label = { Text("Service UUID（默认兼容 mac-beacon）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = beaconTag,
                    onValueChange = { beaconTag = it },
                    label = { Text("信标名称标识（如 BA:Desktop，留空匹配全部）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            BeaconProtocolType.IBEACON -> {
                OutlinedTextField(
                    value = iBeaconUuid,
                    onValueChange = { iBeaconUuid = it.uppercase() },
                    label = { Text("iBeacon Proximity UUID") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = iBeaconMajor,
                        onValueChange = { iBeaconMajor = it.filter(Char::isDigit) },
                        label = { Text("Major") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = iBeaconMinor,
                        onValueChange = { iBeaconMinor = it.filter(Char::isDigit) },
                        label = { Text("Minor") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
            BeaconProtocolType.EDDYSTONE_UID -> {
                OutlinedTextField(
                    value = eddyNs,
                    onValueChange = { eddyNs = it.uppercase() },
                    label = { Text("Eddystone Namespace") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = eddyInst,
                    onValueChange = { eddyInst = it.uppercase() },
                    label = { Text("Eddystone Instance") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            else -> {
                OutlinedTextField(
                    value = macAddress,
                    onValueChange = { macAddress = it.uppercase() },
                    label = { Text("设备蓝牙 MAC（AA:BB:CC:DD:EE:FF）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        SwitchSettingRow(
            title = "为该空间定制进/离场 RSSI 回滞阈值",
            checked = useCustomRssi,
            onCheckedChange = { useCustomRssi = it }
        )
        if (useCustomRssi) {
            SliderSettingRow(
                title = "进场阈值",
                valueLabel = "$enterRssi dBm",
                value = enterRssi.toFloat(),
                valueRange = -92f..-60f,
                steps = 31,
                onValueChange = { enterRssi = it.roundToInt() }
            )
            SliderSettingRow(
                title = "离场阈值",
                valueLabel = "$exitRssi dBm",
                value = exitRssi.toFloat(),
                valueRange = -98f..-68f,
                steps = 29,
                onValueChange = { exitRssi = it.roundToInt() }
            )
        }

        if (controlWifi) {
            OutlinedTextField(
                value = preferredSsid,
                onValueChange = { preferredSsid = it },
                label = { Text("偏好 Wi-Fi 名称（可选，用于自愈提示）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }

        Spacer(Modifier.height(4.dp))
        Button(
            onClick = {
                val saved = SpaceAnchor(
                    id = editingAnchor?.id ?: java.util.UUID.randomUUID().toString(),
                    name = name.trim().ifBlank { "空间锚点" },
                    protocol = protocol,
                    serviceUuid = serviceUuid.trim().ifBlank { BleCenterProtocol.BLUEANCHOR_SERVICE_UUID_STRING },
                    beaconTag = beaconTag.trim(),
                    iBeaconUuid = iBeaconUuid.trim(),
                    iBeaconMajor = iBeaconMajor.toIntOrNull(),
                    iBeaconMinor = iBeaconMinor.toIntOrNull(),
                    eddystoneNamespace = eddyNs.trim(),
                    eddystoneInstance = eddyInst.trim(),
                    macAddress = macAddress.trim().uppercase(),
                    enabled = editingAnchor?.enabled ?: true,
                    controlWifi = controlWifi,
                    isSafeZone = isSafeZone,
                    triggerDepartureRollCall = triggerRollCall,
                    useCustomRssi = useCustomRssi,
                    enterRssiThreshold = enterRssi,
                    exitRssiThreshold = exitRssi.coerceAtMost(enterRssi - 3),
                    preferredWifiSsid = preferredSsid.trim()
                )
                scope.launch {
                    draftRepository.clearDraft(draftKey)
                    onSave(saved)
                }
            },
            modifier = Modifier.fillMaxWidth().height(50.dp),
            shape = RoundedCornerShape(14.dp)
        ) {
            Text(if (editingAnchor == null) "保存空间锚点" else "保存修改")
        }
    }
}
