package com.btm.app.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.LockReset
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PrivacyTip
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Store
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.btm.app.BtmApp
import com.btm.app.data.CatalogAccess
import com.btm.app.data.CompanyCatalogManager
import com.btm.app.data.SubscriptionDetail
import com.btm.app.data.SubscriptionStatus
import com.btm.app.data.SupabaseManager
import com.btm.app.util.BackupHelper
import com.btm.app.util.ReminderScheduler
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onLogout: () -> Unit,
    onPrivacyClick: () -> Unit,
    onAboutClick: () -> Unit,
    onOpenPaywall: () -> Unit = {}
) {
    val context = LocalContext.current
    val app = context.applicationContext as BtmApp
    val settings = app.settings
    val repo = app.medicalRepository
    val scope = rememberCoroutineScope()

    val hour by settings.reminderHour.collectAsState(initial = 9)
    val minute by settings.reminderMinute.collectAsState(initial = 0)
    val dailySummary by settings.dailySummaryEnabled.collectAsState(initial = true)
    val notificationsOn by settings.notificationsEnabled.collectAsState(initial = true)
    val companyListEnabled by CompanyCatalogManager.enabledFlow(context).collectAsState(initial = false)
    val companyListUpdatedAt by settings.companyCatalogUpdatedAt.collectAsState(initial = 0L)
    var companyListBusy by remember { mutableStateOf(false) }
    var starterCatalogBusy by remember { mutableStateOf(false) }

    var showTimePicker by remember { mutableStateOf(false) }
    var snackbarMsg by remember { mutableStateOf<String?>(null) }
    val snackbarHostState = remember { SnackbarHostState() }

    val loggedInEmail = remember { SupabaseManager.getLoggedInEmail(context) }
    val loggedInPhone = remember { SupabaseManager.getLoggedInPhone(context) }
    val isAdmin = remember(loggedInEmail, loggedInPhone) { SupabaseManager.isAdmin(loggedInEmail, loggedInPhone) }
    var storeName by remember { mutableStateOf(SupabaseManager.getStoreName(context).orEmpty()) }
    var subStatus by remember { mutableStateOf<SubscriptionStatus?>(null) }
    var catalogAccess by remember { mutableStateOf<CatalogAccess?>(null) }
    var catalogAutoLoadAttempted by remember { mutableStateOf(false) }

    // --- SECURITY QUESTION DIALOG STATE ---
    var showUpdateSecurityDialog by remember { mutableStateOf(false) }
    var newQuestion by remember { mutableStateOf("") }
    var newAnswer by remember { mutableStateOf("") }
    var isUpdatingQa by remember { mutableStateOf(false) }

    // Admin Dashboard State
    var newStoreId by remember { mutableStateOf("") }
    var newShopName by remember { mutableStateOf("") }
    var targetUserSearch by remember { mutableStateOf("") }
    var selectedStoreId by remember { mutableStateOf("") }
    var targetDays by remember { mutableStateOf("90") }
    var isGrantingSub by remember { mutableStateOf(false) }
    var subList by remember { mutableStateOf<List<SubscriptionDetail>>(emptyList()) }
    var isLoadingSubs by remember { mutableStateOf(false) }

    // Refresh both the general status and the strict catalog entitlement.
    val refreshStatus: () -> Unit = {
        scope.launch {
            subStatus = SupabaseManager.getSubscriptionStatus(context)
            catalogAccess = SupabaseManager.getCatalogAccess(context)
        }
    }

    val reloadSubscriptions: () -> Unit = {
        if (isAdmin) {
            isLoadingSubs = true
            scope.launch {
                subList = SupabaseManager.getAllSubscriptions(context)
                isLoadingSubs = false
                subStatus = SupabaseManager.getSubscriptionStatus(context)
                catalogAccess = SupabaseManager.getCatalogAccess(context)
            }
        }
    }

    LaunchedEffect(loggedInEmail) {
        refreshStatus()
        if (isAdmin) {
            reloadSubscriptions()
        }
    }

    // Once the server unlocks the catalog, seed it locally exactly once per
    // screen session. The bundled file is immutable and creates zero cloud
    // writes; only the saved per-store overlay is pulled afterwards.
    LaunchedEffect(catalogAccess?.allowed) {
        if (catalogAccess?.allowed != true || catalogAutoLoadAttempted) return@LaunchedEffect
        catalogAutoLoadAttempted = true
        if (starterCatalogBusy || repo.getCatalogCount() > 0) return@LaunchedEffect
        starterCatalogBusy = true
        val count = BackupHelper.importCatalogFromAsset(context, repo)
        starterCatalogBusy = false
        snackbarMsg = when {
            count > 0 -> "$count catalog medicines unlocked. Stock is 0; verify MRP, batch, expiry and schedule before billing."
            else -> "Catalog could not be loaded. Use Load Starter Catalog to retry."
        }
    }

    LaunchedEffect(snackbarMsg) {
        snackbarMsg?.let {
            snackbarHostState.showSnackbar(it)
            snackbarMsg = null
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val ok = BackupHelper.exportToUri(context, repo, uri)
                snackbarMsg = if (ok) "Backup exported successfully" else "Export failed"
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val access = SupabaseManager.getCatalogAccess(context)
                catalogAccess = access
                if (!access.allowed) {
                    snackbarMsg = access.reason.ifBlank { "Catalog locked. An active plan and registered store are required." }
                    return@launch
                }
                val count = BackupHelper.importFromUri(context, repo, uri)
                snackbarMsg = if (count > 0) {
                    "Restored $count record(s). Existing rows were kept; duplicates were skipped."
                } else {
                    "Nothing to restore. Select a BTM backup JSON or a valid form_drafts.json catalog."
                }
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Settings", fontWeight = FontWeight.Bold)
                        Text("Account, reminders & backup", style = MaterialTheme.typography.labelMedium)
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back")
                    }
                }
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text("Account Session", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    ListItem(
                        headlineContent = { Text(if (loggedInEmail != null) loggedInEmail else "Store Account", fontWeight = FontWeight.Bold) },
                        supportingContent = {
                            val status = subStatus
                            // Updated Status Text Logic
                            val statusText = when {
                                isAdmin -> "🛡️ Super Admin Lifetime Access (ansarikashif328@gmail.com)"
                                status != null && (status.planType == "PRO_ACTIVE" || status.planType == "PRO_3M") -> "🟢 Pro Active (${status.daysRemaining} days left)"
                                status != null && status.planType == "TRIAL" && status.isActive -> "🟡 Trial Version (${status.daysRemaining} days left)"
                                status != null && status.planType == "SUSPENDED" -> "🔴 Account Suspended"
                                else -> "🔴 Plan Expired (Read-Only Mode)"
                            }
                            Text(statusText, style = MaterialTheme.typography.bodySmall)
                        },
                        leadingContent = { Icon(Icons.Default.Person, null, tint = MaterialTheme.colorScheme.primary) },
                        trailingContent = {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                // NAYA: Refresh Button
                                IconButton(onClick = { refreshStatus() }) {
                                    Icon(Icons.Default.Refresh, contentDescription = "Refresh Status", tint = MaterialTheme.colorScheme.primary)
                                }
                                if (loggedInEmail != null) {
                                    IconButton(onClick = {
                                        SupabaseManager.logout(context)
                                        app.switchAccount(null)
                                        onLogout()
                                    }) {
                                        Icon(Icons.AutoMirrored.Filled.Logout, "Sign Out", tint = MaterialTheme.colorScheme.error)
                                    }
                                }
                            }
                        },
                        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
                    )

                    Spacer(Modifier.height(8.dp))

                    val addrVal by settings.storeAddress.collectAsState(initial = "Kadrabad Plot, Near Mushtaq Manzil, Parbhani - 431 401")
                    val phoneVal by settings.storePhone.collectAsState(initial = "8080300941")
                    val dlVal by settings.dlNumbers.collectAsState(initial = "20-636077, 21-636078")

                    var addrText by remember(addrVal) { mutableStateOf(addrVal) }
                    var phoneText by remember(phoneVal) { mutableStateOf(phoneVal) }

                    OutlinedTextField(
                        value = storeName,
                        onValueChange = { storeName = it },
                        label = { Text("Pharmacy Store Name *") },
                        placeholder = { Text("SYED MEDICAL & GENERAL STORES") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Spacer(Modifier.height(8.dp))

                    OutlinedTextField(
                        value = addrText,
                        onValueChange = { addrText = it },
                        label = { Text("Pharmacy Store Address *") },
                        placeholder = { Text("Kadrabad Plot, Parbhani - 431 401") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Spacer(Modifier.height(8.dp))

                    OutlinedTextField(
                        value = phoneText,
                        onValueChange = { phoneText = it },
                        label = { Text("Pharmacy Contact Number *") },
                        placeholder = { Text("8080300941") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    Spacer(Modifier.height(10.dp))

                    Button(
                        onClick = {
                            SupabaseManager.saveStoreName(context, storeName)
                            scope.launch {
                                settings.setPharmacyDetails(dlVal, addrText, phoneText)
                                snackbarMsg = "Pharmacy Cash-Memo header details saved!"
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Save Pharmacy Bill Header Details")
                    }

                    Spacer(Modifier.height(8.dp))

                    OutlinedButton(
                        onClick = { showUpdateSecurityDialog = true },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.LockReset, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Update Security Question & Answer")
                    }
                }
            }

            // SUPER ADMIN IN-APP CONTROL DASHBOARD
            if (isAdmin) {
                Spacer(Modifier.height(4.dp))
                HorizontalDivider()
                Spacer(Modifier.height(4.dp))

                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.AdminPanelSettings, null, tint = MaterialTheme.colorScheme.primary)
                                Spacer(Modifier.width(8.dp))
                                Text("🛡️ Super Admin Control Dashboard", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            }
                            IconButton(onClick = reloadSubscriptions) {
                                Icon(Icons.Default.Refresh, contentDescription = "Refresh List", tint = MaterialTheme.colorScheme.primary)
                            }
                        }

                        Spacer(Modifier.height(10.dp))

                        Text("1. Create New Store ID (Merchant Code):", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(6.dp))

                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = newStoreId,
                                onValueChange = { newStoreId = it.uppercase() },
                                label = { Text("Store ID Code") },
                                placeholder = { Text("RAJU-1042") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = {
                                    newStoreId = "STORE-" + (1000..9999).random()
                                },
                                modifier = Modifier.align(Alignment.CenterVertically)
                            ) {
                                Icon(Icons.Default.AutoAwesome, contentDescription = "Generate")
                            }
                        }

                        Spacer(Modifier.height(6.dp))

                        OutlinedTextField(
                            value = newShopName,
                            onValueChange = { newShopName = it },
                            label = { Text("Initial Shop Name (Optional)") },
                            placeholder = { Text("Raju Medical") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )

                        Spacer(Modifier.height(8.dp))

                        Button(
                            onClick = {
                                if (newStoreId.isBlank()) {
                                    Toast.makeText(context, "Enter Store ID code first", Toast.LENGTH_SHORT).show()
                                    return@Button
                                }
                                scope.launch {
                                    val result = SupabaseManager.createStoreId(context, newStoreId, newShopName, "", "TRIAL")
                                    snackbarMsg = result.second
                                    if (result.first) {
                                        newStoreId = ""
                                        newShopName = ""
                                        reloadSubscriptions()
                                    }
                                }
                            },
                            enabled = newStoreId.isNotBlank(),
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Default.Store, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Create & Register Store ID", fontWeight = FontWeight.Bold)
                        }

                        Spacer(Modifier.height(14.dp))
                        HorizontalDivider()
                        Spacer(Modifier.height(12.dp))

                        Text("2. Manage Merchant Stores & Access Status:", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(6.dp))

                        OutlinedTextField(
                            value = targetUserSearch,
                            onValueChange = { targetUserSearch = it },
                            label = { Text("Search Store ID, Shop Name, Phone...") },
                            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )

                        Spacer(Modifier.height(8.dp))

                        val filteredList = subList.filter { item ->
                            if (targetUserSearch.isBlank()) true
                            else item.username.contains(targetUserSearch, ignoreCase = true) || item.shopName.contains(targetUserSearch, ignoreCase = true)
                        }

                        if (filteredList.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                filteredList.forEach { detail ->
                                    val isActive = detail.status == "active" || detail.status == "PRO_ACTIVE"
                                    Surface(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { selectedStoreId = detail.username },
                                        shape = RoundedCornerShape(8.dp),
                                        color = if (selectedStoreId == detail.username) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(10.dp),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text("ID: ${detail.username}", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodySmall)
                                                if (detail.shopName.isNotBlank()) {
                                                    Text("Shop: ${detail.shopName}", style = MaterialTheme.typography.labelSmall)
                                                }
                                                Text(
                                                    if (isActive) "🟢 Active (${detail.daysRemaining} days left)" else "🔴 State: ${detail.status.uppercase()}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = if (isActive) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                                                )
                                            }
                                            TextButton(
                                                onClick = { selectedStoreId = detail.username },
                                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                                            ) {
                                                Text("Select", style = MaterialTheme.typography.labelSmall)
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        Spacer(Modifier.height(10.dp))

                        OutlinedTextField(
                            value = selectedStoreId,
                            onValueChange = { selectedStoreId = it.uppercase() },
                            label = { Text("Selected Store ID") },
                            placeholder = { Text("RAJU-1042") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )

                        Spacer(Modifier.height(8.dp))

                        Text("Activate Pro Duration:", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(
                                selected = targetDays == "30",
                                onClick = { targetDays = "30" },
                                label = { Text("30 Days") },
                                modifier = Modifier.weight(1f)
                            )
                            FilterChip(
                                selected = targetDays == "90",
                                onClick = { targetDays = "90" },
                                label = { Text("90 Days") },
                                modifier = Modifier.weight(1f)
                            )
                            FilterChip(
                                selected = targetDays == "365",
                                onClick = { targetDays = "365" },
                                label = { Text("1 Year") },
                                modifier = Modifier.weight(1f)
                            )
                        }

                        Spacer(Modifier.height(8.dp))

                        Button(
                            onClick = {
                                val cleanUser = selectedStoreId.trim()
                                val days = targetDays.toIntOrNull() ?: 90
                                if (cleanUser.isBlank()) {
                                    Toast.makeText(context, "Select or enter Store ID first", Toast.LENGTH_SHORT).show()
                                    return@Button
                                }
                                isGrantingSub = true
                                scope.launch {
                                    val result = SupabaseManager.grantSubscription(context, cleanUser, days)
                                    isGrantingSub = false
                                    snackbarMsg = result.second
                                    if (result.first) {
                                        selectedStoreId = ""
                                        reloadSubscriptions() // This now also refreshes subStatus
                                    }
                                }
                            },
                            enabled = !isGrantingSub && selectedStoreId.isNotBlank(),
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Default.Key, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Activate Pro Plan ($targetDays Days)", fontWeight = FontWeight.Bold)
                        }

                        Spacer(Modifier.height(8.dp))

                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    val cleanUser = selectedStoreId.trim()
                                    if (cleanUser.isBlank()) {
                                        Toast.makeText(context, "Select Store ID first", Toast.LENGTH_SHORT).show()
                                        return@OutlinedButton
                                    }
                                    isGrantingSub = true
                                    scope.launch {
                                        val result = SupabaseManager.setSubscriptionAccess(context, cleanUser, false)
                                        isGrantingSub = false
                                        snackbarMsg = result.second
                                        if (result.first) {
                                            selectedStoreId = ""
                                            reloadSubscriptions()
                                        }
                                    }
                                },
                                enabled = !isGrantingSub && selectedStoreId.isNotBlank(),
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text("Suspend")
                            }

                            TextButton(
                                onClick = {
                                    val cleanUser = selectedStoreId.trim()
                                    if (cleanUser.isBlank()) {
                                        Toast.makeText(context, "Select Store ID first", Toast.LENGTH_SHORT).show()
                                        return@TextButton
                                    }
                                    isGrantingSub = true
                                    scope.launch {
                                        val result = SupabaseManager.setSubscriptionAccess(context, cleanUser, true)
                                        isGrantingSub = false
                                        snackbarMsg = result.second
                                        if (result.first) {
                                            selectedStoreId = ""
                                            reloadSubscriptions()
                                        }
                                    }
                                },
                                enabled = !isGrantingSub && selectedStoreId.isNotBlank(),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Restore")
                            }
                        }

                        Spacer(Modifier.height(10.dp))

                        OutlinedButton(
                            onClick = {
                                SupabaseManager.clearDeviceAccountsRegistry(context)
                                Toast.makeText(context, "Device registry cleared for fresh start!", Toast.LENGTH_LONG).show()
                            },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)
                        ) {
                            Icon(Icons.Default.DeleteSweep, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Clear Device Accounts Registry (Fresh Start)")
                        }
                    }
                }
            }

            Spacer(Modifier.height(4.dp))
            HorizontalDivider()
            Spacer(Modifier.height(4.dp))

            Text("Reminders", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
            ) {
                ListItem(
                    headlineContent = { Text("Daily reminder time", fontWeight = FontWeight.SemiBold) },
                    supportingContent = {
                        Text(
                            LocalTime.of(hour, minute)
                                .format(DateTimeFormatter.ofPattern("h:mm a"))
                        )
                    },
                    trailingContent = {
                        TextButton(onClick = { showTimePicker = true }) { Text("Change") }
                    },
                    colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
                )
            }

            Spacer(Modifier.height(4.dp))
            HorizontalDivider()
            Spacer(Modifier.height(4.dp))

            Text("Notifications", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
            ) {
                Column {
                    ListItem(
                        headlineContent = { Text("Enable notifications") },
                        supportingContent = {
                            Text("Required for low stock alerts & medicine expiry notifications.")
                        },
                        trailingContent = {
                            Switch(
                                checked = notificationsOn,
                                onCheckedChange = { enabled ->
                                    scope.launch {
                                        settings.setNotificationsEnabled(enabled)
                                    }
                                }
                            )
                        },
                        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
                    )
                    HorizontalDivider()
                    ListItem(
                        headlineContent = { Text("Daily summary") },
                        supportingContent = { Text("Morning overview of inventory and sales status") },
                        trailingContent = {
                            Switch(
                                checked = dailySummary,
                                onCheckedChange = { enabled ->
                                    scope.launch {
                                        settings.setDailySummaryEnabled(enabled)
                                        ReminderScheduler.scheduleDailySummary(context, settings)
                                    }
                                }
                            )
                        },
                        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
                    )
                }
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                TextButton(onClick = {
                    val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                        data = Uri.parse("package:${context.packageName}")
                    }
                    context.startActivity(intent)
                }) {
                    Text("Allow exact alarms (recommended)")
                }
            }

            TextButton(onClick = {
                val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.parse("package:${context.packageName}")
                }
                context.startActivity(intent)
            }) {
                Text("Open app notification settings")
            }

            Spacer(Modifier.height(4.dp))
            HorizontalDivider()
            Spacer(Modifier.height(4.dp))

            Text("Package Scan", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
            ) {
                Column(Modifier.padding(12.dp)) {
                    ListItem(
                        headlineContent = { Text("Use company name list", fontWeight = FontWeight.SemiBold) },
                        supportingContent = {
                            Text(
                                "Optional. Downloads only company names from Supabase to improve package-label reading. No medicine data is uploaded."
                            )
                        },
                        trailingContent = {
                            Switch(
                                checked = companyListEnabled,
                                enabled = !companyListBusy,
                                onCheckedChange = { enabled ->
                                    scope.launch {
                                        CompanyCatalogManager.setEnabled(context, enabled)
                                        if (enabled && companyListUpdatedAt == 0L) {
                                            companyListBusy = true
                                            val result = CompanyCatalogManager.refresh(context)
                                            companyListBusy = false
                                            Toast.makeText(context, result.message, Toast.LENGTH_LONG).show()
                                        }
                                    }
                                }
                            )
                        },
                        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
                    )
                    val lastDownloaded = if (companyListUpdatedAt > 0L) {
                        Instant.ofEpochMilli(companyListUpdatedAt)
                            .atZone(ZoneId.systemDefault())
                            .toLocalDateTime()
                            .format(DateTimeFormatter.ofPattern("dd MMM yyyy, hh:mm a"))
                    } else {
                        "Never"
                    }
                    Text(
                        "Last downloaded: $lastDownloaded",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                companyListBusy = true
                                val result = CompanyCatalogManager.refresh(context)
                                companyListBusy = false
                                Toast.makeText(context, result.message, Toast.LENGTH_LONG).show()
                            }
                        },
                        enabled = !companyListBusy
                    ) {
                        Text(if (companyListBusy) "Refreshing..." else "Refresh company list")
                    }
                }
            }

            Spacer(Modifier.height(4.dp))
            HorizontalDivider()
            Spacer(Modifier.height(4.dp))

            Text("Backup & Sync", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            val catalogAllowed = catalogAccess?.allowed == true
            Text(
                if (catalogAllowed) {
                    "Catalog unlocked. The 3000-item catalog is bundled in the app and stays local; only per-store stock is synced. " +
                        "Stock starts at 0 and is asked on the first sale. Verify MRP, batch, expiry and schedule before billing."
                } else {
                    "Catalog locked — a registered store with an active, unexpired plan is required. " +
                        (catalogAccess?.reason ?: "Checking server status...")
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (catalogAllowed) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error
            )
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        exportLauncher.launch("btm_backup_${System.currentTimeMillis()}.json")
                    },
                    shape = RoundedCornerShape(12.dp)
                ) { Text("Export JSON") }
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            val access = SupabaseManager.getCatalogAccess(context)
                            catalogAccess = access
                            if (access.allowed) {
                                importLauncher.launch(arrayOf("application/json", "text/*"))
                            } else {
                                snackbarMsg = access.reason.ifBlank { "Catalog locked." }
                            }
                        }
                    },
                    enabled = catalogAllowed && !starterCatalogBusy,
                    shape = RoundedCornerShape(12.dp)
                ) { Text("Import Catalog") }
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            val access = SupabaseManager.getCatalogAccess(context)
                            catalogAccess = access
                            if (!access.allowed) {
                                snackbarMsg = access.reason.ifBlank { "Catalog locked." }
                                return@launch
                            }
                            starterCatalogBusy = true
                            val count = BackupHelper.importCatalogFromAsset(context, repo)
                            starterCatalogBusy = false
                            snackbarMsg = when {
                                count > 0 -> "$count medicines loaded. Stock is 0; verify MRP, batch, expiry and schedule before billing."
                                count == 0 -> "All starter catalog medicines are already in Inventory."
                                else -> "Could not load the starter catalog."
                            }
                        }
                    },
                    enabled = catalogAllowed && !starterCatalogBusy,
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text(if (starterCatalogBusy) "Loading..." else "Load Starter Catalog")
                }
            }

            Spacer(Modifier.height(4.dp))
            HorizontalDivider()
            Spacer(Modifier.height(4.dp))

            Text("Information", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
            ) {
                Column {
                    ListItem(
                        headlineContent = { Text("Privacy Policy") },
                        leadingContent = { Icon(Icons.Default.PrivacyTip, null) },
                        modifier = Modifier.clickable { onPrivacyClick() },
                        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
                    )
                    HorizontalDivider()
                    ListItem(
                        headlineContent = { Text("About BTM") },
                        leadingContent = { Icon(Icons.Default.Info, null) },
                        modifier = Modifier.clickable { onAboutClick() },
                        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)
                    )
                }
            }

            Spacer(Modifier.height(4.dp))
            HorizontalDivider()
            Spacer(Modifier.height(4.dp))

            Text("Give Suggestion / Feedback", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            var suggestionText by remember { mutableStateOf("") }
            OutlinedTextField(
                value = suggestionText,
                onValueChange = { suggestionText = it },
                label = { Text("How can we improve this app?") },
                modifier = Modifier.fillMaxWidth(),
                maxLines = 3
            )
            Button(
                onClick = {
                    if (suggestionText.isNotBlank()) {
                        SupabaseManager.submitSuggestion(suggestionText)
                        suggestionText = ""
                        snackbarMsg = "Thank you for your feedback!"
                    }
                },
                shape = RoundedCornerShape(12.dp)
            ) {
                Text("Submit Feedback")
            }

            Spacer(Modifier.height(16.dp))
            Text(
                "BTM v3.0 Pro • POS Billing & Inventory Tool",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(Modifier.height(88.dp))
        }
    }

    if (showTimePicker) {
        TimePickerDialog(
            initialHour = hour,
            initialMinute = minute,
            onDismiss = { showTimePicker = false },
            onConfirm = { h, m ->
                scope.launch {
                    settings.setReminderTime(h, m)
                }
                showTimePicker = false
            }
        )
    }

    // UPDATE SECURITY Q/A DIALOG
    if (showUpdateSecurityDialog) {
        AlertDialog(
            onDismissRequest = { if (!isUpdatingQa) showUpdateSecurityDialog = false },
            title = { Text("Update Security Q/A") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Note: You can only change this 3 times a month.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)

                    OutlinedTextField(
                        value = newQuestion,
                        onValueChange = { newQuestion = it },
                        label = { Text("New Security Question") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !isUpdatingQa
                    )

                    OutlinedTextField(
                        value = newAnswer,
                        onValueChange = { newAnswer = it },
                        label = { Text("New Answer *") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !isUpdatingQa
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (newQuestion.isBlank() || newAnswer.isBlank()) {
                            Toast.makeText(context, "Question and answer cannot be empty", Toast.LENGTH_SHORT).show()
                            return@Button
                        }
                        val targetEmail = loggedInEmail ?: return@Button

                        isUpdatingQa = true
                        scope.launch {
                            val res = SupabaseManager.updateSecurityQuestion(context, targetEmail, newQuestion, newAnswer)
                            isUpdatingQa = false
                            Toast.makeText(context, res.second, Toast.LENGTH_LONG).show()
                            if (res.first) {
                                showUpdateSecurityDialog = false
                                newQuestion = ""
                                newAnswer = ""
                            }
                        }
                    },
                    enabled = !isUpdatingQa
                ) {
                    if (isUpdatingQa) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), color = MaterialTheme.colorScheme.onPrimary)
                    } else {
                        Text("Update")
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { showUpdateSecurityDialog = false }, enabled = !isUpdatingQa) {
                    Text("Cancel")
                }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimePickerDialog(
    initialHour: Int,
    initialMinute: Int,
    onDismiss: () -> Unit,
    onConfirm: (Int, Int) -> Unit
) {
    val state = rememberTimePickerState(initialHour = initialHour, initialMinute = initialMinute, is24Hour = false)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Reminder time") },
        text = {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                TimePicker(state = state)
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(state.hour, state.minute) }) { Text("OK") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}