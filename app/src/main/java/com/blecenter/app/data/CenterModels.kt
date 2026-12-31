package com.blecenter.app.data

import java.util.UUID

object BleCenterProtocol {
    /** Fixed 128-bit BLE Service UUID compatible with BlueAnchor & mac-beacon / ESP32-C3. */
    const val BLUEANCHOR_SERVICE_UUID_STRING = "7B8A4E10-9F2C-4D63-B5A1-3C8E0D4A9F01"
    val BLUEANCHOR_SERVICE_UUID: UUID = UUID.fromString(BLUEANCHOR_SERVICE_UUID_STRING)
    const val DEFAULT_BEACON_TAG = "BA:Desktop"
    const val APPLE_MANUFACTURER_ID = 0x004C
    const val EDDYSTONE_SERVICE_UUID_16 = "0000FEAA-0000-1000-8000-00805F9B34FB"
}

enum class BeaconProtocolType(val label: String, val shortLabel: String) {
    IBEACON("标准 iBeacon", "iBeacon"),
    BLUEANCHOR_UUID("蓝锚固定 UUID", "蓝锚UUID"),
    EDDYSTONE_UID("Eddystone UID", "Eddystone"),
    FIXED_MAC_BLE("通用固定 MAC BLE", "固定MAC"),
    PAIRED_ACTIVE_PROBE("已配对主动 SDP 探测", "主动探测"),
    CONNECTED_ONLY("经典/GATT 连接态监听", "连接监听")
}

enum class SpacePresenceState(val label: String) {
    UNKNOWN("等待首次探测"),
    PRESENT("在场 · 已锁定空间"),
    LEAVING_COUNTDOWN("离场宽限确认中"),
    ABSENT("已离开空间"),
    PAUSED("已暂停空间控网")
}

enum class WifiPolicyPreset(val label: String, val subtitle: String) {
    FAST("极速切换", "进场 0s 即开，离场 10s 失联即关"),
    BALANCED("均衡防误切（推荐）", "进场 2s、离场 30s + 关前二次重扫 + RSSI 回滞"),
    CONSERVATIVE("保守稳妥", "进场 5s、离场 60s + 关前重扫 + 通话/可信 Wi-Fi 保护"),
    CUSTOM("自定义", "手动微调全部宽限、回滞与保护参数")
}

enum class ItemCategory(val label: String) {
    KEYS("钥匙"),
    BAG("背包"),
    BADGE("工牌 / 门禁卡"),
    WALLET("钱包 / 证件"),
    CAMERA("相机 / 数码"),
    UMBRELLA("雨伞 / 随身物"),
    OTHER("其他物品")
}

enum class ItemAlertLevel(val label: String, val subtitle: String) {
    ADAPTIVE_SMART("智能自适应（推荐）", "戴耳机时耳机内 TTS 语音提醒，不戴耳机时通知 + 轻响强震"),
    FULL_SPEAKER_ALARM("全功率锁屏外放警报", "重要贵重物品：触发锁屏红屏与高穿透护扬声器外放警报"),
    NOTIFY_AND_VIBRATE("仅通知 + 震动", "静默低打扰提醒，适合普通物品")
}

enum class ItemGuardPhase(val label: String) {
    DISABLED("已停用"),
    WAITING_SEEN("未随行待机"),
    PROTECTED_NEAR("在身守护中"),
    SAFE_ZONE_EXEMPT("安全空间豁免中"),
    VERIFYING_MISSING("疑似离身复核中"),
    ALERTING("疑似遗落 · 已提醒"),
    DISMISSED_SESSION("本次外出已忽略"),
    SUPPRESSED("全局规则暂停")
}

enum class AudioSourceType(val label: String, val subtitle: String) {
    BUILTIN_SIREN("内置高穿透警报音", "护扬声器声学包络实时合成，零依赖不失效"),
    SYSTEM_RINGTONE("系统铃声", "使用手机内置闹钟或来电铃声"),
    CUSTOM_AUDIO("本地音频文件", "自选手机里的 MP3 / WAV / OGG 音频"),
    TTS_VOICE("中文语音播报", "循环朗读自定义提醒语音（可与警报音交替）")
}

