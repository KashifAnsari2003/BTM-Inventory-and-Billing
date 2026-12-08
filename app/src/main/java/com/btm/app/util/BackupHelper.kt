package com.btm.app.util

import android.content.Context
import android.net.Uri
import com.btm.app.data.BatchEntity
import com.btm.app.data.ExpenseEntity
import com.btm.app.data.MedicalRepository
import com.btm.app.data.MedicineEntity
import com.btm.app.data.SalesInvoiceEntity
import com.btm.app.data.SalesItemEntity
import com.btm.app.util.CatalogId
import org.json.JSONArray
import org.json.JSONObject

/**
 * BackupHelper for BTM Database Export & Import
 * Handles pre-filled form drafts (`form_drafts.json`), the bundled Indian
 * pharmacy starter catalog and full JSON/CSV backups.
 */
object BackupHelper {

    suspend fun exportToUri(context: Context, repo: MedicalRepository, uri: Uri): Boolean {
        return try {
            val medicines = repo.getAllMedicinesWithBatches()
            val invoices = repo.getAllInvoicesWithItems()
            val expenses = repo.getAllExpenses()

            val json = JSONObject().apply {
                put("format", "btm_full_backup")
                put("version", 2)
                put("exportedAt", System.currentTimeMillis())

                put("medicines", JSONArray().apply {
                    medicines.forEach { (medicine, batches) ->
                        put(JSONObject().apply {
                            put("id", medicine.id)
                            put("catalogId", medicine.catalogId)
                            put("catalog_id", medicine.catalogId)
                            put("name", medicine.name)
                            put("genericName", medicine.genericName)
                            put("company", medicine.company)
                            put("category", medicine.category)
                            put("unit", medicine.unit)
                            put("rackLocation", medicine.rackLocation)
                            put("barcode", medicine.barcode)
                            put("minStockLevel", medicine.minStockLevel)
                            put("isPrescriptionRequired", medicine.isPrescriptionRequired)
                            put("scheduleType", medicine.scheduleType)
                            put("isDivisible", medicine.isDivisible)
                            putNullable(this, "pillsPerStrip", medicine.pillsPerStrip)
                            putNullable(this, "stripsPerBox", medicine.stripsPerBox)
                            put("packFormatRaw", medicine.packFormatRaw)
                            put("createdAt", medicine.createdAt)
                            put("updatedAt", medicine.updatedAt)
                            put("batches", JSONArray().apply {
                                batches.forEach { batch ->
                                    put(JSONObject().apply {
                                        put("id", batch.id)
                                        put("medicineId", batch.medicineId)
                                        put("catalogId", batch.catalogId)
                                        put("catalog_id", batch.catalogId)
                                        put("batchNumber", batch.batchNumber)
                                        put("mfgDate", batch.mfgDate)
                                        put("expiryDate", ExpiryDate.canonicalOrDefault(batch.expiryDate))
                                        put("purchasePrice", batch.purchasePrice)
                                        put("mrp", batch.mrp)
                                        put("sellingPrice", batch.sellingPrice)
                                        put("stockQuantity", batch.stockQuantity)
                                        put("stocked", batch.stocked)
                                        put("createdAt", batch.createdAt)
                                        put("updatedAt", batch.updatedAt)
                                    })
                                }
                            })
                        })
                    }
                })

                put("invoices", JSONArray().apply {
                    invoices.forEach { (invoice, items) ->
                        put(JSONObject().apply {
                            put("id", invoice.id)
                            put("invoiceNumber", invoice.invoiceNumber)
                            put("customerName", invoice.customerName)
                            put("customerPhone", invoice.customerPhone)
                            put("doctorName", invoice.doctorName)
                            put("doctorRegNo", invoice.doctorRegNo)
                            put("rxNumber", invoice.rxNumber)
                            put("subTotal", invoice.subTotal)
                            put("discountAmount", invoice.discountAmount)
                            put("taxAmount", invoice.taxAmount)
                            put("grandTotal", invoice.grandTotal)
                            put("amountPaid", invoice.amountPaid)
                            put("paymentMode", invoice.paymentMode)
                            put("isPending", invoice.isPending)
                            put("timestamp", invoice.timestamp)
                            put("items", JSONArray().apply {
                                items.forEach { item ->
                                    put(JSONObject().apply {
                                        put("id", item.id)
                                        put("invoiceId", item.invoiceId)
                                        put("medicineId", item.medicineId)
                                        put("batchId", item.batchId)
                                        put("medicineName", item.medicineName)
                                        put("batchNumber", item.batchNumber)
                                        put("quantity", item.quantity)
                                        put("unitPrice", item.unitPrice)
                                        put("purchasePrice", item.purchasePrice)
                                        put("totalPrice", item.totalPrice)
                                        put("soldUnitLabel", item.soldUnitLabel)
                                    })
                                }
                            })
                        })
                    }
                })

                put("expenses", JSONArray().apply {
                    expenses.forEach { expense ->
                        put(JSONObject().apply {
                            put("id", expense.id)
                            put("title", expense.title)
                            put("category", expense.category)
                            put("amount", expense.amount)
                            put("date", expense.date)
                            put("notes", expense.notes)
                            put("createdAt", expense.createdAt)
                        })
                    }
                })
            }.toString()

            val output = context.contentResolver.openOutputStream(uri)
                ?: return false
            output.use { it.write(json.toByteArray(Charsets.UTF_8)) }
            return true
        } catch (e: Exception) {
            android.util.Log.e("BackupHelper", "Export failed", e)
            false
        }
    }

