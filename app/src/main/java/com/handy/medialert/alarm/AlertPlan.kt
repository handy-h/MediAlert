package com.handy.medialert.alarm

import com.handy.medialert.data.entity.Medication
import java.time.LocalDateTime
import java.time.temporal.ChronoUnit

/**
 * 分级递进提醒阶段：耗尽前 4 天首次提醒（与日历事件同时），
 * 未补充库存则在耗尽前 2 天、1 天、耗尽当天逐级再提醒。
 * [key] 为闹钟 Intent 中 alert_type 的取值，兼容旧版 "1day"。
 */
enum class AlertStage(val daysBefore: Int, val hour: Int, val minute: Int, val key: String) {
    FOUR_DAY(4, 22, 0, "4day"),
    TWO_DAY(2, 22, 0, "2day"),
    ONE_DAY(1, 14, 0, "1day"),
    ZERO_DAY(0, 9, 0, "0day");

    companion object {
        fun fromKey(key: String?): AlertStage =
            entries.firstOrNull { it.key == key } ?: ONE_DAY
    }
}

/** 一次计划中的提醒：[isCatchUp] 表示阶段时刻已过、钳制到 1 分钟后补发 */
data class PlannedAlert(
    val stage: AlertStage,
    val dateTime: LocalDateTime,
    val isCatchUp: Boolean = false
)

/**
 * 提醒计划纯函数：根据药品耗尽日与当前时刻，算出应调度的全部阶段闹钟。
 *
 * 规则：
 * - 停用药品不计划任何提醒；
 * - 未来阶段时刻正常计划；
 * - 已过阶段只补发最紧迫的一个（钳制到 1 分钟后），其余过期阶段跳过，
 *   避免注册较晚时多个阶段同时补发刷屏；补发仅限阶段时刻在最近 24 小时内，
 *   防止每次刷新提醒都重复补发同一阶段；
 * - 已耗尽（耗尽日为今天或已过）只计划耗尽当天 0day 提醒，
 *   且耗尽日距今超过 1 天的不再补发，避免长期已耗尽药品反复打扰。
 */
object AlertPlan {

    /** 过期阶段允许补发的时间窗口 */
    private const val CATCH_UP_WINDOW_HOURS = 24L

    fun plan(medication: Medication, now: LocalDateTime): List<PlannedAlert> {
        if (!medication.isActive) return emptyList()

        val depletionDate = medication.depletionDate()
        val daysUntil = ChronoUnit.DAYS.between(now.toLocalDate(), depletionDate)

        val stageTimes = AlertStage.entries.map { stage ->
            stage to depletionDate.minusDays(stage.daysBefore.toLong())
                .atTime(stage.hour, stage.minute)
        }

        if (daysUntil <= 0) {
            // 已耗尽：只保留 0day 紧急提醒
            val zeroTime = stageTimes.first { it.first == AlertStage.ZERO_DAY }.second
            return when {
                zeroTime.isAfter(now) ->
                    listOf(PlannedAlert(AlertStage.ZERO_DAY, zeroTime))
                // 耗尽日为今天或昨天且 0day 时刻已过：补发一次；更早耗尽的不再打扰
                daysUntil >= -1 ->
                    listOf(PlannedAlert(AlertStage.ZERO_DAY, now.plusMinutes(1), isCatchUp = true))
                else -> emptyList()
            }
        }

        val future = stageTimes
            .filter { it.second.isAfter(now) }
            .map { PlannedAlert(it.first, it.second) }

        // 已过阶段中最紧迫（daysBefore 最小）且在补发窗口内的一个，钳制补发
        val catchUp = stageTimes
            .filter { !it.second.isAfter(now) }
            .filter { ChronoUnit.HOURS.between(it.second, now) <= CATCH_UP_WINDOW_HOURS }
            .minByOrNull { it.first.daysBefore }
            ?.let { PlannedAlert(it.first, now.plusMinutes(1), isCatchUp = true) }

        return listOfNotNull(catchUp) + future
    }
}
