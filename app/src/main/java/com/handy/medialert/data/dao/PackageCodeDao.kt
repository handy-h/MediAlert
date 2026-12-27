package com.handy.medialert.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.handy.medialert.data.entity.PackageCode

@Dao
interface PackageCodeDao {

    /** 按规范化包装码查已记录的药品模板，未记录返回 null */
    @Query("SELECT * FROM package_codes WHERE codeKey = :codeKey")
    suspend fun getByKey(codeKey: String): PackageCode?

    /** 写入或覆盖映射：同一包装重复保存时以用户最近一次确认的模板为准 */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(packageCode: PackageCode)

    /**
     * 删除与给定模板完全一致的映射（药品被删除时调用，避免扫到已删药品
     * 的包装又把旧模板预填回来）。可空字段用 IS 比较：SQLite 中
     * `列 IS :参数` 对 NULL 与非 NULL 都成立（非 NULL 时等价于 =），
     * 避免 `= NULL` 永远不匹配的坑。
     */
    @Query(
        """
        DELETE FROM package_codes
        WHERE genericName = :genericName
          AND brandName IS :brandName
          AND specification IS :specification
          AND packageUnit = :packageUnit
          AND dosageForm = :dosageForm
          AND packageSize = :packageSize
        """
    )
    suspend fun deleteByTemplate(
        genericName: String,
        brandName: String?,
        specification: String?,
        packageUnit: String,
        dosageForm: String,
        packageSize: Double
    )

    /**
     * 把与旧模板完全一致的映射更新为新模板（药品模板字段被编辑时调用，
     * 避免下次扫码预填过期信息）。可空字段匹配同 [deleteByTemplate]。
     */
    @Query(
        """
        UPDATE package_codes
        SET genericName = :newGenericName,
            brandName = :newBrandName,
            specification = :newSpecification,
            packageUnit = :newPackageUnit,
            dosageForm = :newDosageForm,
            packageSize = :newPackageSize,
            updatedAt = :updatedAt
        WHERE genericName = :oldGenericName
          AND brandName IS :oldBrandName
          AND specification IS :oldSpecification
          AND packageUnit = :oldPackageUnit
          AND dosageForm = :oldDosageForm
          AND packageSize = :oldPackageSize
        """
    )
    suspend fun updateTemplateByOldTemplate(
        oldGenericName: String,
        oldBrandName: String?,
        oldSpecification: String?,
        oldPackageUnit: String,
        oldDosageForm: String,
        oldPackageSize: Double,
        newGenericName: String,
        newBrandName: String?,
        newSpecification: String?,
        newPackageUnit: String,
        newDosageForm: String,
        newPackageSize: Double,
        updatedAt: Long
    )
}