    /** Imports either a full BTM backup or a catalog JSON/CSV. Returns the number of records restored. */
    suspend fun importFromUri(context: Context, repo: MedicalRepository, uri: Uri): Int {
        return try {
            val jsonStr = context.contentResolver.openInputStream(uri)?.use {
                it.bufferedReader().readText()
            } ?: return -1
            val trimmed = jsonStr.trim()
            if (trimmed.startsWith("{")) {
                val json = JSONObject(trimmed)
                if (json.optString("format") == "btm_full_backup" || json.has("medicines")) {
                    return restoreFullBackup(repo, json)
                }
            }
            importInventoryFromCsvOrJson(context, repo, uri, zeroInitialStock = true)
        } catch (e: Exception) {
            android.util.Log.e("BackupHelper", "Import failed", e)
            -1
        }
    }

    /** Loads the bundled zero-stock starter catalog without using the document picker. */
    suspend fun importCatalogFromAsset(
        context: Context,
        repo: MedicalRepository,
        assetName: String = "medicine_catalog.json"
    ): Int {
        return try {
            val jsonStr = context.assets.open(assetName).bufferedReader().use { it.readText() }
            val loaded = importFromJson(
                repo = repo,
                jsonStr = jsonStr,
                zeroInitialStock = true,
                catalogMode = true
            )
            // Catalog identity is now local, so apply any saved per-store overlay.
            repo.restoreCloudOverlay()
            loaded
        } catch (e: Exception) {
            android.util.Log.e("BackupHelper", "Starter catalog import failed", e)
            -1
        }
    }

