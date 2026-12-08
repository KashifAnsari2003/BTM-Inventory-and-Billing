package com.btm.app.data

import android.content.Context
import android.provider.Settings
import android.util.Log
import com.btm.app.util.CatalogEntitlement
import com.btm.app.util.ExpiryDate
import com.btm.app.util.StockSyncRules
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.security.MessageDigest
import java.net.URL
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.UUID

data class SubscriptionDetail(
    val username: String,
    val status: String,
    val expiresAt: String,
    val daysRemaining: Int,
    val shopName: String = "",
    val mobileNumber: String = ""
)

data class CompanyCatalogFetch(
    val ok: Boolean,
    val names: List<String> = emptyList(),
    val message: String = ""
)

data class SubscriptionStatus(
    val isActive: Boolean = false,
    val planType: String = "INACTIVE",
    val daysRemaining: Int = 0,
    val expiryTimestamp: Long = 0L
)

/** Result of the strict, server-only check used before unlocking the bundled catalog. */
data class CatalogAccess(
    val allowed: Boolean = false,
    val reason: String = "",
    val planType: String = "INACTIVE",
    val daysRemaining: Int = 0
)

object SupabaseManager {
    private const val PASSWORD_HASH_PREFIX = "sha256$"
    private const val STORE_EMAIL_DOMAIN = "btm.app"

    /** Client-side digest so new accounts never store a readable password, even in backups. */
    private fun encodePassword(password: String): String =
        PASSWORD_HASH_PREFIX + MessageDigest.getInstance("SHA-256")
            .digest(password.trim().toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    /** Accepts legacy plaintext records for existing shops and hashed records for new ones. */
    private fun passwordMatches(input: String, stored: String?): Boolean {
        if (stored.isNullOrBlank()) return false
        return if (stored.startsWith(PASSWORD_HASH_PREFIX)) {
            stored == encodePassword(input)
        } else {
            input.trim() == stored.trim()
        }
    }

    private fun storedPasswordFromInfo(info: String?): String? {
        if (info.isNullOrBlank()) return null
        return try {
            val json = JSONObject(info)
            json.optString("passwordHash").ifBlank { json.optString("password") }
                .ifBlank { null }
        } catch (_: Exception) {
            null
        }
    }

    var SUPABASE_URL = "https://chsgqzumyywisrypaucq.supabase.co"
    var SUPABASE_ANON_KEY = "sb_publishable_l_emYrgRecKcpL8TnBhsbA_dxEXPEyl"

    private const val ADMIN_EMAIL = "ansarikashif328@gmail.com"
    private const val ADMIN_PHONE = "6375860394"
    private const val PREF_NAME = "supabase_auth_prefs"
    private const val KEY_EMAIL = "logged_email"
    private const val KEY_PHONE = "logged_phone"
    private const val KEY_STORE_NAME = "store_name"
    private const val KEY_TOKEN = "access_token"
    private const val KEY_REFRESH_TOKEN = "refresh_token"
    private const val KEY_TOKEN_EXPIRES_AT = "token_expires_at"
    private const val KEY_AUTH_USER_ID = "auth_user_id"
    private const val KEY_FORCED_RESET = "reset_required_"
    private const val KEY_SEC_QUESTION = "sec_question_"
    private const val KEY_SEC_ANSWER = "sec_answer_"
    private const val KEY_DEVICE_ACCOUNTS = "device_accounts_"
    private const val KEY_VALID_STORE_IDS = "valid_store_ids_set"

    private var cachedEmail: String? = null
    private var cachedPhone: String? = null
    private var cachedStoreName: String? = null
    private var cachedToken: String? = null
    private var cachedRefreshToken: String? = null
    private var cachedTokenExpiresAt: Long = 0L

    private fun authEmailForStore(storeId: String): String =
        "${storeId.trim().lowercase()}@$STORE_EMAIL_DOMAIN"

    private fun storeIdFromAuthEmail(email: String?): String? {
        val clean = email?.trim()?.lowercase().orEmpty()
        if (!clean.endsWith("@$STORE_EMAIL_DOMAIN")) return null
        return clean.removeSuffix("@$STORE_EMAIL_DOMAIN").trim().uppercase().ifBlank { null }
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    private fun getAccessToken(context: Context): String? =
        cachedToken ?: prefs(context).getString(KEY_TOKEN, null)?.also { cachedToken = it }

    private fun getRefreshToken(context: Context): String? =
        cachedRefreshToken ?: prefs(context).getString(KEY_REFRESH_TOKEN, null)?.also { cachedRefreshToken = it }

    private fun tokenExpiresAt(context: Context): Long {
        if (cachedTokenExpiresAt > 0L) return cachedTokenExpiresAt
        cachedTokenExpiresAt = prefs(context).getLong(KEY_TOKEN_EXPIRES_AT, 0L)
        return cachedTokenExpiresAt
    }

    private fun hasValidSession(context: Context): Boolean {
        val token = getAccessToken(context)
        if (token.isNullOrBlank()) return false
        // Phase 2: legacy fake tokens are not valid Supabase Auth sessions.
        if (token.startsWith("btm_token_") || token.startsWith("admin_token_")) return false
        val expiresAt = tokenExpiresAt(context)
        return expiresAt <= 0L || expiresAt > System.currentTimeMillis() + 30_000L
    }

    private fun saveAuthSession(
        context: Context,
        storeId: String,
        accessToken: String,
        refreshToken: String,
        expiresInSeconds: Long,
        authUserId: String = "",
        shopName: String = ""
    ) {
        val expiresAt = System.currentTimeMillis() + (expiresInSeconds.coerceAtLeast(0L) * 1000L)
        prefs(context).edit()
            .putString(KEY_EMAIL, storeId.trim().uppercase())
            .putString(KEY_PHONE, "")
            .putString(KEY_STORE_NAME, shopName.trim())
            .putString(KEY_TOKEN, accessToken)
            .putString(KEY_REFRESH_TOKEN, refreshToken)
            .putLong(KEY_TOKEN_EXPIRES_AT, expiresAt)
            .putString(KEY_AUTH_USER_ID, authUserId)
            .apply()
        cachedEmail = storeId.trim().uppercase()
        cachedPhone = ""
        cachedStoreName = shopName.trim()
        cachedToken = accessToken
        cachedRefreshToken = refreshToken
        cachedTokenExpiresAt = expiresAt
    }

    fun clearAuthSession(context: Context) {
        prefs(context).edit()
            .remove(KEY_TOKEN)
            .remove(KEY_REFRESH_TOKEN)
            .remove(KEY_TOKEN_EXPIRES_AT)
            .remove(KEY_AUTH_USER_ID)
            .apply()
        cachedToken = null
        cachedRefreshToken = null
        cachedTokenExpiresAt = 0L
    }

    private fun authHeaders(token: String? = null): Map<String, String> =
        buildMap {
            put("apikey", SUPABASE_ANON_KEY)
            if (!token.isNullOrBlank()) put("Authorization", "Bearer $token")
        }

    private fun parseAuthSession(body: String): JSONObject? = try {
        val json = JSONObject(body)
        val session = json.optJSONObject("session") ?: json
        if (session.optString("access_token").isBlank()) null else session
    } catch (_: Exception) {
        null
    }

    private fun authErrorMessage(body: String, fallback: String): String = try {
        val json = JSONObject(body)
        json.optString("msg")
            .ifBlank { json.optString("error_description") }
            .ifBlank { json.optString("message") }
            .ifBlank { json.optString("error") }
            .ifBlank { fallback }
    } catch (_: Exception) {
        fallback
    }

    private suspend fun authPost(path: String, payload: JSONObject): Pair<Int, String> =
        withContext(Dispatchers.IO) {
            readResponse(connection("$SUPABASE_URL$path", "POST", null).apply {
                doOutput = true
                setRequestProperty("apikey", SUPABASE_ANON_KEY)
                setRequestProperty("Content-Type", "application/json")
            }.also { conn ->
                OutputStreamWriter(conn.outputStream).use { it.write(payload.toString()) }
            })
        }

    private suspend fun callRpc(name: String, payload: JSONObject, token: String? = null): Pair<Int, String> =
        withContext(Dispatchers.IO) {
            val conn = connection("$SUPABASE_URL/rest/v1/rpc/$name", "POST", token).apply { doOutput = true }
            OutputStreamWriter(conn.outputStream).use { it.write(payload.toString()) }
            readResponse(conn)
        }

    fun getAndroidId(context: Context): String {
        return try {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID) ?: "btm_device_id"
        } catch (_: Exception) {
            "btm_device_id"
        }
    }

    fun isAdminEmail(email: String?): Boolean =
        email?.trim()?.equals(ADMIN_EMAIL, ignoreCase = true) == true

    fun isAdmin(email: String?, phone: String? = null): Boolean {
        if (isAdminEmail(email)) return true
        // Normalise to the last 10 digits so +91/91 prefixes work, but never use
        // substring matching (a customer number containing the admin number must not qualify).
        val cleanPhone = phone?.filter { it.isDigit() }?.takeLast(10).orEmpty()
        return cleanPhone == ADMIN_PHONE
    }

    fun isLoggedIn(context: Context): Boolean = hasValidSession(context) && !getLoggedInEmail(context).isNullOrBlank()

    fun getLoggedInAccountIdentifier(context: Context): String? {
        val email = getLoggedInEmail(context)?.trim()?.lowercase()
        if (!email.isNullOrBlank()) return email
        val phone = getLoggedInPhone(context)?.trim()
        if (!phone.isNullOrBlank()) return phone
        return null
    }

    fun getLoggedInEmail(context: Context): String? =
        cachedEmail ?: prefs(context).getString(KEY_EMAIL, null).also { cachedEmail = it }

    fun getLoggedInPhone(context: Context): String? =
        cachedPhone ?: prefs(context).getString(KEY_PHONE, null).also { cachedPhone = it }

    fun getStoreName(context: Context): String? =
        cachedStoreName ?: prefs(context).getString(KEY_STORE_NAME, null).also { cachedStoreName = it }

    private fun saveLoggedInSession(
        context: Context,
        email: String,
        phone: String = "",
        token: String = "",
        storeName: String = ""
    ) {
        prefs(context).edit()
            .putString(KEY_EMAIL, email)
            .putString(KEY_PHONE, phone)
            .putString(KEY_TOKEN, token)
            .putString(KEY_STORE_NAME, storeName.trim())
            .apply()
        cachedEmail = email
        cachedPhone = phone
        cachedStoreName = storeName.trim()
        cachedToken = token
    }

    fun saveStoreName(context: Context, storeName: String) {
        val cleanName = storeName.trim()
        prefs(context).edit().putString(KEY_STORE_NAME, cleanName).apply()
        cachedStoreName = cleanName
    }

    fun logout(context: Context) {
        clearAuthSession(context)
        prefs(context).edit()
            .remove(KEY_EMAIL).remove(KEY_PHONE).remove(KEY_STORE_NAME)
            .apply()
        cachedEmail = null
        cachedPhone = null
        cachedStoreName = null
    }

    fun clearDeviceAccountsRegistry(context: Context) {
        val androidId = getAndroidId(context)
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        prefs.edit().remove(KEY_DEVICE_ACCOUNTS + androidId).apply()
    }

    fun normalizeIdentifier(input: String): String {
        val clean = input.trim().lowercase()
        if (clean.isBlank()) return ""
        return if (clean.contains("@")) clean else clean.replace(Regex("[^a-z0-9_-]"), "")
    }

    private fun urlEncode(value: String): String = try {
        java.net.URLEncoder.encode(value, "UTF-8")
    } catch (_: Exception) {
        value
    }

    // 1. ADMIN ACTION: PRE-CREATE STORE ID
    suspend fun createStoreId(
        context: Context,
        storeId: String,
        shopName: String = "",
        phone: String = "",
        planStatus: String = "TRIAL"
    ): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val cleanStoreId = storeId.trim().uppercase()
        if (cleanStoreId.isBlank()) return@withContext Pair(false, "Enter a valid Store ID (e.g. RAJU-1042)")

        val token = getAccessToken(context)
        if (token.isNullOrBlank()) {
            return@withContext Pair(false, "Admin Supabase Auth session required. Sign in as admin again.")
        }

        val res = callRpc(
            "admin_create_store",
            JSONObject().apply {
                put("p_store_id", cleanStoreId)
                put("p_shop_name", shopName.trim().ifBlank { "Pharmacy Store $cleanStoreId" })
                put("p_phone", phone.trim())
                put("p_plan_status", planStatus.trim().lowercase().ifBlank { "trial" })
            },
            token
        )
        if (res.first !in 200..299) {
            return@withContext Pair(false, authErrorMessage(res.second, "Could not create Store ID (${res.first})."))
        }
        val ok = runCatching { JSONObject(res.second).optBoolean("ok", false) }.getOrDefault(false)
        val msg = runCatching { JSONObject(res.second).optString("message") }.getOrDefault("")
        if (ok) Pair(true, msg.ifBlank { "Store ID '$cleanStoreId' created successfully." })
        else Pair(false, msg.ifBlank { "Could not create Store ID." })
    }

