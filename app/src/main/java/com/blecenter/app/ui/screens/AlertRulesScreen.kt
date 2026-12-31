package com.blecenter.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.blecenter.app.data.AudioSourceType
import com.blecenter.app.data.CenterRuntimeState
import com.blecenter.app.data.CenterSettings
import com.blecenter.app.data.DismissMode
import com.blecenter.app.data.DraftRepository
import com.blecenter.app.data.SirenTone
import com.blecenter.app.data.UnlockedBehavior
import com.blecenter.app.data.VibrationPattern
import com.blecenter.app.ui.components.DraftRestoredBanner
import com.blecenter.app.ui.components.GuardedEditorBottomSheet
import com.blecenter.app.ui.components.PrecisionCard
import com.blecenter.app.ui.components.SliderSettingRow
import com.blecenter.app.ui.components.SwitchSettingRow
import com.blecenter.app.ui.components.formatQuietTime
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AlertRulesScreen(
    settings: CenterSettings,
    runtime: CenterRuntimeState,
    draftRepository: DraftRepository,
    onUpdateSettings: ((CenterSettings) -> CenterSettings) -> Unit
) {
    val scope = rememberCoroutineScope()
    var showTtsEditor by remember { mutableStateOf(false) }
    var showTrustedWifiEditor by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. Acoustic & Lockscreen Alarm Engine
        item(key = "alert_audio_card") {
            PrecisionCard {
                Text("护扬声器四合一警报引擎（手机防丢 & 贵重物品）", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AudioSourceType.entries.forEach { src ->
                        FilterChip(
                            selected = settings.audioSourceType == src,
                            onClick = { onUpdateSettings { it.copy(audioSourceType = src) } },
                            label = { Text(src.label) }
                        )
                    }
                }
                if (settings.audioSourceType == AudioSourceType.BUILTIN_SIREN) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SirenTone.entries.forEach { tone ->
                            FilterChip(
                                selected = settings.sirenTone == tone,
                                onClick = { onUpdateSettings { it.copy(sirenTone = tone) } },
                                label = { Text(tone.label.substringBefore("（")) }
                            )
                        }
                    }
                }
                SliderSettingRow(
                    title = "警报强制音量",
                    valueLabel = "${settings.targetVolumePercent}%",
                    value = settings.targetVolumePercent.toFloat(),
                    valueRange = 30f..100f,
                    steps = 13,
                    onValueChange = { v -> onUpdateSettings { it.copy(targetVolumePercent = v.roundToInt()) } }
                )
                SwitchSettingRow(
                    title = "穿透白天静音与普通勿扰",
                    subtitle = "停止警报后自动恢复原音量与响铃状态",
                    checked = settings.overrideDndAndSilent,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(overrideDndAndSilent = v) } }
                )
                SwitchSettingRow(
                    title = "强制通过手机本体扬声器外放",
                    subtitle = "即便已连蓝牙耳机也能让手机自身高声呼救",
                    checked = settings.forceSpeakerphone,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(forceSpeakerphone = v) } }
                )
                SwitchSettingRow(
                    title = "锁屏点亮全屏红屏警报页",
                    checked = settings.showLockScreenPopup,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(showLockScreenPopup = v) } }
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DismissMode.entries.forEach { mode ->
                        FilterChip(
                            selected = settings.dismissMode == mode,
                            onClick = { onUpdateSettings { it.copy(dismissMode = mode) } },
                            label = { Text(mode.label) }
                        )
                    }
                }
                SwitchSettingRow(
                    title = "震动警示",
                    checked = settings.enableVibration,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(enableVibration = v) } }
                )
                if (settings.enableVibration) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        VibrationPattern.entries.forEach { pat ->
                            FilterChip(
                                selected = settings.vibrationPattern == pat,
                                onClick = { onUpdateSettings { it.copy(vibrationPattern = pat) } },
                                label = { Text(pat.label) }
                            )
                        }
                    }
                }
                SwitchSettingRow(
                    title = "相机闪光灯高频爆闪",
                    checked = settings.enableFlashlightStrobe,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(enableFlashlightStrobe = v) } }
                )
                OutlinedButton(onClick = { showTtsEditor = true }, modifier = Modifier.fillMaxWidth()) {
                    Text("自定义手机防丢 & 耳机盒语音播报文案")
                }
            }
        }

        // 2. Night Sleep & System DND Dual-Safety Card
        item(key = "alert_night_card") {
            PrecisionCard {
                Text("夜间睡眠双保险防误报", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                SwitchSettingRow(
                    title = "跟随系统睡眠 / 勿扰模式自动静默（推荐）",
                    subtitle = "精准区分白天普通静音（仍强响）与系统睡眠/勿扰（自动静默，防止手表夜间深睡断连吵醒）",
                    checked = settings.respectSystemSleepDnd,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(respectSystemSleepDnd = v) } }
                )
                SwitchSettingRow(
                    title = "定时夜间免打扰时段（${formatQuietTime(settings.quietStartMinutes)} – ${formatQuietTime(settings.quietEndMinutes)}）",
                    subtitle = "覆盖手表断连、耳机盒与随身物品全部提醒通道",
                    checked = settings.enableQuietHours,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(enableQuietHours = v) } }
                )
            }
        }

        // 3. Space Safe-Zone Cross-Module Exemption Matrix
        item(key = "alert_safezone_matrix") {
            PrecisionCard {
                Text("安全空间联动豁免总表", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    "通用随身物品与合盖耳机盒默认在安全空间内自动豁免误报；手机防丢与戴耳机查空盒默认保持独立守护，可在此按需微调：",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                SwitchSettingRow(
                    title = "在安全空间内也暂停「手表防丢手机」",
                    subtitle = "默认关闭：开启后在家/工位把手机放桌上去倒水不会响警报",
                    checked = settings.phoneExemptInSafeZone,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(phoneExemptInSafeZone = v) } }
                )
                SwitchSettingRow(
                    title = "在安全空间内也暂停「戴耳机查空盒」",
                    checked = settings.caseExemptInSafeZone,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(caseExemptInSafeZone = v) } }
                )
                SwitchSettingRow(
                    title = "在安全空间内自动豁免「合盖整盒防丢」",
                    checked = settings.closedCaseExemptInSafeZone,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(closedCaseExemptInSafeZone = v) } }
                )
            }
        }

        // 4. General Anti-False-Alarm & Trusted Wi-Fi
        item(key = "alert_scene_rules") {
            PrecisionCard {
                Text("场景免打扰与可信 Wi-Fi", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    UnlockedBehavior.entries.forEach { beh ->
                        FilterChip(
                            selected = settings.unlockedBehavior == beh,
                            onClick = { onUpdateSettings { it.copy(unlockedBehavior = beh) } },
                            label = { Text("解锁:${beh.label.substringBefore("（")}") }
                        )
                    }
                }
                SwitchSettingRow(
                    title = "主动关闭手机蓝牙时不误报",
                    checked = settings.ignoreManualBluetoothOff,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(ignoreManualBluetoothOff = v) } }
                )
                SwitchSettingRow(
                    title = "飞行模式暂停报警",
                    checked = settings.ignoreAirplaneMode,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(ignoreAirplaneMode = v) } }
                )
                SwitchSettingRow(
                    title = "通话中暂停报警",
                    checked = settings.pauseDuringPhoneCall,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(pauseDuringPhoneCall = v) } }
                )
                SwitchSettingRow(
                    title = "充电时暂停手机防丢",
                    checked = settings.pauseWhileCharging,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(pauseWhileCharging = v) } }
                )
                SwitchSettingRow(
                    title = "可信 Wi-Fi 白名单免打扰",
                    subtitle = if (settings.trustedWifiSsids.isEmpty()) "尚未添加可信 Wi-Fi" else "已添加：${settings.trustedWifiSsids.joinToString("、")}",
                    checked = settings.enableTrustedWifi,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(enableTrustedWifi = v) } }
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { showTrustedWifiEditor = true }) {
                        Text("管理可信 Wi-Fi")
                    }
                    if (!runtime.wifiConnectedSsid.isNullOrBlank()) {
                        OutlinedButton(onClick = {
                            val ssid = runtime.wifiConnectedSsid
                            onUpdateSettings { it.copy(enableTrustedWifi = true, trustedWifiSsids = it.trustedWifiSsids + ssid) }
                        }) {
                            Text("加入当前「${runtime.wifiConnectedSsid}」")
                        }
                    }
                }
            }
        }
    }

    // Persistent-draft TTS Text Editor Sheet
    if (showTtsEditor) {
        val draftKey = "tts_texts"
        var phoneTts by remember { mutableStateOf(settings.ttsText) }
        var caseTts by remember { mutableStateOf(settings.caseAlertTtsText) }
        var restored by remember { mutableStateOf(false) }
        var loaded by remember { mutableStateOf(false) }

        LaunchedEffect(Unit) {
            draftRepository.loadDraft(draftKey)?.let { raw ->
                runCatching {
                    val o = org.json.JSONObject(raw)
                    phoneTts = o.optString("phoneTts", phoneTts)
                    caseTts = o.optString("caseTts", caseTts)
                    restored = true
                }
            }
            loaded = true
        }
        LaunchedEffect(loaded, phoneTts, caseTts) {
            if (loaded) {
                val payload = org.json.JSONObject().apply {
                    put("phoneTts", phoneTts)
                    put("caseTts", caseTts)
                }.toString()
                draftRepository.saveDraft(draftKey, payload)
            }
        }

        GuardedEditorBottomSheet(
            title = "自定义语音播报文案",
            subtitle = "返回自动暂存草稿，绝不丢失已写内容",
            onDismissAndPersistDraft = { showTtsEditor = false }
        ) {
            DraftRestoredBanner(visible = restored) {
                phoneTts = settings.ttsText
                caseTts = settings.caseAlertTtsText
                restored = false
                scope.launch { draftRepository.clearDraft(draftKey) }
            }
            OutlinedTextField(
                value = phoneTts,
                onValueChange = { phoneTts = it },
                label = { Text("手机防丢警报语音文案") },
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = caseTts,
                onValueChange = { caseTts = it },
                label = { Text("耳机盒遗落（耳机内 TTS）播报文案") },
                modifier = Modifier.fillMaxWidth()
            )
            Button(
                onClick = {
                    onUpdateSettings { it.copy(ttsText = phoneTts.trim(), caseAlertTtsText = caseTts.trim()) }
                    scope.launch {
                        draftRepository.clearDraft(draftKey)
                        showTtsEditor = false
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text("保存语音文案") }
        }
    }

    // Persistent-draft Trusted Wi-Fi Editor Sheet
    if (showTrustedWifiEditor) {
        val draftKey = "trusted_wifi_input"
        var ssidInput by remember { mutableStateOf("") }
        var restored by remember { mutableStateOf(false) }
        var loaded by remember { mutableStateOf(false) }

        LaunchedEffect(Unit) {
            draftRepository.loadDraft(draftKey)?.let { raw ->
                ssidInput = raw
                restored = true
            }
            loaded = true
        }
        LaunchedEffect(loaded, ssidInput) {
            if (loaded && ssidInput.isNotBlank()) draftRepository.saveDraft(draftKey, ssidInput)
        }

        GuardedEditorBottomSheet(
            title = "管理可信 Wi-Fi 白名单",
            subtitle = "多个 SSID 可逐条添加；未提交输入返回自动暂存",
            onDismissAndPersistDraft = { showTrustedWifiEditor = false }
        ) {
            DraftRestoredBanner(visible = restored) {
                ssidInput = ""
                restored = false
                scope.launch { draftRepository.clearDraft(draftKey) }
            }
            OutlinedTextField(
                value = ssidInput,
                onValueChange = { ssidInput = it },
                label = { Text("输入 Wi-Fi 名称（SSID）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Button(
                onClick = {
                    val trimmed = ssidInput.trim()
                    if (trimmed.isNotBlank()) {
                        onUpdateSettings { it.copy(trustedWifiSsids = it.trustedWifiSsids + trimmed) }
                        ssidInput = ""
                        restored = false
                        scope.launch { draftRepository.clearDraft(draftKey) }
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text("添加到白名单") }

            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                settings.trustedWifiSsids.forEach { ssid ->
                    FilterChip(
                        selected = true,
                        onClick = { onUpdateSettings { it.copy(trustedWifiSsids = it.trustedWifiSsids - ssid) } },
                        label = { Text("$ssid  ×") }
                    )
                }
            }
        }
    }
}
