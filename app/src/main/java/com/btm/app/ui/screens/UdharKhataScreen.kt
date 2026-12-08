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
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.CreditCard
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.btm.app.data.MedicalRepository
import com.btm.app.data.SalesInvoiceEntity
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UdharKhataScreen(
    repository: MedicalRepository,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val allInvoices by repository.getAllSalesInvoicesFlow().collectAsState(initial = emptyList())
    val pendingInvoices = remember(allInvoices) {
        allInvoices.filter { it.invoice.isPending }
    }

    var searchQuery by remember { mutableStateOf("") }
    var invoiceForPayment by remember { mutableStateOf<SalesInvoiceEntity?>(null) }
    var paymentAmountText by remember { mutableStateOf("") }

    val filteredList = remember(pendingInvoices, searchQuery) {
        if (searchQuery.isBlank()) pendingInvoices
        else pendingInvoices.filter { invWithItems ->
            val inv = invWithItems.invoice
            inv.customerName.contains(searchQuery, ignoreCase = true) ||
                    inv.customerPhone.contains(searchQuery, ignoreCase = true) ||
                    inv.invoiceNumber.contains(searchQuery, ignoreCase = true)
        }
    }

    val totalPendingBalance = remember(pendingInvoices) {
        pendingInvoices.sumOf { (it.invoice.grandTotal - it.invoice.amountPaid).coerceAtLeast(0.0) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Udhar Khata Register", fontWeight = FontWeight.Bold)
                        Text(
                            "Total Dues: ₹${"%.2f".format(totalPendingBalance)} (${pendingInvoices.size} Pending)",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                label = { Text("Search by Customer Name, Phone, Invoice #") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            if (filteredList.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        if (pendingInvoices.isEmpty()) "No pending Udhar records. All customer dues are cleared! 🎉"
                        else "No matching customer found.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(filteredList) { invWithItems ->
                        val inv = invWithItems.invoice
                        val balance = (inv.grandTotal - inv.amountPaid).coerceAtLeast(0.0)
                        val invDateStr = remember(inv.timestamp) {
                            try {
                                val instant = Instant.ofEpochMilli(inv.timestamp)
                                DateTimeFormatter.ofPattern("dd MMM yyyy, hh:mm a")
                                    .withZone(ZoneId.systemDefault())
                                    .format(instant)
                            } catch (_: Exception) { "" }
                        }

                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    invoiceForPayment = inv
                                    paymentAmountText = "${"%.2f".format(balance)}"
                                },
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.25f)
                            )
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            if (inv.customerName.isNotBlank()) inv.customerName else "Walk-in Customer",
                                            fontWeight = FontWeight.Bold,
                                            style = MaterialTheme.typography.titleMedium,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        if (inv.customerPhone.isNotBlank()) {
                                            Text(
                                                "Phone: ${inv.customerPhone}",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        Text(
                                            "Invoice #${inv.invoiceNumber} • $invDateStr",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }

                                    Column(horizontalAlignment = Alignment.End) {
                                        Text(
                                            "Total: ₹${"%.2f".format(inv.grandTotal)}",
                                            style = MaterialTheme.typography.bodySmall
                                        )
                                        Text(
                                            "Due: ₹${"%.2f".format(balance)}",
                                            fontWeight = FontWeight.Bold,
                                            style = MaterialTheme.typography.titleMedium,
                                            color = MaterialTheme.colorScheme.error
                                        )
                                    }
                                }

                                HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Button(
                                        onClick = {
                                            invoiceForPayment = inv
                                            paymentAmountText = "${"%.2f".format(balance)}"
                                        },
                                        shape = RoundedCornerShape(8.dp)
                                    ) {
                                        Icon(Icons.Default.CreditCard, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Receive Payment")
                                    }

                                    if (inv.customerPhone.isNotBlank()) {
                                        IconButton(
                                            onClick = {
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
                                            Icon(
                                                Icons.AutoMirrored.Filled.Send,
                                                contentDescription = "WhatsApp Reminder",
                                                tint = MaterialTheme.colorScheme.error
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
    }

    invoiceForPayment?.let { invoice ->
        val balance = (invoice.grandTotal - invoice.amountPaid).coerceAtLeast(0.0)
        AlertDialog(
            onDismissRequest = { invoiceForPayment = null },
            title = { Text("Receive Udhar Payment") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("${invoice.customerName} • Bill #${invoice.invoiceNumber}")
                    Text("Total Bill: ₹${"%.2f".format(invoice.grandTotal)}  |  Already Paid: ₹${"%.2f".format(invoice.amountPaid)}")
                    Text(
                        "Current Pending Balance: ₹${"%.2f".format(balance)}",
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.error
                    )
                    OutlinedTextField(
                        value = paymentAmountText,
                        onValueChange = { paymentAmountText = it.filter { ch -> ch.isDigit() || ch == '.' } },
                        label = { Text("Amount Received (₹) *") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    val amount = paymentAmountText.toDoubleOrNull()
                    scope.launch {
                        if (amount == null || !repository.recordInvoicePayment(invoice, amount, "Cash / UPI")) {
                            Toast.makeText(context, "Enter an amount above zero, up to the balance", Toast.LENGTH_LONG).show()
                        } else {
                            invoiceForPayment = null
                            Toast.makeText(context, "Payment recorded successfully!", Toast.LENGTH_SHORT).show()
                        }
                    }
                }) { Text("Save Payment") }
            },
            dismissButton = { TextButton(onClick = { invoiceForPayment = null }) { Text("Cancel") } }
        )
    }
}
