package com.btm.app.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.btm.app.data.SettingsDataStore
import com.btm.app.util.ReminderScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED &&
            action != "android.intent.action.QUICKBOOT_POWERON" &&
            action != Intent.ACTION_MY_PACKAGE_REPLACED
        ) return

        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val settings = SettingsDataStore(context)
                ReminderScheduler.scheduleDailySummary(context, settings)
            } finally {
                pendingResult.finish()
            }
        }
    }
}
