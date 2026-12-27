package com.handy.medialert.calendar

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.CalendarContract
import android.util.Log
import androidx.core.content.ContextCompat
import com.handy.medialert.R
import com.handy.medialert.data.entity.Medication
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.TimeZone

class CalendarManager(private val context: Context) {

    /**
     * 只返回可写日历（访问级别 >= CONTRIBUTOR 500），
     * 排除节假日订阅等只读日历；无权限或查询异常返回空列表。
     */
    fun getCalendars(): List<CalendarInfo> {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR)
            != PackageManager.PERMISSION_GRANTED) {
            return emptyList()
        }

        val calendars = mutableListOf<CalendarInfo>()
        val projection = arrayOf(
            CalendarContract.Calendars._ID,
            CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
            CalendarContract.Calendars.ACCOUNT_NAME,
            CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL
        )

        try {
            context.contentResolver.query(
                CalendarContract.Calendars.CONTENT_URI,
                projection,
                "${CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL} >= ?",
                arrayOf(CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR.toString()),
                null
            )?.use { cursor ->
                while (cursor.moveToNext()) {
                    // 双重过滤：个别日历提供方可能忽略 selection
                    val accessLevel = if (cursor.isNull(3)) 0 else cursor.getInt(3)
                    if (accessLevel < CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR) continue
                    val id = cursor.getLong(0)
                    val displayName = cursor.getString(1) ?: context.getString(R.string.unnamed_calendar)
                    val accountName = cursor.getString(2) ?: ""
                    calendars.add(CalendarInfo(id, displayName, accountName))
                }
            }
        } catch (e: Exception) {
            Log.w("CalendarManager", "查询日历列表失败", e)
            return emptyList()
        }
        return calendars
    }

    /**
     * 添加/更新药品提醒日历事件。
     * - 已有 existingEventId 时优先原地 update（成功返回原 ID），update 0 行（事件已被删）再 insert；
     * - 提醒时刻已过但药品未耗尽时，事件时间钳制到 5 分钟后补建，不直接放弃；
     * - 所有 ContentResolver 异常都捕获并返回 null，绝不向上抛阻断闹钟注册。
     * @return 事件 ID，失败/无权限/已耗尽为 null
     */
    fun addMedicationAlert(calendarId: Long, medication: Medication, existingEventId: Long? = null): Long? {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CALENDAR)
            != PackageManager.PERMISSION_GRANTED) {
            return null
        }
        if (!medication.isActive || medication.daysUntilDepletion() <= 0) return null

        val now = LocalDateTime.now()
        var alertTime = medication.alert4DayDateTime()
        if (!alertTime.isAfter(now)) {
            alertTime = now.plusMinutes(5)
        }

        val startMillis = alertTime.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val endMillis = startMillis + 60 * 60 * 1000 // 1小时事件

        val values = ContentValues().apply {
            put(CalendarContract.Events.DTSTART, startMillis)
            put(CalendarContract.Events.DTEND, endMillis)
            put(CalendarContract.Events.TITLE, context.getString(R.string.calendar_event_title, medication.genericName))
            put(CalendarContract.Events.DESCRIPTION, buildDescription(medication))
            put(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().id)
            put(CalendarContract.Events.HAS_ALARM, 1)
            put(CalendarContract.Events.RRULE, null as String?) // 一次性事件
        }

        // 已有事件：原地更新，避免先删后建产生孤儿/重复事件
        if (existingEventId != null) {
            try {
                val updateUri = Uri.withAppendedPath(
                    CalendarContract.Events.CONTENT_URI, existingEventId.toString()
                )
                val rows = context.contentResolver.update(updateUri, values, null, null)
                if (rows > 0) {
                    addReminder(existingEventId)
                    return existingEventId
                }
                // rows == 0：事件已不存在，继续走 insert
            } catch (e: Exception) {
                Log.w("CalendarManager", "更新日历事件失败：eventId=$existingEventId", e)
                return null
            }
        }

        val insertValues = ContentValues(values).apply {
            put(CalendarContract.Events.CALENDAR_ID, calendarId)
        }
        val eventId = try {
            val uri: Uri? = context.contentResolver.insert(CalendarContract.Events.CONTENT_URI, insertValues)
            uri?.lastPathSegment?.toLongOrNull()
        } catch (e: Exception) {
            Log.w("CalendarManager", "创建日历事件失败", e)
            null
        }

        // 添加提醒（提前0分钟，即事件开始时）；失败不影响事件 ID 返回
        eventId?.let { addReminder(it) }

        return eventId
    }

    private fun addReminder(eventId: Long) {
        try {
            val values = ContentValues().apply {
                put(CalendarContract.Reminders.EVENT_ID, eventId)
                put(CalendarContract.Reminders.MINUTES, 0)
                put(CalendarContract.Reminders.METHOD, CalendarContract.Reminders.METHOD_ALERT)
            }
            context.contentResolver.insert(CalendarContract.Reminders.CONTENT_URI, values)
        } catch (e: Exception) {
            Log.w("CalendarManager", "添加日历提醒失败：eventId=$eventId", e)
        }
    }

    /**
     * 删除日历事件。
     * @return true = 已删除或事件本就不存在（可安全清除数据库中的 ID）；
     *         false = 无权限或删除异常（调用方应保留 ID，待权限恢复后清理）
     */
    fun deleteEvent(eventId: Long): Boolean {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CALENDAR)
            != PackageManager.PERMISSION_GRANTED) {
            return false
        }
        return try {
            val deleteUri = Uri.withAppendedPath(CalendarContract.Events.CONTENT_URI, eventId.toString())
            context.contentResolver.delete(deleteUri, null, null)
            // 删除 0 行说明事件已不存在，同样视为清理完成
            true
        } catch (e: Exception) {
            Log.w("CalendarManager", "删除日历事件失败：eventId=$eventId", e)
            false
        }
    }

    private fun buildDescription(medication: Medication): String {
        val notFilled = context.getString(R.string.not_filled)
        return buildString {
            medication.brandName?.let { appendLine(context.getString(R.string.calendar_desc_brand, it)) }
            appendLine(context.getString(R.string.calendar_desc_spec, medication.specification ?: notFilled))
            appendLine(context.getString(R.string.calendar_desc_stock, medication.getStockDisplay()))
            appendLine(context.getString(R.string.calendar_desc_depletion, medication.depletionDate().toString()))
            appendLine(context.getString(R.string.calendar_desc_reminder))
        }
    }

    data class CalendarInfo(
        val id: Long,
        val displayName: String,
        val accountName: String
    )
}
