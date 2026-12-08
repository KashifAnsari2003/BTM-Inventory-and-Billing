package com.btm.app.ui.screens

import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.btm.app.data.SupabaseManager
import com.btm.app.data.MedicalRepository
import com.btm.app.data.SalesItemEntity
import com.btm.app.util.ReceiptExporter
import com.btm.app.util.StockUtils
import kotlinx.coroutines.launch
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReportsScreen(
    repository: MedicalRepository,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    suspend fun ensureWriteAccess(): Boolean {
        val allowed = SupabaseManager.getSubscriptionStatus(context).isActive
        if (!allowed) {
            Toast.makeText(context, "Account is read-only. Contact admin to activate.", Toast.LENGTH_LONG).show()
        }
        return allowed
    }

    val invoices by repository.getAllSalesInvoicesFlow().collectAsState(initial = emptyList())
    val medicines by repository.getAllMedicinesFlow().collectAsState(initial = emptyList())
    val expenses by repository.getAllExpensesFlow().collectAsState(initial = emptyList())
    val unitByMedicineName = remember(medicines) {
        medicines.associateBy({ it.medicine.name }, { it.medicine.unit })
    }

    var selectedTab by remember { mutableStateOf(0) } // 0: Financials & Sales Filtering, 1: Schedule Rx Audit Register

    // Sales Filters
    var saleTypeFilter by remember { mutableStateOf(0) } // 0: All Sales, 1: Rx Prescription Sales, 2: OTC General Sales
    var dateFilter by remember { mutableStateOf(0) }     // 0: Today, 1: Yesterday, 2: This Month, 3: All Time

    var showAddExpenseDialog by remember { mutableStateOf(false) }
    var expenseTitle by remember { mutableStateOf("") }
    var expenseCategory by remember { mutableStateOf("Rent") }
    var expenseAmountText by remember { mutableStateOf("") }
    var expenseNotes by remember { mutableStateOf("") }

    val today = remember { LocalDate.now() }
    val yesterday = remember { LocalDate.now().minusDays(1) }
    val currentYearMonth = remember { LocalDate.now().toString().take(7) }

    // Expenses must follow the selected period; otherwise profit is silently wrong.
    val filteredExpenses = remember(expenses, dateFilter) {
        expenses.filter { expense ->
            val expenseDate = runCatching { LocalDate.parse(expense.date.take(10)) }.getOrNull()
                ?: return@filter false
            when (dateFilter) {
                0 -> expenseDate.isEqual(today)
                1 -> expenseDate.isEqual(yesterday)
                2 -> expenseDate.toString().take(7) == currentYearMonth
                else -> true
            }
        }
    }

    // Filter invoices by Rx vs OTC and Date
    val filteredInvoices = remember(invoices, saleTypeFilter, dateFilter) {
        invoices.filter { invWithItems ->
            val inv = invWithItems.invoice
            val isRx = inv.doctorName.isNotBlank() ||
                    inv.doctorRegNo.isNotBlank() ||
                    inv.rxNumber.isNotBlank() ||
                    invWithItems.items.any { it.medicineName.contains("Rx", ignoreCase = true) }

            // Sale Type Check
            val matchesType = when (saleTypeFilter) {
                1 -> isRx
                2 -> !isRx
                else -> true
            }

            // Date Range Check
            val invDate = try {
                Instant.ofEpochMilli(inv.timestamp).atZone(ZoneId.systemDefault()).toLocalDate()
            } catch (_: Exception) {
                today
            }

            val matchesDate = when (dateFilter) {
                0 -> invDate.isEqual(today)
                1 -> invDate.isEqual(yesterday)
                2 -> invDate.toString().take(7) == currentYearMonth
                else -> true
            }

            matchesType && matchesDate
        }
    }

    // The compliance register is all-time and must not be limited by the financial date filter.
    val registerInvoices = remember(invoices) {
        invoices.filter { inv ->
            inv.invoice.doctorName.isNotBlank() ||
                inv.invoice.doctorRegNo.isNotBlank() ||
                inv.invoice.rxNumber.isNotBlank() ||
                inv.items.any { it.medicineName.contains("Rx", ignoreCase = true) }
        }
    }

    val totalSalesRevenue = filteredInvoices.sumOf { it.invoice.grandTotal }
    // Profit excludes GST collected and uses only expenses in the selected period.
    val netSales = filteredInvoices.sumOf { it.invoice.subTotal - it.invoice.discountAmount }
    val totalCostOfGoods = filteredInvoices.flatMap { it.items }.sumOf { it.purchasePrice * it.quantity }
    val totalExpenses = filteredExpenses.sumOf { it.amount }
    val netGrossProfit = netSales - totalCostOfGoods - totalExpenses

    val topSellingMedicines = remember(filteredInvoices) {
        filteredInvoices
            .flatMap { it.items }
            .groupBy { it.medicineName }
            .mapValues { entry -> entry.value.sumOf { it.quantity } }
            .toList()
            .sortedByDescending { it.second }
            .take(5)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Reports & AMR Compliance")
                        Text("Rx/OTC Sales, Vault & Drug Inspector Register", style = MaterialTheme.typography.labelMedium)
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        },
        floatingActionButton = {
            if (selectedTab == 0) {
                ExtendedFloatingActionButton(
                    onClick = {
                        scope.launch {
                            if (ensureWriteAccess()) showAddExpenseDialog = true
                        }
                    },
                    icon = { Icon(Icons.Default.Add, contentDescription = null) },
                    text = { Text("Log Expense") }
                )
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Category Filter Tabs
            TabRow(selectedTabIndex = selectedTab) {
                Tab(selected = selectedTab == 0, onClick = { selectedTab = 0 }) {
                    Text("Sales & Financials", modifier = Modifier.padding(vertical = 10.dp), fontWeight = if (selectedTab == 0) FontWeight.Bold else FontWeight.Normal)
                }
                Tab(selected = selectedTab == 1, onClick = { selectedTab = 1 }) {
                    Text("Schedule Rx Register", modifier = Modifier.padding(vertical = 10.dp), fontWeight = if (selectedTab == 1) FontWeight.Bold else FontWeight.Normal)
                }
            }

            if (selectedTab == 0) {
                // Interactive Sales & Date Filter Chips
                Text("Filter Sales Data:", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)

                // Date Filters (Today, Yesterday, This Month, All Time)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    FilterChip(
                        selected = dateFilter == 0,
                        onClick = { dateFilter = 0 },
                        label = { Text("Today", style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier.weight(1f)
                    )
                    FilterChip(
                        selected = dateFilter == 1,
                        onClick = { dateFilter = 1 },
                        label = { Text("Yesterday", style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier.weight(1f)
                    )
                    FilterChip(
                        selected = dateFilter == 2,
                        onClick = { dateFilter = 2 },
                        label = { Text("This Month", style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier.weight(1f)
                    )
                    FilterChip(
                        selected = dateFilter == 3,
                        onClick = { dateFilter = 3 },
                        label = { Text("All Time", style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier.weight(1f)
                    )
                }

                // Sale Type Filters (All, Rx Prescription, OTC General)
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    FilterChip(
                        selected = saleTypeFilter == 0,
                        onClick = { saleTypeFilter = 0 },
                        label = { Text("All Sales (${invoices.size})", style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier.weight(1f)
                    )
                    FilterChip(
                        selected = saleTypeFilter == 1,
                        onClick = { saleTypeFilter = 1 },
                        label = { Text("🔴 Rx Prescription", style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier.weight(1f)
                    )
                    FilterChip(
                        selected = saleTypeFilter == 2,
                        onClick = { saleTypeFilter = 2 },
                        label = { Text("🟢 OTC General", style = MaterialTheme.typography.labelSmall) },
                        modifier = Modifier.weight(1f)
                    )
                }

                // Financial Summary Card for Selection
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.AutoMirrored.Filled.TrendingUp, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                "Summary (${when (dateFilter) { 0 -> "Today"; 1 -> "Yesterday"; 2 -> "This Month"; else -> "All Time" }})",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        HorizontalDivider()

                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Filtered Invoices Count:")
                            Text("${filteredInvoices.size}", fontWeight = FontWeight.Bold)
                        }

                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Total Sales (incl. GST):")
                            Text("₹${"%.2f".format(totalSalesRevenue)}", fontWeight = FontWeight.Bold)
                        }

                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Cost of Goods Sold:")
                            Text("₹${"%.2f".format(totalCostOfGoods)}", fontWeight = FontWeight.Bold)
                        }

                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Store Expenses (${when (dateFilter) { 0 -> "today"; 1 -> "yesterday"; 2 -> "this month"; else -> "all time" }})")
                            Text("₹${"%.2f".format(totalExpenses)}", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.error)
                        }

                        HorizontalDivider()

                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Net Profit (excl. GST):", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Text(
                                "₹${"%.2f".format(netGrossProfit)}",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = if (netGrossProfit >= 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }

                // 1-Tap Folder Opener for Structured Vault
                OutlinedButton(
                    onClick = {
                        val isRxFolder = saleTypeFilter == 1
                        val dir = ReceiptExporter.getStructuredInvoiceDirectory(context, currentYearMonth, isRxFolder)
                        ReceiptExporter.openDirectory(context, dir)
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Open Drug Inspector Invoice Vault Directory (${currentYearMonth})")
                }

                // 🔥 Top Selling Medicines Card
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text("🔥 Top Selling Medicines", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

                        if (topSellingMedicines.isEmpty()) {
                            Text(
                                "No sales data available yet.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            val maxQty = topSellingMedicines.first().second.coerceAtLeast(1)
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                topSellingMedicines.forEachIndexed { index, (medName, qtySold) ->
                                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(
                                                "${index + 1}. $medName",
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                            Text(
                                                "$qtySold Sold",
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                        LinearProgressIndicator(
                                            progress = { qtySold.toFloat() / maxQty.toFloat() },
                                            modifier = Modifier.fillMaxWidth().height(6.dp),
                                            color = MaterialTheme.colorScheme.primary,
                                            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                // Expense Records List
                Text("Logged Store Expenses (${filteredExpenses.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

                if (filteredExpenses.isEmpty()) {
                    Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                        Text("No expenses logged yet. Tap 'Log Expense' below.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else {
                    LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(filteredExpenses) { exp ->
                            Card(modifier = Modifier.fillMaxWidth()) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column {
                                        Text(exp.title, fontWeight = FontWeight.Bold)
                                        Text("${exp.category} • ${exp.date}", style = MaterialTheme.typography.bodySmall)
                                    }
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text("₹${"%.2f".format(exp.amount)}", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.error)
                                        IconButton(onClick = {
                                            scope.launch {
                                                if (ensureWriteAccess()) repository.deleteExpense(exp)
                                            }
                                        }) {
                                            Icon(Icons.Default.Delete, contentDescription = "Delete", tint = MaterialTheme.colorScheme.error)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                // Schedule Rx Drug Inspector Compliance Register
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("Drug Inspector Audit Register", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text("All-Time Schedule H / H1 / G / Rx Records (${registerInvoices.size})", style = MaterialTheme.typography.labelMedium)
                    }
                    Button(
                        onClick = {
                            val mdContent = buildString {
                                append("# SCHEDULE Rx COMPLIANCE REGISTER\n")
                                append("Date Generated: ${LocalDate.now()}\n")
                                append("Scope: All-time prescription/schedule records\n\n")
                                append("| Date | Invoice # | Patient Name | Phone | Prescribing Doctor | Doctor Reg # | Rx No. | Drug Name | Batch # | Qty / Unit |\n")
                                append("|---|---|---|---|---|---|---|---|---|---|\n")

                                registerInvoices.forEach { inv ->
                                    val invData = inv.invoice
                                    val rowDateStr = try {
                                        val instant = Instant.ofEpochMilli(invData.timestamp)
                                        DateTimeFormatter.ofPattern("yyyy-MM-dd")
                                            .withZone(ZoneId.systemDefault())
                                            .format(instant)
                                    } catch (_: Exception) {
                                        LocalDate.now().toString()
                                    }
                                    val groupedExportItems = inv.items
                                        .groupBy { Triple(it.medicineName, it.batchNumber, effectiveSoldUnitLabel(it, unitByMedicineName)) }
                                        .map { (_, itemList) ->
                                            val first = itemList.first()
                                            first.copy(
                                                quantity = itemList.sumOf { it.quantity },
                                                totalPrice = itemList.sumOf { it.totalPrice }
                                            )
                                        }
                                    groupedExportItems.forEach { item ->
                                        append("| $rowDateStr | ${invData.invoiceNumber} | ${invData.customerName} | ${invData.customerPhone} | ${invData.doctorName.ifBlank { "N/A" }} | ${invData.doctorRegNo.ifBlank { "N/A" }} | ${invData.rxNumber.ifBlank { "N/A" }} | ${item.medicineName} | ${item.batchNumber} | ${saleQtyText(item, unitByMedicineName)} |\n")
                                    }
                                }
                            }
                            val registerFile = File(context.cacheDir, "Schedule_Rx_Register_${LocalDate.now()}.md")
                            registerFile.writeText(mdContent)
                            ReceiptExporter.shareFile(context, registerFile, "text/markdown")
                        }
                    ) {
                        Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Export Register")
                    }
                }

                if (registerInvoices.isEmpty()) {
                    Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                        Text("No sale records found for this selection.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else {
                    LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(registerInvoices) { inv ->
                            val invoiceData = inv.invoice
                            val invDateFormatted = remember(invoiceData.timestamp) {
                                try {
                                    val instant = Instant.ofEpochMilli(invoiceData.timestamp)
                                    DateTimeFormatter.ofPattern("dd MMM yyyy, hh:mm a")
                                        .withZone(ZoneId.systemDefault())
                                        .format(instant)
                                } catch (_: Exception) { "" }
                            }

                            val groupedCardItems = remember(inv.items) {
                                inv.items
                                    .groupBy { Triple(it.medicineName, it.batchNumber, effectiveSoldUnitLabel(it, unitByMedicineName)) }
                                    .map { (_, itemList) ->
                                        val first = itemList.first()
                                        first.copy(
                                            quantity = itemList.sumOf { it.quantity },
                                            totalPrice = itemList.sumOf { it.totalPrice }
                                        )
                                    }
                            }

                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
                            ) {
                                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text("Invoice #: ${invoiceData.invoiceNumber}", fontWeight = FontWeight.Bold)
                                        Text("₹${"%.2f".format(invoiceData.grandTotal)}", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                                    }
                                    Text("Date & Time: $invDateFormatted", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium)
                                    Text("Customer: ${invoiceData.customerName} ${if (invoiceData.customerPhone.isNotBlank()) "(${invoiceData.customerPhone})" else ""}", style = MaterialTheme.typography.bodySmall)
                                    if (invoiceData.doctorName.isNotBlank() || invoiceData.doctorRegNo.isNotBlank()) {
                                        Text("Doctor: Dr. ${invoiceData.doctorName.ifBlank { "N/A" }} | Reg #: ${invoiceData.doctorRegNo.ifBlank { "N/A" }}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Medium)
                                    }
                                    if (invoiceData.rxNumber.isNotBlank()) {
                                        Text("Rx No.: ${invoiceData.rxNumber}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Medium)
                                    }
                                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                                    groupedCardItems.forEach { item ->
                                        Text("• ${item.medicineName} (Batch: ${item.batchNumber}) — ${saleQtyText(item, unitByMedicineName)}", style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Add Expense Dialog
    if (showAddExpenseDialog) {
        AlertDialog(
            onDismissRequest = { showAddExpenseDialog = false },
            title = { Text("Log New Store Expense") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = expenseTitle,
                        onValueChange = { expenseTitle = it },
                        label = { Text("Expense Title * (e.g. Shop Rent)") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = expenseCategory,
                        onValueChange = { expenseCategory = it },
                        label = { Text("Category (Rent/Salary/Power/Misc)") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = expenseAmountText,
                        onValueChange = { expenseAmountText = it },
                        label = { Text("Amount (₹) *") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                    OutlinedTextField(
                        value = expenseNotes,
                        onValueChange = { expenseNotes = it },
                        label = { Text("Notes") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val amt = expenseAmountText.toDoubleOrNull()
                        if (expenseTitle.isBlank() || amt == null || amt <= 0) {
                            Toast.makeText(context, "Enter valid title and amount", Toast.LENGTH_SHORT).show()
                            return@Button
                        }
                        scope.launch {
                            if (!ensureWriteAccess()) return@launch
                            repository.addExpense(
                                title = expenseTitle,
                                category = expenseCategory,
                                amount = amt,
                                date = LocalDate.now().toString(),
                                notes = expenseNotes
                            )
                            showAddExpenseDialog = false
                            expenseTitle = ""
                            expenseAmountText = ""
                            Toast.makeText(context, "Expense logged!", Toast.LENGTH_SHORT).show()
                        }
                    }
                ) {
                    Text("Save Expense")
                }
            },
            dismissButton = {
                TextButton(onClick = { showAddExpenseDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

private fun effectiveSoldUnitLabel(
    item: SalesItemEntity,
    unitByMedicineName: Map<String, String>
): String = item.soldUnitLabel.ifBlank {
    unitByMedicineName[item.medicineName]?.let { unit ->
        StockUtils.saleUnitLabel(unit, item.quantity, isLoose = false)
    } ?: ""
}

private fun saleQtyText(
    item: SalesItemEntity,
    unitByMedicineName: Map<String, String>
): String {
    val label = effectiveSoldUnitLabel(item, unitByMedicineName)
    return if (label.isBlank()) "${item.quantity}" else "${item.quantity} $label"
}
