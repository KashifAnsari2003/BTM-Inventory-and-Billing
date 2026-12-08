package com.btm.app.util

import com.btm.app.data.BatchEntity
import com.btm.app.data.MedicineEntity

object StockUtils {
    fun stockUnitFor(
        stockType: String,
        sizeVal: String,
        containerType: String = "Vial",
        customUnit: String = ""
    ): String = when (stockType) {
        "Single pill" -> "Pill"
        "Strip" -> "Strip (${sizeVal.toIntOrNull()?.coerceAtLeast(1) ?: 10} pills)"
        "Liquid / Injection", "Liquid (ml)" -> {
            val container = containerType.trim().ifBlank { "Vial" }
            val ml = sizeVal.toIntOrNull()?.coerceAtLeast(1) ?: (if (container.contains("Vial", true) || container.contains("Ampoule", true)) 2 else 100)
            "$container ($ml ml)"
        }
        else -> customUnit.trim().ifBlank { "Other" }
    }

    fun parseStockType(unit: String): Quadruple<String, String, String, String> {
        return when {
            unit.equals("Pill", ignoreCase = true) -> Quadruple("Single pill", "10", "Pill", "")
            unit.startsWith("Strip", ignoreCase = true) -> {
                val pills = Regex("""\d+""").find(unit)?.value ?: "10"
                Quadruple("Strip", pills, "Strip", "")
            }
            isLiquidUnit(unit) -> {
                val ml = Regex("""\d+""").find(unit)?.value ?: "2"
                val container = when {
                    unit.contains("Ampoule", ignoreCase = true) -> "Ampoule"
                    unit.contains("Vial", ignoreCase = true) -> "Vial"
                    unit.contains("Bottle", ignoreCase = true) -> "Bottle"
                    unit.contains("Pack", ignoreCase = true) -> "Pack"
                    else -> if ((ml.toIntOrNull() ?: 100) <= 20) "Vial" else "Bottle"
                }
                Quadruple("Liquid / Injection", ml, container, "")
            }
            else -> Quadruple("Other", "10", "Other", unit)
        }
    }

    /** Only strip/pill products can be sold loose. Packs, bottles, tubes, sachets are whole-unit items. */
    fun isStripBased(unit: String): Boolean {
        val trimmed = unit.trim()
        return trimmed.equals("Pill", ignoreCase = true) ||
            trimmed.equals("Single pill", ignoreCase = true) ||
            trimmed.startsWith("Strip", ignoreCase = true)
    }

    /** Number of single pills/pieces in one sale unit (strip), never less than 1. */
    fun pillsPerPack(medicine: MedicineEntity): Int =
        if (isStripBased(medicine.unit)) {
            (medicine.pillsPerStrip ?: parsePiecesPerPack(medicine.unit)).coerceAtLeast(1)
        } else {
            1
        }

    /**
     * Low stock means the shop actually stocked this medicine and its real
     * (non-placeholder) stock has fallen to the configured minimum.
     *
     * Catalog-only rows (only the zero-stock "CATALOG" placeholder batch) are
     * never low stock — otherwise a fresh 3,000-item catalog import would flag
     * every medicine and every reorder/notification.
     */
    fun isLowStock(medicine: MedicineEntity, batches: List<BatchEntity>): Boolean {
        if (!StockSyncRules.hasTrackedStock(batches)) return false
        return StockSyncRules.trackedStockPills(batches) <=
            medicine.minStockLevel * pillsPerPack(medicine)
    }

    fun isLiquidUnit(unit: String): Boolean {
        return unit.startsWith("Bottle", ignoreCase = true) ||
                unit.startsWith("Vial", ignoreCase = true) ||
                unit.startsWith("Ampoule", ignoreCase = true) ||
                unit.startsWith("Pack", ignoreCase = true) ||
                unit.contains("ml", ignoreCase = true)
    }

