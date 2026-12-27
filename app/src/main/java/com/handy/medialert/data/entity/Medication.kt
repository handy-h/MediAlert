package com.handy.medialert.data.entity

import androidx.room.Entity
import androidx.room.PrimaryKey
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max

@Entity(tableName = "medications")
data class Medication(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val genericName: String,
    val brandName: String? = null,
    val specification: String? = null,
    val packageUnit: String,
    val dosageForm: String,
    val packageSize: Double,
    val currentStock: Double,
    val frequencyType: FrequencyType,
    val frequencyValue: Int,
    val dailyDosage: Double,
    val startDate: LocalDate? = null,
    val isActive: Boolean = true,
    val calendarEventId: Long? = null,
    val createdAt: Long = System.currentTimeMillis()
) {
    /**
     * 消耗起点：手动设置的 startDate，或创建日期（固定锚点，避免倒计时不动）。
     * createdAt 为毒数据（超出 Instant 范围）时回退到今天，绝不抛异常。
     */
    private fun effectiveStartDate(): LocalDate {
        startDate?.let { return it }
        return try {
            Instant.ofEpochMilli(createdAt).atZone(ZoneId.systemDefault()).toLocalDate()
        } catch (e: Exception) {
            LocalDate.now()
        }
    }

    /** 数值字段是否可用于耗尽计算；毒数据（0/负/NaN/Infinity）一律视为无效。 */
    private fun hasValidConsumptionInputs(): Boolean =
        currentStock.isFinite() && currentStock >= 0.0 &&
            dailyDosage.isFinite() && dailyDosage > 0.0 &&
            frequencyValue > 0

    /**
     * 耗尽日是否由真实库存推算（而非无效数据/零库存的回退值）。
     * 提醒计划据此决定是否发提醒：零库存或数值无效时耗尽日回退为起点，
     * 不应据此发耗尽当天紧急提醒。
     */
    fun hasReliableDepletionDate(): Boolean {
        if (!hasValidConsumptionInputs() || currentStock <= 0.0) return false
        val consumption = dailyConsumption()
        if (consumption <= 0.0) return false
        val ratio = currentStock / consumption
        return ratio.isFinite() && ratio <= MAX_DEPLETION_DAYS
    }

    fun dailyConsumption(): Double {
        if (!dailyDosage.isFinite() || dailyDosage <= 0.0 || frequencyValue <= 0) return 0.0
        // 用 Long 做除数，避免 EVERY_XTH_DAY 时 frequencyValue + 1 整数溢出
        val divisor = when (frequencyType) {
            FrequencyType.EVERY_X_DAYS -> frequencyValue.toLong()
            FrequencyType.EVERY_XTH_DAY -> frequencyValue.toLong() + 1L
        }
        val result = dailyDosage / divisor.toDouble()
        return if (result.isFinite() && result > 0.0) result else 0.0
    }

    fun depletionDate(): LocalDate {
        val effectiveStart = effectiveStartDate()
        // 无效数值视为已耗尽：耗尽日 = 起点，绝不因毒数据崩溃
        if (!hasValidConsumptionInputs()) return effectiveStart
        val consumption = dailyConsumption()
        if (consumption <= 0.0) return effectiveStart
        val ratio = currentStock / consumption
        if (!ratio.isFinite() || ratio > MAX_DEPLETION_DAYS) return effectiveStart
        // epsilon 修正浮点误差：2.1 / 0.7 = 3.0000000000000004 应算 3 天而非 4 天
        val epsilon = 1e-9 * max(1.0, ratio)
        val days = ceil(ratio - epsilon).coerceAtLeast(0.0).toLong()
        return try {
            effectiveStart.plusDays(days)
        } catch (e: Exception) {
            effectiveStart
        }
    }

    /**
     * 按锚点模型计算某日的真实剩余库存：
     * currentStock 是消耗起点时的库存，减去已流逝天数 × 日均消耗，钳制到 0。
     * 数值无效时返回 0。
     */
    fun remainingStock(onDate: LocalDate = LocalDate.now()): Double {
        if (!hasValidConsumptionInputs()) return 0.0
        val consumption = dailyConsumption()
        if (consumption <= 0.0) return 0.0
        val elapsedDays = ChronoUnit.DAYS.between(effectiveStartDate(), onDate).coerceAtLeast(0L)
        val remaining = currentStock - elapsedDays.toDouble() * consumption
        if (!remaining.isFinite()) return 0.0
        // 浮点零头吸附：剩余量在 epsilon 内视为 0
        val epsilon = 1e-9 * max(1.0, currentStock)
        return if (remaining <= epsilon) 0.0 else remaining.coerceAtMost(currentStock)
    }

    /**
     * 补货弹窗的默认策略：
     * - 已耗尽：默认从补充日重新计算（解决补货后仍显示已耗尽的问题）；
     * - 未耗尽：默认沿用原消耗起点（与原有行为一致，避免把已消耗的天数重复计入）。
     */
    fun defaultRestockStrategy(): RestockStrategy =
        if (daysUntilDepletion() <= 0) {
            RestockStrategy.RESET_FROM_RESTOCK_DATE
        } else {
            RestockStrategy.KEEP_ORIGINAL_START
        }

    /**
     * 补充库存后的新药品状态。
     * - [RestockStrategy.RESET_FROM_RESTOCK_DATE]：新库存 = 补充日真实剩余 + 补充量，
     *   起点重置为补充日（不能把起点以来已消耗的部分重复计入）；
     * - [RestockStrategy.KEEP_ORIGINAL_START]：保留原 startDate，
     *   锚点库存直接加上补充量，耗尽日相应顺延。
     */
    fun restocked(
        quantity: Double,
        strategy: RestockStrategy,
        restockDate: LocalDate = LocalDate.now()
    ): Medication {
        if (!quantity.isFinite() || quantity <= 0.0) return this
        return when (strategy) {
            RestockStrategy.RESET_FROM_RESTOCK_DATE -> copy(
                currentStock = remainingStock(restockDate) + quantity,
                startDate = restockDate
            )
            RestockStrategy.KEEP_ORIGINAL_START -> copy(
                currentStock = (if (currentStock.isFinite() && currentStock > 0.0) currentStock else 0.0) + quantity,
                startDate = startDate
            )
        }
    }

    fun daysUntilDepletion(): Int {
        val days = ChronoUnit.DAYS.between(LocalDate.now(), depletionDate())
        return when {
            days <= 0L -> 0
            days > Int.MAX_VALUE.toLong() -> Int.MAX_VALUE
            else -> days.toInt()
        }
    }

    fun alert4DayDateTime(): java.time.LocalDateTime {
        return depletionDate().minusDays(4).atTime(22, 0)
    }

    fun alert1DayDateTime(): java.time.LocalDateTime {
        return depletionDate().minusDays(1).atTime(14, 0)
    }

    fun getStockDisplay(): String {
        if (!currentStock.isFinite() || currentStock <= 0.0 ||
            !packageSize.isFinite() || packageSize <= 0.0
        ) {
            return "0$dosageForm"
        }
        val quotient = currentStock / packageSize
        if (!quotient.isFinite() || quotient > MAX_DISPLAY_PACKAGES) {
            return "${formatNumber(currentStock)}$dosageForm"
        }
        // epsilon 吸附：4.2 / 1.4 的余数 4.44e-16 应视为 0，显示“3盒”而非科学计数零头
        val epsilon = 1e-9 * max(1.0, currentStock)
        var packages = floor(quotient + 1e-9).toLong()
        var remainder = currentStock - packages.toDouble() * packageSize
        if (abs(remainder) <= epsilon) {
            remainder = 0.0
        } else if (packageSize - remainder <= epsilon) {
            packages += 1
            remainder = 0.0
        }
        return when {
            packages > 0 && remainder > 0.0 -> "${packages}${packageUnit}${formatNumber(remainder)}${dosageForm}"
            packages > 0 -> "${packages}${packageUnit}"
            remainder > 0.0 -> "${formatNumber(remainder)}${dosageForm}"
            else -> "0$dosageForm"
        }
    }

    companion object {
        /** 耗尽天数上限（约 100 年），超出视为毒数据按已耗尽处理 */
        private const val MAX_DEPLETION_DAYS = 36_500.0

        /** 展示时完整包装数上限，超出直接按总剂量展示 */
        private const val MAX_DISPLAY_PACKAGES = 1e12

        /**
         * 数值展示格式化：去尾零、不用科学计数法。
         * 如 1.40 -> "1.4"，2.0 -> "2"，0.25 -> "0.25"；无效值 -> "0"。
         */
        fun formatNumber(value: Double): String {
            if (!value.isFinite() || value == 0.0) return "0"
            return try {
                BigDecimal.valueOf(value)
                    .setScale(6, RoundingMode.HALF_UP)
                    .stripTrailingZeros()
                    .toPlainString()
            } catch (e: Exception) {
                "0"
            }
        }
    }
}

enum class FrequencyType {
    EVERY_X_DAYS,
    EVERY_XTH_DAY
}
