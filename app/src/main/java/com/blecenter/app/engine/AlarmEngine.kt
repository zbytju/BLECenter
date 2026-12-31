package com.blecenter.app.engine

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.speech.tts.TextToSpeech
import com.blecenter.app.data.AudioSourceType
import com.blecenter.app.data.CaseAlertMode
import com.blecenter.app.data.CenterSettings
import com.blecenter.app.data.CenterStateHolder
import com.blecenter.app.data.ClosedCaseAlertMode
import com.blecenter.app.data.EventLogRepository
import com.blecenter.app.data.ItemAlertLevel
import com.blecenter.app.data.LogCategory
import com.blecenter.app.data.SirenTone
import com.blecenter.app.data.TrackedItem
import com.blecenter.app.data.VibrationPattern
import com.blecenter.app.notification.CenterNotificationHelper
import com.blecenter.app.ui.alarm.LockScreenAlarmActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.PI
import kotlin.math.sin

/**
 * Unified acoustic & haptic alert engine:
 * 1) Speaker-safe 4-in-1 lock-screen full-power alarm (8ms envelope, -1.5 dBFS headroom, thermal breathing pause)
 * 2) In-ear Bluetooth ducking TTS for earbud case, smart adaptive personal items & departure roll-call
 * 3) Phone chime + strong vibration for non-earbud personal items & closed earbud case
 * 4) Cold/hot proximity radar ping + linear haptic pulse
 */
