package com.btm.app.data

import androidx.room.*
import kotlinx.coroutines.flow.Flow

data class SalesInvoiceWithItems(
    @Embedded val invoice: SalesInvoiceEntity,
    @Relation(
        parentColumn = "id",
        entityColumn = "invoiceId"
    )
    val items: List<SalesItemEntity>
)

@Dao
interface SalesDao {
    @Transaction
    @Query("SELECT * FROM sales_invoices ORDER BY timestamp DESC")
    fun getAllInvoicesWithItemsFlow(): Flow<List<SalesInvoiceWithItems>>

    @Transaction
    @Query("SELECT * FROM sales_invoices ORDER BY timestamp DESC")
    suspend fun getAllInvoicesWithItems(): List<SalesInvoiceWithItems>

    @Transaction
    @Query("SELECT * FROM sales_invoices WHERE id = :id")
    suspend fun getInvoiceWithItems(id: Long): SalesInvoiceWithItems?

    @Transaction
    @Query("SELECT * FROM sales_invoices WHERE timestamp >= :startTimestamp AND timestamp <= :endTimestamp ORDER BY timestamp DESC")
    fun getInvoicesInTimeRangeFlow(startTimestamp: Long, endTimestamp: Long): Flow<List<SalesInvoiceWithItems>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertInvoice(invoice: SalesInvoiceEntity): Long

    @Update
    suspend fun updateInvoice(invoice: SalesInvoiceEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSalesItems(items: List<SalesItemEntity>): List<Long>

    @Delete
    suspend fun deleteInvoice(invoice: SalesInvoiceEntity)

    @Query("SELECT COUNT(*) FROM sales_invoices")
    suspend fun getInvoiceCount(): Int
}