enum class SirenTone(val label: String) {
    DUAL_FREQUENCY_SIREN("双频防盗警报（穿透力最强）"),
    HIGH_PITCH_WHISTLE("尖锐高频蜂鸣哨音"),
    RADAR_PULSE("急促高频雷达脉冲")
}

enum class DismissMode(val label: String, val hint: String) {
    SINGLE_TAP("一键点击关闭", "点击按钮立刻停止警报"),
    LONG_PRESS("长按 1.5 秒关闭", "防止放口袋时误触关闭"),
    SLIDE("滑动滑块关闭", "向右滑到底部才能停止警报")
}

enum class VibrationPattern(val label: String) {
    STRONG_CONTINUOUS("强力连续重震"),
    SOS_MORSE("SOS 紧急求救脉冲"),
    RAPID_HEARTBEAT("极速高频震动")
}

enum class UnlockedBehavior(val label: String) {
    GENTLE_NOTIFICATION("仅发轻提醒通知（不响警报）"),
    IGNORE("完全忽略不提醒"),
    ALARM_ANYWAY("依然拉响全音量警报")
}

enum class RssiAlarmAction(val label: String, val subtitle: String) {
    FULL_ALARM("直接拉满音量全套警报", "持续低于阈值后直接触发最大音量与锁屏红屏"),
    GENTLE_WARNING("温和预警（断连再全音量）", "仅中音量提示音+短震+通知，彻底断连才拉满音量"),
    TWO_STAGE_ESCALATE("分级升级（推荐）", "先温和预警提醒，若信号持续未恢复自动升级为全音量警报")
}

enum class RssiSmoothingMode(val label: String, val windowSize: Int, val alpha: Float) {
    FAST("灵敏响应", 2, 0.65f),
    BALANCED("平衡抗干扰（推荐）", 4, 0.40f),
    STABLE("极稳防误报", 6, 0.25f)
}

enum class RssiProbeState {
    IDLE,
    LIVE,
    PROBING,
    UNAVAILABLE
}

enum class ShizukuStatus(val label: String, val healthy: Boolean) {
    NOT_INSTALLED("未安装 Shizuku", false),
    NOT_RUNNING("Shizuku 服务未启动", false),
    UNAUTHORIZED("已启动 · 待授权", false),
    AUTHORIZED("已授权 · 握手中", false),
    BOUND("Shizuku 已就绪（控网 + 蓝牙底层）", true)
}

enum class LogCategory(val label: String) {
    PHONE_GUARD("手机防丢"),
    CASE_GUARD("耳机盒"),
    ITEM_GUARD("随身物品"),
    SPACE_WIFI("空间控网"),
    ROLL_CALL("离场点名"),
    ALARM("警报触发"),
    SUPPRESSED("规则拦截"),
    SHIZUKU("Shizuku"),
    KEEPALIVE("保活系统")
}

enum class CaseDetectionTrack(val label: String, val subtitle: String) {
    AUTO_DUAL("双轨自动（推荐）", "同时支持外置微型 BLE 信标与原生充电盒 BLE 指纹探测"),
    BEACON_ONLY("外置微型 BLE 信标", "固定 MAC / iBeacon 精准监测，息屏 100% 稳定"),
    NATIVE_SIGNATURE("原生充电盒 BLE 指纹", "使用差分探针提取的厂商 ID 与载荷前缀探测空盒")
}

enum class CaseAlertMode(val label: String, val subtitle: String) {
    EARBUD_TTS_AND_NOTIFY("耳机内语音播报 + 通知轻震（推荐）", "蓝牙耳机通道闪避音乐播报提示语，私密不社死"),
    EARBUD_TTS_AND_POPUP("耳机内语音 + 手机锁屏强震", "耳机内播报同时点亮手机提醒并加强震动"),
    FULL_SPEAKER_ALARM("全套高穿透外放警报", "调用主警报引擎拉满外放与锁屏红屏")
}

