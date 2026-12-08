package com.btm.app.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "medicines", indices = [Index(value = ["catalogId"])])
data class MedicineEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val catalogId: String = "", // Immutable master-catalog identity; blank rows are legacy/non-catalog and hidden in phase 1.
    val name: String,
    val genericName: String = "",
    val company: String = "",
    val category: String = "General", // Tablet, Syrup, Injection, Ointment, Capsule, etc.
    val unit: String = "Strip",       // Strip, Bottle, Piece, Box
    val rackLocation: String = "",
    val barcode: String = "",
    val minStockLevel: Int = 10,
    val isPrescriptionRequired: Boolean = false,
    val scheduleType: String = "General", // General or pipe-separated tags: Schedule H|Schedule H1|Schedule G|Narcotic
    val isDivisible: Boolean = false,
    val pillsPerStrip: Int? = null,
    val stripsPerBox: Int? = null,
    val packFormatRaw: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)
