package com.btm.app.ui.screens

import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.btm.app.data.SupabaseManager
import com.btm.app.data.SubscriptionDetail
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AdminDashboardScreen(onBack: () -> Unit, onLogout: () -> Unit = onBack) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var storeId by remember { mutableStateOf("") }
    var shopName by remember { mutableStateOf("") }
    var mobile by remember { mutableStateOf("") }
    var days by remember { mutableStateOf("30") }
    var stores by remember { mutableStateOf<List<SubscriptionDetail>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }

    fun refresh() {
        scope.launch { stores = SupabaseManager.getAllSubscriptions(context) }
    }
    LaunchedEffect(Unit) { refresh() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Column { Text("Admin Dashboard", fontWeight = FontWeight.Bold); Text("Store IDs & paid access", style = MaterialTheme.typography.labelMedium) } },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    TextButton(onClick = { refresh() }) { Text("Refresh") }
                    IconButton(onClick = onLogout) { Icon(Icons.AutoMirrored.Filled.Logout, "Sign out") }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Create Store ID", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text("Create this before giving a customer access to sign up.", style = MaterialTheme.typography.bodySmall)
                        OutlinedTextField(storeId, { storeId = it.uppercase() }, label = { Text("Store ID") }, placeholder = { Text("e.g. RAJU-1042") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(shopName, { shopName = it }, label = { Text("Shop name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(mobile, { mobile = it }, label = { Text("Mobile / WhatsApp") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        Button(
                            enabled = !loading && storeId.isNotBlank(),
                            onClick = {
                                loading = true
                                scope.launch {
                                    val result = SupabaseManager.createStoreId(context, storeId, shopName, mobile)
                                    loading = false
                                    Toast.makeText(context, result.second, Toast.LENGTH_LONG).show()
                                    if (result.first) { storeId = ""; shopName = ""; mobile = ""; refresh() }
                                }
                            }, modifier = Modifier.fillMaxWidth()
                        ) { Text("Create 7-Day Trial Store ID") }
                    }
                }
            }
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Activate or extend plan", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        OutlinedTextField(storeId, { storeId = it.uppercase() }, label = { Text("Store ID") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(days, { days = it.filter(Char::isDigit) }, label = { Text("Plan days") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        Button(
                            enabled = !loading && storeId.isNotBlank() && days.isNotBlank(),
                            onClick = {
                                loading = true
                                scope.launch {
                                    val result = SupabaseManager.grantSubscription(context, storeId, days.toIntOrNull() ?: 30)
                                    loading = false
                                    Toast.makeText(context, result.second, Toast.LENGTH_LONG).show()
                                    if (result.first) refresh()
                                }
                            }, modifier = Modifier.fillMaxWidth()
                        ) { Text("Activate / Extend") }
                    }
                }
            }
            item { Text("All Store IDs (${stores.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
            items(stores, key = { it.username }) { store ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp)) {
                        Text(store.username, fontWeight = FontWeight.Bold)
                        Text(listOf(store.shopName, store.mobileNumber).filter { it.isNotBlank() }.joinToString(" • ").ifBlank { "No shop details yet" }, style = MaterialTheme.typography.bodySmall)
                        Text("${store.status.uppercase()} • ${store.daysRemaining} day(s) remaining", style = MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = {
                                scope.launch {
                                    val result = SupabaseManager.grantSubscription(context, store.username, 30)
                                    Toast.makeText(context, result.second, Toast.LENGTH_LONG).show(); if (result.first) refresh()
                                }
                            }) { Text("+30 days") }
                            TextButton(onClick = {
                                scope.launch {
                                    val result = SupabaseManager.setSubscriptionAccess(context, store.username, store.status.lowercase() == "suspended")
                                    Toast.makeText(context, result.second, Toast.LENGTH_LONG).show(); if (result.first) refresh()
                                }
                            }) { Text(if (store.status.lowercase() == "suspended") "Restore" else "Suspend") }
                        }
                    }
                }
            }
        }
    }
}
