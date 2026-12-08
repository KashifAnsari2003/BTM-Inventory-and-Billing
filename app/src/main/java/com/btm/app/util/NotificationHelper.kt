package com.btm.app.util

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.btm.app.MainActivity
import com.btm.app.R

object NotificationHelper {
    const val CHANNEL_MEDICAL_ALERTS = "medical_alerts"
    const val CHANNEL_SUMMARY = "btm_summary"

    fun createChannels(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = context.getSystemService(NotificationManager::class.java)
            val summaryChannel = NotificationChannel(
                CHANNEL_SUMMARY,
                "Daily Summary",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Daily overview of store inventory & sales"
            }
            val medicalChannel = NotificationChannel(
                CHANNEL_MEDICAL_ALERTS,
                "BTM Alerts",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Expiry & Low Stock inventory notifications"
                enableVibration(true)
            }

            manager.createNotificationChannel(summaryChannel)
            manager.createNotificationChannel(medicalChannel)
        }
    }

    fun showMedicalExpiryAlert(context: Context, expiringCount: Int, lowStockCount: Int) {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pending = PendingIntent.getActivity(
            context,
            200,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = "BTM Inventory Alert ⚠️"
        val text = buildString {
            if (expiringCount > 0) append("• $expiringCount batch(es) expiring soon!\n")
            if (lowStockCount > 0) append("• $lowStockCount medicine(s) low in stock!")
        }

        val notification = NotificationCompat.Builder(context, CHANNEL_MEDICAL_ALERTS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText("Tap to check $expiringCount expiring batches & $lowStockCount low stock items.")
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(pending)
            .setAutoCancel(true)
            .build()

        try {
            NotificationManagerCompat.from(context).notify(2001, notification)
        } catch (e: SecurityException) {
            // Permission not granted
        }
    }
}
