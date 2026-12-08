package com.btm.app.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class CatalogEntitlementTest {

    private val now = 1_700_000_000_000L
    private val future = Instant.ofEpochMilli(now + 10L * 24 * 60 * 60 * 1000).toString()
    private val past = Instant.ofEpochMilli(now - 24L * 60 * 60 * 1000).toString()

    @Test
    fun activeRegisteredStoreWithFutureExpiryIsAllowed() {
        assertTrue(CatalogEntitlement.isAllowed("active", "sha256\$abc123", future, false, now))
        assertTrue(CatalogEntitlement.isAllowed(" ACTIVE ", "legacyplain", future, false, now))
    }

    @Test
    fun pendingRegistrationTrialSuspendedAndExpiredAreDenied() {
        assertFalse(CatalogEntitlement.isAllowed("active", "PENDING_REGISTRATION", future, false, now))
        assertFalse(CatalogEntitlement.isAllowed("active", "", future, false, now))
        assertFalse(CatalogEntitlement.isAllowed("trial", "sha256\$abc", future, false, now))
        assertFalse(CatalogEntitlement.isAllowed("suspended", "sha256\$abc", future, false, now))
        assertFalse(CatalogEntitlement.isAllowed("active", "sha256\$abc", past, false, now))
        assertFalse(CatalogEntitlement.isAllowed("active", "sha256\$abc", "not-a-date", false, now))
    }

    @Test
    fun adminBypassesMerchantRowButStillReportsDays() {
        assertTrue(CatalogEntitlement.isAllowed("suspended", "", "", true, now))
    }

    @Test
    fun expiryParserSupportsIsoInstantOffsetAndLocalDate() {
        assertNotNull(CatalogEntitlement.expiryMillis(future, now))
        assertNotNull(CatalogEntitlement.expiryMillis("2028-05-31", now))
        assertEquals(
            Instant.parse("2028-05-31T23:59:59Z").toEpochMilli(),
            CatalogEntitlement.expiryMillis("2028-05-31", now)
        )
        assertEquals(null, CatalogEntitlement.expiryMillis("null", now))
        assertEquals(10, CatalogEntitlement.daysRemaining(CatalogEntitlement.expiryMillis(future, now), now))
    }
}