    private suspend fun restoreFullBackup(repo: MedicalRepository, json: JSONObject): Int {
        val medicines = mutableListOf<Pair<MedicineEntity, List<BatchEntity>>>()
        val medicineArray = json.optJSONArray("medicines") ?: JSONArray()
        for (i in 0 until medicineArray.length()) {
            val obj = medicineArray.optJSONObject(i) ?: continue
            val name = obj.optString("name").trim()
            if (name.isBlank()) continue
            val medicine = MedicineEntity(
                id = obj.optLong("id"),
                catalogId = optCatalogId(obj),
                name = name,
                genericName = obj.optString("genericName"),
                company = obj.optString("company"),
                category = obj.optString("category", "General"),
                unit = obj.optString("unit", "Strip"),
                rackLocation = obj.optString("rackLocation"),
                barcode = obj.optString("barcode"),
                minStockLevel = obj.optInt("minStockLevel", 10),
                isPrescriptionRequired = obj.optBoolean("isPrescriptionRequired"),
                scheduleType = obj.optString("scheduleType", "General"),
                isDivisible = obj.optBoolean("isDivisible"),
                pillsPerStrip = optNullableInt(obj, "pillsPerStrip"),
                stripsPerBox = optNullableInt(obj, "stripsPerBox"),
                packFormatRaw = obj.optString("packFormatRaw"),
                createdAt = obj.optLong("createdAt", System.currentTimeMillis()),
                updatedAt = obj.optLong("updatedAt", System.currentTimeMillis())
            )
            val batches = mutableListOf<BatchEntity>()
            val batchArray = obj.optJSONArray("batches") ?: JSONArray()
            for (j in 0 until batchArray.length()) {
                val batchObj = batchArray.optJSONObject(j) ?: continue
                val batchNumber = batchObj.optString("batchNumber").trim()
                val expiryDate = ExpiryDate.canonicalOrDefault(batchObj.optString("expiryDate"))
                if (batchNumber.isBlank() || expiryDate.isBlank()) continue
                batches.add(
                    BatchEntity(
                        id = batchObj.optLong("id"),
                        medicineId = medicine.id,
                        catalogId = optCatalogId(batchObj).ifBlank { optCatalogId(obj) },
                        batchNumber = batchNumber,
                        mfgDate = batchObj.optString("mfgDate"),
                        expiryDate = expiryDate,
                        purchasePrice = batchObj.optDouble("purchasePrice"),
                        mrp = batchObj.optDouble("mrp"),
                        sellingPrice = batchObj.optDouble("sellingPrice"),
                        stockQuantity = batchObj.optInt("stockQuantity"),
                        stocked = if (batchObj.has("stocked") && !batchObj.isNull("stocked")) {
                            batchObj.optBoolean("stocked")
                        } else {
                            StockSyncRules.isPlaceholderCatalogBatch(batchNumber, expiryDate)
                                .not() && batchObj.optInt("stockQuantity") > 0
                        },
                        createdAt = batchObj.optLong("createdAt", System.currentTimeMillis()),
                        updatedAt = batchObj.optLong("updatedAt", System.currentTimeMillis())
                    )
                )
            }
            medicines.add(medicine to batches)
        }

        val invoices = mutableListOf<Pair<SalesInvoiceEntity, List<SalesItemEntity>>>()
        val invoiceArray = json.optJSONArray("invoices") ?: JSONArray()
        for (i in 0 until invoiceArray.length()) {
            val obj = invoiceArray.optJSONObject(i) ?: continue
            val invoiceNumber = obj.optString("invoiceNumber").trim()
            if (invoiceNumber.isBlank()) continue
            val invoice = SalesInvoiceEntity(
                id = obj.optLong("id"),
                invoiceNumber = invoiceNumber,
                customerName = obj.optString("customerName", "Walk-in Customer"),
                customerPhone = obj.optString("customerPhone"),
                doctorName = obj.optString("doctorName"),
                doctorRegNo = obj.optString("doctorRegNo"),
                rxNumber = obj.optString("rxNumber"),
                subTotal = obj.optDouble("subTotal"),
                discountAmount = obj.optDouble("discountAmount"),
                taxAmount = obj.optDouble("taxAmount"),
                grandTotal = obj.optDouble("grandTotal"),
                amountPaid = obj.optDouble("amountPaid"),
                paymentMode = obj.optString("paymentMode", "Cash"),
                isPending = obj.optBoolean("isPending"),
                timestamp = obj.optLong("timestamp", System.currentTimeMillis())
            )
            val items = mutableListOf<SalesItemEntity>()
            val itemArray = obj.optJSONArray("items") ?: JSONArray()
            for (j in 0 until itemArray.length()) {
                val itemObj = itemArray.optJSONObject(j) ?: continue
                items.add(
                    SalesItemEntity(
                        id = itemObj.optLong("id"),
                        invoiceId = invoice.id,
                        medicineId = itemObj.optLong("medicineId"),
                        batchId = itemObj.optLong("batchId"),
                        medicineName = itemObj.optString("medicineName"),
                        batchNumber = itemObj.optString("batchNumber"),
                        quantity = itemObj.optInt("quantity"),
                        unitPrice = itemObj.optDouble("unitPrice"),
                        purchasePrice = itemObj.optDouble("purchasePrice"),
                        totalPrice = itemObj.optDouble("totalPrice"),
                        soldUnitLabel = itemObj.optString("soldUnitLabel")
                    )
                )
            }
            invoices.add(invoice to items)
        }

        val expenses = mutableListOf<ExpenseEntity>()
        val expenseArray = json.optJSONArray("expenses") ?: JSONArray()
        for (i in 0 until expenseArray.length()) {
            val obj = expenseArray.optJSONObject(i) ?: continue
            val title = obj.optString("title").trim()
            val date = obj.optString("date").trim()
            if (title.isBlank() || date.isBlank()) continue
            expenses.add(
                ExpenseEntity(
                    id = obj.optLong("id"),
                    title = title,
                    category = obj.optString("category", "General"),
                    amount = obj.optDouble("amount"),
                    date = date,
                    notes = obj.optString("notes"),
                    createdAt = obj.optLong("createdAt", System.currentTimeMillis())
                )
            )
        }

        return repo.restoreBackup(medicines, invoices, expenses)
    }

