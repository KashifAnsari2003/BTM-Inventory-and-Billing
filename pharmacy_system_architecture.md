# BTM SoundboxTracker — Pharmacy System Architecture & Codebase Specs
----------------------------------------------------------------------
This document contains the complete Database Schema (Room ORM & Raw SQL DDL), OCR Invoice Extraction Engine, Inventory Import Logic, and Customer POS Billing / Stock Deduction Logic from the BTM SoundboxTracker Android codebase.

---

## System Overview & Framework Versions

* **Primary Language**: Kotlin 2.0+ / Python 3.10+
* **UI Framework**: Jetpack Compose BOM `2024.10.01`
* **Local ORM / Database**: Android Room ORM `2.6.1` (SQLite backend)
* **Concurrency Engine**: Kotlin Coroutines `1.8+` (`Dispatchers.IO`) & Reactive `Flow`
* **Vision / OCR Engine**: Google ML Kit Text Recognition `16.0.1` (`com.google.mlkit:text-recognition`) & Google Gemini 1.5 Flash Multimodal Vision API
* **Cloud Sync Engine**: Supabase REST Sync (`cloud_medicines`, `cloud_batches`, `cloud_sales_invoices`, `cloud_sales_items`)

---

# PART 1: Database Schema (ORM Models & Raw SQL DDL)

## 1. ORM Entity Models (Kotlin Room)

### 1.1 `MedicineEntity` (Master Product Catalog)
**File**: `app/src/main/java/com/btm/app/data/MedicineEntity.kt`
```kotlin
package com.btm.app.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "medicines")
data class MedicineEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,                           // Brand Name & Strength
    val genericName: String = "",               // Salt / Composition
    val company: String = "",                   // Manufacturer / Pharma Company
    val category: String = "General",           // Tablet, Syrup, Injection, Capsule, Ointment
    val unit: String = "Strip",                 // Base Retail Unit: Strip, Bottle, Vial, Ampoule
    val rackLocation: String = "",              // Shelf / Drawer Location (e.g. "Rack A-3")
    val barcode: String = "",                   // GTIN / HSN / Barcode
    val minStockLevel: Int = 10,                // Low Stock Alert Level
    val isPrescriptionRequired: Boolean = false, // Schedule Rx Flag
    val scheduleType: String = "General",       // General, Schedule H, Schedule H1, Narcotic
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)
```

### 1.2 `BatchEntity` (Store Shelf Inventory & Lot Tracking)
**File**: `app/src/main/java/com/btm/app/data/BatchEntity.kt`
```kotlin
package com.btm.app.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "batches",
    foreignKeys = [
        ForeignKey(
            entity = MedicineEntity::class,
            parentColumns = ["id"],
            childColumns = ["medicineId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["medicineId"])]
)
data class BatchEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val medicineId: Long,                       // Foreign Key -> medicines.id
    val batchNumber: String,                    // Lot / Batch Code (e.g., "BATCH-AUG625")
    val mfgDate: String = "",                   // YYYY-MM
    val expiryDate: String,                     // YYYY-MM-DD
    val purchasePrice: Double = 0.0,            // Cost price per retail unit/strip
    val mrp: Double = 0.0,                      // Maximum Retail Price per retail unit/strip
    val sellingPrice: Double = 0.0,             // POS price (defaults to MRP)
    val stockQuantity: Int = 0,                 // Physical count on store shelf
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)
```

