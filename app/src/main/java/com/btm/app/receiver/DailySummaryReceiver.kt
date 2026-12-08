package com.btm.app.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.btm.app.data.AppDatabase
import com.btm.app.data.SettingsDataStore
import com.btm.app.util.NotificationHelper
import com.btm.app.util.ReminderScheduler
import com.btm.app.util.StockUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.LocalDate

class DailySummaryReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != "com.btm.app.DAILY_SUMMARY") return

        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val settings = SettingsDataStore(context)
                if (!settings.notificationsEnabled.first()) return@launch
                if (!settings.dailySummaryEnabled.first()) return@launch

                val db = AppDatabase.getInstance(context)
                val medicines = db.medicineDao().getAllMedicinesWithBatches()
                val today = LocalDate.now()

                val lowStockCount = medicines.count { med ->
                    StockUtils.isLowStock(med.medicine, med.batches)
                }
                val expiringCount = medicines.flatMap { it.batches }.count { it.isExpiringSoon(60, today) }

                if (lowStockCount > 0 || expiringCount > 0) {
                    NotificationHelper.showMedicalExpiryAlert(context, expiringCount, lowStockCount)
                }

                // Reschedule next day
                ReminderScheduler.scheduleDailySummary(context, settings)
            } finally {
                pendingResult.finish()
            }
        }
    }
}