enum class ClosedCaseAlertMode(val label: String, val subtitle: String) {
    PHONE_NOTIFY_AND_CHIME("手机通知 + 轻响震动（推荐）", "高优遗落通知 + 柔和双音提示与震动"),
    NOTIFICATION_ONLY("仅手机通知 + 震动", "完全静音提醒，适合办公或安静环境"),
    PHONE_FULL_ALARM("锁屏全音量高穿透警报", "调用主警报引擎拉满外放与锁屏红屏")
}

enum class CaseGuardPhase(val label: String) {
    DISABLED("未开启"),
    WAITING_EARBUDS("待机零耗电 · 等待耳机连接"),
    GRACE_PERIOD("耳机已连 · 宽限期探测中"),
    PROTECTED_NEAR("耳机盒在身 · 信号正常"),
    VERIFYING_MISSING("未检测到耳机盒 · 复核确认中"),
    ALERTING("疑似遗落耳机盒 · 已提醒"),
    CLOSED_WAITING_SEEN("合盖待布防 · 靠近即激活"),
    CLOSED_PROTECTED_NEAR("合盖整盒在身 · 信号正常"),
    CLOSED_SAFE_ZONE("合盖整盒 · 安全空间豁免中"),
    CLOSED_VERIFYING_MISSING("合盖整盒远离 · 复核确认中"),
    CLOSED_ALERTING("合盖整盒疑似遗落 · 已提醒"),
    DISMISSED_SESSION("本次提醒已忽略"),
    SUPPRESSED("当前环境规则暂停")
}

enum class CaseProbeStep {
    IDLE,
    SCANNING_NEAR,
    NEAR_CAPTURED,
    SCANNING_FAR,
    DIFF_READY
}

enum class ProbeConfidence(val label: String) {
    HIGH("高匹配（极可能是耳机盒）"),
    MEDIUM("中匹配（建议复测确认）"),
    LOW("弱特征（可能为环境干扰）")
}

/**
 * Fixed physical space anchor (e.g. Room, Desk, Office, Car).
 * Each anchor independently toggles three capabilities:
 * - [controlWifi]: participates in BlueAnchor silent Wi-Fi on/off
 * - [isSafeZone]: exempts personal items & closed earbud case from false alarms while present
 * - [triggerDepartureRollCall]: checks required personal items on PRESENT -> ABSENT edge
 */
data class SpaceAnchor(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val protocol: BeaconProtocolType = BeaconProtocolType.BLUEANCHOR_UUID,
    val serviceUuid: String = BleCenterProtocol.BLUEANCHOR_SERVICE_UUID_STRING,
    val beaconTag: String = BleCenterProtocol.DEFAULT_BEACON_TAG,
    val iBeaconUuid: String = "",
    val iBeaconMajor: Int? = null,
    val iBeaconMinor: Int? = null,
    val eddystoneNamespace: String = "",
    val eddystoneInstance: String = "",
    val macAddress: String = "",
    val enabled: Boolean = true,
    val controlWifi: Boolean = true,
    val isSafeZone: Boolean = true,
    val triggerDepartureRollCall: Boolean = true,
    val useCustomRssi: Boolean = false,
    val enterRssiThreshold: Int = -78,
    val exitRssiThreshold: Int = -88,
    val preferredWifiSsid: String = "",
    val calibratedTxPower: Int = -59
)

/**
 * Personal carried item tracked via iBeacon, Eddystone, BlueAnchor UUID, or fixed-MAC BLE tag.
 */
data class TrackedItem(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val category: ItemCategory = ItemCategory.KEYS,
    val protocol: BeaconProtocolType = BeaconProtocolType.IBEACON,
    val iBeaconUuid: String = "",
    val iBeaconMajor: Int? = null,
    val iBeaconMinor: Int? = null,
    val eddystoneNamespace: String = "",
    val eddystoneInstance: String = "",
    val serviceUuid: String = "",
    val beaconTag: String = "",
    val macAddress: String = "",
    val enabled: Boolean = true,
    val requiredOnDeparture: Boolean = true,
    val exemptInSafeZone: Boolean = true,
    val rssiThresholdDbm: Int = -84,
    val missingTimeoutSeconds: Int = 25,
    val alertCooldownSeconds: Int = 120,
    val alertLevel: ItemAlertLevel = ItemAlertLevel.ADAPTIVE_SMART,
    val calibratedTxPower: Int = -59,
    val lastSeenAtMs: Long = 0L,
    val lastSeenSpaceName: String = ""
)