### 1.3 `SalesInvoiceEntity` (Customer POS Sale Header)
**File**: `app/src/main/java/com/btm/app/data/SalesInvoiceEntity.kt`
```kotlin
package com.btm.app.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "sales_invoices")
data class SalesInvoiceEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val invoiceNumber: String,                  // Unique Receipt Number (e.g. "INV-17182001")
    val customerName: String = "Walk-in Customer",
    val customerPhone: String = "",
    val doctorName: String = "",
    val doctorRegNo: String = "",
    val rxNumber: String = "",
    val subTotal: Double = 0.0,                 // Cart items total
    val discountAmount: Double = 0.0,           // Total discount applied
    val taxAmount: Double = 0.0,                // GST amount (e.g. 12% GST)
    val grandTotal: Double = 0.0,               // Final payable total
    val amountPaid: Double = 0.0,               // Amount collected
    val paymentMode: String = "Cash",           // Cash, UPI, Card, Udhar
    val isPending: Boolean = false,             // True if credit sale
    val timestamp: Long = System.currentTimeMillis()
)
```

### 1.4 `SalesItemEntity` (Customer POS Sale Line Item)
**File**: `app/src/main/java/com/btm/app/data/SalesItemEntity.kt`
```kotlin
package com.btm.app.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "sales_items",
    foreignKeys = [
        ForeignKey(
            entity = SalesInvoiceEntity::class,
            parentColumns = ["id"],
            childColumns = ["invoiceId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["invoiceId"])]
)
data class SalesItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val invoiceId: Long,                        // Foreign Key -> sales_invoices.id
    val medicineId: Long,                       // Reference -> medicines.id
    val batchId: Long,                          // Reference -> batches.id
    val medicineName: String,
    val batchNumber: String,
    val quantity: Int,                          // Units/strips sold
    val unitPrice: Double,                      // Price charged per unit
    val purchasePrice: Double = 0.0,            // Cost price (for profit calculation)
    val totalPrice: Double                      // quantity * unitPrice
)
```

---

## 2. Raw SQL DDL Statements (SQLite / Postgres)

```sql
-- 1. Master Medicines Table
CREATE TABLE IF NOT EXISTS medicines (
    id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
    name TEXT NOT NULL,
    genericName TEXT NOT NULL DEFAULT '',
    company TEXT NOT NULL DEFAULT '',
    category TEXT NOT NULL DEFAULT 'General',
    unit TEXT NOT NULL DEFAULT 'Strip',
    rackLocation TEXT NOT NULL DEFAULT '',
    barcode TEXT NOT NULL DEFAULT '',
    minStockLevel INTEGER NOT NULL DEFAULT 10,
    isPrescriptionRequired INTEGER NOT NULL DEFAULT 0,
    scheduleType TEXT NOT NULL DEFAULT 'General',
    createdAt INTEGER NOT NULL,
    updatedAt INTEGER NOT NULL
);

-- 2. Store Batches Table
CREATE TABLE IF NOT EXISTS batches (
    id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
    medicineId INTEGER NOT NULL,
    batchNumber TEXT NOT NULL,
    mfgDate TEXT NOT NULL DEFAULT '',
    expiryDate TEXT NOT NULL,
    purchasePrice REAL NOT NULL DEFAULT 0.0,
    mrp REAL NOT NULL DEFAULT 0.0,
    sellingPrice REAL NOT NULL DEFAULT 0.0,
    stockQuantity INTEGER NOT NULL DEFAULT 0,
    createdAt INTEGER NOT NULL,
    updatedAt INTEGER NOT NULL,
    FOREIGN KEY (medicineId) REFERENCES medicines (id) ON DELETE CASCADE
);
CREATE INDEX IF NOT EXISTS index_batches_medicineId ON batches (medicineId);

-- 3. Sales Invoices Header Table
CREATE TABLE IF NOT EXISTS sales_invoices (
    id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
    invoiceNumber TEXT NOT NULL,
    customerName TEXT NOT NULL DEFAULT 'Walk-in Customer',
    customerPhone TEXT NOT NULL DEFAULT '',
    doctorName TEXT NOT NULL DEFAULT '',
    doctorRegNo TEXT NOT NULL DEFAULT '',
    rxNumber TEXT NOT NULL DEFAULT '',
    subTotal REAL NOT NULL DEFAULT 0.0,
    discountAmount REAL NOT NULL DEFAULT 0.0,
    taxAmount REAL NOT NULL DEFAULT 0.0,
    grandTotal REAL NOT NULL DEFAULT 0.0,
    amountPaid REAL NOT NULL DEFAULT 0.0,
    paymentMode TEXT NOT NULL DEFAULT 'Cash',
    isPending INTEGER NOT NULL DEFAULT 0,
    timestamp INTEGER NOT NULL
);

-- 4. Sales Line Items Table
CREATE TABLE IF NOT EXISTS sales_items (
    id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
    invoiceId INTEGER NOT NULL,
    medicineId INTEGER NOT NULL,
    batchId INTEGER NOT NULL,
    medicineName TEXT NOT NULL,
    batchNumber TEXT NOT NULL,
    quantity INTEGER NOT NULL,
    unitPrice REAL NOT NULL,
    purchasePrice REAL NOT NULL DEFAULT 0.0,
    totalPrice REAL NOT NULL,
    FOREIGN KEY (invoiceId) REFERENCES sales_invoices (id) ON DELETE CASCADE
);
CREATE INDEX IF NOT EXISTS index_sales_items_invoiceId ON sales_items (invoiceId);
```

