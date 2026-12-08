package com.btm.app.data

import androidx.room.*
import kotlinx.coroutines.flow.Flow

data class MedicineWithBatches(
    @Embedded val medicine: MedicineEntity,
    @Relation(
        parentColumn = "id",
        entityColumn = "medicineId"
    )
    val batches: List<BatchEntity>
)

@Dao
interface MedicineDao {
    @Transaction
    @Query("SELECT * FROM medicines WHERE catalogId <> '' ORDER BY name ASC")
    fun getAllMedicinesWithBatchesFlow(): Flow<List<MedicineWithBatches>>

    @Transaction
    @Query("SELECT * FROM medicines WHERE catalogId <> '' ORDER BY name ASC")
    suspend fun getAllMedicinesWithBatches(): List<MedicineWithBatches>

    @Transaction
    @Query("SELECT * FROM medicines WHERE id = :id")
    fun getMedicineWithBatchesFlow(id: Long): Flow<MedicineWithBatches?>

    @Transaction
    @Query("SELECT * FROM medicines WHERE id = :id")
    suspend fun getMedicineWithBatches(id: Long): MedicineWithBatches?

    @Transaction
    @Query("SELECT * FROM medicines WHERE catalogId <> '' AND barcode = :barcode LIMIT 1")
    suspend fun getByBarcode(barcode: String): MedicineWithBatches?

    @Transaction
    @Query("SELECT * FROM medicines WHERE catalogId = :catalogId LIMIT 1")
    suspend fun getByCatalogId(catalogId: String): MedicineWithBatches?

    @Transaction
    @Query("SELECT * FROM medicines WHERE catalogId <> '' AND upper(name) = upper(:name) AND upper(company) = upper(:company) AND upper(unit) = upper(:unit) LIMIT 1")
    suspend fun getByCatalogTriple(name: String, company: String, unit: String): MedicineWithBatches?

    @Transaction
    @Query("SELECT * FROM medicines WHERE catalogId <> '' AND (name LIKE '%' || :query || '%' OR genericName LIKE '%' || :query || '%' OR company LIKE '%' || :query || '%' OR barcode LIKE '%' || :query || '%' OR catalogId LIKE '%' || :query || '%') ORDER BY name ASC")
    fun searchMedicinesWithBatchesFlow(query: String): Flow<List<MedicineWithBatches>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMedicine(medicine: MedicineEntity): Long

    @Update
    suspend fun updateMedicine(medicine: MedicineEntity)

    @Delete
    suspend fun deleteMedicine(medicine: MedicineEntity)

    @Query("DELETE FROM medicines WHERE id = :id")
    suspend fun deleteMedicineById(id: Long)

    // BATCH QUERIES
    @Query("SELECT * FROM batches WHERE medicineId = :medicineId ORDER BY expiryDate ASC")
    suspend fun getBatchesForMedicine(medicineId: Long): List<BatchEntity>

    @Query("SELECT * FROM batches WHERE id = :id")
    suspend fun getBatchById(id: Long): BatchEntity?

    @Query("SELECT * FROM batches WHERE catalogId = :catalogId AND upper(batchNumber) = upper(:batchNumber) AND expiryDate = :expiryDate LIMIT 1")
    suspend fun getBatchByOverlayKey(catalogId: String, batchNumber: String, expiryDate: String): BatchEntity?

    @Query("SELECT * FROM batches WHERE catalogId <> '' ORDER BY expiryDate ASC")
    suspend fun getAllBatches(): List<BatchEntity>

    @Query("SELECT * FROM batches WHERE catalogId <> '' ORDER BY expiryDate ASC")
    fun getAllBatchesFlow(): Flow<List<BatchEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBatch(batch: BatchEntity): Long

    @Update
    suspend fun updateBatch(batch: BatchEntity)

    @Delete
    suspend fun deleteBatch(batch: BatchEntity)

    @Query("UPDATE batches SET stockQuantity = :newStock, stocked = 1, updatedAt = :updatedAt WHERE id = :batchId")
    suspend fun updateBatchStock(batchId: Long, newStock: Int, updatedAt: Long = System.currentTimeMillis())

    @Query("SELECT COUNT(*) FROM medicines WHERE catalogId <> ''")
    suspend fun getMedicineCount(): Int
}