    fun extractContainerName(unit: String): String {
        return when {
            unit.contains("Ampoule", ignoreCase = true) -> "ampoule"
            unit.contains("Vial", ignoreCase = true) -> "vial"
            unit.contains("Bottle", ignoreCase = true) -> "bottle"
            unit.contains("Pack", ignoreCase = true) -> "pack"
            unit.startsWith("Tube", ignoreCase = true) -> "tube"
            unit.startsWith("Sachet", ignoreCase = true) -> "sachet"
            unit.startsWith("Strip", ignoreCase = true) -> "strip"
            unit.equals("Pill", ignoreCase = true) -> "pill"
            isLiquidUnit(unit) -> {
                val ml = Regex("""\d+""").find(unit)?.value?.toIntOrNull() ?: 100
                if (ml <= 20) "vial" else "bottle"
            }
            else -> unit.lowercase()
        }
    }

    fun stockShortLabel(unit: String): String {
        val name = extractContainerName(unit)
        return when (name) {
            "vial" -> "vials"
            "ampoule" -> "ampoules"
            "bottle" -> "bottles"
            "tube" -> "tubes"
            "sachet" -> "sachets"
            "pack" -> "packs"
            "strip" -> "strips"
            "pill" -> "pills"
            else -> name
        }
    }

    /** Human-readable unit for a sale line, e.g. "1 Strip", "5 Pills", "2 Bottles". */
    fun saleQuantityLabel(unit: String, quantity: Int, isLoose: Boolean): String {
        val label = when {
            isLoose -> if (quantity == 1) "Pill" else "Pills"
            unit.equals("Pill", ignoreCase = true) ||
                unit.equals("Single pill", ignoreCase = true) ->
                if (quantity == 1) "Pill" else "Pills"
            isStripBased(unit) -> if (quantity == 1) "Strip" else "Strips"
            quantity == 1 -> extractContainerName(unit).replaceFirstChar { it.uppercase() }
            else -> stockShortLabel(unit).replaceFirstChar { it.uppercase() }
        }
        return "$quantity $label"
    }

    /** Unit-only part of [saleQuantityLabel], for a dedicated receipt column. */
    fun saleUnitLabel(unit: String, quantity: Int, isLoose: Boolean): String =
        saleQuantityLabel(unit, quantity, isLoose).substringAfter(' ')

    fun stockDescription(unit: String): String = when {
        unit.startsWith("Strip", ignoreCase = true) -> unit
        unit.equals("Pill", ignoreCase = true) -> "Single pills"
        unit.startsWith("Vial", ignoreCase = true) ||
                unit.startsWith("Ampoule", ignoreCase = true) ||
                unit.startsWith("Bottle", ignoreCase = true) ||
                unit.startsWith("Pack", ignoreCase = true) -> unit
        unit.contains("ml", ignoreCase = true) -> {
            val ml = Regex("""\d+""").find(unit)?.value ?: "2"
            val container = if ((ml.toIntOrNull() ?: 100) <= 20) "Vial" else "Bottle"
            "$container ($ml ml)"
        }
        else -> unit
    }

    fun displayNameWithNameAndMl(name: String, unit: String): String {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return ""

        if (isLiquidUnit(unit)) {
            val mlVal = Regex("""\d+""").find(unit)?.value
            if (mlVal != null) {
                val hasMl = trimmed.contains("ml", ignoreCase = true)
                if (!hasMl) {
                    return "$trimmed ($mlVal ml)"
                }
            }
        }
        return trimmed
    }

    fun formatPackUnit(packUnit: String, piecesInside: Int): String {
        val qty = piecesInside.coerceAtLeast(1)
        val cleanPack = packUnit.trim().ifBlank { "Strip" }
        return when (cleanPack.lowercase()) {
            "strip" -> if (qty == 1) "Strip (1 pill)" else "Strip ($qty pills)"
            "bottle" -> if (qty > 1) "Bottle ($qty ml)" else "Bottle"
            "tube" -> if (qty > 1) "Tube ($qty g)" else "Tube"
            "sachet" -> if (qty > 1) "Sachet ($qty)" else "Sachet"
            "pack" -> if (qty > 1) "Pack ($qty)" else "Pack"
            else -> if (qty > 1) "$cleanPack ($qty)" else cleanPack
        }
    }