    private fun putNullable(obj: JSONObject, key: String, value: Int?) {
        if (value == null) obj.put(key, JSONObject.NULL) else obj.put(key, value)
    }

    private fun optNullableInt(obj: JSONObject, key: String): Int? =
        if (obj.isNull(key)) null else obj.optInt(key)

    private fun optCatalogId(obj: JSONObject): String =
        obj.optString("catalog_id", "").ifBlank { obj.optString("catalogId", "") }
            .trim().uppercase()

    suspend fun importInventoryFromCsvOrJson(
        context: Context,
        repo: MedicalRepository,
        uri: Uri,
        zeroInitialStock: Boolean = true
    ): Int {
        return try {
            val content = context.contentResolver.openInputStream(uri)?.use {
                it.bufferedReader().readText()
            } ?: return 0

            val trimmed = content.trim()
            if (trimmed.startsWith("[") || trimmed.startsWith("{")) {
                importFromJson(repo, trimmed, zeroInitialStock)
            } else {
                importFromCsv(repo, trimmed, zeroInitialStock)
            }
        } catch (_: Exception) {
            0
        }
    }

    private suspend fun importFromJson(
        repo: MedicalRepository,
        jsonStr: String,
        zeroInitialStock: Boolean,
        catalogMode: Boolean = false
    ): Int {
        var count = 0
        val envelope = if (jsonStr.trimStart().startsWith("[")) null else JSONObject(jsonStr)
        val schemaVersion = envelope?.optInt("schemaVersion", 0) ?: 0
        val array = if (envelope == null) {
            JSONArray(jsonStr)
        } else if (envelope.has("items")) {
            envelope.getJSONArray("items")
        } else {
            JSONArray()
        }

        // v2 files are catalog identity based. A user-picked v2 file is treated
        // as an overlay-only import: unmatched rows are skipped, never created
        // as custom medicines. The bundled asset uses catalogMode and may seed
        // the immutable catalog into an empty account database.
        val identityBased = catalogMode || schemaVersion >= 2
        val overlayOnly = !catalogMode && schemaVersion >= 2

        val existingList = repo.getAllMedicinesWithBatches()
        val nameMap = mutableMapOf<String, Long>()
        val byCatalogId = mutableMapOf<String, Long>()
        val byTriple = mutableMapOf<Triple<String, String, String>, Long>()
        val barcodeMap = mutableMapOf<String, Long>()
        val catalogBatchKeys = mutableSetOf<String>()

        for (item in existingList) {
            val medicine = item.medicine
            val normName = medicine.name.trim().uppercase()
            if (normName.isNotBlank() && !nameMap.containsKey(normName)) {
                nameMap[normName] = medicine.id
            }
            val catalogId = medicine.catalogId.trim().uppercase()
            if (catalogId.isNotBlank() && !byCatalogId.containsKey(catalogId)) {
                byCatalogId[catalogId] = medicine.id
            }
            val triple = Triple(
                normName,
                medicine.company.trim().uppercase(),
                medicine.unit.trim().uppercase()
            )
            if (triple.first.isNotBlank() && !byTriple.containsKey(triple)) {
                byTriple[triple] = medicine.id
            }
            val code = medicine.barcode.trim()
            if (code.isNotBlank() && !barcodeMap.containsKey(code)) {
                barcodeMap[code] = medicine.id
            }
            if (zeroInitialStock) {
                item.batches.forEach { batch ->
                    if (batch.batchNumber.equals("CATALOG", ignoreCase = true)) {
                        catalogBatchKeys.add(
                            "${catalogId.ifBlank { medicine.id.toString() }}|" +
                                "${batch.batchNumber.trim().uppercase()}|${ExpiryDate.canonicalOrDefault(batch.expiryDate)}"
                        )
                    }
                }
            }
        }

        for (i in 0 until array.length()) {
            val item = array.getJSONObject(i)
            val name = item.optString("name", "").trim()
            if (name.isBlank()) continue

            val normName = name.uppercase()
            val generic = item.optString("genericName", "").trim()
            val company = item.optString("company", "").trim()
            val unit = item.optString("unit", "Strip").trim()
            val category = item.optString("category", "General").trim()
            val triple = Triple(normName, company.uppercase(), unit.uppercase())
            val catalogId = optCatalogId(item).ifBlank {
                if (identityBased) CatalogId.forTriple(name, company, unit) else ""
            }
            if (identityBased && catalogId.isBlank()) continue
            if (overlayOnly && !byCatalogId.containsKey(catalogId) && !byTriple.containsKey(triple)) continue

            val barcode = item.optString("barcode", "").trim().ifBlank { "BTM-MED-" + (100000..999999).random() }
            val batchNumber = item.optString("batchNumber", "BATCH-" + System.currentTimeMillis().toString().takeLast(6)).trim()
            val expiryDate = ExpiryDate.canonicalOrDefault(item.optString("expiryDate"), "2027-12")
            val purchasePrice = item.optDouble("purchasePrice", 0.0)
            val mrp = item.optDouble("mrp", 0.0)
            val rawQty = item.optInt("stockQuantity", 0)
            val isRx = item.optBoolean("isPrescriptionRequired", false)
            val schedule = ScheduleUtils.serialize(ScheduleUtils.parse(item.optString("scheduleType", "General")))
            val stripBased = StockUtils.isStripBased(unit)
            val isDivisible = stripBased && item.optBoolean("isDivisible", false)
            val rawPillsPerStrip = if (item.has("pillsPerStrip") && !item.isNull("pillsPerStrip")) {
                item.optInt("pillsPerStrip").coerceAtLeast(1)
            } else null
            val pillsPerStrip = if (stripBased) rawPillsPerStrip else null
            val stripsPerBox = if (item.has("stripsPerBox") && !item.isNull("stripsPerBox")) item.optInt("stripsPerBox") else null
            val packFormatRaw = item.optString("packFormatRaw", "")

            val pps = (pillsPerStrip ?: StockUtils.parsePiecesPerPack(unit)).coerceAtLeast(1)
            // Locked catalog schema v1+ emits stockQuantity in base pills. Legacy
            // imports omit stockQuantityUnit and still carry strips/containers.
            val quantityUnit = item.optString("stockQuantityUnit", "strips")
            val alreadyInPills = schemaVersion >= 1 || quantityUnit.equals("pills", ignoreCase = true)
            val stockQtyPills = if (zeroInitialStock) {
                0
            } else if (alreadyInPills) {
                rawQty.coerceAtLeast(0)
            } else {
                rawQty.coerceAtLeast(0) * pps
            }

            val existingId = if (identityBased) {
                byCatalogId[catalogId] ?: byTriple[triple] ?: barcodeMap[barcode]
            } else {
                nameMap[normName] ?: barcodeMap[barcode]
            }

            val medId = if (existingId != null) {
                existingId
            } else {
                val newId = repo.addMedicine(
                    name = name,
                    genericName = generic,
                    company = company,
                    category = category,
                    unit = unit,
                    barcode = barcode,
                    isPrescriptionRequired = isRx,
                    scheduleType = schedule,
                    isDivisible = isDivisible,
                    pillsPerStrip = pillsPerStrip,
                    stripsPerBox = stripsPerBox,
                    packFormatRaw = packFormatRaw,
                    catalogId = catalogId
                )
                nameMap[normName] = newId
                if (catalogId.isNotBlank()) byCatalogId[catalogId] = newId
                if (triple.first.isNotBlank()) byTriple[triple] = newId
                if (barcode.isNotBlank()) barcodeMap[barcode] = newId
                newId
            }

            val cleanBatch = batchNumber.trim().uppercase()
            val cleanExpiry = ExpiryDate.canonicalOrDefault(expiryDate)
            val catalogBatchKey = "$catalogId|$cleanBatch|$cleanExpiry"
            val alreadyHasCatalogBatch = zeroInitialStock &&
                cleanBatch.equals("CATALOG", ignoreCase = true) &&
                catalogBatchKeys.contains(catalogBatchKey)
            if (!alreadyHasCatalogBatch) {
                val isPlaceholderCatalogBatch = StockSyncRules.isPlaceholderCatalogBatch(cleanBatch, cleanExpiry)
                repo.addBatch(
                    medicineId = medId,
                    batchNumber = cleanBatch,
                    expiryDate = cleanExpiry,
                    purchasePrice = purchasePrice,
                    mrp = mrp,
                    stockQuantity = stockQtyPills,
                    stocked = if (item.has("stocked") && !item.isNull("stocked")) {
                        item.optBoolean("stocked")
                    } else {
                        !isPlaceholderCatalogBatch && stockQtyPills > 0
                    },
                    catalogId = catalogId,
                    queueCloud = !isPlaceholderCatalogBatch
                )
                catalogBatchKeys.add(catalogBatchKey)
                count++
            }
        }
        return count
    }