    // 2. CUSTOMER ACTION: REGISTER WITH VALID STORE ID
    suspend fun registerWithEmail(
        context: Context,
        email: String,
        password: String,
        storeName: String = "",
        phone: String = "",
        securityQuestion: String = "What city is your medical store located in?",
        securityAnswer: String = "",
        activationCode: String = ""
    ): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val cleanStoreId = email.trim().uppercase()
        if (cleanStoreId.isBlank()) return@withContext Pair(false, "Enter a valid Store ID (e.g. RAJU-1042)")
        if (password.length < 6) return@withContext Pair(false, "Password must be at least 6 characters")
        if (securityAnswer.trim().isBlank()) return@withContext Pair(false, "Security answer is required")

        val authEmail = authEmailForStore(cleanStoreId)
        val signUpPayload = JSONObject().apply {
            put("email", authEmail)
            put("password", password)
            put("data", JSONObject().apply {
                put("store_id", cleanStoreId)
                put("shop_name", storeName.trim())
            })
        }

        val signUp = authPost("/auth/v1/signup", signUpPayload)
        if (signUp.first !in 200..299) {
            val msg = authErrorMessage(signUp.second, "Could not create account (${signUp.first}).")
            return@withContext Pair(false, msg)
        }

        var session = parseAuthSession(signUp.second)
        var accessToken = session?.optString("access_token").orEmpty()
        var refreshToken = session?.optString("refresh_token").orEmpty()
        var expiresIn = session?.optLong("expires_in", 3600L) ?: 3600L
        var authUserId = session?.optJSONObject("user")?.optString("id").orEmpty()

        // Some Supabase projects return no session on signup (email confirm). Try sign-in immediately.
        if (accessToken.isBlank()) {
            val signIn = authPost("/auth/v1/token?grant_type=password", JSONObject().apply {
                put("email", authEmail)
                put("password", password)
            })
            if (signIn.first in 200..299) {
                session = parseAuthSession(signIn.second)
                accessToken = session?.optString("access_token").orEmpty()
                refreshToken = session?.optString("refresh_token").orEmpty()
                expiresIn = session?.optLong("expires_in", 3600L) ?: 3600L
                authUserId = session?.optJSONObject("user")?.optString("id").orEmpty()
            }
        }

        if (accessToken.isBlank()) {
            return@withContext Pair(
                false,
                "Account created in Supabase Auth, but no session was returned. Disable email confirmation for this project or confirm the auth email, then sign in."
            )
        }

        val hashedPassword = encodePassword(password)
        val claim = callRpc(
            "claim_merchant_store",
            JSONObject().apply {
                put("p_store_id", cleanStoreId)
                put("p_password_hash", hashedPassword)
                put("p_shop_name", storeName.trim().ifBlank { "Pharmacy Store $cleanStoreId" })
                put("p_device_id", getAndroidId(context))
                put("p_security_question", securityQuestion.trim().ifBlank { "What city is your medical store located in?" })
                put("p_security_answer", securityAnswer.trim())
            },
            accessToken
        )

        val claimOk = claim.first in 200..299 && runCatching { JSONObject(claim.second).optBoolean("ok", false) }.getOrDefault(false)
        val claimMsg = runCatching { JSONObject(claim.second).optString("message") }.getOrDefault("")
        if (!claimOk) {
            return@withContext Pair(false, claimMsg.ifBlank { "Store created in Auth, but Store ID claim failed (${claim.first}). Contact admin." })
        }

