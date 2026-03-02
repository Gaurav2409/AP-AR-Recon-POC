package com.fyorin.sapconnector.transform

import com.fyorin.sapconnector.model.FyorinMatchConf
import java.math.BigDecimal
import java.time.LocalDate
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class CollectionTransformerTest {

    private val transformer = CollectionTransformer()

    @Test
    fun `transformToSapModel parses correct payload`() {
        val payload =
                FyorinIncomingWebhookPayload(
                        eventType = "collection.received",
                        data =
                                FyorinIncomingData(
                                        paymentId = "pay_col_123",
                                        amount = BigDecimal("1500.50"),
                                        currency = "USD",
                                        fxRate = BigDecimal("1.0"),
                                        settlementDate = "2026-03-01",
                                        metadata = mapOf("custom" to "val"),
                                        senderReference = "INV-001",
                                        creditedAccountId = "acc_usd_001"
                                )
                )

        val sapModel = transformer.transformToSapModel(payload)

        assertEquals("pay_col_123", sapModel.transactionId)
        assertEquals(BigDecimal("1500.50"), sapModel.amount)
        assertEquals("USD", sapModel.currency)
        assertEquals(LocalDate.of(2026, 3, 1), sapModel.valueDate)
        assertEquals("INV-001", sapModel.senderReference)
        assertEquals("acc_usd_001", sapModel.fyorinCreditedAccountId)
        assertEquals(FyorinMatchConf.MANUAL, sapModel.matchConfidence) // Default fallback mapping
    }

    @Test
    fun `transformToSapModel throws exception on invalid date`() {
        val payload =
                FyorinIncomingWebhookPayload(
                        eventType = "collection.received",
                        data =
                                FyorinIncomingData(
                                        paymentId = "pay_col_123",
                                        amount = BigDecimal("1500.50"),
                                        currency = "USD",
                                        fxRate = BigDecimal("1.0"),
                                        settlementDate = "invalid-date",
                                        metadata = null,
                                        senderReference = null,
                                        creditedAccountId = "acc_usd_001"
                                )
                )

        assertThrows(TransformationException::class.java) {
            transformer.transformToSapModel(payload)
        }
    }
}
