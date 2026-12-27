package com.handy.medialert.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.handy.medialert.MediAlertApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * 系统状态变化后的提醒自愈：
 * - 开机 / 时区变化 / 系统时间变化：刷新全部提醒（日历事件 + 闹钟），
 *   停用/已耗尽药品的旧提醒一并取消；
 * - 精确闹钟权限变化：只对账闹钟（权限授予后升级为精确，撤销后降级）。
 * 统一使用 Application 单例的 repository / reminderManager，避免多实例锁不互斥。
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val isExactAlarmChange = action == ACTION_EXACT_ALARM_PERMISSION_CHANGED
        if (!isExactAlarmChange && action !in REFRESH_ACTIONS) return

        val app = context.applicationContext as? MediAlertApplication ?: return
        val pendingResult = goAsync()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        scope.launch {
            try {
                // 全部药品（含停用），以便取消停用/已耗尽药品残留的提醒
                val medications = app.repository.getAllMedications().first()
                if (isExactAlarmChange) {
                    app.reminderManager.reconcileAlarms(medications)
                } else {
                    // 先恢复闹钟（快速恢复，不依赖日历权限）
                    app.reminderManager.reconcileAlarms(medications)
                    // 再刷新完整提醒（日历事件原地更新 + 闹钟）
                    val prefs = context.getSharedPreferences("medialert_prefs", Context.MODE_PRIVATE)
                    val calendarId = prefs.getLong("calendar_id", -1L).takeIf { it >= 0 }
                    app.reminderManager.refreshAllReminders(medications, calendarId)
                }
            } catch (e: Exception) {
                Log.e("BootReceiver", "提醒自愈刷新失败：action=$action", e)
            } finally {
                pendingResult.finish()
                scope.cancel()
            }
        }
    }

    companion object {
        private const val ACTION_EXACT_ALARM_PERMISSION_CHANGED =
            "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED"

        private val REFRESH_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_TIME_CHANGED
        )
    }
}
