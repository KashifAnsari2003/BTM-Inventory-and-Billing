package com.btm.app.util

import com.google.mlkit.vision.text.Text
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.round

/**
 * Kotlin port of the useful part of bill-lens (MIT):
 * https://github.com/satanrayshe/bill-lens
 *
 * Files ported:
 *  - app/src/core/ocrlines.js
 *  - app/src/core/textnorm.js  (only the helpers used by parse.js)
 *  - app/src/core/parse.js
 *
 * Deliberately not ported: matcher.js, NPPA price lists, Jan Aushadhi data and
 * the Tesseract/WebView UI. This parser only turns OCR word boxes into bill
 * line items; the app keeps its own ML Kit OCR, Room save and stock = 0 flow.
 */

data class BillWord(
    val text: String,
    val x0: Float,
    val y0: Float,
    val x1: Float,
    val y1: Float
)

data class BillLine(
    val text: String,
    val words: List<BillWord>,
    val x0: Float,
    val y0: Float,
    val x1: Float,
    val y1: Float
)

data class BillLensItem(
    val name: String,
    val qty: Double?,
    val rate: Double?,
    val amount: Double?,
    val mrp: Double?,
    val disc: Double?,
    val gst: Double?,
    val pack: Int?,
    val consistent: Boolean,
    val score: Double?,
    val lines: List<Int>
)

data class BillLensResult(
    val items: List<BillLensItem>,
    val columns: List<String>?,
    val total: Double?,
    val rateBasisHint: String?
)

object BillLensParser {

    private val IGNORE_CASE = RegexOption.IGNORE_CASE
    private val WHITESPACE = Regex("\\s+")
    private val NON_ALNUM_LABEL = Regex("[^A-Z0-9]")

    private val LEADING_PUNCT = "|:;!{}[]()~_\u2014\u2013-"
    private val TRAILING_PUNCT = "|:;!{}[]~_\u2014\u2013"

    private val FORM_WORDS = setOf(
        "tab", "tabs", "tablet", "tablets", "tb", "cap", "caps", "capsule", "capsules",
        "syp", "syrup", "susp", "suspension", "inj", "injection", "oint", "ointment",
        "cream", "gel", "drops", "drop", "lotion", "sachet", "soln", "solution", "liq"
    )

    // Meaning-first header labels. These are seeds: headerLabelScore() also
    // handles compact forms, prefixes and small OCR/typing errors. The keys
    // map to the canonical Add Medicine fields used by the bill import preview.
    private val HEADER_ALIASES = linkedMapOf(
        "qty" to listOf("qty", "qnty", "quantity", "qtyfr", "qt"),
        "mrp" to listOf(
            "mrp", "mrprs", "retailprice", "markedretailprice",
            "maxretailprice", "maximumretailprice"
        ),
        "rate" to listOf(
            "rate", "price", "unitprice", "uprice", "purate", "purchaserate",
            "cost", "srate", "rate rs", "ptr", "unitrate", "rateunit", "basicrate"
        ),
        "amount" to listOf(
            "amount", "amt", "ammount", "total", "value", "net", "netamt",
            "netamount", "netvalue"
        ),
        "pack" to listOf("pack", "pkg", "pk", "packing", "packsize", "pkt"),
        "disc" to listOf("disc", "discount", "dis", "disamount"),
        "gst" to listOf("gst", "tax", "cgst", "sgst", "vat"),
        "batch" to listOf("batch", "bno", "btno", "batchno", "lot", "lotno", "srno", "btch"),
        "exp" to listOf(
            "exp", "expiry", "expdt", "expdate", "usebefore", "duedate",
            "due", "expiration"
        ),
        "name" to listOf(
            "product", "description", "item", "particulars", "medicine",
            "items", "product/s", "itemname", "prodouct", "drugname", "name"
        ),
        "free" to listOf("free", "fr", "freeqty", "frqty"),
        "company" to listOf(
            "mfg", "mfr", "mfc", "manuf", "comp", "company", "manufacturer",
            "compny", "co", "firm"
        )
    )

    private fun compactLabelToken(text: String): String =
        text.uppercase().replace(NON_ALNUM_LABEL, "")

    private val WEAK_LENS_LABELS = mapOf(
        "name" to setOf("NAME"),
        "company" to setOf("CO", "FIRM")
    )