---

# PART 2: Relevant Code Logic

## A. Supplier Purchase Invoice OCR Scanning & AI Extraction

### A.1 On-Device Android ML Kit Text Recognition Parser
**File**: `app/src/main/java/com/btm/app/ui/screens/InventoryScreen.kt`
```kotlin
// Uses Google ML Kit Text Recognition (com.google.mlkit:text-recognition:16.0.1)
private fun parseMedicineLabel(text: String): Triple<String, String, String> {
    val lines = text.lines().map { it.trim().replace(Regex("\\s+"), " ") }.filter(String::isNotBlank)
    
    fun valueFor(vararg labels: String): String? {
        val line = lines.firstOrNull { candidate -> 
            labels.any { label -> candidate.contains(label, ignoreCase = true) } 
        } ?: return null
        val separator = line.indexOf(':')
        return if (separator >= 0) line.substring(separator + 1).trim() 
               else line.substringAfter(labels.first(), "").trim().takeIf(String::isNotBlank)
    }

    val metadata = Regex("(?i)^(?:batch|b\\.\\s*no|mfg|manufactur|exp|expiry|mrp|price|composition|active ingredient|contains|dosage|strength|pack size|use before|brand|product|medicine)\\b")
    
    val explicitName = valueFor("brand name", "product name", "medicine name", "trade name", "brand:", "product:")
    val name = explicitName ?: lines.firstOrNull { line ->
        line.any(Char::isLetter) && !metadata.containsMatchIn(line) &&
            !Regex("\\d+\\s*(mg|mcg|ml|g|iu)", RegexOption.IGNORE_CASE).containsMatchIn(line) &&
            !line.contains("tablet", true) && !line.contains("capsule", true) && !line.contains("suspension", true)
    }.orEmpty()

    val ingredient = valueFor("active ingredient", "composition", "each tablet contains", "each capsule contains", "ingredients", "contains").orEmpty()
    val company = valueFor("manufacturer", "manufactured by", "marketed by", "mkt by", "marketed and distributed by").orEmpty()

    return Triple(name, ingredient, company)
}
```

### A.2 Automated One-by-One Invoice AI Extractor Script
**File**: `generate_form_drafts.py`
**JSON Output Structure**: `form_drafts.json`

