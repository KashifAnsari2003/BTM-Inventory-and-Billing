package com.btm.app.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "suppliers")
data class SupplierEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val phoneNumber: String = "",
    val address: String = "",
    val gstin: String = "",
    val createdAt: Long = System.currentTimeMillis()
)
