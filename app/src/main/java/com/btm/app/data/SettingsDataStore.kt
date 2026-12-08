package com.btm.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

class SettingsDataStore(private val context: Context) {

    companion object {
        private val REMINDER_HOUR = intPreferencesKey("reminder_hour")
        private val REMINDER_MINUTE = intPreferencesKey("reminder_minute")
        private val REMINDER_DAYS = stringSetPreferencesKey("reminder_days")
        private val DAILY_SUMMARY_ENABLED = booleanPreferencesKey("daily_summary_enabled")
        private val NOTIFICATIONS_ENABLED = booleanPreferencesKey("notifications_enabled")
        private val DL_NUMBERS = stringPreferencesKey("dl_numbers")
        private val STORE_ADDRESS = stringPreferencesKey("store_address")
        private val STORE_PHONE = stringPreferencesKey("store_phone")
        private val COMPANY_CATALOG_ENABLED = booleanPreferencesKey("company_catalog_enabled")
        private val COMPANY_CATALOG_JSON = stringPreferencesKey("company_catalog_json")
        private val COMPANY_CATALOG_LEARNED_JSON = stringPreferencesKey("company_catalog_learned_json")
        private val COMPANY_CATALOG_UPDATED_AT = longPreferencesKey("company_catalog_updated_at")

        private fun companyPromptKey(accountId: String) = booleanPreferencesKey(
            "company_catalog_prompt_done_" +
                accountId.trim().lowercase().replace(Regex("[^a-z0-9]"), "_")
        )
    }

    val reminderHour: Flow<Int> = context.dataStore.data.map { it[REMINDER_HOUR] ?: 9 }
    val reminderMinute: Flow<Int> = context.dataStore.data.map { it[REMINDER_MINUTE] ?: 0 }
    val reminderDays: Flow<Set<Int>> = context.dataStore.data.map { prefs ->
        prefs[REMINDER_DAYS]?.mapNotNull { it.toIntOrNull() }?.toSet()
            ?: setOf(1, 3, 5, 6)
    }
    val dailySummaryEnabled: Flow<Boolean> = context.dataStore.data.map {
        it[DAILY_SUMMARY_ENABLED] ?: true
    }
    val notificationsEnabled: Flow<Boolean> = context.dataStore.data.map {
        it[NOTIFICATIONS_ENABLED] ?: true
    }
    val dlNumbers: Flow<String> = context.dataStore.data.map {
        it[DL_NUMBERS] ?: "20-636077, 21-636078"
    }
    val storeAddress: Flow<String> = context.dataStore.data.map {
        it[STORE_ADDRESS] ?: "Kadrabad Plot, Near Mushtaq Manzil, Parbhani - 431 401"
    }
    val storePhone: Flow<String> = context.dataStore.data.map {
        it[STORE_PHONE] ?: "8080300941"
    }
    val companyCatalogEnabled: Flow<Boolean> = context.dataStore.data.map {
        it[COMPANY_CATALOG_ENABLED] ?: false
    }
    val companyCatalogJson: Flow<String> = context.dataStore.data.map {
        it[COMPANY_CATALOG_JSON] ?: ""
    }
    val companyCatalogLearnedJson: Flow<String> = context.dataStore.data.map {
        it[COMPANY_CATALOG_LEARNED_JSON] ?: ""
    }
    val companyCatalogUpdatedAt: Flow<Long> = context.dataStore.data.map {
        it[COMPANY_CATALOG_UPDATED_AT] ?: 0L
    }

    suspend fun isCompanyCatalogPromptDone(accountId: String): Boolean {
        if (accountId.isBlank()) return false
        return context.dataStore.data.first()[companyPromptKey(accountId)] ?: false
    }

    suspend fun setCompanyCatalogPromptDone(accountId: String) {
        if (accountId.isBlank()) return
        context.dataStore.edit { it[companyPromptKey(accountId)] = true }
    }

    suspend fun setCompanyCatalogEnabled(enabled: Boolean) {
        context.dataStore.edit { it[COMPANY_CATALOG_ENABLED] = enabled }
    }

    suspend fun setCompanyCatalogJson(json: String) {
        context.dataStore.edit { it[COMPANY_CATALOG_JSON] = json }
    }

    suspend fun setCompanyCatalogLearnedJson(json: String) {
        context.dataStore.edit { it[COMPANY_CATALOG_LEARNED_JSON] = json }
    }

    suspend fun setCompanyCatalogUpdatedAt(timestamp: Long) {
        context.dataStore.edit { it[COMPANY_CATALOG_UPDATED_AT] = timestamp }
    }

    suspend fun setReminderTime(hour: Int, minute: Int) {
        context.dataStore.edit {
            it[REMINDER_HOUR] = hour
            it[REMINDER_MINUTE] = minute
        }
    }

    suspend fun setReminderDays(days: Set<Int>) {
        context.dataStore.edit {
            it[REMINDER_DAYS] = days.map { d -> d.toString() }.toSet()
        }
    }

    suspend fun setDailySummaryEnabled(enabled: Boolean) {
        context.dataStore.edit { it[DAILY_SUMMARY_ENABLED] = enabled }
    }

    suspend fun setNotificationsEnabled(enabled: Boolean) {
        context.dataStore.edit { it[NOTIFICATIONS_ENABLED] = enabled }
    }

    suspend fun setPharmacyDetails(dlNo: String, address: String, phone: String) {
        context.dataStore.edit {
            it[DL_NUMBERS] = dlNo.trim()
            it[STORE_ADDRESS] = address.trim()
            it[STORE_PHONE] = phone.trim()
        }
    }
}