data class CenterSettings(
    // Global master switch & snooze
    val isArmed: Boolean = true,
    val snoozeUntilMs: Long = 0L,

    // ===== Module 1: Phone Anti-Lost (WristGuard v2.1.0 parity) =====
    val watchedAddresses: Set<String> = emptySet(),
    val watchedNames: Map<String, String> = emptyMap(),
    val monitorAllDevices: Boolean = false,
    val gracePeriodSeconds: Int = 8,
    val showCountdownNotification: Boolean = true,
    val unlockedBehavior: UnlockedBehavior = UnlockedBehavior.GENTLE_NOTIFICATION,
    val onlyTriggerWhenLocked: Boolean = false,
    val ignoreManualBluetoothOff: Boolean = true,
    val ignoreAirplaneMode: Boolean = true,
    val pauseWhileCharging: Boolean = false,
    val pauseDuringPhoneCall: Boolean = true,
    val enableTrustedWifi: Boolean = false,
    val trustedWifiSsids: Set<String> = emptySet(),
    val respectSystemSleepDnd: Boolean = true,
    val enableQuietHours: Boolean = true,
    val quietStartMinutes: Int = 23 * 60 + 30,
    val quietEndMinutes: Int = 7 * 60 + 30,
    val alarmCooldownSeconds: Int = 30,
    val phoneExemptInSafeZone: Boolean = false,

    // Phone 4-channel RSSI & Classic fast probe
    val enableRssiMonitor: Boolean = true,
    val rssiThresholdDbm: Int = -82,
    val rssiHoldSeconds: Int = 6,
    val rssiHysteresisDbm: Int = 5,
    val rssiSampleIntervalSeconds: Int = 2,
    val rssiSmoothingMode: RssiSmoothingMode = RssiSmoothingMode.BALANCED,
    val rssiAlarmAction: RssiAlarmAction = RssiAlarmAction.TWO_STAGE_ESCALATE,
    val rssiEscalateAfterSeconds: Int = 10,
    val rssiAutoStopOnRecovery: Boolean = true,
    val enableRssiGattChannel: Boolean = true,
    val rssiEnableScanFallback: Boolean = true,
    val enableRssiShizukuChannel: Boolean = true,
    val enableShizukuLstoEarlyAlarm: Boolean = true,
    val enableClassicFastProbe: Boolean = true,
    val classicProbeIntervalSeconds: Int = 3,
    val rssiBeaconAddresses: Set<String> = emptySet(),
    val rssiBeaconNames: Map<String, String> = emptyMap(),
    val enableBeaconLostAlarm: Boolean = true,
    val beaconLostTimeoutSeconds: Int = 20,
    val rssiRespectSuppressionRules: Boolean = true,

    // ===== Alarm Engine (Speaker-safe 4-in-1 + Lock screen) =====
    val audioSourceType: AudioSourceType = AudioSourceType.BUILTIN_SIREN,
    val sirenTone: SirenTone = SirenTone.DUAL_FREQUENCY_SIREN,
    val systemRingtoneUri: String = "",
    val systemRingtoneTitle: String = "系统默认闹钟",
    val customAudioUri: String = "",
    val customAudioTitle: String = "未选择本地音频",
    val ttsText: String = "警告！您的智能手表已断开连接，请检查是否忘带手机！",
    val ttsRate: Float = 1.15f,
    val ttsAlternateWithSiren: Boolean = true,
    val targetVolumePercent: Int = 100,
    val overrideDndAndSilent: Boolean = true,
    val restoreVolumeAfterStop: Boolean = true,
    val forceSpeakerphone: Boolean = true,
    val volumeRampSeconds: Int = 0,
    val maxAlarmDurationSeconds: Int = 180,
    val showLockScreenPopup: Boolean = true,
    val dismissMode: DismissMode = DismissMode.LONG_PRESS,
    val enableVibration: Boolean = true,
    val vibrationPattern: VibrationPattern = VibrationPattern.STRONG_CONTINUOUS,
    val enableFlashlightStrobe: Boolean = false,
    val autoStopOnReconnect: Boolean = true,
    val reconnectFeedbackBeep: Boolean = true,

    // ===== Module 2: Earbud Case Dual-Track Guard =====
    val enableCaseGuard: Boolean = false,
    val caseTriggerEarbudAddresses: Set<String> = emptySet(),
    val caseTriggerEarbudNames: Map<String, String> = emptyMap(),
    val caseDetectionTrack: CaseDetectionTrack = CaseDetectionTrack.AUTO_DUAL,
    val caseBeaconAddress: String = "",
    val caseBeaconName: String = "",
    val caseNativeAddress: String = "",
    val caseNativeMfgId: Int = -1,
    val caseNativeMfgPrefixHex: String = "",
    val caseNativeServiceUuid: String = "",
    val caseNativeLabel: String = "",
    val caseConnectGraceSeconds: Int = 20,
    val caseMissingTimeoutSeconds: Int = 38,
    val caseRssiThresholdDbm: Int = -82,
    val caseAlertMode: CaseAlertMode = CaseAlertMode.EARBUD_TTS_AND_NOTIFY,
    val caseAlertTtsText: String = "注意，未检测到您的耳机盒，请检查是否忘带！",
    val caseAlertRepeatCount: Int = 2,
    val caseAlertCooldownSeconds: Int = 120,
    val caseSkipOnTrustedWifi: Boolean = false,
    val caseExemptInSafeZone: Boolean = false,
    val caseMotionAntiFalseAlarm: Boolean = false,
    val enableClosedCaseGuard: Boolean = false,
    val closedCaseMissingTimeoutSeconds: Int = 38,
    val closedCaseRssiThresholdDbm: Int = -84,
    val closedCaseAlertMode: ClosedCaseAlertMode = ClosedCaseAlertMode.PHONE_NOTIFY_AND_CHIME,
    val closedCaseSkipOnTrustedWifi: Boolean = true,
    val closedCaseExemptInSafeZone: Boolean = true,
    val closedCaseIncludeInRollCall: Boolean = false,
    val closedCaseAlertCooldownSeconds: Int = 180,

    // ===== Module 3: Space Anchors & BlueAnchor Wi-Fi Control =====
    val enableSpaceWifiControl: Boolean = true,
    val wifiPreset: WifiPolicyPreset = WifiPolicyPreset.BALANCED,
    val enterDebounceSeconds: Int = 2,
    val exitGraceSeconds: Int = 30,
    val confirmRescanBeforeWifiOff: Boolean = true,
    val rssiHysteresisEnabled: Boolean = true,
    val defaultSpaceEnterRssi: Int = -78,
    val defaultSpaceExitRssi: Int = -88,
    val spaceBeaconTimeoutSeconds: Int = 18,
    val spaceActiveProbeIntervalSeconds: Int = 20,
    val pauseWifiWhenBluetoothOff: Boolean = true,
    val pauseWifiInAirplaneMode: Boolean = true,
    val pauseWifiWhenHotspotActive: Boolean = true,
    val pauseWifiInCall: Boolean = true,
    val pauseWifiOnTrustedWifi: Boolean = false,
    val manualWifiOverrideCooldownMinutes: Int = 10,
    val enableWifiSelfHeal: Boolean = false,
    val selfHealNoInternetSeconds: Int = 45,
    val selfHealCooldownMinutes: Int = 10,
    val notifyOnShizukuDrop: Boolean = true,
    val notifyOnWifiSwitch: Boolean = false,
    val spaceAnchors: List<SpaceAnchor> = emptyList(),

    // ===== Module 4 & 5: Generic Tracked Items & Departure Roll-Call =====
    val trackedItems: List<TrackedItem> = emptyList(),
    val enableDepartureRollCall: Boolean = true,
    val rollCallVerifySeconds: Int = 5,
    val rollCallCooldownSeconds: Int = 180,

    // ===== Keep-Alive & System =====
    val autoStartOnBoot: Boolean = true,
    val pollIntervalSeconds: Int = 3,
    val requireAllChannelsDisconnected: Boolean = true,
    val enableWatchdogAlarm: Boolean = true,
    val watchdogIntervalMinutes: Int = 15,
    val enableSilentAudioKeepAlive: Boolean = false,
    val enableNotificationListenerWatchdog: Boolean = true,
    val enableAccessibilityWatchdog: Boolean = true,
    val showDetailedNotification: Boolean = true
) {
    fun isSnoozed(nowMs: Long = System.currentTimeMillis()): Boolean = snoozeUntilMs > nowMs
    fun isEffectivelyActive(nowMs: Long = System.currentTimeMillis()): Boolean = isArmed && !isSnoozed(nowMs)
    fun hasCaseBeaconBound(): Boolean = caseBeaconAddress.isNotBlank()
    fun hasCaseNativeBound(): Boolean =
        caseNativeAddress.isNotBlank() || caseNativeMfgId >= 0 || caseNativeServiceUuid.isNotBlank()
    fun hasAnyCaseTargetBound(): Boolean = hasCaseBeaconBound() || hasCaseNativeBound()
    fun hasClosedCaseTargetBound(): Boolean = hasAnyCaseTargetBound() || caseTriggerEarbudAddresses.isNotEmpty()
    fun enabledSpaceAnchors(): List<SpaceAnchor> = spaceAnchors.filter { it.enabled }
    fun enabledWifiSpaceAnchors(): List<SpaceAnchor> = spaceAnchors.filter { it.enabled && it.controlWifi }
    fun enabledTrackedItems(): List<TrackedItem> = trackedItems.filter { it.enabled }

    fun withWifiPreset(targetPreset: WifiPolicyPreset): CenterSettings = when (targetPreset) {
        WifiPolicyPreset.FAST -> copy(
            wifiPreset = WifiPolicyPreset.FAST,
            enterDebounceSeconds = 0,
            exitGraceSeconds = 10,
            confirmRescanBeforeWifiOff = false,
            rssiHysteresisEnabled = false,
            spaceBeaconTimeoutSeconds = 10,
            pauseWifiOnTrustedWifi = false,
            manualWifiOverrideCooldownMinutes = 3
        )
        WifiPolicyPreset.BALANCED -> copy(
            wifiPreset = WifiPolicyPreset.BALANCED,
            enterDebounceSeconds = 2,
            exitGraceSeconds = 30,
            confirmRescanBeforeWifiOff = true,
            rssiHysteresisEnabled = true,
            defaultSpaceEnterRssi = -78,
            defaultSpaceExitRssi = -88,
            spaceBeaconTimeoutSeconds = 18,
            pauseWifiWhenBluetoothOff = true,
            pauseWifiInAirplaneMode = true,
            pauseWifiWhenHotspotActive = true,
            pauseWifiInCall = true,
            pauseWifiOnTrustedWifi = false,
            manualWifiOverrideCooldownMinutes = 10
        )
        WifiPolicyPreset.CONSERVATIVE -> copy(
            wifiPreset = WifiPolicyPreset.CONSERVATIVE,
            enterDebounceSeconds = 5,
            exitGraceSeconds = 60,
            confirmRescanBeforeWifiOff = true,
            rssiHysteresisEnabled = true,
            defaultSpaceEnterRssi = -82,
            defaultSpaceExitRssi = -92,
            spaceBeaconTimeoutSeconds = 25,
            pauseWifiWhenBluetoothOff = true,
            pauseWifiInAirplaneMode = true,
            pauseWifiWhenHotspotActive = true,
            pauseWifiInCall = true,
            pauseWifiOnTrustedWifi = true,
            manualWifiOverrideCooldownMinutes = 20
        )
        WifiPolicyPreset.CUSTOM -> copy(wifiPreset = WifiPolicyPreset.CUSTOM)
    }
}

