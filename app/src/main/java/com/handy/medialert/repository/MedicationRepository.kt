package com.handy.medialert.repository

import com.handy.medialert.data.dao.MedicationDao
import com.handy.medialert.data.dao.StockLogDao
import com.handy.medialert.data.entity.Medication
import com.handy.medialert.data.entity.RestockStrategy
import com.handy.medialert.data.entity.StockLog
import com.handy.medialert.data.entity.StockLogType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import java.time.LocalDate

class MedicationRepository(
    private val medicationDao: MedicationDao,
    private val stockLogDao: StockLogDao,
    /** 事务执行器；生产环境注入 Room.withTransaction，单测默认直接执行 */
    private val transactionRunner: suspend (suspend () -> Unit) -> Unit = { block -> block() }
) {
    fun getAllActiveMedications(): Flow<List<Medication>> = medicationDao.getAllActive().flowOn(Dispatchers.IO)
    fun getAllInactiveMedications(): Flow<List<Medication>> = medicationDao.getAllInactive().flowOn(Dispatchers.IO)
    fun getAllMedications(): Flow<List<Medication>> = medicationDao.getAll().flowOn(Dispatchers.IO)
    suspend fun getMedicationById(id: Long): Medication? = medicationDao.getById(id)

    suspend fun addMedication(medication: Medication): Long {
        return medicationDao.insert(medication)
    }

    suspend fun updateMedication(medication: Medication) {
        medicationDao.update(medication)
    }

    suspend fun deleteMedication(medication: Medication) {
        medicationDao.delete(medication)
    }

    suspend fun addStock(
        medicationId: Long,
        quantity: Double,
        reason: String? = null,
        strategy: RestockStrategy = RestockStrategy.RESET_FROM_RESTOCK_DATE,
        restockDate: LocalDate = LocalDate.now()
    ) {
        require(quantity.isFinite() && quantity > 0) { "补充数量必须为大于 0 的有限数值" }
        transactionRunner tx@{
            val medication = medicationDao.getById(medicationId) ?: return@tx
            val updated = medication.restocked(quantity, strategy, restockDate)
            // 库存与消耗起点（startDate）需同时写入，避免只加库存导致耗尽日期仍停留在过去
            medicationDao.updateStockAndStartDate(medicationId, updated.currentStock, updated.startDate)
            stockLogDao.insert(
                StockLog(
                    medicationId = medicationId,
                    type = StockLogType.PURCHASE,
                    quantity = quantity,
                    reason = reason
                )
            )
        }
    }

    suspend fun reduceStock(medicationId: Long, quantity: Double, reason: String? = null) {
        require(quantity.isFinite() && quantity > 0) { "减少数量必须为大于 0 的有限数值" }
        transactionRunner tx@{
            val medication = medicationDao.getById(medicationId) ?: return@tx
            val newStock = (medication.currentStock - quantity).coerceAtLeast(0.0)
            // 消耗不改变原消耗起点，仅更新库存
            medicationDao.updateStockAndStartDate(medicationId, newStock, medication.startDate)
            stockLogDao.insert(
                StockLog(
                    medicationId = medicationId,
                    type = StockLogType.ADJUSTMENT,
                    quantity = -quantity,
                    reason = reason
                )
            )
        }
    }

    suspend fun setMedicationActive(medicationId: Long, active: Boolean) {
        medicationDao.setActive(medicationId, active)
    }
}
