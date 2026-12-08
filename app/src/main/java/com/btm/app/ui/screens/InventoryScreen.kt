package com.btm.app.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.btm.app.data.BatchEntity
import com.btm.app.data.CompanyCatalogManager
import com.btm.app.data.SupabaseManager
import com.btm.app.data.MedicalRepository
import com.btm.app.data.MedicineEntity
import com.btm.app.data.MedicineWithBatches
import com.btm.app.ui.components.BarcodeScannerModal
import com.btm.app.ui.components.LabelStickerDialog
import com.btm.app.ui.components.PackageCameraModal
import com.btm.app.ui.components.PackagePreviewModal
import com.btm.app.util.ExpiryDate
import com.btm.app.util.FieldConfidence
import com.btm.app.util.FieldSuggestion
import com.btm.app.util.KnownProduct
import com.btm.app.util.LabelLine
import com.btm.app.util.PackageLabelParser
import com.btm.app.util.PackageScanResult
import com.btm.app.util.PackSuggestion
import com.btm.app.util.ScheduleUtils
import com.btm.app.util.StockUtils
import com.btm.app.util.StockSyncRules
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun InventoryScreen(
    repository: MedicalRepository,
    onBack: () -> Unit,
    onOpenBillImport: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var searchQuery by remember { mutableStateOf("") }
    var selectedTab by remember { mutableStateOf(0) } // 0: All, 1: Low Stock, 2: Expiring Soon, 3: Expired
    var sortOrder by remember { mutableStateOf("A_TO_Z") } // "A_TO_Z", "Z_TO_A", or "DEFAULT"
    var showBarcodeScanner by remember { mutableStateOf(false) }
    var isScanningBarcodeForNewMedicine by remember { mutableStateOf(false) }
    var itemToDelete by remember { mutableStateOf<MedicineEntity?>(null) }
    var batchToAdjustStock by remember { mutableStateOf<BatchEntity?>(null) }
    var batchToDelete by remember { mutableStateOf<BatchEntity?>(null) }
    var adjustedStockText by remember { mutableStateOf("") }
    var selectedMedicineForLabel by remember { mutableStateOf<MedicineWithBatches?>(null) }

    val allMedicines by repository.searchMedicinesFlow(searchQuery).collectAsState(initial = emptyList())

    val filteredMedicines = remember(allMedicines, selectedTab, sortOrder) {
        val today = LocalDate.now()
        val tabFiltered = allMedicines.filter { medWithBatches ->
            when (selectedTab) {
                1 -> StockUtils.isLowStock(medWithBatches.medicine, medWithBatches.batches)
                2 -> medWithBatches.batches.any { it.isExpiringSoon(60, today) }
                3 -> medWithBatches.batches.any { it.isExpired(today) }
                else -> true
            }
        }
        when (sortOrder) {
            "A_TO_Z" -> tabFiltered.sortedBy { it.medicine.name.trim().lowercase() }
            "Z_TO_A" -> tabFiltered.sortedByDescending { it.medicine.name.trim().lowercase() }
            else -> tabFiltered
        }
    }

    var showAddMedicineDialog by remember { mutableStateOf(false) }
    var selectedMedicineForAddBatch by remember { mutableStateOf<MedicineWithBatches?>(null) }

    // Add Medicine Form state
    var medName by remember { mutableStateOf("") }
    var medGeneric by remember { mutableStateOf("") }
    var medCompany by remember { mutableStateOf("") }
    var packUnit by remember { mutableStateOf("Strip") }
    var piecesInside by remember { mutableStateOf("15") }
    var medBarcode by remember { mutableStateOf("") }
    var medMinStockText by remember { mutableStateOf("10") }
    var isRxRequired by remember { mutableStateOf(false) }
    var scheduleType by remember { mutableStateOf("General") }
    var isDivisible by remember { mutableStateOf(false) }
    var pillsPerStripText by remember { mutableStateOf("") }
    var stripsPerBoxText by remember { mutableStateOf("") }
    var packFormatRawText by remember { mutableStateOf("") }
    // Single-item package scan flow: front photo -> optional back photo -> preview -> apply.
    var showPackageCamera by remember { mutableStateOf(false) }
    var packageSide by remember { mutableStateOf("FRONT") }
    var packageFrontLines by remember { mutableStateOf<List<LabelLine>>(emptyList()) }
    var packageBackLines by remember { mutableStateOf<List<LabelLine>>(emptyList()) }
    var packageResult by remember { mutableStateOf<PackageScanResult?>(null) }
    var packageActiveField by remember { mutableStateOf<String?>(null) }
    var packageBusy by remember { mutableStateOf(false) }
    var packageGlareWarning by remember { mutableStateOf(false) }
    // Phase 1: the package camera only edits an existing catalog batch.
    var packageForExistingBatch by remember { mutableStateOf(false) }

    // Values carried from the preview into the Add Batch dialog after saving the item.
    var scannedBatchNumber by remember { mutableStateOf("") }
    var scannedExpiryDate by remember { mutableStateOf("") }
    var scannedMrp by remember { mutableStateOf("") }
    var scannedCost by remember { mutableStateOf("") }

    val companyListEnabled by CompanyCatalogManager.enabledFlow(context).collectAsState(initial = false)
    val downloadedCompanies by CompanyCatalogManager.downloadedCompaniesFlow(context)
        .collectAsState(initial = emptySet())
    val learnedCompanies by CompanyCatalogManager.learnedCompaniesFlow(context)
        .collectAsState(initial = emptySet())

    val localKnownCompanies = remember(allMedicines) {
        allMedicines.map { CompanyCatalogManager.normalize(it.medicine.company) }
            .filter { it.length >= 3 && it.any(Char::isLetter) }
            .toSet()
    }
    val effectiveKnownCompanies = remember(
        localKnownCompanies,
        companyListEnabled,
        downloadedCompanies,
        learnedCompanies
    ) {
        localKnownCompanies + learnedCompanies +
            (if (companyListEnabled) downloadedCompanies else emptySet())
    }
    val knownProducts = remember(allMedicines) {
        allMedicines.map { medWithBatches ->
            val med = medWithBatches.medicine
            KnownProduct(
                name = med.name,
                company = med.company,
                unit = med.unit,
                piecesInside = pillsPerPackOf(med).coerceAtLeast(1)
            )
        }
    }

    val packageGalleryPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        packageBusy = true
        scope.launch {
            val bitmap = PackageLabelParser.loadBitmap(context, uri)
            if (bitmap == null) {
                packageBusy = false
                Toast.makeText(context, "Could not open that photo.", Toast.LENGTH_LONG).show()
                return@launch
            }
            val lines = PackageLabelParser.readLines(bitmap)
            if (packageSide == "FRONT") packageFrontLines = lines else packageBackLines = lines
            packageResult = PackageLabelParser.parse(
                packageFrontLines + packageBackLines,
                effectiveKnownCompanies,
                knownProducts
            )
            packageBusy = false
            if (!packageForExistingBatch && packageResult?.name == null) {
                Toast.makeText(context, "No product name found. Tap a field and use the text chips below.", Toast.LENGTH_LONG).show()
            }
        }
    }

    suspend fun refreshPackageResult() {
        packageResult = withContext(Dispatchers.Default) {
            PackageLabelParser.parse(
                packageFrontLines + packageBackLines,
                effectiveKnownCompanies,
                knownProducts
            )
        }
    }

    fun handlePackageCapture(bitmap: android.graphics.Bitmap, glare: Boolean) {
        showPackageCamera = false
        packageGlareWarning = glare
        packageBusy = true
        scope.launch {
            val lines = PackageLabelParser.readLines(bitmap)
            if (packageSide == "FRONT") packageFrontLines = lines else packageBackLines = lines
            refreshPackageResult()
            packageBusy = false
            if (!packageForExistingBatch && packageResult?.name == null) {
                Toast.makeText(context, "No product name found. Tap a field and use the text chips below.", Toast.LENGTH_LONG).show()
            }
        }
    }

    fun updatePackageField(key: String, value: String) {
        val current = packageResult ?: return
        packageResult = when (key) {
            "name" -> current.copy(name = FieldSuggestion(value, FieldConfidence.HIGH))
            "company" -> current.copy(company = FieldSuggestion(value, FieldConfidence.HIGH))
            "generic" -> current.copy(generic = FieldSuggestion(value, FieldConfidence.HIGH))
            "batch" -> current.copy(batch = FieldSuggestion(value, FieldConfidence.HIGH))
            "expiry" -> current.copy(
                expiry = FieldSuggestion(ExpiryDate.displayOrDefault(value), FieldConfidence.HIGH)
            )
            "mrp" -> current.copy(mrp = FieldSuggestion(value, FieldConfidence.HIGH))
            "pack" -> current.copy(
                pack = PackageLabelParser.parsePack(value)
                    ?: PackSuggestion("Pack", 1, value, FieldConfidence.MEDIUM)
            )
            else -> current
        }
    }

    // Edit Batch Form state (declared before the package preview apply helper).
    var selectedBatchForEdit by remember { mutableStateOf<BatchEntity?>(null) }
    var editBatchNumber by remember { mutableStateOf("") }
    var editBatchExpiryDate by remember { mutableStateOf("") }
    var editPurchasePriceText by remember { mutableStateOf("") }
    var editMrpText by remember { mutableStateOf("") }
    var editBatchStockQtyText by remember { mutableStateOf("") }

    fun applyPackageResult(result: PackageScanResult) {
        if (packageForExistingBatch) {
            // Phase 1 never creates a medicine from a photo. Only the already
            // selected catalog batch's editable fields are pre-filled here.
            if (selectedBatchForEdit == null) {
                packageForExistingBatch = false
                return
            }
            result.batch?.value?.let { editBatchNumber = it.trim().uppercase() }
            result.expiry?.value?.let { editBatchExpiryDate = ExpiryDate.displayOrDefault(it) }
            result.mrp?.value?.let { editMrpText = it.trim() }
            packageResult = null
            packageActiveField = null
            packageForExistingBatch = false
            Toast.makeText(context, "Batch details copied. Review and save the batch edit.", Toast.LENGTH_LONG).show()
            return
        }
        result.name?.value?.let { medName = it }
        result.company?.value?.let { company ->
            medCompany = company
            scope.launch { CompanyCatalogManager.addLearnedCompany(context, company) }
        }
        result.generic?.value?.let { medGeneric = it }
        result.pack?.let { pack ->
            packUnit = pack.unit
            piecesInside = pack.piecesInside.toString()
            packFormatRawText = pack.raw
            if (pack.unit == "Strip") {
                isDivisible = true
                pillsPerStripText = pack.piecesInside.toString()
            } else {
                isDivisible = false
                pillsPerStripText = ""
            }
        }
        scannedBatchNumber = result.batch?.value.orEmpty()
        scannedExpiryDate = result.expiry?.value?.let { ExpiryDate.displayOrDefault(it) }.orEmpty()
        scannedMrp = result.mrp?.value.orEmpty()
        packageResult = null
        packageActiveField = null
        showAddMedicineDialog = true
        Toast.makeText(context, "Details copied to the form. Review, then Save & Add Stock.", Toast.LENGTH_LONG).show()
    }

    // Edit Medicine Form state
    var selectedMedicineForEdit by remember { mutableStateOf<MedicineWithBatches?>(null) }
    var editMedName by remember { mutableStateOf("") }
    var editMedGeneric by remember { mutableStateOf("") }
    var editMedCompany by remember { mutableStateOf("") }
    var editPackUnit by remember { mutableStateOf("Strip") }
    var editPiecesInside by remember { mutableStateOf("15") }
    var editMedBarcode by remember { mutableStateOf("") }
    var editMedMinStockText by remember { mutableStateOf("10") }
    var editIsRxRequired by remember { mutableStateOf(false) }
    var editScheduleType by remember { mutableStateOf("General") }
    var editIsDivisible by remember { mutableStateOf(false) }
    var editPillsPerStripText by remember { mutableStateOf("") }
    var editStripsPerBoxText by remember { mutableStateOf("") }
    var editPackFormatRawText by remember { mutableStateOf("") }

    // Add Batch Form state
    var batchNumber by remember { mutableStateOf("") }
    var mfgDate by remember { mutableStateOf("") }
    var expiryDate by remember { mutableStateOf(defaultExpiryMonth()) }
    var purchasePriceText by remember { mutableStateOf("") }
    var mrpText by remember { mutableStateOf("") }
    var stockQtyText by remember { mutableStateOf("") }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("BTM — Inventory & Stock", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    TextButton(onClick = onOpenBillImport) {
                        Text("Import Bills")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Search Bar + Camera Scanner Button
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    modifier = Modifier.weight(1f),
                    placeholder = { Text("Search medicine, company, barcode...") },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(Icons.Default.Close, contentDescription = "Clear")
                            }
                        }
                    },
                    singleLine = true
                )

                IconButton(
                    onClick = { showBarcodeScanner = true },
                    modifier = Modifier
                        .size(56.dp)
                        .background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(12.dp))
                ) {
                    Icon(
                        Icons.Default.QrCodeScanner,
                        contentDescription = "Scan Barcode",
                        tint = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }

            // 1-Tap Wholesale Supplier Order Generator
            OutlinedButton(
                onClick = {
                    val text = generateSupplierOrderText(allMedicines)
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    val clip = ClipData.newPlainText("Wholesale Order", text)
                    clipboard.setPrimaryClip(clip)

                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, text)
                    }
                    try {
                        context.startActivity(Intent.createChooser(intent, "Share Wholesale Supplier Order"))
                    } catch (_: Exception) {
                        Toast.makeText(context, "Copied Wholesale Order List to clipboard!", Toast.LENGTH_LONG).show()
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Copy Wholesale Supplier Order List")
            }

            // Sort Order
            OutlinedButton(
                onClick = { sortOrder = nextSortOrder(sortOrder) },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            ) {
                Icon(Icons.Default.Sort, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    text = when (sortOrder) {
                        "A_TO_Z" -> "Sort: A → Z"
                        "Z_TO_A" -> "Sort: Z → A"
                        else -> "Sort: Default"
                    }
                )
            }

            // Category Filter Tabs
            TabRow(selectedTabIndex = selectedTab) {
                Tab(selected = selectedTab == 0, onClick = { selectedTab = 0 }) {
                    Text("All", modifier = Modifier.padding(vertical = 10.dp), fontWeight = if (selectedTab == 0) FontWeight.Bold else FontWeight.Normal)
                }
                Tab(selected = selectedTab == 1, onClick = { selectedTab = 1 }) {
                    Text("Low Stock", modifier = Modifier.padding(vertical = 10.dp), fontWeight = if (selectedTab == 1) FontWeight.Bold else FontWeight.Normal)
                }
                Tab(selected = selectedTab == 2, onClick = { selectedTab = 2 }) {
                    Text("Expiring", modifier = Modifier.padding(vertical = 10.dp), fontWeight = if (selectedTab == 2) FontWeight.Bold else FontWeight.Normal)
                }
                Tab(selected = selectedTab == 3, onClick = { selectedTab = 3 }) {
                    Text("Expired", modifier = Modifier.padding(vertical = 10.dp), fontWeight = if (selectedTab == 3) FontWeight.Bold else FontWeight.Normal)
                }
            }

            if (filteredMedicines.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "No catalog medicines found. Load the starter catalog in Settings after your plan is unlocked.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(bottom = 88.dp)
                ) {
                    items(filteredMedicines) { medWithBatches ->
                        val totalStock = medWithBatches.batches.sumOf { it.stockQuantity }
                        val med = medWithBatches.medicine

                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
                        ) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(StockUtils.displayNameWithNameAndMl(med.name, med.unit), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                        if (med.genericName.isNotBlank()) {
                                            Text(med.genericName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        val companyText = if (med.company.isNotBlank()) "${med.company} • " else ""
                                        val codeText = if (med.barcode.isNotBlank()) " • Code: ${med.barcode}" else ""
                                        Text(
                                            "$companyText${stockDescription(med.unit)}$codeText",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                        val extraDetails = buildList {
                                            val stripBased = StockUtils.isStripBased(med.unit)
                                            if (stripBased && med.isDivisible) add("✂️ Divisible")
                                            if (stripBased && med.pillsPerStrip != null) add("${med.pillsPerStrip} pills/strip")
                                            if (med.stripsPerBox != null) {
                                                add("${med.stripsPerBox} ${if (stripBased) "strips" else "units"}/box")
                                            }
                                            if (med.packFormatRaw.isNotBlank()) add("Format: ${med.packFormatRaw}")
                                        }
                                        if (extraDetails.isNotEmpty()) {
                                            Spacer(Modifier.height(2.dp))
                                            Text(
                                                extraDetails.joinToString(" • "),
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.tertiary
                                            )
                                        }
                                        if (med.isPrescriptionRequired || ScheduleUtils.hasSchedule(med.scheduleType)) {
                                            Spacer(Modifier.height(2.dp))
                                            Surface(
                                                color = MaterialTheme.colorScheme.errorContainer,
                                                shape = RoundedCornerShape(4.dp)
                                            ) {
                                                Text(
                                                    "🔴 Rx Required (${ScheduleUtils.display(med.scheduleType)})",
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.Bold,
                                                    color = MaterialTheme.colorScheme.onErrorContainer
                                                )
                                            }
                                        }
                                    }
                                    Column(horizontalAlignment = Alignment.End) {
                                        val isTracked = StockSyncRules.hasTrackedStock(medWithBatches.batches)
                                        val isLowStock = StockUtils.isLowStock(med, medWithBatches.batches)
                                        Surface(
                                            color = when {
                                                isLowStock -> MaterialTheme.colorScheme.errorContainer
                                                !isTracked -> MaterialTheme.colorScheme.surfaceVariant
                                                else -> MaterialTheme.colorScheme.primaryContainer
                                            },
                                            shape = RoundedCornerShape(16.dp)
                                        ) {
                                            Text(
                                                text = if (!isTracked) {
                                                    "Not stocked"
                                                } else {
                                                    "Stock: ${basePillStockDisplay(totalStock, med)}"
                                                },
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                                fontWeight = FontWeight.Bold,
                                                style = MaterialTheme.typography.labelMedium,
                                                color = when {
                                                    isLowStock -> MaterialTheme.colorScheme.onErrorContainer
                                                    !isTracked -> MaterialTheme.colorScheme.onSurfaceVariant
                                                    else -> MaterialTheme.colorScheme.onPrimaryContainer
                                                }
                                            )
                                        }
                                    }
                                }

                                Spacer(Modifier.height(8.dp))
                                HorizontalDivider()
                                Spacer(Modifier.height(8.dp))

                                // Batch details and deliberate stock actions
                                Text("Batches:", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                                if (medWithBatches.batches.isEmpty()) {
                                    Text("No batches added yet.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                                } else {
                                    medWithBatches.batches.forEach { batch ->
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(vertical = 4.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    "Batch: ${batch.batchNumber} (Exp: ${formatExpiryDisplay(batch.expiryDate)})",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    fontWeight = FontWeight.Bold
                                                )
                                                val mrpStr = formatPriceDisplay(batch.mrp)
                                                val costStr = formatPriceDisplay(batch.purchasePrice)
                                                Text(
                                                    "Qty: ${basePillStockDisplay(batch.stockQuantity, med)} | MRP: ₹$mrpStr${if (batch.purchasePrice > 0) " | Cost: ₹$costStr" else ""}",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }

                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                IconButton(onClick = {
                                                    // Package photo edits only this existing catalog batch.
                                                    packageForExistingBatch = true
                                                    selectedBatchForEdit = batch
                                                    editBatchNumber = batch.batchNumber
                                                    editBatchExpiryDate = formatExpiryDisplay(batch.expiryDate)
                                                    editPurchasePriceText = if (batch.purchasePrice > 0) batch.purchasePrice.toString() else ""
                                                    editMrpText = if (batch.mrp > 0) batch.mrp.toString() else ""
                                                    editBatchStockQtyText = (batch.stockQuantity / pillsPerPackOf(med)).toString()
                                                    packageSide = "BACK"
                                                    packageFrontLines = emptyList()
                                                    packageBackLines = emptyList()
                                                    packageResult = null
                                                    packageActiveField = null
                                                    packageGlareWarning = false
                                                    showPackageCamera = true
                                                }) {
                                                    Icon(
                                                        Icons.Default.CameraAlt,
                                                        contentDescription = "Scan batch label",
                                                        tint = MaterialTheme.colorScheme.primary,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                }
                                                IconButton(onClick = {
                                                    selectedBatchForEdit = batch
                                                    editBatchNumber = batch.batchNumber
                                                    editBatchExpiryDate = formatExpiryDisplay(batch.expiryDate)
                                                    editPurchasePriceText = if (batch.purchasePrice > 0) batch.purchasePrice.toString() else ""
                                                    editMrpText = if (batch.mrp > 0) batch.mrp.toString() else ""
                                                    editBatchStockQtyText = (batch.stockQuantity / pillsPerPackOf(med)).toString()
                                                }) {
                                                    Icon(
                                                        Icons.Default.Edit,
                                                        contentDescription = "Edit Batch Details",
                                                        tint = MaterialTheme.colorScheme.primary,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                }

                                                TextButton(
                                                    onClick = {
                                                        adjustedStockText = (batch.stockQuantity / pillsPerPackOf(med)).toString()
                                                        batchToAdjustStock = batch
                                                    },
                                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                                                ) {
                                                    Text("Adjust", style = MaterialTheme.typography.labelMedium)
                                                }
                                                IconButton(onClick = { batchToDelete = batch }) {
                                                    Icon(
                                                        Icons.Default.Delete,
                                                        contentDescription = "Delete batch ${batch.batchNumber}",
                                                        tint = MaterialTheme.colorScheme.error
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }

                                Spacer(Modifier.height(8.dp))

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row {
                                        IconButton(onClick = {
                                            selectedMedicineForEdit = medWithBatches
                                            editMedName = med.name
                                            editMedGeneric = med.genericName
                                            editMedCompany = med.company
                                            editMedBarcode = med.barcode
                                            editMedMinStockText = med.minStockLevel.toString()
                                            editIsRxRequired = med.isPrescriptionRequired || ScheduleUtils.hasSchedule(med.scheduleType)
                                            editScheduleType = med.scheduleType
                                            editIsDivisible = med.isDivisible
                                            editStripsPerBoxText = med.stripsPerBox?.toString() ?: ""
                                            editPackFormatRawText = med.packFormatRaw
                                            val (parsedUnit, parsedPieces) = StockUtils.parsePackStructure(med.unit)
                                            editPackUnit = parsedUnit
                                            editPiecesInside = parsedPieces.toString()
                                            editPillsPerStripText = if (StockUtils.isStripBased(parsedUnit)) {
                                                med.pillsPerStrip?.toString()?.takeIf { it.isNotBlank() }
                                                    ?: parsedPieces.toString()
                                            } else ""
                                        }) {
                                            Icon(
                                                Icons.Default.Edit,
                                                contentDescription = "Edit Medicine",
                                                tint = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                        IconButton(onClick = { itemToDelete = med }) {
                                            Icon(
                                                Icons.Default.Delete,
                                                contentDescription = "Delete",
                                                tint = MaterialTheme.colorScheme.error
                                            )
                                        }
                                        IconButton(onClick = { selectedMedicineForLabel = medWithBatches }) {
                                            Icon(
                                                Icons.Default.QrCode,
                                                contentDescription = "Print Label Sticker",
                                                tint = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                    }

                                    OutlinedButton(
                                        onClick = {
                                            selectedMedicineForAddBatch = medWithBatches
                                            batchNumber = "BATCH-" + System.currentTimeMillis().toString().takeLast(6)
                                            expiryDate = defaultExpiryMonth()
                                            purchasePriceText = ""
                                            mrpText = ""
                                            stockQtyText = ""
                                        },
                                        shape = RoundedCornerShape(10.dp)
                                    ) {
                                        Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Add Batch / Stock", style = MaterialTheme.typography.labelMedium)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Label Sticker Dialog
    if (selectedMedicineForLabel != null) {
        LabelStickerDialog(
            medicineWithBatches = selectedMedicineForLabel!!,
            onDismiss = { selectedMedicineForLabel = null }
        )
    }

    // Confirmation Popup for Deleting Item
    if (itemToDelete != null) {
        AlertDialog(
            onDismissRequest = { itemToDelete = null },
            title = { Text("Delete Item?") },
            text = { Text("Are you sure you want to delete ${itemToDelete?.name}?") },
            confirmButton = {
                TextButton(
                    onClick = {
                        scope.launch {
                            itemToDelete?.let { repository.deleteMedicine(it.id) }
                            itemToDelete = null
                            Toast.makeText(context, "Item deleted", Toast.LENGTH_SHORT).show()
                        }
                    }
                ) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { itemToDelete = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    batchToAdjustStock?.let { batch ->
        val adjustMedicine = allMedicines.firstOrNull { it.medicine.id == batch.medicineId }?.medicine
        val ppsForAdjust = adjustMedicine?.let { pillsPerPackOf(it) } ?: 1
        val adjustUnitLabel = stockShortLabel(adjustMedicine?.unit ?: "Pack")
        AlertDialog(
            onDismissRequest = { batchToAdjustStock = null },
            title = { Text("Adjust Batch Stock") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (ppsForAdjust > 1) {
                            "Batch ${batch.batchNumber} currently has ${batch.stockQuantity / ppsForAdjust} Strips + ${batch.stockQuantity % ppsForAdjust} Pills."
                        } else {
                            "Batch ${batch.batchNumber} currently has ${batch.stockQuantity} pieces."
                        }
                    )
                    OutlinedTextField(
                        value = adjustedStockText,
                        onValueChange = { adjustedStockText = it.filter(Char::isDigit) },
                        label = {
                            Text(
                                if (ppsForAdjust > 1) {
                                    "Set quantity in Strips"
                                } else {
                                    "Set quantity in $adjustUnitLabel"
                                }
                            )
                        },
                        supportingText = { Text(if (ppsForAdjust > 1) "Each strip has $ppsForAdjust pill(s); saved as total pills." else "Saved as total pieces.") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    val quantity = adjustedStockText.toIntOrNull()
                    if (quantity == null) {
                        Toast.makeText(context, "Enter a valid quantity", Toast.LENGTH_SHORT).show()
                    } else {
                        scope.launch {
                            repository.updateBatchStock(batch.id, quantity.coerceAtLeast(0) * ppsForAdjust)
                            batchToAdjustStock = null
                            Toast.makeText(context, "Batch stock updated", Toast.LENGTH_SHORT).show()
                        }
                    }
                }) { Text("Save Quantity") }
            },
            dismissButton = { TextButton(onClick = { batchToAdjustStock = null }) { Text("Cancel") } }
        )
    }

    batchToDelete?.let { batch ->
        AlertDialog(
            onDismissRequest = { batchToDelete = null },
            title = { Text("Delete Batch?") },
            text = {
                val batchMed = allMedicines.firstOrNull { it.medicine.id == batch.medicineId }?.medicine
                Text("Delete batch ${batch.batchNumber} with ${batchMed?.let { basePillStockDisplay(batch.stockQuantity, it) } ?: "${batch.stockQuantity} pieces"}? This removes its remaining stock and cannot be undone.")
            },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        repository.deleteBatch(batch)
                        batchToDelete = null
                        Toast.makeText(context, "Batch deleted", Toast.LENGTH_SHORT).show()
                    }
                }) { Text("Delete Batch", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { batchToDelete = null }) { Text("Cancel") } }
        )
    }

    // Barcode Scanner Modal
    if (showBarcodeScanner) {
        BarcodeScannerModal(
            onDismiss = {
                showBarcodeScanner = false
                isScanningBarcodeForNewMedicine = false
            },
            onBarcodeScanned = { scannedCode ->
                scope.launch {
                    val existing = repository.getByBarcode(scannedCode)
                    val scannedFromNewMedicineForm = isScanningBarcodeForNewMedicine
                    isScanningBarcodeForNewMedicine = false
                    if (existing != null) {
                        if (scannedFromNewMedicineForm) {
                            Toast.makeText(
                                context,
                                "This barcode already belongs to ${existing.medicine.name}. Your form was kept unchanged.",
                                Toast.LENGTH_LONG
                            ).show()
                        } else {
                            selectedMedicineForAddBatch = existing
                            batchNumber = "BATCH-" + System.currentTimeMillis().toString().takeLast(6)
                            expiryDate = defaultExpiryMonth()
                            purchasePriceText = ""
                            mrpText = ""
                            stockQtyText = ""
                            Toast.makeText(context, "Matched Item: ${existing.medicine.name}", Toast.LENGTH_SHORT).show()
                        }
                    } else if (scannedFromNewMedicineForm) {
                        medBarcode = scannedCode
                        Toast.makeText(context, "Barcode captured. Enter the medicine details.", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(
                            context,
                            "$scannedCode is not in the unlocked catalog. Custom medicines are disabled in phase 1.",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }
        )
    }

    if (showPackageCamera) {
        PackageCameraModal(
            title = if (packageSide == "FRONT") "Front label — name & company" else "Back label — batch, expiry, MRP",
            onDismiss = { showPackageCamera = false },
            onCaptured = { bitmap, glare -> handlePackageCapture(bitmap, glare) }
        )
    }

    if (packageBusy) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Reading label") },
            text = {
                Column {
                    Text("Trying 4 rotations and matching label words on this phone…")
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            },
            confirmButton = {}
        )
    }

    packageResult?.let { result ->
        PackagePreviewModal(
            result = result,
            editOnly = packageForExistingBatch,
            glareWarning = packageGlareWarning,
            activeField = packageActiveField,
            onActiveField = { packageActiveField = it },
            onFieldChanged = { key, value -> updatePackageField(key, value) },
            onApply = { applyPackageResult(result) },
            onScanBack = {
                packageSide = "BACK"
                packageGlareWarning = false
                showPackageCamera = true
            },
            onRetake = {
                packageGlareWarning = false
                showPackageCamera = true
            },
            onGallery = {
                packageGalleryPicker.launch("image/*")
            },
            onDismiss = {
                packageResult = null
                packageForExistingBatch = false
            }
        )
    }

    // Manual add creates a per-store custom catalog item; bundled rows stay read-only.
    if (selectedMedicineForEdit != null) {
        val isEditing = true

        fun selectPackUnit(unitOption: String) {
            if (unitOption == "Strip") {
                if (isEditing) {
                    if (editPillsPerStripText.isBlank() || editPillsPerStripText == "1") editPillsPerStripText = "15"
                    editPiecesInside = editPillsPerStripText
                    editIsDivisible = true
                } else {
                    if (pillsPerStripText.isBlank() || pillsPerStripText == "1") pillsPerStripText = "15"
                    piecesInside = pillsPerStripText
                    isDivisible = true
                }
            } else {
                if (isEditing) {
                    editPillsPerStripText = ""
                    editIsDivisible = false
                    if (editPiecesInside == "15") editPiecesInside = "1"
                } else {
                    pillsPerStripText = ""
                    isDivisible = false
                    if (piecesInside == "15") piecesInside = "1"
                }
            }
            if (isEditing) editPackUnit = unitOption else packUnit = unitOption
        }

        AlertDialog(
            onDismissRequest = {
                showAddMedicineDialog = false
                selectedMedicineForEdit = null
            },
            title = { Text(if (isEditing) "Edit Item Details" else "Add New Medicine / Item") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (!isEditing && medBarcode.isBlank()) {
                        Text(
                            "Add details from a package photo, scan a code, or enter everything manually. No barcode is required.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    OutlinedTextField(
                        value = if (isEditing) editMedBarcode else medBarcode,
                        onValueChange = { if (isEditing) editMedBarcode = it else medBarcode = it },
                        label = { Text("Barcode / QR Code String") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        supportingText = {
                            if (!isEditing && medBarcode.isBlank()) {
                                Text("Scan the package, type its code, or tap Auto Generate to continue.")
                            }
                        },
                        trailingIcon = {
                            Row {
                                IconButton(onClick = {
                                    val generated = "BTM-MED-" + (100000..999999).random()
                                    if (isEditing) editMedBarcode = generated else medBarcode = generated
                                }) {
                                    Icon(Icons.Default.AutoAwesome, contentDescription = "Auto Generate")
                                }
                                IconButton(onClick = {
                                    isScanningBarcodeForNewMedicine = !isEditing
                                    showBarcodeScanner = true
                                }) {
                                    Icon(Icons.Default.QrCodeScanner, contentDescription = "Scan")
                                }
                            }
                        }
                    )

                    run {
                        Text(
                            if (isEditing) "Item details" else "Step 2: Enter medicine details",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold
                        )

                        OutlinedTextField(
                            value = if (isEditing) editMedName else medName,
                            onValueChange = { if (isEditing) editMedName = it else medName = it },
                            label = { Text("Medicine / Product Name *") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )

                    OutlinedTextField(
                        value = if (isEditing) editMedGeneric else medGeneric,
                        onValueChange = { if (isEditing) editMedGeneric = it else medGeneric = it },
                        label = { Text("Generic Composition") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )

                    OutlinedTextField(
                        value = if (isEditing) editMedCompany else medCompany,
                        onValueChange = { if (isEditing) editMedCompany = it else medCompany = it },
                        label = { Text("Company / Manufacturer") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )

                    if (!isEditing) {
                        Text(
                            "Optional batch details (saved unstocked)",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold
                        )
                        OutlinedTextField(
                            value = scannedBatchNumber,
                            onValueChange = { scannedBatchNumber = it },
                            label = { Text("Batch Number") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )
                        OutlinedTextField(
                            value = scannedExpiryDate,
                            onValueChange = { scannedExpiryDate = it },
                            label = { Text("Expiry (MM/YYYY)") },
                            placeholder = { Text("e.g. 05/2028") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = scannedCost,
                                onValueChange = { scannedCost = it },
                                label = { Text("Cost") },
                                modifier = Modifier.weight(1f),
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                            )
                            OutlinedTextField(
                                value = scannedMrp,
                                onValueChange = { scannedMrp = it },
                                label = { Text("MRP") },
                                modifier = Modifier.weight(1f),
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                            )
                        }
                        Text(
                            "Leave batch blank to save only the item. Quantity is never set here.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Text("Pack Unit & Structure:", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)

                    val currentPackUnit = if (isEditing) editPackUnit else packUnit
                    val currentPiecesInside = if (isEditing) editPiecesInside else piecesInside
                    val divisibleAllowed = StockUtils.isStripBased(currentPackUnit)

                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        listOf("Strip", "Bottle", "Tube", "Sachet", "Pack").forEach { unitOption ->
                            FilterChip(
                                selected = currentPackUnit == unitOption,
                                onClick = { selectPackUnit(unitOption) },
                                label = {
                                    Text(
                                        unitOption,
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                },
                                modifier = Modifier.wrapContentWidth()
                            )
                        }
                    }

                    if (divisibleAllowed) {
                        OutlinedTextField(
                            value = if (isEditing) editPillsPerStripText else pillsPerStripText,
                            onValueChange = { input ->
                                val clean = input.filter(Char::isDigit)
                                if (isEditing) {
                                    editPillsPerStripText = clean
                                    editPiecesInside = clean
                                } else {
                                    pillsPerStripText = clean
                                    piecesInside = clean
                                }
                            },
                            label = { Text("Pills per Strip *") },
                            supportingText = { Text("One source for stock conversion and the strip size shown in inventory.") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                        )
                    } else {
                        OutlinedTextField(
                            value = currentPiecesInside,
                            onValueChange = { input ->
                                val clean = input.filter(Char::isDigit)
                                if (isEditing) editPiecesInside = clean else piecesInside = clean
                            },
                            label = {
                                Text(
                                    when (currentPackUnit) {
                                        "Bottle" -> "Bottle Size (ml)"
                                        "Tube" -> "Tube Size (g)"
                                        "Sachet" -> "Contents per Sachet"
                                        "Pack" -> "Pieces per Pack"
                                        else -> "Pieces Inside 1 Unit"
                                    }
                                )
                            },
                            supportingText = { Text("Enter 1 if this item is sold only as one whole unit.") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                        )
                    }

                    OutlinedTextField(
                        value = if (isEditing) editMedMinStockText else medMinStockText,
                        onValueChange = { if (isEditing) editMedMinStockText = it else medMinStockText = it },
                        label = {
                            Text(
                                "Low Stock Alert (${
                                    StockUtils.saleUnitLabel(currentPackUnit, 2, false)
                                        .replaceFirstChar { it.uppercase() }
                                })"
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )

                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

                    Text(
                        if (divisibleAllowed) "Divisible & Packaging Details:" else "Packaging Details:",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold
                    )

                    if (divisibleAllowed) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Divisible? (Loose pill sale allowed)", style = MaterialTheme.typography.bodyMedium)
                            Switch(
                                checked = if (isEditing) editIsDivisible else isDivisible,
                                onCheckedChange = {
                                    if (isEditing) editIsDivisible = it else isDivisible = it
                                }
                            )
                        }
                    }

                    OutlinedTextField(
                        value = if (isEditing) editStripsPerBoxText else stripsPerBoxText,
                        onValueChange = { input ->
                            val clean = input.filter(Char::isDigit)
                            if (isEditing) editStripsPerBoxText = clean else stripsPerBoxText = clean
                        },
                        label = { Text(if (divisibleAllowed) "Strips per Box" else "Units per Box") },
                        placeholder = { Text("e.g. 10") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                    )

                    if (divisibleAllowed) {
                        OutlinedTextField(
                            value = if (isEditing) editPackFormatRawText else packFormatRawText,
                            onValueChange = { if (isEditing) editPackFormatRawText = it else packFormatRawText = it },
                            label = { Text("Pack Format (Optional)") },
                            placeholder = { Text("e.g. 10x10, 1x15") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )
                    }

                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

                    Text("Prescription & Schedule Compliance:", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Requires Doctor Prescription (Rx)?", style = MaterialTheme.typography.bodyMedium)
                        Switch(
                            checked = if (isEditing) editIsRxRequired else isRxRequired,
                            onCheckedChange = { enabled ->
                                if (isEditing) editIsRxRequired = enabled else isRxRequired = enabled
                                if (!enabled) {
                                    if (isEditing) editScheduleType = "General" else scheduleType = "General"
                                }
                            }
                        )
                    }

                    if (if (isEditing) editIsRxRequired else isRxRequired) {
                        val currentSchedule = if (isEditing) editScheduleType else scheduleType
                        val setSchedule: (String) -> Unit = { tag ->
                            val updated = ScheduleUtils.toggle(currentSchedule, tag)
                            if (isEditing) editScheduleType = updated else scheduleType = updated
                        }
                        Text(
                            "Schedule tags (multiple allowed; tap again to remove):",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            FilterChip(
                                selected = currentSchedule.equals("General", ignoreCase = true),
                                onClick = { setSchedule("General") },
                                label = {
                                    Text(
                                        "General",
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                },
                                modifier = Modifier.wrapContentWidth()
                            )
                            ScheduleUtils.TAGS.forEach { tag ->
                                FilterChip(
                                    selected = ScheduleUtils.contains(currentSchedule, tag),
                                    onClick = { setSchedule(tag) },
                                    label = {
                                        Text(
                                            tag,
                                            style = MaterialTheme.typography.labelSmall,
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    },
                                    modifier = Modifier.wrapContentWidth()
                                )
                            }
                        }
                    }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val name = if (isEditing) editMedName else medName
                        if (name.isBlank()) {
                            Toast.makeText(context, "Medicine name is required", Toast.LENGTH_SHORT).show()
                            return@Button
                        }
                        val rawBarcode = if (isEditing) editMedBarcode else medBarcode
                        val finalBarcode = if (rawBarcode.isNotBlank()) rawBarcode else "BTM-MED-" + (100000..999999).random()

                        val selectedUnit = if (isEditing) editPackUnit else packUnit
                        val stripSelected = StockUtils.isStripBased(selectedUnit)
                        val sizeText = if (stripSelected) {
                            if (isEditing) editPillsPerStripText else pillsPerStripText
                        } else {
                            if (isEditing) editPiecesInside else piecesInside
                        }
                        val finalSize = sizeText.toIntOrNull()?.coerceAtLeast(1)
                            ?: if (stripSelected) 15 else 1
                        val finalUnitString = StockUtils.formatPackUnit(selectedUnit, finalSize)
                        val finalDivisibleAllowed = StockUtils.isStripBased(finalUnitString)
                        val finalDivisible = finalDivisibleAllowed &&
                            (if (isEditing) editIsDivisible else isDivisible)
                        val finalPillsPerStrip = if (finalDivisibleAllowed) finalSize else null
                        val rawSchedule = if (isEditing) editScheduleType else scheduleType
                        val finalScheduleType = ScheduleUtils.serialize(ScheduleUtils.parse(rawSchedule))

                        scope.launch {
                            if (isEditing) {
                                val med = selectedMedicineForEdit!!.medicine
                                repository.updateMedicine(
                                    med.copy(
                                        name = editMedName,
                                        genericName = editMedGeneric,
                                        company = editMedCompany,
                                        unit = finalUnitString,
                                        barcode = finalBarcode,
                                        minStockLevel = editMedMinStockText.toIntOrNull() ?: 10,
                                        isPrescriptionRequired = editIsRxRequired,
                                        scheduleType = finalScheduleType,
                                        isDivisible = finalDivisible,
                                        pillsPerStrip = finalPillsPerStrip,
                                        stripsPerBox = editStripsPerBoxText.toIntOrNull(),
                                        packFormatRaw = editPackFormatRawText
                                    )
                                )
                                selectedMedicineForEdit = null
                                Toast.makeText(context, "Item updated!", Toast.LENGTH_SHORT).show()
                            } else {
                                val trialAllowance = SupabaseManager.consumeTrialInventoryItem(context)
                                if (!trialAllowance.first) {
                                    Toast.makeText(context, trialAllowance.second, Toast.LENGTH_LONG).show()
                                    return@launch
                                }
                                val catalogId = repository.addCustomMedicine(
                                    name = medName,
                                    company = medCompany,
                                    unit = finalUnitString
                                )
                                val medicineId = repository.getByCatalogId(catalogId)?.medicine?.id
                                    ?: repository.addMedicine(
                                        name = medName,
                                        genericName = medGeneric,
                                        company = medCompany,
                                        category = "Medicine",
                                        unit = finalUnitString,
                                        barcode = finalBarcode,
                                        minStockLevel = medMinStockText.toIntOrNull() ?: 10,
                                        isPrescriptionRequired = isRxRequired,
                                        scheduleType = finalScheduleType,
                                        isDivisible = finalDivisible,
                                        pillsPerStrip = finalPillsPerStrip,
                                        stripsPerBox = stripsPerBoxText.toIntOrNull(),
                                        packFormatRaw = packFormatRawText,
                                        catalogId = catalogId
                                    )

                                val cleanBatch = scannedBatchNumber.trim().uppercase()
                                val cleanExpiry = ExpiryDate.canonical(scannedExpiryDate)
                                val batchAdded = cleanBatch.isNotBlank() && cleanExpiry != null
                                if (batchAdded) {
                                    repository.addBatch(
                                        medicineId = medicineId,
                                        catalogId = catalogId,
                                        batchNumber = cleanBatch,
                                        expiryDate = cleanExpiry!!,
                                        purchasePrice = scannedCost.toDoubleOrNull()?.coerceAtLeast(0.0) ?: 0.0,
                                        mrp = scannedMrp.toDoubleOrNull()?.coerceAtLeast(0.0) ?: 0.0,
                                        stockQuantity = 0,
                                        stocked = false
                                    )
                                }

                                showAddMedicineDialog = false
                                medName = ""
                                medGeneric = ""
                                medCompany = ""
                                medBarcode = ""
                                packUnit = "Strip"
                                piecesInside = "15"
                                pillsPerStripText = "15"
                                isDivisible = true
                                stripsPerBoxText = ""
                                packFormatRawText = ""
                                scannedBatchNumber = ""
                                scannedExpiryDate = ""
                                scannedCost = ""
                                scannedMrp = ""
                                Toast.makeText(
                                    context,
                                    if (batchAdded) "Item saved with unstocked batch." else "Item saved. Add batch details when needed.",
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        }
                    },
                    enabled = isEditing || medName.isNotBlank(),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text(if (isEditing) "Save Changes" else "Save Item")
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    showAddMedicineDialog = false
                    selectedMedicineForEdit = null
                }) {
                    Text("Cancel")
                }
            }
        )
    }

    // Add Batch Dialog (Scrollable & clean single-line 2x2 grid labels)
    if (selectedMedicineForAddBatch != null) {
        val med = selectedMedicineForAddBatch!!.medicine
        val ppsForAddBatch = pillsPerPackOf(med)
        AlertDialog(
            onDismissRequest = { selectedMedicineForAddBatch = null },
            title = { Text("Add Stock / Batch for ${med.name}") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedTextField(
                        value = batchNumber,
                        onValueChange = { batchNumber = it },
                        label = { Text("Batch Number *") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = expiryDate,
                        onValueChange = { expiryDate = it },
                        label = { Text("Expiry Date (MM/YYYY) *") },
                        placeholder = { Text("MM/YYYY, e.g. 11/2027") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = purchasePriceText,
                            onValueChange = { purchasePriceText = it },
                            label = { Text("Cost (₹) *") },
                            modifier = Modifier.weight(1f),
                            singleLine = true
                        )
                        OutlinedTextField(
                            value = mrpText,
                            onValueChange = { mrpText = it },
                            label = { Text("MRP (₹) *") },
                            modifier = Modifier.weight(1f),
                            singleLine = true
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = stockQtyText,
                            onValueChange = { stockQtyText = it },
                            label = { Text(if (ppsForAddBatch > 1) "Qty in Strips" else "Qty in ${stockShortLabel(med.unit)}") },
                            supportingText = { Text(if (ppsForAddBatch > 1) "$ppsForAddBatch pill(s) per strip; saved as total pills." else "Saved as total pieces.") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (batchNumber.isBlank() || expiryDate.isBlank()) {
                            Toast.makeText(context, "Batch number and expiry date required", Toast.LENGTH_SHORT).show()
                            return@Button
                        }

                        val cost = purchasePriceText.toDoubleOrNull() ?: 0.0
                        val mrp = mrpText.toDoubleOrNull() ?: 0.0
                        if (cost <= 0.0 || mrp <= 0.0) {
                            Toast.makeText(context, "Enter a valid cost and MRP", Toast.LENGTH_SHORT).show()
                            return@Button
                        }

                        if (mrp < cost) {
                            Toast.makeText(context, "Warning: MRP (₹$mrp) is less than cost (₹$cost). You may incur a loss.", Toast.LENGTH_LONG).show()
                        }

                        val formattedExp = formatExpiryDateInput(expiryDate)
                        if (formattedExp == null) {
                            Toast.makeText(context, "Enter expiry as MM/YYYY, for example 11/2027", Toast.LENGTH_LONG).show()
                            return@Button
                        }
                        scope.launch {
                            repository.addBatch(
                                medicineId = med.id,
                                batchNumber = batchNumber,
                                expiryDate = formattedExp,
                                purchasePrice = cost,
                                mrp = mrp,
                                stockQuantity = (stockQtyText.toIntOrNull() ?: 0).coerceAtLeast(0) * ppsForAddBatch
                            )
                            selectedMedicineForAddBatch = null
                            Toast.makeText(context, "Batch stock added!", Toast.LENGTH_SHORT).show()
                        }
                    },
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text("Save Batch")
                }
            },
            dismissButton = {
                TextButton(onClick = { selectedMedicineForAddBatch = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    // Edit Batch Dialog
    if (selectedBatchForEdit != null) {
        val batch = selectedBatchForEdit!!
        val ppsForEdit = allMedicines.firstOrNull { it.medicine.id == batch.medicineId }
            ?.let { pillsPerPackOf(it.medicine) } ?: 1
        AlertDialog(
            onDismissRequest = { selectedBatchForEdit = null },
            title = { Text("Edit Batch Details") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedTextField(
                        value = editBatchNumber,
                        onValueChange = { editBatchNumber = it },
                        label = { Text("Batch Number *") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = editBatchExpiryDate,
                        onValueChange = { editBatchExpiryDate = it },
                        label = { Text("Expiry Date (MM/YYYY) *") },
                        placeholder = { Text("MM/YYYY") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = editPurchasePriceText,
                            onValueChange = { editPurchasePriceText = it },
                            label = { Text("Cost (₹) *") },
                            modifier = Modifier.weight(1f),
                            singleLine = true
                        )
                        OutlinedTextField(
                            value = editMrpText,
                            onValueChange = { editMrpText = it },
                            label = { Text("MRP (₹) *") },
                            modifier = Modifier.weight(1f),
                            singleLine = true
                        )
                    }
                    OutlinedTextField(
                        value = editBatchStockQtyText,
                        onValueChange = { editBatchStockQtyText = it.filter(Char::isDigit) },
                        label = { Text(if (ppsForEdit > 1) "Stock Quantity in Strips" else "Stock Quantity in Pieces") },
                        supportingText = { Text(if (ppsForEdit > 1) "$ppsForEdit pill(s) per strip; saved as total pills." else "Saved as total pieces.") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val formattedExp = formatExpiryDateInput(editBatchExpiryDate)
                        val cost = editPurchasePriceText.toDoubleOrNull()
                        val mrp = editMrpText.toDoubleOrNull()
                        val qty = editBatchStockQtyText.toIntOrNull()
                        if (formattedExp == null || cost == null || cost < 0.0 || mrp == null || mrp <= 0.0 || qty == null || qty < 0) {
                            Toast.makeText(context, "Enter valid expiry, cost, MRP and quantity", Toast.LENGTH_LONG).show()
                            return@Button
                        }
                        scope.launch {
                            repository.updateBatch(
                                batch.copy(
                                    batchNumber = editBatchNumber.ifBlank { batch.batchNumber },
                                    expiryDate = formattedExp,
                                    purchasePrice = cost,
                                    mrp = mrp,
                                    stockQuantity = qty.coerceAtLeast(0) * ppsForEdit,
                                    updatedAt = System.currentTimeMillis()
                                )
                            )
                            selectedBatchForEdit = null
                            Toast.makeText(context, "Batch details updated", Toast.LENGTH_SHORT).show()
                        }
                    },
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Text("Save Changes")
                }
            },
            dismissButton = {
                TextButton(onClick = { selectedBatchForEdit = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}

private fun formatExpiryDisplay(expiryStr: String): String =
    ExpiryDate.display(expiryStr) ?: expiryStr.trim()

private fun formatPriceDisplay(price: Double): String {
    return if (price % 1.0 == 0.0) {
        "%.0f".format(price)
    } else {
        "%.2f".format(price)
    }
}

private fun defaultExpiryMonth(): String = ExpiryDate.defaultDisplay()

private fun formatExpiryDateInput(input: String): String? = ExpiryDate.canonical(input)

private fun stockUnitFor(stockType: String, sizeVal: String, containerType: String, customUnit: String): String =
    StockUtils.stockUnitFor(stockType, sizeVal, containerType, customUnit)

private fun parseStockType(unit: String) =
    StockUtils.parseStockType(unit)

private fun stockShortLabel(unit: String): String =
    StockUtils.stockShortLabel(unit)

private fun stockDescription(unit: String): String =
    StockUtils.stockDescription(unit)

private fun nextSortOrder(current: String): String = when (current) {
    "A_TO_Z" -> "Z_TO_A"
    "Z_TO_A" -> "DEFAULT"
    else -> "A_TO_Z"
}

private fun pillsPerPackOf(medicine: MedicineEntity): Int =
    if (StockUtils.isStripBased(medicine.unit)) {
        (medicine.pillsPerStrip ?: StockUtils.parsePiecesPerPack(medicine.unit)).coerceAtLeast(1)
    } else 1

private fun basePillStockDisplay(stockInPills: Int, medicine: MedicineEntity): String {
    val pps = pillsPerPackOf(medicine)
    return if (pps > 1) {
        "${stockInPills / pps} Strips + ${stockInPills % pps} Pills"
    } else {
        "$stockInPills ${stockShortLabel(medicine.unit)}"
    }
}

private fun generateSupplierOrderText(items: List<MedicineWithBatches>): String {
    val lowStockItems = items.filter { item ->
        StockUtils.isLowStock(item.medicine, item.batches)
    }

    return buildString {
        append("📦 *WHOLESALE REORDER LIST - BTM*\n")
        append("Date: ${LocalDate.now()}\n")
        append("----------------------------------\n")
        if (lowStockItems.isEmpty()) {
            append("All stock levels are sufficient.\n")
        } else {
            append("Items Needing Urgent Reorder:\n")
            lowStockItems.forEachIndexed { idx, item ->
                val currentStock = item.batches.sumOf { it.stockQuantity }
                append("${idx + 1}. *${item.medicine.name}*")
                if (item.medicine.company.isNotBlank()) append(" (${item.medicine.company})")
                append("\n   Current Stock: ${basePillStockDisplay(currentStock, item.medicine)} | Min Level: ${item.medicine.minStockLevel}\n")
            }
        }
        append("----------------------------------\n")
        append("Kindly process and dispatch at earliest.")
    }
}
