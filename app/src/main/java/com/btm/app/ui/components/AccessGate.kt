package com.btm.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.btm.app.data.SupabaseManager
import com.btm.app.data.SubscriptionStatus

@Composable
fun WriteAccessGate(onRenew: () -> Unit, content: @Composable () -> Unit) {
    val context = LocalContext.current
    var status by remember { mutableStateOf<SubscriptionStatus?>(null) }
    LaunchedEffect(Unit) { status = SupabaseManager.getSubscriptionStatus(context) }
    when {
        status == null -> Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) { CircularProgressIndicator() }
        status!!.isActive -> content()
        else -> Column(
            modifier = Modifier.fillMaxSize().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text("Account is read-only", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Text("Your trial or paid plan has ended. Existing reports remain available, but billing and stock changes are locked.")
            Spacer(Modifier.height(20.dp))
            Button(onClick = onRenew) { Text("Contact Admin to Activate") }
        }
    }
}
