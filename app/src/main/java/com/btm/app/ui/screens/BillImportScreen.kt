package com.btm.app.ui.screens

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.btm.app.data.MedicalRepository
import com.btm.app.util.BillImportRules
import com.btm.app.util.BillLensItem
import com.btm.app.util.BillLensParser
import com.btm.app.util.BillLine
import com.btm.app.util.ExpiryDate
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs
import kotlin.math.round

private val UNREADABLE_EXPIRY = ExpiryDate.PLACEHOLDER_DISPLAY

private val HEADER_KEYWORDS = listOf(
    "MRP", "BATCH", "EXP", "QTY", "RATE", "SCH", "FREE", "AMOUNT",
    "PACK", "ITEM", "PRODUCT", "DISC", "TAX", "HSN", "NET", "B.NO",
    "COMP", "COMPANY", "MFR", "ITEM NAME", "PRODUCT NAME", "NETAMT",
    "NET AMOUNT", "QTY FR", "FR"
)

// Canonical fields are the ones shown in the Add Medicine form:
// ITEM -> Medicine / Product Name, MFG -> Company / Manufacturer,
// BATCH -> Batch Number, EXP -> Expiry Date,
// RATE -> Cost (purchase rate), MRP -> MRP.
// Aliases are only a seed list; labelScore() also accepts compact spellings,
// prefixes and small OCR/typing errors so the same value lands in the right field.
private val HEADER_ALIASES = linkedMapOf(
    "ITEM" to listOf(
        "ITEM", "ITEMS", "ITEM NAME", "ITEMNAME", "ITEM DESCRIPTION",
        "PRODUCT", "PRODUCT NAME", "PRODUCTNAME", "PRODUCT DESCRIPTION",
        "PRODOUCT", "DESCRIPTION", "PARTICULARS", "PARTICULAR",
        "MEDICINE", "MEDICINE NAME", "DRUG", "DRUG NAME",
        "NAME" // weak: only accepted on a clear header row
    ),
    "PACK" to listOf("PACK", "PACKING", "PKD", "PACK SIZE", "PACKSIZE", "PKT"),
    "BATCH" to listOf(
        "BATCH", "BATCH NO", "BATCHNUMBER", "BATCH CODE", "BT NO", "BTCH",
        "B NO", "B.NO", "BNO", "SR NO", "LOT", "LOT NO", "LOTNUMBER"
    ),
    "EXP" to listOf(
        "EXP", "EXPIRY", "EXPIRY DATE", "EXPIRATION", "EXPDATE", "EXP DATE",
        "EXPDT", "EXPIRYDT", "USE BEFORE", "USEBEFORE", "DUE DATE", "DUEDATE",
        "DUE DT", "DUE"
    ),
    "RATE" to listOf(
        "RATE", "RATE RS", "PURCHASE RATE", "PURCHASEPRICE", "PUR RATE",
        "PURCHRATE", "COST", "COST RATE", "PTR", "UNIT RATE", "RATE/UNIT",
        "BASIC RATE", "P R", "P.RATE"
    ),
    "MRP" to listOf(
        "MRP", "M R P", "M.R.P", "MRPRS", "MRP RS", "MRP PRICE",
        "RETAIL PRICE", "MARKED RETAIL PRICE", "MAX RETAIL PRICE",
        "MAXIMUM RETAIL PRICE"
    ),
    "QTY" to listOf("QTY", "QTY FR", "QTYFR", "QNTY", "QUANTITY", "QT"),
    "FREE" to listOf("FREE", "FREE QTY", "FREEQTY", "FR", "FRQTY", "FR QTY"),
    "AMOUNT" to listOf(
        "AMOUNT", "AMT", "AMMOUNT", "NET AMOUNT", "NETAMOUNT", "NETAMT",
        "NET AMT", "NET AMMOUNT", "NET VALUE", "TOTAL", "VALUE"
    ),
    "HSN" to listOf("HSN", "HSN CODE", "HSNCODE", "SAC", "SAC CODE"),
    "MFG" to listOf(
        "MFG", "MFG NAME", "MFG BY", "MANUFACTURER", "MANUFACTURED BY",
        "MANUF", "MFR", "MFC", "COMP", "COMP.", "COM", "COMPNY", "COMPY",
        "COMPANY", "COMPANY NAME", "CO", "CO.", "FIRM" // CO/FIRM are weak
    ),
    "LOC" to listOf("LOC", "LOCATION", "RACK", "RACK NO")
)

// Labels that are meaningful only when the row is clearly a bill header.
// Without this guard "Name" could become a customer name and "Firm" an address.
private val WEAK_HEADER_LABELS = mapOf(
    "ITEM" to setOf("NAME"),
    "MFG" to setOf("CO", "FIRM")
)

private val EXCLUDE_BOILERPLATE = listOf(
    "GST", "PHARMACEUTICAL", "DISTRIBUTORS", "KADRABAD", "OPPOSITE",
    "PARBHANI", "GSTIN", "PAN", "DL NO", "DRUG", "REVERSE CHARGE",
    "POS", "TOTITEM", "S.MAN", "NOTE", "BANK", "TERM", "TERMS",
    "TOTAL", "AMOUNT IN WORDS", "CONTINUED", "CUSTOMER", "PARTY",
    "INVOICE NO", "DL.NO", "GROUND FLOOR", "PROPERTY", "STATION",
    "WHOLESALER", "BILL", "INVOICE", "TEST BILL"
)

private val MFG_CODES = listOf(
    "GSK", "SUN", "CIPLA", "ALEMBIC", "MICRO", "MANKIND", "ABBOTT",
    "ZYDUS", "TORRENT", "LUPIN", "GLENMARK", "INTAS", "CADILA", "ALKEM",
    "DR.REDDY", "ARISTO", "IPCA", "MACLEODS", "PFIZER", "SANOFI", "JNJ"
)

private val MFG_ALIASES = mapOf(
    "MAN" to "MANKIND", "ZYD" to "ZYDUS", "SUN" to "SUN", "CIP" to "CIPLA",
    "ABB" to "ABBOTT", "TOR" to "TORRENT", "LUP" to "LUPIN",
    "GLN" to "GLENMARK", "ALK" to "ALKEM", "IPCA" to "IPCA"
)

private val NON_BATCH_WORDS = setOf(
    "TABLET", "TABLETS", "CAPSULE", "CAPSULES", "SYRUP", "STRIP",
    "BOTTLE", "TUBE", "SACHET", "INJECTION", "M.R.P", "MRP", "BATCH",
    "EXPIRY", "DATE", "AMOUNT", "HSN", "MFG", "PACK", "ITEM", "PRODUCT",
    "MG", "MCG", "GM", "G", "ML", "IU", "TAB", "TABS", "CAP", "CAPS",
    "SUSP", "DROPS", "GEL", "CREAM", "OINT", "INJ"
)

