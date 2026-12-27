package com.handy.medialert.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import com.handy.medialert.data.entity.Medication
import java.time.LocalDateTime
import java.time.ZoneId

class AlarmScheduler(private val context: Context) {
    private val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

    fun scheduleAlarm(medication: Medication) {
        if (!medication.isActive || medication.daysUntilDepletion() <= 0) {
            // 已停用/已耗尽：取消可能残留的旧闹钟，避免过期提醒
            cancelAlarm(medication.id)
            return
        }
        val now = LocalDateTime.now()
        var alertTime = medication.alert1DayDateTime()
        if (!alertTime.isAfter(now)) {
            // 提醒时刻已过但药品未耗尽（如耗尽日为明天、今天 14:00 后才注册）：
            // 改为 1 分钟后补发，而不是直接放弃导致耗尽前无任何通知
            alertTime = now.plusMinutes(1)
        }

        val intent = Intent(context, AlarmReceiver::class.java).apply {
            putExtra("medication_id", medication.id)
            putExtra("medication_name", medication.genericName)
            putExtra("alert_type", "1day")
        }

        val pendingIntent = PendingIntent.getBroadcast(
            context,
            generateRequestCode(medication.id),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val triggerAtMillis = alertTime.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarmManager.canScheduleExactAlarms()) {
                // 精确闹钟权限未授予：降级为允许 Doze 唤醒的非精确闹钟
                scheduleInexact(triggerAtMillis, pendingIntent)
                return
            }
            alarmManager.setExactAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                triggerAtMillis,
                pendingIntent
            )
        } catch (e: SecurityException) {
            Log.w("AlarmScheduler", "精确闹钟权限不足，降级为非精确闹钟", e)
            scheduleInexact(triggerAtMillis, pendingIntent)
        }
    }

    private fun scheduleInexact(triggerAtMillis: Long, pendingIntent: PendingIntent) {
        try {
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                triggerAtMillis,
                pendingIntent
            )
        } catch (e: SecurityException) {
            Log.w("AlarmScheduler", "非精确闹钟注册也被拒绝", e)
        } catch (e: Exception) {
            Log.w("AlarmScheduler", "闹钟注册失败", e)
        }
    }

    fun cancelAlarm(medicationId: Long) {
        val intent = Intent(context, AlarmReceiver::class.java)
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            generateRequestCode(medicationId),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        alarmManager.cancel(pendingIntent)
        pendingIntent.cancel()
    }

    /**
     * 对账全部闹钟：活跃未耗尽的重新调度，停用/已耗尽的取消。
     * 单个药品失败不影响其余药品。
     */
    fun rescheduleAllAlarms(medications: List<Medication>) {
        medications.forEach { medication ->
            try {
                if (medication.isActive && medication.daysUntilDepletion() > 0) {
                    cancelAlarm(medication.id)
                    scheduleAlarm(medication)
                } else {
                    cancelAlarm(medication.id)
                }
            } catch (e: Exception) {
                Log.w("AlarmScheduler", "闹钟对账失败：id=${medication.id}", e)
            }
        }
    }

    /**
     * 生成安全的 PendingIntent requestCode
     * 使用 hashCode 避免 Long 转 Int 的溢出问题
     */
    private fun generateRequestCode(medicationId: Long): Int {
        return medicationId.hashCode()
    }
}
