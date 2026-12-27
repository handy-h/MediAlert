package com.handy.medialert.reminder

import android.content.Context
import com.handy.medialert.TestMedications
import com.handy.medialert.alarm.AlarmScheduler
import com.handy.medialert.calendar.CalendarManager
import com.handy.medialert.repository.MedicationRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ReminderManagerTest {

    private data class Harness(
        val manager: ReminderManager,
        val context: Context,
        val repo: MedicationRepository,
        val alarmScheduler: AlarmScheduler,
        val calendarManager: CalendarManager
    )

    private fun buildManager(): Harness {
        val context = mockk<Context>(relaxed = true)
        val repo = mockk<MedicationRepository>(relaxed = true)
        val alarmScheduler = mockk<AlarmScheduler>(relaxed = true)
        val calendarManager = mockk<CalendarManager>(relaxed = true)
        val manager = ReminderManager(context, repo, alarmScheduler, calendarManager)
        return Harness(manager, context, repo, alarmScheduler, calendarManager)
    }

    @Test
    fun `registerReminders 停用药品取消旧提醒且不注册新提醒`() = runTest {
        val (manager, _, _, alarmScheduler, calendarManager) = buildManager()
        val med = TestMedications.sample(id = 11L, isActive = false)

        manager.registerReminders(med)

        // 停用后旧闹钟必须取消，避免过期提醒残留
        coVerify { alarmScheduler.cancelAlarm(11L) }
        coVerify(exactly = 0) { alarmScheduler.scheduleAlarm(any()) }
        coVerify(exactly = 0) { calendarManager.addMedicationAlert(any(), any(), any()) }
    }

    @Test
    fun `registerReminders 已耗尽活跃药品仍调度0day闹钟且不建日历事件`() = runTest {
        val (manager, _, _, alarmScheduler, calendarManager) = buildManager()
        // 库存 5、起点 5 天前 -> 今天耗尽 -> daysUntilDepletion <= 0
        // 分级提醒下已耗尽仍要发耗尽当天紧急通知，日历事件则不再新建
        val med = TestMedications.sample(
            id = 12L, currentStock = 5.0,
            startDate = java.time.LocalDate.now().minusDays(5)
        )

        manager.registerReminders(med)

        coVerify { alarmScheduler.scheduleAlarm(med) }
        coVerify(exactly = 0) { calendarManager.addMedicationAlert(any(), any(), any()) }
    }

    @Test
    fun `registerReminders 已耗尽药品删除旧日历事件并清除事件Id`() = runTest {
        val (manager, _, repo, alarmScheduler, calendarManager) = buildManager()
        val med = TestMedications.sample(
            id = 14L, currentStock = 5.0,
            startDate = java.time.LocalDate.now().minusDays(5),
            calendarEventId = 456L
        )
        coEvery { calendarManager.deleteEvent(456L) } returns true

        val result = manager.registerReminders(med, 10L)

        coVerify { calendarManager.deleteEvent(456L) }
        coVerify { repo.updateCalendarEventId(14L, null) }
        coVerify { alarmScheduler.scheduleAlarm(med) }
        assertEquals(null, result.calendarEventId)
    }

    @Test
    fun `registerReminders 活跃药品注册新闹钟与日历事件`() = runTest {
        val (manager, _, _, alarmScheduler, calendarManager) = buildManager()
        val med = TestMedications.sample(id = 7L, calendarEventId = null)
        coEvery { calendarManager.addMedicationAlert(10L, med, null) } returns 999L

        manager.registerReminders(med, 10L)

        coVerify { alarmScheduler.scheduleAlarm(med) }
        coVerify { calendarManager.addMedicationAlert(10L, med, null) }
    }

    @Test
    fun `registerReminders 生成新日历事件ID时定向写回数据库`() = runTest {
        val (manager, _, repo, _, calendarManager) = buildManager()
        val med = TestMedications.sample(id = 13L, calendarEventId = null)
        coEvery { calendarManager.addMedicationAlert(10L, med, null) } returns 999L

        val result = manager.registerReminders(med, 10L)

        // 只定向更新 calendarEventId，禁止整行 update 用旧快照覆盖库存等字段
        coVerify { repo.updateCalendarEventId(13L, 999L) }
        coVerify(exactly = 0) { repo.updateMedication(any()) }
        assertEquals(999L, result.calendarEventId)
    }

    @Test
    fun `refreshAllReminders 按id重新查库用最新状态注册而非旧快照`() = runTest {
        val (manager, _, repo, alarmScheduler, _) = buildManager()
        val stale = TestMedications.sample(id = 21L, currentStock = 3.0)
        val latest = TestMedications.sample(id = 21L, currentStock = 60.0)
        coEvery { repo.getMedicationById(21L) } returns latest

        manager.refreshAllReminders(listOf(stale), null)

        coVerify { alarmScheduler.scheduleAlarm(latest) }
        coVerify(exactly = 0) { alarmScheduler.scheduleAlarm(stale) }
    }

    @Test
    fun `refreshAllReminders 药品已删除时取消残留提醒`() = runTest {
        val (manager, _, repo, alarmScheduler, calendarManager) = buildManager()
        val stale = TestMedications.sample(id = 22L, calendarEventId = 789L)
        coEvery { repo.getMedicationById(22L) } returns null
        coEvery { calendarManager.deleteEvent(789L) } returns true

        manager.refreshAllReminders(listOf(stale), null)

        coVerify { alarmScheduler.cancelAlarm(22L) }
        coVerify { calendarManager.deleteEvent(789L) }
        coVerify(exactly = 0) { alarmScheduler.scheduleAlarm(any()) }
    }

    @Test
    fun `reconcileAlarms 按id重新查库用最新状态调度`() = runTest {
        val (manager, _, repo, alarmScheduler, _) = buildManager()
        val stale = TestMedications.sample(id = 23L, currentStock = 3.0)
        val latest = TestMedications.sample(id = 23L, currentStock = 60.0, isActive = false)
        coEvery { repo.getMedicationById(23L) } returns latest

        manager.reconcileAlarms(listOf(stale))

        // 最新状态为停用：scheduleAlarm 内部取消全部阶段，不应按旧快照调度
        coVerify { alarmScheduler.scheduleAlarm(latest) }
        coVerify(exactly = 0) { alarmScheduler.scheduleAlarm(stale) }
    }

    @Test
    fun `cancelReminders 取消闹钟并删除日历事件、清除事件Id`() = runTest {
        val (manager, _, repo, alarmScheduler, calendarManager) = buildManager()
        val med = TestMedications.sample(id = 8L, calendarEventId = 123L)
        coEvery { calendarManager.deleteEvent(123L) } returns true

        manager.cancelReminders(med)

        coVerify { alarmScheduler.cancelAlarm(8L) }
        coVerify { calendarManager.deleteEvent(123L) }
        coVerify { repo.updateCalendarEventId(8L, null) }
        coVerify(exactly = 0) { repo.updateMedication(any()) }
    }
}
