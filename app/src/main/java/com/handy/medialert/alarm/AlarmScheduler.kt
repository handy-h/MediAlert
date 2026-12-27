package com.handy.medialert.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.util.Log
import com.handy.medialert.data.entity.Medication
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * 分级递进提醒闹钟调度：每药按 [AlertPlan] 调度耗尽前 4/2/1/0 天四个阶段，
 * 未补充库存时逐级再提醒。补货后重新注册会先取消全部旧阶段再按新耗尽日计划，
 * 旧阶段闹钟不会残留误报（接收端另有查库防过期校验）。
 *
 * PendingIntent 身份用 Intent data URI（medialert://alarm/{药品id}/{阶段}）区分，
 * requestCode 固定 0，避免 hash 组合 requestCode 在不同药品间碰撞互相覆盖。
 */
class AlarmScheduler(private val context: Context) {
    private val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
    private val alertedMarks = AlertedMarkStore(context)

    fun scheduleAlarm(medication: Medication) {
        // 先取消全部阶段（含旧版闹钟身份），避免耗尽日变化后旧阶段残留；
        // 取消异常不阻断后续调度
        try {
            cancelAlarm(medication.id)
        } catch (e: Exception) {
            Log.w("AlarmScheduler", "取消旧闹钟失败，继续调度：id=${medication.id}", e)
        }
        if (!medication.isActive) return

        // 清理旧耗尽日期的已提醒标记，并把当前耗尽日已提醒阶段传入计划做补发去重
        val depletionDate = medication.depletionDate()
        val alertedStages = try {
            alertedMarks.pruneOtherDepletionDates(medication.id, depletionDate)
            alertedMarks.alertedStages(medication.id, depletionDate)
        } catch (e: Exception) {
            Log.w("AlarmScheduler", "读取已提醒标记失败，按未提醒处理：id=${medication.id}", e)
            emptySet()
        }

        val planned = AlertPlan.plan(medication, LocalDateTime.now(), alertedStages)
        planned.forEach { alert ->
            // 逐阶段隔离异常：单个阶段调度失败不中断其余阶段
            try {
                scheduleStage(medication, alert)
            } catch (e: Exception) {
                Log.w(
                    "AlarmScheduler",
                    "阶段闹钟调度失败：id=${medication.id} stage=${alert.stage.key}",
                    e
                )
            }
        }
    }

    private fun scheduleStage(medication: Medication, alert: PlannedAlert) {
        val intent = stageIntent(medication.id, alert.stage).apply {
            putExtra("medication_id", medication.id)
            putExtra("medication_name", medication.genericName)
            putExtra("alert_type", alert.stage.key)
        }

        val pendingIntent = PendingIntent.getBroadcast(
            context,
            0,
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

    /**
     * 取消该药品全部阶段闹钟（data URI 身份），并兼容取消旧版闹钟：
     * 旧版单闹钟与上一版分级闹钟均为无 data 的 Intent + hash requestCode，
     * 与新身份不重叠，需分别取消。单个取消异常不阻断其余取消。
     */
    fun cancelAlarm(medicationId: Long) {
        AlertStage.entries.forEach { stage ->
            cancelPendingIntent(stageIntent(medicationId, stage), 0)
            cancelPendingIntent(
                Intent(context, AlarmReceiver::class.java),
                legacyStageRequestCode(medicationId, stage)
            )
        }
        cancelPendingIntent(
            Intent(context, AlarmReceiver::class.java),
            legacyRequestCode(medicationId)
        )
    }

    private fun cancelPendingIntent(intent: Intent, requestCode: Int) {
        try {
            val pendingIntent = PendingIntent.getBroadcast(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            alarmManager.cancel(pendingIntent)
            pendingIntent.cancel()
        } catch (e: Exception) {
            Log.w("AlarmScheduler", "取消闹钟失败：requestCode=$requestCode", e)
        }
    }

    /** 阶段闹钟 Intent：data URI 承载药品+阶段身份，extras 不参与身份判定 */
    private fun stageIntent(medicationId: Long, stage: AlertStage): Intent =
        Intent(context, AlarmReceiver::class.java).apply {
            data = Uri.parse("medialert://alarm/$medicationId/${stage.key}")
        }

    companion object {
        /** 上一版分级闹钟 requestCode（无 data 身份），仅用于升级后取消残留 */
        fun legacyStageRequestCode(medicationId: Long, stage: AlertStage): Int {
            return medicationId.hashCode() * 31 + stage.ordinal
        }

        /** 旧版单闹钟 requestCode，仅用于升级后取消残留 */
        fun legacyRequestCode(medicationId: Long): Int {
            return medicationId.hashCode()
        }
    }
}
