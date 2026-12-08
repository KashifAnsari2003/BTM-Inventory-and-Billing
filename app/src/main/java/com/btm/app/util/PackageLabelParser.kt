package com.btm.app.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import android.util.Log
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.time.YearMonth
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

enum class FieldConfidence { HIGH, MEDIUM }

data class LabelLine(
    val text: String,
    val left: Float,
    val right: Float,
    val top: Float,
    val bottom: Float
) {
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f
    val height: Float get() = bottom - top
    val width: Float get() = right - left
}

data class FieldSuggestion(
    val value: String,
    val confidence: FieldConfidence
)

data class PackSuggestion(
    val unit: String,
    val piecesInside: Int,
    val raw: String,
    val confidence: FieldConfidence
)

data class KnownProduct(
    val name: String,
    val company: String,
    val unit: String,
    val piecesInside: Int
)

data class PackageScanResult(
    val name: FieldSuggestion?,
    val company: FieldSuggestion?,
    val generic: FieldSuggestion?,
    val pack: PackSuggestion?,
    val batch: FieldSuggestion?,
    val expiry: FieldSuggestion?,
    val mrp: FieldSuggestion?,
    val unassigned: List<String>
) {
    /** Front photo is enough when the three deal-making fields are present. */
    fun canSkipBack(): Boolean =
        name?.confidence == FieldConfidence.HIGH && mrp != null && expiry != null
}

object PackageLabelParser {

    private val PRODUCT_ANCHOR = Regex(
        "\\b(?:BRAND\\s+NAME|PRODUCT\\s+NAME|MEDICINE\\s+NAME|TRADE\\s+NAME|BRAND|PRODUCT)(?![A-Z0-9])",
        RegexOption.IGNORE_CASE
    )
    private val GENERIC_ANCHOR = Regex(
        "\\b(?:COMPOSITION|ACTIVE\\s+INGREDIENT|CONTAINS|SALT|GENERIC)(?![A-Z0-9])",
        RegexOption.IGNORE_CASE
    )
    private val COMPANY_ANCHOR = Regex(
        "\\b(?:MANUFACTURED\\s+BY|MANUFACTURER|MARKETED\\s+BY|MKT\\s+BY|MFG\\s+BY|MFG|MFR|MFC|COMPANY|COMP\\.?|CO\\.?)(?![A-Z0-9])",
        RegexOption.IGNORE_CASE
    )
    private val BATCH_ANCHOR = Regex(
        "\\b(?:BATCH\\s*(?:NO|NUMBER|CODE)?|B\\.?\\s*NO|LOT\\s*(?:NO)?)(?![A-Z0-9])",
        RegexOption.IGNORE_CASE
    )
    private val EXPIRY_ANCHOR = Regex(
        "\\b(?:EXP(?:IRY)?(?:\\s+DATE)?|USE\\s+BEFORE|DUE\\s+DATE)(?![A-Z0-9])",
        RegexOption.IGNORE_CASE
    )
    private val MRP_ANCHOR = Regex(
        "\\b(?:M\\.?R\\.?P\\.?|RETAIL\\s+PRICE|PRICE|RS\\.?)(?![A-Z0-9])",
        RegexOption.IGNORE_CASE
    )
    private val PACK_ANCHOR = Regex(
        "\\b(?:PACK(?:\\s+SIZE|ING)?|NET\\s+CONTENT)(?![A-Z0-9])",
        RegexOption.IGNORE_CASE
    )

    private val DATE_TOKEN = Regex("(?i)\\b(\\d{1,2})[/-](\\d{2,4})\\b")
    private val NUMBER_TOKEN = Regex("\\d{1,5}(?:[.,]\\d{1,2})?")
    private val BATCH_TOKEN = Regex("^[A-Z0-9]{4,12}$")
    private val PACK_TOKEN = Regex(
        "(?i)\\b(\\d+(?:\\.\\d+)?)\\s*(TABS?|TABLETS?|CAPS?|CAPSULES?|PILLS?|S|ML|GM|G|PADS?|UNITS?|PACK)\\b"
    )
    private val STRENGTH_TOKEN = Regex("(?i)\\b\\d+(?:\\.\\d+)?\\s*(MG|MCG|GM|ML|%)\\b")

    // Standalone words that look large on a strip but are never the product name.
    private val PRODUCT_BLACKLIST = Regex(
        "(?i)\\b(SCHEDULE\\s*H1?|SCHEDULE\\s*G|RX|KEEP\\s+OUT\\s+OF\\s+REACH|" +
            "FOR\\s+EXTERNAL\\s+USE|WARNING|CAUTION|IP|BP|USP|NEW|FREE|" +
            "BATCH|EXPIRY|MRP|LOT|MANUFACTURED|MARKETED)\\b"
    )
    private val LEGAL_SUFFIX = Regex("(?i)\\b(PRIVATE|PVT|LTD|LIMITED|LLP|CO|COMPANY|INDIA)\\b")