    private suspend fun importFromCsv(
        repo: MedicalRepository,
        csvStr: String,
        zeroInitialStock: Boolean
    ): Int {
        var count = 0
        val lines = csvStr.lines().map { it.trim() }.filter { it.isNotBlank() }
        if (lines.size <= 1) return 0

        val header = parseCsvLine(lines[0]).map { it.lowercase() }
        val nameIdx = header.indexOfFirst { it.contains("name") }
        if (nameIdx == -1) return 0

        val genericIdx = header.indexOfFirst { it.contains("generic") }
        val companyIdx = header.indexOfFirst { it.contains("company") || it.contains("manufacturer") }
        val unitIdx = header.indexOfFirst { it.contains("unit") || it.contains("pack") }
        val categoryIdx = header.indexOfFirst { it.contains("category") || it.contains("type") }
        val barcodeIdx = header.indexOfFirst { it.contains("barcode") || it.contains("code") }
        val batchIdx = header.indexOfFirst { it.contains("batch") }
        val expIdx = header.indexOfFirst { it.contains("exp") || it.contains("date") }
        val costIdx = header.indexOfFirst { it.contains("cost") || it.contains("purchase") || it.contains("price") }
        val mrpIdx = header.indexOfFirst { it.contains("mrp") }
        val qtyIdx = header.indexOfFirst { it.contains("qty") || it.contains("quantity") || it.contains("stock") }

        val existingList = repo.getAllMedicinesWithBatches()
        val nameMap = mutableMapOf<String, Long>()
        val barcodeMap = mutableMapOf<String, Long>()

        for (item in existingList) {
            val normName = item.medicine.name.trim().uppercase()
            if (normName.isNotBlank() && !nameMap.containsKey(normName)) {
                nameMap[normName] = item.medicine.id
            }
            val code = item.medicine.barcode.trim()
            if (code.isNotBlank() && !barcodeMap.containsKey(code)) {
                barcodeMap[code] = item.medicine.id
            }
        }

        for (i in 1 until lines.size) {
            val cols = parseCsvLine(lines[i])
            if (cols.size <= nameIdx) continue
            val name = cols[nameIdx].trim()
            if (name.isBlank()) continue

            val normName = name.uppercase()
            val generic = if (genericIdx in cols.indices) cols[genericIdx].trim() else ""
            val company = if (companyIdx in cols.indices) cols[companyIdx].trim() else ""
            val unit = if (unitIdx in cols.indices) cols[unitIdx].trim().ifBlank { "Strip" } else "Strip"
            val category = if (categoryIdx in cols.indices) cols[categoryIdx].trim().ifBlank { "General" } else "General"
            val barcode = if (barcodeIdx in cols.indices && cols[barcodeIdx].isNotBlank()) cols[barcodeIdx].trim() else "BTM-MED-" + (100000..999999).random()
            val batchNumber = if (batchIdx in cols.indices && cols[batchIdx].isNotBlank()) cols[batchIdx].trim() else "BATCH-" + System.currentTimeMillis().toString().takeLast(6)
            val expiryDate = ExpiryDate.canonicalOrDefault(
                if (expIdx in cols.indices) cols[expIdx] else "",
                "2027-12"
            )
            val purchasePrice = if (costIdx in cols.indices) cols[costIdx].toDoubleOrNull() ?: 0.0 else 0.0
            val mrp = if (mrpIdx in cols.indices) cols[mrpIdx].toDoubleOrNull() ?: 0.0 else 0.0
            val rawQty = if (qtyIdx in cols.indices) cols[qtyIdx].toIntOrNull() ?: 0 else 0
            val stockQty = if (zeroInitialStock) 0 else rawQty

            val existingId = nameMap[normName] ?: (if (barcode.isNotBlank()) barcodeMap[barcode] else null)
            val medId = if (existingId != null) {
                existingId
            } else {
                val newId = repo.addMedicine(
                    name = name,
                    genericName = generic,
                    company = company,
                    category = category,
                    unit = unit,
                    barcode = barcode
                )
                nameMap[normName] = newId
                if (barcode.isNotBlank()) {
                    barcodeMap[barcode] = newId
                }
                newId
            }

            repo.addBatch(
                medicineId = medId,
                batchNumber = batchNumber,
                expiryDate = expiryDate,
                purchasePrice = purchasePrice,
                mrp = mrp,
                stockQuantity = stockQty,
                stocked = stockQty > 0
            )
            count++
        }
        return count
    }

    private fun parseCsvLine(line: String): List<String> {
        val result = mutableListOf<String>()
        val current = StringBuilder()
        var inQuotes = false
        for (ch in line) {
            when {
                ch == '"' -> inQuotes = !inQuotes
                ch == ',' && !inQuotes -> {
                    result.add(current.toString().trim().removeSurrounding("\""))
                    current.clear()
                }
                else -> current.append(ch)
            }
        }
        result.add(current.toString().trim().removeSurrounding("\""))
        return result
    }
}
