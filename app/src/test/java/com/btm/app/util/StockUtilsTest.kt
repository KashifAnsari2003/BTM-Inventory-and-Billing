package com.btm.app.util

import com.btm.app.data.BatchEntity
import com.btm.app.data.MedicineEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StockUtilsTest {

    @Test
    fun testStockUnitForInjectionAndLiquid() {
        val vial = StockUtils.stockUnitFor("Liquid / Injection", "2", "Vial", "")
        assertEquals("Vial (2 ml)", vial)

        val ampoule = StockUtils.stockUnitFor("Liquid / Injection", "5", "Ampoule", "")
        assertEquals("Ampoule (5 ml)", ampoule)

        val bottle = StockUtils.stockUnitFor("Liquid / Injection", "100", "Bottle", "")
        assertEquals("Bottle (100 ml)", bottle)
    }

    @Test
    fun testStockUnitForStripAndPill() {
        val strip = StockUtils.stockUnitFor("Strip", "6", "Strip", "")
        assertEquals("Strip (6 pills)", strip)

        val pill = StockUtils.stockUnitFor("Single pill", "1", "Pill", "")
        assertEquals("Pill", pill)

        val custom = StockUtils.stockUnitFor("Other", "1", "Other", "Box")
        assertEquals("Box", custom)
    }

    @Test
    fun testParseStockType() {
        val (type1, size1, container1, _) = StockUtils.parseStockType("Vial (2 ml)")
        assertEquals("Liquid / Injection", type1)
        assertEquals("2", size1)
        assertEquals("Vial", container1)

        val (type2, size2, container2, _) = StockUtils.parseStockType("Ampoule (5 ml)")
        assertEquals("Liquid / Injection", type2)
        assertEquals("5", size2)
        assertEquals("Ampoule", container2)

        val (type3, size3, container3, _) = StockUtils.parseStockType("Bottle (100 ml)")
        assertEquals("Liquid / Injection", type3)
        assertEquals("100", size3)
        assertEquals("Bottle", container3)
    }

    @Test
    fun testDisplayNameWithNameAndMl() {
        // Appends (100 ml) when not present
        assertEquals("Cough Syrup (100 ml)", StockUtils.displayNameWithNameAndMl("Cough Syrup", "Bottle (100 ml)"))

        // Does not append duplicate ml if already present in title
        assertEquals("PCM Injection 2ml", StockUtils.displayNameWithNameAndMl("PCM Injection 2ml", "Vial (2 ml)"))

        // Leaves non-liquid names unchanged
        assertEquals("Paracetamol 650", StockUtils.displayNameWithNameAndMl("Paracetamol 650", "Strip (10 pills)"))
    }

    @Test
    fun testStockDisplayWithBreakdown() {
        // 10 vials of 2 ml = 20 ml total volume
        assertEquals("10 vials (20 ml total)", StockUtils.stockDisplayWithBreakdown(10, "Vial (2 ml)"))

        // 1 vial of 2 ml
        assertEquals("1 vial (2 ml total)", StockUtils.stockDisplayWithBreakdown(1, "Vial (2 ml)"))

        // 5 bottles of 100 ml = 500 ml total volume
        assertEquals("5 bottles (500 ml total)", StockUtils.stockDisplayWithBreakdown(5, "Bottle (100 ml)"))

        // Stock is stored as base pills: 10 pills of a 6-pill strip = 1 strip + 4 pills
        assertEquals("1 strip + 4 pills (10 pills total)", StockUtils.stockDisplayWithBreakdown(10, "Strip (6 pills)"))

        // 10 base pills of a 10-pill strip = 1 strip
        assertEquals("1 strip (10 pills total)", StockUtils.stockDisplayWithBreakdown(10, "Strip (10 pills)"))

        // Single pills
        assertEquals("15 pills", StockUtils.stockDisplayWithBreakdown(15, "Pill"))
        assertEquals("1 pill", StockUtils.stockDisplayWithBreakdown(1, "Pill"))
    }

    @Test
    fun testPackUnitFormattingAndParsing() {
        assertEquals("Strip (15 pills)", StockUtils.formatPackUnit("Strip", 15))
        assertEquals("Bottle (200 ml)", StockUtils.formatPackUnit("Bottle", 200))
        assertEquals("Pack", StockUtils.formatPackUnit("Pack", 1))
        assertEquals("Tube", StockUtils.formatPackUnit("Tube", 1))
        assertEquals("Sachet", StockUtils.formatPackUnit("Sachet", 1))
        assertEquals("Pack (30)", StockUtils.formatPackUnit("Pack", 30))

        assertEquals(Pair("Strip", 15), StockUtils.parsePackStructure("Strip (15 pills)"))
        assertEquals(Pair("Bottle", 200), StockUtils.parsePackStructure("Bottle (200 ml)"))
        assertEquals(Pair("Pack", 1), StockUtils.parsePackStructure("Pack"))
        assertEquals(Pair("Pack", 1), StockUtils.parsePackStructure("Pack (1)"))

        assertEquals(15, StockUtils.parsePiecesPerPack("Strip (15 pills)"))
        assertEquals(1, StockUtils.parsePiecesPerPack("Bottle (200 ml)"))
        assertEquals(1, StockUtils.parsePiecesPerPack("Pack"))
        assertEquals(1, StockUtils.parsePiecesPerPack("Pack (1)"))
    }

    @Test
    fun testLowStockIgnoresNeverStockedCatalogItems() {
        val stripMedicine = MedicineEntity(name = "Paracetamol", unit = "Strip (10 pills)", minStockLevel = 10)

        // A fresh catalog import only has the zero-stock CATALOG placeholder.
        val placeholder = BatchEntity(
            medicineId = 1,
            batchNumber = "CATALOG",
            expiryDate = "2099-12",
            stockQuantity = 0
        )
        assertFalse(StockUtils.isLowStock(stripMedicine, emptyList()))
        assertFalse(StockUtils.isLowStock(stripMedicine, listOf(placeholder)))

        // Once the shop stocks it, zero remaining is a real low-stock alert.
        val soldOut = BatchEntity(
            medicineId = 1,
            batchNumber = "B1",
            expiryDate = "2028-05",
            stockQuantity = 0
        )
        assertTrue(StockUtils.isLowStock(stripMedicine, listOf(placeholder, soldOut)))

        // 10 strips x 10 pills = 100 pills minimum.
        assertTrue(StockUtils.isLowStock(stripMedicine, listOf(soldOut.copy(stockQuantity = 100))))
        assertFalse(StockUtils.isLowStock(stripMedicine, listOf(soldOut.copy(stockQuantity = 110))))
    }

    @Test
    fun testLowStockIgnoresUnstockedCustomBatches() {
        val medicine = MedicineEntity(name = "Custom 500", unit = "Strip (10 pills)", minStockLevel = 10)
        val unstocked = BatchEntity(
            medicineId = 3,
            batchNumber = "CUSTOM1",
            expiryDate = "2028-05",
            stockQuantity = 0,
            stocked = false
        )
        assertFalse(StockUtils.isLowStock(medicine, listOf(unstocked)))

        // Once the shop actually stocks it, zero remaining becomes a real alert.
        assertTrue(StockUtils.isLowStock(medicine, listOf(unstocked.copy(stocked = true))))
    }

    @Test
    fun testLowStockForWholeUnitProducts() {
        val bottle = MedicineEntity(name = "Syrup", unit = "Bottle (100 ml)", minStockLevel = 5)
        val batch = BatchEntity(medicineId = 2, batchNumber = "B1", expiryDate = "2028-05", stockQuantity = 0)

        assertTrue(StockUtils.isLowStock(bottle, listOf(batch.copy(stockQuantity = 5))))
        assertFalse(StockUtils.isLowStock(bottle, listOf(batch.copy(stockQuantity = 6))))
    }

    @Test
    fun testSaleUnitLabelsFollowProductNature() {
        assertEquals("1 Strip", StockUtils.saleQuantityLabel("Strip (10 pills)", 1, false))
        assertEquals("2 Strips", StockUtils.saleQuantityLabel("Strip (10 pills)", 2, false))
        assertEquals("5 Pills", StockUtils.saleQuantityLabel("Strip (10 pills)", 5, true))
        assertEquals("1 Bottle", StockUtils.saleQuantityLabel("Bottle (100 ml)", 1, false))
        assertEquals("2 Bottles", StockUtils.saleQuantityLabel("Bottle (100 ml)", 2, false))
        assertEquals("1 Tube", StockUtils.saleQuantityLabel("Tube (30 g)", 1, false))
        assertEquals("3 Sachets", StockUtils.saleQuantityLabel("Sachet", 3, false))
        assertEquals("2 Packs", StockUtils.saleQuantityLabel("Pack (30)", 2, false))

        assertEquals("Strip", StockUtils.saleUnitLabel("Strip (10 pills)", 1, false))
        assertEquals("Pills", StockUtils.saleUnitLabel("Strip (10 pills)", 5, true))
    }
}
