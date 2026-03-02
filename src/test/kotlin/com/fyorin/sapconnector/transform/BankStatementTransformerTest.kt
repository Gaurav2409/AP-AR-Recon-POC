package com.fyorin.sapconnector.transform

import java.math.BigDecimal
import java.time.LocalDate
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class BankStatementTransformerTest {

    private val transformer = BankStatementTransformer()

    @Test
    fun `transformToSapModel maps fields properly`() {
        val payload =
                FyorinStatementLinePayload(
                        date = "2026-02-28",
                        amount = BigDecimal("-100.00"),
                        currency = "GBP",
                        counterparty = "Vendor X",
                        reference = "OVPM-999",
                        balance = null
                )

        val sapLine = transformer.transformToSapModel(payload)

        assertEquals(LocalDate.of(2026, 2, 28), sapLine.date)
        assertEquals(BigDecimal("-100.00"), sapLine.amount)
        assertEquals("GBP", sapLine.currency)
        assertEquals("Vendor X", sapLine.counterpartyName)
        assertEquals("OVPM-999", sapLine.reference)
        assertNull(sapLine.closingBalance)
    }

    @Test
    fun `transformBatch process full file correctly`() {
        val payloads =
                listOf(
                        FyorinStatementLinePayload(
                                "2026-02-28",
                                BigDecimal("-100"),
                                "GBP",
                                null,
                                null,
                                null
                        ),
                        FyorinStatementLinePayload(
                                "2026-02-28",
                                BigDecimal("500"),
                                "GBP",
                                null,
                                null,
                                BigDecimal("1000")
                        )
                )

        val sapLines = transformer.transformBatch(payloads)

        assertEquals(2, sapLines.size)
        assertEquals(BigDecimal("-100"), sapLines[0].amount)
        assertEquals(BigDecimal("500"), sapLines[1].amount)
        assertEquals(BigDecimal("1000"), sapLines[1].closingBalance)
    }

    @Test
    fun `transformToSapModel on invalid date throws TransformationException`() {
        val payload =
                FyorinStatementLinePayload(
                        date = "Feb-28-2026",
                        amount = BigDecimal("100"),
                        currency = "USD",
                        counterparty = null,
                        reference = null,
                        balance = null
                )

        val ex =
                assertThrows(TransformationException::class.java) {
                    transformer.transformToSapModel(payload)
                }
        assertTrue(ex.message!!.contains("Invalid date format"))
    }
}
