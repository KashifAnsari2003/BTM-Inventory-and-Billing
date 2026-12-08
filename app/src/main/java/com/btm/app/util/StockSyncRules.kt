package com.btm.app.util

import com.btm.app.data.BatchEntity

/**
 * Rules for the phase-1 hybrid catalog. The immutable master rows are bundled
 * in the APK; only real per-store batches are synced to store_stock.
 */
object StockSyncRules {
    const val PLACEHOLDER_BATCH = "CATALOG"
    const val PLACEHOLDER_EXPIRY = ExpiryDate.PLACEHOLDER

    fun isPlaceholderCatalogBatch(batchNumber: String, expiryDate: String): Boolean {
        if (!batchNumber.trim().equals(PLACEHOLDER_BATCH, ignoreCase = true)) return false
        val cleanExpiry = expiryDate.trim()
        return cleanExpiry == PLACEHOLDER_EXPIRY ||
            cleanExpiry == ExpiryDate.LEGACY_PLACEHOLDER
    }

    /**
     * True when a batch is the zero-stock placeholder created by the bundled
     * catalog import. Such items exist in the catalog but were never stocked by
     * this shop, so they must not trigger low-stock or reorder alerts.
     */
    fun isPlaceholder(batch: BatchEntity): Boolean =
        isPlaceholderCatalogBatch(batch.batchNumber, batch.expiryDate)

    /** True for catalog placeholders and imported/custom batches not yet stocked. */
    fun isUnstocked(batch: BatchEntity): Boolean = !batch.stocked || isPlaceholder(batch)

    /** True when the shop has at least one actually stocked, non-placeholder batch. */
    fun hasTrackedStock(batches: List<BatchEntity>): Boolean =
        batches.any { !isUnstocked(it) }

    /** Total single-pill stock from actually stocked batches only. */
    fun trackedStockPills(batches: List<BatchEntity>): Int =
        batches.asSequence().filterNot { isUnstocked(it) }.sumOf { it.stockQuantity }

    fun shouldQueueOverlay(catalogId: String, batchNumber: String, expiryDate: String): Boolean =
        catalogId.trim().isNotBlank() && !isPlaceholderCatalogBatch(batchNumber, expiryDate)

    fun overlayKey(catalogId: String, batchNumber: String, expiryDate: String): String {
        val cleanExpiry = ExpiryDate.canonical(expiryDate) ?: expiryDate.trim()
        return "${catalogId.trim().uppercase()}|${batchNumber.trim().uppercase()}|$cleanExpiry"
    }
}
