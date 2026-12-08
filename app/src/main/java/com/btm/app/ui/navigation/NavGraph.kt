package com.btm.app.ui.navigation

import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import com.btm.app.BtmApp
import com.btm.app.data.CompanyCatalogManager
import com.btm.app.data.MedicalRepository
import com.btm.app.data.SupabaseManager
import com.btm.app.ui.screens.AboutScreen
import com.btm.app.ui.screens.AdminDashboardScreen
import com.btm.app.ui.screens.BillImportScreen
import com.btm.app.ui.screens.DashboardScreen
import com.btm.app.ui.screens.InventoryScreen
import com.btm.app.ui.screens.LoginScreen
import com.btm.app.ui.screens.PaywallScreen
import com.btm.app.ui.screens.PosBillingScreen
import com.btm.app.ui.components.WriteAccessGate
import com.btm.app.ui.screens.PrivacyPolicyScreen
import com.btm.app.ui.screens.ReportsScreen
import com.btm.app.ui.screens.SettingsScreen
import com.btm.app.ui.screens.UdharKhataScreen
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

sealed class Screen(val route: String) {
    object Login : Screen("login")
    object Dashboard : Screen("dashboard")
    object PosBilling : Screen("pos_billing")
    object Inventory : Screen("inventory")
    object BillImport : Screen("bill_import")
    object Reports : Screen("reports")
    object Settings : Screen("settings")
    object Subscription : Screen("subscription")
    object Admin : Screen("admin")
    object PrivacyPolicy : Screen("privacy_policy")
    object About : Screen("about")
    object UdharKhata : Screen("udhar_khata")
}

@Composable
fun AppNavHost(navController: NavHostController) {
    val context = LocalContext.current
    val app = context.applicationContext as BtmApp

    // Read the Compose state so an account switch recomposes this host. Reading only
    // SharedPreferences here left the old repository captured in the nav graph, which
    // let the previous store's inventory appear after signing in as another store.
    val activeAccount = app.activeAccountEmail
    val medRepo = app.medicalRepository
    val loggedInEmail = SupabaseManager.getLoggedInEmail(context)
    val loggedInPhone = SupabaseManager.getLoggedInPhone(context)
    val isLoggedIn = SupabaseManager.isLoggedIn(context)
    val isAdmin = SupabaseManager.isAdmin(loggedInEmail, loggedInPhone)

    // Re-key the graph when the active account changes so screens never keep a stale repository.
    val accountKey = (activeAccount ?: SupabaseManager.getLoggedInAccountIdentifier(context))
        ?.trim()
        ?.uppercase()
        ?: "signed_out"
    key(accountKey) {
        NavGraph(navController = navController, medRepo = medRepo, isLoggedIn = isLoggedIn, isAdmin = isAdmin)
    }
}

