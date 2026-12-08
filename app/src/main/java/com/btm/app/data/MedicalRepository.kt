package com.btm.app.data

import android.content.Context
import androidx.room.withTransaction
import com.btm.app.util.ExpiryDate
import com.btm.app.util.ScheduleUtils
import com.btm.app.util.StockSyncRules
import com.btm.app.util.StockUtils
import kotlinx.coroutines.flow.Flow
import java.time.LocalDate

class MedicalRepository(
    private val medicineDao: MedicineDao,
    private val salesDao: SalesDao,
    private val expenseDao: ExpenseDao,
    private val database: AppDatabase,
    private val settings: SettingsDataStore,
    private val context: Context,
    private val customCatalogItemDao: CustomCatalogItemDao? = null
) {
    // MEDICINES & BATCHES
    fun getAllMedicinesFlow(): Flow<List<MedicineWithBatches>> = medicineDao.getAllMedicinesWithBatchesFlow()
    suspend fun getAllMedicinesWithBatches(): List<MedicineWithBatches> = medicineDao.getAllMedicinesWithBatches()
    fun searchMedicinesFlow(query: String): Flow<List<MedicineWithBatches>> = medicineDao.searchMedicinesWithBatchesFlow(query)
    fun getMedicineWithBatchesFlow(id: Long): Flow<MedicineWithBatches?> = medicineDao.getMedicineWithBatchesFlow(id)
    suspend fun getMedicineWithBatches(id: Long): MedicineWithBatches? = medicineDao.getMedicineWithBatches(id)
    suspend fun getByBarcode(barcode: String): MedicineWithBatches? = medicineDao.getByBarcode(barcode)
    suspend fun getByCatalogId(catalogId: String): MedicineWithBatches? =
        medicineDao.getByCatalogId(catalogId.trim().uppercase())

    suspend fun getByCatalogTriple(name: String, company: String, unit: String): MedicineWithBatches? {
        val existing = medicineDao.getByCatalogTriple(name.trim(), company.trim(), unit.trim())
        if (existing != null) return existing
        val custom = customCatalogItemDao?.getByTriple(name, company, unit) ?: return null
        return MedicineWithBatches(
            medicine = MedicineEntity(
                id = 0,
                catalogId = custom.catalogId,
                name = custom.name,
                company = custom.company,
                unit = custom.unit,
                category = custom.category
            ),
            batches = emptyList()
        )
    }

    suspend fun getCatalogCount(): Int = medicineDao.getMedicineCount()

    suspend fun getCustomCatalogItems(): List<CustomCatalogItemEntity> =
        customCatalogItemDao?.getAll() ?: emptyList()

    suspend fun addCustomMedicine(
        name: String,
        company: String,
        unit: String,
        category: String = "Medicine",
        lookupKey: String = ""
    ): String {
        val normalizedName = name.trim()
        val normalizedCompany = company.trim()
        val normalizedUnit = unit.trim().ifEmpty { "Strip (10 pills)" }
        require(normalizedName.isNotBlank()) { "Medicine name is required" }

        // Bundled master wins. A manual entry that names an existing catalog row
        // must reuse that catalog_id instead of creating a per-store duplicate.
        val bundled = medicineDao.getByCatalogTriple(normalizedName, normalizedCompany, normalizedUnit)
        if (bundled != null) return bundled.medicine.catalogId

        val catalogId = com.btm.app.util.CatalogId.forTriple(normalizedName, normalizedCompany, normalizedUnit)
        val existingCustom = customCatalogItemDao?.getByCatalogId(catalogId)
        if (existingCustom != null) return existingCustom.catalogId

        val now = System.currentTimeMillis()
        val entity = CustomCatalogItemEntity(
            catalogId = catalogId,
            name = normalizedName,
            company = normalizedCompany,
            unit = normalizedUnit,
            category = category.trim().ifEmpty { "Medicine" },
            lookupKey = lookupKey.trim(),
            source = "manual",
            createdAt = now,
            updatedAt = now
        )
        val localId = customCatalogItemDao?.upsert(entity) ?: 0L
        if (localId > 0L) SupabaseManager.queueCustomCatalogItem(context, entity.copy(id = localId))
        return catalogId
    }
    suspend fun getBatchByOverlayKey(catalogId: String, batchNumber: String, expiryDate: String): BatchEntity? =
        medicineDao.getBatchByOverlayKey(
            catalogId.trim().uppercase(),
            batchNumber.trim().uppercase(),
            ExpiryDate.canonicalOrDefault(expiryDate)
        )

    /** Applies per-store cloud stock to the immutable catalog after a catalog unlock/import. */
    suspend fun restoreCloudOverlay() {
        SupabaseManager.pullAndRestoreCloudData(
            context = context,
            medicineDao = medicineDao,
            salesDao = salesDao,
            expenseDao = expenseDao,
            customCatalogItemDao = customCatalogItemDao
        )
    }

    suspend fun addMedicine(
        name: String,
        genericName: String = "",
        company: String = "",
        category: String = "General",
        unit: String = "Strip",
        rackLocation: String = "",
        barcode: String = "",
        minStockLevel: Int = 10,
        isPrescriptionRequired: Boolean = false,
        scheduleType: String = "General",
        isDivisible: Boolean = false,
        pillsPerStrip: Int? = null,
        stripsPerBox: Int? = null,
        packFormatRaw: String = "",
        catalogId: String = ""
    ): Long {
        val entity = MedicineEntity(
            catalogId = catalogId.trim().uppercase(),
            name = name.trim(),
            genericName = genericName.trim(),
            company = company.trim(),
            category = category.trim().ifEmpty { "General" },
            unit = unit.trim().ifEmpty { "Strip" },
            rackLocation = rackLocation.trim(),
            barcode = barcode.trim(),
            minStockLevel = minStockLevel.coerceAtLeast(0),
            isPrescriptionRequired = isPrescriptionRequired,
            scheduleType = ScheduleUtils.serialize(ScheduleUtils.parse(scheduleType)),
            isDivisible = isDivisible,
            pillsPerStrip = pillsPerStrip,
            stripsPerBox = stripsPerBox,
            packFormatRaw = packFormatRaw.trim()
        )
        val localId = medicineDao.insertMedicine(entity)
        val savedEntity = entity.copy(id = localId)

        // The master catalog is immutable and never leaves the phone. Only
        // per-store stock batches are synced.
        return localId
    }

    suspend fun updateMedicine(medicine: MedicineEntity) {
        val updated = medicine.copy(
            scheduleType = ScheduleUtils.serialize(ScheduleUtils.parse(medicine.scheduleType)),
            updatedAt = System.currentTimeMillis()
        )
        medicineDao.updateMedicine(updated)
        // Catalog definitions are bundled in the APK; never upload edits.
    }

    suspend fun deleteMedicine(id: Long) {
        // Catalog rows are immutable and hidden from deletion in phase 1.
        medicineDao.deleteMedicineById(id)
    }

    /** Adds a per-store custom medicine as a catalog-backed local row, optionally with an unstocked batch. */
    suspend fun addCustomMedicineWithBatch(
        name: String,
        company: String,
        unit: String,
        batchNumber: String,
        expiryDate: String,
        mrp: Double,
        cost: Double,
        category: String = "Medicine",
        lookupKey: String = ""
    ): Long {
        val catalogId = addCustomMedicine(name, company, unit, category, lookupKey)
        val existingMedicine = getByCatalogId(catalogId)
        val medicineId = existingMedicine?.medicine?.id ?: addMedicine(
            name = name,
            company = company,
            category = category,
            unit = unit,
            catalogId = catalogId
        )
        val existingBatch = getBatchByOverlayKey(catalogId, batchNumber, expiryDate)
        if (existingBatch != null) return existingBatch.id
        return addBatch(
            medicineId = medicineId,
            catalogId = catalogId,
            batchNumber = batchNumber,
            expiryDate = expiryDate,
            purchasePrice = cost,
            mrp = mrp,
            stockQuantity = 0,
            stocked = false,
            queueCloud = true
        )
    }

    suspend fun addBatch(
        medicineId: Long,
        batchNumber: String,
        mfgDate: String = "",
        expiryDate: String,
        purchasePrice: Double = 0.0,
        mrp: Double = 0.0,
        stockQuantity: Int = 0,
        stocked: Boolean = true,
        catalogId: String = "",
        queueCloud: Boolean = true
    ): Long {
        val resolvedCatalogId = catalogId.trim().uppercase().ifBlank {
            medicineDao.getMedicineWithBatches(medicineId)?.medicine?.catalogId.orEmpty()
        }
        val entity = BatchEntity(
            medicineId = medicineId,
            catalogId = resolvedCatalogId,
            batchNumber = batchNumber.trim().uppercase(),
            mfgDate = mfgDate.trim(),
            expiryDate = ExpiryDate.canonicalOrDefault(expiryDate),
            purchasePrice = purchasePrice.coerceAtLeast(0.0),
            mrp = mrp.coerceAtLeast(0.0),
            // Preserve the legacy column for existing databases, but use MRP as the POS price.
            sellingPrice = mrp.coerceAtLeast(0.0),
            stockQuantity = stockQuantity.coerceAtLeast(0),
            stocked = stocked && stockQuantity > 0
        )
        val localId = medicineDao.insertBatch(entity)
        val savedBatch = entity.copy(id = localId)

        if (queueCloud && StockSyncRules.shouldQueueOverlay(
                resolvedCatalogId,
                savedBatch.batchNumber,
                savedBatch.expiryDate
            )
        ) {
            SupabaseManager.queueBatch(context, savedBatch)
        }

        return localId
    }

    suspend fun updateBatch(batch: BatchEntity) {
        val updated = batch.copy(
            expiryDate = ExpiryDate.canonicalOrDefault(batch.expiryDate),
            stocked = batch.stocked || batch.stockQuantity > 0,
            updatedAt = System.currentTimeMillis()
        )
        medicineDao.updateBatch(updated)

        // Silent Background Cloud Push
        SupabaseManager.queueBatch(context, updated)
    }

    suspend fun updateBatchStock(batchId: Long, newStock: Int) {
        val updatedAt = System.currentTimeMillis()
        medicineDao.updateBatchStock(batchId, newStock, updatedAt)
        val updatedBatch = medicineDao.getBatchById(batchId)
        if (updatedBatch != null) SupabaseManager.queueBatch(context, updatedBatch)
    }

    suspend fun deleteBatch(batch: BatchEntity) {
        medicineDao.deleteBatch(batch)
        SupabaseManager.queueBatchDelete(context, batch)
    }

    // SALES & POS BILLING
    fun getAllSalesInvoicesFlow(): Flow<List<SalesInvoiceWithItems>> = salesDao.getAllInvoicesWithItemsFlow()

    suspend fun getAllInvoicesWithItems(): List<SalesInvoiceWithItems> = salesDao.getAllInvoicesWithItems()

    suspend fun completeSale(
        invoiceNumber: String,
        customerName: String = "Walk-in Customer",
        customerPhone: String = "",
        doctorName: String = "",
        doctorRegNo: String = "",
        rxNumber: String = "",
        subTotal: Double,
        discountAmount: Double = 0.0,
        taxAmount: Double = 0.0,
        grandTotal: Double,
        paymentMode: String = "Cash",
        isPending: Boolean = false,
        items: List<CartItem>
    ): Long {
        val invoice = SalesInvoiceEntity(
            invoiceNumber = invoiceNumber,
            customerName = customerName.trim().ifEmpty { "Walk-in Customer" },
            customerPhone = customerPhone.trim(),
            doctorName = doctorName.trim(),
            doctorRegNo = doctorRegNo.trim(),
            rxNumber = rxNumber.trim(),
            subTotal = subTotal,
            discountAmount = discountAmount,
            taxAmount = taxAmount,
            grandTotal = grandTotal,
            amountPaid = if (isPending) 0.0 else grandTotal,
            paymentMode = paymentMode,
            isPending = isPending,
            timestamp = System.currentTimeMillis()
        )

        val result = database.withTransaction {
            val invoiceId = salesDao.insertInvoice(invoice)
            val updatedBatches = mutableListOf<BatchEntity>()

            val salesItems = items.map { cart ->
                // Re-read inside the transaction: the cart snapshot can be stale.
                val currentBatch = medicineDao.getBatchById(cart.batch.id)
                    ?: throw IllegalStateException("Batch ${cart.batch.batchNumber} no longer exists")

                // Bottles, tubes, sachets and packs are whole-unit items: never
                // multiply their sale quantity by a stale pills-per-strip value.
                val pillsPerStrip = if (StockUtils.isStripBased(cart.medicine.unit)) {
                    (cart.medicine.pillsPerStrip ?: StockUtils.parsePiecesPerPack(cart.medicine.unit)).coerceAtLeast(1)
                } else 1

                // Long math prevents a huge quantity from overflowing into a negative
                // deduction, which would otherwise increase stock.
                val pillsToDeduct = if (cart.isLoose) {
                    cart.quantity.toLong()
                } else {
                    cart.quantity.toLong() * pillsPerStrip.toLong()
                }
                if (pillsToDeduct <= 0L) {
                    throw IllegalStateException("Invalid sale quantity for ${cart.medicine.name}")
                }
                if (pillsToDeduct > currentBatch.stockQuantity.toLong()) {
                    throw IllegalStateException("Insufficient stock in batch ${currentBatch.batchNumber}")
                }

                // stockQuantity is ALWAYS stored in single pills/pieces, never in strips.
                val newStock = currentBatch.stockQuantity - pillsToDeduct.toInt()
                val updatedAt = System.currentTimeMillis()
                medicineDao.updateBatchStock(cart.batch.id, newStock, updatedAt)
                val updatedBatch = currentBatch.copy(stockQuantity = newStock, updatedAt = updatedAt)
                updatedBatches.add(updatedBatch)

                // purchasePrice in a batch is per strip/container. A loose-pill sale
                // consumes only that fraction of the strip, so COGS must be proportional.
                val unitCost = if (cart.isLoose && pillsPerStrip > 1) {
                    currentBatch.purchasePrice / pillsPerStrip
                } else {
                    currentBatch.purchasePrice
                }

                SalesItemEntity(
                    invoiceId = invoiceId,
                    medicineId = cart.medicine.id,
                    batchId = cart.batch.id,
                    medicineName = cart.medicine.name,
                    batchNumber = cart.batch.batchNumber,
                    quantity = cart.quantity,
                    unitPrice = cart.unitPrice,
                    purchasePrice = unitCost,
                    totalPrice = cart.totalPrice,
                    soldUnitLabel = StockUtils.saleUnitLabel(cart.medicine.unit, cart.quantity, cart.isLoose)
                )
            }

            val itemIds = salesDao.insertSalesItems(salesItems)
            val persistedSalesItems = salesItems.mapIndexed { index, item -> item.copy(id = itemIds[index]) }
            Triple(invoiceId, persistedSalesItems, updatedBatches.toList())
        }

        // Silent Background Cloud Push (after the DB transaction commits)
        result.third.forEach { updatedBatch -> SupabaseManager.queueBatch(context, updatedBatch) }
        SupabaseManager.queueInvoice(context, invoice.copy(id = result.first), result.second)

        return result.first
    }

    suspend fun deleteInvoice(invoice: SalesInvoiceEntity) {
        salesDao.deleteInvoice(invoice)

        // Silent Background Cloud Push
        SupabaseManager.queueCloudChange(context, "cloud_sales_invoices", invoice.id, delete = true)
    }

    suspend fun recordInvoicePayment(invoice: SalesInvoiceEntity, amount: Double, mode: String): Boolean {
        val balance = (invoice.grandTotal - invoice.amountPaid).coerceAtLeast(0.0)
        if (amount <= 0.0 || amount > balance + 0.005) return false
        val newPaid = (invoice.amountPaid + amount).coerceAtMost(invoice.grandTotal)
        val isStillPending = newPaid + 0.005 < invoice.grandTotal
        val updated = invoice.copy(
            amountPaid = newPaid,
            isPending = isStillPending,
            paymentMode = if (isStillPending) "Credit / Udhar" else mode
        )
        salesDao.updateInvoice(updated)
        SupabaseManager.queueInvoice(context, updated, emptyList())
        return true
    }

    // EXPENSES
    fun getAllExpensesFlow(): Flow<List<ExpenseEntity>> = expenseDao.getAllExpensesFlow()

    suspend fun getAllExpenses(): List<ExpenseEntity> = expenseDao.getAllExpenses()

    suspend fun addExpense(
        title: String,
        category: String = "General",
        amount: Double,
        date: String = LocalDate.now().toString(),
        notes: String = ""
    ): Long {
        val expense = ExpenseEntity(
            title = title.trim(),
            category = category.trim().ifEmpty { "General" },
            amount = amount.coerceAtLeast(0.0),
            date = date,
            notes = notes.trim()
        )
        val localId = expenseDao.insertExpense(expense)
        val savedExpense = expense.copy(id = localId)

        // Silent Background Cloud Push
        SupabaseManager.queueExpense(context, savedExpense)

        return localId
    }

    suspend fun deleteExpense(expense: ExpenseEntity) {
        expenseDao.deleteExpense(expense)

        // Silent Background Cloud Push
        SupabaseManager.queueCloudChange(context, "cloud_expenses", expense.id, delete = true)
    }

    /**
     * Merges a full JSON backup into this account's database. Existing rows are matched by
     * barcode/name, invoice number and expense identity so restoring twice never duplicates data.
     */
    suspend fun restoreBackup(
        medicines: List<Pair<MedicineEntity, List<BatchEntity>>>,
        invoices: List<Pair<SalesInvoiceEntity, List<SalesItemEntity>>>,
        expenses: List<ExpenseEntity>
    ): Int {
        val queuedBatches = mutableListOf<BatchEntity>()
        val queuedInvoices = mutableListOf<Pair<SalesInvoiceEntity, List<SalesItemEntity>>>()
        val queuedExpenses = mutableListOf<ExpenseEntity>()

        val restored = database.withTransaction {
            var count = 0
            val now = System.currentTimeMillis()

            // Phase 1 has no custom medicines. A backup row is only usable when
            // it carries the immutable catalog identity (or an exact catalog
            // name/company/unit triple from an older export).
            val byCatalogId = mutableMapOf<String, Long>()
            val byTriple = mutableMapOf<Triple<String, String, String>, Long>()
            medicineDao.getAllMedicinesWithBatches().forEach { existing ->
                val catalogId = existing.medicine.catalogId.trim().uppercase()
                if (catalogId.isNotBlank()) byCatalogId.putIfAbsent(catalogId, existing.medicine.id)
                val triple = tripleKey(
                    existing.medicine.name,
                    existing.medicine.company,
                    existing.medicine.unit
                )
                if (triple.first.isNotBlank()) byTriple.putIfAbsent(triple, existing.medicine.id)
            }

            medicines.forEach { (medicine, batches) ->
                val catalogId = medicine.catalogId.trim().uppercase()
                val triple = tripleKey(medicine.name, medicine.company, medicine.unit)
                if (catalogId.isBlank() && !byTriple.containsKey(triple)) return@forEach

                var medicineId = byCatalogId[catalogId] ?: byTriple[triple]
                if (medicineId == null) {
                    val toInsert = medicine.copy(
                        id = 0,
                        catalogId = catalogId,
                        name = medicine.name.trim(),
                        barcode = medicine.barcode.trim(),
                        scheduleType = ScheduleUtils.serialize(ScheduleUtils.parse(medicine.scheduleType)),
                        createdAt = now,
                        updatedAt = now
                    )
                    medicineId = medicineDao.insertMedicine(toInsert)
                }
                if (catalogId.isNotBlank()) byCatalogId.putIfAbsent(catalogId, medicineId)
                if (triple.first.isNotBlank()) byTriple.putIfAbsent(triple, medicineId)

                batches.forEach { batch ->
                    val cleanBatch = batch.batchNumber.trim().uppercase()
                    val cleanExpiry = ExpiryDate.canonicalOrDefault(batch.expiryDate)
                    if (cleanBatch.isBlank() || cleanExpiry.isBlank()) return@forEach

                    val resolvedCatalogId = catalogId.ifBlank {
                        medicineDao.getMedicineWithBatches(medicineId)?.medicine?.catalogId.orEmpty()
                    }
                    val existingBatch = if (resolvedCatalogId.isNotBlank()) {
                        medicineDao.getBatchByOverlayKey(resolvedCatalogId, cleanBatch, cleanExpiry)
                    } else null

                    val toSave = if (existingBatch == null) {
                        batch.copy(
                            id = 0,
                            medicineId = medicineId,
                            catalogId = resolvedCatalogId,
                            batchNumber = cleanBatch,
                            expiryDate = cleanExpiry,
                            purchasePrice = batch.purchasePrice.coerceAtLeast(0.0),
                            mrp = batch.mrp.coerceAtLeast(0.0),
                            sellingPrice = batch.mrp.coerceAtLeast(0.0),
                            stockQuantity = batch.stockQuantity.coerceAtLeast(0),
                            createdAt = now,
                            updatedAt = now
                        )
                    } else {
                        existingBatch.copy(
                            purchasePrice = batch.purchasePrice.coerceAtLeast(0.0),
                            mrp = batch.mrp.coerceAtLeast(0.0),
                            sellingPrice = batch.mrp.coerceAtLeast(0.0),
                            stockQuantity = batch.stockQuantity.coerceAtLeast(0),
                            updatedAt = now
                        )
                    }

                    if (existingBatch == null) {
                        toSave.copy(id = medicineDao.insertBatch(toSave))
                    } else {
                        medicineDao.updateBatch(toSave)
                        toSave
                    }.let { saved ->
                        if (saved.catalogId.isNotBlank()) queuedBatches.add(saved)
                        count++
                    }
                }
            }

            val existingInvoiceNumbers = salesDao.getAllInvoicesWithItems()
                .map { it.invoice.invoiceNumber.trim().uppercase() }
                .toMutableSet()
            invoices.forEach { (invoice, items) ->
                val invoiceKey = invoice.invoiceNumber.trim().uppercase()
                if (!existingInvoiceNumbers.add(invoiceKey)) return@forEach
                val newInvoiceId = salesDao.insertInvoice(invoice.copy(id = 0))
                val newItems = items.map { it.copy(id = 0, invoiceId = newInvoiceId) }
                val itemIds = salesDao.insertSalesItems(newItems)
                val savedItems = newItems.mapIndexed { index, item -> item.copy(id = itemIds[index]) }
                queuedInvoices.add(invoice.copy(id = newInvoiceId) to savedItems)
                count++
            }

            val existingExpenses = expenseDao.getAllExpenses().toMutableList()
            expenses.forEach { expense ->
                val duplicate = existingExpenses.any { existing ->
                    existing.date == expense.date &&
                        existing.title.equals(expense.title, ignoreCase = true) &&
                        existing.category.equals(expense.category, ignoreCase = true) &&
                        kotlin.math.abs(existing.amount - expense.amount) < 0.01
                }
                if (!duplicate) {
                    val toInsert = expense.copy(id = 0, createdAt = now)
                    val newId = expenseDao.insertExpense(toInsert)
                    val saved = toInsert.copy(id = newId)
                    existingExpenses.add(saved)
                    queuedExpenses.add(saved)
                    count++
                }
            }
            count
        }

        // Only per-store stock overlays, sales and expenses are synced. The
        // master catalog is immutable and bundled in the APK.
        queuedBatches.forEach { SupabaseManager.queueBatch(context, it) }
        queuedInvoices.forEach { (invoice, items) -> SupabaseManager.queueInvoice(context, invoice, items) }
        queuedExpenses.forEach { SupabaseManager.queueExpense(context, it) }

        return restored
    }

    private fun tripleKey(name: String, company: String, unit: String) = Triple(
        name.trim().uppercase(),
        company.trim().uppercase(),
        unit.trim().uppercase()
    )
}

data class CartItem(
    val medicine: MedicineEntity,
    val batch: BatchEntity,
    val quantity: Int,
    val unitPrice: Double,
    val totalPrice: Double = quantity * unitPrice,
    val isLoose: Boolean = false
)
