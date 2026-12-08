package com.btm.app.util

import java.time.LocalDate
import java.time.YearMonth

/**
 * Medicine expiry is a month/year, never a specific day.
 *
 * - Stored canonical form: YYYY-MM
 * - User-facing form: MM/YYYY
 *
 * Legacy YYYY-MM-DD values are accepted and normalized by dropping the day.
 */
object ExpiryDate {
    const val PLACEHOLDER = "2099-12"
    const val LEGACY_PLACEHOLDER = "2099-12-31"
    const val PLACEHOLDER_DISPLAY = "12/2099"

    private val NUMERIC_RE = Regex("""^(\d{1,4})[/\-.](\d{1,4})(?:[/\-.](\d{1,4}))?$""")
    private val MONTH_NAME_RE = Regex(
        """(?i)\b(jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec|january|february|march|april|june|july|august|september|october|november|december)\b[^\d]{0,6}(\d{2,4})\b"""
    )
    private val MONTHS = mapOf(
        "jan" to 1, "january" to 1,
        "feb" to 2, "february" to 2,
        "mar" to 3, "march" to 3,
        "apr" to 4, "april" to 4,
        "may" to 5,
        "jun" to 6, "june" to 6,
        "jul" to 7, "july" to 7,
        "aug" to 8, "august" to 8,
        "sep" to 9, "sept" to 9, "september" to 9,
        "oct" to 10, "october" to 10,
        "nov" to 11, "november" to 11,
        "dec" to 12, "december" to 12
    )

    /** Returns the canonical YYYY-MM value, or null when the input is invalid. */
    fun canonical(raw: String?): String? {
        val text = raw?.trim().orEmpty()
        if (text.isEmpty()) return null

        NUMERIC_RE.matchEntire(text)?.let { match ->
            val first = match.groupValues[1]
            val second = match.groupValues[2]
            val third = match.groupValues[3]

            // Legacy/full form: YYYY-MM-DD or YYYY/MM/DD. Day is discarded.
            if (third.isNotEmpty()) {
                if (first.length == 4) return format(first.toIntOrNull(), second.toIntOrNull())
                return null
            }

            // Year-first form: YYYY-MM or YYYY/MM.
            if (first.length == 4) return format(first.toIntOrNull(), second.toIntOrNull())

            // Month-first form: M/YYYY, MM/YY, MM.YY, M-YYYY.
            val month = first.toIntOrNull() ?: return null
            val year = expandYear(second) ?: return null
            return format(year, month)
        }

        MONTH_NAME_RE.find(text)?.let { match ->
            val month = MONTHS[match.groupValues[1].lowercase()] ?: return null
            val year = expandYear(match.groupValues[2]) ?: return null
            return format(year, month)
        }

        return null
    }

    fun canonicalOrDefault(raw: String?, fallback: String = PLACEHOLDER): String =
        canonical(raw) ?: fallback

    /** Returns MM/YYYY for display/editing, or null when the input is invalid. */
    fun display(raw: String?): String? {
        val value = canonical(raw) ?: return null
        val parts = value.split("-")
        return "%02d/%04d".format(parts[1].toInt(), parts[0].toInt())
    }

    fun displayOrDefault(raw: String?, fallback: String = PLACEHOLDER_DISPLAY): String =
        display(raw) ?: fallback

    fun defaultCanonical(today: LocalDate = LocalDate.now()): String {
        val target = today.plusYears(1)
        return "%04d-%02d".format(target.year, target.monthValue)
    }

    fun defaultDisplay(today: LocalDate = LocalDate.now()): String =
        displayOrDefault(defaultCanonical(today))

    /** No day is stored: a month is expired only after the entire month is over. */
    fun isExpired(raw: String?, today: LocalDate = LocalDate.now()): Boolean {
        val value = canonical(raw) ?: return true
        val parts = value.split("-")
        val expiryMonth = YearMonth.of(parts[0].toInt(), parts[1].toInt())
        return expiryMonth.isBefore(YearMonth.from(today))
    }

    fun isExpiringSoon(
        raw: String?,
        daysThreshold: Long = 60,
        today: LocalDate = LocalDate.now()
    ): Boolean {
        val value = canonical(raw) ?: return false
        val parts = value.split("-")
        val expiryMonth = YearMonth.of(parts[0].toInt(), parts[1].toInt())
        val currentMonth = YearMonth.from(today)
        val thresholdMonth = YearMonth.from(today.plusDays(daysThreshold))
        return expiryMonth >= currentMonth && expiryMonth <= thresholdMonth
    }

    private fun expandYear(raw: String): Int? {
        val year = raw.toIntOrNull() ?: return null
        val resolved = when (raw.length) {
            2 -> if (year <= 30) 2000 + year else 1900 + year
            4 -> year
            else -> return null
        }
        return if (resolved in 1900..2100) resolved else null
    }

    private fun format(year: Int?, month: Int?): String? {
        if (year == null || month == null || year !in 1900..2100 || month !in 1..12) return null
        return "%04d-%02d".format(year, month)
    }
}
