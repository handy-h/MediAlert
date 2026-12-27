package com.handy.medialert.alarm

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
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
 * - 非 0day 阶段：若剩余天数大于该阶段天数+1，说明已补货、耗尽日已推远，不发；
 *   若已耗尽（剩余 0 天），由 0day 阶段统一提醒，本阶段不发；
 * - 0day 阶段：剩余天数大于 1 说明已补货，不发；耗尽当天或刚耗尽则紧急提醒。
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
                    AlertStage.ZERO_DAY -> daysLeft <= 1
                    else -> daysLeft in 1..(stage.daysBefore + 1)
                }
                if (!shouldNotify) {
                    Log.i(
                        "AlarmReceiver",
                        "阶段提醒已过期跳过：id=$medicationId stage=${stage.key} daysLeft=$daysLeft"
                    )
                    return@launch
                }
                showNotification(appContext, medication, stage, daysLeft)
            } catch (e: Exception) {
                Log.w("AlarmReceiver", "闹钟通知处理失败：id=$medicationId", e)
            } finally {
                pendingResult.finish()
                scope.cancel()
            }
        }
    }

    private fun showNotification(
        context: Context,
        medication: Medication,
        stage: AlertStage,
        daysLeft: Int
    ) {
        // Android 13+ 无通知权限时直接放弃，避免无意义的异常路径
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            Log.w("AlarmReceiver", "通知权限未授予，跳过通知：id=${medication.id}")
            return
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

        val activityIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("medication_id", medication.id)
        }
        // 通知 ID 与 PendingIntent requestCode 均按药品+阶段区分，各阶段通知互不覆盖
        val requestCode = AlarmScheduler.generateRequestCode(medication.id, stage)
        val pendingIntent = PendingIntent.getActivity(
            context,
            requestCode,
            activityIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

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
            notificationManager.notify(requestCode, notification)
        } catch (e: SecurityException) {
            Log.w("AlarmReceiver", "通知发送被拒绝：id=${medication.id}", e)
        } catch (e: Exception) {
            Log.w("AlarmReceiver", "通知发送失败：id=${medication.id}", e)
        }
    }
}
