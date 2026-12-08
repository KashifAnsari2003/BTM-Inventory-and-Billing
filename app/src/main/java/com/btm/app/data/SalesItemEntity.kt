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
    val invoiceId: Long,
    val medicineId: Long,
    val batchId: Long,
    val medicineName: String,
    val batchNumber: String,
    val quantity: Int,
    val unitPrice: Double,
    val purchasePrice: Double = 0.0,
    val totalPrice: Double,
    /** Snapshot of how the line was sold, e.g. "Strip", "Pills", "Bottle". */
    val soldUnitLabel: String = ""
)
