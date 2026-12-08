package com.btm.app.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "pending_sync")
data class PendingSyncEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val storeId: String,
    val method: String,
    val tableName: String,
    val localId: Long,
    val payload: String = "",
    val createdAt: Long = System.currentTimeMillis()
)
