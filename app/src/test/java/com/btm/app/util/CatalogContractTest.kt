package com.btm.app.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class CatalogContractTest {

    @Test
    fun catalogIdIsStableSha256Prefix() {
        // First row of the checked-in v2 catalog: A Clo SP Tablet | Biosans Lifecare | Strip (10 pills)
        assertEquals(
            "98E73C078B95C5B6",
            CatalogId.forTriple("A Clo SP Tablet", "Biosans Lifecare", "Strip (10 pills)")
        )
        assertEquals(16, CatalogId.forTriple("X", "Y", "Z").length)
        assertTrue(CatalogId.forTriple("X", "Y", "Z").all { it in '0'..'9' || it in 'A'..'F' })
    }

    @Test
    fun bundledCatalogHas3000UniqueCatalogIdsAndBarcodes() {
        val file = listOf(
            File("src/main/assets/medicine_catalog.json"),
            File("app/src/main/assets/medicine_catalog.json")
        ).firstOrNull { it.isFile }
            ?: throw AssertionError("medicine_catalog.json not found from test working directory")

        val text = file.readText(Charsets.UTF_8)
        assertTrue("Catalog must be schema v2", REGEX_SCHEMA.containsMatchIn(text))

        val ids = REGEX_CATALOG_ID.findAll(text).map { it.groupValues[1] }.toList()
        assertEquals(3000, ids.size)
        assertEquals(3000, ids.toSet().size)

        val barcodes = REGEX_BARCODE.findAll(text).map { it.groupValues[1] }.toList()
        assertEquals(3000, barcodes.size)
        assertEquals(3000, barcodes.toSet().size)
    }

    @Test
    fun bundledCatalogRowsArePlaceholderOnlyWithNoPrices() {
        val file = catalogFile()
        val blocks = jsonObjectBlocks(file.readText(Charsets.UTF_8))
        assertEquals(3000, blocks.size)
        blocks.forEach { block ->
            assertEquals("CATALOG", stringField(block, "batchNumber"))
            assertEquals("2099-12", stringField(block, "expiryDate"))
            assertEquals("0", numberField(block, "stockQuantity"))
            assertEquals("pills", stringField(block, "stockQuantityUnit"))
            assertEquals("0", numberField(block, "purchasePrice"))
            assertEquals("0", numberField(block, "mrp"))
        }
    }

    @Test
    fun checkedInBillDraftsUseV2Identity() {
        val file = listOf(
            File("form_drafts.json"),
            File("../form_drafts.json")
        ).firstOrNull { it.isFile }
            ?: throw AssertionError("form_drafts.json not found from test working directory")
        val text = file.readText(Charsets.UTF_8)
        assertTrue("Draft file must be schema v2", REGEX_SCHEMA.containsMatchIn(text))
        val blocks = jsonObjectBlocks(text)
        assertEquals(5, blocks.size)
        blocks.forEach { block ->
            val name = stringField(block, "name")
            val company = stringField(block, "company")
            val unit = stringField(block, "unit")
            assertEquals(CatalogId.forTriple(name, company, unit), stringField(block, "catalog_id"))
            assertTrue(
                REGEX_EXPIRY_MONTH.matchEntire(stringField(block, "expiryDate")) != null
            )
        }
        val ids = REGEX_CATALOG_ID.findAll(text).map { it.groupValues[1] }.toList()
        assertEquals(5, ids.size)
        assertEquals(5, ids.toSet().size)
    }

    @Test
    fun billDraftUnmatchedReasonContainsCatalogId() {
        val identity = BillImportRules.identity("Ciplox Eye/Ear Drops", "CIPLA", "10ML")
        assertTrue(BillImportRules.rejectionReason(identity).contains(identity.catalogId))
        assertEquals("Ciplox Eye/Ear Drops", identity.name)
        assertEquals("CIPLA", identity.company)
        assertEquals("10ML", identity.unit)
    }

    private fun catalogFile(): File = listOf(
        File("src/main/assets/medicine_catalog.json"),
        File("app/src/main/assets/medicine_catalog.json")
    ).firstOrNull { it.isFile }
        ?: throw AssertionError("medicine_catalog.json not found from test working directory")

    private fun jsonObjectBlocks(text: String): List<String> =
        Regex("\\{[^{}]+\\}").findAll(text).map { it.value }.toList()

    private fun stringField(block: String, key: String): String =
        Regex("\"$key\"\\s*:\\s*\"([^\"]*)\"")
            .find(block)?.groupValues[1]
            ?: throw AssertionError("Missing string field $key in $block")

    private fun numberField(block: String, key: String): String =
        Regex("\"$key\"\\s*:\\s*(-?[0-9]+(?:\\.[0-9]+)?)")
            .find(block)?.groupValues[1]
            ?: throw AssertionError("Missing numeric field $key in $block")

    private companion object {
        val REGEX_SCHEMA = Regex("\"schemaVersion\"\\s*:\\s*2")
        val REGEX_CATALOG_ID = Regex("\"catalog_id\"\\s*:\\s*\"([0-9A-F]{16})\"")
        val REGEX_BARCODE = Regex("\"barcode\"\\s*:\\s*\"(BTM-[0-9A-F]{12})\"")
        val REGEX_EXPIRY_MONTH = Regex("\\d{4}-\\d{2}")
    }
}
