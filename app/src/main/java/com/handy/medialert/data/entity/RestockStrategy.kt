package com.handy.medialert.data.entity

/**
 * 补充库存时的耗尽日期计算策略（二选一）
 */
enum class RestockStrategy {
    /**
     * 从补充日重新计算：
     * 以补充当天（restockDate）作为新的消耗起点，
     * 按「剩余库存 + 补充库存」重新推算耗尽日期。
     */
    RESET_FROM_RESTOCK_DATE,

    /**
     * 沿用原消耗起点继续计算（原耗尽日期的计算基准）：
     * 保留原有 startDate（为空时仍以 createdAt 为起点），
     * 仅将当前库存更新为「剩余库存 + 补充库存」后继续推算。
     * 注意：不是把旧耗尽日期本身当作新起点（那样会重复计算剩余库存）。
     */
    KEEP_ORIGINAL_START
}
