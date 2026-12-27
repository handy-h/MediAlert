package com.handy.medialert.data.entity

import org.junit.Assert.*
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

class MedicationTest {

    @Test
    fun dailyConsumption_everyXDays_returnsCorrectRate() {
        val medication = createMedication(
            frequencyType = FrequencyType.EVERY_X_DAYS,
            frequencyValue = 2,
            dailyDosage = 1.0
        )
        assertEquals(0.5, medication.dailyConsumption(), 0.001)
    }

    @Test
    fun dailyConsumption_everyXDays_dailyDose() {
        val medication = createMedication(
            frequencyType = FrequencyType.EVERY_X_DAYS,
            frequencyValue = 1,
            dailyDosage = 2.0
        )
        assertEquals(2.0, medication.dailyConsumption(), 0.001)
    }

    @Test
    fun dailyConsumption_everyXthDay_returnsCorrectRate() {
        val medication = createMedication(
            frequencyType = FrequencyType.EVERY_XTH_DAY,
            frequencyValue = 2,
            dailyDosage = 3.0
        )
        assertEquals(1.0, medication.dailyConsumption(), 0.001)
    }

    @Test
    fun dailyConsumption_everyXthDay_intervalOne() {
        val medication = createMedication(
            frequencyType = FrequencyType.EVERY_XTH_DAY,
            frequencyValue = 1,
            dailyDosage = 1.0
        )
        assertEquals(0.5, medication.dailyConsumption(), 0.001)
    }

    @Test
    fun dailyConsumption_zeroDivisor_returnsZero() {
        // 频率值为 0 是毒数据：日消耗返回 0（视为已耗尽），而不是回退到整剂量误算
        val medication = createMedication(
            frequencyType = FrequencyType.EVERY_X_DAYS,
            frequencyValue = 0,
            dailyDosage = 2.0
        )
        assertEquals(0.0, medication.dailyConsumption(), 0.001)
    }

    @Test
    fun depletionDate_withStartDate_calculatesCorrectly() {
        val medication = createMedication(
            currentStock = 28.0,
            frequencyType = FrequencyType.EVERY_X_DAYS,
            frequencyValue = 1,
            dailyDosage = 1.0,
            startDate = LocalDate.of(2026, 6, 1)
        )
        assertEquals(LocalDate.of(2026, 6, 29), medication.depletionDate())
    }

    @Test
    fun depletionDate_withoutStartDate_usesCreatedAtDate() {
        val createdAtDate = LocalDate.of(2026, 5, 1)
        val createdAt = createdAtDate.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val medication = createMedication(
            currentStock = 10.0,
            frequencyType = FrequencyType.EVERY_X_DAYS,
            frequencyValue = 1,
            dailyDosage = 1.0,
            startDate = null,
            createdAt = createdAt
        )
        assertEquals(createdAtDate.plusDays(10), medication.depletionDate())
    }

    @Test
    fun daysUntilDepletion_countdownDecreasesOverTime() {
        val fiveDaysAgo = LocalDate.now().minusDays(5)
        val createdAt = fiveDaysAgo.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val medication = createMedication(
            currentStock = 10.0,
            frequencyType = FrequencyType.EVERY_X_DAYS,
            frequencyValue = 1,
            dailyDosage = 1.0,
            startDate = null,
            createdAt = createdAt
        )
        // 5 天前创建，10 片每天 1 片，depletionDate = 创建日+10，所以剩余天数应为 5
        val expected = ChronoUnit.DAYS.between(LocalDate.now(), fiveDaysAgo.plusDays(10)).toInt()
        assertEquals(expected, medication.daysUntilDepletion())
    }

    @Test
    fun depletionDate_zeroStock_returnsCreatedAtDate() {
        val createdAtDate = LocalDate.of(2026, 6, 1)
        val createdAt = createdAtDate.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val medication = createMedication(
            currentStock = 0.0,
            frequencyType = FrequencyType.EVERY_X_DAYS,
            frequencyValue = 1,
            dailyDosage = 1.0,
            startDate = null,
            createdAt = createdAt
        )
        // 无开始日期时耗尽日应等于创建日（0 天消耗）
        assertEquals(createdAtDate, medication.depletionDate())
    }