private val DATE_RE = Regex("^(\\d{1,2})[/-](\\d{1,2})(?:[/-](\\d{2,4}))?$")
private val NUMBER_RE = Regex("^\\d+(?:\\.\\d+)?$")
private val BATCH_RE = Regex("^[A-Z0-9]{4,12}$")
private val PACK_RE = Regex("^(\\d+)\\s*(TAB|CAP|PILL|S|T|ML|GM|G|TABS|CAPS|TABLETS|CAPSULES)$", RegexOption.IGNORE_CASE)
// HSN/rack prefixes glued to a 3-letter MFG code, e.g. 30049099AZK / R1E3A30049079MAN.
private val MFG_SUFFIX_RE = Regex("^([A-Z0-9]{5,})([A-Z]{3})$")
private val RACK_RE = Regex("^[A-Z]\\d[A-Z0-9]{2,5}$")

private val STRIP_UNIT_RE = Regex("(\\d+)\\s*(?:TAB|CAP|PILL|S|T)\\b")
private val ML_UNIT_RE = Regex("(\\d+)\\s*ML\\b")
private val GM_UNIT_RE = Regex("(\\d+)\\s*(?:GM|G)\\b")
private val DIGITS_RE = Regex("\\d+")
private val EIGHT_DIGITS_RE = Regex("\\b\\d{8}\\b")
private val HEADER_TEXT_RE = Regex("[^A-Z0-9]+")
private val WORD_BOUNDARY_RE = Regex("\\s+")
private val PAREN_HINT_RE = Regex("\\([^)]*\\)")
private val LEADING_NUMBER_RE = Regex("^\\d+[.\\s]+")
private val LETTER_DIGIT_BOUNDARY_RE = Regex("(?<=[A-Za-z])(?=\\d)|(?<=\\d)(?=[A-Za-z])")
private val UNIT_SUFFIX_BOUNDARY_RE = Regex(
    "(?<=[A-Za-z])(TABS?|CAPS?|TABLETS?|CAPSULES?|MG|ML|GM)\\b",
    RegexOption.IGNORE_CASE
)
private val MG_WORD_RE = Regex("\\bMg\\b", RegexOption.IGNORE_CASE)

private data class OcrAtom(val text: String, val x: Float, val y: Float, val height: Float)
private data class TableRow(val rawText: String, val atoms: List<OcrAtom>)
private data class OcrNumber(val text: String, val x: Float, val value: Double)

private data class HeaderMatch(val field: String, val score: Int)