    suspend fun loadBitmap(context: Context, uri: Uri, maxDimension: Int = 2200): Bitmap? =
        withContext(Dispatchers.IO) {
            try {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                context.contentResolver.openInputStream(uri)?.use { input ->
                    BitmapFactory.decodeStream(input, null, bounds)
                }
                var sample = 1
                while (maxOf(bounds.outWidth, bounds.outHeight) / sample > maxDimension) sample *= 2

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    val source = ImageDecoder.createSource(context.contentResolver, uri)
                    ImageDecoder.decodeBitmap(source) { decoder, _, _ ->
                        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                        decoder.setTargetSampleSize(sample)
                    }.copy(Bitmap.Config.ARGB_8888, false)
                } else {
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        BitmapFactory.decodeStream(
                            stream,
                            null,
                            BitmapFactory.Options().apply { inSampleSize = sample }
                        )
                    }
                }
            } catch (_: Exception) {
                null
            }
        }

    suspend fun readLines(bitmap: Bitmap): List<LabelLine> = withContext(Dispatchers.Default) {
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        try {
            var best = emptyList<LabelLine>()
            var bestScore = Int.MIN_VALUE
            for (degrees in intArrayOf(0, 90, 180, 270)) {
                val rotated = if (degrees == 0) bitmap else rotateBitmap(bitmap, degrees.toFloat())
                val lines = recognizer.process(InputImage.fromBitmap(rotated, 0)).awaitResult().extractLines()
                val score = orientationScore(lines)
                if (rotated !== bitmap) rotated.recycle()
                // Strict '>' keeps 0 degrees as the winner on an equal score.
                if (score > bestScore) {
                    bestScore = score
                    best = lines
                }
            }
            Log.d("PackageScanDebug", "ROTATION_SCORE=$bestScore LINES=${best.size}")
            best
        } finally {
            recognizer.close()
        }
    }

    fun parse(
        lines: List<LabelLine>,
        knownCompanies: Set<String> = emptySet(),
        knownProducts: List<KnownProduct> = emptyList()
    ): PackageScanResult {
        val used = mutableSetOf<Int>()
        val knownCompanyKeys = knownCompanies.map(::companyKey).filter { it.isNotBlank() }.toSet()
        val knownByProductName = knownProducts.associateBy { productKey(it.name) }

        val name = findName(lines, used, knownByProductName)
        val company = findCompany(lines, used, knownCompanyKeys, knownByProductName, name)
        val generic = findGeneric(lines, used)
        val pack = findPack(lines, used, knownByProductName, name)
        val batch = findBatch(lines, used)
        val expiry = findExpiry(lines, used)
        val mrp = findMrp(lines, used)

        val unassigned = lines.mapIndexedNotNull { index, line ->
            val text = line.text.trim()
            if (index in used || text.length < 3 || PRODUCT_BLACKLIST.containsMatchIn(text)) null else text
        }.distinct().take(5)

        return PackageScanResult(
            name = name,
            company = company,
            generic = generic,
            pack = pack,
            batch = batch,
            expiry = expiry,
            mrp = mrp,
            unassigned = unassigned
        )
    }

    private fun findName(
        lines: List<LabelLine>,
        used: MutableSet<Int>,
        known: Map<String, KnownProduct>
    ): FieldSuggestion? {
        val anchored = anchoredValue(lines, PRODUCT_ANCHOR, used)
        if (anchored != null) {
            val value = cleanValue(anchored.second)
            if (value.isNotBlank() && !PRODUCT_BLACKLIST.containsMatchIn(value)) {
                return FieldSuggestion(value, FieldConfidence.HIGH)
            }
        }

        val candidates = lines.mapIndexedNotNull { index, line ->
            val text = cleanValue(line.text)
            if (index in used || text.isBlank()) return@mapIndexedNotNull null
            if (PRODUCT_BLACKLIST.containsMatchIn(text)) return@mapIndexedNotNull null
            if (DATE_TOKEN.containsMatchIn(text) || NUMBER_TOKEN.matchEntire(text.replace("₹", "").trim()) != null) {
                return@mapIndexedNotNull null
            }
            if (BATCH_TOKEN.matchEntire(text.uppercase()) != null) return@mapIndexedNotNull null
            val letters = text.count { it.isLetter() }.toFloat()
            if (letters / text.length.toFloat() < 0.55f) return@mapIndexedNotNull null
            val heightScore = line.height
            val topBonus = if (index < minOf(3, lines.size)) 12f else 0f
            Triple(heightScore + topBonus, index, text)
        }.sortedByDescending { it.first }

        val best = candidates.firstOrNull() ?: return null
        val key = productKey(best.third)
        val remembered = known[key] ?: known.entries.firstOrNull { (storedKey, _) ->
            key.length >= 6 && storedKey.length >= 6 && boundedEditDistance(key, storedKey, 2) <= 2
        }
        used.add(best.second)
        return FieldSuggestion(
            best.third,
            if (remembered != null) FieldConfidence.HIGH else FieldConfidence.MEDIUM
        )
    }

    private fun findCompany(
        lines: List<LabelLine>,
        used: MutableSet<Int>,
        knownCompanies: Set<String>,
        knownProducts: Map<String, KnownProduct>,
        name: FieldSuggestion?
    ): FieldSuggestion? {
        val anchored = anchoredValue(lines, COMPANY_ANCHOR, used)
        if (anchored != null) {
            val value = cleanValue(anchored.second)
            if (value.isNotBlank()) return FieldSuggestion(value, FieldConfidence.HIGH)
        }

        name?.value?.let { productName ->
            knownProducts[productKey(productName)]?.company?.takeIf { it.isNotBlank() }?.let {
                return FieldSuggestion(it, FieldConfidence.HIGH)
            }
        }

        for ((index, line) in lines.withIndex()) {
            if (index in used) continue
            val key = companyKey(line.text)
            if (key.isBlank()) continue
            if (key in knownCompanies) {
                used.add(index)
                return FieldSuggestion(cleanValue(line.text), FieldConfidence.MEDIUM)
            }
        }
        return null
    }

    private fun findGeneric(lines: List<LabelLine>, used: MutableSet<Int>): FieldSuggestion? {
        val anchored = anchoredValue(lines, GENERIC_ANCHOR, used)
        if (anchored != null) {
            val value = cleanValue(anchored.second)
            if (value.isNotBlank()) return FieldSuggestion(value, FieldConfidence.HIGH)
        }
        for ((index, line) in lines.withIndex()) {
            if (index in used) continue
            val text = cleanValue(line.text)
            if (text.length >= 6 && STRENGTH_TOKEN.containsMatchIn(text)) {
                used.add(index)
                return FieldSuggestion(text, FieldConfidence.MEDIUM)
            }
        }
        return null
    }

    /** Used when the operator types or taps a pack line into the preview field. */
    fun parsePack(raw: String): PackSuggestion? =
        packFromText(raw, FieldConfidence.MEDIUM)

    private fun findPack(
        lines: List<LabelLine>,
        used: MutableSet<Int>,
        knownProducts: Map<String, KnownProduct>,
        name: FieldSuggestion?
    ): PackSuggestion? {
        val anchored = anchoredValue(lines, PACK_ANCHOR, used)
        if (anchored != null) {
            val suggestion = packFromText(anchored.second, FieldConfidence.HIGH)
            if (suggestion != null) return suggestion
        }

        name?.value?.let { productName ->
            knownProducts[productKey(productName)]?.let { remembered ->
                return PackSuggestion(
                    normalizeUnit(remembered.unit),
                    remembered.piecesInside.coerceAtLeast(1),
                    remembered.unit,
                    FieldConfidence.HIGH
                )
            }
        }

        for ((index, line) in lines.withIndex()) {
            if (index in used) continue
            val suggestion = packFromText(line.text, FieldConfidence.MEDIUM)
            if (suggestion != null) {
                used.add(index)
                return suggestion
            }
        }
        return null
    }

    private fun findBatch(lines: List<LabelLine>, used: MutableSet<Int>): FieldSuggestion? {
        val anchored = anchoredValue(lines, BATCH_ANCHOR, used)
        if (anchored != null) {
            val value = cleanValue(anchored.second).uppercase()
            if (isBatchLike(value)) return FieldSuggestion(value, FieldConfidence.HIGH)
        }
        // Batch numbers are deliberately NOT run through the digit sanitizer.
        for ((index, line) in lines.withIndex()) {
            if (index in used) continue
            val value = cleanValue(line.text).uppercase()
            if (!isBatchLike(value)) continue
            if (DATE_TOKEN.containsMatchIn(value) || NUMBER_TOKEN.matchEntire(value) != null) continue
            used.add(index)
            return FieldSuggestion(value, FieldConfidence.MEDIUM)
        }
        return null
    }

    private fun findExpiry(lines: List<LabelLine>, used: MutableSet<Int>): FieldSuggestion? {
        val anchored = anchoredValue(lines, EXPIRY_ANCHOR, used)
        if (anchored != null) {
            val value = dateFromText(sanitizeNumeric(anchored.second))
            if (value != null) return FieldSuggestion(value, FieldConfidence.HIGH)
        }

        val found = mutableListOf<Pair<YearMonth, String>>()
        val lineIndexes = mutableMapOf<String, Int>()
        for ((index, line) in lines.withIndex()) {
            if (index in used) continue
            val text = sanitizeNumeric(line.text)
            for (match in DATE_TOKEN.findAll(text)) {
                val parsed = toYearMonth(match.groupValues[1], match.groupValues[2]) ?: continue
                found.add(parsed to toMonthYear(parsed))
                lineIndexes.putIfAbsent(toMonthYear(parsed), index)
            }
        }
        val now = YearMonth.now()
        val future = found.filter { it.first >= now }.maxByOrNull { it.first }
        if (future != null) {
            lineIndexes[future.second]?.let { used.add(it) }
            return FieldSuggestion(future.second, FieldConfidence.MEDIUM)
        }
        // All dates are in the past: never silently turn a MFG/licence date into expiry.
        return null
    }

    private fun findMrp(lines: List<LabelLine>, used: MutableSet<Int>): FieldSuggestion? {
        val anchored = anchoredValue(lines, MRP_ANCHOR, used)
        if (anchored != null) {
            val value = sanitizeNumeric(anchored.second)
            val number = NUMBER_TOKEN.find(value)?.value?.replace(',', '.')
            if (number != null) return FieldSuggestion(number, FieldConfidence.HIGH)
        }
        val candidates = lines.mapIndexedNotNull { index, line ->
            if (index in used) return@mapIndexedNotNull null
            val text = sanitizeNumeric(line.text)
            val number = NUMBER_TOKEN.find(text)?.value?.replace(',', '.') ?: return@mapIndexedNotNull null
            if (!text.contains("₹") && !text.contains(".") && !text.contains(",")) {
                return@mapIndexedNotNull null
            }
            Triple(number.toDoubleOrNull() ?: 0.0, index, number)
        }.filter { it.first > 0.0 }
        val best = candidates.maxByOrNull { it.first } ?: return null
        used.add(best.second)
        return FieldSuggestion(best.third, FieldConfidence.MEDIUM)
    }

    /** Same-line value first; if absent, take the aligned line directly below the anchor. */
    private fun anchoredValue(
        lines: List<LabelLine>,
        anchor: Regex,
        used: MutableSet<Int>
    ): Pair<Int, String>? {
        for ((index, line) in lines.withIndex()) {
            val match = anchor.find(line.text) ?: continue
            val inline = line.text.substring(match.range.last + 1).trim().trimStart(':', '-', '.', ' ', '/')
            if (inline.isNotBlank()) {
                used.add(index)
                return index to inline
            }
            val neighborIndex = lines.indices.firstOrNull { other ->
                other > index &&
                    lines[other].top >= line.bottom - 2f &&
                    lines[other].top <= line.bottom + maxOf(line.height * 2.2f, 34f) &&
                    absOf(lines[other].left - line.left) <= maxOf(line.width, lines[other].width, 60f)
            }
            if (neighborIndex != null) {
                used.add(index)
                used.add(neighborIndex)
                return neighborIndex to lines[neighborIndex].text
            }
            used.add(index)
        }
        return null
    }

    private fun orientationScore(lines: List<LabelLine>): Int {
        if (lines.isEmpty()) return -1000
        var score = lines.sumOf { it.text.length.coerceAtMost(80) } / 12
        for (line in lines) {
            val upper = line.text.uppercase()
            if (PRODUCT_ANCHOR.containsMatchIn(upper)) score += 40
            if (COMPANY_ANCHOR.containsMatchIn(upper)) score += 35
            if (BATCH_ANCHOR.containsMatchIn(upper)) score += 30
            if (EXPIRY_ANCHOR.containsMatchIn(upper)) score += 30
            if (MRP_ANCHOR.containsMatchIn(upper)) score += 25
            if (PACK_ANCHOR.containsMatchIn(upper)) score += 20
            if (DATE_TOKEN.containsMatchIn(upper)) score += 12
            if (PRODUCT_BLACKLIST.containsMatchIn(upper)) score -= 8
        }
        return score
    }

    private fun com.google.mlkit.vision.text.Text.extractLines(): List<LabelLine> {
        val result = mutableListOf<LabelLine>()
        for (block in textBlocks) {
            for (line in block.lines) {
                val box = line.boundingBox ?: continue
                val text = line.text.trim()
                if (text.isBlank()) continue
                result.add(
                    LabelLine(
                        text = text.replace(Regex("\\s+"), " "),
                        left = box.left.toFloat(),
                        right = box.right.toFloat(),
                        top = box.top.toFloat(),
                        bottom = box.bottom.toFloat()
                    )
                )
            }
        }
        return result.sortedBy { it.top }
    }

    private fun rotateBitmap(bitmap: Bitmap, degrees: Float): Bitmap {
        val matrix = Matrix().apply { postRotate(degrees) }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    private fun cleanValue(raw: String): String =
        raw.trim().trimStart(':', '-', '.', ' ', '/').trim().replace(Regex("\\s+"), " ")

    /** Numeric-only OCR repair. Batch numbers never go through this. */
    private fun sanitizeNumeric(raw: String): String = raw.uppercase()
        .replace('O', '0')
        .replace('S', '5')
        .replace('B', '8')
        .replace('I', '1')
        .replace('L', '1')

    private fun isBatchLike(value: String): Boolean =
        value.length in 4..12 && BATCH_TOKEN.matchEntire(value) != null &&
            value.any { it.isDigit() } && value.any { it.isLetter() } &&
            !PRODUCT_BLACKLIST.containsMatchIn(value)

    private fun packFromText(raw: String, confidence: FieldConfidence): PackSuggestion? {
        val match = PACK_TOKEN.find(raw) ?: return null
        val amount = match.groupValues[1].toFloatOrNull() ?: return null
        val qualifier = match.groupValues[2].uppercase()
        val (unit, pieces) = when {
            qualifier.startsWith("ML") -> "Bottle" to 1
            qualifier.startsWith("GM") || qualifier == "G" -> "Tube" to 1
            qualifier.startsWith("PAD") || qualifier.startsWith("UNIT") || qualifier == "PACK" ->
                "Pack" to amount.toInt().coerceAtLeast(1)
            else -> "Strip" to amount.toInt().coerceAtLeast(1)
        }
        return PackSuggestion(unit, pieces, cleanValue(match.value), confidence)
    }

    private fun normalizeUnit(raw: String): String = when {
        raw.contains("Bottle", ignoreCase = true) -> "Bottle"
        raw.contains("Tube", ignoreCase = true) -> "Tube"
        raw.contains("Sachet", ignoreCase = true) -> "Sachet"
        raw.contains("Pack", ignoreCase = true) -> "Pack"
        else -> "Strip"
    }

    private fun dateFromText(raw: String): String? {
        val match = DATE_TOKEN.find(raw) ?: return null
        val ym = toYearMonth(match.groupValues[1], match.groupValues[2]) ?: return null
        return toMonthYear(ym)
    }

    private fun toYearMonth(monthRaw: String, yearRaw: String): YearMonth? {
        val month = monthRaw.toIntOrNull() ?: return null
        if (month !in 1..12) return null
        var year = yearRaw.toIntOrNull() ?: return null
        if (yearRaw.length == 2) year += if (year <= 30) 2000 else 1900
        if (year !in 2000..2100) return null
        return YearMonth.of(year, month)
    }

    private fun toMonthYear(ym: YearMonth): String = "%02d/%04d".format(ym.monthValue, ym.year)

    private fun productKey(raw: String): String =
        raw.uppercase().replace(Regex("[^A-Z0-9]"), "")

    /** Shared normalization so app-side lists match the parser's company matching. */
    fun normalizeCompanyKey(raw: String): String = companyKey(raw)

    private fun companyKey(raw: String): String =
        LEGAL_SUFFIX.replace(raw.uppercase(), "")
            .replace(Regex("[^A-Z0-9]"), "")

    private fun absOf(value: Float): Float = if (value < 0f) -value else value

    private fun boundedEditDistance(a: String, b: String, max: Int): Int {
        if (a == b) return 0
        if (kotlin.math.abs(a.length - b.length) > max) return max + 1
        var previous = IntArray(b.length + 1) { it }
        var current = IntArray(b.length + 1)
        for (i in 1..a.length) {
            current[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                current[j] = minOf(current[j - 1] + 1, previous[j] + 1, previous[j - 1] + cost)
            }
            val swap = previous
            previous = current
            current = swap
        }
        return previous[b.length]
    }

    private suspend fun <T> Task<T>.awaitResult(): T = suspendCancellableCoroutine { continuation ->
        addOnSuccessListener { continuation.resume(it) }
        addOnFailureListener { continuation.resumeWithException(it) }
        addOnCanceledListener { continuation.cancel() }
    }
}