    private fun isWeakLensLabel(key: String, token: String): Boolean =
        WEAK_LENS_LABELS[key]?.contains(compactLabelToken(token)) == true

    private fun labelEditDistance(a: String, b: String, max: Int): Int {
        if (a == b) return 0
        if (abs(a.length - b.length) > max) return max + 1
        var previous = IntArray(b.length + 1) { it }
        var current = IntArray(b.length + 1)
        for (i in 1..a.length) {
            current[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                current[j] = minOf(
                    current[j - 1] + 1,
                    previous[j] + 1,
                    previous[j - 1] + cost
                )
            }
            val swap = previous
            previous = current
            current = swap
        }
        return previous[b.length]
    }

    private fun headerLabelScore(token: String, aliases: List<String>): Int {
        val compact = compactLabelToken(token)
        if (compact.length < 2) return 0
        val words = token.uppercase().replace(NON_ALNUM_LABEL, " ").trim().split(" ")
        var best = 0
        for (rawAlias in aliases) {
            val alias = compactLabelToken(rawAlias)
            if (alias.isBlank()) continue
            if (compact == alias) return 100
            if (alias.length < 3 || compact.length < 3) continue

            if (words.any { it == alias }) {
                best = maxOf(best, 90)
                continue
            }
            if (words.any { word -> word.startsWith(alias) && word.length <= alias.length + 6 }) {
                best = maxOf(best, 80)
            }

            val shorter = minOf(compact.length, alias.length)
            val longer = maxOf(compact.length, alias.length)
            if (shorter >= 3 && (compact.startsWith(alias) || alias.startsWith(compact))) {
                if (shorter >= (longer * 0.7).toInt()) best = maxOf(best, 70)
            }

            val limit = when {
                longer <= 4 -> 1
                longer <= 8 -> 2
                else -> 3
            }
            if (labelEditDistance(compact, alias, limit) <= limit) best = maxOf(best, 60)
        }
        return best
    }

    private val FOOTER = Regex(
        "\\b(total|net|grand|payable|taxable|cgst|sgst|igst|round|rupees|in words|subtotal|sub-total|discount amt|amount payable)\\b",
        IGNORE_CASE
    )
    private val FOOTER_TOTAL = Regex("\\b(grand|net|payable|total)\\b", IGNORE_CASE)
    private val FOOTER_STOP = Regex("\\b(grand|net amount|net payable|payable|total)\\b", IGNORE_CASE)
    private val NOT_ITEM = Regex(
        "\\b(gstin|d\\.?l\\.?|lic|bill no|inv no|invoice|patient|name:|dr\\.|doctor|date|uhid|phone|ph:|mob|address|cash memo|tax invoice|statement|prescribed)\\b",
        IGNORE_CASE
    )

    private val RE_BATCH = Regex("^(b[.:]|batch)", IGNORE_CASE)
    private val RE_EXP = Regex(
        "^(e[:.])?\\d{1,2}[/-]\\d{2,4}$|^\\d{1,2}[/-]\\d{1,2}[/-]\\d{2,4}$|^(exp|e):",
        IGNORE_CASE
    )
    private val RE_PACK = Regex(
        "^(\\d{1,2})\\s*[x\u00d7*]\\s*(\\d{1,3})$|^(\\d{1,3})(?:['\u2019`][sS5]|[sS])$"
    )
    // Wholesaler bills also write packs as 10ML / 10TAB / 2.5ML / 10CAP.
    private val RE_PACK_UNIT = Regex(
        "^\\d+(?:\\.\\d+)?\\s*(TAB|CAP|PILL|S|T|ML|GM|G|TABS|CAPS|TABLETS|CAPSULES)$",
        IGNORE_CASE
    )
    private val RE_STRENGTH = Regex(
        "^\\d+(\\.\\d+)?(mg|mcg|gm|g|ml|iu|%)(\\/\\d+(\\.\\d+)?(mg|mcg|gm|g|ml)?)*$",
        IGNORE_CASE
    )