    @Test
    fun depletionDate_fractionalDays_roundsUp() {
        val startDate = LocalDate.of(2026, 6, 1)
        val medication = createMedication(
            currentStock = 5.0,
            frequencyType = FrequencyType.EVERY_X_DAYS,
            frequencyValue = 1,
            dailyDosage = 2.0,
            startDate = startDate
        )
        assertEquals(LocalDate.of(2026, 6, 4), medication.depletionDate())
    }

    @Test
    fun daysUntilDepletion_futureDate_returnsPositive() {
        val today = LocalDate.now()
        val medication = createMedication(
            currentStock = 10.0,
            frequencyType = FrequencyType.EVERY_X_DAYS,
            frequencyValue = 1,
            dailyDosage = 1.0,
            startDate = today
        )
        assertEquals(10, medication.daysUntilDepletion())
    }

    @Test
    fun daysUntilDepletion_pastDate_returnsZero() {
        val pastDate = LocalDate.now().minusDays(100)
        val medication = createMedication(
            currentStock = 1.0,
            frequencyType = FrequencyType.EVERY_X_DAYS,
            frequencyValue = 1,
            dailyDosage = 1.0,
            startDate = pastDate
        )
        // 已耗尽的药品返回 0 而非负数，避免 UI 显示负天数
        assertEquals(0, medication.daysUntilDepletion())
    }

    @Test
    fun getStockDisplay_packagesAndRemainder_showsMixed() {
        val medication = createMedication(
            currentStock = 34.0,
            packageUnit = "盒",
            dosageForm = "片",
            packageSize = 14.0
        )
        assertEquals("2盒6片", medication.getStockDisplay())
    }

    @Test
    fun getStockDisplay_packagesOnly_showsPackages() {
        val medication = createMedication(
            currentStock = 28.0,
            packageUnit = "盒",
            dosageForm = "片",
            packageSize = 14.0
        )
        assertEquals("2盒", medication.getStockDisplay())
    }

    @Test
    fun getStockDisplay_remainderOnly_showsRemainder() {
        val medication = createMedication(
            currentStock = 6.0,
            packageUnit = "盒",
            dosageForm = "片",
            packageSize = 14.0
        )
        assertEquals("6片", medication.getStockDisplay())
    }

    @Test
    fun getStockDisplay_zeroStock_showsZeroRemainder() {
        val medication = createMedication(
            currentStock = 0.0,
            packageUnit = "盒",
            dosageForm = "片",
            packageSize = 14.0
        )
        assertEquals("0片", medication.getStockDisplay())
    }

    @Test
    fun getStockDisplay_singlePackage_showsCorrectly() {
        val medication = createMedication(
            currentStock = 14.0,
            packageUnit = "盒",
            dosageForm = "片",
            packageSize = 14.0
        )
        assertEquals("1盒", medication.getStockDisplay())
    }

    @Test
    fun getStockDisplay_mlUnit_showsCorrectly() {
        val medication = createMedication(
            currentStock = 15.0,
            packageUnit = "瓶",
            dosageForm = "ml",
            packageSize = 10.0
        )
        assertEquals("1瓶5ml", medication.getStockDisplay())
    }

    @Test
    fun alert4DayDateTime_returnsCorrectTime() {
        val medication = createMedication(
            currentStock = 28.0,
            frequencyType = FrequencyType.EVERY_X_DAYS,
            frequencyValue = 1,
            dailyDosage = 1.0,
            startDate = LocalDate.of(2026, 6, 1)
        )
        val alertTime = medication.alert4DayDateTime()
        assertEquals(LocalDate.of(2026, 6, 25), alertTime.toLocalDate())
        assertEquals(22, alertTime.hour)
        assertEquals(0, alertTime.minute)
    }

    @Test
    fun alert1DayDateTime_returnsCorrectTime() {
        val medication = createMedication(
            currentStock = 28.0,
            frequencyType = FrequencyType.EVERY_X_DAYS,
            frequencyValue = 1,
            dailyDosage = 1.0,
            startDate = LocalDate.of(2026, 6, 1)
        )
        val alertTime = medication.alert1DayDateTime()
        assertEquals(LocalDate.of(2026, 6, 28), alertTime.toLocalDate())
        assertEquals(14, alertTime.hour)
        assertEquals(0, alertTime.minute)
    }

