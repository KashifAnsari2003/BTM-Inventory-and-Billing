package com.btm.app.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.btm.app.util.ExpiryDate
import java.time.LocalDate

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
    indices = [Index(value = ["medicineId"]), Index(value = ["catalogId"])]
)
data class BatchEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val medicineId: Long,
    val catalogId: String = "", // Catalog identity mirrored from the parent medicine for overlay sync.
    val batchNumber: String,
    val mfgDate: String = "",        // YYYY-MM
    val expiryDate: String,         // YYYY-MM (month/year only)
    val purchasePrice: Double = 0.0,
    val mrp: Double = 0.0,
    val sellingPrice: Double = 0.0, // Legacy field; new stock uses MRP as the POS price.
    val stockQuantity: Int = 0,
    /** False for imported/custom batches that are not yet actually stocked. */
    val stocked: Boolean = true,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
) {
    fun isExpired(today: LocalDate = LocalDate.now()): Boolean =
        ExpiryDate.isExpired(expiryDate, today)

    fun isExpiringSoon(daysThreshold: Long = 60, today: LocalDate = LocalDate.now()): Boolean =
        ExpiryDate.isExpiringSoon(expiryDate, daysThreshold, today)
}
