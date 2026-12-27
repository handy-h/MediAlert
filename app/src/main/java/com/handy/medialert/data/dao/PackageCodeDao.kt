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
}
