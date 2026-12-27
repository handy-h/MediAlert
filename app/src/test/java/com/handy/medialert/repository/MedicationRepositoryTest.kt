package com.handy.medialert.repository

import com.handy.medialert.data.dao.MedicationDao
import com.handy.medialert.data.dao.StockLogDao
import com.handy.medialert.data.entity.FrequencyType
import com.handy.medialert.data.entity.Medication
import com.handy.medialert.data.entity.RestockStrategy
import com.handy.medialert.data.entity.StockLog
import com.handy.medialert.data.entity.StockLogType
import io.mockk.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.time.LocalDate

class MedicationRepositoryTest {

    private lateinit var medicationDao: MedicationDao
    private lateinit var stockLogDao: StockLogDao
    private lateinit var repository: MedicationRepository

    private val sampleMedication = Medication(
        id = 1L,
        genericName = "厄贝沙坦",
        brandName = "安博维",
        specification = "80/12.5",
        packageUnit = "盒",
        dosageForm = "片",
        packageSize = 14.0,
        currentStock = 28.0,
        frequencyType = FrequencyType.EVERY_X_DAYS,
        frequencyValue = 1,
        dailyDosage = 1.0,
        isActive = true,
        calendarEventId = null
    )

    @Before
    fun setUp() {
        medicationDao = mockk(relaxed = true)
        stockLogDao = mockk(relaxed = true)
        repository = MedicationRepository(medicationDao, stockLogDao)
    }

    // ============================================================
    // 查询操作测试
    // ============================================================

    @Test
    fun getAllActiveMedications_delegatesToDao() = runTest {
        val expected = listOf(sampleMedication)
        every { medicationDao.getAllActive() } returns flowOf(expected)

        val result = repository.getAllActiveMedications().first()
        assertEquals(expected, result)
        verify { medicationDao.getAllActive() }
    }

    @Test
    fun getAllInactiveMedications_delegatesToDao() = runTest {
        val expected = emptyList<Medication>()
        every { medicationDao.getAllInactive() } returns flowOf(expected)

        val result = repository.getAllInactiveMedications().first()
        assertEquals(expected, result)
        verify { medicationDao.getAllInactive() }
    }

    @Test
    fun getAllMedications_delegatesToDao() = runTest {
        val expected = listOf(sampleMedication)
        every { medicationDao.getAll() } returns flowOf(expected)

        val result = repository.getAllMedications().first()
        assertEquals(expected, result)
        verify { medicationDao.getAll() }
    }

    @Test
    fun getMedicationById_existingMedication_returnsMedication() = runTest {
        coEvery { medicationDao.getById(1L) } returns sampleMedication

        val result = repository.getMedicationById(1L)
        assertEquals(sampleMedication, result)
    }

    @Test
    fun getMedicationById_nonExisting_returnsNull() = runTest {
        coEvery { medicationDao.getById(999L) } returns null

        val result = repository.getMedicationById(999L)
        assertNull(result)
    }

    // ============================================================
    // 添加药品测试
    // ============================================================

    @Test
    fun addMedication_insertsAndReturnsId() = runTest {
        coEvery { medicationDao.insert(any()) } returns 1L

        val result = repository.addMedication(sampleMedication)
        assertEquals(1L, result)
        coVerify { medicationDao.insert(sampleMedication) }
    }

    @Test
    fun addMedication_invalidValues_throwAndDoNotInsert() = runTest {
        val invalid = listOf(
            sampleMedication.copy(dailyDosage = 0.0),
            sampleMedication.copy(dailyDosage = Double.NaN),
            sampleMedication.copy(dailyDosage = Double.POSITIVE_INFINITY),
            sampleMedication.copy(packageSize = 0.0),
            sampleMedication.copy(packageSize = Double.NaN),
            sampleMedication.copy(currentStock = -1.0),
            sampleMedication.copy(currentStock = Double.NaN),
            sampleMedication.copy(frequencyValue = 0),
            sampleMedication.copy(frequencyValue = 3651),
            sampleMedication.copy(genericName = "  ")
        )
        invalid.forEach { medication ->
            val result = runCatching { repository.addMedication(medication) }
            assertTrue(
                "应抛 IllegalArgumentException: $medication",
                result.exceptionOrNull() is IllegalArgumentException
            )
        }
        coVerify(exactly = 0) { medicationDao.insert(any()) }
    }

    @Test
    fun updateMedication_invalidValues_throwAndDoNotUpdate() = runTest {
        val result = runCatching {
            repository.updateMedication(sampleMedication.copy(dailyDosage = 0.0))
        }

        assertTrue(result.exceptionOrNull() is IllegalArgumentException)
        coVerify(exactly = 0) { medicationDao.update(any()) }
    }

    // ============================================================
    // 修改药品测试
    // ============================================================

    @Test
    fun updateMedication_delegatesToDao() = runTest {
        val updated = sampleMedication.copy(brandName = "新商品名")
        coEvery { medicationDao.getById(1L) } returns sampleMedication

        repository.updateMedication(updated)
        coVerify { medicationDao.update(updated) }
    }

