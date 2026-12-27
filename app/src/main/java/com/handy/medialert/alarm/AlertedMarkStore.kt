package com.handy.medialert.alarm

import android.content.Context
import java.time.LocalDate

/**
 * 已提醒标记的持久化存储：记录某药品在某个耗尽日期下、某阶段是否已发过通知。
 *
 * 用途：补发去重。阶段时刻已过时计划函数会钳制补发，若不记录已提醒状态，
 * 每次刷新/对账都会重复补发同一阶段。标记键含耗尽日期，补货后耗尽日变化，
 * 旧标记自动失效（调度时顺带清理），新耗尽日的各阶段可正常提醒。
 */
class AlertedMarkStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** 该药品在 [depletionDate] 下已提醒过的阶段集合 */
    fun alertedStages(medicationId: Long, depletionDate: LocalDate): Set<AlertStage> =
        AlertStage.entries
            .filter { stage -> prefs.getBoolean(key(medicationId, stage, depletionDate), false) }
            .toSet()

    /** 通知成功发出后写标记（apply 异步落盘，进程被杀时极小概率丢失，可接受） */
    fun markAlerted(medicationId: Long, stage: AlertStage, depletionDate: LocalDate) {
        prefs.edit().putBoolean(key(medicationId, stage, depletionDate), true).apply()
    }

    /** 清理该药品非当前耗尽日期的旧标记，防止补货多次后标记无限堆积 */
    fun pruneOtherDepletionDates(medicationId: Long, keepDate: LocalDate) {
        val prefix = "alerted_${medicationId}_"
        val keepSuffix = "_$keepDate"
        val staleKeys = prefs.all.keys.filter { key ->
            key.startsWith(prefix) && !key.endsWith(keepSuffix)
        }
        if (staleKeys.isEmpty()) return
        val editor = prefs.edit()
        staleKeys.forEach { editor.remove(it) }
        editor.apply()
    }

    private fun key(medicationId: Long, stage: AlertStage, depletionDate: LocalDate): String =
        "alerted_${medicationId}_${stage.key}_$depletionDate"

    private companion object {
        const val PREFS_NAME = "medialert_alerted_marks"
    }
}
