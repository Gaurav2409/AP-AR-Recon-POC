package com.fyorin.sapconnector.model

import java.math.BigDecimal
import java.time.LocalDate

/**
 * Maps a Fyorin Bank Statement Line into SAP B1 OBNK (Process External Bank Statement).
 * Implements Section 5.4 of the V3.0 Specification.
 */
data class BankStatementLine(
    val date: LocalDate,                 // Maps to OBNK.DueDate
    val amount: BigDecimal,              // Maps to OBNK.Amount
    val currency: String,                // Implicit from OACT
    val counterpartyName: String?,       // Maps via lookup to OBNK.CardCode
    val reference: String?,              // Maps to OBNK.Details
    val closingBalance: BigDecimal?      // Maps to OBNK.ClosBal (End of statement only)
)