```python
#!/usr/bin/env python3
"""
BTM SoundboxTracker — Automated Invoice Form Drafts Generator
Processes wholesaler bill photos, extracts universal product metadata
(name, composition, company, unit, category, batch number, expiry date, MRP),
excludes wholesale box counts/prices, saves progress incrementally,
and outputs `form_drafts.json`.
"""

import os, sys, glob, json, csv, time, re
import google.generativeai as genai

def process_image_via_gemini(image_path, api_key):
    genai.configure(api_key=api_key)
    model = genai.GenerativeModel('gemini-1.5-flash')

    prompt = """
Analyze this wholesale medical invoice photo and extract medicine line items into a JSON array.

RULES:
1. Extract ONLY:
   - name: Brand Name & Strength (e.g. "Augmentin 625 Duo", "Dolo 650")
   - genericName: Generic salt composition if present, else ""
   - company: Manufacturer or pharma brand (e.g. "GSK", "Micro Labs")
   - unit: Pack retail form (e.g. "Strip of 10", "100ml Bottle", "Vial", "Ointment")
   - category: "Tablet", "Capsule", "Syrup", "Injection", "Ointment", or "General"
   - barcode: HSN Code or Item Code if present, else ""
   - batchNumber: Batch/Lot Number
   - expiryDate: Formatted as YYYY-MM-DD
   - mrp: Printed retail MRP per single strip/unit
2. DO NOT extract wholesale box counts or wholesale box prices.
3. Always set stockQuantity to 0 and purchasePrice to 0.0 (user will enter shelf count & cost price).

OUTPUT JSON SCHEMA ONLY:
[
  {
    "name": "Augmentin 625 Duo",
    "genericName": "Amoxycillin & Potassium Clavulanate",
    "company": "GSK",
    "unit": "Strip of 10",
    "category": "Tablet",
    "barcode": "30049099",
    "batchNumber": "BATCH-AUG625",
    "expiryDate": "2026-08-31",
    "mrp": 201.50,
    "purchasePrice": 0.0,
    "stockQuantity": 0
  }
]
"""
    uploaded = genai.upload_file(image_path)
    response = model.generate_content([uploaded, prompt])
    clean_text = re.sub(r"^```json\s*", "", response.text, flags=re.MULTILINE)
    clean_text = re.sub(r"^```\s*", "", clean_text, flags=re.MULTILINE).strip()
    return json.loads(clean_text)
```

---

## B. Saving Scanned Invoice Items into Inventory

### B.1 Import Engine (`BackupHelper.kt`)
**File**: `app/src/main/java/com/btm/app/util/BackupHelper.kt`
```kotlin
package com.btm.app.util

import android.content.Context
import android.net.Uri
import com.btm.app.data.MedicalRepository
import org.json.JSONArray
import org.json.JSONObject

object BackupHelper {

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
        zeroInitialStock: Boolean
    ): Int {
        var count = 0
        val array = if (jsonStr.startsWith("[")) JSONArray(jsonStr) 
                    else JSONObject(jsonStr).optJSONArray("items") ?: JSONArray()

        for (i in 0 until array.length()) {
            val item = array.getJSONObject(i)
            val name = item.optString("name", "").trim()
            if (name.isBlank()) continue

            val generic = item.optString("genericName", "").trim()
            val company = item.optString("company", "").trim()
            val unit = item.optString("unit", "Strip").trim()
            val category = item.optString("category", "General").trim()
            val barcode = item.optString("barcode", "").trim().ifBlank { "BTM-MED-" + (100000..999999).random() }
            val batchNumber = item.optString("batchNumber", "BATCH-" + System.currentTimeMillis().toString().takeLast(6)).trim()
            val expiryDate = item.optString("expiryDate", "2027-12-31").trim()
            val purchasePrice = item.optDouble("purchasePrice", 0.0)
            val mrp = item.optDouble("mrp", 0.0)
            val rawQty = item.optInt("stockQuantity", 0)
            val stockQty = if (zeroInitialStock) 0 else rawQty

            val existing = repo.getByBarcode(barcode)
            val medId = if (existing != null) {
                existing.medicine.id
            } else {
                repo.addMedicine(
                    name = name,
                    genericName = generic,
                    company = company,
                    category = category,
                    unit = unit,
                    barcode = barcode
                )
            }

            repo.addBatch(
                medicineId = medId,
                batchNumber = batchNumber,
                expiryDate = expiryDate,
                purchasePrice = purchasePrice,
                mrp = mrp,
                stockQuantity = stockQty
            )
            count++
        }
        return count
    }
}
```

### B.2 Repository Persistence Engine (`MedicalRepository.kt`)
**File**: `app/src/main/java/com/btm/app/data/MedicalRepository.kt`
```kotlin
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
    scheduleType: String = "General"
): Long {
    val entity = MedicineEntity(
        name = name.trim(),
        genericName = genericName.trim(),
        company = company.trim(),
        category = category.trim().ifEmpty { "General" },
        unit = unit.trim().ifEmpty { "Strip" },
        rackLocation = rackLocation.trim(),
        barcode = barcode.trim(),
        minStockLevel = minStockLevel.coerceAtLeast(0),
        isPrescriptionRequired = isPrescriptionRequired,
        scheduleType = scheduleType.trim().ifEmpty { "General" }
    )
    val localId = medicineDao.insertMedicine(entity)
    SupabaseManager.queueMedicine(context, entity.copy(id = localId))
    return localId
}

