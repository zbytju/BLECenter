package com.blecenter.app.ui.screens

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.blecenter.app.data.CenterRuntimeState
import com.blecenter.app.data.CenterSettings
import com.blecenter.app.data.EventLogEntry
import com.blecenter.app.data.LogCategory
import com.blecenter.app.data.SettingsRepository
import com.blecenter.app.engine.SystemContextHelper
import com.blecenter.app.ui.components.GuardedEditorBottomSheet
import com.blecenter.app.ui.components.PrecisionCard
import com.blecenter.app.ui.components.SectionHeader
import com.blecenter.app.ui.components.StatusPill
import com.blecenter.app.ui.components.SwitchSettingRow
import com.blecenter.app.ui.theme.BleCenterColors
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SystemLogScreen(
    settings: CenterSettings,
    runtime: CenterRuntimeState,
    logs: List<EventLogEntry>,
    settingsRepository: SettingsRepository,
    onUpdateSettings: ((CenterSettings) -> CenterSettings) -> Unit,
    onRequestRuntimePermissions: () -> Unit,
    onBindShizukuNow: () -> Unit,
    onClearLogs: () -> Unit
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()

    var selectedLogCategory by remember { mutableStateOf<LogCategory?>(null) }
    var showImportSheet by remember { mutableStateOf(false) }
    var importJsonText by remember { mutableStateOf("") }

    val checklist = remember(settings, runtime.shizukuStatus, runtime.notificationListenerBound, runtime.accessibilityServiceBound) {
        SystemContextHelper.buildKeepAliveChecklist(
            context = context,
            shizukuBound = runtime.shizukuStatus.healthy,
            needLocationForTrustedWifi = settings.enableTrustedWifi && !runtime.shizukuStatus.healthy
        )
    }
    val requiredItems = checklist.filter { !it.optional }
    val score = if (requiredItems.isEmpty()) 100 else (requiredItems.count { it.isOk } * 100 / requiredItems.size)

    val filteredLogs = remember(logs, selectedLogCategory) {
        if (selectedLogCategory == null) logs else logs.filter { it.category == selectedLogCategory }
    }
    val timeFmt = remember { SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault()) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. 8-Layer Keep-Alive Score Card
        item(key = "sys_keepalive_score") {
            PrecisionCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("8 层极端保活体检评分", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(
                            "合并后仅需 1 个后台进程 + 1 条状态栏通知 + 1 个 Shizuku 子进程",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    StatusPill(
                        text = "$score 分",
                        color = when {
                            score >= 90 -> BleCenterColors.Emerald
                            score >= 60 -> BleCenterColors.Amber
                            else -> BleCenterColors.CoralRed
                        }
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onBindShizukuNow, modifier = Modifier.weight(1f)) {
                        Text("授权/重连 Shizuku")
                    }
                    FilledTonalButton(
                        onClick = { SystemContextHelper.openAppStartupManagement(context) },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("应用启动管理")
                    }
                }

                checklist.forEach { item ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(item.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            Text(item.description, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (item.isOk) {
                            StatusPill("已就绪", BleCenterColors.Emerald)
                        } else {
                            OutlinedButton(onClick = {
                                when (item.id) {
                                    "bt", "notif", "loc" -> onRequestRuntimePermissions()
                                    "battery" -> SystemContextHelper.openBatteryOptimizationSettings(context)
                                    "overlay" -> runCatching {
                                        context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")))
                                    }
                                    "fsi" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                                        runCatching {
                                            context.startActivity(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:${context.packageName}")))
                                        }
                                    }
                                    "dnd" -> runCatching { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)) }
                                    "nl" -> runCatching { context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
                                    "acc" -> runCatching { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                                    "shizuku" -> onBindShizukuNow()
                                }
                            }) { Text("去开启") }
                        }
                    }
                }

                SwitchSettingRow(
                    title = "可选极简静音音频防冻结心跳",
                    subtitle = "仅在极端省电系统后台被强行冻结时开启，拉响警报时自动让出通道",
                    checked = settings.enableSilentAudioKeepAlive,
                    onCheckedChange = { v -> onUpdateSettings { it.copy(enableSilentAudioKeepAlive = v) } }
                )
            }
        }

        // 2. Business Config JSON Backup & Restore (Strictly excludes drafts)
        item(key = "sys_backup_card") {
            PrecisionCard {
                Text("纯业务配置 JSON 备份与迁移", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    "导出/导入空间锚点、随身物品、耳机盒指纹与全部规则配置（不包含未提交草稿与敏感凭证）。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(
                        onClick = {
                            scope.launch {
                                val json = settingsRepository.exportBusinessBackupJson()
                                clipboard.setText(AnnotatedString(json))
                                Toast.makeText(context, "配置 JSON 已复制到剪贴板", Toast.LENGTH_SHORT).show()
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) { Text("导出复制 JSON") }
                    OutlinedButton(
                        onClick = { showImportSheet = true },
                        modifier = Modifier.weight(1f)
                    ) { Text("粘贴导入 JSON") }
                }
            }
        }

        // 3. Categorized Event Log Stream
        item(key = "sys_logs_header") {
            SectionHeader(
                title = "统一事件日志（共 ${logs.size} 条）",
                trailing = {
                    OutlinedButton(onClick = onClearLogs) { Text("清空") }
                }
            )
        }

        item(key = "sys_logs_filter") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(
                    selected = selectedLogCategory == null,
                    onClick = { selectedLogCategory = null },
                    label = { Text("全部") }
                )
                LogCategory.entries.forEach { cat ->
                    FilterChip(
                        selected = selectedLogCategory == cat,
                        onClick = { selectedLogCategory = if (selectedLogCategory == cat) null else cat },
                        label = { Text(cat.label) }
                    )
                }
            }
        }

        items(filteredLogs.take(100), key = { "log_row_${it.id}" }) { entry ->
            PrecisionCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    StatusPill(text = entry.category.label, color = MaterialTheme.colorScheme.primary)
                    Text(
                        timeFmt.format(Date(entry.timestampMs)),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text(entry.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                if (entry.detail.isNotBlank()) {
                    Text(entry.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }

    if (showImportSheet) {
        GuardedEditorBottomSheet(
            title = "导入配置 JSON",
            subtitle = "将之前导出的 BLECenterBackup JSON 粘贴到下方即可还原全部配置",
            onDismissAndPersistDraft = { showImportSheet = false }
        ) {
            OutlinedTextField(
                value = importJsonText,
                onValueChange = { importJsonText = it },
                label = { Text("粘贴 JSON 内容") },
                minLines = 5,
                maxLines = 10,
                modifier = Modifier.fillMaxWidth()
            )
            Button(
                onClick = {
                    scope.launch {
                        val res = settingsRepository.importBusinessBackupJson(importJsonText)
                        if (res.isSuccess) {
                            Toast.makeText(context, "配置已成功导入恢复！", Toast.LENGTH_SHORT).show()
                            importJsonText = ""
                            showImportSheet = false
                        } else {
                            Toast.makeText(context, "JSON 解析失败：${res.exceptionOrNull()?.message}", Toast.LENGTH_LONG).show()
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text("确认导入并覆盖配置") }
        }
    }
}