/** Bounded Levenshtein distance; returns max + 1 as soon as it cannot matter. */
private fun editDistance(a: String, b: String, max: Int): Int {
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

/**
 * Meaning-first label scoring.
 * 100 = exact phrase / compact form, 90 = alias word, 80 = longer prefix,
 * 60 = small typo or OCR damage. Short labels are only fuzzily matched by one
 * character so RATE never turns into RACK and MRP never turns into MFG.
 */
private fun labelScore(normalized: String, aliases: List<String>): Int {
    if (normalized.isBlank()) return 0
    val compact = normalized.replace(" ", "")
    val words = normalized.split(" ")
    var best = 0

    for (rawAlias in aliases) {
        val alias = normalizeHeaderText(rawAlias)
        if (alias.isBlank()) continue
        val aliasCompact = alias.replace(" ", "")

        if (normalized == alias || compact == aliasCompact) return 100

        if (aliasCompact.length < 3 || compact.length < 3) continue

        if (words.any { it == alias }) {
            best = maxOf(best, 90)
            continue
        }

        if (alias.length >= 3 && words.any { word ->
                word.startsWith(alias) && word.length <= alias.length + 6
            }
        ) {
            best = maxOf(best, 80)
        }

        val shorter = minOf(compact.length, aliasCompact.length)
        val longer = maxOf(compact.length, aliasCompact.length)
        if (shorter >= 3 && (compact.startsWith(aliasCompact) || aliasCompact.startsWith(compact))) {
            if (shorter >= (longer * 0.7).toInt()) best = maxOf(best, 70)
        }

        val limit = when {
            longer <= 4 -> 1
            longer <= 8 -> 2
            else -> 3
        }
        if (editDistance(compact, aliasCompact, limit) <= limit) best = maxOf(best, 60)
    }
    return best
}

private fun isWeakHeaderLabel(text: String, field: String): Boolean {
    val normalized = normalizeHeaderText(text)
    return WEAK_HEADER_LABELS[field]?.contains(normalized) == true
}

private fun bestHeaderField(text: String, allowWeak: Boolean = true): HeaderMatch? {
    val normalized = normalizeHeaderText(text)
    var best: HeaderMatch? = null
    for ((field, aliases) in HEADER_ALIASES) {
        if (!allowWeak && isWeakHeaderLabel(text, field)) continue
        val score = labelScore(normalized, aliases)
        if (score > (best?.score ?: 0)) best = HeaderMatch(field, score)
    }
    return best
}

private data class BillDraft(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val company: String,
    val unit: String,
    val batchNumber: String,
    val expiryDate: String,
    val purchasePrice: String,
    val mrp: String,
    val selected: Boolean = true
)

private data class BillRejectedRow(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val reason: String
)

private data class BillSaveResult(
    val saved: Int,
    val rejected: List<BillRejectedRow>
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BillImportScreen(
    repository: MedicalRepository,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val drafts = remember { mutableStateListOf<BillDraft>() }
    val rejectedRows = remember { mutableStateListOf<BillRejectedRow>() }
    val snackbarHostState = remember { SnackbarHostState() }

    var busy by remember { mutableStateOf(false) }
    var status by remember {
        mutableStateOf("Select one or more wholesaler bill photos. Everything is read on this phone.")
    }

    fun appendFound(found: List<BillDraft>) {
        if (found.isEmpty()) return
        val existingKeys = drafts.map { draftKey(it.name, it.batchNumber) }.toSet()
        drafts.addAll(found.filter { draftKey(it.name, it.batchNumber) !in existingKeys })
    }

    fun processUris(uris: List<Uri>) {
        if (busy) return
        if (uris.isEmpty()) {
            status = "No photos selected."
            return
        }
        rejectedRows.clear()
        busy = true
        status = "Reading ${uris.size} bill photo(s)..."
        scope.launch {
            val found = mutableListOf<BillDraft>()
            try {
                for ((index, uri) in uris.withIndex()) {
                    status = "Reading bill ${index + 1} of ${uris.size}..."
                    val bitmap = withContext(Dispatchers.IO) { loadScaledBitmap(context, uri) }
                    if (bitmap == null) {
                        status = "Could not open bill ${index + 1}. Skipping it."
                        continue
                    }
                    found.addAll(parseBillBitmap(bitmap))
                }
                appendFound(dedupeDrafts(found))
                status = if (found.isEmpty()) {
                    "No medicine rows found. Check the photo and try again."
                } else {
                    "Found ${found.size} item(s). Review and correct the rows below, then save."
                }
            } catch (e: Exception) {
                status = "Bill reading failed: ${e.message ?: "unknown error"}"
            } finally {
                busy = false
            }
        }
    }

    fun processPhoto(bitmap: Bitmap) {
        if (busy) return
        rejectedRows.clear()
        busy = true
        status = "Reading captured bill..."
        scope.launch {
            try {
                val found = parseBillBitmap(bitmap)
                appendFound(dedupeDrafts(found))
                status = if (found.isEmpty()) {
                    "No medicine rows found. Check the photo and try again."
                } else {
                    "Found ${found.size} item(s). Review and correct the rows below, then save."
                }
            } catch (e: Exception) {
                status = "Bill reading failed: ${e.message ?: "unknown error"}"
            } finally {
                busy = false
            }
        }
    }

    val pickBillsLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        processUris(uris)
    }
    val takePhotoLauncher = rememberLauncherForActivityResult(ActivityResultContracts.TakePicturePreview()) { bitmap ->
        if (bitmap != null) processPhoto(bitmap) else status = "No photo captured."
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Import Bills") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
        ) {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { pickBillsLauncher.launch("image/*") },
                        enabled = !busy,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Select bill photos")
                    }
                    OutlinedButton(
                        onClick = { takePhotoLauncher.launch(null) },
                        enabled = !busy,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Take photo")
                    }
                }

                Spacer(Modifier.height(8.dp))
                Text(status, style = MaterialTheme.typography.bodySmall)
                if (busy) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                Text(
                    "Matched rows update per-store stock only; unmatched rows are skipped.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (rejectedRows.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
                    ) {
                        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                "Rejected / unmatched rows (${rejectedRows.size})",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                            rejectedRows.take(8).forEach { row ->
                                Text(
                                    "• ${row.name.ifBlank { "(no name)" }} — ${row.reason}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                            }
                            if (rejectedRows.size > 8) {
                                Text(
                                    "+${rejectedRows.size - 8} more",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                            }
                        }
                    }
                }
            }

            HorizontalDivider()

            if (drafts.isEmpty() && !busy) {
                Text(
                    "No bill items yet. Select bill photos to update stock in the unlocked catalog.",
                    modifier = Modifier.padding(16.dp),
                    style = MaterialTheme.typography.bodyMedium
                )
            }

            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)
            ) {
                items(drafts, key = { it.id }) { draft ->
                    BillDraftCard(
                        draft = draft,
                        onToggle = {
                            val index = drafts.indexOfFirst { it.id == draft.id }
                            if (index >= 0) drafts[index] = draft.copy(selected = !draft.selected)
                        },
                        onChange = { updated ->
                            val index = drafts.indexOfFirst { it.id == updated.id }
                            if (index >= 0) drafts[index] = updated
                        }
                    )
                }
            }

            HorizontalDivider()
            Row(
                modifier = Modifier.padding(12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = {
                        scope.launch {
                            val result = saveBillDrafts(repository, drafts)
                            rejectedRows.clear()
                            rejectedRows.addAll(result.rejected)
                            status = when {
                                result.saved > 0 && result.rejected.isNotEmpty() ->
                                    "Saved ${result.saved} overlay batch(es); ${result.rejected.size} unmatched row(s) skipped."
                                result.saved > 0 ->
                                    "Saved ${result.saved} overlay batch(es). Shelf stock will be asked on first sale."
                                result.rejected.isNotEmpty() ->
                                    "No catalog matches. ${result.rejected.size} row(s) were skipped; see the list above."
                                else -> "Nothing selected to save."
                            }
                            snackbarHostState.showSnackbar(status)
                        }
                    },
                    enabled = !busy && drafts.any { it.selected && it.name.isNotBlank() },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Save selected (${drafts.count { it.selected }})")
                }
                OutlinedButton(
                    onClick = {
                        drafts.clear()
                        rejectedRows.clear()
                        status = "Preview cleared."
                    },
                    enabled = !busy && (drafts.isNotEmpty() || rejectedRows.isNotEmpty()),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Clear")
                }
            }
        }
    }
}

