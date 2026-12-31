package com.blecenter.app.ui.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.NotificationsOff
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.blecenter.app.BleCenterApp
import com.blecenter.app.data.CenterSettings
import com.blecenter.app.data.CenterStateHolder
import com.blecenter.app.data.DismissMode
import com.blecenter.app.engine.AlarmEngine
import kotlinx.coroutines.delay

class LockScreenAlarmActivity : ComponentActivity() {

    private val dismissReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            finish()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        @Suppress("DEPRECATION")
        window.addFlags(
            WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
        )

        ContextCompat.registerReceiver(
            this,
            dismissReceiver,
            IntentFilter(AlarmEngine.ACTION_DISMISS_LOCKSCREEN_UI),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )

        val deviceName = intent.getStringExtra(EXTRA_DEVICE_NAME) ?: "监控设备"
        val reason = intent.getStringExtra(EXTRA_REASON) ?: "检测到蓝牙离开安全范围，请立即检查！"
        val isTest = intent.getBooleanExtra(EXTRA_IS_TEST, false)
        val app = application as BleCenterApp

        setContent {
            val settings by app.settingsRepository.settingsFlow.collectAsState(initial = CenterSettings())
            LockScreenAlarmContent(
                deviceName = deviceName,
                reason = reason,
                isTest = isTest,
                dismissMode = settings.dismissMode,
                onDismiss = {
                    CenterStateHolder.onStopAlarm?.invoke()
                    finish()
                }
            )
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        runCatching { unregisterReceiver(dismissReceiver) }
    }

    companion object {
        const val EXTRA_DEVICE_NAME = "extra_device_name"
        const val EXTRA_REASON = "extra_reason"
        const val EXTRA_IS_TEST = "extra_is_test"
    }
}

@Composable
private fun LockScreenAlarmContent(
    deviceName: String,
    reason: String,
    isTest: Boolean,
    dismissMode: DismissMode,
    onDismiss: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xFFB91C1C), Color(0xFF7F1D1D), Color(0xFF3B0710))
                )
            )
            .padding(28.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Spacer(Modifier.height(24.dp))

            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    modifier = Modifier
                        .size(96.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Warning,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(54.dp)
                    )
                }
                Spacer(Modifier.height(20.dp))
                Text(
                    text = if (isTest) "BLE中心 · 防丢测试警报" else "BLE中心 · 紧急防丢警报",
                    color = Color(0xFFFECACA),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = deviceName,
                    color = Color.White,
                    fontSize = 30.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(14.dp))
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = Color.Black.copy(alpha = 0.25f)
                ) {
                    Text(
                        text = reason,
                        color = Color.White,
                        style = MaterialTheme.typography.bodyLarge,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp)
                    )
                }
            }

            Column(
                modifier = Modifier.fillMaxWidth().padding(bottom = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                when (dismissMode) {
                    DismissMode.SINGLE_TAP -> {
                        Button(
                            onClick = onDismiss,
                            modifier = Modifier.fillMaxWidth().height(60.dp),
                            shape = RoundedCornerShape(18.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color(0xFF991B1B))
                        ) {
                            Icon(Icons.Rounded.NotificationsOff, contentDescription = null)
                            Spacer(Modifier.size(8.dp))
                            Text("点击停止警报", fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        }
                    }

                    DismissMode.LONG_PRESS -> {
                        var holding by remember { mutableStateOf(false) }
                        var progress by remember { mutableFloatStateOf(0f) }

                        LaunchedEffect(holding) {
                            if (holding) {
                                val stepMs = 50L
                                val totalSteps = 30 // 1.5s
                                for (i in 1..totalSteps) {
                                    delay(stepMs)
                                    progress = i / totalSteps.toFloat()
                                }
                                onDismiss()
                            } else {
                                progress = 0f
                            }
                        }

                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(64.dp)
                                .pointerInput(Unit) {
                                    detectTapGestures(
                                        onPress = {
                                            holding = true
                                            tryAwaitRelease()
                                            holding = false
                                        }
                                    )
                                },
                            shape = RoundedCornerShape(18.dp),
                            color = Color.White
                        ) {
                            Column(
                                modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center
                            ) {
                                Text(
                                    text = if (holding) "保持按住关闭警报..." else "长按 1.5 秒停止警报（防误触）",
                                    color = Color(0xFF991B1B),
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                if (progress > 0f) {
                                    Spacer(Modifier.height(6.dp))
                                    LinearProgressIndicator(
                                        progress = { progress },
                                        modifier = Modifier.fillMaxWidth(0.8f).height(5.dp).clip(CircleShape),
                                        color = Color(0xFFDC2626),
                                        trackColor = Color(0xFFFEE2E2)
                                    )
                                }
                            }
                        }
                    }

                    DismissMode.SLIDE -> {
                        var slide by remember { mutableFloatStateOf(0f) }
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(18.dp),
                            color = Color.White.copy(alpha = 0.16f)
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text("向右滑动到底部关闭警报 →", color = Color.White, fontWeight = FontWeight.SemiBold)
                                Slider(
                                    value = slide,
                                    onValueChange = {
                                        slide = it
                                        if (it >= 0.96f) onDismiss()
                                    },
                                    onValueChangeFinished = { if (slide < 0.96f) slide = 0f },
                                    colors = SliderDefaults.colors(
                                        thumbColor = Color.White,
                                        activeTrackColor = Color.White,
                                        inactiveTrackColor = Color.White.copy(alpha = 0.35f)
                                    )
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
