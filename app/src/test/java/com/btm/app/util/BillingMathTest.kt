package com.btm.app.util

import org.junit.Assert.assertEquals
import org.junit.Test

class BillingMathTest {

    @Test
    fun gstIsAddedToGrandTotal() {
        val totals = BillingMath.calculate(
            subTotal = 1000.0,
            discountPercent = 0.0,
            gstEnabled = true
        )

        assertEquals(0.0, totals.discountAmount, 0.001)
        assertEquals(1000.0, totals.taxableAmount, 0.001)
        assertEquals(50.0, totals.taxAmount, 0.001)
        assertEquals(1050.0, totals.grandTotal, 0.001)
    }

    @Test
    fun discountIsAppliedBeforeGst() {
        val totals = BillingMath.calculate(
            subTotal = 1000.0,
            discountPercent = 10.0,
            gstEnabled = true
        )

        assertEquals(100.0, totals.discountAmount, 0.001)
        assertEquals(900.0, totals.taxableAmount, 0.001)
        assertEquals(45.0, totals.taxAmount, 0.001)
        assertEquals(945.0, totals.grandTotal, 0.001)
    }

    @Test
    fun gstOffDoesNotChangePayableAmount() {
        val totals = BillingMath.calculate(
            subTotal = 1000.0,
            discountPercent = 10.0,
            gstEnabled = false
        )

        assertEquals(0.0, totals.taxAmount, 0.001)
        assertEquals(900.0, totals.grandTotal, 0.001)
    }

    @Test
    fun overHundredDiscountClampsToZero() {
        val totals = BillingMath.calculate(
            subTotal = 500.0,
            discountPercent = 150.0,
            gstEnabled = true
        )

        assertEquals(500.0, totals.discountAmount, 0.001)
        assertEquals(0.0, totals.taxableAmount, 0.001)
        assertEquals(0.0, totals.taxAmount, 0.001)
        assertEquals(0.0, totals.grandTotal, 0.001)
    }

    @Test
    fun amountsAreRoundedToPaise() {
        val totals = BillingMath.calculate(
            subTotal = 100.01,
            discountPercent = 0.0,
            gstEnabled = true
        )

        assertEquals(5.0, totals.taxAmount, 0.001)
        assertEquals(105.01, totals.grandTotal, 0.001)
    }
}