suspend fun addBatch(
    medicineId: Long,
    batchNumber: String,
    mfgDate: String = "",
    expiryDate: String,
    purchasePrice: Double = 0.0,
    mrp: Double = 0.0,
    stockQuantity: Int = 0
): Long {
    val entity = BatchEntity(
        medicineId = medicineId,
        batchNumber = batchNumber.trim().uppercase(),
        mfgDate = mfgDate.trim(),
        expiryDate = expiryDate.trim(),
        purchasePrice = purchasePrice.coerceAtLeast(0.0),
        mrp = mrp.coerceAtLeast(0.0),
        sellingPrice = mrp.coerceAtLeast(0.0),
        stockQuantity = stockQuantity.coerceAtLeast(0)
    )
    val localId = medicineDao.insertBatch(entity)
    SupabaseManager.queueBatch(context, entity.copy(id = localId))
    return localId
}
```

---

## C. Customer Billing, Cart Pricing & Stock Deduction Logic

### C.1 Pack Size & Unit Utility (`StockUtils.kt`)
**File**: `app/src/main/java/com/btm/app/util/StockUtils.kt`
```kotlin
package com.btm.app.util

object StockUtils {

    fun stockUnitFor(
        stockType: String,
        sizeVal: String,
        containerType: String = "Vial",
        customUnit: String = ""
    ): String = when (stockType) {
        "Single pill" -> "Pill"
        "Strip" -> "Strip (${sizeVal.toIntOrNull()?.coerceAtLeast(1) ?: 10} pills)"
        "Liquid / Injection", "Liquid (ml)" -> {
            val container = containerType.trim().ifBlank { "Vial" }
            val ml = sizeVal.toIntOrNull()?.coerceAtLeast(1) 
                     ?: (if (container.contains("Vial", true) || container.contains("Ampoule", true)) 2 else 100)
            "$container ($ml ml)"
        }
        else -> customUnit.trim().ifBlank { "Other" }
    }

    fun stockDisplayWithBreakdown(stockQuantity: Int, unit: String): String {
        return when {
            isLiquidUnit(unit) -> {
                val container = extractContainerName(unit)
                val mlPerUnit = Regex("""\d+""").find(unit)?.value?.toIntOrNull() ?: 2
                val totalMl = stockQuantity * mlPerUnit
                val label = if (stockQuantity == 1) container else "${container}s"
                "$stockQuantity $label ($totalMl ml total)"
            }
            unit.startsWith("Strip", ignoreCase = true) -> {
                val pillsPerStrip = Regex("""\d+""").find(unit)?.value?.toIntOrNull() ?: 10
                val totalPills = stockQuantity * pillsPerStrip
                val label = if (stockQuantity == 1) "strip" else "strips"
                "$stockQuantity $label ($totalPills pills total)"
            }
            unit.equals("Pill", ignoreCase = true) -> {
                val label = if (stockQuantity == 1) "pill" else "pills"
                "$stockQuantity $label"
            }
            else -> {
                val label = if (stockQuantity == 1) extractContainerName(unit) else stockShortLabel(unit)
                "$stockQuantity $label"
            }
        }
    }

