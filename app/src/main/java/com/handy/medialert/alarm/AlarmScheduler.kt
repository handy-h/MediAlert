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

/**
 * 分级递进提醒闹钟调度：每药按 [AlertPlan] 调度耗尽前 4/2/1/0 天四个阶段，
 * 未补充库存时逐级再提醒。补货后重新注册会先取消全部旧阶段再按新耗尽日计划，
 * 旧阶段闹钟不会残留误报（接收端另有查库防过期校验）。
 */
class AlarmScheduler(private val context: Context) {
    private val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager

    fun scheduleAlarm(medication: Medication) {
        // 先取消全部阶段（含旧版单闹钟），避免耗尽日变化后旧阶段残留
        cancelAlarm(medication.id)
        if (!medication.isActive) return

        val planned = AlertPlan.plan(medication, LocalDateTime.now())
        planned.forEach { alert ->
            scheduleStage(medication, alert)
        }
    }

    private fun scheduleStage(medication: Medication, alert: PlannedAlert) {
        val intent = Intent(context, AlarmReceiver::class.java).apply {
            putExtra("medication_id", medication.id)
            putExtra("medication_name", medication.genericName)
            putExtra("alert_type", alert.stage.key)
        }

        val pendingIntent = PendingIntent.getBroadcast(
            context,
            generateRequestCode(medication.id, alert.stage),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val triggerAtMillis = alert.dateTime.atZone(ZoneId.systemDefault())
            .toInstant().toEpochMilli()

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

    /** 取消该药品全部阶段闹钟，并兼容取消旧版单闹钟（requestCode 无阶段区分） */
    fun cancelAlarm(medicationId: Long) {
        AlertStage.entries.forEach { stage ->
            cancelByRequestCode(generateRequestCode(medicationId, stage))
        }
        cancelByRequestCode(legacyRequestCode(medicationId))
    }

    private fun cancelByRequestCode(requestCode: Int) {
        val intent = Intent(context, AlarmReceiver::class.java)
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        alarmManager.cancel(pendingIntent)
        pendingIntent.cancel()
    }

    /**
     * 对账全部闹钟：活跃药品按分级计划重新调度（含已耗尽的 0day 提醒），
     * 停用药品取消全部阶段。单个药品失败不影响其余药品。
     */
    fun rescheduleAllAlarms(medications: List<Medication>) {
        medications.forEach { medication ->
            try {
                scheduleAlarm(medication)
            } catch (e: Exception) {
                Log.w("AlarmScheduler", "闹钟对账失败：id=${medication.id}", e)
            }
        }
    }

    companion object {
        /**
         * 生成安全的 PendingIntent requestCode：药品 + 阶段组合 hash，
         * 避免 Long 转 Int 溢出，不同阶段互不覆盖。
         */
        fun generateRequestCode(medicationId: Long, stage: AlertStage): Int {
            return medicationId.hashCode() * 31 + stage.ordinal
        }

        /** 旧版单闹钟 requestCode，仅用于升级后取消残留 */
        fun legacyRequestCode(medicationId: Long): Int {
            return medicationId.hashCode()
        }
    }
}
