package com.handy.medialert.data.dao

import androidx.room.*
import com.handy.medialert.data.entity.Medication
import kotlinx.coroutines.flow.Flow
import java.time.LocalDate

@Dao
interface MedicationDao {
    @Query("SELECT * FROM medications WHERE isActive = 1 ORDER BY createdAt DESC")
    fun getAllActive(): Flow<List<Medication>>

    @Query("SELECT * FROM medications WHERE isActive = 0 ORDER BY createdAt DESC")
    fun getAllInactive(): Flow<List<Medication>>

    @Query("SELECT * FROM medications ORDER BY createdAt DESC")
    fun getAll(): Flow<List<Medication>>

    @Query("SELECT * FROM medications WHERE isActive = 1")
    suspend fun getAllActiveSync(): List<Medication>

    @Query("SELECT * FROM medications WHERE id = :id")
    suspend fun getById(id: Long): Medication?

    @Insert
    suspend fun insert(medication: Medication): Long

    @Update
    suspend fun update(medication: Medication)

    @Delete
    suspend fun delete(medication: Medication)

    /** 更新库存与耗尽日期计算起点（startDate）；补货/消耗统一通过该方法原子更新两字段 */
    @Query("UPDATE medications SET currentStock = :stock, startDate = :startDate WHERE id = :id")
    suspend fun updateStockAndStartDate(id: Long, stock: Double, startDate: LocalDate?)

    @Query("UPDATE medications SET isActive = :active WHERE id = :id")
    suspend fun setActive(id: Long, active: Boolean)

    /** 定向更新日历事件 ID，避免整行更新用旧快照覆盖库存等字段 */
    @Query("UPDATE medications SET calendarEventId = :eventId WHERE id = :id")
    suspend fun updateCalendarEventId(id: Long, eventId: Long?)
}
