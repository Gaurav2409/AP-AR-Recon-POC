package com.fyorin.sapconnector.workflow.approval

import com.fyorin.sapconnector.model.OutgoingPayment
import java.math.BigDecimal
import java.time.LocalDate
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ApprovalRuleEngineTest {

    private val engine = ApprovalRuleEngine()

    private val testRules =
            listOf(
                    ApprovalRule(
                            name = "Auto-approve small domestic",
                            conditions =
                                    ApprovalConditions(
                                            amountLte = BigDecimal("5000"),
                                            currency = "EUR",
                                            rail = "SEPA_SCT"
                                    ),
                            action = ApprovalAction.AUTO_APPROVE
                    ),
                    ApprovalRule(
                            name = "Single approval mid-range",
                            conditions =
                                    ApprovalConditions(
                                            amountGt = BigDecimal("5000"),
                                            amountLte = BigDecimal("50000")
                                    ),
                            action = ApprovalAction.SINGLE_APPROVAL,
                            approvers = listOf("mgr@test.com")
                    ),
                    ApprovalRule(
                            name = "Dual approval large payments",
                            conditions = ApprovalConditions(amountGt = BigDecimal("50000")),
                            action = ApprovalAction.DUAL_APPROVAL,
                            approversLevel1 = listOf("mgr@test.com"),
                            approversLevel2 = listOf("cfo@test.com")
                    )
            )

    private fun createPayment(amount: BigDecimal, currency: String, rail: String): OutgoingPayment {
        return OutgoingPayment(
                sapDocEntry = 1,
                sapCardCode = "V1",
                fyorinBeneficiaryId = "B1",
                amount = amount,
                currency = currency,
                sapBankGl = "G1",
                fyorinSourceAccountId = "A1",
                valueDate = LocalDate.now(),
                executionDate = null,
                sapPayMethod = "Wire",
                fyorinPaymentRail = rail,
                invoices = listOf("INV1"),
                vendorBankCode = null,
                vendorAccount = null,
                vendorIban = null,
                sapTransId = null,
                companyDb = "DB1"
        )
    }

    @Test
    fun `evaluate returns auto approve for small domestic EUR payment`() {
        val payment = createPayment(BigDecimal("4000"), "EUR", "SEPA_SCT")
        val rule = engine.evaluate(payment, testRules)
        assertEquals(ApprovalAction.AUTO_APPROVE, rule.action)
        assertEquals("Auto-approve small domestic", rule.name)
    }

    @Test
    fun `evaluate returns single approval for mid range payment`() {
        val payment = createPayment(BigDecimal("6000"), "USD", "ACH")
        val rule = engine.evaluate(payment, testRules)
        assertEquals(ApprovalAction.SINGLE_APPROVAL, rule.action)
        assertEquals("Single approval mid-range", rule.name)
    }

    @Test
    fun `evaluate returns dual approval for large payment`() {
        val payment = createPayment(BigDecimal("60000"), "GBP", "FPS")
        val rule = engine.evaluate(payment, testRules)
        assertEquals(ApprovalAction.DUAL_APPROVAL, rule.action)
        assertEquals("Dual approval large payments", rule.name)
    }

    @Test
    fun `evaluate returns default fallback single approval if no rules match`() {
        val payment =
                createPayment(
                        BigDecimal("4000"),
                        "USD",
                        "ACH"
                ) // Matches none of the top conditions perfectly

        // Remove mid-range generic rule to test fallback
        val strictRules = listOf(testRules[0], testRules[2])

        val rule = engine.evaluate(payment, strictRules)
        assertEquals(ApprovalAction.SINGLE_APPROVAL, rule.action)
        assertEquals("Default Fallback Rule", rule.name)
    }
}
