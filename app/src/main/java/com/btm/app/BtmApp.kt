package com.btm.app

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.btm.app.data.AppDatabase
import com.btm.app.data.MedicalRepository
import com.btm.app.data.SettingsDataStore
import com.btm.app.data.SupabaseManager
import com.btm.app.util.NotificationHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class BtmApp : Application() {
    var database: AppDatabase? = null
        private set
    lateinit var medicalRepository: MedicalRepository
        private set
    var activeAccountEmail by mutableStateOf<String?>(null)
        private set
    lateinit var settings: SettingsDataStore
        private set

    override fun onCreate() {
        super.onCreate()
        NotificationHelper.createChannels(this)
        settings = SettingsDataStore(this)
        initDatabase()
    }

    /** Initializes or re-initializes the database and repository for the currently logged-in account. */
    fun initDatabase(accountIdentifier: String? = SupabaseManager.getLoggedInAccountIdentifier(this)) {
        val accountId = accountIdentifier ?: SupabaseManager.getLoggedInAccountIdentifier(this)
        val db = AppDatabase.getInstance(this, accountId)
        database = db
        medicalRepository = MedicalRepository(
            medicineDao = db.medicineDao(),
            salesDao = db.salesDao(),
            expenseDao = db.expenseDao(),
            database = db,
            settings = settings,
            context = this,
            customCatalogItemDao = db.customCatalogItemDao()
        )

        // Trigger Cloud Pull & Restore immediately on app start / account switch
        if (!accountId.isNullOrBlank()) {
            CoroutineScope(Dispatchers.IO).launch {
                SupabaseManager.pullAndRestoreCloudData(
                    context = this@BtmApp,
                    medicineDao = db.medicineDao(),
                    salesDao = db.salesDao(),
                    expenseDao = db.expenseDao(),
                    customCatalogItemDao = db.customCatalogItemDao(),
                    targetStoreId = accountId
                )
            }
        }
    }

    /** Switches all inventory, billing and expense reads to this account's private database. */
    fun switchAccount(accountIdentifier: String?) {
        activeAccountEmail = accountIdentifier?.trim()?.lowercase()
        initDatabase(accountIdentifier)
    }
}
