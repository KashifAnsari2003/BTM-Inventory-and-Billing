package com.btm.app.util

/** Pure rules used by bill OCR rows before they touch the catalog overlay. */
object BillImportRules {
    data class DraftIdentity(
        val name: String,
        val company: String,
        val unit: String,
        val catalogId: String
    )

    fun identity(name: String, company: String, unit: String): DraftIdentity {
        val cleanName = name.trim()
        val cleanCompany = company.trim()
        val cleanUnit = unit.trim().ifBlank { "Strip" }
        return DraftIdentity(
            name = cleanName,
            company = cleanCompany,
            unit = cleanUnit,
            catalogId = CatalogId.forTriple(cleanName, cleanCompany, cleanUnit)
        )
    }

    fun rejectionReason(identity: DraftIdentity): String =
        "Not found in catalog (${identity.catalogId})"
}