    private fun isLiquidUnit(unit: String): Boolean {
        return unit.startsWith("Bottle", ignoreCase = true) ||
                unit.startsWith("Vial", ignoreCase = true) ||
                unit.startsWith("Ampoule", ignoreCase = true) ||
                unit.startsWith("Pack", ignoreCase = true) ||
                unit.contains("ml", ignoreCase = true)
    }

    private fun extractContainerName(unit: String): String {
        return when {
            unit.contains("Ampoule", ignoreCase = true) -> "ampoule"
            unit.contains("Vial", ignoreCase = true) -> "vial"
            unit.contains("Bottle", ignoreCase = true) -> "bottle"
            unit.contains("Pack", ignoreCase = true) -> "pack"
            unit.startsWith("Strip", ignoreCase = true) -> "strip"
            unit.equals("Pill", ignoreCase = true) -> "pill"
            else -> unit.lowercase()
        }
    }

    private fun stockShortLabel(unit: String): String = when (extractContainerName(unit)) {
        "vial" -> "vials"
        "ampoule" -> "ampoules"
        "bottle" -> "bottles"
        "pack" -> "packs"
        "strip" -> "strips"
        "pill" -> "pills"
        else -> unit.lowercase()
    }
}
```

### C.2 Cart Price & GST Calculation (`PosBillingScreen.kt`)
**File**: `app/src/main/java/com/btm/app/ui/screens/PosBillingScreen.kt`
```kotlin
// Cart Price & Grand Total Calculation
val subTotal = cartItems.sumOf { it.totalPrice }
val discountPercent = discountPercentText.toDoubleOrNull() ?: 0.0
val discountAmount = (subTotal * discountPercent / 100.0)
val afterDiscount = (subTotal - discountAmount).coerceAtLeast(0.0)
val taxAmount = if (isGstEnabled) (afterDiscount * 0.12) else 0.0 // 12% GST if enabled
val grandTotal = afterDiscount + taxAmount
```

### C.3 Sale Checkout & Batch Stock Deduction Engine (`MedicalRepository.kt`)
**File**: `app/src/main/java/com/btm/app/data/MedicalRepository.kt`
```kotlin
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
    val invoiceId = salesDao.insertInvoice(invoice)

    val salesItems = items.map { cart ->
        // Deduct inventory stock from local Room batch table
        val currentBatch = medicineDao.getBatchById(cart.batch.id)
        if (currentBatch != null) {
            val newStock = (currentBatch.stockQuantity - cart.quantity).coerceAtLeast(0)
            val updatedAt = System.currentTimeMillis()
            medicineDao.updateBatchStock(cart.batch.id, newStock, updatedAt)
            val updatedBatch = currentBatch.copy(stockQuantity = newStock, updatedAt = updatedAt)
            SupabaseManager.queueBatch(context, updatedBatch)
        }

        SalesItemEntity(
            invoiceId = invoiceId,
            medicineId = cart.medicine.id,
            batchId = cart.batch.id,
            medicineName = cart.medicine.name,
            batchNumber = cart.batch.batchNumber,
            quantity = cart.quantity,
            unitPrice = cart.unitPrice,
            purchasePrice = cart.batch.purchasePrice,
            totalPrice = cart.totalPrice
        )
    }

    val itemIds = salesDao.insertSalesItems(salesItems)
    val persistedSalesItems = salesItems.mapIndexed { index, item -> item.copy(id = itemIds[index]) }

    SupabaseManager.queueInvoice(context, invoice.copy(id = invoiceId), persistedSalesItems)
    return invoiceId
}
```
