package com.btm.app.data

import android.content.Context
import com.btm.app.BtmApp
import com.btm.app.util.PackageLabelParser
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONArray

/**
 * Optional company-name list used only by package-photo OCR.
 *
 * This never stores medicines, prices, stock, batches, sales or customer details.
 * Everything lives in DataStore JSON, so Room schema and backups are untouched.
 */
object CompanyCatalogManager {

    private const val MAX_COMPANIES = 5000
    private const val MAX_LEARNED = 1000

    private fun settings(context: Context): SettingsDataStore =
        (context.applicationContext as BtmApp).settings

    fun enabledFlow(context: Context): Flow<Boolean> = settings(context).companyCatalogEnabled

    fun downloadedCompaniesFlow(context: Context): Flow<Set<String>> =
        settings(context).companyCatalogJson.map(::parseNames)

    fun learnedCompaniesFlow(context: Context): Flow<Set<String>> =
        settings(context).companyCatalogLearnedJson.map(::parseNames)

    suspend fun isPromptDone(context: Context, accountId: String): Boolean =
        settings(context).isCompanyCatalogPromptDone(accountId)

    suspend fun markPromptDone(context: Context, accountId: String) {
        settings(context).setCompanyCatalogPromptDone(accountId)
    }

    suspend fun setEnabled(context: Context, enabled: Boolean) {
        settings(context).setCompanyCatalogEnabled(enabled)
    }

    suspend fun refresh(context: Context): CompanyCatalogFetch {
        val fetched = SupabaseManager.downloadCompanyCatalog()
        if (!fetched.ok) return fetched

        val normalized = fetched.names
            .map(::normalize)
            .filter { it.length >= 3 && it.any(Char::isLetter) }
            .distinct()
            .take(MAX_COMPANIES)
            .toSet()

        val store = settings(context)
        store.setCompanyCatalogJson(namesToJson(normalized))
        store.setCompanyCatalogUpdatedAt(System.currentTimeMillis())
        return fetched.copy(
            names = normalized.toList(),
            message = if (normalized.isEmpty()) {
                "Company list is empty on the server."
            } else {
                "Downloaded ${normalized.size} company name(s)."
            }
        )
    }

    /** Called after the user accepts a scanned/edited company in the preview. */
    suspend fun addLearnedCompany(context: Context, raw: String) {
        val key = normalize(raw)
        if (key.length < 3 || !key.any(Char::isLetter)) return

        val store = settings(context)
        val current = parseNames(store.companyCatalogLearnedJson.first()).toMutableSet()
        if (!current.add(key)) return
        while (current.size > MAX_LEARNED) {
            current.remove(current.first())
        }
        store.setCompanyCatalogLearnedJson(namesToJson(current))
    }

    fun normalize(raw: String): String = PackageLabelParser.normalizeCompanyKey(raw)

    private fun parseNames(raw: String): Set<String> {
        if (raw.isBlank()) return emptySet()
        return try {
            val array = JSONArray(raw)
            val result = linkedSetOf<String>()
            for (i in 0 until array.length()) {
                val value = array.optString(i).trim()
                if (value.length >= 3 && value.any(Char::isLetter)) result.add(value)
            }
            result
        } catch (_: Exception) {
            emptySet()
        }
    }

    private fun namesToJson(names: Collection<String>): String {
        val array = JSONArray()
        names.forEach { array.put(it) }
        return array.toString()
    }
}