    @Test
    fun updateMedication_preservesCreatedAtCalendarEventIdAndActiveFromDb() = runTest {
        // 调用方拿着旧快照（停用状态/日历事件/创建时间都是旧值）整行更新时，
        // 必须以库中现有记录为准，防止库存回退、日历事件成孤儿、停用被改回启用
        val existing = sampleMedication.copy(
            isActive = false,
            calendarEventId = 777L,
            createdAt = 123456789L
        )
        coEvery { medicationDao.getById(1L) } returns existing
        val staleSnapshot = sampleMedication.copy(
            brandName = "新商品名",
            isActive = true,
            calendarEventId = null,
            createdAt = 999L
        )

        repository.updateMedication(staleSnapshot)

        coVerify {
            medicationDao.update(match<Medication> {
                it.brandName == "新商品名" &&
                    !it.isActive &&
                    it.calendarEventId == 777L &&
                    it.createdAt == 123456789L
            })
        }
    }

    @Test
    fun updateMedication_notFound_throws() = runTest {
        coEvery { medicationDao.getById(999L) } returns null

        val result = runCatching {
            repository.updateMedication(sampleMedication.copy(id = 999L))
        }

        assertTrue(result.exceptionOrNull() is IllegalArgumentException)
        coVerify(exactly = 0) { medicationDao.update(any()) }
    }

    @Test
    fun deleteMedication_delegatesToDao() = runTest {
        repository.deleteMedication(sampleMedication)
        coVerify { medicationDao.delete(sampleMedication) }
    }

    // ============================================================
    // 补货操作测试
    // ============================================================

    @Test
    fun addStock_updatesStockAndLogsPurchase() = runTest {
        val restockDate = LocalDate.of(2026, 12, 18)
        // 起点 = 补充日，真实剩余 = 28，新库存 = 28 + 14 = 42
        coEvery { medicationDao.getById(1L) } returns
            sampleMedication.copy(startDate = restockDate)

        val done = repository.addStock(1L, 14.0, "采购", restockDate = restockDate)

        assertTrue(done)
        // 验证库存更新: 28 + 14 = 42；默认策略从补充日重新计算，startDate = 补充日
        coVerify { medicationDao.updateStockAndStartDate(1L, 42.0, restockDate) }

        // 验证日志记录
        coVerify {
            stockLogDao.insert(match<StockLog> {
                it.medicationId == 1L &&
                    it.type == StockLogType.PURCHASE &&
                    it.quantity == 14.0 &&
                    it.reason == "采购"
            })
        }
    }

    @Test
    fun addStock_resetStrategy_setsStartDateToRestockDate() = runTest {
        val oldStart = LocalDate.of(2026, 1, 1)
        val medication = sampleMedication.copy(startDate = oldStart)
        coEvery { medicationDao.getById(1L) } returns medication
        val restockDate = LocalDate.of(2026, 12, 18)

        val done = repository.addStock(
            medicationId = 1L,
            quantity = 14.0,
            strategy = RestockStrategy.RESET_FROM_RESTOCK_DATE,
            restockDate = restockDate
        )

        assertTrue(done)
        // 起点 2026-01-01、库存 28、每天 1 片：补充日真实剩余为 0，
        // 新库存 = 0 + 14 = 14（不能把已消耗部分重复计入）
        coVerify { medicationDao.updateStockAndStartDate(1L, 14.0, restockDate) }
    }

    @Test
    fun addStock_keepOriginalStrategy_retainsStartDate() = runTest {
        val oldStart = LocalDate.of(2026, 1, 1)
        val medication = sampleMedication.copy(startDate = oldStart)
        coEvery { medicationDao.getById(1L) } returns medication

        repository.addStock(
            medicationId = 1L,
            quantity = 14.0,
            strategy = RestockStrategy.KEEP_ORIGINAL_START,
            restockDate = LocalDate.of(2026, 12, 18)
        )

        // 沿用原起点：startDate 保持不变，仅累加库存
        coVerify { medicationDao.updateStockAndStartDate(1L, 42.0, oldStart) }
    }

    @Test
    fun addStock_keepOriginalStrategyWithNullStartDate_keepsNull() = runTest {
        val medication = sampleMedication.copy(startDate = null)
        coEvery { medicationDao.getById(1L) } returns medication

        repository.addStock(
            medicationId = 1L,
            quantity = 14.0,
            strategy = RestockStrategy.KEEP_ORIGINAL_START,
            restockDate = LocalDate.of(2026, 12, 18)
        )

        // startDate 为 null 时保持 null，effectiveStart 仍回退到 createdAt（原耗尽日期基准）
        coVerify { medicationDao.updateStockAndStartDate(1L, 42.0, null) }
    }

    @Test
    fun addStock_medicatioNotFound_returnsFalseAndDoesNothing() = runTest {
        coEvery { medicationDao.getById(999L) } returns null

        val done = repository.addStock(999L, 14.0)

        assertFalse(done)

        coVerify(exactly = 0) { medicationDao.updateStockAndStartDate(any(), any(), any()) }
        coVerify(exactly = 0) { stockLogDao.insert(any()) }
    }