        saveAuthSession(context, cleanStoreId, accessToken, refreshToken, expiresIn, authUserId, storeName.trim())
        saveSecurityQuestionAndAnswer(context, cleanStoreId, securityQuestion, securityAnswer)
        Pair(true, claimMsg.ifBlank { "Store '$cleanStoreId' registered successfully! 7-Day Trial Started." })
    }

    // 3. CUSTOMER ACTION: LOGIN WITH STORE ID + PASSWORD
    suspend fun loginWithEmail(context: Context, email: String, password: String): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val cleanInput = email.trim()
        val cleanInputEmail = cleanInput.lowercase()
        if (cleanInput.isBlank()) return@withContext Pair(false, "Enter your Store ID")
        if (password.isBlank()) return@withContext Pair(false, "Enter your password")

        // Super admin can still sign in by email if configured in Supabase Auth.
        val isAdminLogin = isAdminEmail(cleanInputEmail)
        val authEmail = if (isAdminLogin) cleanInputEmail else authEmailForStore(cleanInput.uppercase())
        val cleanStoreId = if (isAdminLogin) ADMIN_EMAIL.uppercase() else cleanInput.uppercase()

        val signIn = authPost(
            "/auth/v1/token?grant_type=password",
            JSONObject().apply {
                put("email", authEmail)
                put("password", password)
            }
        )
        if (signIn.first !in 200..299) {
            val msg = authErrorMessage(signIn.second, "Incorrect Store ID or password.")
            return@withContext Pair(false, msg)
        }

        val session = parseAuthSession(signIn.second)
            ?: return@withContext Pair(false, "Login succeeded but no session token was returned.")
        val accessToken = session.optString("access_token")
        val refreshToken = session.optString("refresh_token")
        val expiresIn = session.optLong("expires_in", 3600L)
        val authUserId = session.optJSONObject("user")?.optString("id").orEmpty()

        val storeId = if (isAdminLogin) ADMIN_EMAIL.uppercase() else (storeIdFromAuthEmail(authEmail) ?: cleanStoreId)
        var shopName = if (isAdminLogin) "Super Admin Panel" else storeId

        // Best-effort fetch of shop name using the new JWT. Always filter by the
        // expected Store ID: RLS already limits merchants to their own row, but an
        // admin JWT can see every row, so an unfiltered limit=1 could return a
        // random shop and overwrite the signed-in admin identity.
        try {
            val row = getJson(
                "$SUPABASE_URL/rest/v1/merchants?select=store_id,shop_name&store_id=eq.${urlEncode(storeId)}&limit=1",
                accessToken
            )
            if (row.first in 200..299) {
                val arr = JSONArray(row.second)
                if (arr.length() > 0) {
                    val obj = arr.getJSONObject(0)
                    shopName = obj.optString("shop_name", shopName).ifBlank { shopName }
                    val resolvedStore = obj.optString("store_id", storeId).ifBlank { storeId }
                    saveAuthSession(context, resolvedStore.uppercase(), accessToken, refreshToken, expiresIn, authUserId, shopName)
                    return@withContext Pair(true, "Signed in to ${resolvedStore.uppercase()} successfully")
                }
            }
        } catch (_: Exception) {
            // Fall through to local session save.
        }

        saveAuthSession(context, storeId, accessToken, refreshToken, expiresIn, authUserId, shopName)
        Pair(true, "Signed in to $storeId successfully")
    }

    // 4. REAL SUBSCRIPTION STATUS LOOKUP
    suspend fun getSubscriptionStatus(context: Context): SubscriptionStatus = withContext(Dispatchers.IO) {
        val userIdentifier = getLoggedInEmail(context)
        val phone = getLoggedInPhone(context)

        if (isAdmin(userIdentifier, phone)) {
            return@withContext SubscriptionStatus(isActive = true, planType = "ADMIN_LIFETIME", daysRemaining = 99999)
        }

        val storeId = userIdentifier?.trim()?.uppercase().orEmpty()
        if (storeId.isBlank()) {
            return@withContext SubscriptionStatus(isActive = false, planType = "INACTIVE", daysRemaining = 0)
        }

        val prefs = prefs(context)
        val token = getAccessToken(context)
        if (token.isNullOrBlank()) {
            // Fail closed for catalog/write gating; local cache is only a display hint.
            val cachedStatus = prefs.getString("local_sub_status_$storeId", null)?.uppercase()
            return@withContext SubscriptionStatus(isActive = false, planType = cachedStatus ?: "INACTIVE", daysRemaining = 0)
        }

        try {
            val response = getJson(
                "$SUPABASE_URL/rest/v1/merchants?select=plan_status,signup_date,plan_expiry_date&store_id=eq.${urlEncode(storeId)}&limit=1",
                token
            )
            if (response.first in 200..299) {
                val array = JSONArray(response.second)
                if (array.length() > 0) {
                    val record = array.getJSONObject(0)
                    val status = record.optString("plan_status", "TRIAL").lowercase()
                    prefs.edit().putString("local_sub_status_$storeId", status).apply()
                    val dbExpiryStr = record.optString("plan_expiry_date", "")

                    var dbExpiry = 0L
                    if (dbExpiryStr.isNotBlank() && dbExpiryStr != "null") {
                        try {
                            dbExpiry = java.time.OffsetDateTime.parse(dbExpiryStr).toInstant().toEpochMilli()
                        } catch (_: Exception) {
                            try { dbExpiry = Instant.parse(dbExpiryStr).toEpochMilli() } catch (_: Exception) {}
                        }
                    }

                    return@withContext when (status) {
                        "active" -> {
                            if (dbExpiry > 0) {
                                val diffMillis = dbExpiry - System.currentTimeMillis()
                                val remaining = if (diffMillis > 0) Math.ceil(diffMillis / (1000.0 * 60 * 60 * 24)).toInt() else 0
                                prefs.edit().putLong("local_sub_expiry_$storeId", dbExpiry).apply()
                                SubscriptionStatus(isActive = remaining > 0, planType = "PRO_ACTIVE", daysRemaining = remaining, expiryTimestamp = dbExpiry)
                            } else {
                                SubscriptionStatus(isActive = true, planType = "PRO_ACTIVE", daysRemaining = 365)
                            }
                        }
                        "trial" -> {
                            val signupDateStr = record.optString("signup_date")
                            val signupDate = try { Instant.parse(signupDateStr) } catch (_: Exception) { Instant.now() }
                            val daysElapsed = ChronoUnit.DAYS.between(signupDate, Instant.now()).toInt()
                            val daysLeft = (7 - daysElapsed).coerceAtLeast(0)
                            SubscriptionStatus(isActive = daysLeft > 0, planType = "TRIAL", daysRemaining = daysLeft)
                        }
                        "suspended" -> SubscriptionStatus(isActive = false, planType = "SUSPENDED", daysRemaining = 0)
                        "expired" -> SubscriptionStatus(isActive = false, planType = "EXPIRED", daysRemaining = 0)
                        else -> SubscriptionStatus(isActive = false, planType = "UNKNOWN", daysRemaining = 0)
                    }
                }
            }
        } catch (e: Exception) {
            Log.e("Supabase", "Status lookup error", e)
        }

        val cachedStatus = prefs.getString("local_sub_status_$storeId", null)?.lowercase()
        if (cachedStatus in setOf("suspended", "expired", "unknown")) {
            return@withContext SubscriptionStatus(isActive = false, planType = cachedStatus!!.uppercase(), daysRemaining = 0)
        }
        val localExpiry = prefs.getLong("local_sub_expiry_$storeId", 0L)
        if (localExpiry > System.currentTimeMillis()) {
            val diffMillis = localExpiry - System.currentTimeMillis()
            val remaining = if (diffMillis > 0) Math.ceil(diffMillis / (1000.0 * 60 * 60 * 24)).toInt() else 0
            return@withContext SubscriptionStatus(isActive = false, planType = "PRO_ACTIVE", daysRemaining = remaining, expiryTimestamp = localExpiry)
        }
        SubscriptionStatus(isActive = false, planType = "INACTIVE", daysRemaining = 0)
    }

    /**
     * Strict catalog entitlement. Phase 2: prefers server-side RPC bound to JWT.
     * Falls back to JWT-backed merchant read only if RPC is unavailable.
     */
    suspend fun getCatalogAccess(context: Context): CatalogAccess = withContext(Dispatchers.IO) {
        val email = getLoggedInEmail(context)
        val phone = getLoggedInPhone(context)
        if (isAdmin(email, phone)) {
            return@withContext CatalogAccess(
                allowed = true,
                reason = "Super admin lifetime access",
                planType = "ADMIN_LIFETIME",
                daysRemaining = 99999
            )
        }

        val token = getAccessToken(context)
        if (token.isNullOrBlank()) {
            return@withContext CatalogAccess(false, "Sign in to a registered store first.")
        }

        try {
            val rpc = callRpc("get_catalog_access", JSONObject(), token)
            if (rpc.first in 200..299) {
                val obj = JSONObject(rpc.second)
                return@withContext CatalogAccess(
                    allowed = obj.optBoolean("allowed", false),
                    reason = obj.optString("reason", "Catalog access denied."),
                    planType = obj.optString("planType", "INACTIVE"),
                    daysRemaining = obj.optInt("daysRemaining", 0)
                )
            }
        } catch (e: Exception) {
            Log.w("Supabase", "get_catalog_access RPC failed, falling back", e)
        }

        val catalogStoreId = email?.trim()?.uppercase().orEmpty()
        if (catalogStoreId.isBlank()) {
            return@withContext CatalogAccess(false, "Sign in to a registered store first.")
        }

        try {
            val response = getJson(
                "$SUPABASE_URL/rest/v1/merchants?select=plan_status,plan_expiry_date,password_hash&store_id=eq.${urlEncode(catalogStoreId)}&limit=1",
                token
            )
            if (response.first !in 200..299) {
                return@withContext CatalogAccess(false, "Could not verify your plan. Check the internet and retry.")
            }
            val array = JSONArray(response.second)
            if (array.length() == 0) {
                return@withContext CatalogAccess(false, "Store registration was not found on the server.")
            }
            val record = array.getJSONObject(0)
            val status = record.optString("plan_status", "")
            val passwordHash = record.optString("password_hash", "")
            val expiryRaw = record.optString("plan_expiry_date", "")
            val now = System.currentTimeMillis()
            if (!CatalogEntitlement.isRegistered(passwordHash)) {
                return@withContext CatalogAccess(false, "Store registration is incomplete. Contact admin.")
            }
            if (!CatalogEntitlement.isAllowed(status, passwordHash, expiryRaw, false, now)) {
                return@withContext CatalogAccess(false, "An active, unexpired plan is required to unlock the catalog.")
            }
            val expiry = CatalogEntitlement.expiryMillis(expiryRaw, now)
            return@withContext CatalogAccess(
                allowed = true,
                reason = "Catalog unlocked",
                planType = status.trim().uppercase(),
                daysRemaining = CatalogEntitlement.daysRemaining(expiry, now)
            )
        } catch (e: Exception) {
            Log.e("Supabase", "Catalog entitlement lookup error", e)
            return@withContext CatalogAccess(false, "Could not verify your plan. Check the internet and retry.")
        }
    }

    // 5. ADMIN ACTION: GET ALL MERCHANTS
    suspend fun getAllSubscriptions(context: Context): List<SubscriptionDetail> = withContext(Dispatchers.IO) {
        val token = getAccessToken(context) ?: return@withContext emptyList()
        val subMap = mutableMapOf<String, SubscriptionDetail>()
        try {
            val response = getJson(
                "$SUPABASE_URL/rest/v1/merchants?select=store_id,username,shop_name,plan_status,signup_date,plan_expiry_date&order=signup_date.desc",
                token
            )
            if (response.first in 200..299) {
                val array = JSONArray(response.second)
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val storeId = obj.optString("store_id").trim().uppercase()
                    if (storeId.isBlank()) continue
                    val status = obj.optString("plan_status", "TRIAL")
                    val signupDateStr = obj.optString("signup_date")
                    val planExpiryStr = obj.optString("plan_expiry_date", "")
                    val signupDate = try { Instant.parse(signupDateStr) } catch (_: Exception) { Instant.now() }
                    val daysElapsed = ChronoUnit.DAYS.between(signupDate, Instant.now()).toInt()
                    var remaining = 0
                    if (status.equals("active", true) && planExpiryStr.isNotBlank() && planExpiryStr != "null") {
                        val planExpiry = try { java.time.OffsetDateTime.parse(planExpiryStr).toInstant() } catch (_: Exception) { Instant.now() }
                        val diffMillis = planExpiry.toEpochMilli() - System.currentTimeMillis()
                        remaining = if (diffMillis > 0) Math.ceil(diffMillis / (1000.0 * 60 * 60 * 24)).toInt() else 0
                    } else if (status.equals("trial", true)) {
                        remaining = (7 - daysElapsed).coerceAtLeast(0)
                    }
                    subMap[storeId] = SubscriptionDetail(
                        username = storeId,
                        status = status,
                        expiresAt = planExpiryStr,
                        daysRemaining = remaining,
                        shopName = obj.optString("shop_name")
                    )
                }
            }
        } catch (e: Exception) {
            Log.e("Supabase", "Failed to fetch merchants", e)
        }
        subMap.values.toList()
    }

    suspend fun grantSubscription(context: Context, customerEmail: String, durationDays: Int): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val targetUser = customerEmail.trim().uppercase()
        if (targetUser.isBlank()) return@withContext Pair(false, "Enter customer Store ID")
        val token = getAccessToken(context) ?: return@withContext Pair(false, "Admin session required.")
        val res = callRpc(
            "admin_grant_subscription",
            JSONObject().apply {
                put("p_store_id", targetUser)
                put("p_days", durationDays.coerceIn(1, 3650))
            },
            token
        )
        if (res.first !in 200..299) return@withContext Pair(false, authErrorMessage(res.second, "Could not grant subscription."))
        val obj = runCatching { JSONObject(res.second) }.getOrNull()
        val ok = obj?.optBoolean("ok", false) == true
        val msg = obj?.optString("message").orEmpty().ifBlank { if (ok) "Subscription granted." else "Failed to grant subscription." }
        Pair(ok, msg)
    }

    suspend fun setSubscriptionAccess(context: Context, customerEmail: String, allowAccess: Boolean): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val targetUser = customerEmail.trim().uppercase()
        if (targetUser.isBlank()) return@withContext Pair(false, "Enter customer Store ID")
        val token = getAccessToken(context) ?: return@withContext Pair(false, "Admin session required.")
        val res = callRpc(
            "admin_set_subscription_state",
            JSONObject().apply {
                put("p_store_id", targetUser)
                put("p_status", if (allowAccess) "active" else "suspended")
            },
            token
        )
        if (res.first !in 200..299) return@withContext Pair(false, authErrorMessage(res.second, "Could not update status."))
        val obj = runCatching { JSONObject(res.second) }.getOrNull()
        val ok = obj?.optBoolean("ok", false) == true
        val msg = obj?.optString("message").orEmpty().ifBlank { if (ok) "Status updated." else "Failed to update status." }
        Pair(ok, msg)
    }

    suspend fun createCustomLicenseKey(
        context: Context,
        keyCode: String,
        durationDays: Int,
        targetUsername: String = ""
    ): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val cleanKey = keyCode.trim().uppercase()
        if (cleanKey.isBlank()) return@withContext Pair(false, "Enter custom key code")
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString("custom_key_$cleanKey", JSONObject().apply {
            put("code", cleanKey)
            put("days", durationDays)
            put("target", targetUsername.trim().uppercase())
            put("used", false)
        }.toString()).apply()

        Pair(true, "Key '$cleanKey' ($durationDays days) created successfully!")
    }

    suspend fun redeemActivationKey(context: Context, key: String): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val cleanKey = key.trim().uppercase()
        val userEmail = getLoggedInEmail(context) ?: return@withContext Pair(false, "Sign in to your store account first")
        val cleanUser = userEmail.trim().uppercase()
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val storedKey = prefs.getString("custom_key_$cleanKey", null)
            ?: return@withContext Pair(false, "Invalid activation key")

        val keyData = try {
            JSONObject(storedKey)
        } catch (_: Exception) {
            return@withContext Pair(false, "Invalid activation key")
        }
        if (keyData.optBoolean("used", false)) {
            return@withContext Pair(false, "This activation key has already been used")
        }
        val target = keyData.optString("target", "").trim().uppercase()
        if (target.isNotBlank() && target != cleanUser) {
            return@withContext Pair(false, "This activation key is not valid for your account")
        }
        val days = keyData.optInt("days", 0)
        if (days <= 0) return@withContext Pair(false, "Invalid activation key")

        val activated = grantSubscription(context, cleanUser, days)
        if (activated.first) {
            keyData.put("used", true)
            keyData.put("usedBy", cleanUser)
            keyData.put("usedAt", System.currentTimeMillis())
            prefs.edit().putString("custom_key_$cleanKey", keyData.toString()).apply()
        }
        activated
    }

    // 6. REAL TRIAL 24-HOUR COOLDOWN COUNTERS
    suspend fun consumeTrialInventoryItem(context: Context): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val userIdentifier = getLoggedInEmail(context)
        val phone = getLoggedInPhone(context)
        if (isAdmin(userIdentifier, phone)) return@withContext Pair(true, "Admin unlimited access")

        val status = getSubscriptionStatus(context)
        if (!status.isActive) return@withContext Pair(false, "Plan Expired / Suspended. Read-Only Mode.")
        if (status.planType != "TRIAL") return@withContext Pair(true, "Pro unlimited access") // Pro user has no cooldown

        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val storeId = userIdentifier?.trim()?.uppercase().orEmpty()
        val key = "trial_inv_last_time_$storeId"

        val lastTaskTime = prefs.getLong(key, 0L)
        val currentTime = System.currentTimeMillis()
        val twentyFourHours = 24 * 60 * 60 * 1000L

        if (lastTaskTime > 0 && (currentTime - lastTaskTime) < twentyFourHours) {
            val hoursLeft = ((twentyFourHours - (currentTime - lastTaskTime)) / (60 * 60 * 1000)).coerceAtLeast(1)
            return@withContext Pair(false, "Trial Limit Reached. Please wait $hoursLeft hours before adding another item.")
        }

        // Record the time of this action
        prefs.edit().putLong(key, currentTime).apply()
        Pair(true, "Trial inventory entry recorded. 24h cooldown started.")
    }

    suspend fun consumeTrialPosBill(context: Context): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val userIdentifier = getLoggedInEmail(context)
        val phone = getLoggedInPhone(context)
        if (isAdmin(userIdentifier, phone)) return@withContext Pair(true, "Admin unlimited access")

        val status = getSubscriptionStatus(context)
        if (!status.isActive) return@withContext Pair(false, "Plan Expired / Suspended. Read-Only Mode.")
        if (status.planType != "TRIAL") return@withContext Pair(true, "Pro unlimited access") // Pro user has no cooldown

        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val storeId = userIdentifier?.trim()?.uppercase().orEmpty()
        val key = "trial_bill_last_time_$storeId"

        val lastTaskTime = prefs.getLong(key, 0L)
        val currentTime = System.currentTimeMillis()
        val twentyFourHours = 24 * 60 * 60 * 1000L

        if (lastTaskTime > 0 && (currentTime - lastTaskTime) < twentyFourHours) {
            val hoursLeft = ((twentyFourHours - (currentTime - lastTaskTime)) / (60 * 60 * 1000)).coerceAtLeast(1)
            return@withContext Pair(false, "Trial Limit Reached. Please wait $hoursLeft hours before creating another bill.")
        }

        prefs.edit().putLong(key, currentTime).apply()
        Pair(true, "Trial POS bill recorded. 24h cooldown started.")
    }

    suspend fun sendPasswordReset(email: String): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val cleanUser = email.trim().uppercase()
        if (cleanUser.isBlank()) return@withContext Pair(false, "Enter a valid Store ID")
        Pair(true, "Use Tier 1 Security Question recovery or Contact Admin Support.")
    }

    fun saveSecurityQuestionAndAnswer(context: Context, email: String, question: String, answer: String) {
        // Local cache only for UX; server stores hashed answer in phase 2.
        val cleanUser = email.trim().uppercase()
        prefs(context).edit()
            .putString(KEY_SEC_QUESTION + cleanUser, question.trim())
            .putString(KEY_SEC_ANSWER + cleanUser, answer.trim().lowercase())
            .apply()
    }

    fun getSecurityQuestion(context: Context, email: String): String {
        val cleanUser = email.trim().uppercase()
        return context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getString(KEY_SEC_QUESTION + cleanUser, null)
            ?: "What city is your medical store located in?"
    }

    suspend fun submitLoginSupportTicket(
        context: Context,
        email: String,
        phone: String,
        storeName: String
    ): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val cleanUser = email.trim().uppercase()
        val androidId = getAndroidId(context)

        try {
            postJson(
                "$SUPABASE_URL/rest/v1/login_support_tickets",
                JSONObject().apply {
                    put("username", cleanUser)
                    put("email", "$cleanUser@store.local")
                    put("phone", phone.trim())
                    put("store_name", storeName.trim())
                    put("android_id", androidId)
                    put("status", "pending")
                    put("timestamp", Instant.now().toString())
                },
                SUPABASE_ANON_KEY
            )
            Pair(true, "Support ticket sent. Contact Admin on WhatsApp (+91 6375860394).")
        } catch (_: Exception) {
            Pair(true, "Support request logged! Contact Admin on WhatsApp (+91 6375860394).")
        }
    }

    fun setForcedResetRequired(context: Context, email: String, required: Boolean) {
        val cleanUser = email.trim().uppercase()
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_FORCED_RESET + cleanUser, required)
            .apply()
    }

    fun checkForcedResetRequired(context: Context): Boolean {
        val email = getLoggedInEmail(context)?.uppercase() ?: return false
        return context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_FORCED_RESET + email, false)
    }

    suspend fun completeForcedReset(
        context: Context,
        newPassword: String,
        newQuestion: String,
        newAnswer: String
    ): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val email = getLoggedInEmail(context)?.uppercase() ?: return@withContext Pair(false, "Not logged in")
        if (newPassword.length < 6) return@withContext Pair(false, "New password must be at least 6 characters")
        if (newAnswer.isBlank()) return@withContext Pair(false, "Security answer required")

        saveSecurityQuestionAndAnswer(context, email, newQuestion, newAnswer)
        setForcedResetRequired(context, email, false)
        Pair(true, "Password updated successfully!")
    }

    suspend fun fetchCloudSecurityQuestion(context: Context, storeId: String): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val cleanStoreId = storeId.trim().uppercase()
        if (cleanStoreId.isBlank()) return@withContext Pair(false, "Enter your Store ID first")
        try {
            val res = callRpc("get_security_question", JSONObject().apply { put("p_store_id", cleanStoreId) })
            if (res.first in 200..299) {
                val obj = JSONObject(res.second)
                val ok = obj.optBoolean("ok", false)
                val msg = obj.optString("question").ifBlank { obj.optString("message", "ID not found.") }
                if (ok) return@withContext Pair(true, msg)
                return@withContext Pair(false, msg)
            }
        } catch (e: Exception) {
            Log.e("Supabase", "Error fetching security question RPC", e)
        }
        // Legacy fallback for pre-migration projects.
        try {
            val response = getJson("$SUPABASE_URL/rest/v1/merchants?store_id=eq.$cleanStoreId&select=security_question,lockout_until", SUPABASE_ANON_KEY)
            if (response.first in 200..299) {
                val array = JSONArray(response.second)
                if (array.length() == 0) return@withContext Pair(false, "ID not found.")
                val obj = array.getJSONObject(0)
                val lockoutUntilStr = obj.optString("lockout_until", "")
                if (lockoutUntilStr.isNotBlank() && lockoutUntilStr != "null") {
                    try {
                        val lockoutInstant = Instant.parse(lockoutUntilStr)
                        if (lockoutInstant.isAfter(Instant.now())) {
                            val mins = ChronoUnit.MINUTES.between(Instant.now(), lockoutInstant).coerceAtLeast(1)
                            return@withContext Pair(false, "Account locked. Try again in $mins mins.")
                        }
                    } catch (_: Exception) {}
                }
                val question = obj.optString("security_question", "").ifBlank { getSecurityQuestion(context, cleanStoreId) }
                return@withContext Pair(true, question)
            }
        } catch (_: Exception) {}
        Pair(true, getSecurityQuestion(context, cleanStoreId))
    }

    suspend fun resetPasswordWithSecurityAnswer(
        context: Context,
        storeId: String,
        answer: String,
        newPassword: String
    ): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val cleanStoreId = storeId.trim().uppercase()
        if (cleanStoreId.isBlank()) return@withContext Pair(false, "ID not found.")
        if (newPassword.length < 6) return@withContext Pair(false, "Password must be at least 6 characters.")
        if (answer.isBlank()) return@withContext Pair(false, "Security answer required.")

        try {
            val res = callRpc(
                "verify_and_reset_password",
                JSONObject().apply {
                    put("p_store_id", cleanStoreId)
                    put("p_answer", answer.trim())
                    put("p_new_password", newPassword.trim())
                }
            )
            if (res.first in 200..299) {
                val json = JSONObject(res.second)
                val ok = json.optBoolean("ok", false)
                val msg = json.optString("message", "Password reset response received.")
                if (ok) {
                    clearAuthSession(context) // force fresh sign-in with new password
                }
                return@withContext Pair(ok, msg)
            }
            val errJson = try { JSONObject(res.second) } catch (_: Exception) { null }
            val errMsg = errJson?.optString("message") ?: "Server error while resetting password."
            Pair(false, errMsg)
        } catch (e: Exception) {
            Log.e("Supabase", "RPC reset password error", e)
            Pair(false, "Network error. Please check your internet connection and try again.")
        }
    }

    suspend fun updateSecurityQuestion(
        context: Context,
        email: String,
        newQuestion: String,
        newAnswer: String
    ): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val cleanUser = email.trim().uppercase()
        if (newQuestion.isBlank() || newAnswer.isBlank()) {
            return@withContext Pair(false, "Question and Answer cannot be empty.")
        }
        val token = getAccessToken(context) ?: return@withContext Pair(false, "Sign in required.")
        // Prefer phase 2 RPC if deployed.
        try {
            val rpc = callRpc("update_security_question", JSONObject().apply {
                put("p_question", newQuestion.trim())
                put("p_answer", newAnswer.trim())
            }, token)
            if (rpc.first in 200..299) {
                val obj = JSONObject(rpc.second)
                val ok = obj.optBoolean("ok", false)
                val msg = obj.optString("message", if (ok) "Security question updated." else "Failed to update.")
                if (ok) saveSecurityQuestionAndAnswer(context, cleanUser, newQuestion, newAnswer)
                return@withContext Pair(ok, msg)
            }
        } catch (_: Exception) {}

        // Legacy fallback: keep old behavior for pre-migration projects.
        try {
            val response = getJson("$SUPABASE_URL/rest/v1/merchants?store_id=eq.$cleanUser&select=qa_change_count,qa_change_reset_date", token)
            if (response.first in 200..299) {
                val array = JSONArray(response.second)
                if (array.length() > 0) {
                    val record = array.getJSONObject(0)
                    var count = record.optInt("qa_change_count", 0)
                    val resetDateStr = record.optString("qa_change_reset_date", "")
                    if (resetDateStr.isNotBlank() && resetDateStr != "null") {
                        val resetDate = try { java.time.OffsetDateTime.parse(resetDateStr).toInstant() } catch(_: Exception) { Instant.now() }
                        if (ChronoUnit.DAYS.between(resetDate, Instant.now()) >= 30) count = 0
                    }
                    if (count >= 3) return@withContext Pair(false, "Limit Reached: You can only change security question 3 times a month.")
                    val newCount = count + 1
                    val updateRes = patchJsonWithHeader(
                        "$SUPABASE_URL/rest/v1/merchants?store_id=eq.$cleanUser",
                        JSONObject().apply {
                            put("security_question", newQuestion.trim())
                            put("security_answer", newAnswer.trim().lowercase())
                            put("qa_change_count", newCount)
                            put("qa_change_reset_date", Instant.now().toString())
                        },
                        token
                    )
                    if (updateRes.first in 200..299) {
                        saveSecurityQuestionAndAnswer(context, cleanUser, newQuestion, newAnswer)
                        return@withContext Pair(true, "Security question updated! ($newCount/3 used this month)")
                    }
                }
            }
            Pair(false, "Failed to update. Try again.")
        } catch (e: Exception) {
            Log.e("Supabase", "Error updating security question", e)
            Pair(false, "Network error. Check internet.")
        }
    }

    // SILENT CLOUD SYNC METHODS (Offline-First)
    // Master catalog rows are immutable and bundled in the APK. The only
    // medicine-related cloud write is the per-store stock overlay in
    // store_stock, queued by queueBatch()/queueBatchDelete() below.

    suspend fun syncInvoiceToCloud(context: Context, invoice: SalesInvoiceEntity, items: List<SalesItemEntity>) = withContext(Dispatchers.IO) {
        val storeId = getLoggedInAccountIdentifier(context) ?: return@withContext
        val token = getAccessToken(context) ?: return@withContext
        try {
            val invoiceJson = JSONObject().apply {
                put("store_id", storeId)
                put("local_id", invoice.id)
                put("invoice_number", invoice.invoiceNumber)
                put("customer_name", invoice.customerName)
                put("customer_phone", invoice.customerPhone)
                put("doctor_name", invoice.doctorName)
                put("doctor_reg_no", invoice.doctorRegNo)
                put("rx_number", invoice.rxNumber)
                put("sub_total", invoice.subTotal)
                put("discount_amount", invoice.discountAmount)
                put("tax_amount", invoice.taxAmount)
                put("grand_total", invoice.grandTotal)
                put("amount_paid", invoice.amountPaid)
                put("payment_mode", invoice.paymentMode)
                put("is_pending", invoice.isPending)
                put("timestamp", invoice.timestamp)
            }
            postJsonWithHeader(
                "$SUPABASE_URL/rest/v1/cloud_sales_invoices",
                invoiceJson,
                token,
                "Prefer", "resolution=merge-duplicates"
            )

            items.forEach { item ->
                val itemJson = JSONObject().apply {
                    put("store_id", storeId)
                    put("local_id", item.id)
                    put("invoice_local_id", item.invoiceId)
                    put("medicine_name", item.medicineName)
                    put("batch_number", item.batchNumber)
                    put("quantity", item.quantity)
                    put("unit_price", item.unitPrice)
                    put("purchase_price", item.purchasePrice)
                    put("total_price", item.totalPrice)
                }
                postJsonWithHeader(
                    "$SUPABASE_URL/rest/v1/cloud_sales_items",
                    itemJson,
                    token,
                    "Prefer", "resolution=merge-duplicates"
                )
            }
        } catch (e: Exception) {
            Log.e("SupabaseSync", "Error syncing invoice to cloud", e)
        }
    }

    suspend fun deleteInvoiceFromCloud(context: Context, localId: Long) = withContext(Dispatchers.IO) {
        val storeId = getLoggedInAccountIdentifier(context) ?: return@withContext
        val token = getAccessToken(context) ?: return@withContext
        try {
            deleteJson("$SUPABASE_URL/rest/v1/cloud_sales_invoices?store_id=eq.$storeId&local_id=eq.$localId", token)
        } catch (e: Exception) {
            Log.e("SupabaseSync", "Error deleting invoice from cloud", e)
        }
    }

    suspend fun syncExpenseToCloud(context: Context, expense: ExpenseEntity) = withContext(Dispatchers.IO) {
        val storeId = getLoggedInAccountIdentifier(context) ?: return@withContext
        val token = getAccessToken(context) ?: return@withContext
        try {
            val json = JSONObject().apply {
                put("store_id", storeId)
                put("local_id", expense.id)
                put("title", expense.title)
                put("category", expense.category)
                put("amount", expense.amount)
                put("date", expense.date)
                put("notes", expense.notes)
            }
            postJsonWithHeader(
                "$SUPABASE_URL/rest/v1/cloud_expenses",
                json,
                token,
                "Prefer", "resolution=merge-duplicates"
            )
        } catch (e: Exception) {
            Log.e("SupabaseSync", "Error syncing expense to cloud", e)
        }
    }

    suspend fun deleteExpenseFromCloud(context: Context, localId: Long) = withContext(Dispatchers.IO) {
        val storeId = getLoggedInAccountIdentifier(context) ?: return@withContext
        val token = getAccessToken(context) ?: return@withContext
        try {
            deleteJson("$SUPABASE_URL/rest/v1/cloud_expenses?store_id=eq.$storeId&local_id=eq.$localId", token)
        } catch (e: Exception) {
            Log.e("SupabaseSync", "Error deleting expense from cloud", e)
        }
    }

    suspend fun pullAndRestoreCloudData(
        context: Context,
        medicineDao: MedicineDao,
        salesDao: SalesDao,
        expenseDao: ExpenseDao,
        customCatalogItemDao: CustomCatalogItemDao? = null,
        targetStoreId: String? = null
    ) = withContext(Dispatchers.IO) {
        val storeId = targetStoreId?.trim()?.uppercase()
            ?: getLoggedInAccountIdentifier(context)?.uppercase()
            ?: return@withContext
        val token = getAccessToken(context) ?: return@withContext

        try {
            // Custom item definitions must be restored BEFORE stock overlay rows,
            // otherwise their batches have no local medicine row to attach to.
            if (customCatalogItemDao != null) {
                var customRes = getJson("$SUPABASE_URL/rest/v1/custom_catalog_items?store_id=eq.$storeId", token)
                if (customRes.first in 200..299 && JSONArray(customRes.second).length() == 0) {
                    customRes = getJson("$SUPABASE_URL/rest/v1/custom_catalog_items?store_id=eq.${storeId.lowercase()}", token)
                }
                if (customRes.first in 200..299) {
                    val arr = JSONArray(customRes.second)
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val catalogId = obj.optString("catalog_id").trim().uppercase()
                        val name = obj.optString("name").trim()
                        if (catalogId.isBlank() || name.isBlank()) continue
                        val unit = obj.optString("unit").trim().ifBlank { "Strip (10 pills)" }
                        val company = obj.optString("company").trim()
                        val category = obj.optString("category").trim().ifBlank { "Medicine" }
                        val existingMedicine = medicineDao.getByCatalogId(catalogId)?.medicine
                        if (existingMedicine == null) {
                            medicineDao.insertMedicine(
                                MedicineEntity(
                                    catalogId = catalogId,
                                    name = name,
                                    company = company,
                                    category = category,
                                    unit = unit
                                )
                            )
                        } else {
                            medicineDao.updateMedicine(
                                existingMedicine.copy(
                                    name = name,
                                    company = company,
                                    category = category,
                                    unit = unit
                                )
                            )
                        }
                        customCatalogItemDao.upsert(
                            CustomCatalogItemEntity(
                                catalogId = catalogId,
                                name = name,
                                company = company,
                                unit = unit,
                                category = category,
                                lookupKey = obj.optString("lookup_key").trim(),
                                source = obj.optString("source").trim().ifBlank { "manual" },
                                createdAt = obj.optLong("created_at", System.currentTimeMillis()),
                                updatedAt = obj.optLong("updated_at", System.currentTimeMillis())
                            )
                        )
                    }
                }
            }

            var stockRes = getJson("$SUPABASE_URL/rest/v1/store_stock?store_id=eq.$storeId", token)
            if (stockRes.first in 200..299 && JSONArray(stockRes.second).length() == 0) {
                stockRes = getJson("$SUPABASE_URL/rest/v1/store_stock?store_id=eq.${storeId.lowercase()}", token)
            }
            if (stockRes.first in 200..299) {
                val arr = JSONArray(stockRes.second)
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val catalogId = obj.optString("catalog_id").trim().uppercase()
                    if (catalogId.isBlank()) continue
                    val medicine = medicineDao.getByCatalogId(catalogId)?.medicine ?: continue
                    val cloudUpdatedAt = obj.optLong("updated_at", 0L)
                    val localId = obj.optLong("local_id", 0L)
                    if (localId > 0L) {
                        val localBatch = medicineDao.getBatchById(localId)
                        if (localBatch != null && localBatch.catalogId == catalogId && localBatch.updatedAt > cloudUpdatedAt) continue
                    }
                    val mrp = obj.optDouble("mrp", 0.0)
                    medicineDao.insertBatch(
                        BatchEntity(
                            id = localId,
                            medicineId = medicine.id,
                            catalogId = catalogId,
                            batchNumber = obj.optString("batch_number", "CATALOG").trim().uppercase(),
                            mfgDate = obj.optString("mfg_date", ""),
                            expiryDate = ExpiryDate.canonicalOrDefault(obj.optString("expiry_date", ExpiryDate.PLACEHOLDER)),
                            purchasePrice = obj.optDouble("purchase_price", 0.0),
                            mrp = mrp,
                            sellingPrice = mrp,
                            stockQuantity = obj.optInt("stock_quantity", 0).coerceAtLeast(0),
                            stocked = obj.optBoolean("stocked", true),
                            updatedAt = cloudUpdatedAt
                        )
                    )
                }
            }

            var invRes = getJson("$SUPABASE_URL/rest/v1/cloud_sales_invoices?store_id=eq.$storeId", token)
            if (invRes.first in 200..299 && JSONArray(invRes.second).length() == 0) {
                invRes = getJson("$SUPABASE_URL/rest/v1/cloud_sales_invoices?store_id=eq.${storeId.lowercase()}", token)
            }
            if (invRes.first in 200..299) {
                val arr = JSONArray(invRes.second)
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val localId = obj.optLong("local_id", 0L)
                    salesDao.insertInvoice(
                        SalesInvoiceEntity(
                            id = if (localId > 0) localId else 0,
                            invoiceNumber = obj.optString("invoice_number"),
                            customerName = obj.optString("customer_name"),
                            customerPhone = obj.optString("customer_phone"),
                            doctorName = obj.optString("doctor_name"),
                            doctorRegNo = obj.optString("doctor_reg_no"),
                            rxNumber = obj.optString("rx_number"),
                            subTotal = obj.optDouble("sub_total", 0.0),
                            discountAmount = obj.optDouble("discount_amount", 0.0),
                            taxAmount = obj.optDouble("tax_amount", 0.0),
                            grandTotal = obj.optDouble("grand_total", 0.0),
                            amountPaid = obj.optDouble("amount_paid", if (obj.optBoolean("is_pending")) 0.0 else obj.optDouble("grand_total", 0.0)),
                            paymentMode = obj.optString("payment_mode", "Cash"),
                            isPending = obj.optBoolean("is_pending"),
                            timestamp = obj.optLong("timestamp")
                        )
                    )
                }
            }

            var itemRes = getJson("$SUPABASE_URL/rest/v1/cloud_sales_items?store_id=eq.$storeId", token)
            if (itemRes.first in 200..299 && JSONArray(itemRes.second).length() == 0) {
                itemRes = getJson("$SUPABASE_URL/rest/v1/cloud_sales_items?store_id=eq.${storeId.lowercase()}", token)
            }
            if (itemRes.first in 200..299) {
                val arr = JSONArray(itemRes.second)
                val itemList = mutableListOf<SalesItemEntity>()
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val localId = obj.optLong("local_id", 0L)
                    itemList.add(
                        SalesItemEntity(
                            id = if (localId > 0) localId else 0,
                            invoiceId = obj.optLong("invoice_local_id", 0L),
                            medicineId = 0,
                            batchId = 0,
                            medicineName = obj.optString("medicine_name"),
                            batchNumber = obj.optString("batch_number"),
                            quantity = obj.optInt("quantity", 1),
                            unitPrice = obj.optDouble("unit_price", 0.0),
                            purchasePrice = obj.optDouble("purchase_price", 0.0),
                            totalPrice = obj.optDouble("total_price", 0.0)
                        )
                    )
                }
                if (itemList.isNotEmpty()) salesDao.insertSalesItems(itemList)
            }

            var expRes = getJson("$SUPABASE_URL/rest/v1/cloud_expenses?store_id=eq.$storeId", token)
            if (expRes.first in 200..299 && JSONArray(expRes.second).length() == 0) {
                expRes = getJson("$SUPABASE_URL/rest/v1/cloud_expenses?store_id=eq.${storeId.lowercase()}", token)
            }
            if (expRes.first in 200..299) {
                val arr = JSONArray(expRes.second)
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val localId = obj.optLong("local_id", 0L)
                    expenseDao.insertExpense(
                        ExpenseEntity(
                            id = if (localId > 0) localId else 0,
                            title = obj.optString("title"),
                            category = obj.optString("category", "General"),
                            amount = obj.optDouble("amount", 0.0),
                            date = obj.optString("date"),
                            notes = obj.optString("notes")
                        )
                    )
                }
            }
        } catch (e: Exception) {
            Log.e("SupabaseSync", "Error restoring cloud data", e)
        }
    }

    suspend fun getTopSellingMedicinesCloud(context: Context, targetStoreId: String? = null): List<Pair<String, Int>> = withContext(Dispatchers.IO) {
        val storeId = targetStoreId?.trim()?.uppercase()
            ?: getLoggedInAccountIdentifier(context)?.uppercase()
            ?: return@withContext emptyList()
        val token = getAccessToken(context) ?: return@withContext emptyList()
        try {
            var response = getJson("$SUPABASE_URL/rest/v1/cloud_sales_items?store_id=eq.$storeId&select=medicine_name,quantity", token)
            if (response.first in 200..299 && JSONArray(response.second).length() == 0) {
                response = getJson("$SUPABASE_URL/rest/v1/cloud_sales_items?store_id=eq.${storeId.lowercase()}&select=medicine_name,quantity", token)
            }
            if (response.first in 200..299) {
                val array = JSONArray(response.second)
                val qtyMap = mutableMapOf<String, Int>()
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val medName = obj.optString("medicine_name", "").trim()
                    val qty = obj.optInt("quantity", 0)
                    if (medName.isNotBlank()) qtyMap[medName] = (qtyMap[medName] ?: 0) + qty
                }
                return@withContext qtyMap.toList().sortedByDescending { it.second }.take(5)
            }
            emptyList()
        } catch (e: Exception) {
            Log.e("SupabaseSync", "Error fetching top selling medicines cloud", e)
            emptyList()
        }
    }

    /** Read-only company-name dictionary for package-label OCR. Never uploads shop data. */
    suspend fun downloadCompanyCatalog(): CompanyCatalogFetch = withContext(Dispatchers.IO) {
        try {
            val response = getJson(
                "$SUPABASE_URL/rest/v1/company_catalog?select=name&is_active=eq.true&order=name.asc&limit=5000",
                SUPABASE_ANON_KEY
            )
            if (response.first !in 200..299) {
                Log.e("CompanyCatalog", "Download failed (${response.first}): ${response.second}")
                return@withContext CompanyCatalogFetch(
                    false,
                    emptyList(),
                    "Company list could not be downloaded (HTTP ${response.first})."
                )
            }
            val array = JSONArray(response.second)
            val names = mutableListOf<String>()
            for (i in 0 until array.length()) {
                val row = array.optJSONObject(i) ?: continue
                val name = row.optString("name").trim()
                if (name.isNotBlank()) names.add(name)
            }
            CompanyCatalogFetch(true, names, "Downloaded ${names.size} company name(s).")
        } catch (e: Exception) {
            Log.e("CompanyCatalog", "Download error", e)
            CompanyCatalogFetch(false, emptyList(), "Company list download failed. Check internet and try again.")
        }
    }

    private fun resolvedBearer(context: Context?): String? =
        context?.let { getAccessToken(it) }?.takeIf { it.isNotBlank() }

    private fun deleteJson(url: String, bearerToken: String? = SUPABASE_ANON_KEY): Pair<Int, String> =
        readResponse(connection(url, "DELETE", bearerToken))

    private fun postJsonWithHeader(
        url: String,
        json: JSONObject,
        bearerToken: String? = SUPABASE_ANON_KEY,
        headerKey: String,
        headerVal: String
    ): Pair<Int, String> {
        val connection = connection(url, "POST", bearerToken).apply {
            doOutput = true
            setRequestProperty(headerKey, headerVal)
        }
        OutputStreamWriter(connection.outputStream).use { it.write(json.toString()) }
        return readResponse(connection)
    }

    private fun patchJsonWithHeader(url: String, json: JSONObject, bearerToken: String? = SUPABASE_ANON_KEY): Pair<Int, String> {
        val connection = connection(url, "PATCH", bearerToken).apply {
            doOutput = true
            setRequestProperty("Prefer", "return=representation")
        }
        OutputStreamWriter(connection.outputStream).use { it.write(json.toString()) }
        return readResponse(connection)
    }

    private fun postJson(url: String, json: JSONObject, bearerToken: String? = SUPABASE_ANON_KEY): Pair<Int, String> {
        val connection = connection(url, "POST", bearerToken).apply { doOutput = true }
        OutputStreamWriter(connection.outputStream).use { it.write(json.toString()) }
        return readResponse(connection)
    }

    private fun getJson(url: String, bearerToken: String? = SUPABASE_ANON_KEY): Pair<Int, String> =
        readResponse(connection(url, "GET", bearerToken))

    private fun connection(url: String, method: String, bearerToken: String?) =
        (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            setRequestProperty("apikey", SUPABASE_ANON_KEY)
            val token = bearerToken?.trim().orEmpty().ifBlank { SUPABASE_ANON_KEY }
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Content-Type", "application/json")
            connectTimeout = 10_000
            readTimeout = 10_000
        }

    suspend fun queueCloudChange(context: Context, table: String, localId: Long, payload: JSONObject? = null, delete: Boolean = false) {
        val storeId = getLoggedInAccountIdentifier(context) ?: return
        val body = JSONObject().apply {
            put("store_id", storeId)
            put("local_id", localId)
            payload?.keys()?.forEach { key -> put(key, payload.opt(key)) }
        }
        AppDatabase.getInstance(context, storeId).pendingSyncDao().insert(
            PendingSyncEntity(storeId = storeId, method = if (delete) "DELETE" else "POST", tableName = table, localId = localId, payload = if (delete) "" else body.toString())
        )
        SyncRetryWorker.schedule(context, storeId)
    }

    /**
     * Phase 1 never uploads master catalog rows. The immutable 3000-row catalog
     * ships in the APK; only this per-store overlay is synced.
     */
    suspend fun queueCustomCatalogItem(context: Context, item: CustomCatalogItemEntity) {
        val catalogId = item.catalogId.trim().uppercase()
        if (catalogId.isBlank() || item.name.trim().isBlank()) return
        queueCloudChange(context, "custom_catalog_items", item.id, JSONObject().apply {
            put("catalog_id", catalogId)
            put("name", item.name.trim())
            put("company", item.company.trim())
            put("unit", item.unit.trim().ifBlank { "Strip (10 pills)" })
            put("category", item.category.trim().ifBlank { "Medicine" })
            put("lookup_key", item.lookupKey.trim())
            put("source", item.source.trim().ifBlank { "manual" })
            put("created_at", item.createdAt)
            put("updated_at", item.updatedAt)
        })
    }

    suspend fun queueBatch(context: Context, batch: BatchEntity) {
        val catalogId = batch.catalogId.trim().uppercase()
        if (!StockSyncRules.shouldQueueOverlay(catalogId, batch.batchNumber, batch.expiryDate)) return
        queueCloudChange(context, "store_stock", batch.id, JSONObject().apply {
            put("catalog_id", catalogId)
            put("batch_number", batch.batchNumber)
            put("mfg_date", batch.mfgDate)
            put("expiry_date", ExpiryDate.canonicalOrDefault(batch.expiryDate))
            put("purchase_price", batch.purchasePrice)
            put("mrp", batch.mrp)
            put("stock_quantity", batch.stockQuantity)
            put("stocked", batch.stocked)
            put("updated_at", batch.updatedAt)
        })
    }

    suspend fun queueBatchDelete(context: Context, batch: BatchEntity) {
        if (!StockSyncRules.shouldQueueOverlay(batch.catalogId, batch.batchNumber, batch.expiryDate)) return
        queueCloudChange(context, "store_stock", batch.id, delete = true)
    }

    suspend fun queueInvoice(context: Context, invoice: SalesInvoiceEntity, items: List<SalesItemEntity>) {
        queueCloudChange(context, "cloud_sales_invoices", invoice.id, JSONObject().apply {
            put("invoice_number", invoice.invoiceNumber); put("customer_name", invoice.customerName); put("customer_phone", invoice.customerPhone); put("doctor_name", invoice.doctorName); put("doctor_reg_no", invoice.doctorRegNo); put("rx_number", invoice.rxNumber); put("sub_total", invoice.subTotal); put("discount_amount", invoice.discountAmount); put("tax_amount", invoice.taxAmount); put("grand_total", invoice.grandTotal); put("amount_paid", invoice.amountPaid); put("payment_mode", invoice.paymentMode); put("is_pending", invoice.isPending); put("timestamp", invoice.timestamp)
        })
        items.forEach { item ->
            queueCloudChange(context, "cloud_sales_items", item.id, JSONObject().apply {
                put("invoice_local_id", item.invoiceId); put("medicine_name", item.medicineName); put("batch_number", item.batchNumber); put("quantity", item.quantity); put("unit_price", item.unitPrice); put("purchase_price", item.purchasePrice); put("total_price", item.totalPrice)
            })
        }
    }

    suspend fun queueExpense(context: Context, expense: ExpenseEntity) = queueCloudChange(context, "cloud_expenses", expense.id, JSONObject().apply {
        put("title", expense.title); put("category", expense.category); put("amount", expense.amount); put("date", expense.date); put("notes", expense.notes)
    })

    /**
     * Feedback is captured on-device only. No remote call is made; when a
     * Supabase feedback table exists, post it through postJson() here.
     */
    fun submitSuggestion(text: String, contact: String = "") {
        Log.d("SupabaseManager", "Feedback captured locally (${text.length} chars${if (contact.isBlank()) "" else ", with contact"})")
    }

    suspend fun sendQueuedSync(context: Context, item: PendingSyncEntity): Boolean = withContext(Dispatchers.IO) {
        try {
            val token = getAccessToken(context) ?: return@withContext false
            val url = if (item.method == "DELETE") {
                "$SUPABASE_URL/rest/v1/${item.tableName}?store_id=eq.${java.net.URLEncoder.encode(item.storeId, "UTF-8")}&local_id=eq.${item.localId}"
            } else "$SUPABASE_URL/rest/v1/${item.tableName}"
            val payload = if (item.payload.isBlank()) JSONObject() else JSONObject(item.payload)
            if (item.tableName == "store_stock" && payload.has("expiry_date")) {
                payload.put("expiry_date", ExpiryDate.canonicalOrDefault(payload.optString("expiry_date")))
            }
            val response = if (item.method == "DELETE") deleteJson(url, token)
            else postJsonWithHeader(url, payload, token, "Prefer", "resolution=merge-duplicates")
            response.first in 200..299
        } catch (e: Exception) {
            Log.w("SupabaseSync", "Queued sync will retry", e)
            false
        }
    }

    private fun readResponse(connection: HttpURLConnection): Pair<Int, String> {
        val code = connection.responseCode
        val body = (if (code in 200..299) connection.inputStream else connection.errorStream)
            ?.bufferedReader()?.readText().orEmpty()
        return Pair(code, body)
    }
}
