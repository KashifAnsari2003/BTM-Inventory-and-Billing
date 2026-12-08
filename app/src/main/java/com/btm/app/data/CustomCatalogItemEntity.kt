package com.btm.app.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Per-store catalog item that is not part of the bundled 3000-item master.
 * Identity is deterministic so the same name/company/unit resolves to the same
 * catalog_id and can be synced/restored safely.
 */
@Entity(
    tableName = "custom_catalog_items",
    indices = [Index(value = ["catalogId"], unique = true)]
)
data class CustomCatalogItemEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val catalogId: String,
    val name: String,
    val company: String = "",
    val unit: String = "Strip (10 pills)",
    val category: String = "Medicine",
    val lookupKey: String = "",
    val source: String = "manual",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)
