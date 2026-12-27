package com.handy.medialert

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import androidx.room.withTransaction
import com.handy.medialert.data.database.AppDatabase
import com.handy.medialert.reminder.ReminderManager
import com.handy.medialert.repository.MedicationRepository

class MediAlertApplication : Application() {
    val database by lazy { AppDatabase.getDatabase(this) }
    val repository by lazy {
        MedicationRepository(
            database.medicationDao(),
            database.stockLogDao(),
            database.packageCodeDao()
        ) { block ->
            database.withTransaction { block() }
        }
    }

    /** 全局单例，避免多个 ReminderManager 实例的锁互不互斥 */
    val reminderManager by lazy { ReminderManager(this, repository) }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = getString(R.string.notification_channel_desc)
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    companion object {
        const val CHANNEL_ID = "medialert_alarms"
    }
}