    private val RE_ALPHA3 = Regex("[A-Za-z]{3,}")
    private val RE_ALPHA = Regex("[A-Za-z]")
    private val DIGITS_RE = Regex("\\d+")
    private val RE_NON_ALNUM = Regex("^[^A-Za-z0-9]+$")
    private val RE_PLAIN_NUMBER = Regex("^\\d+(\\.\\d+)?$")
    private val RE_NUMERIC_PAIR = Regex("^(\\d+)[.,](\\d{1,2})\\D*$")
    private val RE_RS_PREFIX = Regex("^rs\\.?", IGNORE_CASE)
    private val RE_LEADING_BE = Regex("^(b|e):", IGNORE_CASE)
    private val RE_BATCH_LIKE = Regex("^[A-Za-z]{1,4}\\d{3,}[A-Za-z0-9]*$")
    private val RE_UNIT_PRICE_HINT = Regex("unit\\s*price|per\\s*(tab|unit)", IGNORE_CASE)

    private data class Tok(
        val t: String,
        val x0: Float,
        val x1: Float
    ) {
        val xc: Float = (x0 + x1) / 2f
    }

    private data class ColRange(val x0: Float, val x1: Float, val xc: Float)
    private data class ColMatch(val key: String?, val dist: Float)
    private data class NumTok(val text: String, val vals: List<Double>, val xc: Float)

    private data class Assignment(
        val qty: Double,
        val rate: Double,
        val amount: Double,
        val disc: Double,
        val mrp: Double?,
        val gst: Double?,
        val score: Double,
        val idx: List<Int>
    )

    private data class CandidateRow(
        val toks: MutableList<Tok>,
        val lines: MutableList<Int>,
        var pendingName: Boolean
    )

    /* --------------------------- OCR adaptation --------------------------- */

    /** Flatten ML Kit blocks into bill-lens style lines and merge column-split rows. */
    fun flattenText(text: Text): List<BillLine> {
        val lines = mutableListOf<BillLine>()
        for (block in text.textBlocks) {
            for (line in block.lines) {
                val words = line.elements.mapNotNull { element ->
                    val box = element.boundingBox ?: return@mapNotNull null
                    val word = element.text.trim()
                    if (word.isBlank()) return@mapNotNull null
                    BillWord(
                        text = word,
                        x0 = box.left.toFloat(),
                        y0 = box.top.toFloat(),
                        x1 = box.right.toFloat(),
                        y1 = box.bottom.toFloat()
                    )
                }.sortedBy { it.x0 }
                if (words.isEmpty()) continue
                lines.add(
                    BillLine(
                        text = words.joinToString(" ") { it.text },
                        words = words,
                        x0 = words.minOf { it.x0 },
                        y0 = words.minOf { it.y0 },
                        x1 = words.maxOf { it.x1 },
                        y1 = words.maxOf { it.y1 }
                    )
                )
            }
        }
        return regroupRows(lines)
    }

    /** Merge lines whose vertical centres overlap but whose x ranges do not. */
    private fun regroupRows(input: List<BillLine>): List<BillLine> {
        val sorted = input.sortedBy { (it.y0 + it.y1) / 2f }
        val rows = mutableListOf<BillLine>()
        for (ln in sorted) {
            val cy = (ln.y0 + ln.y1) / 2f
            val hgt = ln.y1 - ln.y0
            var target: BillLine? = null
            for (r in rows.takeLast(3)) {
                val rc = (r.y0 + r.y1) / 2f
                val rh = r.y1 - r.y0
                val overlap = minOf(r.y1, ln.y1) - maxOf(r.y0, ln.y0)
                val noXOverlap = ln.x0 > r.x1 - 5f || ln.x1 < r.x0 + 5f
                if (noXOverlap && overlap > 0.5f * minOf(hgt, rh) && abs(rc - cy) < 0.6f * maxOf(hgt, rh)) {
                    target = r
                    break
                }
            }
            if (target != null) {
                val merged = (target.words + ln.words).sortedBy { it.x0 }
                rows[rows.indexOf(target)] = target.copy(
                    text = merged.joinToString(" ") { it.text },
                    words = merged,
                    x0 = minOf(target.x0, ln.x0),
                    y0 = minOf(target.y0, ln.y0),
                    x1 = maxOf(target.x1, ln.x1),
                    y1 = maxOf(target.y1, ln.y1)
                )
            } else {
                rows.add(ln.copy(words = ln.words.sortedBy { it.x0 }))
            }
        }
        return rows
    }

    /* --------------------------- text helpers --------------------------- */

    private fun stripToken(raw: String): String {
        var start = 0
        var end = raw.length
        while (start < end && LEADING_PUNCT.contains(raw[start])) start++
        while (end > start && TRAILING_PUNCT.contains(raw[end - 1])) end--
        return raw.substring(start, end)
    }