data class BluetoothDeviceUiInfo(
    val address: String,
    val name: String,
    val typeLabel: String,
    val isBonded: Boolean,
    val isConnected: Boolean,
    val isGattConnected: Boolean,
    val isWatched: Boolean,
    val isWatchLikely: Boolean,
    val isEarbudLikely: Boolean = false,
    val rssiDbm: Int? = null,
    val rssiSource: String? = null,
    val rssiProbeState: RssiProbeState = RssiProbeState.IDLE
)

data class DiscoveredBleBeacon(
    val key: String,
    val address: String,
    val displayName: String,
    val protocol: BeaconProtocolType,
    val rssiDbm: Int,
    val vendorLabel: String,
    val lastSeenMs: Long,
    val iBeaconUuid: String? = null,
    val iBeaconMajor: Int? = null,
    val iBeaconMinor: Int? = null,
    val txPower: Int? = null,
    val eddystoneNamespace: String? = null,
    val eddystoneInstance: String? = null,
    val batteryPercent: Int? = null,
    val batteryMv: Int? = null,
    val temperatureC: Float? = null,
    val serviceUuid: String? = null,
    val beaconTag: String? = null,
    val manufacturerId: Int? = null,
    val manufacturerHexPrefix: String = ""
)

data class CaseProbeCandidateUi(
    val id: String,
    val title: String,
    val address: String,
    val vendorLabel: String,
    val manufacturerId: Int?,
    val manufacturerHexPrefix: String,
    val serviceUuid: String?,
    val nearRssiDbm: Int,
    val farRssiDbm: Int?,
    val rssiDropDbm: Int,
    val nearPackets: Int,
    val farPackets: Int,
    val confidence: ProbeConfidence,
    val reason: String
)