    @Test
    fun alertColorStatus_urgent_whenDaysLessOrEqualOne() {
        val medication = createMedication(
            currentStock = 1.0,
            frequencyType = FrequencyType.EVERY_X_DAYS,
            frequencyValue = 1,
            dailyDosage = 1.0,
            startDate = LocalDate.now()
        )
        val days = medication.daysUntilDepletion()
        assertTrue("days=$days 应为紧急状态", days <= 1)
    }

    @Test
    fun alertColorStatus_warning_whenDaysBetweenTwoAndFour() {
        val medication = createMedication(
            currentStock = 3.0,
            frequencyType = FrequencyType.EVERY_X_DAYS,
            frequencyValue = 1,
            dailyDosage = 1.0,
            startDate = LocalDate.now()
        )
        val days = medication.daysUntilDepletion()
        assertTrue("days=$days 应为警告状态", days in 2..4)
    }

    @Test
    fun alertColorStatus_normal_whenDaysGreaterThanFour() {
        val medication = createMedication(
            currentStock = 10.0,
            frequencyType = FrequencyType.EVERY_X_DAYS,
            frequencyValue = 1,
            dailyDosage = 1.0,
            startDate = LocalDate.now()
        )
        val days = medication.daysUntilDepletion()
        assertTrue("days=$days 应为正常状态", days > 4)
    }

    @Test
    fun defaultRestockStrategy_whenDepleted_returnsResetFromRestockDate() {
        val today = LocalDate.now()
        val depleted = createMedication(
            currentStock = 1.0,
            frequencyType = FrequencyType.EVERY_X_DAYS,
            frequencyValue = 1,
            dailyDosage = 1.0,
            startDate = today.minusDays(100)
        )
        // 原耗尽日已过 -> daysUntilDepletion() == 0
        assertEquals(0, depleted.daysUntilDepletion())
        assertEquals(RestockStrategy.RESET_FROM_RESTOCK_DATE, depleted.defaultRestockStrategy())
    }

    @Test
    fun defaultRestockStrategy_whenZeroStock_returnsResetFromRestockDate() {
        val today = LocalDate.now()
        val zeroStock = createMedication(
            currentStock = 0.0,
            startDate = today
        )
        assertEquals(RestockStrategy.RESET_FROM_RESTOCK_DATE, zeroStock.defaultRestockStrategy())
    }

    @Test
    fun defaultRestockStrategy_whenNotDepleted_returnsKeepOriginalStart() {
        val today = LocalDate.now()
        val active = createMedication(
            currentStock = 10.0,
            frequencyType = FrequencyType.EVERY_X_DAYS,
            frequencyValue = 1,
            dailyDosage = 1.0,
            startDate = today
        )
        assertEquals(10, active.daysUntilDepletion())
        assertEquals(RestockStrategy.KEEP_ORIGINAL_START, active.defaultRestockStrategy())
    }

    // ============================================================
    // 补货后的耗尽日期计算（二选一策略）
    // ============================================================

    @Test
    fun restocked_resetFromRestockDate_recalculatesFromRestockDate() {
        val restockDate = LocalDate.now()
        // 长时间未打开：起点在 100 天前，剩余 10 片，每天 1 片 -> 原耗尽日已过 90 天
        val stale = createMedication(
            currentStock = 10.0,
            frequencyType = FrequencyType.EVERY_X_DAYS,
            frequencyValue = 1,
            dailyDosage = 1.0,
            startDate = restockDate.minusDays(100)
        )
        assertEquals(0, stale.daysUntilDepletion())

        val restocked = stale.restocked(
            quantity = 30.0,
            strategy = RestockStrategy.RESET_FROM_RESTOCK_DATE,
            restockDate = restockDate
        )

        // 起点在 100 天前、库存 10、每天 1 片：补充日真实剩余为 0，
        // 新库存 = 0 + 30 = 30（不能把已消耗的 10 片重复计入）；
        // 起点重置为补充日 -> 耗尽日 = 补充日 + 30
        assertEquals(30.0, restocked.currentStock, 0.001)
        assertEquals(restockDate, restocked.startDate)
        assertEquals(restockDate.plusDays(30), restocked.depletionDate())
        assertEquals(30, restocked.daysUntilDepletion())
    }

