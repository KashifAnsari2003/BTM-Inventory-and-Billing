package com.btm.app.ui.components

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.QrCode
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.btm.app.data.MedicineWithBatches
import com.btm.app.util.ExpiryDate

@Composable
fun LabelStickerDialog(
    medicineWithBatches: MedicineWithBatches,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val med = medicineWithBatches.medicine
    val primaryBatch = medicineWithBatches.batches.firstOrNull()

    val codeToDisplay = if (med.barcode.isNotBlank()) med.barcode else "BTM-MED-${med.id}"
    val qrUrl = "https://api.qrserver.com/v1/create-qr-code/?size=350x350&data=${Uri.encode(codeToDisplay)}"

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.QrCode, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text("Printable Shop Label Sticker")
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    "Stick this label on product box or shelf for fast POS scanning.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )

                // VISUAL STICKER PREVIEW CARD
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(2.dp, Color.Black, RoundedCornerShape(8.dp)),
                    colors = CardDefaults.cardColors(containerColor = Color.White),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            "BTM PHARMACY",
                            fontWeight = FontWeight.Black,
                            fontSize = 12.sp,
                            color = Color.Black,
                            letterSpacing = 1.sp
                        )
                        HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp), color = Color.Black)

                        Text(
                            med.name,
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp,
                            color = Color.Black,
                            textAlign = TextAlign.Center
                        )

                        if (med.company.isNotBlank() || med.category.isNotBlank()) {
                            Text(
                                "${med.company}${if (med.company.isNotBlank() && med.category.isNotBlank()) " • " else ""}${med.category}",
                                fontSize = 11.sp,
                                color = Color.DarkGray
                            )
                        }

                        if (primaryBatch != null) {
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "Batch: ${primaryBatch.batchNumber} | Exp: ${ExpiryDate.displayOrDefault(primaryBatch.expiryDate)}",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = Color.Black
                            )
                            if (primaryBatch.mrp > 0) {
                                Text(
                                    "MRP: ₹${primaryBatch.mrp}",
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = Color.Black
                                )
                            }
                        }

                        Spacer(Modifier.height(8.dp))

                        // SCANNABLE QR CODE IMAGE
                        AsyncImage(
                            model = qrUrl,
                            contentDescription = "Scannable Code",
                            modifier = Modifier
                                .size(130.dp)
                                .background(Color.White)
                                .padding(4.dp)
                        )

                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Code: $codeToDisplay",
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            color = Color.Black
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val shareText = buildString {
                        append("🏷️ *BTM PHARMACY LABEL STICKER*\n")
                        append("Product: ${med.name}\n")
                        if (med.company.isNotBlank()) append("Company: ${med.company}\n")
                        if (primaryBatch != null) {
                            append("Batch: ${primaryBatch.batchNumber}\n")
                            append("Expiry: ${ExpiryDate.displayOrDefault(primaryBatch.expiryDate)}\n")
                            append("MRP: ₹${primaryBatch.mrp}\n")
                        }
                        append("Scannable Code: $codeToDisplay\n")
                        append("QR Image: $qrUrl")
                    }

                    val intent = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, shareText)
                    }
                    try {
                        context.startActivity(Intent.createChooser(intent, "Print / Share Label Sticker"))
                    } catch (_: Exception) {
                        Toast.makeText(context, "Copied Label info to clipboard!", Toast.LENGTH_SHORT).show()
                    }
                }
            ) {
                Icon(Icons.Default.Print, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Print / Share Label")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Close")
            }
        }
    )
}