data class CaseGuardRuntimeUi(
    val phase: CaseGuardPhase = CaseGuardPhase.DISABLED,
    val activeEarbudName: String? = null,
    val activeEarbudAddress: String? = null,
    val caseRssiDbm: Int? = null,
    val caseSignalSource: String? = null,
    val caseLastSeenMs: Long = 0L,
    val statusDetail: String = "未启用耳机盒伴随守护",
    val probeStep: CaseProbeStep = CaseProbeStep.IDLE,
    val probeRemainingSec: Int = 0,
    val probeNearPacketTotal: Int = 0,
    val probeFarPacketTotal: Int = 0,
    val probeSummary: String? = null,
    val probeCandidates: List<CaseProbeCandidateUi> = emptyList()
)

data class BoundBeaconUiInfo(
    val address: String,
    val name: String,
    val rssiDbm: Int? = null,
    val rssiSource: String? = null,
    val lastSeenMs: Long = 0L,
    val isActive: Boolean = false
)

data class LiveSpaceAnchorStatus(
    val anchorId: String,
    val name: String,
    val protocol: BeaconProtocolType,
    val enabled: Boolean,
    val present: Boolean,
    val rssiDbm: Int? = null,
    val batteryPercent: Int? = null,
    val lastSeenMs: Long = 0L,
    val detail: String = ""
)