    @Test
    fun addStock_runsInsideTransactionRunner() = runTest {
        var transactionCount = 0
        val txRepository = MedicationRepository(medicationDao, stockLogDao) { block ->
            transactionCount++
            block()
        }
        coEvery { medicationDao.getById(1L) } returns
            sampleMedication.copy(startDate = LocalDate.now())

        txRepository.addStock(1L, 14.0, "采购")

        assertEquals(1, transactionCount)
        coVerify { medicationDao.updateStockAndStartDate(1L, 42.0, any()) }
        coVerify { stockLogDao.insert(any()) }
    }

    @Test
    fun addStock_nonPositiveQuantity_throwsAndDoesNothing() = runTest {
        val result = runCatching { repository.addStock(1L, 0.0) }

        assertTrue(result.isFailure)
        coVerify(exactly = 0) { medicationDao.getById(any()) }
        coVerify(exactly = 0) { medicationDao.updateStockAndStartDate(any(), any(), any()) }
        coVerify(exactly = 0) { stockLogDao.insert(any()) }
    }

    @Test
    fun addStock_nonFiniteQuantity_throwsAndDoesNothing() = runTest {
        val result = runCatching { repository.addStock(1L, Double.POSITIVE_INFINITY) }

        assertTrue(result.isFailure)
        coVerify(exactly = 0) { medicationDao.getById(any()) }
        coVerify(exactly = 0) { medicationDao.updateStockAndStartDate(any(), any(), any()) }
        coVerify(exactly = 0) { stockLogDao.insert(any()) }
    }

    // ============================================================
    // 消耗操作测试
    // ============================================================

    @Test
    fun reduceStock_updatesStockAndLogsAdjustment() = runTest {
        coEvery { medicationDao.getById(1L) } returns sampleMedication

        val done = repository.reduceStock(1L, 5.0, "提前消耗")

        assertTrue(done)
        // 验证库存更新: 28 - 5 = 23；消耗不改变原 startDate
        coVerify { medicationDao.updateStockAndStartDate(1L, 23.0, sampleMedication.startDate) }

        // 验证日志记录（数量为负数，类型为 ADJUSTMENT）
        coVerify {
            stockLogDao.insert(match<StockLog> {
                it.medicationId == 1L &&
                    it.type == StockLogType.ADJUSTMENT &&
                    it.quantity == -5.0 &&
                    it.reason == "提前消耗"
            })
        }
    }

    @Test
    fun reduceStock_exceedingStock_coercesToZero() = runTest {
        coEvery { medicationDao.getById(1L) } returns sampleMedication

        // 消耗量超过库存: 实际扣减 = min(100, 28) = 28，库存归零
        val done = repository.reduceStock(1L, 100.0)

        assertTrue(done)
        coVerify { medicationDao.updateStockAndStartDate(1L, 0.0, sampleMedication.startDate) }
        // 日志只记实际扣减量 -28，而不是请求量 -100，账实一致
        coVerify {
            stockLogDao.insert(match<StockLog> {
                it.medicationId == 1L &&
                    it.type == StockLogType.ADJUSTMENT &&
                    it.quantity == -28.0
            })
        }
    }

    @Test
    fun reduceStock_medicatioNotFound_returnsFalseAndDoesNothing() = runTest {
        coEvery { medicationDao.getById(999L) } returns null

        val done = repository.reduceStock(999L, 5.0)

        assertFalse(done)

        coVerify(exactly = 0) { medicationDao.updateStockAndStartDate(any(), any(), any()) }
        coVerify(exactly = 0) { stockLogDao.insert(any()) }
    }

    @Test
    fun reduceStock_nonPositiveQuantity_throwsAndDoesNothing() = runTest {
        val result = runCatching { repository.reduceStock(1L, -1.0) }

        assertTrue(result.isFailure)
        coVerify(exactly = 0) { medicationDao.getById(any()) }
        coVerify(exactly = 0) { medicationDao.updateStockAndStartDate(any(), any(), any()) }
        coVerify(exactly = 0) { stockLogDao.insert(any()) }
    }

    @Test
    fun reduceStock_runsInsideTransactionRunner() = runTest {
        var transactionCount = 0
        val txRepository = MedicationRepository(medicationDao, stockLogDao) { block ->
            transactionCount++
            block()
        }
        coEvery { medicationDao.getById(1L) } returns sampleMedication

        txRepository.reduceStock(1L, 5.0)

        assertEquals(1, transactionCount)
        coVerify { medicationDao.updateStockAndStartDate(1L, 23.0, sampleMedication.startDate) }
        coVerify { stockLogDao.insert(any()) }
    }

    // ============================================================
    // 状态切换测试
    // ============================================================

    @Test
    fun setMedicationActive_deactivate_delegatesToDao() = runTest {
        repository.setMedicationActive(1L, false)
        coVerify { medicationDao.setActive(1L, false) }
    }

    @Test
    fun setMedicationActive_reactivate_delegatesToDao() = runTest {
        repository.setMedicationActive(1L, true)
        coVerify { medicationDao.setActive(1L, true) }
    }
}