@Composable
private fun BillDraftCard(
    draft: BillDraft,
    onToggle: () -> Unit,
    onChange: (BillDraft) -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp, vertical = 4.dp)
    ) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = draft.selected, onCheckedChange = { onToggle() })
                Text(
                    "Bill item",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
            }

            OutlinedTextField(
                value = draft.name,
                onValueChange = { onChange(draft.copy(name = it)) },
                label = { Text("Medicine name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = draft.company,
                    onValueChange = { onChange(draft.copy(company = it.uppercase())) },
                    label = { Text("Company") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = draft.unit,
                    onValueChange = { onChange(draft.copy(unit = it)) },
                    label = { Text("Pack") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = draft.batchNumber,
                    onValueChange = { onChange(draft.copy(batchNumber = it.uppercase())) },
                    label = { Text("Batch") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = draft.expiryDate,
                    onValueChange = { onChange(draft.copy(expiryDate = it)) },
                    label = { Text("Expiry (MM/YYYY)") },
                    placeholder = { Text("MM/YYYY") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = draft.purchasePrice,
                    onValueChange = { onChange(draft.copy(purchasePrice = it)) },
                    label = { Text("Rate") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = draft.mrp,
                    onValueChange = { onChange(draft.copy(mrp = it)) },
                    label = { Text("MRP") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

/* --------------------------- phone-side bill parser --------------------------- */

private suspend fun parseBillBitmap(bitmap: Bitmap): List<BillDraft> = withContext(Dispatchers.Default) {
    val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    try {
        var bestLines = emptyList<BillLine>()
        var bestParsed = BillLensParser.parseBill(emptyList())
        var bestScore = Int.MIN_VALUE

        for (degrees in intArrayOf(0, 90, 180, 270)) {
            val rotated = rotateBitmap(bitmap, degrees.toFloat())
            val image = InputImage.fromBitmap(rotated, 0)
            val ocrResult = recognizer.process(image).awaitResult()
            val atoms = ocrResult.extractAtoms()
            val lines = BillLensParser.flattenText(ocrResult)
            val parsed = BillLensParser.parseBill(lines)
            if (rotated !== bitmap) rotated.recycle()

            // Keep the existing rotation detector, then prefer the rotation whose
            // bill-lens arithmetic assignment is consistent.
            val score = orientationScore(atoms) * 10 +
                (if (parsed.columns != null) 500 else 0) +
                parsed.items.count { it.consistent } * 40 +
                parsed.items.size
            Log.d(
                "BillImportDebug",
                "ROT[$degrees] score=$score header=${orientationScore(atoms)} " +
                    "lensCols=${parsed.columns != null} items=${parsed.items.size}"
            )
            if (score > bestScore) {
                bestScore = score
                bestLines = lines
                bestParsed = parsed
            }
        }

        // bill-lens line indices must line up with the rows used for batch/expiry.
        val rows = bestLines.map { line ->
            line.words.map { word ->
                OcrAtom(
                    text = word.text,
                    x = (word.x0 + word.x1) / 2f,
                    y = (word.y0 + word.y1) / 2f,
                    height = word.y1 - word.y0
                )
            }
        }
        val columns = extractHeaderColumns(rows)

        Log.d("BillImportDebug", "BILL-LENS-COLUMNS=${bestParsed.columns != null}")
        for ((index, line) in rows.withIndex()) {
            Log.d(
                "BillImportDebug",
                "LINE[$index] " + line.joinToString(" | ") {
                    "${it.text}@${it.x.toInt()}"
                }
            )
        }
        Log.d(
            "BillImportDebug",
            "HEADER-COLS " + columns.entries.joinToString(" | ") {
                "${it.key}@${it.value.toInt()}"
            }
        )
        for ((index, item) in bestParsed.items.withIndex()) {
            Log.d(
                "BillImportDebug",
                "LENS-ITEM[$index] name='${item.name}' lines=${item.lines} " +
                    "qty=${item.qty} rate=${item.rate} mrp=${item.mrp} " +
                    "amount=${item.amount} consistent=${item.consistent}"
            )
        }

        val lensDrafts = bestParsed.items.mapNotNull { item ->
            // bill-lens can keep one physical row across several OCR lines.
            // Use every line it reports, otherwise batch/rate live on a line
            // that never reaches this draft.
            val rowAtoms = item.lines
                .mapNotNull { index -> rows.getOrNull(index) }
                .flatten()
                .sortedBy { it.x }
            if (rowAtoms.isEmpty()) return@mapNotNull null
            mapLensItemToDraft(
                item = item,
                row = TableRow(rowAtoms.joinToString(" ") { it.text }, rowAtoms),
                columns = columns
            )
        }

        val tableRows = extractTableRows(rows)
        val drafts = if (lensDrafts.isNotEmpty()) {
            lensDrafts.toMutableList()
        } else {
            // Fallback: the earlier anchored parser, for bills bill-lens cannot score.
            tableRows.mapNotNull { parseRowToDraft(it, columns) }.toMutableList()
        }

        normalizeUnits(drafts)
        val finalDrafts = dedupeDrafts(drafts)
        for ((index, draft) in finalDrafts.withIndex()) {
            Log.d(
                "BillImportDebug",
                "DRAFT[$index] name='${draft.name}' company='${draft.company}' " +
                    "batch='${draft.batchNumber}' unit='${draft.unit}' " +
                    "rate=${draft.purchasePrice} mrp=${draft.mrp} exp=${draft.expiryDate}"
            )
        }
        return@withContext finalDrafts
    } finally {
        recognizer.close()
    }
}

private fun com.google.mlkit.vision.text.Text.extractAtoms(): List<OcrAtom> {
    val result = mutableListOf<OcrAtom>()
    for (block in textBlocks) {
        for (line in block.lines) {
            for (element in line.elements) {
                val box = element.boundingBox ?: continue
                val text = element.text.trim()
                if (text.isBlank()) continue
                result.add(
                    OcrAtom(
                        text = text,
                        x = (box.left + box.right) / 2f,
                        y = (box.top + box.bottom) / 2f,
                        height = (box.bottom - box.top).toFloat()
                    )
                )
            }
        }
    }
    return result
}

private fun rotateBitmap(bitmap: Bitmap, degrees: Float): Bitmap {
    if (degrees == 0f) return bitmap
    val matrix = Matrix().apply { postRotate(degrees) }
    return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
}

private fun loadScaledBitmap(context: Context, uri: Uri, maxDimension: Int = 2600): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    try {
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, bounds)
        }
    } catch (_: Throwable) {
    }

    val longestSide = maxOf(bounds.outWidth, bounds.outHeight)
    var sampleSize = 1
    while (longestSide > 0 && longestSide / sampleSize > maxDimension) sampleSize *= 2

    fun toArgb(bitmap: Bitmap): Bitmap =
        if (bitmap.config == Bitmap.Config.ARGB_8888) bitmap
        else bitmap.copy(Bitmap.Config.ARGB_8888, false)

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        var decoderSample = sampleSize
        while (decoderSample <= 16) {
            try {
                val source = ImageDecoder.createSource(context.contentResolver, uri)
                val decoded = ImageDecoder.decodeBitmap(source) { decoder, _, _ ->
                    decoder.setTargetSampleSize(decoderSample)
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }
                return toArgb(decoded)
            } catch (_: Throwable) {
                decoderSample *= 2
            }
        }
    }

    var fdSample = sampleSize
    while (fdSample <= 16) {
        var decoded: Bitmap? = null
        try {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                val options = BitmapFactory.Options().apply {
                    inSampleSize = fdSample
                    inPreferredConfig = Bitmap.Config.RGB_565
                }
                decoded = BitmapFactory.decodeFileDescriptor(pfd.fileDescriptor, null, options)
            }
        } catch (_: Throwable) {
        }
        if (decoded != null) return toArgb(decoded!!)
        fdSample *= 2
    }
    return null
}

private fun countHeaderKeywords(atoms: List<OcrAtom>): Int {
    var count = 0
    for (atom in atoms) {
        val upper = atom.text.uppercase()
        for (keyword in HEADER_KEYWORDS) {
            if (upper.contains(keyword)) count++
        }
    }
    return count
}

private fun groupAtomsIntoRows(atoms: List<OcrAtom>): List<List<OcrAtom>> {
    if (atoms.isEmpty()) return emptyList()
    val sorted = atoms.sortedBy { it.y }
    val rows = mutableListOf<List<OcrAtom>>()
    var current = mutableListOf(sorted.first())
    val averageHeight = sorted.sumOf { it.height.toDouble() } / sorted.size
    val threshold = maxOf(12.0, averageHeight * 0.6)

    for (atom in sorted.drop(1)) {
        val currentY = current.sumOf { it.y.toDouble() } / current.size
        if (abs(atom.y - currentY) <= threshold) {
            current.add(atom)
        } else {
            rows.add(current.sortedBy { it.x })
            current = mutableListOf(atom)
        }
    }
    if (current.isNotEmpty()) rows.add(current.sortedBy { it.x })
    return rows
}

private fun normalizeHeaderText(text: String): String =
    text.uppercase().replace(HEADER_TEXT_RE, " ").trim()

private fun matchesAlias(normalized: String, aliases: List<String>): Boolean =
    labelScore(normalized, aliases) > 0

private fun headerAliasScore(text: String): Int {
    val normalized = normalizeHeaderText(text)
    return HEADER_ALIASES.values.count { aliases -> labelScore(normalized, aliases) > 0 }
}

private data class HeaderInfo(
    val rowIndex: Int,
    val columnCount: Int,
    val columns: Map<String, Float>
)

private fun findHeaderInfo(rows: List<List<OcrAtom>>): HeaderInfo {
    var best = HeaderInfo(-1, 0, emptyMap())

    for ((index, row) in rows.withIndex()) {
        val columns = mutableMapOf<String, Float>()
        val scores = mutableMapOf<String, Int>()
        val weakCandidates = mutableListOf<Pair<HeaderMatch, OcrAtom>>()

        // Pass 1: strong labels only.
        for (atom in row) {
            val match = bestHeaderField(atom.text, allowWeak = false) ?: continue
            if (match.score < 60) continue
            if (isWeakHeaderLabel(atom.text, match.field)) {
                weakCandidates.add(match to atom)
                continue
            }
            val previous = scores[match.field]
            if (previous == null || match.score > previous) {
                columns[match.field] = atom.x
                scores[match.field] = match.score
            }
        }

        // Pass 2: allow Name/Co./Firm only on a clearly recognised header row.
        val hasPriceAnchor = listOf("RATE", "MRP", "AMOUNT").any { it in columns }
        if (columns.size >= 3 && hasPriceAnchor) {
            for ((match, atom) in weakCandidates) {
                if (match.field in columns) continue
                val previous = scores[match.field]
                if (previous == null || match.score > previous) {
                    columns[match.field] = atom.x
                    scores[match.field] = match.score
                }
            }
        }

        if (columns.size > best.columnCount) {
            best = HeaderInfo(index, columns.size, columns)
        }
    }
    return best
}

private fun extractHeaderColumns(rows: List<List<OcrAtom>>): Map<String, Float> =
    findHeaderInfo(rows).columns

private fun orientationScore(atoms: List<OcrAtom>): Int {
    if (atoms.isEmpty()) return -1000
    val rows = groupAtomsIntoRows(atoms)
    val header = findHeaderInfo(rows)
    if (header.columnCount == 0) return countHeaderKeywords(atoms)

    val dataRows = rows.drop(header.rowIndex + 1).count { row ->
        row.size >= 3 && row.any { atom ->
            val text = cleanAtomText(atom.text).replace(",", "")
            NUMBER_RE.matchEntire(text) != null && text.contains(".")
        }
    }
    // A 180-degree rotation still "recognises" the labels, but in reverse
    // order (AMOUNT ... HSN). Reward the natural left-to-right bill order so
    // the upright rotation wins instead of a mirrored one.
    val naturalOrder = listOf("MFG", "ITEM", "PACK", "BATCH", "EXP", "QTY", "MRP", "RATE", "AMOUNT")
    var orderHits = 0
    for (i in 1 until naturalOrder.size) {
        val left = header.columns[naturalOrder[i - 1]]
        val right = header.columns[naturalOrder[i]]
        if (left != null && right != null && left < right) orderHits++
    }

    val positionScore = (rows.size - header.rowIndex).coerceAtMost(30)
    return header.columnCount * 100 + orderHits * 80 + dataRows.coerceAtMost(10) * 5 + positionScore
}

private fun extractTableRows(rows: List<List<OcrAtom>>): List<TableRow> =
    rows.mapNotNull { row ->
        val rawText = row.joinToString(" ") { it.text }
        val upper = rawText.uppercase()
        if (row.size >= 2 && EXCLUDE_BOILERPLATE.none { upper.contains(it) }) {
            TableRow(rawText, row.sortedBy { it.x })
        } else {
            null
        }
    }

private fun cleanAtomText(text: String): String = text.trim().trim('.', ',', ':', ';')

private fun <T> nearestByX(
    x: Float?,
    candidates: List<T>,
    tolerance: Float,
    xOf: (T) -> Float
): T? {
    if (x == null || candidates.isEmpty()) return null
    val closest = candidates.minByOrNull { abs(xOf(it) - x) } ?: return null
    return if (abs(xOf(closest) - x) <= tolerance) closest else null
}

/**
 * Pull the MFG code from the bill's MFG column instead of guessing from a
 * hard-coded company list. Real bills use short codes (MAN, AZK, AKN, ANE),
 * often glued to an HSN/rack number such as 30049099AZK or R1E3A30049079MAN.
 * Batch/expiry/pack tokens are never considered.
 */
private fun mfgCodeFromPart(rawPart: String): String? {
    val part = cleanAtomText(rawPart).uppercase()
    if (part.isBlank()) return null
    if (part in NON_BATCH_WORDS) return null

    MFG_ALIASES[part]?.let { return it }
    if (part in MFG_CODES) return part

    // Plain standalone code, e.g. AZK / MAN / ANE.
    if (part.length in 2..8 && part.all { it.isLetter() }) return part

    // Glued code: the trailing 3 letters must follow at least five digits.
    if (part.length > 24) return null
    val match = MFG_SUFFIX_RE.matchEntire(part) ?: return null
    if (match.groupValues[1].count { it.isDigit() } < 5) return null
    val code = match.groupValues[2]
    if (code in NON_BATCH_WORDS) return null
    return MFG_ALIASES[code] ?: code
}

private fun extractCompany(
    atoms: List<OcrAtom>,
    columns: Map<String, Float>,
    batchNumber: String,
    tolerance: Float
): String {
    val batchUpper = batchNumber.uppercase()
    val mfgX = columns["MFG"]
    val itemX = columns["ITEM"]
    // Company must come from the COMP/MFG column only. A wide tolerance used
    // to pull product words (e.g. RESPULES) into the company field.
    val companyBand = if (mfgX != null && itemX != null) abs(itemX - mfgX) * 0.25f else 90f
    val maxDistance = if (mfgX == null) Float.MAX_VALUE else minOf(tolerance, maxOf(55f, companyBand))

    val candidates = mutableListOf<Triple<Int, Float, String>>()
    for (atom in atoms) {
        val atomText = cleanAtomText(atom.text).uppercase()
        if (atomText.isBlank()) continue
        if (DATE_RE.matchEntire(atomText) != null) continue
        if (NUMBER_RE.matchEntire(atomText.replace(",", "")) != null) continue
        if (PACK_RE.matchEntire(atomText) != null) continue
        if (atomText == batchUpper) continue

        val distance = if (mfgX == null) 0f else abs(atom.x - mfgX)
        if (distance > maxDistance) continue

        for (part in atomText.split(Regex("\\s+"))) {
            if (part.isBlank()) continue
            val company = mfgCodeFromPart(part) ?: continue
            if (company.uppercase() == batchUpper) continue

            val partUpper = part.uppercase()
            val knownCode = partUpper in MFG_ALIASES || partUpper in MFG_CODES
            val score = (if (knownCode) 100 else 10) +
                (if (partUpper.length in 2..5) 5 else 0)
            candidates.add(Triple(score, distance, company))
        }
    }

    return candidates
        .sortedWith(compareByDescending<Triple<Int, Float, String>> { it.first }.thenBy { it.second })
        .firstOrNull()
        ?.third
        .orEmpty()
}

/** Bill rows are previewed in MM/YYYY and canonicalized only when saved. */
private fun parseExpiryDate(expiry: String): String =
    ExpiryDate.display(expiry) ?: UNREADABLE_EXPIRY

private fun extractPackUnit(text: String): String {
    val upper = text.uppercase()
    STRIP_UNIT_RE.find(upper)?.let {
        return "Strip (${it.groupValues[1].toInt()} pills)"
    }
    ML_UNIT_RE.find(upper)?.let {
        return "Bottle (${it.groupValues[1].toInt()} ml)"
    }
    GM_UNIT_RE.find(upper)?.let {
        val grams = it.groupValues[1].toInt()
        return if (upper.contains("GEL") || upper.contains("CREAM") || upper.contains("OINT")) {
            "Tube ($grams g)"
        } else {
            "Pack ($grams)"
        }
    }
    if (listOf("TAB", "CAP", "TABLET", "CAPSULE").any { upper.contains(it) }) return "Strip (10 pills)"
    if (listOf("SYRUP", "SUSP", "LIQUID", "SOLUTION").any { upper.contains(it) }) return "Bottle (100 ml)"
    if (upper.contains("SACHET") || upper.contains("POUCH")) return "Sachet (1)"
    if (listOf("TUBE", "CREAM", "GEL").any { upper.contains(it) }) return "Tube (1)"
    return "Pack (1)"
}

private fun unitFromPackText(packText: String, rawText: String): String {
    if (packText.isBlank()) return extractPackUnit(rawText)
    val upper = packText.uppercase()
    val size = (DIGITS_RE.find(upper)?.value?.toIntOrNull() ?: 10).coerceAtLeast(1)
    return when {
        listOf("TAB", "CAP", "PILL").any { upper.contains(it) } -> "Strip ($size pills)"
        upper.contains("ML") -> "Bottle ($size ml)"
        upper.contains("GM") || Regex("\\d+G\\b").containsMatchIn(upper) -> {
            val rawUpper = rawText.uppercase()
            if (listOf("GEL", "CREAM", "OINT").any { rawUpper.contains(it) }) {
                "Tube ($size g)"
            } else {
                "Pack ($size)"
            }
        }
        else -> extractPackUnit(rawText)
    }
}

private fun spaceOutNameToken(text: String): String {
    var out = LETTER_DIGIT_BOUNDARY_RE.replace(text, " ")
    out = UNIT_SUFFIX_BOUNDARY_RE.replace(out, " $1")
    return out.replace(WORD_BOUNDARY_RE, " ").trim()
}

private fun titleCaseLikePython(text: String): String {
    val result = StringBuilder()
    var capitalizeNext = true
    for (char in text) {
        if (char.isLetterOrDigit()) {
            result.append(if (capitalizeNext) char.uppercaseChar() else char.lowercaseChar())
            capitalizeNext = false
        } else {
            result.append(char)
            capitalizeNext = true
        }
    }
    return result.toString()
}

private fun sha256Hex(input: String): String {
    val bytes = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
    return bytes.joinToString("") { "%02X".format(it.toInt() and 0xFF) }
}

private fun draftKey(name: String, batch: String): String =
    "${name.trim().uppercase()}|${batch.trim().uppercase()}"

private fun dedupeDrafts(drafts: List<BillDraft>): List<BillDraft> {
    val seen = mutableSetOf<String>()
    return drafts.filter { seen.add(draftKey(it.name, it.batchNumber)) }
}

private fun normalizeUnits(drafts: MutableList<BillDraft>) {
    val defaults = setOf("Strip (10 pills)", "Pack (1)")
    val unitByName = mutableMapOf<String, String>()
    for (draft in drafts) {
        if (draft.unit !in defaults) unitByName[draft.name.uppercase()] = draft.unit
    }
    for (index in drafts.indices) {
        unitByName[drafts[index].name.uppercase()]?.let { unit ->
            drafts[index] = drafts[index].copy(unit = unit)
        }
    }
}

private fun round2(value: Double): Double = round(value * 100.0) / 100.0

private fun parseRowToDraft(row: TableRow, columns: Map<String, Float>): BillDraft? {
    val rawText = row.rawText.trim()
    if (rawText.isBlank() || row.atoms.size < 2) return null

    val upperText = rawText.uppercase()
    if (EXCLUDE_BOILERPLATE.any { upperText.contains(it) }) return null
    if (headerAliasScore(rawText) >= 3) return null

    val atoms = row.atoms.sortedBy { it.x }
    val allX = atoms.map { it.x }
    val span = if (allX.size > 1) (allX.maxOrNull()!! - allX.minOrNull()!!) else 1f
    val tolerance = maxOf(120f, span * 0.12f)

    val expiryAtom = atoms
        .filter { DATE_RE.matchEntire(cleanAtomText(it.text)) != null }
        .maxByOrNull { it.x }
    val expiryDate = parseExpiryDate(expiryAtom?.let { cleanAtomText(it.text) }.orEmpty())

    val packCandidates = atoms.filter { PACK_RE.matchEntire(cleanAtomText(it.text)) != null }
    val packAtom = nearestByX(columns["PACK"], packCandidates, tolerance) { it.x }
        ?: packCandidates.lastOrNull()
    val packText = packAtom?.let { cleanAtomText(it.text) }.orEmpty()
    val unit = unitFromPackText(packText, rawText)

    // Rotation can put EXP to the left or right of BATCH, so never filter by
    // "x < expiry". Pick the alnum token closest to the BATCH header instead.
    val batchCandidates = atoms.filter { atom ->
        val text = cleanAtomText(atom.text).uppercase()
        BATCH_RE.matchEntire(text) != null &&
            text !in NON_BATCH_WORDS &&
            !text.all { it.isDigit() } &&
            PACK_RE.matchEntire(text) == null
    }
    val batchX = columns["BATCH"]
    val batchAtom = nearestByX(batchX, batchCandidates, tolerance) { it.x }
        ?: batchCandidates.minByOrNull { atom ->
            if (batchX == null) 0f else abs(atom.x - batchX)
        }
    val batchNumber = batchAtom?.let { cleanAtomText(it.text).uppercase() }
        ?: "BATCH-" + sha256Hex(rawText).take(6)

    val numbers = atoms.mapNotNull { atom ->
        val text = cleanAtomText(atom.text).replace(",", "")
        if (NUMBER_RE.matchEntire(text) != null && text.length != 8) {
            OcrNumber(text, atom.x, text.toDoubleOrNull() ?: return@mapNotNull null)
        } else {
            null
        }
    }.sortedBy { it.x }
    if (numbers.isEmpty()) return null
    val hasDecimalPrice = numbers.any { it.text.contains(".") }
    if (numbers.size < 2 && !hasDecimalPrice) return null
    if (expiryAtom == null && packAtom == null && !hasDecimalPrice) return null

    val decimals = numbers.dropLast(1).filter { it.text.contains(".") }
    val integers = numbers.dropLast(1).filter { !it.text.contains(".") }

    var rateAtom = nearestByX(columns["RATE"], decimals, tolerance) { it.x }
    // Some bills label the MRP column as NET AMOUNT / NETAMT. Use that only
    // when an explicit MRP header is missing; otherwise NETAMT is line amount.
    val mrpColumn = columns["MRP"] ?: columns["AMOUNT"]
    var mrpAtom = nearestByX(mrpColumn, decimals, tolerance) { it.x }
    if (rateAtom == null || mrpAtom == null || rateAtom === mrpAtom) {
        if (decimals.size >= 2) {
            val sorted = decimals.sortedBy { it.value }
            rateAtom = sorted.first()
            mrpAtom = sorted.last()
        } else if (decimals.size == 1) {
            rateAtom = decimals[0]
            mrpAtom = decimals[0]
        }
    }

    var rate = rateAtom?.value ?: integers.lastOrNull()?.value ?: 0.0
    var mrp = mrpAtom?.value ?: rate
    if (mrp < rate) mrp = rate
    if (rate <= 0.0 && mrp > 0.0) rate = mrp

    val company = extractCompany(
        atoms = atoms,
        columns = columns,
        batchNumber = batchNumber,
        tolerance = tolerance
    )

    // Bill rotation mirrors column order. Take the neighbours that actually
    // sit on either side of ITEM instead of assuming COMP < ITEM < PACK.
    val itemX = columns["ITEM"]
    val leftEdge = if (itemX != null) {
        columns.entries.filter { it.key != "ITEM" && it.value < itemX }
            .maxByOrNull { it.value }?.value
    } else null
    val rightEdge = if (itemX != null) {
        columns.entries.filter { it.key != "ITEM" && it.value > itemX }
            .minByOrNull { it.value }?.value
    } else null
    val nameLeft = leftEdge?.plus(tolerance * 0.25f) ?: Float.NEGATIVE_INFINITY
    val nameRight = rightEdge?.minus(tolerance * 0.25f) ?: Float.POSITIVE_INFINITY
    val nameNumberLimit = packAtom?.x ?: Float.POSITIVE_INFINITY
    val companyX = columns["MFG"]
    val companyTol = if (companyX != null && itemX != null) {
        minOf(tolerance, maxOf(45f, abs(itemX - companyX) * 0.3f))
    } else if (companyX != null) {
        minOf(tolerance, 90f)
    } else 0f

    val nameParts = mutableListOf<String>()
    for (atom in atoms) {
        val text = cleanAtomText(atom.text)
        val upper = text.uppercase()
        if (atom.x < nameLeft || atom.x > nameRight) continue
        // Do not let the COMP column leak into the medicine name.
        if (companyX != null && abs(atom.x - companyX) <= companyTol) continue
        if (PACK_RE.matchEntire(upper) != null) continue
        if (BATCH_RE.matchEntire(upper) != null &&
            (upper == batchNumber.uppercase() || upper in NON_BATCH_WORDS)
        ) continue
        if (DATE_RE.matchEntire(upper) != null) continue
        val noComma = upper.replace(",", "")
        if (NUMBER_RE.matchEntire(noComma) != null &&
            (noComma.length == 8 || atom.x >= nameNumberLimit - tolerance)
        ) continue
        if (upper in MFG_ALIASES || upper in MFG_CODES || (upper.length == 8 && upper.all { it.isDigit() })) continue
        if (RACK_RE.matchEntire(upper) != null) continue

        var cleaned = text.replace(PAREN_HINT_RE, "")
        cleaned = spaceOutNameToken(cleaned)
        if (cleaned.length >= 2 && !cleaned.all { it.isDigit() }) nameParts.add(cleaned)
    }

    if (nameParts.isEmpty()) {
        var fallback = rawText.replace(LEADING_NUMBER_RE, "")
        fallback = fallback.replace(EIGHT_DIGITS_RE, "")
        fallback = fallback.replace(WORD_BOUNDARY_RE, " ").trim(' ', '-', '/', '.', ',')
        if (fallback.length >= 3) nameParts.add(fallback)
    }

    var cleanName = titleCaseLikePython(nameParts.joinToString(" "))
    cleanName = cleanName.replace(MG_WORD_RE, "MG").replace(WORD_BOUNDARY_RE, " ").trim()
    if (cleanName.length < 3) return null

    return BillDraft(
        name = cleanName,
        company = company,
        unit = unit,
        batchNumber = batchNumber,
        expiryDate = expiryDate,
        purchasePrice = round2(rate).toString(),
        mrp = round2(mrp).toString()
    )
}

/**
 * bill-lens supplies the medicine name and the arithmetically checked
 * qty/rate/amount/MRP. Batch, expiry, company and pack still come from the
 * anchored atoms on the same OCR line, then the result is saved with stock 0.
 */
private fun mapLensItemToDraft(
    item: BillLensItem,
    row: TableRow,
    columns: Map<String, Float>
): BillDraft? {
    val rawText = row.rawText.trim()
    if (rawText.isBlank() || row.atoms.isEmpty()) return null
    val upperText = rawText.uppercase()
    if (EXCLUDE_BOILERPLATE.any { upperText.contains(it) }) return null

    val atoms = row.atoms.sortedBy { it.x }
    val allX = atoms.map { it.x }
    val span = if (allX.size > 1) (allX.maxOrNull()!! - allX.minOrNull()!!) else 1f
    val tolerance = maxOf(120f, span * 0.12f)

    val expiryAtom = atoms
        .filter { DATE_RE.matchEntire(cleanAtomText(it.text)) != null }
        .maxByOrNull { it.x }
    val expiryDate = parseExpiryDate(expiryAtom?.let { cleanAtomText(it.text) }.orEmpty())

    val nameUpper = item.name.uppercase()
    val liquidLike = Regex("ML\\b", RegexOption.IGNORE_CASE).containsMatchIn(nameUpper) ||
        Regex("\\b(SYRUP|SUSP|LIQUID|SOLUTION)\\b").containsMatchIn(nameUpper)
    val packTextFromItem = item.pack?.let { size ->
        if (liquidLike) "$size ML" else "${size}TAB"
    }.orEmpty()

    val packCandidates = atoms.filter { PACK_RE.matchEntire(cleanAtomText(it.text)) != null }
    val packAtom = nearestByX(columns["PACK"], packCandidates, tolerance) { it.x }
        ?: packCandidates.lastOrNull()
    val packText = packTextFromItem.ifBlank {
        packAtom?.let { cleanAtomText(it.text) }.orEmpty()
    }
    val unit = unitFromPackText(packText, "$rawText ${item.name}")

    // Rotation can put EXP to the left or right of BATCH, so never filter by
    // "x < expiry". Pick the alnum token closest to the BATCH header instead.
    val batchCandidates = atoms.filter { atom ->
        val text = cleanAtomText(atom.text).uppercase()
        BATCH_RE.matchEntire(text) != null &&
            text !in NON_BATCH_WORDS &&
            !text.all { it.isDigit() } &&
            PACK_RE.matchEntire(text) == null
    }
    val batchX = columns["BATCH"]
    val batchAtom = nearestByX(batchX, batchCandidates, tolerance) { it.x }
        ?: batchCandidates.minByOrNull { atom ->
            if (batchX == null) 0f else abs(atom.x - batchX)
        }
    val batchNumber = batchAtom?.let { cleanAtomText(it.text).uppercase() }
        ?: "BATCH-" + sha256Hex(rawText).take(6)

    var rate = item.rate ?: run {
        val qty = item.qty
        if (item.amount != null && qty != null && qty > 0) item.amount / qty else null
    } ?: 0.0
    var mrp = item.mrp ?: rate
    if (mrp < rate) mrp = rate
    if (rate <= 0.0 && mrp > 0.0) rate = mrp

    val company = extractCompany(
        atoms = atoms,
        columns = columns,
        batchNumber = batchNumber,
        tolerance = tolerance
    )

    var cleanName = titleCaseLikePython(spaceOutNameToken(item.name))
    cleanName = cleanName.replace(MG_WORD_RE, "MG").replace(WORD_BOUNDARY_RE, " ").trim()
    if (cleanName.length < 3) return null

    return BillDraft(
        name = cleanName,
        company = company,
        unit = unit,
        batchNumber = batchNumber,
        expiryDate = expiryDate,
        purchasePrice = round2(rate).toString(),
        mrp = round2(mrp).toString()
    )
}

/* --------------------------- direct database save --------------------------- */

private suspend fun saveBillDrafts(repository: MedicalRepository, drafts: List<BillDraft>): BillSaveResult {
    val unique = linkedMapOf<String, BillDraft>()
    for (draft in drafts) {
        if (!draft.selected || draft.name.isBlank()) continue
        unique.putIfAbsent(draftKey(draft.name, draft.batchNumber), draft)
    }
    if (unique.isEmpty()) return BillSaveResult(0, emptyList())

    val rejected = mutableListOf<BillRejectedRow>()
    var saved = 0

    for (draft in unique.values) {
        val identity = BillImportRules.identity(draft.name, draft.company, draft.unit)
        val name = identity.name
        val company = identity.company
        val unit = identity.unit
        val computedCatalogId = identity.catalogId

        // Phase 1: bill rows never create custom medicines. Only an exact
        // catalog identity (or the locked name|company|unit triple) is usable.
        val match = repository.getByCatalogId(computedCatalogId)
            ?: repository.getByCatalogTriple(name, company, unit)
        if (match == null) {
            rejected.add(
                BillRejectedRow(
                    name = name,
                    reason = BillImportRules.rejectionReason(identity)
                )
            )
            continue
        }

        val medicine = match.medicine
        val catalogId = medicine.catalogId.trim().uppercase().ifBlank { computedCatalogId }
        val batchNumber = draft.batchNumber.trim().uppercase().ifBlank {
            "BATCH-" + sha256Hex(name).take(6)
        }
        val expiryDate = parseExpiryDate(draft.expiryDate)
        val purchasePrice = draft.purchasePrice.toDoubleOrNull()?.coerceAtLeast(0.0) ?: 0.0
        val mrp = draft.mrp.toDoubleOrNull()?.coerceAtLeast(0.0) ?: 0.0

        val existingBatch = repository.getBatchByOverlayKey(catalogId, batchNumber, expiryDate)
        if (existingBatch == null) {
            repository.addBatch(
                medicineId = medicine.id,
                batchNumber = batchNumber,
                expiryDate = expiryDate,
                purchasePrice = purchasePrice,
                mrp = mrp,
                stockQuantity = 0,
                stocked = false,
                catalogId = catalogId
            )
        } else {
            repository.updateBatch(
                existingBatch.copy(
                    purchasePrice = purchasePrice,
                    mrp = mrp,
                    sellingPrice = mrp
                )
            )
        }
        saved++
    }

    return BillSaveResult(saved, rejected)
}

private suspend fun <T> Task<T>.awaitResult(): T = suspendCancellableCoroutine { continuation ->
    addOnSuccessListener { result -> if (continuation.isActive) continuation.resume(result) }
    addOnFailureListener { error -> if (continuation.isActive) continuation.resumeWithException(error) }
    addOnCanceledListener { continuation.cancel() }
}