    private fun tokenise(line: BillLine): List<Tok> =
        line.words
            .map { stripToken(it.text) }
            .filter { it.isNotEmpty() && !RE_NON_ALNUM.matches(it) }
            .map { Tok(it, 0f, 0f) }

    private fun tokeniseWords(line: BillLine): List<Tok> =
        line.words.mapNotNull { word ->
            val t = stripToken(word.text)
            if (t.isEmpty() || RE_NON_ALNUM.matches(t)) null
            else Tok(t, word.x0, word.x1)
        }

    private fun fixNumericToken(raw: String): String {
        val letters = raw.count { it.isLetter() }
        val digits = raw.count { it.isDigit() }
        if (digits == 0 || letters > digits) return raw
        return raw
            .replace(Regex("[Oo]"), "0")
            .replace(Regex("[lI|]"), "1")
            .replace(Regex("[Ss]"), "5")
            .replace("B", "8")
            .replace("Z", "2")
    }

    private fun fixAlphaToken(raw: String): String {
        val letters = raw.count { it.isLetter() }
        val digits = raw.count { it.isDigit() }
        if (letters == 0 || digits == 0) return raw
        if (Regex("^\\d+(\\.\\d+)?(mg|mcg|g|ml|iu|gm|%)", IGNORE_CASE).containsMatchIn(raw)) return raw
        if (raw.first().isDigit() && digits >= letters) return raw
        if (letters >= 2 * digits) {
            return raw
                .replace('0', 'O')
                .replace('1', 'I')
                .replace('5', 'S')
                .replace('8', 'B')
        }
        return raw
    }

    /** Candidate numeric values for a token, including a repaired decimal point. */
    private fun numericValues(raw: String): List<Double>? {
        var t = fixNumericToken(raw).replace(RE_RS_PREFIX, "").replace(",", "")
        if (!RE_PLAIN_NUMBER.matches(t)) {
            val m = RE_NUMERIC_PAIR.find(t) ?: return null
            t = "${m.groupValues[1]}.${m.groupValues[2]}"
        }
        val v = t.toDoubleOrNull() ?: return null
        val vals = mutableListOf(v)
        if (!t.contains(".") && t.length >= 3) vals.add(v / 100.0)
        return vals
    }

    private fun isBatchLike(t: String): Boolean =
        RE_BATCH.matches(t) || (RE_BATCH_LIKE.matches(t) && t.length >= 5)

    private fun lineKind(toks: List<Tok>): Pair<Int, Int> {
        var alpha = 0
        var nums = 0
        for (w in toks) {
            if (numericValues(w.t) != null) {
                nums++
            } else if (RE_ALPHA3.containsMatchIn(w.t) && !isBatchLike(w.t) && !RE_EXP.matches(w.t)) {
                alpha++
            }
        }
        return alpha to nums
    }

    /* --------------------------- header + columns --------------------------- */

    private fun headerColumns(line: BillLine): Map<String, ColRange>? {
        val cols = linkedMapOf<String, ColRange>()
        var hits = 0
        val toks = tokeniseWords(line)
        val weakCandidates = mutableListOf<Pair<String, ColRange>>()
        for (i in toks.indices) {
            val w = toks[i]
            var t = w.t.replace(Regex("[.:]+$"), "")
            if (t.equals("unit", ignoreCase = true) && i + 1 < toks.size && toks[i + 1].t.equals("price", ignoreCase = true)) {
                t = "unitprice"
            }
            val x1 = if (t == "unitprice") toks[i + 1].x1 else w.x1
            val range = ColRange(w.x0, x1, (w.x0 + x1) / 2f)
            for ((key, aliases) in HEADER_ALIASES) {
                if (cols.containsKey(key)) continue
                if (headerLabelScore(t, aliases) < 60) continue
                if (isWeakLensLabel(key, t)) {
                    weakCandidates.add(key to range)
                    continue
                }
                cols[key] = range
                hits++
                break
            }
        }

        val hasPriceAnchor = cols.containsKey("amount") || cols.containsKey("rate") || cols.containsKey("mrp")
        if (cols.size >= 2 && hasPriceAnchor) {
            for ((key, range) in weakCandidates) {
                if (key in cols) continue
                cols[key] = range
                hits++
            }
        }
        return if (hits >= 3 && hasPriceAnchor) cols else null
    }