class AlarmEngine(
    private val context: Context,
    private val eventLogRepository: EventLogRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val active = AtomicBoolean(false)

    private var currentSettings: CenterSettings? = null
    private var mediaPlayer: MediaPlayer? = null
    private var sirenThread: Thread? = null
    private var tts: TextToSpeech? = null
    private var ttsJob: Job? = null
    private var rampJob: Job? = null
    private var flashJob: Job? = null
    private var timeoutJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null

    private var guidanceJob: Job? = null
    private var guidanceTts: TextToSpeech? = null
    private var guidanceFocusRequest: AudioFocusRequest? = null

    private var savedAlarmVolume: Int? = null
    private var savedRingerMode: Int? = null
    private var savedInterruptionFilter: Int? = null
    private var savedAudioMode: Int? = null
    private var savedSpeakerphone: Boolean? = null

    @Volatile
    var lastManualDismissMs: Long = 0L
        private set

    fun isAlarmActive(): Boolean = active.get()

    fun triggerFullAlarm(
        deviceAddress: String,
        deviceName: String,
        reason: String,
        settings: CenterSettings,
        isTest: Boolean = false,
        isRssiTrigger: Boolean = false
    ) {
        if (!active.compareAndSet(false, true)) return
        currentSettings = settings
        val startedAt = System.currentTimeMillis()
        CenterStateHolder.update {
            it.copy(
                activeAlarmDeviceAddress = deviceAddress,
                activeAlarmDeviceName = deviceName,
                activeAlarmReason = reason,
                activeAlarmSinceMs = startedAt,
                activeAlarmIsRssi = isRssiTrigger,
                isTestAlarm = isTest,
                countdownDeviceAddress = null,
                countdownDeviceName = null,
                countdownRemainingSec = 0,
                rssiWarningDeviceAddress = null,
                rssiWarningDeviceName = null,
                rssiWarningDbm = null,
                rssiWarningStatusText = null
            )
        }
        eventLogRepository.add(
            LogCategory.ALARM,
            if (isTest) "触发测试警报：$deviceName" else "拉响全功率防丢警报：$deviceName",
            reason
        )

        acquireWakeLocks()
        prepareAudioAndVolume(settings)
        startAudioSource(settings)

        if (settings.enableVibration) startVibration(settings.vibrationPattern)
        if (settings.enableFlashlightStrobe) startFlashlightStrobe()

        CenterNotificationHelper.showAlarmNotification(context, deviceName, reason)
        if (settings.showLockScreenPopup) {
            launchLockScreenActivity(deviceName, reason, isTest)
        }

        if (settings.maxAlarmDurationSeconds > 0) {
            timeoutJob?.cancel()
            timeoutJob = scope.launch {
                delay(settings.maxAlarmDurationSeconds * 1000L)
                if (active.get()) {
                    eventLogRepository.add(
                        LogCategory.ALARM,
                        "警报达最大持续时长（${settings.maxAlarmDurationSeconds}秒）自动停止",
                        deviceName
                    )
                    stopAlarm(manualDismiss = false)
                }
            }
        }
    }

    fun stopAlarm(manualDismiss: Boolean, reason: String = if (manualDismiss) "手动关闭" else "自动停止") {
        if (!active.compareAndSet(true, false)) {
            CenterNotificationHelper.cancelAlarmNotification(context)
            return
        }
        if (manualDismiss) lastManualDismissMs = System.currentTimeMillis()
        val settings = currentSettings
        val activeName = CenterStateHolder.state.value.activeAlarmDeviceName ?: "设备"
        eventLogRepository.add(LogCategory.ALARM, "警报已停止（$reason）", activeName)

        timeoutJob?.cancel(); timeoutJob = null
        rampJob?.cancel(); rampJob = null
        ttsJob?.cancel(); ttsJob = null
        flashJob?.cancel(); flashJob = null

        stopAudioPlayback()
        stopVibration()
        setTorchSafe(false)
        restoreAudioAndVolume(settings)
        releaseWakeLocks()

        CenterNotificationHelper.cancelAlarmNotification(context)
        CenterStateHolder.update {
            it.copy(
                activeAlarmDeviceAddress = null,
                activeAlarmDeviceName = null,
                activeAlarmReason = null,
                activeAlarmSinceMs = 0L,
                activeAlarmIsRssi = false,
                isTestAlarm = false
            )
        }
        context.sendBroadcast(Intent(ACTION_DISMISS_LOCKSCREEN_UI).setPackage(context.packageName))
    }

    fun playGentleRssiWarning(settings: CenterSettings) {
        if (active.get()) return
        scope.launch {
            if (settings.enableVibration) {
                runCatching {
                    getVibrator()?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 180, 110, 180, 110, 260), -1))
                }
            }
            runCatching {
                playShortToneBurst(1480.0, 180, 0.65f)
                delay(90)
                playShortToneBurst(1975.0, 220, 0.72f)
            }
        }
    }

    fun playReconnectConfirmation(settings: CenterSettings) {
        if (!settings.reconnectFeedbackBeep) return
        scope.launch {
            runCatching {
                getVibrator()?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 80, 70, 120), -1))
            }
            runCatching {
                playShortToneBurst(1760.0, 130, 0.55f)
                delay(70)
                playShortToneBurst(2349.0, 170, 0.6f)
            }
        }
    }

    /**
     * In-ear Bluetooth ducking TTS for wearing-earbuds charging case reminder.
     */
    fun triggerEarbudCaseReminder(
        earbudName: String,
        detail: String,
        settings: CenterSettings,
        isTest: Boolean = false
    ) {
        if (settings.caseAlertMode == CaseAlertMode.FULL_SPEAKER_ALARM && !isTest) {
            triggerFullAlarm(
                deviceAddress = "CASE_GUARD",
                deviceName = "$earbudName · 耳机盒",
                reason = detail,
                settings = settings,
                isRssiTrigger = true
            )
            return
        }

        eventLogRepository.add(
            LogCategory.CASE_GUARD,
            if (isTest) "试听耳机盒遗落语音提醒" else "触发耳机盒遗落提醒：$earbudName",
            detail
        )
        CenterNotificationHelper.showEarbudCaseAlertNotification(
            context = context,
            title = if (isTest) "耳机盒提醒试听" else "⚠️ 未检测到耳机盒！",
            detail = detail
        )

        if (settings.enableVibration) {
            val pattern = if (settings.caseAlertMode == CaseAlertMode.EARBUD_TTS_AND_POPUP) {
                longArrayOf(0, 450, 180, 450, 180, 550)
            } else longArrayOf(0, 180, 100, 220)
            runCatching { getVibrator()?.vibrate(VibrationEffect.createWaveform(pattern, -1)) }
        }

        if (settings.caseAlertMode == CaseAlertMode.EARBUD_TTS_AND_POPUP && !isTest) {
            wakeScreenBriefly()
            launchLockScreenActivity("$earbudName · 耳机盒疑似遗落", detail, isTest = false)
        }

        val speakText = settings.caseAlertTtsText.ifBlank { "注意，未检测到您的耳机盒，请检查是否忘带！" }
        speakInEarGuidance(speakText, repeatCount = if (isTest) 1 else settings.caseAlertRepeatCount.coerceIn(1, 5))
    }

    fun triggerClosedCaseReminder(detail: String, settings: CenterSettings, isTest: Boolean = false) {
        if (settings.closedCaseAlertMode == ClosedCaseAlertMode.PHONE_FULL_ALARM && !isTest) {
            triggerFullAlarm(
                deviceAddress = "CLOSED_CASE_GUARD",
                deviceName = "合盖耳机盒（整盒防丢）",
                reason = detail,
                settings = settings,
                isRssiTrigger = true
            )
            return
        }
        eventLogRepository.add(
            LogCategory.CASE_GUARD,
            if (isTest) "试听合盖整盒防丢提醒" else "触发合盖整盒遗落提醒",
            detail
        )
        CenterNotificationHelper.showEarbudCaseAlertNotification(
            context = context,
            title = if (isTest) "合盖整盒提醒试听" else "⚠️ 耳机盒（整盒）疑似遗落！",
            detail = detail
        )
        if (settings.enableVibration) {
            runCatching { getVibrator()?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 260, 120, 260, 120, 320), -1)) }
        }
        if (settings.closedCaseAlertMode == ClosedCaseAlertMode.PHONE_NOTIFY_AND_CHIME || isTest) {
            playPhoneNotificationChime()
        }
    }

    /**
     * Smart adaptive reminder for generic personal items (keys, bag, badge, etc.):
     * - FULL_SPEAKER_ALARM -> full lock-screen speaker alarm
     * - ADAPTIVE_SMART -> if earbuds/headset connected: in-ear ducking TTS + light notify; else: high-priority notify + chime + strong vibrate
     * - NOTIFY_AND_VIBRATE -> quiet notification + vibration only
     */
    fun triggerTrackedItemReminder(
        item: TrackedItem,
        detail: String,
        settings: CenterSettings,
        earbudsAudioConnected: Boolean
    ) {
        if (item.alertLevel == ItemAlertLevel.FULL_SPEAKER_ALARM) {
            triggerFullAlarm(
                deviceAddress = "ITEM_${item.id}",
                deviceName = "${item.name}（随身物品）",
                reason = detail,
                settings = settings,
                isRssiTrigger = true
            )
            return
        }

        eventLogRepository.add(LogCategory.ITEM_GUARD, "随身物品疑似遗落：${item.name}", detail)
        CenterNotificationHelper.showItemAlertNotification(
            context = context,
            itemId = item.id,
            title = "⚠️ 疑似遗落【${item.name}】",
            detail = detail
        )

        if (settings.enableVibration) {
            val pat = if (item.alertLevel == ItemAlertLevel.NOTIFY_AND_VIBRATE) {
                longArrayOf(0, 200, 120, 240)
            } else longArrayOf(0, 280, 110, 280, 110, 360)
            runCatching { getVibrator()?.vibrate(VibrationEffect.createWaveform(pat, -1)) }
        }

        if (item.alertLevel == ItemAlertLevel.ADAPTIVE_SMART) {
            if (earbudsAudioConnected) {
                speakInEarGuidance("注意，未检测到您的${item.name}，请检查是否忘带！", repeatCount = 2)
            } else {
                playPhoneNotificationChime()
            }
        }
    }

    /**
     * Departure Roll-Call alert when leaving a space anchor without one or more required items.
     */
    fun triggerDepartureRollCallAlert(
        spaceName: String,
        missingNames: List<String>,
        settings: CenterSettings,
        earbudsAudioConnected: Boolean
    ) {
        if (missingNames.isEmpty()) return
        val missingJoined = missingNames.joinToString("、")
        eventLogRepository.add(
            LogCategory.ROLL_CALL,
            "离开【$spaceName】出门点名缺少 ${missingNames.size} 件物品",
            "未检测到：$missingJoined"
        )
        CenterNotificationHelper.showRollCallNotification(context, spaceName, missingNames)

        if (settings.enableVibration) {
            runCatching {
                getVibrator()?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 260, 100, 260, 100, 420), -1))
            }
        }
        if (earbudsAudioConnected) {
            speakInEarGuidance("出门点名提醒：离开$spaceName，未检测到您的$missingJoined，请确认是否忘带！", repeatCount = 2)
        } else {
            playPhoneNotificationChime()
        }
    }

    /**
     * Proximity Radar pulse: higher pitch and crisp tactile tick as signal approaches.
     */
    fun playRadarPulse(progress: Float, soundEnabled: Boolean, hapticEnabled: Boolean) {
        if (active.get()) return
        val clamped = progress.coerceIn(0f, 1f)
        if (hapticEnabled) {
            val amp = (65 + (clamped * 185).toInt()).coerceIn(50, 255)
            val dur = (22L + (clamped * 36L).toLong())
            runCatching { getVibrator()?.vibrate(VibrationEffect.createOneShot(dur, amp)) }
        }
        if (soundEnabled) {
            val freq = 780.0 + clamped * 1180.0 // 780Hz (far) -> 1960Hz (right next to phone)
            scope.launch {
                val attrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                runCatching { playGuidanceToneBurst(freq, 70, 0.35f + clamped * 0.25f, attrs) }
            }
        }
    }

    fun stopGuidanceReminder(cancelNotification: Boolean = true) {
        guidanceJob?.cancel()
        guidanceJob = null
        runCatching {
            guidanceTts?.stop()
            guidanceTts?.shutdown()
        }
        guidanceTts = null
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        runCatching { guidanceFocusRequest?.let { am?.abandonAudioFocusRequest(it) } }
        guidanceFocusRequest = null
        if (cancelNotification) CenterNotificationHelper.cancelEarbudCaseAlertNotification(context)
    }

    private fun speakInEarGuidance(speakText: String, repeatCount: Int) {
        stopGuidanceReminder(cancelNotification = false)
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val focusReq = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(attrs)
            .setAcceptsDelayedFocusGain(false)
            .setWillPauseWhenDucked(false)
            .build()
        guidanceFocusRequest = focusReq
        runCatching { am?.requestAudioFocus(focusReq) }

        guidanceTts = TextToSpeech(context) { status ->
            guidanceJob?.cancel()
            guidanceJob = scope.launch {
                try {
                    playGuidanceToneBurst(880.0, 140, 0.50f, attrs)
                    delay(70)
                    playGuidanceToneBurst(1174.66, 180, 0.55f, attrs)
                    delay(140)
                    if (status == TextToSpeech.SUCCESS) {
                        val engine = guidanceTts
                        if (engine != null) {
                            engine.setAudioAttributes(attrs)
                            engine.language = Locale.SIMPLIFIED_CHINESE
                            engine.setSpeechRate(1.08f)
                            val params = Bundle().apply {
                                putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, AudioManager.STREAM_MUSIC)
                                putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f)
                            }
                            for (i in 1..repeatCount) {
                                if (!isActive) break
                                engine.speak(speakText, TextToSpeech.QUEUE_FLUSH, params, "ble_tts_${System.currentTimeMillis()}_$i")
                                delay(3_600L)
                            }
                        }
                    } else {
                        for (i in 1..2) {
                            if (!isActive) break
                            playGuidanceToneBurst(1318.5, 200, 0.58f, attrs)
                            delay(240)
                        }
                    }
                } finally {
                    delay(400)
                    runCatching { guidanceFocusRequest?.let { am?.abandonAudioFocusRequest(it) } }
                    guidanceFocusRequest = null
                    runCatching { guidanceTts?.shutdown() }
                    guidanceTts = null
                }
            }
        }
    }

    private fun playPhoneNotificationChime() {
        scope.launch {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            runCatching {
                playGuidanceToneBurst(1046.5, 140, 0.58f, attrs)
                delay(75)
                playGuidanceToneBurst(1318.5, 150, 0.64f, attrs)
                delay(75)
                playGuidanceToneBurst(1567.98, 210, 0.68f, attrs)
            }
        }
    }

    private fun playGuidanceToneBurst(freqHz: Double, durationMs: Int, volumeScale: Float, attrs: AudioAttributes) {
        val sampleRate = 22050
        val count = (sampleRate * durationMs) / 1000
        if (count <= 0) return
        val samples = ShortArray(count)
        val fadeSamples = (sampleRate * 0.012).toInt().coerceAtLeast(1)
        for (i in 0 until count) {
            val env = when {
                i < fadeSamples -> i.toDouble() / fadeSamples
                i > count - fadeSamples -> (count - i).toDouble() / fadeSamples
                else -> 1.0
            }
            samples[i] = (sin(2.0 * PI * i * freqHz / sampleRate) * env * volumeScale * Short.MAX_VALUE).toInt().toShort()
        }
        var track: AudioTrack? = null
        try {
            track = AudioTrack.Builder()
                .setAudioAttributes(attrs)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(sampleRate)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(samples.size * 2)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
            track.write(samples, 0, samples.size)
            track.play()
            Thread.sleep(durationMs.toLong() + 20L)
        } catch (_: Throwable) {
        } finally {
            runCatching { track?.stop() }
            runCatching { track?.release() }
        }
    }

    @Suppress("DEPRECATION")
    private fun wakeScreenBriefly() {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        runCatching {
            val wl = pm.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "BLECenter::BriefWake")
            wl.acquire(6_000L)
        }
    }

    @Suppress("DEPRECATION")
    private fun acquireWakeLocks() {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
        runCatching {
            wakeLock?.let { if (it.isHeld) it.release() }
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "BLECenter::AlarmWakeLock").apply {
                setReferenceCounted(false)
                acquire(15 * 60 * 1000L)
            }
            val screenWake = pm.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "BLECenter::AlarmScreenWake")
            screenWake.acquire(8_000L)
        }
    }

    private fun releaseWakeLocks() {
        runCatching {
            wakeLock?.let { if (it.isHeld) it.release() }
            wakeLock = null
        }
    }

    @Suppress("DEPRECATION")
    private fun prepareAudioAndVolume(settings: CenterSettings) {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        savedAlarmVolume = am.getStreamVolume(AudioManager.STREAM_ALARM)
        savedRingerMode = am.ringerMode
        savedAudioMode = am.mode
        savedSpeakerphone = am.isSpeakerphoneOn

        if (settings.overrideDndAndSilent && nm != null && nm.isNotificationPolicyAccessGranted) {
            runCatching {
                savedInterruptionFilter = nm.currentInterruptionFilter
                if (nm.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL) {
                    nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL)
                }
                if (am.ringerMode != AudioManager.RINGER_MODE_NORMAL) {
                    am.ringerMode = AudioManager.RINGER_MODE_NORMAL
                }
            }
        }
        if (settings.forceSpeakerphone) {
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    am.availableCommunicationDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                        ?.let { am.setCommunicationDevice(it) }
                }
                am.isSpeakerphoneOn = true
            }
        }

        val maxVol = am.getStreamMaxVolume(AudioManager.STREAM_ALARM)
        val targetVol = ((maxVol * settings.targetVolumePercent) / 100f).toInt().coerceIn(1, maxVol)
        if (settings.volumeRampSeconds > 0) {
            val startVol = (maxVol * 0.35f).toInt().coerceIn(1, targetVol)
            runCatching { am.setStreamVolume(AudioManager.STREAM_ALARM, startVol, 0) }
            rampJob?.cancel()
            rampJob = scope.launch {
                val steps = (settings.volumeRampSeconds * 2).coerceAtLeast(1)
                val stepDelay = (settings.volumeRampSeconds * 1000L) / steps
                for (i in 1..steps) {
                    if (!active.get() || !isActive) break
                    delay(stepDelay)
                    val vol = startVol + (((targetVol - startVol) * i) / steps)
                    runCatching { am.setStreamVolume(AudioManager.STREAM_ALARM, vol.coerceIn(1, maxVol), 0) }
                }
            }
        } else {
            runCatching { am.setStreamVolume(AudioManager.STREAM_ALARM, targetVol, 0) }
        }
    }

    @Suppress("DEPRECATION")
    private fun restoreAudioAndVolume(settings: CenterSettings?) {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        if (am != null) {
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) am.clearCommunicationDevice()
                savedSpeakerphone?.let { am.isSpeakerphoneOn = it }
                savedAudioMode?.let { am.mode = it }
            }
            if (settings?.restoreVolumeAfterStop != false) {
                runCatching { savedAlarmVolume?.let { am.setStreamVolume(AudioManager.STREAM_ALARM, it, 0) } }
                if (nm != null && nm.isNotificationPolicyAccessGranted) {
                    runCatching {
                        savedRingerMode?.let { am.ringerMode = it }
                        savedInterruptionFilter?.let { nm.setInterruptionFilter(it) }
                    }
                }
            }
        }
        savedAlarmVolume = null
        savedRingerMode = null
        savedInterruptionFilter = null
        savedAudioMode = null
        savedSpeakerphone = null
    }

    private fun startAudioSource(settings: CenterSettings) {
        when (settings.audioSourceType) {
            AudioSourceType.BUILTIN_SIREN -> startSynthesizedSiren(settings.sirenTone)
            AudioSourceType.SYSTEM_RINGTONE -> {
                val uri = settings.systemRingtoneUri.takeIf { it.isNotBlank() }?.let { Uri.parse(it) }
                    ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
                    ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
                if (uri == null || !startMediaPlayerUri(uri)) startSynthesizedSiren(settings.sirenTone)
            }
            AudioSourceType.CUSTOM_AUDIO -> {
                val uri = settings.customAudioUri.takeIf { it.isNotBlank() }?.let { Uri.parse(it) }
                if (uri == null || !startMediaPlayerUri(uri)) startSynthesizedSiren(settings.sirenTone)
            }
            AudioSourceType.TTS_VOICE -> startTtsLoop(settings)
        }
    }

    private fun startMediaPlayerUri(uri: Uri): Boolean = runCatching {
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        mediaPlayer = MediaPlayer().apply {
            setAudioAttributes(attrs)
            setDataSource(context, uri)
            isLooping = true
            prepare()
            start()
        }
        true
    }.getOrDefault(false)

    private fun startSynthesizedSiren(tone: SirenTone) {
        sirenThread?.interrupt()
        sirenThread = Thread({
            val sampleRate = 22050
            val chunkSamples = sampleRate / 10
            val buffer = ShortArray(chunkSamples)
            var track: AudioTrack? = null
            try {
                val minBuf = AudioTrack.getMinBufferSize(
                    sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(chunkSamples * 2)
                track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ALARM)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setSampleRate(sampleRate)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(minBuf * 2)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
                track.play()
                var sampleIndex = 0L
                var phase = 0.0
                var envGain = 0.0
                val envStep = 1.0 / (sampleRate * 0.008) // 8ms smooth fade

                while (active.get() && !Thread.currentThread().isInterrupted) {
                    for (i in 0 until chunkSamples) {
                        val t = sampleIndex.toDouble() / sampleRate
                        val (freq, targetAmp) = when (tone) {
                            SirenTone.DUAL_FREQUENCY_SIREN -> {
                                val cycle = t % 1.56
                                if (cycle < 1.40) Pair(2100.0 + 1100.0 * (0.5 + 0.5 * sin(2.0 * PI * 1.8 * t)), 0.84)
                                else Pair(0.0, 0.0)
                            }
                            SirenTone.HIGH_PITCH_WHISTLE -> {
                                val cycle = t % 0.62
                                when {
                                    cycle < 0.22 -> Pair(2850.0, 0.82)
                                    cycle < 0.29 -> Pair(0.0, 0.0)
                                    cycle < 0.51 -> Pair(3200.0, 0.82)
                                    else -> Pair(0.0, 0.0)
                                }
                            }
                            SirenTone.RADAR_PULSE -> {
                                val cycle = t % 1.0
                                if (cycle < 0.12 || cycle in 0.18..0.30 || cycle in 0.36..0.48) Pair(2600.0, 0.85) else Pair(0.0, 0.0)
                            }
                        }
                        envGain = if (targetAmp > 0.0) (envGain + envStep).coerceAtMost(targetAmp)
                        else (envGain - envStep).coerceAtLeast(0.0)
                        if (envGain > 0.001 && freq > 0.0) {
                            phase += 2.0 * PI * freq / sampleRate
                            if (phase > 2.0 * PI) phase -= 2.0 * PI
                            val raw = 0.85 * sin(phase) + 0.15 * sin(phase * 3.0)
                            buffer[i] = (raw * envGain * Short.MAX_VALUE).toInt().coerceIn(-32767, 32767).toShort()
                        } else buffer[i] = 0
                        sampleIndex++
                    }
                    track.write(buffer, 0, buffer.size)
                }
            } catch (_: Throwable) {
            } finally {
                runCatching { track?.stop() }
                runCatching { track?.release() }
            }
        }, "BLECenter-Siren").apply {
            isDaemon = true
            start()
        }
    }

    private fun startTtsLoop(settings: CenterSettings) {
        val speakText = settings.ttsText.ifBlank { "警告！您的智能手表已断开连接，请检查是否忘带手机！" }
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        tts?.shutdown()
        tts = TextToSpeech(context) { status ->
            if (!active.get()) return@TextToSpeech
            if (status == TextToSpeech.SUCCESS) {
                val engine = tts ?: return@TextToSpeech
                engine.setAudioAttributes(attrs)
                engine.language = Locale.SIMPLIFIED_CHINESE
                engine.setSpeechRate(settings.ttsRate.coerceIn(0.6f, 2.0f))
                ttsJob?.cancel()
                ttsJob = scope.launch {
                    val params = Bundle().apply {
                        putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, AudioManager.STREAM_ALARM)
                        putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f)
                    }
                    while (active.get() && isActive) {
                        if (settings.ttsAlternateWithSiren) {
                            playShortToneBurst(2600.0, 240, 0.84f)
                            delay(80)
                            playShortToneBurst(3100.0, 240, 0.84f)
                            delay(140)
                        }
                        if (!active.get()) break
                        engine.speak(speakText, TextToSpeech.QUEUE_FLUSH, params, "ble_alarm_tts_${System.currentTimeMillis()}")
                        delay(4200L)
                    }
                }
            } else {
                startSynthesizedSiren(settings.sirenTone)
            }
        }
    }

    private fun playShortToneBurst(freqHz: Double, durationMs: Int, volumeScale: Float) {
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        playGuidanceToneBurst(freqHz, durationMs, volumeScale, attrs)
    }

    private fun stopAudioPlayback() {
        runCatching { sirenThread?.interrupt() }
        sirenThread = null
        runCatching {
            mediaPlayer?.stop()
            mediaPlayer?.release()
        }
        mediaPlayer = null
        runCatching {
            tts?.stop()
            tts?.shutdown()
        }
        tts = null
    }

    private fun startVibration(pattern: VibrationPattern) {
        val timings = when (pattern) {
            VibrationPattern.STRONG_CONTINUOUS -> longArrayOf(0, 800, 250, 800, 250)
            VibrationPattern.SOS_MORSE -> longArrayOf(0, 180, 120, 180, 120, 180, 250, 500, 150, 500, 150, 500, 450)
            VibrationPattern.RAPID_HEARTBEAT -> longArrayOf(0, 160, 90, 160, 220)
        }
        runCatching { getVibrator()?.vibrate(VibrationEffect.createWaveform(timings, 0)) }
    }

    private fun stopVibration() {
        runCatching { getVibrator()?.cancel() }
    }

    private fun startFlashlightStrobe() {
        flashJob?.cancel()
        flashJob = scope.launch {
            while (active.get() && isActive) {
                setTorchSafe(true)
                delay(180L)
                setTorchSafe(false)
                delay(180L)
            }
            setTorchSafe(false)
        }
    }

    private fun setTorchSafe(enabled: Boolean) {
        runCatching {
            val cm = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager ?: return
            val id = cm.cameraIdList.firstOrNull {
                cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: return
            cm.setTorchMode(id, enabled)
        }
    }

    private fun launchLockScreenActivity(deviceName: String, reason: String, isTest: Boolean) {
        runCatching {
            context.startActivity(
                Intent(context, LockScreenAlarmActivity::class.java).apply {
                    addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP or
                            Intent.FLAG_ACTIVITY_CLEAR_TOP
                    )
                    putExtra(LockScreenAlarmActivity.EXTRA_DEVICE_NAME, deviceName)
                    putExtra(LockScreenAlarmActivity.EXTRA_REASON, reason)
                    putExtra(LockScreenAlarmActivity.EXTRA_IS_TEST, isTest)
                }
            )
        }
    }

    private fun getVibrator(): Vibrator? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    }

    companion object {
        const val ACTION_DISMISS_LOCKSCREEN_UI = "com.blecenter.app.action.DISMISS_LOCKSCREEN_UI"
    }
}