@Composable
fun NavGraph(
    navController: NavHostController,
    medRepo: MedicalRepository,
    isLoggedIn: Boolean,
    isAdmin: Boolean = false
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showCompanyPrompt by remember { mutableStateOf(false) }
    var promptAccount by remember { mutableStateOf<String?>(null) }
    var promptBusy by remember { mutableStateOf(false) }

    fun maybeShowCompanyPrompt() {
        if (showCompanyPrompt || isAdmin) return
        val account = SupabaseManager.getLoggedInAccountIdentifier(context)
        if (account.isNullOrBlank()) return
        scope.launch {
            if (CompanyCatalogManager.enabledFlow(context).first()) {
                CompanyCatalogManager.markPromptDone(context, account)
                return@launch
            }
            if (!CompanyCatalogManager.isPromptDone(context, account)) {
                promptAccount = account
                showCompanyPrompt = true
            }
        }
    }

    LaunchedEffect(Unit) { maybeShowCompanyPrompt() }

    NavHost(
        navController = navController,
        startDestination = when { !isLoggedIn -> Screen.Login.route; isAdmin -> Screen.Admin.route; else -> Screen.Dashboard.route }
    ) {
        composable(Screen.Login.route) {
            LoginScreen(
                onLoginSuccess = {
                    val destination = if (SupabaseManager.isAdmin(
                            SupabaseManager.getLoggedInEmail(context),
                            SupabaseManager.getLoggedInPhone(context)
                        )) Screen.Admin.route else Screen.Dashboard.route
                    navController.navigate(destination) {
                        popUpTo(Screen.Login.route) { inclusive = true }
                    }
                    maybeShowCompanyPrompt()
                }
            )
        }
        composable(Screen.Dashboard.route) {
            DashboardScreen(
                onOpenPos = { navController.navigate(Screen.PosBilling.route) },
                onOpenInventory = { navController.navigate(Screen.Inventory.route) },
                onOpenReports = { navController.navigate(Screen.Reports.route) },
                onOpenSettings = { navController.navigate(Screen.Settings.route) },
                onOpenPaywall = { navController.navigate(Screen.Subscription.route) },
                onOpenUdharKhata = { navController.navigate(Screen.UdharKhata.route) }
            )
        }
        composable(Screen.UdharKhata.route) {
            WriteAccessGate(onRenew = { navController.navigate(Screen.Subscription.route) }) {
                UdharKhataScreen(
                    repository = medRepo,
                    onBack = { navController.popBackStack() }
                )
            }
        }
        composable(Screen.PosBilling.route) {
            WriteAccessGate(onRenew = { navController.navigate(Screen.Subscription.route) }) {
                PosBillingScreen(
                    repository = medRepo,
                    onBack = { navController.popBackStack() }
                )
            }
        }
        composable(Screen.Inventory.route) {
            WriteAccessGate(onRenew = { navController.navigate(Screen.Subscription.route) }) {
                InventoryScreen(
                    repository = medRepo,
                    onBack = { navController.popBackStack() },
                    onOpenBillImport = { navController.navigate(Screen.BillImport.route) }
                )
            }
        }
        composable(Screen.BillImport.route) {
            WriteAccessGate(onRenew = { navController.navigate(Screen.Subscription.route) }) {
                BillImportScreen(
                    repository = medRepo,
                    onBack = { navController.popBackStack() }
                )
            }
        }
        composable(Screen.Reports.route) {
            ReportsScreen(
                repository = medRepo,
                onBack = { navController.popBackStack() }
            )
        }
        composable(Screen.Subscription.route) {
            PaywallScreen(
                onBack = { navController.popBackStack() }
            )
        }
        composable(Screen.Settings.route) {
            SettingsScreen(
                onBack = { navController.popBackStack() },
                onLogout = {
                    navController.navigate(Screen.Login.route) {
                        popUpTo(Screen.Dashboard.route) { inclusive = true }
                    }
                },
                onPrivacyClick = { navController.navigate(Screen.PrivacyPolicy.route) },
                onAboutClick = { navController.navigate(Screen.About.route) },
                onOpenPaywall = { navController.navigate(Screen.Subscription.route) }
            )
        }
        composable(Screen.Admin.route) {
            AdminDashboardScreen(
                onBack = { navController.popBackStack() },
                onLogout = {
                SupabaseManager.logout(context)
                navController.navigate(Screen.Login.route) {
                    popUpTo(Screen.Admin.route) { inclusive = true }
                }
                }
            )
        }
        composable(Screen.PrivacyPolicy.route) {
            PrivacyPolicyScreen(onBack = { navController.popBackStack() })
        }
        composable(Screen.About.route) {
            AboutScreen(onBack = { navController.popBackStack() })
        }
    }

    if (showCompanyPrompt) {
        CompanyCatalogPromptDialog(
            busy = promptBusy,
            onEnable = {
                val account = promptAccount.orEmpty()
                promptBusy = true
                scope.launch {
                    CompanyCatalogManager.markPromptDone(context, account)
                    CompanyCatalogManager.setEnabled(context, true)
                    val result = CompanyCatalogManager.refresh(context)
                    promptBusy = false
                    showCompanyPrompt = false
                    Toast.makeText(context, result.message, Toast.LENGTH_LONG).show()
                }
            },
            onSkip = {
                val account = promptAccount.orEmpty()
                scope.launch {
                    CompanyCatalogManager.markPromptDone(context, account)
                    showCompanyPrompt = false
                }
            }
        )
    }
}

@Composable
private fun CompanyCatalogPromptDialog(
    busy: Boolean,
    onEnable: () -> Unit,
    onSkip: () -> Unit
) {
    AlertDialog(
        onDismissRequest = { if (!busy) onSkip() },
        title = { Text("Improve package label reading?") },
        text = {
            Column {
                Text(
                    "Download a small company-name list from Supabase. It is optional and OFF by default."
                )
                Text(
                    "Only company names are used. No medicines, prices, stock, batches, or customer data."
                )
                if (busy) {
                    LinearProgressIndicator()
                }
            }
        },
        confirmButton = {
            Button(onClick = onEnable, enabled = !busy) {
                Text(if (busy) "Downloading..." else "Enable & download")
            }
        },
        dismissButton = {
            OutlinedButton(onClick = onSkip, enabled = !busy) {
                Text("No thanks")
            }
        }
    )
}
