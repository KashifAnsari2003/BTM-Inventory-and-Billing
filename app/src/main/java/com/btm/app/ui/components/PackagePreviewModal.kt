package com.btm.app.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.btm.app.util.FieldConfidence
import com.btm.app.util.PackageScanResult

@Composable
fun PackagePreviewModal(
    result: PackageScanResult,
    editOnly: Boolean = false,
    glareWarning: Boolean,
    activeField: String?,
    onActiveField: (String?) -> Unit,
    onFieldChanged: (String, String) -> Unit,
    onApply: () -> Unit,
    onScanBack: () -> Unit,
    onRetake: () -> Unit,
    onGallery: () -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(0.96f).wrapContentHeight(),
            shape = RoundedCornerShape(16.dp),
            tonalElevation = 6.dp
        ) {
            Column(Modifier.padding(16.dp)) {
                Text(
                    if (editOnly) "Review batch label" else "Review package label",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    if (editOnly) {
                        "Only batch, expiry and MRP are applied to the selected catalog batch. Nothing is saved until you confirm the batch edit."
                    } else {
                        "Check every field before applying. Nothing is saved yet."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (glareWarning) {
                    Spacer(Modifier.height(8.dp))
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Text(
                            "⚠ Glare detected on the photo. Retake if the text looks washed out.",
                            modifier = Modifier.padding(10.dp),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                }

                Spacer(Modifier.height(12.dp))
                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (!editOnly) {
                        SuggestionField(
                            label = "Medicine / Product Name",
                            fieldKey = "name",
                            value = result.name?.value.orEmpty(),
                            confidence = result.name?.confidence,
                            active = activeField == "name",
                            onActive = onActiveField,
                            onValue = { onFieldChanged("name", it) }
                        )
                        SuggestionField(
                            label = "Company / Manufacturer",
                            fieldKey = "company",
                            value = result.company?.value.orEmpty(),
                            confidence = result.company?.confidence,
                            active = activeField == "company",
                            onActive = onActiveField,
                            onValue = { onFieldChanged("company", it) }
                        )
                        SuggestionField(
                            label = "Generic Composition",
                            fieldKey = "generic",
                            value = result.generic?.value.orEmpty(),
                            confidence = result.generic?.confidence,
                            active = activeField == "generic",
                            onActive = onActiveField,
                            onValue = { onFieldChanged("generic", it) }
                        )
                        SuggestionField(
                            label = "Pack / Size (e.g. 10ML, 10 TAB)",
                            fieldKey = "pack",
                            value = result.pack?.raw.orEmpty(),
                            confidence = result.pack?.confidence,
                            active = activeField == "pack",
                            onActive = onActiveField,
                            onValue = { onFieldChanged("pack", it) }
                        )
                    }
                    SuggestionField(
                        label = "Batch Number",
                        fieldKey = "batch",
                        value = result.batch?.value.orEmpty(),
                        confidence = result.batch?.confidence,
                        active = activeField == "batch",
                        onActive = onActiveField,
                        onValue = { onFieldChanged("batch", it) }
                    )
                    SuggestionField(
                        label = "Expiry (MM/YYYY)",
                        fieldKey = "expiry",
                        value = result.expiry?.value.orEmpty(),
                        confidence = result.expiry?.confidence,
                        active = activeField == "expiry",
                        onActive = onActiveField,
                        onValue = { onFieldChanged("expiry", it) }
                    )
                    SuggestionField(
                        label = "MRP (₹)",
                        fieldKey = "mrp",
                        value = result.mrp?.value.orEmpty(),
                        confidence = result.mrp?.confidence,
                        active = activeField == "mrp",
                        onActive = onActiveField,
                        onValue = { onFieldChanged("mrp", it) }
                    )

                    HorizontalDivider()
                    Text(
                        "Unread text — tap a field above, then tap a line below to copy it:",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold
                    )
                    if (result.unassigned.isEmpty()) {
                        Text(
                            "No unused text lines detected.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            result.unassigned.take(4).forEach { line ->
                                AssistChip(
                                    onClick = {
                                        if (activeField != null) onFieldChanged(activeField, line)
                                    },
                                    enabled = activeField != null,
                                    label = {
                                        Text(line, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                                    }
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(onClick = onRetake, modifier = Modifier.weight(1f)) {
                        Text("Retake")
                    }
                    OutlinedButton(onClick = onGallery, modifier = Modifier.weight(1f)) {
                        Text("Gallery")
                    }
                    TextButton(onClick = onDismiss, modifier = Modifier.weight(1f)) {
                        Text("Cancel")
                    }
                }
                Spacer(Modifier.height(6.dp))
                if (editOnly) {
                    Button(onClick = onApply, modifier = Modifier.fillMaxWidth()) {
                        Text("Apply to batch")
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (!result.canSkipBack()) {
                            Button(onClick = onScanBack, modifier = Modifier.weight(1f)) {
                                Text("Scan back side")
                            }
                        } else {
                            OutlinedButton(onClick = onScanBack, modifier = Modifier.weight(1f)) {
                                Text("Scan back")
                            }
                            Button(onClick = onApply, modifier = Modifier.weight(1.4f)) {
                                Text("Review & Apply")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SuggestionField(
    label: String,
    fieldKey: String,
    value: String,
    confidence: FieldConfidence?,
    active: Boolean,
    onActive: (String?) -> Unit,
    onValue: (String) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth().clickable { onActive(fieldKey) }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(8.dp))
            when (confidence) {
                FieldConfidence.HIGH -> Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = RoundedCornerShape(4.dp)
                ) {
                    Text(
                        "HIGH",
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                }
                FieldConfidence.MEDIUM -> Surface(
                    color = MaterialTheme.colorScheme.tertiaryContainer,
                    shape = RoundedCornerShape(4.dp)
                ) {
                    Text(
                        "REVIEW",
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onTertiaryContainer
                    )
                }
                null -> {}
            }
            if (active) {
                Spacer(Modifier.width(8.dp))
                Text(
                    "← tap a chip below",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
        OutlinedTextField(
            value = value,
            onValueChange = onValue,
            modifier = Modifier.fillMaxWidth(),
            singleLine = true
        )
    }
}
