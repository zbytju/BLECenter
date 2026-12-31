package com.blecenter.app.notification

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.blecenter.app.MainActivity
import com.blecenter.app.R
import com.blecenter.app.receiver.NotificationActionReceiver
import com.blecenter.app.ui.alarm.LockScreenAlarmActivity

object CenterNotificationHelper {

    const val CHANNEL_STATUS = "blecenter_status_v1"
    const val CHANNEL_ALARM = "blecenter_alarm_v1"
    const val CHANNEL_ALERT_ITEMS = "blecenter_items_v1"
    const val CHANNEL_SYSTEM = "blecenter_system_v1"

    const val NOTIF_ID_FOREGROUND = 18001
    const val NOTIF_ID_ALARM = 18002
    const val NOTIF_ID_CASE_ALERT = 18003
    const val NOTIF_ID_ROLL_CALL = 18004
    const val NOTIF_ID_SHIZUKU_DROP = 18005
    const val NOTIF_ID_ITEM_BASE = 18100

    fun ensureChannels(context: Context) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return

        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_STATUS, "BLE中心 · 常驻守护状态", NotificationManager.IMPORTANCE_LOW).apply {
                description = "合并展示手机防丢、耳机盒、物品与空间控网的统一实时状态"
                setShowBadge(false)
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ALARM, "BLE中心 · 锁屏高穿透防丢警报", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "手机遗落与贵重物品高危警报，支持锁屏点亮全屏红屏"
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                setBypassDnd(true)
                enableVibration(false)
                setSound(null, null)
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ALERT_ITEMS, "BLE中心 · 耳机盒 / 物品 / 出门点名提醒", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "耳机盒遗落、随身物品远离与离开空间自动点名提醒"
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_SYSTEM, "BLE中心 · Shizuku 与系统提示", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Shizuku 掉线通知与 Wi-Fi 自动切换提示"
            }
        )
    }

    fun buildForegroundNotification(
        context: Context,
        title: String,
        body: String,
        isArmed: Boolean,
        hasActiveAlarm: Boolean,
        hasCountdown: Boolean
    ): Notification {
        ensureChannels(context)
        val openIntent = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(context, CHANNEL_STATUS)
            .setSmallIcon(R.drawable.ic_stat_blecenter)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openIntent)

        when {
            hasActiveAlarm -> {
                builder.addAction(
                    0,
                    "停止警报",
                    actionPendingIntent(context, NotificationActionReceiver.ACTION_STOP_ALARM, 101)
                )
            }
            hasCountdown -> {
                builder.addAction(
                    0,
                    "取消倒计时",
                    actionPendingIntent(context, NotificationActionReceiver.ACTION_CANCEL_COUNTDOWN, 102)
                )
                builder.addAction(
                    0,
                    "小睡 30 分",
                    actionPendingIntent(context, NotificationActionReceiver.ACTION_SNOOZE_30, 103)
                )
            }
            else -> {
                builder.addAction(
                    0,
                    if (isArmed) "暂停守护" else "恢复守护",
                    actionPendingIntent(context, NotificationActionReceiver.ACTION_TOGGLE_ARM, 104)
                )
                builder.addAction(
                    0,
                    "小睡 30 分",
                    actionPendingIntent(context, NotificationActionReceiver.ACTION_SNOOZE_30, 105)
                )
                builder.addAction(
                    0,
                    "立即探测",
                    actionPendingIntent(context, NotificationActionReceiver.ACTION_PROBE_NOW, 106)
                )
            }
        }
        return builder.build()
    }

    fun showAlarmNotification(context: Context, deviceName: String, reason: String) {
        ensureChannels(context)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val fullScreenIntent = Intent(context, LockScreenAlarmActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(LockScreenAlarmActivity.EXTRA_DEVICE_NAME, deviceName)
            putExtra(LockScreenAlarmActivity.EXTRA_REASON, reason)
        }
        val fsiPending = PendingIntent.getActivity(
            context,
            200,
            fullScreenIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif = NotificationCompat.Builder(context, CHANNEL_ALARM)
            .setSmallIcon(R.drawable.ic_stat_alert)
            .setContentTitle("⚠️ 防丢警报：$deviceName")
            .setContentText(reason)
            .setStyle(NotificationCompat.BigTextStyle().bigText(reason))
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setAutoCancel(false)
            .setFullScreenIntent(fsiPending, true)
            .setContentIntent(fsiPending)
            .addAction(
                0,
                "停止警报",
                actionPendingIntent(context, NotificationActionReceiver.ACTION_STOP_ALARM, 201)
            )
            .build()
        nm.notify(NOTIF_ID_ALARM, notif)
    }

    fun cancelAlarmNotification(context: Context) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        nm.cancel(NOTIF_ID_ALARM)
    }

    fun showEarbudCaseAlertNotification(context: Context, title: String, detail: String) {
        ensureChannels(context)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val openPending = PendingIntent.getActivity(
            context,
            300,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif = NotificationCompat.Builder(context, CHANNEL_ALERT_ITEMS)
            .setSmallIcon(R.drawable.ic_stat_alert)
            .setContentTitle(title)
            .setContentText(detail)
            .setStyle(NotificationCompat.BigTextStyle().bigText(detail))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setAutoCancel(true)
            .setContentIntent(openPending)
            .addAction(
                0,
                "本次忽略",
                actionPendingIntent(context, NotificationActionReceiver.ACTION_DISMISS_CASE, 301)
            )
            .build()
        nm.notify(NOTIF_ID_CASE_ALERT, notif)
    }

    fun cancelEarbudCaseAlertNotification(context: Context) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        nm.cancel(NOTIF_ID_CASE_ALERT)
    }

    fun showItemAlertNotification(context: Context, itemId: String, title: String, detail: String) {
        ensureChannels(context)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val notifId = NOTIF_ID_ITEM_BASE + (itemId.hashCode() and 0x3FF)
        val openPending = PendingIntent.getActivity(
            context,
            notifId,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val ignoreIntent = Intent(context, NotificationActionReceiver::class.java).apply {
            action = NotificationActionReceiver.ACTION_DISMISS_ITEM
            putExtra(NotificationActionReceiver.EXTRA_ITEM_ID, itemId)
        }
        val ignorePending = PendingIntent.getBroadcast(
            context,
            notifId + 1000,
            ignoreIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif = NotificationCompat.Builder(context, CHANNEL_ALERT_ITEMS)
            .setSmallIcon(R.drawable.ic_stat_alert)
            .setContentTitle(title)
            .setContentText(detail)
            .setStyle(NotificationCompat.BigTextStyle().bigText(detail))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setAutoCancel(true)
            .setContentIntent(openPending)
            .addAction(0, "本次外出忽略", ignorePending)
            .build()
        nm.notify(notifId, notif)
    }

    fun showRollCallNotification(context: Context, spaceName: String, missingNames: List<String>) {
        ensureChannels(context)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val openPending = PendingIntent.getActivity(
            context,
            400,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val missingStr = missingNames.joinToString("、") { "【$it】" }
        val detail = "刚离开「$spaceName」时自动点名，未检测到以下必带物品：$missingStr，请确认是否忘带！"
        val notif = NotificationCompat.Builder(context, CHANNEL_ALERT_ITEMS)
            .setSmallIcon(R.drawable.ic_stat_alert)
            .setContentTitle("⚠️ 出门点名提醒：缺少 ${missingNames.size} 件物品")
            .setContentText(detail)
            .setStyle(NotificationCompat.BigTextStyle().bigText(detail))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setAutoCancel(true)
            .setContentIntent(openPending)
            .build()
        nm.notify(NOTIF_ID_ROLL_CALL, notif)
    }

    fun showSystemNotice(context: Context, notifId: Int, title: String, detail: String) {
        ensureChannels(context)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val openPending = PendingIntent.getActivity(
            context,
            notifId,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif = NotificationCompat.Builder(context, CHANNEL_SYSTEM)
            .setSmallIcon(R.drawable.ic_stat_blecenter)
            .setContentTitle(title)
            .setContentText(detail)
            .setStyle(NotificationCompat.BigTextStyle().bigText(detail))
            .setAutoCancel(true)
            .setContentIntent(openPending)
            .build()
        nm.notify(notifId, notif)
    }

    fun cancelSystemNotice(context: Context, notifId: Int) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        nm.cancel(notifId)
    }

    private fun actionPendingIntent(context: Context, action: String, reqCode: Int): PendingIntent {
        val intent = Intent(context, NotificationActionReceiver::class.java).setAction(action)
        return PendingIntent.getBroadcast(
            context,
            reqCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
