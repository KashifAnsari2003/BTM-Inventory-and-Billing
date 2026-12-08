package com.btm.app.util

import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.widget.Toast
import androidx.core.content.FileProvider
import com.btm.app.data.CartItem
import java.io.File
import java.io.FileOutputStream
import java.time.LocalDate
import java.util.Locale

object ReceiptExporter {

    private fun requiresPrescription(item: CartItem): Boolean =
        item.medicine.isPrescriptionRequired || ScheduleUtils.hasSchedule(item.medicine.scheduleType)

    private fun drawReceiptTableHeader(canvas: Canvas, paint: Paint, yStart: Float): Float {
        val y = yStart
        paint.color = Color.parseColor("#F5F5F5")
        canvas.drawRect(30f, y - 12f, 565f, y + 6f, paint)

        paint.color = Color.BLACK
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        paint.textSize = 9.5f
        canvas.drawText("Particulars / Item Name", 35f, y, paint)
        canvas.drawText("Qty", 270f, y, paint)
        canvas.drawText("Unit", 300f, y, paint)
        canvas.drawText("Batch No.", 345f, y, paint)
        canvas.drawText("Exp. Date", 425f, y, paint)
        canvas.drawText("Amount (₹)", 500f, y, paint)

        val lineY = y + 12f
        canvas.drawLine(30f, lineY, 565f, lineY, paint)
        return lineY
    }

    fun getStructuredInvoiceDirectory(context: Context, yearMonth: String, isRx: Boolean): File {
        val baseDir = context.getExternalFilesDir("BTM_Invoices") ?: File(context.filesDir, "BTM_Invoices")
        val categoryFolder = if (isRx) "Rx_Prescription_Invoices" else "OTC_General_Invoices"
        val folder = File(baseDir, "$yearMonth/$categoryFolder")
        if (!folder.exists()) folder.mkdirs()
        return folder
    }

