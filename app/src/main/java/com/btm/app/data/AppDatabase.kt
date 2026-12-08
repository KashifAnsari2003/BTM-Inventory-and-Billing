package com.btm.app.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

@Database(
    entities = [
        MedicineEntity::class,
        BatchEntity::class,
        SupplierEntity::class,
        SalesInvoiceEntity::class,
        SalesItemEntity::class,
        ExpenseEntity::class,
        PendingSyncEntity::class,
        CustomCatalogItemEntity::class
    ],
    version = 15,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun medicineDao(): MedicineDao
    abstract fun salesDao(): SalesDao
    abstract fun expenseDao(): ExpenseDao
    abstract fun pendingSyncDao(): PendingSyncDao
    abstract fun customCatalogItemDao(): CustomCatalogItemDao

    companion object {
        private val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE sales_invoices ADD COLUMN amountPaid REAL NOT NULL DEFAULT 0.0")
                db.execSQL("UPDATE sales_invoices SET amountPaid = grandTotal WHERE isPending = 0")
            }
        }
        private val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS pending_sync (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, storeId TEXT NOT NULL, method TEXT NOT NULL, tableName TEXT NOT NULL, localId INTEGER NOT NULL, payload TEXT NOT NULL, createdAt INTEGER NOT NULL)")
            }
        }
        private val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE medicines ADD COLUMN isDivisible INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE medicines ADD COLUMN pillsPerStrip INTEGER DEFAULT NULL")
                db.execSQL("ALTER TABLE medicines ADD COLUMN stripsPerBox INTEGER DEFAULT NULL")
                db.execSQL("ALTER TABLE medicines ADD COLUMN packFormatRaw TEXT NOT NULL DEFAULT ''")
            }
        }

        private val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE sales_items ADD COLUMN soldUnitLabel TEXT NOT NULL DEFAULT ''")
            }
        }

        private val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Phase 1: master catalog rows are immutable and carry a stable
                // catalogId. Existing rows without one are legacy-only and stay
                // hidden from the catalog UI; no destructive data wipe is done.
                db.execSQL("ALTER TABLE medicines ADD COLUMN catalogId TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE batches ADD COLUMN catalogId TEXT NOT NULL DEFAULT ''")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_medicines_catalogId ON medicines(catalogId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_batches_catalogId ON batches(catalogId)")

                // Legacy cloud catalog writes are obsolete. Keep sales/expense
                // queue entries so pending bills are not lost during upgrade.
                db.execSQL("DELETE FROM pending_sync WHERE tableName IN ('cloud_medicines', 'cloud_batches')")
            }
        }

        private val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Expiry is month/year only. Legacy YYYY-MM-DD values keep their
                // year and month; the artificial end-of-month day is discarded.
                db.execSQL(
                    "UPDATE batches SET expiryDate = substr(expiryDate, 1, 7) " +
                        "WHERE length(expiryDate) > 7 " +
                        "AND expiryDate GLOB '[0-9][0-9][0-9][0-9]-[0-9][0-9]*'"
                )
            }
        }

        private val MIGRATION_13_14 = object : Migration(13, 14) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS custom_catalog_items (" +
                        "id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "catalogId TEXT NOT NULL, " +
                        "name TEXT NOT NULL, " +
                        "company TEXT NOT NULL, " +
                        "unit TEXT NOT NULL, " +
                        "category TEXT NOT NULL, " +
                        "lookupKey TEXT NOT NULL, " +
                        "source TEXT NOT NULL, " +
                        "createdAt INTEGER NOT NULL, " +
                        "updatedAt INTEGER NOT NULL" +
                        ")"
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS index_custom_catalog_items_catalogId " +
                        "ON custom_catalog_items(catalogId)"
                )
            }
        }

        private val MIGRATION_14_15 = object : Migration(14, 15) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Existing real batches stay stocked; bundled catalog placeholders
                // are explicitly unstocked and never trigger low-stock alerts.
                db.execSQL("ALTER TABLE batches ADD COLUMN stocked INTEGER NOT NULL DEFAULT 1")
                db.execSQL(
                    "UPDATE batches SET stocked = 0 " +
                        "WHERE upper(batchNumber) = 'CATALOG' " +
                        "AND expiryDate IN ('2099-12', '2099-12-31')"
                )
            }
        }

        private val instances = ConcurrentHashMap<String, AppDatabase>()

        /**
         * Each signed-in store gets its own on-device database. This prevents data from one
         * account being visible after another account signs in on the same phone.
         */
        fun getInstance(context: Context, accountIdentifier: String? = SupabaseManager.getLoggedInAccountIdentifier(context)): AppDatabase {
            val databaseName = databaseNameFor(accountIdentifier)
            return instances.getOrPut(databaseName) {
                Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    databaseName
                )
                    .addMigrations(
                        MIGRATION_7_8,
                        MIGRATION_8_9,
                        MIGRATION_9_10,
                        MIGRATION_10_11,
                        MIGRATION_11_12,
                        MIGRATION_12_13,
                        MIGRATION_13_14,
                        MIGRATION_14_15
                    )
                    .build()
            }
        }

        private fun databaseNameFor(accountIdentifier: String?): String {
            val stableAccountId = accountIdentifier?.trim()?.lowercase().orEmpty()
            if (stableAccountId.isBlank()) return "btm_tracker_signed_out.db"

            val digest = MessageDigest.getInstance("SHA-256")
                .digest(stableAccountId.toByteArray())
                .joinToString("") { byte -> "%02x".format(byte) }
            return "btm_tracker_$digest.db"
        }
    }
}
