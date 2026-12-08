package com.btm.app.util

import kotlin.math.round

object BillingMath {
    data class Totals(
        val subTotal: Double,
        val discountPercent: Double,
        val discountAmount: Double,
        val taxableAmount: Double,
        val taxAmount: Double,
        val grandTotal: Double
    )

    fun calculate(
        subTotal: Double,
        discountPercent: Double,
        gstEnabled: Boolean,
        gstPercent: Double = 5.0
    ): Totals {
        val safeSubTotal = money(subTotal)
        val safeDiscountPercent = discountPercent.coerceIn(0.0, 100.0)
        val discountAmount = money((safeSubTotal * safeDiscountPercent / 100.0).coerceAtMost(safeSubTotal))
        val taxableAmount = money(safeSubTotal - discountAmount)
        val taxAmount = if (gstEnabled) money(taxableAmount * gstPercent / 100.0) else 0.0
        val grandTotal = money(taxableAmount + taxAmount)

        return Totals(
            subTotal = safeSubTotal,
            discountPercent = safeDiscountPercent,
            discountAmount = discountAmount,
            taxableAmount = taxableAmount,
            taxAmount = taxAmount,
            grandTotal = grandTotal
        )
    }

    private fun money(value: Double): Double =
        (round(value * 100.0) / 100.0).coerceAtLeast(0.0)
}
