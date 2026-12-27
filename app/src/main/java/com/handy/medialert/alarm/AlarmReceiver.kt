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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val medicationId = intent.getLongExtra("medication_id", -1)
        if (medicationId == -1L) return
        val alertType = intent.getStringExtra("alert_type") ?: "1day"
        val appContext = context.applicationContext

        // 触发时查库核对：药品已删除/停用/耗尽的过期闹钟不再发通知
        val pendingResult = goAsync()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope.launch {
            try {
                val app = appContext as? MediAlertApplication
                val medication = app?.repository?.getMedicationById(medicationId)
                if (medication == null || !medication.isActive || medication.daysUntilDepletion() <= 0) {
                    return@launch
                }
                showNotification(appContext, medicationId, medication.genericName, alertType)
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
        medicationId: Long,
        medicationName: String,
        alertType: String
    ) {
        // Android 13+ 无通知权限时直接放弃，避免无意义的异常路径
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            Log.w("AlarmReceiver", "通知权限未授予，跳过通知：id=$medicationId")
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
            putExtra("medication_id", medicationId)
        }
        // 使用 hashCode 避免 Long 转 Int 溢出（与 AlarmScheduler.generateRequestCode 保持一致）
        val requestCode = medicationId.hashCode()
        val pendingIntent = PendingIntent.getActivity(
            context,
            requestCode,
            activityIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = when (alertType) {
            "1day" -> context.getString(R.string.notification_title_1day)
            else -> context.getString(R.string.notification_title_generic)
        }

        val content = context.getString(R.string.notification_content, medicationName)

        val notification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(content)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        try {
            notificationManager.notify(requestCode, notification)
        } catch (e: SecurityException) {
            Log.w("AlarmReceiver", "通知发送被拒绝：id=$medicationId", e)
        } catch (e: Exception) {
            Log.w("AlarmReceiver", "通知发送失败：id=$medicationId", e)
        }
    }
}
