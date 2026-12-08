package com.btm.app.ui.screens

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.btm.app.BtmApp
import com.btm.app.data.SupabaseManager
import com.btm.app.data.SalesInvoiceEntity
import com.btm.app.data.SubscriptionStatus
import com.btm.app.ui.components.SummaryCard
import com.btm.app.util.StockUtils
import kotlinx.coroutines.launch
import java.time.LocalDate

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(
    onOpenPos: () -> Unit,
    onOpenInventory: () -> Unit,
    onOpenReports: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenPaywall: () -> Unit,
    onOpenUdharKhata: () -> Unit = {}
) {
    val context = LocalContext.current
    val app = context.applicationContext as BtmApp
    val medRepo = app.medicalRepository
    val scope = rememberCoroutineScope()

    var storeName by remember {
        mutableStateOf(
            SupabaseManager.getStoreName(context)?.takeIf { it.isNotBlank() } ?: "My Medical Store"
        )
    }
    var showEditStoreDialog by remember { mutableStateOf(false) }
    var editStoreInput by remember { mutableStateOf("") }

    var subStatus by remember { mutableStateOf<SubscriptionStatus?>(null) }
    var invoiceToDelete by remember { mutableStateOf<SalesInvoiceEntity?>(null) }
    var invoiceForPayment by remember { mutableStateOf<SalesInvoiceEntity?>(null) }
    var paymentAmountText by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        subStatus = SupabaseManager.getSubscriptionStatus(context)
    }

    LaunchedEffect(subStatus?.isActive) {
        if (subStatus?.isActive == false) onOpenPaywall()
    }

    val medicines by medRepo.getAllMedicinesFlow().collectAsState(initial = emptyList())
    val invoices by medRepo.getAllSalesInvoicesFlow().collectAsState(initial = emptyList())

    val today = LocalDate.now()

    // Dashboard metrics
    val lowStockCount = medicines.count { med ->
        StockUtils.isLowStock(med.medicine, med.batches)
    }
    val expiringCount = medicines.flatMap { it.batches }.count { it.isExpiringSoon(60, today) }

    // Today's sales invoices
    val todayInvoices = invoices.filter {
        val invoiceDate = try {
            java.time.Instant.ofEpochMilli(it.invoice.timestamp)
                .atZone(java.time.ZoneId.systemDefault()).toLocalDate()
        } catch (_: Exception) { today }
        invoiceDate == today
    }

    val todaySalesTotal = todayInvoices.sumOf { it.invoice.grandTotal }
    // GST is collected for the government, so it is not part of the shop's margin.
    val todayNetSales = todayInvoices.sumOf { it.invoice.subTotal - it.invoice.discountAmount }
    val todayCostTotal = todayInvoices.flatMap { it.items }.sumOf { it.purchasePrice * it.quantity }
    val todayProfit = todayNetSales - todayCostTotal

    // Pending Udhar / Credit Metrics (ALL Pending Udhar Invoices regardless of date)
    val pendingInvoices = invoices.filter { it.invoice.isPending }
    val pendingUdharTotal = pendingInvoices.sumOf { (it.invoice.grandTotal - it.invoice.amountPaid).coerceAtLeast(0.0) }

    // Visible invoices for Today
    val visibleInvoices = remember(todayInvoices) {
        todayInvoices.distinctBy { it.invoice.id }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.clickable {
                            editStoreInput = storeName
                            showEditStoreDialog = true
                        }
                    ) {
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(storeName, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge)
                                Spacer(Modifier.width(6.dp))
                                Icon(
                                    Icons.Default.Edit,
                                    contentDescription = "Edit Store Name",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                            Text("Pharmacy Management", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            )
        },
        bottomBar = {
            NavigationBar(
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                tonalElevation = 8.dp
            ) {
                NavigationBarItem(
                    selected = true,
                    onClick = { },
                    icon = { Icon(Icons.Default.Home, contentDescription = "Home") },
                    label = { Text("Home") }
                )
                NavigationBarItem(
                    selected = false,
                    onClick = onOpenInventory,
                    icon = { Icon(Icons.Default.Inventory2, contentDescription = "Stock") },
                    label = { Text("Stock") }
                )
                NavigationBarItem(
                    selected = false,
                    onClick = onOpenPos,
                    icon = { Icon(Icons.Default.PointOfSale, contentDescription = "POS Bill") },
                    label = { Text("POS Bill") }
                )
                NavigationBarItem(
                    selected = false,
                    onClick = onOpenReports,
                    icon = { Icon(Icons.Default.Assessment, contentDescription = "Reports") },
                    label = { Text("Reports") }
                )
                NavigationBarItem(
                    selected = false,
                    onClick = onOpenSettings,
                    icon = { Icon(Icons.Default.Settings, contentDescription = "Settings") },
                    label = { Text("Settings") }
                )
            }
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onOpenPos,
                icon = { Icon(Icons.Default.PointOfSale, contentDescription = null) },
                text = { Text("New POS Bill") }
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
            // Subscription Banner
            subStatus?.let { sub ->
                when {
                    !sub.isActive -> {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onOpenPaywall() },
                            color = MaterialTheme.colorScheme.errorContainer,
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Default.Warning, null, tint = MaterialTheme.colorScheme.error)
                                Spacer(Modifier.width(8.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("BTM Plan Expired", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.labelLarge)
                                    Text("Renew for ₹299 for full 3-month access & cloud sync.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
                                }
                                Button(
                                    onClick = onOpenPaywall,
                                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                                ) {
                                    Text("Renew")
                                }
                            }
                        }
                    }
                    sub.planType == "TRIAL" -> {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onOpenPaywall() },
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Default.Star, null, tint = MaterialTheme.colorScheme.primary)
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    "7-Day Free Trial (${sub.daysRemaining} days left)",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(onClick = onOpenPaywall) {
                                    Text("Upgrade ₹299")
                                }
                            }
                        }
                    }
                    else -> {}
                }
            }

            // Overview Metrics Grid
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SummaryCard("Today Sales", "₹${"%.2f".format(todaySalesTotal)}", Color(0xFF3B82F6), Modifier.weight(1f))
                SummaryCard("Today Gross Margin", "₹${"%.2f".format(todayProfit)}", Color(0xFF10B981), Modifier.weight(1f))
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SummaryCard("Pending Udhar", "₹${"%.2f".format(pendingUdharTotal)}", Color(0xFFEF4444), Modifier.weight(1f), onClick = onOpenUdharKhata)
                SummaryCard("Low Stock", lowStockCount.toString(), Color(0xFFF59E0B), Modifier.weight(1f))
                SummaryCard("Expiring 60D", expiringCount.toString(), Color(0xFF8B5CF6), Modifier.weight(1f))
            }

            HorizontalDivider()

            // Today's Invoices Section Header
            Text("Today's Invoices & Pending Udhar (${visibleInvoices.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

            if (visibleInvoices.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Text("No bills created today yet. Tap 'New POS Bill' to start.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(bottom = 88.dp)
                ) {
                    items(visibleInvoices) { invWithItems ->
                        val inv = invWithItems.invoice
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    if (inv.isPending) {
                                        invoiceForPayment = inv
                                        paymentAmountText = "${"%.2f".format((inv.grandTotal - inv.amountPaid).coerceAtLeast(0.0))}"
                                    }
                                },
                            shape = RoundedCornerShape(12.dp),
                            colors = if (inv.isPending) CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.35f))
                            else CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            if (inv.customerName.isNotBlank()) inv.customerName else "Walk-in Customer",
                                            fontWeight = FontWeight.Bold,
                                            style = MaterialTheme.typography.titleMedium,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        if (inv.customerPhone.isNotBlank()) {
                                            Spacer(Modifier.width(6.dp))
                                            Text("(${inv.customerPhone})", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        "Invoice #${inv.invoiceNumber} • ${inv.paymentMode}${if (inv.isPending) " 🔴 (UDHAR)" else ""}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (inv.isPending) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    if (inv.isPending) {
                                        val balance = (inv.grandTotal - inv.amountPaid).coerceAtLeast(0.0)
                                        Spacer(Modifier.height(2.dp))
                                        Text(
                                            "Pending Balance: ₹${"%.2f".format(balance)}",
                                            fontWeight = FontWeight.Bold,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.error
                                        )
                                    }
                                }

                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        "₹${"%.2f".format(inv.grandTotal)}",
                                        fontWeight = FontWeight.Bold,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )

                                    if (inv.isPending) {
                                        TextButton(onClick = {
                                            invoiceForPayment = inv
                                            paymentAmountText = "${"%.2f".format((inv.grandTotal - inv.amountPaid).coerceAtLeast(0.0))}"
                                        }) { Text("Receive Payment") }
                                    }

                                    if (inv.isPending && inv.customerPhone.isNotBlank()) {
                                        IconButton(
                                            onClick = {
                                                val balance = (inv.grandTotal - inv.amountPaid).coerceAtLeast(0.0)
                                                val msg = "Hi ${inv.customerName}, your bill #${inv.invoiceNumber} pending balance is ₹${"%.2f".format(balance)}. Kindly clear your dues. Thank you!"
                                                val targetPhone = inv.customerPhone.replace("+", "").replace(" ", "").trim()
                                                val uri = Uri.parse("https://wa.me/$targetPhone?text=${Uri.encode(msg)}")
                                                val intent = Intent(Intent.ACTION_VIEW, uri)
                                                try {
                                                    context.startActivity(intent)
                                                } catch (_: Exception) {
                                                    Toast.makeText(context, "WhatsApp not available", Toast.LENGTH_SHORT).show()
                                                }
                                            }
                                        ) {
                                            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send Reminder", tint = MaterialTheme.colorScheme.error)
                                        }
                                    }

                                    IconButton(
                                        onClick = { invoiceToDelete = inv }
                                    ) {
                                        Icon(
                                            Icons.Default.Delete,
                                            contentDescription = "Delete",
                                            tint = MaterialTheme.colorScheme.error.copy(alpha = 0.8f)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (invoiceToDelete != null) {
        val invoice = invoiceToDelete!!
        val pendingBalance = (invoice.grandTotal - invoice.amountPaid).coerceAtLeast(0.0)
        AlertDialog(
            onDismissRequest = { invoiceToDelete = null },
            title = { Text("Delete Invoice Permanently?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Invoice #${invoice.invoiceNumber}")
                    Text("Customer: ${invoice.customerName}")
                    Text("Total: ₹${"%.2f".format(invoice.grandTotal)}")
                    if (invoice.isPending) {
                        Text("Pending Udhar of ₹${"%.2f".format(pendingBalance)} will also be removed.")
                    }
                    Text("This removes the invoice from sales history and reports. Sold stock will not be restored. This cannot be undone.")
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        scope.launch {
                            invoiceToDelete?.let { medRepo.deleteInvoice(it) }
                            invoiceToDelete = null
                            Toast.makeText(context, "Invoice deleted", Toast.LENGTH_SHORT).show()
                        }
                    }
                ) {
                    Text("Delete Invoice", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { invoiceToDelete = null }) {
                    Text("Cancel")
                }
            }
        )
    }

    invoiceForPayment?.let { invoice ->
        val balance = (invoice.grandTotal - invoice.amountPaid).coerceAtLeast(0.0)
        AlertDialog(
            onDismissRequest = { invoiceForPayment = null },
            title = { Text("Receive Udhar Payment") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${invoice.customerName} • Bill ${invoice.invoiceNumber}")
                    Text("Bill ₹${"%.2f".format(invoice.grandTotal)}  |  Paid ₹${"%.2f".format(invoice.amountPaid)}  |  Balance ₹${"%.2f".format(balance)}")
                    OutlinedTextField(
                        value = paymentAmountText,
                        onValueChange = { paymentAmountText = it.filter { ch -> ch.isDigit() || ch == '.' } },
                        label = { Text("Amount received (₹)") },
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    val amount = paymentAmountText.toDoubleOrNull()
                    scope.launch {
                        if (amount == null || !medRepo.recordInvoicePayment(invoice, amount, "Cash / UPI")) {
                            Toast.makeText(context, "Enter an amount above zero, up to the balance", Toast.LENGTH_LONG).show()
                        } else {
                            invoiceForPayment = null
                            Toast.makeText(context, "Payment recorded", Toast.LENGTH_SHORT).show()
                        }
                    }
                }) { Text("Save Payment") }
            },
            dismissButton = { TextButton(onClick = { invoiceForPayment = null }) { Text("Cancel") } }
        )
    }

    if (showEditStoreDialog) {
        AlertDialog(
            onDismissRequest = { showEditStoreDialog = false },
            title = { Text("Customize Medical Store Name") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Enter your shop or pharmacy name to display on Home screen and bill receipts:",
                        style = MaterialTheme.typography.bodySmall
                    )
                    OutlinedTextField(
                        value = editStoreInput,
                        onValueChange = { editStoreInput = it },
                        label = { Text("Medical Store Name") },
                        placeholder = { Text("Example: Al-Madina Pharmacy") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val cleanName = editStoreInput.trim()
                        if (cleanName.isNotBlank()) {
                            SupabaseManager.saveStoreName(context, cleanName)
                            storeName = cleanName
                            showEditStoreDialog = false
                            Toast.makeText(context, "Shop name updated!", Toast.LENGTH_SHORT).show()
                        }
                    }
                ) {
                    Text("Save")
                }
            },
            dismissButton = {
                TextButton(onClick = { showEditStoreDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}
