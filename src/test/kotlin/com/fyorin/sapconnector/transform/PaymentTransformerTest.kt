package com.fyorin.sapconnector.transform

import com.fyorin.sapconnector.core.company.CompanyRegistry
import com.fyorin.sapconnector.model.OutgoingPayment
import java.math.BigDecimal
import java.time.LocalDate
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock

class PaymentTransformerTest {

    private val companyRegistry = mock(CompanyRegistry::class.java)
    private val transformer = PaymentTransformer(companyRegistry)

    @Test
    fun `transformToFyorinRequest correctly maps standard payment`() {
        // Arrange
        val sapPayment =
                OutgoingPayment(
                        sapDocEntry = 1234,
                        sapCardCode = "V001",
                        fyorinBeneficiaryId = "ben_test_001",
                        amount = BigDecimal("5000.00"),
                        currency = "EUR",
                        sapBankGl = "1010100",
                        fyorinSourceAccountId = "acc_eur_001",
                        valueDate = LocalDate.parse("2026-02-22"),
                        executionDate = null,
                        sapPayMethod = "Wire",
                        fyorinPaymentRail = "SEPA_SCT",
                        invoices = listOf("OPCH-100", "OPCH-101"),
                        vendorBankCode = null,
                        vendorAccount = null,
                        vendorIban = null,
                        sapTransId = 5678,
                        companyDb = "SBODemo_EU"
                )

        // Act
        val request = transformer.transformToFyorinRequest(sapPayment)

        // Assert
        assertEquals("OVPM-1234", request.idempotencyKey)
        assertEquals(BigDecimal("5000.00"), request.amount)
        assertEquals("EUR", request.currency)
        assertEquals("ben_test_001", request.beneficiaryId)
        assertEquals("acc_eur_001", request.sourceAccountId)
        assertEquals("OPCH-100,OPCH-101", request.reference)
        assertEquals("SEPA_SCT", request.paymentRail)
        assertEquals("SBODemo_EU", request.metadata["sap_company"])
        assertEquals("1234", request.metadata["sap_doc_entry"])
        assertEquals("5678", request.metadata["sap_trans_id"])
    }

    @Test
    fun `transformToFyorinRequest missing beneficiary throws exception`() {
        val sapPayment =
                OutgoingPayment(
                        sapDocEntry = 1234,
                        sapCardCode = "V001",
                        fyorinBeneficiaryId = null, // Missing ID
                        amount = BigDecimal("5000.00"),
                        currency = "EUR",
                        sapBankGl = "1010100",
                        fyorinSourceAccountId = "acc_eur_001",
                        valueDate = LocalDate.parse("2026-02-22"),
                        executionDate = null,
                        sapPayMethod = "Wire",
                        fyorinPaymentRail = "SEPA_SCT",
                        invoices = listOf(),
                        vendorBankCode = null,
                        vendorAccount = null,
                        vendorIban = null,
                        sapTransId = 5678,
                        companyDb = "SBODemo_EU"
                )

        assertThrows(TransformationException::class.java) {
            transformer.transformToFyorinRequest(sapPayment)
        }
    }
}
