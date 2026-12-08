package com.btm.app.util

import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset

/**
 * Server-verified rules for unlocking the immutable bundled catalog.
 *
 * A cached "active" subscription is not enough: the merchant record must exist,
 * registration must be complete, the plan must be active and its expiry must be
 * in the future. Keeping this as a pure object also makes it unit-testable.
 */
object CatalogEntitlement {
    private const val MS_PER_DAY = 86_400_000L

    fun isRegistered(passwordHash: String?): Boolean {
        val value = passwordHash?.trim().orEmpty()
        return value.isNotBlank() && !value.equals("PENDING_REGISTRATION", ignoreCase = true)
    }

    fun expiryMillis(raw: String?, now: Long = System.currentTimeMillis()): Long? {
        val value = raw?.trim().orEmpty()
        if (value.isBlank() || value.equals("null", ignoreCase = true)) return null
        return try {
            OffsetDateTime.parse(value).toInstant().toEpochMilli()
        } catch (_: Exception) {
            try {
                Instant.parse(value).toEpochMilli()
            } catch (_: Exception) {
                try {
                    LocalDate.parse(value).atTime(23, 59, 59)
                        .atZone(ZoneOffset.UTC).toInstant().toEpochMilli()
                } catch (_: Exception) {
                    null
                }
            }
        }
    }

    fun isAllowed(
        planStatus: String?,
        passwordHash: String?,
        expiryDate: String?,
        admin: Boolean = false,
        now: Long = System.currentTimeMillis()
    ): Boolean {
        if (admin) return true
        if (!isRegistered(passwordHash)) return false
        if (!planStatus?.trim().equals("active", ignoreCase = true)) return false
        val expiry = expiryMillis(expiryDate, now) ?: return false
        return expiry > now
    }

    fun daysRemaining(expiryMillis: Long?, now: Long = System.currentTimeMillis()): Int {
        if (expiryMillis == null) return 0
        val diff = expiryMillis - now
        if (diff <= 0) return 0
        return Math.ceil(diff / MS_PER_DAY.toDouble()).toInt()
    }
}