    @Test
    fun restocked_keepOriginalStart_continuesFromOriginalAnchor() {
        val restockDate = LocalDate.now()
        val oldStart = restockDate.minusDays(100)
        val stale = createMedication(
            currentStock = 10.0,
            frequencyType = FrequencyType.EVERY_X_DAYS,
            frequencyValue = 1,
            dailyDosage = 1.0,
            startDate = oldStart
        )

        val restocked = stale.restocked(
            quantity = 30.0,
            strategy = RestockStrategy.KEEP_ORIGINAL_START,
            restockDate = restockDate
        )

        // 当前库存 = 40；起点沿用原 startDate -> 耗尽日 = 原起点 + 40（仍早于今天）
        assertEquals(40.0, restocked.currentStock, 0.001)
        assertEquals(oldStart, restocked.startDate)
        assertEquals(oldStart.plusDays(40), restocked.depletionDate())
        assertEquals(0, restocked.daysUntilDepletion())
    }

    @Test
    fun restocked_keepOriginalStart_withNullStartDate_keepsCreatedAtAnchor() {
        val createdAtDate = LocalDate.of(2026, 5, 1)
        val createdAt = createdAtDate.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val stale = createMedication(
            currentStock = 10.0,
            frequencyType = FrequencyType.EVERY_X_DAYS,
            frequencyValue = 1,
            dailyDosage = 1.0,
            startDate = null,
            createdAt = createdAt
        )

        val restocked = stale.restocked(
            quantity = 5.0,
            strategy = RestockStrategy.KEEP_ORIGINAL_START,
            restockDate = LocalDate.of(2026, 12, 18)
        )

        assertNull(restocked.startDate)
        assertEquals(15.0, restocked.currentStock, 0.001)
        assertEquals(createdAtDate.plusDays(15), restocked.depletionDate())
    }

    @Test
    fun restocked_resetFromRestockDate_withNullStartDate_overridesCreatedAtAnchor() {
        val createdAt = Instant.parse("2026-05-01T00:00:00Z").toEpochMilli()
        val stale = createMedication(
            currentStock = 0.0,
            frequencyType = FrequencyType.EVERY_X_DAYS,
            frequencyValue = 1,
            dailyDosage = 1.0,
            startDate = null,
            createdAt = createdAt
        )
        val restockDate = LocalDate.of(2026, 12, 18)

        val restocked = stale.restocked(
            quantity = 7.0,
            strategy = RestockStrategy.RESET_FROM_RESTOCK_DATE,
            restockDate = restockDate
        )

        assertEquals(restockDate, restocked.startDate)
        assertEquals(restockDate.plusDays(7), restocked.depletionDate())
    }


    // ============================================================
    // 毒数据防御 / 浮点 epsilon / 真实剩余库存
    // ============================================================

    @Test
    fun depletionDate_zeroDosagePoison_doesNotCrash() {
        val startDate = LocalDate.now().minusDays(1)
        val medication = createMedication(
            currentStock = 10.0,
            dailyDosage = 0.0,
            startDate = startDate
        )
        // 0 剂量毒数据视为已耗尽：耗尽日 = 起点，绝不抛 DateTimeException
        assertEquals(startDate, medication.depletionDate())
        assertEquals(0, medication.daysUntilDepletion())
        assertEquals(0.0, medication.remainingStock(), 0.001)
    }

    @Test
    fun depletionDate_nanAndInfinityPoison_doesNotCrash() {
        val startDate = LocalDate.of(2026, 6, 1)
        val nanStock = createMedication(
            currentStock = Double.NaN,
            startDate = startDate
        )
        assertEquals(startDate, nanStock.depletionDate())

        val infiniteDosage = createMedication(
            currentStock = 10.0,
            dailyDosage = Double.POSITIVE_INFINITY,
            startDate = startDate
        )
        assertEquals(startDate, infiniteDosage.depletionDate())

        val negativeStock = createMedication(
            currentStock = -5.0,
            startDate = startDate
        )
        assertEquals(startDate, negativeStock.depletionDate())
    }

