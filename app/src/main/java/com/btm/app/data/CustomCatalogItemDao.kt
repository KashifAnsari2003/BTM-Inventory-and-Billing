package com.btm.app.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface CustomCatalogItemDao {
    @Query("SELECT * FROM custom_catalog_items ORDER BY name ASC")
    suspend fun getAll(): List<CustomCatalogItemEntity>

    @Query("SELECT * FROM custom_catalog_items WHERE catalogId = :catalogId LIMIT 1")
    suspend fun getByCatalogId(catalogId: String): CustomCatalogItemEntity?

    @Query(
        "SELECT * FROM custom_catalog_items " +
            "WHERE upper(name) = upper(:name) AND upper(company) = upper(:company) AND upper(unit) = upper(:unit) " +
            "LIMIT 1"
    )
    suspend fun getByTriple(name: String, company: String, unit: String): CustomCatalogItemEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(item: CustomCatalogItemEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<CustomCatalogItemEntity>)
}
