package com.btm.app.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query

@Dao
interface PendingSyncDao {
    @Insert
    suspend fun insert(item: PendingSyncEntity): Long

    @Query("SELECT * FROM pending_sync ORDER BY id ASC LIMIT 100")
    suspend fun nextBatch(): List<PendingSyncEntity>

    @Query("DELETE FROM pending_sync WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("SELECT COUNT(*) FROM pending_sync")
    suspend fun count(): Int
}
