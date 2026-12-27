package com.handy.medialert.repository

import com.handy.medialert.data.dao.MedicationDao
import com.handy.medialert.data.dao.PackageCodeDao
import com.handy.medialert.data.dao.StockLogDao
import com.handy.medialert.data.entity.Medication
import com.handy.medialert.data.entity.PackageCode
import com.handy.medialert.data.entity.RestockStrategy
import com.handy.medialert.data.entity.StockLog
import com.handy.medialert.data.entity.StockLogType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import com.handy.medialert.scan.PrefillData
import java.time.LocalDate
import kotlin.math.min

class MedicationRepository(
    private val medicationDao: MedicationDao,
    private val stockLogDao: StockLogDao,
    /** 包装码映射 DAO；可选参数，单测不传时扫码记忆功能自动禁用 */
    private val packageCodeDao: PackageCodeDao? = null,
    /** 事务执行器；生产环境注入 Room.withTransaction，单测默认直接执行 */
    private val transactionRunner: suspend (suspend () -> Unit) -> Unit = { block -> block() }
) {
    fun getAllActiveMedications(): Flow<List<Medication>> = medicationDao.getAllActive().flowOn(Dispatchers.IO)
    fun getAllInactiveMedications(): Flow<List<Medication>> = medicationDao.getAllInactive().flowOn(Dispatchers.IO)
    fun getAllMedications(): Flow<List<Medication>> = medicationDao.getAll().flowOn(Dispatchers.IO)
    suspend fun getMedicationById(id: Long): Medication? = medicationDao.getById(id)

    /**
     * 统一数值校验：所有写入路径（表单/CSV/编辑）都必须经过这里，
     * 杜绝 0/负/NaN/Infinity/超大值毒数据入库。不合法抛 IllegalArgumentException。
     */
    private fun validate(medication: Medication) {
        require(medication.genericName.isNotBlank()) { "药品名称不能为空" }
        require(medication.packageUnit.isNotBlank()) { "包装单位不能为空" }
        require(medication.dosageForm.isNotBlank()) { "剂型不能为空" }
        require(medication.packageSize.isFinite() && medication.packageSize > 0.0 && medication.packageSize <= 1e6) {
            "每包数量必须为大于 0 且不超过 1000000 的有限数值"
        }
        require(medication.dailyDosage.isFinite() && medication.dailyDosage > 0.0 && medication.dailyDosage <= 1e6) {
            "每次剂量必须为大于 0 且不超过 1000000 的有限数值"
        }
        require(medication.currentStock.isFinite() && medication.currentStock >= 0.0 && medication.currentStock <= 1e9) {
            "库存必须为不小于 0 且不超过 1000000000 的有限数值"
        }
        require(medication.frequencyValue in 1..3650) { "用药频率天数必须在 1 到 3650 之间" }
    }

    suspend fun addMedication(medication: Medication): Long {
        validate(medication)
        return medicationDao.insert(medication)
    }

    /**
     * 更新药品。先读现有记录并保留 createdAt / calendarEventId / isActive，
     * 防止调用方拿着旧快照整行覆盖（库存回退、日历事件成孤儿、停用状态被改回）。
     * 停用/启用请走 setMedicationActive。记录不存在时抛 IllegalArgumentException，
     * 不静默插入，避免把“更新失败”伪装成新增一条。
     */
    suspend fun updateMedication(medication: Medication) {
        validate(medication)
        transactionRunner {
            val existing = medicationDao.getById(medication.id)
                ?: throw IllegalArgumentException("药品不存在，无法更新：id=${medication.id}")
            medicationDao.update(
                medication.copy(
                    createdAt = existing.createdAt,
                    calendarEventId = existing.calendarEventId,
                    isActive = existing.isActive
                )
            )
            // 模板字段被编辑时，同步更新扫码映射，避免下次扫码预填过期模板
            if (!existing.hasSameTemplateAs(medication)) {
                packageCodeDao?.updateTemplateByOldTemplate(
                    oldGenericName = existing.genericName,
                    oldBrandName = existing.brandName,
                    oldSpecification = existing.specification,
                    oldPackageUnit = existing.packageUnit,
                    oldDosageForm = existing.dosageForm,
                    oldPackageSize = existing.packageSize,
                    newGenericName = medication.genericName,
                    newBrandName = medication.brandName,
                    newSpecification = medication.specification,
                    newPackageUnit = medication.packageUnit,
                    newDosageForm = medication.dosageForm,
                    newPackageSize = medication.packageSize,
                    updatedAt = System.currentTimeMillis()
                )
            }
        }
    }

    /** 两个药品的扫码模板字段（通用名/商品名/规格/包装/剂型/每盒数量）是否一致 */
    private fun Medication.hasSameTemplateAs(other: Medication): Boolean =
        genericName == other.genericName &&
            brandName == other.brandName &&
            specification == other.specification &&
            packageUnit == other.packageUnit &&
            dosageForm == other.dosageForm &&
            packageSize == other.packageSize

    /** 定向更新日历事件 ID（提醒管理专用，不触碰其他字段） */
    suspend fun updateCalendarEventId(id: Long, eventId: Long?) {
        medicationDao.updateCalendarEventId(id, eventId)
    }

    suspend fun deleteMedication(medication: Medication) {
        transactionRunner {
            medicationDao.delete(medication)
            // 同步删除匹配该模板的扫码映射，避免删药后扫码又预填旧模板。
            // 注意：若另有一盒同模板药品仍在用，其映射也会被删，
            // 下次扫码走 OCR/手动重新绑定即可，不影响库存数据。
            packageCodeDao?.deleteByTemplate(
                genericName = medication.genericName,
                brandName = medication.brandName,
                specification = medication.specification,
                packageUnit = medication.packageUnit,
                dosageForm = medication.dosageForm,
                packageSize = medication.packageSize
            )
        }
    }

    /**
     * 补充库存。@return 药品存在并已补货为 true，药品不存在为 false。
     */
    suspend fun addStock(
        medicationId: Long,
        quantity: Double,
        reason: String? = null,
        strategy: RestockStrategy = RestockStrategy.RESET_FROM_RESTOCK_DATE,
        restockDate: LocalDate = LocalDate.now()
    ): Boolean {
        require(quantity.isFinite() && quantity > 0 && quantity <= 1e9) {
            "补充数量必须为大于 0 且不超过 1000000000 的有限数值"
        }
        var done = false
        transactionRunner tx@{
            val medication = medicationDao.getById(medicationId) ?: return@tx
            val updated = medication.restocked(quantity, strategy, restockDate)
            require(updated.currentStock.isFinite() && updated.currentStock <= 1e9) { "补充后库存超出允许范围" }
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
            done = true
        }
        return done
    }

    /**
     * 减少库存。实际扣减量 = min(请求量, 当前库存)，日志只记实际扣减量，账实一致。
     * @return 药品存在为 true（哪怕实际扣减为 0），药品不存在为 false。
     */
    suspend fun reduceStock(medicationId: Long, quantity: Double, reason: String? = null): Boolean {
        require(quantity.isFinite() && quantity > 0 && quantity <= 1e9) {
            "减少数量必须为大于 0 且不超过 1000000000 的有限数值"
        }
        var done = false
        transactionRunner tx@{
            val medication = medicationDao.getById(medicationId) ?: return@tx
            val stock = if (medication.currentStock.isFinite() && medication.currentStock > 0.0) {
                medication.currentStock
            } else {
                0.0
            }
            val actual = min(quantity, stock)
            val newStock = stock - actual
            // 消耗不改变原消耗起点，仅更新库存
            medicationDao.updateStockAndStartDate(medicationId, newStock, medication.startDate)
            if (actual > 0.0) {
                stockLogDao.insert(
                    StockLog(
                        medicationId = medicationId,
                        type = StockLogType.ADJUSTMENT,
                        quantity = -actual,
                        reason = reason
                    )
                )
            }
            done = true
        }
        return done
    }

    suspend fun setMedicationActive(medicationId: Long, active: Boolean) {
        medicationDao.setActive(medicationId, active)
    }

    // ===== 扫码本地记忆：包装码 → 药品模板映射 =====

    /** 按规范化包装码查已记录模板，未记录或功能禁用时返回 null */
    suspend fun findPackageCode(codeKey: String): PrefillData? {
        val dao = packageCodeDao ?: return null
        val saved = dao.getByKey(codeKey) ?: return null
        return PrefillData(
            genericName = saved.genericName,
            brandName = saved.brandName,
            specification = saved.specification,
            packageUnit = saved.packageUnit,
            dosageForm = saved.dosageForm,
            packageSize = saved.packageSize
        )
    }

    /**
     * 把用户确认保存的药品模板与包装码绑定，下次扫同类包装直接预填。
     * 只存模板字段；codeKey 已由 PackageCodeParser 规范化，
     * 追溯码只含前 7 位药品标识码，完整码不落库。
     */
    suspend fun rememberPackageCode(codeKey: String, medication: Medication) {
        val dao = packageCodeDao ?: return
        dao.upsert(
            PackageCode(
                codeKey = codeKey,
                genericName = medication.genericName,
                brandName = medication.brandName,
                specification = medication.specification,
                packageUnit = medication.packageUnit,
                dosageForm = medication.dosageForm,
                packageSize = medication.packageSize,
                updatedAt = System.currentTimeMillis()
            )
        )
    }
}