data class LiveTrackedItemStatus(
    val itemId: String,
    val name: String,
    val category: ItemCategory,
    val protocol: BeaconProtocolType,
    val phase: ItemGuardPhase,
    val rssiDbm: Int? = null,
    val estimatedMeters: Float? = null,
    val batteryPercent: Int? = null,
    val batteryMv: Int? = null,
    val temperatureC: Float? = null,
    val lastSeenMs: Long = 0L,
    val lastSeenSpaceName: String = "",
    val detail: String = ""
)

data class RadarTarget(
    val id: String,
    val title: String,
    val subtitle: String,
    val protocol: BeaconProtocolType,
    val iBeaconUuid: String = "",
    val iBeaconMajor: Int? = null,
    val iBeaconMinor: Int? = null,
    val eddystoneNamespace: String = "",
    val eddystoneInstance: String = "",
    val serviceUuid: String = "",
    val beaconTag: String = "",
    val macAddress: String = "",
    val calibratedTxPower: Int = -59,
    val lastSeenSpaceName: String = ""
)

data class RadarLiveState(
    val activeTarget: RadarTarget? = null,
    val liveRssiDbm: Int? = null,
    val smoothedRssiDbm: Int? = null,
    val estimatedMeters: Float? = null,
    val proximityLabel: String = "搜寻信号中...",
    val proximityProgress: Float = 0f,
    val rssiHistory: List<Int> = emptyList(),
    val packetCount: Int = 0,
    val lastPacketMs: Long = 0L,
    val batteryPercent: Int? = null,
    val batteryMv: Int? = null,
    val temperatureC: Float? = null,
    val soundFeedbackEnabled: Boolean = false,
    val hapticFeedbackEnabled: Boolean = true
)