    private fun nearestCol(cols: Map<String, ColRange>, xc: Float, keys: List<String>): ColMatch {
        var best: String? = null
        var bestDist = Float.POSITIVE_INFINITY
        for (key in keys) {
            val c = cols[key] ?: continue
            val d = when {
                xc < c.x0 -> c.x0 - xc
                xc > c.x1 -> xc - c.x1
                else -> 0f
            }
            if (d < bestDist) {
                bestDist = d
                best = key
            }
        }
        return ColMatch(best, bestDist)
    }

    private val NUMERIC_KEYS = listOf("qty", "mrp", "rate", "amount", "disc", "gst", "pack")

    private fun assignNumbers(
        nums: List<NumTok>,
        cols: Map<String, ColRange>?,
        colWidth: Float
    ): Assignment? {
        val n = nums.size
        if (n < 2) return null

        val colOf = nums.map { t ->
            if (cols != null) nearestCol(cols, t.xc, NUMERIC_KEYS)
            else ColMatch(null, Float.POSITIVE_INFINITY)
        }

        var bestScore = Double.NEGATIVE_INFINITY
        var bestQ = 0.0
        var bestR = 0.0
        var bestA = 0.0
        var bestD = 0.0
        var bestIdx = emptyList<Int>()

        for (ai in n - 1 downTo 0) {
            for (a in nums[ai].vals) {
                for (qi in 0 until n) {
                    if (qi == ai) continue
                    for (q in nums[qi].vals) {
                        if (!(q > 0 && q <= 1000 && abs(q - round(q)) < 1e-9)) continue
                        for (ri in 0 until n) {
                            if (ri == ai || ri == qi) continue
                            for (r in nums[ri].vals) {
                                if (!(r > 0)) continue

                                var d = 0.0
                                if (cols != null && cols.containsKey("disc")) {
                                    for (k in nums.indices) {
                                        if (k == ai || k == qi || k == ri) continue
                                        if (colOf[k].key == "disc") {
                                            d = nums[k].vals.firstOrNull() ?: 0.0
                                            break
                                        }
                                    }
                                }
                                val dPct = if (d >= 0.0 && d < 60.0) d else 0.0
                                val expected = q * r * (1.0 - dPct / 100.0)
                                val err = abs(expected - a) / max(1.0, a)
                                if (err > 0.012) continue

                                var score = 10.0 - err * 200.0
                                if (ai == n - 1) score += 2.0
                                if (qi < ri && ri < ai) score += 1.5
                                if (nums[ai].vals[0] != a) score -= 1.5
                                if (nums[ri].vals[0] != r) score -= 1.5
                                if (nums[qi].vals[0] != q) score -= 3.0

                                if (cols != null) {
                                    fun near(i: Int, key: String) =
                                        colOf[i].key == key && colOf[i].dist < colWidth

                                    if (near(ai, "amount")) score += 2.0
                                    if (near(qi, "qty")) score += 2.0
                                    if (near(ri, "rate")) score += 2.0 else if (near(ri, "mrp")) score += 1.0
                                }
                                if (q > 1 && r == a) score -= 1.0

                                if (score > bestScore) {
                                    bestScore = score
                                    bestQ = q
                                    bestR = r
                                    bestA = a
                                    bestD = d
                                    bestIdx = listOf(qi, ri, ai)
                                }
                            }
                        }
                    }
                }
            }
        }
        if (bestScore == Double.NEGATIVE_INFINITY) return null

        val used = bestIdx.toSet()
        var mrp: Double? = null
        var gst: Double? = null
        nums.forEachIndexed { i, t ->
            if (i in used) return@forEachIndexed
            val c = colOf[i]
            if (cols != null && c.key == "gst" && c.dist < colWidth && t.vals[0] <= 28.0) {
                gst = t.vals[0]
            } else if (cols != null && c.key == "mrp" && c.dist < colWidth) {
                mrp = t.vals.firstOrNull { it >= bestR * 0.4 && it <= bestR * 3.0 } ?: t.vals[0]
            }
        }
        if (cols != null && cols.containsKey("mrp") && mrp == null) {
            nums.forEachIndexed { i, t ->
                if (i in used || mrp != null) return@forEachIndexed
                val v = t.vals.firstOrNull { it >= bestR * 0.5 && it <= bestR * 2.5 }
                if (v != null) mrp = v
            }
        }
        if (cols != null && cols.containsKey("mrp") && !cols.containsKey("rate") && mrp == null) {
            mrp = bestR
        }

        return Assignment(
            qty = bestQ,
            rate = bestR,
            amount = bestA,
            disc = bestD,
            mrp = mrp,
            gst = gst,
            score = bestScore,
            idx = bestIdx
        )
    }

