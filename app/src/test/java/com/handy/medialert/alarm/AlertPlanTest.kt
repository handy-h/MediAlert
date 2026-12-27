package com.handy.medialert.alarm

import com.handy.medialert.TestMedications
import com.handy.medialert.data.entity.Medication
import java.time.LocalDate
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 分级提醒计划纯函数测试。
 * 构造方式：每日消耗 1，startDate = 耗尽日 - currentStock 天，精确控制耗尽日。
 */
class AlertPlanTest {

    private val today: LocalDate = LocalDate.of(2026, 12, 27)
    private val noon: LocalDateTime = today.atTime(12, 0)

    /** 耗尽日为 [depletionDate] 的活跃药品 */
    private fun medDepletingOn(depletionDate: LocalDate, isActive: Boolean = true): Medication {
        val stockDays = java.time.temporal.ChronoUnit.DAYS.between(today, depletionDate)
        return if (stockDays > 0) {
            TestMedications.sample(
                currentStock = stockDays.toDouble(),
                startDate = today,
                isActive = isActive
            )
        } else {
            // 已耗尽：真实库存 5、起点为耗尽日前 5 天（零库存属无效数据，不计划提醒）
            TestMedications.sample(
                currentStock = 5.0,
                startDate = depletionDate.minusDays(5),
                isActive = isActive
            )
        }
    }

    @Test
    fun `正常情况计划四个阶段时刻`() {
        val med = medDepletingOn(today.plusDays(10))

        val plan = AlertPlan.plan(med, noon)

        assertEquals(4, plan.size)
        assertEquals(
            listOf(AlertStage.FOUR_DAY, AlertStage.TWO_DAY, AlertStage.ONE_DAY, AlertStage.ZERO_DAY),
            plan.map { it.stage }
        )
        assertEquals(today.plusDays(6).atTime(22, 0), plan[0].dateTime)
        assertEquals(today.plusDays(8).atTime(22, 0), plan[1].dateTime)
        assertEquals(today.plusDays(9).atTime(14, 0), plan[2].dateTime)
        assertEquals(today.plusDays(10).atTime(9, 0), plan[3].dateTime)
        assertTrue(plan.none { it.isCatchUp })
    }

    @Test
    fun `注册时已过4day阶段只补发该阶段其余正常计划`() {
        // 耗尽日为 3 天后，4day 时刻（昨天 22:00）已过且在 24 小时补发窗口内
        val med = medDepletingOn(today.plusDays(3))

        val plan = AlertPlan.plan(med, noon)

        assertEquals(4, plan.size)
        assertEquals(AlertStage.FOUR_DAY, plan[0].stage)
        assertTrue(plan[0].isCatchUp)
        assertEquals(noon.plusMinutes(1), plan[0].dateTime)
        assertEquals(
            listOf(AlertStage.TWO_DAY, AlertStage.ONE_DAY, AlertStage.ZERO_DAY),
            plan.drop(1).map { it.stage }
        )
        assertTrue(plan.drop(1).none { it.isCatchUp })
    }

    @Test
    fun `多个阶段已过只补发最紧迫的一个`() {
        // 明天耗尽、现在 15:00：4day/2day/1day 均已过，只补发 1day，0day 正常计划
        val med = medDepletingOn(today.plusDays(1))
        val now = today.atTime(15, 0)

        val plan = AlertPlan.plan(med, now)

        assertEquals(2, plan.size)
        assertEquals(AlertStage.ONE_DAY, plan[0].stage)
        assertTrue(plan[0].isCatchUp)
        assertEquals(now.plusMinutes(1), plan[0].dateTime)
        assertEquals(AlertStage.ZERO_DAY, plan[1].stage)
        assertFalse(plan[1].isCatchUp)
        assertEquals(today.plusDays(1).atTime(9, 0), plan[1].dateTime)
    }

    @Test
    fun `过期阶段超过补发窗口不补发`() {
        // 2 天后耗尽：4day 时刻在 2 天前，超出 24 小时窗口，不补发；
        // 2day 为今晚 22:00 正常计划
        val med = medDepletingOn(today.plusDays(2))

        val plan = AlertPlan.plan(med, noon)

        assertEquals(
            listOf(AlertStage.TWO_DAY, AlertStage.ONE_DAY, AlertStage.ZERO_DAY),
            plan.map { it.stage }
        )
        assertTrue(plan.none { it.isCatchUp })
        assertEquals(today.atTime(22, 0), plan[0].dateTime)
    }

