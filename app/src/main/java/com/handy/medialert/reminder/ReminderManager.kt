package com.handy.medialert.reminder

import android.content.Context
import android.util.Log
import com.handy.medialert.alarm.AlarmScheduler
import com.handy.medialert.calendar.CalendarManager
import com.handy.medialert.data.entity.Medication
import com.handy.medialert.repository.MedicationRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * 提醒管理器
 * 负责协调分级递进闹钟提醒（耗尽前 4/2/1/0 天 App 通知）和日历提醒（耗尽前 4 天事件）的注册/取消
 * 解耦 ViewModel 与系统服务的直接依赖
 *
 * 并发说明：所有公开方法都在 [registerMutex] 内执行，内部逻辑拆为无锁的
 * cancelInternal 等函数，避免 Mutex 不可重入导致的死锁。
 * 日历事件 ID 只通过定向更新写库，禁止整行 update 用旧快照覆盖库存等字段。
 */
class ReminderManager(
    private val context: Context,
    private val repository: MedicationRepository,
    private val alarmScheduler: AlarmScheduler = AlarmScheduler(context),
    private val calendarManager: CalendarManager = CalendarManager(context)
) {
    private val registerMutex = Mutex()

    /**
     * 为药品注册提醒（分级闹钟 + 日历）。
     * 停用药品取消全部提醒；已耗尽但活跃的药品取消日历事件，
     * 但仍调度耗尽当天 0day 紧急通知。
     * 日历失败不阻断闹钟注册；calendarId 为 null 时删除旧日历事件、只注册闹钟。
     * @return 更新后的药品（包含最新 calendarEventId）
     */
    suspend fun registerReminders(
        medication: Medication,
        calendarId: Long? = null
    ): Medication = withContext(Dispatchers.IO) {
        registerMutex.withLock {
            registerInternal(medication, calendarId)
        }
    }

    /** 无锁注册逻辑；调用方必须已持有 registerMutex */
    private suspend fun registerInternal(
        medication: Medication,
        calendarId: Long?
    ): Medication {
        if (!medication.isActive) {
            val idCleared = cancelInternal(medication)
            return if (idCleared) medication.copy(calendarEventId = null) else medication
        }

        if (medication.daysUntilDepletion() <= 0) {
            // 已耗尽但活跃：日历事件已无意义，删除并清 ID；
            // 闹钟仍按分级计划调度 0day 紧急提醒（计划函数内部判断是否补发）
            var newEventId: Long? = medication.calendarEventId
            if (medication.calendarEventId != null) {
                val deleted = try {
                    calendarManager.deleteEvent(medication.calendarEventId)
                } catch (e: Exception) {
                    Log.w("ReminderManager", "删除日历事件失败：id=${medication.id}", e)
                    false
                }
                if (deleted) {
                    newEventId = null
                    try {
                        repository.updateCalendarEventId(medication.id, null)
                    } catch (e: Exception) {
                        Log.w("ReminderManager", "清除 calendarEventId 失败：id=${medication.id}", e)
                    }
                }
            }
            try {
                alarmScheduler.scheduleAlarm(medication)
            } catch (e: Exception) {
                Log.w("ReminderManager", "闹钟注册失败：id=${medication.id}", e)
            }
            return medication.copy(calendarEventId = newEventId)
        }

        var newEventId: Long? = medication.calendarEventId

        // 日历事件（提前4天）：失败只记录日志，保留旧 ID 待后续清理，不阻断闹钟
        try {
            if (calendarId != null) {
                val result = calendarManager.addMedicationAlert(
                    calendarId, medication, medication.calendarEventId
                )
                if (result != null) newEventId = result
            } else if (medication.calendarEventId != null) {
                // 未选择日历：删除旧事件，删除成功才清 ID
                if (calendarManager.deleteEvent(medication.calendarEventId)) {
                    newEventId = null
                }
            }
        } catch (e: Exception) {
            Log.w("ReminderManager", "日历提醒注册失败：id=${medication.id}", e)
        }

        // 分级闹钟（耗尽前 4/2/1/0 天）：无论日历成败都注册
        try {
            alarmScheduler.scheduleAlarm(medication)
        } catch (e: Exception) {
            Log.w("ReminderManager", "闹钟注册失败：id=${medication.id}", e)
        }

        // 事件 ID 变化时定向写库
        if (newEventId != medication.calendarEventId) {
            try {
                repository.updateCalendarEventId(medication.id, newEventId)
            } catch (e: Exception) {
                Log.w("ReminderManager", "更新 calendarEventId 失败：id=${medication.id}", e)
            }
            return medication.copy(calendarEventId = newEventId)
        }
        return medication
    }

    /**
     * 取消药品的所有提醒（闹钟 + 日历事件）。
     * 日历事件删除成功才清除数据库中的 ID；失败保留 ID 待权限恢复后清理。
     */
    suspend fun cancelReminders(medication: Medication) {
        withContext(Dispatchers.IO) {
            registerMutex.withLock {
                cancelInternal(medication)
            }
        }
    }

    /**
     * 无锁取消逻辑；调用方必须已持有 registerMutex。
     * @return true 表示数据库中已无事件 ID（本就没有，或删除并清除成功）
     */
    private suspend fun cancelInternal(medication: Medication): Boolean {
        try {
            alarmScheduler.cancelAlarm(medication.id)
        } catch (e: Exception) {
            Log.w("ReminderManager", "取消闹钟失败：id=${medication.id}", e)
        }

        val eventId = medication.calendarEventId ?: return true
        val deleted = try {
            calendarManager.deleteEvent(eventId)
        } catch (e: Exception) {
            Log.w("ReminderManager", "删除日历事件失败：id=${medication.id}", e)
            false
        }
        if (!deleted) return false
        return try {
            repository.updateCalendarEventId(medication.id, null)
            true
        } catch (e: Exception) {
            Log.w("ReminderManager", "清除 calendarEventId 失败：id=${medication.id}", e)
            false
        }
    }

    /**
     * 刷新全部药品的提醒：活跃药品重新注册分级提醒（含已耗尽的 0day），停用药品取消。
     * 锁内按 id 重新查库取最新状态再注册，避免调用方传入的旧快照
     * （库存/耗尽日/日历事件 ID 已变化）把提醒注册回过期状态；
     * 药品已删除时按快照取消其残留提醒。逐项隔离异常，单个失败不中断整批。
     * @param calendarId 日历账户ID（null 则只注册闹钟，并清理旧日历事件）
     */
    suspend fun refreshAllReminders(
        medications: List<Medication>,
        calendarId: Long?
    ) = withContext(Dispatchers.IO) {
        registerMutex.withLock {
            medications.forEach { snapshot ->
                try {
                    val latest = repository.getMedicationById(snapshot.id)
                    if (latest == null) {
                        cancelInternal(snapshot)
                    } else {
                        registerInternal(latest, calendarId)
                    }
                } catch (e: Exception) {
                    Log.w("ReminderManager", "刷新提醒失败：id=${snapshot.id}", e)
                }
            }
        }
    }

    /**
     * 只对账闹钟（不碰日历事件）：锁内按 id 重新查库，活跃药品按分级计划调度，
     * 停用/已删除药品取消全部阶段。用于精确闹钟权限变化、应用启动自愈等场景。
     */
    suspend fun reconcileAlarms(medications: List<Medication>) = withContext(Dispatchers.IO) {
        registerMutex.withLock {
            medications.forEach { snapshot ->
                try {
                    val latest = repository.getMedicationById(snapshot.id)
                    if (latest == null) {
                        alarmScheduler.cancelAlarm(snapshot.id)
                    } else {
                        alarmScheduler.scheduleAlarm(latest)
                    }
                } catch (e: Exception) {
                    Log.w("ReminderManager", "闹钟对账失败：id=${snapshot.id}", e)
                }
            }
        }
    }
}