    fun generatePdfReceipt(
        context: Context,
        invoiceNumber: String,
        customerName: String,
        customerPhone: String,
        doctorName: String,
        doctorRegNo: String,
        rxNumber: String = "",
        subTotal: Double,
        discountAmount: Double,
        taxAmount: Double,
        grandTotal: Double,
        paymentMode: String,
        isPending: Boolean,
        cartItems: List<CartItem>,
        storeName: String,
        dlNumbers: String = "",
        storeAddress: String = "Kadrabad Plot, Near Mushtaq Manzil, Parbhani - 431 401",
        storePhone: String = "8080300941"
    ): File {
        val document = PdfDocument()
        val pageInfo = PdfDocument.PageInfo.Builder(595, 842, 1).create() // A4 Size: 595 x 842 pt
        var page = document.startPage(pageInfo)
        var canvas = page.canvas

        val paint = Paint().apply { isAntiAlias = true }
        var y = 28f

        // CASH-MEMO Title
        paint.textSize = 13f
        paint.color = Color.parseColor("#800000") // Dark Red
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        val memoTitle = "CASH-MEMO"
        val memoWidth = paint.measureText(memoTitle)
        canvas.drawText(memoTitle, (595f - memoWidth) / 2f, y, paint)

        y += 22f

        // Store Name Header (Prominent Bold Red)
        paint.color = Color.parseColor("#B22222") // Firebrick Red
        paint.textSize = 20f
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        val nameText = storeName.ifBlank { "SYED MEDICAL & GENERAL STORES" }.uppercase(Locale.ROOT)
        val nameWidth = paint.measureText(nameText)
        canvas.drawText(nameText, (595f - nameWidth) / 2f, y, paint)

        y += 16f

        // Address & Phone Line
        paint.color = Color.parseColor("#444444")
        paint.textSize = 9.5f
        paint.typeface = Typeface.DEFAULT
        val addrText = "$storeAddress | Contact: $storePhone"
        val addrWidth = paint.measureText(addrText)
        canvas.drawText(addrText, (595f - addrWidth) / 2f, y, paint)

        y += 14f
        if (dlNumbers.isNotBlank()) {
            val dlText = "DL No.: $dlNumbers"
            val dlWidth = paint.measureText(dlText)
            canvas.drawText(dlText, (595f - dlWidth) / 2f, y, paint)
            y += 14f
        } else {
            y += 6f
        }

        // Bill No & Date Line
        paint.color = Color.BLACK
        paint.textSize = 10f
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        canvas.drawText("Bill No.: $invoiceNumber", 30f, y, paint)
        canvas.drawText("Date: ${LocalDate.now()}", 450f, y, paint)

        y += 20f

        // Patient & Doctor Details Header Box
        paint.color = Color.parseColor("#B22222")
        paint.strokeWidth = 1f
        canvas.drawLine(30f, y, 565f, y, paint)

        y += 14f

        paint.color = Color.BLACK
        paint.textSize = 9.5f
        paint.typeface = Typeface.DEFAULT
        val custText = if (customerName.isNotBlank()) "Patient Name: $customerName" else "Patient Name: Walk-in Customer"
        val phoneTextStr = if (customerPhone.isNotBlank()) "Mob: $customerPhone" else ""
        canvas.drawText("$custText $phoneTextStr", 35f, y, paint)

        if (doctorName.isNotBlank() || doctorRegNo.isNotBlank()) {
            y += 13f
            val docText = "Doctor: Dr. $doctorName" +
                (if (doctorRegNo.isNotBlank()) " (Reg #: $doctorRegNo)" else "") +
                (if (rxNumber.isNotBlank()) " | Rx No.: $rxNumber" else "")
            canvas.drawText(docText, 35f, y, paint)
        }

        y += 10f
        canvas.drawLine(30f, y, 565f, y, paint)

        y += 18f

        // Table Grid Header (Particulars, Qty, Unit, Batch No, Exp Date, Amount)
        y = drawReceiptTableHeader(canvas, paint, y)

        // Table Items Rows
        paint.typeface = Typeface.DEFAULT
        paint.textSize = 9f

        val maxRowsPerPage = 24
        cartItems.forEachIndexed { idx, item ->
            if (idx > 0 && idx % maxRowsPerPage == 0) {
                document.finishPage(page)
                val pageNumber = idx / maxRowsPerPage + 1
                page = document.startPage(PdfDocument.PageInfo.Builder(595, 842, pageNumber).create())
                canvas = page.canvas

                paint.color = Color.parseColor("#B22222")
                paint.textSize = 12f
                paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
                val continuedTitle = "CASH-MEMO (Continued)"
                canvas.drawText(continuedTitle, 30f, 28f, paint)
                paint.color = Color.BLACK
                paint.textSize = 9f
                paint.typeface = Typeface.DEFAULT
                canvas.drawText("Bill No.: $invoiceNumber | Page $pageNumber", 30f, 44f, paint)

                y = drawReceiptTableHeader(canvas, paint, 62f)
                paint.typeface = Typeface.DEFAULT
                paint.textSize = 9f
                paint.color = Color.BLACK
            }

            y += 16f
            val rxTag = if (requiresPrescription(item)) " [Rx]" else ""
            val itemName = "${idx + 1}. ${item.medicine.name}$rxTag"
            val saleUnit = StockUtils.saleUnitLabel(item.medicine.unit, item.quantity, item.isLoose)
            canvas.drawText(itemName.take(38), 35f, y, paint)
            canvas.drawText("${item.quantity}", 270f, y, paint)
            canvas.drawText(saleUnit, 300f, y, paint)
            canvas.drawText(item.batch.batchNumber.take(12), 345f, y, paint)
            canvas.drawText(ExpiryDate.displayOrDefault(item.batch.expiryDate), 425f, y, paint)
            canvas.drawText("₹${"%.2f".format(item.totalPrice)}", 500f, y, paint)
        }

        y += 15f
        canvas.drawLine(30f, y, 565f, y, paint)

        // Summary Calculations (Subtotal, Discount, Tax, Grand Total)
        y += 18f
        paint.textSize = 9.5f
        canvas.drawText("Sub Total:", 380f, y, paint)
        canvas.drawText("₹${"%.2f".format(subTotal)}", 495f, y, paint)

        if (discountAmount > 0) {
            y += 14f
            canvas.drawText("Discount:", 380f, y, paint)
            canvas.drawText("-₹${"%.2f".format(discountAmount)}", 495f, y, paint)
        }

        if (taxAmount > 0) {
            y += 14f
            canvas.drawText("GST Tax:", 380f, y, paint)
            canvas.drawText("+₹${"%.2f".format(taxAmount)}", 495f, y, paint)
        }

        y += 16f
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        paint.textSize = 11f
        paint.color = Color.parseColor("#B22222")
        canvas.drawText("Grand Total:", 380f, y, paint)
        canvas.drawText("₹${"%.2f".format(grandTotal)}", 495f, y, paint)

        y += 10f
        paint.color = Color.BLACK
        canvas.drawLine(30f, y, 565f, y, paint)

        // Footer Legal & Pharmacist Signature Line
        y += 35f
        paint.textSize = 8.5f
        paint.typeface = Typeface.DEFAULT
        canvas.drawText("Payment Mode: $paymentMode", 35f, y, paint)
        canvas.drawText("For ${storeName.uppercase(Locale.ROOT)}", 410f, y, paint)

        y += 25f
        canvas.drawText("Goods once sold will not be taken back.", 35f, y, paint)
        canvas.drawText("Authorized Signatory / Pharmacist", 400f, y, paint)

        document.finishPage(page)

        // Save file in structured vault directory
        val isRx = cartItems.any { requiresPrescription(it) }
        val yearMonth = LocalDate.now().toString().take(7) // YYYY-MM
        val folder = getStructuredInvoiceDirectory(context, yearMonth, isRx)
        val file = File(folder, "${invoiceNumber}.pdf")

        FileOutputStream(file).use { out ->
            document.writeTo(out)
        }
        document.close()

        return file
    }

