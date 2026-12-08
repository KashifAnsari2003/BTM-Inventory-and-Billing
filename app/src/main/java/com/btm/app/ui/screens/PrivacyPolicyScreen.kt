package com.btm.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PrivacyPolicyScreen(onBack: () -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Privacy Policy") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                "BTM Privacy Policy",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )

            Text(
                "BTM is a professional sales follow-up and reminder tool designed to help sellers track merchant qualification targets.",
                style = MaterialTheme.typography.bodyMedium
            )

            Section("No Live Data Access", 
                "BTM does NOT access your account directly. It does not receive live transaction data from any external payment provider.")

            Section("Subscription & Account Phone ID",
                "Your phone number serves as your unique Account ID to grant your 7-Day Free Trial and manage your 3-Month Subscription Plan. Subscription status and plan expiry dates are saved securely on Supabase servers.")

            Section("Voice Input Processing (Microphone)",
                "When using Voice Input dictation to enter shop names or notes, speech recognition is handled locally on your device by the Android operating system. BTM does NOT record, save, store, or transmit your audio files or voice recordings to any server.")

            Section("UPI & Payment Privacy",
                "All subscription payments are conducted externally via third-party UPI applications (PhonePe, Google Pay, Paytm). BTM does NOT process or store bank account details, credit card numbers, or UPI PINs.")

            Section("Cloud Synchronization & Backup", 
                "To ensure you never lose your tracking records and can access your account across multiple devices using your phone number, your entered records are securely backed up and synchronized with a private cloud database powered by Supabase.")

            Section("Data Security", 
                "We do NOT collect or store passwords, banking credentials, or sensitive financial info. User data is strictly protected using cryptographic PIN hashing.")

            Section("Local & Cloud Storage", 
                "Information you enter (Shop Name, Phone no, Activation dates, Payment Count, Notes) is saved locally on your device for offline use and synchronized to secure cloud servers automatically when an internet connection is available.")

            Spacer(Modifier.height(24.dp))
            Text("Version 3.0 Pro", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun Section(title: String, content: String) {
    Column {
        Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(4.dp))
        Text(content, style = MaterialTheme.typography.bodyMedium)
    }
}