    /* --------------------------- name / row splitting --------------------------- */

    private fun splitNameAndNumbers(
        toks: List<Tok>,
        cols: Map<String, ColRange>?,
        colWidth: Float
    ): Triple<List<Tok>, List<Tok>, Int?> {
        val nameToks = mutableListOf<Tok>()
        val rest = mutableListOf<Tok>()
        var pack: Int? = null
        var started = false
        var nameEnd = -1

        val nameCol = cols?.get("name")
        val compCol = cols?.get("company")
        val packCol = cols?.get("pack")
        val margin = maxOf(24f, colWidth * 0.35f)

        // Rotation mirrors column order. Use the real neighbours on each side
        // of the PRODUCT NAME column instead of assuming COMP < NAME < PACK.
        val nameX = nameCol?.xc
        val leftEdge = if (nameX != null) {
            cols?.entries?.filter { it.key != "name" && it.value.xc < nameX }
                ?.maxByOrNull { it.value.xc }?.value
        } else null
        val rightEdge = if (nameX != null) {
            cols?.entries?.filter { it.key != "name" && it.value.xc > nameX }
                ?.minByOrNull { it.value.xc }?.value
        } else null
        val leftBound = leftEdge?.x1 ?: nameCol?.x0?.minus(colWidth) ?: Float.NEGATIVE_INFINITY
        val rightBound = rightEdge?.x0 ?: nameCol?.x1?.plus(colWidth) ?: Float.POSITIVE_INFINITY
        fun inNameBand(w: Tok): Boolean =
            w.x0 >= leftBound - margin && w.x1 <= rightBound + margin

        fun packSize(t: String): Int? {
            RE_PACK.find(t)?.let { m ->
                return m.groupValues[2].ifBlank { m.groupValues[3] }.toIntOrNull()
            }
            RE_PACK_UNIT.find(t)?.let { m ->
                return DIGITS_RE.find(m.value)?.value?.toIntOrNull()
            }
            return null
        }

        for (i in toks.indices) {
            val w = toks[i]
            val t = w.t

            // A pack belongs to the PACK column, never to the product name.
            val parsedPack = packSize(t)
            if (packCol != null && w.x0 >= packCol.x0 - margin && parsedPack != null) {
                pack = parsedPack
                nameEnd = i
                continue
            } else if (cols == null && started && parsedPack != null) {
                pack = parsedPack
                nameEnd = i
                continue
            }

            if (!started) {
                // "R-RD CAP" has no 3-letter run, so accept any letter once
                // the token sits inside the PRODUCT NAME column band.
                val alphaLike = RE_ALPHA.containsMatchIn(t) && !isBatchLike(t) && !RE_EXP.matches(t)
                val hsnLike = t.length == 8 && t.all { it.isDigit() }
                if (alphaLike && !hsnLike && inNameBand(w) && !RE_LEADING_BE.matches(t)) {
                    started = true
                    nameToks.add(w)
                } else {
                    rest.add(w)
                }
                continue
            }

            val looksName = RE_ALPHA.containsMatchIn(t) && !isBatchLike(t) && !RE_EXP.matches(t)
            // Without a header never fold bare numbers into the name; that is
            // how qty/MRP/rate/amount used to end up inside the product field.
            val strengthy = RE_STRENGTH.matches(t)
            val hsnLike = t.length == 8 && t.all { it.isDigit() }
            val companyCodeLike = compCol != null &&
                abs((w.x0 + w.x1) / 2f - compCol.xc) <= margin * 2f &&
                t.length in 2..6 && t.all { it.isLetter() }

            val includeInName = nameEnd < 0 && inNameBand(w) && !hsnLike && !companyCodeLike &&
                ((cols != null && (looksName || t.firstOrNull()?.isDigit() == true)) ||
                    (cols == null && (looksName || strengthy)))

            if (includeInName) {
                nameToks.add(w)
                if (FORM_WORDS.contains(t.lowercase()) && cols == null) nameEnd = i
            } else {
                if (nameEnd < 0) nameEnd = i
                rest.add(w)
            }
        }
        return Triple(nameToks, rest, pack)
    }

