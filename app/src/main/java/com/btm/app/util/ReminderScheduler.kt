package com.btm.app.util

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.btm.app.data.SettingsDataStore
import com.btm.app.receiver.DailySummaryReceiver
import kotlinx.coroutines.flow.first
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

object ReminderScheduler {

    private const val REQUEST_CODE_SUMMARY = 90000

    suspend fun scheduleDailySummary(context: Context, settings: SettingsDataStore) {
        val notificationsOn = settings.notificationsEnabled.first()
        val summaryOn = settings.dailySummaryEnabled.first()
        if (!summaryOn || !notificationsOn) {
            cancelDailySummary(context)
            return
        }

        val hour = settings.reminderHour.first()
        val minute = settings.reminderMinute.first()

        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        cancelDailySummary(context)

        var next = LocalDateTime.of(LocalDate.now(), LocalTime.of(hour, minute))
        if (next.isBefore(LocalDateTime.now()) || next.isEqual(LocalDateTime.now())) {
            next = next.plusDays(1)
        }
        val triggerTime = next.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

        val intent = Intent(context, DailySummaryReceiver::class.java).apply {
            action = "com.btm.app.DAILY_SUMMARY"
        }
        val pending = PendingIntent.getBroadcast(
            context,
            REQUEST_CODE_SUMMARY,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && alarmManager.canScheduleExactAlarms()) {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerTime, pending)
            } else {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerTime, pending)
            }
        } catch (e: SecurityException) {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerTime, pending)
        }
    }

    fun cancelDailySummary(context: Context) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(context, DailySummaryReceiver::class.java)
        val pending = PendingIntent.getBroadcast(
            context,
            REQUEST_CODE_SUMMARY,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        alarmManager.cancel(pending)
        pending.cancel()
    }
}
