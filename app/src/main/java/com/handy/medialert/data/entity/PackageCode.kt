package com.handy.medialert.data.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * 包装码 → 药品模板的本地映射（扫码记忆）。
 *
 * [codeKey] 为规范化包装码：追溯码只存前 7 位药品标识码
 * （如 `TRACE:8134916`），完整 20 位追溯码不落库；
 * 商品条码存完整 GTIN（如 `GTIN:6955206300031`）。
 * 只存药品模板字段，不关联具体库存、批号或有效期。
 */
@Entity(tableName = "package_codes")
data class PackageCode(
    @PrimaryKey
    val codeKey: String,
    val genericName: String,
    val brandName: String? = null,
    val specification: String? = null,
    val packageUnit: String,
    val dosageForm: String,
    val packageSize: Double,
    val updatedAt: Long = System.currentTimeMillis()
)
