package com.btm.app.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ExpiryDateTest {

    @Test
    fun canonicalAcceptsAllSupportedInputs() {
        assertEquals("2028-05", ExpiryDate.canonical("5/28"))
        assertEquals("2028-05", ExpiryDate.canonical("05/2028"))
        assertEquals("2028-05", ExpiryDate.canonical("May 2028"))
        assertEquals("2028-05", ExpiryDate.canonical("2028-05"))
        assertEquals("2028-05", ExpiryDate.canonical("2028-05-31"))
        assertEquals("2099-12", ExpiryDate.canonical(ExpiryDate.LEGACY_PLACEHOLDER))
        assertNull(ExpiryDate.canonical("13/2028"))
        assertNull(ExpiryDate.canonical("not a date"))
    }

    @Test
    fun displayIsAlwaysMonthSlashYear() {
        assertEquals("05/2028", ExpiryDate.display("2028-05"))
        assertEquals("05/2028", ExpiryDate.display("2028-05-31"))
        assertEquals("05/2028", ExpiryDate.display("05/2028"))
        assertEquals("12/2099", ExpiryDate.display(ExpiryDate.PLACEHOLDER))
        assertEquals("12/2099", ExpiryDate.displayOrDefault(null))
    }

    @Test
    fun expiryMonthIsNotExpiredUntilTheFollowingMonth() {
        assertFalse(ExpiryDate.isExpired("2028-05", LocalDate.of(2028, 5, 31)))
        assertTrue(ExpiryDate.isExpired("2028-05", LocalDate.of(2028, 6, 1)))
        assertTrue(ExpiryDate.isExpired("2028-04", LocalDate.of(2028, 5, 1)))
        assertFalse(ExpiryDate.isExpired(ExpiryDate.PLACEHOLDER))
    }
}
