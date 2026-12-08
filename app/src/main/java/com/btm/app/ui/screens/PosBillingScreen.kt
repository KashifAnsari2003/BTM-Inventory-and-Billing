package com.btm.app.ui.screens

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.btm.app.BtmApp
import com.btm.app.data.BatchEntity
import com.btm.app.data.CartItem
import com.btm.app.data.MedicalRepository
import com.btm.app.data.MedicineEntity
import com.btm.app.data.MedicineWithBatches
import com.btm.app.data.SupabaseManager
import com.btm.app.ui.components.BarcodeScannerModal
import com.btm.app.util.BillingMath
import com.btm.app.util.ExpiryDate
import com.btm.app.util.ReceiptExporter
import com.btm.app.util.ScheduleUtils
import com.btm.app.util.StockUtils
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PosBillingScreen(
    repository: MedicalRepository,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val app = context.applicationContext as BtmApp
    val settings = app.settings
    val dlNumbers by settings.dlNumbers.collectAsState(initial = "20-636077, 21-636078")
    val storeAddress by settings.storeAddress.collectAsState(initial = "Kadrabad Plot, Near Mushtaq Manzil, Parbhani - 431 401")
    val storePhone by settings.storePhone.collectAsState(initial = "8080300941")

    val storeName = remember {
        SupabaseManager.getStoreName(context)?.takeIf { it.isNotBlank() } ?: "SYED MEDICAL & GENERAL STORES"
    }

    var searchQuery by remember { mutableStateOf("") }
    var showBarcodeScanner by remember { mutableStateOf(false) }
    val searchResults by repository.searchMedicinesFlow(searchQuery).collectAsState(initial = emptyList())

    val cartItems = remember { mutableStateListOf<CartItem>() }

    var selectedMedicineForAdd by remember { mutableStateOf<MedicineWithBatches?>(null) }
    var selectedBatchForAdd by remember { mutableStateOf<BatchEntity?>(null) }
    var addQuantityText by remember { mutableStateOf("1") }
    var addIsLoose by remember { mutableStateOf(false) }

    // First-sale shelf setup for imported batches (zero stock / missing MRP).
    var shelfPromptItem by remember { mutableStateOf<CartItem?>(null) }
    var shelfStripsText by remember { mutableStateOf("") }
    var shelfMrpText by remember { mutableStateOf("") }
    var shelfExpiryText by remember { mutableStateOf("") }

    fun openShelfPrompt(item: CartItem) {
        shelfPromptItem = item
        shelfStripsText = ""
        shelfMrpText = ""
        shelfExpiryText = ExpiryDate.displayOrDefault(item.batch.expiryDate)
    }

    var customerName by remember { mutableStateOf("") }
    var customerPhone by remember { mutableStateOf("") }
    var doctorName by remember { mutableStateOf("") }
    var doctorRegNo by remember { mutableStateOf("") }
    var rxNumber by remember { mutableStateOf("") }
    var discountPercentText by remember { mutableStateOf("0") }
    var paymentMode by remember { mutableStateOf("Cash") }
    var isPendingPayment by remember { mutableStateOf(false) }
    var isGstEnabled by remember { mutableStateOf(false) }

    var showReceiptDialog by remember { mutableStateOf(false) }
    var completedInvoiceNumber by remember { mutableStateOf("") }
    var completedPdfFile by remember { mutableStateOf<File?>(null) }
    var completedMdFile by remember { mutableStateOf<File?>(null) }

    val subTotal = cartItems.sumOf { it.totalPrice }
    val totals = BillingMath.calculate(
        subTotal = subTotal,
        discountPercent = discountPercentText.toDoubleOrNull() ?: 0.0,
        gstEnabled = isGstEnabled
    )
    val discountAmount = totals.discountAmount
    val taxAmount = totals.taxAmount
    val grandTotal = totals.grandTotal

    val hasRxItem = cartItems.any { item ->
        item.medicine.isPrescriptionRequired || ScheduleUtils.hasSchedule(item.medicine.scheduleType)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("New POS Bill", fontWeight = FontWeight.Bold)
                        Text("Search or scan medicines", style = MaterialTheme.typography.labelMedium)
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(end = 12.dp)
                    ) {
                        Text("GST (5% extra)", style = MaterialTheme.typography.labelMedium)
                        Spacer(Modifier.width(4.dp))
                        Switch(
                            checked = isGstEnabled,
                            onCheckedChange = { isGstEnabled = it }
                        )
                    }
                }
            )
        },
        bottomBar = {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .imePadding(),
                tonalElevation = 8.dp,
                shadowElevation = 8.dp,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    // Auto-Expanding Doctor Prescription (Rx / Schedule Tags) Banner
                    if (hasRxItem) {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.25f)),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Column(
                                modifier = Modifier.padding(8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Default.MedicalServices, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        "Rx / Schedule Details (Required for prescription items)",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.error
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    OutlinedTextField(
                                        value = customerName,
                                        onValueChange = { customerName = it },
                                        label = { Text("Patient Name *", style = MaterialTheme.typography.labelSmall) },
                                        modifier = Modifier.weight(1f),
                                        singleLine = true,
                                        textStyle = MaterialTheme.typography.bodyMedium
                                    )
                                    OutlinedTextField(
                                        value = customerPhone,
                                        onValueChange = { customerPhone = it },
                                        label = { Text("Patient Phone", style = MaterialTheme.typography.labelSmall) },
                                        modifier = Modifier.weight(1f),
                                        singleLine = true,
                                        textStyle = MaterialTheme.typography.bodyMedium
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    OutlinedTextField(
                                        value = doctorName,
                                        onValueChange = { doctorName = it },
                                        label = { Text("Doctor Name *", style = MaterialTheme.typography.labelSmall) },
                                        modifier = Modifier.weight(1f),
                                        singleLine = true,
                                        textStyle = MaterialTheme.typography.bodyMedium
                                    )
                                    OutlinedTextField(
                                        value = doctorRegNo,
                                        onValueChange = { doctorRegNo = it },
                                        label = { Text("Doctor Reg No. *", style = MaterialTheme.typography.labelSmall) },
                                        modifier = Modifier.weight(1f),
                                        singleLine = true,
                                        textStyle = MaterialTheme.typography.bodyMedium
                                    )
                                }
                                OutlinedTextField(
                                    value = rxNumber,
                                    onValueChange = { rxNumber = it },
                                    label = { Text("Rx No.", style = MaterialTheme.typography.labelSmall) },
                                    modifier = Modifier.fillMaxWidth(),
                                    singleLine = true,
                                    textStyle = MaterialTheme.typography.bodyMedium
                                )
                            }
                        }
                    }

                    // Payment Status Compact Filter Chips
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Status", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        FilterChip(
                            selected = !isPendingPayment,
                            onClick = { isPendingPayment = false },
                            label = { Text("🟢 Paid", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold) },
                            modifier = Modifier.weight(1f)
                        )
                        FilterChip(
                            selected = isPendingPayment,
                            onClick = { isPendingPayment = true },
                            label = { Text("🔴 Udhar", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold) },
                            modifier = Modifier.weight(1f)
                        )
                    }

                    if (!isPendingPayment) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Pay Mode", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                            listOf("Cash", "UPI", "Card").forEach { mode ->
                                FilterChip(
                                    selected = paymentMode == mode,
                                    onClick = { paymentMode = mode },
                                    label = { Text(mode, style = MaterialTheme.typography.labelSmall) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }

                    // Subtotal and discount share one compact line.
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "Subtotal ₹${"%.2f".format(subTotal)}",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium
                        )
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text("Discount", style = MaterialTheme.typography.labelSmall)
                            Box(
                                modifier = Modifier
                                    .width(42.dp)
                                    .height(30.dp)
                                    .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(6.dp))
                                    .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(6.dp))
                                    .padding(horizontal = 5.dp, vertical = 4.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                BasicTextField(
                                    value = discountPercentText,
                                    onValueChange = { discountPercentText = it.filter { char -> char.isDigit() || char == '.' } },
                                    singleLine = true,
                                    textStyle = MaterialTheme.typography.labelMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                                )
                            }
                            Text("% (-₹${"%.2f".format(discountAmount)})", style = MaterialTheme.typography.labelSmall)
                        }
                    }

                    if (isGstEnabled) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("GST (5% extra):", style = MaterialTheme.typography.labelSmall)
                            Text("₹${"%.2f".format(taxAmount)}", style = MaterialTheme.typography.labelSmall)
                        }
                    }

                    HorizontalDivider()

                    // Grand Total
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Grand Total", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
                        Text(
                            "₹${"%.2f".format(grandTotal)}",
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }

                    // Checkout Button
                    Button(
                        onClick = {
                            if (cartItems.isEmpty()) {
                                Toast.makeText(context, "Please add items to cart first", Toast.LENGTH_SHORT).show()
                                return@Button
                            }
                            val insufficientBatch = cartItems.groupBy { it.batch.id }.entries.firstOrNull { (_, lines) ->
                                val availablePills = lines.first().batch.stockQuantity
                                lines.sumOf { pillsToDeductFor(it.medicine, it.quantity, it.isLoose) } > availablePills
                            }
                            if (insufficientBatch != null) {
                                Toast.makeText(context, "Insufficient stock in batch ${insufficientBatch.value.first().batch.batchNumber}", Toast.LENGTH_LONG).show()
                                return@Button
                            }
                            val expiredBatch = cartItems.firstOrNull { isExpiredBatch(it.batch) }
                            if (expiredBatch != null) {
                                Toast.makeText(
                                    context,
                                    "Batch ${expiredBatch.batch.batchNumber} is expired. Remove it before billing.",
                                    Toast.LENGTH_LONG
                                ).show()
                                return@Button
                            }
                            if (hasRxItem) {
                                if (customerName.trim().isBlank() || doctorName.trim().isBlank() || doctorRegNo.trim().isBlank()) {
                                    Toast.makeText(context, "Patient Name, Doctor Name and Doctor Reg No. are required for Rx / Schedule H / H1 items", Toast.LENGTH_LONG).show()
                                    return@Button
                                }
                            }
                            scope.launch {
                                val trialCheck = SupabaseManager.consumeTrialPosBill(context)
                                if (!trialCheck.first) {
                                    Toast.makeText(context, trialCheck.second, Toast.LENGTH_LONG).show()
                                    return@launch
                                }

                                val invoiceNum = "INV-${System.currentTimeMillis()}-${UUID.randomUUID().toString().take(8).uppercase()}"
                                try {
                                    repository.completeSale(
                                        invoiceNumber = invoiceNum,
                                        customerName = customerName,
                                        customerPhone = customerPhone,
                                        doctorName = doctorName,
                                        doctorRegNo = doctorRegNo,
                                        rxNumber = rxNumber,
                                        subTotal = subTotal,
                                        discountAmount = discountAmount,
                                        taxAmount = taxAmount,
                                        grandTotal = grandTotal,
                                        paymentMode = if (isPendingPayment) "Credit / Udhar" else paymentMode,
                                        isPending = isPendingPayment,
                                        items = cartItems.toList()
                                    )

                                    val pdfFile = ReceiptExporter.generatePdfReceipt(
                                        context = context,
                                        invoiceNumber = invoiceNum,
                                        customerName = customerName,
                                        customerPhone = customerPhone,
                                        doctorName = doctorName,
                                        doctorRegNo = doctorRegNo,
                                        rxNumber = rxNumber,
                                        subTotal = subTotal,
                                        discountAmount = discountAmount,
                                        taxAmount = taxAmount,
                                        grandTotal = grandTotal,
                                        paymentMode = if (isPendingPayment) "Credit / Udhar" else paymentMode,
                                        isPending = isPendingPayment,
                                        cartItems = cartItems.toList(),
                                        storeName = storeName,
                                        dlNumbers = dlNumbers,
                                        storeAddress = storeAddress,
                                        storePhone = storePhone
                                    )

                                    val mdFile = ReceiptExporter.generateMarkdownReceipt(
                                        context = context,
                                        invoiceNumber = invoiceNum,
                                        customerName = customerName,
                                        customerPhone = customerPhone,
                                        doctorName = doctorName,
                                        doctorRegNo = doctorRegNo,
                                        rxNumber = rxNumber,
                                        subTotal = subTotal,
                                        discountAmount = discountAmount,
                                        taxAmount = taxAmount,
                                        grandTotal = grandTotal,
                                        paymentMode = if (isPendingPayment) "Credit / Udhar" else paymentMode,
                                        isPending = isPendingPayment,
                                        cartItems = cartItems.toList(),
                                        storeName = storeName,
                                        dlNumbers = dlNumbers,
                                        storeAddress = storeAddress,
                                        storePhone = storePhone
                                    )

                                    completedInvoiceNumber = invoiceNum
                                    completedPdfFile = pdfFile
                                    completedMdFile = mdFile
                                    showReceiptDialog = true
                                } catch (e: IllegalStateException) {
                                    Toast.makeText(context, e.message ?: "Sale could not be completed", Toast.LENGTH_LONG).show()
                                }
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(40.dp),
                        shape = RoundedCornerShape(10.dp),
                        enabled = cartItems.isNotEmpty() && (!hasRxItem || (customerName.trim().isNotBlank() && doctorName.trim().isNotBlank() && doctorRegNo.trim().isNotBlank())),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        )
                    ) {
                        Icon(Icons.Default.PictureAsPdf, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(
                            "Complete Sale & Export Receipt (PDF / MD)",
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                }
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Search Bar + Camera Barcode Scan Button
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    modifier = Modifier.weight(1f),
                    placeholder = { Text("Search medicine, generic, barcode...") },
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
                        contentDescription = "Scan to Bill",
                        tint = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
            }

            // Search Results Dropdown/List
            if (searchQuery.isNotBlank() && searchResults.isNotEmpty()) {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 220.dp),
                    shape = RoundedCornerShape(12.dp),
                    elevation = CardDefaults.cardElevation(defaultElevation = 6.dp)
                ) {
                    LazyColumn {
                        items(searchResults) { medWithBatches ->
                            val totalStock = medWithBatches.batches.sumOf { it.stockQuantity }
                            val stockDisplay = if (totalStock <= 0) {
                                "Out of Stock"
                            } else {
                                val pps = pillsPerStripFor(medWithBatches.medicine)
                                "Stock: ${StockUtils.formatStockDisplay(totalStock, pps, medWithBatches.medicine.unit)}"
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        selectedMedicineForAdd = medWithBatches
                                        selectedBatchForAdd = medWithBatches.batches.firstOrNull { it.stockQuantity > 0 && it.mrp > 0.0 }
                                            ?: medWithBatches.batches.firstOrNull { it.stockQuantity > 0 }
                                            ?: medWithBatches.batches.firstOrNull()
                                        addQuantityText = "1"
                                        addIsLoose = false
                                        searchQuery = ""
                                    }
                                    .padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column {
                                    Text(medWithBatches.medicine.name, fontWeight = FontWeight.Bold)
                                    if (medWithBatches.medicine.genericName.isNotBlank()) {
                                        Text(medWithBatches.medicine.genericName, style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                                Text(
                                    stockDisplay,
                                    color = if (totalStock > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                                    fontWeight = FontWeight.Bold,
                                    style = MaterialTheme.typography.labelMedium
                                )
                            }
                            HorizontalDivider()
                        }
                    }
                }
            }

            // Cart Items Header & List
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Bill Cart Items (${cartItems.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                if (cartItems.isNotEmpty()) {
                    TextButton(onClick = { cartItems.clear() }) {
                        Text("Clear All", color = MaterialTheme.colorScheme.error)
                    }
                }
            }

            if (cartItems.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "Tap 📷 Scan or search above to add items to bill cart.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(bottom = 8.dp)
                ) {
                    itemsIndexed(cartItems) { index, item ->
                        val pillsPerStrip = pillsPerStripFor(item.medicine)
                        val stripBased = StockUtils.isStripBased(item.medicine.unit)
                        val isDivisible = stripBased && item.medicine.isDivisible && pillsPerStrip > 1

                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(item.medicine.name, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyLarge)
                                            if (item.medicine.isPrescriptionRequired) {
                                                Spacer(Modifier.width(6.dp))
                                                Surface(color = MaterialTheme.colorScheme.errorContainer, shape = RoundedCornerShape(4.dp)) {
                                                    Text("🔴 Rx", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp))
                                                }
                                            }
                                        }
                                        Text(
                                            "Batch: ${item.batch.batchNumber} | Exp: ${ExpiryDate.displayOrDefault(item.batch.expiryDate)}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    IconButton(onClick = { cartItems.removeAt(index) }) {
                                        Icon(Icons.Default.Delete, contentDescription = "Remove", tint = MaterialTheme.colorScheme.error)
                                    }
                                }

                                if (isDivisible) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text("Sell As:", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                                        FilterChip(
                                            selected = !item.isLoose,
                                            onClick = {
                                                val stripPrice = item.batch.mrp
                                                cartItems[index] = item.copy(
                                                    isLoose = false,
                                                    unitPrice = stripPrice,
                                                    totalPrice = item.quantity * stripPrice
                                                )
                                            },
                                            label = { Text("Strip", style = MaterialTheme.typography.labelSmall) },
                                            modifier = Modifier.weight(1f)
                                        )
                                        FilterChip(
                                            selected = item.isLoose,
                                            onClick = {
                                                val pillPrice = item.batch.mrp / pillsPerStrip
                                                cartItems[index] = item.copy(
                                                    isLoose = true,
                                                    unitPrice = pillPrice,
                                                    totalPrice = item.quantity * pillPrice
                                                )
                                            },
                                            label = { Text("Loose Pills", style = MaterialTheme.typography.labelSmall) },
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    val unitLabel = if (item.isLoose) {
                                        "loose pill(s)"
                                    } else if (isDivisible) {
                                        "strip(s)"
                                    } else {
                                        StockUtils.stockShortLabel(item.medicine.unit)
                                    }
                                    val rateLabel = if (item.isLoose) "₹${"%.2f".format(item.unitPrice)}/pill" else "₹${"%.2f".format(item.unitPrice)}"
                                    Text(
                                        "Qty: ${item.quantity} $unitLabel x $rateLabel",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )

                                    Text(
                                        "₹${"%.2f".format(item.totalPrice)}",
                                        fontWeight = FontWeight.Bold,
                                        style = MaterialTheme.typography.titleMedium
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Barcode Scanner Modal for POS Scan-to-Cart
    if (showBarcodeScanner) {
        BarcodeScannerModal(
            onDismiss = { showBarcodeScanner = false },
            onBarcodeScanned = { scannedCode ->
                scope.launch {
                    val matched = repository.getByBarcode(scannedCode)
                    if (matched != null) {
                        val usableBatches = matched.batches.filter { !isExpiredBatch(it) }
                        val scannedBatch = usableBatches.firstOrNull { it.stockQuantity > 0 && it.mrp > 0.0 }
                            ?: usableBatches.firstOrNull { it.stockQuantity > 0 }
                            ?: usableBatches.firstOrNull()

                        if (scannedBatch != null) {
                            if (needsShelfSetup(scannedBatch)) {
                                openShelfPrompt(cartItemFor(matched.medicine, scannedBatch, 1, isLoose = false))
                                Toast.makeText(context, "Confirm the shelf strip to add ${matched.medicine.name}", Toast.LENGTH_SHORT).show()
                                return@launch
                            }
                            val pillsToDeduct = pillsToDeductFor(matched.medicine, 1, false)
                            val alreadyInCart = pendingPillsForBatch(cartItems, scannedBatch.id)
                            if (pillsToDeduct + alreadyInCart > scannedBatch.stockQuantity) {
                                val remaining = (scannedBatch.stockQuantity - alreadyInCart).coerceAtLeast(0)
                                Toast.makeText(context, "Insufficient stock: only $remaining pill(s) available", Toast.LENGTH_SHORT).show()
                                return@launch
                            }
                            val existingIndex = cartItems.indexOfFirst { it.medicine.id == matched.medicine.id && it.batch.id == scannedBatch.id && !it.isLoose }
                            if (existingIndex >= 0) {
                                val current = cartItems[existingIndex]
                                cartItems[existingIndex] = current.copy(
                                    quantity = current.quantity + 1,
                                    totalPrice = (current.quantity + 1) * current.unitPrice
                                )
                            } else {
                                cartItems.add(cartItemFor(matched.medicine, scannedBatch, 1, isLoose = false))
                            }
                            Toast.makeText(context, "Added to cart: ${matched.medicine.name} (+1)", Toast.LENGTH_SHORT).show()
                        } else {
                            val message = if (matched.batches.any { isExpiredBatch(it) }) {
                                "Only expired batches are available for ${matched.medicine.name}"
                            } else {
                                "No batch found for barcode: $scannedCode"
                            }
                            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                        }
                    } else {
                        Toast.makeText(context, "No item found for barcode: $scannedCode", Toast.LENGTH_LONG).show()
                    }
                }
            }
        )
    }

    // Add Item Dialog
    if (selectedMedicineForAdd != null) {
        val medWithBatches = selectedMedicineForAdd!!
        val pillsPerStrip = pillsPerStripFor(medWithBatches.medicine)
        val stripBased = StockUtils.isStripBased(medWithBatches.medicine.unit)
        val isDivisible = stripBased && medWithBatches.medicine.isDivisible && pillsPerStrip > 1

        AlertDialog(
            onDismissRequest = { selectedMedicineForAdd = null },
            title = { Text("Add ${medWithBatches.medicine.name} to Cart") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Select Batch:", fontWeight = FontWeight.Bold)
                    medWithBatches.batches.forEach { batch ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { selectedBatchForAdd = batch }
                                .background(
                                    if (selectedBatchForAdd?.id == batch.id) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
                                    shape = RoundedCornerShape(8.dp)
                                )
                                .padding(8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Batch: ${batch.batchNumber}\nExp: ${ExpiryDate.displayOrDefault(batch.expiryDate)}")
                            Text(
                                "MRP: ₹${batch.mrp}\nStock: " +
                                    StockUtils.formatStockDisplay(
                                        batch.stockQuantity,
                                        pillsPerStrip,
                                        medWithBatches.medicine.unit
                                    )
                            )
                        }
                    }

                    if (isDivisible) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Sell As:", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                            FilterChip(
                                selected = !addIsLoose,
                                onClick = { addIsLoose = false },
                                label = { Text("Strip (₹${selectedBatchForAdd?.mrp ?: 0.0})", style = MaterialTheme.typography.labelSmall) },
                                modifier = Modifier.weight(1f)
                            )
                            FilterChip(
                                selected = addIsLoose,
                                onClick = { addIsLoose = true },
                                label = { Text("Loose Pills (₹${"%.2f".format((selectedBatchForAdd?.mrp ?: 0.0) / pillsPerStrip)}/pill)", style = MaterialTheme.typography.labelSmall) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    OutlinedTextField(
                        value = addQuantityText,
                        onValueChange = { addQuantityText = it },
                        label = { Text("Quantity") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val batch = selectedBatchForAdd
                        val qty = addQuantityText.toIntOrNull() ?: 1
                        if (batch == null) {
                            Toast.makeText(context, "Select a batch", Toast.LENGTH_SHORT).show()
                            return@Button
                        }
                        if (isExpiredBatch(batch)) {
                            Toast.makeText(context, "Batch ${batch.batchNumber} is expired and cannot be sold", Toast.LENGTH_LONG).show()
                            return@Button
                        }
                        if (qty <= 0) {
                            Toast.makeText(context, "Enter valid quantity", Toast.LENGTH_SHORT).show()
                            return@Button
                        }
                        val isLooseForSale = addIsLoose && isDivisible
                        if (needsShelfSetup(batch)) {
                            openShelfPrompt(cartItemFor(medWithBatches.medicine, batch, qty, isLooseForSale))
                            selectedMedicineForAdd = null
                            return@Button
                        }
                        val pillsToDeduct = pillsToDeductFor(medWithBatches.medicine, qty, isLooseForSale)
                        val alreadyInCart = pendingPillsForBatch(cartItems, batch.id)
                        if (pillsToDeduct + alreadyInCart > batch.stockQuantity) {
                            val remaining = (batch.stockQuantity - alreadyInCart).coerceAtLeast(0)
                            Toast.makeText(context, "Only $remaining pill(s) available in this batch", Toast.LENGTH_SHORT).show()
                            return@Button
                        }
                        cartItems.add(cartItemFor(medWithBatches.medicine, batch, qty, isLooseForSale))
                        selectedMedicineForAdd = null
                    }
                ) {
                    Text("Add to Cart")
                }
            },
            dismissButton = {
                TextButton(onClick = { selectedMedicineForAdd = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    // First-sale shelf setup for imported batches (zero stock or missing MRP).
    shelfPromptItem?.let { pending ->
        val pps = pillsPerStripFor(pending.medicine)
        val stripBased = StockUtils.isStripBased(pending.medicine.unit)
        val shelfUnitLabel = if (stripBased) {
            "Strips"
        } else {
            StockUtils.stockShortLabel(pending.medicine.unit).replaceFirstChar { it.uppercase() }
        }
        val itemWord = if (stripBased) "strip" else StockUtils.extractContainerName(pending.medicine.unit)
        AlertDialog(
            onDismissRequest = { shelfPromptItem = null },
            title = { Text("Confirm Shelf Stock: ${pending.medicine.name}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Bill imports have no reliable shelf stock. Enter the $itemWord in your hand.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    OutlinedTextField(
                        value = shelfStripsText,
                        onValueChange = { shelfStripsText = it.filter(Char::isDigit) },
                        label = { Text("Current Shelf $shelfUnitLabel") },
                        supportingText = {
                            Text(
                                if (stripBased) "$pps pill(s) per strip; saved as total pills."
                                else "Saved as total pieces."
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                    )
                    OutlinedTextField(
                        value = shelfMrpText,
                        onValueChange = { shelfMrpText = it },
                        label = { Text(if (stripBased) "1-Strip MRP (₹)" else "Per $itemWord MRP (₹)") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal)
                    )
                    OutlinedTextField(
                        value = shelfExpiryText,
                        onValueChange = { shelfExpiryText = it },
                        label = { Text("Expiry (MM/YYYY)") },
                        placeholder = { Text("MM/YYYY") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    val strips = shelfStripsText.toIntOrNull()
                    val mrp = shelfMrpText.toDoubleOrNull()
                    val expiry = formatShelfExpiry(shelfExpiryText)
                    if (strips == null || strips < 0 || mrp == null || mrp <= 0.0 || expiry == null) {
                        Toast.makeText(
                            context,
                            "Enter shelf $shelfUnitLabel, a valid MRP and expiry (MM/YYYY)",
                            Toast.LENGTH_SHORT
                        ).show()
                        return@Button
                    }
                    scope.launch {
                        val shelfPills = if (stripBased) strips * pps else strips
                        val pillsToDeduct = pillsToDeductFor(pending.medicine, pending.quantity, pending.isLoose)
                        val alreadyInCart = pendingPillsForBatch(cartItems, pending.batch.id)
                        if (pillsToDeduct + alreadyInCart > shelfPills) {
                            Toast.makeText(
                                context,
                                "Shelf count too low: need ${pillsToDeduct + alreadyInCart} ${if (stripBased) "pill(s)" else shelfUnitLabel}",
                                Toast.LENGTH_SHORT
                            ).show()
                            return@launch
                        }
                        // Save the physical shelf count only; completeSale() deducts the cart at checkout.
                        val updatedBatch = pending.batch.copy(
                            stockQuantity = shelfPills,
                            mrp = mrp,
                            sellingPrice = mrp,
                            expiryDate = expiry,
                            updatedAt = System.currentTimeMillis()
                        )
                        repository.updateBatch(updatedBatch)
                        cartItems.add(cartItemFor(pending.medicine, updatedBatch, pending.quantity, pending.isLoose, mrp))
                        shelfPromptItem = null
                        Toast.makeText(context, "Shelf count saved and item added", Toast.LENGTH_SHORT).show()
                    }
                }) { Text("Save & Add to Cart") }
            },
            dismissButton = {
                TextButton(onClick = { shelfPromptItem = null }) { Text("Cancel") }
            }
        )
    }

    // Sale Completion Receipt Dialog (Native PDF & MD File Export)
    if (showReceiptDialog) {
        AlertDialog(
            onDismissRequest = {
                showReceiptDialog = false
                cartItems.clear()
                onBack()
            },
            title = { Text(if (isPendingPayment) "Pending Sale Saved! 🔴" else "Sale Completed! PDF & MD Generated 📄") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Invoice #: $completedInvoiceNumber", fontWeight = FontWeight.Bold)
                    Text("Total Amount: ₹${"%.2f".format(grandTotal)}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text("Files saved to device storage: `${completedInvoiceNumber}.pdf` and `${completedInvoiceNumber}.md`", style = MaterialTheme.typography.bodySmall)
                    if (isPendingPayment) {
                        Text("Payment Status: PENDING / UDHAR", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
                    }
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(
                        onClick = {
                            completedPdfFile?.let { file ->
                                ReceiptExporter.openOrViewFile(context, file, "application/pdf")
                            }
                        }
                    ) {
                        Icon(Icons.Default.PictureAsPdf, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Open PDF")
                    }
                    OutlinedButton(
                        onClick = {
                            val targetFile = completedPdfFile ?: completedMdFile
                            targetFile?.let { file ->
                                val mime = if (file.extension == "pdf") "application/pdf" else "text/markdown"
                                ReceiptExporter.shareFile(context, file, mime)
                            }
                        }
                    ) {
                        Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Share File")
                    }
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showReceiptDialog = false
                        cartItems.clear()
                        customerName = ""
                        customerPhone = ""
                        doctorName = ""
                        doctorRegNo = ""
                        onBack()
                    }
                ) {
                    Text("Done & Return to Dashboard")
                }
            }
        )
    }
}

private fun pillsPerStripFor(medicine: MedicineEntity): Int =
    if (StockUtils.isStripBased(medicine.unit)) {
        (medicine.pillsPerStrip ?: StockUtils.parsePiecesPerPack(medicine.unit)).coerceAtLeast(1)
    } else 1

/** Batch stockQuantity is stored in single pills/pieces; convert a cart line into that base unit. */
private fun pillsToDeductFor(medicine: MedicineEntity, quantity: Int, isLoose: Boolean): Int =
    if (isLoose) quantity else quantity * pillsPerStripFor(medicine)

private fun pendingPillsForBatch(items: List<CartItem>, batchId: Long): Int =
    items.filter { it.batch.id == batchId }
        .sumOf { pillsToDeductFor(it.medicine, it.quantity, it.isLoose) }

private fun needsShelfSetup(batch: BatchEntity): Boolean =
    batch.stockQuantity <= 0 || batch.mrp <= 0.0

private fun isExpiredBatch(batch: BatchEntity): Boolean =
    ExpiryDate.isExpired(batch.expiryDate)

private fun cartItemFor(
    medicine: MedicineEntity,
    batch: BatchEntity,
    quantity: Int,
    isLoose: Boolean,
    mrp: Double = batch.mrp
): CartItem {
    val unitPrice = if (isLoose) mrp / pillsPerStripFor(medicine) else mrp
    return CartItem(
        medicine = medicine,
        batch = batch,
        quantity = quantity,
        unitPrice = unitPrice,
        totalPrice = quantity * unitPrice,
        isLoose = isLoose
    )
}

private fun formatShelfExpiry(input: String): String? = ExpiryDate.canonical(input)