    @Test
    fun depletionDate_hugeFrequencyValue_doesNotOverflow() {
        // EVERY_XTH_DAY 时 frequencyValue + 1 曾整数溢出为负数
        val medication = createMedication(
            currentStock = 10.0,
            frequencyType = FrequencyType.EVERY_XTH_DAY,
            frequencyValue = Int.MAX_VALUE,
            dailyDosage = 1.0,
            startDate = LocalDate.of(2026, 6, 1)
        )
        // 不崩溃即可（日消耗极小，耗尽天数超上限时按已耗尽处理）
        medication.depletionDate()
        assertTrue(medication.daysUntilDepletion() >= 0)
    }

    @Test
    fun depletionDate_floatEpsilon_doesNotAddExtraDay() {
        // 2.1 / 0.7 = 3.0000000000000004，向上取整曾多算一天
        val startDate = LocalDate.of(2026, 6, 1)
        val medication = createMedication(
            currentStock = 2.1,
            dailyDosage = 0.7,
            startDate = startDate
        )
        assertEquals(startDate.plusDays(3), medication.depletionDate())
    }

    @Test
    fun getStockDisplay_floatRemainderEpsilon_showsWholePackages() {
        // 4.2 / 1.4 的余数是 4.44e-16，曾显示科学计数法零头
        val medication = createMedication(
            currentStock = 4.2,
            packageSize = 1.4
        )
        assertEquals("3盒", medication.getStockDisplay())
    }

    @Test
    fun remainingStock_atStartDate_equalsCurrentStock() {
        val today = LocalDate.now()
        val medication = createMedication(
            currentStock = 10.0,
            dailyDosage = 1.0,
            startDate = today
        )
        assertEquals(10.0, medication.remainingStock(), 0.001)
        assertEquals(10.0, medication.remainingStock(today), 0.001)
    }

    @Test
    fun remainingStock_afterElapsedDays_subtractsConsumption() {
        val today = LocalDate.now()
        val medication = createMedication(
            currentStock = 10.0,
            dailyDosage = 1.0,
            startDate = today.minusDays(3)
        )
        assertEquals(7.0, medication.remainingStock(), 0.001)
        assertEquals(5.0, medication.remainingStock(today.plusDays(2)), 0.001)
    }

    @Test
    fun remainingStock_longDepleted_clampsToZero() {
        val medication = createMedication(
            currentStock = 10.0,
            dailyDosage = 1.0,
            startDate = LocalDate.now().minusDays(100)
        )
        assertEquals(0.0, medication.remainingStock(), 0.001)
    }

    @Test
    fun restocked_resetWithRemainingStock_addsToRemainingOnly() {
        // 起点 3 天前、库存 10、每天 1 片：剩余 7，补 30 -> 新库存 37
        val restockDate = LocalDate.now()
        val medication = createMedication(
            currentStock = 10.0,
            dailyDosage = 1.0,
            startDate = restockDate.minusDays(3)
        )
        val restocked = medication.restocked(
            quantity = 30.0,
            strategy = RestockStrategy.RESET_FROM_RESTOCK_DATE,
            restockDate = restockDate
        )
        assertEquals(37.0, restocked.currentStock, 0.001)
        assertEquals(restockDate.plusDays(37), restocked.depletionDate())
    }

    private fun createMedication(
        id: Long = 1L,
        genericName: String = "测试药品",
        brandName: String? = null,
        specification: String? = null,
        packageUnit: String = "盒",
        dosageForm: String = "片",
        packageSize: Double = 14.0,
        currentStock: Double = 28.0,
        frequencyType: FrequencyType = FrequencyType.EVERY_X_DAYS,
        frequencyValue: Int = 1,
        dailyDosage: Double = 1.0,
        startDate: LocalDate? = LocalDate.of(2026, 6, 1),
        isActive: Boolean = true,
        calendarEventId: Long? = null,
        createdAt: Long = Instant.parse("2026-06-01T00:00:00Z").toEpochMilli()
    ): Medication = Medication(
        id = id,
        genericName = genericName,
        brandName = brandName,
        specification = specification,
        packageUnit = packageUnit,
        dosageForm = dosageForm,
        packageSize = packageSize,
        currentStock = currentStock,
        frequencyType = frequencyType,
        frequencyValue = frequencyValue,
        dailyDosage = dailyDosage,
        startDate = startDate,
        isActive = isActive,
        calendarEventId = calendarEventId,
        createdAt = createdAt
    )
}
