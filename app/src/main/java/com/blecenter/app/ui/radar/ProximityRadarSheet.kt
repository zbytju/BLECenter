package com.blecenter.app.ui.radar

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.blecenter.app.data.RadarLiveState
import com.blecenter.app.engine.BleProtocolParser
import com.blecenter.app.ui.components.GuardedEditorBottomSheet
import com.blecenter.app.ui.components.SliderSettingRow
import com.blecenter.app.ui.components.StatusPill
import com.blecenter.app.ui.components.SwitchSettingRow
import com.blecenter.app.ui.theme.BleCenterColors
import kotlin.math.roundToInt

/**
 * Immersive Proximity Finder Radar sheet:
 * - Animated concentric cold-to-hot radar rings
 * - Real-time RSSI dBm + estimated indoor distance + rolling waveform
 * - Eddystone-TLM battery %/mV & last-known Space Anchor hint
 * - Adjustable 1m TxPower calibration + toggleable sound & haptic proximity pulses
 */
@Composable
fun ProximityRadarSheet(
    radar: RadarLiveState,
    onUpdateConfig: (txPower: Int, sound: Boolean, haptic: Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val target = radar.activeTarget ?: return
    var txPower by remember(target.id) { mutableIntStateOf(target.calibratedTxPower) }

    val pulseTransition = rememberInfiniteTransition(label = "radarPulse")
    val pulseRadius by pulseTransition.animateFloat(
        initialValue = 0.25f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "pulseRadius"
    )

    val heatColor = when {
        radar.smoothedRssiDbm == null -> BleCenterColors.SlateMuted
        radar.proximityProgress >= 0.78f -> BleCenterColors.Emerald
        radar.proximityProgress >= 0.48f -> BleCenterColors.SkyBlue
        else -> BleCenterColors.Amber
    }

    GuardedEditorBottomSheet(
        title = "近场寻物雷达 · ${target.title}",
        subtitle = "${target.protocol.label} · ${target.subtitle}",
        onDismissAndPersistDraft = onDismiss
    ) {
        // Concentric Radar Gauge
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(210.dp),
            contentAlignment = Alignment.Center
        ) {
            Canvas(modifier = Modifier.size(196.dp)) {
                val center = Offset(size.width / 2f, size.height / 2f)
                val maxR = size.minDimension / 2f
                listOf(0.35f, 0.65f, 0.95f).forEach { factor ->
                    drawCircle(
                        color = heatColor.copy(alpha = 0.18f),
                        radius = maxR * factor,
                        center = center,
                        style = Stroke(width = 2f)
                    )
                }
                drawCircle(
                    color = heatColor.copy(alpha = (1f - pulseRadius) * 0.42f),
                    radius = maxR * pulseRadius,
                    center = center,
                    style = Stroke(width = 4f)
                )
                drawCircle(
                    color = heatColor.copy(alpha = 0.16f + radar.proximityProgress * 0.22f),
                    radius = maxR * (0.28f + radar.proximityProgress * 0.42f),
                    center = center
                )
            }

            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = if (radar.smoothedRssiDbm != null) "${radar.smoothedRssiDbm} dBm" else "-- dBm",
                    fontSize = 30.sp,
                    fontWeight = FontWeight.Bold,
                    color = heatColor
                )
                Text(
                    text = if (radar.estimatedMeters != null) "约 ${BleProtocolParser.formatMeters(radar.estimatedMeters)}" else "等待蓝牙广播包...",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(4.dp))
                StatusPill(text = radar.proximityLabel, color = heatColor)
            }
        }

        // Metadata badges (packet count, TLM battery, last known space)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            StatusPill(text = "已收 ${radar.packetCount} 包", color = MaterialTheme.colorScheme.primary)
            if (radar.batteryPercent != null) {
                StatusPill(
                    text = "电量 ${radar.batteryPercent}% (${radar.batteryMv ?: 0}mV)",
                    color = if (radar.batteryPercent >= 25) BleCenterColors.Emerald else BleCenterColors.CoralRed
                )
            }
            if (target.lastSeenSpaceName.isNotBlank()) {
                StatusPill(text = "上次在【${target.lastSeenSpaceName}】", color = BleCenterColors.Amber)
            }
        }

        // Rolling RSSI sparkline
        Surface(
            modifier = Modifier.fillMaxWidth().height(84.dp),
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
        ) {
            if (radar.rssiHistory.size >= 2) {
                Canvas(modifier = Modifier.fillMaxWidth().height(84.dp).padding(10.dp)) {
                    val minDbm = -105f
                    val maxDbm = -30f
                    val path = Path()
                    val stepX = size.width / (radar.rssiHistory.size - 1).coerceAtLeast(1)
                    radar.rssiHistory.forEachIndexed { idx, dbm ->
                        val x = idx * stepX
                        val norm = ((dbm - minDbm) / (maxDbm - minDbm)).coerceIn(0f, 1f)
                        val y = size.height * (1f - norm)
                        if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
                    }
                    drawPath(path, color = heatColor, style = Stroke(width = 5f, cap = StrokeCap.Round))
                }
            } else {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        "缓慢移动手机，实时观察信号波形走势",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // Interactive Radar Controls
        SwitchSettingRow(
            title = "接近震动反馈（越近越急促）",
            subtitle = "根据信号强弱自动调节震动频率与力度",
            checked = radar.hapticFeedbackEnabled,
            onCheckedChange = { onUpdateConfig(txPower, radar.soundFeedbackEnabled, it) }
        )
        SwitchSettingRow(
            title = "接近雷达蜂鸣音",
            subtitle = "靠近目标时音调升高、节拍加快",
            checked = radar.soundFeedbackEnabled,
            onCheckedChange = { onUpdateConfig(txPower, it, radar.hapticFeedbackEnabled) }
        )
        SliderSettingRow(
            title = "1 米参考发射功率校准 (TxPower)",
            valueLabel = "$txPower dBm",
            subtitle = "不同品牌 iBeacon 发射功率略有差异，贴近 1 米处可微调以提高测距精度",
            value = txPower.toFloat(),
            valueRange = -75f..-45f,
            steps = 29,
            onValueChange = {
                txPower = it.roundToInt()
                onUpdateConfig(txPower, radar.soundFeedbackEnabled, radar.hapticFeedbackEnabled)
            }
        )

        Button(
            onClick = onDismiss,
            modifier = Modifier.fillMaxWidth().height(48.dp),
            shape = RoundedCornerShape(14.dp)
        ) {
            Text("完成寻物并切回低功耗守护")
        }
    }
}