    @Test
    fun `耗尽当天上午计划0day正常时刻`() {
        val med = medDepletingOn(today)

        val plan = AlertPlan.plan(med, today.atTime(8, 0))

        assertEquals(1, plan.size)
        assertEquals(AlertStage.ZERO_DAY, plan[0].stage)
        assertFalse(plan[0].isCatchUp)
        assertEquals(today.atTime(9, 0), plan[0].dateTime)
    }

    @Test
    fun `耗尽当天已过9点补发0day`() {
        val med = medDepletingOn(today)

        val plan = AlertPlan.plan(med, noon)

        assertEquals(1, plan.size)
        assertEquals(AlertStage.ZERO_DAY, plan[0].stage)
        assertTrue(plan[0].isCatchUp)
        assertEquals(noon.plusMinutes(1), plan[0].dateTime)
    }

    @Test
    fun `昨天耗尽补发0day更早耗尽不再提醒`() {
        val yesterdayPlan = AlertPlan.plan(medDepletingOn(today.minusDays(1)), noon)
        assertEquals(1, yesterdayPlan.size)
        assertEquals(AlertStage.ZERO_DAY, yesterdayPlan[0].stage)
        assertTrue(yesterdayPlan[0].isCatchUp)

        val longAgoPlan = AlertPlan.plan(medDepletingOn(today.minusDays(30)), noon)
        assertTrue(longAgoPlan.isEmpty())
    }

    @Test
    fun `停用药品不计划任何提醒`() {
        val med = medDepletingOn(today.plusDays(10), isActive = false)

        assertTrue(AlertPlan.plan(med, noon).isEmpty())
    }

    @Test
    fun `零库存不计划任何提醒`() {
        // 零库存时耗尽日是回退值，不应发耗尽当天紧急提醒
        val med = TestMedications.sample(currentStock = 0.0, startDate = today)

        assertTrue(AlertPlan.plan(med, noon).isEmpty())
        assertTrue(AlertPlan.plan(med, today.atTime(8, 0)).isEmpty())
    }

    @Test
    fun `无效剂量数据不计划任何提醒`() {
        val med = TestMedications.sample(currentStock = 30.0, dailyDosage = 0.0, startDate = today)

        assertTrue(AlertPlan.plan(med, noon).isEmpty())
    }

    @Test
    fun `已提醒阶段不再补发未来阶段正常计划`() {
        // 耗尽日 3 天后，4day 已过且已提醒过：不再补发，其余未来阶段照常
        val med = medDepletingOn(today.plusDays(3))

        val plan = AlertPlan.plan(med, noon, alertedStages = setOf(AlertStage.FOUR_DAY))

        assertEquals(
            listOf(AlertStage.TWO_DAY, AlertStage.ONE_DAY, AlertStage.ZERO_DAY),
            plan.map { it.stage }
        )
        assertTrue(plan.none { it.isCatchUp })
    }

    @Test
    fun `最紧迫阶段已提醒时不倒序补发更早阶段`() {
        // 明天耗尽、现在 15:00：1day 已提醒过，不再补发 2day/4day，只剩未来 0day
        val med = medDepletingOn(today.plusDays(1))

        val plan = AlertPlan.plan(
            med, today.atTime(15, 0), alertedStages = setOf(AlertStage.ONE_DAY)
        )

        assertEquals(listOf(AlertStage.ZERO_DAY), plan.map { it.stage })
        assertFalse(plan[0].isCatchUp)
    }

    @Test
    fun `耗尽当天0day已提醒不再补发`() {
        val med = medDepletingOn(today)

        val plan = AlertPlan.plan(med, noon, alertedStages = setOf(AlertStage.ZERO_DAY))

        assertTrue(plan.isEmpty())
    }

    @Test
    fun `补货后耗尽日推远计划随之推远`() {
        // 原耗尽日 3 天后（4day 需补发），补货 27 天量后耗尽日推到 30 天后
        val before = medDepletingOn(today.plusDays(3))
        val after = before.copy(currentStock = before.currentStock + 27.0)

        val beforePlan = AlertPlan.plan(before, noon)
        val afterPlan = AlertPlan.plan(after, noon)

        assertTrue(beforePlan.first().isCatchUp)
        assertEquals(4, afterPlan.size)
        assertTrue(afterPlan.none { it.isCatchUp })
        assertEquals(today.plusDays(26).atTime(22, 0), afterPlan[0].dateTime)
        assertEquals(today.plusDays(30).atTime(9, 0), afterPlan[3].dateTime)
    }
}