    fun generateMarkdownReceipt(
        context: Context,
        invoiceNumber: String,
        customerName: String,
        customerPhone: String,
        doctorName: String,
        doctorRegNo: String,
        rxNumber: String = "",
        subTotal: Double,
        discountAmount: Double,
        taxAmount: Double,
        grandTotal: Double,
        paymentMode: String,
        isPending: Boolean,
        cartItems: List<CartItem>,
        storeName: String,
        dlNumbers: String = "",
        storeAddress: String = "Kadrabad Plot, Near Mushtaq Manzil, Parbhani - 431 401",
        storePhone: String = "8080300941"
    ): File {
        val isRx = cartItems.any { requiresPrescription(it) }
        val mdContent = buildString {
            append("============================================================\n")
            append("              ${storeName.ifBlank { "SYED MEDICAL & GENERAL STORES" }.uppercase(Locale.ROOT)}\n")
            append("    ${storeAddress} | Contact: ${storePhone}\n")
            if (dlNumbers.isNotBlank()) append("    DL No.: ${dlNumbers}\n")
            append("============================================================\n")
            append("CASH-MEMO                               Date: ${LocalDate.now()}\n")
            append("Bill No.: $invoiceNumber\n")
            append("------------------------------------------------------------\n")
            if (customerName.isNotBlank()) append("Patient Name: $customerName  ")
            if (customerPhone.isNotBlank()) append("Phone: $customerPhone")
            append("\n")
            if (doctorName.isNotBlank()) append("Doctor Name: Dr. $doctorName  ")
            if (doctorRegNo.isNotBlank()) append("Reg #: $doctorRegNo")
            if (rxNumber.isNotBlank()) append("Rx No.: $rxNumber")
            if (doctorName.isNotBlank() || doctorRegNo.isNotBlank() || rxNumber.isNotBlank()) append("\n")
            append("------------------------------------------------------------\n")
            append(String.format(Locale.ROOT, "%-28s %-4s %-9s %-12s %-10s %-8s\n", "Particulars", "Qty", "Unit", "Batch No", "Exp Date", "Amount"))
            append("------------------------------------------------------------\n")
            cartItems.forEachIndexed { idx, item ->
                val rxTag = if (requiresPrescription(item)) " [Rx]" else ""
                val name = "${idx + 1}. ${item.medicine.name}$rxTag"
                val saleUnit = StockUtils.saleUnitLabel(item.medicine.unit, item.quantity, item.isLoose)
                append(String.format(Locale.ROOT, "%-28s %-4d %-9s %-12s %-10s ₹%-8.2f\n", name.take(28), item.quantity, saleUnit.take(9), item.batch.batchNumber.take(12), ExpiryDate.displayOrDefault(item.batch.expiryDate), item.totalPrice))
            }
            append("------------------------------------------------------------\n")
            append(String.format(Locale.ROOT, "%45s ₹%.2f\n", "Sub Total:", subTotal))
            if (discountAmount > 0) append(String.format(Locale.ROOT, "%45s -₹%.2f\n", "Discount:", discountAmount))
            if (taxAmount > 0) append(String.format(Locale.ROOT, "%45s +₹%.2f\n", "GST Tax:", taxAmount))
            append("------------------------------------------------------------\n")
            append(String.format(Locale.ROOT, "%45s ₹%.2f\n", "GRAND TOTAL:", grandTotal))
            append("Payment Mode: $paymentMode\n")
            if (isPending) append("🔴 PAYMENT STATUS: PENDING / CREDIT (UDHAR)\n")
            append("------------------------------------------------------------\n")
            append("Goods once sold will not be taken back.\n")
            append("Thank you for visiting ${storeName}! Wishing you good health.\n")
        }

        val yearMonth = LocalDate.now().toString().take(7)
        val folder = getStructuredInvoiceDirectory(context, yearMonth, isRx)
        val file = File(folder, "${invoiceNumber}.md")
        file.writeText(mdContent)
        return file
    }

    fun openDirectory(context: Context, directory: File) {
        try {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", directory)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "*/*")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (e: Exception) {
            Toast.makeText(context, "Directory: ${directory.absolutePath}", Toast.LENGTH_LONG).show()
        }
    }

    fun openOrViewFile(context: Context, file: File, mimeType: String) {
        try {
            val uri: Uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, mimeType)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        } catch (e: Exception) {
            Toast.makeText(context, "Saved to ${file.absolutePath}", Toast.LENGTH_LONG).show()
        }
    }

    fun shareFile(context: Context, file: File, mimeType: String) {
        try {
            val uri: Uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = mimeType
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(Intent.createChooser(intent, "Share Cash-Memo Receipt"))
        } catch (e: Exception) {
            Toast.makeText(context, "Could not share file", Toast.LENGTH_SHORT).show()
        }
    }
}
