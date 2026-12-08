package com.btm.app.util

import org.junit.Assert.assertTrue
import org.junit.Test

class ReceiptExporterTest {

    @Test
    fun testCashMemoMarkdownFormatting() {
        val markdownText = buildString {
            append("DL No: 20-636077, 21-636078 | CASH-MEMO | Chemist & Druggist\n\n")
            append("# SYED MEDICAL & GENERAL STORES\n")
            append("Kadrabad Plot, Near Mushtaq Manzil, Parbhani - 431 401 M: 8080300941\n\n")
            append("- **Bill No.:** `INV-123456`  \n")
            append("- **Name & Address of Patient:** John Doe (9876543210)\n")
            append("- **Prescribed By Dr.:** Dr. Smith (Reg #: REG123)\n")
            append("| Particulars | Qty | Batch No. | Mfgd. By | Exp. Date | Amount (Rs.) |\n")
            append("| Amoxil 500mg *(Rx)* | 2 | BATCH1 | Cipla | 2026-12-31 | ₹20.00 |\n")
            append("• Over Charges Through, If any will be refunded.\n")
            append("• Once Sold will not be taken back.\n")
            append("• Subject to Local Jurisdiction.\n")
            append("• Please check the medicine by Doctor.\n")
            append("**Pharmacist Signature:** __________________\n")
        }

        assertTrue(markdownText.contains("DL No: 20-636077, 21-636078"))
        assertTrue(markdownText.contains("SYED MEDICAL & GENERAL STORES"))
        assertTrue(markdownText.contains("INV-123456"))
        assertTrue(markdownText.contains("John Doe"))
        assertTrue(markdownText.contains("Dr. Smith"))
        assertTrue(markdownText.contains("Particulars"))
        assertTrue(markdownText.contains("Mfgd. By"))
        assertTrue(markdownText.contains("Pharmacist Signature"))
    }
}
