package com.handy.medialert.alarm

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.handy.medialert.MainActivity
import com.handy.medialert.MediAlertApplication
import com.handy.medialert.R
import com.handy.medialert.data.entity.Medication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * 分级提醒接收端：触发时查库核对当前耗尽状态，防过期误报。
 * - 药品已删除/停用：不发；
 * - 非 0day 阶段：剩余天数须落在该阶段窗口（阶段天数-1..阶段天数）内；
 *   更大说明已补货、耗尽日已推远，更小说明已进入更紧迫阶段，均不发；
 * - 0day 阶段：只在耗尽当天（剩余 0 天）发；剩余大于 0 说明已补货，不发。
 * 通知成功发出后写已提醒标记，供调度补发去重。
 */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val medicationId = intent.getLongExtra("medication_id", -1)
        if (medicationId == -1L) return
        val stage = AlertStage.fromKey(intent.getStringExtra("alert_type"))
        val appContext = context.applicationContext

        val pendingResult = goAsync()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope.launch {
            try {
                val app = appContext as? MediAlertApplication
                val medication = app?.repository?.getMedicationById(medicationId)
                if (medication == null || !medication.isActive) {
                    return@launch
                }
                val daysLeft = medication.daysUntilDepletion()
                val shouldNotify = when (stage) {
                    AlertStage.ZERO_DAY -> daysLeft == 0
                    else -> daysLeft in (stage.daysBefore - 1)..stage.daysBefore
                }
                if (!shouldNotify) {
                    Log.i(
                        "AlarmReceiver",
                        "阶段提醒已过期跳过：id=$medicationId stage=${stage.key} daysLeft=$daysLeft"
                    )
                    return@launch
                }
                if (showNotification(appContext, medication, stage, daysLeft)) {
                    // 发出成功才写标记；权限未授予等失败不写，后续刷新可再补发
                    try {
                        AlertedMarkStore(appContext).markAlerted(
                            medicationId, stage, medication.depletionDate()
                        )
                    } catch (e: Exception) {
                        Log.w("AlarmReceiver", "写已提醒标记失败：id=$medicationId", e)
                    }
                }
            } catch (e: Exception) {
                Log.w("AlarmReceiver", "闹钟通知处理失败：id=$medicationId", e)
            } finally {
                pendingResult.finish()
                scope.cancel()
            }
        }
    }

    /** @return true 表示通知已提交系统显示（可写已提醒标记） */
    private fun showNotification(
        context: Context,
        medication: Medication,
        stage: AlertStage,
        daysLeft: Int
    ): Boolean {
        // Android 13+ 无通知权限时直接放弃，避免无意义的异常路径
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            Log.w("AlarmReceiver", "通知权限未授予，跳过通知：id=${medication.id}")
            return false
        }

        val channelId = MediAlertApplication.CHANNEL_ID
        val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        // 确保通知渠道存在（Pre-Oreo 跳过；Oreo+ Application.onCreate 已预创建，此处为安全回退）
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val existingChannel = notificationManager.getNotificationChannel(channelId)
            if (existingChannel == null) {
                val channel = NotificationChannel(
                    channelId,
                    context.getString(R.string.notification_channel_name),
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = context.getString(R.string.notification_channel_desc)
                }
                notificationManager.createNotificationChannel(channel)
            }
        }

        // 应用通知总开关或渠道被关时 notify 会被系统静默丢弃：
        // 视为未发出（不写已提醒标记），用户开启后刷新提醒可再补发
        if (!notificationManager.areNotificationsEnabled() ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                notificationManager.getNotificationChannel(channelId)?.importance ==
                NotificationManager.IMPORTANCE_NONE)
        ) {
            Log.w("AlarmReceiver", "通知总开关/渠道已关闭，跳过通知：id=${medication.id}")
            return false
        }

        val activityIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("medication_id", medication.id)
            // data URI 区分药品+阶段身份，避免 PendingIntent 碰撞串话
            data = Uri.parse("medialert://alarm/${medication.id}/${stage.key}")
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            0,
            activityIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        // 通知 ID 按药品+阶段区分，各阶段通知互不覆盖
        val notificationId = ((medication.id % 100000) * 10 + stage.ordinal).toInt()

        val titleRes = when (stage) {
            AlertStage.FOUR_DAY -> R.string.notification_title_4day
            AlertStage.TWO_DAY -> R.string.notification_title_2day
            AlertStage.ONE_DAY -> R.string.notification_title_1day
            AlertStage.ZERO_DAY -> R.string.notification_title_0day
        }
        val contentRes = when (stage) {
            AlertStage.FOUR_DAY -> R.string.notification_content_4day
            AlertStage.TWO_DAY -> R.string.notification_content_2day
            AlertStage.ONE_DAY -> R.string.notification_content_1day
            AlertStage.ZERO_DAY -> R.string.notification_content_0day
        }
        val depletionDate = medication.depletionDate().toString()
        val content = if (stage == AlertStage.ZERO_DAY) {
            context.getString(contentRes, medication.genericName, depletionDate)
        } else {
            context.getString(contentRes, medication.genericName, daysLeft, depletionDate)
        }

        val notification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(titleRes))
            .setContentText(content)
            .setStyle(NotificationCompat.BigTextStyle().bigText(content))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        try {
            notificationManager.notify(notificationId, notification)
            return true
        } catch (e: SecurityException) {
            Log.w("AlarmReceiver", "通知发送被拒绝：id=${medication.id}", e)
        } catch (e: Exception) {
            Log.w("AlarmReceiver", "通知发送失败：id=${medication.id}", e)
        }
        return false
    }
}