data class CenterRuntimeState(
    val serviceRunning: Boolean = false,
    val isBluetoothEnabled: Boolean = true,
    val shizukuStatus: ShizukuStatus = ShizukuStatus.NOT_INSTALLED,
    val shizukuDiagnosticSummary: String? = null,
    val isRunningShizukuDiagnostic: Boolean = false,

    // Phone anti-lost runtime
    val knownDevices: List<BluetoothDeviceUiInfo> = emptyList(),
    val boundBeacons: List<BoundBeaconUiInfo> = emptyList(),
    val classicProbeRttMs: Map<String, Long> = emptyMap(),
    val connectedWatchedCount: Int = 0,
    val totalWatchedCount: Int = 0,
    val countdownDeviceAddress: String? = null,
    val countdownDeviceName: String? = null,
    val countdownRemainingSec: Int = 0,
    val rssiWarningDeviceAddress: String? = null,
    val rssiWarningDeviceName: String? = null,
    val rssiWarningDbm: Int? = null,
    val rssiWarningStatusText: String? = null,
    val activeAlarmDeviceAddress: String? = null,
    val activeAlarmDeviceName: String? = null,
    val activeAlarmReason: String? = null,
    val activeAlarmSinceMs: Long = 0L,
    val activeAlarmIsRssi: Boolean = false,
    val isTestAlarm: Boolean = false,

    // Earbud case guard runtime
    val caseGuard: CaseGuardRuntimeUi = CaseGuardRuntimeUi(),

    // Space anchors & BlueAnchor Wi-Fi runtime
    val spacePresenceState: SpacePresenceState = SpacePresenceState.UNKNOWN,
    val activeSpaceAnchorNames: List<String> = emptyList(),
    val activeSafeZoneNames: List<String> = emptyList(),
    val spaceBestRssi: Int? = null,
    val spaceLeavingRemainingSeconds: Int? = null,
    val wifiEnabled: Boolean = false,
    val wifiConnectedSsid: String? = null,
    val wifiHasInternet: Boolean = false,
    val wifiLastActionSummary: String = "等待空间信标探测",
    val wifiLastActionTimeMs: Long = 0L,
    val wifiManualOverrideUntilMs: Long = 0L,
    val spaceStatuses: List<LiveSpaceAnchorStatus> = emptyList(),

    // Generic tracked items & departure roll-call runtime
    val itemStatuses: List<LiveTrackedItemStatus> = emptyList(),
    val rollCallInProgressForSpace: String? = null,
    val lastRollCallSummary: String? = null,

    // Discovery & Radar runtime
    val discoveredBeacons: List<DiscoveredBleBeacon> = emptyList(),
    val isScanningNearbyBle: Boolean = false,
    val activeHardwareFilterCount: Int = 0,
    val currentScanModeLabel: String = "低功耗硬件过滤",
    val radar: RadarLiveState = RadarLiveState(),

    // Environment & Keep-alive runtime
    val suppressionStatus: String? = null,
    val isCharging: Boolean = false,
    val isScreenLocked: Boolean = false,
    val lastHeartbeatMs: Long = 0L,
    val notificationListenerBound: Boolean = false,
    val accessibilityServiceBound: Boolean = false,
    val companionAssociatedAddresses: Set<String> = emptySet()
)

data class EventLogEntry(
    val id: Long,
    val timestampMs: Long,
    val category: LogCategory,
    val title: String,
    val detail: String
)
