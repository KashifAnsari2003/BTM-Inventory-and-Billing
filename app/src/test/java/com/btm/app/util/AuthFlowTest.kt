package com.btm.app.util

import com.btm.app.data.SubscriptionStatus
import com.btm.app.data.SupabaseManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AuthFlowTest {

    @Test
    fun testQuadrupleDataStructure() {
        val quad = Quadruple("Liquid / Injection", "2", "Vial", "")
        assertEquals("Liquid / Injection", quad.first)
        assertEquals("2", quad.second)
        assertEquals("Vial", quad.third)
        assertEquals("", quad.fourth)
    }

    @Test
    fun testStoreIdFormatting() {
        val rawInput = " raju-1042 "
        val formattedStoreId = rawInput.trim().uppercase()
        assertEquals("RAJU-1042", formattedStoreId)
    }

    @Test
    fun testAccountStatesEvaluation() {
        val activeStatus = SubscriptionStatus(isActive = true, planType = "PRO_ACTIVE", daysRemaining = 90)
        assertTrue(activeStatus.isActive)
        assertEquals("PRO_ACTIVE", activeStatus.planType)

        val trialStatus = SubscriptionStatus(isActive = true, planType = "TRIAL", daysRemaining = 5)
        assertTrue(trialStatus.isActive)
        assertEquals(5, trialStatus.daysRemaining)

        val expiredStatus = SubscriptionStatus(isActive = false, planType = "EXPIRED", daysRemaining = 0)
        assertFalse(expiredStatus.isActive)

        val suspendedStatus = SubscriptionStatus(isActive = false, planType = "SUSPENDED", daysRemaining = 0)
        assertFalse(suspendedStatus.isActive)
    }

    @Test
    fun testReceipt3FieldHeaderFormatting() {
        val storeName = "SYED MEDICAL & GENERAL STORES"
        val storeAddress = "Kadrabad Plot, Parbhani - 431 401"
        val storePhone = "8080300941"

        val headerText = "$storeAddress | Contact: $storePhone"
        assertTrue(headerText.contains(storeAddress))
        assertTrue(headerText.contains(storePhone))
        assertFalse(headerText.contains("DL No"))
    }

    @Test
    fun testSecurityAnswerCaseInsensitiveMatch() {
        val savedAnswer = "parbhani"
        val userInput1 = "Parbhani"
        val userInput2 = "PARBHANI "

        assertTrue(savedAnswer.equals(userInput1.trim().lowercase(), ignoreCase = true))
        assertTrue(savedAnswer.equals(userInput2.trim().lowercase(), ignoreCase = true))
    }
}