    fun parsePackStructure(unit: String): Pair<String, Int> {
        val trimmed = unit.trim()
        if (trimmed.equals("Pill", ignoreCase = true) || trimmed.equals("Single pill", ignoreCase = true)) {
            return Pair("Strip", 1)
        }
        val digits = Regex("""\d+""").find(trimmed)?.value?.toIntOrNull()
        return when {
            trimmed.startsWith("Strip", ignoreCase = true) -> Pair("Strip", digits ?: 10)
            trimmed.startsWith("Bottle", ignoreCase = true) || trimmed.startsWith("Vial", ignoreCase = true) || trimmed.startsWith("Ampoule", ignoreCase = true) ->
                Pair("Bottle", digits ?: 1)
            trimmed.startsWith("Tube", ignoreCase = true) -> Pair("Tube", digits ?: 1)
            trimmed.startsWith("Sachet", ignoreCase = true) -> Pair("Sachet", digits ?: 1)
            trimmed.startsWith("Pack", ignoreCase = true) -> Pair("Pack", digits ?: 1)
            else -> Pair("Strip", digits ?: 1)
        }
    }

    fun parsePiecesPerPack(unit: String): Int {
        val trimmed = unit.trim()
        if (trimmed.startsWith("Strip", ignoreCase = true)) {
            val digits = Regex("""\d+""").find(trimmed)?.value?.toIntOrNull()
            return digits ?: 10
        }
        return 1
    }

    fun formatStockDisplay(totalBasePills: Int, pillsPerStrip: Int, unit: String): String {
        if (pillsPerStrip > 1) {
            val strips = totalBasePills / pillsPerStrip
            val pills = totalBasePills % pillsPerStrip
            val stripLabel = if (strips == 1) "Strip" else "Strips"
            val pillLabel = if (pills == 1) "Pill" else "Pills"
            return when {
                strips > 0 && pills > 0 -> "$strips $stripLabel + $pills $pillLabel"
                strips > 0 -> "$strips $stripLabel ($totalBasePills pills)"
                else -> "$pills $pillLabel"
            }
        } else {
            val label = if (totalBasePills == 1) extractContainerName(unit) else stockShortLabel(unit)
            return "$totalBasePills $label"
        }
    }

    fun stockDisplayWithVolume(stockQuantity: Int, unit: String): String =
        stockDisplayWithBreakdown(stockQuantity, unit)

    fun stockDisplayWithBreakdown(stockQuantity: Int, unit: String): String {
        val pps = parsePiecesPerPack(unit)

        if (pps > 1) {
            val strips = stockQuantity / pps
            val loose = stockQuantity % pps
            val stripNoun = if (strips == 1) "strip" else "strips"
            val pillNoun = if (loose == 1) "pill" else "pills"
            return when {
                strips > 0 && loose > 0 -> "$strips $stripNoun + $loose $pillNoun ($stockQuantity pills total)"
                strips > 0 -> "$strips $stripNoun ($stockQuantity pills total)"
                else -> "$stockQuantity pills"
            }
        }

        val base = formatStockDisplay(stockQuantity, 1, unit)
        if (!isLiquidUnit(unit)) return base

        val perUnit = Regex("""\d+""").find(unit)?.value?.toIntOrNull()
            ?: if (unit.contains("Vial", ignoreCase = true) || unit.contains("Ampoule", ignoreCase = true)) 2 else 100
        return "$base (${stockQuantity * perUnit} ml total)"
    }
}

data class Quadruple<A, B, C, D>(
    val first: A,
    val second: B,
    val third: C,
    val fourth: D
)