    /* --------------------------- public parser --------------------------- */

    fun parseBill(lines: List<BillLine>): BillLensResult {
        var cols: Map<String, ColRange>? = null
        var headerIdx = -1
        for (i in lines.indices) {
            val c = headerColumns(lines[i])
            if (c != null) {
                cols = c
                headerIdx = i
                break
            }
        }

        val colXs = cols?.values?.map { it.xc }?.sorted().orEmpty()
        var colWidth = 120f
        if (colXs.size > 1) {
            val gaps = colXs.zipWithNext { a, b -> b - a }.sorted()
            colWidth = max(40f, gaps[gaps.size / 2] * 0.75f)
        }

        val rows = mutableListOf<CandidateRow>()
        var total: Double? = null
        val start = if (headerIdx >= 0) headerIdx + 1 else 0
        for (i in start until lines.size) {
            val ln = lines[i]
            val toks = tokeniseWords(ln)
            if (toks.isEmpty()) continue
            val text = toks.joinToString(" ") { it.t }

            if (FOOTER.containsMatchIn(text)) {
                val nums = toks.mapNotNull { numericValues(it.t)?.firstOrNull() }
                if (FOOTER_TOTAL.containsMatchIn(text) && nums.isNotEmpty() && total == null) {
                    total = nums.last()
                }
                if (headerIdx >= 0 && rows.isNotEmpty() && FOOTER_STOP.containsMatchIn(text)) break
                continue
            }
            if (headerIdx < 0 && NOT_ITEM.containsMatchIn(text)) continue

            val (alpha, nums) = lineKind(toks)
            val prev = rows.lastOrNull()
            if (prev != null && prev.pendingName && alpha == 0 && nums >= 2) {
                prev.toks.addAll(toks)
                prev.pendingName = false
                prev.lines.add(i)
                continue
            }
            if (alpha >= 1 && nums < 2) {
                rows.add(CandidateRow(toks.toMutableList(), mutableListOf(i), true))
                continue
            }
            if (alpha >= 1 && nums >= 2) {
                rows.add(CandidateRow(toks.toMutableList(), mutableListOf(i), false))
            }
        }

        val items = mutableListOf<BillLensItem>()
        for (row in rows) {
            if (row.pendingName) continue
            val (nameToks, rest, pack) = splitNameAndNumbers(row.toks, cols, colWidth)
            if (nameToks.isEmpty()) continue

            val nums = mutableListOf<NumTok>()
            for (w in rest) {
                if (isBatchLike(w.t) || RE_EXP.matches(w.t)) continue
                val vals = numericValues(w.t) ?: continue
                nums.add(NumTok(w.t, vals, w.xc))
            }

            val firstNameX = nameToks[0].x0
            val qtyFirst = cols?.get("qty")?.xc?.let { it < (cols["name"]?.x0 ?: firstNameX) } ?: false
            val usable = nums.filter { it.xc > firstNameX || qtyFirst }
            val asg = assignNumbers(usable, cols, colWidth)
                ?: if (!qtyFirst) assignNumbers(nums, cols, colWidth) else null

            val name = nameToks.joinToString(" ") { fixAlphaToken(it.t) }
                .replace(WHITESPACE, " ")
                .trim()

            if (asg == null) {
                items.add(
                    BillLensItem(
                        name = name,
                        qty = null,
                        rate = null,
                        amount = null,
                        mrp = null,
                        disc = null,
                        gst = null,
                        pack = pack,
                        consistent = false,
                        score = null,
                        lines = row.lines.toList()
                    )
                )
            } else {
                items.add(
                    BillLensItem(
                        name = name,
                        qty = asg.qty,
                        rate = asg.rate,
                        amount = asg.amount,
                        mrp = asg.mrp,
                        disc = asg.disc,
                        gst = asg.gst,
                        pack = pack,
                        consistent = true,
                        score = asg.score,
                        lines = row.lines.toList()
                    )
                )
            }
        }

        val hint = if (headerIdx >= 0 && cols != null && cols.containsKey("rate") &&
            RE_UNIT_PRICE_HINT.containsMatchIn(lines[headerIdx].text)
        ) "unit" else null

        return BillLensResult(
            items = items,
            columns = cols?.keys?.toList(),
            total = total,
            rateBasisHint = hint
        )
    }
}
