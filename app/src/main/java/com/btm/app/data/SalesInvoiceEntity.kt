package com.btm.app.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "sales_invoices")
data class SalesInvoiceEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val invoiceNumber: String,
    val customerName: String = "Walk-in Customer",
    val customerPhone: String = "",
    val doctorName: String = "",
    val doctorRegNo: String = "",
    val rxNumber: String = "",
    val subTotal: Double = 0.0,
    val discountAmount: Double = 0.0,
    val taxAmount: Double = 0.0,
    val grandTotal: Double = 0.0,
    val amountPaid: Double = 0.0,
    val paymentMode: String = "Cash", // Cash, UPI, Card, Credit
    val isPending: Boolean = false,
    val timestamp: Long = System.currentTimeMillis()
)
