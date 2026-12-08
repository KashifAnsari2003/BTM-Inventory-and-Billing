package com.btm.app.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StockSyncRulesTest {

    @Test
    fun placeholderCatalogBatchIsNeverQueued() {
        assertTrue(StockSyncRules.isPlaceholderCatalogBatch("CATALOG", "2099-12"))
        assertTrue(StockSyncRules.isPlaceholderCatalogBatch("catalog", "2099-12-31"))
        assertFalse(StockSyncRules.shouldQueueOverlay("ID1", "CATALOG", "2099-12"))
        assertFalse(StockSyncRules.shouldQueueOverlay("", "BATCH-1", "2028-05-31"))
    }

    @Test
    fun realStoreOverlayIsQueued() {
        assertTrue(StockSyncRules.shouldQueueOverlay("ID1", "6A40317", "2028-05-31"))
    }

    @Test
    fun overlayKeyIsStableAcrossCaseAndWhitespace() {
        assertEquals(
            "ID1|6A40317|2028-05",
            StockSyncRules.overlayKey(" id1 ", " 6a40317 ", " 2028-05-31 ")
        )
    }
}
